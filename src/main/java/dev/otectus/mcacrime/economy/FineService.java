package dev.otectus.mcacrime.economy;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.event.FinePaidEvent;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.economy.account.EconomicTransactionService;
import dev.otectus.mcacrime.economy.account.PurseAccess;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.ledger.CrimeCaseService;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.relationship.RelationshipConsequences;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /crime payfine} (spec §6.1): clears Wanted status by paying an emerald fine. Server-authoritative
 * and atomic — the charge either fully succeeds (then Heat is cleared via the {@link CrimeState} chokepoint)
 * or nothing is taken. Severe (jailable) Heat and barred Red players are rejected with a clear message.
 *
 * <p>Payment now also <b>settles specific cases</b>. The money moving was never the interesting part;
 * what makes a fine mean something is that the ledger afterwards says which offences were answered
 * for. Without that, a player who paid still had every case open against them and no companion mod
 * could tell restitution from a coincidence.
 */
public final class FineService {

    private FineService() {
    }

    /** The outcome of a payment, for the typed API and for the command wrapper alike. */
    public record Payment(boolean paid, UUID transactionId, List<UUID> settledCaseIds,
                          long amount, long oldHeat, long newHeat, String messageKey) {
    }

    /**
     * The command entry point. Behaviour is unchanged from the player's point of view: one payment,
     * all Heat cleared, the same messages.
     */
    public static int payFine(ServerPlayer player) {
        Payment payment = pay(player, List.of(), true);
        return payment.paid() ? 1 : 0;
    }

    /**
     * Pays a fine, settling either the given cases or the oldest actionable ones.
     *
     * @param requestedCaseIds exact cases to settle, or empty to let the server choose oldest-first
     * @param payAll           clear all Heat only for an automatic whole-record selection outside an encounter
     */
    public static Payment pay(ServerPlayer player, List<UUID> requestedCaseIds, boolean payAll) {
        var encounter = dev.otectus.mcacrime.enforcement.GuardChallengeService.open(player.getUUID());
        if (encounter != null && !encounter.acceptsSelection(requestedCaseIds)) {
            player.sendSystemMessage(Component.translatable("mcacrime.fine.stale"));
            return refused(CrimeState.getHeat(player), "mcacrime.fine.stale");
        }
        if (encounter != null)
            return dev.otectus.mcacrime.enforcement.GuardChallengeService.payFine(player,
                    encounter.encounterId(), encounter.revision());
        MinecraftServer server = player.getServer();
        long now = server == null ? 0L : server.overworld().getGameTime();
        return pay(player, SettlementPolicy.quote(server == null ? null : CrimeWorldData.get(server),
                player.getUUID(), CrimeState.getHeat(player), CrimeState.getBand(player), requestedCaseIds, payAll, now));
    }

    /** Charges the server's already displayed and revalidated offer. */
    public static Payment pay(ServerPlayer player, SettlementQuote quote) {
        MinecraftServer server = player.getServer();
        CrimeWorldData data = server == null ? null : CrimeWorldData.get(server);
        long now = server == null ? 0L : server.overworld().getGameTime();
        if (server == null || !server.isSameThread() || !ServerMutationGate.allows(data)) {
            player.sendSystemMessage(Component.translatable("mcacrime.readonly"));
            return refused(CrimeState.getHeat(player), "mcacrime.readonly");
        }
        if (quote == null || !player.getUUID().equals(quote.offender()) || quote.heat() != CrimeState.getHeat(player)) {
            player.sendSystemMessage(Component.translatable("mcacrime.fine.stale"));
            return refused(CrimeState.getHeat(player), "mcacrime.fine.stale");
        }
        // Minted before the charge, not after, because the receipt the charge writes has to name it.
        UUID transactionId = UUID.randomUUID();
        return settle(player, quote, transactionId, amount -> charge(data, transactionId, player, amount, now));
    }

    static Payment settle(ServerPlayer player, SettlementQuote quote, UUID transactionId, Purse purse) {
        var server = player.serverLevel().getServer();
        var data = CrimeWorldData.get(server);
        long now = server.overworld().getGameTime();
        if (!server.isSameThread() || !player.getUUID().equals(quote.offender()) || data.transaction(transactionId) != null)
            return refused(CrimeState.getHeat(player), "mcacrime.fine.stale");
        List<CrimeCaseService.Resolved> notifications = new ArrayList<>();
        Payment payment = pay(data, now, quote,
                amount -> CrimeState.getHeat(player) == quote.heat() && purse.charge(amount),
                CrimeCaseService.ResolutionGate.ALLOW_ALL, transactionId,
                notifications::add);
        if (!payment.paid()) {
            // The amount is only interesting on the one refusal that quotes a price back at the player.
            player.sendSystemMessage("mcacrime.fine.need".equals(payment.messageKey())
                    ? Component.translatable(payment.messageKey(), Currencies.active().format(payment.amount()))
                    : Component.translatable(payment.messageKey()));
            return payment;
        }
        CrimeState.setHeat(player, payment.newHeat(), McaCrime.id("fine"), "fine:" + payment.transactionId());
        RelationshipConsequences.applyRestitution(player, payment.amount()); // §11.3: a fine repairs some community standing
        announce(notifications, CrimeCaseService.ResolutionSink.forServer(server));
        for (UUID settledId : payment.settledCaseIds()) {
            dev.otectus.mcacrime.news.CrimeNewsService.onFinePaid(server, settledId, payment.amount(), now);
        }

        MinecraftForge.EVENT_BUS.post(new FinePaidEvent(player, payment.transactionId(),
                payment.settledCaseIds(), payment.amount(), payment.oldHeat(), payment.newHeat()));
        // One merged message, not one per case: the player performed one act.
        player.sendSystemMessage(payment.settledCaseIds().isEmpty()
                ? Component.translatable("mcacrime.fine.paid", Currencies.active().format(payment.amount()))
                : Component.translatable("mcacrime.fine.paid_cases", Currencies.active().format(payment.amount()),
                        payment.settledCaseIds().size()));
        return payment;
    }

