package dev.otectus.mcacrime.restraint;

import dev.otectus.mcacrime.detention.DetentionRecord;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PhysicalStateDeltaS2CPacket;
import dev.otectus.mcacrime.network.PhysicalStateRemoveS2CPacket;
import dev.otectus.mcacrime.network.PhysicalStateS2CPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherRecord;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Keeps clients' picture of who is physically restrained correct (§1.6, M1.6; scoped in the 0.8.0 review A3).
 *
 * <p>A scoped snapshot on login, respawn and dimension change; a delta on every change; an explicit
 * removal when a subject's state goes away or a viewer stops tracking them. Each message exists because
 * the others cannot say what it says: a delta cannot tell a joining client about a prisoner it has never
 * heard of, and the absence of a delta cannot be distinguished from a release.
 *
 * <p>Sent to the people who can see the subject, not to everybody. The snapshot is the viewer's own
 * scope: the viewer, plus the subjects {@link RestraintViewers} records them as tracking in their own
 * dimension. It is never the world's roster: a hidden prisoner, a cell in another dimension or a villager
 * beyond the view distance is not described to anybody who cannot see them. A scope larger than one packet
 * travels as batches with one snapshot id rather than being truncated.
 *
 * <p>The subject's rig rides inside the view, and is republished when Townstead reports a stage change
 * ({@link #rigMayHaveChanged}) or the low-frequency refresh sees it differ, so a client's answer is
 * corrected while the subject stays tracked.
 */
public final class RestraintSyncService {

    /** How many dirty rigs are re-read per tick at most. */
    private static final int RIG_DIRTY_BUDGET = 16;
    /** How often the rig refresh walks restrained subjects when no event said anything. */
    public static final int RIG_REFRESH_INTERVAL_TICKS = 200;
    /** How many restrained subjects one refresh pass re-reads at most. */
    private static final int RIG_REFRESH_BUDGET = 32;

    private static final java.util.concurrent.atomic.AtomicInteger SNAPSHOT_IDS =
            new java.util.concurrent.atomic.AtomicInteger();
    /** Subjects whose rig Townstead says may have changed, drained on the server tick. */
    private static final java.util.Set<UUID> RIG_DIRTY = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** The rig last published per subject: humanoid flag plus rig id. */
    private static final java.util.Map<UUID, String> PUBLISHED_RIG = new java.util.concurrent.ConcurrentHashMap<>();
    private static int rigRefreshCursor;
    private static int rigRefreshCounter;

    private RestraintSyncService() {
    }

    /**
     * The view of one subject, resolved against the world tables.
     *
     * <p>The holder is projected as an <em>entity id</em> rather than a UUID because the rope is
     * drawn every frame and a client resolves an entity id in constant time. Ids are per level, so a
     * holder in another dimension simply resolves to nobody, which is the correct answer anyway.
     */
    public static PhysicalRestraintView view(@Nullable MinecraftServer server, CrimeWorldData data,
                                             PhysicalRestraintState state) {
        return view(server, data, state, null);
    }

    /** The same, with the subject's entity when the caller already has it (for the rig). */
    public static PhysicalRestraintView view(@Nullable MinecraftServer server, CrimeWorldData data,
                                             PhysicalRestraintState state, @Nullable Entity subjectEntity) {
        int holderEntityId = PhysicalRestraintView.NO_HOLDER;
        TetherRecord tether = state.tetherId() != null ? data.tether(state.tetherId())
                : (state.escortId() != null ? data.tether(state.escortId()) : null);
        if (tether != null && tether.holder() != null && server != null) {
            Entity holder = findEntity(server, tether.holder());
            if (holder != null) {
                holderEntityId = holder.getId();
            }
        }
        DetentionRecord detention = state.detentionId() == null ? null : data.detention(state.detentionId());
        PhysicalRestraintView.DeviceView device = detention == null ? null : deviceView(server, detention);
        Entity subject = subjectEntity != null ? subjectEntity
                : server == null ? null : findEntity(server, state.subject());
        boolean humanoid = rigHumanoid(subject);
        String rig = rigId(subject);
        PUBLISHED_RIG.put(state.subject(), rigKey(humanoid, rig));
        return PhysicalRestraintView.of(state, holderEntityId, detention != null, device, humanoid, rig);
    }

    /** The device descriptor for one occupancy: kind, the loaded device's facing, pose and generation. */
    static PhysicalRestraintView.DeviceView deviceView(@Nullable MinecraftServer server, DetentionRecord detention) {
        int facing = -1;
        net.minecraft.core.BlockPos pos = detention.device().orElse(null);
        if (server != null && pos != null) {
            net.minecraft.server.level.ServerLevel level = dev.otectus.mcacrime.detention.DetentionService.levelOf(
                    server, detention.dimension());
            if (level != null && level.isLoaded(pos)) {
                net.minecraft.world.level.block.state.BlockState block = level.getBlockState(pos);
                if (block.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING)) {
                    facing = block.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING)
                            .get2DDataValue();
                }
            }
        }
        return new PhysicalRestraintView.DeviceView(detention.kind(), facing, detention.pose(),
                detention.occupantGeneration());
    }

    /**
     * Every subject with physical state right now, as views. Diagnostics and tests only: no client is ever
     * sent this list (0.8.0 review R04).
     */
    public static List<PhysicalRestraintView> snapshot(@Nullable MinecraftServer server,
                                                       CrimeWorldData data) {
        List<PhysicalRestraintView> views = new ArrayList<>();
        for (PhysicalRestraintState state : data.physicalRestraints()) {
            if (!state.vacant()) {
                views.add(view(server, data, state));
            }
        }
        return views;
    }

    /**
     * The subjects one viewer may be told about in a snapshot: those it tracks, in its own dimension,
     * with physical state. Never the viewer themselves; that travels on its own.
     */
    public static List<PhysicalRestraintView> scopedSnapshot(ServerPlayer viewer, CrimeWorldData data) {
        List<PhysicalRestraintView> views = new ArrayList<>();
        MinecraftServer server = viewer.getServer();
        if (!(viewer.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return views;
        }
        for (UUID tracked : RestraintViewers.tracked(viewer.getUUID())) {
            if (tracked.equals(viewer.getUUID())) {
                continue;
            }
            PhysicalRestraintState state = data.physicalRestraint(tracked);
            if (state == null || state.vacant()) {
                continue;
            }
            Entity entity = level.getEntity(tracked);
            if (entity == null) {
                continue; // tracked in another dimension's id space, or gone: not this viewer's scope now
            }
            views.add(view(server, data, state, entity));
        }
        return views;
    }

    /**
     * Sends one client its whole scoped picture: a reset, the tracked subjects in batches, then the
     * viewer's own state as its own message so no list bound can ever push it out.
     *
     * <p>This is the message that runs on login, on respawn and after a dimension change, each a moment
     * when the client's copy may be arbitrarily wrong.
     */
    public static void sendFullState(@Nullable ServerPlayer to, @Nullable CrimeWorldData data) {
        if (to == null || data == null) {
            return;
        }
        int snapshotId = SNAPSHOT_IDS.updateAndGet(previous -> previous == Integer.MAX_VALUE ? 1 : previous + 1);
        for (PhysicalStateS2CPacket batch : PhysicalStateS2CPacket.batches(snapshotId, scopedSnapshot(to, data))) {
            CrimeNetwork.sendPhysicalState(to, batch);
        }
        PhysicalRestraintState self = data.physicalRestraint(to.getUUID());
        if (self != null && !self.vacant()) {
            CrimeNetwork.sendPhysicalStateDelta(to,
                    new PhysicalStateDeltaS2CPacket(view(to.getServer(), data, self, to)));
        }
    }

    /**
     * {@code viewer} stopped tracking {@code subject}: forget them there (0.8.0 review A3). Only sent when
     * the subject still has state, because a release while tracked already reached the viewer as a delta.
     */
    public static void sendOnTrackingStop(@Nullable ServerPlayer viewer, @Nullable Entity subject,
                                          @Nullable CrimeWorldData data) {
        if (viewer == null || subject == null || data == null) {
            return;
        }
        PhysicalRestraintState state = data.physicalRestraint(subject.getUUID());
        if (state == null || state.vacant()) {
            return;
        }
        CrimeNetwork.sendPhysicalStateRemoval(viewer, new PhysicalStateRemoveS2CPacket(subject.getUUID(),
                state.generation(), state.revision()));
    }

    // --- rig publication ------------------------------------------------------------------------------

    /** Townstead reported that a villager's stage (and so perhaps its rig) changed. */
    public static void rigMayHaveChanged(@Nullable UUID subject) {
        if (subject != null && PUBLISHED_RIG.containsKey(subject)) {
            RIG_DIRTY.add(subject);
        }
    }

    /**
     * Re-reads rigs that may have changed and republishes the ones that did: every dirty subject first,
     * then, every {@link #RIG_REFRESH_INTERVAL_TICKS}, a bounded slice of restrained subjects for the
     * changes no event announced. Never an all-villager poll.
     */
    public static void tickRigs(@Nullable MinecraftServer server) {
        if (server == null) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        int budget = RIG_DIRTY_BUDGET;
        var dirty = RIG_DIRTY.iterator();
        while (dirty.hasNext() && budget-- > 0) {
            UUID subject = dirty.next();
            dirty.remove();
            republishRigIfChanged(server, data, subject);
        }
        if (++rigRefreshCounter < RIG_REFRESH_INTERVAL_TICKS) {
            return;
        }
        rigRefreshCounter = 0;
        List<PhysicalRestraintState> states = data.physicalRestraints();
        if (states.isEmpty()) {
            return;
        }
        int passes = Math.min(RIG_REFRESH_BUDGET, states.size());
        for (int i = 0; i < passes; i++) {
            PhysicalRestraintState state = states.get(Math.floorMod(rigRefreshCursor++, states.size()));
            if (!state.vacant()) {
                republishRigIfChanged(server, data, state.subject());
            }
        }
    }

    private static void republishRigIfChanged(MinecraftServer server, CrimeWorldData data, UUID subject) {
        PhysicalRestraintState state = data.physicalRestraint(subject);
        if (state == null || state.vacant()) {
            PUBLISHED_RIG.remove(subject);
            return;
        }
        Entity entity = findEntity(server, subject);
        if (entity == null) {
            return; // unloaded: the next tracking start sends the current rig
        }
        String now = rigKey(rigHumanoid(entity), rigId(entity));
        if (!now.equals(PUBLISHED_RIG.get(subject))) {
            broadcastDelta(entity, data);
        }
    }

    /** Server stop: nothing published belongs to the next world. */
    public static void clearRuntime() {
        RIG_DIRTY.clear();
        PUBLISHED_RIG.clear();
        rigRefreshCursor = 0;
        rigRefreshCounter = 0;
    }

    private static String rigKey(boolean humanoid, String rig) {
        return (humanoid ? "h:" : "n:") + (rig == null ? "" : rig);
    }

    /**
     * Whether this subject's settlement rig has arms a restraint can sit on.
     *
     * <p>Resolved here, on the server, because this is the only side where it can be: the Townstead
     * bridge binds at {@code ServerStartedEvent}, so a multiplayer client asking the same question
     * gets "humanoid" for everybody. Unknown answers "humanoid" for the same reason the client
     * fallback does: a wrong yes is a cosmetic oddity on an unusual body, a wrong no replaces the
     * cuffs with a band for every ordinary villager on the server.
     */
    public static boolean rigHumanoid(@Nullable Entity subject) {
        if (!(subject instanceof net.minecraft.world.entity.LivingEntity living)) {
            return true;
        }
        try {
            return dev.otectus.mcacrime.compat.TownsteadBridge.lifeStage(living).asOptional()
                    .map(dev.otectus.mcacrime.compat.TownsteadLifeStageView::humanoidRig)
                    .orElse(true);
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** The rig id itself, for the client's own diagnostics. Empty when the stage overrode nothing. */
    public static String rigId(@Nullable Entity subject) {
        if (!(subject instanceof net.minecraft.world.entity.LivingEntity living)) {
            return "";
        }
        try {
            return dev.otectus.mcacrime.compat.TownsteadBridge.lifeStage(living).asOptional()
                    .map(dev.otectus.mcacrime.compat.TownsteadLifeStageView::rig)
                    .orElse("");
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Tells everybody tracking {@code subject} what changed about them. */
    public static void broadcastDelta(@Nullable Entity subject, @Nullable CrimeWorldData data) {
        if (subject == null || data == null) {
            return;
        }
        PhysicalRestraintState state = data.physicalRestraint(subject.getUUID());
        if (state == null) {
            broadcastRemoval(subject, 0L);
            return;
        }
        CrimeNetwork.broadcastPhysicalStateDelta(subject,
                new PhysicalStateDeltaS2CPacket(view(subject.getServer(), data, state, subject)));
    }

    /** Tells everybody tracking {@code subject} to forget them. */
    public static void broadcastRemoval(@Nullable Entity subject, long revision) {
        if (subject == null) {
            return;
        }
        PUBLISHED_RIG.remove(subject.getUUID());
        CrimeNetwork.broadcastPhysicalStateRemoval(subject,
                new PhysicalStateRemoveS2CPacket(subject.getUUID(), revision));
    }

    /**
     * Tells everybody to forget a subject who is not loaded anywhere.
     *
     * <p>The unloaded twin of {@link #broadcastRemoval(Entity, long)}: a villager released from a cell
     * in a sleeping chunk still has to stop being drawn in cuffs on every client that saw them. Sent
     * to the whole player list because there is no entity left to derive a tracking set from, and one
     * small packet at the end of a captivity is cheaper than leaving stale gear on screen.
     */
    public static void broadcastRemoval(@Nullable MinecraftServer server, @Nullable UUID subject) {
        if (server == null || subject == null) {
            return;
        }
        PUBLISHED_RIG.remove(subject);
        PhysicalStateRemoveS2CPacket packet = new PhysicalStateRemoveS2CPacket(subject, 0L);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            CrimeNetwork.sendPhysicalStateRemoval(viewer, packet);
        }
    }

    /** Sends one tracking client one subject's state, for the moment it starts tracking them. */
    public static void sendOnTrackingStart(@Nullable ServerPlayer to, @Nullable Entity subject,
                                           @Nullable CrimeWorldData data) {
        if (to == null || subject == null || data == null) {
            return;
        }
        if (subject instanceof net.minecraft.world.entity.LivingEntity living) {
            dev.otectus.mcacrime.captivity.DetainedMarker.sync(living, data);
        }
        PhysicalRestraintState state = data.physicalRestraint(subject.getUUID());
        if (state == null || state.vacant()) {
            return; // nothing to draw; silence is the correct message
        }
        CrimeNetwork.sendPhysicalStateDelta(to,
                new PhysicalStateDeltaS2CPacket(view(to.getServer(), data, state, subject)));
    }

    /** The holder entity across every loaded level, or null. */
    @Nullable
    private static Entity findEntity(MinecraftServer server, UUID id) {
        for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }
}
