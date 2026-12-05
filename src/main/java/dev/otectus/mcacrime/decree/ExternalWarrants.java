package dev.otectus.mcacrime.decree;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.event.DecreeChangedEvent;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.api.result.CrimeMutationStatus;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.state.CrimeAttachments;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;

/**
 * External fiscal warrants (0.8.2): the service behind {@code api/FiscalEnforcementApi}. A registered authority (MCA:
 * Kingdoms) asks for a warrant naming a player in some villages; each village gets one external decree, so the guards
 * there challenge, arrest and jail through the same path as a royal decree. Every mutation is keyed by the authority's
 * operation id and recorded in {@link ExternalWarrantLedger}, and every committed change of an external decree becomes one
 * receipt for the authority to read and acknowledge. Server thread only.
 */
public final class ExternalWarrants {
    private ExternalWarrants() {
    }

    public static final int MAX_COMMUNITIES = 16;
    private static final Map<String, BiPredicate<UUID, CrimeCommunityKey>> AUTHORITIES = new ConcurrentHashMap<>();

    public record Outcome(CrimeMutationStatus status, List<UUID> decrees, String detail) {
        public Outcome {
            decrees = decrees == null ? List.of() : List.copyOf(decrees);
            detail = detail == null ? "" : detail;
        }

        static Outcome of(CrimeMutationStatus status, String detail) {
            return new Outcome(status, List.of(), detail);
        }
    }

    public record Request(UUID operation, String authority, UUID warrant, UUID realm, UUID caseId, UUID subject, String subjectName,
                          List<CrimeCommunityKey> communities, String authorityName, String basis, long expiresAt, long custodyTicks,
                          boolean seizureAllowed) {
    }

    // ---- authorities --------------------------------------------------------------------------------------------------

    /** The {@code decrees.externalWarrants} switch; independent of MCA Capitals and of royal decrees. */
    public static boolean enabled() {
        try {
            return dev.otectus.mcacrime.McaCrimeConfig.COMMON.externalWarrantsEnabled.get();
        } catch (Throwable notLoaded) {
            return false;
        }
    }

    public static boolean validNamespace(@Nullable String namespace) {
        return namespace != null && namespace.matches("[a-z0-9_.-]{1,64}");
    }

    public static void register(String namespace, BiPredicate<UUID, CrimeCommunityKey> lawful) {
        if (!validNamespace(namespace) || lawful == null) throw new IllegalArgumentException("invalid external warrant authority");
        AUTHORITIES.put(namespace, lawful);
    }

    public static void unregister(String namespace) {
        if (namespace != null) AUTHORITIES.remove(namespace);
    }

    public static boolean registered(String namespace) {
        return namespace != null && AUTHORITIES.containsKey(namespace);
    }

    public static void clearRuntime() {
        AUTHORITIES.clear();
    }

    /**
     * An external decree's standing: expired by its clock; suspended (kept, never ended) while its authority is not
     * registered or does not affirm it for that village now; otherwise in force.
     */
    public static DecreeRules.Standing standing(Decree decree, long now) {
        if (!decree.open()) return DecreeRules.Standing.CLOSED;
        if (decree.expired(now)) return DecreeRules.Standing.EXPIRED;
        ExternalWarrant w = decree.external();
        BiPredicate<UUID, CrimeCommunityKey> lawful = w == null ? null : AUTHORITIES.get(w.authority());
        if (lawful == null) return DecreeRules.Standing.SUSPENDED;
        try {
            return lawful.test(w.warrant(), decree.community()) ? DecreeRules.Standing.IN_FORCE : DecreeRules.Standing.SUSPENDED;
        } catch (RuntimeException failure) {
            McaCrime.LOGGER.warn("External warrant authority {} failed to answer for warrant {}; the decree is suspended", w.authority(), w.warrant(), failure);
            return DecreeRules.Standing.SUSPENDED;
        }
    }

    // ---- requests -----------------------------------------------------------------------------------------------------

    static String result(CrimeMutationStatus status, List<UUID> decrees) {
        StringBuilder out = new StringBuilder(status.name());
        for (UUID d : decrees) out.append(';').append(d);
        return out.toString();
    }

