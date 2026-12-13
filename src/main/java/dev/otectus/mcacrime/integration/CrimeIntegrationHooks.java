package dev.otectus.mcacrime.integration;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeRecordView;
import dev.otectus.mcacrime.compat.CrimeIncidentMapping;
import dev.otectus.mcacrime.compat.ReputationBridge;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeResolutionEntry;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.Optional;
import java.util.UUID;

/**
 * Where the Crime side hands work to the integration layer.
 *
 * <p>Always loadable, and it names no companion type. The services call these methods right after
 * committing their own change; what actually happens is that an entry goes into the outbox in the
 * same dirty cycle. Nothing here talks to another mod — the pump does that, later, and can retry.
 *
 * <h2>Why the enqueue is unconditional</h2>
 *
 * <p>An operation is queued whenever the crime <em>maps</em> to a civic incident, regardless of
 * whether the companion is currently reachable. A player who uninstalls MCA: Reputation for one boot
 * and puts it back should find their village remembers what happened in between; dropping the work at
 * enqueue time would silently lose it. The pump refuses to deliver while the bridge is down, and the
 * queue is bounded, so the cost of being generous here is a capped list rather than divergent truth.
 */
public final class CrimeIntegrationHooks {

    private CrimeIntegrationHooks() {
    }

    /**
     * Whether the companion mod is going to record this deed canonically, and therefore whether the
     * local village-standing penalty should be skipped.
     *
     * <p><b>Deliberately predictive rather than observed.</b> {@code RelationshipConsequences} is a
     * listener on {@code CrimeCommittedEvent}, and the event is posted before this class has queued
     * anything, so asking "was an operation enqueued?" would always answer no. Being a pure function
     * of config, mapping, and bridge health makes the answer independent of listener order — and
     * testable without a server.
     *
     * <p>The compensating case is handled at the other end: when an operation dead-letters, the pump
     * applies the local penalty after all, so a deed that never reached the companion still costs the
     * player standing somewhere.
     */
    public static boolean willRecordCanonically(MinecraftServer server, ResourceLocation crimeType) {
        return willRecordCanonically(crimeType,
                McaCrimeConfig.COMMON.enableReputation.get(),
                McaCrimeConfig.COMMON.suppressLocalVillagePenalty.get(),
                ReputationBridge.isAvailable(),
                ReputationBridge.holdsAuthority(),
                ReputationBridge.acceptsWrites(),
                McaCrimeConfig.COMMON.replayPendingOperations.get());
    }

    /** The pure form, so the suppression rule can be tested at every combination. */
    public static boolean willRecordCanonically(ResourceLocation crimeType, boolean integrationEnabled,
                                                boolean suppressLocalPenalty, boolean bridgeAvailable,
                                                boolean holdsAuthority) {
        if (!integrationEnabled || !suppressLocalPenalty || !bridgeAvailable) {
            return false;
        }
        if (CrimeIncidentMapping.incidentFor(crimeType).isEmpty()) {
            return false;
        }
        // For the two deeds MCA: Reputation detects natively, holding authority is what decides who
        // records them. Without the claim its own detector is still running, so we must not also
        // record — and must not suppress our local penalty on the strength of a write we will not make.
        return !CrimeIncidentMapping.overlapsNativeDetection(crimeType) || holdsAuthority;
    }

    /**
     * Pure form including companion write-readiness and pump status: if MCA: Reputation refuses
     * {@code mcacrime:*} writes or the delivery pump is disabled, local penalties must not be suppressed.
     */
    public static boolean willRecordCanonically(ResourceLocation crimeType, boolean integrationEnabled,
                                                boolean suppressLocalPenalty, boolean bridgeAvailable,
                                                boolean holdsAuthority, boolean companionAcceptsWrites,
                                                boolean deliveryPumpEnabled) {
        return companionAcceptsWrites && deliveryPumpEnabled
                && willRecordCanonically(crimeType, integrationEnabled, suppressLocalPenalty,
                bridgeAvailable, holdsAuthority);
    }

