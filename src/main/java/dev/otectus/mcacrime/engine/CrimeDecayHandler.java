package dev.otectus.mcacrime.engine;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.CrimeMath;
import dev.otectus.mcacrime.crime.KarmaSource;
import dev.otectus.mcacrime.enforcement.ArrestPhases;
import dev.otectus.mcacrime.enforcement.ArrestStates;
import dev.otectus.mcacrime.jail.JailConfine;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Optional;

/**
 * Online-tick Karma/Heat decay (spec §3.1, §7.1). The decay clock is a mod-owned monotonic counter
 * ({@link PlayerCrimeData#getOnlineTicksLived()}) advanced once per server player tick — never
 * {@code level.getGameTime()} or {@code player.tickCount}. Because it only advances while the player is
 * online and ticking, <b>logout pauses decay and restart resumes it</b> by construction: a player can
 * neither wait out Heat offline nor lose Karma while away.
 *
 * <p>Karma normalises gently toward 0 at {@code karmaDecayPerDay} per online MC day; Heat bleeds off at
 * {@code heatDecayPerMinute} per online minute. Both route through {@link CrimeState} so they clamp and
 * fire the wanted/band-change events. Only the counter increment runs every tick; the (rare) decay work
 * is throttled to ~1 Hz and does nothing while a player's values are already at rest.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeDecayHandler {

    /** One Minecraft day. */
    private static final long KARMA_PERIOD_TICKS = 24000L;
    /** One online minute (20 ticks/second × 60). */
    private static final long HEAT_PERIOD_TICKS = 1200L;

    private CrimeDecayHandler() {
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        Optional<PlayerCrimeData> opt = CrimeCapabilities.get(player);
        if (opt.isEmpty()) {
            return;
        }
        if (!ServerMutationGate.allows(player.getServer())) {
            // Decay, sentences and captivity clocks all write. On a read-only store they would run in
            // memory and be thrown away at shutdown, which is worse than not running: a prisoner would
            // serve their whole sentence and still be serving it after a restart.
            return;
        }
        PlayerCrimeData data = opt.get();
        long online = data.incrementOnlineTicks(); // the only clock decay reads
        // Jail sentence + kidnapping cap decrement every online tick (matching the clock) BEFORE the throttle.
        if (data.isJailed()) {
            JailService.tick(player, data);
        }
        if (data.getHeldByRef() != null) {
            CustodyService.tick(player); // kidnapping captive: real-time captivity-cap accounting (§7.2)
        }
        // The lead itself is gone from here (0.7.5 M4.3). One engine holds every subject now, and it
        // is ticked from tether/TetherServerEvents over the tether index rather than from a
        // per-player pump that only ever knew about players -- which is why a villager on an escort
        // used to need a vanilla lead instead. What is left for the player pump is the one thing that
        // is genuinely about this player's own state.
        if (ArrestPhases.isRestrained(data.arrestPhase())
                && McaCrimeConfig.COMMON.restrainedPlayerRestrictions.get()) {
            player.setSprinting(false);
        }
        if (player.tickCount % 20 != 0) {
            return; // throttle decay work to ~once per second
        }
        applyHeatDecay(player, data, online);
        applyKarmaDecay(player, data, online);
        // A refusal lapses on the player's own online clock, like every other decaying consequence.
        CrimeState.tickResistingArrest(player, data);
        // So does Heat a mask is still holding, when the operator has given it a shelf life at all.
        dev.otectus.mcacrime.mask.MaskHeatLedger.prune(data.getPendingMaskedHeat(), online,
                McaCrimeConfig.COMMON.maskedHeatExpiryTicks.get());
        // So does a stand-down after an arrest that could not be completed.
        ArrestStates.tickRecovery(player, data);
        // Throttled (~1/s) soft-confine / breakout / tether checks.
        if (data.isJailed()) {
            JailConfine.tick(player, data);
        }
    }

    private static void applyHeatDecay(ServerPlayer player, PlayerCrimeData data, long online) {
        long steps = CrimeMath.stepsElapsed(online, data.getLastHeatDecayTick(), HEAT_PERIOD_TICKS);
        if (steps <= 0L) {
            return;
        }
        long perStep = McaCrimeConfig.COMMON.heatDecayPerMinute.get();
        if (perStep > 0L && data.getHeat() > 0L) {
            CrimeState.addHeat(player, -dev.otectus.mcacrime.util.SafeMath.mulSat(perStep, steps)); // clamps at 0; fires wanted edge
        }
        data.setLastHeatDecayTick(dev.otectus.mcacrime.util.SafeMath.addSat(
                data.getLastHeatDecayTick(), dev.otectus.mcacrime.util.SafeMath.mulSat(steps, HEAT_PERIOD_TICKS)));
    }

    private static void applyKarmaDecay(ServerPlayer player, PlayerCrimeData data, long online) {
        long steps = CrimeMath.stepsElapsed(online, data.getLastKarmaDecayTick(), KARMA_PERIOD_TICKS);
        if (steps <= 0L) {
            return;
        }
        long perStep = McaCrimeConfig.COMMON.karmaDecayPerDay.get();
        long karma = data.getKarma();
        if (perStep > 0L && karma != 0L) {
            long target = CrimeMath.decayTowardZero(karma, perStep, steps);
            long delta = target - karma;
            if (delta != 0L) {
                CrimeState.addKarma(player, delta, KarmaSource.DECAY); // clamps; recomputes band; fires event
            }
        }
        data.setLastKarmaDecayTick(dev.otectus.mcacrime.util.SafeMath.addSat(
                data.getLastKarmaDecayTick(), dev.otectus.mcacrime.util.SafeMath.mulSat(steps, KARMA_PERIOD_TICKS)));
    }
}
