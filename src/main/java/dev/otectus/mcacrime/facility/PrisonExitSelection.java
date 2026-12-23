package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonExitSelectS2CPacket;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Server-authoritative world floor-block selection for a prison's manual release exit.
 *
 * <p>Deliberately separate from {@link PrisonSelection} (corner registration) and normal block use.
 * Started only from Manage Prison → Overview by an authorized manager, expires after
 * {@link #TIMEOUT_TICKS} ticks of inactivity, supports cancellation, previews the standing position
 * above the clicked floor block, and rechecks prison identity, permissions and destination safety on
 * confirmation through {@link PrisonReleaseExit}.
 */
public final class PrisonExitSelection {

    /** Abandoned selection timeout (60 seconds). */
    public static final int TIMEOUT_TICKS = 1200;
    /** Minimum ticks between previewing a floor block and re-clicking it to confirm. */
    public static final int CONFIRM_DELAY_TICKS = 10;
    /** Maximum player reach for clicking a floor block during exit selection. */
    public static final int CLICK_REACH = 8;

    private record Session(UUID token, UUID jailId, String prisonName, ResourceLocation dimension,
                           @Nullable BlockPos previewFloor, @Nullable BlockPos previewFeet,
                           @Nullable PrisonReleaseExit.Reason previewReason,
                           long previewedAt, long expiresAt) {
    }

    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();

    static {
        PrisonEvents.subscribe(PrisonExitSelection::onJailChanged);
    }

    private PrisonExitSelection() {
    }

    public static boolean isActive(@Nullable ServerPlayer player) {
        if (player == null) {
            return false;
        }
        Session session = SESSIONS.get(player);
        if (session == null) {
            return false;
        }
        MinecraftServer server = player.serverLevel().getServer();
        long now = server.overworld().getGameTime();
        if (now >= session.expiresAt()) {
            expirePlayer(player, session);
            return false;
        }
        return true;
    }

    /** Starts an exit-selection session for {@code jail} and pushes the client overlay/close packet. */
    public static boolean begin(ServerPlayer player, PermanentJail jail) {
        if (player == null || jail == null) {
            return false;
        }
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server) || !jail.active()
                || !jail.equals(store.jail(jail.id()))
                || !jail.dimension().equals(level.dimension().location())
                || !PrisonAuthority.may(player, jail, PrisonAuthority.Power.MANAGE)) {
            player.sendSystemMessage(Component.translatable("gui.mcacrime.prison.denied"));
            return false;
        }
        long now = server.overworld().getGameTime();
        UUID token = UUID.randomUUID();
        String displayName = displayName(jail);
        Session session = new Session(token, jail.id(), displayName, jail.dimension(),
                null, null, null, now, now + TIMEOUT_TICKS);
        SESSIONS.put(player, session);
        PrisonReleaseExit.Status status = PrisonReleaseExit.inspect(server, jail);
        sync(player, session, status.effectiveExit(), TIMEOUT_TICKS);
        mark(player, status.effectiveExit(), true);
        player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.start", displayName));
        return true;
    }

    /** Handles a floor-block click during exit selection (preview, move preview, or confirm same block). */
    public static void handleFloorClick(ServerPlayer player, UUID token, BlockPos floor) {
        Session session = SESSIONS.get(player);
        if (session == null || !session.token().equals(token) || floor == null) {
            clearInvalidClient(player);
            return;
        }
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        long now = server.overworld().getGameTime();
        if (now >= session.expiresAt()) {
            expirePlayer(player, session);
            return;
        }
        PermanentJailStore store = PermanentJails.store(server);
        PermanentJail jail = store == null ? null : store.jail(session.jailId());
        if (jail == null || !jail.active() || !jail.dimension().equals(session.dimension())
                || !level.dimension().location().equals(session.dimension())) {
            endSession(player, "mcacrime.facility.exit.select.stale");
            return;
        }
        if (!ServerMutationGate.allows(server)
                || !PrisonAuthority.may(player, jail, PrisonAuthority.Power.MANAGE)) {
            endSession(player, "gui.mcacrime.prison.denied");
            return;
        }
        BlockPos clickedFloor = floor.immutable();
        if (!player.blockPosition().closerThan(clickedFloor, CLICK_REACH)) {
            player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.too_far_click"));
            return;
        }
        // Re-clicking the already-previewed valid floor block after the debounce delay confirms the change.
        if (clickedFloor.equals(session.previewFloor()) && session.previewReason() == PrisonReleaseExit.Reason.OK) {
            if (now - session.previewedAt() < CONFIRM_DELAY_TICKS) {
                return;
            }
            commit(player, session, jail, level, clickedFloor.above());
            return;
        }
        BlockPos feet = clickedFloor.above();
        PrisonReleaseExit.Reason verdict = PrisonReleaseExit.validate(level, store, jail, feet, player);
        Session updated = new Session(session.token(), jail.id(), displayName(jail), jail.dimension(),
                clickedFloor, feet, verdict, now, now + TIMEOUT_TICKS);
        SESSIONS.put(player, updated);
        PrisonReleaseExit.Status status = PrisonReleaseExit.inspect(server, jail);
        sync(player, updated, status.effectiveExit(), TIMEOUT_TICKS);
        mark(player, feet, verdict == PrisonReleaseExit.Reason.OK);
        if (verdict == PrisonReleaseExit.Reason.OK) {
            player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.preview_valid",
                    updated.prisonName(), feet.toShortString()));
        } else {
            player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.preview_invalid",
                    updated.prisonName(), feet.toShortString(), verdict.message()));
        }
    }

    /** Explicit confirm action for the currently previewed standing position. */
    public static void handleConfirm(ServerPlayer player, UUID token) {
        Session session = SESSIONS.get(player);
        if (session == null || !session.token().equals(token) || session.previewFeet() == null) {
            clearInvalidClient(player);
            return;
        }
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        long now = server.overworld().getGameTime();
        if (now >= session.expiresAt()) {
            expirePlayer(player, session);
            return;
        }
        if (now - session.previewedAt() < CONFIRM_DELAY_TICKS) {
            return;
        }
        PermanentJailStore store = PermanentJails.store(server);
        PermanentJail jail = store == null ? null : store.jail(session.jailId());
        if (jail == null || !jail.active() || !jail.dimension().equals(session.dimension())
                || !level.dimension().location().equals(session.dimension())) {
            endSession(player, "mcacrime.facility.exit.select.stale");
            return;
        }
        commit(player, session, jail, level, session.previewFeet());
    }

    private static void commit(ServerPlayer player, Session session, PermanentJail jail,
                               ServerLevel level, BlockPos feet) {
        MinecraftServer server = level.getServer();
        PrisonReleaseExit.MutationResult result = PrisonReleaseExit.set(server, player, false, jail, level, feet);
        if (result.ok()) {
            SESSIONS.remove(player);
            CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
            mark(player, feet, true);
            player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.set.done",
                    displayName(jail), feet.toShortString()));
            return;
        }
        // Identity or permission loss ends selection; destination changes keep selection open with the new reason.
        if (result.reason() == PrisonReleaseExit.Reason.DENIED
                || result.reason() == PrisonReleaseExit.Reason.STALE
                || result.reason() == PrisonReleaseExit.Reason.NOT_ACTIVE
                || result.reason() == PrisonReleaseExit.Reason.READ_ONLY
                || result.reason() == PrisonReleaseExit.Reason.WRONG_DIMENSION) {
            endSession(player, result.reason().messageKey());
            return;
        }
        long now = server.overworld().getGameTime();
        Session refreshed = new Session(session.token(), jail.id(), displayName(jail), jail.dimension(),
                feet.below(), feet, result.reason(), now, now + TIMEOUT_TICKS);
        SESSIONS.put(player, refreshed);
        PrisonReleaseExit.Status status = PrisonReleaseExit.inspect(server, jail);
        sync(player, refreshed, status.effectiveExit(), TIMEOUT_TICKS);
        mark(player, feet, false);
        player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.preview_invalid",
                refreshed.prisonName(), feet.toShortString(), result.reason().message()));
    }

    public static void handleCancel(ServerPlayer player, UUID token) {
        Session session = SESSIONS.get(player);
        if (session == null || !session.token().equals(token)) {
            clearInvalidClient(player);
            return;
        }
        endSession(player, "mcacrime.facility.exit.select.cancel");
    }

    public static void cancelQuietly(@Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (SESSIONS.remove(player) != null) {
            CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
        }
    }

    static void tick(MinecraftServer server, long now) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<ServerPlayer, Session>> it = SESSIONS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ServerPlayer, Session> entry = it.next();
            ServerPlayer player = entry.getKey();
            Session session = entry.getValue();
            if (player == null || player.isRemoved()) {
                it.remove();
                continue;
            }
            if (player.serverLevel().getServer() != server) {
                continue;
            }
            if (now >= session.expiresAt()) {
                it.remove();
                CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
                player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.expired"));
            }
        }
    }

    private static void onJailChanged(MinecraftServer server, UUID jailId) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        PermanentJailStore store = PermanentJails.store(server);
        PermanentJail live = store == null ? null : store.jail(jailId);
        if (live != null && live.active()) {
            return;
        }
        Iterator<Map.Entry<ServerPlayer, Session>> it = SESSIONS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ServerPlayer, Session> entry = it.next();
            ServerPlayer player = entry.getKey();
            Session session = entry.getValue();
            if (player == null || player.isRemoved()) {
                it.remove();
                continue;
            }
            if (player.serverLevel().getServer() == server && session.jailId().equals(jailId)) {
                it.remove();
                CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
                player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.stale"));
            }
        }
    }

    private static void expirePlayer(ServerPlayer player, Session session) {
        SESSIONS.remove(player, session);
        CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
        player.sendSystemMessage(Component.translatable("mcacrime.facility.exit.select.expired"));
    }

    private static void endSession(ServerPlayer player, String messageKey) {
        SESSIONS.remove(player);
        CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
        player.sendSystemMessage(Component.translatable(messageKey));
    }

    private static void clearInvalidClient(ServerPlayer player) {
        if (player != null) {
            CrimeNetwork.sendPrisonExitSelect(player, PrisonExitSelectS2CPacket.inactive());
        }
    }

    private static void sync(ServerPlayer player, Session session, @Nullable BlockPos currentExit, int remainingTicks) {
        boolean valid = session.previewReason() == PrisonReleaseExit.Reason.OK;
        String reasonCode = session.previewReason() == null || valid ? "" : session.previewReason().code();
        CrimeNetwork.sendPrisonExitSelect(player, new PrisonExitSelectS2CPacket(
                true, session.token(), session.prisonName(), session.dimension().toString(),
                currentExit, session.previewFloor(), session.previewFeet(), valid, reasonCode, remainingTicks));
    }

    private static void mark(ServerPlayer player, BlockPos pos, boolean valid) {
        ServerLevel level = player.serverLevel();
        if (level.isLoaded(pos)) {
            level.sendParticles(player, valid ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.FLAME, false,
                    pos.getX() + 0.5D, pos.getY() + 0.3D, pos.getZ() + 0.5D, 10, 0.2D, 0.35D, 0.2D, 0.01D);
        }
    }

    private static String displayName(PermanentJail jail) {
        return jail.name().isBlank() ? jail.id().toString().substring(0, 8) : jail.name();
    }
}
