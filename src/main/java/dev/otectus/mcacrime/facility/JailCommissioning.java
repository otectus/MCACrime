package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.BunkBlock;
import dev.otectus.mcacrime.block.WardensDeskBlock;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.structure.Structure;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Settlement-wide permanent jail commissioning orchestrator (0.8.0 review E3; redesigned 0.9.7; hardened & overhauled
 * in 1.0.1).
 *
 * <p>Provides one authoritative control gate for automatic permanent construction, consistent entry-point semantics
 * across automatic ticks, snapshot-scoped operator backfill, explicit operator commissioning and retries, canonical
 * datapack + whitelist/blacklist enforcement, separated operational vs protection vs public-landing geometries, and
 * ordered journaled placement with post-update verification and safe rollback.
 */
public final class JailCommissioning {

    /** Why commissioning did not build. */
    public enum Refusal {
        NONE, UNAVAILABLE, NO_VILLAGE, NO_SITE, UNANSWERABLE, ALREADY, READ_ONLY, FAILED, FULL, DENIED
    }

    public record Outcome(@Nullable PermanentJail jail, Refusal refusal) {
    }

    /** Single authoritative evaluation of automatic permanent village jail commissioning (§2.1). */
    public record AutoCommissionStatus(boolean active, String blockingReasonKey) {
    }

    /** Structured diagnostic snapshot of a settlement's rule, list, template and control evaluation (§2.2). */
    public record SettlementInspection(
            SettlementRecord record,
            Set<ResourceLocation> structureTags,
            VillageJailRules.Resolution rule,
            VillageSelectionFilter.Decision selection,
            List<JailTemplate> candidateTemplates,
            int effectiveSearchRadius,
            String nextAction) {
    }

    private static int levelCursor;
    private static int settlementCursor;

    private JailCommissioning() {
    }

    static void clearRuntimeCaches() {
        levelCursor = 0;
        settlementCursor = 0;
        PrisonWatch.clear();
        PrisonManagement.clearSessions();
    }

    /** Single authoritative decision for whether automatic permanent commissioning is currently active. */
    public static AutoCommissionStatus evaluateAutoCommission(@Nullable MinecraftServer server,
                                                              @Nullable PermanentJailStore store) {
        if (server == null || store == null || !ServerMutationGate.allows(server)) {
            return new AutoCommissionStatus(false, "read_only");
        }
        return evaluateAutoCommission(true, globalBuildAllowed(), commonAutoCommissionSetting(),
                store.autoCommission(), store.policy());
    }

    public static AutoCommissionStatus evaluateAutoCommission(boolean mutationAllowed,
                                                              boolean globalBuildAllowed,
                                                              boolean commonAutoCommission,
                                                              boolean worldAutoCommission,
                                                              JailProvisioning policy) {
        if (!mutationAllowed) {
            return new AutoCommissionStatus(false, "read_only");
        }
        if (!globalBuildAllowed) {
            return new AutoCommissionStatus(false, "global_build_disabled");
        }
        if (!commonAutoCommission) {
            return new AutoCommissionStatus(false, "common_config_disabled");
        }
        if (!worldAutoCommission) {
            return new AutoCommissionStatus(false, "world_disabled");
        }
        if (policy == JailProvisioning.LEGACY_TEMPORARY) {
            return new AutoCommissionStatus(false, "legacy_policy");
        }
        return new AutoCommissionStatus(true, "active");
    }

