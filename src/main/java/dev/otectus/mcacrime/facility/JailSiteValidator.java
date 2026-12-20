package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Full preflight site validator for permanent jail templates: chunk readiness without force-loading, terrain-bearing
 * substrate verification across surface, waterfront, sky, cave and End modes (rejecting airships, roofs, canopies,
 * plank hulls, bridges and deep open ocean), fluid/border/height checks, MCA/Townstead/claim boundaries, block
 * entities, crops, workstations and third-party pieces (0.9.7; terrain-hardened in 1.0.1).
 */
public final class JailSiteValidator {

    /** Unified maximum downward piling depth for waterfront piers across both validation and placement. */
    public static final int MAX_WATERFRONT_PILING = 16;

    public enum RejectReason {
        NONE,
        UNLOADED_CHUNKS,
        BORDER_OR_HEIGHT,
        SLOPE_OR_TERRAIN,
        FLUID_HAZARD,
        BLOCKED_SPACE,
        PROTECTED_BLOCK_OR_ENTITY,
        OVERLAPS_BUILDING_OR_PIECE,
        OVERLAPS_EXISTING_JAIL,
        CLAIMED_OR_PROTECTED,
        UNANSWERABLE,
        NO_SAFE_RELEASE
    }

    public record ValidationResult(
            RejectReason reason,
            @Nullable BlockPos resolvedOrigin,
            int score,
            int maxDropObserved) {

        public ValidationResult(RejectReason reason, @Nullable BlockPos resolvedOrigin) {
            this(reason, resolvedOrigin, 0, 0);
        }

        public boolean ok() {
            return reason == RejectReason.NONE && resolvedOrigin != null;
        }
    }

    /**
     * Pure world-free terrain and claim probe mirroring {@link #validate} for deterministic unit testing of airship
     * wooden hulls, sky islands, cliff overhangs, deep-water pilings, partial chunks, and claimed approach supports.
     */
    public interface SiteProbe {
        enum BlockKind {
            AIR,
            NATURAL_CLEARABLE,
            NATURAL_BEARING,
            ARTIFICIAL_NON_BEARING,
            WATER,
            HAZARD_FLUID,
            PROTECTED_FUNCTIONAL
        }

        default boolean isChunkLoaded(int chunkX, int chunkZ) {
            return true;
        }

        default int minBuildHeight() {
            return -64;
        }

        default int maxBuildHeight() {
            return 320;
        }

        BlockKind kindAt(BlockPos pos);

        default boolean claimAllows(BlockPos pos) {
            return true;
        }
    }

