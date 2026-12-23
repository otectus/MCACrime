package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.decree.Decree;
import dev.otectus.mcacrime.enforcement.NpcCriminalPursuit;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.guard.GuardStore;
import dev.otectus.mcacrime.guard.GuardTask;
import dev.otectus.mcacrime.jail.HoldingCellService;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.ai.thief.ThiefBehaviorService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.util.PlayerIdentity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Unified server-authoritative lifecycle coordinator for dismissing, resolving, reopening,
 * closing investigations, archiving, and purging crime cases (0.9.7).
 *
 * <p>Preserves multi-case custodial holds, separates player/NPC Heat and custody reconciliation,
 * avoids force-loading unloaded chunks, and records durable audit entries for administrative acts.
 */
public final class CaseLifecycleService {

    public record Outcome(
            boolean ok,
            int affected,
            int skipped,
            int released,
            int retainedHolds,
            int deferred,
            List<UUID> caseIds,
            String messageKey,
            List<String> details) {
    }

    private CaseLifecycleService() {
    }

    public static Outcome dismiss(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                  String actorKey, String actorName, @Nullable String reason, boolean dryRun) {
        if (server == null || caseId == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        return dismissMany(server, List.of(caseId), scopeOfCase(server, caseId),
                "dismiss", actorKey, actorName, reason, dryRun);
    }

    /** Keep reviewed relief distinct from clearing a docket without deciding the merits. */
    static Outcome grantAppeal(MinecraftServer server, UUID caseId, UUID reviewer, String name, String reason) {
        return dismissMany(server, List.of(caseId), scopeOfCase(server, caseId),
                "appeal_granted", reviewer.toString(), name, reason, false);
    }

    public static Outcome dismissMany(@Nullable MinecraftServer server,
                                      List<UUID> requestedCaseIds,
                                      String scope,
                                      String operation,
                                      String actorKey,
                                      String actorName,
                                      @Nullable String reason,
                                      boolean dryRun) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.readonly", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        String safeReason = reason == null || reason.isBlank() ? "administrative" : reason.trim();

        int affected = 0;
        int skipped = 0;
        int released = 0;
        int retainedHolds = 0;
        int deferred = 0;
        List<UUID> movedIds = new ArrayList<>();
        List<String> details = new ArrayList<>();
        Set<UUID> affectedPlayersToSync = new HashSet<>();

        // Track simulated dismissals when dryRun == true so previews stay accurate across shared sentences.
        Set<UUID> previewRemovedIds = new HashSet<>();
        for (UUID id : requestedCaseIds) {
            if (id != null) {
                previewRemovedIds.add(id);
            }
        }

        for (UUID caseId : requestedCaseIds) {
            if (caseId == null) {
                continue;
            }
            CrimeRecord before = data.recordById(caseId).orElse(null);
            if (before == null || !before.actionable()) {
                skipped++;
                continue;
            }
            if (dryRun) {
                affected++;
                movedIds.add(caseId);
                PreviewStep sim = previewDismissStep(server, data, before, previewRemovedIds);
                released += sim.released();
                retainedHolds += sim.retained();
                deferred += sim.deferred();
                continue;
            }

            UUID actorUuid = parseActorUuid(actorKey);
            Map<String, String> ctx = Map.of("reason", safeReason.length() > 80
                    ? safeReason.substring(0, 80) : safeReason);
            CrimeCaseService.Result res = CrimeCaseService.resolve(
                    data, now, caseId, Resolution.DISMISSED,
                    McaCrime.id("appeal_granted".equals(operation) ? "appeal_granted" : "case_dismiss"),
                    "dismiss:" + caseId + ":rev" + before.resolutionRevision(),
                    actorUuid, ctx, true, CrimeCaseService.ResolutionGate.ALLOW_ALL,
                    CrimeCaseService.ResolutionSink.forServer(server));
            if (!res.successful()) {
                skipped++;
                continue;
            }

            affected++;
            movedIds.add(caseId);
            CrimeRecord after = data.recordById(caseId).orElse(before);
            CaseManagementStore cases = data.store(CaseManagementStore.class);
            CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, after, null, null, null, null);
            cases.putMetadata(meta.withInvestigationClosed(false));

            if (after.sentenceId() != null) {
                CrimeRecord unbound = after.withSentence(null);
                data.replaceRecord(unbound);
                after = unbound;
            }

            StepResult step = reconcileEnforcementAfterClosure(server, data, before, now,
                    "dismiss:" + caseId, affectedPlayersToSync);
            dev.otectus.mcacrime.news.CrimeNewsService.onCaseDismissed(server, caseId, now);
            released += step.released();
            retainedHolds += step.retained();
            deferred += step.deferred();
            if (step.note() != null && !step.note().isEmpty()) {
                details.add(step.note());
            }
        }

