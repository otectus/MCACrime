package dev.otectus.mcacrime.mixin.locks;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/**
 * Selects Locks Reforged's lock-picking menu for {@link LocksPickMixinPlugin}, which verifies its layout from the
 * raw bytes and instruments it; this class merges nothing itself. The target is a dotted string, so no Locks
 * Reforged type reaches this mod's constant pool, and {@code @Pseudo} keeps an install without the mod silent.
 */
@Pseudo
@Mixin(targets = "melonslise.locks.common.container.LockPickingContainer", remap = false)
public abstract class LockPickingMarker {
}
