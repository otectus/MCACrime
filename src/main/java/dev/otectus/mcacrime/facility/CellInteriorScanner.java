package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

/**
 * Pure BFS cell interior scanner for permanent-jail registration. Decoupled from Minecraft
 * registry initialization so unit tests can verify multi-block room discovery headlessly.
 */
public final class CellInteriorScanner {

    private CellInteriorScanner() {
    }

    @FunctionalInterface
    public interface Probe {
        enum Kind { PASSABLE_FLOOR, CEILING_CLEAR, PRISON_DOOR }
        boolean test(Kind kind, BlockPos pos);
    }

    public record DiscoveredCell(BlockPos stand, BlockPos door, BlockPos min, BlockPos max) {
    }

    /**
     * Bounded flood-fill from a bed's foot &amp; head inside {@code [min..max]}, stopping at walls
     * and prison doors. Computes the cell's interior bounds and chooses a clear standing spot
     * inside the cell (preferring the interior centroid away from the door threshold).
     */
    public static Optional<DiscoveredCell> discoverCellInterior(Probe probe, BlockPos min, BlockPos max,
                                                                BlockPos bedFoot, @Nullable BlockPos bedHead) {
        return discoverCellInterior(probe, min, max, bedFoot, bedHead, Set.of());
    }

    static Optional<DiscoveredCell> discoverCellInterior(Probe probe, BlockPos min, BlockPos max,
                                                        BlockPos bedFoot, @Nullable BlockPos bedHead,
                                                        Set<BlockPos> assignedStands) {
        return Optional.ofNullable(inspect(probe, min, max, bedFoot, bedHead, assignedStands).cell());
    }

    /** Why a bed does not make a cell. */
    public enum Failure { NONE, OUTSIDE, OPEN_ROOM, TOO_LARGE, NO_DOOR, NO_STAND, LOW_CEILING }

    /** The cell, or the first thing that stopped it being one and where that is. */
    public record Inspection(@Nullable DiscoveredCell cell, Failure failure, @Nullable BlockPos at) {
        private static Inspection refuse(Failure failure, @Nullable BlockPos at) {
            return new Inspection(null, failure, at == null ? null : at.immutable());
        }
    }

    /**
     * The interior never leaves {@code [min..max]}. A door may sit one block outside it, because MCA 7.8 measures a
     * room by its floor while older builds include the walls.
     */
    static Inspection inspect(Probe probe, BlockPos min, BlockPos max, BlockPos bedFoot,
                              @Nullable BlockPos bedHead, Set<BlockPos> assignedStands) {
        if (probe == null || min == null || max == null || bedFoot == null) {
            return Inspection.refuse(Failure.OUTSIDE, bedFoot);
        }
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        int floorY = bedFoot.getY();
        if (floorY < minY || floorY > maxY) {
            return Inspection.refuse(Failure.OUTSIDE, bedFoot);
        }

        Set<BlockPos> interior = new LinkedHashSet<>();
        Set<BlockPos> passableTiles = new LinkedHashSet<>();
        Set<BlockPos> borderDoors = new LinkedHashSet<>();
        Queue<BlockPos> queue = new ArrayDeque<>();

        BlockPos footSeed = bedFoot.immutable();
        interior.add(footSeed);
        queue.add(footSeed);
        if (bedHead != null && bedHead.getY() == floorY
                && bedHead.getX() >= minX && bedHead.getX() <= maxX
                && bedHead.getZ() >= minZ && bedHead.getZ() <= maxZ) {
            BlockPos headSeed = bedHead.immutable();
            interior.add(headSeed);
            queue.add(headSeed);
        }

        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = cur.relative(dir);
                if (probe.test(Probe.Kind.PRISON_DOOR, next)) {
                    borderDoors.add(next);
                    continue;
                }
                // A scan limit is never a wall. Reject a truncated walkable component.
                if (next.getX() < minX || next.getX() > maxX || next.getZ() < minZ || next.getZ() > maxZ
                        || Math.abs(next.getX() - footSeed.getX()) > 6 || Math.abs(next.getZ() - footSeed.getZ()) > 6) {
                    if (probe.test(Probe.Kind.PASSABLE_FLOOR, next)) return Inspection.refuse(Failure.OPEN_ROOM, next);
                    continue;
                }
                if (!interior.contains(next) && probe.test(Probe.Kind.PASSABLE_FLOOR, next)) {
                    if (interior.size() >= 64) return Inspection.refuse(Failure.TOO_LARGE, next);
                    interior.add(next);
                    passableTiles.add(next);
                    queue.add(next);
                }
            }
        }

        if (borderDoors.isEmpty()) return Inspection.refuse(Failure.NO_DOOR, footSeed);
        if (passableTiles.isEmpty()) return Inspection.refuse(Failure.NO_STAND, footSeed);
        BlockPos door = borderDoors.stream()
                .min(Comparator.comparingInt((BlockPos d) -> d.distManhattan(footSeed))
                        .thenComparingInt(BlockPos::getX)
                        .thenComparingInt(BlockPos::getZ))
                .orElseThrow();

        int cMinX = Integer.MAX_VALUE;
        int cMinZ = Integer.MAX_VALUE;
        int cMaxX = Integer.MIN_VALUE;
        int cMaxZ = Integer.MIN_VALUE;
        double sumX = 0.0D;
        double sumZ = 0.0D;
        for (BlockPos p : interior) {
            cMinX = Math.min(cMinX, p.getX());
            cMinZ = Math.min(cMinZ, p.getZ());
            cMaxX = Math.max(cMaxX, p.getX());
            cMaxZ = Math.max(cMaxZ, p.getZ());
            sumX += p.getX();
            sumZ += p.getZ();
        }
        int cMaxY = Math.min(maxY, floorY + 1);
        if (floorY + 2 <= maxY
                && passableTiles.stream().anyMatch(p -> probe.test(Probe.Kind.CEILING_CLEAR, p.above(2)))) {
            cMaxY = floorY + 2;
        }
        if (cMaxY < floorY + 1) {
            return Inspection.refuse(Failure.LOW_CEILING, footSeed.above());
        }

        double centerX = sumX / interior.size();
        double centerZ = sumZ / interior.size();
        // Reserved stands are walkable, but cannot be assigned to a second bed.
        passableTiles.removeAll(assignedStands);
        if (passableTiles.isEmpty()) return Inspection.refuse(Failure.NO_STAND, footSeed);
        List<BlockPos> preferred = passableTiles.stream()
                .filter(p -> p.distManhattan(door) > 1)
                .toList();
        List<BlockPos> standPool = preferred.isEmpty() ? List.copyOf(passableTiles) : preferred;
        BlockPos stand = standPool.stream()
                .min(Comparator.comparingDouble((BlockPos p) -> {
                    double dx = p.getX() - centerX;
                    double dz = p.getZ() - centerZ;
                    return dx * dx + dz * dz;
                }).thenComparing(Comparator.comparingInt((BlockPos p) -> p.distManhattan(door)).reversed())
                        .thenComparingInt(BlockPos::getX)
                        .thenComparingInt(BlockPos::getZ))
                .orElseThrow();

        return new Inspection(new DiscoveredCell(stand, door,
                new BlockPos(cMinX, floorY, cMinZ), new BlockPos(cMaxX, cMaxY, cMaxZ)), Failure.NONE, null);
    }
}
