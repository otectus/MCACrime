package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.HoldingCellService;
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
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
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
import java.util.List;

/**
 * Full preflight site validator for permanent jail templates: chunk readiness without force-loading, slope and
 * elevation resolution (surface, waterfront, sky, cave, end), fluid/border/height checks, MCA/Townstead/claim
 * boundaries, block entities, crops, roads, bells, workstations and third-party pieces (0.9.7).
 */
public final class JailSiteValidator {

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

    public record ValidationResult(RejectReason reason, @Nullable BlockPos resolvedOrigin) {
        public boolean ok() {
            return reason == RejectReason.NONE && resolvedOrigin != null;
        }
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

        int spanX = tpl.worldSpanX(outwardFacing);
        int spanZ = tpl.worldSpanZ(outwardFacing);

        // 1. Verify horizontal chunks & world border across building + approach + 2-block safety buffer
        BlockPos releaseOffset = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, outwardFacing);
        int minColX = Math.min(candidateXZ.getX() - 2, candidateXZ.getX() + releaseOffset.getX() - 1);
        int maxColX = Math.max(candidateXZ.getX() + spanX + 1, candidateXZ.getX() + releaseOffset.getX() + 1);
        int minColZ = Math.min(candidateXZ.getZ() - 2, candidateXZ.getZ() + releaseOffset.getZ() - 1);
        int maxColZ = Math.max(candidateXZ.getZ() + spanZ + 1, candidateXZ.getZ() + releaseOffset.getZ() + 1);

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

