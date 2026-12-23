package dev.otectus.mcacrime.locks;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import javax.annotation.Nonnull;

/**
 * Capability-level lock gate for NeoForge block inventories holding an {@link IItemHandler}.
 *
 * <p>Checks {@link LockProtection} per operation so cached capabilities cannot bypass lock toggles
 * or double-chest group boundaries. Uses {@link #wrap} so plain {@link IItemHandler} delegates are
 * not falsely exposed as {@link IItemHandlerModifiable}.
 */
public class BlockLockAwareItemHandler implements IItemHandler {

    private final Level level;
    private final BlockPos pos;
    @Nullable
    private final Block block;
    @Nullable
    private final BlockEntity blockEntity;
    protected final IItemHandler delegate;

    public BlockLockAwareItemHandler(Level level, BlockPos pos, IItemHandler delegate) {
        this(level, pos, level.getBlockState(pos), level.getBlockEntity(pos), delegate);
    }

    protected BlockLockAwareItemHandler(Level level, BlockPos pos, @Nullable BlockState state,
                                        @Nullable BlockEntity blockEntity, IItemHandler delegate) {
        this.level = level;
        this.pos = pos.immutable();
        this.block = state != null ? state.getBlock()
                : (blockEntity != null ? blockEntity.getBlockState().getBlock()
                        : (level != null ? level.getBlockState(pos).getBlock() : null));
        this.blockEntity = blockEntity;
        this.delegate = delegate;
    }

    /** Wraps {@code delegate} while preserving whether it implements {@link IItemHandlerModifiable}. */
    public static IItemHandler wrap(Level level, BlockPos pos, @Nullable BlockState state,
                                    @Nullable BlockEntity blockEntity, IItemHandler delegate) {
        if (delegate instanceof BlockLockAwareItemHandler) {
            return delegate;
        }
        if (delegate instanceof IItemHandlerModifiable modifiable) {
            return new Modifiable(level, pos, state, blockEntity, modifiable);
        }
        return new BlockLockAwareItemHandler(level, pos, state, blockEntity, delegate);
    }

    protected boolean stale() {
        if (blockEntity != null) {
            if (blockEntity.isRemoved()) {
                return true;
            }
            return !level.isLoaded(pos) || level.getBlockEntity(pos) != blockEntity;
        }
        return !level.isLoaded(pos) || (block != null && !level.getBlockState(pos).is(block));
    }

    protected boolean blocks(LockAutomationPolicy.Operation operation) {
        return stale() || LockProtection.blocksAutomation(level, pos, operation);
    }

    protected boolean isLocked() {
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

        public Modifiable(Level level, BlockPos pos, @Nullable BlockState state,
                          @Nullable BlockEntity blockEntity, IItemHandlerModifiable delegate) {
            super(level, pos, state, blockEntity, delegate);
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
