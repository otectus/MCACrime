package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.Optional;

/**
 * Where it is safe to put somebody the game is moving against their will (0.6.0).
 *
 * <p>Custody teleports had two destination rules and both were guesses. "One block above the anchor"
 * was used whenever the anchor's chunk was not loaded, which is to say whenever the server knew least
 * about what was there — inside a wall, in lava, or a hundred blocks up. The loaded path was better but
 * only asked whether three blocks were air, so a prisoner could be dropped into a campfire, a cactus,
 * powder snow, or standing water, none of which is air and all of which are survivable-looking right up
 * until the sentence starts.
 *
 * <p>The rules are stated over a {@link BlockProbe} rather than a level, which is what makes them
 * assertable. Every one of them is a reason somebody has actually been hurt by a teleport, and a test
 * that can fail exactly one probe at a time is the only way to know each is still being asked.
 */
public final class SafeCustodyDestination {

    private SafeCustodyDestination() {
    }

    /**
     * One yes/no question about one position.
     *
     * <p>A single method with a {@link Check} rather than six methods, so the whole probe is a lambda
     * and a test can refuse exactly one check while passing the rest.
     */
    @FunctionalInterface
    public interface BlockProbe {

        /** The questions asked of a candidate. Every one must answer true. */
        enum Check {
            /** The chunk is loaded, so what is here is actually known rather than assumed. */
            LOADED,
            /** The block here has an empty collision shape: a body fits without being crushed. */
            PASSABLE,
            /** The block below has a collision shape to stand on. */
            SUPPORTED,
            /** Nothing here burns, stings, freezes or drowns. */
            SAFE,
            /** Inside the world border, so the destination is somewhere the player may legally be. */
            IN_BORDER,
            /** No other player is already standing here. */
            UNOCCUPIED
        }

        boolean test(Check check, BlockPos pos);
    }

    /**
     * Whether a body can stand at {@code feet} without being hurt by the arrival.
     *
     * <p>The head position is checked as thoroughly as the feet, because a two-block gap whose upper
     * block is lava is not a gap.
     */
    public static boolean isSafeStand(BlockProbe probe, BlockPos feet) {
        return isStructurallySafeStand(probe, feet) && probe.test(BlockProbe.Check.UNOCCUPIED, feet);
    }

    /**
     * Structural standability check (loaded, in world border, 2-high passable, supported, non-hazardous)
     * ignoring temporary occupancy so an already-seated prisoner never marks their own cell damaged.
     */
    public static boolean isStructurallySafeStand(BlockProbe probe, BlockPos feet) {
        if (probe == null || feet == null) {
            return false;
        }
        BlockPos head = feet.above();
        return probe.test(BlockProbe.Check.LOADED, feet)
                && probe.test(BlockProbe.Check.LOADED, head)
                && probe.test(BlockProbe.Check.IN_BORDER, feet)
                && probe.test(BlockProbe.Check.PASSABLE, feet)
                && probe.test(BlockProbe.Check.PASSABLE, head)
                && probe.test(BlockProbe.Check.SUPPORTED, feet)
                && probe.test(BlockProbe.Check.SAFE, feet)
                && probe.test(BlockProbe.Check.SAFE, head);
    }

    /** Live structural standability check ignoring entity occupancy. */
    public static boolean isStructurallySafeStand(ServerLevel level, BlockPos feet) {
        return level != null && isStructurallySafeStand(probe(level), feet);
    }

    /**
     * Nearest structurally safe stand within {@code searchRadius} blocks vertically of {@code anchor},
     * ignoring entity occupancy.
     */
    public static Optional<BlockPos> validateStructural(BlockProbe probe, BlockPos anchor, int searchRadius) {
        if (probe == null || anchor == null) {
            return Optional.empty();
        }
        if (isStructurallySafeStand(probe, anchor)) {
            return Optional.of(anchor);
        }
        for (int dy = 1; dy <= Math.max(0, searchRadius); dy++) {
            BlockPos up = anchor.above(dy);
            if (isStructurallySafeStand(probe, up)) {
                return Optional.of(up);
            }
            BlockPos down = anchor.below(dy);
            if (isStructurallySafeStand(probe, down)) {
                return Optional.of(down);
            }
        }
        return Optional.empty();
    }

