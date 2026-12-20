package dev.otectus.mcacrime.detention;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.justice.ExecutionScope;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import dev.otectus.mcacrime.tether.TetherDamage;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the execution devices share (0.8.0 review H1/H3): the unlawful-use confirmation, and the one strike that
 * either carries out a lawful order or causes ordinary, attributed harm. Only what more than one device needs;
 * each device keeps its own block entity, timing and feedback.
 *
 * <h2>Lawful</h2>
 * A strike carrying a verified order applies its damage inside {@link ExecutionScope}, so every judge of that
 * exact damage treats it as a lawful execution. The order is consumed by the attempt: a confirmed death settles
 * the sentence once ({@code CustodyTransitionService.onExecuted}); a blow that does not kill (a totem, a revive,
 * armour, another mod) is a completed attempt and needs a fresh deliberate use, never an automatic retry.
 *
 * <h2>Unlawful</h2>
 * Only with {@code detention.allowUnlawfulDeviceUse}, only for a player, and only after a warning and a deliberate
 * second activation inside {@code detention.unlawfulConfirmTicks}. The harm is ordinary damage attributed to the
 * actor, so the normal crime detection classifies whatever actually happened (harm, killing a villager, a guard,
 * a player, robbery-murder precedence). It never runs inside an execution scope, never serves a sentence and never
 * closes the victim's cases. Damage protections are not bypassed: a player victim on a server with PvP off takes
 * no player-attributed damage, exactly as from a sword.
 */
public final class DeviceActions {

    /** What an unlawful-use request answered. */
    public enum Unlawful {
        /** The server does not allow unlawful device use. */
        DISABLED,
        /** The actor was warned; a second activation inside the window goes ahead. */
        WARNED,
        /** This is the deliberate second activation. */
        CONFIRMED
    }

    /** One strike's result. */
    public enum Outcome {
        KILLED,
        SURVIVED,
        NO_EFFECT
    }

    private record Confirm(ResourceLocation dimension, BlockPos device, UUID occupant, long generation, long until) {
    }

    private static final Map<UUID, Confirm> CONFIRMS = new ConcurrentHashMap<>();

    private DeviceActions() {
    }

    public static boolean unlawfulAllowed() {
        try {
            return McaCrimeConfig.COMMON.allowUnlawfulDeviceUse.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    static int confirmTicks() {
        try {
            return McaCrimeConfig.COMMON.unlawfulDeviceConfirmTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 60;
        }
    }

    /**
     * Asks to work a device on {@code occupant} without a lawful order. The second request for the same device,
     * occupant and occupancy generation inside the window confirms; anything else warns afresh.
     */
    public static Unlawful requestUnlawful(ServerPlayer actor, ResourceLocation dimension, BlockPos device,
                                           UUID occupant, long generation, long now) {
        if (!unlawfulAllowed() || actor == null || occupant == null || actor.getUUID().equals(occupant)) {
            return Unlawful.DISABLED;
        }
        Confirm previous = CONFIRMS.remove(actor.getUUID());
        if (previous != null && previous.until() >= now && previous.dimension().equals(dimension)
                && previous.device().equals(device) && previous.occupant().equals(occupant)
                && previous.generation() == generation) {
            return Unlawful.CONFIRMED;
        }
        CONFIRMS.put(actor.getUUID(), new Confirm(dimension, device.immutable(), occupant, generation,
                now + confirmTicks()));
        return Unlawful.WARNED;
    }

    /** Forgets every pending confirmation (server stop, config reload). */
    public static void clear() {
        CONFIRMS.clear();
    }

    /**
     * The lethal blow of a device, lawful or not.
     *
     * @param lawful  whether a verified order authorises it; when false the harm is an ordinary attack
     * @param orderId the order a lawful strike carries out; ignored when unlawful
     * @param device  the device kind, for diagnostics
     */
    public static Outcome strike(ServerLevel level, LivingEntity target, @Nullable Entity actor, boolean lawful,
                                 @Nullable UUID orderId, String device) {
        DamageSource source = TetherDamage.hang(level, actor);
        if (source == null || target == null || !target.isAlive()) {
            return Outcome.NO_EFFECT;
        }
        float lethal = target.getMaxHealth() + target.getAbsorptionAmount() + 1.0F;
        boolean hurt;
        if (lawful) {
            hurt = ExecutionScope.strike(new ExecutionScope.Strike(actor == null ? null : actor.getUUID(),
                    target.getUUID(), source, orderId, device), level.getGameTime(), () -> target.hurt(source, lethal));
        } else {
            hurt = target.hurt(source, lethal);
        }
        boolean dead = hurt && !target.isAlive()
                && dev.otectus.mcacrime.detect.DamageIncidentService.confirmedStrike(level, target, source);
        if (!lawful) {
            return dead ? Outcome.KILLED : hurt ? Outcome.SURVIVED : Outcome.NO_EFFECT;
        }
        if (!dead) {
            // A completed attempt: the order is spent, and only a fresh deliberate use may try again.
            ExecutionAuthorization.clear(target.getUUID(), ExecutionAuthorization.ClearReason.ATTEMPTED);
            return hurt ? Outcome.SURVIVED : Outcome.NO_EFFECT;
        }
        ExecutionAuthorization.clear(target.getUUID(), ExecutionAuthorization.ClearReason.CARRIED_OUT);
        CustodyTransitionService.onExecuted(level.getServer(), target, actor);
        return Outcome.KILLED;
    }
}
