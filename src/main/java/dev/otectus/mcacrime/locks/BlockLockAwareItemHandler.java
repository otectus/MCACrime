package dev.otectus.mcacrime.locks;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

import javax.annotation.Nonnull;

/**
 * Capability-level lock gate for vanilla and Forge containers holding an {@link IItemHandler}.
 *
 * <p>Checks {@link LockProtection} per operation so cached capabilities cannot bypass lock toggles
 * or double-chest group boundaries. Uses {@link #wrap} so plain {@link IItemHandler} delegates are
 * not falsely exposed as {@link IItemHandlerModifiable}.
 */
public class BlockLockAwareItemHandler implements IItemHandler {

    private final BlockEntity blockEntity;
    protected final IItemHandler delegate;

    public BlockLockAwareItemHandler(BlockEntity blockEntity, IItemHandler delegate) {
        this.blockEntity = blockEntity;
        this.delegate = delegate;
    }

    /** Wraps {@code delegate} while preserving whether it implements {@link IItemHandlerModifiable}. */
    public static IItemHandler wrap(BlockEntity blockEntity, IItemHandler delegate) {
        if (delegate instanceof BlockLockAwareItemHandler) {
            return delegate;
        }
        if (delegate instanceof IItemHandlerModifiable modifiable) {
            return new Modifiable(blockEntity, modifiable);
        }
        return new BlockLockAwareItemHandler(blockEntity, delegate);
    }

    protected boolean blocks(LockAutomationPolicy.Operation operation) {
        Level level = blockEntity.getLevel();
        return level != null && LockProtection.blocksAutomation(level, blockEntity.getBlockPos(), operation);
    }

    protected boolean isLocked() {
        Level level = blockEntity.getLevel();
        return level != null && LockProtection.locked(level, blockEntity.getBlockPos());
    }

    @Override
    public int getSlots() {
        return delegate.getSlots();
    }

    @Override
    @Nonnull
    public ItemStack getStackInSlot(int slot) {
        return delegate.getStackInSlot(slot);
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
    public int getSlotLimit(int slot) {
        return delegate.getSlotLimit(slot);
    }

    @Override
    public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
        return !blocks(LockAutomationPolicy.Operation.INSERT) && delegate.isItemValid(slot, stack);
    }

    /** Modifiable variant exposed only when the underlying delegate implements {@link IItemHandlerModifiable}. */
    public static final class Modifiable extends BlockLockAwareItemHandler implements IItemHandlerModifiable {

        private final IItemHandlerModifiable modifiableDelegate;

        public Modifiable(BlockEntity blockEntity, IItemHandlerModifiable delegate) {
            super(blockEntity, delegate);
            this.modifiableDelegate = delegate;
        }

        @Override
        public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
            if (isLocked() || blocks(LockAutomationPolicy.Operation.INSERT)) {
                return;
            }
            modifiableDelegate.setStackInSlot(slot, stack);
        }
    }
}
