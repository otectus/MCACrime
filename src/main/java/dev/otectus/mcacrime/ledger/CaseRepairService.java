package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Diagnostic and safe-repair service for case management consistency (0.9.7).
 *
 * <p>{@link #diagnose} is strictly read-only. {@link #applySafe} only repairs deterministic
 * structural inconsistencies ({@link Category#safe()}), distinguishes unloaded entities from
 * confirmed removals, and leaves ambiguous custody/Heat contradictions for explicit operator review.
 */
public final class CaseRepairService {

    public enum Category {
        MISSING_METADATA(true, "missing_metadata"),
        ORPHAN_REPORT(true, "orphan_report"),
        STALE_SENTENCE_LINK(true, "stale_sentence_link"),
        STALE_WARRANT(true, "stale_warrant"),
        DESTROYED_JAIL_HOLD(true, "destroyed_jail_hold"),
        CONTRADICTORY_CUSTODY(false, "contradictory_custody"),
        DECEASED_OR_REMOVED_NPC_CASE(false, "deceased_or_removed_npc"),
        UNBOUND_ACTIVE_CASE(false, "unbound_active_case"),
        AMBIGUOUS_MANUAL_REVIEW(false, "ambiguous_manual_review");

        private final boolean safe;
        private final String id;

        Category(boolean safe, String id) {
            this.safe = safe;
            this.id = id;
        }

        public boolean safe() {
            return safe;
        }

        public String id() {
            return id;
        }

        @Nullable
        public static Category parse(@Nullable String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            for (Category c : values()) {
                if (c.name().equalsIgnoreCase(raw) || c.id.equalsIgnoreCase(raw)) {
                    return c;
                }
            }
            return null;
        }

        public static Set<Category> allSafe() {
            EnumSet<Category> out = EnumSet.noneOf(Category.class);
            for (Category c : values()) {
                if (c.safe) {
                    out.add(c);
                }
            }
            return out;
        }
    }

    public record Finding(
            Category category,
            @Nullable UUID targetId,
            String scopeKey,
            String detail,
            boolean autoFixable) {
    }

    public record DiagnosticReport(
            List<Finding> findings,
            Map<Category, Integer> counts,
            int unloadedEntitiesSkipped) {

        public int totalCount() {
            return findings.size();
        }

        public int safeCount() {
            int n = 0;
            for (Finding f : findings) {
                if (f.autoFixable()) {
                    n++;
                }
            }
            return n;
        }
    }

    public record ApplyOutcome(
            boolean ok,
            int fixed,
            int skippedManual,
            List<Finding> appliedFindings,
            String message) {
    }

    private CaseRepairService() {
    }

    public static DiagnosticReport diagnose(@Nullable MinecraftServer server, @Nullable String scopeFilter) {
        if (server == null) {
            return new DiagnosticReport(List.of(), Map.of(), 0);
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();

        List<Finding> findings = new ArrayList<>();
        EnumMap<Category, Integer> counts = new EnumMap<>(Category.class);
        Set<UUID> unloadedSkipped = new HashSet<>();

        for (CrimeRecord record : data.allRecords()) {
            CaseMetadata meta = cases.metadata(record.id());
            String scope = meta != null ? meta.scopeKey() : CaseManagementStore.scopeKeyOf(record.community());
            if (scopeFilter != null && !scopeFilter.equals(scope)) {
                continue;
            }
            if (meta == null) {
                add(findings, counts, new Finding(Category.MISSING_METADATA, record.id(), scope,
                        "Ledger row lacks CaseMetadata", true));
            }
            if (!record.actionable() && record.sentenceId() != null) {
                add(findings, counts, new Finding(Category.STALE_SENTENCE_LINK, record.id(), scope,
                        "Closed case (" + record.resolution() + ") still references sentence " + record.sentenceId(),
                        true));
            }
            if (meta != null && meta.postClosureEvidenceFlag()) {
                add(findings, counts, new Finding(Category.AMBIGUOUS_MANUAL_REVIEW, record.id(), scope,
                        "Case #" + meta.caseNumber() + " received new evidence after closure", false));
            }
            if (record.actionable()) {
                UUID offender = record.offender();
                ServerPlayer player = server.getPlayerList().getPlayer(offender);
                if (record.sentenceId() != null) {
                    CustodyRecord custody = data.getCustody(offender);
                    UUID playerJailSid = player == null ? null : CrimeCapabilities.get(player)
                            .map(PlayerCrimeData::getJail).map(j -> j.getSentenceId()).orElse(null);
                    boolean matched = (custody != null && custody.isLawful() && record.sentenceId().equals(custody.getSentenceId()))
                            || record.sentenceId().equals(playerJailSid);
                    if (!matched) {
                        add(findings, counts, new Finding(Category.UNBOUND_ACTIVE_CASE, record.id(), scope,
                                "Active case points to sentence " + record.sentenceId() + " with no active hold",
                                false));
                    }
                }
                if (player == null && !isEntityLoaded(server, offender) && data.getCustody(offender) != null) {
                    unloadedSkipped.add(offender);
                }
            }
        }

        for (CrimeReport report : data.allReports()) {
            if (scopeFilter != null) {
                String repScope = CaseManagementStore.scopeKeyOf(report.jurisdiction());
                if (!scopeFilter.equals(repScope)) {
                    continue;
                }
            }
            if (data.recordById(report.incidentId()).isEmpty()) {
                add(findings, counts, new Finding(Category.ORPHAN_REPORT, report.reportId(),
                        CaseManagementStore.scopeKeyOf(report.jurisdiction()),
                        "Report references missing case " + report.incidentId(), true));
            }
        }

        if (scopeFilter == null) {
            int wantedThreshold = 50;
            try {
                wantedThreshold = McaCrimeConfig.COMMON.wantedHeatThreshold.get();
            } catch (IllegalStateException ignored) {
            }
            for (Warrant warrant : data.allWarrants()) {
                if (!warrant.open()) {
                    continue;
                }
                boolean anyActionable = !data.actionableFor(warrant.offender()).isEmpty();
                ServerPlayer online = server.getPlayerList().getPlayer(warrant.offender());
                boolean heatWanted = online != null && CrimeState.getHeat(online) >= wantedThreshold;
                if (!anyActionable && !heatWanted) {
                    add(findings, counts, new Finding(Category.STALE_WARRANT, warrant.id(),
                            CaseMetadata.WILDERNESS_SCOPE,
                            "Open warrant for " + warrant.offender() + " with no actionable cases", true));
                }
            }

            for (CellOccupancy occ : jails.occupancy()) {
                PermanentJail jail = jails.jail(occ.jailId());
                ServerLevel dimLevel = jail == null ? null
                        : server.getLevel(ResourceKey.create(Registries.DIMENSION, jail.dimension()));
                if (jail == null || jail.state() == PermanentJail.State.RETIRED || dimLevel == null) {
                    String scope = jail == null ? CaseMetadata.WILDERNESS_SCOPE
                            : jail.dimension() + "/" + jail.villageId();
                    add(findings, counts, new Finding(Category.DESTROYED_JAIL_HOLD, occ.prisoner(), scope,
                            "Occupancy references missing or retired jail " + occ.jailId(), true));
                } else if (now > occ.expiresAt() && !occ.occupied()) {
                    String scope = jail.dimension() + "/" + jail.villageId();
                    add(findings, counts, new Finding(Category.DESTROYED_JAIL_HOLD, occ.prisoner(), scope,
                            "Expired unconsumed cell reservation for " + occ.prisoner(), true));
                }
            }

            for (CustodyRecord custody : data.custodyRecords()) {
                if (!custody.isLawful()) {
                    continue;
                }
                ServerPlayer player = custody.isCaptivePlayer()
                        ? server.getPlayerList().getPlayer(custody.getCaptive()) : null;
                if (player != null) {
                    var jail = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
                    if (jail != null && custody.getSentenceId() != null
                            && !custody.getSentenceId().equals(jail.getSentenceId())) {
                        add(findings, counts, new Finding(Category.CONTRADICTORY_CUSTODY, player.getUUID(),
                                CaseMetadata.WILDERNESS_SCOPE,
                                "Player CustodyRecord sentence mismatches JailState sentence", false));
                    }
                }
            }
        }

        return new DiagnosticReport(List.copyOf(findings), Map.copyOf(counts), unloadedSkipped.size());
    }

    public static ApplyOutcome applySafe(@Nullable MinecraftServer server,
                                         Set<Category> selected,
                                         @Nullable String scopeFilter,
                                         String actorKey,
                                         String actorName) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return new ApplyOutcome(false, 0, 0, List.of(), "mcacrime.readonly");
        }
        EnumSet<Category> allowed = EnumSet.noneOf(Category.class);
        if (selected != null) {
            for (Category c : selected) {
                if (c != null && c.safe()) {
                    allowed.add(c);
                }
            }
        }
        DiagnosticReport report = diagnose(server, scopeFilter);
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();

        int fixed = 0;
        int skippedManual = 0;
        List<Finding> applied = new ArrayList<>();
        List<UUID> auditedCases = new ArrayList<>();

        for (Finding finding : report.findings()) {
            if (!finding.autoFixable()) {
                skippedManual++;
                continue;
            }
            if (!allowed.contains(finding.category()) || finding.targetId() == null) {
                continue;
            }
            boolean repaired = switch (finding.category()) {
                case MISSING_METADATA -> {
                    CrimeRecord rec = data.recordById(finding.targetId()).orElse(null);
                    if (rec != null && cases.metadata(rec.id()) == null) {
                        CaseAttributionService.ensureOnCommit(server, rec, null, null, null, null);
                        auditedCases.add(rec.id());
                        yield true;
                    }
                    yield false;
                }
                case ORPHAN_REPORT -> {
                    CrimeReport rep = data.allReports().stream()
                            .filter(r -> finding.targetId().equals(r.reportId())).findFirst().orElse(null);
                    if (rep != null && data.recordById(rep.incidentId()).isEmpty()) {
                        yield data.removeReportsForIncident(rep.incidentId()) > 0;
                    }
                    yield false;
                }
                case STALE_SENTENCE_LINK -> {
                    CrimeRecord rec = data.recordById(finding.targetId()).orElse(null);
                    if (rec != null && !rec.actionable() && rec.sentenceId() != null) {
                        auditedCases.add(rec.id());
                        yield data.replaceRecord(rec.withSentence(null));
                    }
                    yield false;
                }
                case STALE_WARRANT -> {
                    Warrant w = null;
                    for (Warrant candidate : data.allWarrants()) {
                        if (finding.targetId().equals(candidate.id())) {
                            w = candidate;
                            break;
                        }
                    }
                    if (w != null && w.open() && data.actionableFor(w.offender()).isEmpty()) {
                        yield WarrantService.closeAdministratively(server, w.offender(), now);
                    }
                    yield false;
                }
                case DESTROYED_JAIL_HOLD -> jails.release(finding.targetId()).isPresent();
                default -> false;
            };
            if (repaired) {
                fixed++;
                applied.add(finding);
            }
        }

        if (fixed > 0) {
            cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                    "repair_apply", scopeFilter == null ? "global" : scopeFilter,
                    auditedCases, fixed, skippedManual, 0, 0, 0,
                    "categories=" + allowed.stream().map(Category::id).toList());
        }
        return new ApplyOutcome(true, fixed, skippedManual, List.copyOf(applied),
                String.format(Locale.ROOT, "Repaired %d item(s); %d manual finding(s) unchanged.", fixed, skippedManual));
    }

    /** Read-only SavedData-level diagnostics usable in unit tests without a live server. */
    static DiagnosticReport diagnoseData(CrimeWorldData data, @Nullable String scopeFilter, long now) {
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        List<Finding> findings = new ArrayList<>();
        EnumMap<Category, Integer> counts = new EnumMap<>(Category.class);
        for (CrimeRecord record : data.allRecords()) {
            CaseMetadata meta = cases.metadata(record.id());
            String scope = meta != null ? meta.scopeKey() : CaseManagementStore.scopeKeyOf(record.community());
            if (scopeFilter != null && !scopeFilter.equals(scope)) {
                continue;
            }
            if (meta == null) {
                add(findings, counts, new Finding(Category.MISSING_METADATA, record.id(), scope,
                        "Ledger row lacks CaseMetadata", true));
            }
            if (!record.actionable() && record.sentenceId() != null) {
                add(findings, counts, new Finding(Category.STALE_SENTENCE_LINK, record.id(), scope,
                        "Closed case (" + record.resolution() + ") still references sentence " + record.sentenceId(),
                        true));
            }
            if (meta != null && meta.postClosureEvidenceFlag()) {
                add(findings, counts, new Finding(Category.AMBIGUOUS_MANUAL_REVIEW, record.id(), scope,
                        "Case #" + meta.caseNumber() + " received new evidence after closure", false));
            }
        }
        for (CrimeReport report : data.allReports()) {
            if (scopeFilter != null && !scopeFilter.equals(CaseManagementStore.scopeKeyOf(report.jurisdiction()))) {
                continue;
            }
            if (data.recordById(report.incidentId()).isEmpty()) {
                add(findings, counts, new Finding(Category.ORPHAN_REPORT, report.reportId(),
                        CaseManagementStore.scopeKeyOf(report.jurisdiction()),
                        "Report references missing case " + report.incidentId(), true));
            }
        }
        if (scopeFilter == null) {
            for (Warrant warrant : data.allWarrants()) {
                if (warrant.open() && data.actionableFor(warrant.offender()).isEmpty()) {
                    add(findings, counts, new Finding(Category.STALE_WARRANT, warrant.id(),
                            CaseMetadata.WILDERNESS_SCOPE,
                            "Open warrant for " + warrant.offender() + " with no actionable cases", true));
                }
            }
        }
        return new DiagnosticReport(List.copyOf(findings), Map.copyOf(counts), 0);
    }

    /** Selective safe SavedData-level repairs usable in unit tests without a live server. */
    static ApplyOutcome applySafeData(CrimeWorldData data, Set<Category> selected,
                                      @Nullable String scopeFilter, String actorKey, String actorName, long now) {
        if (data == null || !ServerMutationGate.allows(data)) {
            return new ApplyOutcome(false, 0, 0, List.of(), "mcacrime.readonly");
        }
        EnumSet<Category> allowed = EnumSet.noneOf(Category.class);
        if (selected != null) {
            for (Category c : selected) {
                if (c != null && c.safe()) {
                    allowed.add(c);
                }
            }
        }
        DiagnosticReport report = diagnoseData(data, scopeFilter, now);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        int fixed = 0;
        int skippedManual = 0;
        List<Finding> applied = new ArrayList<>();
        List<UUID> audited = new ArrayList<>();
        for (Finding finding : report.findings()) {
            if (!finding.autoFixable()) {
                skippedManual++;
                continue;
            }
            if (!allowed.contains(finding.category()) || finding.targetId() == null) {
                continue;
            }
            boolean repaired = switch (finding.category()) {
                case MISSING_METADATA -> {
                    CrimeRecord rec = data.recordById(finding.targetId()).orElse(null);
                    if (rec != null && cases.metadata(rec.id()) == null) {
                        cases.ensureMetadata(rec, "", rec.context().getOrDefault(CrimeContext.VICTIM_NAME, ""),
                                "", CaseAttributionService.initialAttributionForCommit(rec), now);
                        audited.add(rec.id());
                        yield true;
                    }
                    yield false;
                }
                case ORPHAN_REPORT -> {
                    CrimeReport rep = data.allReports().stream()
                            .filter(r -> finding.targetId().equals(r.reportId())).findFirst().orElse(null);
                    yield rep != null && data.recordById(rep.incidentId()).isEmpty()
                            && data.removeReportsForIncident(rep.incidentId()) > 0;
                }
                case STALE_SENTENCE_LINK -> {
                    CrimeRecord rec = data.recordById(finding.targetId()).orElse(null);
                    if (rec != null && !rec.actionable() && rec.sentenceId() != null) {
                        audited.add(rec.id());
                        yield data.replaceRecord(rec.withSentence(null));
                    }
                    yield false;
                }
                case STALE_WARRANT -> {
                    Warrant w = data.allWarrants().stream()
                            .filter(candidate -> finding.targetId().equals(candidate.id())).findFirst().orElse(null);
                    if (w != null && w.open() && data.actionableFor(w.offender()).isEmpty()) {
                        data.putWarrant(w.closed(now));
                        yield true;
                    }
                    yield false;
                }
                default -> false;
            };
            if (repaired) {
                fixed++;
                applied.add(finding);
            }
        }
        if (fixed > 0) {
            cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                    "repair_apply", scopeFilter == null ? "global" : scopeFilter,
                    audited, fixed, skippedManual, 0, 0, 0,
                    "categories=" + allowed.stream().map(Category::id).toList());
        }
        return new ApplyOutcome(true, fixed, skippedManual, List.copyOf(applied),
                String.format(Locale.ROOT, "Repaired %d item(s); %d manual finding(s) unchanged.", fixed, skippedManual));
    }

    private static void add(List<Finding> list, EnumMap<Category, Integer> counts, Finding finding) {
        list.add(finding);
        counts.merge(finding.category(), 1, Integer::sum);
    }

    private static boolean isEntityLoaded(MinecraftServer server, UUID entityId) {
        for (ServerLevel lvl : server.getAllLevels()) {
            if (lvl.getEntity(entityId) != null) {
                return true;
            }
        }
        return false;
    }
}
