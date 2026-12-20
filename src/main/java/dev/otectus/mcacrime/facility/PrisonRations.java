package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.compat.LocksReforgedBridge;
import dev.otectus.mcacrime.compat.OccupationCompat;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Explicitly designated inventory, no virtual stock, no items created on release or retirement. */
public final class PrisonRations {
    private PrisonRations() {}

    public static boolean accessible(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        var target = LockTargetNormalizer.forBlock(level, level.dimension().location(), pos);
        return LockService.at(CrimeWorldData.get(level.getServer()), target).isEmpty()
                && LocksReforgedBridge.ownership(level, target).state() == LocksReforgedBridge.ForeignOwnership.NOT_OWNED;
    }

    private static BarrelBlockEntity pantry(ServerLevel level, Villager jailer) {
        var desk = OccupationCompat.jobSite(jailer).orElse(null);
        if (desk == null || !desk.dimension().equals(level.dimension())) return null;
        var pos = desk.pos().below();
        if (!level.isLoaded(pos) || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)
                || barrel.getCustomName() == null || !"mcacrime:meals".equals(barrel.getCustomName().getString())
                || !accessible(level, pos)) return null;
        return barrel;
    }

    private static int bread(BarrelBlockEntity barrel) {
        if (barrel == null) return -1;
        var plain = new ItemStack(Items.BREAD);
        for (int i = 0; i < barrel.getContainerSize(); i++) {
            var stack = barrel.getItem(i);
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, plain)) return i;
        }
        return -1;
    }

    static boolean stocked(ServerLevel level, Villager jailer) {
        return bread(pantry(level, jailer)) >= 0;
    }

    static void serve(ServerLevel level, Villager jailer, PermanentJail jail, PermanentJail.Slot slot) {
        if (!McaCrimeConfig.COMMON.jailerMeals.get()) return;
        var data = CrimeWorldData.get(level.getServer());
        var store = data.store(PermanentJailStore.class);
        var row = store == null ? null : store.at(jail.id(), slot.index(), level.getGameTime());
        if (row == null || !row.occupied() || row.sentenceId() == null || store.transfer(row.prisoner()) != null
                || !(level.getEntity(row.prisoner()) instanceof ServerPlayer prisoner) || !prisoner.isAlive()
                || prisoner.isSpectator() || !slot.containsPosition(prisoner.position())
                || prisoner.getFoodData().getFoodLevel() > 15) return;
        var record = data.getCustody(row.prisoner());
        if (record == null || !record.isLawful() || record.getOwner().type() != CustodyOwnerType.JAIL
                || !row.sentenceId().equals(record.getSentenceId()) || record.isInRecovery()) return;
        var barrel = pantry(level, jailer);
        int index = bread(barrel);
        if (index < 0 || barrel.removeItem(index, 1).isEmpty()) return;
        barrel.setChanged();
        prisoner.getFoodData().eat(5, 0.6F);
        prisoner.sendSystemMessage(net.minecraft.network.chat.Component.translatable("mcacrime.jailer.meal"));
        jailer.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
    }
}