        // 2. Resolve base Y respecting settlement elevation mode (surface / waterfront / sky / cave / end)
        Integer baseY = resolveBaseY(level, settlement, tpl, candidateXZ, outwardFacing);
        if (baseY == null) {
            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
        }
        BlockPos origin = new BlockPos(candidateXZ.getX(), baseY, candidateXZ.getZ());
        BlockPos min = tpl.worldMin(origin, outwardFacing);
        BlockPos max = tpl.worldMax(origin, outwardFacing);
        if (level.isOutsideBuildHeight(min)
                || level.isOutsideBuildHeight(max.above())) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }
        if (level.dimensionType().hasCeiling() && max.getY() >= level.dimensionType().logicalHeight() - 1) {
            return new ValidationResult(RejectReason.BORDER_OR_HEIGHT, null);
        }

        // 3. Preflight every placement position + slope foundation/stilts + entrance/approach/release
        int groundY = origin.getY() - 1;
        List<BlockPos> footprint = new ArrayList<>();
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
                    BlockPos pos = tpl.transform(lx, ly, lz, origin, outwardFacing);
                    footprint.add(pos);

                    if (!level.isLoaded(pos) || level.isOutsideBuildHeight(pos)) {
                        return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
                    }
                    BlockState existing = level.getBlockState(pos);
                    if (level.getBlockEntity(pos) != null || isProtectedFunctionalBlock(existing)) {
                        return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
                    }
                    if (!existing.getFluidState().isEmpty()) {
                        boolean waterfrontFill = settlement.elevationMode() == SettlementRecord.ElevationMode.WATERFRONT
                                && existing.getFluidState().is(FluidTags.WATER)
                                && (role == JailTemplate.Role.FOUNDATION || role == JailTemplate.Role.SUPPORT_PILLAR);
                        if (!waterfrontFill) {
                            return new ValidationResult(RejectReason.FLUID_HAZARD, null);
                        }
                    }

                    int supportDrop = effectiveSupportDrop(tpl, settlement.elevationMode());
                    if (role == JailTemplate.Role.SUPPORT_PILLAR) {
                        if (!canDropSupportToSolid(level, pos, supportDrop, settlement.elevationMode())) {
                            return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                        }
                        continue;
                    }
                    if (pos.getY() < origin.getY()) {
                        if (existing.isAir() || existing.canBeReplaced() || isNaturalClearableAboveGround(existing)
                                || (settlement.elevationMode() == SettlementRecord.ElevationMode.WATERFRONT
                                        && existing.getFluidState().is(FluidTags.WATER))) {
                            if (settlement.elevationMode() == SettlementRecord.ElevationMode.SKY
                                    || settlement.elevationMode() == SettlementRecord.ElevationMode.END) {
                                // Sky/End edge deck allowed when island support was verified
                            } else if (!canDropSupportToSolid(level, pos, supportDrop,
                                    settlement.elevationMode())) {
                                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
                            }
                        } else if ((settlement.elevationMode() == SettlementRecord.ElevationMode.SKY
                                || settlement.elevationMode() == SettlementRecord.ElevationMode.END)
                                && existing.isSolidRender(level, pos) && existing.getFluidState().isEmpty()
                                && !isProtectedFunctionalBlock(existing) && level.getBlockEntity(pos) == null) {
                            // Sky/End deck footing may rest cleanly on existing solid dry island blocks
                        } else if (!isSafeReplaceableGround(level, pos, existing)) {
                            return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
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

        // Verify approach steps and exterior release point (no drops into void/lava/water, clear 2 high)
        for (BlockPos localApp : tpl.approachPath()) {
            BlockPos wp = tpl.transform(localApp, origin, outwardFacing);
            footprint.add(wp);
            if (!level.isLoaded(wp)) return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
            BlockState belowState = level.getBlockState(wp);
            if (level.getBlockEntity(wp) != null || isProtectedFunctionalBlock(belowState)) {
                return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
            }
            if (!belowState.getFluidState().isEmpty() && settlement.elevationMode() != SettlementRecord.ElevationMode.WATERFRONT) {
                return new ValidationResult(RejectReason.FLUID_HAZARD, null);
            }
            if (settlement.elevationMode() != SettlementRecord.ElevationMode.SKY
                    && settlement.elevationMode() != SettlementRecord.ElevationMode.END
                    && (belowState.isAir() || belowState.canBeReplaced() || isNaturalClearableAboveGround(belowState))
                    && !canDropSupportToSolid(level, wp, effectiveSupportDrop(tpl, settlement.elevationMode()),
                            settlement.elevationMode())) {
                return new ValidationResult(RejectReason.SLOPE_OR_TERRAIN, null);
            }
        }
        BlockPos releaseWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing);
        if (!level.isLoaded(releaseWorld) || !level.isLoaded(releaseWorld.below())) {
            return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
        }
        // Release spot above floor (if approach provides a step block at release.below(), check after floor placement assumption or solid existing!)
        boolean approachCoversReleaseBase = false;
        for (BlockPos localApp : tpl.approachPath()) {
            if (tpl.transform(localApp, origin, outwardFacing).equals(releaseWorld.below())) {
                approachCoversReleaseBase = true;
                break;
            }
        }
        if (!approachCoversReleaseBase && SafeCustodyDestination.validate(level, releaseWorld, 1).isEmpty()) {
            return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
        }
        if (approachCoversReleaseBase) {
            BlockState r0 = level.getBlockState(releaseWorld);
            BlockState r1 = level.getBlockState(releaseWorld.above());
            if ((!r0.isAir() && !isNaturalClearableAboveGround(r0)) || (!r1.isAir() && !isNaturalClearableAboveGround(r1))
                    || !r0.getFluidState().isEmpty() || !r1.getFluidState().isEmpty()) {
                return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
            }
        }
        if (settlement.elevationMode() == SettlementRecord.ElevationMode.SKY
                && !hasSkyGangplankLanding(level, releaseWorld, outwardFacing)) {
            return new ValidationResult(RejectReason.NO_SAFE_RELEASE, null);
        }

        // 4. Reject existing buildings, crops, entities, block entities, active/building permanent jails & holding cells
        AABB checkBox = AABB.encapsulatingFullBlocks(min, max).inflate(1.0D);
        for (McaHandles.BuildingView bv : mcaBuildings) {
            if (checkBox.intersects(AABB.encapsulatingFullBlocks(bv.min(), bv.max()))) {
                return new ValidationResult(RejectReason.OVERLAPS_BUILDING_OR_PIECE, null);
            }
        }
        if (store.excluded(level.dimension().location(), min, max, false))
            return new ValidationResult(RejectReason.OVERLAPS_EXISTING_JAIL, null);
        for (PermanentJail other : store.jailsIn(level.dimension().location())) {
            if (PermanentJails.overlaps(other.min().offset(-1, -1, -1), other.max().offset(1, 1, 1), min, max)) {
                return new ValidationResult(RejectReason.OVERLAPS_EXISTING_JAIL, null);
            }
        }
        for (HoldingCell cell : CrimeWorldData.get(level.getServer()).holdingCells()) {
            if (cell.dim().equals(level.dimension().location())
                    && cell.anchor().distSqr(origin) <= 12.0D * 12.0D) {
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

        // Check nearby 1-block shell margin for crops, roads/workstations/chests/other builds
        for (BlockPos edgePos : BlockPos.betweenClosed(min.offset(-1, 0, -1), max.offset(1, 1, 1))) {
            if (edgePos.getX() >= min.getX() && edgePos.getX() <= max.getX()
                    && edgePos.getZ() >= min.getZ() && edgePos.getZ() <= max.getZ()) {
                continue;
            }
            if (!level.isLoaded(edgePos)) {
                return new ValidationResult(RejectReason.UNLOADED_CHUNKS, null);
            }
            BlockState s = level.getBlockState(edgePos);
            if (s.getBlock() instanceof CropBlock || level.getBlockEntity(edgePos) != null) {
                return new ValidationResult(RejectReason.PROTECTED_BLOCK_OR_ENTITY, null);
            }
        }

        // 5. Third-party StructurePiece bounds check (skipping road/street pieces and giant whole-town container pieces)
        if (!singleGiantPieceBox) {
            BoundingBox jailBb = new BoundingBox(min.getX() - 1, min.getY(), min.getZ() - 1,
                    max.getX() + 1, max.getY() + 1, max.getZ() + 1);
            if (overlapsProtectedStructurePiece(level, jailBb)) {
                return new ValidationResult(RejectReason.OVERLAPS_BUILDING_OR_PIECE, null);
            }
        }

        // 6. Claim / spawn protection & Townstead fail-closed check
        if (!JailConstructionPolicy.allows(level, footprint)) {
            return new ValidationResult(RejectReason.CLAIMED_OR_PROTECTED, null);
        }
        RejectReason ts = townstead(level, min, max);
        if (ts != RejectReason.NONE) {
            return new ValidationResult(ts, null);
        }
        return new ValidationResult(RejectReason.NONE, origin);
    }

    @Nullable
    private static Integer resolveBaseY(ServerLevel level, SettlementRecord settlement, JailTemplate tpl,
                                        BlockPos candidateXZ, Direction outward) {
        int sx = tpl.worldSpanX(outward);
        int sz = tpl.worldSpanZ(outward);
        int[] xs = { candidateXZ.getX(), candidateXZ.getX() + sx - 1, candidateXZ.getX() + sx / 2 };
        int[] zs = { candidateXZ.getZ(), candidateXZ.getZ() + sz - 1, candidateXZ.getZ() + sz / 2 };

        switch (settlement.elevationMode()) {
            case CAVE -> {
                int targetCenterY = settlement.center().getY();
                int[] found = new int[xs.length * zs.length];
                int n = 0;
                for (int x : xs) {
                    for (int z : zs) {
                        Integer cy = findCavernFloorY(level, x, z, targetCenterY, tpl.maxY() + 2);
                        if (cy == null) return null;
                        found[n++] = cy;
                    }
                }
                Arrays.sort(found, 0, n);
                if (found[n - 1] - found[0] > 3) return null;
                return found[n / 2];
            }
            case SKY, END -> {
                int refY = settlement.center().getY();
                boolean isSky = settlement.elevationMode() == SettlementRecord.ElevationMode.SKY;
                int[] yRange = floatingYRange(
                        level.getMinBuildHeight(), level.getMaxBuildHeight(), refY,
                        settlement.boundsMin().getY(), settlement.boundsMax().getY(), isSky);
                int minY = yRange[0];
                int maxY = yRange[1];
                BlockPos entr = tpl.transform(tpl.entranceDoor(), new BlockPos(candidateXZ.getX(), 0, candidateXZ.getZ()), outward);
                BlockPos rel = tpl.transform(tpl.releasePoint(), new BlockPos(candidateXZ.getX(), 0, candidateXZ.getZ()), outward);
                if (isSky) {
                    Integer y = findFloatingPlatformY(level, entr.getX(), entr.getZ(), refY, minY, maxY);
                    if (y != null) return y;
                    y = findFloatingPlatformY(level, rel.getX(), rel.getZ(), refY, minY, maxY);
                    if (y != null) return y;
                    for (int step = 1; step <= 3; step++) {
                        BlockPos link = rel.relative(outward, step);
                        y = findFloatingPlatformY(level, link.getX(), link.getZ(), refY, minY, maxY);
                        if (y != null) return y;
                    }
                    return null;
                }
                Integer entrY = findFloatingPlatformY(level, entr.getX(), entr.getZ(), refY, minY, maxY);
                if (entrY == null) {
                    entrY = findFloatingPlatformY(level, rel.getX(), rel.getZ(), refY, minY, maxY);
                }
                if (entrY == null) return null;
                int n = 1;
                for (int i = 0; i < 2; i++) {
                    for (int j = 0; j < 2; j++) {
                        Integer cy = findFloatingPlatformY(level, xs[i], zs[j], entrY, minY, maxY);
                        if (cy != null && Math.abs(cy - entrY) <= 3) {
                            n++;
                        }
                    }
                }
                if (n < 2) return null;
                return entrY;
            }
            case WATERFRONT -> {
                int seaY = level.getSeaLevel();
                int[] heights = new int[xs.length * zs.length];
                int n = 0;
                for (int x : xs) {
                    for (int z : zs) {
                        int solidY = naturalSurfaceHeight(level, x, z);
                        boolean waterCol = level.getFluidState(new BlockPos(x, seaY - 1, z)).is(FluidTags.WATER);
                        heights[n++] = waterCol ? Math.max(solidY, seaY) : solidY;
                    }
                }
                Arrays.sort(heights);
                int minEff = heights[0];
                int maxEff = heights[n - 1];
                if (maxEff - minEff > Math.max(4, tpl.maxSupportDrop())) return null;
                BlockPos rel = tpl.transform(tpl.releasePoint(), new BlockPos(candidateXZ.getX(), 0, candidateXZ.getZ()), outward);
                int relSolidY = naturalSurfaceHeight(level, rel.getX(), rel.getZ());
                boolean relWater = level.getFluidState(new BlockPos(rel.getX(), seaY - 1, rel.getZ())).is(FluidTags.WATER);
                int relEffY = relWater ? Math.max(relSolidY, seaY) : relSolidY;
                return Math.max(Math.max(seaY + 1, relEffY), maxEff);
            }
            default -> { // SURFACE
                int[] heights = new int[xs.length * zs.length];
                int n = 0;
                for (int x : xs) {
                    for (int z : zs) {
                        heights[n++] = naturalSurfaceHeight(level, x, z);
                    }
                }
                Arrays.sort(heights);
                int minH = heights[0];
                int maxH = heights[n - 1];
                int maxSlope = Math.min(6, Math.max(4, tpl.maxSupportDrop()));
                if (maxH - minH > maxSlope) {
                    return null;
                }
                return maxH;
            }
        }
    }

    private static int naturalSurfaceHeight(ServerLevel level, int x, int z) {
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        for (int step = 0; step < 4 && h > level.getMinBuildHeight() + 2; step++) {
            BlockState below = level.getBlockState(new BlockPos(x, h - 1, z));
            if (isNaturalClearableAboveGround(below)) {
                h--;
            } else {
                break;
            }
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
            BlockState bs = level.getBlockState(below);
            if (!bs.isSolidRender(level, below) || !isSafeReplaceableGround(level, below, bs)) {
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

    @Nullable
    private static Integer findFloatingPlatformY(ServerLevel level, int x, int z, int targetY, int minY, int maxY) {
        Integer best = null;
        int bestDist = Integer.MAX_VALUE;
        for (int y = maxY; y >= minY; y--) {
            BlockPos p = new BlockPos(x, y, z);
            BlockPos below = p.below();
            BlockState sBelow = level.getBlockState(below);
            BlockState sAt = level.getBlockState(p);
            BlockState sAbove = level.getBlockState(p.above());
            if (!sBelow.isAir() && sBelow.getFluidState().isEmpty()
                    && !isProtectedFunctionalBlock(sBelow)
                    && !sBelow.getCollisionShape(level, below).isEmpty()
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

    private static boolean hasSkyGangplankLanding(ServerLevel level, BlockPos releaseWorld, Direction outwardFacing) {
        BlockPos directBelow = releaseWorld.below();
        BlockState directState = level.getBlockState(directBelow);
        if (!directState.isAir() && directState.getFluidState().isEmpty()
                && !isProtectedFunctionalBlock(directState)
                && !directState.getCollisionShape(level, directBelow).isEmpty()) {
            return true;
        }
        for (int step = 1; step <= 3; step++) {
            BlockPos foot = releaseWorld.relative(outwardFacing, step);
            BlockPos deck = foot.below();
            if (!level.isLoaded(deck) || !level.isLoaded(foot.above()) || level.isOutsideBuildHeight(deck)) {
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
            if (!deckState.isAir() && !isProtectedFunctionalBlock(deckState)
                    && !deckState.getCollisionShape(level, deck).isEmpty()) {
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
            case WATERFRONT -> Math.max(tpl.maxSupportDrop(), 24);
            case SURFACE -> Math.max(tpl.maxSupportDrop(), 6);
            default -> tpl.maxSupportDrop();
        };
    }

    private static boolean canDropSupportToSolid(ServerLevel level, BlockPos pos, int maxDrop,
                                                 SettlementRecord.ElevationMode mode) {
        int consecutiveWater = 0;
        for (int d = 0; d <= maxDrop; d++) {
            BlockPos check = pos.below(d);
            if (level.isOutsideBuildHeight(check) || !level.isLoaded(check)) return false;
            BlockState s = level.getBlockState(check);
            if (s.isSolidRender(level, check) && isSafeReplaceableGround(level, check, s)) {
                return true;
            }
            if (!s.getFluidState().isEmpty()) {
                if (mode != SettlementRecord.ElevationMode.WATERFRONT || !s.getFluidState().is(FluidTags.WATER)) {
                    return false;
                }
                consecutiveWater++;
                if (d >= 1 && consecutiveWater >= 2) {
                    // Buoyant pier piling: 2+ water blocks below the deck with no lava below supports an ocean pier.
                    return true;
                }
            } else {
                consecutiveWater = 0;
            }
        }
        return false;
    }

    private static boolean overlapsProtectedStructurePiece(ServerLevel level, BoundingBox jailBb) {
        ChunkPos cMin = new ChunkPos(jailBb.minX() >> 4, jailBb.minZ() >> 4);
        ChunkPos cMax = new ChunkPos(jailBb.maxX() >> 4, jailBb.maxZ() >> 4);
        for (int cx = cMin.x; cx <= cMax.x; cx++) {
            for (int cz = cMin.z; cz <= cMax.z; cz++) {
                List<StructureStart> starts = level.structureManager().startsForStructure(new ChunkPos(cx, cz), s -> true);
                for (StructureStart start : starts) {
                    if (!start.isValid()) continue;
                    for (StructurePiece piece : start.getPieces()) {
                        if (!piece.getBoundingBox().intersects(jailBb)) continue;
                        if (isBenignRoadOrStreetPiece(piece)) continue;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isBenignRoadOrStreetPiece(StructurePiece piece) {
        if (piece instanceof PoolElementStructurePiece pool) {
            String desc = pool.getElement().toString().toLowerCase();
            return desc.contains("street") || desc.contains("road") || desc.contains("path")
                    || desc.contains("terminator") || desc.contains("bridge");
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
                || state.is(Blocks.COMPOSTER);
    }

    static boolean isSafeReplaceableGround(ServerLevel level, BlockPos pos, BlockState state) {
        if (!state.isSolidRender(level, pos) || isProtectedFunctionalBlock(state)) {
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
                || state.is(Blocks.RED_SANDSTONE)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.COBBLESTONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.END_STONES)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.SANDSTONE_BLOCKS);
    }

    static boolean isNaturalClearableAboveGround(BlockState state) {
        return state.isAir()
                || state.canBeReplaced()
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

    /**
     * @param standing the site is a building that already stands. Townstead reads the same MCA buildings, so a prison
     *                 there is this one, and a neighbour may share its wall. New construction may touch neither.
     */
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
