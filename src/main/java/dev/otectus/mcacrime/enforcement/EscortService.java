package dev.otectus.mcacrime.enforcement;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.detect.EntitySelectors;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.CrimeFacilityService;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailRegion;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Walks an arrested player to their cell.
 *
 * <p>The escort is flavour; the sentence is the mechanic. That ordering decides every hard case here.
 * A guard who dies, unloads, or simply cannot path must not be able to cancel a sentence the player
 * already accepted, so every failure completes the arrest by teleport rather than abandoning it — being
 * arrested is not something a pathfinding failure should undo.
 *
 * <p>The one exception is the tether. A player who surrenders and then sprints away has not been failed
 * by the escort; they have changed their mind, and the honest answer is to let them go and mark them
 * resisting arrest, which is exactly what they are doing. Dragging them back by teleport would read as
 * a bug, and a rule that reads as a bug is worse than no rule.
 *
 * <p>The escort <em>state</em> now lives on the player's {@link ArrestState} rather than only in the map
 * below, so it survives a logout and a restart. The map remains as the fast index of who is walking
 * right now; it is a cache of the phase, never a second opinion about it.
 *
 * <p>Ticked from the enforcement scan rather than from a ticker of its own — that scan already runs on
 * a throttle and already holds the server.
 */
public final class EscortService {

    /** What the escort should do this tick. Pure, so the decision can be tested without a world. */
    public enum Step {
        /** Keep walking. */
        CONTINUE,
        /** Inside the jail region: put them in the cell. */
        ARRIVED,
        /** The prisoner ran. Release custody and flag them resisting. */
        TETHER_BROKEN,
        /** Out of time, stuck, or the escort has nobody to lead it. Jail them where they stand. */
        COMPLETE_BY_TELEPORT
    }

    private record ActiveEscort(long startedAt, @Nullable UUID sentenceId,
                                @Nullable BlockPos targetPos, @Nullable ResourceLocation targetDim) {
        boolean matches(@Nullable ArrestState state) {
            return state != null
                    && Objects.equals(sentenceId, state.getSentenceId())
                    && state.anchor() != null
                    && Objects.equals(targetPos, state.anchor().pos())
                    && Objects.equals(targetDim, state.anchor().dim());
        }
    }

    private static final Map<UUID, ActiveEscort> ACTIVE = new ConcurrentHashMap<>();

    private EscortService() {
    }

    /**
     * The escort decision, as a pure function of the facts.
     *
     * <p>Extracted because this is the part with the interesting behaviour and none of the interesting
     * dependencies: the ordering of the checks is the design, and it is the only thing here worth
     * asserting in a test. Arrival is checked before everything else so an escort that lands on the
     * last tick, or lands while the guard is stuck against a door, counts as having arrived rather than
     * as having failed.
     *
     * <p>{@code stuck} completes by teleport rather than abandoning, and that asymmetry with the tether
     * is deliberate: a guard that cannot find its way is the mod failing the player, while a prisoner
     * outside the tether is the player deciding something.
     */
    public static Step decide(boolean guardPresent, boolean prisonerInJailRegion,
                              double prisonerDistanceSqr, double tetherSqr,
                              boolean stuck, long now, long deadline) {
        if (prisonerInJailRegion) {
            return Step.ARRIVED;
        }
        if (guardPresent && prisonerDistanceSqr > tetherSqr) {
            return Step.TETHER_BROKEN;
        }
        if (!guardPresent || stuck || now >= deadline) {
            return Step.COMPLETE_BY_TELEPORT;
        }
        return Step.CONTINUE;
    }

    /**
     * The pre-0.4.0 decision, kept so callers and tests written against a radius-based arrival still
     * compile and still mean what they meant.
     *
     * @deprecated arrival is now "inside the jail region", the same test {@code JailConfine} and
     *             {@code ContainmentHandler} use, so that arriving and being confined finally agree.
     */
    @Deprecated
    public static Step decide(boolean guardPresent, double prisonerDistanceSqr, double tetherSqr,
                              double destinationDistanceSqr, double arrivalSqr, long now, long deadline) {
        return decide(guardPresent, destinationDistanceSqr <= arrivalSqr, prisonerDistanceSqr, tetherSqr,
                false, now, deadline);
    }

