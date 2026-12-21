package dev.otectus.mcacrime.enforcement;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.bounty.BountyService;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.economy.SentenceCalculator;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.SentenceAssignmentService;
import dev.otectus.mcacrime.memory.ReportService;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.facility.CrimeFacilityService;
import dev.otectus.mcacrime.jail.HoldingCellService;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailRegistry;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.OptionalLong;
import java.util.List;
import java.util.UUID;

/**
 * Turns a surrender into an actual arrest (spec §6.3, §7).
 *
 * <p>This is the piece that was missing. Surrendering to a guard reduced Heat by thirty and did nothing
 * else: {@code JailService.jail} had exactly one caller in the whole mod, the operator command, so no
 * sequence of in-game actions could ever put a player in a cell. A player who surrendered watched their
 * Heat drop, the guard stand down, and — because the surrender had not resolved anything — a fresh
 * challenge open ten ticks later.
 *
 * <p>An arrest here is four things in order: a sentence worked out from what the player actually did,
 * somewhere to serve it, lawful custody transferring the player to the law, and an escort to the cell.
 * Each step can decline, and declining is always better than a stuck state — the outcomes below are
 * reported rather than swallowed, because "there is nowhere to hold you" is a thing a player needs to
 * be told rather than a silence to interpret.
 */
public final class ArrestService {

    /** Why an arrest is happening, which decides how much proof it needs. */
    public enum Cause {
        /** The player asked. No warrant required: turning yourself in is always allowed. */
        VOLUNTARY_SURRENDER,
        /** A guard took them. Requires a basis, because taking somebody's liberty is the higher bar. */
        GUARD_INITIATED,
        /**
         * A bounty hunter brought them in (0.5.1).
         *
         * <p>No fresh basis is demanded, for the same reason a surrender does not need one: the
         * hunter already established it when they took the outlaw into custody, and re-deriving it at
         * the guard's feet would let an outlaw whose Heat decayed during the walk simply be let go
         * with the hunter unpaid.
         */
        DELIVERED
    }

    /** What came of it. Every value is a thing the caller can say out loud. */
    public enum Outcome {
        ARRESTED,
        /** Nothing to serve. The Heat reduction stands; the player simply walks. */
        NO_SENTENCE,
        /** No jail, no buildable ground. Refused rather than left half-applied. */
        NO_CELL,
        /** Already serving; the sentence was extended instead. */
        ALREADY_SERVING,
        /**
         * Custody could not be installed — somebody else holds them, or the hand-over from the hunter
         * found no record to hand over. Refused rather than arrested on paper only.
         */
        NO_CUSTODY,
        /** Being kidnapped, dead, spectating, or otherwise not arrestable right now. */
        REFUSED
    }

    private ArrestService() {
    }

    /**
     * Arrests {@code player}, if everything an arrest needs is available.
     *
     * <p>Every precondition is re-derived here. The challenge screen is a way of asking, never a source
     * of authority, so "the client said surrender" still has to pass every check the command would.
     */
    public static Outcome arrest(ServerPlayer player, @Nullable LivingEntity arrestingResponder, Cause cause) {
        return arrest(player, arrestingResponder, cause, OptionalLong.empty());
    }

