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

import java.util.LinkedHashSet;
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
        Set<UUID> seenNonVillagers = new LinkedHashSet<>();
        Set<UUID> deliveredOwners = new LinkedHashSet<>();
        long now = server.overworld().getGameTime();
        for (PropertyLot lot : data.propertyLotsView()) {
            if (lot.heldForCustody()) {
                continue;
            }
            UUID owner = lot.owner();
            if (deliveredOwners.contains(owner) || seenNonVillagers.contains(owner)
                    || server.getPlayerList().getPlayer(owner) != null || data.isCaptive(owner)) {
                seenNonVillagers.add(owner);
                continue;
            }
            if (deliverVillager(server, data, owner, now)) {
                deliveredOwners.add(owner);
            } else {
                seenNonVillagers.add(owner);
            }
            if (deliveredOwners.size() >= OWNERS_PER_PASS) {
                break;
            }
        }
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