    /**
     * The strike count after this scan: reset when the prisoner got meaningfully closer to the cell,
     * incremented when they did not.
     *
     * <p>Pure. "Meaningfully" is a squared-distance margin rather than an exact comparison, so a guard
     * shuffling on the spot against a fence post does not read as progress forever.
     */
    public static int nextStrikes(double bestDistanceSqr, double currentDistanceSqr, int strikes) {
        return currentDistanceSqr + 1.0 < bestDistanceSqr ? 0 : Math.max(0, strikes) + 1;
    }

    /** Whether the escort has gone long enough without progress to stop walking and finish by teleport. */
    public static boolean isStuck(int strikes, int limit) {
        return limit > 0 && strikes >= limit;
    }

    /**
     * Whether a position change between two scans is a teleport rather than a sprint.
     *
     * <p>A player cannot cross the tether distance under their own power inside one scan interval, so a
     * jump that large is an operator {@code /tp}, a portal, or another mod moving them. Treating it as
     * a tether break would mean any of those silently cancelled an arrest and marked the player
     * resisting for something they did not do.
     */
    public static boolean looksLikeTeleport(double movedSqr, double tetherSqr) {
        return movedSqr > tetherSqr;
    }

    /** Starts an escort. With {@code arrestEscortTimeoutTicks} at zero the arrest completes at once. */
    public static void begin(ServerPlayer player, @Nullable LivingEntity guard, JailAnchor anchor,
                              long sentenceTicks) {
        beginChecked(player, guard, anchor, sentenceTicks);
    }

    /** Reports immediate intake failure before the caller awards surrender credit or delivery pay. */
    public static boolean beginChecked(ServerPlayer player, @Nullable LivingEntity guard, JailAnchor anchor,
                                       long sentenceTicks) {
        long timeout = McaCrimeConfig.COMMON.arrestEscortTimeoutTicks.get();
        if (timeout <= 0L || guard == null) {
            return completeChecked(player, anchor, sentenceTicks, guard);
        }
        ArrestStates.transition(player, ArrestPhase.ESCORTING);
        ArrestState state = ArrestStates.of(player);
        ACTIVE.put(player.getUUID(), new ActiveEscort(player.level().getGameTime(),
                state == null ? null : state.getSentenceId(),
                anchor.pos(), anchor.dim()));
        // The physical hold (0.7.5 M4.3). The destination, the reassignment and the deadline stay
        // here, where the law is; the walking itself belongs to one transport engine that holds
        // players and villagers the same way.
        dev.otectus.mcacrime.tether.TetherService.escort(guard, player);
        player.sendSystemMessage(Component.translatable("mcacrime.arrest.escorting",
                ArrestService.nameOf(guard)));
        player.sendSystemMessage(Component.translatable("mcacrime.arrest.restrained",
                ArrestService.nameOf(guard)));
        return true;
    }

    /** Advances every running escort. Called from the throttled enforcement scan. */
    public static void tick(MinecraftServer server) {
        if (ACTIVE.isEmpty()) {
            return;
        }
        for (UUID prisonerId : List.copyOf(ACTIVE.keySet())) {
            ServerPlayer prisoner = server.getPlayerList().getPlayer(prisonerId);
            if (prisoner == null) {
                // Logged out mid-escort. The arrest record persists on the player and login
                // reconciliation finishes the job; keeping the escort would be walking a guard toward
                // nobody.
                forget(prisonerId);
                continue;
            }
            ArrestState state = ArrestStates.of(prisoner);
            ActiveEscort token = ACTIVE.get(prisonerId);
            if (state == null || state.getPhase() != ArrestPhase.ESCORTING || token == null || !token.matches(state)) {
                forget(prisonerId);
                continue;
            }
            step(server, prisoner, state);
        }
    }