    /**
     * Queues the civic incident and settlement reaction for a freshly committed case.
     *
     * @return true when a Reputation operation was queued
     */
    public static boolean onCommitted(MinecraftServer server, CrimeRecordView view) {
        if (server == null || view == null || !isPlayerAttributed(view)) {
            return false;
        }
        // Personal records become public only after identified information reaches an authority.
        if (dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(server).observations()
                && !"jailbreak".equals(view.context().get("detection")) && !"command".equals(view.context().get("detection"))
                && CrimeWorldData.get(server).reportsAgainst(view.offenderId()).stream().noneMatch(report ->
                        report.incidentId().equals(view.id()) && report.supportsArrest(McaCrimeConfig.COMMON.reportConfidenceThreshold.get()))) {
            return false;
        }
        Optional<ResourceLocation> incident = CrimeIncidentMapping.incidentFor(view.crimeType());
        if (incident.isEmpty() || view.community().isEmpty()) {
            // No civic meaning, or no community to record it against. A crime in the wilderness is
            // still a crime; it just is not anybody's business.
            return false;
        }
        // Settlement reactions and Chronicle gap-fills depend only on the crime becoming public in
        // a community, never on whether MCA: Reputation is enabled or holding authority (BUG-004).
        TownsteadReactions.onPublicIncident(server, view);

        if (!McaCrimeConfig.COMMON.enableReputation.get()) {
            return false;
        }
        if (CrimeIncidentMapping.overlapsNativeDetection(view.crimeType())
                && !ReputationBridge.holdsAuthority()) {
            // MCA: Reputation is still detecting this deed itself. Queuing it would produce a second
            // incident for one swing the moment the bridge came up.
            return false;
        }

        CompoundTag payload = new CompoundTag();
        payload.putString(IntegrationTargets.PAYLOAD_INCIDENT_TYPE, incident.get().toString());
        payload.putString(IntegrationTargets.PAYLOAD_DEDUPE_KEY, dedupeKeyFor(view.id()));
        // The time the deed happened, not the time we get around to delivering it. A replayed
        // operation must not tell the village a year-old murder just occurred.
        payload.putLong(IntegrationTargets.PAYLOAD_GAME_TIME, view.committedGameTime());
        payload.put(IntegrationTargets.PAYLOAD_COMMUNITY, view.community().get().save());

        boolean queued = enqueue(server, CrimeIntegrationOperation.create(UUID.randomUUID(),
                IntegrationTargets.REPUTATION_RECORD_INCIDENT, view.offenderId(), view.id(),
                IntegrationTargets.ACTION_CREATE, payload, view.committedGameTime()));
        if (!queued && willRecordCanonically(server, view.crimeType())) {
            dev.otectus.mcacrime.relationship.RelationshipConsequences
                    .applyDeferredVillagePenalty(server, view.id());
        }
        return queued;
    }

