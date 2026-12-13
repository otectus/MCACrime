package dev.otectus.mcacrime.locks;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import javax.annotation.Nonnull;

/**
 * Capability-level lock gate for NeoForge block inventories holding an {@link IItemHandler}.
 *
 * <p>Checks {@link LockProtection} per operation so cached capabilities cannot bypass lock toggles
 * or double-chest group boundaries.
 */
public final class BlockLockAwareItemHandler implements IItemHandlerModifiable {

    private final Level level;
    private final BlockPos pos;
    private final Block block;
    private final BlockEntity blockEntity;
    private final IItemHandler delegate;

    public BlockLockAwareItemHandler(Level level, BlockPos pos, IItemHandler delegate) {
        this.level = level;
        this.pos = pos.immutable();
        this.block = level.getBlockState(pos).getBlock();
        this.blockEntity = level.getBlockEntity(pos);
        this.delegate = delegate;
    }

    private boolean stale() {
        return !level.isLoaded(pos) || !level.getBlockState(pos).is(block)
                || (blockEntity != null && (blockEntity.isRemoved() || level.getBlockEntity(pos) != blockEntity));
    }

    private boolean blocks(LockAutomationPolicy.Operation operation) {
        return stale() || LockProtection.blocksAutomation(level, pos, operation);
    }

    private boolean isLocked() {
        return stale() || LockProtection.locked(level, pos);
    }

    @Override
    public int getSlots() {
        return delegate.getSlots();
    }

    @Override
    @Nonnull
    public ItemStack getStackInSlot(int slot) {
        return stale() ? ItemStack.EMPTY : delegate.getStackInSlot(slot);
    }

    @Override
    @Nonnull
    public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
        if (blocks(LockAutomationPolicy.Operation.INSERT)) {
            return stack;
        }
        return delegate.insertItem(slot, stack, simulate);
    }

    @Override
    @Nonnull
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (blocks(LockAutomationPolicy.Operation.EXTRACT)) {
            return ItemStack.EMPTY;
        }
        return delegate.extractItem(slot, amount, simulate);
    }

    @Override
    public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
        if (isLocked() || blocks(LockAutomationPolicy.Operation.INSERT)) {
            return;
        }
        if (delegate instanceof IItemHandlerModifiable modifiable) {
            modifiable.setStackInSlot(slot, stack);
        }
    }

    @Override
    public int getSlotLimit(int slot) {
        return delegate.getSlotLimit(slot);
    }

    @Override
    public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
        return !blocks(LockAutomationPolicy.Operation.INSERT) && delegate.isItemValid(slot, stack);
    }
}
