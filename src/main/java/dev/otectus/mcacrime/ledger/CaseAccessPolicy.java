package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.api.model.CrimePublicView;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import dev.otectus.mcacrime.config.PublicNameAnonymization;
import dev.otectus.mcacrime.config.PublicRegistryAccess;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.enforcement.Jurisdictions;
import dev.otectus.mcacrime.evidence.EvidenceAttachment;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.guard.GuardCommission;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.guard.PatrolPointFinder;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.news.CrimeNewsData;
import dev.otectus.mcacrime.report.PlayerReportData;
import dev.otectus.mcacrime.report.PlayerReportReceipt;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.util.PlayerIdentity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Server-enforced role, field-redaction, pagination, and anti-leak projection for crime cases (0.9.7).
 *
 * <p>Never exposes raw {@link CrimeRecord} or unattributed {@code offender} UUIDs on player payloads.
 */
public final class CaseAccessPolicy {

    public static final int PAGE_SIZE = 10;
    public static final int MAX_JAILS = 16;
    public static final int MAX_EVIDENCE_LINES = 16;
    public static final int MAX_TIMELINE_KEYS = 8;

    public enum ViewerRole {
        ADMIN,
        LOCAL_OFFICER,
        REPORTER,
        VICTIM,
        SUSPECT,
        RESIDENT,
        OUTSIDER
    }

    public enum Tab {
        VILLAGE_DOCKET,
        MY_REPORTS,
        MY_RECORD,
        JAILS_AND_HISTORY
    }

    public enum Filter {
        ALL_ACTIVE,
        WANTED,
        IN_CUSTODY,
        MY_INVOLVEMENT,
        RESOLVED
    }

    public record SummaryRow(
            UUID caseId,
            int caseNumber,
            String scopeKey,
            String jurisdictionLabel,
            ResourceLocation crimeType,
            Resolution resolution,
            String attributionKey,
            String suspectDisplay,
            String custodyStatusKey,
            String facilityName,
            long committedAt,
            boolean personallyInvolved,
            boolean hasWarrant) {

        public SummaryRow {
            scopeKey = clip(scopeKey, 128);
            jurisdictionLabel = clip(jurisdictionLabel, 128);
            attributionKey = clip(attributionKey, 32);
            suspectDisplay = clip(suspectDisplay, 64);
            custodyStatusKey = clip(custodyStatusKey, 32);
            facilityName = clip(facilityName, 64);
        }
    }

    public record DetailView(
            UUID caseId,
            int caseNumber,
            String jurisdictionLabel,
            ResourceLocation crimeType,
            Resolution resolution,
            String attributionKey,
            String suspectDisplay,
            String victimDisplay,
            String landmarkHint,
            String custodyStatusKey,
            String facilityName,
            long committedAt,
            long identifiedAt,
            long fineAmount,
            String fineText,
            long remainingJailTicks,
            String pauseKey,
            boolean hasWarrant,
            boolean investigationClosed,
            boolean archived,
            String ownStatement,
            List<String> ownEvidenceLines,
            List<String> timelineKeys) {

        public DetailView {
            jurisdictionLabel = clip(jurisdictionLabel, 128);
            attributionKey = clip(attributionKey, 32);
            suspectDisplay = clip(suspectDisplay, 64);
            victimDisplay = clip(victimDisplay, 64);
            landmarkHint = clip(landmarkHint, 64);
            custodyStatusKey = clip(custodyStatusKey, 32);
            facilityName = clip(facilityName, 64);
            fineText = clip(fineText, 64);
            pauseKey = clip(pauseKey, MAX_PAUSE_KEY);
            ownStatement = clip(ownStatement, 256);
            ownEvidenceLines = ownEvidenceLines == null ? List.of()
                    : ownEvidenceLines.stream().limit(MAX_EVIDENCE_LINES).map(s -> clip(s, 160)).toList();
            timelineKeys = timelineKeys == null ? List.of()
                    : timelineKeys.stream().limit(MAX_TIMELINE_KEYS).map(s -> clip(s, 64)).toList();
        }
    }

    public record PublicJailView(
            UUID jailId,
            String name,
            String jurisdictionLabel,
            int entranceX,
            int entranceY,
            int entranceZ,
            String directionKey,
            int distanceBlocks,
            int occupiedCells,
            int totalCells) {

        public PublicJailView {
            name = clip(name, 64);
            jurisdictionLabel = clip(jurisdictionLabel, 128);
            directionKey = clip(directionKey, 16);
        }
    }

