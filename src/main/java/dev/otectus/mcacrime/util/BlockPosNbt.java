package dev.otectus.mcacrime.util;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

/**
 * Block positions in saved data, in the 1.20.1 compound {@code X/Y/Z} shape (0.8.0 review stores).
 *
 * <p>1.21.1's {@code NbtUtils.writeBlockPos} emits an {@code IntArrayTag} and its reader no longer accepts the
 * compound. The review's stores (permanent jails, guard tasks, NPC crime episodes, evidence) are written in the shape
 * the Forge build writes, as {@code memory/CrimeObservation} already is, so a store means the same thing in both
 * trees; the reader accepts the int-array shape too.
 */
public final class BlockPosNbt {

    private BlockPosNbt() {
    }

    public static CompoundTag write(BlockPos pos) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("X", pos.getX());
        tag.putInt("Y", pos.getY());
        tag.putInt("Z", pos.getZ());
        return tag;
    }

    /** A position written by {@link #write}; the origin for anything else. */
    public static BlockPos read(CompoundTag tag) {
        return new BlockPos(tag.getInt("X"), tag.getInt("Y"), tag.getInt("Z"));
    }

    /** The position under {@code key}, in either shape; the origin when it is missing. */
    public static BlockPos read(CompoundTag parent, String key) {
        if (parent.contains(key, Tag.TAG_COMPOUND)) {
            return read(parent.getCompound(key));
        }
        return NbtUtils.readBlockPos(parent, key).orElse(BlockPos.ZERO);
    }
}
