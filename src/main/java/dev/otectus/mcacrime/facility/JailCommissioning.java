package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.BunkBlock;
import dev.otectus.mcacrime.block.CellDoorBlock;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.Structure;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Settlement-wide permanent jail commissioning orchestrator (0.8.0 review E3; redesigned 0.9.7).
 *
 * <p>Works with both MCA village discovery and structure-backed settlement records (vanilla, TONI's, CTOV,
 * Towns & Towers, Integrated Villages, Repurposed Structures, Terralith, MMV, Sky/Cave/End villages). Uses a
 * resumable deterministic search bounded per server tick, matches local village architecture, honors policy and
 * capacity limits before touching any block, and rolls back only unchanged placements on failure.
 */
public final class JailCommissioning {

    /** Why commissioning did not build. */
    public enum Refusal { NONE, UNAVAILABLE, NO_VILLAGE, NO_SITE, UNANSWERABLE, ALREADY, READ_ONLY, FAILED, FULL }

    public record Outcome(@Nullable PermanentJail jail, Refusal refusal) {
    }

    private static int levelCursor;
    private static int settlementCursor;

    private JailCommissioning() {
    }

    static void clearRuntimeCaches() {
        levelCursor = 0;
        settlementCursor = 0;
    }

    /**
     * One bounded commissioning pass: reconciles loaded MCA villages with settlement records, and when automatic
     * commissioning (or an operator-started backfill) is active, steps search/build for at most one settlement per tick.
     */
    public static void tick(MinecraftServer server) {
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return;
        }
        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        if (levels.isEmpty()) {
            return;
        }
        boolean autoOn = store.policy() != JailProvisioning.LEGACY_TEMPORARY
                && store.autoCommission() && autoCommissionAllowed();
        boolean backfillOn = store.policy() != JailProvisioning.LEGACY_TEMPORARY && store.backfillActive();
        ServerLevel activeLevel = null;
        for (int l = 0; l < levels.size(); l++) {
            ServerLevel candidateLevel = levels.get(Math.floorMod(levelCursor + l, levels.size()));
            long lvlNow = candidateLevel.getGameTime();
            if (lvlNow % 40L == 0L || candidateLevel.dimension().location().equals(server.overworld().dimension().location())) {
                SettlementIdentityResolver.reconcileMcaVillages(candidateLevel, store, lvlNow);
            }
            if ((autoOn || backfillOn) && activeLevel == null) {
                for (SettlementRecord rec : store.settlementsIn(candidateLevel.dimension().location())) {
                    if (isEligibleForPass(store, rec, autoOn, backfillOn, lvlNow)) {
                        activeLevel = candidateLevel;
                        levelCursor = Math.floorMod(levelCursor + l + 1, levels.size());
                        break;
                    }
                }
            }
        }
        if ((!autoOn && !backfillOn) || activeLevel == null || !store.hasCapacityForNewJail()) {
            return;
        }
        long now = activeLevel.getGameTime();

        List<SettlementRecord> list = store.settlementsIn(activeLevel.dimension().location());
        if (list.isEmpty()) {
            return;
        }

