package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.decree.Decree;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PrisonBail;
import dev.otectus.mcacrime.facility.PrisonRecords;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.JailState;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
            int changed,
            List<Finding> appliedFindings,
            String message) {

        static ApplyOutcome refused() {
            return new ApplyOutcome(false, 0, 0, 0, List.of(), "mcacrime.readonly");
        }
    }

    private CaseRepairService() {
    }

    /**
     * The categories a village-scoped pass cannot see, because what they describe belongs to no one village.
     */
    public static Set<Category> globalOnly() {
        return EnumSet.of(Category.STALE_WARRANT, Category.DESTROYED_JAIL_HOLD);
    }

    public static DiagnosticReport diagnose(@Nullable MinecraftServer server, @Nullable String scopeFilter) {
        if (server == null) {
            return new DiagnosticReport(List.of(), Map.of(), 0);
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        return diagnose(CrimeWorldData.get(server), server, scopeFilter, now);
    }

    /** What a pass over the whole ledger would say about one case, without making one. */
    public static List<Finding> diagnoseCase(MinecraftServer server, CrimeRecord record) {
        CrimeWorldData data = CrimeWorldData.get(server);
        List<Finding> findings = new ArrayList<>();
        inspect(data, data.store(CaseManagementStore.class), server, record, null, liveSentences(data, server),
                findings, new EnumMap<>(Category.class), new HashSet<>());
        return findings;
    }

    /**
     * Every sentence something is still being held under, or could be again: a custody, a cell, a holding cell, an
     * open bail, an open decree, or the term an online player carries. Read once per pass.
     */
    private static Set<UUID> liveSentences(CrimeWorldData data, @Nullable MinecraftServer server) {
        Set<UUID> live = new HashSet<>();
        for (CustodyRecord custody : data.custodyRecords()) {
            live.add(custody.getSentenceId());
        }
        for (CellOccupancy cell : data.store(PermanentJailStore.class).occupancy()) {
            live.add(cell.sentenceId());
        }
        for (HoldingCell cell : data.holdingCells()) {
            live.add(cell.sentenceId());
        }
        for (PrisonBail bail : data.store(PrisonRecords.class).bails()) {
            if (!bail.closed()) {
                live.add(bail.sentence());
            }
        }
        for (Decree decree : data.decrees()) {
            if (decree.open()) {
                live.add(decree.sentenceId());
            }
        }
        if (server != null) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                live.add(playerSentence(player));
            }
        }
        live.remove(null);
        return live;
    }

    @Nullable
    private static UUID playerSentence(@Nullable ServerPlayer player) {
        JailState jail = player == null ? null : CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
        return jail == null ? null : jail.getSentenceId();
    }

    /**
     * Why a closed case's link may not be a leftover, or null when it certainly is one.
     *
     * <p>Two things leave room for doubt. Somebody may still be held under that sentence, or the suspect may be a
     * player who is offline, whose term only their own data can confirm, on a case whose history does not show that
     * sentence ending. Either answers itself later, so neither is guessed at now.
     */
    @Nullable
    private static String linkDoubt(@Nullable MinecraftServer server, CrimeRecord record, Set<UUID> live) {
        if (live.contains(record.sentenceId())) {
            return "is still being held under";
        }
        boolean away = server != null && !"npc".equals(record.context().get(CrimeContext.OFFENDER_KIND))
                && server.getPlayerList().getPlayer(record.offender()) == null;
        return away && !record.sentenceInHistory().equals(Optional.of(record.sentenceId()))
                ? "is offline and may still owe" : null;
    }

    private static void inspect(CrimeWorldData data, CaseManagementStore cases, @Nullable MinecraftServer server,
                                CrimeRecord record, @Nullable String scopeFilter, Set<UUID> live,
                                List<Finding> findings, EnumMap<Category, Integer> counts, Set<UUID> unloaded) {
        CaseMetadata meta = cases.metadata(record.id());
        String scope = scopeOf(cases, record);
        if (scopeFilter != null && !scopeFilter.equals(scope)) {
            return;
        }
        if (meta == null) {
            add(findings, counts, new Finding(Category.MISSING_METADATA, record.id(), scope,
                    "Ledger row lacks CaseMetadata", true));
        }
        if (!record.actionable() && record.sentenceId() != null) {
            String doubt = linkDoubt(server, record, live);
            String ref = meta == null ? record.id().toString() : "#" + meta.caseNumber();
            add(findings, counts, doubt == null
                    ? new Finding(Category.STALE_SENTENCE_LINK, record.id(), scope, "Closed case " + ref + " ("
                    + record.resolution() + ") still references sentence " + record.sentenceId(), true)
                    : new Finding(Category.AMBIGUOUS_MANUAL_REVIEW, record.id(), scope, "Closed case " + ref + " ("
                    + record.resolution() + "): the suspect " + doubt + " sentence " + record.sentenceId(), false));
        }
        if (meta != null && meta.postClosureEvidenceFlag()) {
            add(findings, counts, new Finding(Category.AMBIGUOUS_MANUAL_REVIEW, record.id(), scope,
                    "Case #" + meta.caseNumber() + " received new evidence after closure", false));
        }
        if (server == null || !record.actionable()) {
            return;
        }
        UUID offender = record.offender();
        ServerPlayer player = server.getPlayerList().getPlayer(offender);
        CustodyRecord custody = data.getCustody(offender);
        if (record.sentenceId() != null
                && !(custody != null && custody.isLawful() && record.sentenceId().equals(custody.getSentenceId()))
                && !record.sentenceId().equals(playerSentence(player))) {
            add(findings, counts, new Finding(Category.UNBOUND_ACTIVE_CASE, record.id(), scope,
                    "Active case points to sentence " + record.sentenceId() + " with no active hold", false));
        }
        if (player == null && custody != null && !isEntityLoaded(server, offender)) {
            unloaded.add(offender);
        }
    }

    private static String scopeOf(CaseManagementStore cases, CrimeRecord record) {
        CaseMetadata meta = cases.metadata(record.id());
        return meta != null ? meta.scopeKey() : CaseManagementStore.scopeKeyOf(record.community());
    }

    /** One pass over the ledger. {@code server} is null only for saved data nobody is running. */
    private static DiagnosticReport diagnose(CrimeWorldData data, @Nullable MinecraftServer server,
                                             @Nullable String scopeFilter, long now) {
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        List<Finding> findings = new ArrayList<>();
        EnumMap<Category, Integer> counts = new EnumMap<>(Category.class);
        Set<UUID> unloadedSkipped = new HashSet<>();
        Set<UUID> live = liveSentences(data, server);

        for (CrimeRecord record : data.allRecords()) {
            inspect(data, cases, server, record, scopeFilter, live, findings, counts, unloadedSkipped);
        }

        for (CrimeReport report : data.allReports()) {
            String repScope = CaseManagementStore.scopeKeyOf(report.jurisdiction());
            if ((scopeFilter == null || scopeFilter.equals(repScope))
                    && data.recordById(report.incidentId()).isEmpty()) {
                add(findings, counts, new Finding(Category.ORPHAN_REPORT, report.reportId(), repScope,
                        "Report references missing case " + report.incidentId(), true));
            }
        }

        if (scopeFilter == null) {
            for (Warrant warrant : data.allWarrants()) {
                if (warrant.open() && data.actionableFor(warrant.offender()).isEmpty()
                        && !heatWanted(server, warrant.offender())) {
                    add(findings, counts, new Finding(Category.STALE_WARRANT, warrant.id(),
                            CaseMetadata.WILDERNESS_SCOPE,
                            "Open warrant for " + warrant.offender() + " with no actionable cases", true));
                }
            }
        }
        if (scopeFilter == null && server != null) {
            for (CellOccupancy occ : data.store(PermanentJailStore.class).occupancy()) {
                String broken = brokenHold(data, server, occ, now);
                if (broken != null) {
                    PermanentJail jail = data.store(PermanentJailStore.class).jail(occ.jailId());
                    add(findings, counts, new Finding(Category.DESTROYED_JAIL_HOLD, occ.prisoner(),
                            jail == null ? CaseMetadata.WILDERNESS_SCOPE : jail.dimension() + "/" + jail.villageId(),
                            broken, true));
                }
            }

            for (CustodyRecord custody : data.custodyRecords()) {
                if (!custody.isLawful() || !custody.isCaptivePlayer() || custody.getSentenceId() == null) {
                    continue;
                }
                UUID carried = playerSentence(server.getPlayerList().getPlayer(custody.getCaptive()));
                if (carried != null && !custody.getSentenceId().equals(carried)) {
                    add(findings, counts, new Finding(Category.CONTRADICTORY_CUSTODY, custody.getCaptive(),
                            CaseMetadata.WILDERNESS_SCOPE,
                            "Player CustodyRecord sentence mismatches JailState sentence", false));
                }
            }
        }

        return new DiagnosticReport(List.copyOf(findings), Map.copyOf(counts), unloadedSkipped.size());
    }

    private static boolean heatWanted(@Nullable MinecraftServer server, UUID offender) {
        ServerPlayer online = server == null ? null : server.getPlayerList().getPlayer(offender);
        if (online == null) {
            return false;
        }
        int wantedThreshold = 50;
        try {
            wantedThreshold = McaCrimeConfig.COMMON.wantedHeatThreshold.get();
        } catch (IllegalStateException ignored) {
        }
        return CrimeState.getHeat(online) >= wantedThreshold;
    }

    /** What is wrong with a cell's booking, or null when nothing is. */
    @Nullable
    private static String brokenHold(CrimeWorldData data, MinecraftServer server, CellOccupancy occ, long now) {
        PermanentJail jail = data.store(PermanentJailStore.class).jail(occ.jailId());
        if (jail == null || jail.state() == PermanentJail.State.RETIRED
                || server.getLevel(ResourceKey.create(Registries.DIMENSION, jail.dimension())) == null) {
            return "Occupancy references missing or retired jail " + occ.jailId();
        }
        return now > occ.expiresAt() && !occ.occupied()
                ? "Expired unconsumed cell reservation for " + occ.prisoner() : null;
    }

    public static ApplyOutcome applySafe(@Nullable MinecraftServer server,
                                         Set<Category> selected,
                                         @Nullable String scopeFilter,
                                         String actorKey,
                                         String actorName) {
        return applySafe(server, diagnose(server, scopeFilter), selected, scopeFilter, actorKey, actorName);
    }

    /**
     * Repairs what {@code report} found, which must come from {@link #diagnose} with the same scope.
     *
     * <p>Taking the report means a confirmed repair reads the ledger once. Every row is looked at again as it is
     * reached, so one that changed after it was found is counted and left alone.
     */
    public static ApplyOutcome applySafe(@Nullable MinecraftServer server, DiagnosticReport report,
                                         Set<Category> selected, @Nullable String scopeFilter,
                                         String actorKey, String actorName) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return ApplyOutcome.refused();
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        return apply(CrimeWorldData.get(server), server, report, selected, scopeFilter, actorKey, actorName, now);
    }

    private static ApplyOutcome apply(CrimeWorldData data, @Nullable MinecraftServer server, DiagnosticReport report,
                                      @Nullable Set<Category> selected, @Nullable String scopeFilter,
                                      String actorKey, String actorName, long now) {
        EnumSet<Category> allowed = EnumSet.noneOf(Category.class);
        if (selected != null) {
            for (Category c : selected) {
                if (c != null && c.safe()) {
                    allowed.add(c);
                }
            }
        }
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        Set<UUID> live = liveSentences(data, server);
        Map<UUID, Warrant> warrants = new HashMap<>();
        Map<UUID, CrimeReport> reports = new HashMap<>();
        if (allowed.contains(Category.STALE_WARRANT)) {
            data.allWarrants().forEach(warrant -> warrants.put(warrant.id(), warrant));
        }
        if (allowed.contains(Category.ORPHAN_REPORT)) {
            data.allReports().forEach(row -> reports.put(row.reportId(), row));
        }
        Set<UUID> missingCases = new HashSet<>();

        int skippedManual = 0;
        int changed = 0;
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
            CrimeRecord rec = data.recordById(finding.targetId()).orElse(null);
            boolean repaired = switch (finding.category()) {
                case MISSING_METADATA -> {
                    if (rec == null || cases.metadata(rec.id()) != null) {
                        yield false;
                    }
                    if (server != null) {
                        CaseAttributionService.ensureOnCommit(server, rec, null, null, null, null);
                    } else {
                        cases.ensureMetadata(rec, "", rec.context().getOrDefault(CrimeContext.VICTIM_NAME, ""),
                                "", CaseAttributionService.initialAttributionForCommit(rec), now);
                    }
                    auditedCases.add(rec.id());
                    yield true;
                }
                case ORPHAN_REPORT -> {
                    CrimeReport row = reports.get(finding.targetId());
                    yield row != null && data.recordById(row.incidentId()).isEmpty()
                            && (missingCases.add(row.incidentId()) || true);
                }
                case STALE_SENTENCE_LINK -> {
                    if (rec == null || rec.actionable() || rec.sentenceId() == null
                            || !finding.scopeKey().equals(scopeOf(cases, rec))
                            || linkDoubt(server, rec, live) != null
                            || !data.replaceRecord(rec.withSentenceFiled())) {
                        yield false;
                    }
                    auditedCases.add(rec.id());
                    yield true;
                }
                case STALE_WARRANT -> {
                    Warrant w = warrants.get(finding.targetId());
                    if (w == null || !w.open() || !data.actionableFor(w.offender()).isEmpty()) {
                        yield false;
                    }
                    if (server != null) {
                        yield WarrantService.closeAdministratively(server, w.offender(), now);
                    }
                    data.putWarrant(w.closed(now));
                    yield true;
                }
                case DESTROYED_JAIL_HOLD -> {
                    CellOccupancy held = server == null ? null : jails.occupancy().stream()
                            .filter(occ -> occ.prisoner().equals(finding.targetId())).findFirst().orElse(null);
                    yield held != null && brokenHold(data, server, held, now) != null
                            && jails.release(finding.targetId()).isPresent();
                }
                default -> false;
            };
            if (repaired) {
                applied.add(finding);
            } else {
                changed++;
            }
        }
        // All at once: taking reports out one case at a time rebuilt the report index for every one of them.
        data.removeReportsForIncidents(missingCases);

        int fixed = applied.size();
        if (fixed > 0) {
            cases.recordAudit(now, Instant.now().getEpochSecond(), actorKey, actorName,
                    "repair_apply", scopeFilter == null ? "global" : scopeFilter,
                    auditedCases, fixed, skippedManual, 0, 0, 0,
                    "categories=" + allowed.stream().map(Category::id).toList());
        }
        return new ApplyOutcome(true, fixed, skippedManual, changed, List.copyOf(applied),
                String.format(Locale.ROOT, "Repaired %d item(s); %d manual finding(s) unchanged%s.", fixed, skippedManual,
                        changed == 0 ? "" : "; " + changed + " changed since they were found and were left alone"));
    }

    /** Read-only SavedData-level diagnostics usable in unit tests without a live server. */
    static DiagnosticReport diagnoseData(CrimeWorldData data, @Nullable String scopeFilter, long now) {
        return diagnose(data, null, scopeFilter, now);
    }

    /** Selective safe SavedData-level repairs usable in unit tests without a live server. */
    static ApplyOutcome applySafeData(CrimeWorldData data, Set<Category> selected,
                                      @Nullable String scopeFilter, String actorKey, String actorName, long now) {
        return applySafeData(data, diagnoseData(data, scopeFilter, now), selected, scopeFilter, actorKey, actorName,
                now);
    }

    static ApplyOutcome applySafeData(CrimeWorldData data, DiagnosticReport report, Set<Category> selected,
                                      @Nullable String scopeFilter, String actorKey, String actorName, long now) {
        return ServerMutationGate.allows(data)
                ? apply(data, null, report, selected, scopeFilter, actorKey, actorName, now) : ApplyOutcome.refused();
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