    /**
     * Where the money goes when a fine is charged. The player overload binds it to the active
     * currency; a test binds it to a counter, which is the only way to assert that nothing is debited
     * on a refusal without standing a server up to hold the emeralds.
     */
    @FunctionalInterface
    public interface Purse {
        /** Takes {@code amount} in full, or takes nothing and returns false. */
        boolean charge(long amount);
    }

    /**
     * The payment itself: eligibility, allocation, the charge, and the cases it settles.
     *
     * <p>Everything a {@link ServerPlayer} is needed for -- writing Heat back through the
     * {@link CrimeState} chokepoint, the restitution nudge, the event, the messages -- is deliberately
     * outside this method and applied by the caller from the {@link Payment} it returns. What is left
     * is the part that decides how much is owed and which charges it answers, which is the part worth
     * asserting on.
     *
     * @param heat  the offender's Heat at the moment of payment; the caller owns the capability
     * @param purse the debit, performed exactly once and only after the price is settled
     */
    public static Payment pay(CrimeWorldData data, long now, UUID offender, long heat, Band band,
                              List<UUID> requestedCaseIds, boolean payAll, Purse purse,
                              CrimeCaseService.ResolutionGate gate) {
        return pay(data, now, SettlementPolicy.quote(data, offender, heat, band, requestedCaseIds,
                payAll, now), purse, gate);
    }

    /**
     * Charges a quote.
     *
     * <p>The order below is the point of the method. The quote is checked for age and for cases that
     * moved under it, then every case is put to the {@link CrimeCaseService.ResolutionGate} while
     * nothing has been taken yet, and only then is the purse debited. Doing the preflight after the
     * charge -- which is what "debit, then resolve, and hope" amounts to -- means a refusal leaves the
     * player poorer and the case open, and there is no way back from that inside one tick.
     *
     * <p>Eligibility and crime pricing modifiers are checked again before debit.
     */
    public static Payment pay(CrimeWorldData data, long now, SettlementQuote quote, Purse purse,
                              CrimeCaseService.ResolutionGate gate) {
        return pay(data, now, quote, purse, gate, UUID.randomUUID());
    }

    /** The same, under an id the caller has already minted so a receipt can name it. */
    public static Payment pay(CrimeWorldData data, long now, SettlementQuote quote, Purse purse,
                              CrimeCaseService.ResolutionGate gate, UUID transactionId) {
        return pay(data, now, quote, purse, gate, transactionId, CrimeCaseService.ResolutionSink.NONE);
    }

    /**
     * The same again, announcing each case the payment settles through {@code sink}.
     *
     * <p>Settling a case is not only a write. It queues the companion mod's incident update and posts
     * {@code CrimeRecordResolvedEvent}, which is what makes paying a fine read publicly as making good
     * — and for one release, routing the payment through the ledger overload dropped both on the floor
     * without dropping the settlement, so the cases closed and nobody was told.
     */
    public static Payment pay(CrimeWorldData data, long now, SettlementQuote quote, Purse purse,
                              CrimeCaseService.ResolutionGate gate, UUID transactionId,
                              CrimeCaseService.ResolutionSink sink) {
        if (quote == null) {
            return refused(0L, SettlementQuote.RejectReason.NOTHING_OWED.messageKey());
        }
        if (!ServerMutationGate.allows(data)) return refused(quote.heat(), "mcacrime.readonly");
        if (quote.reject().isPresent()) {
            return refused(quote.heat(), quote.reject().get().messageKey());
        }
        if (quote.expired(now) || !current(data, quote)) {
            return refused(quote.heat(), SettlementQuote.RejectReason.STALE.messageKey());
        }
        List<CrimeRecord> beforePreflight = quote.caseIds().stream()
                .map(id -> data.recordById(id).orElseThrow()).toList();
        for (SettlementQuote.CaseRef ref : quote.cases()) {
            CrimeRecord record = data == null ? null : data.recordById(ref.id()).orElse(null);
            if (record != null && gate != null && !gate.allow(record, Resolution.FINED)) {
                // A veto is not a failed payment, because no payment happened: this is the one exit
                // that has to come before the purse is touched.
                return refused(quote.heat(), "mcacrime.fine.notfinable");
            }
        }
        // Preflight callbacks may mutate a case; never charge a quote invalidated by a callback.
        if (!current(data, quote) || beforePreflight.stream().anyMatch(record ->
                !data.recordById(record.id()).filter(record::equals).isPresent()))
            return refused(quote.heat(), SettlementQuote.RejectReason.STALE.messageKey());
        if (!purse.charge(quote.amount())) {
            return new Payment(false, null, List.of(), quote.amount(), quote.heat(), quote.heat(),
                    "mcacrime.fine.need");
        }

        // Charged exactly once, above. Everything below is bookkeeping on state we now own.
        List<UUID> settled = settleCases(data, now, quote.caseIds(), transactionId,
                CrimeCaseService.ResolutionGate.ALLOW_ALL, sink);

        long newHeat = Math.max(0L, quote.heat() - quote.heatCleared());
        return new Payment(true, transactionId, settled, quote.amount(), quote.heat(), newHeat,
                "mcacrime.fine.paid");
    }

