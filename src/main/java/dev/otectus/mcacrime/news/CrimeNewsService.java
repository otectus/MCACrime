package dev.otectus.mcacrime.news;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.event.CrimeReportEvent;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.McaMailBridge;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import dev.otectus.mcacrime.config.PublicNameAnonymization;
import dev.otectus.mcacrime.config.SuspectDisclosurePolicy;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.detect.CrimeCommunityResolver;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.enforcement.Jurisdictions;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.ledger.CaseAttributionService;
import dev.otectus.mcacrime.ledger.CaseManagementStore;
import dev.otectus.mcacrime.ledger.CaseMetadata;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.util.PlayerIdentity;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Event-fed, attribution-aware editorial projection with bounded mail outbox delivery (0.9.7).
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeNewsService {

    private static final long URGENT_COOLDOWN_TICKS = 6000L;
    private static final Map<UUID, Long> LAST_URGENT_SENT = new ConcurrentHashMap<>();

    private CrimeNewsService() {
    }

    public static void clearAll() {
        LAST_URGENT_SENT.clear();
    }

    @SubscribeEvent
    public static void reported(CrimeReportEvent.Post event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (!ServerMutationGate.allows(server) || !CrimeWorldSettings.resolve(server).crimeNews()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        var report = data.reportsForIncident(event.getIncidentId()).stream()
                .filter(r -> r.reportId().equals(event.getReportId())).findFirst().orElse(null);
        if (report == null || report.expired(now) || now < report.filedAt()
                || now - report.filedAt() > CrimeNewsData.RETENTION) {
            return;
        }
        var record = data.recordById(report.incidentId()).orElse(null);
        if (record == null || !record.type().equals(report.actionId())) {
            return;
        }
        if (report.suspectId() != null && !record.offender().equals(report.suspectId())) {
            return;
        }
        onCaseReported(server, report, record);
    }

    public static void onCaseReported(MinecraftServer server, CrimeReport report, CrimeRecord record) {
        if (!ServerMutationGate.allows(server) || !CrimeWorldSettings.resolve(server).crimeNews()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = report.jurisdiction() != null
                ? report.jurisdiction().toString()
                : (CaseMetadata.WILDERNESS_SCOPE.equals(meta.scopeKey()) ? "" : meta.scopeKey());
        @Nullable UUID publicSuspect = meta.publiclyIdentified() ? record.offender() : null;
        boolean publicVisible = !community.isEmpty()
                && dev.otectus.mcacrime.api.model.CrimePublicView.isPublic(record.view(), report.jurisdiction(),
                CrimeWorldSettings.resolve(server).observations(), id -> id.equals(report.incidentId()));
        if (publicVisible) {
            data.news().publishDetailed(record.id(), publicSuspect, null, community, "reported", report.filedAt(),
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(), record.timeCommitted(),
                    0L, "", false);
        }
        if (server.getPlayerList().getPlayer(report.reporterId()) != null) {
            data.news().subscribe(report.reporterId(), now);
            // Retain community on personal reporter notices (DEF-02 fix).
            data.news().publishDetailed(record.id(), publicSuspect, report.reporterId(), community, "reported",
                    report.filedAt(), meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), 0L, "", false);
        }
        data.setDirty();
    }

    public static void onInvestigationOpened(@Nullable MinecraftServer server, @Nullable UUID caseId, long now) {
        if (!newsActive(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        var record = data.recordById(caseId).orElse(null);
        if (record == null || !record.actionable()) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        boolean hasAnyFact = data.news().facts.values().stream()
                .anyMatch(f -> f.caseId().equals(caseId) && !"recovered".equals(f.kind()));
        if (!hasAnyFact && !community.isEmpty()) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, "investigation_opened", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(), record.timeCommitted(),
                    0L, "", false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                "investigation_opened", now, "", 0L, "", false, false);
        data.setDirty();
    }

    public static void onSuspectIdentified(@Nullable MinecraftServer server, @Nullable UUID caseId, long now) {
        if (!newsActive(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        var record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        if (!meta.publiclyIdentified()) {
            return;
        }
        String community = communityOf(record, meta);
        boolean hadPublicReport = data.news().facts.values().stream()
                .anyMatch(f -> f.caseId().equals(caseId) && f.recipient() == null);
        if ((hadPublicReport || !data.reportsForIncident(caseId).isEmpty() || record.witnessed())
                && !community.isEmpty()) {
            data.news().publishDetailed(caseId, record.offender(), null, community, "identified", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(), record.timeCommitted(),
                    0L, "", false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, record.offender(), community,
                "identified", now, "", 0L, "", false, true);
        data.setDirty();
    }

    public static void onWarrantIssued(@Nullable MinecraftServer server, @Nullable Warrant warrant, long now) {
        if (!newsActive(server) || warrant == null || !warrant.open()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        CrimeRecord chosen = null;
        for (UUID cid : warrant.recordIds()) {
            CrimeRecord r = data.recordById(cid).orElse(null);
            if (r != null && r.actionable()) {
                CaseMetadata m = cases.metadata(r.id());
                if (m != null && m.publiclyIdentified()) {
                    chosen = r;
                    break;
                }
            }
        }
        if (chosen == null) {
            for (CrimeRecord r : data.actionableFor(warrant.offender())) {
                CaseMetadata m = cases.metadata(r.id());
                if (m != null && m.publiclyIdentified()) {
                    chosen = r;
                    break;
                }
            }
        }
        if (chosen == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, chosen, null, null, null, null);
        String community = communityOf(chosen, meta);
        if (!community.isEmpty()) {
            data.news().publishDetailed(chosen.id(), chosen.offender(), null, community, "warrant", now,
                    meta.caseNumber(), chosen.type().toString(), "", meta.landmarkHint(), chosen.timeCommitted(),
                    0L, "", false);
        }
        publishToKnownPersonalAudience(server, data, chosen, meta, chosen.offender(), community,
                "warrant", now, "", 0L, "", false, true);
        data.setDirty();
    }

    public static void onSuspectApprehended(@Nullable MinecraftServer server, @Nullable List<UUID> caseIds, long now) {
        if (!newsActive(server) || caseIds == null || caseIds.isEmpty()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        for (UUID caseId : caseIds) {
            CrimeRecord record = data.recordById(caseId).orElse(null);
            if (record == null || !record.actionable()) {
                continue;
            }
            CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
            String community = communityOf(record, meta);
            @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
            if (!community.isEmpty() && shouldPublishPublicly(data, record, meta)) {
                data.news().publishDetailed(caseId, pubSuspect, null, community, "apprehended", now,
                        meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(), record.timeCommitted(),
                        0L, "", false);
            }
            publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                    "apprehended", now, "", 0L, "", false, true);
        }
        data.setDirty();
    }

    public static void onPrisonerImprisoned(@Nullable MinecraftServer server, @Nullable UUID prisoner,
                                            @Nullable UUID sentenceId, @Nullable BlockPos anchor,
                                            @Nullable ResourceLocation dim, long remainingTicks, long now) {
        if (!newsActive(server) || prisoner == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        String facilityName = resolveFacilityName(server, anchor, dim);
        List<CrimeRecord> cases = sentenceId != null ? data.recordsForSentence(sentenceId) : data.actionableFor(prisoner);
        if (cases.isEmpty() && sentenceId != null) {
            cases = data.actionableFor(prisoner).stream()
                    .filter(r -> sentenceId.equals(r.sentenceId())).toList();
        }
        for (CrimeRecord record : cases) {
            if (!record.actionable()) {
                continue;
            }
            CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
            String community = communityOf(record, meta);
            @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
            if (!community.isEmpty() && shouldPublishPublicly(data, record, meta)) {
                data.news().publishDetailed(record.id(), pubSuspect, null, community, "imprisoned", now,
                        meta.caseNumber(), record.type().toString(), facilityName, meta.landmarkHint(),
                        record.timeCommitted(), Math.max(0L, remainingTicks), "", false);
            }
            publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                    "imprisoned", now, facilityName, Math.max(0L, remainingTicks), "", false, true);
        }
        data.setDirty();
    }

    public static void onPrisonerEscaped(@Nullable MinecraftServer server, @Nullable List<UUID> caseIds,
                                         @Nullable BlockPos anchor, @Nullable ResourceLocation dim, long now) {
        if (!newsActive(server) || caseIds == null || caseIds.isEmpty()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        String facilityName = resolveFacilityName(server, anchor, dim);
        boolean urgent = urgentEscapeBypass();
        for (UUID caseId : caseIds) {
            data.news().supersedeCaseCustodyEnvelopes(caseId);
            CrimeRecord record = data.recordById(caseId).orElse(null);
            if (record == null) {
                continue;
            }
            CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
            String community = communityOf(record, meta);
            @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
            if (!community.isEmpty() && shouldPublishPublicly(data, record, meta)) {
                data.news().publishDetailed(caseId, pubSuspect, null, community, "escaped", now,
                        meta.caseNumber(), record.type().toString(), facilityName, meta.landmarkHint(),
                        record.timeCommitted(), 0L, "", urgent);
            }
            publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                    "escaped", now, facilityName, 0L, "", urgent, true);
        }
        data.setDirty();
    }

    public static void onPrisonerReleased(@Nullable MinecraftServer server, @Nullable List<UUID> caseIds,
                                          @Nullable BlockPos anchor, @Nullable ResourceLocation dim, long now) {
        if (!newsActive(server) || caseIds == null || caseIds.isEmpty()) {
            return;
        }
        var data = CrimeWorldData.get(server);
        String facilityName = resolveFacilityName(server, anchor, dim);
        for (UUID caseId : caseIds) {
            data.news().supersedeCaseCustodyEnvelopes(caseId);
            CrimeRecord record = data.recordById(caseId).orElse(null);
            if (record == null) {
                continue;
            }
            CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
            String community = communityOf(record, meta);
            @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
            if (!community.isEmpty() && wasOrIsPublic(data, record, meta)) {
                data.news().publishDetailed(caseId, pubSuspect, null, community, "released", now,
                        meta.caseNumber(), record.type().toString(), facilityName, meta.landmarkHint(),
                        record.timeCommitted(), 0L, "", false);
            }
            publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                    "released", now, facilityName, 0L, "", false, true);
        }
        data.setDirty();
    }

    public static void onFineImposed(@Nullable MinecraftServer server, @Nullable UUID caseId, long amount, long now) {
        if (!newsActive(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        String formatted = formatCurrencyText(amount);
        if (!community.isEmpty() && shouldPublishPublicly(data, record, meta)) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, "fine_imposed", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), Math.max(0L, amount), formatted, false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                "fine_imposed", now, "", Math.max(0L, amount), formatted, false, true);
        data.setDirty();
    }

    public static void onFinePaid(@Nullable MinecraftServer server, @Nullable UUID caseId, long amount, long now) {
        if (!newsActive(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        data.news().supersedeCaseCustodyEnvelopes(caseId);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        String formatted = formatCurrencyText(amount);
        if (!community.isEmpty() && wasOrIsPublic(data, record, meta)) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, "fine_paid", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), Math.max(0L, amount), formatted, false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                "fine_paid", now, "", Math.max(0L, amount), formatted, false, true);
        data.setDirty();
    }

    public static void onCaseDismissed(@Nullable MinecraftServer server, @Nullable UUID caseId, long now) {
        if (server == null || !ServerMutationGate.allows(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        data.news().supersedeCaseCustodyEnvelopes(caseId);
        if (!CrimeWorldSettings.resolve(server).crimeNews()) {
            return;
        }
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        if (!community.isEmpty() && wasAlreadyPublishedOrReported(data, caseId)) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, "dismissed", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), 0L, "", false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                "dismissed", now, "", 0L, "", false, true);
        data.setDirty();
    }

    public static void onCaseResolved(@Nullable MinecraftServer server, @Nullable UUID caseId,
                                      @Nullable Resolution resolution, long now) {
        if (server == null || !ServerMutationGate.allows(server) || caseId == null || resolution == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        data.news().supersedeCaseCustodyEnvelopes(caseId);
        if (!CrimeWorldSettings.resolve(server).crimeNews()) {
            return;
        }
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        String kind;
        String detail = "";
        switch (resolution) {
            case DISMISSED -> {
                onCaseDismissed(server, caseId, now);
                return;
            }
            case SERVED -> kind = "released";
            case FINED -> {
                onFinePaid(server, caseId, record.fineAmount(), now);
                return;
            }
            case DECEASED -> kind = "dead";
            case PARDONED -> {
                kind = "resolved";
                detail = "pardoned";
            }
            default -> kind = "closed";
        }
        if (!community.isEmpty() && wasAlreadyPublishedOrReported(data, caseId)) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, kind, now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), 0L, detail, false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                kind, now, "", 0L, detail, false, true);
        data.setDirty();
    }

    public static void onInvestigationClosed(@Nullable MinecraftServer server, @Nullable UUID caseId, long now) {
        if (!newsActive(server) || caseId == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = communityOf(record, meta);
        @Nullable UUID pubSuspect = meta.publiclyIdentified() ? record.offender() : null;
        if (!community.isEmpty() && wasAlreadyPublishedOrReported(data, caseId)) {
            data.news().publishDetailed(caseId, pubSuspect, null, community, "investigation_closed", now,
                    meta.caseNumber(), record.type().toString(), "", meta.landmarkHint(),
                    record.timeCommitted(), 0L, "", false);
        }
        publishToKnownPersonalAudience(server, data, record, meta, pubSuspect, community,
                "investigation_closed", now, "", 0L, "", false, true);
        data.setDirty();
    }

    public static void recovered(MinecraftServer server, UUID caseId, UUID suspect, UUID owner) {
        if (!newsActive(server) || owner == null) {
            return;
        }
        var data = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        CrimeRecord record = data.recordById(caseId).orElse(null);
        CaseMetadata meta = record == null ? data.store(CaseManagementStore.class).metadata(caseId)
                : CaseAttributionService.ensureOnCommit(server, record, null, null, null, null);
        String community = meta != null && !CaseMetadata.WILDERNESS_SCOPE.equals(meta.scopeKey()) ? meta.scopeKey() : "";
        int num = meta == null ? 0 : meta.caseNumber();
        String offense = record == null ? "" : record.type().toString();
        long incTick = record == null ? now : record.timeCommitted();
        String landmark = meta == null ? "" : meta.landmarkHint();
        @Nullable UUID pubSuspect = (meta == null || meta.publiclyIdentified()) ? suspect : null;
        data.news().subscribe(owner, now);
        data.news().publishDetailed(caseId, pubSuspect, owner, community, "recovered", now,
                num, offense, "", landmark, incTick, 0L, "", false);
        data.setDirty();
    }

    /** {@code ServerTickEvent.Post} is the END phase of the Forge-era phased tick event. */
    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        long now = server.overworld().getGameTime();
        if (now % 200 != 0 || !ServerMutationGate.allows(server)) {
            return;
        }
        var data = CrimeWorldData.get(server);
        var news = data.news();
        var settings = CrimeWorldSettings.resolve(server);
        news.prune(now);
        if (!settings.crimeNews()) {
            news.envelopes.clear();
            news.subscriptions.values().forEach(s -> {
                s.cursor = news.sequence;
                s.next = now + 24000L * settings.newsIntervalDays();
            });
            data.setDirty();
            return;
        }
        var facts = new ArrayList<>(news.facts.values());
        int offset = facts.isEmpty() ? 0 : (int) ((now / 200 * 64) % facts.size());
        for (int i = 0; i < Math.min(64, facts.size()); i++) {
            refresh(server, facts.get((offset + i) % facts.size()), now);
        }
        var players = server.getPlayerList().getPlayers();
        int start = players.isEmpty() ? 0 : (int) ((now / 200 * 8) % players.size());
        for (int i = 0; i < Math.min(8, players.size()); i++) {
            process(players.get((start + i) % players.size()), now);
        }
        data.setDirty();
    }

    private static void refresh(MinecraftServer server, CrimeNewsData.Fact fact, long now) {
        if ("recovered".equals(fact.kind()) || "investigation_closed".equals(fact.kind())
                || "dismissed".equals(fact.kind()) || "released".equals(fact.kind())
                || "fine_paid".equals(fact.kind()) || "served".equals(fact.kind())
                || "dead".equals(fact.kind()) || "resolved".equals(fact.kind())) {
            return;
        }
        var data = CrimeWorldData.get(server);
        var record = data.recordById(fact.caseId()).orElse(null);
        if (record == null) {
            return;
        }
        CaseMetadata meta = data.store(CaseManagementStore.class).metadata(fact.caseId());
        boolean legacy = fact.caseNumber() <= 0 && fact.offenseId().isEmpty();
        @Nullable UUID pubSuspect = (meta == null && legacy)
                || (meta != null && meta.publiclyIdentified()) ? record.offender() : null;
        var custody = data.getCustody(record.offender());
        boolean lawfullyHeld = custody != null && custody.isLawful()
                && record.sentenceId() != null && record.sentenceId().equals(custody.getSentenceId());

        String kind = fact.kind();
        String facility = fact.facilityName();
        boolean urgent = fact.urgent();
        if (record.resolution() == Resolution.SERVED) {
            kind = legacy ? "served" : "released";
        } else if (record.resolution() == Resolution.FINED) {
            kind = legacy ? "closed" : "fine_paid";
        } else if (record.resolution() == Resolution.DISMISSED) {
            kind = "dismissed";
        } else if (record.resolution() == Resolution.DECEASED) {
            kind = "dead";
        } else if (record.resolution() == Resolution.PARDONED) {
            kind = legacy ? "closed" : "resolved";
        } else if (!record.actionable()) {
            kind = "closed";
        } else if (record.resolution() == Resolution.ESCAPED) {
            kind = "escaped";
            urgent = urgentEscapeBypass();
        } else if (lawfullyHeld) {
            if (legacy) {
                kind = "arrested";
            } else if (custody.getOwner().type() == CustodyOwnerType.JAIL) {
                kind = "imprisoned";
                if (facility.isEmpty() && custody.getHoldPos() != null) {
                    facility = resolveFacilityName(server, custody.getHoldPos(), custody.getHoldDim());
                }
            } else {
                kind = "apprehended";
                facility = "";
            }
        }
        if (kind.equals(fact.kind()) && java.util.Objects.equals(pubSuspect, fact.suspect())
                && facility.equals(fact.facilityName())) {
            return;
        }
        data.news().publishDetailed(fact.caseId(), pubSuspect, fact.recipient(), fact.community(), kind, now,
                fact.caseNumber(), fact.offenseId(), facility, fact.landmarkHint(), fact.incidentTick(),
                fact.metric(), fact.detail(), urgent);
    }

    private static void staffBulletin(ServerPlayer player, CrimeNewsData news,
                                      CrimeNewsData.Subscription sub, long now) {
        if (!sub.allowsCategory("staff")) return;
        var report = dev.otectus.mcacrime.facility.PrisonBoard.bulletin(player, now);
        if (report.pages().isEmpty()) {
            sub.lastStaffDigest = null;
            return;
        }
        var digest = UUID.nameUUIDFromBytes(report.identity().getBytes(StandardCharsets.UTF_8));
        if (digest.equals(sub.lastStaffDigest)) return;
        UUID edition = UUID.nameUUIDFromBytes((news.worldId + "/staff/" + player.getUUID() + "/"
                + sub.staffRevision + "/" + digest).getBytes(StandardCharsets.UTF_8));
        var pages = new ListTag();
        for (var line : report.pages()) {
            var page = Component.translatable("mcacrime.mail.staff", line);
            pages.add(StringTag.valueOf(Component.Serializer.toJson(page, player.registryAccess())));
        }
        var letter = new CompoundTag();
        letter.put("pages", pages);
        var result = McaMailBridge.enqueue(player, edition, letter, now);
        if (result == McaMailBridge.Outcome.ENQUEUED || result == McaMailBridge.Outcome.ALREADY_DELIVERED) {
            sub.lastStaffDigest = digest;
            sub.staffRevision++;
        }
    }

    private static void process(ServerPlayer player, long now) {
        var data = CrimeWorldData.get(player.getServer());
        var news = data.news();
        var sub = news.subscribe(player.getUUID(), now);
        if (sub == null || !sub.enabled) {
            return;
        }
        sub.communities.values().removeIf(at -> now >= at && now - at > CrimeNewsData.RETENTION);
        CrimeCommunityResolver.resolve(player.level().dimension().location(),
                dev.otectus.mcacrime.compat.mca.McaHandles.villageAt(player.serverLevel(), player.blockPosition()))
                .ifPresent(c -> news.connect(sub, c.toString(), now));
        player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(16),
                e -> e != player && McaCompat.isMcaVillager(e) && player.hasLineOfSight(e))
                .stream().limit(8).forEach(e -> CrimeCommunityResolver.resolve(e, player.serverLevel())
                        .ifPresent(c -> news.connect(sub, c.toString(), now)));
        var settings = CrimeWorldSettings.resolve(player.getServer());
        long interval = 24000L * settings.newsIntervalDays();
        if (sub.interval != 0 && sub.interval != interval) {
            sub.next = Math.max(now, sub.next - sub.interval + interval);
        }
        sub.interval = interval;

        List<UUID> completedEnvelopes = new ArrayList<>();
        news.envelopes.values().stream()
                .filter(e -> e.recipient().equals(player.getUUID()))
                .limit(8)
                .forEach(e -> {
                    if (e.expires() <= now || (!e.caseIds().isEmpty() && LETTERS.contains(e.primaryKind())
                            && !sub.allowsCategory(e.primaryKind()))) {
                        completedEnvelopes.add(e.id());
                        return;
                    }
                    McaMailBridge.Outcome outcome = McaMailBridge.enqueue(player, e.id(), e.letter(), now);
                    if (outcome == McaMailBridge.Outcome.ENQUEUED || outcome == McaMailBridge.Outcome.ALREADY_DELIVERED) {
                        completedEnvelopes.add(e.id());
                    }
                });
        completedEnvelopes.forEach(news.envelopes::remove);

        boolean urgentDue = false;
        List<CrimeNewsData.Fact> selected;
        if (now < sub.next) {
            if (!urgentEscapeBypass()) {
                return;
            }
            Long lastUrgent = LAST_URGENT_SENT.get(player.getUUID());
            if (lastUrgent != null && now - lastUrgent < URGENT_COOLDOWN_TICKS) {
                return;
            }
            selected = select(news, player.getUUID(), sub, now, settings.newsMaxStories()).stream()
                    .filter(f -> f.urgent() || "escaped".equals(f.kind()))
                    .toList();
            if (selected.isEmpty()) {
                return;
            }
            urgentDue = true;
        } else {
            sub.next = now + interval;
            staffBulletin(player, news, sub, now);
            selected = select(news, player.getUUID(), sub, now, settings.newsMaxStories());
            if (selected.isEmpty()) {
                sub.cursor = news.sequence;
                sub.seen.clear();
                return;
            }
        }

        for (var selectedFact : selected) {
            refresh(player.getServer(), selectedFact, now);
            if (publicWarning(selectedFact)) {
                news.facts.values().stream()
                        .filter(f -> publicWarning(f) && f.community().equals(selectedFact.community()))
                        .limit(64).toList().forEach(f -> refresh(player.getServer(), f, now));
            }
        }
        selected = select(news, player.getUUID(), sub, now, settings.newsMaxStories());
        if (urgentDue) {
            selected = selected.stream().filter(f -> f.urgent() || "escaped".equals(f.kind())).toList();
            if (selected.isEmpty()) {
                return;
            }
        }
        selected.forEach(f -> refresh(player.getServer(), f, now));
        selected = selected.stream().map(news::latest).toList();
        if (news.envelopes.size() >= CrimeNewsData.MAX_ENVELOPES
                || news.envelopes.values().stream().filter(e -> e.recipient().equals(player.getUUID())).count() >= 8) {
            return;
        }
        Composition composition = composeEdition(player.getServer(), selected, now);
        selected = composition.facts();
        if (selected.isEmpty()) {
            return;
        }
        UUID edition = editionId(news.worldId, player.getUUID(), selected);
        CompoundTag letter = composition.letter();
        List<UUID> editionCaseIds = selected.stream().map(CrimeNewsData.Fact::caseId).distinct().toList();
        String primaryKind = selected.get(0).kind();
        McaMailBridge.Outcome immediate = McaMailBridge.enqueue(player, edition, letter, now);
        if (immediate != McaMailBridge.Outcome.ENQUEUED && immediate != McaMailBridge.Outcome.ALREADY_DELIVERED) {
            news.envelopes.put(edition, new CrimeNewsData.Envelope(edition, player.getUUID(), letter, now,
                    now + CrimeNewsData.RETENTION, editionCaseIds, primaryKind, urgentDue));
        }
        if (urgentDue) {
            LAST_URGENT_SENT.put(player.getUUID(), now);
        }
        for (var fact : selected) {
            news.facts.values().stream().filter(f -> (f.caseId().equals(fact.caseId()) && f.kind().equals(fact.kind()))
                    || (publicWarning(fact) && publicWarning(f) && fact.community().equals(f.community())))
                    .forEach(f -> sub.seen.add(f.revision()));
        }
        while (sub.seen.size() > 256) {
            long oldest = sub.seen.iterator().next();
            sub.seen.remove(oldest);
            sub.cursor = Math.max(sub.cursor, oldest);
        }
    }

    public static List<CrimeNewsData.Fact> select(CrimeNewsData news, UUID player, CrimeNewsData.Subscription sub,
                                                  long now, int max) {
        var candidates = news.facts.values().stream()
                .filter(f -> f.revision() > sub.cursor && !sub.seen.contains(f.revision())
                        && now >= f.at() && now - f.at() <= CrimeNewsData.RETENTION)
                .filter(f -> sub.allowsCategory(f.kind()) || (f.urgent() && urgentEscapeBypass()))
                .filter(f -> player.equals(f.recipient())
                        || (f.recipient() == null && sub.communities.containsKey(f.community())))
                .sorted(Comparator.<CrimeNewsData.Fact>comparingInt(
                                f -> (f.urgent() || "escaped".equals(f.kind())) ? -1
                                        : player.equals(f.recipient()) ? 0 : "reported".equals(f.kind()) ? 2 : 1)
                        .thenComparingLong(CrimeNewsData.Fact::revision))
                .toList();
        LinkedHashMap<String, CrimeNewsData.Fact> reduced = new LinkedHashMap<>();
        Set<UUID> personalCases = new HashSet<>();
        candidates.stream().filter(f -> player.equals(f.recipient()) && !"recovered".equals(f.kind()))
                .forEach(f -> personalCases.add(f.caseId()));
        for (var fact : candidates) {
            if (fact.recipient() == null && personalCases.contains(fact.caseId())) {
                continue;
            }
            String key = publicWarning(fact) ? "warning/" + fact.community()
                    : fact.caseId() + ("recovered".equals(fact.kind()) ? "/recovery" : "/case");
            reduced.putIfAbsent(key, fact);
        }
        return reduced.values().stream().limit(Math.max(1, Math.min(8, max))).toList();
    }

    private static boolean publicWarning(CrimeNewsData.Fact fact) {
        return fact.recipient() == null && "reported".equals(fact.kind());
    }

    /** Personal correspondence never participates in public fact selection or witness knowledge. */
    /** Letters about one person's own matter. Turning their category off drops the ones still waiting. */
    private static final java.util.Set<String> LETTERS = java.util.Set.of("visit", "petition", "bail", "transfer", "exchange", "staff", "release", "helpfine");

    public static void justiceNotice(MinecraftServer server, UUID recipient, UUID operation, String event,
                                     long deadline, boolean visit) {
        justiceNotice(server, recipient, operation, visit ? "visit" : "petition", event, deadline, visit);
    }

    /**
     * One letter to one person about one matter. {@code kind} and {@code event} name the translation keys
     * {@code mcacrime.mail.<kind>} and {@code mcacrime.<kind>.<event>}.
     *
     * @param operation the matter. The same event about it is never sent twice
     * @param replace   drop this person's older undelivered letters about the same matter
     */
    public static void justiceNotice(MinecraftServer server, UUID recipient, UUID operation, String kind, String event,
                                     long deadline, boolean replace, Object... args) {
        if (!newsActive(server)) return;
        var data = CrimeWorldData.get(server);
        var news = data.news();
        long now = server.overworld().getGameTime();
        var sub = news.subscribe(recipient, now);
        if (replace && news.envelopes.values().removeIf(e -> e.primaryKind().equals(kind)
                && e.recipient().equals(recipient) && e.caseIds().contains(operation))) data.setDirty();
        if (sub == null || !sub.enabled || !sub.allowsCategory(kind) || deadline <= now
                || news.envelopes.size() >= CrimeNewsData.MAX_ENVELOPES
                || news.envelopes.values().stream().filter(e -> e.recipient().equals(recipient)).count() >= 8) return;
        UUID edition = UUID.nameUUIDFromBytes((news.worldId + "/" + recipient + "/" + operation + "/" + kind + "/" + event)
                .getBytes(StandardCharsets.UTF_8));
        var page = Component.translatable("mcacrime.mail." + kind, Component.translatable("mcacrime." + kind + "." + event, args));
        var pages = new ListTag();
        pages.add(StringTag.valueOf(Component.Serializer.toJson(page, server.registryAccess())));
        var letter = new CompoundTag();
        letter.put("pages", pages);
        news.envelopes.putIfAbsent(edition, new CrimeNewsData.Envelope(edition, recipient, letter, now,
                Math.min(deadline, now + CrimeNewsData.RETENTION), List.of(operation), kind, false));
        data.setDirty();
    }

    static UUID editionId(UUID world, UUID recipient, List<CrimeNewsData.Fact> selected) {
        String identity = world + "/" + recipient + "/" + selected.stream().map(f -> Long.toString(f.revision())).toList();
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private record Composition(CompoundTag letter, List<CrimeNewsData.Fact> facts) {
    }

    public static CompoundTag compose(@Nullable MinecraftServer server, List<CrimeNewsData.Fact> facts, long now) {
        return composeEdition(server, facts, now).letter();
    }

    private static Composition composeEdition(@Nullable MinecraftServer server, List<CrimeNewsData.Fact> facts, long now) {
        HolderLookup.Provider registries = server == null ? RegistryAccess.EMPTY : server.registryAccess();
        List<String> pages = new ArrayList<>();
        List<CrimeNewsData.Fact> included = new ArrayList<>();
        MutableComponent page = Component.empty();
        int onPage = 0;
        boolean anyV2 = false;
        for (var fact : facts.stream().limit(8).toList()) {
            boolean legacy = fact.caseNumber() <= 0 && fact.offenseId().isEmpty();
            if (!legacy) {
                anyV2 = true;
            }
            Component story = legacy
                    ? composeLegacyStory(server, fact, now)
                    : composeV2Story(server, fact, now);
            int pageJsonLimit = anyV2 ? 1050 : 500;
            int totalJsonLimit = anyV2 ? 3400 : 2000;
            var next = page.copy().append(onPage == 0 ? "" : "\n\n").append(story);
            String json = Component.Serializer.toJson(next, registries);
            if (json.length() > pageJsonLimit || onPage == 2) {
                if (onPage > 0) {
                    pages.add(Component.Serializer.toJson(page, registries));
                }
                if (pages.size() == 4) {
                    onPage = 0;
                    break;
                }
                page = Component.empty();
                onPage = 0;
                next = page.copy().append(story);
                json = Component.Serializer.toJson(next, registries);
            }
            int used = pages.stream().mapToInt(String::length).sum();
            if (json.length() > pageJsonLimit || used + json.length() > totalJsonLimit) {
                break;
            }
            page = next;
            onPage++;
            included.add(fact);
        }
        if (anyV2 && onPage > 0 && pages.size() <= 4) {
            MutableComponent withFooter = page.copy().append("\n\n")
                    .append(Component.translatable("news.mcacrime.v2.footer"));
            String footerJson = Component.Serializer.toJson(withFooter, registries);
            int used = pages.stream().mapToInt(String::length).sum();
            if (footerJson.length() <= 1150 && used + footerJson.length() <= 3550) {
                page = withFooter;
            }
        }
        if (onPage > 0 && pages.size() < 4) {
            pages.add(Component.Serializer.toJson(page, registries));
        }
        ListTag serialized = new ListTag();
        pages.forEach(p -> serialized.add(StringTag.valueOf(p)));
        CompoundTag tag = new CompoundTag();
        tag.put("pages", serialized);
        return new Composition(tag, List.copyOf(included));
    }

    private static Component composeLegacyStory(@Nullable MinecraftServer server, CrimeNewsData.Fact fact, long now) {
        Component place = fact.community().isEmpty()
                ? Component.translatable("news.mcacrime.personal")
                : Jurisdictions.label(server, CrimeCommunityKey.tryParse(fact.community()).orElse(null));
        long warningCount = server == null ? 1L
                : CrimeWorldData.get(server).news().facts.values().stream()
                .filter(f -> publicWarning(f) && f.community().equals(fact.community())
                        && now >= f.at() && now - f.at() <= CrimeNewsData.RETENTION)
                .map(CrimeNewsData.Fact::caseId).distinct().count();
        Component body = publicWarning(fact)
                ? Component.translatable("news.mcacrime.warning", warningCount)
                : Component.translatable("news.mcacrime." + fact.kind());
        return Component.translatable("news.mcacrime.heading", place, now / 24000L + 1L)
                .append("\n").append(body);
    }

    private static Component composeV2Story(@Nullable MinecraftServer server, CrimeNewsData.Fact fact, long now) {
        Component place = fact.community().isEmpty()
                ? Component.translatable("news.mcacrime.personal")
                : Jurisdictions.label(server, CrimeCommunityKey.tryParse(fact.community()).orElse(null));
        String caseRef = fact.caseNumber() > 0
                ? Integer.toString(fact.caseNumber())
                : fact.caseId().toString().substring(0, 8);
        long reportDay = fact.at() / 24000L + 1L;
        long incidentDay = Math.max(1L, fact.incidentTick() / 24000L + 1L);
        Component heading = Component.translatable(
                fact.recipient() != null ? "news.mcacrime.v2.heading.personal" : "news.mcacrime.v2.heading",
                place, caseRef, reportDay);

        Component offense = offenseComponent(fact.offenseId());
        Component suspect = resolvePublishedSuspectComponent(server, fact);
        Component victim = resolvePublishedVictimComponent(server, fact);
        Component facility = resolvePublishedFacilityComponent(fact);
        Component amountComp = formatCurrencyComponent(fact);
        String termText = fact.metric() > 0L ? TickFormat.compact(fact.metric()) : "--";

        Component body = switch (fact.kind()) {
            case "reported" -> {
                if (suspect != null) {
                    yield !fact.landmarkHint().isEmpty()
                            ? Component.translatable("news.mcacrime.v2.reported.named.landmark",
                            suspect, offense, fact.landmarkHint(), incidentDay)
                            : Component.translatable("news.mcacrime.v2.reported.named",
                            suspect, offense, incidentDay);
                }
                yield !fact.landmarkHint().isEmpty()
                        ? Component.translatable("news.mcacrime.v2.reported.unnamed.landmark",
                        offense, fact.landmarkHint(), incidentDay, victim)
                        : Component.translatable("news.mcacrime.v2.reported.unnamed",
                        offense, incidentDay, victim);
            }
            case "investigation_opened" -> Component.translatable("news.mcacrime.v2.investigation_opened",
                    offense, incidentDay);
            case "identified" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.identified.named", offense, incidentDay, suspect)
                    : Component.translatable("news.mcacrime.v2.identified.unnamed", offense, incidentDay);
            case "warrant" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.warrant.named", suspect, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.warrant.unnamed", offense, incidentDay);
            case "apprehended", "arrested" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.apprehended.named", suspect, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.apprehended.unnamed", offense, incidentDay);
            case "imprisoned" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.imprisoned.named",
                    suspect, facility, offense, incidentDay, termText)
                    : Component.translatable("news.mcacrime.v2.imprisoned.unnamed",
                    facility, offense, incidentDay);
            case "escaped" -> {
                boolean hasFacility = showJailLocation() && !fact.facilityName().isEmpty();
                if (suspect != null) {
                    yield hasFacility
                            ? Component.translatable("news.mcacrime.v2.escaped.facility",
                            suspect, facility, offense, incidentDay)
                            : Component.translatable("news.mcacrime.v2.escaped.custody",
                            suspect, offense, incidentDay);
                }
                yield hasFacility
                        ? Component.translatable("news.mcacrime.v2.escaped.facility.unnamed",
                        facility, offense, incidentDay)
                        : Component.translatable("news.mcacrime.v2.escaped.custody.unnamed",
                        offense, incidentDay);
            }
            case "released", "served" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.released.named", suspect, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.released.unnamed", offense, incidentDay);
            case "fine_imposed" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.fine_imposed.named", suspect, amountComp, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.fine_imposed.unnamed", amountComp, offense, incidentDay);
            case "fine_paid" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.fine_paid.named", suspect, amountComp, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.fine_paid.unnamed", amountComp, offense, incidentDay);
            case "dismissed" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.dismissed.named", suspect, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.dismissed.unnamed", caseRef, offense, incidentDay);
            case "resolved" -> {
                if ("pardoned".equals(fact.detail())) {
                    yield suspect != null
                            ? Component.translatable("news.mcacrime.v2.pardoned.named", suspect, offense, incidentDay)
                            : Component.translatable("news.mcacrime.v2.pardoned.unnamed", offense, incidentDay);
                }
                yield Component.translatable("news.mcacrime.v2.closed", offense, incidentDay);
            }
            case "investigation_closed" -> Component.translatable("news.mcacrime.v2.investigation_closed",
                    offense, incidentDay);
            case "dead" -> suspect != null
                    ? Component.translatable("news.mcacrime.v2.dead.named", suspect, offense, incidentDay)
                    : Component.translatable("news.mcacrime.v2.dead.unnamed", offense, incidentDay);
            case "recovered" -> Component.translatable("news.mcacrime.v2.recovered", offense, incidentDay);
            default -> Component.translatable("news.mcacrime.v2.closed", offense, incidentDay);
        };
        return Component.empty().append(heading).append("\n").append(body);
    }

    @Nullable
    private static Component resolvePublishedSuspectComponent(@Nullable MinecraftServer server, CrimeNewsData.Fact fact) {
        UUID suspectId = fact.suspect();
        if (suspectId == null) {
            return null;
        }
        CrimeWorldData data = server == null ? null : CrimeWorldData.get(server);
        CrimeRecord record = data == null ? null : data.recordById(fact.caseId()).orElse(null);
        CaseMetadata meta = data == null ? null : data.store(CaseManagementStore.class).metadata(fact.caseId());
        if (meta != null && !meta.publiclyIdentified()) {
            return null;
        }
        SuspectDisclosurePolicy policy = suspectDisclosurePolicy();
        if (policy == SuspectDisclosurePolicy.SENTENCED_ONLY) {
            boolean sentenced = record != null && (record.sentenceId() != null
                    || record.resolution() == Resolution.SERVED
                    || record.resolution() == Resolution.FINED
                    || record.resolution() == Resolution.PARDONED
                    || record.resolution() == Resolution.DECEASED && record.settledSentence().isPresent());
            if (!sentenced) {
                return null;
            }
        } else if (policy == SuspectDisclosurePolicy.WARRANT_ONLY) {
            boolean warranted = data != null && data.warrant(suspectId) != null && data.warrant(suspectId).open();
            boolean activeArrest = record != null && (record.sentenceId() != null || record.resolution() == Resolution.SERVED);
            if (!warranted && !activeArrest) {
                return null;
            }
        }
        PublicNameAnonymization anon = publicNameAnonymization();
        if (anon == PublicNameAnonymization.ALL) {
            return Component.translatable("news.mcacrime.v2.redacted_suspect");
        }
        if (anon == PublicNameAnonymization.PLAYERS && server != null && PlayerIdentity.isKnownPlayer(server, suspectId)) {
            return Component.translatable("news.mcacrime.v2.redacted_suspect");
        }
        String name = "";
        if (meta != null && !meta.offenderNameSnapshot().isBlank()) {
            name = meta.offenderNameSnapshot();
        } else if (server != null) {
            name = CaseAttributionService.resolveDisplayName(server, null, suspectId);
        }
        if (name.isBlank()) {
            name = suspectId.toString().substring(0, 8);
        }
        return Component.literal(name);
    }

    private static Component resolvePublishedVictimComponent(@Nullable MinecraftServer server, CrimeNewsData.Fact fact) {
        if (!victimDisclosureEnabled() || server == null) {
            return Component.translatable("news.mcacrime.v2.unnamed_victim");
        }
        var data = CrimeWorldData.get(server);
        CaseMetadata meta = data.store(CaseManagementStore.class).metadata(fact.caseId());
        CrimeRecord record = data.recordById(fact.caseId()).orElse(null);
        String victimName = meta == null ? "" : meta.victimNameSnapshot();
        if (victimName.isBlank()) {
            return Component.translatable("news.mcacrime.v2.unnamed_victim");
        }
        PublicNameAnonymization anon = publicNameAnonymization();
        UUID victimId = record == null ? null : record.victim();
        if (anon == PublicNameAnonymization.ALL
                || (anon == PublicNameAnonymization.PLAYERS && victimId != null && PlayerIdentity.isKnownPlayer(server, victimId))) {
            return Component.translatable("news.mcacrime.v2.unnamed_victim");
        }
        return Component.literal(victimName);
    }

    private static Component resolvePublishedFacilityComponent(CrimeNewsData.Fact fact) {
        if (showJailLocation() && !fact.facilityName().isBlank()) {
            return Component.literal(fact.facilityName());
        }
        return Component.translatable("news.mcacrime.v2.cell_generic");
    }

    private static Component offenseComponent(String offenseId) {
        if (offenseId == null || offenseId.isBlank()) {
            return Component.translatable("news.mcacrime.v2.offense.unknown");
        }
        ResourceLocation rl = ResourceLocation.tryParse(offenseId);
        if (rl != null) {
            return Component.translatableWithFallback(dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.translationKey(rl),
                            dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.display(rl));
        }
        return Component.literal(offenseId);
    }

    private static void publishToKnownPersonalAudience(MinecraftServer server,
                                                       CrimeWorldData data,
                                                       CrimeRecord record,
                                                       CaseMetadata meta,
                                                       @Nullable UUID pubSuspect,
                                                       String community,
                                                       String kind,
                                                       long now,
                                                       String facility,
                                                       long metric,
                                                       String detail,
                                                       boolean urgent,
                                                       boolean includeVictim) {
        Set<UUID> personalRecipients = new HashSet<>();
        for (CrimeReport report : data.reportsForIncident(record.id())) {
            if (server.getPlayerList().getPlayer(report.reporterId()) != null) {
                personalRecipients.add(report.reporterId());
            }
        }
        data.news().facts.values().stream()
                .filter(f -> f.caseId().equals(record.id()) && f.recipient() != null && !"recovered".equals(f.kind()))
                .forEach(f -> personalRecipients.add(f.recipient()));
        if (includeVictim && record.victim() != null && server.getPlayerList().getPlayer(record.victim()) != null) {
            personalRecipients.add(record.victim());
        }
        for (UUID recipient : personalRecipients) {
            if (server.getPlayerList().getPlayer(recipient) != null || data.news().subscriptions.containsKey(recipient)) {
                data.news().subscribe(recipient, now);
                data.news().publishDetailed(record.id(), pubSuspect, recipient, community, kind, now,
                        meta.caseNumber(), record.type().toString(), facility, meta.landmarkHint(),
                        record.timeCommitted(), metric, detail, urgent);
            }
        }
    }

    private static boolean shouldPublishPublicly(CrimeWorldData data, CrimeRecord record, CaseMetadata meta) {
        if (meta != null && meta.publiclyIdentified()) {
            return true;
        }
        if (!data.reportsForIncident(record.id()).isEmpty()) {
            return true;
        }
        return wasAlreadyPublishedOrReported(data, record.id());
    }

    private static boolean wasOrIsPublic(CrimeWorldData data, CrimeRecord record, CaseMetadata meta) {
        return wasAlreadyPublishedOrReported(data, record.id()) || shouldPublishPublicly(data, record, meta);
    }

    private static boolean wasAlreadyPublishedOrReported(CrimeWorldData data, UUID caseId) {
        if (!data.reportsForIncident(caseId).isEmpty()) {
            return true;
        }
        return data.news().facts.values().stream().anyMatch(f -> f.caseId().equals(caseId) && f.recipient() == null);
    }

    private static String communityOf(CrimeRecord record, CaseMetadata meta) {
        if (record.community() != null) {
            return record.community().toString();
        }
        if (meta != null && !CaseMetadata.WILDERNESS_SCOPE.equals(meta.scopeKey())) {
            return meta.scopeKey();
        }
        return "";
    }

    private static String formatCurrencyText(long amount) {
        long clamped = Math.max(0L, amount);
        try {
            return Currencies.active().format(clamped).getString();
        } catch (IllegalStateException | NullPointerException ignored) {
            return Long.toString(clamped);
        }
    }

    private static Component formatCurrencyComponent(CrimeNewsData.Fact fact) {
        if (fact.metric() > 0L) {
            try {
                return Currencies.active().format(fact.metric());
            } catch (IllegalStateException | NullPointerException ignored) {
            }
        }
        if (!fact.detail().isEmpty()) {
            return Component.literal(fact.detail());
        }
        return fact.metric() > 0L ? Component.literal(Long.toString(fact.metric())) : Component.literal("--");
    }

    private static String resolveFacilityName(@Nullable MinecraftServer server, @Nullable BlockPos anchor,
                                              @Nullable ResourceLocation dim) {
        if (server == null || anchor == null || dim == null || !showJailLocation()) {
            return "";
        }
        return PermanentJails.jailContainingSlot(server, dim, anchor)
                .filter(jail -> jail.state() == PermanentJail.State.ACTIVE)
                .map(PermanentJail::name)
                .filter(name -> name != null && !name.isBlank())
                .orElse("");
    }

    private static boolean newsActive(@Nullable MinecraftServer server) {
        return server != null && ServerMutationGate.allows(server) && CrimeWorldSettings.resolve(server).crimeNews();
    }

    private static SuspectDisclosurePolicy suspectDisclosurePolicy() {
        try {
            return McaCrimeConfig.COMMON.newsSuspectDisclosure.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return SuspectDisclosurePolicy.PUBLICLY_IDENTIFIED;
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

    private static boolean urgentEscapeBypass() {
        try {
            return McaCrimeConfig.COMMON.newsUrgentEscapeBypass.get();
        } catch (IllegalStateException | NullPointerException ignored) {
            return true;
        }
    }

    public static int preference(ServerPlayer player, boolean enabled) {
        if (!ServerMutationGate.allows(player.getServer())) {
            return 0;
        }
        var data = CrimeWorldData.get(player.getServer());
        data.news().preference(player.getUUID(), enabled, player.getServer().overworld().getGameTime());
        data.setDirty();
        return status(player);
    }

    public static int setCategory(ServerPlayer player, String categoryName, boolean enabled) {
        if (!ServerMutationGate.allows(player.getServer())) {
            return 0;
        }
        int bit = switch (categoryName.toLowerCase(Locale.ROOT)) {
            case "reports" -> CrimeNewsData.CAT_REPORTS;
            case "arrests" -> CrimeNewsData.CAT_ARRESTS;
            case "escapes" -> CrimeNewsData.CAT_ESCAPES;
            case "outcomes" -> CrimeNewsData.CAT_OUTCOMES;
            default -> 0;
        };
        if (bit == 0) {
            return 0;
        }
        var data = CrimeWorldData.get(player.getServer());
        data.news().setCategory(player.getUUID(), bit, enabled, player.getServer().overworld().getGameTime());
        data.setDirty();
        return status(player);
    }

    public static void updatePreferences(ServerPlayer player, boolean enabled, int mask) {
        if (player == null || !ServerMutationGate.allows(player.getServer())) {
            return;
        }
        var data = CrimeWorldData.get(player.getServer());
        data.news().setPreferences(player.getUUID(), enabled, mask, player.getServer().overworld().getGameTime());
        data.setDirty();
    }

    public static int status(ServerPlayer player) {
        var news = CrimeWorldData.get(player.getServer()).news();
        var sub = news.subscriptions.get(player.getUUID());
        if (sub == null && news.subscriptions.size() >= CrimeNewsData.MAX_SUBSCRIBERS) {
            player.sendSystemMessage(Component.translatable("news.mcacrime.capacity"));
            return 0;
        }
        player.sendSystemMessage(Component.translatable("news.mcacrime.status", sub == null || sub.enabled,
                CrimeWorldSettings.resolve(player.getServer()).crimeNews(), McaMailBridge.status()));
        int mask = sub == null ? CrimeNewsData.CAT_ALL : sub.categories;
        player.sendSystemMessage(Component.translatable("news.mcacrime.categories",
                (mask & CrimeNewsData.CAT_REPORTS) != 0,
                (mask & CrimeNewsData.CAT_ARRESTS) != 0,
                (mask & CrimeNewsData.CAT_ESCAPES) != 0,
                (mask & CrimeNewsData.CAT_OUTCOMES) != 0));
        return 1;
    }
}