    static Outcome replay(String recorded) {
        String[] parts = recorded.split(";");
        List<UUID> ids = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) {
            try { ids.add(UUID.fromString(parts[i])); } catch (IllegalArgumentException ignored) { }
        }
        CrimeMutationStatus original = CrimeMutationStatus.parse(parts[0]);
        return new Outcome(original.successful() ? CrimeMutationStatus.DUPLICATE : original, ids, "operation already applied");
    }

    public static Outcome request(MinecraftServer server, Request r) {
        if (server == null || !server.isSameThread()) return Outcome.of(CrimeMutationStatus.NOT_ALLOWED, "server thread required");
        if (r == null || r.operation() == null || r.warrant() == null || r.realm() == null || r.caseId() == null || r.subject() == null
                || !validNamespace(r.authority()) || r.communities() == null || r.communities().isEmpty() || r.communities().size() > MAX_COMMUNITIES)
            return Outcome.of(CrimeMutationStatus.NO_MATCH, "invalid request");
        if (!registered(r.authority())) return Outcome.of(CrimeMutationStatus.NOT_ALLOWED, "authority not registered");
        if (!enabled()) return Outcome.of(CrimeMutationStatus.DISABLED, "external warrants are switched off");
        CrimeWorldData data = CrimeWorldData.get(server);
        if (!ServerMutationGate.allows(data)) return Outcome.of(CrimeMutationStatus.ERROR, "crime data is read-only");
        ExternalWarrantLedger ledger = data.externalWarrants();
        Optional<String> done = ledger.operation(r.operation());
        if (done.isPresent()) return replay(done.get());
        long now = DecreeService.now(server);
        if (r.custodyTicks() <= 0L || r.expiresAt() <= now) {
            return Outcome.of(CrimeMutationStatus.NO_MATCH, "invalid warrant duration or expiry");
        }
        ExternalWarrant warrant = new ExternalWarrant(r.authority(), r.warrant(), r.operation(), r.realm(), r.caseId(), r.authorityName(),
                r.basis(), r.custodyTicks(), r.seizureAllowed());
        List<UUID> created = new ArrayList<>();
        for (CrimeCommunityKey community : r.communities()) {
            if (community == null) continue;
            Decree existing = openFor(data, r.authority(), r.warrant(), community);
            if (existing != null) { created.add(existing.id()); continue; }
            if (data.decreeTableFull()) {
                ledger.recordOperation(r.operation(), result(CrimeMutationStatus.ERROR, created));
                return new Outcome(created.isEmpty() ? CrimeMutationStatus.ERROR : CrimeMutationStatus.APPLIED, created, "decree table full");
            }
            Decree decree = Decree.external(UUID.randomUUID(), r.subject(), r.subjectName(), community, warrant, now, r.expiresAt());
            if (!data.putDecree(decree)) continue;
            created.add(decree.id());
            ledger.append(r.authority(), "ISSUED", r.warrant(), r.operation(), decree.id(), r.subject(), community.asString(), now, "");
            DecreeService.posted(decree, DecreeChangedEvent.Change.ISSUED);
        }
        CrimeMutationStatus status = created.isEmpty() ? CrimeMutationStatus.ERROR : CrimeMutationStatus.APPLIED;
        ledger.recordOperation(r.operation(), result(status, created));
        ServerPlayer target = server.getPlayerList().getPlayer(r.subject());
        if (target != null && status == CrimeMutationStatus.APPLIED)
            target.sendSystemMessage(Component.translatableWithFallback("mcacrime.external.notice.issued",
                    "%s has asked the guards to bring you in for %s. Settle it with them, or surrender.",
                    DecreeText.name(warrant.authorityName()), basisText(warrant.basis())));
        return new Outcome(status, created, "");
    }

    static Component basisText(String basis) {
        return Component.translatableWithFallback("mcacrime.external.basis." + basis, basis.replace('_', ' '));
    }

    @Nullable
    static Decree openFor(CrimeWorldData data, String authority, UUID warrant, CrimeCommunityKey community) {
        for (Decree d : data.decrees()) {
            if (d.open() && d.isExternal() && d.external().authority().equals(authority)
                    && d.external().warrant().equals(warrant) && d.community().equals(community)) {
                return d;
            }
        }
        return null;
    }

    public static List<Decree> of(CrimeWorldData data, String authority, UUID warrant) {
        List<Decree> out = new ArrayList<>();
        for (Decree d : data.decrees())
            if (d.isExternal() && d.external().warrant().equals(warrant) && d.external().authority().equals(authority)) out.add(d);
        return out;
    }

    /**
     * Ends every open decree of the warrant. {@code release} distinguishes clemency for a detainee (a {@code RELEASED}
     * receipt; refused with {@code INVALID_STATE} when nobody is held on it) from a cancellation ({@code WITHDRAWN}). A
     * detainee held only on this warrant is released now, or at their next login when offline; one also held on charges
     * of their own stays held for those, and the receipt says so.
     */
    public static Outcome end(MinecraftServer server, UUID operation, String authority, UUID warrant, String reason, boolean release) {
        if (server == null || !server.isSameThread()) return Outcome.of(CrimeMutationStatus.NOT_ALLOWED, "server thread required");
        if (operation == null || warrant == null || !validNamespace(authority)) return Outcome.of(CrimeMutationStatus.NO_MATCH, "invalid request");
        CrimeWorldData data = CrimeWorldData.get(server);
        if (!ServerMutationGate.allows(data)) return Outcome.of(CrimeMutationStatus.ERROR, "crime data is read-only");
        ExternalWarrantLedger ledger = data.externalWarrants();
        Optional<String> done = ledger.operation(operation);
        if (done.isPresent()) return replay(done.get());
        List<Decree> decrees = of(data, authority, warrant);
        if (decrees.isEmpty()) return Outcome.of(CrimeMutationStatus.NO_MATCH, "no such warrant");
        boolean held = decrees.stream().anyMatch(d -> d.open() && d.sentenceId() != null);
        if (release && !held) return Outcome.of(CrimeMutationStatus.INVALID_STATE, "nobody is held on this warrant");
        long now = DecreeService.now(server);
        String why = reason == null || reason.isBlank() ? (release ? "released" : "withdrawn") : reason.length() > 40 ? reason.substring(0, 40) : reason;
        List<UUID> ended = new ArrayList<>();
        for (Decree d : decrees) {
            if (!d.open()) continue;
            UUID sentence = d.sentenceId();
            Decree closed = d.ended(DecreeState.WITHDRAWN, now, null, (release ? "released:" : "withdrawn:") + why);
            if (!data.putDecree(closed)) continue;
            ended.add(closed.id());
            DecreeService.forgotten(closed);
            String detail = "";
            if (sentence != null) detail = releaseSentence(server, data, d.offender(), sentence) ? "custody_ended" : "held_for_own_charges";
            ledger.append(authority, sentence != null ? "RELEASED" : "WITHDRAWN", warrant, operation, closed.id(), d.offender(),
                    d.community().asString(), now, detail);
            DecreeService.posted(closed, DecreeChangedEvent.Change.WITHDRAWN);
        }
        CrimeMutationStatus status = ended.isEmpty() ? CrimeMutationStatus.INVALID_STATE : CrimeMutationStatus.APPLIED;
        ledger.recordOperation(operation, result(status, ended));
        return new Outcome(status, ended, "");
    }

    /** Releases a sentence held only for an external warrant; false when the detainee is also held for charges or decrees of their own. */
    static boolean releaseSentence(MinecraftServer server, CrimeWorldData data, UUID offender, UUID sentence) {
        if (sentenceHasOtherGrounds(data, offender, sentence)) return false;
        ServerPlayer player = server.getPlayerList().getPlayer(offender);
        if (player == null) {
            data.externalWarrants().addPendingRelease(sentence);
            return true;
        }
        boolean same = CrimeAttachments.getIfPresent(player).map(d -> d.getJail() != null && sentence.equals(d.getJail().getSentenceId())).orElse(false);
        if (same) JailService.release(player, ReleaseReason.ADMIN, "mcacrime.external.notice.released");
        return true;
    }

    /** At login: a sentence an authority released while its prisoner was offline ends now. */
    public static void onLogin(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data.externalWarrants().pendingReleases().isEmpty()) return;
        UUID sentence = CrimeAttachments.getIfPresent(player).map(d -> d.getJail() == null ? null : d.getJail().getSentenceId()).orElse(null);
        if (sentence != null && data.externalWarrants().takePendingRelease(sentence)
                && !sentenceHasOtherGrounds(data, player.getUUID(), sentence)) {
            JailService.release(player, ReleaseReason.ADMIN, "mcacrime.external.notice.released");
        }
    }

    private static boolean sentenceHasOtherGrounds(CrimeWorldData data, UUID offender, UUID sentence) {
        if (!data.casesForSentence(offender, sentence).isEmpty()) return true;
        for (Decree d : data.decreesOf(offender)) {
            if (d.open() && sentence.equals(d.sentenceId())) return true;
        }
        return false;
    }

    // ---- receipts from the decree machinery ----------------------------------------------------------------------------

    /** A committed change of an external decree (from {@code DecreeService.post}) becomes one receipt. */
    static void changed(MinecraftServer server, Decree decree, DecreeChangedEvent.Change change) {
        ExternalWarrant w = decree.external();
        if (w == null || server == null || change == DecreeChangedEvent.Change.ISSUED || change == DecreeChangedEvent.Change.WITHDRAWN) return;
        String kind = switch (change) {
            case SERVED -> "SERVED";
            case EXPIRED -> "EXPIRED";
            case VOIDED -> "VOIDED";
            case FINED -> "SETTLED";
            default -> change.name();
        };
        CrimeWorldData.get(server).externalWarrants().append(w.authority(), kind, w.warrant(), w.operation(), decree.id(), decree.offender(),
                decree.community().asString(), DecreeService.now(server), decree.note());
    }

    /** A sentence now answers an external decree: custody started (with the authority's seizure permission). */
    static void custodyStarted(MinecraftServer server, Decree decree, UUID sentence) {
        ExternalWarrant w = decree.external();
        if (w == null || server == null) return;
        CrimeWorldData.get(server).externalWarrants().append(w.authority(), "CUSTODY_STARTED", w.warrant(), w.operation(), decree.id(),
                decree.offender(), decree.community().asString(), DecreeService.now(server),
                "sentence=" + sentence + ";seizure=" + w.seizureAllowed());
    }

    /** A sentence ended without answering an external decree (an escape, a lost cell): it stands again. */
    static void custodyInterrupted(MinecraftServer server, Decree decree, ReleaseReason reason) {
        ExternalWarrant w = decree.external();
        if (w == null || server == null) return;
        CrimeWorldData.get(server).externalWarrants().append(w.authority(), "CUSTODY_INTERRUPTED", w.warrant(), w.operation(), decree.id(),
                decree.offender(), decree.community().asString(), DecreeService.now(server), reason.name().toLowerCase(java.util.Locale.ROOT));
    }
}