    public record RegistryPage(
            Tab tab,
            Filter filter,
            String scopeKey,
            String jurisdictionLabel,
            int page,
            int totalPages,
            int totalVisible,
            long worldCaseRevision,
            boolean newsEnabled,
            int newsCategoryMask,
            List<SummaryRow> rows,
            List<PublicJailView> jails) {
    }

    public record DetailResult(
            UUID caseId,
            boolean available,
            @Nullable DetailView detail,
            long worldCaseRevision) {
    }

    private CaseAccessPolicy() {
    }

    /** Computes viewer roles for a specific case, strictly stripping LOCAL_OFFICER on self-offenses. */
    public static EnumSet<ViewerRole> rolesFor(@Nullable MinecraftServer server,
                                               @Nullable ServerPlayer viewer,
                                               @Nullable CrimeRecord record) {
        EnumSet<ViewerRole> roles = EnumSet.noneOf(ViewerRole.class);
        if (server == null || viewer == null || record == null) {
            roles.add(ViewerRole.OUTSIDER);
            return roles;
        }
        UUID viewerId = viewer.getUUID();
        if (viewer.hasPermissions(2)) {
            roles.add(ViewerRole.ADMIN);
        }
        boolean isOffender = viewerId.equals(record.offender());
        if (isOffender) {
            roles.add(ViewerRole.SUSPECT);
        }
        GuardCommission commission = GuardService.onDuty(viewer);
        var community = record.communityKey().orElse(null);
        if (!isOffender && commission != null && community != null
                && community.villageId() == commission.villageId()
                && community.dimension().equals(commission.dimension())) {
            roles.add(ViewerRole.LOCAL_OFFICER);
        }
        if (viewerId.equals(record.victim())) {
            roles.add(ViewerRole.VICTIM);
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        for (CrimeReport report : data.reportsForIncident(record.id())) {
            if (viewerId.equals(report.reporterId())) {
                roles.add(ViewerRole.REPORTER);
                break;
            }
        }
        if (!roles.contains(ViewerRole.REPORTER)) {
            for (PlayerReportReceipt receipt : PlayerReportData.get(server).reportsBy(viewerId)) {
                if (record.id().equals(receipt.caseId())) {
                    roles.add(ViewerRole.REPORTER);
                    break;
                }
            }
        }
        String scope = CaseManagementStore.scopeKeyOf(record.community());
        if (isConnectedOrStandingIn(server, viewer, data, scope)) {
            roles.add(ViewerRole.RESIDENT);
        } else {
            roles.add(ViewerRole.OUTSIDER);
        }
        return roles;
    }

    /** Determines whether a viewer may view a case at all (prevents direct-UUID probing). */
    public static boolean canViewCase(@Nullable MinecraftServer server,
                                      @Nullable ServerPlayer viewer,
                                      @Nullable CrimeRecord record,
                                      @Nullable CaseMetadata meta,
                                      Tab tabContext) {
        if (server == null || viewer == null || record == null) {
            return false;
        }
        EnumSet<ViewerRole> roles = rolesFor(server, viewer, record);
        if (roles.contains(ViewerRole.ADMIN)) {
            return true;
        }
        if (roles.contains(ViewerRole.REPORTER) || roles.contains(ViewerRole.VICTIM)) {
            return true;
        }
        if (tabContext == Tab.MY_RECORD && roles.contains(ViewerRole.SUSPECT)) {
            return true;
        }
        if (roles.contains(ViewerRole.LOCAL_OFFICER)) {
            return true;
        }
        if (meta != null && meta.archived() && tabContext != Tab.JAILS_AND_HISTORY) {
            return false;
        }
        PublicRegistryAccess policy = registryAccessPolicy();
        if (policy == PublicRegistryAccess.OFFICERS_ONLY) {
            return false;
        }
        if (policy == PublicRegistryAccess.RESIDENTS && !roles.contains(ViewerRole.RESIDENT)) {
            return false;
        }
        return isPubliclyKnown(server, CrimeWorldData.get(server), record, meta);
    }

    public static RegistryPage queryPage(ServerPlayer viewer,
                                         Tab tab,
                                         Filter filter,
                                         @Nullable String requestedScope,
                                         @Nullable String searchQuery,
                                         int requestedPage) {
        MinecraftServer server = viewer.getServer();
        if (server == null) {
            return new RegistryPage(tab, filter, "", "", 0, 1, 0, 0L, true, CrimeNewsData.CAT_ALL, List.of(), List.of());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        long revision = cases.worldCaseRevision();
        String scopeKey = resolveScope(server, viewer, requestedScope);
        String scopeLabel = labelForScope(server, scopeKey);

        CrimeNewsData news = data.news();
        var sub = news.subscriptions.get(viewer.getUUID());
        boolean newsEnabled = sub == null || sub.enabled;
        int newsMask = sub == null ? CrimeNewsData.CAT_ALL : sub.categories;

        String cleanQuery = searchQuery == null ? "" : clip(searchQuery.trim(), 48).toLowerCase(Locale.ROOT);
        List<CrimeRecord> sourceRecords = collectCandidates(server, data, cases, viewer, tab, scopeKey);

        List<SummaryRow> filtered = new ArrayList<>();
        for (CrimeRecord record : sourceRecords) {
            CaseMetadata meta = cases.metadata(record.id());
            if (!canViewCase(server, viewer, record, meta, tab)) {
                continue;
            }
            EnumSet<ViewerRole> roles = rolesFor(server, viewer, record);
            SummaryRow row = projectSummary(server, data, viewer, roles, record, meta);
            if (!matchesTabAndFilter(tab, filter, roles, record, row)) {
                continue;
            }
            if (!cleanQuery.isEmpty() && !matchesProjectedSearch(cleanQuery, row)) {
                continue;
            }
            filtered.add(row);
        }

        filtered.sort(Comparator.comparingLong(SummaryRow::committedAt).reversed()
                .thenComparingInt(SummaryRow::caseNumber).reversed());

        int totalVisible = filtered.size();
        int totalPages = Math.max(1, (totalVisible + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));
        int from = page * PAGE_SIZE;
        int to = Math.min(totalVisible, from + PAGE_SIZE);
        List<SummaryRow> pageRows = from < to ? List.copyOf(filtered.subList(from, to)) : List.of();

        List<PublicJailView> jails = tab == Tab.JAILS_AND_HISTORY
                ? queryPublicJails(server, data, viewer, scopeKey)
                : List.of();

        return new RegistryPage(tab, filter, scopeKey, scopeLabel, page, totalPages, totalVisible,
                revision, newsEnabled, newsMask, pageRows, jails);
    }

    public static DetailResult queryDetail(ServerPlayer viewer, @Nullable UUID caseId) {
        MinecraftServer server = viewer == null ? null : viewer.getServer();
        if (server == null || caseId == null) {
            return new DetailResult(caseId == null ? new UUID(0L, 0L) : caseId, false, null, 0L);
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        long rev = cases.worldCaseRevision();
        CrimeRecord record = data.recordById(caseId).orElse(null);
        CaseMetadata meta = cases.metadata(caseId);
        // Check across MY_RECORD as well so offender inspecting their own record succeeds, while unauthorized probes fail uniformly.
        boolean allowed = record != null && (canViewCase(server, viewer, record, meta, Tab.VILLAGE_DOCKET)
                || canViewCase(server, viewer, record, meta, Tab.JAILS_AND_HISTORY)
                || canViewCase(server, viewer, record, meta, Tab.MY_RECORD));
        if (!allowed) {
            return new DetailResult(caseId, false, null, rev);
        }
        EnumSet<ViewerRole> roles = rolesFor(server, viewer, record);
        DetailView detail = projectDetail(server, data, viewer, roles, record, meta);
        return new DetailResult(caseId, true, detail, rev);
    }

    public static SummaryRow projectSummary(@Nullable MinecraftServer server,
                                            CrimeWorldData data,
                                            @Nullable ServerPlayer viewer,
                                            EnumSet<ViewerRole> roles,
                                            CrimeRecord record,
                                            @Nullable CaseMetadata meta) {
        String scopeKey = meta != null ? meta.scopeKey() : CaseManagementStore.scopeKeyOf(record.community());
        int caseNum = meta != null ? meta.caseNumber() : 0;
        String label = server == null
                ? record.communityKey().map(CrimeCommunityKey::asString).orElse("wilderness")
                : Jurisdictions.label(server, record.communityKey().orElse(null)).getString();

        boolean discloseSuspect = canSeeSuspectName(roles, meta);
        String attributionKey = resolveAttributionKey(roles, meta, discloseSuspect);
        String suspectDisplay = discloseSuspect
                ? applyAnonymization(server, record.offender(), resolveOffenderName(server, record, meta), roles)
                : "";

        CustodyProjection custody = projectCustody(server, data, record, roles, meta);
        boolean involved = roles.contains(ViewerRole.REPORTER) || roles.contains(ViewerRole.VICTIM)
                || roles.contains(ViewerRole.SUSPECT);
        boolean warranted = hasVisibleWarrant(server, data, record, roles, meta);
        return new SummaryRow(record.id(), caseNum, scopeKey, label, record.type(), record.resolution(),
                attributionKey, suspectDisplay, custody.statusKey(), custody.facilityName(),
                record.timeCommitted(), involved, warranted);
    }

    public static DetailView projectDetail(@Nullable MinecraftServer server,
                                           CrimeWorldData data,
                                           @Nullable ServerPlayer viewer,
                                           EnumSet<ViewerRole> roles,
                                           CrimeRecord record,
                                           @Nullable CaseMetadata meta) {
        int caseNum = meta != null ? meta.caseNumber() : 0;
        String label = server == null
                ? record.communityKey().map(CrimeCommunityKey::asString).orElse("wilderness")
                : Jurisdictions.label(server, record.communityKey().orElse(null)).getString();
        boolean discloseSuspect = canSeeSuspectName(roles, meta);
        String attributionKey = resolveAttributionKey(roles, meta, discloseSuspect);
        String suspectDisplay = discloseSuspect
                ? applyAnonymization(server, record.offender(), resolveOffenderName(server, record, meta), roles)
                : "";

        String victimDisplay = resolveVictimDisplay(server, record, meta, roles);
        String landmarkHint = meta != null && !meta.landmarkHint().isEmpty() ? meta.landmarkHint()
                : (roles.contains(ViewerRole.ADMIN) || roles.contains(ViewerRole.LOCAL_OFFICER)
                        ? formatExactPos(record) : "");
        CustodyProjection custody = projectCustody(server, data, record, roles, meta);
        long fineAmt = record.fineAmount();
        String fineText = fineAmt > 0L ? formatCurrencySafe(fineAmt) : "";
        boolean warranted = hasVisibleWarrant(server, data, record, roles, meta);
        boolean invClosed = meta != null && meta.investigationClosed();
        boolean archived = meta != null && meta.archived();
        long identifiedAt = discloseSuspect && meta != null ? meta.identifiedAtTick() : 0L;

        String ownStatement = buildOwnStatement(server, data, viewer, roles, record);
        List<String> ownEvidence = buildOwnEvidenceLines(server, data, viewer, roles, record);
        List<String> timeline = buildTimelineKeys(record, meta, roles, custody);

        return new DetailView(record.id(), caseNum, label, record.type(), record.resolution(),
                attributionKey, suspectDisplay, victimDisplay, landmarkHint,
                custody.statusKey(), custody.facilityName(), record.timeCommitted(), identifiedAt,
                fineAmt, fineText, custody.remainingTicks(), custody.pauseKey(), warranted, invClosed, archived,
                ownStatement, ownEvidence, timeline);
    }

    private static List<CrimeRecord> collectCandidates(MinecraftServer server, CrimeWorldData data,
                                                       CaseManagementStore cases, ServerPlayer viewer,
                                                       Tab tab, String scopeKey) {
        if (tab == Tab.MY_RECORD) {
            return data.recordsForOffender(viewer.getUUID());
        }
        if (tab == Tab.MY_REPORTS) {
            UUID viewerId = viewer.getUUID();
            Set<UUID> reportIds = new java.util.LinkedHashSet<>();
            for (CrimeReport report : data.allReports()) {
                if (viewerId.equals(report.reporterId())) {
                    reportIds.add(report.incidentId());
                }
            }
            for (PlayerReportReceipt receipt : PlayerReportData.get(server).reportsBy(viewerId)) {
                reportIds.add(receipt.caseId());
            }
            List<CrimeRecord> list = new ArrayList<>();
            for (CrimeRecord record : data.allRecords()) {
                if (reportIds.contains(record.id()) || viewerId.equals(record.victim())) {
                    list.add(record);
                }
            }
            return list;
        }
        if (tab == Tab.VILLAGE_DOCKET && !scopeKey.isBlank()) {
            List<CrimeRecord> scoped = data.activeRecordsInScope(scopeKey);
            if (!scoped.isEmpty() || !viewer.hasPermissions(2)) {
                return scoped;
            }
        }
        if (scopeKey.isBlank()) {
            return data.allRecords();
        }
        List<CrimeRecord> inScope = new ArrayList<>();
        for (CrimeRecord record : data.allRecords()) {
            CaseMetadata meta = cases.metadata(record.id());
            String recScope = meta != null ? meta.scopeKey() : CaseManagementStore.scopeKeyOf(record.community());
            if (scopeKey.equals(recScope)) {
                inScope.add(record);
            }
        }
        return inScope;
    }

    private static boolean matchesTabAndFilter(Tab tab, Filter filter, EnumSet<ViewerRole> roles,
                                               CrimeRecord record, SummaryRow row) {
        if (tab == Tab.JAILS_AND_HISTORY && filter == Filter.RESOLVED) {
            return !record.actionable();
        }
        if (tab == Tab.VILLAGE_DOCKET && !record.actionable()) {
            return false;
        }
        return switch (filter) {
            case ALL_ACTIVE -> tab == Tab.MY_RECORD || tab == Tab.MY_REPORTS || record.actionable();
            case WANTED -> record.actionable() && row.hasWarrant();
            case IN_CUSTODY -> record.actionable() && ("apprehended".equals(row.custodyStatusKey())
                    || "imprisoned".equals(row.custodyStatusKey()));
            case MY_INVOLVEMENT -> row.personallyInvolved();
            case RESOLVED -> !record.actionable();
        };
    }

    static boolean matchesProjectedSearch(String cleanQuery, SummaryRow row) {
        if (row.caseNumber() > 0 && ("#" + row.caseNumber()).contains(cleanQuery)) {
            return true;
        }
        if (row.caseId().toString().toLowerCase(Locale.ROOT).startsWith(cleanQuery)) {
            return true;
        }
        if (row.jurisdictionLabel().toLowerCase(Locale.ROOT).contains(cleanQuery)) {
            return true;
        }
        if (!row.suspectDisplay().isEmpty() && row.suspectDisplay().toLowerCase(Locale.ROOT).contains(cleanQuery)) {
            return true;
        }
        if (!row.facilityName().isEmpty() && row.facilityName().toLowerCase(Locale.ROOT).contains(cleanQuery)) {
            return true;
        }
        if (row.crimeType().getPath().toLowerCase(Locale.ROOT).contains(cleanQuery)) {
            return true;
        }
        return row.resolution().name().toLowerCase(Locale.ROOT).contains(cleanQuery);
    }

    private static List<PublicJailView> queryPublicJails(MinecraftServer server, CrimeWorldData data,
                                                         ServerPlayer viewer, String scopeKey) {
        if (!showJailLocation() && !viewer.hasPermissions(2) && GuardService.onDuty(viewer) == null) {
            return List.of();
        }
        CrimeCommunityKey targetKey = CrimeCommunityKey.tryParse(scopeKey).orElse(null);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        long now = server.overworld().getGameTime();
        List<PublicJailView> views = new ArrayList<>();
        for (PermanentJail jail : dev.otectus.mcacrime.facility.PrisonDirectory.permanent(store,
                targetKey == null ? null : targetKey.dimension(), PermanentJailStore.View.CURRENT,
                j -> j.active() && (targetKey == null || targetKey.villageId() == j.villageId()))) {
            int occupied = 0;
            for (PermanentJail.Slot slot : jail.slots()) {
                CellOccupancy occ = store.at(jail.id(), slot.index(), now);
                if (occ != null && occ.occupied()) {
                    occupied++;
                }
            }
            BlockPos entrance = jail.entrance();
            int dist = viewer.level().dimension().location().equals(jail.dimension())
                    ? (int) Math.round(Math.sqrt(viewer.blockPosition().distSqr(entrance))) : -1;
            String dir = viewer.level().dimension().location().equals(jail.dimension())
                    ? PatrolPointFinder.cardinalDirection(viewer.blockPosition(), entrance) : "--";
            String label = Jurisdictions.label(server, new CrimeCommunityKey(jail.dimension(), jail.villageId())).getString();
            String name = jail.name() == null || jail.name().isBlank() ? label : jail.name();
            views.add(new PublicJailView(jail.id(), name, label,
                    entrance.getX(), entrance.getY(), entrance.getZ(),
                    dir, dist, occupied, jail.slots().size()));
            if (views.size() >= MAX_JAILS) {
                break;
            }
        }
        return List.copyOf(views);
    }

    private static boolean isPubliclyKnown(MinecraftServer server, CrimeWorldData data,
                                           CrimeRecord record, @Nullable CaseMetadata meta) {
        if (!data.reportsForIncident(record.id()).isEmpty()) {
            return true;
        }
        if (meta != null && meta.publiclyIdentified()) {
            return true;
        }
        if (record.witnessed() && !"true".equalsIgnoreCase(record.context().get(CrimeContext.MASKED))) {
            return true;
        }
        CrimeCommunityKey key = record.communityKey().orElse(null);
        return key != null && CrimePublicView.isPublic(record.view(), key,
                CrimeWorldSettings.resolve(server).observations(), id -> id.equals(record.id()));
    }

    static boolean canSeeSuspectName(EnumSet<ViewerRole> roles, @Nullable CaseMetadata meta) {
        if (roles.contains(ViewerRole.ADMIN) || roles.contains(ViewerRole.SUSPECT)) {
            return true;
        }
        if (roles.contains(ViewerRole.LOCAL_OFFICER)) {
            return meta != null && meta.internalLeadKnown();
        }
        return meta != null && meta.publiclyIdentified();
    }

    private static String resolveAttributionKey(EnumSet<ViewerRole> roles, @Nullable CaseMetadata meta,
                                                boolean disclosed) {
        if (!disclosed || meta == null) {
            return roles.contains(ViewerRole.ADMIN) ? "unidentified_admin" : "unidentified";
        }
        if (roles.contains(ViewerRole.LOCAL_OFFICER) && meta.attribution() == CaseMetadata.Attribution.IDENTIFIED_INTERNAL) {
            return "identified_internal";
        }
        if (roles.contains(ViewerRole.ADMIN) && !meta.publiclyIdentified()) {
            return "unidentified_admin";
        }
        return meta.publiclyIdentified() ? "publicly_identified" : meta.attribution().id();
    }

    private static String resolveOffenderName(MinecraftServer server, CrimeRecord record, @Nullable CaseMetadata meta) {
        if (meta != null && !meta.offenderNameSnapshot().isBlank()) {
            return meta.offenderNameSnapshot();
        }
        String resolved = CaseAttributionService.resolveDisplayName(server, null, record.offender());
        return resolved.isBlank() ? record.offender().toString().substring(0, 8) : resolved;
    }

    static String applyAnonymization(@Nullable MinecraftServer server, UUID subjectId, String name,
                                     EnumSet<ViewerRole> roles) {
        boolean isPlayer = server != null && PlayerIdentity.isKnownPlayer(server, subjectId);
        return applyAnonymization(isPlayer, name, roles, publicNameAnonymization());
    }

    static String applyAnonymization(boolean isPlayerSubject, String name,
                                     EnumSet<ViewerRole> roles, PublicNameAnonymization anon) {
        if (roles.contains(ViewerRole.ADMIN) || roles.contains(ViewerRole.LOCAL_OFFICER)
                || roles.contains(ViewerRole.SUSPECT)) {
            return name;
        }
        if (anon == PublicNameAnonymization.ALL) {
            return "";
        }
        if (anon == PublicNameAnonymization.PLAYERS && isPlayerSubject) {
            return "";
        }
        return name;
    }

    private static String resolveVictimDisplay(MinecraftServer server, CrimeRecord record,
                                               @Nullable CaseMetadata meta, EnumSet<ViewerRole> roles) {
        if (record.victim() == null && (meta == null || meta.victimNameSnapshot().isBlank())) {
            return "";
        }
        boolean privileged = roles.contains(ViewerRole.ADMIN)
                || roles.contains(ViewerRole.LOCAL_OFFICER)
                || roles.contains(ViewerRole.VICTIM);
        if (!privileged && !victimDisclosureEnabled()) {
            return "";
        }
        String name = meta != null && !meta.victimNameSnapshot().isBlank()
                ? meta.victimNameSnapshot()
                : (record.victim() == null ? "" : CaseAttributionService.resolveDisplayName(server, null, record.victim()));
        if (name.isBlank()) {
            return "";
        }
        return record.victim() == null ? name : applyAnonymization(server, record.victim(), name, roles);
    }

    /** The longest pause key a detail view carries. */
    public static final int MAX_PAUSE_KEY = 16;

    /** @param pauseKey why the sentence clock is standing still, or empty while it runs (1.0.4) */
    private record CustodyProjection(String statusKey, String facilityName, long remainingTicks, String pauseKey) {
        CustodyProjection(String statusKey, String facilityName, long remainingTicks) {
            this(statusKey, facilityName, remainingTicks, "");
        }
    }

    /**
     * Why a jailed suspect's clock is not running. A villager's stops only for custody care; a player's stops while
     * they are away, because a player serves online time, and while their cell is missing or damaged.
     */
    private static String pauseKey(@Nullable MinecraftServer server, CustodyRecord custody, @Nullable ServerPlayer online) {
        if (!custody.isCaptivePlayer()) {
            return custody.isInRecovery()
                    ? dev.otectus.mcacrime.facility.CustodyCarePolicy.pauseKey(custody.getRecoveryReason()) : "";
        }
        if (server == null) {
            return "";
        }
        return online == null ? "offline" : JailService.sentenceStalled(online) ? "cell" : "";
    }

    private static CustodyProjection projectCustody(MinecraftServer server, CrimeWorldData data, CrimeRecord record,
                                                    EnumSet<ViewerRole> roles, @Nullable CaseMetadata meta) {
        if (!record.actionable()) {
            return new CustodyProjection("settled", "", 0L);
        }
        boolean canSeeCustody = roles.contains(ViewerRole.ADMIN)
                || roles.contains(ViewerRole.LOCAL_OFFICER)
                || roles.contains(ViewerRole.REPORTER)
                || roles.contains(ViewerRole.VICTIM)
                || roles.contains(ViewerRole.SUSPECT)
                || (meta != null && meta.publiclyIdentified());
        if (!canSeeCustody) {
            return new CustodyProjection(record.resolution() == Resolution.ESCAPED ? "escaped" : "at_large", "", 0L);
        }
        CustodyRecord custody = data.getCustody(record.offender());
        boolean sameSentence = custody != null && custody.isLawful() && record.sentenceId() != null
                && record.sentenceId().equals(custody.getSentenceId());
        if (sameSentence) {
            if (custody.getOwner().type() == CustodyOwnerType.JAIL) {
                String facility = showJailLocation() && server != null
                        ? PermanentJails.jailContainingSlot(server, custody.getHoldDim(), custody.getHoldPos())
                                .filter(PermanentJail::active).map(PermanentJail::name).orElse("")
                        : "";
                long ticks = custody.getRemainingJailTicks();
                ServerPlayer online = server == null ? null : server.getPlayerList().getPlayer(record.offender());
                if (online != null) {
                    // A player's term runs on their own data. The custody row can hold an older copy of it.
                    ticks = JailService.remainingTicks(online);
                }
                return new CustodyProjection("imprisoned", facility, ticks, pauseKey(server, custody, online));
            }
            return new CustodyProjection("apprehended", "", 0L);
        }
        ServerPlayer sp = server == null ? null : server.getPlayerList().getPlayer(record.offender());
        if (sp != null && JailService.isJailed(sp) && record.sentenceId() != null) {
            return new CustodyProjection("imprisoned", "", JailService.remainingTicks(sp));
        }
        return new CustodyProjection(record.resolution() == Resolution.ESCAPED ? "escaped" : "at_large", "", 0L);
    }

    private static boolean hasVisibleWarrant(MinecraftServer server, CrimeWorldData data, CrimeRecord record,
                                             EnumSet<ViewerRole> roles, @Nullable CaseMetadata meta) {
        if (!record.actionable()) {
            return false;
        }
        if (!roles.contains(ViewerRole.ADMIN) && !roles.contains(ViewerRole.LOCAL_OFFICER)
                && !roles.contains(ViewerRole.SUSPECT) && (meta == null || !meta.publiclyIdentified())) {
            return false;
        }
        Warrant w = data.warrant(record.offender());
        return w != null && w.open() && w.recordIds().contains(record.id());
    }

    private static String buildOwnStatement(@Nullable MinecraftServer server, CrimeWorldData data,
                                            @Nullable ServerPlayer viewer,
                                            EnumSet<ViewerRole> roles, CrimeRecord record) {
        if (viewer == null || (!roles.contains(ViewerRole.REPORTER) && !roles.contains(ViewerRole.ADMIN)
                && !roles.contains(ViewerRole.LOCAL_OFFICER))) {
            return "";
        }
        UUID viewerId = viewer.getUUID();
        if (roles.contains(ViewerRole.ADMIN) || roles.contains(ViewerRole.LOCAL_OFFICER)) {
            int count = data.reportsForIncident(record.id()).size();
            return count > 0 ? "Filed reports on case: " + count : "";
        }
        for (CrimeReport report : data.reportsForIncident(record.id())) {
            if (viewerId.equals(report.reporterId())) {
                String suspect = report.suspectId() == null ? "unidentified"
                        : applyAnonymization(server, report.suspectId(),
                        CaseAttributionService.resolveDisplayName(server, null, report.suspectId()), roles);
                return "Day " + (report.filedAt() / 24000L + 1L) + " · conf "
                        + Math.round(report.confidence() * 100.0F) + "%"
                        + (suspect.isEmpty() ? "" : " · " + suspect);
            }
        }
        return "";
    }

    private static List<String> buildOwnEvidenceLines(@Nullable MinecraftServer server, CrimeWorldData data,
                                                      @Nullable ServerPlayer viewer, EnumSet<ViewerRole> roles,
                                                      CrimeRecord record) {
        if (viewer == null) {
            return List.of();
        }
        EvidenceService.Access access = EvidenceService.access(viewer, record);
        if (access == EvidenceService.Access.NONE) {
            return List.of();
        }
        List<EvidenceAttachment> all = data.store(EvidenceStore.class).forCase(record.id());
        List<String> lines = new ArrayList<>();
        for (EvidenceAttachment att : all) {
            if (!access.viewsAll() && !viewer.getUUID().equals(att.collector())) {
                continue;
            }
            lines.add(att.kind().id() + ": " + att.reference());
            if (lines.size() >= MAX_EVIDENCE_LINES) {
                break;
            }
        }
        return List.copyOf(lines);
    }

    private static List<String> buildTimelineKeys(CrimeRecord record, @Nullable CaseMetadata meta,
                                                  EnumSet<ViewerRole> roles, CustodyProjection custody) {
        List<String> keys = new ArrayList<>();
        keys.add("committed:" + (record.timeCommitted() / 24000L + 1L));
        if (meta != null && meta.identifiedAtTick() > 0L && canSeeSuspectName(roles, meta)) {
            keys.add("identified:" + (meta.identifiedAtTick() / 24000L + 1L));
        }
        if (!record.actionable()) {
            keys.add("resolution:" + record.resolution().name().toLowerCase(Locale.ROOT));
        } else if ("imprisoned".equals(custody.statusKey()) || "apprehended".equals(custody.statusKey())) {
            keys.add("custody:" + custody.statusKey());
        } else if (record.resolution() == Resolution.ESCAPED) {
            keys.add("resolution:escaped");
        }
        return List.copyOf(keys);
    }

    private static String resolveScope(MinecraftServer server, ServerPlayer viewer, @Nullable String requestedScope) {
        if (requestedScope != null && !requestedScope.isBlank()) {
            String trimmed = requestedScope.trim();
            if ("all".equalsIgnoreCase(trimmed) && viewer.hasPermissions(2)) {
                return "";
            }
            if (CaseMetadata.WILDERNESS_SCOPE.equalsIgnoreCase(trimmed)
                    || CrimeCommunityKey.tryParse(trimmed).isPresent()) {
                return trimmed;
            }
        }
        OptionalInt here = McaHandles.villageAt(viewer.serverLevel(), viewer.blockPosition());
        if (here.isPresent()) {
            return new CrimeCommunityKey(viewer.level().dimension().location(), here.getAsInt()).toString();
        }
        GuardCommission commission = GuardService.onDuty(viewer);
        if (commission != null) {
            return new CrimeCommunityKey(commission.dimension(), commission.villageId()).toString();
        }
        var sub = CrimeWorldData.get(server).news().subscriptions.get(viewer.getUUID());
        if (sub != null && !sub.communities.isEmpty()) {
            String last = "";
            for (String k : sub.communities.keySet()) {
                last = k;
            }
            if (!last.isEmpty()) {
                return last;
            }
        }
        return "";
    }

    private static String labelForScope(MinecraftServer server, String scopeKey) {
        if (scopeKey.isBlank()) {
            return "";
        }
        if (CaseMetadata.WILDERNESS_SCOPE.equals(scopeKey)) {
            return Jurisdictions.label(server, null).getString();
        }
        return Jurisdictions.label(server, CrimeCommunityKey.tryParse(scopeKey).orElse(null)).getString();
    }

    private static boolean isConnectedOrStandingIn(MinecraftServer server, ServerPlayer viewer,
                                                   CrimeWorldData data, String scopeKey) {
        OptionalInt here = McaHandles.villageAt(viewer.serverLevel(), viewer.blockPosition());
        if (here.isPresent()) {
            String cur = new CrimeCommunityKey(viewer.level().dimension().location(), here.getAsInt()).toString();
            if (cur.equals(scopeKey)) {
                return true;
            }
        }
        GuardCommission comm = GuardService.onDuty(viewer);
        if (comm != null && new CrimeCommunityKey(comm.dimension(), comm.villageId()).toString().equals(scopeKey)) {
            return true;
        }
        var sub = data.news().subscriptions.get(viewer.getUUID());
        return sub != null && sub.communities.containsKey(scopeKey);
    }

    private static String formatExactPos(CrimeRecord record) {
        return record.context().getOrDefault(CrimeContext.INCIDENT_POSITION, "");
    }

    private static String formatCurrencySafe(long amount) {
        try {
            return Currencies.active().format(amount).getString();
        } catch (IllegalStateException | NullPointerException ignored) {
            return Long.toString(amount);
        }
    }

    private static PublicRegistryAccess registryAccessPolicy() {
        try {
            return McaCrimeConfig.COMMON.casesPublicRegistryAccess.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return PublicRegistryAccess.ALL;
        }
    }

    private static PublicNameAnonymization publicNameAnonymization() {
        try {
            return McaCrimeConfig.COMMON.newsPublicNameAnonymization.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return PublicNameAnonymization.NONE;
        }
    }

    private static boolean victimDisclosureEnabled() {
        try {
            return McaCrimeConfig.COMMON.newsVictimDisclosure.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return true;
        }
    }

    private static boolean showJailLocation() {
        try {
            return McaCrimeConfig.COMMON.newsShowJailLocation.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return true;
        }
    }

    private static String clip(@Nullable String s, int max) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
