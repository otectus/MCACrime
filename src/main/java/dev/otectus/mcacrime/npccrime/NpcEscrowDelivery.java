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
        Set<UUID> owners = new LinkedHashSet<>();
        for (PropertyLot lot : data.propertyLotsView()) {
            if (server.getPlayerList().getPlayer(lot.owner()) == null) {
                owners.add(lot.owner());
            }
            if (owners.size() >= OWNERS_PER_PASS) {
                break;
            }
        }
        long now = server.overworld().getGameTime();
        for (UUID owner : owners) {
            Container pockets = null;
            for (ServerLevel level : server.getAllLevels()) {
                Entity entity = level.getEntity(owner);
                if (entity != null && McaCompat.isMcaVillager(entity)) {
                    pockets = McaCompat.villagerInventory(entity).orElse(null);
                    break;
                }
            }
            if (pockets == null) {
                continue;
            }
            Container into = pockets;
            PropertyEscrow.deliverPending(data, owner, lot -> handover(into, lot, server.registryAccess()), now);
        }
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
