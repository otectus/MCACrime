package dev.otectus.mcacrime.item;

import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.facility.PrisonSelection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;

/** Normal use places the desk. Sneak-use marks a site without consuming the workstation. */
public final class WardensDeskItem extends BlockItem {
    public WardensDeskItem() {
        super(CrimeBlocks.WARDENS_DESK.get(), new Properties());
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() == null || !context.getPlayer().isShiftKeyDown()) return super.useOn(context);
        if (context.getPlayer() instanceof ServerPlayer player) PrisonSelection.select(player, context.getClickedPos());
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }
}
