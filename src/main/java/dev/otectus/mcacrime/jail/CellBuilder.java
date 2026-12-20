package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.CellDoorBlock;
import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.entity.PadlockEntity;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;

import org.jetbrains.annotations.Nullable;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds and removes {@link HoldingCell}s — the physical half of an arrest.
 *
 * <p>This is the only code in the mod that places blocks, and it exists for one reason: before it,
 * surrendering to a guard could not put anybody anywhere. {@code JailService.jail} refuses outright
 * when no anchor can be resolved, anchors come only from {@code /crime assignjail} or a config
 * coordinate that ships disabled, so on any server where an operator had not hand-built a jail an
 * arrest had nowhere to go and surrender quietly became a Heat discount.
 *
 * <p>What it builds is the prison set's own cell: a reinforced-stone floor and roof, four
 * reinforced-stone pillars, reinforced bars between them, a lamp overhead and, in the middle of the
 * wall facing the arrest, a cell door held shut by a padlock the mod hangs itself. The padlock is the
 * one intended way out. Pick it -- from outside, or through the door from inside -- and the door
 * swings open; walk out, and {@code JailConfine} treats that as an escape and takes the cell down.
 *
 * <h2>Rules it holds to</h2>
 * <ul>
 *   <li><b>It only builds where nothing was.</b> The footprint must be air, replaceable foliage, or
 *       plain terrain. One block that could have been placed by a player, one block entity, one fluid,
 *       and the site is rejected — a jail that eats a player's house is worse than an arrest that
 *       fails to find anywhere to put them.</li>
 *   <li><b>It only builds in loaded chunks.</b> Force-loading terrain to raise a cage would make one
 *       player's arrest a server-wide cost.</li>
 *   <li><b>Everything it replaces is recorded.</b> Release restores the exact prior {@link BlockState}
 *       of every block, so the world goes back to what it was rather than keeping a cage standing in a
 *       field. The snapshot is persisted, so a restart mid-sentence cannot orphan a cell.</li>
 *   <li><b>The padlock is never loot.</b> It is generated, so it drops nothing whatever takes it off,
 *       and it comes down with the cell before the door under it does.</li>
 * </ul>
 */
public final class CellBuilder {

    private CellBuilder() {
    }

    /**
     * Builds a cell near {@code near}, or null when no site qualifies.
     *
     * <p>Null is an ordinary outcome rather than an error: dense terrain, a village that is wall-to-wall
     * buildings, or unloaded surroundings all produce it. The caller has to be able to say "there is
     * nowhere to hold you" instead of forcing a cage into somebody's living room.
     */
    @Nullable
    public static HoldingCell build(ServerLevel level, BlockPos near, UUID prisoner, UUID sentenceId) {
        HoldingCell cell = buildChecked(level, near, prisoner, sentenceId).cell();
        if (cell != null) CrimeWorldData.get(level.getServer()).removePendingCellRestoration(cell.restorationKey());
        return cell;
    }

    /**
     * Why no cell was built, when the caller has somewhere to say it.
     *
     * <p>A refusal used to be a bare null, which reads as "the terrain was busy" and is exactly wrong
     * for the two cases this release adds. A site inside a settlement building is a deliberate
     * exclusion an operator configured; a site MCA: Crime could not ask about is a check that did not
     * happen. Both have to be distinguishable from ordinary dense terrain, because the fix is different
     * in each case and because building anyway would put a cage in somebody's workshop.
     */
    public enum Refusal {
        /** A site was found. */
        NONE,
        /** Nothing within the search radius was clear enough to build on. */
        NO_CLEAR_SITE,
        /** Every candidate overlapped a registered settlement building. */
        SETTLEMENT_BUILDING,
        /**
         * The settlement could not be asked, so no automatic build is allowed here.
         *
         * <p>Refusing rather than proceeding is the point (§8.5). "I could not check" is not
         * "there is nothing there", and a cage raised on that assumption lands in a village's granary.
         */
        UNANSWERABLE,
        /** The caller passed nothing to build for. */
        NO_REQUEST,
        /** {@code buildHoldingCell} is off, or the store is read-only, so nothing may be built. */
        DISABLED,
        /** The holding-cell roster is at its ceiling; a cage nothing points at can never come down. */
        ROSTER_FULL,
        PROTECTED_SITE
    }