    /**
     * Records civic goodwill for a hostage/captive rescue, routing to MCA: Reputation when active
     * and falling back to once-per-episode local standing otherwise (INC-001).
     */
    public static void onCaptiveRescued(@javax.annotation.Nullable MinecraftServer server,
                                        @javax.annotation.Nullable net.minecraft.server.level.ServerPlayer rescuer,
                                        @javax.annotation.Nullable net.minecraft.world.entity.LivingEntity rescued,
                                        @javax.annotation.Nullable UUID custodyId) {
        if (server == null || rescuer == null || rescued == null
                || !(rescued.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return;
        }
        Optional<dev.otectus.mcacrime.api.model.CrimeCommunityKey> community =
                dev.otectus.mcacrime.detect.CrimeCommunityResolver.resolve(rescued, level);
        if (community.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        UUID episodeId = custodyId != null ? custodyId
                : UUID.nameUUIDFromBytes(("rescue:" + rescuer.getUUID() + ":" + rescued.getUUID() + ":" + now)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        UUID receiptKey = UUID.nameUUIDFromBytes(("rescue_standing:" + episodeId + ":" + rescuer.getUUID())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));

        if (!McaCrimeConfig.COMMON.enableReputation.get()
                || !McaCrimeConfig.COMMON.replayPendingOperations.get()
                || !ReputationBridge.isAvailable()
                || !ReputationBridge.acceptsWrites()) {
            dev.otectus.mcacrime.relationship.RelationshipConsequences.applyRescueStandingOnce(
                    server, rescuer.getUUID(), community.get(), receiptKey);
            return;
        }

        java.util.Set<UUID> witnesses = new java.util.TreeSet<>();
        witnesses.add(rescued.getUUID());
        witnesses.addAll(dev.otectus.mcacrime.detect.WitnessChecker.resolve(level, rescuer, rescued).witnessIds());

        CompoundTag payload = new CompoundTag();
        payload.putString(IntegrationTargets.PAYLOAD_INCIDENT_TYPE, CrimeIncidentMapping.CAPTIVE_RESCUED.toString());
        payload.putString(IntegrationTargets.PAYLOAD_DEDUPE_KEY,
                "captive-rescued:" + episodeId + ":" + rescuer.getUUID());
        payload.putLong(IntegrationTargets.PAYLOAD_GAME_TIME, now);
        payload.put(IntegrationTargets.PAYLOAD_COMMUNITY, community.get().save());
        payload.putUUID(IntegrationTargets.PAYLOAD_SUBJECT_ID, rescued.getUUID());
        payload.putString(IntegrationTargets.PAYLOAD_SUBJECT_NAME,
                dev.otectus.mcacrime.compat.McaCompat.getVillagerDisplayName(rescued).getString());
        payload.putString(IntegrationTargets.PAYLOAD_SUBJECT_ROLE,
                dev.otectus.mcacrime.compat.McaCompat.isGuard(rescued) ? "guard" : "villager");
        net.minecraft.nbt.ListTag witnessList = new net.minecraft.nbt.ListTag();
        witnesses.forEach(id -> witnessList.add(net.minecraft.nbt.NbtUtils.createUUID(id)));
        payload.put(IntegrationTargets.PAYLOAD_WITNESSES, witnessList);
        payload.putUUID(IntegrationTargets.PAYLOAD_FALLBACK_KEY, receiptKey);

        UUID operationId = UUID.nameUUIDFromBytes(
                ("mcacrime:captive-rescued:" + episodeId + ":" + rescuer.getUUID())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (!enqueue(server, CrimeIntegrationOperation.create(operationId,
                IntegrationTargets.REPUTATION_RECORD_INCIDENT, rescuer.getUUID(), episodeId,
                IntegrationTargets.ACTION_POSITIVE_DEED, payload, now))) {
            dev.otectus.mcacrime.relationship.RelationshipConsequences.applyRescueStandingOnce(
                    server, rescuer.getUUID(), community.get(), receiptKey);
        }
    }

    /**
     * Queues the civic consequence of a case being settled.
     *
     * <p>Only dispositions that mean something civically produce work. Escaping custody deliberately
     * produces none: the village has not forgiven anything, and the incident must stay active.
     */
    public static void onResolved(MinecraftServer server, CrimeRecordView view, CrimeResolutionEntry entry) {
        if (server == null || view == null || entry == null
                || !McaCrimeConfig.COMMON.enableReputation.get()) {
            return;
        }
        if (view.community().isEmpty()) {
            return;
        }
        // A settlement can land before the create that files the incident it settles -- a fine paid in
        // the same tick as the crime, or any resolution while the companion was away. Dropping the work
        // there is what used to happen, and it left the village permanently accusing a player who had
        // already paid. So the operation is queued without an incident id when the create is still in
        // the queue, and the pump resolves the link at delivery time. What it must never do is pick
        // some other incident to settle instead.
        if (view.linkedReputationIncidentId().isEmpty()
                && !CrimeWorldData.get(server).hasPendingOperation(view.id(), IntegrationTargets.ACTION_CREATE)) {
            return;
        }
        Optional<String> status = CrimeIncidentMapping.statusFor(entry.resolution(),
                McaCrimeConfig.COMMON.fineResolutionStatus.get(),
                McaCrimeConfig.COMMON.servedResolutionStatus.get());
        if (status.isEmpty()) {
            return;
        }

        CompoundTag payload = new CompoundTag();
        view.linkedReputationIncidentId().ifPresent(incidentId ->
                payload.putUUID(IntegrationTargets.PAYLOAD_INCIDENT_ID, incidentId));
        payload.putString(IntegrationTargets.PAYLOAD_STATUS, status.get());
        payload.putString(IntegrationTargets.PAYLOAD_DEDUPE_KEY,
                resolutionDedupeKeyFor(view.id(), entry.revision()));
        payload.putLong(IntegrationTargets.PAYLOAD_GAME_TIME, entry.gameTime());
        payload.put(IntegrationTargets.PAYLOAD_COMMUNITY, view.community().get().save());

        enqueue(server, CrimeIntegrationOperation.create(UUID.randomUUID(),
                IntegrationTargets.REPUTATION_RESOLVE_INCIDENT, view.offenderId(), view.id(),
                IntegrationTargets.ACTION_RESOLVE, payload, entry.gameTime()));
    }

    /**
     * Whether this case names a player, and not a villager.
     *
     * <p>Both kinds of offender live in the same ledger on purpose — an NPC mugger is prosecuted by
     * the same machinery a player is — but only one of them has civic standing. The record stamps
     * {@code offender_kind} at commit time, and this reads it rather than probing the world for the
     * UUID: the entity may be dead, unloaded, or in another dimension by the time the outbox drains,
     * and "I could not find them" must never be allowed to read as "they were a player".
     */
    public static boolean isPlayerAttributed(CrimeRecordView view) {
        return view != null && !"npc".equals(view.context(CrimeContext.OFFENDER_KIND).orElse("player"));
    }

    /** The stable identity of a crime case as the companion mod sees it. */
    public static String dedupeKeyFor(UUID recordId) {
        return "crime:" + recordId;
    }

    /**
     * The stable identity of one resolution step. Includes the revision, so a case that is fined and
     * later corrected produces two distinguishable transactions rather than one that looks replayed.
     */
    public static String resolutionDedupeKeyFor(UUID recordId, long revision) {
        return "crime-resolution:" + recordId + ":" + revision;
    }

    private static boolean enqueue(MinecraftServer server, CrimeIntegrationOperation operation) {
        if (!CrimeWorldData.get(server).enqueueOperation(operation)) {
            McaCrime.LOGGER.warn("MCA: Crime — the integration outbox is full, so the civic record of crime {} "
                            + "was not queued. The crime itself is committed and unaffected. Check "
                            + "/crime debug integrations for a stuck delivery.",
                    operation.crimeRecordId());
            return false;
        }
        return true;
    }
}
