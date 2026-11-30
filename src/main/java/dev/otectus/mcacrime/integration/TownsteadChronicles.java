package dev.otectus.mcacrime.integration;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadChronicleRouting;
import dev.otectus.mcacrime.compat.TownsteadDiagnostics;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCA: Crime's own entries in Townstead's Chronicles: the public consequences no other bridge publishes,
 * delivered <b>at most once</b>.
 *
 * <h2>What is published, and by whom</h2>
 *
 * <p>{@link TownsteadChronicleRouting} decides, per family, whether MCA: Crime is the publisher at all.
 * Townstead's own bridge already records reports, custody, fines and warrants from MCA: Crime's events,
 * so MCA: Crime never publishes those. What it publishes, behind {@code townstead.chronicleConsequences}:
 * completed restitution, completed civic service, a prisoner moved into custody care, and — only when
 * MCA: Reputation is installed but not receiving MCA: Crime's deeds, which is the one case Townstead's
 * bridge leaves uncovered — a publicly known, witnessed, unmasked player deed.
 *
 * <h2>Why at most once, and how</h2>
 *
 * <p>Townstead's {@code ChroniclesApi.emit} takes no idempotency key. A crash between "Townstead wrote the
 * story" and "MCA: Crime saved that it was delivered" would replay it, so exactly-once is impossible and
 * is not claimed. At-most-once is achieved instead with a two-phase claim that needs no forced save:
 *
 * <ol>
 *   <li>A due operation whose actor is present is <em>claimed</em>: a flag goes into its persisted
 *       payload, and the world-data save epoch is remembered.</li>
 *   <li>It is emitted only once the save epoch has moved past that point, i.e. once the claim is on
 *       disk. The one-shot receipt is written first, then the story.</li>
 *   <li>An operation found claimed on load, with no claim from this session, may already have been
 *       emitted before a crash, so it is dropped. A clean stop releases unemitted claims instead, so a
 *       restart costs nothing.</li>
 * </ol>
 *
 * <p>So a crash can lose a story, never repeat one. Legal state never depends on it: everything here is
 * narrative, recorded after the legal effect already committed.
 *
 * <h2>Bounds</h2>
 *
 * <p>The actor must be loaded to be named (Townstead's emit takes a living actor), so an operation for
 * an offline subject waits, with backoff, for at most {@link #TTL_TICKS}, and the queue is capped at
 * {@link #MAX_PENDING}. Nothing here loads a chunk.
 */
public final class TownsteadChronicles {

    public static final String KEY_RESTITUTION = "mcacrime:restitution_completed";
    public static final String KEY_CIVIC_SERVICE = "mcacrime:civic_service_completed";
    public static final String KEY_CUSTODY_CARE = "mcacrime:custody_care";
    public static final String KEY_DEED = "mcacrime:deed";

    /** How long an operation may wait for its actor to be present: one hour of game time. */
    public static final long TTL_TICKS = 72_000L;

    /** The most chronicle operations that may be queued at once. */
    public static final int MAX_PENDING = 256;

    private static final String NAMESPACE = "mcacrime:townstead-chronicle:";
    private static final String P_FAMILY = "family";
    private static final String P_TRIGGER = "trigger";
    private static final String P_ACTOR = "actor";
    private static final String P_OTHER = "other";
    private static final String P_MAGNITUDE = "magnitude";
    private static final String P_PARAMS = "params";
    private static final String P_CLAIMED = "claimed";

    /** operation id -> the save epoch at which this session claimed it. Memory-only on purpose. */
    private static final Map<UUID, Long> CLAIMS = new ConcurrentHashMap<>();

    private TownsteadChronicles() {
    }

    /** Whether MCA: Crime is the publisher of {@code family} right now; the same test {@link #enqueue} makes. */
    public static boolean publishes(@Nullable MinecraftServer server, TownsteadChronicleRouting.Family family) {
        return server != null && family != null
                && TownsteadChronicleRouting.crimePublishes(family, TownsteadDiagnostics.chronicleFacts(server));
    }

    /**
     * Queues one consequence, if MCA: Crime is its publisher right now.
     *
     * @param subjectKey what this is about, stable across replays (a contract id, a receipt id, a case
     *                   id); half of the operation id, so the same consequence can never be queued twice
     */
    public static boolean enqueue(@Nullable MinecraftServer server, TownsteadChronicleRouting.Family family,
                                  @Nullable UUID actor, @Nullable UUID other, String triggerKey, float magnitude,
                                  Map<String, String> params, Object subjectKey, @Nullable UUID caseId) {
        if (server == null || actor == null || subjectKey == null || triggerKey == null) {
            return false;
        }
        if (!TownsteadChronicleRouting.crimePublishes(family, TownsteadDiagnostics.chronicleFacts(server))) {
            return false;
        }
        UUID operationId = operationIdFor(family, subjectKey);
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.hasOneShotReceipt(operationId)) {
            return false;
        }
        if (data.pendingOperations(IntegrationTargets.TOWNSTEAD_CHRONICLE).size() >= MAX_PENDING) {
            McaCrime.LOGGER.debug("MCA: Crime — the chronicle queue is full; not recording {} for {}",
                    triggerKey, subjectKey);
            return false;
        }
        CompoundTag payload = new CompoundTag();
        payload.putString(P_FAMILY, family.name());
        payload.putString(P_TRIGGER, triggerKey);
        payload.putUUID(P_ACTOR, actor);
        if (other != null) {
            payload.putUUID(P_OTHER, other);
        }
        payload.putFloat(P_MAGNITUDE, magnitude);
        CompoundTag tags = new CompoundTag();
        params.forEach((key, value) -> {
            if (key != null && value != null) {
                tags.putString(key, value);
            }
        });
        payload.put(P_PARAMS, tags);
        long now = server.overworld().getGameTime();
        return data.enqueueOperation(CrimeIntegrationOperation.create(operationId,
                IntegrationTargets.TOWNSTEAD_CHRONICLE, actor, caseId, IntegrationTargets.ACTION_EMIT, payload, now));
    }

    /** The operation id for one consequence. Deterministic, so the same consequence names one operation. */
    public static UUID operationIdFor(TownsteadChronicleRouting.Family family, Object subjectKey) {
        return UUID.nameUUIDFromBytes((NAMESPACE + family.name() + ":" + subjectKey)
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * One delivery pass. Returns {@link DeliveryOutcome#AWAITING_LINK} while a claim waits to become
     * durable, {@link DeliveryOutcome#UNAVAILABLE} while the actor or the capability is absent,
     * {@link DeliveryOutcome#INVALID} for anything that must be dropped, and
     * {@link DeliveryOutcome#SUCCESS} once the single emit has been made.
     */
    /** What one pass does with one operation; the whole at-most-once protocol, as a pure function. */
    public enum Step {
        /** Never emit: expired, already received, or claimed by an earlier session that may have emitted. */
        DROP,
        /** The actor or the capability is absent; wait, with backoff, until the TTL. */
        WAIT,
        /** Present and unclaimed: claim it now, emit only once the claim is on disk. */
        CLAIM,
        /** Claimed this session, but no save has completed since. */
        WAIT_DURABLE,
        /** Claimed and durable: write the receipt and emit, once. */
        EMIT
    }

    /**
     * @param claimedOnDisk   the persisted payload carries the claim flag
     * @param claimedAtEpoch  the save epoch this session claimed it at, or null when it has not
     * @param saveEpoch       the world data's save epoch now
     * @param expired         older than {@link #TTL_TICKS}
     * @param received        a one-shot receipt already exists for it
     * @param ready           the emit capability is bound and the actor is loaded
     */
    public static Step step(boolean claimedOnDisk, @Nullable Long claimedAtEpoch, long saveEpoch, boolean expired,
                            boolean received, boolean ready) {
        if (claimedOnDisk && claimedAtEpoch == null) {
            return Step.DROP;
        }
        if (expired || received) {
            return Step.DROP;
        }
        if (!ready) {
            return Step.WAIT;
        }
        if (claimedAtEpoch == null) {
            return Step.CLAIM;
        }
        return saveEpoch > claimedAtEpoch ? Step.EMIT : Step.WAIT_DURABLE;
    }

    static DeliveryOutcome deliver(MinecraftServer server, CrimeWorldData data, CrimeIntegrationOperation operation) {
        long now = server.overworld().getGameTime();
        CompoundTag payload = operation.payload();
        UUID id = operation.operationId();
        Long claimedAt = CLAIMS.get(id);
        LivingEntity actor = payload.hasUUID(P_ACTOR) ? loaded(server, payload.getUUID(P_ACTOR)) : null;
        boolean ready = TownsteadBridge.has(TownsteadCapability.CHRONICLE_EMIT) && actor != null
                && actor.level() instanceof ServerLevel;
        Step step = step(payload.getBoolean(P_CLAIMED), claimedAt, data.saveEpoch(),
                now - operation.createdGameTime() > TTL_TICKS, data.hasOneShotReceipt(id), ready);
        switch (step) {
            case DROP -> {
                return DeliveryOutcome.INVALID;
            }
            case WAIT -> {
                return DeliveryOutcome.UNAVAILABLE;
            }
            case CLAIM -> {
                CompoundTag claimed = payload.copy();
                claimed.putBoolean(P_CLAIMED, true);
                data.updateOperation(operation.withPayload(claimed));
                CLAIMS.put(id, data.saveEpoch());
                return DeliveryOutcome.AWAITING_LINK;
            }
            case WAIT_DURABLE -> {
                return DeliveryOutcome.AWAITING_LINK;
            }
            default -> {
                // EMIT, below.
            }
        }
        ServerLevel level = (ServerLevel) actor.level();
        // The claim is on disk. Receipt first, then the one emit, whatever it answers.
        data.recordOneShotReceipt(id);
        CLAIMS.remove(id);
        LivingEntity other = payload.hasUUID(P_OTHER) ? loaded(server, payload.getUUID(P_OTHER)) : null;
        Map<String, String> params = new LinkedHashMap<>();
        CompoundTag tags = payload.getCompound(P_PARAMS);
        for (String key : tags.getAllKeys()) {
            params.put(key, tags.getString(key));
        }
        TownsteadQueryResult<OptionalLong> result = TownsteadBridge.emitChronicle(level, actor, other,
                payload.getString(P_TRIGGER), payload.getFloat(P_MAGNITUDE), params);
        if (!result.isAvailable()) {
            McaCrime.LOGGER.debug("MCA: Crime — Townstead did not record {} ({}); it will not be retried.",
                    payload.getString(P_TRIGGER), result.describe());
        }
        return DeliveryOutcome.SUCCESS;
    }

    /** What happens to a chronicle operation after one pass. Never retried past its TTL; never penalising. */
    static void record(CrimeWorldData data, CrimeIntegrationOperation operation, DeliveryOutcome outcome, long now) {
        // Back off from what is stored now, not from the copy this pass started with: the claim pass rewrote
        // the payload, and re-storing the older copy would erase the claim before it ever reached disk.
        CrimeIntegrationOperation stored = stored(data, operation);
        switch (outcome) {
            case SUCCESS -> data.updateOperation(stored.complete());
            case AWAITING_LINK -> data.updateOperation(stored.withAttempt(now + 20L, "awaiting a durable claim"));
            case UNAVAILABLE -> data.updateOperation(stored.withAttempt(DeliveryPolicy.nextAttemptTime(
                    Math.min(stored.attempts(), 6), now, 200L, 6_000L), "actor or capability absent"));
            default -> {
                CLAIMS.remove(operation.operationId());
                data.discardOperation(operation.operationId());
            }
        }
    }

    /** The outbox's current version of {@code operation}, or {@code operation} itself once it has left. */
    private static CrimeIntegrationOperation stored(CrimeWorldData data, CrimeIntegrationOperation operation) {
        for (CrimeIntegrationOperation candidate : data.pendingOperations(IntegrationTargets.TOWNSTEAD_CHRONICLE)) {
            if (candidate.operationId().equals(operation.operationId())) {
                return candidate;
            }
        }
        return operation;
    }

    /**
     * Server stop: a claim this session made and never emitted is released, so the next session claims it
     * again instead of dropping it. Only a crash leaves a claim behind, and only a crash loses a story.
     */
    public static void releaseUnemittedClaims(@Nullable MinecraftServer server) {
        if (server == null) {
            CLAIMS.clear();
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        for (CrimeIntegrationOperation operation : data.pendingOperations(IntegrationTargets.TOWNSTEAD_CHRONICLE)) {
            if (CLAIMS.containsKey(operation.operationId()) && operation.payload().getBoolean(P_CLAIMED)) {
                CompoundTag released = operation.payload().copy();
                released.remove(P_CLAIMED);
                data.updateOperation(operation.withPayload(released));
            }
        }
        CLAIMS.clear();
    }

    @Nullable
    private static LivingEntity loaded(MinecraftServer server, UUID id) {
        var player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return player;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity instanceof LivingEntity living && living.isAlive()) {
                return living;
            }
        }
        return null;
    }
}
