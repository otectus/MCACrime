package dev.otectus.mcacrime.mixin.neoforge;

import dev.otectus.mcacrime.block.entity.SafeBlockEntity;
import dev.otectus.mcacrime.locks.BlockLockAwareItemHandler;
import dev.otectus.mcacrime.locks.LockService;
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
        if ((Object) this != Capabilities.ItemHandler.BLOCK || level == null || level.isClientSide()
                || blockEntity instanceof SafeBlockEntity) {
            return;
        }
        Object value = callback.getReturnValue();
        if (!(value instanceof IItemHandler handler) || handler instanceof BlockLockAwareItemHandler) {
            return;
        }
        // O(1) short-circuit: skip all world/BE lookups and wrapper allocations unless this chunk has a lock.
        if (!LockService.mayHaveLockInChunk(level, pos)) {
            return;
        }
        if (blockEntity == null && level.isLoaded(pos) && level.getBlockEntity(pos) instanceof SafeBlockEntity) {
            return;
        }
        callback.setReturnValue(BlockLockAwareItemHandler.wrap(level, pos, state, blockEntity, handler));
    }
}
