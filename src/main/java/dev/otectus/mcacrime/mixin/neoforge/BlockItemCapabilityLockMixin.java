package dev.otectus.mcacrime.mixin.neoforge;

import dev.otectus.mcacrime.block.entity.SafeBlockEntity;
import dev.otectus.mcacrime.locks.BlockLockAwareItemHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BlockCapability.class, remap = false)
public abstract class BlockItemCapabilityLockMixin {
    @Inject(method = "getCapability", at = @At("RETURN"), cancellable = true)
    private void mcacrime$lockItemHandler(Level level, BlockPos pos, BlockState state, BlockEntity blockEntity,
                                          Object context, CallbackInfoReturnable<Object> callback) {
        if ((Object) this != Capabilities.ItemHandler.BLOCK || level.isClientSide() || !level.isLoaded(pos)
                || level.getBlockEntity(pos) instanceof SafeBlockEntity) return;
        if (callback.getReturnValue() instanceof IItemHandler handler
                && !(handler instanceof BlockLockAwareItemHandler)) {
            callback.setReturnValue(new BlockLockAwareItemHandler(level, pos, handler));
        }
    }
}
