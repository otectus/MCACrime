package dev.otectus.mcacrime.restraint;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.job.CriminalJob;
import dev.otectus.mcacrime.job.WorldCriminalJobService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.UUID;

/**
 * The server hooks the physical restraint engine needs, in one place (0.7.5 M2.11).
 *
 * <p>Two jobs, and both used to belong to classes the legacy engine owned. The tick is what
 * {@code captivity/CaptureTicker} was: it no longer drives a capture channel, because an application
 * is decided when it is attempted, but it still expires sessions and still advances NPC captivities
 * on the same batched one-second cadence. The tracking hook is what {@code enforcement/RestraintSync}
 * did: a client that walks into range of a prisoner it has never heard of is told what is on them,
 * what body it is being drawn on, and — riding along on the same event, as before — whether the
 * villager it is looking at has a criminal job.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class RestraintServerEvents {

    /**
     * How often NPC captivities are advanced. One second, batched: the captivity cap is measured in
     * minutes, so crediting twenty ticks once beats crediting one tick twenty times over a table that
     * has to be walked each pass.
     */
    private static final int NPC_CUSTODY_INTERVAL_TICKS = 20;

    private static int npcCustodyCounter;

    private RestraintServerEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        // Lockpick sessions drain on the server clock rather than on a client's frame rate, which is
        // the whole reinterpretation of §3.5: a slow machine must not make a lock easier. Run before
        // RestraintService ticks so restraint/session transitions see up-to-date lockpick outcomes.
        dev.otectus.mcacrime.lockpick.LockpickService.serverTick(server);
        RestraintService.serverTick(server);
        // Rig republication: Townstead stage changes first, a bounded low-frequency slice after (0.8.0 A3).
        RestraintSyncService.tickRigs(server);
        // Villagers walking onto a device's standing spot (0.8.0 review C2).
        dev.otectus.mcacrime.detention.DeviceLoading.tick(server);
        // Serious NPC crime and the return of goods stolen from villagers (0.8.0 review F).
        dev.otectus.mcacrime.npccrime.NpcCrimeDirector.tick(server);
        dev.otectus.mcacrime.npccrime.NpcEscrowDelivery.tick(server);
        if (++npcCustodyCounter >= NPC_CUSTODY_INTERVAL_TICKS) {
            npcCustodyCounter = 0;
            CustodyService.tickNpcCaptives(server, NPC_CUSTODY_INTERVAL_TICKS);
            creditTimeRestrained(server);
            // Famine, Shroud, Exhaust and Silence, and the Imbue reverse index, from one walk of the
            // restraint table rather than a world scan per point of damage (M6.1).
            dev.otectus.mcacrime.enchantment.RestraintEffects.tick(server, CrimeWorldData.get(server),
                    NPC_CUSTODY_INTERVAL_TICKS);
        }
    }

    /**
     * Credits the time-spent-restrained statistics (M5.11).
     *
     * <p>On the same one-second batch as the NPC captivity tick and for the same reason: the counter
     * is measured in ticks, so crediting twenty at once is one map walk instead of twenty. One credit
     * per occupied slot, because wearing cuffs and a hood is two things being worn and Appendix A
     * counts them separately.
     *
     * <p>Online players only. A villager has no statistics screen, and an offline player is not
     * spending time in anything.
     */
    private static void creditTimeRestrained(MinecraftServer server) {
        CrimeWorldData data = CrimeWorldData.get(server);
        if (data == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            PhysicalRestraintState state = data.physicalRestraint(player.getUUID());
            if (state == null || state.vacant()) {
                continue;
            }
            for (dev.otectus.mcacrime.restraint.RestraintSlot slot
                    : dev.otectus.mcacrime.restraint.RestraintSlot.values()) {
                state.slot(slot).ifPresent(worn -> dev.otectus.mcacrime.stat.CrimeStats.awardRestraint(
                        player, worn.definitionId(),
                        dev.otectus.mcacrime.stat.CrimeStatIds.Kind.TIME_SPENT_RESTRAINED,
                        NPC_CUSTODY_INTERVAL_TICKS));
            }
        }
    }

    /**
     * A client just came within tracking range of somebody, so tell it what they are wearing.
     *
     * <p>One packet when the answer is anything at all, and nothing when it is nothing — which is
     * almost always. This is what makes a villager who has been sitting cuffed in a cell for an hour
     * appear correctly to somebody who has only just walked in.
     */
    /**
     * Re-derives the display badge of a subject that loads carrying it (0.9.3).
     *
     * <p>The badge is entity NBT; the restraint is world state. A villager whose sentence ran out, or whose custody
     * ended, while its chunk was unloaded could not be refreshed then, and loaded again "Restrained" for the rest of
     * the save, which a mirrored guard and every effect-showing HUD reported as such. Only entities already carrying
     * the badge pay for the lookup.
     */
    @SubscribeEvent
    public static void onEntityJoin(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof LivingEntity living)
                || living.getServer() == null) {
            return;
        }
        dev.otectus.mcacrime.ledger.CaseLifecycleService.drainPendingForNpc(living);
        net.minecraft.world.effect.MobEffect badge = dev.otectus.mcacrime.effect.CrimeEffects.RESTRAINED.orElse(null);
        if (badge == null || !living.hasEffect(badge)) {
            return;
        }
        dev.otectus.mcacrime.effect.RestrainedBadge.refresh(living,
                CrimeWorldData.get(living.getServer()).physicalRestraint(living.getUUID()));
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer)) {
            return;
        }
        Entity target = event.getTarget();
        MinecraftServer server = viewer.getServer();
        if (server == null || target == null) {
            return;
        }
        if (target instanceof LivingEntity) {
            // The real visibility set the scoped snapshot is drawn from (0.8.0 review A3).
            RestraintViewers.startTracking(viewer.getUUID(), target.getUUID());
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        PhysicalRestraintState state = data.physicalRestraint(target.getUUID());
        if (state != null && !state.vacant()) {
            // The rig rides inside the view, so the gear and the body it sits on arrive together.
            RestraintSyncService.sendOnTrackingStart(viewer, target, data);
        }
        sendCriminalJob(viewer, server, target.getUUID());
    }

    /**
     * A client stopped tracking somebody: forget them there, and out of the snapshot scope (0.8.0 A3).
     *
     * <p>Without this a viewer who walked away kept drawing a prisoner's gear from memory, and a release
     * that happened while nobody tracked them never reached that client.
     */
    @SubscribeEvent
    public static void onStopTracking(PlayerEvent.StopTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer) || event.getTarget() == null) {
            return;
        }
        RestraintViewers.stopTracking(viewer.getUUID(), event.getTarget().getUUID());
        MinecraftServer server = viewer.getServer();
        if (server != null) {
            RestraintSyncService.sendOnTrackingStop(viewer, event.getTarget(), CrimeWorldData.get(server));
        }
    }

    /** A dimension change is a moment the client's picture is wholly wrong: send its new scope. */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            RestraintSyncService.sendFullState(player, CrimeWorldData.get(player.getServer()));
        }
    }

    /** The viewer left; what it tracked no longer matters. A villager kidnapper never holds a player who is away. */
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        RestraintViewers.forget(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer player) {
            dev.otectus.mcacrime.npccrime.NpcCrimeDirector.onLogout(player);
        }
    }

    /** Server stop: tracking sets and published rigs belong to one world session. */
    @SubscribeEvent
    public static void onServerStopped(net.minecraftforge.event.server.ServerStoppedEvent event) {
        RestraintViewers.clear();
        RestraintSyncService.clearRuntime();
        dev.otectus.mcacrime.detention.DeviceLoading.clear();
        dev.otectus.mcacrime.justice.ExecutionScope.clear();
        dev.otectus.mcacrime.locks.LockTamperingService.clear();
        dev.otectus.mcacrime.locks.ForeignPickHook.clear();
        dev.otectus.mcacrime.npccrime.NpcCrimeDirector.reset();
        dev.otectus.mcacrime.detention.DeviceActions.clear();
    }

    /**
     * Rides along on the same tracking event: a client that can see a villager also needs to know
     * whether that villager is a fence, because the Crime button enables for one without a weapon.
     *
     * <p>Here rather than in a handler of its own because the trigger is identical and a second
     * subscriber to the same event would only ever be one refactor away from disagreeing with this
     * one.
     */
    private static void sendCriminalJob(ServerPlayer viewer, MinecraftServer server, UUID subject) {
        CriminalJob job = WorldCriminalJobService.of(server).get(subject);
        if (job != CriminalJob.NONE) {
            CrimeNetwork.sendCriminalJob(viewer, subject, job);
        }
    }
}