        int n = list.size();
        for (int i = 0; i < n; i++) {
            SettlementRecord rec = list.get(Math.floorMod(settlementCursor + i, n));
            if (!isEligibleForPass(store, rec, autoOn, backfillOn, now)) {
                continue;
            }
            settlementCursor = Math.floorMod(settlementCursor + i + 1, n);
            processSettlement(activeLevel, store, rec, now);
            return;
        }
    }

    private static boolean isEligibleForPass(PermanentJailStore store, SettlementRecord rec,
                                             boolean autoOn, boolean backfillOn, long now) {
        if (rec.status() == SettlementRecord.Status.COMMISSIONED
                || rec.status() == SettlementRecord.Status.ADOPTED
                || rec.status() == SettlementRecord.Status.DEMOLISHED
                || rec.status() == SettlementRecord.Status.EXCLUDED) {
            return false;
        }
        if (rec.intakeDeferred() || rec.status() == SettlementRecord.Status.DEFERRED_ABANDONED) {
            return false;
        }
        if (rec.nextRetryTick() > now) {
            return false;
        }
        if (!store.hasCapacityForNewJail()) {
            return false;
        }
        if (rec.linkedMcaVillageId() >= 0) {
            String legacyKey = PermanentJails.villageKey(rec.dimension(), rec.linkedMcaVillageId());
            if (store.provisioned(legacyKey)) {
                return false;
            }
            if (hasJail(store, rec.dimension(), rec.linkedMcaVillageId())) {
                return false;
            }
        }
        if (store.provisioned(rec.id())) {
            return false;
        }
        return autoOn || backfillOn;
    }

    private static void processSettlement(ServerLevel level, PermanentJailStore store,
                                          SettlementRecord rec, long now) {
        // Check MCA village prison adoption or existing active jail first
        List<McaHandles.BuildingView> buildings = List.of();
        if (rec.linkedMcaVillageId() >= 0) {
            Object village = McaHandles.village(level, rec.linkedMcaVillageId());
            if (village != null) {
                buildings = McaHandles.villageBuildings(village);
                for (McaHandles.BuildingView building : buildings) {
                    if (!"prison".equals(building.type())) continue;
                    PermanentJails.Registration adopted = PermanentJails.register(level, building.min(), building.max(),
                            "prison", PermanentJail.Origin.MCA_PRISON);
                    if (adopted.jail() != null) {
                        PermanentJail tagged = adopted.jail().withSettlementMetadata(rec.id(), rec.styleId(),
                                "mca_prison", rec.abandoned(), rec.intakeDeferred());
                        store.put(tagged);
                        store.markProvisioned(rec.id());
                        if (rec.linkedMcaVillageId() >= 0) {
                            store.markProvisioned(PermanentJails.villageKey(rec.dimension(), rec.linkedMcaVillageId()));
                        }
                        store.putSettlement(rec.withJail(tagged.id(), SettlementRecord.Status.ADOPTED, now));
                        McaCrime.LOGGER.info("MCA: Crime adopted existing MCA prison for settlement {} at {}",
                                rec.id(), tagged.entrance());
                        return;
                    }
                }
            }
        }

        // Resolve datapack rules, effective radius & templates (including real structure tags)
        Set<ResourceLocation> structureTags = new HashSet<>();
        if (rec.structureId() != null) {
            Registry<Structure> structReg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            structReg.getHolder(ResourceKey.create(Registries.STRUCTURE, rec.structureId())).ifPresent(holder ->
                    holder.tags().map(TagKey::location).forEach(structureTags::add));
        }
        VillageJailRules.Resolution rule = rec.structureId() != null
                ? VillageJailRulesLoader.active().resolve(rec.dimension(), rec.structureId(), rec.structureTypeId(),
                        structureTags, rec.styleId(), rec.abandoned())
                : VillageJailRules.Resolution.unmatched();
        int spanHalf = Math.max(
                Math.abs(rec.boundsMax().getX() - rec.boundsMin().getX()) / 2,
                Math.abs(rec.boundsMax().getZ() - rec.boundsMin().getZ()) / 2);
        int radius = Math.max(searchRadius(), rule.searchRadiusOverride());
        if (spanHalf > 0) {
            radius = Math.max(radius, Math.min(112, spanHalf + 16));
        }

        List<JailTemplate> templates = JailTemplateLoader.selectTemplates(
                rec.styleId(), rec.elevationMode(), rule.templateOverride(), rule.compactTemplateOverride());
        if (templates.isEmpty()) {
            store.putSettlement(rec.withStatus(SettlementRecord.Status.FAILED_NO_SITE,
                    "no_templates_loaded", now + 1200L, now));
            return;
        }

        JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                level, store, rec, templates, buildings, radius, rule.singleGiantPieceBox(),
                JailSiteFinder.DEFAULT_BUDGET_PER_TICK, true);

        switch (step.kind()) {
            case FOUND -> {
                Outcome built = buildTemplate(level, store, rec, step.template(),
                        step.resolvedOrigin(), step.outwardFacing(), buildings, rule.singleGiantPieceBox(), "");
                if (built.jail() != null) {
                    store.markProvisioned(rec.id());
                    if (rec.linkedMcaVillageId() >= 0) {
                        store.markProvisioned(PermanentJails.villageKey(rec.dimension(), rec.linkedMcaVillageId()));
                    }
                    store.putSettlement(rec.withJail(built.jail().id(), SettlementRecord.Status.COMMISSIONED, now));
                    McaCrime.LOGGER.info("MCA: Crime commissioned {} ({}) for {} at {}",
                            step.template().id(), rec.styleId(), rec.id(), built.jail().entrance());
                } else {
                    long backoff = nextBackoff(rec.attemptCount());
                    store.putSettlement(rec.withSearchProgress(step.nextCursor() + 1, now + backoff,
                            "commit_" + built.refusal().name().toLowerCase(),
                            SettlementRecord.Status.FAILED_NO_SITE, now));
                }
            }
            case WAITING_FOR_CHUNKS -> {
                // Transient miss due to unloaded neighboring chunks: retry shortly without exponential penalty!
                store.putSettlement(rec.withStatus(SettlementRecord.Status.PENDING, step.summary(), now + 40L, now));
                if (step.nextCursor() != rec.searchCursor()) {
                    SettlementRecord updated = store.settlement(rec.id());
                    if (updated != null) {
                        store.putSettlement(new SettlementRecord(
                                updated.id(), updated.dimension(), updated.structureId(), updated.structureTypeId(),
                                updated.providerId(), updated.styleId(), updated.elevationMode(),
                                updated.abandoned(), updated.intakeDeferred(), updated.startChunk(),
                                updated.boundsMin(), updated.boundsMax(), updated.center(),
                                updated.linkedMcaVillageId(), updated.mcaVillageName(),
                                updated.status(), updated.pendingReason(), now + 40L,
                                updated.attemptCount(), step.nextCursor(), updated.jailId(),
                                updated.firstSeenTick(), now));
                    }
                }
            }
            case CONTINUE -> {
                SettlementRecord advanced = new SettlementRecord(
                        rec.id(), rec.dimension(), rec.structureId(), rec.structureTypeId(),
                        rec.providerId(), rec.styleId(), rec.elevationMode(),
                        rec.abandoned(), rec.intakeDeferred(), rec.startChunk(),
                        rec.boundsMin(), rec.boundsMax(), rec.center(),
                        rec.linkedMcaVillageId(), rec.mcaVillageName(),
                        SettlementRecord.Status.PENDING, "searching:" + step.summary(), now + 1L,
                        rec.attemptCount(), step.nextCursor(), rec.jailId(),
                        rec.firstSeenTick(), now);
                store.putSettlement(advanced);
            }
            case EXHAUSTED -> {
                long backoff = nextBackoff(rec.attemptCount());
                McaCrime.LOGGER.warn("MCA: Crime found no valid jail site for {} ({}) at {}: {} (retry in {}t)",
                        rec.id(), rec.styleId(), rec.center().toShortString(), step.summary(), backoff);
                store.putSettlement(rec.withSearchProgress(0, now + backoff, step.summary(),
                        SettlementRecord.Status.FAILED_NO_SITE, now));
            }
        }
    }

    private static long nextBackoff(int attempts) {
        return switch (Math.min(attempts, 3)) {
            case 0 -> 400L;   // 20s
            case 1 -> 1200L;  // 60s
            case 2 -> 3600L;  // 3m
            default -> 6000L; // 5m max — never 24,000 ticks
        };
    }

    static boolean hasJail(PermanentJailStore store, ServerLevel level, int villageId) {
        return hasJail(store, level.dimension().location(), villageId);
    }

    static boolean hasJail(PermanentJailStore store, ResourceLocation dim, int villageId) {
        if (villageId < 0) return false;
        for (PermanentJail jail : store.jailsIn(dim)) {
            if (jail.villageId() == villageId && jail.state() != PermanentJail.State.RETIRED) {
                return true;
            }
        }
        return false;
    }

    public static boolean autoCommissionAllowed() {
        try {
            return McaCrimeConfig.COMMON.autoCommissionVillageJails.get()
                    && McaCrimeConfig.COMMON.buildHoldingCell.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    static int searchRadius() {
        try {
            return McaCrimeConfig.COMMON.commissionSearchRadius.get();
        } catch (IllegalStateException notLoaded) {
            return 72;
        }
    }

    /**
     * Explicit operator / harness commissioning near {@code center} (retaining existing signature for callers
     * such as {@code /crime facility commission} and {@code EscortRuntimeChecks}).
     */
    public static Outcome commission(ServerLevel level, int villageId, BlockPos center, String name) {
        PermanentJailStore store = PermanentJails.store(level.getServer());
        if (store == null || !ServerMutationGate.allows(level.getServer())) {
            return new Outcome(null, Refusal.READ_ONLY);
        }
        if (!store.hasCapacityForNewJail()) {
            return new Outcome(null, Refusal.FULL);
        }
        if (villageId >= 0 && hasJail(store, level, villageId)) {
            return new Outcome(null, Refusal.ALREADY);
        }
        Object village = villageId < 0 ? null : McaHandles.village(level, villageId);
        List<McaHandles.BuildingView> buildings = village == null ? List.of() : McaHandles.villageBuildings(village);
        String villageKey = villageId < 0 ? null : PermanentJails.villageKey(level.dimension().location(), villageId);

        for (McaHandles.BuildingView building : buildings) {
            if (!"prison".equals(building.type())) continue;
            PermanentJails.Registration adopted = PermanentJails.register(level, building.min(), building.max(),
                    name.isEmpty() ? "prison" : name, PermanentJail.Origin.MCA_PRISON);
            if (adopted.jail() != null) {
                if (villageKey != null) store.markProvisioned(villageKey);
                return new Outcome(adopted.jail(), Refusal.NONE);
            }
        }

        long now = level.getGameTime();
        SettlementRecord resolved = SettlementIdentityResolver.resolveForPosition(level, store, center).orElse(null);
        String style = resolved != null ? resolved.styleId() : SettlementIdentityResolver.inferBiomeStyle(level, center);
        SettlementRecord.ElevationMode elev = resolved != null
                ? resolved.elevationMode()
                : SettlementRecord.ElevationMode.SURFACE;
        SettlementRecord adhoc = resolved != null ? resolved : new SettlementRecord(
                "adhoc:" + level.dimension().location() + "|" + center.getX() + "," + center.getZ(),
                level.dimension().location(), null, null, "manual", style, elev, false, false,
                null, center.offset(-32, -8, -32), center.offset(32, 16, 32), center, villageId, "",
                SettlementRecord.Status.PENDING, "manual", 0L, 0, 0, null, now, now);

        List<JailTemplate> templates = JailTemplateLoader.selectTemplates(style, elev, null, null);
        int radius = Math.max(searchRadius(), 64);
        JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                level, store, adhoc, templates, buildings, radius, true,
                JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, radius).size(), false);
        if (step.kind() != JailSiteFinder.StepKind.FOUND || step.template() == null || step.resolvedOrigin() == null) {
            return new Outcome(null, Refusal.NO_SITE);
        }
        Outcome built = buildTemplate(level, store, adhoc, step.template(), step.resolvedOrigin(),
                step.outwardFacing(), buildings, true, name);
        if (built.jail() != null) {
            if (villageKey != null) store.markProvisioned(villageKey);
            if (resolved != null) {
                store.putSettlement(resolved.withJail(built.jail().id(), SettlementRecord.Status.COMMISSIONED, now));
            }
        }
        return built;
    }

    /** Outcome of an explicit operator {@code /crime facility retry}. */
    public record RetryResult(boolean found, boolean attempted, @Nullable SettlementRecord updated, String message) {
    }

    /**
     * Explicit operator retry for a settlement ({@code here} picks the nearest settlement record in this dimension;
     * otherwise matches exact ID, case-insensitive prefix or substring). Refuses demolished/excluded records cleanly.
     */
    public static RetryResult retrySettlement(ServerLevel level, String target, BlockPos near) {
        PermanentJailStore store = PermanentJails.store(level.getServer());
        if (store == null || !ServerMutationGate.allows(level.getServer())) {
            return new RetryResult(false, false, null, "World store is read-only.");
        }
        List<SettlementRecord> inDim = store.settlementsIn(level.dimension().location());
        if (inDim.isEmpty()) {
            return new RetryResult(false, false, null, "No settlement records known in this dimension.");
        }
        SettlementRecord match = null;
        if ("here".equalsIgnoreCase(target.trim())) {
            double best = Double.MAX_VALUE;
            for (SettlementRecord rec : inDim) {
                double d = rec.center().distSqr(near);
                if (d < best) {
                    best = d;
                    match = rec;
                }
            }
        } else {
            String q = target.trim().toLowerCase(java.util.Locale.ROOT);
            for (SettlementRecord rec : store.settlements()) {
                String idLower = rec.id().toLowerCase(java.util.Locale.ROOT);
                if (idLower.equals(q) || idLower.startsWith(q) || idLower.contains(q)
                        || (!rec.mcaVillageName().isEmpty()
                            && rec.mcaVillageName().toLowerCase(java.util.Locale.ROOT).equals(q))) {
                    match = rec;
                    break;
                }
            }
        }
        if (match == null) {
            return new RetryResult(false, false, null, "Unknown settlement '" + target + "'.");
        }
        if (match.status() == SettlementRecord.Status.DEMOLISHED) {
            return new RetryResult(true, false, match,
                    "Settlement jail was demolished by players; build manually and run '/crime facility register' instead.");
        }
        if (match.status() == SettlementRecord.Status.EXCLUDED) {
            return new RetryResult(true, false, match,
                    "Settlement " + match.id() + " is excluded by datapack village rules.");
        }
        if (match.status() == SettlementRecord.Status.COMMISSIONED || match.status() == SettlementRecord.Status.ADOPTED) {
            return new RetryResult(true, false, match,
                    "Settlement " + match.id() + " already has a permanent jail (" + match.jailId() + ").");
        }
        if (!store.hasCapacityForNewJail()) {
            return new RetryResult(true, false, match, "Permanent jail capacity limit reached.");
        }
        ServerLevel targetLevel = JailService.resolveLevel(level.getServer(), match.dimension());
        if (targetLevel == null) {
            return new RetryResult(true, false, match, "Dimension " + match.dimension() + " is not loaded.");
        }
        long now = targetLevel.getGameTime();
        SettlementRecord reset = match.withSearchProgress(0, 0L, "operator_retry",
                SettlementRecord.Status.PENDING, now);
        if (reset.abandoned() && reset.intakeDeferred()) {
            reset = reset.withMcaLink(reset.linkedMcaVillageId(), reset.mcaVillageName(), true, now);
        }
        store.putSettlement(reset);
        store.clearProvisioned(reset.id());
        processSettlement(targetLevel, store, reset, now);
        SettlementRecord after = store.settlement(reset.id());
        return new RetryResult(true, true, after,
                after == null ? "Retry finished."
                        : after.status().name().toLowerCase(java.util.Locale.ROOT)
                                + (after.pendingReason().isEmpty() ? "" : " (" + after.pendingReason() + ")"));
    }

    static Outcome buildTemplate(
            ServerLevel level,
            PermanentJailStore store,
            SettlementRecord settlement,
            JailTemplate tpl,
            BlockPos origin,
            Direction outwardFacing,
            List<McaHandles.BuildingView> buildings,
            boolean singleGiantPieceBox,
            String explicitName) {

        if (!store.hasCapacityForNewJail()) {
            return new Outcome(null, Refusal.FULL);
        }
        // Final pre-commit recheck right before placing the first block
        JailSiteValidator.ValidationResult recheck = JailSiteValidator.validate(
                level, store, settlement, tpl, new BlockPos(origin.getX(), 0, origin.getZ()),
                outwardFacing, buildings, singleGiantPieceBox);
        if (!recheck.ok()) {
            return new Outcome(null, recheck.reason() == JailSiteValidator.RejectReason.UNANSWERABLE
                    ? Refusal.UNANSWERABLE : Refusal.NO_SITE);
        }

        int cellsRequested = cellsPerJail();
        List<JailTemplate.PlacedBlock> expanded = tpl.expand(cellsRequested);
        LocalArchitectureSampler.MaterialPalette palette =
                LocalArchitectureSampler.sample(level, settlement.center(), settlement.styleId(), buildings);

        record ConcretePlacement(BlockPos pos, BlockState target, JailTemplate.Role role) {}
        Map<BlockPos, ConcretePlacement> byPos = new LinkedHashMap<>();

        Rotation rot = JailTemplate.rotationFor(outwardFacing);
        boolean skyOrEnd = settlement.elevationMode() == SettlementRecord.ElevationMode.SKY
                || settlement.elevationMode() == SettlementRecord.ElevationMode.END;
        boolean waterfront = settlement.elevationMode() == SettlementRecord.ElevationMode.WATERFRONT;
        int surfaceOrBaseDrop = settlement.elevationMode() == SettlementRecord.ElevationMode.SURFACE
                ? Math.max(tpl.maxSupportDrop(), 6)
                : tpl.maxSupportDrop();
        for (JailTemplate.PlacedBlock pb : expanded) {
            BlockPos worldPos = tpl.transform(pb.local(), origin, outwardFacing).immutable();
            if (skyOrEnd && pb.local().getY() < 0
                    && pb.role() != JailTemplate.Role.FLOOR_CELL && pb.role() != JailTemplate.Role.WALL_CELL) {
                BlockState existingAt = level.getBlockState(worldPos);
                if (existingAt.isSolidRender(level, worldPos) && existingAt.getFluidState().isEmpty()) {
                    continue;
                }
            }
            BlockState target = resolveBlockState(pb, palette, rot, outwardFacing, settlement.abandoned(), worldPos);
            byPos.put(worldPos, new ConcretePlacement(worldPos, target, pb.role()));

            // Extend vertical support columns/foundations downward on slopes and waterfront stilts
            boolean needsSupport = pb.role() == JailTemplate.Role.SUPPORT_PILLAR
                    || pb.role() == JailTemplate.Role.FOUNDATION
                    || (pb.local().getY() < 0 && target.isSolidRender(level, worldPos));
            if (needsSupport) {
                int drop = (waterfront && pb.role() == JailTemplate.Role.SUPPORT_PILLAR)
                        ? 16
                        : surfaceOrBaseDrop;
                for (int d = 1; d <= drop; d++) {
                    BlockPos below = worldPos.below(d).immutable();
                    if (!level.isLoaded(below) || level.isOutsideBuildHeight(below)) break;
                    BlockState existing = level.getBlockState(below);
                    if (existing.isSolidRender(level, below) && existing.getFluidState().isEmpty()) {
                        break;
                    }
                    if (!existing.getFluidState().isEmpty()
                            && (!waterfront || !existing.getFluidState().is(net.minecraft.tags.FluidTags.WATER))) {
                        break;
                    }
                    byPos.putIfAbsent(below, new ConcretePlacement(below, palette.foundation().defaultBlockState(), pb.role()));
                }
            }
        }

        // Approach path leading outward from entrance (preserving template porch stairs via putIfAbsent)
        int approachDrop = waterfront ? 16 : surfaceOrBaseDrop;
        for (BlockPos appLocal : tpl.approachPath()) {
            BlockPos appWorld = tpl.transform(appLocal, origin, outwardFacing).immutable();
            byPos.putIfAbsent(appWorld, new ConcretePlacement(appWorld, palette.pathBlock().defaultBlockState(),
                    JailTemplate.Role.PATH_BLOCK));
            byPos.putIfAbsent(appWorld.above().immutable(),
                    new ConcretePlacement(appWorld.above().immutable(), Blocks.AIR.defaultBlockState(), JailTemplate.Role.EMPTY));
            byPos.putIfAbsent(appWorld.above(2).immutable(),
                    new ConcretePlacement(appWorld.above(2).immutable(), Blocks.AIR.defaultBlockState(), JailTemplate.Role.EMPTY));
            for (int d = 1; d <= approachDrop; d++) {
                BlockPos below = appWorld.below(d).immutable();
                if (!level.isLoaded(below) || level.isOutsideBuildHeight(below)) break;
                BlockState existing = level.getBlockState(below);
                if (existing.isSolidRender(level, below) && existing.getFluidState().isEmpty()) {
                    break;
                }
                if (!existing.getFluidState().isEmpty()
                        && (!waterfront || !existing.getFluidState().is(net.minecraft.tags.FluidTags.WATER))) {
                    break;
                }
                byPos.putIfAbsent(below, new ConcretePlacement(below, palette.foundation().defaultBlockState(),
                        JailTemplate.Role.FOUNDATION));
            }
        }
        if (settlement.elevationMode() == SettlementRecord.ElevationMode.SKY) {
            BlockPos relWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing).immutable();
            for (int step = 1; step <= 3; step++) {
                BlockPos foot = relWorld.relative(outwardFacing, step).immutable();
                BlockPos deck = foot.below().immutable();
                if (!level.isLoaded(deck) || level.isOutsideBuildHeight(deck)) break;
                BlockState exDeck = level.getBlockState(deck);
                if (!exDeck.isAir() && exDeck.getFluidState().isEmpty()
                        && !exDeck.getCollisionShape(level, deck).isEmpty()) {
                    break;
                }
                if (exDeck.isAir() || exDeck.canBeReplaced()
                        || JailSiteValidator.isNaturalClearableAboveGround(exDeck)) {
                    byPos.putIfAbsent(deck, new ConcretePlacement(deck, palette.pathBlock().defaultBlockState(),
                            JailTemplate.Role.PATH_BLOCK));
                }
                BlockState exFoot = level.getBlockState(foot);
                if (!exFoot.isAir() && JailSiteValidator.isNaturalClearableAboveGround(exFoot)) {
                    byPos.putIfAbsent(foot, new ConcretePlacement(foot, Blocks.AIR.defaultBlockState(),
                            JailTemplate.Role.EMPTY));
                }
                BlockState exHead = level.getBlockState(foot.above());
                if (!exHead.isAir() && JailSiteValidator.isNaturalClearableAboveGround(exHead)) {
                    byPos.putIfAbsent(foot.above().immutable(), new ConcretePlacement(foot.above().immutable(),
                            Blocks.AIR.defaultBlockState(), JailTemplate.Role.EMPTY));
                }
            }
        }

        List<ConcretePlacement> concrete = new ArrayList<>(byPos.values());

        if (concrete.size() > PermanentJail.MAX_JOURNAL) {
            McaCrime.LOGGER.warn("Template {} expanded to {} entries (> MAX_JOURNAL {}); refusing build",
                    tpl.id(), concrete.size(), PermanentJail.MAX_JOURNAL);
            return new Outcome(null, Refusal.FAILED);
        }

        List<PermanentJail.Placement> journal = new ArrayList<>(concrete.size());
        BlockPos min = null;
        BlockPos max = null;
        for (ConcretePlacement cp : concrete) {
            BlockState current = level.getBlockState(cp.pos());
            journal.add(new PermanentJail.Placement(cp.pos(), NbtUtils.writeBlockState(current),
                    NbtUtils.writeBlockState(cp.target())));
            min = min == null ? cp.pos() : new BlockPos(Math.min(min.getX(), cp.pos().getX()),
                    Math.min(min.getY(), cp.pos().getY()), Math.min(min.getZ(), cp.pos().getZ()));
            max = max == null ? cp.pos() : new BlockPos(Math.max(max.getX(), cp.pos().getX()),
                    Math.max(max.getY(), cp.pos().getY()), Math.max(max.getZ(), cp.pos().getZ()));
        }

        List<PermanentJail.Slot> slots = new ArrayList<>();
        int cellLimit = Math.max(1, Math.min(cellsRequested, tpl.cells().size()));
        for (int i = 0; i < cellLimit; i++) {
            JailTemplate.CellSpec cs = tpl.cells().get(i);
            BlockPos standW = tpl.transform(cs.stand(), origin, outwardFacing);
            BlockPos doorW = tpl.transform(cs.doorLower(), origin, outwardFacing);
            BlockPos minW = tpl.transform(cs.min(), origin, outwardFacing);
            BlockPos maxW = tpl.transform(cs.max(), origin, outwardFacing);
            slots.add(new PermanentJail.Slot(i, standW, doorW, true, minW, maxW));
        }

        BlockPos entranceWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing);
        String jailName = explicitName != null && !explicitName.isEmpty()
                ? explicitName
                : (settlement.styleId() + "_" + tpl.size().name().toLowerCase());
        PermanentJail jail = new PermanentJail(
                UUID.randomUUID(), level.dimension().location(), settlement.linkedMcaVillageId(),
                PermanentJail.Origin.COMMISSIONED, min, max, entranceWorld, slots, 0,
                PermanentJail.State.BUILDING, jailName, level.getGameTime(), journal,
                settlement.id().startsWith("adhoc:") ? "" : settlement.id(),
                settlement.styleId(), tpl.id().toString(), settlement.abandoned(), settlement.intakeDeferred());

        if (!store.put(jail)) {
            return new Outcome(null, Refusal.FULL);
        }

        List<BlockPos> placedPositions = new ArrayList<>(concrete.size());
        try {
            for (ConcretePlacement cp : concrete) {
                level.setBlock(cp.pos(), cp.target(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                placedPositions.add(cp.pos());
            }
            // Apply neighbor shape updates so iron bars, cell doors (in_bars), fences and stairs connect properly.
            for (BlockPos pos : placedPositions) {
                BlockState state = level.getBlockState(pos);
                BlockState settled = state;
                for (Direction d : Direction.values()) {
                    BlockPos nb = pos.relative(d);
                    settled = settled.updateShape(d, level.getBlockState(nb), level, pos, nb);
                }
                if (settled != state && !settled.isAir()) {
                    level.setBlock(pos, settled, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
            // Refresh journal's placed state with settled BlockStates and verify every placement rigorously!
            List<PermanentJail.Placement> verifiedJournal = new ArrayList<>(journal.size());
            for (PermanentJail.Placement entry : journal) {
                BlockState expected = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.placed());
                BlockState actual = level.getBlockState(entry.pos());
                if (actual.getBlock() != expected.getBlock()) {
                    throw new IllegalStateException("Placement at " + entry.pos() + " expected " + expected + " got " + actual);
                }
                if (actual.hasProperty(DoorBlock.HALF) && expected.hasProperty(DoorBlock.HALF)
                        && (!actual.getValue(DoorBlock.HALF).equals(expected.getValue(DoorBlock.HALF))
                        || !actual.getValue(DoorBlock.FACING).equals(expected.getValue(DoorBlock.FACING))
                        || !actual.getValue(DoorBlock.HINGE).equals(expected.getValue(DoorBlock.HINGE)))) {
                    throw new IllegalStateException("Door state mismatch at " + entry.pos());
                }
                if (actual.hasProperty(BunkBlock.PART) && expected.hasProperty(BunkBlock.PART)
                        && (!actual.getValue(BunkBlock.PART).equals(expected.getValue(BunkBlock.PART))
                        || !actual.getValue(BunkBlock.FACING).equals(expected.getValue(BunkBlock.FACING)))) {
                    throw new IllegalStateException("Bunk state mismatch at " + entry.pos());
                }
                verifiedJournal.add(new PermanentJail.Placement(entry.pos(), entry.original(), NbtUtils.writeBlockState(actual)));
            }
            for (BlockPos pos : placedPositions) {
                level.blockUpdated(pos, level.getBlockState(pos).getBlock());
            }
        } catch (RuntimeException failed) {
            McaCrime.LOGGER.warn("MCA: Crime could not finish jail build at {}; rolling back cleanly", origin, failed);
            rollback(level, journal);
            store.remove(jail.id());
            return new Outcome(null, Refusal.FAILED);
        }

        PermanentJail active = jail.withState(PermanentJail.State.ACTIVE);
        store.put(active);
        PermanentJails.ensureLocks(level, active);
        PermanentJails.evictCivilianBedClaims(level, active, CrimeWorldData.get(level.getServer()));
        return new Outcome(active, Refusal.NONE);
    }

    private static BlockState resolveBlockState(
            JailTemplate.PlacedBlock pb,
            LocalArchitectureSampler.MaterialPalette palette,
            Rotation rotation,
            Direction outwardFacing,
            boolean abandoned,
            BlockPos worldPos) {

        Block override = LocalArchitectureSampler.resolveBlockId(pb.explicitBlockId());
        BlockState base = override != null ? override.defaultBlockState() : palette.defaultForRole(pb.role());

        if (pb.role() == JailTemplate.Role.ENTRANCE_DOOR || pb.role() == JailTemplate.Role.CELL_DOOR) {
            Direction facing = JailTemplate.rotateDir(pb.localFacing() != null ? pb.localFacing() : Direction.NORTH, outwardFacing);
            DoorHingeSide hinge = pb.doorHinge() != null ? pb.doorHinge() : DoorHingeSide.LEFT;
            DoubleBlockHalf half = pb.doorHalf() != null ? pb.doorHalf() : DoubleBlockHalf.LOWER;
            base = base.setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, hinge)
                    .setValue(DoorBlock.HALF, half)
                    .setValue(DoorBlock.OPEN, false);
            return base;
        }
        if (pb.role() == JailTemplate.Role.BUNK_NORTH || pb.role() == JailTemplate.Role.BUNK_SOUTH
                || pb.role() == JailTemplate.Role.BUNK_EAST || pb.role() == JailTemplate.Role.BUNK_WEST) {
            Direction facing = JailTemplate.rotateDir(pb.localFacing() != null ? pb.localFacing() : Direction.SOUTH, outwardFacing);
            BedPart part = pb.bedPart() != null ? pb.bedPart() : BedPart.FOOT;
            return base.setValue(BunkBlock.FACING, facing).setValue(BunkBlock.PART, part);
        }
        if (base.hasProperty(LanternBlock.HANGING)) {
            base = base.setValue(LanternBlock.HANGING, true);
        }
        if (base.hasProperty(StairBlock.FACING) && pb.localFacing() != null) {
            base = base.setValue(StairBlock.FACING, JailTemplate.rotateDir(pb.localFacing(), outwardFacing));
        } else {
            base = base.rotate(rotation);
        }
        if (abandoned) {
            base = AbandonedPaletteOverlay.apply(worldPos, pb.role(), base);
        }
        return base;
    }

    /** Restores what the build placed ONLY where the current world block still matches the exact placed state. */
    static int rollback(ServerLevel level, List<PermanentJail.Placement> journal) {
        int restored = 0;
        for (int i = journal.size() - 1; i >= 0; i--) {
            PermanentJail.Placement entry = journal.get(i);
            if (!level.isLoaded(entry.pos())) continue;
            BlockState placed = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.placed());
            BlockState current = level.getBlockState(entry.pos());
            if (!matchesPlacedBlock(current, placed)) {
                continue;
            }
            BlockState original = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), entry.original());
            level.setBlock(entry.pos(), original, Block.UPDATE_ALL);
            restored++;
        }
        return restored;
    }

    private static boolean matchesPlacedBlock(BlockState current, BlockState placed) {
        if (current.getBlock() != placed.getBlock()) return false;
        if (current.hasProperty(DoorBlock.HALF) && placed.hasProperty(DoorBlock.HALF)
                && current.getValue(DoorBlock.HALF) != placed.getValue(DoorBlock.HALF)) return false;
        if (current.hasProperty(BunkBlock.PART) && placed.hasProperty(BunkBlock.PART)
                && current.getValue(BunkBlock.PART) != placed.getValue(BunkBlock.PART)) return false;
        return true;
    }

    /** A jail still BUILDING on load: an interrupted build, rolled back and forgotten. */
    static void recover(ServerLevel level, PermanentJailStore store, PermanentJail jail) {
        for (PermanentJail.Placement entry : jail.journal()) {
            if (!level.isLoaded(entry.pos())) {
                return; // try again once every block of it is loaded
            }
        }
        int restored = rollback(level, jail.journal());
        store.remove(jail.id());
        McaCrime.LOGGER.info("MCA: Crime rolled back an interrupted jail construction at {} ({} blocks restored)",
                jail.entrance(), restored);
    }

    static int cellsPerJail() {
        try {
            return McaCrimeConfig.COMMON.permanentCellsPerJail.get();
        } catch (IllegalStateException notLoaded) {
            return 2;
        }
    }

    public static OptionalInt villageAt(ServerLevel level, BlockPos pos) {
        OptionalInt village = McaHandles.villageAt(level, pos);
        return village.isPresent() ? village : McaHandles.nearestVillageId(level, pos, 64);
    }

    public static BlockPos centerOf(ServerLevel level, int villageId, BlockPos fallback) {
        Object village = McaHandles.village(level, villageId);
        Optional<BlockPos> center = village == null ? Optional.empty() : McaHandles.villageCenter(village);
        return center.orElse(fallback);
    }
}
