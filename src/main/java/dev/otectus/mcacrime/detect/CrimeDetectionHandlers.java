package dev.otectus.mcacrime.detect;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.ActionSessionManager;
import dev.otectus.mcacrime.action.CancelReason;
import dev.otectus.mcacrime.restraint.SessionCancelCause;
import dev.otectus.mcacrime.restraint.SessionRegistry;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.mug.MuggingService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.bus.api.EventPriority;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * The NeoForge-bus entry points for crime detection (spec §5.3). Server-side only (guarded by the
 * {@link ServerLevel} check); the master toggle short-circuits before any work. All real logic lives in
 * {@link CrimeDetector} / {@link CrimeGate}.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeDetectionHandlers {

    /**
     * One-shot kill switch for the detection path. {@code McaCompat} can no longer raise a linkage
     * error, but detection runs on every damage and death tick in the world, so anything that does
     * escape must cost one log line rather than one per tick — and on a dedicated server must not turn
     * a bug into a crash loop, which is exactly what MCA's package rename did here. Set once and never
     * reset: a detection path that has already thrown is not trustworthy for the rest of the session.
     */
    private static volatile boolean detectionDisabled;

    private CrimeDetectionHandlers() {
    }

    private static void guarded(String what, Runnable body) {
        if (detectionDisabled) {
            return;
        }
        try {
            body.run();
        } catch (Throwable t) {
            detectionDisabled = true;
            McaCrime.LOGGER.error("MCA: Crime {} failed; crime detection is disabled for the rest of this "
                    + "session. Your server will keep running. Please report this with your MCA version.",
                    what, t);
        }
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingDamageEvent.Post event) {
        // Damage interrupts whatever restraint, lockpicking or frisking work this actor had running.
        SessionRegistry.server().cancelForActor(event.getEntity().getUUID(), SessionCancelCause.DAMAGE);
        if (event.getEntity().level() instanceof ServerLevel hurtLevel) {
            ActionSessionManager.clearFor(event.getEntity().getUUID(), CancelReason.DAMAGED);
            CustodyService.interruptEscape(event.getEntity().getUUID(), hurtLevel.getServer());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onAttackEntity(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.level().isClientSide()
                && event.getTarget() != null) {
            guarded("attack swing tracking", () -> DamageIncidentService.onAttackEntity(player, event.getTarget()));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDamage(LivingDamageEvent.Pre event) {
        float amount = event.getNewDamage();
        float capped = dev.otectus.mcacrime.npccrime.NonlethalNpcHit.clamp(event.getEntity(), event.getSource(), amount);
        if (capped < amount) event.setNewDamage(capped);
        if (event.getEntity().level() instanceof ServerLevel level
                && dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(level).crimeDetection()) {
            guarded("damage sampling", () -> DamageIncidentService.damage(event, level));
        }
    }

    /**
     * Samples a death, without yet believing it happened.
     *
     * <h2>The ordering this depends on</h2>
     *
     * <p>A villager death is not final when {@code LivingDeathEvent} is posted. Any listener may
     * cancel it, and mods that keep villagers alive do exactly that: MCA: Crime is installed alongside
     * companions whose death listeners run at the default priority and cancel the event outright for
     * an immortal or protected villager, and the same companions spawn extra loot of their own from
     * that listener rather than from {@code LivingDropsEvent}.
     *
     * <p>So there is deliberately no second death handler anywhere in this mod, and this one commits
     * nothing. It records the event and registers its cancellation flag as a <em>supplier</em>;
     * {@link DamageFinality#resolve(boolean)} re-reads it, together with the victim's live
     * {@code isDeadOrDying()}, when {@link DamageIncidentService#flush} runs from
     * {@code ServerTickEvent.Post}. A death that was cancelled — at any priority, before or after this
     * handler — resolves as {@code HARM} or {@code NONE} there, so the finality pipeline, the death
     * consequences and the custody cleanup only ever run for a death that actually completed.
     *
     * <p>{@code LOWEST} with {@code receiveCanceled} therefore buys observation, not authority: it
     * means this handler sees a death some other mod already cancelled rather than missing it, and the
     * cancellation is honoured all the same. Death loot is a separate question and is answered where
     * it belongs, on {@code LivingDropsEvent}, which vanilla posts only for a death that reached the
     * drop stage — {@code LivingEntity.die} returns before {@code dropAllDeathLoot} when
     * {@code CommonHooks.onLivingDeath} reports the event cancelled.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) {
            guarded("death sampling", () -> DamageIncidentService.death(event, level));
        }
    }

    /** Cleanup shares confirmed death finality, so downstream death cancellation cannot free a captive. */
    static void confirmedDeath(LivingEntity victim, ServerLevel level) {
        var server = level.getServer();
        var dead = victim.getUUID();
        SessionRegistry.server().cancelForActor(dead, SessionCancelCause.DEATH);
        SessionRegistry.server().cancelForTarget(dead, SessionCancelCause.DEATH);
        ActionSessionManager.clearFor(dead, CancelReason.DEATH);
        dev.otectus.mcacrime.enforcement.RestraintHandlers.onConfirmedDeath(victim, level);
        boolean jailedPlayer = victim instanceof ServerPlayer sp
                && dev.otectus.mcacrime.jail.JailService.isJailed(sp);
        if (!jailedPlayer && CustodyRegistry.isCaptive(server, dead)) {
            CustodyService.release(server, dead, CustodyReleaseReason.CAPTIVE_DIED);
        }
        if (!jailedPlayer && victim instanceof ServerPlayer sp) {
            dev.otectus.mcacrime.enforcement.EscortService.forget(dead);
            dev.otectus.mcacrime.enforcement.ArrestStates.clear(sp);
            dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(server, dead);
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnDeath(server, dead);
            dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, dead);
        }
        for (CustodyRecord held : CustodyRegistry.byOwner(server, dead)) {
            CustodyService.release(server, held.getCaptive(), CustodyReleaseReason.CAPTOR_GONE);
        }
        dev.otectus.mcacrime.captivity.DetainedMarker.clear(victim);
    }

    /**
     * Releases restraints, tethers, detentions, custody, holding cells, and staffing roles when an
     * entity converts (e.g. villager <-> zombie villager), since vanilla spawns a brand-new UUID
     * without firing {@link LivingDeathEvent} (CR-007, XM-007).
     */
    @SubscribeEvent
    public static void onLivingConversion(LivingConversionEvent.Post event) {
        LivingEntity original = event.getEntity();
        if (!(original.level() instanceof ServerLevel level)) {
            return;
        }
        var server = level.getServer();
        var oldId = original.getUUID();
        SessionRegistry.server().cancelForActor(oldId, SessionCancelCause.TARGET_REMOVED);
        SessionRegistry.server().cancelForTarget(oldId, SessionCancelCause.TARGET_REMOVED);
        ActionSessionManager.clearFor(oldId, CancelReason.TARGET_GONE);
        dev.otectus.mcacrime.ai.CrimeReactionService.clear(level, oldId);
        if (CustodyRegistry.isCaptive(server, oldId)) {
            CustodyService.release(server, oldId, CustodyReleaseReason.CAPTIVE_DIED);
        }
        for (CustodyRecord held : CustodyRegistry.byOwner(server, oldId)) {
            CustodyService.release(server, held.getCaptive(), CustodyReleaseReason.CAPTOR_GONE);
        }
        var data = dev.otectus.mcacrime.state.world.CrimeWorldData.get(server);
        dev.otectus.mcacrime.detention.DetentionService.releaseSubject(server, data, oldId,
                dev.otectus.mcacrime.detention.DetentionService.ReleaseReason.OCCUPANT_DIED);
        dev.otectus.mcacrime.tether.TetherService.detachAll(server, oldId,
                dev.otectus.mcacrime.tether.TetherService.DetachReason.SUBJECT_DIED);
        dev.otectus.mcacrime.tether.TetherService.detachHeldBy(server, oldId,
                dev.otectus.mcacrime.tether.TetherService.DetachReason.HOLDER_LOST);
        if (data.removePhysicalRestraint(oldId)) {
            dev.otectus.mcacrime.restraint.RestraintSyncService.broadcastRemoval(server, oldId);
        }
        dev.otectus.mcacrime.jail.HoldingCellService.dismantle(server, oldId);
        data.removeRansom(oldId);
        if (original instanceof net.minecraft.world.entity.npc.Villager villager) {
            dev.otectus.mcacrime.facility.PrisonStaffing.died(villager);
        }
        dev.otectus.mcacrime.facility.JailerDuty.died(oldId);
        dev.otectus.mcacrime.job.ThiefOccupationLifecycle.onDeath(server, oldId);
        dev.otectus.mcacrime.captivity.DetainedMarker.clear(original);
        if (event.getOutcome() != null) {
            dev.otectus.mcacrime.captivity.DetainedMarker.clear(event.getOutcome());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(ServerTickEvent.Post event) {
        reconcileBeforePlayerSave(event.getServer());
    }

    /** Also called before vanilla saves/logs out or copies a player's crime attachment. */
    public static void reconcileBeforePlayerSave(net.minecraft.server.MinecraftServer server) {
        if (server != null) guarded("damage reconciliation", () -> DamageIncidentService.flush(server));
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        DamageIncidentService.clear(event.getServer());
        dev.otectus.mcacrime.memory.ApologyClaimLedger.clear();
        dev.otectus.mcacrime.action.McaVillagerClicks.clear();
        dev.otectus.mcacrime.action.handler.CallForHelpActionHandler.clearCooldowns();
        detectionDisabled = false;
    }

    /**
     * An entity that leaves the level takes its reaction with it. Without this a villager unloaded
     * mid-flee keeps a controller until the next tick notices it is gone, and — far worse — keeps the
     * transient movement-speed modifier the reaction applied, which nothing else would ever take off.
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            dev.otectus.mcacrime.ai.CrimeReactionService.clear(level, event.getEntity().getUUID());
        }
    }

    /**
     * A player who changes dimension takes every in-flight interaction with them.
     *
     * <p>An action session and a restraint session are both bound to one dimension at their start and
     * neither re-checks it every tick; a portal is the one way a target can leave the world an actor
     * is standing in without dying, disconnecting or moving. Both parties are covered, because the
     * session is just as broken when it is the victim who steps through.
     */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        java.util.UUID mover = event.getEntity().getUUID();
        ActionSessionManager.clearFor(mover, CancelReason.DIMENSION_CHANGED);
        SessionRegistry.server().cancelForActor(mover, SessionCancelCause.DIMENSION_CHANGE);
        SessionRegistry.server().cancelForTarget(mover, SessionCancelCause.DIMENSION_CHANGE);
        // Combat provenance expires after disengagement; a quick portal trip must not reset who attacked first.
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)
            reconcileBeforePlayerSave(player.getServer());
        // Keep bounded recent aggression until its normal expiry; relogging cannot legalize retaliation.
        // Drop any session this player was working, or having worked on them.
        SessionRegistry.server().cancelForActor(event.getEntity().getUUID(), SessionCancelCause.LOGOUT);
        SessionRegistry.server().cancelForTarget(event.getEntity().getUUID(), SessionCancelCause.LOGOUT);
        MuggingService.onLogout(event.getEntity().getUUID()); // drop any pending mug markers
        ActionSessionManager.clearFor(event.getEntity().getUUID(), CancelReason.ACTOR_GONE);
        // clearFor only ends sessions this player is party to; forgetActor also releases their nonce
        // replay cache and any open menu, neither of which any other path ever removes.
        ActionSessionManager.forgetActor(event.getEntity().getUUID());
        dev.otectus.mcacrime.action.CrimeActionService.forgetMenu(event.getEntity().getUUID());
        dev.otectus.mcacrime.detention.DeviceFeedback.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.memory.ApologyClaimLedger.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.action.McaVillagerClicks.forget(event.getEntity().getUUID());
        // Same class of leak, three more maps: a guard encounter, an enforcement alert, and a dossier
        // cooldown stamp all keyed by player and all previously removed by nothing.
        dev.otectus.mcacrime.enforcement.GuardChallengeService.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.enforcement.GuardEnforcement.forget(event.getEntity().getUUID());
        // An escort is a walk in progress, and there is nobody to walk any more. The lawful custody
        // record behind it persists, and ArrestService finishes the arrest on the next login.
        dev.otectus.mcacrime.enforcement.EscortService.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.enforcement.RestraintHandlers.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.network.RequestBudget.forget(event.getEntity().getUUID());
        // And the Mask Station's refusal stamp, which is the same shape of per-player map (0.7.2 §8.1).
        dev.otectus.mcacrime.network.SelectMaskRecipeC2SPacket.forget(event.getEntity().getUUID());
        dev.otectus.mcacrime.dialogue.CrimeDialogueService.forget(event.getEntity().getUUID());
        if (event.getEntity().level() instanceof ServerLevel level) {
            dev.otectus.mcacrime.ai.CrimeReactionService.clear(level, event.getEntity().getUUID());
        }
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            CustodyService.onCaptorLogout(player);
        }
    }
}