    /** Live structural validation ignoring entity occupancy. */
    public static Optional<BlockPos> validateStructural(ServerLevel level, BlockPos anchor, int searchRadius) {
        return level == null ? Optional.empty() : validateStructural(probe(level), anchor, searchRadius);
    }

    /**
     * True when at least one position inside the inclusive box {@code [min..max]} is structurally safe
     * to stand on (checked at {@code preferred} first), ignoring temporary entity occupancy.
     */
    public static boolean hasStructurallySafeStandInBox(BlockProbe probe, BlockPos min, BlockPos max,
                                                        @javax.annotation.Nullable BlockPos preferred) {
        if (probe == null || min == null || max == null) {
            return false;
        }
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        AABB boxAabb = new AABB(minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1);
        if (preferred != null && inInclusiveBox(preferred, minX, minY, minZ, maxX, maxY, maxZ)
                && enclosedIn(boxAabb, standingBox(preferred))
                && isStructurallySafeStand(probe, preferred)) {
            return true;
        }
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos cand = new BlockPos(x, y, z);
                    if (enclosedIn(boxAabb, standingBox(cand)) && isStructurallySafeStand(probe, cand)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Live box-interior structural check ignoring entity occupancy. */
    public static boolean hasStructurallySafeStandInBox(ServerLevel level, BlockPos min, BlockPos max,
                                                        @javax.annotation.Nullable BlockPos preferred) {
        return level != null && hasStructurallySafeStandInBox(probe(level), min, max, preferred);
    }

    private static boolean inInclusiveBox(BlockPos pos, int minX, int minY, int minZ,
                                          int maxX, int maxY, int maxZ) {
        return pos.getX() >= minX && pos.getX() <= maxX
                && pos.getY() >= minY && pos.getY() <= maxY
                && pos.getZ() >= minZ && pos.getZ() <= maxZ;
    }

    /**
     * The nearest safe stand within {@code searchRadius} blocks vertically of {@code anchor}.
     *
     * <p>Searched outwards from the anchor, alternating up and down, so the first answer is the closest
     * one: a prisoner moved as little as possible is a prisoner who ends up where the sentence meant
     * them to be. Empty means there is nowhere safe, and every caller treats that as a refusal rather
     * than as permission to fall back on a guess.
     */
    public static Optional<BlockPos> validate(BlockProbe probe, BlockPos anchor, int searchRadius) {
        if (probe == null || anchor == null) {
            return Optional.empty();
        }
        if (isSafeStand(probe, anchor)) {
            return Optional.of(anchor);
        }
        for (int dy = 1; dy <= Math.max(0, searchRadius); dy++) {
            BlockPos up = anchor.above(dy);
            if (isSafeStand(probe, up)) {
                return Optional.of(up);
            }
            BlockPos down = anchor.below(dy);
            if (isSafeStand(probe, down)) {
                return Optional.of(down);
            }
        }
        return Optional.empty();
    }

    /** The same search against a live level. */
    public static Optional<BlockPos> validate(ServerLevel level, BlockPos anchor, int searchRadius) {
        return level == null ? Optional.empty() : validate(probe(level), anchor, searchRadius);
    }

    public static final double PLAYER_HALF_WIDTH = 0.3D;
    public static final double PLAYER_HEIGHT = 1.8D;
    private static final double BOUNDS_EPSILON = 1.0E-4D;

    /** The arriving prisoner may already occupy the anchor; other players still block it. */
    public static Optional<BlockPos> validate(ServerLevel level, BlockPos anchor, int searchRadius,
                                              Player arriving) {
        return level == null ? Optional.empty() : validate(probe(level, arriving), anchor, searchRadius);
    }

    /** Full standing collision box of an adult player centered on {@code feet}. */
    public static AABB standingBox(BlockPos feet) {
        return new AABB(
                feet.getX() + 0.5D - PLAYER_HALF_WIDTH,
                feet.getY(),
                feet.getZ() + 0.5D - PLAYER_HALF_WIDTH,
                feet.getX() + 0.5D + PLAYER_HALF_WIDTH,
                feet.getY() + PLAYER_HEIGHT,
                feet.getZ() + 0.5D + PLAYER_HALF_WIDTH);
    }

    /** True when {@code inner} fits completely inside {@code outer} within floating-point epsilon. */
    public static boolean enclosedIn(@javax.annotation.Nullable AABB outer,
                                     @javax.annotation.Nullable AABB inner) {
        if (outer == null || inner == null) {
            return false;
        }
        return inner.minX >= outer.minX - BOUNDS_EPSILON
                && inner.maxX <= outer.maxX + BOUNDS_EPSILON
                && inner.minY >= outer.minY - BOUNDS_EPSILON
                && inner.maxY <= outer.maxY + BOUNDS_EPSILON
                && inner.minZ >= outer.minZ - BOUNDS_EPSILON
                && inner.maxZ <= outer.maxZ + BOUNDS_EPSILON;
    }

    /** Resolves a safe standing position strictly inside a box interior (pure probe). */
    public static Optional<BlockPos> resolveInterior(BlockProbe probe, BlockPos floorCenter,
                                                     int interiorRadius, int interiorHeight) {
        return resolveInterior(probe, floorCenter, interiorRadius, interiorHeight, feet -> true);
    }

    /**
     * The interior search itself: the centre column first, then outward ring by ring, each column from the floor
     * up, accepting only a stand whose whole standing box is inside the interior and that {@code bodyClear} also
     * accepts. The live resolver supplies the collision and occupancy check; tests supply none.
     */
    static Optional<BlockPos> resolveInterior(BlockProbe probe, BlockPos floorCenter, int interiorRadius,
                                              int interiorHeight, java.util.function.Predicate<BlockPos> bodyClear) {
        if (floorCenter == null || interiorRadius < 0 || interiorHeight < 2) {
            return Optional.empty();
        }
        AABB interior = new AABB(
                floorCenter.getX() - interiorRadius,
                floorCenter.getY(),
                floorCenter.getZ() - interiorRadius,
                floorCenter.getX() + interiorRadius + 1,
                floorCenter.getY() + interiorHeight,
                floorCenter.getZ() + interiorRadius + 1);
        int maxDy = Math.max(0, interiorHeight - 2);
        for (int ring = 0; ring <= interiorRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    for (int dy = 0; dy <= maxDy; dy++) {
                        BlockPos cand = floorCenter.offset(dx, dy, dz);
                        if (enclosedIn(interior, standingBox(cand)) && isSafeStand(probe, cand)
                                && bodyClear.test(cand)) {
                            return Optional.of(cand);
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** Resolves a safe standing position bounded inside {@code regionAnchor ± regionRadius} (pure probe). */
    public static Optional<BlockPos> resolveWithinRegion(BlockProbe probe, BlockPos regionAnchor,
                                                         int regionRadius, BlockPos preferred) {
        return resolveWithinRegion(probe, regionAnchor, regionRadius, preferred, feet -> true);
    }

    /**
     * The region search itself: the preferred column (level, one down, one up) first, then the region ring by ring
     * from its anchor, accepting only a stand whose whole standing box is inside the region and that
     * {@code bodyClear} also accepts. Never wider than the region, so a cell's roof or the ground outside its walls
     * is never a destination.
     */
    static Optional<BlockPos> resolveWithinRegion(BlockProbe probe, BlockPos regionAnchor, int regionRadius,
                                                  BlockPos preferred,
                                                  java.util.function.Predicate<BlockPos> bodyClear) {
        if (regionAnchor == null) {
            return Optional.empty();
        }
        BlockPos base = preferred == null ? regionAnchor : preferred;
        int radius = Math.max(0, regionRadius);
        BlockPos ra = regionAnchor;
        AABB regionBox = new AABB(
                ra.getX() - radius, ra.getY() - radius, ra.getZ() - radius,
                ra.getX() + radius + 1, ra.getY() + radius + 1, ra.getZ() + radius + 1);
        int[] dyOrder = new int[] { 0, -1, 1 };
        for (int dy : dyOrder) {
            BlockPos cand = base.offset(0, dy, 0);
            if (inHorizontalAndVerticalRegion(ra, radius, cand)
                    && enclosedIn(regionBox, standingBox(cand))
                    && isSafeStand(probe, cand) && bodyClear.test(cand)) {
                return Optional.of(cand);
            }
        }
        for (int dy : dyOrder) {
            for (int ring = 0; ring <= radius; ring++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                            continue;
                        }
                        BlockPos cand = ra.offset(dx, dy, dz);
                        if (inHorizontalAndVerticalRegion(ra, radius, cand)
                                && enclosedIn(regionBox, standingBox(cand))
                                && isSafeStand(probe, cand) && bodyClear.test(cand)) {
                            return Optional.of(cand);
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean inHorizontalAndVerticalRegion(BlockPos anchor, int radius, BlockPos cand) {
        return Math.abs(cand.getX() - anchor.getX()) <= radius
                && Math.abs(cand.getZ() - anchor.getZ()) <= radius
                && cand.getY() >= anchor.getY() - radius
                && cand.getY() + 1 <= anchor.getY() + radius;
    }

    /** Live interior stand inside a generated temporary holding cell, checking the full collision box. */
    public static Optional<BlockPos> resolveHoldingCellInterior(
            ServerLevel level, HoldingCell cell, @javax.annotation.Nullable net.minecraft.world.entity.Entity arriving) {
        if (level == null || cell == null) {
            return Optional.empty();
        }
        BlockProbe p = arriving instanceof Player pl ? probe(level, pl) : probe(level);
        return resolveInterior(p, cell.anchor(), CellBlueprint.INTERIOR_RADIUS, CellBlueprint.INTERIOR_HEIGHT,
                feet -> bodyClear(level, feet, arriving));
    }

    /** Live bounded stand inside a permanent or manual jail region, checking the full collision box. */
    public static Optional<BlockPos> resolveRegionDestination(
            ServerLevel level, BlockPos regionAnchor, int regionRadius, BlockPos preferred,
            @javax.annotation.Nullable net.minecraft.world.entity.Entity arriving) {
        if (level == null || regionAnchor == null) {
            return Optional.empty();
        }
        BlockProbe p = arriving instanceof Player pl ? probe(level, pl) : probe(level);
        return resolveWithinRegion(p, regionAnchor, regionRadius, preferred,
                feet -> bodyClear(level, feet, arriving));
    }

    /** Resolves a safe standing position strictly inside inclusive box {@code [min..max]} (pure probe). */
    public static Optional<BlockPos> resolveBoxInterior(BlockProbe probe, BlockPos min, BlockPos max,
                                                         @javax.annotation.Nullable BlockPos preferred) {
        return resolveBoxInterior(probe, min, max, preferred, feet -> true);
    }

    /**
     * Resolves a safe standing position strictly inside {@code [min..max]}, preferring {@code preferred}
     * (if inside the box), then floor-level tiles outward from it so a prisoner never lands on a roof,
     * corridor, or adjacent cell.
     */
    static Optional<BlockPos> resolveBoxInterior(BlockProbe probe, BlockPos min, BlockPos max,
                                                 @javax.annotation.Nullable BlockPos preferred,
                                                 java.util.function.Predicate<BlockPos> bodyClear) {
        if (probe == null || min == null || max == null) {
            return Optional.empty();
        }
        int minX = Math.min(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxX = Math.max(min.getX(), max.getX());
        int maxY = Math.max(min.getY(), max.getY());
        int maxZ = Math.max(min.getZ(), max.getZ());
        AABB boxAabb = new AABB(minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1);
        if (preferred != null && inInclusiveBox(preferred, minX, minY, minZ, maxX, maxY, maxZ)
                && enclosedIn(boxAabb, standingBox(preferred))
                && isSafeStand(probe, preferred) && bodyClear.test(preferred)) {
            return Optional.of(preferred.immutable());
        }
        BlockPos ref = preferred != null && inInclusiveBox(preferred, minX, minY, minZ, maxX, maxY, maxZ)
                ? preferred
                : new BlockPos((minX + maxX) / 2, minY, (minZ + maxZ) / 2);
        int refY = ref.getY();
        java.util.List<BlockPos> candidates = new java.util.ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos cand = new BlockPos(x, y, z);
                    if (enclosedIn(boxAabb, standingBox(cand))) {
                        candidates.add(cand);
                    }
                }
            }
        }
        candidates.sort(java.util.Comparator
                .comparingInt((BlockPos p) -> Math.abs(p.getY() - refY))
                .thenComparingDouble(p -> p.distSqr(ref))
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ));
        for (BlockPos cand : candidates) {
            if (isSafeStand(probe, cand) && bodyClear.test(cand)) {
                return Optional.of(cand);
            }
        }
        return Optional.empty();
    }

    /** Live bounded stand strictly inside a permanent cell's interior box {@code [min..max]}. */
    public static Optional<BlockPos> resolveBoxInterior(
            ServerLevel level, BlockPos min, BlockPos max, @javax.annotation.Nullable BlockPos preferred,
            @javax.annotation.Nullable net.minecraft.world.entity.Entity arriving) {
        if (level == null || min == null || max == null) {
            return Optional.empty();
        }
        BlockProbe p = arriving instanceof Player pl ? probe(level, pl) : probe(level);
        return resolveBoxInterior(p, min, max, preferred, feet -> bodyClear(level, feet, arriving));
    }

    /** No block collision and no other living body in the standing box at {@code feet}. */
    private static boolean bodyClear(ServerLevel level, BlockPos feet,
                                     @javax.annotation.Nullable net.minecraft.world.entity.Entity arriving) {
        AABB body = standingBox(feet);
        if (!level.noCollision(arriving, body)) {
            return false;
        }
        return level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, body,
                e -> e != arriving && e.isAlive() && !e.isSpectator()).isEmpty();
    }

    /** Whether one position in a live level is safe to stand in. */
    public static boolean isSafeStand(ServerLevel level, BlockPos feet) {
        return level != null && isSafeStand(probe(level), feet);
    }

    /**
     * The level binding.
     *
     * <p>Collision shape rather than {@code isAir}: a torch, a sign and a patch of grass are all not
     * air and all perfectly fine to stand in, and refusing them would send prisoners hunting for a spot
     * in the middle of any decorated village. A throwing probe answers false — a destination this code
     * cannot inspect is not a destination it may use.
     */
    /** Live structural probe ignoring entity occupancy. */
    public static BlockProbe structuralProbe(ServerLevel level) {
        if (level == null) {
            return (check, pos) -> false;
        }
        BlockProbe base = probe(level);
        return (check, pos) -> check == BlockProbe.Check.UNOCCUPIED || base.test(check, pos);
    }

    private static BlockProbe probe(ServerLevel level) {
        return probe(level, null);
    }

    private static BlockProbe probe(ServerLevel level, Player arriving) {
        return (check, pos) -> {
            try {
                if (level.isOutsideBuildHeight(pos)) {
                    return false;
                }
                return switch (check) {
                    case LOADED -> level.isLoaded(pos);
                    case IN_BORDER -> level.getWorldBorder().isWithinBounds(pos);
                    case PASSABLE -> level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
                    case SUPPORTED -> !level.getBlockState(pos.below())
                            .getCollisionShape(level, pos.below()).isEmpty()
                            && !hazardous(level.getBlockState(pos.below()));
                    case SAFE -> !hazardous(level.getBlockState(pos)) && level.getFluidState(pos).isEmpty();
                    case UNOCCUPIED -> level.getEntitiesOfClass(Player.class, new AABB(pos),
                            occupant -> occupant != arriving && !occupant.isSpectator()).isEmpty();
                };
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA: Crime could not probe {} for {}; treating it as unsafe", pos, check, t);
                return false;
            }
        };
    }

    /** Blocks that hurt whatever is standing in or on them. */
    public static boolean isHazardous(BlockState state) {
        return state != null && (state.is(BlockTags.FIRE)
                || state.is(BlockTags.CAMPFIRES)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.SWEET_BERRY_BUSH));
    }

    private static boolean hazardous(BlockState state) {
        return isHazardous(state);
    }
}
