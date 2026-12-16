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
        if (probe == null || min == null || max == null || bedFoot == null) {
            return Optional.empty();
        }
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        int floorY = bedFoot.getY();
        if (floorY < minY || floorY > maxY) {
            return Optional.empty();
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

        while (!queue.isEmpty() && interior.size() < 64) {
            BlockPos cur = queue.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = cur.relative(dir);
                if (next.getX() < minX || next.getX() > maxX || next.getZ() < minZ || next.getZ() > maxZ) {
                    continue;
                }
                if (Math.abs(next.getX() - footSeed.getX()) > 6 || Math.abs(next.getZ() - footSeed.getZ()) > 6) {
                    continue;
                }
                if (probe.test(Probe.Kind.PRISON_DOOR, next)) {
                    borderDoors.add(next);
                    continue;
                }
                if (!interior.contains(next) && probe.test(Probe.Kind.PASSABLE_FLOOR, next)) {
                    interior.add(next);
                    passableTiles.add(next);
                    queue.add(next);
                }
            }
        }

        if (borderDoors.isEmpty() || passableTiles.isEmpty()) {
            return Optional.empty();
        }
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
            return Optional.empty();
        }

        double centerX = sumX / interior.size();
        double centerZ = sumZ / interior.size();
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

        return Optional.of(new DiscoveredCell(stand, door,
                new BlockPos(cMinX, floorY, cMinZ), new BlockPos(cMaxX, cMaxY, cMaxZ)));
    }
}