    public static boolean globalBuildAllowed() {
        try {
            return McaCrimeConfig.COMMON.buildHoldingCell.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    private static boolean commonAutoCommissionSetting() {
        try {
            return McaCrimeConfig.COMMON.autoCommissionVillageJails.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    public static boolean autoCommissionAllowed() {
        return commonAutoCommissionSetting() && globalBuildAllowed();
    }

    /**
     * One bounded commissioning pass: reconciles loaded MCA villages with settlement records, and when automatic
     * commissioning (or an operator-started snapshot backfill) is active, steps search/build for at most one
     * settlement per tick.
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
        AutoCommissionStatus autoStatus = evaluateAutoCommission(server, store);
        boolean autoOn = autoStatus.active();
        boolean backfillOn = globalBuildAllowed()
                && store.policy() != JailProvisioning.LEGACY_TEMPORARY
                && store.backfillActive();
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
        long clock = server.overworld().getGameTime();
        PrisonWatch.tick(server, store, clock);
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
            SettlementRecord updated = store.settlement(rec.id());
            if (updated == null || updated.status().terminal()) {
                store.completeBackfillTarget(rec.id());
            }
            return;
        }
    }

    private static boolean isEligibleForPass(PermanentJailStore store, SettlementRecord rec,
                                             boolean autoOn, boolean backfillOn, long now) {
        if (rec.status().terminal()) {
            if (store.isBackfillTarget(rec.id())) {
                store.completeBackfillTarget(rec.id());
            }
            return false;
        }
        if (rec.intakeDeferred() || rec.status() == SettlementRecord.Status.DEFERRED_ABANDONED) {
            return false;
        }
        boolean authorizedByAuto = autoOn;
        boolean authorizedByBackfill = backfillOn && store.isBackfillTarget(rec.id());
        if (!authorizedByAuto && !authorizedByBackfill) {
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
            if (store.provisioned(legacyKey) || hasJail(store, rec.dimension(), rec.linkedMcaVillageId())) {
                store.completeBackfillTarget(rec.id());
                return false;
            }
        }
        if (store.provisioned(rec.id())) {
            store.completeBackfillTarget(rec.id());
            return false;
        }
        return true;
    }

    /** Computes full diagnostic rule, whitelist/blacklist and template resolution without mutating world state. */
    public static SettlementInspection inspectSettlement(ServerLevel level, PermanentJailStore store,
                                                         SettlementRecord rec) {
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
        VillageSelectionFilter.Decision selection = VillageSelectionFilter.active().evaluate(rec.structureId(), rule);
        int spanHalf = Math.max(
                Math.abs(rec.boundsMax().getX() - rec.boundsMin().getX()) / 2,
                Math.abs(rec.boundsMax().getZ() - rec.boundsMin().getZ()) / 2);
        int radius = Math.max(searchRadius(), rule.searchRadiusOverride());
        if (spanHalf > 0) {
            radius = Math.max(radius, Math.min(112, spanHalf + 16));
        }
        SettlementRecord.ElevationMode effElev = rule.matched() && !rule.excluded()
                ? rule.elevationMode() : rec.elevationMode();
        String effStyle = rule.matched() && !rule.excluded() && !"none".equals(rule.styleId())
                ? rule.styleId() : rec.styleId();
        List<JailTemplate> templates = JailTemplateLoader.selectTemplates(
                effStyle, effElev, rule.templateOverride(), rule.compactTemplateOverride());
        String nextAction;
        if (rec.status() == SettlementRecord.Status.COMMISSIONED || rec.status() == SettlementRecord.Status.ADOPTED) {
            nextAction = "ready";
        } else if (rec.status() == SettlementRecord.Status.DEMOLISHED) {
            nextAction = "manual_register_only";
        } else if (!globalBuildAllowed()) {
            nextAction = "blocked:buildHoldingCell=false";
        } else if (store.policy() == JailProvisioning.LEGACY_TEMPORARY) {
            nextAction = "blocked:policy=legacy_temporary";
        } else if (!selection.allowed()) {
            nextAction = "denied:" + selection.denyingLayer().name().toLowerCase(Locale.ROOT)
                    + "(" + selection.reason() + ")";
        } else if (rec.intakeDeferred() || rec.status() == SettlementRecord.Status.DEFERRED_ABANDONED) {
            nextAction = "deferred_abandoned";
        } else if (templates.isEmpty()) {
            nextAction = "no_compatible_template";
        } else {
            nextAction = rec.status() == SettlementRecord.Status.FAILED_NO_SITE ? "retry_or_manual_build" : "eligible";
        }
        return new SettlementInspection(rec, Set.copyOf(structureTags), rule, selection, templates, radius, nextAction);
    }

    /** Re-evaluates non-built settlements after config whitelist/blacklist or datapack rule changes (§2.2). */
    public static int reevaluateSettlements(ServerLevel level, PermanentJailStore store) {
        if (!ServerMutationGate.allows(level.getServer())) {
            return 0;
        }
        long now = level.getGameTime();
        int changed = 0;
        for (SettlementRecord rec : store.settlementsIn(level.dimension().location())) {
            if (rec.jailId() != null
                    || rec.status() == SettlementRecord.Status.COMMISSIONED
                    || rec.status() == SettlementRecord.Status.ADOPTED
                    || rec.status() == SettlementRecord.Status.DEMOLISHED) {
                continue;
            }
            SettlementInspection insp = inspectSettlement(level, store, rec);
            if (!insp.selection().allowed()) {
                if (rec.status() != SettlementRecord.Status.EXCLUDED
                        || !insp.selection().reason().equals(rec.pendingReason())) {
                    store.putSettlement(rec.withStatus(SettlementRecord.Status.EXCLUDED,
                            insp.selection().reason(), 0L, now));
                    JailSiteFinder.forgetSettlement(rec.id());
                    store.completeBackfillTarget(rec.id());
                    changed++;
                }
            } else if (rec.status() == SettlementRecord.Status.EXCLUDED) {
                SettlementRecord.Status next = rec.intakeDeferred()
                        ? SettlementRecord.Status.DEFERRED_ABANDONED
                        : SettlementRecord.Status.PENDING;
                store.putSettlement(new SettlementRecord(
                        rec.id(), rec.dimension(), rec.structureId(), rec.structureTypeId(),
                        rec.providerId(), rec.styleId(),
                        insp.rule().matched() ? insp.rule().elevationMode() : rec.elevationMode(),
                        rec.abandoned(), rec.intakeDeferred(), rec.startChunk(),
                        rec.boundsMin(), rec.boundsMax(), rec.center(),
                        rec.linkedMcaVillageId(), rec.mcaVillageName(),
                        next, next == SettlementRecord.Status.DEFERRED_ABANDONED ? "abandoned_deferred" : "reopened",
                        now, 0, 0, null, rec.firstSeenTick(), now));
                changed++;
            }
        }
        return changed;
    }

    private static void processSettlement(ServerLevel level, PermanentJailStore store,
                                          SettlementRecord rec, long now) {
        // 1. Check MCA village prison adoption or existing active jail first (no new block placement)
        List<McaHandles.BuildingView> buildings = List.of();
        if (rec.linkedMcaVillageId() >= 0) {
            Object village = McaHandles.village(level, rec.linkedMcaVillageId());
            if (village != null) {
                buildings = McaHandles.villageBuildings(village);
                for (var rooms : PrisonWatch.candidates(store, rec.dimension(), rec.linkedMcaVillageId(), buildings)) {
                    if (PrisonWatch.register(level, store, rec, rec.linkedMcaVillageId(), rooms, now) != null) return;
                }
            }
        }

        if (buildings.stream().anyMatch(b -> "prison".equals(b.type())
                && !store.excluded(rec.dimension(), b.min(), b.max(), false))) {
            store.putSettlement(rec.withStatus(SettlementRecord.Status.PENDING, "prison_review", now + 1200L, now));
            return;
        }

        // 2. Re-check global build permission and active rules/lists before any block placement
        if (!globalBuildAllowed()) {
            return;
        }
        SettlementInspection insp = inspectSettlement(level, store, rec);
        if (!insp.selection().allowed()) {
            store.putSettlement(rec.withStatus(SettlementRecord.Status.EXCLUDED, insp.selection().reason(), 0L, now));
            JailSiteFinder.forgetSettlement(rec.id());
            store.completeBackfillTarget(rec.id());
            return;
        }

        List<JailTemplate> templates = insp.candidateTemplates();
        if (templates.isEmpty()) {
            store.putSettlement(rec.withStatus(SettlementRecord.Status.FAILED_NO_SITE,
                    "no_templates_loaded", now + 1200L, now));
            return;
        }

        JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                level, store, rec, templates, buildings, insp.effectiveSearchRadius(),
                insp.rule().singleGiantPieceBox(), JailSiteFinder.DEFAULT_BUDGET_PER_TICK, true);

        switch (step.kind()) {
            case FOUND -> {
                Outcome built = buildTemplate(level, store, rec, step.template(),
                        step.resolvedOrigin(), step.outwardFacing(), buildings,
                        insp.rule().singleGiantPieceBox(), "");
                if (built.jail() != null) {
                    store.markProvisioned(rec.id());
                    if (rec.linkedMcaVillageId() >= 0) {
                        store.markProvisioned(PermanentJails.villageKey(rec.dimension(), rec.linkedMcaVillageId()));
                    }
                    store.putSettlement(rec.withJail(built.jail().id(), SettlementRecord.Status.COMMISSIONED, now));
                    store.completeBackfillTarget(rec.id());
                    McaCrime.LOGGER.info("MCA: Crime commissioned {} ({}) for {} at {}",
                            step.template().id(), rec.styleId(), rec.id(), built.jail().entrance());
                } else if (built.refusal() == Refusal.DENIED) {
                    store.putSettlement(rec.withStatus(SettlementRecord.Status.EXCLUDED, "denied_at_commit", 0L, now));
                    store.completeBackfillTarget(rec.id());
                } else {
                    long backoff = nextBackoff(rec.attemptCount());
                    store.putSettlement(rec.withSearchProgress(step.nextCursor() + 1, now + backoff,
                            "commit_" + built.refusal().name().toLowerCase(Locale.ROOT),
                            SettlementRecord.Status.FAILED_NO_SITE, now));
                }
            }
            case WAITING_FOR_CHUNKS -> {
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
            default -> 6000L; // 5m max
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

    static int searchRadius() {
        try {
            return McaCrimeConfig.COMMON.commissionSearchRadius.get();
        } catch (IllegalStateException notLoaded) {
            return 72;
        }
    }

    /**
     * Explicit operator / harness commissioning near {@code center}. Honors existing MCA prison adoption first, then
     * enforces {@code buildHoldingCell}, resolved structure provenance, datapack overrides, legitimate giant-piece
     * metadata and exclusion lists — never synthesizing an {@code adhoc:} record to bypass a denied settlement!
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

        // Adoption of an already-built MCA prison requires no block construction
        for (var rooms : PrisonWatch.candidates(store, level.dimension().location(), villageId, buildings)) {
            var adopted = PermanentJails.adopt(level, villageId, rooms, name.isEmpty() ? "prison" : name);
            if (adopted.jail() != null) {
                if (villageKey != null) store.markProvisioned(villageKey);
                return new Outcome(adopted.jail(), Refusal.NONE);
            }
        }

        if (buildings.stream().anyMatch(b -> "prison".equals(b.type())
                && !store.excluded(level.dimension().location(), b.min(), b.max(), false))) {
            return new Outcome(null, Refusal.UNANSWERABLE);
        }

        // New block placement requires global build permission
        if (!globalBuildAllowed()) {
            return new Outcome(null, Refusal.UNAVAILABLE);
        }

        long now = level.getGameTime();
        // Probe loaded chunks first so worldgen structure identity/exclusions are never missed
        SettlementIdentityResolver.probeLoadedStructureStartsNear(level, store, center, now);
        SettlementRecord resolved = SettlementIdentityResolver.resolveForPosition(level, store, center, true).orElse(null);

        if (resolved != null) {
            if (resolved.status() == SettlementRecord.Status.DEMOLISHED) {
                return new Outcome(null, Refusal.DENIED);
            }
            if (resolved.status() == SettlementRecord.Status.COMMISSIONED
                    || resolved.status() == SettlementRecord.Status.ADOPTED) {
                return new Outcome(null, Refusal.ALREADY);
            }
            SettlementInspection insp = inspectSettlement(level, store, resolved);
            if (!insp.selection().allowed()) {
                store.putSettlement(resolved.withStatus(SettlementRecord.Status.EXCLUDED,
                        insp.selection().reason(), 0L, now));
                return new Outcome(null, Refusal.DENIED);
            }
            List<JailTemplate> templates = insp.candidateTemplates();
            if (templates.isEmpty()) {
                return new Outcome(null, Refusal.NO_SITE);
            }
            int radius = Math.max(insp.effectiveSearchRadius(), 64);
            SettlementRecord freshSearch = resolved.withSearchProgress(0, 0L, "manual_commission",
                    SettlementRecord.Status.PENDING, now);
            JailSiteFinder.forgetSettlement(freshSearch.id());
            JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                    level, store, freshSearch, templates, buildings, radius, insp.rule().singleGiantPieceBox(),
                    JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, radius).size(), false);
            if (step.kind() != JailSiteFinder.StepKind.FOUND || step.template() == null || step.resolvedOrigin() == null) {
                return new Outcome(null, Refusal.NO_SITE);
            }
            Outcome built = buildTemplate(level, store, resolved, step.template(), step.resolvedOrigin(),
                    step.outwardFacing(), buildings, insp.rule().singleGiantPieceBox(), name);
            if (built.jail() != null) {
                store.markProvisioned(resolved.id());
                if (villageKey != null) store.markProvisioned(villageKey);
                store.putSettlement(resolved.withJail(built.jail().id(), SettlementRecord.Status.COMMISSIONED, now));
                store.completeBackfillTarget(resolved.id());
            }
            return built;
        }

        // Genuinely structureless MCA / operator site: still enforce selection filter against unknown/structureless source
        VillageSelectionFilter.Decision unbackedDecision = VillageSelectionFilter.active().evaluate(null, null);
        if (!unbackedDecision.allowed()) {
            return new Outcome(null, Refusal.DENIED);
        }
        String style = SettlementIdentityResolver.inferBiomeStyle(level, center);
        SettlementRecord.ElevationMode elev = "end".equals(style)
                ? SettlementRecord.ElevationMode.END
                : SettlementRecord.ElevationMode.SURFACE;
        SettlementRecord adhoc = new SettlementRecord(
                "adhoc:" + level.dimension().location() + "|" + center.getX() + "," + center.getZ(),
                level.dimension().location(), null, null, "manual", style, elev, false, false,
                null, center.offset(-32, -8, -32), center.offset(32, 16, 32), center, villageId, "",
                SettlementRecord.Status.PENDING, "manual", 0L, 0, 0, null, now, now);
        List<JailTemplate> templates = JailTemplateLoader.selectTemplates(style, elev, null, null);
        if (templates.isEmpty()) {
            return new Outcome(null, Refusal.NO_SITE);
        }
        int radius = Math.max(searchRadius(), 64);
        JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                level, store, adhoc, templates, buildings, radius, false,
                JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, radius).size(), false);
        if (step.kind() != JailSiteFinder.StepKind.FOUND || step.template() == null || step.resolvedOrigin() == null) {
            return new Outcome(null, Refusal.NO_SITE);
        }
        Outcome built = buildTemplate(level, store, adhoc, step.template(), step.resolvedOrigin(),
                step.outwardFacing(), buildings, false, name);
        if (built.jail() != null && villageKey != null) {
            store.markProvisioned(villageKey);
        }
        return built;
    }

    /** Outcome of an explicit operator {@code /crime facility retry}. */
    public record RetryResult(boolean found, boolean attempted, @Nullable SettlementRecord updated, String message) {
    }

    public static RetryResult retrySettlement(ServerLevel level, String target, BlockPos near) {
        PermanentJailStore store = PermanentJails.store(level.getServer());
        if (store == null || !ServerMutationGate.allows(level.getServer())) {
            return new RetryResult(false, false, null, "read_only");
        }
        if ("reevaluate".equalsIgnoreCase(target.trim())) {
            int count = reevaluateSettlements(level, store);
            return new RetryResult(true, true, null, "reevaluated=" + count);
        }
        List<SettlementRecord> inDim = store.settlementsIn(level.dimension().location());
        if (inDim.isEmpty()) {
            return new RetryResult(false, false, null, "no_settlements_in_dimension");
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
            String q = target.trim().toLowerCase(Locale.ROOT);
            for (SettlementRecord rec : store.settlements()) {
                String idLower = rec.id().toLowerCase(Locale.ROOT);
                if (idLower.equals(q) || idLower.startsWith(q) || idLower.contains(q)
                        || (!rec.mcaVillageName().isEmpty()
                            && rec.mcaVillageName().toLowerCase(Locale.ROOT).equals(q))) {
                    match = rec;
                    break;
                }
            }
        }
        if (match == null) {
            return new RetryResult(false, false, null, "unknown_settlement:" + target);
        }
        // Never revive a demolished or deleted site
        if (match.status() == SettlementRecord.Status.DEMOLISHED) {
            return new RetryResult(true, false, match, "demolished_site");
        }
        if (match.status() == SettlementRecord.Status.COMMISSIONED || match.status() == SettlementRecord.Status.ADOPTED) {
            return new RetryResult(true, false, match, "already_has_jail:" + match.jailId());
        }
        if (!globalBuildAllowed()) {
            return new RetryResult(true, false, match, "global_build_disabled");
        }
        if (store.policy() == JailProvisioning.LEGACY_TEMPORARY) {
            return new RetryResult(true, false, match, "legacy_policy");
        }
        ServerLevel targetLevel = JailService.resolveLevel(level.getServer(), match.dimension());
        if (targetLevel == null) {
            return new RetryResult(true, false, match, "dimension_unloaded:" + match.dimension());
        }
        long now = targetLevel.getGameTime();

        // Re-resolve active datapack rules & whitelist/blacklist BEFORE clearing progress or provision markers (§2.1)!
        SettlementInspection insp = inspectSettlement(targetLevel, store, match);
        if (!insp.selection().allowed()) {
            SettlementRecord denied = match.withStatus(SettlementRecord.Status.EXCLUDED,
                    insp.selection().reason(), 0L, now);
            store.putSettlement(denied);
            return new RetryResult(true, false, denied, "excluded:" + insp.selection().reason());
        }
        // Do not override a deliberately deferred abandoned settlement unless MCA population is actually present
        if (match.abandoned() && match.intakeDeferred()) {
            boolean liveMca = match.linkedMcaVillageId() >= 0
                    && McaHandles.village(targetLevel, match.linkedMcaVillageId()) != null
                    && McaHandles.villagePopulation(McaHandles.village(targetLevel, match.linkedMcaVillageId())) >= 1;
            if (!liveMca) {
                return new RetryResult(true, false, match, "deferred_abandoned");
            }
        }
        if (!store.hasCapacityForNewJail()) {
            return new RetryResult(true, false, match, "capacity_full");
        }

        JailSiteFinder.forgetSettlement(match.id());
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
                after == null ? "finished"
                        : after.status().name().toLowerCase(Locale.ROOT)
                                + (after.pendingReason().isEmpty() ? "" : " (" + after.pendingReason() + ")"));
    }

    static Outcome buildTemplate(
            ServerLevel level,
            PermanentJailStore store,
            SettlementRecord settlement,
            JailTemplate tpl,
            BlockPos initialOrigin,
            Direction outwardFacing,
            List<McaHandles.BuildingView> buildings,
            boolean singleGiantPieceBox,
            String explicitName) {

        if (!ServerMutationGate.allows(level.getServer())) {
            return new Outcome(null, Refusal.READ_ONLY);
        }
        if (!globalBuildAllowed()) {
            return new Outcome(null, Refusal.UNAVAILABLE);
        }
        if (!store.hasCapacityForNewJail()) {
            return new Outcome(null, Refusal.FULL);
        }

        // Re-verify selection rules before touching any block
        if (!settlement.id().startsWith("adhoc:")) {
            SettlementInspection insp = inspectSettlement(level, store, settlement);
            if (!insp.selection().allowed()) {
                return new Outcome(null, Refusal.DENIED);
            }
        } else if (!VillageSelectionFilter.active().evaluate(null, null).allowed()) {
            return new Outcome(null, Refusal.DENIED);
        }

        // Final pre-commit recheck right before placing the first block; if base Y shifted, regenerate with new origin!
        JailSiteValidator.ValidationResult recheck = JailSiteValidator.validate(
                level, store, settlement, tpl, new BlockPos(initialOrigin.getX(), 0, initialOrigin.getZ()),
                outwardFacing, buildings, singleGiantPieceBox);
        if (!recheck.ok() || recheck.resolvedOrigin() == null) {
            return new Outcome(null, recheck.reason() == JailSiteValidator.RejectReason.UNANSWERABLE
                    ? Refusal.UNANSWERABLE : Refusal.NO_SITE);
        }
        BlockPos origin = recheck.resolvedOrigin();
        if (!origin.equals(initialOrigin)) {
            JailSiteValidator.ValidationResult confirmMoved = JailSiteValidator.validate(
                    level, store, settlement, tpl, new BlockPos(origin.getX(), 0, origin.getZ()),
                    outwardFacing, buildings, singleGiantPieceBox);
            if (!confirmMoved.ok() || !origin.equals(confirmMoved.resolvedOrigin())) {
                return new Outcome(null, Refusal.NO_SITE);
            }
        }

        int cellsRequested = cellsPerJail();
        List<JailTemplate.PlacedBlock> expanded = tpl.expand(cellsRequested);
        LocalArchitectureSampler.MaterialPalette palette =
                LocalArchitectureSampler.sample(level, settlement.center(), settlement.styleId(), buildings);

        record ConcretePlacement(BlockPos pos, BlockState target, JailTemplate.Role role, int phase) {}
        Map<BlockPos, ConcretePlacement> byPos = new LinkedHashMap<>();
        java.util.Set<BlockPos> templateInteriorAir = new java.util.HashSet<>();

        Rotation rot = JailTemplate.rotationFor(outwardFacing);
        SettlementRecord.ElevationMode mode = settlement.elevationMode();
        boolean skyOrEnd = mode == SettlementRecord.ElevationMode.SKY || mode == SettlementRecord.ElevationMode.END;
        boolean waterfront = mode == SettlementRecord.ElevationMode.WATERFRONT;
        int supportDropBudget = JailSiteValidator.effectiveSupportDrop(tpl, mode);

        // Compute operational building bounds in world coordinates (excluding exterior landing & approach!)
        BlockPos opCornerA = tpl.transform(JailTemplateValidator.operationalLocalMin(tpl), origin, outwardFacing);
        BlockPos opCornerB = tpl.transform(JailTemplateValidator.operationalLocalMax(tpl), origin, outwardFacing);
        BlockPos opMin = new BlockPos(
                Math.min(opCornerA.getX(), opCornerB.getX()),
                Math.min(opCornerA.getY(), opCornerB.getY()),
                Math.min(opCornerA.getZ(), opCornerB.getZ()));
        BlockPos opMax = new BlockPos(
                Math.max(opCornerA.getX(), opCornerB.getX()),
                Math.max(opCornerA.getY(), opCornerB.getY()),
                Math.max(opCornerA.getZ(), opCornerB.getZ()));

        for (JailTemplate.PlacedBlock pb : expanded) {
            BlockPos worldPos = tpl.transform(pb.local(), origin, outwardFacing).immutable();
            if (skyOrEnd && pb.local().getY() < 0
                    && pb.role() != JailTemplate.Role.FLOOR_CELL && pb.role() != JailTemplate.Role.WALL_CELL) {
                BlockState existingAt = level.getBlockState(worldPos);
                if (JailSiteValidator.isLoadBearingGround(level, worldPos, existingAt, mode)) {
                    continue;
                }
            }
            BlockState target = resolveBlockState(pb, palette, rot, outwardFacing, settlement.abandoned(), worldPos);
            if (!LocalArchitectureSampler.isAllowedBlock(target.getBlock())) {
                McaCrime.LOGGER.warn("Refusing template {}: resolved foreign block {} at {}",
                        tpl.id(), target, worldPos);
                return new Outcome(null, Refusal.FAILED);
            }

            if (pb.role() == JailTemplate.Role.EMPTY && target.isAir()) {
                templateInteriorAir.add(worldPos);
                // Proven no-op elimination: skip recording AIR -> AIR when already pure air
                if (level.getBlockState(worldPos).is(Blocks.AIR)) {
                    continue;
                }
            }
            byPos.put(worldPos, new ConcretePlacement(worldPos, target, pb.role(), placementPhase(pb.role())));

            // Extend vertical support columns/foundations downward on slopes and waterfront pilings (ground/subfloor only)
            boolean needsSupport = pb.local().getY() <= 0
                    && (pb.role() == JailTemplate.Role.SUPPORT_PILLAR
                            || pb.role() == JailTemplate.Role.FOUNDATION
                            || (pb.local().getY() < 0 && !target.isAir()));
            if (needsSupport) {
                for (int d = 1; d <= supportDropBudget; d++) {
                    BlockPos below = worldPos.below(d).immutable();
                    if (!level.isLoaded(below) || level.isOutsideBuildHeight(below)
                            || templateInteriorAir.contains(below)) {
                        break;
                    }
                    BlockState existing = level.getBlockState(below);
                    if (JailSiteValidator.isLoadBearingGround(level, below, existing, mode)) {
                        break;
                    }
                    if (!existing.getFluidState().isEmpty()
                            && (!waterfront || !existing.getFluidState().is(net.minecraft.tags.FluidTags.WATER))) {
                        break;
                    }
                    byPos.putIfAbsent(below, new ConcretePlacement(
                            below, palette.foundation().defaultBlockState(), pb.role(), 0));
                }
            }
        }

        // Approach path leading outward from entrance
        for (BlockPos appLocal : tpl.approachPath()) {
            BlockPos appWorld = tpl.transform(appLocal, origin, outwardFacing).immutable();
            byPos.putIfAbsent(appWorld, new ConcretePlacement(
                    appWorld, palette.pathBlock().defaultBlockState(), JailTemplate.Role.PATH_BLOCK, 0));
            for (int clearDy = 1; clearDy <= 2; clearDy++) {
                BlockPos airPos = appWorld.above(clearDy).immutable();
                if (!level.getBlockState(airPos).is(Blocks.AIR)) {
                    byPos.putIfAbsent(airPos, new ConcretePlacement(
                            airPos, Blocks.AIR.defaultBlockState(), JailTemplate.Role.EMPTY, 3));
                }
            }
            for (int d = 1; d <= supportDropBudget; d++) {
                BlockPos below = appWorld.below(d).immutable();
                if (!level.isLoaded(below) || level.isOutsideBuildHeight(below)) break;
                BlockState existing = level.getBlockState(below);
                if (JailSiteValidator.isLoadBearingGround(level, below, existing, mode)) {
                    break;
                }
                if (!existing.getFluidState().isEmpty()
                        && (!waterfront || !existing.getFluidState().is(net.minecraft.tags.FluidTags.WATER))) {
                    break;
                }
                byPos.putIfAbsent(below, new ConcretePlacement(
                        below, palette.foundation().defaultBlockState(), JailTemplate.Role.FOUNDATION, 0));
            }
        }

        BlockPos entranceWorld = tpl.transform(tpl.releasePoint(), origin, outwardFacing).immutable();
        if (mode == SettlementRecord.ElevationMode.SKY) {
            for (int step = 1; step <= 2; step++) {
                BlockPos foot = entranceWorld.relative(outwardFacing, step).immutable();
                BlockPos deck = foot.below().immutable();
                if (!level.isLoaded(deck) || level.isOutsideBuildHeight(deck)) break;
                BlockState exDeck = level.getBlockState(deck);
                if (JailSiteValidator.isLoadBearingGround(level, deck, exDeck, mode)) {
                    break;
                }
                if (exDeck.isAir() || exDeck.canBeReplaced()
                        || JailSiteValidator.isNaturalClearableAboveGround(exDeck)) {
                    byPos.putIfAbsent(deck, new ConcretePlacement(
                            deck, palette.pathBlock().defaultBlockState(), JailTemplate.Role.PATH_BLOCK, 0));
                }
                for (BlockPos clearPos : List.of(foot, foot.above().immutable())) {
                    if (!level.getBlockState(clearPos).is(Blocks.AIR)) {
                        byPos.putIfAbsent(clearPos, new ConcretePlacement(
                                clearPos, Blocks.AIR.defaultBlockState(), JailTemplate.Role.EMPTY, 3));
                    }
                }
            }
        }

        // Order writes: 0 = foundations & load-bearing shell, 1 = attachments/desk/lanterns, 2 = doors/bunks, 3 = air clears
        List<ConcretePlacement> concrete = new ArrayList<>(byPos.values());
        concrete.sort(Comparator.comparingInt(ConcretePlacement::phase)
                .thenComparingInt(cp -> cp.pos().getY()));

        if (concrete.size() > PermanentJail.MAX_JOURNAL) {
            McaCrime.LOGGER.warn("Template {} expanded to {} entries (> MAX_JOURNAL {}); refusing build",
                    tpl.id(), concrete.size(), PermanentJail.MAX_JOURNAL);
            return new Outcome(null, Refusal.FAILED);
        }

        // Final claim & protection check across EVERY concrete position before writing
        List<BlockPos> concretePositions = new ArrayList<>(concrete.size());
        BlockPos protMin = new BlockPos(
                Math.min(opMin.getX(), entranceWorld.getX()),
                Math.min(opMin.getY(), entranceWorld.getY()),
                Math.min(opMin.getZ(), entranceWorld.getZ()));
        BlockPos protMax = new BlockPos(
                Math.max(opMax.getX(), entranceWorld.getX()),
                Math.max(opMax.getY(), entranceWorld.getY() + 1),
                Math.max(opMax.getZ(), entranceWorld.getZ()));
        List<PermanentJail.Placement> journal = new ArrayList<>(concrete.size());
        for (ConcretePlacement cp : concrete) {
            concretePositions.add(cp.pos());
            BlockState current = level.getBlockState(cp.pos());
            journal.add(new PermanentJail.Placement(cp.pos(), NbtUtils.writeBlockState(current),
                    NbtUtils.writeBlockState(cp.target())));
            protMin = new BlockPos(
                    Math.min(protMin.getX(), cp.pos().getX()),
                    Math.min(protMin.getY(), cp.pos().getY()),
                    Math.min(protMin.getZ(), cp.pos().getZ()));
            protMax = new BlockPos(
                    Math.max(protMax.getX(), cp.pos().getX()),
                    Math.max(protMax.getY(), cp.pos().getY()),
                    Math.max(protMax.getZ(), cp.pos().getZ()));
        }
        if (!dev.otectus.mcacrime.jail.JailConstructionPolicy.allows(level, concretePositions)) {
            return new Outcome(null, Refusal.DENIED);
        }

        // Ensure public landing lies strictly outside operational building bounds (§2.7)
        if (entranceWorld.getX() >= opMin.getX() && entranceWorld.getX() <= opMax.getX()
                && entranceWorld.getY() >= opMin.getY() && entranceWorld.getY() <= opMax.getY()
                && entranceWorld.getZ() >= opMin.getZ() && entranceWorld.getZ() <= opMax.getZ()) {
            McaCrime.LOGGER.warn("Refusing template {}: release point {} overlaps operational bounds {}..{}",
                    tpl.id(), entranceWorld, opMin, opMax);
            return new Outcome(null, Refusal.FAILED);
        }

        List<PermanentJail.Slot> slots = new ArrayList<>();
        int cellLimit = Math.max(1, Math.min(cellsRequested, tpl.cells().size()));
        for (int i = 0; i < cellLimit; i++) {
            JailTemplate.CellSpec cs = tpl.cells().get(i);
            BlockPos standW = tpl.transform(cs.stand(), origin, outwardFacing);
            BlockPos doorW = tpl.transform(cs.doorLower(), origin, outwardFacing);
            BlockPos minW = tpl.transform(cs.min(), origin, outwardFacing);
            BlockPos maxW = tpl.transform(cs.max(), origin, outwardFacing);
            slots.add(new PermanentJail.Slot(i, standW, doorW, true, minW, maxW,
                    tpl.transform(cs.bunkFoot(), origin, outwardFacing)));
        }

        String jailName = explicitName != null && !explicitName.isEmpty()
                ? explicitName
                : (settlement.styleId() + "_" + tpl.size().name().toLowerCase(Locale.ROOT));
        PermanentJail jail = new PermanentJail(
                UUID.randomUUID(), level.dimension().location(), settlement.linkedMcaVillageId(),
                PermanentJail.Origin.COMMISSIONED, opMin, opMax, entranceWorld, slots, 0,
                PermanentJail.State.BUILDING, jailName, level.getGameTime(), journal,
                settlement.id().startsWith("adhoc:") ? "" : settlement.id(),
                settlement.styleId(), tpl.id().toString(), settlement.abandoned(), settlement.intakeDeferred(),
                protMin, protMax);

        if (!store.put(jail)) {
            return new Outcome(null, Refusal.FULL);
        }

        List<BlockPos> placedPositions = new ArrayList<>(concrete.size());
        List<PermanentJail.Placement> activeRecoveryJournal = journal;
        try {
            for (ConcretePlacement cp : concrete) {
                level.setBlock(cp.pos(), cp.target(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                placedPositions.add(cp.pos());
            }
            // Apply neighbor shape updates until convergence so iron bars, cell doors (in_bars),
            // fences, walls, panes and stairs connect regardless of placementPhase ordering.
            settleShapes(placedPositions, pos -> {
                BlockState state = level.getBlockState(pos);
                BlockState settled = state;
                for (Direction d : Direction.values()) {
                    BlockPos nb = pos.relative(d);
                    settled = settled.updateShape(d, level.getBlockState(nb), level, pos, nb);
                }
                if (settled != state && !settled.isAir()) {
                    level.setBlock(pos, settled, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    return true;
                }
                return false;
            });
            // Refresh journal's placed state with settled BlockStates, persist it for crash recovery, and verify!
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
                verifiedJournal.add(new PermanentJail.Placement(entry.pos(), entry.original(),
                        NbtUtils.writeBlockState(actual)));
            }
            activeRecoveryJournal = verifiedJournal;
            jail = jail.withJournal(verifiedJournal);
            if (!store.put(jail)) {
                throw new IllegalStateException("Could not persist verified BUILDING journal for " + jail.id());
            }

            for (BlockPos pos : placedPositions) {
                BlockState s = level.getBlockState(pos);
                level.blockUpdated(pos, s.getBlock());
                // Ensure Warden's Desk POI registers deterministically when placed via UPDATE_KNOWN_SHAPE
                if (s.getBlock() instanceof WardensDeskBlock
                        && level.getPoiManager().getType(pos).isEmpty()) {
                    PoiTypes.forState(s).ifPresent(poi -> level.getPoiManager().add(pos, poi));
                }
            }

            // Post-settling structural & route verification: public landing, desk, doors, bunks and cell stands!
            if (!SafeCustodyDestination.isStructurallySafeStand(level, entranceWorld)) {
                throw new IllegalStateException("Public release landing unsafe after settling at " + entranceWorld);
            }
            for (PermanentJail.Slot slot : slots) {
                if (!PermanentJails.completeDoor(level, slot.door())
                        || !PermanentJails.bedReady(level, slot)
                        || !PermanentJails.isSlotStandHealthy(level, slot)) {
                    throw new IllegalStateException("Commissioned cell #" + slot.index()
                            + " failed post-placement check at " + slot.stand());
                }
            }
        } catch (RuntimeException failed) {
            McaCrime.LOGGER.warn("MCA: Crime could not finish jail build at {}; rolling back cleanly", origin, failed);
            rollback(level, activeRecoveryJournal);
            store.remove(jail.id());
            return new Outcome(null, Refusal.FAILED);
        }

        PermanentJail active = jail.withState(PermanentJail.State.ACTIVE);
        if (!store.put(active)) {
            rollback(level, activeRecoveryJournal);
            store.remove(jail.id());
            return new Outcome(null, Refusal.FULL);
        }
        PermanentJails.ensureLocks(level, active);
        PermanentJails.evictCivilianBedClaims(level, active, CrimeWorldData.get(level.getServer()));
        return new Outcome(active, Refusal.NONE);
    }

    static final int MAX_SETTLE_PASSES = 4;

    /**
     * Runs neighbor shape settling across {@code positions} until convergence (bounded by
     * {@link #MAX_SETTLE_PASSES}) so multi-hop shape dependencies connect regardless of placement
     * order — e.g. Phase 1 {@code ReinforcedBarsBlock} only joins a Phase 2 {@code CellDoorBlock}
     * after the door settles {@code in_bars=true} on pass 1.
     */
    static int settleShapes(Collection<BlockPos> positions, Predicate<BlockPos> settleOne) {
        int passes = 0;
        for (int pass = 0; pass < MAX_SETTLE_PASSES; pass++) {
            passes++;
            boolean changed = false;
            for (BlockPos pos : positions) {
                if (settleOne.test(pos)) {
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
        return passes;
    }

    private static int placementPhase(JailTemplate.Role role) {
        return switch (role) {
            case EMPTY -> 3;
            case ENTRANCE_DOOR, CELL_DOOR, BUNK_NORTH, BUNK_SOUTH, BUNK_EAST, BUNK_WEST -> 2;
            case LANTERN, WARDENS_DESK, DESK_BLOCK, BOOKSHELF, PORCH_FENCE, RAIL_FENCE,
                 WINDOW_PANE, GLASS_SHUTTER, TRAPDOOR_TRIM, BARS_EXTERIOR, BARS_INTERIOR, BARS_GAP -> 1;
            default -> 0;
        };
    }

    static BlockState resolveBlockState(
            JailTemplate.PlacedBlock pb,
            LocalArchitectureSampler.MaterialPalette palette,
            Rotation rotation,
            Direction outwardFacing,
            boolean abandoned,
            BlockPos worldPos) {

        Block override = LocalArchitectureSampler.resolveBlockId(pb.explicitBlockId());
        BlockState base = override != null ? override.defaultBlockState() : palette.defaultForRole(pb.role());

        if (pb.role() == JailTemplate.Role.ENTRANCE_DOOR || pb.role() == JailTemplate.Role.CELL_DOOR) {
            Direction facing = JailTemplate.rotateDir(
                    pb.localFacing() != null ? pb.localFacing() : Direction.NORTH, outwardFacing);
            DoorHingeSide hinge = pb.doorHinge() != null ? pb.doorHinge() : DoorHingeSide.LEFT;
            DoubleBlockHalf half = pb.doorHalf() != null ? pb.doorHalf() : DoubleBlockHalf.LOWER;
            return base.setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, hinge)
                    .setValue(DoorBlock.HALF, half)
                    .setValue(DoorBlock.OPEN, false);
        }
        if (pb.role() == JailTemplate.Role.BUNK_NORTH || pb.role() == JailTemplate.Role.BUNK_SOUTH
                || pb.role() == JailTemplate.Role.BUNK_EAST || pb.role() == JailTemplate.Role.BUNK_WEST) {
            Direction facing = JailTemplate.rotateDir(
                    pb.localFacing() != null ? pb.localFacing() : Direction.EAST, outwardFacing);
            BedPart part = pb.bedPart() != null ? pb.bedPart() : BedPart.FOOT;
            return base.setValue(BunkBlock.FACING, facing).setValue(BunkBlock.PART, part);
        }

        boolean explicitlyOriented = false;

        if (base.hasProperty(WardensDeskBlock.FACING)) {
            Direction facing = pb.localFacing() != null && pb.localFacing().getAxis().isHorizontal()
                    ? JailTemplate.rotateDir(pb.localFacing(), outwardFacing)
                    : JailTemplate.rotateDir(Direction.WEST, outwardFacing);
            base = base.setValue(WardensDeskBlock.FACING, facing);
            explicitlyOriented = true;
        }
        if (base.hasProperty(StairBlock.FACING)) {
            Direction local = pb.localFacing() != null && pb.localFacing().getAxis().isHorizontal()
                    ? pb.localFacing() : Direction.NORTH;
            base = base.setValue(StairBlock.FACING, JailTemplate.rotateDir(local, outwardFacing));
            if (base.hasProperty(StairBlock.HALF)) {
                base = base.setValue(StairBlock.HALF, pb.stairHalf() != null ? pb.stairHalf() : Half.BOTTOM);
            }
            explicitlyOriented = true;
        }
        if (base.hasProperty(TrapDoorBlock.FACING)) {
            Direction local = pb.localFacing() != null && pb.localFacing().getAxis().isHorizontal()
                    ? pb.localFacing() : Direction.NORTH;
            base = base.setValue(TrapDoorBlock.FACING, JailTemplate.rotateDir(local, outwardFacing));
            if (base.hasProperty(TrapDoorBlock.HALF)) {
                base = base.setValue(TrapDoorBlock.HALF, pb.stairHalf() != null ? pb.stairHalf() : Half.BOTTOM);
            }
            if (base.hasProperty(TrapDoorBlock.OPEN)) {
                base = base.setValue(TrapDoorBlock.OPEN, Boolean.TRUE.equals(pb.open()));
            }
            explicitlyOriented = true;
        }
        if (base.hasProperty(SlabBlock.TYPE) && pb.slabType() != null) {
            base = base.setValue(SlabBlock.TYPE, pb.slabType());
            explicitlyOriented = true;
        }
        if (base.hasProperty(RotatedPillarBlock.AXIS)) {
            Direction.Axis localAxis = pb.axis() != null ? pb.axis() : Direction.Axis.Y;
            base = base.setValue(RotatedPillarBlock.AXIS, JailTemplate.rotateAxis(localAxis, outwardFacing));
            explicitlyOriented = true;
        }
        if (base.hasProperty(LanternBlock.HANGING)) {
            boolean hang = pb.hanging() == null || pb.hanging();
            base = base.setValue(LanternBlock.HANGING, hang);
            explicitlyOriented = true;
        }
        if (base.hasProperty(EndRodBlock.FACING)) {
            Direction rodDir = pb.localFacing() != null
                    ? JailTemplate.rotateDir(pb.localFacing(), outwardFacing)
                    : (Boolean.FALSE.equals(pb.hanging()) ? Direction.UP : Direction.DOWN);
            base = base.setValue(EndRodBlock.FACING, rodDir);
            explicitlyOriented = true;
        }

        if (!explicitlyOriented) {
            base = base.rotate(rotation);
        }
        if (abandoned) {
            BlockState weathered = AbandonedPaletteOverlay.apply(worldPos, pb.role(), base);
            // Preserve slab/stair/axis properties if weathering only swapped masonry family
            if (weathered.getBlock() != base.getBlock()) {
                base = weathered;
            }
        }
        return base;
    }

    /** Abstraction over world block/POI/lock state for incremental, chunk-aware construction recovery. */
    interface RecoveryTarget {
        boolean isLoaded(BlockPos pos);

        boolean matchesExpected(BlockPos pos, CompoundTag placedState);

        void restoreEntry(BlockPos pos, CompoundTag originalState);

        default void finalizeRestored(List<BlockPos> restoredPositions) {
        }
    }

    static boolean matchesJournalTag(CompoundTag currentTag, CompoundTag placedTag) {
        if (currentTag == null || placedTag == null) return false;
        if (!currentTag.getString("Name").equals(placedTag.getString("Name"))) return false;
        CompoundTag curProps = currentTag.getCompound("Properties");
        CompoundTag expProps = placedTag.getCompound("Properties");
        if (curProps.contains("half") && expProps.contains("half")
                && !curProps.getString("half").equals(expProps.getString("half"))) {
            return false;
        }
        if (curProps.contains("part") && expProps.contains("part")
                && !curProps.getString("part").equals(expProps.getString("part"))) {
            return false;
        }
        return true;
    }

    private static RecoveryTarget serverLevelRecoveryTarget(ServerLevel level) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        ResourceLocation dim = level.dimension().location();
        return new RecoveryTarget() {
            @Override
            public boolean isLoaded(BlockPos pos) {
                return level.isLoaded(pos);
            }

            @Override
            public boolean matchesExpected(BlockPos pos, CompoundTag placedState) {
                BlockState placed = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), placedState);
                BlockState current = level.getBlockState(pos);
                return matchesPlacedBlock(current, placed);
            }

            @Override
            public void restoreEntry(BlockPos pos, CompoundTag originalState) {
                LockTarget target = LockTargetNormalizer.forBlock(level, dim, pos);
                LockService.at(data, target).ifPresent(lock -> {
                    if (lock.owner() == null) {
                        LockService.forget(data, lock.lockId());
                    }
                });
                if (level.getPoiManager().getType(pos).isPresent()) {
                    level.getPoiManager().remove(pos);
                }
                BlockState original = NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), originalState);
                // Suppress neighbor-break cascade during reverse pass so 2-block doors/bunks restore both halves
                level.setBlock(pos, original, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                PoiTypes.forState(original).ifPresent(poi -> level.getPoiManager().add(pos, poi));
            }

            @Override
            public void finalizeRestored(List<BlockPos> restoredPositions) {
                for (BlockPos pos : restoredPositions) {
                    if (level.isLoaded(pos)) {
                        level.blockUpdated(pos, level.getBlockState(pos).getBlock());
                    }
                }
            }
        };
    }

    /** Restores what the build placed ONLY where the current world block still matches, cleaning POIs & locks. */
    static int rollback(ServerLevel level, List<PermanentJail.Placement> journal) {
        RecoveryTarget target = serverLevelRecoveryTarget(level);
        List<BlockPos> touched = new ArrayList<>();
        for (int i = journal.size() - 1; i >= 0; i--) {
            PermanentJail.Placement entry = journal.get(i);
            BlockPos pos = entry.pos();
            if (!target.isLoaded(pos)) continue;
            if (!target.matchesExpected(pos, entry.placed())) continue;
            target.restoreEntry(pos, entry.original());
            touched.add(pos);
        }
        target.finalizeRestored(touched);
        return touched.size();
    }

    private static boolean matchesPlacedBlock(BlockState current, BlockState placed) {
        if (current.getBlock() != placed.getBlock()) return false;
        if (current.hasProperty(DoorBlock.HALF) && placed.hasProperty(DoorBlock.HALF)
                && current.getValue(DoorBlock.HALF) != placed.getValue(DoorBlock.HALF)) return false;
        if (current.hasProperty(BunkBlock.PART) && placed.hasProperty(BunkBlock.PART)
                && current.getValue(BunkBlock.PART) != placed.getValue(BunkBlock.PART)) return false;
        return true;
    }

    /**
     * Incremental recovery of an interrupted {@code BUILDING} record: rolls back every currently loaded journal
     * position (preserving intervening player edits and cleaning POIs/unowned locks), shrinks the persisted
     * {@code BUILDING} journal if some chunks are still unloaded, and removes the record once all chunks complete.
     */
    static int recoverWithTarget(RecoveryTarget target, PermanentJailStore store, PermanentJail jail) {
        if (jail.state() != PermanentJail.State.BUILDING) {
            return 0;
        }
        List<PermanentJail.Placement> journal = jail.journal();
        if (journal.isEmpty()) {
            store.remove(jail.id());
            return 0;
        }
        boolean anyLoaded = false;
        for (PermanentJail.Placement entry : journal) {
            if (target.isLoaded(entry.pos())) {
                anyLoaded = true;
                break;
            }
        }
        if (!anyLoaded) {
            return 0;
        }
        List<BlockPos> touched = new ArrayList<>();
        boolean[] pending = new boolean[journal.size()];
        for (int i = journal.size() - 1; i >= 0; i--) {
            PermanentJail.Placement entry = journal.get(i);
            BlockPos pos = entry.pos();
            if (!target.isLoaded(pos)) {
                pending[i] = true;
                continue;
            }
            if (target.matchesExpected(pos, entry.placed())) {
                target.restoreEntry(pos, entry.original());
                touched.add(pos);
            }
        }
        target.finalizeRestored(touched);

        List<PermanentJail.Placement> remaining = new ArrayList<>();
        for (int i = 0; i < journal.size(); i++) {
            if (pending[i]) {
                remaining.add(journal.get(i));
            }
        }
        if (remaining.isEmpty()) {
            store.remove(jail.id());
        } else {
            store.put(jail.withJournal(remaining));
        }
        return touched.size();
    }

    /** A jail still BUILDING on load: an interrupted build, rolled back incrementally as journal chunks load. */
    static void recover(ServerLevel level, PermanentJailStore store, PermanentJail jail) {
        int restored = recoverWithTarget(serverLevelRecoveryTarget(level), store, jail);
        if (restored > 0 && store.jail(jail.id()) == null) {
            McaCrime.LOGGER.info("MCA: Crime rolled back an interrupted jail construction at {} ({} blocks restored)",
                    jail.entrance(), restored);
        }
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
