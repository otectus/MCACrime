package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Generates and validates street-level walkable guard patrol waypoints inside an MCA village (0.8.1).
 *
 * <p>Avoids placing waypoints on building roofs, inside wells/water/lava, on fences/walls/campfires, or
 * inside sealed rooms. Falls back cleanly to perimeter points around the village center for small settlements.
 */
public final class PatrolPointFinder {

    private static final double MIN_SPACING_SQR = 100.0D; // 10 blocks
    private static final double RELAXED_SPACING_SQR = 25.0D; // 5 blocks
    private static final Set<String> CIVIC_PRIORITY = Set.of(
            "prison", "guardhouse", "armory", "town_hall", "inn", "tavern", "market", "library", "blacksmith", "church");

    public record Route(List<BlockPos> points, List<String> labels) {
    }

    private record Candidate(BlockPos anchor, String label, int priority) {
    }

    private PatrolPointFinder() {
    }

    /** Generates up to {@code count} validated street-level patrol points for {@code villageId}. */
    public static Route generateRoute(ServerLevel level, int villageId, long shiftSeed, int count) {
        if (level == null || count <= 0) {
            return new Route(List.of(), List.of());
        }
        Object village = McaHandles.village(level, villageId);
        BlockPos center = village == null ? null : McaHandles.villageCenter(village).orElse(null);

        List<BlockPos> points = new ArrayList<>();
        List<String> labels = new ArrayList<>();

        if (center != null) {
            BlockPos snapped = findWalkableNear(level, center.getX(), center.getZ(), center.getY(), 5);
            if (snapped != null) {
                points.add(snapped);
                labels.add("Village Center");
            }
        }

        if (village != null && points.size() < count) {
            List<McaHandles.BuildingView> buildings = new ArrayList<>(McaHandles.villageBuildings(village));
            // Rotate deterministically by shiftSeed within non-priority buildings so repeated shifts vary.
            Random rng = new Random(shiftSeed ^ (villageId * 31L));
            Collections.shuffle(buildings, rng);
            buildings.sort(Comparator.comparingInt(b -> priorityRank(b.type())));

            for (McaHandles.BuildingView building : buildings) {
                if (points.size() >= count) {
                    break;
                }
                BlockPos picked = pickBuildingApproach(level, building, villageId, points, MIN_SPACING_SQR);
                if (picked != null) {
                    points.add(picked);
                    labels.add(humanizeBuildingType(building.type()));
                }
            }
        }

        if (center != null && points.size() < count) {
            addPerimeterFallbacks(level, center, villageId, shiftSeed, count, points, labels, MIN_SPACING_SQR);
        }
        if (center != null && points.size() < Math.min(2, count)) {
            addPerimeterFallbacks(level, center, villageId, shiftSeed, count, points, labels, RELAXED_SPACING_SQR);
        }

        return new Route(List.copyOf(points), List.copyOf(labels));
    }

    @Nullable
    private static BlockPos pickBuildingApproach(ServerLevel level, McaHandles.BuildingView building, int villageId,
                                                 List<BlockPos> existing, double minSpacingSqr) {
        int midX = (building.min().getX() + building.max().getX()) / 2;
        int midZ = (building.min().getZ() + building.max().getZ()) / 2;
        int groundY = building.min().getY();

        // Sample exterior sides just outside the building walls rather than the building's roof center.
        List<BlockPos> approaches = List.of(
                new BlockPos(midX, groundY, building.max().getZ() + 2),
                new BlockPos(midX, groundY, building.min().getZ() - 2),
                new BlockPos(building.max().getX() + 2, groundY, midZ),
                new BlockPos(building.min().getX() - 2, groundY, midZ)
        );
        for (BlockPos probe : approaches) {
            if (!level.isLoaded(probe)) {
                continue;
            }
            BlockPos walkable = findWalkableNear(level, probe.getX(), probe.getZ(), probe.getY(), 3);
            if (walkable != null && !building.contains(walkable)
                    && farEnough(walkable, existing, minSpacingSqr)
                    && insideVillageIfKnown(level, walkable, villageId)) {
                return walkable;
            }
        }
        return null;
    }

    private static void addPerimeterFallbacks(ServerLevel level, BlockPos center, int villageId, long shiftSeed,
                                              int count, List<BlockPos> points, List<String> labels,
                                              double minSpacingSqr) {
        int[][] dirs = {
                {0, -1}, {1, -1}, {1, 0}, {1, 1},
                {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}
        };
        String[] dirNames = {
                "North Perimeter", "Northeast Perimeter", "East Perimeter", "Southeast Perimeter",
                "South Perimeter", "Southwest Perimeter", "West Perimeter", "Northwest Perimeter"
        };
        int offset = Math.floorMod((int) (shiftSeed ^ villageId), dirs.length);
        int[] radii = {14, 20, 26};
        for (int radius : radii) {
            for (int i = 0; i < dirs.length && points.size() < count; i++) {
                int idx = (i + offset) % dirs.length;
                int x = center.getX() + dirs[idx][0] * radius;
                int z = center.getZ() + dirs[idx][1] * radius;
                BlockPos probe = new BlockPos(x, center.getY(), z);
                if (!level.isLoaded(probe)) {
                    continue;
                }
                BlockPos walkable = findWalkableNear(level, x, z, center.getY(), 3);
                if (walkable != null && farEnough(walkable, points, minSpacingSqr)
                        && insideVillageIfKnown(level, walkable, villageId)) {
                    points.add(walkable);
                    labels.add(dirNames[idx]);
                }
            }
        }
    }

