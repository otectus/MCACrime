package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Inclusive bounds checks usable before Minecraft registries have bootstrapped. */
final class JailBounds {
    private JailBounds() {}

    static boolean bounded(BlockPos min, BlockPos max, long limit) {
        long volume = 1;
        for (var axis : Direction.Axis.values()) {
            long length = (long) max.get(axis) - min.get(axis) + 1;
            if (length <= 0 || length > limit / volume) return false;
            volume *= length;
        }
        return true;
    }

    public static boolean overlaps(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        return aMin.getX() <= bMax.getX() && aMax.getX() >= bMin.getX() && aMin.getY() <= bMax.getY()
                && aMax.getY() >= bMin.getY() && aMin.getZ() <= bMax.getZ() && aMax.getZ() >= bMin.getZ();
    }

    /** Shares space, not just a party wall. Two buildings with one wall between them are still two buildings. */
    public static boolean conflicts(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        if (!overlaps(aMin, aMax, bMin, bMax)) return false;
        for (var axis : Direction.Axis.values()) {
            int a0 = aMin.get(axis), a1 = aMax.get(axis), b0 = bMin.get(axis), b1 = bMax.get(axis);
            if ((a1 == b0 || b1 == a0) && a1 > a0 && b1 > b0) return false;
        }
        return true;
    }

    /** At most one block of wall lies between the two volumes. */
    static boolean adjacent(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        return overlaps(aMin.offset(-2, -2, -2), aMax.offset(2, 2, 2), bMin, bMax);
    }
}