    // ------------------------------------------------------------------ internals

    /**
     * The fine's debit, as a receipt.
     *
     * <p>A fine has no recipient — the money leaves the world rather than arriving anywhere — so the
     * credit half of the transfer is trivially successful. What the receipt buys is the debit side: a
     * durable record of what was taken, from whom and under which transaction, which is what a case
     * stamped {@code FINE_TRANSACTION} points at.
     */
    static boolean charge(CrimeWorldData data, UUID transactionId, ServerPlayer player,
                                  long amount, long now) {
        if (data == null) {
            return Currencies.active().tryCharge(player, amount, TransactionReason.FINE);
        }
        return EconomicTransactionService.transfer(data, transactionId, TransactionReason.FINE,
                Currencies.active().id().toString(), new PurseAccess() {
                    @Override
                    public long available() {
                        return Currencies.active().balance(player);
                    }

                    @Override
                    public long debit(long requested, TransactionReason reason) {
                        return Currencies.active().tryCharge(player, requested, reason) ? requested : 0L;
                    }

                    @Override
                    public boolean credit(long credited, TransactionReason reason) {
                        return true; // nobody is paid a fine; the debit is the whole transfer
                    }
                }, amount, false, player.getUUID(), null, now).delivered();
    }

    private static Payment refused(long heat, String messageKey) {
        return new Payment(false, null, List.of(), 0L, heat, heat, messageKey);
    }

    /**
     * Whether every case in the quote still stands where it stood when it was priced.
     *
     * <p>{@code resolutionRevision} moves on every disposition change, so this catches the case that
     * was pardoned, served, or settled by another payment between the offer and the click without
     * needing a lock over the ledger.
     */
    private static boolean current(CrimeWorldData data, SettlementQuote quote) {
        if (quote.cases().isEmpty()) {
            return true; // a Heat-only settlement prices no case and so has nothing to go stale
        }
        if (data == null) {
            return false;
        }
        for (SettlementQuote.CaseRef ref : quote.cases()) {
            CrimeRecord record = data.recordById(ref.id()).orElse(null);
            if (record == null || !record.offender().equals(quote.offender()) || !record.actionable()
                    || SettlementPolicy.mandatoryCustody(record, quote.heat())
                    || !SettlementPolicy.reference(record).equals(ref) || record.sentenceId() != null
                    || record.resolutionRevision() != ref.revision()) {
                return false;
            }
        }
        return true;
    }

    /** Marks each allocated case {@code FINED} and stamps the payment that settled it. */
    private static List<UUID> settleCases(CrimeWorldData data, long now, List<UUID> caseIds,
                                          UUID transactionId, CrimeCaseService.ResolutionGate gate,
                                          CrimeCaseService.ResolutionSink sink) {
        if (data == null || caseIds.isEmpty()) {
            return List.of();
        }
        List<UUID> settled = new ArrayList<>(caseIds.size());
        List<CrimeCaseService.Resolved> announcements = new ArrayList<>();
        for (UUID caseId : caseIds) {
            CrimeCaseService.Result result = CrimeCaseService.resolve(data, now, caseId, Resolution.FINED,
                    McaCrime.id("fine"), "fine:" + transactionId, null,
                    Map.of(CrimeContext.FINE_TRANSACTION, transactionId.toString()), false, gate, announcements::add);
            if (result.successful()) {
                settled.add(caseId);
            }
        }
        // Announce only after every selected case has committed, so listeners see the whole settlement.
        announce(announcements, sink);
        return settled;
    }

    private static void announce(List<CrimeCaseService.Resolved> announcements, CrimeCaseService.ResolutionSink sink) {
        if (sink != null) for (CrimeCaseService.Resolved announcement : announcements) {
            try { sink.announce(announcement); }
            catch (RuntimeException failure) {
                McaCrime.LOGGER.error("Fine committed but resolution notification failed for {}",
                        announcement.after().id(), failure);
            }
        }
    }
}