    /** A build attempt: the cell, or the reason there is not one. */
    public record Outcome(@Nullable HoldingCell cell, Refusal refusal) {

        public boolean built() {
            return cell != null;
        }

        /** One line for an operator or a debug log; never empty. */
        public String describe() {
            return switch (refusal) {
                case NONE -> "a holding cell was built";
                case NO_CLEAR_SITE -> "no clear site within the holding-cell search radius";
                case SETTLEMENT_BUILDING -> "every candidate site overlapped a registered settlement "
                        + "building, and townstead.excludeWorksitesFromTemporaryCells is on";
                case UNANSWERABLE -> "the settlement's buildings could not be read here, so no cell was "
                        + "built automatically; assign a jail with /crime assignjail or /crime facility";
                case NO_REQUEST -> "nothing to build for";
                case DISABLED -> "temporary holding cells are switched off, or the crime store is "
                        + "read-only this session";
                case PROTECTED_SITE -> "the footprint is protected by the world or a claim provider";
                case ROSTER_FULL -> "the holding-cell roster is full";
            };
        }
    }

    /** The same as {@link #build}, keeping the reason a site was refused. */
    public static Outcome buildChecked(ServerLevel level, BlockPos near, UUID prisoner, UUID sentenceId) {
        if (level == null || near == null || prisoner == null) {
            return new Outcome(null, Refusal.NO_REQUEST);
        }
        if (!ServerMutationGate.allows(level.getServer())) {
            return new Outcome(null, Refusal.DISABLED);
        }
        Site site = findSite(level, near, McaCrimeConfig.COMMON.holdingCellSearchRadius.get());
        BlockPos anchor = site.anchor();
        if (anchor == null) {
            return new Outcome(null, site.refusal());
        }
        // The door faces whoever brought the prisoner here when that side is clear, or rotates
        // toward open ground when walls or terrain block that face.
        Direction facing = site.facing() != null ? site.facing() : CellBlueprint.facingToward(anchor, near);
        BlockPos doorLower = anchor.offset(CellBlueprint.doorX(facing), 0, CellBlueprint.doorZ(facing));
        List<CellBlueprint.Placement> plan = CellBlueprint.placements(facing);
        if (!JailConstructionPolicy.allows(level, footprint(anchor, facing))) {
            return new Outcome(null, Refusal.PROTECTED_SITE);
        }
        if (!siteIsClear(level, anchor)) return new Outcome(null, Refusal.NO_CLEAR_SITE);
        Map<BlockPos, BlockState> replaced = new LinkedHashMap<>();
        Map<BlockPos, BlockState> attempted = new LinkedHashMap<>();
        for (CellBlueprint.Placement placement : plan) {
            BlockPos pos = anchor.offset(placement.dx(), placement.dy(), placement.dz());
            BlockState previous = level.getBlockState(pos);
            BlockState target = stateFor(placement.role(), facing);
            if (previous != target) {
                replaced.put(pos, previous);
                attempted.put(pos, target);
            }
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        HoldingCell journal = new HoldingCell(prisoner, sentenceId, anchor, level.dimension().location(),
                CellBlueprint.RADIUS, level.getGameTime(), replaced, attempted);
        data.putPendingCellRestoration(journal);
        try {
            for (CellBlueprint.Placement placement : plan) {
                BlockPos pos = anchor.offset(placement.dx(), placement.dy(), placement.dz());
                BlockState target = attempted.get(pos);
                if (target == null) continue;
                BlockState current = level.getBlockState(pos);
                if (!current.is(target.getBlock()) && current != replaced.get(pos)) {
                    return rollback(level, data, journal);
                }
                if (current != target && (!level.setBlockAndUpdate(pos, target)
                        || !level.getBlockState(pos).is(target.getBlock()))) {
                    return rollback(level, data, journal);
                }
            }
            // Every block went in with its default state and only learned about its neighbours as
            // they arrived, so the last bar placed has no arms and the first has all of them. Settle
            // each one against the finished structure, and only then write down what is standing:
            // the journal has to describe the world as it is, or demolition will find a block that
            // "somebody changed" at every position and leave the cage up.
            settle(level, replaced.keySet());
            for (CellBlueprint.Placement placement : plan) {
                BlockPos pos = anchor.offset(placement.dx(), placement.dy(), placement.dz());
                if (!level.getBlockState(pos).is(stateFor(placement.role(), facing).getBlock())) {
                    return rollback(level, data, journal);
                }
            }
            Map<BlockPos, BlockState> placed = snapshot(level, replaced.keySet());
            Hung padlock = hangPadlock(level, doorLower, facing);
            if (padlock == null) {
                McaCrime.LOGGER.warn("MCA: Crime could not lock the holding cell at {}; rolling back", anchor);
                return rollback(level, data, journal);
            }
            HoldingCell cell = new HoldingCell(prisoner, sentenceId, anchor, level.dimension().location(),
                    CellBlueprint.RADIUS, journal.createdGameTime(), replaced, placed)
                    .withDoor(doorLower, facing, padlock.lockId(), padlock.entityId());
            if (SafeCustodyDestination.resolveHoldingCellInterior(level, cell, null).isEmpty()) {
                Set<BlockPos> unresolved = demolish(level, cell);
                data.removePendingCellRestoration(journal.restorationKey());
                if (!unresolved.isEmpty()) data.putPendingCellRestoration(cell.retaining(unresolved));
                return new Outcome(null, Refusal.NO_CLEAR_SITE);
            }
            return new Outcome(cell, Refusal.NONE);
        } catch (Throwable t) {
            // Half a cell is worse than none: undo what went down and report failure.
            McaCrime.LOGGER.warn("MCA: Crime failed to build a holding cell at {}; rolling back", anchor, t);
            return rollback(level, data, journal);
        }
    }

    private static Outcome rollback(ServerLevel level, CrimeWorldData data, HoldingCell journal) {
        Set<BlockPos> unresolved = restoreBlocks(level, journal.replaced(), journal.placed());
        data.removePendingCellRestoration(journal.restorationKey());
        if (!unresolved.isEmpty()) data.putPendingCellRestoration(journal.retaining(unresolved));
        return new Outcome(null, Refusal.NO_CLEAR_SITE);
    }

    private static List<BlockPos> footprint(BlockPos anchor, Direction facing) {
        return CellBlueprint.placements(facing).stream()
                .map(p -> anchor.offset(p.dx(), p.dy(), p.dz())).toList();
    }

    /**
     * Lets every placed block re-read its neighbours now that they are all there.
     *
     * <p>{@code setBlockAndUpdate} tells the <em>neighbours</em> of a new block to update their shape;
     * it never asks the new block itself, because a player-placed block already did that in
     * {@code getStateForPlacement}. Blocks placed by code from a default state skip that step, so the
     * bars' arms, the reinforced bars' column texture and the door's in-bars shape are all computed
     * here instead, with the same {@code updateShape} the game would have used. Written with
     * {@code UPDATE_KNOWN_SHAPE} so the settle does not cascade into another round of the same.
     */
    private static void settle(ServerLevel level, Collection<BlockPos> positions) {
        for (int pass = 0; pass < 4; pass++) {
            boolean changed = false;
            for (BlockPos pos : positions) {
                BlockState state = level.getBlockState(pos);
                BlockState settled = state;
                for (Direction direction : Direction.values()) {
                    BlockPos neighbourPos = pos.relative(direction);
                    settled = settled.updateShape(direction, level.getBlockState(neighbourPos), level, pos,
                            neighbourPos);
                }
                if (settled != state && !settled.isAir()) {
                    level.setBlock(pos, settled, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
    }

    /** The states actually standing at these positions, for the journal. */
    private static Map<BlockPos, BlockState> snapshot(ServerLevel level, Collection<BlockPos> positions) {
        Map<BlockPos, BlockState> placed = new LinkedHashMap<>();
        for (BlockPos pos : positions) {
            placed.put(pos, level.getBlockState(pos));
        }
        return placed;
    }

    /** The lock and the padlock that carry it, once both are in place. */
    private record Hung(UUID lockId, UUID entityId) {
    }

    /**
     * Locks the door: one lock row, one padlock hanging on the door's outside face.
     *
     * <p>The lock has no owner. That is what makes the cell a cell rather than a room with a door: a
     * blank key binds only for the owner or an operator, so a prisoner's own blank key does nothing,
     * and a lockpick is the one thing the interaction router sends to the padlock. The padlock is
     * marked generated so it is never an item, whichever way it eventually comes off.
     */
    @Nullable
    private static Hung hangPadlock(ServerLevel level, BlockPos doorLower, Direction facing) {
        CrimeWorldData data = LockService.data(level);
        if (data == null) {
            return null;
        }
        LockTarget target = LockTargetNormalizer.forBlock(level, level.dimension().location(), doorLower);
        Optional<LockRecord> lock = LockService.create(data, target, null);
        if (lock.isEmpty()) {
            return null;
        }
        UUID lockId = lock.get().lockId();
        PadlockEntity padlock = new PadlockEntity(level, doorLower, facing);
        padlock.markGenerated();
        if (!padlock.survives() || !padlock.bindLock(lockId) || !level.addFreshEntity(padlock)) {
            LockService.forget(data, lockId);
            return null;
        }
        padlock.playPlacementSound();
        return new Hung(lockId, padlock.getUUID());
    }

    /**
     * Puts back everything a cell replaced, and says what it could not reach.
     *
     * <p>Idempotent: a second call finds the blocks already right. The return value is the point of the
     * 0.6.0 shape — a position in an unloaded chunk is skipped rather than restored, and until this
     * method could say so, the caller dropped the cell's record anyway and left the cage standing
     * forever with nothing in the world pointing at it.
     *
     * <p>The padlock comes down first, deliberately. It hangs on the door, and a door restored to
     * grass under a padlock leaves the padlock to notice it is unsupported on some later tick and go
     * through vanilla's drop path. A generated padlock drops nothing either way, but a lock row with
     * no padlock and no door is still a row, so the lock is forgotten here as well.
     *
     * @return the positions still holding this cell's blocks, empty when everything came back
     */
    public static Set<BlockPos> demolish(ServerLevel level, HoldingCell cell) {
        if (level == null || cell == null) {
            return Set.of();
        }
        takeDownPadlock(level, cell);
        return restoreBlocks(level, cell.replaced(), cell.placed());
    }

    private static void takeDownPadlock(ServerLevel level, HoldingCell cell) {
        if (!cell.hasDoor()) {
            return;
        }
        try {
            if (cell.padlock() != null && level.getEntity(cell.padlock()) instanceof PadlockEntity padlock) {
                padlock.vanish();
            }
            LockService.forget(LockService.data(level), cell.lockId());
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA: Crime could not take down the padlock on a cell at {}", cell.anchor(), t);
        }
    }

    /**
     * Restores a snapshot in reverse placement order, so the interior is filled back in before the
     * walls holding it open come down.
     *
     * <p>A position is only restored when it still holds the <em>kind</em> of block this mod put there.
     * If somebody broke a bar and filled the gap with their own, that is now their block and the cell
     * has no business overwriting it — the same rule that governs where a cell may be built, applied
     * on the way back out. The comparison is by block rather than by exact state because the state
     * legitimately drifts: a cell door that has been swung open is still the mod's door. An empty
     * {@code placed} map means "restore unconditionally", which is only used by the rollback path,
     * where every block was placed moments ago by this same call.
     *
     * <p>Door halves are restored with {@code UPDATE_KNOWN_SHAPE}, and air is accepted wherever a cell
     * block stood (see {@link #stillOurs}), which also covers the door: vanilla removes the other half of
     * a door the moment one half goes, so restoring the upper half pops the lower into air before the
     * loop reaches it, and the lower's own restore must still put the grass back.
     */
    private static Set<BlockPos> restoreBlocks(ServerLevel level, Map<BlockPos, BlockState> replaced,
                                               Map<BlockPos, BlockState> placed) {
        List<Map.Entry<BlockPos, BlockState>> entries = List.copyOf(replaced.entrySet());
        int skipped = 0;
        // Only genuinely unfinished work goes in here. A position somebody else has since built on is
        // deliberately left alone and is *not* unresolved: it is settled, by the rule that says this mod
        // never overwrites another player's block. Retrying it forever would be the opposite of that.
        Set<BlockPos> unresolved = new LinkedHashSet<>();
        for (int i = entries.size() - 1; i >= 0; i--) {
            Map.Entry<BlockPos, BlockState> entry = entries.get(i);
            try {
                if (!level.isLoaded(entry.getKey())) {
                    unresolved.add(entry.getKey());
                    continue;
                }
                BlockState expected = placed.get(entry.getKey());
                if (expected != null && !stillOurs(expected, level.getBlockState(entry.getKey()))) {
                    skipped++;
                    continue; // somebody changed this block; it is theirs now
                }
                int flags = expected != null && expected.getBlock() instanceof DoorBlock
                        ? Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE
                        : Block.UPDATE_ALL;
                if (level.getBlockState(entry.getKey()) != entry.getValue()
                        && !level.setBlock(entry.getKey(), entry.getValue(), flags)) {
                    unresolved.add(entry.getKey());
                }
            } catch (Throwable t) {
                // One block failing to restore must not leave the rest of the cell standing, but it is
                // still one of this cell's blocks in the world, so it is retried later.
                McaCrime.LOGGER.debug("MCA: Crime could not restore {}; continuing", entry.getKey(), t);
                unresolved.add(entry.getKey());
            }
        }
        if (skipped > 0) {
            McaCrime.LOGGER.debug("MCA: Crime left {} changed block(s) in place while removing a cell", skipped);
        }
        return unresolved;
    }

    /**
     * Whether what stands at a position is still the block this mod put there, whatever state it is in.
     *
     * <p>Air counts as ours at every position (0.7.7), not only where a door half stood. A cell block that
     * is gone was dug out -- by a prisoner breaking out of a {@code PHYSICAL} cell, a rescuer, a drill --
     * and nobody put anything of their own there, so putting the original terrain back is the cell coming
     * down rather than the mod overwriting somebody. Before this a dug-out wall was "somebody's air", and
     * the hole outlived the cell.
     */
    public static boolean stillOurs(BlockState expected, BlockState current) {
        if (expected == null || current == null) {
            return false;
        }
        return current.is(expected.getBlock()) || current.isAir();
    }

    /**
     * The block one blueprint role is built from.
     *
     * <p>The door's state is written out in full rather than left to placement logic: it faces
     * outward, sits in bars, and starts closed. Its in-bars shape and hinge are re-derived by the
     * settle pass like every other neighbour-dependent property, so a value here only has to be
     * sensible, not final.
     */
    public static BlockState stateFor(CellBlueprint.Role role, Direction facing) {
        return switch (role) {
            case FLOOR, PILLAR, ROOF -> CrimeBlocks.REINFORCED_STONE.get().defaultBlockState();
            case BARS -> CrimeBlocks.REINFORCED_BARS.get().defaultBlockState();
            case LIGHT -> CrimeBlocks.REINFORCED_LAMP.get().defaultBlockState();
            case DOOR_LOWER -> doorState(facing, DoubleBlockHalf.LOWER);
            case DOOR_UPPER -> doorState(facing, DoubleBlockHalf.UPPER);
            case INTERIOR -> Blocks.AIR.defaultBlockState();
        };
    }

    private static BlockState doorState(Direction facing, DoubleBlockHalf half) {
        return CrimeBlocks.CELL_DOOR.get().defaultBlockState()
                .setValue(DoorBlock.FACING, CellBlueprint.horizontal(facing))
                .setValue(DoorBlock.HALF, half)
                .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                .setValue(DoorBlock.OPEN, Boolean.FALSE)
                .setValue(DoorBlock.POWERED, Boolean.FALSE)
                .setValue(CellDoorBlock.IN_BARS, Boolean.TRUE);
    }

    /** A chosen site and doorway facing, or the reason there is not one. */
    public record Site(@Nullable BlockPos anchor, @Nullable Direction facing, Refusal refusal) {
        public Site(@Nullable BlockPos anchor, Refusal refusal) {
            this(anchor, null, refusal);
        }
    }

    /**
     * Searches outward from {@code near} for ground a cell can stand on.
     *
     * <p>Rings of increasing radius rather than one exhaustive box, so the cell lands as close to the
     * arrest as the terrain allows and the search costs only as much as the area is built up. The
     * height comes from the surface of each column rather than from the arrest, so an arrest on a roof
     * does not produce a cell hanging in the air.
     */
    private static Site findSite(ServerLevel level, BlockPos near, int searchRadius) {
        // The strongest refusal seen wins the report. A search that found only settlement buildings
        // should say so rather than blaming the terrain, and one that could not ask at all outranks
        // both -- that is the case an operator has to act on.
        Refusal worst = Refusal.NO_CLEAR_SITE;
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        List<HoldingCell> standing = new java.util.ArrayList<>(data.holdingCells());
        standing.addAll(data.pendingCellRestorations());
        for (int ring = 2; ring <= searchRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int step = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += step) {
                    BlockPos candidate = surfaceAnchor(level, near.getX() + dx, near.getZ() + dz, near.getY());
                    if (candidate == null || overlapsStandingCell(data, standing, level.dimension().location(), candidate)
                            || !siteIsClear(level, candidate)) {
                        continue;
                    }
                    Refusal settlement = settlementRefusal(level, candidate);
                    if (settlement == Refusal.NONE) {
                        Direction facing = chooseFacing(level, candidate, near);
                        if (facing == null) {
                            continue;
                        }
                        if (JailConstructionPolicy.allows(level, footprint(candidate, facing))) {
                            return new Site(candidate, facing, Refusal.NONE);
                        }
                        worst = Refusal.PROTECTED_SITE;
                        continue;
                    }
                    if (settlement == Refusal.UNANSWERABLE) {
                        // No point continuing: the same question would be unanswerable at every other
                        // candidate in this village, and each attempt costs another read.
                        return new Site(null, Refusal.UNANSWERABLE);
                    }
                    worst = Refusal.SETTLEMENT_BUILDING;
                }
            }
        }
        return new Site(null, worst);
    }

    /**
     * Whether the settlement allows a cell here.
     *
     * <p>Three answers, and the third is the one that matters. With building enumeration bound, the
     * whole footprint is tested against every recognised building that overlaps it. With only the
     * single-position facade, the five probe points are the best question that can be asked. With
     * neither — no settlement mod, or the switch off — the answer is {@link Refusal#NONE} and behaviour
     * is exactly what it was before this release.
     */
    private static Refusal settlementRefusal(ServerLevel level, BlockPos anchor) {
        boolean exclude;
        try {
            exclude = McaCrimeConfig.COMMON.townsteadExcludeWorksitesFromTemporaryCells.get();
        } catch (Throwable t) {
            exclude = false; // no config loaded; behave as this code did before the switch existed
        }
        if (!exclude) {
            return Refusal.NONE;
        }
        boolean enumeration = TownsteadBridge.has(TownsteadCapability.BUILDING_ENUMERATION);
        boolean facade = TownsteadBridge.has(TownsteadCapability.READ_BUILDING);
        if (!enumeration && !facade) {
            return Refusal.NONE;
        }
        for (BlockPos probe : probePoints(anchor)) {
            if (enumeration) {
                TownsteadQueryResult<java.util.List<TownsteadBuildingView>> result =
                        TownsteadBridge.buildingsAt(level, probe);
                java.util.List<TownsteadBuildingView> here = result.orElse(null);
                if (here == null) {
                    return Refusal.UNANSWERABLE;
                }
                if (overlapsFootprint(here, anchor)) {
                    return Refusal.SETTLEMENT_BUILDING;
                }
                continue;
            }
            TownsteadQueryResult<TownsteadBuildingView> single = TownsteadBridge.buildingAt(level, probe);
            if (single.isFailed()) {
                return Refusal.UNANSWERABLE;
            }
            if (single.isAvailable()) {
                return Refusal.SETTLEMENT_BUILDING;
            }
        }
        return Refusal.NONE;
    }

    /** The footprint's four corners and its centre — the cheapest probe that still covers the box. */
    private static List<BlockPos> probePoints(BlockPos anchor) {
        int r = CellBlueprint.RADIUS;
        int y = anchor.getY();
        return List.of(anchor,
                new BlockPos(anchor.getX() - r, y, anchor.getZ() - r),
                new BlockPos(anchor.getX() - r, y, anchor.getZ() + r),
                new BlockPos(anchor.getX() + r, y, anchor.getZ() - r),
                new BlockPos(anchor.getX() + r, y, anchor.getZ() + r));
    }

    /**
     * Pure: whether the whole blueprint footprint at {@code anchor} overlaps any of these buildings.
     *
     * <p>The box, not the probe point. A building whose corner clips one block of the cell wall is
     * still a building the cell is being dug into, and testing only the point that found it would let
     * exactly that through.
     */
    public static boolean overlapsFootprint(List<TownsteadBuildingView> buildings, BlockPos anchor) {
        if (buildings == null || buildings.isEmpty() || anchor == null) {
            return false;
        }
        int r = CellBlueprint.RADIUS;
        int minX = anchor.getX() - r;
        int maxX = anchor.getX() + r;
        int minZ = anchor.getZ() - r;
        int maxZ = anchor.getZ() + r;
        int minY = anchor.getY() + CellBlueprint.lowestOffset();
        int maxY = anchor.getY() + CellBlueprint.highestOffset();
        for (TownsteadBuildingView building : buildings) {
            if (building != null && building.intersects(minX, minY, minZ, maxX, maxY, maxZ)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The anchor for a cell in this column: one above the first solid ground near the reference height,
     * or null when the column is unloaded or has no usable surface. The vertical search is bounded so a
     * cell is never sited far below the arrest, which would read as the prisoner being swallowed.
     */
    @Nullable
    private static BlockPos surfaceAnchor(ServerLevel level, int x, int z, int referenceY) {
        BlockPos probe = new BlockPos(x, referenceY, z);
        if (!level.isLoaded(probe)) {
            return null;
        }
        for (int y = referenceY + 3; y >= referenceY - 6; y--) {
            BlockPos ground = new BlockPos(x, y, z);
            if (level.isOutsideBuildHeight(ground) || level.isOutsideBuildHeight(ground.above())) {
                continue;
            }
            BlockState groundState = level.getBlockState(ground);
            BlockState above = level.getBlockState(ground.above());
            if (groundState.isSolidRender(level, ground)
                    && isPlainTerrain(groundState)
                    && (above.isAir() || (above.canBeReplaced() && above.getFluidState().isEmpty()))) {
                return ground.above();
            }
        }
        return null;
    }

    private static boolean overlapsStandingCell(CrimeWorldData data,
                                                List<HoldingCell> standing,
                                                net.minecraft.resources.ResourceLocation dim,
                                                BlockPos candidate) {
        if (!standing.isEmpty()) {
            net.minecraft.world.phys.AABB buffered = CellBlueprint.bounds(candidate).inflate(1.0D, 0.0D, 1.0D);
            for (HoldingCell existing : standing) {
                if (dim.equals(existing.dim()) && buffered.intersects(existing.outerBounds())) {
                    return true;
                }
            }
        }
        var jailStore = data.store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
        BlockPos candMin = candidate.offset(-CellBlueprint.RADIUS - 1, -1, -CellBlueprint.RADIUS - 1);
        BlockPos candMax = candidate.offset(CellBlueprint.RADIUS + 1, CellBlueprint.INTERIOR_HEIGHT + 1,
                CellBlueprint.RADIUS + 1);
        for (var pj : jailStore.jailsIn(dim)) {
            if (pj.state() != dev.otectus.mcacrime.facility.PermanentJail.State.RETIRED
                    && dev.otectus.mcacrime.facility.PermanentJails.overlaps(
                            pj.protectionMin().offset(-1, -1, -1), pj.protectionMax().offset(1, 1, 1),
                            candMin, candMax)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static Direction chooseFacing(ServerLevel level, BlockPos anchor, BlockPos near) {
        Direction preferred = CellBlueprint.facingToward(anchor, near);
        if (isDoorwayClear(level, anchor, preferred)) {
            return preferred;
        }
        for (Direction candidate : List.of(
                preferred.getClockWise(), preferred.getCounterClockWise(), preferred.getOpposite())) {
            if (candidate.getAxis().isHorizontal() && isDoorwayClear(level, anchor, candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isDoorwayClear(ServerLevel level, BlockPos anchor, Direction dir) {
        return level != null && isDoorwayClear(SafeCustodyDestination.structuralProbe(level), anchor, dir);
    }

    /**
     * Pure: whether the cell doorway facing {@code dir} has unobstructed 2-high exit clearance.
     * Never accepts a solid block blocking the lower door half ({@code dy = +1}) or a step-down
     * whose upper doorway block is obstructed.
     */
    public static boolean isDoorwayClear(SafeCustodyDestination.BlockProbe probe, BlockPos anchor, Direction dir) {
        if (probe == null || anchor == null) {
            return false;
        }
        Direction horizontal = CellBlueprint.horizontal(dir);
        BlockPos stepOut = anchor.relative(horizontal, CellBlueprint.RADIUS + 1);
        BlockPos headOut = stepOut.above();
        boolean doorClear = probe.test(SafeCustodyDestination.BlockProbe.Check.LOADED, stepOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.LOADED, headOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.IN_BORDER, stepOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.PASSABLE, stepOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.PASSABLE, headOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.SAFE, stepOut)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.SAFE, headOut);
        if (!doorClear) {
            return false;
        }
        if (probe.test(SafeCustodyDestination.BlockProbe.Check.SUPPORTED, stepOut)) {
            return true;
        }
        BlockPos down = stepOut.below();
        return probe.test(SafeCustodyDestination.BlockProbe.Check.LOADED, down)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.PASSABLE, down)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.SAFE, down)
                && probe.test(SafeCustodyDestination.BlockProbe.Check.SUPPORTED, down);
    }

    /**
     * Whether the whole blueprint footprint may be built over.
     *
     * <p>Deliberately conservative. Anything that is not air, replaceable foliage, or naturally
     * generated ground is treated as somebody's work — including any block entity at all, which covers
     * chests, signs, beds and every modded container in one check rather than by keeping a list that
     * would be wrong the moment a new mod is installed. The footprint is the same whichever wall the
     * door ends up in, so the default blueprint is the right one to test with.
     */
    private static boolean siteIsClear(ServerLevel level, BlockPos anchor) {
        int directTerrainFloorColumns = 0;
        for (CellBlueprint.Placement placement : CellBlueprint.placements()) {
            BlockPos pos = anchor.offset(placement.dx(), placement.dy(), placement.dz());
            if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos)
                    || !level.getWorldBorder().isWithinBounds(pos)) {
                return false;
            }
            if (level.dimensionType().hasCeiling() && pos.getY() >= level.dimensionType().logicalHeight() - 1) {
                return false;
            }
            BlockState state = level.getBlockState(pos);
            FluidState fluid = state.getFluidState();
            if (!fluid.isEmpty()) {
                return false; // never build into water or lava: the cell would flood or burn
            }
            if (state.hasBlockEntity() || level.getBlockEntity(pos) != null) {
                return false;
            }
            if (placement.role() == CellBlueprint.Role.FLOOR) {
                // Every column of the 5x5 floor must rest on verified natural terrain (at dy=-1, or at most a
                // 1-block step down to dy=-2), never open air, an airship hull, planks, wool, leaves or a roof!
                if (isPlainTerrain(state)) {
                    directTerrainFloorColumns++;
                    continue;
                }
                if (state.isAir() || state.canBeReplaced()) {
                    BlockPos under = pos.below();
                    if (level.isOutsideBuildHeight(under) || !level.isLoaded(under)
                            || !isPlainTerrain(level.getBlockState(under))) {
                        return false;
                    }
                    continue;
                }
                return false;
            }
            if (state.isAir() || state.canBeReplaced()) {
                continue;
            }
            return false;
        }
        if (directTerrainFloorColumns < 17) {
            return false;
        }
        // Placement runs synchronously on the server thread, so no entity can walk into a site
        // between this check and construction. Include the interior and a body-width edge margin.
        return level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                CellBlueprint.bounds(anchor).inflate(0.35D, 0D, 0.35D),
                net.minecraft.world.entity.Entity::isAlive).isEmpty();
    }

    /** True for natural ground blocks a cell floor may be laid over across Overworld, Nether, End, and caves. */
    private static boolean isPlainTerrain(BlockState state) {
        return state.is(BlockTags.DIRT)
                || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(BlockTags.SAND)
                || state.is(BlockTags.TERRACOTTA)
                || state.is(BlockTags.NYLIUM)
                || state.is(BlockTags.SOUL_SPEED_BLOCKS)
                || state.is(Blocks.END_STONE)
                || state.is(Blocks.PACKED_MUD)
                || state.is(Blocks.MUD)
                || state.is(Blocks.CLAY)
                || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.PODZOL)
                || state.is(Blocks.MOSS_BLOCK)
                || state.is(Blocks.CALCITE)
                || state.is(Blocks.DRIPSTONE_BLOCK)
                || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.DIRT_PATH)
                || state.is(Blocks.BEDROCK)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.COBBLESTONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.END_STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.NETHERRACKS)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.SANDSTONE_BLOCKS);
    }
}