    private static void step(MinecraftServer server, ServerPlayer prisoner, ArrestState state) {
        if (!(prisoner.level() instanceof ServerLevel level)) {
            return;
        }
        JailAnchor anchor = state.anchor();
        if (anchor == null) {
            // The destination went missing between the arrest and here. Never hold a restrained player
            // for a cell that does not exist.
            forget(prisoner.getUUID());
            GuardChallengeService.standDownAndRecover(prisoner, "mcacrime.arrest.recovery");
            releaseCustodyQuietly(server, prisoner);
            return;
        }

        Entity guard = state.getGuard() == null ? null : level.getEntity(state.getGuard());
        if (!dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard)) {
            guard = reassign(level, prisoner, state);
        }
        boolean guardPresent = dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard);

        double tether = McaCrimeConfig.COMMON.escortTetherBlocks.get();
        double tetherSqr = tether * tether;

        // Distinguish "they ran" from "something moved them" before the tether is consulted.
        BlockPos here = prisoner.blockPosition();
        BlockPos last = state.getLastSeenPos();
        if (last != null && guardPresent && looksLikeTeleport(here.distSqr(last), tetherSqr)) {
            prisoner.teleportTo(level, guard.getX(), guard.getY(), guard.getZ(),
                    prisoner.getYRot(), prisoner.getXRot());
            state.setLastSeenPos(prisoner.blockPosition());
            return;
        }
        state.setLastSeenPos(here);

        BlockPos destination = anchor.pos();
        boolean inRegion = JailRegion.contains(destination, anchor.radius(), anchor.dim(),
                here, level.dimension().location());
        JailEscortNavigation.Progress progress = new JailEscortNavigation.Progress(false, false);
        if (guardPresent && !inRegion && guard.distanceToSqr(prisoner) <= tetherSqr) {
            LawHold.hold(guard, level.getGameTime()
                    + 3L * Math.max(1, McaCrimeConfig.COMMON.guardScanIntervalTicks.get()),
                    dev.otectus.mcacrime.activity.CrimeActivityView.Kind.ESCORT);
            progress = JailEscortNavigation.advance(level, guard, prisoner, anchor);
        }
        long online = CrimeCapabilities.get(prisoner).map(d -> d.getOnlineTicksLived()).orElse(0L);

        Step step = decide(guardPresent, inRegion || progress.arrived(),
                guardPresent ? guard.distanceToSqr(prisoner) : 0.0,
                tetherSqr,
                progress.stuck(),
                online, state.getDeadlineOnlineTick() <= 0L ? Long.MAX_VALUE : state.getDeadlineOnlineTick());

        switch (step) {
            case CONTINUE -> { /* JailEscortNavigation owns the walk order and its cadence. */ }
            case ARRIVED -> {
                if (guardPresent && dev.otectus.mcacrime.facility.JailerDuty.receiving(level, prisoner)) return;
                complete(prisoner, anchor, state.getSentenceTicks(),
                        guard instanceof LivingEntity living ? living : null);
            }
            case COMPLETE_BY_TELEPORT -> {
                prisoner.sendSystemMessage(Component.translatable("mcacrime.arrest.escort_lost"));
                complete(prisoner, anchor, state.getSentenceTicks(),
                        guard instanceof LivingEntity living ? living : null);
            }
            case TETHER_BROKEN -> abandon(server, prisoner, state);
        }
    }

    /**
     * Finds another responder to finish the walk after the first one died, despawned, or unloaded.
     *
     * <p>A dead escort used to mean an instant teleport to the cell. Handing the prisoner to whoever
     * else is standing there keeps the arrest physical for as long as the village can manage it, and
     * only a village with no law left at all falls back to the teleport.
     */
    @Nullable
    private static Entity reassign(ServerLevel level, ServerPlayer prisoner, ArrestState state) {
        double radius = McaCrimeConfig.COMMON.guardAggroRadius.get();
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class,
                prisoner.getBoundingBox().inflate(radius), EntitySelectors::isAvailableResponder)) {
            if (!candidate.isAlive() || !candidate.hasLineOfSight(prisoner)
                    || ResponderAssignments.isEscorting(level.getServer(), candidate.getUUID(), prisoner.getUUID())
                    || NpcCriminalPursuit.isAssignedElsewhere(candidate.getUUID(), prisoner.getUUID())) continue;
            double distance = candidate.distanceToSqr(prisoner);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        if (best == null) {
            return null;
        }
        ArrestStates.reassignGuard(prisoner, best.getUUID());
        // The hold moves with the custody. An escort that already names this pair is renewed, so a
        // reassignment on every scan cannot stack tethers.
        dev.otectus.mcacrime.tether.TetherService.escort(best, prisoner);
        MinecraftServer server = level.getServer();
        if (server != null && ArrestService.inLawfulCustody(server, prisoner.getUUID())) {
            CustodyService.transferLawfulCustody(server, prisoner.getUUID(),
                    CustodyOwner.guard(best.getUUID()));
        }
        prisoner.sendSystemMessage(Component.translatable("mcacrime.arrest.escort_reassigned",
                ArrestService.nameOf(best)));
        return best;
    }

    /**
     * Puts the prisoner in the cell and hands custody from the arresting guard to the jail itself.
     *
     * <p>Custody is transferred rather than released and retaken: a release would fire the public
     * events a second time and leave the player momentarily free, which any listener watching for
     * escapes would reasonably read as one.
     */
    public static void complete(ServerPlayer prisoner, JailAnchor anchor, long sentenceTicks,
                                @Nullable LivingEntity guard) {
        completeChecked(prisoner, anchor, sentenceTicks, guard);
    }

    private static boolean completeChecked(ServerPlayer prisoner, JailAnchor anchor, long sentenceTicks,
                                            @Nullable LivingEntity guard) {
        ArrestState state = ArrestStates.of(prisoner);
        if (!ArrestPhases.inProgress(ArrestStates.phaseOf(prisoner))) {
            forget(prisoner.getUUID());
            return false;
        }
        forget(prisoner.getUUID());
        MinecraftServer server = prisoner.getServer();
        if (server == null) {
            return false;
        }
        UUID sentenceId = state == null ? null : state.getSentenceId();
        // Arrival is the last cheap moment to notice that the destination changed under the escort: a
        // demolished building, a restructured village, or a lease that ran out during a long walk. The
        // slot is spent here or given back here, and either way it is not left held.
        ServerLevel facilityLevel = JailService.resolveLevel(server, anchor.dim());
        if (facilityLevel == null && prisoner.level() instanceof ServerLevel sl) {
            facilityLevel = sl;
        }
        CrimeFacilityService.Arrival arrival = facilityLevel == null
                ? CrimeFacilityService.Arrival.NONE
                : CrimeFacilityService.arrive(facilityLevel, prisoner.getUUID());
        boolean facilityInvalid = arrival == CrimeFacilityService.Arrival.INVALID;
        if (facilityInvalid) {
            McaCrime.LOGGER.debug("MCA: Crime declined stale facility arrival for {} and will resolve a loaded fallback.",
                    prisoner.getUUID());
        }
        JailAnchor committedAnchor = anchor;
        if (facilityInvalid || !JailService.jail(prisoner, sentenceTicks, committedAnchor, sentenceId, false)) {
            releaseUnusableAssignment(server, prisoner.getUUID(), committedAnchor);
            JailAnchor fallback = resolveLoadedFallback(server, prisoner, guard, sentenceId);
            if (fallback == null || !JailService.jail(prisoner, sentenceTicks, fallback, sentenceId, false)) {
                if (fallback != null) {
                    releaseUnusableAssignment(server, prisoner.getUUID(), fallback);
                }
                // The anchor and fallback both failed. Do not discard an already-paused sentence; clean
                // custody cleanly and enter RECOVERY so guards can re-arrest once a valid cell exists.
                if (JailService.isJailed(prisoner) && JailService.sentencePaused(prisoner)) {
                    CustodyService.releaseLawfulEscape(server, prisoner.getUUID());
                } else {
                    releaseCustodyQuietly(server, prisoner);
                }
                GuardChallengeService.standDownAndRecover(prisoner, "mcacrime.arrest.recovery");
                return false;
            }
            committedAnchor = fallback;
        }
        JailAnchor recorded = CrimeCapabilities.get(prisoner).map(PlayerCrimeData::getJail)
                .filter(JailState::hasValidAnchor)
                .map(j -> new JailAnchor(j.getJailAnchor(), j.getJailDim(), j.getJailRadius()))
                .orElse(committedAnchor);
        CustodyService.transferLawfulCustody(server, prisoner.getUUID(),
                CustodyOwner.jail(-1, recorded.pos(), recorded.dim()));
        if (guard != null) {
            LawHold.clear(guard.getUUID());
            McaCompat.stopModNavigation(guard);
            McaCompat.clearGuardTarget(guard, prisoner);
        }
        // The sentence has started, so the phase moves before the stand-down clears the arrest record.
        ArrestStates.transition(prisoner, ArrestPhase.JAILED);
        GuardChallengeService.standDown(prisoner);
        CrimeState.setResistingArrest(prisoner, false);
        prisoner.sendSystemMessage(Component.translatable("mcacrime.arrest.arrived"));
        CrimeNetwork.sendSelfStatus(prisoner);
        return true;
    }

    /** The prisoner ran. Custody ends, and running from a surrender is itself resisting arrest. */
    private static void abandon(MinecraftServer server, ServerPlayer prisoner, ArrestState state) {
        forget(prisoner.getUUID());
        CrimeFacilityService.releaseFor(server, prisoner.getUUID());
        UUID guard = state.getGuard();
        ArrestStates.clear(prisoner);
        releaseCustodyQuietly(server, prisoner, false);
        CrimeState.setResistingArrest(prisoner, true);
        prisoner.sendSystemMessage(Component.translatable("mcacrime.arrest.fled"));
        if (guard != null) {
            LawHold.clear(guard);
        }
    }

    private static void releaseCustodyQuietly(MinecraftServer server, ServerPlayer prisoner) {
        releaseCustodyQuietly(server, prisoner, true);
    }

    private static void releaseCustodyQuietly(MinecraftServer server, ServerPlayer prisoner, boolean notifyPlayer) {
        forget(prisoner.getUUID());
        // Whatever ended this escort, nobody is arriving at the reserved cell. Released once, through
        // the store, so a second path into here finds nothing to do.
        CrimeFacilityService.releaseFor(server, prisoner.getUUID());
        dev.otectus.mcacrime.facility.PermanentJails.releaseFor(server, prisoner.getUUID());
        dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, prisoner.getUUID());
        if (ArrestService.inLawfulCustody(server, prisoner.getUUID())) {
            if (notifyPlayer) {
                CustodyService.release(server, prisoner.getUUID(),
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            } else {
                CustodyService.releaseQuiet(server, prisoner.getUUID(),
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            }
        }
    }

    /**
     * Drops any leftover hostility toward a player an arrest already owns, without touching the
     * escort's own hold on its guard.
     *
     * <p>Called from the enforcement scan in place of both pursuit and stand-down. A guard that was
     * swinging before the surrender has to be told to stop, but the guard doing the escorting must keep
     * its {@link LawHold}, so this clears targets and deliberately does not clear holds.
     */
    public static void noteOwned(ServerPlayer prisoner) {
        if (!(prisoner.level() instanceof ServerLevel level)) {
            return;
        }
        ArrestState state = ArrestStates.of(prisoner);
        java.util.UUID escort = state == null ? null : state.getGuard();
        double radius = McaCrimeConfig.COMMON.guardAggroRadius.get();
        for (LivingEntity guard : level.getEntitiesOfClass(LivingEntity.class,
                prisoner.getBoundingBox().inflate(radius), EntitySelectors::isResponder)) {
            if (guard.getUUID().equals(escort)
                    || dev.otectus.mcacrime.bounty.pursuit.BountyGuardSpawner.isBountyGuard(guard)) {
                continue; // the escort is walking them, not fighting them; leave its hold alone
            }
            McaCompat.clearGuardTarget(guard, prisoner);
            if (!ResponderAssignments.isEscorting(level.getServer(), guard.getUUID(), prisoner.getUUID())
                    && !NpcCriminalPursuit.isAssignedElsewhere(guard.getUUID(), prisoner.getUUID()))
                LawHold.clear(guard.getUUID());
        }
    }

    private static void releaseUnusableAssignment(MinecraftServer server, UUID prisonerId,
                                                    @Nullable JailAnchor failedAnchor) {
        CrimeFacilityService.releaseFor(server, prisonerId);
        dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(server, prisonerId);
        dev.otectus.mcacrime.jail.HoldingCell existing =
                dev.otectus.mcacrime.jail.HoldingCellService.existingFor(server, prisonerId);
        if (existing != null && failedAnchor != null && existing.toAnchor().equals(failedAnchor)) {
            dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, prisonerId);
        }
    }

    @Nullable
    private static JailAnchor resolveLoadedFallback(MinecraftServer server, ServerPlayer prisoner,
                                                    @Nullable LivingEntity guard, @Nullable UUID sentenceId) {
        if (!(prisoner.level() instanceof ServerLevel level)) {
            return null;
        }
        BlockPos near = guard != null && guard.level() == level ? guard.blockPosition() : prisoner.blockPosition();
        var perm = dev.otectus.mcacrime.facility.PermanentJails.reserveLoaded(
                level, prisoner.getUUID(), sentenceId, near);
        if (perm.isPresent()) {
            return perm.get().anchor();
        }
        if (dev.otectus.mcacrime.facility.PermanentJails.temporaryCellsAllowed(server)) {
            dev.otectus.mcacrime.jail.HoldingCell built =
                    dev.otectus.mcacrime.jail.HoldingCellService.provision(level, near, prisoner.getUUID(), sentenceId);
            if (built != null) {
                return built.toAnchor();
            }
        }
        return JailService.allowedFallback(server).orElse(null);
    }

    /** Puts a reconciled escort back in the running index after a relog. */
    public static void resume(ServerPlayer prisoner) {
        ArrestState state = ArrestStates.of(prisoner);
        ACTIVE.put(prisoner.getUUID(), new ActiveEscort(prisoner.level().getGameTime(),
                state == null ? null : state.getSentenceId(),
                state != null && state.anchor() != null ? state.anchor().pos() : null,
                state != null && state.anchor() != null ? state.anchor().dim() : null));
    }

    /**
     * Drops a player's escort on logout, so the map cannot grow for the life of the server.
     *
     * <p>The physical hold goes with it. Everything that ends an escort routes through here — arrival,
     * abandonment, a missing anchor, a logout — so this is the one place the tether has to be ended,
     * and ending it twice is a no-op by construction.
     */
    public static void forget(UUID prisoner) {
        ACTIVE.remove(prisoner);
        JailEscortNavigation.forget(prisoner);
        dev.otectus.mcacrime.tether.TetherService.endEscort(
                net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer(), prisoner,
                dev.otectus.mcacrime.tether.TetherService.DetachReason.ADMINISTRATIVE);
    }

    /** Drops every escort. Called on server stop. */
    public static void clearAll() {
        ACTIVE.clear();
        JailEscortNavigation.clear();
    }

    /** Exposed for {@code /crime debug}: how many escorts are running. */
    public static int activeCount() {
        return ACTIVE.size();
    }
}
