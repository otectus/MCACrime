package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Owns truthful {@link CaseMetadata} creation and monotonic public-attribution progression (0.9.7).
 *
 * <p>Core invariant: {@link CrimeRecord#offender()} always remains the server-authoritative culprit,
 * while {@link CaseMetadata#attribution()} governs what the watch, village news, and non-admin UI
 * are allowed to know or publish.
 */
public final class CaseAttributionService {

    private CaseAttributionService() {
    }

    /** Derives truthful initial attribution when a crime record is committed. */
    public static CaseMetadata.Attribution initialAttributionForCommit(CrimeRecord record) {
        if (record == null) {
            return CaseMetadata.Attribution.UNIDENTIFIED;
        }
        String detection = record.context().getOrDefault(CrimeContext.DETECTION, "");
        if ("jailbreak".equals(detection) || "cuff_escape".equals(detection) || "command".equals(detection)
                || "custody".equals(detection) || "guard_arrest".equals(detection)
                || "npc_snapshot".equals(detection) || record.sentenceId() != null
                || record.settledSentence().isPresent()) {
            return CaseMetadata.Attribution.PUBLICLY_IDENTIFIED;
        }
        boolean masked = "true".equalsIgnoreCase(record.context().get(CrimeContext.MASKED));
        if (!masked && record.witnessed()) {
            return CaseMetadata.Attribution.PUBLICLY_IDENTIFIED;
        }
        return CaseMetadata.Attribution.UNIDENTIFIED;
    }

    /** Ensures metadata exists when a case enters the ledger, capturing safe name/landmark snapshots. */
    public static CaseMetadata ensureOnCommit(@Nullable MinecraftServer server,
                                              CrimeRecord record,
                                              @Nullable Entity offender,
                                              @Nullable Entity victim,
                                              @Nullable String landmarkHint,
                                              @Nullable CaseMetadata.Attribution explicit) {
        CrimeWorldData data = server == null ? null : CrimeWorldData.get(server);
        CaseMetadata.Attribution initial = explicit != null ? explicit : initialAttributionForCommit(record);
        String offenderSnap = resolveDisplayName(server, offender, record.offender());
        String victimSnap = resolveDisplayName(server, victim, record.victim());
        if (victimSnap.isEmpty()) {
            victimSnap = record.context().getOrDefault(CrimeContext.VICTIM_NAME, "");
        }
        String landmark = landmarkHint != null && !landmarkHint.isBlank()
                ? landmarkHint : formatBlockHint(record);
        if (data == null || !ServerMutationGate.allows(data)) {
            return new CaseMetadata(record.id(), 1, CaseManagementStore.scopeKeyOf(record.community()),
                    initial, initial.ordinal() >= CaseMetadata.Attribution.IDENTIFIED_INTERNAL.ordinal()
                            ? Math.max(0L, record.timeCommitted()) : 0L,
                    offenderSnap, victimSnap, landmark, false, false, 0L, 0L, 0L, false, 0);
        }
        CaseManagementStore store = data.store(CaseManagementStore.class);
        long now = server.overworld() == null ? record.timeCommitted() : server.overworld().getGameTime();
        CaseMetadata meta = store.ensureMetadata(record, offenderSnap, victimSnap, landmark, initial, now);
        CaseMetadata updated = meta.withSnapshots(offenderSnap, victimSnap, landmark);
        if (initial.ordinal() > updated.attribution().ordinal()) {
            updated = updated.withAttribution(initial, now, offenderSnap);
        }
        if (updated != meta) {
            store.putMetadata(updated);
        }
        return updated;
    }

    /**
     * Progresses case attribution monotonically from a filed {@link CrimeReport}.
     *
     * @return {@code true} only if this report transitioned the case into {@link CaseMetadata.Attribution#PUBLICLY_IDENTIFIED}
     */
    public static boolean promoteFromReport(@Nullable MinecraftServer server,
                                            @Nullable CrimeReport report,
                                            double arrestThreshold) {
        if (server == null || report == null || !ServerMutationGate.allows(server)) {
            return false;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(report.incidentId()).orElse(null);
        if (record == null) {
            return false;
        }
        CaseManagementStore store = data.store(CaseManagementStore.class);
        CaseMetadata current = ensureOnCommit(server, record, null, null, null, null);
        if (report.suspectId() == null) {
            return false;
        }
        CaseMetadata.Attribution target = CaseMetadata.Attribution.UNIDENTIFIED;
        if (report.suspectId().equals(record.offender())
                && (report.supportsArrest(arrestThreshold) || report.authoritative())) {
            target = CaseMetadata.Attribution.PUBLICLY_IDENTIFIED;
        } else if (report.confidence() > 0.0F) {
            target = CaseMetadata.Attribution.LEAD_ONLY;
        }
        if (target.ordinal() <= current.attribution().ordinal()) {
            return false;
        }
        String offenderName = target == CaseMetadata.Attribution.PUBLICLY_IDENTIFIED
                ? resolveDisplayName(server, null, record.offender()) : "";
        long now = server.overworld().getGameTime();
        CaseMetadata next = current.withAttribution(target, now, offenderName);
        boolean wasPublic = current.publiclyIdentified();
        store.putMetadata(next);
        if (!wasPublic && next.publiclyIdentified()) {
            McaCrime.LOGGER.debug("Case {} promoted to PUBLICLY_IDENTIFIED from report {}", record.id(), report.reportId());
            dev.otectus.mcacrime.news.CrimeNewsService.onSuspectIdentified(server, record.id(), now);
            dev.otectus.mcacrime.network.CrimeNetwork.broadcastCaseInvalidated(server, store.worldCaseRevision());
            return true;
        }
        return false;
    }

    /** Monotonically upgrades attribution (e.g. from guard arrest, interview, or property recovery). */
    public static boolean promote(@Nullable MinecraftServer server,
                                  @Nullable UUID caseId,
                                  CaseMetadata.Attribution target,
                                  @Nullable String offenderName,
                                  long now) {
        if (server == null || caseId == null || target == null || !ServerMutationGate.allows(server)) {
            return false;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CrimeRecord record = data.recordById(caseId).orElse(null);
        if (record == null) {
            return false;
        }
        CaseManagementStore store = data.store(CaseManagementStore.class);
        CaseMetadata current = ensureOnCommit(server, record, null, null, null, null);
        if (target.ordinal() <= current.attribution().ordinal()) {
            return false;
        }
        String snap = (offenderName != null && !offenderName.isBlank())
                ? offenderName : resolveDisplayName(server, null, record.offender());
        boolean wasPublic = current.publiclyIdentified();
        store.putMetadata(current.withAttribution(target, now, snap));
        if (!wasPublic && target == CaseMetadata.Attribution.PUBLICLY_IDENTIFIED) {
            dev.otectus.mcacrime.news.CrimeNewsService.onSuspectIdentified(server, record.id(), now);
            dev.otectus.mcacrime.network.CrimeNetwork.broadcastCaseInvalidated(server, store.worldCaseRevision());
            return true;
        }
        return false;
    }

    /**
     * When a masked offender is publicly unmasked in front of witnesses, upgrade their open masked cases
     * to {@link CaseMetadata.Attribution#PUBLICLY_IDENTIFIED}.
     */
    public static List<UUID> resolveMaskUnmask(@Nullable MinecraftServer server, @Nullable UUID offenderId, long now) {
        if (server == null || offenderId == null || !ServerMutationGate.allows(server)) {
            return List.of();
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        CaseManagementStore store = data.store(CaseManagementStore.class);
        String name = resolveDisplayName(server, null, offenderId);
        List<UUID> promoted = new ArrayList<>();
        for (CrimeRecord record : data.actionableFor(offenderId)) {
            if (!"true".equalsIgnoreCase(record.context().get(CrimeContext.MASKED))) {
                continue;
            }
            CaseMetadata meta = ensureOnCommit(server, record, null, null, null, null);
            if (meta.attribution().ordinal() < CaseMetadata.Attribution.PUBLICLY_IDENTIFIED.ordinal()) {
                store.putMetadata(meta.withAttribution(CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, now, name));
                promoted.add(record.id());
            }
        }
        ServerPlayer player = server.getPlayerList().getPlayer(offenderId);
        if (player != null) {
            double threshold = 0.6D;
            try {
                threshold = McaCrimeConfig.COMMON.reportConfidenceThreshold.get();
            } catch (IllegalStateException ignored) {
            }
            // Clear stale masked incident attribution notes cleanly
            PlayerCrimeData pData = CrimeCapabilities.get(player).orElse(null);
            if (pData != null && !promoted.isEmpty()) {
                for (var entry : pData.getPendingMaskedHeat()) {
                    try {
                        UUID id = UUID.fromString(entry.incidentId());
                        if (!promoted.contains(id) && data.recordById(id).map(CrimeRecord::actionable).orElse(false)) {
                            CaseMetadata meta = store.metadata(id);
                            if (meta != null && meta.attribution().ordinal() < CaseMetadata.Attribution.PUBLICLY_IDENTIFIED.ordinal()) {
                                store.putMetadata(meta.withAttribution(CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, now, name));
                                promoted.add(id);
                            }
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }
        if (!promoted.isEmpty()) {
            for (UUID id : promoted) {
                dev.otectus.mcacrime.news.CrimeNewsService.onSuspectIdentified(server, id, now);
            }
            dev.otectus.mcacrime.network.CrimeNetwork.broadcastCaseInvalidated(server, store.worldCaseRevision());
        }
        return promoted;
    }

    public static String resolveDisplayName(@Nullable MinecraftServer server,
                                            @Nullable Entity directEntity,
                                            @Nullable UUID entityId) {
        if (directEntity != null) {
            if (directEntity instanceof ServerPlayer sp) {
                return sp.getGameProfile().getName();
            }
            if (directEntity instanceof LivingEntity le) {
                String mcaName = McaCompat.getVillagerDisplayName(le).getString();
                if (mcaName != null && !mcaName.isBlank()) {
                    return mcaName;
                }
            }
            return directEntity.getDisplayName().getString();
        }
        if (server == null || entityId == null) {
            return "";
        }
        ServerPlayer online = server.getPlayerList().getPlayer(entityId);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            Entity loaded = lvl.getEntity(entityId);
            if (loaded != null) {
                return resolveDisplayName(server, loaded, entityId);
            }
        }
        if (server.getProfileCache() != null) {
            var prof = server.getProfileCache().get(entityId);
            if (prof.isPresent()) {
                return prof.get().getName();
            }
        }
        return "";
    }

    private static String formatBlockHint(CrimeRecord record) {
        String raw = record.context().get(CrimeContext.INCIDENT_POSITION);
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] parts = raw.split(",");
        if (parts.length != 3) {
            return "";
        }
        try {
            BlockPos pos = new BlockPos(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
            return pos.getX() + ", " + pos.getZ();
        } catch (NumberFormatException ignored) {
            return "";
        }
    }
}