    private static boolean insideVillageIfKnown(ServerLevel level, BlockPos pos, int villageId) {
        var found = McaHandles.villageAt(level, pos);
        return found.isEmpty() || found.getAsInt() == villageId;
    }

    private static boolean farEnough(BlockPos candidate, List<BlockPos> existing, double minDistSqr) {
        for (BlockPos other : existing) {
            double dx = candidate.getX() - other.getX();
            double dz = candidate.getZ() - other.getZ();
            if (dx * dx + dz * dz < minDistSqr) {
                return false;
            }
        }
        return true;
    }

    /** Finds a walkable surface tile near {@code (x, preferredY, z)} without landing on high roofs or water. */
    @Nullable
    public static BlockPos findWalkableNear(ServerLevel level, int x, int z, int preferredY, int maxRadius) {
        for (int r = 0; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int px = x + dx;
                    int pz = z + dz;
                    BlockPos columnProbe = new BlockPos(px, preferredY, pz);
                    if (!level.isLoaded(columnProbe)) {
                        continue;
                    }
                    BlockPos local = scanVerticalNear(level, px, pz, preferredY);
                    if (local != null) {
                        return local;
                    }
                }
            }
        }
        BlockPos probe = new BlockPos(x, preferredY, z);
        if (level.isLoaded(probe) && !level.dimensionType().hasCeiling()) {
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (Math.abs(surfaceY - preferredY) <= 24) {
                BlockPos surface = new BlockPos(x, surfaceY, z);
                if (isWalkableSpot(level, surface)) {
                    return surface;
                }
            }
        }
        return null;
    }

    @Nullable
    private static BlockPos scanVerticalNear(ServerLevel level, int x, int z, int preferredY) {
        int minY = level.getMinBuildHeight() + 1;
        int maxY = level.dimensionType().hasCeiling()
                ? Math.min(level.getMaxBuildHeight() - 2, level.dimensionType().logicalHeight() - 3)
                : level.getMaxBuildHeight() - 2;
        int[] offsets = {0, 1, -1, 2, -2, 3, -3, 4, -4, 5, 6, -5, -6, 7, 8, -7, -8};
        for (int dy : offsets) {
            int y = preferredY + dy;
            if (y < minY || y > maxY) {
                continue;
            }
            BlockPos candidate = new BlockPos(x, y, z);
            if (isWalkableSpot(level, candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** If a waypoint sits in a newly loaded chunk and is no longer walkable, snap it to a safe spot nearby. */
    public static BlockPos resnapIfNeeded(ServerLevel level, BlockPos current) {
        if (level == null || current == null || !level.isLoaded(current) || isWalkableSpot(level, current)) {
            return current;
        }
        BlockPos safer = findWalkableNear(level, current.getX(), current.getZ(), current.getY(), 4);
        return safer != null ? safer : current;
    }

    /** True when {@code feetPos} has solid safe footing below and two empty fluid-free blocks for a player. */
    public static boolean isWalkableSpot(BlockGetter level, BlockPos feetPos) {
        if (level == null || feetPos == null) {
            return false;
        }
        BlockPos below = feetPos.below();
        BlockPos head = feetPos.above();
        BlockState floor = level.getBlockState(below);
        if (!floor.getFluidState().isEmpty() || !floor.isFaceSturdy(level, below, Direction.UP)) {
            return false;
        }
        if (isHazardOrObstacleFloor(floor)) {
            return false;
        }
        return isPassable(level, feetPos) && isPassable(level, head);
    }

    private static boolean isHazardOrObstacleFloor(BlockState state) {
        if (state.is(BlockTags.FENCES) || state.is(BlockTags.WALLS) || state.is(BlockTags.CAMPFIRES)
                || state.is(BlockTags.FIRE) || state.is(BlockTags.LEAVES)) {
            return true;
        }
        var block = state.getBlock();
        return block instanceof CactusBlock
                || block instanceof CampfireBlock
                || block instanceof MagmaBlock
                || block instanceof SweetBerryBushBlock
                || block instanceof PowderSnowBlock;
    }

    private static boolean isPassable(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
    }

    /** Short compass direction (N, NE, E, SE, S, SW, W, NW) from {@code from} to {@code to}. */
    public static String cardinalDirection(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (dx * dx + dz * dz < 1.0D) {
            return "•";
        }
        // In Minecraft: +X = East, -X = West, +Z = South, -Z = North
        double angle = Math.toDegrees(Math.atan2(dx, -dz));
        if (angle < 0.0D) {
            angle += 360.0D;
        }
        int sector = (int) Math.round(angle / 45.0D) % 8;
        return switch (sector) {
            case 0 -> "N";
            case 1 -> "NE";
            case 2 -> "E";
            case 3 -> "SE";
            case 4 -> "S";
            case 5 -> "SW";
            case 6 -> "W";
            default -> "NW";
        };
    }

    public static String humanizeBuildingType(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "Building";
        }
        String clean = raw.trim().replace('_', ' ').replace('-', ' ');
        String[] parts = clean.split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(part.substring(0, 1).toUpperCase(Locale.ROOT));
            if (part.length() > 1) {
                out.append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return out.isEmpty() ? "Building" : out.toString();
    }

    private static int priorityRank(@Nullable String type) {
        if (type == null) {
            return 2;
        }
        String lower = type.toLowerCase(Locale.ROOT);
        if (CIVIC_PRIORITY.contains(lower)) {
            return 0;
        }
        return "house".equals(lower) ? 2 : 1;
    }
}