    public static ValidationResult validateProbe(
            SettlementRecord settlement,
            JailTemplate tpl,
            BlockPos origin,
            Direction outwardFacing,
            SiteProbe probe) {
        if (tpl.elevationMode() != settlement.elevationMode()
                && settlement.elevationMode() != SettlementRecord.ElevationMode.SURFACE) {
            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
        }
        int spanX = tpl.worldSpanX(outwardFacing);
        int spanZ = tpl.worldSpanZ(outwardFacing);
        BlockPos releaseOffset = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, outwardFacing);
        int minColX = Math.min(origin.getX() - 2, origin.getX() + releaseOffset.getX() - 2);
        int maxColX = Math.max(origin.getX() + spanX + 1, origin.getX() + releaseOffset.getX() + 2);
        int minColZ = Math.min(origin.getZ() - 2, origin.getZ() + releaseOffset.getZ() - 2);
        int maxColZ = Math.max(origin.getZ() + spanZ + 1, origin.getZ() + releaseOffset.getZ() + 2);
        for (int cx = minColX >> 4; cx <= maxColX >> 4; cx++) {
            for (int cz = minColZ >> 4; cz <= maxColZ >> 4; cz++) {
                if (!probe.isChunkLoaded(cx, cz)) {
                    return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
                }
            }
        }
        BlockPos min = tpl.worldMin(origin, outwardFacing);
        BlockPos max = tpl.worldMax(origin, outwardFacing);
        if (min.getY() - MAX_WATERFRONT_PILING < probe.minBuildHeight()
                || max.getY() + 2 >= probe.maxBuildHeight()) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }

        Set<BlockPos> affected = new LinkedHashSet<>();
        int maxDropObserved = 0;
        SettlementRecord.ElevationMode mode = settlement.elevationMode();
        int dropBudget = effectiveSupportDrop(tpl, mode);

        for (JailTemplate.Layer layer : tpl.layers()) {
            int ly = layer.y();
            for (int lz = 0; lz < layer.rows().size(); lz++) {
                String row = layer.rows().get(lz);
                for (int lx = 0; lx < row.length(); lx++) {
                    char c = row.charAt(lx);
                    if (c == ' ') continue;
                    JailTemplate.PaletteEntry pe = tpl.palette().get(c);
                    if (pe == null) continue;
                    JailTemplate.Role role = pe.role();
                    BlockPos pos = tpl.transform(lx, ly, lz, origin, outwardFacing).immutable();
                    affected.add(pos);
                    SiteProbe.BlockKind kind = probe.kindAt(pos);
                    if (kind == SiteProbe.BlockKind.PROTECTED_FUNCTIONAL) {
                        return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
                    }
                    if (kind == SiteProbe.BlockKind.HAZARD_FLUID
                            || (kind == SiteProbe.BlockKind.WATER
                                    && !(mode == SettlementRecord.ElevationMode.WATERFRONT
                                            && (pos.getY() < origin.getY()
                                                    || role == JailTemplate.Role.FOUNDATION
                                                    || role == JailTemplate.Role.SUPPORT_PILLAR)))) {
                        return new ValidationResult(RejectReason.FLUID_HAZARD, null);
                    }
                    if (role == JailTemplate.Role.SUPPORT_PILLAR && ly <= 0) {
                        int drop = measureProbeDrop(probe, pos, dropBudget, mode, affected);
                        if (drop < 0) {
                            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                        }
                        maxDropObserved = Math.max(maxDropObserved, drop);
                        continue;
                    }
                    if (pos.getY() < origin.getY()) {
                        if (kind == SiteProbe.BlockKind.AIR
                                || kind == SiteProbe.BlockKind.NATURAL_CLEARABLE
                                || (mode == SettlementRecord.ElevationMode.WATERFRONT
                                        && kind == SiteProbe.BlockKind.WATER)) {
                            int drop = measureProbeDrop(probe, pos, dropBudget, mode, affected);
                            if (drop < 0) {
                                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                            }
                            maxDropObserved = Math.max(maxDropObserved, drop);
                        } else if (kind != SiteProbe.BlockKind.NATURAL_BEARING
                                || probe.kindAt(pos.below()) != SiteProbe.BlockKind.NATURAL_BEARING) {
                            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                        }
                        continue;
                    }
                    if (kind != SiteProbe.BlockKind.AIR && kind != SiteProbe.BlockKind.NATURAL_CLEARABLE) {
                        return new ValidationResult(RejectReason.BLOCKED_SPACE, null);
                    }
                }
            }
        }

        for (BlockPos localApp : tpl.approachPath()) {
            BlockPos wp = tpl.transform(localApp, origin, outwardFacing).immutable();
            affected.add(wp);
            affected.add(wp.above().immutable());
            affected.add(wp.above(2).immutable());
            for (BlockPos clearPos : List.of(wp.above(), wp.above(2))) {
                SiteProbe.BlockKind ck = probe.kindAt(clearPos);
                if (ck == SiteProbe.BlockKind.PROTECTED_FUNCTIONAL) {
                    return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
                }
                if (ck == SiteProbe.BlockKind.WATER || ck == SiteProbe.BlockKind.HAZARD_FLUID) {
                    return new ValidationResult(RejectReason.FLUID_HAZARD, null);
                }
                if (ck != SiteProbe.BlockKind.AIR && ck != SiteProbe.BlockKind.NATURAL_CLEARABLE) {
                    return new ValidationResult(RejectReason.BLOCKED_SPACE, null);
                }
            }
            SiteProbe.BlockKind wk = probe.kindAt(wp);
            if (wk == SiteProbe.BlockKind.PROTECTED_FUNCTIONAL) {
                return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
            }
            if ((wk == SiteProbe.BlockKind.WATER && mode != SettlementRecord.ElevationMode.WATERFRONT)
                    || wk == SiteProbe.BlockKind.HAZARD_FLUID) {
                return new ValidationResult(RejectReason.FLUID_HAZARD, null);
            }
            int drop = measureProbeDrop(probe, wp, dropBudget, mode, affected);
            if (drop < 0) {
                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
            }
            maxDropObserved = Math.max(maxDropObserved, drop);
        }

        BlockPos releaseWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing).immutable();
        affected.add(releaseWorld);
        affected.add(releaseWorld.above().immutable());
        BlockPos stepOut = releaseWorld.relative(outwardFacing);
        boolean exitOk = false;
        for (int dy : (mode == SettlementRecord.ElevationMode.SKY ? new int[] { 0 } : new int[] { 0, -1, 1 })) {
            BlockPos cand = stepOut.above(dy);
            SiteProbe.BlockKind f0 = probe.kindAt(cand);
            SiteProbe.BlockKind f1 = probe.kindAt(cand.above());
            SiteProbe.BlockKind base = probe.kindAt(cand.below());
            if ((f0 == SiteProbe.BlockKind.AIR || f0 == SiteProbe.BlockKind.NATURAL_CLEARABLE)
                    && (f1 == SiteProbe.BlockKind.AIR || f1 == SiteProbe.BlockKind.NATURAL_CLEARABLE)
                    && base == SiteProbe.BlockKind.NATURAL_BEARING
                    && probe.kindAt(cand.below(2)) == SiteProbe.BlockKind.NATURAL_BEARING) {
                exitOk = true;
                break;
            }
        }
        if (!exitOk && mode != SettlementRecord.ElevationMode.WATERFRONT) {
            return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
        }

        for (BlockPos fp : affected) {
            if (!probe.claimAllows(fp)) {
                return new ValidationResult(RejectReason.CLAIMED_OR_PROTECTED, null);
            }
        }
        return new ValidationResult(RejectReason.NONE, origin, 1000 - maxDropObserved * 40, maxDropObserved);
    }

    private static int measureProbeDrop(SiteProbe probe, BlockPos pos, int maxDrop,
                                        SettlementRecord.ElevationMode mode, Set<BlockPos> affected) {
        for (int d = 0; d <= maxDrop; d++) {
            BlockPos check = pos.below(d).immutable();
            BlockPos sub = check.below();
            if (sub.getY() < probe.minBuildHeight()) {
                return -1;
            }
            SiteProbe.BlockKind k = probe.kindAt(check);
            if (d > 0 && k == SiteProbe.BlockKind.PROTECTED_FUNCTIONAL) {
                return -1;
            }
            if (k == SiteProbe.BlockKind.NATURAL_BEARING
                    && probe.kindAt(sub) == SiteProbe.BlockKind.NATURAL_BEARING) {
                return d;
            }
            if (k == SiteProbe.BlockKind.WATER || k == SiteProbe.BlockKind.HAZARD_FLUID) {
                if (mode != SettlementRecord.ElevationMode.WATERFRONT || k != SiteProbe.BlockKind.WATER) {
                    return -1;
                }
            } else if (d > 0 && k != SiteProbe.BlockKind.AIR && k != SiteProbe.BlockKind.NATURAL_CLEARABLE) {
                return -1;
            }
            if (d > 0) {
                affected.add(check);
            }
        }
        return -1;
    }

    private JailSiteValidator() {
    }

    public static ValidationResult validate(
            ServerLevel level,
            PermanentJailStore store,
            SettlementRecord settlement,
            JailTemplate tpl,
            BlockPos candidateXZ,
            Direction outwardFacing,
            List<McaHandles.BuildingView> mcaBuildings,
            boolean singleGiantPieceBox) {

        // Never allow a template built for another elevation mode to cross modes silently.
        if (tpl.elevationMode() != settlement.elevationMode()
                && settlement.elevationMode() != SettlementRecord.ElevationMode.SURFACE) {
            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
        }

        int spanX = tpl.worldSpanX(outwardFacing);
        int spanZ = tpl.worldSpanZ(outwardFacing);

        // 1. Verify horizontal chunks & world border across building + approach + 3-block safety buffer
        BlockPos releaseOffset = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, outwardFacing);
        int minColX = Math.min(candidateXZ.getX() - 2, candidateXZ.getX() + releaseOffset.getX() - 2);
        int maxColX = Math.max(candidateXZ.getX() + spanX + 1, candidateXZ.getX() + releaseOffset.getX() + 2);
        int minColZ = Math.min(candidateXZ.getZ() - 2, candidateXZ.getZ() + releaseOffset.getZ() - 2);
        int maxColZ = Math.max(candidateXZ.getZ() + spanZ + 1, candidateXZ.getZ() + releaseOffset.getZ() + 2);

        int cMinX = minColX >> 4;
        int cMaxX = maxColX >> 4;
        int cMinZ = minColZ >> 4;
        int cMaxZ = maxColZ >> 4;
        for (int cx = cMinX; cx <= cMaxX; cx++) {
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
                }
            }
        }
        if (!level.getWorldBorder().isWithinBounds(new BlockPos(minColX, 64, minColZ))
                || !level.getWorldBorder().isWithinBounds(new BlockPos(maxColX, 64, maxColZ))) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }

        // 2. Resolve base Y respecting settlement elevation mode & verified natural bearing
        BaseResolution baseRes = resolveBaseY(level, settlement, tpl, candidateXZ, outwardFacing);
        if (baseRes == null) {
            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
        }
        BlockPos origin = new BlockPos(candidateXZ.getX(), baseRes.baseY(), candidateXZ.getZ());
        BlockPos min = tpl.worldMin(origin, outwardFacing);
        BlockPos max = tpl.worldMax(origin, outwardFacing);
        if (level.isOutsideBuildHeight(min.below(MAX_WATERFRONT_PILING))
                || level.isOutsideBuildHeight(max.above(2))) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }
        if (level.dimensionType().hasCeiling() && max.getY() >= level.dimensionType().logicalHeight() - 1) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }

        // 3. Preflight every placement position + downward support columns + entrance/approach/release
        Set<BlockPos> completeAffectedFootprint = new LinkedHashSet<>();
        int maxDropObserved = 0;
        SettlementRecord.ElevationMode mode = settlement.elevationMode();
        int supportDropBudget = effectiveSupportDrop(tpl, mode);

        for (JailTemplate.Layer layer : tpl.layers()) {
            int ly = layer.y();
            for (int lz = 0; lz < layer.rows().size(); lz++) {
                String row = layer.rows().get(lz);
                for (int lx = 0; lx < row.length(); lx++) {
                    char c = row.charAt(lx);
                    if (c == ' ') continue;
                    JailTemplate.PaletteEntry pe = tpl.palette().get(c);
                    if (pe == null) continue;
                    JailTemplate.Role role = pe.role();
                    BlockPos pos = tpl.transform(lx, ly, lz, origin, outwardFacing).immutable();
                    completeAffectedFootprint.add(pos);

                    if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos)) {
                        return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
                    }
                    BlockState existing = level.getBlockState(pos);
                    if (level.getBlockEntity(pos) != null || isProtectedFunctionalBlock(existing)) {
                        return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
                    }
                    if (!existing.getFluidState().isEmpty()) {
                        boolean waterfrontFill = mode == SettlementRecord.ElevationMode.WATERFRONT
                                && existing.getFluidState().is(FluidTags.WATER)
                                && (pos.getY() < origin.getY()
                                        || role == JailTemplate.Role.FOUNDATION
                                        || role == JailTemplate.Role.SUPPORT_PILLAR);
                        if (!waterfrontFill) {
                            return new ValidationResult(RejectReason.FLUID_HAZARD, null);
                        }
                    }

                    if (role == JailTemplate.Role.SUPPORT_PILLAR && ly <= 0) {
                        int drop = measureDropToBearingGround(level, pos, supportDropBudget, mode,
                                completeAffectedFootprint);
                        if (drop < 0) {
                            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                        }
                        maxDropObserved = Math.max(maxDropObserved, drop);
                        continue;
                    }
                    if (pos.getY() < origin.getY()) {
                        // Every load-bearing below-floor structural block MUST reach continuous natural substrate.
                        // Eaves only exist at ly >= 3; never exempt SKY/END floor bases from island bearing checks!
                        if (existing.isAir() || existing.canBeReplaced() || isNaturalClearableAboveGround(existing)
                                || (mode == SettlementRecord.ElevationMode.WATERFRONT
                                        && existing.getFluidState().is(FluidTags.WATER))) {
                            int drop = measureDropToBearingGround(level, pos, supportDropBudget, mode,
                                    completeAffectedFootprint);
                            if (drop < 0) {
                                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                            }
                            maxDropObserved = Math.max(maxDropObserved, drop);
                        } else if (!isLoadBearingGround(level, pos, existing, mode)) {
                            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                        }
                        continue;
                    }
                    // Above floor course: must be clear air or natural replaceable vegetation/snow
                    if (!existing.isAir() && !isNaturalClearableAboveGround(existing)) {
                        return new ValidationResult(RejectReason.BLOCKED_SPACE, null);
                    }
                }
            }
        }

        // Verify approach steps, approach air clearances, and downward approach supports
        for (BlockPos localApp : tpl.approachPath()) {
            BlockPos wp = tpl.transform(localApp, origin, outwardFacing).immutable();
            completeAffectedFootprint.add(wp);
            completeAffectedFootprint.add(wp.above().immutable());
            completeAffectedFootprint.add(wp.above(2).immutable());
            if (!level.isLoaded(wp) || !level.isLoaded(wp.above(2))) {
                return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
            }
            for (BlockPos clearPos : List.of(wp.above(), wp.above(2))) {
                BlockState cs = level.getBlockState(clearPos);
                if (level.getBlockEntity(clearPos) != null || isProtectedFunctionalBlock(cs)) {
                    return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
                }
                if (!cs.getFluidState().isEmpty()) {
                    return new ValidationResult(RejectReason.FLUID_HAZARD, null);
                }
                if (!cs.isAir() && !isNaturalClearableAboveGround(cs)) {
                    return new ValidationResult(RejectReason.BLOCKED_SPACE, null);
                }
            }
            BlockState belowState = level.getBlockState(wp);
            if (level.getBlockEntity(wp) != null || isProtectedFunctionalBlock(belowState)) {
                return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
            }
            if (!belowState.getFluidState().isEmpty() && mode != SettlementRecord.ElevationMode.WATERFRONT) {
                return new ValidationResult(RejectReason.FLUID_HAZARD, null);
            }
            int drop = measureDropToBearingGround(level, wp, supportDropBudget, mode, completeAffectedFootprint);
            if (drop < 0) {
                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
            }
            maxDropObserved = Math.max(maxDropObserved, drop);
        }

        // Verify exterior release point and dry walkable transition outward to existing ground
        BlockPos releaseWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing).immutable();
        completeAffectedFootprint.add(releaseWorld);
        completeAffectedFootprint.add(releaseWorld.above().immutable());
        if (!level.isLoaded(releaseWorld) || !level.isLoaded(releaseWorld.below())) {
            return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
        }
        boolean approachCoversReleaseBase = false;
        for (BlockPos localApp : tpl.approachPath()) {
            if (tpl.transform(localApp, origin, outwardFacing).equals(releaseWorld.below())) {
                approachCoversReleaseBase = true;
                break;
            }
        }
        if (!approachCoversReleaseBase && SafeCustodyDestination.validate(level, releaseWorld, 0).isEmpty()) {
            return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
        }
        if (approachCoversReleaseBase) {
            BlockState r0 = level.getBlockState(releaseWorld);
            BlockState r1 = level.getBlockState(releaseWorld.above());
            if ((!r0.isAir() && !isNaturalClearableAboveGround(r0))
                    || (!r1.isAir() && !isNaturalClearableAboveGround(r1))
                    || !r0.getFluidState().isEmpty() || !r1.getFluidState().isEmpty()) {
                return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
            }
        }
        if (!hasWalkableApproachExit(level, releaseWorld, outwardFacing, mode, completeAffectedFootprint)) {
            return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
        }

        // Compute complete build/protection bounds over every potentially modified block
        BlockPos protMin = min;
        BlockPos protMax = max;
        for (BlockPos fp : completeAffectedFootprint) {
            protMin = new BlockPos(
                    Math.min(protMin.getX(), fp.getX()),
                    Math.min(protMin.getY(), fp.getY()),
                    Math.min(protMin.getZ(), fp.getZ()));
            protMax = new BlockPos(
                    Math.max(protMax.getX(), fp.getX()),
                    Math.max(protMax.getY(), fp.getY()),
                    Math.max(protMax.getZ(), fp.getZ()));
        }

        // 4. Reject existing buildings, crops, entities, block entities, active/building permanent jails & holding cells
        AABB checkBox = AABB.encapsulatingFullBlocks(protMin, protMax).inflate(1.0D);
        int nearestBuildingDistSq = 4096;
        for (McaHandles.BuildingView bv : mcaBuildings) {
            if (checkBox.intersects(AABB.encapsulatingFullBlocks(bv.min(), bv.max()))) {
                return new ValidationResult(RejectReason.OVERLAPS_BUILDING_OR_PIECE, null);
            }
            BlockPos bCenter = new BlockPos(
                    (bv.min().getX() + bv.max().getX()) / 2,
                    origin.getY(),
                    (bv.min().getZ() + bv.max().getZ()) / 2);
            nearestBuildingDistSq = Math.min(nearestBuildingDistSq, (int) bCenter.distSqr(releaseWorld));
        }
        if (store.excluded(level.dimension().location(), protMin, protMax, false)) {
            return new ValidationResult(RejectReason.OVERLAPS_EXISTING_JAIL, null);
        }
        for (PermanentJail other : store.jailsIn(level.dimension().location())) {
            if (PermanentJails.overlaps(other.protectionMin().offset(-1, -1, -1),
                    other.protectionMax().offset(1, 1, 1), protMin, protMax)) {
                return new ValidationResult(RejectReason.OVERLAPS_EXISTING_JAIL, null);
            }
        }
        for (HoldingCell cell : CrimeWorldData.get(level.getServer()).holdingCells()) {
            if (cell.dim().equals(level.dimension().location())
                    && cell.outerBounds().inflate(1.0D).intersects(checkBox)) {
                return new ValidationResult(RejectReason.OVERLAPS_EXISTING_JAIL, null);
            }
        }
        if (!level.getEntitiesOfClass(LivingEntity.class, checkBox, Entity::isAlive).isEmpty()
                || !level.getEntitiesOfClass(ArmorStand.class, checkBox).isEmpty()
                || !level.getEntitiesOfClass(ItemFrame.class, checkBox).isEmpty()
                || !level.getEntitiesOfClass(AbstractMinecart.class, checkBox).isEmpty()
                || !level.getEntitiesOfClass(Boat.class, checkBox).isEmpty()) {
            return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
        }

        // Check nearby 1-block shell margin for crops, workstations, chests and block entities
        for (BlockPos edgePos : BlockPos.betweenClosed(min.offset(-1, 0, -1), max.offset(1, 1, 1))) {
            if (edgePos.getX() >= min.getX() && edgePos.getX() <= max.getX()
                    && edgePos.getZ() >= min.getZ() && edgePos.getZ() <= max.getZ()) {
                continue;
            }
            if (!level.isLoaded(edgePos)) {
                return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
            }
            BlockState s = level.getBlockState(edgePos);
            if (s.getBlock() instanceof CropBlock || level.getBlockEntity(edgePos) != null
                    || isProtectedFunctionalBlock(s)) {
                return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
            }
        }

        // 5. Third-party StructurePiece bounds check
        if (!singleGiantPieceBox) {
            BoundingBox jailBb = new BoundingBox(protMin.getX() - 1, min.getY(), protMin.getZ() - 1,
                    protMax.getX() + 1, max.getY() + 1, protMax.getZ() + 1);
            if (overlapsProtectedStructurePiece(level, jailBb, mode)) {
                return new ValidationResult(RejectReason.OVERLAPS_BUILDING_OR_PIECE, null);
            }
        }

        // 6. Claim / spawn protection & Townstead fail-closed check across the COMPLETE affected footprint
        if (!JailConstructionPolicy.allows(level, new ArrayList<>(completeAffectedFootprint))) {
            return new ValidationResult(RejectReason.CLAIMED_OR_PROTECTED, null);
        }
        RejectReason ts = townstead(level, protMin, protMax);
        if (ts != RejectReason.NONE) {
            return new ValidationResult(ts, null);
        }

        int score = computeSiteScore(level, settlement, releaseWorld, outwardFacing, baseRes.rise(),
                maxDropObserved, nearestBuildingDistSq);
        return new ValidationResult(RejectReason.NONE, origin, score, maxDropObserved);
    }

    private record BaseResolution(int baseY, int rise) {
    }

    private static int computeSiteScore(ServerLevel level, SettlementRecord settlement, BlockPos releaseWorld,
                                        Direction outwardFacing, int rise, int maxDrop, int nearestBuildingDistSq) {
        int score = 1000;
        // Strongly prefer flat plots (rise <= 2) and modest support drops
        score -= rise * 90;
        score -= maxDrop * 35;
        // Score distance from the actual transformed entrance/release landing rather than template corner
        double distFromCenter = Math.sqrt(releaseWorld.distSqr(settlement.center()));
        score -= (int) Math.round(distFromCenter * 2.5D);
        // Bonus when the public release landing steps onto an existing village path/road
        BlockPos streetProbe = releaseWorld.relative(outwardFacing).below();
        if (level.isLoaded(streetProbe)) {
            BlockState street = level.getBlockState(streetProbe);
            if (street.is(Blocks.DIRT_PATH) || street.is(Blocks.GRAVEL) || street.is(Blocks.COBBLESTONE)
                    || street.is(Blocks.STONE_BRICKS) || street.is(Blocks.SMOOTH_SANDSTONE)) {
                score += 120;
            }
        }
        // Slight breathing-room preference (not jammed 1 block off another building, nor 80 blocks away)
        if (nearestBuildingDistSq >= 36 && nearestBuildingDistSq <= 900) {
            score += 45;
        }
        return score;
    }

    /** Returns the load-bearing main wall inset bounds [minX, maxX, minZ, maxZ] in local template coordinates. */
    private static int[] loadBearingLocalBounds(JailTemplate tpl) {
        int minX = tpl.width() - 1;
        int maxX = 0;
        int minZ = tpl.depth() - 1;
        int maxZ = 0;
        boolean any = false;
        for (JailTemplate.Layer layer : tpl.layers()) {
            if (layer.y() > 0) continue;
            for (int z = 0; z < layer.rows().size(); z++) {
                String row = layer.rows().get(z);
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c == ' ') continue;
                    JailTemplate.PaletteEntry pe = tpl.palette().get(c);
                    if (pe != null && pe.role() != JailTemplate.Role.EMPTY && pe.role() != JailTemplate.Role.PATH_BLOCK) {
                        minX = Math.min(minX, x);
                        maxX = Math.max(maxX, x);
                        minZ = Math.min(minZ, z);
                        maxZ = Math.max(maxZ, z);
                        any = true;
                    }
                }
            }
        }
        if (!any) {
            return new int[] { 0, tpl.width() - 1, 0, tpl.depth() - 1 };
        }
        return new int[] { minX, maxX, minZ, maxZ };
    }

    @Nullable
    private static BaseResolution resolveBaseY(ServerLevel level, SettlementRecord settlement, JailTemplate tpl,
                                               BlockPos candidateXZ, Direction outward) {
        int[] lb = loadBearingLocalBounds(tpl);
        BlockPos zeroOrigin = new BlockPos(candidateXZ.getX(), 0, candidateXZ.getZ());
        int[] sampleLxs = { lb[0], (lb[0] + lb[1]) / 2, lb[1] };
        int[] sampleLzs = { lb[2], (lb[2] + lb[3]) / 2, lb[3] };
        List<BlockPos> bearingSamples = new ArrayList<>(11);
        for (int lx : sampleLxs) {
            for (int lz : sampleLzs) {
                bearingSamples.add(tpl.transform(lx, 0, lz, zeroOrigin, outward));
            }
        }
        BlockPos entr = tpl.transform(tpl.entranceDoor(), zeroOrigin, outward);
        BlockPos rel = tpl.transform(tpl.releasePoint(), zeroOrigin, outward);
        bearingSamples.add(entr);

        switch (settlement.elevationMode()) {
            case CAVE -> {
                int targetCenterY = settlement.center().getY();
                int[] found = new int[bearingSamples.size()];
                int n = 0;
                for (BlockPos p : bearingSamples) {
                    Integer cy = findCavernFloorY(level, p.getX(), p.getZ(), targetCenterY, tpl.maxY() + 2);
                    if (cy == null) return null;
                    found[n++] = cy;
                }
                Arrays.sort(found, 0, n);
                int rise = found[n - 1] - found[0];
                if (rise > 3) return null;
                return new BaseResolution(found[n / 2], rise);
            }
            case SKY, END -> {
                // Both SKY and END require a real, stable, multi-block-thick natural island supporting ALL
                // load-bearing corners, center, cell base, stair base and entrance at settlement altitude.
                // Never hang off an airship deck, single landing tile, plank hull or distant ground below!
                int refY = settlement.center().getY();
                boolean isSky = settlement.elevationMode() == SettlementRecord.ElevationMode.SKY;
                int[] yRange = floatingYRange(
                        level.getMinBuildHeight(), level.getMaxBuildHeight(), refY,
                        settlement.boundsMin().getY(), settlement.boundsMax().getY(), isSky);
                int minY = yRange[0];
                int maxY = yRange[1];
                int[] found = new int[bearingSamples.size()];
                int n = 0;
                for (BlockPos p : bearingSamples) {
                    Integer iy = findStableIslandSurfaceY(level, p.getX(), p.getZ(), refY, minY, maxY,
                            settlement.elevationMode());
                    if (iy == null) {
                        return null;
                    }
                    found[n++] = iy;
                }
                Arrays.sort(found, 0, n);
                int rise = found[n - 1] - found[0];
                if (rise > Math.min(3, Math.max(2, tpl.maxSupportDrop()))) {
                    return null;
                }
                return new BaseResolution(found[n - 1], rise);
            }
            case WATERFRONT -> {
                int[] heights = new int[bearingSamples.size()];
                int maxWaterSurfaceY = Integer.MIN_VALUE;
                int n = 0;
                for (BlockPos p : bearingSamples) {
                    WaterfrontColumn col = findWaterfrontColumn(level, p.getX(), p.getZ());
                    if (col == null) return null;
                    heights[n++] = col.waterDepth() > 0 ? col.waterSurfaceY() : col.solidY();
                    if (col.waterDepth() > 0) {
                        maxWaterSurfaceY = Math.max(maxWaterSurfaceY, col.waterSurfaceY());
                    }
                }
                Arrays.sort(heights, 0, n);
                int rise = heights[n - 1] - heights[0];
                if (rise > Math.max(4, tpl.maxSupportDrop())) return null;
                WaterfrontColumn relCol = findWaterfrontColumn(level, rel.getX(), rel.getZ());
                if (relCol == null) return null;
                if (relCol.waterDepth() > 0) {
                    maxWaterSurfaceY = Math.max(maxWaterSurfaceY, relCol.waterSurfaceY());
                }
                int relEffY = relCol.waterDepth() > 0 ? relCol.waterSurfaceY() : relCol.solidY();
                int baseY = Math.max(relEffY, heights[n - 1]);
                if (maxWaterSurfaceY != Integer.MIN_VALUE) {
                    baseY = Math.max(baseY, maxWaterSurfaceY + 1);
                }
                if (baseY - heights[0] > MAX_WATERFRONT_PILING - 1) {
                    return null;
                }
                return new BaseResolution(baseY, rise);
            }
            default -> { // SURFACE
                int[] heights = new int[bearingSamples.size()];
                int n = 0;
                for (BlockPos p : bearingSamples) {
                    Integer h = findNaturalBearingSurfaceY(level, p.getX(), p.getZ());
                    if (h == null) {
                        return null; // Rejects roofs, leaf canopies, wooden decks, floating hulls and fluids!
                    }
                    heights[n++] = h;
                }
                Arrays.sort(heights, 0, n);
                int minH = heights[0];
                int maxH = heights[n - 1];
                int rise = maxH - minH;
                int maxAllowedRise = Math.min(4, Math.max(2, tpl.maxSupportDrop()));
                if (rise > maxAllowedRise) {
                    return null;
                }
                // Release landing must also sit within 1..2 steps of the resolved entrance elevation
                Integer relH = findNaturalBearingSurfaceY(level, rel.getX(), rel.getZ());
                if (relH == null || Math.abs(maxH - relH) > Math.min(3, maxAllowedRise)) {
                    return null;
                }
                return new BaseResolution(maxH, rise);
            }
        }
    }

    private record WaterfrontColumn(int solidY, int waterSurfaceY, int waterDepth) {}

    /**
     * Resolves a waterfront shoreline or shallow-marsh column: dry shore requires 2-block-thick natural ground;
     * shallow water requires water depth {@code <= MAX_WATERFRONT_PILING - 1} over a 2-block-thick natural riverbed
     * (rejecting deep open water, sunken wooden hulls, ice sheets, and non-water fluids regardless of dimension sea level).
     */
    @Nullable
    private static WaterfrontColumn findWaterfrontColumn(ServerLevel level, int x, int z) {
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        for (int step = 0; step < 5 && h > level.getMinBuildHeight() + 3; step++) {
            BlockPos below = new BlockPos(x, h - 1, z);
            BlockState state = level.getBlockState(below);
            if (isNaturalClearableAboveGround(state) && state.getFluidState().isEmpty()) {
                h--;
            } else {
                break;
            }
        }
        BlockPos topPos = new BlockPos(x, h - 1, z);
        if (level.isOutsideBuildHeight(topPos.below()) || !level.isLoaded(topPos)) {
            return null;
        }
        BlockState topState = level.getBlockState(topPos);
        if (!topState.getFluidState().isEmpty()) {
            if (!topState.getFluidState().is(FluidTags.WATER)) {
                return null;
            }
            int waterSurfaceY = h;
            int y = h;
            int depth = 0;
            while (depth < MAX_WATERFRONT_PILING && y > level.getMinBuildHeight() + 3) {
                BlockPos cur = new BlockPos(x, y - 1, z);
                BlockState cs = level.getBlockState(cur);
                if (cs.getFluidState().is(FluidTags.WATER)) {
                    depth++;
                    y--;
                    continue;
                }
                if (!cs.getFluidState().isEmpty()) {
                    return null;
                }
                if (isNaturalClearableAboveGround(cs)) {
                    y--;
                    continue;
                }
                break;
            }
            if (depth <= 0 || depth > MAX_WATERFRONT_PILING - 1) {
                return null;
            }
            BlockPos bedTop = new BlockPos(x, y - 1, z);
            BlockPos bedSub = bedTop.below();
            if (level.isOutsideBuildHeight(bedSub)) {
                return null;
            }
            if (!isLoadBearingGround(level, bedTop, level.getBlockState(bedTop), SettlementRecord.ElevationMode.WATERFRONT)
                    || !isLoadBearingGround(level, bedSub, level.getBlockState(bedSub), SettlementRecord.ElevationMode.WATERFRONT)) {
                return null;
            }
            return new WaterfrontColumn(y, waterSurfaceY, depth);
        }
        BlockPos subPos = topPos.below();
        if (!isLoadBearingGround(level, topPos, topState, SettlementRecord.ElevationMode.WATERFRONT)
                || !isLoadBearingGround(level, subPos, level.getBlockState(subPos), SettlementRecord.ElevationMode.WATERFRONT)) {
            return null;
        }
        return new WaterfrontColumn(h, -1, 0);
    }

    /**
     * Resolves a verified natural ground surface Y (requiring at least 2 continuous blocks of load-bearing natural
     * earth/stone beneath, never counting roofs, planks, logs, wool, slabs, stairs, bridges or canopies as ground).
     */
    @Nullable
    private static Integer findNaturalBearingSurfaceY(ServerLevel level, int x, int z) {
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        for (int step = 0; step < 5 && h > level.getMinBuildHeight() + 3; step++) {
            BlockPos below = new BlockPos(x, h - 1, z);
            BlockState state = level.getBlockState(below);
            if (isNaturalClearableAboveGround(state)) {
                h--;
            } else {
                break;
            }
        }
        BlockPos topGround = new BlockPos(x, h - 1, z);
        BlockPos subGround = topGround.below();
        if (level.isOutsideBuildHeight(subGround) || !level.isLoaded(topGround)) {
            return null;
        }
        BlockState topState = level.getBlockState(topGround);
        BlockState subState = level.getBlockState(subGround);
        if (!isLoadBearingGround(level, topGround, topState, SettlementRecord.ElevationMode.SURFACE)) {
            return null;
        }
        if (!isLoadBearingGround(level, subGround, subState, SettlementRecord.ElevationMode.SURFACE)) {
            return null;
        }
        return h;
    }

    @Nullable
    private static Integer findCavernFloorY(ServerLevel level, int x, int z, int targetY, int headroom) {
        int min = Math.max(level.getMinBuildHeight() + 4, targetY - 24);
        int max = Math.min(level.getMaxBuildHeight() - headroom - 2, targetY + 24);
        Integer best = null;
        int bestDist = Integer.MAX_VALUE;
        for (int y = min; y <= max; y++) {
            BlockPos below = new BlockPos(x, y - 1, z);
            BlockPos deep = below.below();
            BlockState bs = level.getBlockState(below);
            BlockState ds = level.getBlockState(deep);
            if (!isLoadBearingGround(level, below, bs, SettlementRecord.ElevationMode.CAVE)
                    || !isLoadBearingGround(level, deep, ds, SettlementRecord.ElevationMode.CAVE)) {
                continue;
            }
            boolean clear = true;
            for (int dy = 0; dy < headroom; dy++) {
                BlockState at = level.getBlockState(new BlockPos(x, y + dy, z));
                if (!at.isAir() && !isNaturalClearableAboveGround(at)) {
                    clear = false;
                    break;
                }
            }
            if (clear) {
                int dist = Math.abs(y - targetY);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = y;
                }
            }
        }
        return best;
    }

    static int[] floatingYRange(int minBuild, int maxBuild, int refY, int boundsMinY, int boundsMaxY, boolean sky) {
        int down = sky ? 16 : 24;
        int minY = Math.max(minBuild + 2, refY - down);
        int maxY = Math.min(maxBuild - 8, refY + 24);
        if (boundsMaxY > boundsMinY) {
            minY = Math.max(minY, boundsMinY - 4);
            maxY = Math.min(maxY, boundsMaxY + 8);
        }
        if (minY > maxY) {
            minY = Math.max(minBuild + 2, refY - 8);
            maxY = Math.min(maxBuild - 8, refY + 8);
        }
        return new int[]{minY, maxY};
    }

    /**
     * Requires a genuine, multi-block-thick natural sky/End island surface at settlement elevation.
     * Rejects airship plank hulls, wool balloons, thin bridges, roofs and leaf canopies.
     */
    @Nullable
    private static Integer findStableIslandSurfaceY(ServerLevel level, int x, int z, int targetY, int minY, int maxY,
                                                    SettlementRecord.ElevationMode mode) {
        Integer best = null;
        int bestDist = Integer.MAX_VALUE;
        for (int y = maxY; y >= minY; y--) {
            BlockPos p = new BlockPos(x, y, z);
            BlockPos below = p.below();
            BlockPos subBelow = below.below();
            if (level.isOutsideBuildHeight(subBelow)) {
                continue;
            }
            BlockState sBelow = level.getBlockState(below);
            BlockState sSub = level.getBlockState(subBelow);
            BlockState sAt = level.getBlockState(p);
            BlockState sAbove = level.getBlockState(p.above());
            if (isLoadBearingGround(level, below, sBelow, mode)
                    && isLoadBearingGround(level, subBelow, sSub, mode)
                    && (sAt.isAir() || isNaturalClearableAboveGround(sAt))
                    && (sAbove.isAir() || isNaturalClearableAboveGround(sAbove))) {
                int dist = Math.abs(y - targetY);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = y;
                }
            }
        }
        return best;
    }

    private static boolean hasWalkableApproachExit(ServerLevel level, BlockPos releaseWorld, Direction outwardFacing,
                                                   SettlementRecord.ElevationMode mode,
                                                   Set<BlockPos> affectedFootprint) {
        if (mode == SettlementRecord.ElevationMode.SKY) {
            return hasSkyIslandWalkExit(level, releaseWorld, outwardFacing, affectedFootprint);
        }
        // Verify a dry, walkable step from releaseWorld outward (at dy in {-1, 0, +1}) onto supported exterior ground
        BlockPos step = releaseWorld.relative(outwardFacing);
        for (int dy : new int[] { 0, -1, 1 }) {
            BlockPos cand = step.above(dy);
            if (!level.isLoaded(cand) || level.isOutsideBuildHeight(cand.below())) continue;
            BlockState f0 = level.getBlockState(cand);
            BlockState f1 = level.getBlockState(cand.above());
            BlockState base = level.getBlockState(cand.below());
            if (!f0.getFluidState().isEmpty() || !f1.getFluidState().isEmpty() || !base.getFluidState().isEmpty()) {
                continue;
            }
            boolean pass0 = f0.isAir() || isNaturalClearableAboveGround(f0);
            boolean pass1 = f1.isAir() || isNaturalClearableAboveGround(f1);
            boolean solidUnder = !base.isAir() && !base.getCollisionShape(level, cand.below()).isEmpty()
                    && !base.is(BlockTags.LEAVES);
            if (pass0 && pass1 && solidUnder) {
                return true;
            }
        }
        return mode == SettlementRecord.ElevationMode.WATERFRONT
                && SafeCustodyDestination.validate(level, releaseWorld, 0).isPresent();
    }

    private static boolean hasSkyIslandWalkExit(ServerLevel level, BlockPos releaseWorld, Direction outwardFacing,
                                                Set<BlockPos> affectedFootprint) {
        BlockPos directBelow = releaseWorld.below();
        BlockState directState = level.getBlockState(directBelow);
        if (isLoadBearingGround(level, directBelow, directState, SettlementRecord.ElevationMode.SKY)) {
            return true;
        }
        // Allow at most a 2-block bridge from an ALREADY island-supported building to adjacent island ground
        for (int step = 1; step <= 2; step++) {
            BlockPos foot = releaseWorld.relative(outwardFacing, step).immutable();
            BlockPos deck = foot.below().immutable();
            if (!level.isLoaded(deck) || !level.isLoaded(foot.above()) || level.isOutsideBuildHeight(deck.below())) {
                return false;
            }
            BlockState deckState = level.getBlockState(deck);
            BlockState s0 = level.getBlockState(foot);
            BlockState s1 = level.getBlockState(foot.above());
            if (level.getBlockEntity(deck) != null || level.getBlockEntity(foot) != null
                    || !deckState.getFluidState().isEmpty() || !s0.getFluidState().isEmpty() || !s1.getFluidState().isEmpty()
                    || isProtectedFunctionalBlock(s0) || isProtectedFunctionalBlock(s1)) {
                return false;
            }
            if ((!s0.isAir() && !isNaturalClearableAboveGround(s0))
                    || (!s1.isAir() && !isNaturalClearableAboveGround(s1))) {
                return false;
            }
            affectedFootprint.add(deck);
            affectedFootprint.add(foot);
            affectedFootprint.add(foot.above().immutable());
            if (isLoadBearingGround(level, deck, deckState, SettlementRecord.ElevationMode.SKY)
                    && isLoadBearingGround(level, deck.below(), level.getBlockState(deck.below()),
                            SettlementRecord.ElevationMode.SKY)) {
                return true;
            }
            if (!deckState.isAir() && !deckState.canBeReplaced() && !isNaturalClearableAboveGround(deckState)) {
                return false;
            }
        }
        return false;
    }

    static int effectiveSupportDrop(JailTemplate tpl, SettlementRecord.ElevationMode mode) {
        return switch (mode) {
            case WATERFRONT -> MAX_WATERFRONT_PILING;
            case SKY, END -> Math.min(3, Math.max(2, tpl.maxSupportDrop()));
            case CAVE -> Math.min(4, Math.max(2, tpl.maxSupportDrop()));
            case SURFACE -> Math.min(6, Math.max(3, tpl.maxSupportDrop()));
        };
    }

    /**
     * Measures downward drop to verified 2-block-thick natural load-bearing ground, recording every intermediate
     * foundation/piling position into {@code affectedFootprint} for claim and protection checks. Returns {@code -1}
     * if no verified bearing substrate is reached within {@code maxDrop}.
     */
    private static int measureDropToBearingGround(ServerLevel level, BlockPos pos, int maxDrop,
                                                  SettlementRecord.ElevationMode mode,
                                                  Set<BlockPos> affectedFootprint) {
        for (int d = 0; d <= maxDrop; d++) {
            BlockPos check = pos.below(d).immutable();
            BlockPos sub = check.below();
            if (level.isOutsideBuildHeight(sub) || !level.isLoaded(check)) {
                return -1;
            }
            BlockState s = level.getBlockState(check);
            if (d > 0) {
                if (level.getBlockEntity(check) != null || isProtectedFunctionalBlock(s)) {
                    return -1;
                }
            }
            if (isLoadBearingGround(level, check, s, mode)
                    && isLoadBearingGround(level, sub, level.getBlockState(sub), mode)) {
                return d;
            }
            if (!s.getFluidState().isEmpty()) {
                if (mode != SettlementRecord.ElevationMode.WATERFRONT || !s.getFluidState().is(FluidTags.WATER)) {
                    return -1;
                }
            } else if (d > 0 && !s.isAir() && !s.canBeReplaced() && !isNaturalClearableAboveGround(s)) {
                return -1; // Hit a non-bearing artificial block (roof, plank hull, leaf canopy, chest, etc.)
            }
            if (d > 0) {
                affectedFootprint.add(check);
            }
        }
        return -1;
    }

    private static boolean overlapsProtectedStructurePiece(ServerLevel level, BoundingBox jailBb,
                                                           SettlementRecord.ElevationMode mode) {
        ChunkPos cMin = new ChunkPos(jailBb.minX() >> 4, jailBb.minZ() >> 4);
        ChunkPos cMax = new ChunkPos(jailBb.maxX() >> 4, jailBb.maxZ() >> 4);
        for (int cx = cMin.x; cx <= cMax.x; cx++) {
            for (int cz = cMin.z; cz <= cMax.z; cz++) {
                List<StructureStart> starts = level.structureManager().startsForStructure(new ChunkPos(cx, cz), s -> true);
                for (StructureStart start : starts) {
                    if (!start.isValid()) continue;
                    for (StructurePiece piece : start.getPieces()) {
                        if (!piece.getBoundingBox().intersects(jailBb)) continue;
                        if (isBenignRoadOrStreetPiece(piece, mode)) continue;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isBenignRoadOrStreetPiece(StructurePiece piece, SettlementRecord.ElevationMode mode) {
        if (piece instanceof PoolElementStructurePiece pool) {
            String desc = pool.getElement().toString().toLowerCase(Locale.ROOT);
            if (desc.contains("bridge")) {
                return false; // Never treat a suspended bridge piece as an overwritable street plot!
            }
            if (mode == SettlementRecord.ElevationMode.SKY) {
                return false;
            }
            return desc.contains("street") || desc.contains("road") || desc.contains("path")
                    || desc.contains("terminator");
        }
        return false;
    }

    private static boolean isProtectedFunctionalBlock(BlockState state) {
        return state.is(Blocks.BELL)
                || state.is(BlockTags.BEDS)
                || state.is(BlockTags.DOORS)
                || state.getBlock() instanceof CropBlock
                || state.is(BlockTags.FENCES)
                || state.is(BlockTags.FENCE_GATES)
                || state.is(BlockTags.WALLS)
                || state.is(Blocks.CRAFTING_TABLE)
                || state.is(Blocks.CHEST)
                || state.is(Blocks.TRAPPED_CHEST)
                || state.is(Blocks.BARREL)
                || state.is(Blocks.FURNACE)
                || state.is(Blocks.SMOKER)
                || state.is(Blocks.BLAST_FURNACE)
                || state.is(Blocks.BREWING_STAND)
                || state.is(Blocks.LECTERN)
                || state.is(Blocks.SMITHING_TABLE)
                || state.is(Blocks.FLETCHING_TABLE)
                || state.is(Blocks.CARTOGRAPHY_TABLE)
                || state.is(Blocks.LOOM)
                || state.is(Blocks.STONECUTTER)
                || state.is(Blocks.GRINDSTONE)
                || state.is(Blocks.ANVIL)
                || state.is(Blocks.CHIPPED_ANVIL)
                || state.is(Blocks.DAMAGED_ANVIL)
                || state.is(Blocks.CAULDRON)
                || state.is(Blocks.WATER_CAULDRON)
                || state.is(Blocks.COMPOSTER);
    }

    /**
     * Verified natural load-bearing terrain substrate. Explicitly rejects planks, logs, wool, leaves, glass, stairs,
     * slabs, trapdoors, fences, ship hulls, roofs and fluids.
     */
    public static boolean isLoadBearingGround(ServerLevel level, BlockPos pos, BlockState state,
                                              SettlementRecord.ElevationMode mode) {
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.PLANKS) || state.is(BlockTags.LOGS)
                || state.is(BlockTags.WOOL) || state.is(BlockTags.WOOL_CARPETS)
                || state.getBlock() instanceof StairBlock
                || state.getBlock() instanceof SlabBlock
                || state.getBlock() instanceof TrapDoorBlock) {
            return false;
        }
        return isSafeReplaceableGround(level, pos, state);
    }

    static boolean isSafeReplaceableGround(ServerLevel level, BlockPos pos, BlockState state) {
        if ((!state.isSolidRender(level, pos) && !state.is(Blocks.DIRT_PATH))
                || isProtectedFunctionalBlock(state)
                || level.getBlockEntity(pos) != null) {
            return false;
        }
        return state.is(BlockTags.DIRT)
                || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(BlockTags.SAND)
                || state.is(BlockTags.TERRACOTTA)
                || state.is(BlockTags.NYLIUM)
                || state.is(BlockTags.SOUL_SPEED_BLOCKS)
                || state.is(Blocks.END_STONE)
                || state.is(Blocks.END_STONE_BRICKS)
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
                || state.is(Blocks.SANDSTONE)
                || state.is(Blocks.SMOOTH_SANDSTONE)
                || state.is(Blocks.RED_SANDSTONE)
                || state.is(Blocks.SMOOTH_RED_SANDSTONE)
                || state.is(Blocks.BEDROCK)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.COBBLESTONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.END_STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.SANDSTONE_BLOCKS);
    }

    static boolean isNaturalClearableAboveGround(BlockState state) {
        return state.isAir()
                || (state.canBeReplaced() && state.getFluidState().isEmpty())
                || state.is(BlockTags.FLOWERS)
                || state.is(BlockTags.SAPLINGS)
                || state.is(BlockTags.LEAVES)
                || state.is(Blocks.SNOW)
                || state.is(Blocks.SHORT_GRASS)
                || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN)
                || state.is(Blocks.LARGE_FERN)
                || state.is(Blocks.DEAD_BUSH)
                || state.is(Blocks.VINE)
                || state.is(Blocks.COBWEB);
    }

    static RejectReason townstead(ServerLevel level, BlockPos min, BlockPos max) {
        return townstead(level, min, max, false);
    }

    static RejectReason townstead(ServerLevel level, BlockPos min, BlockPos max, boolean standing) {
        if (!TownsteadBridge.installed()) {
            return RejectReason.NONE;
        }
        boolean enumeration = TownsteadBridge.has(TownsteadCapability.BUILDING_ENUMERATION);
        boolean facade = TownsteadBridge.has(TownsteadCapability.READ_BUILDING);
        if (!enumeration && !facade) {
            return RejectReason.NONE;
        }
        for (BlockPos probe : List.of(min, max, new BlockPos(min.getX(), min.getY(), max.getZ()),
                new BlockPos(max.getX(), min.getY(), min.getZ()))) {
            if (enumeration) {
                TownsteadQueryResult<List<TownsteadBuildingView>> result = TownsteadBridge.buildingsAt(level, probe);
                List<TownsteadBuildingView> here = result.orElse(null);
                if (here == null) {
                    return RejectReason.UNANSWERABLE;
                }
                for (TownsteadBuildingView building : here) {
                    if (building != null && building.intersects(min.getX(), min.getY(), min.getZ(),
                            max.getX(), max.getY(), max.getZ()) && !(standing && compatible(building, min, max))) {
                        return RejectReason.OVERLAPS_BUILDING_OR_PIECE;
                    }
                }
                continue;
            }
            TownsteadQueryResult<TownsteadBuildingView> single = TownsteadBridge.buildingAt(level, probe);
            if (single.isFailed()) {
                return RejectReason.UNANSWERABLE;
            }
            if (single.isAvailable() && !(standing && compatible(single.orElse(null), min, max))) {
                return RejectReason.OVERLAPS_BUILDING_OR_PIECE;
            }
        }
        return RejectReason.NONE;
    }

    static boolean compatible(TownsteadBuildingView building, BlockPos min, BlockPos max) {
        return building != null && ("prison".equals(building.type()) || !JailBounds.conflicts(min, max,
                new BlockPos(building.minX(), building.minY(), building.minZ()),
                new BlockPos(building.maxX(), building.maxY(), building.maxZ())));
    }
}
