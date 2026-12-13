package dev.otectus.mcacrime.event;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.event.CrimeWitnessedEvent;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.detect.WitnessResult;
import dev.otectus.mcacrime.enforcement.LegalBasis;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The three §10.3 ambient player messages missing from earlier phases: <b>band change</b>, <b>"a guard saw
 * your crime"</b>, and <b>why a guard is pursuing you</b>. Sent server-side via {@code sendSystemMessage}
 * (as the jail/fine/surrender feedback already is). A transient per-player throttle keyed on
 * {@code "uuid|kind"} keeps repeated events from spamming chat; guard-pursuit notices are additionally
 * edge-triggered per active pursuit/reason so a single chase does not repeat the same line every throttle
 * window. Transient state is cleared on logout and never persisted (same rationale as the harm cooldown).
 * Band transitions are inherently rare and are not throttled.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class AmbientMessages {

    /**
     * Minimum ticks without any guard targeting the player before the same reason counts as a fresh pursuit.
     */
    public static final long GUARD_AGGRO_DISENGAGE_TICKS = 1200L;

    private record ActiveGuardAggro(String reasonKey, long lastSeenTick) {
    }

    private static final ConcurrentHashMap<String, Integer> LAST_SENT = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, ActiveGuardAggro> ACTIVE_GUARD_AGGRO = new ConcurrentHashMap<>();

    private AmbientMessages() {
    }

    private static boolean enabled() {
        return McaCrimeConfig.COMMON.ambientMessagesEnabled.get();
    }

    /** True if a message of this kind was sent to this player within the throttle window (and records this send otherwise). */
    private static boolean throttled(ServerPlayer player, String kind) {
        int window = McaCrimeConfig.COMMON.ambientMessageThrottleTicks.get();
        return throttled(player.getUUID(), kind, player.tickCount, window);
    }

    private static boolean throttled(UUID playerId, String kind, int now, int window) {
        String key = playerId + "|" + kind;
        Integer last = LAST_SENT.get(key);
        if (last != null && window > 0 && now >= last && now - last < window) {
            return true;
        }
        LAST_SENT.put(key, now);
        return false;
    }

    /**
     * Announces pursuit once when it starts, changes reason, or resumes after disengagement.
     */
    private static boolean shouldSendGuardAggro(ActiveGuardAggro current, String reasonKey, long now) {
        return !current.reasonKey().equals(reasonKey) || now < current.lastSeenTick()
                || now - current.lastSeenTick() >= GUARD_AGGRO_DISENGAGE_TICKS;
    }

    static boolean recordGuardAggro(@Nullable UUID playerId, @Nullable String reasonKey,
                                    long now, int playerTickCount, int throttleWindow) {
        // Challenge closure and breaking away from an escort send their own feedback.
        if (playerId == null || reasonKey == null || reasonKey.isEmpty()
                || LegalBasis.RESISTING_ARREST.reasonKey().equals(reasonKey)) {
            return false;
        }
        ActiveGuardAggro current = ACTIVE_GUARD_AGGRO.get(playerId);
        if (current != null && !shouldSendGuardAggro(current, reasonKey, now)) {
            ACTIVE_GUARD_AGGRO.put(playerId, new ActiveGuardAggro(current.reasonKey(), now));
            return false;
        }
        if (throttled(playerId, "guardaggro", playerTickCount, throttleWindow)) {
            return false;
        }
        ACTIVE_GUARD_AGGRO.put(playerId, new ActiveGuardAggro(reasonKey, now));
        return true;
    }

    /** Band transition message (rare; not throttled). Called from {@link CrimeBandSync}. */
    public static void bandChanged(ServerPlayer player, Band band) {
        if (!enabled()) {
            return;
        }
        player.sendSystemMessage(Component.translatable("mcacrime.msg.band." + band.name().toLowerCase(Locale.ROOT)));
    }

    @SubscribeEvent
    public static void onWitnessed(CrimeWitnessedEvent event) {
        if (!enabled()) {
            return;
        }
        ServerPlayer player = event.getPlayer();
        if (player == null || throttled(player, "witnessed")) {
            return;
        }
        player.sendSystemMessage(Component.translatable("mcacrime.msg.witnessed"));
    }

    /**
     * "Your sister saw it and said nothing" (throttled). Called from the commit tail with the witness
     * result, because the loyal set is not on {@link CrimeWitnessedEvent} — by design: that event fires
     * for crimes that <em>were</em> reported, and a crime only family saw was not.
     *
     * <p>The relative is named when the server can still resolve them; when it cannot, the count alone
     * is sent rather than a blank name, and nobody who was not there is ever named.
     */
    public static void loyalWitness(ServerPlayer player, WitnessResult witnesses) {
        if (!enabled() || !McaCrimeConfig.COMMON.notifyOnLoyalWitness.get() || player == null
                || witnesses == null || witnesses.loyalIds().isEmpty()
                || !(player.level() instanceof ServerLevel level) || throttled(player, "familyloyal")) {
            return;
        }
        Component name = null;
        for (UUID loyalId : witnesses.loyalIds()) {
            if (level.getEntity(loyalId) instanceof LivingEntity relative) {
                name = McaCompat.getVillagerDisplayName(relative);
                break;
            }
        }
        if (name == null) {
            return;
        }
        player.sendSystemMessage(Component.translatable("mcacrime.msg.family.loyal", name,
                witnesses.loyalIds().size() - 1));
    }

    /** Guard-pursuit reason message (edge-triggered per pursuit/reason, bounded by throttle). Called from {@link dev.otectus.mcacrime.enforcement.GuardEnforcement}. */
    public static void noteGuardAggro(ServerPlayer player, String reasonKey) {
        if (player == null || !enabled()) {
            return;
        }
        int window = McaCrimeConfig.COMMON.ambientMessageThrottleTicks.get();
        if (!recordGuardAggro(player.getUUID(), reasonKey, player.level().getGameTime(), player.tickCount, window)) {
            return;
        }
        player.sendSystemMessage(Component.translatable(reasonKey));
    }

    /** Clears active guard-pursuit notice tracking for {@code player} so a future pursuit can announce again. */
    public static void clearGuardAggro(@Nullable ServerPlayer player) {
        if (player != null) {
            clearGuardAggro(player.getUUID());
        }
    }

    /** Clears active guard-pursuit notice tracking for {@code playerId}. */
    public static void clearGuardAggro(@Nullable UUID playerId) {
        if (playerId != null) {
            ACTIVE_GUARD_AGGRO.remove(playerId);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            String prefix = player.getUUID() + "|";
            LAST_SENT.keySet().removeIf(k -> k.startsWith(prefix));
            ACTIVE_GUARD_AGGRO.remove(player.getUUID());
        }
    }

    public static void clearRuntime() {
        LAST_SENT.clear();
        ACTIVE_GUARD_AGGRO.clear();
    }
}
