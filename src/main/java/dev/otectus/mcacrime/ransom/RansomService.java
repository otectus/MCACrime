package dev.otectus.mcacrime.ransom;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Server-authoritative, idempotent ransom lifecycle (spec §8.5): a captor demands a ransom for an unlawful
 * captive; a payer (resolved by relationship priority) pays it to free the captive. A demand can never be
 * paid after the victim died, escaped, was rescued, or was jailed — those flip it to the matching failure.
 * Family payers must be reachable (online) players; when none exist it downgrades to a lower-value
 * village-authority settlement (or is refused if that fallback is disabled). The only writer of {@link
 * RansomState}; amounts charge atomically via {@link Currencies#active()}.
 */
public final class RansomService {

    private RansomService() {
    }

    /**
     * A demand or payment, as both its callers need it: the {@code 1}/{@code 0} status every existing
     * caller compares on, and the emerald amount involved.
     *
     * <p>The amount travels because the action HUD shows the outcome line, and the amount is known
     * only in here — the handler used to hand the client a bare key and the player was shown the
     * literal {@code %s}. It cannot be recovered afterwards either: a village-authority demand settles
     * on the spot and leaves no {@link RansomState} to read it back from.
     */
    public record Outcome(int status, long amount) {
        static Outcome refused(int status) { return new Outcome(status, 0L); }
    }

    // ------------------------------------------------------------------ demand

    /** The captor demands a ransom for the captive they hold. Returns 1 on success, 0 on a (messaged) refusal. */
    public static int demand(ServerPlayer captor) {
        MinecraftServer server = captor.getServer();
        if (server == null) {
            return 0;
        }
        for (CustodyRecord record : dev.otectus.mcacrime.captivity.CustodyRegistry.byOwner(
                server, captor.getUUID())) {
            if (!record.isLawful() && record.getOwner().isKidnapper(captor.getUUID())) {
                return demandFor(captor, record.getCaptive());
            }
        }
        return refuse(captor, "mcacrime.ransom.notholding");
    }

    /** Exact-target form, keeping the plain 1/0 contract its older callers expect. */
    public static int demandFor(ServerPlayer captor, UUID victimId) {
        return demandOutcome(captor, victimId).status();
    }

    /** Exact-target form used by the interaction menu; the custody table, not a cached capability, is authoritative. */
    public static Outcome demandOutcome(ServerPlayer captor, UUID victimId) {
        MinecraftServer server = captor.getServer();
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) return Outcome.refused(0);
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        CrimeWorldData world = CrimeWorldData.get(server);
        CustodyRecord record = world.getCustody(victimId);
        if (record == null || record.isLawful() || !record.getOwner().isKidnapper(captor.getUUID())) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.notholding"));
        }
        if (world.getRansomForVictim(victimId) != null) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.open"));
        }
        // A condemned captive has no price (0.7.5 §3.19). Refused with its own reason rather than
        // quoted a number nobody may accept: the village cannot buy back somebody the law has already
        // sentenced to die, and pretending otherwise would take the payer's money for nothing.
        if (dev.otectus.mcacrime.ledger.CapitalSentenceService.refusesRansom()
                && dev.otectus.mcacrime.ledger.CapitalSentenceService.condemned(server, victimId)) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.capital"));
        }
        LivingEntity victim = resolveVictim(server, record);
        if (victim == null || !victim.isAlive()) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.victimgone"));
        }
        long now = victim.level().getGameTime();
        net.minecraft.resources.ResourceLocation holdDim = record.getHoldDim() != null
                ? record.getHoldDim() : victim.level().dimension().location();
        OptionalInt villageId = McaCompat.getHomeVillageId(victim);
        Optional<PayerResolver.Candidate> payerOpt = PayerResolver.resolve(
                gatherCandidates(server, victim, captor), c.enableVillageRansomFallback.get());
        if (payerOpt.isEmpty()) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.nopayer"));
        }
        PayerResolver.Candidate payer = payerOpt.get();
        long amount = RansomCalculator.amount(c.ransomBaseAmount.get(), tierMultiplier(payer.tier()));
        if (!cooldownsReady(world, victimId, payer.uuid(), holdDim, villageId, now)) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.cooldown"));
        }
        UUID demandId = UUID.randomUUID();

        if (payer.tier() == PayerTier.VILLAGE_AUTHORITY) {
            String treasury = treasuryKey(record, villageId);
            if (!EconomicTransactionService.transferTreasuryToPlayer(world, demandId,
                    TransactionReason.VILLAGE_RANSOM, treasury, c.villageTreasuryInitialBalance.get(), captor,
                    amount, now)) {
                return Outcome.refused(refuse(captor, "mcacrime.ransom.treasury_empty"));
            }
            settle(server, record, captor, victim, demandId, amount);
            stampCooldowns(world, victimId, null, holdDim, villageId, now);
            captor.sendSystemMessage(Component.translatable("mcacrime.ransom.village", Currencies.active().format(amount)));
            return new Outcome(1, amount);
        }

        long ttl = c.ransomDemandTtlTicks.get();
        RansomState state = new RansomState(demandId, victimId, captor.getUUID(), payer.uuid(),
                payer.tier(), amount, now, now + ttl);
        world.putRansom(state);
        stampCooldowns(world, victimId, payer.uuid(), holdDim, villageId, now);

        captor.sendSystemMessage(Component.translatable("mcacrime.ransom.demanded", Currencies.active().format(amount)));
        ServerPlayer payerPlayer = server.getPlayerList().getPlayer(payer.uuid());
        if (payerPlayer != null) {
            payerPlayer.sendSystemMessage(Component.translatable("mcacrime.ransom.notice", Currencies.active().format(amount)));
        }
        return new Outcome(1, amount);
    }

    // ------------------------------------------------------------------ pay (idempotent, atomic)

    /** The plain 1/0 form of {@link #payOutcome}. */
    public static int pay(ServerPlayer payer) {
        return payOutcome(payer).status();
    }

    /** The resolved payer pays their open demand, freeing the captive. Returns 1 on success, 0 on a refusal. */
    public static Outcome payOutcome(ServerPlayer payer) {
        MinecraftServer server = payer.getServer();
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) return Outcome.refused(0);
        if (server == null) {
            return Outcome.refused(0);
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        RansomState state = findOpenDemandForPayer(world, payer.getUUID());
        if (state == null) {
            return Outcome.refused(refuse(payer, "mcacrime.ransom.none"));
        }
        CustodyRecord record = world.getCustody(state.getVictim());
        LivingEntity victim = record == null || record.isLawful() ? null : resolveVictim(server, record);
        ServerPlayer captor = state.getCaptor() == null ? null
                : server.getPlayerList().getPlayer(state.getCaptor());
        switch (checkPayment(state, record, victim != null && victim.isAlive(), captor != null,
                Currencies.active().balance(payer))) {
            case RESCUED, CAPTOR_CHANGED -> {
                return Outcome.refused(failDemand(world, state, RansomStatus.FAILED_RESCUED, payer));
            }
            case JAILED -> {
                return Outcome.refused(failDemand(world, state, RansomStatus.FAILED_JAILED, payer));
            }
            case VICTIM_GONE -> {
                return Outcome.refused(failDemand(world, state, RansomStatus.FAILED_VICTIM_GONE, payer));
            }
            case CAPTOR_AWAY -> {
                return Outcome.refused(refuse(payer, "mcacrime.ransom.captoraway")); // hold the demand until the captor returns
            }
            case INSUFFICIENT -> {
                return Outcome.refused(refuse(payer, "mcacrime.ransom.need"));
            }
            case PAYABLE -> {
                // Every condition holds; the transfer below is the last gate.
            }
        }
        if (!EconomicTransactionService.transferPlayerToPlayer(world, state.getDemandId(),
                TransactionReason.RANSOM, payer, captor, state.getAmount(),
                victim.level().getGameTime())) {
            return Outcome.refused(refuse(payer, "mcacrime.ransom.need"));
        }
        state.setStatus(RansomStatus.PAID);
        settle(server, record, captor, victim, state.getDemandId(), state.getAmount());
        world.removeRansom(state.getVictim());
        payer.sendSystemMessage(Component.translatable("mcacrime.ransom.paid", Currencies.active().format(state.getAmount())));
        captor.sendSystemMessage(Component.translatable("mcacrime.ransom.received", Currencies.active().format(state.getAmount())));
        return new Outcome(1, state.getAmount());
    }

    // ------------------------------------------------------------------ tick re-validation (from RansomTickHandler)

    /** Expires stale demands and fails any whose victim died / escaped / was rescued / jailed (spec §8.5). */
    public static void validateOpenDemands(MinecraftServer server) {
        CrimeWorldData world = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        for (RansomState state : world.ransoms()) {
            if (state.getStatus().isTerminal()) {
                world.removeRansom(state.getVictim());
                continue;
            }
            CustodyRecord record = world.getCustody(state.getVictim());
            RansomStatus fail = null;
            if (record == null) {
                fail = RansomStatus.FAILED_RESCUED;
            } else if (record.isLawful()) {
                fail = RansomStatus.FAILED_JAILED;
            } else if (now >= state.getExpiresAtGameTime()) {
                fail = RansomStatus.EXPIRED;
            }
            if (fail != null) {
                world.removeRansom(state.getVictim());
                notifyFail(server, state, fail);
            }
        }
    }

    // ------------------------------------------------------------------ internals

    /** Why a payment against an open demand may or may not go through, in the order it is asked (0.7.7). */
    enum PaymentCheck {
        /** Every condition holds: the money may move, and the captive goes free once it has. */
        PAYABLE,
        /** Nobody holds the victim any more. The demand fails as a rescue. */
        RESCUED,
        /** The law holds the victim now. The demand fails. */
        JAILED,
        /**
         * Somebody other than the captor who made the demand holds the victim. Paying the original captor
         * would buy nothing, so the demand fails as a rescue; the one holding them now has to ask.
         */
        CAPTOR_CHANGED,
        /** The victim is dead or cannot be found. The demand fails. */
        VICTIM_GONE,
        /** The captor is offline. The demand is held until they return. */
        CAPTOR_AWAY,
        /** The payer cannot cover it. The demand is held. */
        INSUFFICIENT
    }

    /**
     * The checks a payment passes before any money moves (0.7.7). Pure, so the order is assertable: a
     * failed or held payment frees nobody, because nothing past this point runs unless it says
     * {@link PaymentCheck#PAYABLE}.
     */
    static PaymentCheck checkPayment(RansomState demand, @Nullable CustodyRecord custody, boolean victimAlive,
                                     boolean captorOnline, long balance) {
        if (custody == null) {
            return PaymentCheck.RESCUED;
        }
        if (custody.isLawful()) {
            return PaymentCheck.JAILED;
        }
        if (demand.getCaptor() == null || !custody.getOwner().isKidnapper(demand.getCaptor())) {
            return PaymentCheck.CAPTOR_CHANGED;
        }
        if (!victimAlive) {
            return PaymentCheck.VICTIM_GONE;
        }
        if (!captorOnline) {
            return PaymentCheck.CAPTOR_AWAY;
        }
        return balance < demand.getAmount() ? PaymentCheck.INSUFFICIENT : PaymentCheck.PAYABLE;
    }

    /**
     * Frees the victim, then writes the ransom audit record. Karma/Heat were already applied at capture
     * time.
     *
     * <p>Called only once the money has moved, so the release may not depend on anything after it. It
     * used to run as the evidence step of the audit record, which swallowed an exception thrown inside
     * it and skipped it entirely when the insert was refused: a ransom paid and a captive still held.
     * The release is idempotent through the custody record and the payment through its receipt, so a
     * repeated settlement moves nothing twice. Releasing the custody takes off the gear it owns, cuts
     * a villager's chains, opens its device and ends any escort, which is the whole of being let go.
     */
    private static void settle(MinecraftServer server, CustodyRecord record, ServerPlayer captor,
                               LivingEntity victim, UUID demandId, long amount) {
        settleInOrder(
                () -> CustodyService.release(server, record.getCaptive(), CustodyReleaseReason.RANSOM_PAID),
                () -> dev.otectus.mcacrime.incident.IncidentService.commitRansom(demandId, captor, victim,
                        (ServerLevel) victim.level(), amount),
                demandId);
    }

    /** The settlement order on its own: the release first, and the audit whatever the release did. */
    static void settleInOrder(Runnable release, Runnable audit, UUID demandId) {
        try {
            release.run();
        } catch (RuntimeException failure) {
            dev.otectus.mcacrime.McaCrime.LOGGER.error(
                    "Ransom {} was paid but releasing the captive failed; /crime release frees them",
                    demandId, failure);
        }
        audit.run();
    }

    private static int failDemand(CrimeWorldData world, RansomState state, RansomStatus status, ServerPlayer payer) {
        state.setStatus(status);
        world.removeRansom(state.getVictim());
        payer.sendSystemMessage(Component.translatable(failKey(status)));
        return 0;
    }

    private static void notifyFail(MinecraftServer server, RansomState state, RansomStatus status) {
        ServerPlayer captor = server.getPlayerList().getPlayer(state.getCaptor());
        if (captor != null) {
            captor.sendSystemMessage(Component.translatable(failKey(status)));
        }
        if (state.getPayer() != null) {
            ServerPlayer payer = server.getPlayerList().getPlayer(state.getPayer());
            if (payer != null) {
                payer.sendSystemMessage(Component.translatable(failKey(status)));
            }
        }
    }

    private static String failKey(RansomStatus status) {
        return switch (status) {
            case FAILED_VICTIM_GONE -> "mcacrime.ransom.fail.victim";
            case FAILED_JAILED -> "mcacrime.ransom.fail.jailed";
            case FAILED_RESCUED -> "mcacrime.ransom.fail.rescued";
            case EXPIRED -> "mcacrime.ransom.fail.expired";
            default -> "mcacrime.ransom.fail.cancelled";
        };
    }

    /**
     * Hearts at which a villager counts a player as a friend. Shared with the dialogue system's
     * {@code relationship=friend} fact on purpose — one number, one meaning.
     */
    private static final int FRIEND_HEART_THRESHOLD = 50;

    private static List<PayerResolver.Candidate> gatherCandidates(MinecraftServer server, LivingEntity victim,
                                                                   ServerPlayer captor) {
        List<PayerResolver.Candidate> out = new ArrayList<>();
        if (!McaCompat.isRelationshipApiAvailable()) {
            return out; // degrade to the village fallback (spec §8.5)
        }
        McaCompat.getSpouseUuid(victim).ifPresent(u -> addCandidate(out, server, u, PayerTier.SPOUSE, victim, captor));
        for (UUID u : McaCompat.getParentUuids(victim)) {
            addCandidate(out, server, u, PayerTier.PARENT, victim, captor);
        }
        for (UUID u : McaCompat.getChildUuids(victim)) {
            addCandidate(out, server, u, PayerTier.ADULT_CHILD, victim, captor);
        }
        for (UUID u : McaCompat.getSiblingUuids(victim)) {
            addCandidate(out, server, u, PayerTier.SIBLING, victim, captor);
        }
        for (UUID u : McaCompat.getCloseRelativeUuids(victim, 2)) {
            addCandidate(out, server, u, PayerTier.CLOSE_RELATIVE, victim, captor);
        }
        addCloseFriends(out, server, victim, captor);
        return out;
    }

    /**
     * Adds the close-friend tier, when it is enabled.
     *
     * <p>{@code enableCloseFriendTier} shipped saying it had "no MCA edge" and folded into the village
     * fallback, which meant turning it on changed nothing at all. It does have a verified source: MCA
     * hearts between a player and a villager are exactly a measure of who cares about that villager,
     * and they are already read everywhere else in this mod.
     *
     * <p>So a close friend is an online player, not related to the captive and not the captor, whose
     * hearts with them are at or above the same threshold the dialogue system calls a friend. Sharing
     * that number matters: a villager who calls you a friend when they speak should be a villager
     * whose ransom you are asked to pay.
     */
    private static void addCloseFriends(List<PayerResolver.Candidate> out, MinecraftServer server,
                                        LivingEntity victim, ServerPlayer captor) {
        if (!McaCrimeConfig.COMMON.enableCloseFriendTier.get()) {
            return;
        }
        java.util.Set<UUID> alreadyListed = new java.util.HashSet<>();
        for (PayerResolver.Candidate candidate : out) {
            if (candidate.uuid() != null) {
                alreadyListed.add(candidate.uuid());
            }
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            if (id.equals(captor.getUUID()) || alreadyListed.contains(id)) {
                continue;
            }
            if (McaCompat.getHearts(player, victim) >= FRIEND_HEART_THRESHOLD) {
                addCandidate(out, server, id, PayerTier.CLOSE_FRIEND, victim, captor);
            }
        }
    }

    /** A candidate can pay only if it resolves to an online player (villager relations fold into the village fallback). */
    private static void addCandidate(List<PayerResolver.Candidate> out, MinecraftServer server, UUID uuid,
                                     PayerTier tier, LivingEntity victim, ServerPlayer captor) {
        if (uuid == null || uuid.equals(victim.getUUID()) || uuid.equals(captor.getUUID())) return;
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        long required = RansomCalculator.amount(McaCrimeConfig.COMMON.ransomBaseAmount.get(), tierMultiplier(tier));
        out.add(new PayerResolver.Candidate(uuid, tier, true,
                player != null && Currencies.active().balance(player) >= required));
    }

    private static boolean cooldownsReady(CrimeWorldData world, UUID victim, @Nullable UUID payer,
                                          net.minecraft.resources.ResourceLocation dimension, OptionalInt villageId,
                                          long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        long lastVictim = world.ransomCooldown(victimKey(victim));
        long lastFamily = payer != null ? world.ransomCooldown(payerKey(payer)) : 0L;
        long lastVillage = villageId.isPresent()
                ? world.ransomCooldown(villageKey(dimension, villageId.getAsInt())) : 0L;
        return RansomCooldowns.ready(now,
                lastVictim, c.ransomCooldownPerVictimTicks.get(),
                lastFamily, c.ransomCooldownPerFamilyTicks.get(),
                lastVillage, c.ransomCooldownPerVillageTicks.get());
    }

    private static void stampCooldowns(CrimeWorldData world, UUID victim, @Nullable UUID payer,
                                       net.minecraft.resources.ResourceLocation dimension, OptionalInt villageId,
                                       long now) {
        world.stampRansomCooldown(victimKey(victim), now);
        if (payer != null) {
            world.stampRansomCooldown(payerKey(payer), now);
        }
        villageId.ifPresent(id -> world.stampRansomCooldown(villageKey(dimension, id), now));
    }

    private static String victimKey(UUID victim) {
        return "victim:" + victim;
    }

    private static String payerKey(UUID payer) {
        return "payer:" + payer;
    }

    private static String villageKey(@Nullable net.minecraft.resources.ResourceLocation dimension, int villageId) {
        return "village:" + (dimension == null ? "minecraft:overworld" : dimension) + ":" + villageId;
    }

    private static String treasuryKey(CustodyRecord record, OptionalInt villageId) {
        return (record.getHoldDim() == null ? "minecraft:overworld" : record.getHoldDim().toString())
                + ":" + (villageId.isPresent() ? villageId.getAsInt() : "unincorporated");
    }

    /** Whether {@code payerId} currently has an open ransom demand awaiting payment. */
    public static boolean hasPendingDemandFor(@Nullable MinecraftServer server, UUID payerId) {
        return server != null && payerId != null
                && findOpenDemandForPayer(CrimeWorldData.get(server), payerId) != null;
    }

    @Nullable
    private static RansomState findOpenDemandForPayer(CrimeWorldData world, UUID payer) {
        for (RansomState state : world.ransoms()) {
            if (state.getStatus() == RansomStatus.OPEN && payer.equals(state.getPayer())) {
                return state;
            }
        }
        return null;
    }

    @Nullable
    private static LivingEntity resolveVictim(MinecraftServer server, CustodyRecord record) {
        if (record.isCaptivePlayer()) {
            return server.getPlayerList().getPlayer(record.getCaptive());
        }
        ServerLevel level = JailService.resolveLevel(server, record.getHoldDim());
        Entity e = level == null ? null : level.getEntity(record.getCaptive());
        return e instanceof LivingEntity living ? living : null;
    }

    private static double tierMultiplier(PayerTier tier) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        return switch (tier) {
            case SPOUSE -> c.ransomSpouseMultiplier.get();
            case PARENT -> c.ransomParentMultiplier.get();
            case ADULT_CHILD -> c.ransomChildMultiplier.get();
            case SIBLING -> c.ransomSiblingMultiplier.get();
            case CLOSE_RELATIVE, CLOSE_FRIEND -> c.ransomRelativeMultiplier.get();
            case VILLAGE_AUTHORITY -> c.ransomVillageMultiplier.get();
        };
    }

    private static int refuse(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(key));
        return 0;
    }
}
