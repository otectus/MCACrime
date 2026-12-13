package dev.otectus.mcacrime.npccrime;

import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.PropertyEscrow;
import dev.otectus.mcacrime.state.world.PropertyLot;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Gives recovered property back to villager owners (0.8.0 review F4): goods stolen from a villager that reach the
 * durable owner escrow are put back in that villager's own inventory once they are loaded and it has room. The
 * player delivery path never could, because it delivers only to an online player. Money (currency without an item
 * form) cannot be put in a villager's pockets and stays in escrow, visible to operators, rather than vanishing.
 *
 * <p>Bounded: a few owners per pass, on a slow cadence, and only owners that are loaded villagers right now.
 */
public final class NpcEscrowDelivery {

    private static final int INTERVAL_TICKS = 200;
    private static final int OWNERS_PER_PASS = 16;
    private static int counter;

    private NpcEscrowDelivery() {
    }

    public static void tick(MinecraftServer server) {
        if (server == null || ++counter < INTERVAL_TICKS || !ServerMutationGate.allows(server)) {
            return;
        }
        counter = 0;
        CrimeWorldData data = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        int delivered = 0;
        for (UUID owner : deliverableOwners(data.propertyLotsView())) {
            if (server.getPlayerList().getPlayer(owner) != null || data.isCaptive(owner)) {
                continue;
            }
            if (deliverVillager(server, data, owner, now) && ++delivered >= OWNERS_PER_PASS) {
                break;
            }
        }
    }

    /**
     * The distinct owners with at least one lot that is not held for custody, oldest lot first.
     *
     * <p>A snapshot, taken before anything is delivered. Delivery closes and rewrites lots in the very
     * map {@code lots} is a view of, so walking the live view while delivering threw a
     * {@link java.util.ConcurrentModificationException} on the server thread the first time a villager
     * got everything back and its lot was removed mid-walk (0.9.5: the nightly server tick crash).
     */
    static List<UUID> deliverableOwners(Collection<PropertyLot> lots) {
        Set<UUID> owners = new LinkedHashSet<>();
        for (PropertyLot lot : lots) {
            if (!lot.heldForCustody() && lot.owner() != null) {
                owners.add(lot.owner());
            }
        }
        return new ArrayList<>(owners);
    }

    /** Attempts immediate escrow return to one loaded villager owner when their custody ends. */
    public static void deliverForOwner(@javax.annotation.Nullable MinecraftServer server,
                                       @javax.annotation.Nullable UUID owner) {
        if (server == null || owner == null || !ServerMutationGate.allows(server)) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.isCaptive(owner) || data.propertyEscrowFor(owner).isEmpty()) {
            return;
        }
        deliverVillager(server, data, owner, server.overworld().getGameTime());
    }

    private static boolean deliverVillager(MinecraftServer server, CrimeWorldData data, UUID owner, long now) {
        Container pockets = null;
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(owner);
            if (entity != null && McaCompat.isMcaVillager(entity)) {
                pockets = McaCompat.villagerInventory(entity).orElse(null);
                break;
            }
        }
        if (pockets == null) {
            return false;
        }
        Container into = pockets;
        PropertyEscrow.deliverPending(data, owner, lot -> handover(into, lot, server.registryAccess()), now);
        return true;
    }

    /** Returns the exact remainder of one lot after putting what fits into {@code pockets}. */
    static PropertyLot handover(Container pockets, PropertyLot lot, net.minecraft.core.HolderLookup.Provider registries) {
        if (!lot.hasStack() || lot.currency() > 0L) {
            return lot; // currency has no place in a villager's inventory; it stays owed in escrow
        }
        ItemStack stack = lot.stack(registries);
        if (stack.isEmpty()) {
            return lot;
        }
        NpcCrimeDirector.insert(pockets, stack);
        pockets.setChanged();
        CompoundTag stillOwed = stack.isEmpty() ? null : (CompoundTag) stack.save(registries);
        return java.util.Objects.equals(stillOwed, lot.stackTag()) ? lot : lot.remaining(stillOwed, 0L);
    }
}