    /**
     * The same arrest, sentenced against a Heat figure the caller has decided but not yet written.
     *
     * <p>{@link Cause#VOLUNTARY_SURRENDER} is the reason this exists. A surrender only writes its Heat
     * reduction once the arrest has succeeded, so by the time this runs the capability still holds the
     * pre-surrender number -- and sentencing from that would quietly delete the entire mechanical
     * payoff for giving yourself up. Passing the figure keeps the ordering safe and the sentence
     * correct at the same time.
     *
     * @param sentencingHeat the Heat to sentence from, or empty to read the player's current Heat
     */
    public static Outcome arrest(ServerPlayer player, @Nullable LivingEntity arrestingResponder,
                                 Cause cause, OptionalLong sentencingHeat) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null || !(player.level() instanceof ServerLevel level)
                || !player.isAlive() || player.isSpectator() || !ServerMutationGate.allows(server)) {
            return Outcome.REFUSED;
        }
        double authorityReach = cause == Cause.VOLUNTARY_SURRENDER
                ? McaCrimeConfig.COMMON.surrenderNearRadius.get() : McaCrimeConfig.COMMON.guardChallengeRadius.get();
        if (arrestingResponder != null && (!dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(arrestingResponder)
                || arrestingResponder.level() != level || !EntitySelectors.isResponder(arrestingResponder)
                || !arrestingResponder.hasLineOfSight(player)
                || arrestingResponder.distanceToSqr(player) > authorityReach * authorityReach)) return Outcome.REFUSED;
        if (cause == Cause.GUARD_INITIATED && arrestingResponder == null) return Outcome.REFUSED;
        if (arrestingResponder != null && (ResponderAssignments.isEscorting(server,
                arrestingResponder.getUUID(), player.getUUID()) || NpcCriminalPursuit.isAssignedElsewhere(
                arrestingResponder.getUUID(), player.getUUID()))) return Outcome.REFUSED;
        ArrestPhase currentPhase = ArrestStates.phaseOf(player);
        if (currentPhase == ArrestPhase.RESTRAINED || currentPhase == ArrestPhase.ESCORTING) {
            return Outcome.REFUSED;
        }
        UUID existingOwner = ArrestStates.owningGuard(player);
        if (currentPhase == ArrestPhase.SURRENDERED && existingOwner != null
                && (arrestingResponder == null || !existingOwner.equals(arrestingResponder.getUUID()))) {
            return Outcome.REFUSED;
        }
        CustodyRecord held = CrimeWorldData.get(server).getCustody(player.getUUID());
        if (held != null && !held.isLawful()) {
            // Being kidnapped is not a state you can be arrested out of. Somebody else is holding them
            // against the law, and the answer to that is a rescue, not a second set of chains.
            return Outcome.REFUSED;
        }
        // A bounty hunter's or a player officer's lawful hold is handed to the guard; a guard escorting
        // this player cannot be preempted by a second guard. Only a JAIL custody row (or paused escaped
        // sentence) may transition into a recapture booking.
        if (held != null && held.getOwner().type() != CustodyOwnerType.BOUNTY_HUNTER
                && held.getOwner().type() != CustodyOwnerType.OFFICER
                && (!JailService.isJailed(player) || held.getOwner().type() == CustodyOwnerType.GUARD)) {
            return Outcome.REFUSED;
        }

        List<CrimeRecord> assessed;
        // The royal decree this arrest answers (0.7.8): the arresting guard's own village's, or with no
        // guard, the decree of the village the player is giving themselves up in.
        UUID decree = null;
        if (arrestingResponder != null) {
            var decision = dev.otectus.mcacrime.justice.JusticeService.forGuard(level, arrestingResponder, player);
            assessed = decision.cases();
            decree = decision.decree();
        } else {
            // A jail may accept surrender without a guard present. It still has no licence to sweep
            // private or foreign cases into the term: resolve only evidence visible at the neutral
            // jail scope (which includes explicitly shareable reports when that policy permits it).
            assessed = dev.otectus.mcacrime.justice.JusticeService.forJurisdiction(level, player, null).cases();
            decree = dev.otectus.mcacrime.decree.DecreeService.inForceHere(player)
                    .map(dev.otectus.mcacrime.decree.Decree::id).orElse(null);
        }
        List<UUID> assessedCaseIds = assessed.stream().map(CrimeRecord::id).toList();
        int charges = assessedCaseIds.size();
        if (cause == Cause.GUARD_INITIATED && decree == null
                && !hasBasis(server, level, player, arrestingResponder, charges)) {
            return abort(player, Outcome.REFUSED, null);
        }
        // Who, if anybody, is owed a bounty for this arrest -- read before anything below can rewrite
        // the custody record out from under the answer.
        UUID hunter = held != null && held.getOwner() != null
                && held.getOwner().type() == CustodyOwnerType.BOUNTY_HUNTER
                ? held.getOwner().ownerUuid().orElse(null)
                : null;
        boolean officerHeld = held != null && held.getOwner() != null
                && held.getOwner().type() == CustodyOwnerType.OFFICER;

        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        long preSurrenderHeat = CrimeState.getHeat(player);
        long heat = sentencingHeat.orElse(preSurrenderHeat);
        long sentence = SentenceCalculator.sentenceFor(heat, CrimeState.getBand(player),
                charges, c.sentenceBaseTicks.get(), c.sentenceTicksPerHeat.get(),
                c.sentenceTicksPerCharge.get(), c.blueFineMultiplier.get(), c.maxJailCommandTicks.get());
        boolean voluntary = cause == Cause.VOLUNTARY_SURRENDER;
        if (voluntary) {
            // The waiver belongs in the number, not in an edit applied to a sentence afterwards.
            sentence = SentenceCalculator.afterSurrender(sentence, c.surrenderSentenceReductionPct.get());
        }
        sentence = Math.min(c.maxJailCommandTicks.get(), modifiedSentenceTicks(sentence, assessed));
        if (!JailService.isJailed(player)) {
            sentence = dev.otectus.mcacrime.economy.RepeatSentencing.apply(CrimeWorldData.get(server),
                    player.getUUID(), assessed, level.getGameTime(), sentence);
        }
        if (decree != null) {
            // A decree's term is the Crown's, and is the floor however the arrest came about (0.7.8).
            sentence = Math.max(sentence, Math.min(c.maxJailCommandTicks.get(),
                    dev.otectus.mcacrime.decree.DecreeService.sentenceTicks(server, decree)));
        }
        sentence = SentenceAssignmentService.applyPriorServedCredit(
                CrimeWorldData.get(server), assessedCaseIds, sentence);
        // A sentence already running is resumed, never re-priced. Recapture puts the prisoner back in
        // the jail they left; when that jail was a built cell, it came down with the escape, so there
        // is nothing to put them back in and the arrest raises a fresh cell for the same term instead:
        // same id, so the cell is built for the sentence it will hold; remaining time, so the escape
        // itself adds nothing to the clock. The jailbreak it filed is a case, and joins the term.
        JailState resuming = null;
        if (JailService.isJailed(player)) {
            JailState running = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
            if (running == null || !running.isEscaped()) {
                return JailService.recapture(player)
                        ? Outcome.ALREADY_SERVING
                        : abort(player, Outcome.NO_CELL, "mcacrime.arrest.no_cell");
            }
            double ceiling = c.jailAssignedMaxDistance.get();
            boolean nearbySameDim = running.hasValidAnchor()
                    && level.dimension().location().equals(running.getJailDim())
                    && running.getJailAnchor().distSqr(player.blockPosition()) <= ceiling * ceiling;
            if (cause == Cause.VOLUNTARY_SURRENDER && nearbySameDim && JailService.recapture(player)) {
                return Outcome.ALREADY_SERVING;
            }
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(server, player.getUUID());
            resuming = running;
            sentence = Math.max(1L, running.getRemainingOnlineTicks());
            // JAILED leads nowhere but out. The arrest record starts over for the walk to the selected cell.
            ArrestStates.clear(player);
        }
        if (resuming == null && charges <= 0 && heat <= 0L && decree == null) {
            return abort(player, Outcome.NO_SENTENCE, null);
        }

        // Record the arrest before anything can fail, so no failure path can leave the player marked as
        // surrendering with nothing behind it -- the hole the confrontation screen used to pour into.
        // GuardChallengeService may already have entered SURRENDERED just before invoking SurrenderService.
        if (ArrestStates.phaseOf(player) != ArrestPhase.SURRENDERED
                && !ArrestStates.surrendered(player, arrestingResponder == null ? null : arrestingResponder.getUUID(),
                        null)) {
            return abort(player, Outcome.REFUSED, null);
        }
        ArrestState state = ArrestStates.of(player);
        if (state != null) {
            state.setSurrenderCredited(voluntary);
            if (resuming != null) {
                state.setSentenceId(resuming.getSentenceId());
            }
        }
        UUID sentenceId = state == null ? UUID.randomUUID() : state.getSentenceId();

        JailAnchor destination = resolveDestination(server, level, player, arrestingResponder, sentenceId);
        if (destination == null) {
            return abort(player, Outcome.NO_CELL, "mcacrime.arrest.no_cell");
        }

        UUID custodian = arrestingResponder == null ? player.getUUID() : arrestingResponder.getUUID();
        boolean inCustody;
        if (hunter != null || officerHeld || (resuming != null && held != null && held.isLawful())) {
            // Already in lawful custody, so captureLawful would refuse. Custody passes from the hunter
            // -- or from the jail an escaped prisoner is still on the books of -- to the law in place,
            // exactly as it does at the end of an escort.
            inCustody = CustodyService.transferLawfulCustody(server, player.getUUID(),
                    CustodyOwner.guard(custodian));
            if (inCustody) {
                CustodyRecord updated = CrimeWorldData.get(server).getCustody(player.getUUID());
                if (updated != null) {
                    updated.setHoldAnchor(player.blockPosition(), level.dimension().location());
                    CrimeWorldData.get(server).putCustody(updated);
                }
            }
        } else {
            inCustody = CustodyService.captureLawful(server, player, CustodyOwner.guard(custodian),
                    player.blockPosition(), level.dimension().location()).ok();
        }
        if (!inCustody) {
            // The custody record is what the sentence, the escort and the release all hang off. An
            // arrest that carried on without one used to arm the escort anyway, and the discarded
            // refusal became a player walking to a cell nothing believed they were being taken to.
            HoldingCellService.releaseAndDismantle(server, player.getUUID());
            return abort(player, Outcome.NO_CUSTODY, "mcacrime.arrest.no_custody");
        }

        // The sentence kind, decided once, from the cases this arrest assessed (§3.19, M6.6). After
        // the binding and never before it: a capital mark on a sentence that failed to bind would
        // condemn somebody nobody is holding.
        SentenceAssignmentService.Assignment assignment = SentenceAssignmentService.assignResult(
                CrimeWorldData.get(server), player.getUUID(), sentenceId, assessedCaseIds, level.getGameTime());
        if (assignment.successful()) {
            if (resuming != null) {
                // The assignment is frozen from the first intake and only confirms the id here. What is
                // new since -- the jailbreak, anything done on the run -- is bound now; cases the term
                // already covers are skipped by the binding itself.
                CrimeWorldData.get(server).bindSentence(player.getUUID(), sentenceId, level.getGameTime(),
                        assessedCaseIds);
            }
            if (!assessed.isEmpty()) {
                CrimeWorldData world = CrimeWorldData.get(server);
                java.util.Map<UUID, Integer> shares = new java.util.LinkedHashMap<>();
                var prevShare = world.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class)
                        .sentenceShare(sentenceId);
                if (prevShare != null) {
                    shares.putAll(prevShare.caseTickShares());
                }
                if (assignment.fresh() && resuming == null) shares.clear();
                for (var share : sentenceShares(10000, assessed).entrySet())
                    shares.putIfAbsent(share.getKey(), share.getValue());
                SentenceAssignmentService.recordShares(world, sentenceId, shares, level.getGameTime());
            }
        } else {
            CustodyService.release(server, player.getUUID(),
                    dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            HoldingCellService.releaseAndDismantle(server, player.getUUID());
            return abort(player, Outcome.NO_CUSTODY, "mcacrime.arrest.no_custody");
        }
        // Surrendering ends the resistance. Whatever the player did a moment ago, they are complying now.
        CrimeState.setResistingArrest(player, false);

        ArrestStates.arm(player, destination, sentence, c.arrestEscortTimeoutTicks.get());
        ArrestStates.transition(player, ArrestPhase.RESTRAINED);

        if (!EscortService.beginChecked(player, arrestingResponder, destination, sentence)) {
            return abort(player, Outcome.NO_CELL, null);
        }
        dev.otectus.mcacrime.ledger.CapitalSentenceService.mark(CrimeWorldData.get(server),
                    player.getUUID(), sentenceId, false, heat, preSurrenderHeat, assignment.fresh() && resuming == null);
        player.sendSystemMessage(Component.translatable("mcacrime.arrest.taken"));
        // Serving this term answers the decree; recorded only now that the arrest is real (0.7.8).
        dev.otectus.mcacrime.decree.DecreeService.bindSentence(server, player.getUUID(), decree, sentenceId);
        // The arrest search runs here rather than on the challenge or at the cell: this is the point an
        // arrest is known to have succeeded, and a search that fired earlier would pat down players
        // whose arrest was then refused (0.7.0).
        ContrabandSearchService.onArrest(level, player, arrestingResponder);
        if (hunter != null) {
            // The delivery is only real once the arrest is: a hunter who walks an outlaw past a guard
            // and keeps going has delivered nothing.
            BountyService.resolveCapture(server, hunter, player);
        }
        dev.otectus.mcacrime.news.CrimeNewsService.onSuspectApprehended(server, assessedCaseIds, level.getGameTime());
        return Outcome.ARRESTED;
    }

    /**
     * Ends an arrest that could not proceed, guaranteeing the player is not left restrained.
     *
     * <p>Every non-arresting outcome comes through here, and that is the point. The outcomes existed
     * before and both callers discarded them, so "there is nowhere to hold you" was a value returned
     * into a void while the player stood cuffed and the guard re-opened its screen ten ticks later.
     * Recovering here rather than in the callers means a future caller cannot forget to.
     */
    private static Outcome abort(ServerPlayer player, Outcome outcome, @Nullable String reasonKey) {
        // Exactly once, whatever went wrong: an arrest that ends here is not walking anywhere, and a
        // reservation nobody is coming to spend would hold a village's cell until its lease ran out.
        CrimeFacilityService.releaseFor(player == null ? null : player.getServer(),
                player == null ? null : player.getUUID());
        if (player != null && JailService.isJailed(player) && JailService.sentencePaused(player)) {
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(player.getServer(), player.getUUID());
        } else {
            dev.otectus.mcacrime.facility.PermanentJails.releaseFor(player == null ? null : player.getServer(),
                    player == null ? null : player.getUUID());
        }
        if (ArrestStates.isRestrained(player)) {
            GuardChallengeService.standDownAndRecover(player, reasonKey);
        } else if (reasonKey != null) {
            player.sendSystemMessage(Component.translatable(reasonKey));
        }
        return outcome;
    }

    /**
     * Where this arrest is going, in strict priority order.
     *
     * Permanent intake follows the world policy. Legacy worlds retain assignment and anchor priority.
     */
    @Nullable
    private static JailAnchor resolveDestination(MinecraftServer server, ServerLevel level,
                                                 ServerPlayer player, @Nullable LivingEntity responder,
                                                 UUID sentenceId) {
        // A free cell in this village's permanent jail (0.8.0 review E2/E4), reserved now so two arrests cannot
        // walk to one cell. Under the legacy policy this answers nothing and the old order applies unchanged.
        var permanent = dev.otectus.mcacrime.facility.PermanentJails.reserve(level, player.getUUID(), sentenceId,
                responder == null ? player.blockPosition() : responder.blockPosition());
        if (permanent.isPresent()) {
            return permanent.get().anchor();
        }
        if (dev.otectus.mcacrime.facility.PermanentJails.policy(server)
                == dev.otectus.mcacrime.facility.JailProvisioning.PERMANENT_ONLY) return null;
        double ceiling = McaCrimeConfig.COMMON.jailAssignedMaxDistance.get();
        JailRegistry.Destination automatic = JailRegistry.automatic(player, ceiling).orElse(null);
        if (automatic != null && (automatic.anchor() == null
                || !level.dimension().location().equals(automatic.anchor().dim()))) {
            automatic = null;
        }
        if (automatic != null && !automatic.reservable()) {
            return automatic.anchor();
        }
        if (automatic != null) {
            // A facility cell is only a destination once a slot is actually held. Reserving here rather
            // than on arrival is what stops two simultaneous arrests from walking to the same cell and
            // the second prisoner finding it already serving somebody else's sentence.
            long lease = Math.max(dev.otectus.mcacrime.facility.CellReservation.DEFAULT_LEASE_TICKS,
                    McaCrimeConfig.COMMON.arrestEscortTimeoutTicks.get());
            if (CrimeFacilityService.reserve(CrimeWorldData.get(server), automatic.facility(),
                    player.getUUID(), level.getGameTime(), lease).isPresent()) {
                return automatic.anchor();
            }
            // Every slot is taken. Fall through to the manual anchor rather than refusing the arrest:
            // a full jail is a reason to use the next destination, not a reason to let somebody go.
            JailAnchor manual = JailRegistry.nearestTo(player, ceiling).orElse(null);
            if (manual != null) {
                return manual;
            }
        }
        HoldingCell existing = HoldingCellService.existingFor(server, player.getUUID());
        if (existing != null) {
            boolean usableHere = level.dimension().location().equals(existing.dim())
                    && existing.anchor().distSqr(player.blockPosition()) <= ceiling * ceiling
                    && dev.otectus.mcacrime.jail.SafeCustodyDestination
                            .resolveHoldingCellInterior(level, existing, player).isPresent();
            if (usableHere) {
                return existing.toAnchor();
            }
            HoldingCellService.dismantle(server, player.getUUID());
        }
        // The sentence id is threaded through rather than minted here, so the cell and the sentence it
        // was built for finally carry the same one and an orphan is detectable across a restart.
        // PERMANENT_ONLY never builds an arrest-time cage, and PREFER_PERMANENT only as its emergency fallback.
        HoldingCell built = dev.otectus.mcacrime.facility.PermanentJails.temporaryCellsAllowed(server)
                ? HoldingCellService.provision(level,
                        responder == null ? player.blockPosition() : responder.blockPosition(),
                        player.getUUID(), sentenceId)
                : null;
        if (built != null) {
            return built.toAnchor();
        }
        // Last: the configured fixed destination. This branch is why an arrest used to be refused on a
        // server that had jailFallbackEnabled on and buildHoldingCell off -- /crime jail could reach it
        // and the arrest path could not, so surrender did nothing while the command worked.
        return JailService.allowedFallback(server).orElse(null);
    }

    /**
     * Whether a guard may take this player without being asked.
     *
     * <p>The same test the challenge uses, so a guard cannot arrest somebody they would not have been
     * allowed to stop. {@code warrantExists} finally does something here: it is the reason
     * {@code reportConfidenceThreshold} exists, and until now nothing called it.
     */
    private static boolean hasBasis(MinecraftServer server, ServerLevel level, ServerPlayer player,
                                    @Nullable LivingEntity responder, int charges) {
        // The assessment already checked testimony against live cases. A stale report is not a charge.
        return ChallengeBasis.hasBasis(charges, false,
                LegalTarget.isEscapedPrisoner(player), LegalTarget.isHoldingCaptive(player),
                LegalTarget.isWanted(player), LegalTarget.isResistingArrest(player));
    }

    /**
     * Finishes an arrest that a restart, a relog, or a death interrupted.
     *
     * <p>A lawful custody record with no sentence behind it means the escort was in flight when the
     * world stopped. The escort itself is memory-only and deliberately not resumed: replaying a walk
     * that began before a restart is theatre nobody is present to watch, and the sentence is the part
     * that matters. Completing immediately is both the smaller amount of code and the more honest
     * outcome.
     */
    public static void reconcileOnLogin(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null) {
            return;
        }
        if (dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService
                .isActiveEscortCaptive(server, player.getUUID())) {
            // Pre-intake bounty escorts own their GUARD custody while ArrestPhase is NONE;
            // BountyPursuitService.onPlayerLogin reconciles them without prematurely releasing custody.
            return;
        }
        ArrestState state = ArrestStates.of(player);
        ArrestPhase stored = state == null ? ArrestPhase.NONE : state.getPhase();
        boolean pausedEscape = JailService.sentencePaused(player);
        boolean serving = JailService.isJailed(player) && !pausedEscape;
        CustodyRecord record = CrimeWorldData.get(server).getCustody(player.getUUID());
        boolean lawful = record != null && record.isLawful();

        boolean escortOrJail = record != null
                && (record.getOwner().type() == dev.otectus.mcacrime.captivity.CustodyOwnerType.GUARD
                || record.getOwner().type() == dev.otectus.mcacrime.captivity.CustodyOwnerType.JAIL);
        if (stored == ArrestPhase.NONE && (!lawful || (!serving && !escortOrJail))) {
            return;
        }
        // Prefer the destination the arrest recorded; only fall back to re-resolving when a pre-0.4.0
        // save, or a crash before arming, left none.
        JailAnchor anchor = state == null ? null : state.anchor();
        if (anchor == null && !pausedEscape) {
            HoldingCell cell = HoldingCellService.existingFor(server, player.getUUID());
            anchor = cell != null ? cell.toAnchor()
                    : JailRegistry.nearestTo(player, McaCrimeConfig.COMMON.jailAssignedMaxDistance.get())
                            .orElse(JailService.allowedFallback(server).orElse(null));
        }
        boolean anchorResolves = anchor != null
                && JailService.resolveLevel(server, anchor.dim()) != null;
        long online = CrimeCapabilities.get(player).map(PlayerCrimeData::getOnlineTicksLived).orElse(0L);
        boolean expired = state != null && state.expired(online);
        boolean guardPresent = state != null && state.getGuard() != null
                && player.level() instanceof ServerLevel level
                && level.getEntity(state.getGuard()) != null;

        switch (ArrestReconcile.decide(stored, serving, lawful, anchorResolves, guardPresent, expired)) {
            case CLEAR -> {
                if (serving) {
                    ArrestStates.transition(player, ArrestPhase.JAILED);
                } else {
                    ArrestStates.clear(player);
                    dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(server, player.getUUID());
                    if (pausedEscape) {
                        dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(server, player.getUUID());
                        CustodyService.releaseLawfulEscape(server, player.getUUID());
                    } else {
                        dev.otectus.mcacrime.facility.PermanentJails.releaseFor(server, player.getUUID());
                        dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, player.getUUID());
                        if (lawful) {
                            CustodyService.release(server, player.getUUID(),
                                    dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
                        }
                    }
                }
            }
            case RESUME_ESCORT -> EscortService.resume(player);
            case COMPLETE_NOW -> {
                // Deliberately not a replayed walk: the escort is memory-only and theatre nobody was
                // present to watch, while the sentence is the part that matters.
                long sentence = state != null && state.getSentenceTicks() > 0L
                        ? state.getSentenceTicks()
                        : Math.max(assessedSentence(server, player), JailService.remainingTicks(player));
                EscortService.complete(player, anchor, sentence, null);
            }
            case RECOVER -> {
                dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(server, player.getUUID());
                if (pausedEscape) {
                    dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(server, player.getUUID());
                } else {
                    dev.otectus.mcacrime.facility.PermanentJails.releaseFor(server, player.getUUID());
                    dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, player.getUUID());
                }
                if (lawful) {
                    if (pausedEscape) {
                        CustodyService.releaseLawfulEscape(server, player.getUUID());
                    } else {
                        CustodyService.release(server, player.getUUID(),
                                dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
                    }
                }
                GuardChallengeService.standDownAndRecover(player, "mcacrime.arrest.recovery");
            }
        }
    }

    /** The sentence this player would be given right now, for a save that recorded none. */
    private static long assessedSentence(MinecraftServer server, ServerPlayer player) {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        int charges = CrimeWorldData.get(server).actionableFor(player.getUUID()).size();
        return SentenceCalculator.sentenceFor(CrimeState.getHeat(player), CrimeState.getBand(player),
                charges, c.sentenceBaseTicks.get(), c.sentenceTicksPerHeat.get(),
                c.sentenceTicksPerCharge.get(), c.blueFineMultiplier.get(), c.maxJailCommandTicks.get());
    }

    /** Distributes a fresh aggregate term over assessed cases and applies each type's jail modifier once. */
    private static long modifiedSentenceTicks(long sentence, List<CrimeRecord> assessed) {
        if (sentence <= 0L || assessed == null || assessed.isEmpty()) return sentence;
        double factor = assessed.stream().mapToDouble(record ->
                dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.jailMultiplier(record.type())).average().orElse(1D);
        return Math.max(1L, Math.round(sentence * factor));
    }

    private static java.util.Map<UUID, Integer> sentenceShares(long sentence, List<CrimeRecord> assessed) {
        java.util.Map<UUID, Integer> shares = new java.util.LinkedHashMap<>();
        if (sentence <= 0L || assessed == null || assessed.isEmpty()) return shares;
        double base = (double) sentence / assessed.size();
        for (CrimeRecord record : assessed) {
            double multiplier = dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.jailMultiplier(record.type());
            long ticks = Math.round(base * Math.max(0.0D, multiplier));
            shares.put(record.id(), (int) Math.min(Integer.MAX_VALUE, Math.max(1L, ticks)));
        }
        return shares;
    }

    /** The guard's display name, or an empty component when the responder has gone. */
    static Component nameOf(@Nullable LivingEntity responder) {
        return responder == null ? Component.empty() : McaCompat.getVillagerDisplayName(responder);
    }

    /** True when this player is being held lawfully right now. */
    public static boolean inLawfulCustody(MinecraftServer server, UUID player) {
        CustodyRecord record = server == null ? null : CrimeWorldData.get(server).getCustody(player);
        return record != null && record.isLawful();
    }

    /** Whether anybody at all holds this player, for callers that must not double-hold. */
    public static boolean isHeld(MinecraftServer server, UUID player) {
        return server != null && CustodyRegistry.isCaptive(server, player);
    }
}
