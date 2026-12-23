package dev.otectus.mcacrime.ransom;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.economy.Currencies;
import dev.otectus.mcacrime.economy.Currency;
import dev.otectus.mcacrime.economy.TransactionReason;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.economy.account.TransactionReceipt;
import dev.otectus.mcacrime.economy.account.VillagerPurse;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.memory.CrimeMemoryService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.relationship.FamilyLoyalty;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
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
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(captor)
                || JailService.isJailed(captor)
                || !dev.otectus.mcacrime.enforcement.RestraintHandlers.permits(captor,
                        dev.otectus.mcacrime.restraint.RestraintAction.INTERACT_ENTITY)) {
            return Outcome.refused(0);
        }
        MinecraftServer server = captor.getServer();
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server) || server == null) {
            return Outcome.refused(0);
        }
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        CrimeWorldData world = CrimeWorldData.get(server);
        if (world.isCaptive(captor.getUUID())) {
            return Outcome.refused(refuse(captor, "mcacrime.ransom.notholding"));
        }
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

    // ------------------------------------------------------------------ NPC-captor demand (0.9.7)

    /**
     * Opens at most one ransom demand for an NPC-kidnapped player reaching the holding phase,
     * prioritizing online human and eligible NPC relatives before the village fallback.
     */
    public static Optional<RansomState> openNpcDemand(@Nullable MinecraftServer server,
                                                      @Nullable NpcCrimeEpisode episode,
                                                      @Nullable LivingEntity captor,
                                                      @Nullable ServerPlayer victim,
                                                      long deadlineTick) {
        if (server == null || episode == null || captor == null || victim == null || !victim.isAlive()) {
            return Optional.empty();
        }
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) {
            return Optional.empty();
        }
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (!c.enableNpcKidnapRansom.get()) {
            return Optional.empty();
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        UUID victimId = victim.getUUID();
        if (world.getRansomForVictim(victimId) != null) {
            return Optional.empty();
        }
        if (dev.otectus.mcacrime.ledger.CapitalSentenceService.refusesRansom()
                && dev.otectus.mcacrime.ledger.CapitalSentenceService.condemned(server, victimId)) {
            victim.sendSystemMessage(Component.translatable("mcacrime.ransom.capital"));
            return Optional.empty();
        }
        CustodyRecord record = world.getCustody(victimId);
        if (record == null || record.isLawful() || !record.getOwner().isNpcCaptor(captor.getUUID())) {
            return Optional.empty();
        }
        Currency activeCurrency = Currencies.active();
        if (!activeCurrency.supportsNpcTransactions()) {
            victim.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.unsupported_currency"));
            return Optional.empty();
        }

        long now = victim.level().getGameTime();
        ResourceLocation holdDim = record.getHoldDim() != null
                ? record.getHoldDim() : victim.level().dimension().location();
        OptionalInt villageId = resolveVillageId(record, victim, captor);
        if (!cooldownsReady(world, victimId, null, holdDim, villageId, now)) {
            victim.sendSystemMessage(Component.translatable("mcacrime.ransom.cooldown"));
            return Optional.empty();
        }

        NpcCandidatePool pool = gatherNpcEncounterCandidates(server, world, victim, captor, holdDim, villageId, now);
        List<PayerResolver.Candidate> ordered = PayerResolver.orderedCandidates(
                pool.resolverCandidates(), c.enableVillageRansomFallback.get());
        if (ordered.isEmpty()) {
            victim.sendSystemMessage(Component.translatable("mcacrime.ransom.nopayer"));
            return Optional.empty();
        }

        List<RansomState.CandidateEntry> entries = new ArrayList<>(ordered.size());
        for (PayerResolver.Candidate cand : ordered) {
            if (cand.tier() == PayerTier.VILLAGE_AUTHORITY) {
                entries.add(new RansomState.CandidateEntry(null, PayerTier.VILLAGE_AUTHORITY, true,
                        Component.translatable("mcacrime.ransom.village_payer").getString()));
            } else {
                NpcCandidateMeta meta = pool.metaByUuid().get(cand.uuid());
                if (meta != null) {
                    entries.add(new RansomState.CandidateEntry(cand.uuid(), cand.tier(), meta.npc(), meta.name()));
                }
            }
        }
        if (entries.isEmpty()) {
            victim.sendSystemMessage(Component.translatable("mcacrime.ransom.nopayer"));
            return Optional.empty();
        }

        RansomState.CandidateEntry first = entries.get(0);
        List<RansomState.CandidateEntry> tail = entries.size() > 1
                ? entries.subList(1, entries.size()) : List.of();
        long amount = RansomCalculator.amount(c.ransomBaseAmount.get(), tierMultiplier(first.tier()));
        long ttl = Math.max(40L, c.ransomDemandTtlTicks.get());
        long capEnd = deadlineTick > now ? deadlineTick : (now + ttl);
        long expiresAt = Math.min(now + ttl, capEnd);
        long responseWindow = Math.max(20L, c.npcFamilyRansomResponseTicks.get());
        long respondAt = first.npc() ? Math.min(expiresAt - 1L, now + responseWindow) : 0L;
        long candidateDeadline = !first.npc() && !tail.isEmpty()
                ? Math.min(expiresAt, now + Math.max(1200L, responseWindow * 3L))
                : expiresAt;

        UUID demandId = UUID.randomUUID();
        RansomState state = new RansomState(demandId, victimId, captor.getUUID(), first.uuid(),
                first.tier(), amount, now, expiresAt);
        state.configureNpcEncounter(episode.id(), record.getCustodyId(), first.npc(), first.name(),
                respondAt, candidateDeadline, tail);
        world.putRansom(state);
        stampCooldowns(world, victimId, first.uuid(), holdDim, villageId, now);

        CrimeNetwork.sendCaptiveStatus(victim);
        notifyNpcDemandContact(server, state, victim, now);
        return Optional.of(state);
    }

    /** Cancels an active NPC episode demand if the kidnap episode ends before payment. */
    public static boolean cancelNpcEpisodeDemand(@Nullable MinecraftServer server,
                                                 @Nullable UUID episodeId,
                                                 @Nullable String reason,
                                                 long now) {
        if (server == null || episodeId == null || !dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) {
            return false;
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        boolean changed = false;
        for (RansomState state : world.ransoms()) {
            if (!state.isNpcCaptor() || !episodeId.equals(state.getEpisodeId())) {
                continue;
            }
            if (state.getStatus() == RansomStatus.OPEN) {
                state.setStatus(RansomStatus.CANCELLED);
                world.removeRansom(state.getVictim());
                changed = true;
                ServerPlayer victim = server.getPlayerList().getPlayer(state.getVictim());
                if (victim != null) {
                    CrimeNetwork.sendCaptiveStatus(victim);
                }
                if (state.getPayer() != null && !state.isPayerNpc()) {
                    ServerPlayer human = server.getPlayerList().getPlayer(state.getPayer());
                    if (human != null) {
                        human.sendSystemMessage(Component.translatable("mcacrime.ransom.fail.cancelled"));
                    }
                }
            } else if (state.getStatus() == RansomStatus.NEEDS_RECONCILIATION) {
                world.removeRansom(state.getVictim());
                changed = true;
            }
        }
        return changed;
    }

    // ------------------------------------------------------------------ pay (idempotent, atomic)

    /** The plain 1/0 form of {@link #payOutcome}. */
    public static int pay(ServerPlayer payer) {
        return pay(payer, null);
    }

    /** Pays an open demand addressed to {@code payer}, optionally disambiguating by captive name or id prefix. */
    public static int pay(ServerPlayer payer, @Nullable String selector) {
        return payOutcome(payer, selector).status();
    }

    /** Explicitly declines an open ransom demand addressed to {@code payer} and advances the queue. */
    public static int decline(ServerPlayer payer, @Nullable String selector) {
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(payer)) {
            return 0;
        }
        MinecraftServer server = payer.getServer();
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server) || server == null) {
            return 0;
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        RansomState state = selectDemandForPayer(server, world, payer, selector);
        if (state == null) {
            return 0;
        }
        if (!state.isNpcCaptor()) {
            state.setStatus(RansomStatus.DECLINED);
            world.removeRansom(state.getVictim());
            payer.sendSystemMessage(Component.translatable("mcacrime.ransom.declined"));
            notifyFail(server, state, RansomStatus.CANCELLED);
            return 1;
        }
        payer.sendSystemMessage(Component.translatable("mcacrime.ransom.declined"));
        long now = server.overworld().getGameTime();
        CustodyRecord record = world.getCustody(state.getVictim());
        LivingEntity victim = record == null ? server.getPlayerList().getPlayer(state.getVictim()) : resolveVictim(server, record);
        advanceOrCloseNpcDemand(server, world, state, victim, "declined", now);
        return 1;
    }

    public static Outcome payOutcome(ServerPlayer payer) {
        return payOutcome(payer, null);
    }

    public static Outcome payOutcome(ServerPlayer payer, @Nullable String selector) {
        if (!dev.otectus.mcacrime.network.ActionValidation.actionable(payer)) return Outcome.refused(0);
        MinecraftServer server = payer.getServer();
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) return Outcome.refused(0);
        if (server == null) {
            return Outcome.refused(0);
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        RansomState state = selectDemandForPayer(server, world, payer, selector);
        if (state == null) {
            return Outcome.refused(0);
        }
        if (state.isNpcCaptor()) {
            return payNpcCaptorDemandOutcome(server, world, payer, state);
        }
        return payPlayerCaptorDemandOutcome(server, world, payer, state);
    }

    private static Outcome payPlayerCaptorDemandOutcome(MinecraftServer server, CrimeWorldData world,
                                                      ServerPlayer payer, RansomState state) {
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
                return Outcome.refused(refuse(payer, "mcacrime.ransom.captoraway"));
            }
            case INSUFFICIENT -> {
                return Outcome.refused(refuse(payer, "mcacrime.ransom.need"));
            }
            case PAYABLE -> {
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

    private static Outcome payNpcCaptorDemandOutcome(MinecraftServer server, CrimeWorldData world,
                                                   ServerPlayer payer, RansomState state) {
        CustodyRecord record = world.getCustody(state.getVictim());
        LivingEntity victim = record == null || record.isLawful() ? null : resolveVictim(server, record);
        LivingEntity captor = findLivingAcrossLevels(server, state.getCaptor());
        Currency active = Currencies.active();
        long now = victim != null ? victim.level().getGameTime() : server.overworld().getGameTime();
        switch (checkNpcPayment(state, record, victim != null && victim.isAlive(),
                captor != null && captor.isAlive(), active.balance(payer), active.supportsNpcTransactions())) {
            case RESCUED, CAPTOR_CHANGED -> {
                return Outcome.refused(failNpcDemand(server, world, state, RansomStatus.FAILED_RESCUED, payer));
            }
            case JAILED -> {
                return Outcome.refused(failNpcDemand(server, world, state, RansomStatus.FAILED_JAILED, payer));
            }
            case VICTIM_GONE -> {
                return Outcome.refused(failNpcDemand(server, world, state, RansomStatus.FAILED_VICTIM_GONE, payer));
            }
            case UNSUPPORTED_CURRENCY -> {
                return Outcome.refused(failNpcDemand(server, world, state, RansomStatus.CANCELLED, payer));
            }
            case INSUFFICIENT -> {
                return Outcome.refused(refuse(payer, "mcacrime.ransom.need"));
            }
            case PAYABLE -> {
            }
        }
        TransactionReceipt receipt = EconomicTransactionService.transferPlayerToNpcEscrow(
                world, state.getDemandId(), TransactionReason.RANSOM,
                payer, state.getCaptor(), state.getAmount(), now);
        if (receipt.state() == TransactionReceipt.State.NEEDS_RECONCILIATION) {
            state.setStatus(RansomStatus.NEEDS_RECONCILIATION);
            world.setDirty();
            payer.sendSystemMessage(Component.translatable("mcacrime.ransom.fail.reconciliation"));
            if (victim instanceof ServerPlayer vp) {
                CrimeNetwork.sendCaptiveStatus(vp);
                vp.sendSystemMessage(Component.translatable("mcacrime.ransom.fail.reconciliation"));
            }
            return Outcome.refused(0);
        }
        if (!receipt.delivered()) {
            return Outcome.refused(refuse(payer, "mcacrime.ransom.need"));
        }
        state.setStatus(RansomStatus.PAID);
        world.removeRansom(state.getVictim());
        String payerDisplay = payer.getGameProfile().getName();
        settleNpcRansom(server, record, captor, victim, state.getDemandId(), state.getAmount(),
                "mcacrime.ransom.npc.paid_by_human", payerDisplay);
        payer.sendSystemMessage(Component.translatable("mcacrime.ransom.paid", active.format(state.getAmount())));
        return new Outcome(1, state.getAmount());
    }

    // ------------------------------------------------------------------ tick re-validation & autonomous NPC pay

    /** Expires stale demands, resolves autonomous NPC payers, and fails invalid/rescued/jailed demands. */
    public static void validateOpenDemands(MinecraftServer server) {
        if (!dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) {
            return;
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        for (RansomState state : world.ransoms()) {
            CustodyRecord record = world.getCustody(state.getVictim());
            if (state.getStatus() == RansomStatus.NEEDS_RECONCILIATION) {
                if (record == null || record.isLawful()) {
                    world.removeRansom(state.getVictim());
                }
                continue;
            }
            if (state.getStatus().isTerminal()) {
                world.removeRansom(state.getVictim());
                continue;
            }

            boolean validCustodyOwner = record != null && !record.isLawful()
                    && (state.isNpcCaptor()
                    ? record.getOwner().isNpcCaptor(state.getCaptor())
                    : record.getOwner().isKidnapper(state.getCaptor()))
                    && (state.getCustodyId() == null || state.getCustodyId().equals(record.getCustodyId()));

            RansomStatus fail = null;
            LivingEntity victim = record != null ? resolveVictim(server, record) : null;
            if (record == null || !validCustodyOwner) {
                fail = RansomStatus.FAILED_RESCUED;
            } else if (record.isLawful()) {
                fail = RansomStatus.FAILED_JAILED;
            } else if (state.isNpcCaptor() && (victim == null || !victim.isAlive())) {
                fail = RansomStatus.FAILED_VICTIM_GONE;
            } else if (now >= state.getExpiresAtGameTime()) {
                fail = RansomStatus.EXPIRED;
            }
            if (fail != null) {
                state.setStatus(fail);
                world.removeRansom(state.getVictim());
                notifyFail(server, state, fail);
                if (victim instanceof ServerPlayer sp) {
                    CrimeNetwork.sendCaptiveStatus(sp);
                }
                continue;
            }

            if (!state.isNpcCaptor()) {
                continue;
            }

            Currency active = Currencies.active();
            if (!active.supportsNpcTransactions() || !c.enableNpcKidnapRansom.get()) {
                state.setStatus(RansomStatus.CANCELLED);
                world.removeRansom(state.getVictim());
                if (victim instanceof ServerPlayer sp) {
                    sp.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.unsupported_currency"));
                    CrimeNetwork.sendCaptiveStatus(sp);
                }
                continue;
            }

            LivingEntity captor = findLivingAcrossLevels(server, state.getCaptor());
            if (captor == null || !captor.isAlive()) {
                state.setStatus(RansomStatus.FAILED_RESCUED);
                world.removeRansom(state.getVictim());
                notifyFail(server, state, RansomStatus.FAILED_RESCUED);
                continue;
            }

            if (state.isPayerNpc()) {
                if (now >= state.getRespondAtGameTime()) {
                    processNpcAutonomousResponse(server, world, state, record, captor, victim, active, now);
                }
            } else if (state.getCandidateDeadlineGameTime() > 0L
                    && now >= state.getCandidateDeadlineGameTime()
                    && !state.getRemainingQueue().isEmpty()) {
                ServerPlayer human = state.getPayer() == null ? null : server.getPlayerList().getPlayer(state.getPayer());
                if (human != null) {
                    human.sendSystemMessage(Component.translatable("mcacrime.ransom.fail.expired"));
                }
                advanceOrCloseNpcDemand(server, world, state, victim, "timeout", now);
            }
        }
    }

    private static void processNpcAutonomousResponse(MinecraftServer server, CrimeWorldData world,
                                                     RansomState state, CustodyRecord record,
                                                     LivingEntity captor, LivingEntity victim,
                                                     Currency active, long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        long amount = state.getAmount();
        if (state.getTier() == PayerTier.VILLAGE_AUTHORITY) {
            if (!c.enableVillageRansomFallback.get()) {
                advanceOrCloseNpcDemand(server, world, state, victim, "disabled", now);
                return;
            }
            OptionalInt villageId = resolveVillageId(record, victim, captor);
            String treasury = treasuryKey(record, villageId);
            long available = world.treasuryBalance(treasury, c.villageTreasuryInitialBalance.get());
            if (checkNpcPayment(state, record, victim.isAlive(), captor.isAlive(), available,
                    active.supportsNpcTransactions()) != NpcPaymentCheck.PAYABLE) {
                if (victim instanceof ServerPlayer sp) {
                    sp.sendSystemMessage(Component.translatable("mcacrime.ransom.treasury_empty"));
                }
                advanceOrCloseNpcDemand(server, world, state, victim, "treasury_empty", now);
                return;
            }
            TransactionReceipt receipt = EconomicTransactionService.transferTreasuryToNpcEscrow(
                    world, state.getDemandId(), TransactionReason.VILLAGE_RANSOM,
                    treasury, c.villageTreasuryInitialBalance.get(), captor.getUUID(), amount, now);
            handleNpcReceiptOutcome(server, world, state, record, captor, victim, active, receipt,
                    "mcacrime.ransom.npc.paid_by_village",
                    Component.translatable("mcacrime.ransom.village_payer").getString());
            return;
        }

        if (!c.enableNpcFamilyAutoPay.get() || state.getPayer() == null) {
            advanceOrCloseNpcDemand(server, world, state, victim, "disabled", now);
            return;
        }

        UUID payerUuid = state.getPayer();
        LivingEntity loadedNpc = findLivingAcrossLevels(server, payerUuid);
        ServerLevel level = victim.level() instanceof ServerLevel sl ? sl : server.overworld();
        boolean deceased = McaCompat.isDeceasedInFamilyTree(level, payerUuid);
        boolean adult = loadedNpc == null ? state.getTier() == PayerTier.SPOUSE || state.getTier() == PayerTier.PARENT
                : (loadedNpc.isAlive() && McaCompat.isAdult(loadedNpc));
        int hearts = loadedNpc != null && victim instanceof ServerPlayer vp ? McaCompat.getHearts(vp, loadedNpc) : 0;
        String personality = loadedNpc != null ? McaCompat.getPersonalityName(loadedNpc) : null;
        boolean responderOrGuard = loadedNpc != null
                && (McaCompat.isGuard(loadedNpc) || EntitySelectors.isResponder(loadedNpc));
        boolean hostile = (loadedNpc != null && (isHostileTo(loadedNpc, victim) || responderOrGuard))
                || hearts < -5
                || world.isCaptive(payerUuid);

        RansomWillingness.Decision decision = RansomWillingness.evaluate(
                new RansomWillingness.Input(
                        state.getTier(), hearts, personality,
                        adult, deceased, hostile,
                        payerUuid.equals(captor.getUUID()), payerUuid.equals(victim.getUUID())),
                loyaltySettings(c), c.npcRansomLoyaltyThreshold.get());
        if (!decision.willing()) {
            McaCrime.LOGGER.debug("NPC ransom {} refused by {} (reason={}, score={}, hearts={}, personality={}, adult={}, deceased={}, hostile={})",
                    state.getDemandId(), payerUuid, decision.reasonKey(), decision.score(), hearts, personality, adult, deceased, hostile);
            if (victim instanceof ServerPlayer sp) {
                sp.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.refused_loyalty",
                        displayName(state)));
            }
            advanceOrCloseNpcDemand(server, world, state, victim, decision.reasonKey(), now);
            return;
        }

        VillagerPurse savings = CrimeMemoryService.householdSavings(server, payerUuid, now / 24000L);
        long available = savings == null ? 0L : Math.max(0L, savings.balance());
        if (checkNpcPayment(state, record, victim.isAlive(), captor.isAlive(), available,
                active.supportsNpcTransactions()) != NpcPaymentCheck.PAYABLE) {
            if (victim instanceof ServerPlayer sp) {
                sp.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.insufficient_funds",
                        displayName(state), active.format(amount)));
            }
            advanceOrCloseNpcDemand(server, world, state, victim, "insufficient_funds", now);
            return;
        }

        // Re-verify custody immediately before transfer so a racing rescue or arrest wins cleanly.
        CustodyRecord freshCustody = world.getCustody(victim.getUUID());
        if (freshCustody == null || freshCustody.isLawful()
                || !freshCustody.getOwner().isNpcCaptor(state.getCaptor())
                || (state.getCustodyId() != null && !state.getCustodyId().equals(freshCustody.getCustodyId()))) {
            state.setStatus(RansomStatus.FAILED_RESCUED);
            world.removeRansom(victim.getUUID());
            notifyFail(server, state, RansomStatus.FAILED_RESCUED);
            return;
        }

        TransactionReceipt receipt = EconomicTransactionService.transferVillagerSavingsToNpcEscrow(
                world, state.getDemandId(), TransactionReason.RANSOM,
                payerUuid, savings, captor.getUUID(), amount, now);
        handleNpcReceiptOutcome(server, world, state, freshCustody, captor, victim, active, receipt,
                "mcacrime.ransom.npc.paid_by_npc", displayName(state));
    }

    private static void handleNpcReceiptOutcome(MinecraftServer server, CrimeWorldData world, RansomState state,
                                                CustodyRecord record, LivingEntity captor, LivingEntity victim,
                                                Currency active, TransactionReceipt receipt,
                                                String paidMessageKey, String payerDisplayName) {
        if (receipt.state() == TransactionReceipt.State.NEEDS_RECONCILIATION) {
            state.setStatus(RansomStatus.NEEDS_RECONCILIATION);
            world.setDirty();
            McaCrime.LOGGER.warn("NPC ransom {} returned NEEDS_RECONCILIATION; keeping captive deadline intact without retrying debit",
                    state.getDemandId());
            if (victim instanceof ServerPlayer sp) {
                CrimeNetwork.sendCaptiveStatus(sp);
                sp.sendSystemMessage(Component.translatable("mcacrime.ransom.fail.reconciliation"));
            }
            return;
        }
        if (!receipt.delivered()) {
            advanceOrCloseNpcDemand(server, world, state, victim, "rejected",
                    victim.level().getGameTime());
            return;
        }
        state.setStatus(RansomStatus.PAID);
        world.removeRansom(state.getVictim());
        settleNpcRansom(server, record, captor, victim, state.getDemandId(), state.getAmount(),
                paidMessageKey, payerDisplayName);
    }

    private static void advanceOrCloseNpcDemand(MinecraftServer server, CrimeWorldData world, RansomState state,
                                                @Nullable LivingEntity victim, String reason, long now) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (!state.getRemainingQueue().isEmpty()) {
            RansomState.CandidateEntry peek = state.getRemainingQueue().get(0);
            long nextAmount = RansomCalculator.amount(c.ransomBaseAmount.get(), tierMultiplier(peek.tier()));
            long responseWindow = Math.max(20L, c.npcFamilyRansomResponseTicks.get());
            long nextRespondAt = peek.npc() ? Math.min(state.getExpiresAtGameTime() - 1L, now + responseWindow) : 0L;
            long nextCandidateDeadline = !peek.npc() && state.getRemainingQueue().size() > 1
                    ? Math.min(state.getExpiresAtGameTime(), now + Math.max(1200L, responseWindow * 3L))
                    : state.getExpiresAtGameTime();
            if (state.advanceToNextCandidate(nextAmount, nextRespondAt, nextCandidateDeadline)) {
                world.putRansom(state);
                if (victim instanceof ServerPlayer sp) {
                    CrimeNetwork.sendCaptiveStatus(sp);
                    notifyNpcDemandContact(server, state, sp, now);
                } else if (!state.isPayerNpc() && state.getPayer() != null) {
                    ServerPlayer human = server.getPlayerList().getPlayer(state.getPayer());
                    if (human != null) {
                        notifyHumanCandidate(human, state);
                    }
                }
                return;
            }
        }
        RansomStatus terminal = "timeout".equals(reason) ? RansomStatus.EXPIRED : RansomStatus.DECLINED;
        state.setStatus(terminal);
        world.removeRansom(state.getVictim());
        if (victim instanceof ServerPlayer sp) {
            CrimeNetwork.sendCaptiveStatus(sp);
            sp.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.none_helped"));
        }
    }

    private static void notifyNpcDemandContact(MinecraftServer server, RansomState state, ServerPlayer victim, long now) {
        Component formatted = Currencies.active().format(state.getAmount());
        long remainingSec = Math.max(1L, (state.getExpiresAtGameTime() - now) / 20L);
        String contact = displayName(state);
        victim.sendSystemMessage(Component.translatable("mcacrime.ransom.npc.opened",
                formatted, contact, remainingSec));
        if (!state.isPayerNpc() && state.getPayer() != null) {
            ServerPlayer human = server.getPlayerList().getPlayer(state.getPayer());
            if (human != null) {
                notifyHumanCandidate(human, state);
            }
        }
    }

    private static void notifyHumanCandidate(ServerPlayer human, RansomState state) {
        String shortId = state.getDemandId() == null ? "" : state.getDemandId().toString().substring(0, 8);
        String victimName = resolveNameFromServer(human.getServer(), state.getVictim());
        Component notice = Component.translatable("mcacrime.ransom.npc.human_notice",
                victimName, Currencies.active().format(state.getAmount()), shortId);
        if (!shortId.isEmpty()) {
            Component acceptBtn = Component.translatable("mcacrime.ransom.npc.button_accept")
                    .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                            .withClickEvent(new ClickEvent(
                                    ClickEvent.Action.RUN_COMMAND,
                                    "/crime payransom " + shortId)));
            Component declineBtn = Component.translatable("mcacrime.ransom.npc.button_decline")
                    .withStyle(style -> style.withColor(ChatFormatting.RED)
                            .withClickEvent(new ClickEvent(
                                    ClickEvent.Action.RUN_COMMAND,
                                    "/crime declineransom " + shortId)));
            notice = notice.copy().append(" ").append(acceptBtn).append(" ").append(declineBtn);
        }
        human.sendSystemMessage(notice);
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
    /** Why a payment against an open NPC-captor demand may or may not go through. */
    enum NpcPaymentCheck {
        PAYABLE,
        RESCUED,
        JAILED,
        CAPTOR_CHANGED,
        VICTIM_GONE,
        UNSUPPORTED_CURRENCY,
        INSUFFICIENT
    }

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

    static NpcPaymentCheck checkNpcPayment(RansomState demand, @Nullable CustodyRecord custody, boolean victimAlive,
                                           boolean captorValid, long balance, boolean currencySupported) {
        if (!currencySupported) {
            return NpcPaymentCheck.UNSUPPORTED_CURRENCY;
        }
        if (custody == null) {
            return NpcPaymentCheck.RESCUED;
        }
        if (custody.isLawful()) {
            return NpcPaymentCheck.JAILED;
        }
        if (demand.getCustodyId() != null && !demand.getCustodyId().equals(custody.getCustodyId())) {
            return NpcPaymentCheck.RESCUED;
        }
        if (!captorValid || demand.getCaptor() == null || !custody.getOwner().isNpcCaptor(demand.getCaptor())) {
            return NpcPaymentCheck.CAPTOR_CHANGED;
        }
        if (!victimAlive) {
            return NpcPaymentCheck.VICTIM_GONE;
        }
        return balance < demand.getAmount() ? NpcPaymentCheck.INSUFFICIENT : NpcPaymentCheck.PAYABLE;
    }

    private static void settle(MinecraftServer server, CustodyRecord record, ServerPlayer captor,
                               LivingEntity victim, UUID demandId, long amount) {
        settleInOrder(
                () -> CustodyService.release(server, record.getCaptive(), CustodyReleaseReason.RANSOM_PAID),
                () -> dev.otectus.mcacrime.incident.IncidentService.commitRansom(demandId, captor, victim,
                        (ServerLevel) victim.level(), amount),
                demandId);
    }

    private static void settleNpcRansom(MinecraftServer server, CustodyRecord record, LivingEntity captor,
                                        LivingEntity victim, UUID demandId, long amount,
                                        String paidMessageKey, String payerDisplayName) {
        settleInOrder(
                () -> {
                    CustodyService.releaseQuiet(server, record.getCaptive(), CustodyReleaseReason.RANSOM_PAID);
                    TetherService.endEscort(server, record.getCaptive(), TetherService.DetachReason.ADMINISTRATIVE);
                    if (victim instanceof ServerPlayer sp) {
                        CrimeNetwork.sendCaptiveStatus(sp);
                        sp.sendSystemMessage(Component.translatable(
                                paidMessageKey, payerDisplayName, Currencies.active().format(amount)));
                    }
                },
                () -> {
                    if (victim.level() instanceof ServerLevel sl) {
                        dev.otectus.mcacrime.incident.IncidentService.commitNpcRansom(
                                demandId, captor, victim, sl, amount);
                    }
                },
                demandId);
    }

    /** The settlement order on its own: the release first, and the audit whatever the release did. */
    static void settleInOrder(Runnable release, Runnable audit, UUID demandId) {
        try {
            release.run();
        } catch (RuntimeException failure) {
            McaCrime.LOGGER.error(
                    "Ransom {} was paid but releasing the captive failed; /crime release frees them",
                    demandId, failure);
        }
        try {
            audit.run();
        } catch (RuntimeException failure) {
            McaCrime.LOGGER.warn("Ransom {} audit/notification failed after captive release", demandId, failure);
        }
    }

    private static int failDemand(CrimeWorldData world, RansomState state, RansomStatus status, ServerPlayer payer) {
        state.setStatus(status);
        world.removeRansom(state.getVictim());
        payer.sendSystemMessage(Component.translatable(failKey(status)));
        return 0;
    }

    private static int failNpcDemand(MinecraftServer server, CrimeWorldData world, RansomState state,
                                     RansomStatus status, ServerPlayer payer) {
        state.setStatus(status);
        world.removeRansom(state.getVictim());
        payer.sendSystemMessage(Component.translatable(failKey(status)));
        ServerPlayer victim = server.getPlayerList().getPlayer(state.getVictim());
        if (victim != null) {
            CrimeNetwork.sendCaptiveStatus(victim);
        }
        return 0;
    }

    private static void notifyFail(MinecraftServer server, RansomState state, RansomStatus status) {
        if (!state.isNpcCaptor() && state.getCaptor() != null) {
            ServerPlayer captor = server.getPlayerList().getPlayer(state.getCaptor());
            if (captor != null) {
                captor.sendSystemMessage(Component.translatable(failKey(status)));
            }
        }
        if (state.getPayer() != null && !state.isPayerNpc()) {
            ServerPlayer payer = server.getPlayerList().getPlayer(state.getPayer());
            if (payer != null) {
                payer.sendSystemMessage(Component.translatable(failKey(status)));
            }
        }
        if (state.isNpcCaptor() && state.getVictim() != null) {
            ServerPlayer victim = server.getPlayerList().getPlayer(state.getVictim());
            if (victim != null) {
                victim.sendSystemMessage(Component.translatable(failKey(status)));
                CrimeNetwork.sendCaptiveStatus(victim);
            }
        }
    }

    private static String failKey(RansomStatus status) {
        return switch (status) {
            case FAILED_VICTIM_GONE -> "mcacrime.ransom.fail.victim";
            case FAILED_JAILED -> "mcacrime.ransom.fail.jailed";
            case FAILED_RESCUED -> "mcacrime.ransom.fail.rescued";
            case EXPIRED -> "mcacrime.ransom.fail.expired";
            case NEEDS_RECONCILIATION -> "mcacrime.ransom.fail.reconciliation";
            default -> "mcacrime.ransom.fail.cancelled";
        };
    }

    private record NpcCandidateMeta(UUID uuid, boolean npc, String name) {
    }

    private record NpcCandidatePool(List<PayerResolver.Candidate> resolverCandidates,
                                    Map<UUID, NpcCandidateMeta> metaByUuid) {
    }

    private static NpcCandidatePool gatherNpcEncounterCandidates(
            MinecraftServer server, CrimeWorldData world, ServerPlayer victim, LivingEntity captor,
            ResourceLocation holdDim, OptionalInt villageId, long now) {
        List<PayerResolver.Candidate> candidates = new ArrayList<>();
        Map<UUID, NpcCandidateMeta> metaByUuid = new LinkedHashMap<>();
        if (!McaCompat.isRelationshipApiAvailable()) {
            return new NpcCandidatePool(candidates, metaByUuid);
        }
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        ServerLevel victimLevel = victim.serverLevel();
        UUID victimId = victim.getUUID();
        Set<UUID> seen = new LinkedHashSet<>();

        List<UUID> spouseIds = new ArrayList<>();
        McaCompat.getSpouseUuid(victim).ifPresent(spouseIds::add);
        McaCompat.getFamilyTreePartner(victimLevel, victimId).ifPresent(spouseIds::add);
        for (UUID u : spouseIds) {
            addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                    victimLevel, u, PayerTier.SPOUSE, holdDim, villageId, now);
        }

        List<UUID> parentIds = new ArrayList<>(McaCompat.getParentUuids(victim));
        parentIds.addAll(McaCompat.getFamilyTreeParentUuids(victimLevel, victimId));
        for (UUID u : parentIds) {
            addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                    victimLevel, u, PayerTier.PARENT, holdDim, villageId, now);
        }

        List<UUID> childIds = new ArrayList<>(McaCompat.getChildUuids(victim));
        childIds.addAll(McaCompat.getFamilyTreeChildUuids(victimLevel, victimId));
        for (UUID u : childIds) {
            addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                    victimLevel, u, PayerTier.ADULT_CHILD, holdDim, villageId, now);
        }

        List<UUID> siblingIds = new ArrayList<>(McaCompat.getSiblingUuids(victim));
        siblingIds.addAll(McaCompat.getFamilyTreeSiblingUuids(victimLevel, victimId));
        for (UUID u : siblingIds) {
            addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                    victimLevel, u, PayerTier.SIBLING, holdDim, villageId, now);
        }

        int gen = Math.max(1, c.familyLoyaltyGenerations.get());
        List<UUID> extendedIds = new ArrayList<>(McaCompat.getCloseRelativeUuids(victim, gen));
        extendedIds.addAll(McaCompat.getFamilyTreeRelativeUuids(victimLevel, victimId, gen));
        for (UUID u : extendedIds) {
            addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                    victimLevel, u, PayerTier.CLOSE_RELATIVE, holdDim, villageId, now);
        }

        if (c.enableCloseFriendTier.get() && c.enableNpcFamilyAutoPay.get()) {
            for (LivingEntity villager : victimLevel.getEntitiesOfClass(LivingEntity.class,
                    victim.getBoundingBox().inflate(64.0D),
                    e -> e.isAlive() && McaCompat.isMcaVillager(e) && !seen.contains(e.getUUID()))) {
                if (McaCompat.getHearts(victim, villager) >= FRIEND_HEART_THRESHOLD) {
                    addNpcEncounterCandidate(candidates, metaByUuid, seen, server, world, victim, captor,
                            victimLevel, villager.getUUID(), PayerTier.CLOSE_FRIEND, holdDim, villageId, now);
                }
            }
        }
        return new NpcCandidatePool(candidates, metaByUuid);
    }

    private static void addNpcEncounterCandidate(
            List<PayerResolver.Candidate> candidates,
            Map<UUID, NpcCandidateMeta> metaByUuid,
            Set<UUID> seen,
            MinecraftServer server,
            CrimeWorldData world,
            ServerPlayer victim,
            LivingEntity captor,
            ServerLevel victimLevel,
            @Nullable UUID uuid,
            PayerTier tier,
            ResourceLocation holdDim,
            OptionalInt villageId,
            long now) {
        if (uuid == null || uuid.equals(victim.getUUID()) || uuid.equals(captor.getUUID()) || !seen.add(uuid)) {
            return;
        }
        if (world.isCaptive(uuid) || !cooldownsReady(world, victim.getUUID(), uuid, holdDim, villageId, now)) {
            return;
        }
        ServerPlayer human = server.getPlayerList().getPlayer(uuid);
        if (human != null) {
            if (human.isSpectator() || JailService.isJailed(human)) {
                return;
            }
            candidates.add(new PayerResolver.Candidate(uuid, tier, true, true));
            metaByUuid.put(uuid, new NpcCandidateMeta(uuid, false, human.getGameProfile().getName()));
            return;
        }
        if (McaCompat.isPlayerInFamilyTree(victimLevel, uuid)) {
            return;
        }
        if (!McaCrimeConfig.COMMON.enableNpcFamilyAutoPay.get()) {
            return;
        }
        if (McaCompat.isDeceasedInFamilyTree(victimLevel, uuid)) {
            return;
        }
        LivingEntity npc = findLivingAcrossLevels(server, uuid);
        boolean adult;
        if (npc != null) {
            if (!npc.isAlive() || McaCompat.isGuard(npc) || EntitySelectors.isResponder(npc) || isHostileTo(npc, victim)) {
                return;
            }
            adult = McaCompat.isAdult(npc);
        } else {
            adult = tier == PayerTier.SPOUSE || tier == PayerTier.PARENT;
        }
        if (!adult) {
            return;
        }
        String name = npc != null
                ? McaCompat.getVillagerDisplayName(npc).getString()
                : McaCompat.getFamilyTreeName(victimLevel, uuid)
                .orElseGet(() -> Component.translatable("mcacrime.ransom.relative_fallback").getString());
        candidates.add(new PayerResolver.Candidate(uuid, tier, true, true));
        metaByUuid.put(uuid, new NpcCandidateMeta(uuid, true, name));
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

    private static OptionalInt resolveVillageId(CustodyRecord record, LivingEntity victim, @Nullable LivingEntity captor) {
        OptionalInt id = McaCompat.getHomeVillageId(victim);
        if (id.isPresent()) {
            return id;
        }
        return captor == null ? OptionalInt.empty() : McaCompat.getHomeVillageId(captor);
    }

    @Nullable
    private static RansomState selectDemandForPayer(MinecraftServer server, CrimeWorldData world,
                                                     ServerPlayer payer, @Nullable String selector) {
        List<RansomState> open = findOpenDemandsForPayer(world, payer.getUUID());
        if (open.isEmpty()) {
            refuse(payer, "mcacrime.ransom.none");
            return null;
        }
        if (selector == null || selector.isBlank()) {
            if (open.size() == 1) {
                return open.get(0);
            }
            StringBuilder list = new StringBuilder();
            for (RansomState s : open) {
                if (!list.isEmpty()) list.append(", ");
                String shortId = s.getDemandId() == null ? "?" : s.getDemandId().toString().substring(0, 8);
                list.append(resolveNameFromServer(server, s.getVictim())).append(" (").append(shortId).append(')');
            }
            payer.sendSystemMessage(Component.translatable("mcacrime.ransom.select_multiple", list.toString()));
            return null;
        }
        String needle = selector.trim().toLowerCase(Locale.ROOT);
        List<RansomState> matches = new ArrayList<>();
        for (RansomState s : open) {
            String victimName = resolveNameFromServer(server, s.getVictim()).toLowerCase(Locale.ROOT);
            String idStr = s.getDemandId() == null ? "" : s.getDemandId().toString().toLowerCase(Locale.ROOT);
            if (victimName.equals(needle) || victimName.startsWith(needle) || idStr.startsWith(needle)) {
                matches.add(s);
            }
        }
        if (matches.size() == 1) {
            return matches.get(0);
        }
        refuse(payer, matches.isEmpty() ? "mcacrime.ransom.none" : "mcacrime.ransom.select_ambiguous");
        return null;
    }

    private static List<RansomState> findOpenDemandsForPayer(CrimeWorldData world, UUID payer) {
        List<RansomState> list = new ArrayList<>();
        for (RansomState state : world.ransoms()) {
            if (state.getStatus() == RansomStatus.OPEN && !state.isPayerNpc() && payer.equals(state.getPayer())) {
                list.add(state);
            }
        }
        return list;
    }

    /** Whether {@code payerId} currently has an open human ransom demand awaiting payment. */
    public static boolean hasPendingDemandFor(@Nullable MinecraftServer server, UUID payerId) {
        return server != null && payerId != null
                && !findOpenDemandsForPayer(CrimeWorldData.get(server), payerId).isEmpty();
    }

    @Nullable
    private static LivingEntity resolveVictim(MinecraftServer server, CustodyRecord record) {
        if (record.isCaptivePlayer()) {
            ServerPlayer listed = server.getPlayerList().getPlayer(record.getCaptive());
            return listed != null ? listed : findLivingAcrossLevels(server, record.getCaptive());
        }
        ServerLevel level = JailService.resolveLevel(server, record.getHoldDim());
        Entity e = level == null ? null : level.getEntity(record.getCaptive());
        return e instanceof LivingEntity living ? living : null;
    }

    @Nullable
    private static LivingEntity findLivingAcrossLevels(MinecraftServer server, @Nullable UUID id) {
        if (server == null || id == null) {
            return null;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) {
            return player;
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            Entity e = lvl.getEntity(id);
            if (e instanceof LivingEntity living) {
                return living;
            }
        }
        return null;
    }

    private static boolean isHostileTo(LivingEntity npc, LivingEntity victim) {
        if (McaCompat.getActiveAttackTarget(npc).filter(t -> victim.getUUID().equals(t.getUUID())).isPresent()) {
            return true;
        }
        if (victim instanceof ServerPlayer sp && McaCompat.isMcaVillager(npc)) {
            return McaCompat.getHearts(sp, npc) < -5;
        }
        return false;
    }

    private static FamilyLoyalty.Settings loyaltySettings(McaCrimeConfig.Common c) {
        return new FamilyLoyalty.Settings(
                c.loyaltyHeartsWeight.get(),
                c.loyaltyThreshold.get(),
                c.loyaltyTierBonusSpouse.get(),
                c.loyaltyTierBonusImmediate.get(),
                c.loyaltyTierBonusExtended.get(),
                new LinkedHashSet<>(c.loyalPersonalities.get()),
                new LinkedHashSet<>(c.lawfulPersonalities.get()),
                c.personalityLoyaltyBonus.get(),
                c.personalityLoyaltyPenalty.get(),
                c.loyaltyMaxCrimeHeat.get());
    }

    private static String displayName(RansomState state) {
        if (state.getPayerName() != null && !state.getPayerName().isBlank()) {
            return state.getPayerName();
        }
        if (state.getTier() == PayerTier.VILLAGE_AUTHORITY) {
            return Component.translatable("mcacrime.ransom.village_payer").getString();
        }
        return Component.translatable("mcacrime.ransom.relative_fallback").getString();
    }

    private static String resolveNameFromServer(@Nullable MinecraftServer server, @Nullable UUID uuid) {
        if (server == null || uuid == null) {
            return "Unknown";
        }
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        if (player != null) {
            return player.getGameProfile().getName();
        }
        LivingEntity living = findLivingAcrossLevels(server, uuid);
        if (living != null) {
            return living.getDisplayName().getString();
        }
        return uuid.toString().substring(0, 8);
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