        if (!dryRun && affected > 0) {
            for (UUID playerId : affectedPlayersToSync) {
                ServerPlayer online = server.getPlayerList().getPlayer(playerId);
                if (online != null) {
                    CrimeNetwork.sendSelfStatus(online);
                    CrimeNetwork.sendCaptiveStatus(online);
                }
            }
            var store = data.store(CaseManagementStore.class);
            store.recordAudit(
                    now, Instant.now().getEpochSecond(), actorKey, actorName,
                    operation, scope, movedIds, affected, skipped, released, retainedHolds, deferred, safeReason);
            CrimeNetwork.broadcastCaseInvalidated(server, store.worldCaseRevision());
        }

        String msgKey = dryRun ? "mcacrime.case.preview"
                : (affected > 0 ? "mcacrime.case.dismissed" : "mcacrime.case.none_eligible");
        return new Outcome(true, affected, skipped, released, retainedHolds, deferred,
                List.copyOf(movedIds), msgKey, List.copyOf(details));
    }

    public static Outcome resolve(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                  @Nullable Resolution target, String actorKey, String actorName,
                                  @Nullable String reason) {
        if (server == null || caseId == null || target == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (!ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.readonly", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord before = data.recordById(caseId).orElse(null);
        if (before == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (before.resolution() == target) {
            return new Outcome(true, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.duplicate_state", List.of());
        }
        if (!CaseTransitions.allowed(before.resolution(), target, true)) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.invalid_transition", List.of());
        }
        if (target == Resolution.DISMISSED) {
            return dismiss(server, caseId, actorKey, actorName, reason, false);
        }
        if (target == Resolution.UNRESOLVED) {
            boolean force = before.resolution() == Resolution.SERVED
                    || before.resolution() == Resolution.FINED
                    || before.resolution() == Resolution.DECEASED;
            return reopen(server, caseId, actorKey, actorName, reason, force);
        }

        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        String safeReason = reason == null || reason.isBlank() ? "admin_resolve" : reason.trim();
        CrimeCaseService.Result res = CrimeCaseService.resolve(
                data, now, caseId, target, McaCrime.id("case_resolve"),
                "resolve:" + caseId + ":" + target.name() + ":rev" + before.resolutionRevision(),
                parseActorUuid(actorKey), Map.of("reason", safeReason.length() > 80
                        ? safeReason.substring(0, 80) : safeReason),
                true, CrimeCaseService.ResolutionGate.ALLOW_ALL,
                CrimeCaseService.ResolutionSink.forServer(server));
        if (!res.successful()) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.invalid_transition", List.of());
        }

        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, before, null, null, null, null);
        cases.putMetadata(meta.withInvestigationClosed(false));

        Set<UUID> toSync = new HashSet<>();
        int released = 0;
        int retained = 0;
        int deferred = 0;
        if (!CaseTransitions.isActionable(target)) {
            CrimeRecord after = data.recordById(caseId).orElse(before);
            if (after.sentenceId() != null) {
                data.replaceRecord(after.withSentence(null));
            }
            StepResult step = reconcileEnforcementAfterClosure(server, data, before, now,
                    "resolve:" + caseId, toSync);
            released += step.released();
            retained += step.retained();
            deferred += step.deferred();
        }
        for (UUID playerId : toSync) {
            ServerPlayer online = server.getPlayerList().getPlayer(playerId);
            if (online != null) {
                CrimeNetwork.sendSelfStatus(online);
                CrimeNetwork.sendCaptiveStatus(online);
            }
        }
        cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                "resolve:" + target.name().toLowerCase(), meta.scopeKey(), List.of(caseId),
                1, 0, released, retained, deferred, safeReason);
        dev.otectus.mcacrime.news.CrimeNewsService.onCaseResolved(server, caseId, target, now);
        CrimeNetwork.broadcastCaseInvalidated(server, cases.worldCaseRevision());
        return new Outcome(true, 1, 0, released, retained, deferred, List.of(caseId),
                "mcacrime.case.resolved", List.of());
    }

    public static Outcome reopen(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                 String actorKey, String actorName, @Nullable String reason, boolean force) {
        if (server == null || caseId == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (!ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.readonly", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord before = data.recordById(caseId).orElse(null);
        if (before == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (before.actionable()) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.already_open", List.of());
        }
        if (!CaseTransitions.canReopenAdmin(before.resolution(), force)) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.reopen_requires_force", List.of());
        }

        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        String safeReason = reason == null || reason.isBlank() ? "admin_reopen" : reason.trim();
        CrimeCaseService.Result res = CrimeCaseService.resolve(
                data, now, caseId, Resolution.UNRESOLVED, McaCrime.id("case_reopen"),
                "reopen:" + caseId + ":rev" + before.resolutionRevision(),
                parseActorUuid(actorKey), Map.of("reason", safeReason.length() > 80
                        ? safeReason.substring(0, 80) : safeReason),
                true, CrimeCaseService.ResolutionGate.ALLOW_ALL,
                CrimeCaseService.ResolutionSink.forServer(server));
        if (!res.successful()) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.invalid_transition", List.of());
        }

        // Unbind stale closed sentenceId so re-arrest creates a fresh sentence with prior served/paid credit.
        CrimeRecord reopened = data.recordById(caseId).orElse(before);
        if (reopened.sentenceId() != null) {
            data.replaceRecord(reopened.withSentence(null));
        }

        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, reopened, null, null, null, null);
        long creditTicks = 0L;
        if (before.resolution() == Resolution.SERVED) {
            creditTicks = before.jailTicks();
            UUID served = before.settledSentence().orElse(null);
            if (creditTicks <= 0L && served != null) {
                SentenceShare share = cases.sentenceShare(served);
                if (share != null) {
                    creditTicks = share.shareFor(caseId);
                }
            }
        }
        long creditFine = before.resolution() == Resolution.FINED ? Math.max(0L, before.fineAmount()) : 0L;
        cases.putMetadata(meta.withAddedCredits(creditTicks, creditFine));

        cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                force ? "reopen_force" : "reopen", meta.scopeKey(), List.of(caseId),
                1, 0, 0, 0, 0, safeReason);
        CrimeNetwork.broadcastCaseInvalidated(server, cases.worldCaseRevision());
        return new Outcome(true, 1, 0, 0, 0, 0, List.of(caseId), "mcacrime.case.reopened", List.of());
    }

    public static Outcome closeInvestigation(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                             String actorKey, String actorName, @Nullable String reason) {
        if (server == null || caseId == null || !ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        if (meta.investigationClosed()) {
            return new Outcome(true, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.duplicate_state", List.of());
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        cases.putMetadata(meta.withInvestigationClosed(true));
        dev.otectus.mcacrime.news.CrimeNewsService.onInvestigationClosed(server, caseId, now);
        cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                "close_investigation", meta.scopeKey(), List.of(caseId),
                1, 0, 0, 0, 0, reason == null ? "investigation_closed" : reason);
        CrimeNetwork.broadcastCaseInvalidated(server, cases.worldCaseRevision());
        return new Outcome(true, 1, 0, 0, 0, 0, List.of(caseId), "mcacrime.case.investigation_closed", List.of());
    }

    public static Outcome archive(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                  String actorKey, String actorName, @Nullable String reason) {
        if (server == null || caseId == null || !ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (record.actionable()) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.cannot_archive_active", List.of());
        }
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        if (meta.archived()) {
            return new Outcome(true, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.duplicate_state", List.of());
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        cases.putMetadata(meta.withArchived(true, now));
        cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                "archive", meta.scopeKey(), List.of(caseId),
                1, 0, 0, 0, 0, reason == null ? "archived" : reason);
        CrimeNetwork.broadcastCaseInvalidated(server, cases.worldCaseRevision());
        return new Outcome(true, 1, 0, 0, 0, 0, List.of(caseId), "mcacrime.case.archived", List.of());
    }

    /** Explicit permanent deletion of a non-actionable case (never called by dismiss or clear). */
    public static Outcome purge(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                String actorKey, String actorName, @Nullable String reason) {
        if (server == null || caseId == null || !ServerMutationGate.allows(server)) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return new Outcome(false, 0, 0, 0, 0, 0, List.of(), "mcacrime.case.not_found", List.of());
        }
        if (record.actionable()) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.case.cannot_purge_active", List.of());
        }
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CaseMetadata meta = cases.metadata(caseId);
        String scope = meta == null ? CaseManagementStore.scopeKeyOf(record.community()) : meta.scopeKey();
        if (!data.purgeCaseRecord(caseId)) {
            return new Outcome(false, 0, 1, 0, 0, 0, List.of(), "mcacrime.readonly", List.of());
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                "purge", scope, List.of(caseId), 1, 0, 0, 0, 0, reason == null ? "purged" : reason);
        CrimeNetwork.broadcastCaseInvalidated(server, cases.worldCaseRevision());
        return new Outcome(true, 1, 0, 0, 0, 0, List.of(caseId), "mcacrime.case.purged", List.of());
    }

    /** Drains queued offline Heat/custody reconciliation when a player logs in. */
    public static void drainPendingForPlayer(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);

        // Always strip deferred masked Heat for cases that are no longer actionable.
        PlayerCrimeData pData = CrimeCapabilities.get(player).orElse(null);
        if (pData != null && !pData.getPendingMaskedHeat().isEmpty()) {
            pData.getPendingMaskedHeat().removeIf(entry -> {
                try {
                    UUID id = UUID.fromString(entry.incidentId());
                    return data.recordById(id).map(r -> !r.actionable()).orElse(false);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }
            });
        }

        PendingEntityReconcile pending = cases.consumePendingReconcile(player.getUUID()).orElse(null);
        if (pending == null) {
            return;
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        long curHeat = CrimeState.getHeat(player);
        long ded = Math.min(curHeat, pending.maxHeatDeduction());
        long targetHeat = Math.max(pending.heatFloor(), curHeat - ded);
        int wantedThreshold = 50;
        try {
            wantedThreshold = McaCrimeConfig.COMMON.wantedHeatThreshold.get();
        } catch (IllegalStateException ignored) {
        }
        if (pending.clearWantedIfNoActiveCases() && targetHeat < wantedThreshold && !hasRemainingPublicCase(data, cases, player.getUUID())) {
            WarrantService.closeAdministratively(server, player.getUUID(), now);
        }
        if (targetHeat != curHeat) {
            CrimeState.setHeat(player, targetHeat, McaCrime.id("case_reconcile"),
                    "reconcile:" + pending.entityId() + ":" + pending.revision());
        }

        if (pData != null && pData.isJailed()) {
            JailState jail = pData.getJail();
            UUID sid = jail.getSentenceId();
            boolean anySurviving = sid != null && hasSurvivingSentenceHold(data, sid);
            if (!anySurviving && (pending.walkOutIfInJail()
                    || (pending.releaseSentenceId() != null && pending.releaseSentenceId().equals(sid)))) {
                JailService.release(player, ReleaseReason.ADMIN, "mcacrime.case.dismissed.released");
            } else if (anySurviving && pending.maxRemainingSentenceTicks() >= 1
                    && jail.getRemainingOnlineTicks() > pending.maxRemainingSentenceTicks()) {
                jail.setRemainingOnlineTicks(pending.maxRemainingSentenceTicks());
            }
        }
        CrimeNetwork.sendSelfStatus(player);
        CrimeNetwork.sendCaptiveStatus(player);
    }

    /** Drains queued unloaded-NPC cleanup when a villager rejoins or ticks loaded. */
    public static void drainPendingForNpc(@Nullable LivingEntity npc) {
        if (npc == null || npc instanceof ServerPlayer || !(npc.level() instanceof ServerLevel level)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        PendingEntityReconcile pending = cases.consumePendingReconcile(npc.getUUID()).orElse(null);
        if (pending == null) {
            return;
        }
        UUID entityId = npc.getUUID();
        if (pending.clearWantedIfNoActiveCases() && !hasAnyActiveNpcPursuitBasis(data, cases, entityId)) {
            NpcCriminalPursuit.cancelFor(entityId);
        }
        CustodyRecord custody = data.getCustody(entityId);
        if (custody != null && custody.isLawful()) {
            UUID sid = custody.getSentenceId();
            boolean anySurviving = sid != null && hasSurvivingSentenceHold(data, sid);
            if (!anySurviving && (pending.walkOutIfInJail()
                    || (pending.releaseSentenceId() != null && pending.releaseSentenceId().equals(sid)))) {
                CustodyService.release(server, entityId, CustodyReleaseReason.ADMIN);
                PermanentJails.releaseFor(server, entityId);
                HoldingCellService.releaseAndDismantle(server, entityId);
                ThiefBehaviorService.markReleased(server, entityId);
            } else if (anySurviving && pending.maxRemainingSentenceTicks() >= 1
                    && custody.getRemainingJailTicks() > pending.maxRemainingSentenceTicks()) {
                custody.setRemainingJailTicks(pending.maxRemainingSentenceTicks());
                data.setDirty();
            }
        }
    }

    // --- internal enforcement reconciliation --------------------------------------------------------------------

    private record PreviewStep(int released, int retained, int deferred) {
    }

    private static PreviewStep previewDismissStep(MinecraftServer server, CrimeWorldData data,
                                                  CrimeRecord record, Set<UUID> batchIds) {
        UUID sid = record.sentenceId();
        if (sid == null) {
            return new PreviewStep(0, 0, 0);
        }
        boolean otherSurvives = false;
        for (CrimeRecord other : data.recordsForSentence(sid)) {
            if (!other.id().equals(record.id()) && other.actionable() && !batchIds.contains(other.id())) {
                otherSurvives = true;
                break;
            }
        }
        if (!otherSurvives) {
            for (Decree d : data.decreesOf(record.offender())) {
                if (d.open() && sid.equals(d.sentenceId())) {
                    otherSurvives = true;
                    break;
                }
            }
        }
        if (otherSurvives) {
            return new PreviewStep(0, 1, 0);
        }
        ServerPlayer online = server.getPlayerList().getPlayer(record.offender());
        if (online != null) {
            JailState jail = CrimeCapabilities.get(online).map(PlayerCrimeData::getJail).orElse(null);
            if (jail != null && sid.equals(jail.getSentenceId())) {
                return new PreviewStep(1, 0, 0);
            }
            return new PreviewStep(0, 0, 0);
        }
        CustodyRecord custody = data.getCustody(record.offender());
        if (custody != null && custody.isLawful() && sid.equals(custody.getSentenceId())) {
            if (PlayerIdentity.isKnownPlayer(server, record.offender())) {
                return new PreviewStep(0, 0, 1);
            }
            return new PreviewStep(1, 0, 0);
        }
        if (PlayerIdentity.isKnownPlayer(server, record.offender())) {
            return new PreviewStep(0, 0, 1);
        }
        return new PreviewStep(0, 0, 0);
    }

    private record StepResult(int released, int retained, int deferred, @Nullable String note) {
    }

    private static StepResult reconcileEnforcementAfterClosure(MinecraftServer server, CrimeWorldData data,
                                                               CrimeRecord closed, long now, String dedupePrefix,
                                                               Set<UUID> playersToSync) {
        UUID offender = closed.offender();
        UUID caseId = closed.id();
        CaseManagementStore cases = data.store(CaseManagementStore.class);

        data.removeReportsForIncident(caseId);
        cancelLinkedGuardTasks(server, data, offender, caseId);

        int released = 0;
        int retained = 0;
        int deferred = 0;
        String note = null;

        boolean remainingPublic = hasRemainingPublicCase(data, cases, offender);
        ServerPlayer onlinePlayer = server.getPlayerList().getPlayer(offender);
        int wantedThreshold = 50;
        try {
            wantedThreshold = McaCrimeConfig.COMMON.wantedHeatThreshold.get();
        } catch (IllegalStateException ignored) {
        }

        if (onlinePlayer != null) {
            playersToSync.add(offender);
            PlayerCrimeData pData = CrimeCapabilities.get(onlinePlayer).orElse(null);
            long appliedDeduction = 0L;
            if (pData != null) {
                boolean wasDeferredMasked = pData.getPendingMaskedHeat().removeIf(
                        entry -> entry.incidentId().equals(caseId.toString()));
                if (!wasDeferredMasked && closed.heatGenerated() > 0L) {
                    appliedDeduction = Math.min(CrimeState.getHeat(onlinePlayer), closed.heatGenerated());
                }
            }
            long currentHeat = CrimeState.getHeat(onlinePlayer);
            long targetHeat = Math.max(0L, currentHeat - appliedDeduction);
            if (!remainingPublic || targetHeat < wantedThreshold) {
                WarrantService.closeAdministratively(server, offender, now);
            }
            if (targetHeat != currentHeat) {
                CrimeState.setHeat(onlinePlayer, targetHeat, McaCrime.id("case_management"), dedupePrefix);
            } else {
                CrimeState.recomputeDerived(onlinePlayer);
            }

            UUID closedSentenceId = closed.sentenceId();
            JailState jail = pData == null ? null : pData.getJail();
            if (closedSentenceId != null && jail != null && closedSentenceId.equals(jail.getSentenceId())) {
                if (hasSurvivingSentenceHold(data, closedSentenceId)) {
                    retained++;
                    int cap = computeSurvivingSentenceCap(data, cases, closedSentenceId, caseId,
                            jail.getRemainingOnlineTicks());
                    if (cap > 0 && cap < jail.getRemainingOnlineTicks()) {
                        jail.setRemainingOnlineTicks(cap);
                    }
                    note = "retained_hold:" + closedSentenceId;
                } else {
                    JailService.release(onlinePlayer, ReleaseReason.ADMIN, "mcacrime.case.dismissed.released");
                    released++;
                }
            } else if (closedSentenceId != null && hasSurvivingSentenceHold(data, closedSentenceId)) {
                retained++;
            }
        } else if (PlayerIdentity.isKnownPlayer(server, offender)) {
            // Offline player: never rewrite playerdata behind capabilities; queue PendingEntityReconcile.
            if (!remainingPublic) {
                WarrantService.closeAdministratively(server, offender, now);
            }
            UUID sid = closed.sentenceId();
            boolean surviving = sid != null && hasSurvivingSentenceHold(data, sid);
            int cap = sid == null || !surviving ? PendingEntityReconcile.NO_SENTENCE_CAP
                    : computeSurvivingSentenceCap(data, cases, sid, caseId, Integer.MAX_VALUE);
            if (surviving) {
                retained++;
            }
            boolean walkOut = sid != null && !surviving;
            cases.putPendingReconcile(new PendingEntityReconcile(
                    offender, true, closed.heatGenerated(), 0L, !remainingPublic,
                    walkOut ? sid : null, cap, walkOut, now, 0));
            deferred++;
        } else {
            // NPC offender
            if (!hasAnyActiveNpcPursuitBasis(data, cases, offender)) {
                NpcCriminalPursuit.cancelFor(offender);
            }
            UUID sid = closed.sentenceId();
            CustodyRecord custody = data.getCustody(offender);
            if (sid != null && custody != null && custody.isLawful() && sid.equals(custody.getSentenceId())) {
                if (hasSurvivingSentenceHold(data, sid)) {
                    retained++;
                    int cap = computeSurvivingSentenceCap(data, cases, sid, caseId, custody.getRemainingJailTicks());
                    if (cap > 0 && cap < custody.getRemainingJailTicks()) {
                        custody.setRemainingJailTicks(cap);
                        data.setDirty();
                    }
                } else {
                    CustodyService.release(server, offender, CustodyReleaseReason.ADMIN);
                    PermanentJails.releaseFor(server, offender);
                    HoldingCellService.releaseAndDismantle(server, offender);
                    ThiefBehaviorService.markReleased(server, offender);
                    released++;
                    if (!isEntityLoaded(server, offender)) {
                        cases.putPendingReconcile(new PendingEntityReconcile(
                                offender, false, 0L, 0L, true, sid,
                                PendingEntityReconcile.NO_SENTENCE_CAP, true, now, 0));
                        deferred++;
                    }
                }
            } else if (sid != null && hasSurvivingSentenceHold(data, sid)) {
                retained++;
            }
        }

        // Dismissal can remove the final supporting charge. Never retry under a changed law.
        if (CapitalSentenceService.condemned(server, offender)) {
            var custody = data.getCustody(offender);
            UUID sid = custody == null ? null : custody.getSentenceId();
            var decision = data.sentenceDecision(sid);
            var support = decision == null ? java.util.Set.<UUID>of() : new java.util.HashSet<>(decision.cases());
            boolean supported = CapitalSentenceService.casesFor(data, offender, sid).stream().anyMatch(record ->
                    decision == null ? dev.otectus.mcacrime.crime.type.CrimeIds.KILL_GUARD.equals(record.type())
                            : support.contains(record.id()));
            if (!supported) CapitalSentenceService.commute(server, offender);
        }

        return new StepResult(released, retained, deferred, note);
    }

    private static void cancelLinkedGuardTasks(MinecraftServer server, CrimeWorldData data,
                                               UUID offender, UUID caseId) {
        GuardStore guardStore = data.store(GuardStore.class);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        for (GuardTask task : List.copyOf(guardStore.tasks())) {
            if (task.state() != GuardTask.State.OPEN && task.state() != GuardTask.State.ACCEPTED) {
                continue;
            }
            if (caseId.equals(task.caseId())) {
                guardStore.put(task.finish(GuardTask.State.ENDED));
                continue;
            }
            if (task.kind() == GuardTask.Kind.ARREST && offender.equals(task.subject())) {
                String scope = task.dimension() + "/" + task.villageId();
                boolean hasLocalPublicCase = false;
                for (CrimeRecord rec : data.actionableFor(offender)) {
                    CaseMetadata meta = cases.metadata(rec.id());
                    String recScope = meta == null ? CaseManagementStore.scopeKeyOf(rec.community()) : meta.scopeKey();
                    if (scope.equals(recScope) && (meta == null || meta.publiclyIdentified())) {
                        hasLocalPublicCase = true;
                        break;
                    }
                }
                if (!hasLocalPublicCase && !isOnlineAndWanted(server, offender)) {
                    guardStore.put(task.finish(GuardTask.State.ENDED));
                }
            }
        }
    }

    private static boolean hasSurvivingSentenceHold(CrimeWorldData data, UUID sentenceId) {
        for (CrimeRecord other : data.recordsForSentence(sentenceId)) {
            if (other.actionable()) {
                return true;
            }
        }
        for (CrimeRecord r : data.allActiveRecords()) {
            if (sentenceId.equals(r.sentenceId())) {
                return true;
            }
        }
        for (Decree d : data.decrees()) {
            if (d.open() && sentenceId.equals(d.sentenceId())) {
                return true;
            }
        }
        return false;
    }

    private static int computeSurvivingSentenceCap(CrimeWorldData data, CaseManagementStore cases,
                                                   UUID sentenceId, UUID dismissedCaseId, long currentRemaining) {
        SentenceShare share = cases.sentenceShare(sentenceId);
        if (share == null) {
            return -1;
        }
        int dismissedShare = share.shareFor(dismissedCaseId);
        int survivingSum = 0;
        for (CrimeRecord remaining : data.recordsForSentence(sentenceId)) {
            if (remaining.actionable() && !remaining.id().equals(dismissedCaseId)) {
                survivingSum += Math.max(1, share.shareFor(remaining.id()));
            }
        }
        if (survivingSum <= 0) {
            survivingSum = 1;
        }
        long reduced = currentRemaining - Math.max(0L, dismissedShare);
        return (int) Math.max(survivingSum, Math.max(1L, reduced));
    }

    private static boolean hasRemainingPublicCase(CrimeWorldData data, CaseManagementStore cases, UUID offender) {
        for (CrimeRecord rec : data.actionableFor(offender)) {
            CaseMetadata meta = cases.metadata(rec.id());
            if (meta == null || meta.publiclyIdentified()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyActiveNpcPursuitBasis(CrimeWorldData data, CaseManagementStore cases, UUID npcId) {
        if (!data.stolenGoodsByThief(npcId).isEmpty()) {
            return true;
        }
        for (CrimeRecord rec : data.actionableFor(npcId)) {
            CaseMetadata meta = cases.metadata(rec.id());
            if (meta == null || meta.publiclyIdentified()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOnlineAndWanted(MinecraftServer server, UUID playerId) {
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        return online != null && CrimeState.isWanted(online);
    }

    private static boolean isEntityLoaded(MinecraftServer server, UUID entityId) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(entityId) != null) {
                return true;
            }
        }
        return false;
    }

    private static String scopeOfCase(MinecraftServer server, UUID caseId) {
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseMetadata meta = data.store(CaseManagementStore.class).metadata(caseId);
        if (meta != null) {
            return meta.scopeKey();
        }
        return data.recordById(caseId).map(r -> CaseManagementStore.scopeKeyOf(r.community()))
                .orElse(CaseMetadata.WILDERNESS_SCOPE);
    }

    @Nullable
    private static UUID parseActorUuid(@Nullable String actorKey) {
        if (actorKey == null || actorKey.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(actorKey);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
