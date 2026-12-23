package dev.otectus.mcacrime.locks;

import dev.otectus.mcacrime.block.entity.SafeBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Caches wrapped {@link BlockLockAwareItemHandler} capabilities per {@link BlockEntity} and side so
 * automation mods receive a stable {@link LazyOptional} whose invalidation follows the raw capability.
 */
public final class BlockLockItemHandlers {

    private static final int NULL_SIDE_INDEX = Direction.values().length;
    private static final Map<BlockEntity, CacheEntry[]> CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record CacheEntry(java.lang.ref.WeakReference<LazyOptional<IItemHandler>> original,
                              java.lang.ref.WeakReference<LazyOptional<IItemHandler>> wrapped) {
    }

    private BlockLockItemHandlers() {
    }

    public static <T> void wrapCapability(@Nullable BlockEntity be, @Nullable Capability<T> capability,
                                          @Nullable Direction side,
                                          CallbackInfoReturnable<LazyOptional<T>> cir) {
        if (be == null || be instanceof SafeBlockEntity
                || capability != ForgeCapabilities.ITEM_HANDLER
                || be.getLevel() == null || be.getLevel().isClientSide() || be.isRemoved()) {
            return;
        }
        LazyOptional<T> original = cir.getReturnValue();
        if (original == null || !original.isPresent()) {
            return;
        }
        Object resolved = original.resolve().orElse(null);
        if (!(resolved instanceof IItemHandler raw) || raw instanceof BlockLockAwareItemHandler) {
            return;
        }
        LazyOptional<IItemHandler> wrapped = resolveWrapper(be, side, raw, original);
        cir.setReturnValue(wrapped.cast());
    }

    private static LazyOptional<IItemHandler> resolveWrapper(BlockEntity be, @Nullable Direction side,
                                                             IItemHandler raw,
                                                             LazyOptional<?> original) {
        int index = side == null ? NULL_SIDE_INDEX : side.ordinal();
        LazyOptional<IItemHandler> created = null;
        synchronized (CACHE) {
            CacheEntry[] entries = CACHE.computeIfAbsent(be, ignored -> new CacheEntry[NULL_SIDE_INDEX + 1]);
            CacheEntry existing = entries[index];
            LazyOptional<IItemHandler> previous = existing == null ? null : existing.wrapped().get();
            if (previous != null && existing.original().get() == original && previous.isPresent()) return previous;
            if (previous != null) previous.invalidate();
            created = LazyOptional.of(() -> BlockLockAwareItemHandler.wrap(be, raw));
            entries[index] = new CacheEntry(new java.lang.ref.WeakReference<>(original.cast()),
                    new java.lang.ref.WeakReference<>(created));
        }
        var reference = new java.lang.ref.WeakReference<>(be);
        LazyOptional<IItemHandler> toInvalidate = created;
        original.addListener(ignored -> invalidate(reference.get(), index, toInvalidate));
        return created;
    }

    private static void invalidate(BlockEntity be, int index,
                                   LazyOptional<IItemHandler> wrapped) {
        synchronized (CACHE) {
            CacheEntry[] entries = CACHE.get(be);
            if (entries != null && entries[index] != null && entries[index].wrapped().get() == wrapped) {
                entries[index] = null;
            }
        }
        wrapped.invalidate();
    }
}
