package dev.otectus.mcacrime.api;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.api.result.CrimeMutationStatus;
import dev.otectus.mcacrime.decree.Decree;
import dev.otectus.mcacrime.decree.ExternalWarrantLedger;
import dev.otectus.mcacrime.decree.ExternalWarrants;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * The fiscal-enforcement contract (version {@value #CONTRACT_VERSION}, MCA: Crime 0.8.2) through which a civil authority
 * such as MCA: Kingdoms asks Crime's guards to bring in a debtor, without ever writing Crime's wanted, case or jail state
 * itself.
 *
 * <ul>
 *   <li><b>Authority.</b> The authority registers its namespace with a {@code lawful(warrant, village)} answer. A warrant
 *   is enforced in a village only while its authority is registered and affirms it there; otherwise it is kept,
 *   suspended, and never ended for that reason (a missing authority leaves its warrants dormant).</li>
 *   <li><b>Request.</b> {@link #request} creates one external decree per named village: guards there challenge the
 *   debtor, can never settle it with a fine, and arrest into a custody term the authority set. Keyed by operation id:
 *   repeating an operation returns {@code DUPLICATE} with the same decrees and changes nothing.</li>
 *   <li><b>Lookup.</b> {@link #lookup} returns the decrees of a warrant, open and ended (safe to repeat).</li>
 *   <li><b>Cancel and release.</b> {@link #cancel} ends every open decree of a warrant ({@code WITHDRAWN}); {@link #release}
 *   is clemency for someone held on it ({@code RELEASED}, refused with {@code INVALID_STATE} when nobody is). A detainee
 *   held only for this warrant is released now, or at their next login; one also held on their own charges stays held for
 *   those, and the receipt says {@code held_for_own_charges}. Both keyed by operation id.</li>
 *   <li><b>Seizure scope.</b> Crime never takes money for the authority. {@code seizureAllowed} is the authority's own
 *   permission, carried into the {@code CUSTODY_STARTED} receipt, for the authority to seize through its own custody.</li>
 *   <li><b>Receipts.</b> Every committed change becomes one receipt for the authority's namespace, in order:
 *   {@code ISSUED}, {@code CUSTODY_STARTED} (detail {@code sentence=<id>;seizure=<bool>}), {@code CUSTODY_INTERRUPTED}
 *   (an escape or a lost cell; the warrant stands again), {@code SERVED}, {@code RELEASED}, {@code WITHDRAWN},
 *   {@code EXPIRED}, {@code VOIDED}, {@code SETTLED}. Read them with {@link #receipts} after the last sequence you
 *   durably accepted, then {@link #acknowledge}; a receipt is never delivered twice once acknowledged, and an
 *   unacknowledged one is delivered again. {@link #receiptGap} names the first sequence lost to an overflow, if any.</li>
 * </ul>
 *
 * <p>Every method runs on the logical server thread. Everything here is total: a refusal is a status, never an exception.
 */
public final class FiscalEnforcementApi {
    /** Additions keep the version; incompatible changes raise it. */
    public static final int CONTRACT_VERSION = 1;

    private FiscalEnforcementApi() {
    }

    public static int contractVersion() {
        return CONTRACT_VERSION;
    }

    /**
     * One request. {@code expiresAtGameTime} is overworld game time; {@code custodyTicks} the term an arrest carries;
     * {@code basis} a closed id ({@code unpaid_taxes}, {@code civil_debt}); at most 16 villages.
     */
    public record WarrantRequest(UUID operation, String authority, UUID warrant, UUID realm, UUID caseId, UUID subject,
                                 String subjectName, List<CrimeCommunityKey> communities, String authorityName, String basis,
                                 long expiresAtGameTime, long custodyTicks, boolean seizureAllowed) {
        public WarrantRequest {
            communities = communities == null ? List.of() : List.copyOf(communities);
        }
    }

    /** How a mutation turned out, and the decrees it concerned. */
    public record Result(CrimeMutationStatus status, List<UUID> decrees, String detail) {
        public Result {
            decrees = decrees == null ? List.of() : List.copyOf(decrees);
            detail = detail == null ? "" : detail;
        }
    }

    /** One external decree of a warrant. {@code state} is {@code open}, {@code withdrawn}, {@code served}, {@code expired} ... */
    public record WarrantView(UUID decree, UUID warrant, String authority, UUID subject, CrimeCommunityKey community, String state,
                              boolean inForce, Optional<UUID> sentence, long issuedAt, long expiresAt, String note) {
    }

    /** One receipt; {@code community} is {@code dimension/villageId}. */
    public record Receipt(long sequence, String kind, UUID warrant, UUID operation, Optional<UUID> decree, UUID subject,
                          String community, long gameTime, String detail) {
    }

    /** Registers (or replaces) the authority answering for {@code namespace}'s warrants. */
    public static void registerAuthority(MinecraftServer server, String namespace, BiPredicate<UUID, CrimeCommunityKey> lawful) {
        requireThread(server);
        ExternalWarrants.register(namespace, lawful);
    }

    public static void unregisterAuthority(MinecraftServer server, String namespace) {
        requireThread(server);
        ExternalWarrants.unregister(namespace);
    }

    public static Result request(MinecraftServer server, WarrantRequest request) {
        if (request == null) return new Result(CrimeMutationStatus.NO_MATCH, List.of(), "null request");
        var outcome = ExternalWarrants.request(server, new ExternalWarrants.Request(request.operation(), request.authority(), request.warrant(),
                request.realm(), request.caseId(), request.subject(), request.subjectName(), request.communities(), request.authorityName(),
                request.basis(), request.expiresAtGameTime(), request.custodyTicks(), request.seizureAllowed()));
        return new Result(outcome.status(), outcome.decrees(), outcome.detail());
    }

    public static List<WarrantView> lookup(MinecraftServer server, String authority, UUID warrant) {
        List<WarrantView> out = new ArrayList<>();
        if (server == null || warrant == null || authority == null) return out;
        requireThread(server);
        for (Decree d : ExternalWarrants.of(CrimeWorldData.get(server), authority, warrant)) {
            boolean inForce = d.open() && dev.otectus.mcacrime.decree.DecreeService.standing(server, d).enforced();
            out.add(new WarrantView(d.id(), warrant, authority, d.offender(), d.community(), d.state().id(), inForce,
                    Optional.ofNullable(d.sentenceId()), d.issuedAt(), d.expiresAt(), d.note()));
        }
        return out;
    }

    public static Result cancel(MinecraftServer server, UUID operation, String authority, UUID warrant, String reason) {
        var outcome = ExternalWarrants.end(server, operation, authority, warrant, reason, false);
        return new Result(outcome.status(), outcome.decrees(), outcome.detail());
    }

    public static Result release(MinecraftServer server, UUID operation, String authority, UUID warrant, String reason) {
        var outcome = ExternalWarrants.end(server, operation, authority, warrant, reason, true);
        return new Result(outcome.status(), outcome.decrees(), outcome.detail());
    }

    /** Up to {@code limit} (1..256) receipts for {@code consumer} after sequence {@code after}, oldest first. */
    public static List<Receipt> receipts(MinecraftServer server, String consumer, long after, int limit) {
        List<Receipt> out = new ArrayList<>();
        if (server == null || consumer == null) return out;
        requireThread(server);
        int bounded = Math.max(1, Math.min(256, limit));
        for (ExternalWarrantLedger.Receipt r : CrimeWorldData.get(server).externalWarrants().read(consumer, after, bounded))
            out.add(new Receipt(r.sequence(), r.kind(), r.warrant(), r.operation(), Optional.ofNullable(r.decree()), r.subject(),
                    r.community(), r.gameTime(), r.detail()));
        return out;
    }

    /** Durably accepted through {@code through}; false only for a sequence that was never issued. */
    public static boolean acknowledge(MinecraftServer server, String consumer, long through) {
        if (server == null || consumer == null) return false;
        requireThread(server);
        CrimeWorldData data = CrimeWorldData.get(server);
        return ServerMutationGate.allows(data) && data.externalWarrants().acknowledge(consumer, through);
    }

    public static long acknowledgedThrough(MinecraftServer server, String consumer) {
        if (server == null || consumer == null) return 0L;
        requireThread(server);
        return CrimeWorldData.get(server).externalWarrants().acknowledgedThrough(consumer);
    }

    /** The first sequence {@code consumer} can no longer read because the outbox overflowed; 0 when none was lost. */
    public static long receiptGap(MinecraftServer server, String consumer) {
        if (server == null || consumer == null) return 0L;
        requireThread(server);
        return CrimeWorldData.get(server).externalWarrants().gap(consumer);
    }

    private static void requireThread(MinecraftServer server) {
        if (server == null || !server.isSameThread()) throw new IllegalStateException("FiscalEnforcementApi requires the server thread");
    }
}
