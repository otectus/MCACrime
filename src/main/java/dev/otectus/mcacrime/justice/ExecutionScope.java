package dev.otectus.mcacrime.justice;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * The provenance of one lawful execution strike, bound to the exact damage it causes (0.8.0 review R08/H1).
 *
 * <h2>The defect it closes</h2>
 *
 * <p>A guillotine strike is ordinary {@code hang} damage attributed to the player who released the blade.
 * With capital sentences for NPCs enabled, a real player carrying out a lawful execution of an MCA villager
 * therefore entered the villager harm/kill charge path, MCA's native hearts and murder witnesses, and
 * MCA: Reputation's assault/kill records like any murderer.
 *
 * <h2>Why it is this narrow</h2>
 *
 * <p>Exempting the {@code hang} damage type would hide every kidnapper who chokes a captive with a chain;
 * exempting "a victim with a capital sentence" would legalise an unrelated sword attack on a prisoner. So the
 * scope names one actor, one victim and one {@link DamageSource} <em>object</em>, opened by the device
 * immediately before it applies the damage and closed straight after. Everything that judges that damage
 * synchronously (Crime's own damage incident sampler, MCA's native hurt/kill hooks, MCA: Reputation's
 * per-incident exemption query) asks {@link ThiefCombatService}, which asks here first and answers
 * {@link ThiefCombatPolicy.Reason#LAWFUL_EXECUTION}. A deferred judgement of the same damage still matches,
 * because the source object is remembered by identity for a short, bounded time; a later blow, with a new
 * source, never does.
 *
 * <p>The scope is the legal basis only. Whether the strike was authorised is decided before it is opened
 * ({@code ExecutionAuthorization.strikeVerdict}); confirmed death, not the swing, settles the sentence.
 */
public final class ExecutionScope {

    /** How long a used execution source is still recognised for a deferred judgement, in ticks. */
    public static final long REMEMBER_TICKS = 40L;
    /** A ceiling on remembered sources. */
    private static final int MAX_REMEMBERED = 64;

    /**
     * One open strike.
     *
     * @param actor    who released it, or null for a device the law operated with nobody present
     * @param victim   the condemned occupant
     * @param source   the exact damage source the strike applies
     * @param orderId  the execution order the strike carries out
     * @param device   the device kind, for diagnostics
     */
    public record Strike(@Nullable UUID actor, UUID victim, DamageSource source, @Nullable UUID orderId,
                         String device) {
    }

    private record Remembered(Strike strike, long until) {
    }

    private static final ThreadLocal<ArrayDeque<Strike>> OPEN = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Map<DamageSource, Remembered> RECENT = new IdentityHashMap<>();

    private ExecutionScope() {
    }

    /**
     * Applies {@code damage} inside the scope of one lawful strike and returns its result. The scope is closed
     * whatever happens, and the source is remembered for {@link #REMEMBER_TICKS} afterwards.
     */
    public static boolean strike(Strike strike, long gameTime, java.util.function.BooleanSupplier damage) {
        if (strike == null || strike.victim() == null || strike.source() == null) {
            return damage.getAsBoolean();
        }
        ArrayDeque<Strike> stack = OPEN.get();
        stack.push(strike);
        try {
            return damage.getAsBoolean();
        } finally {
            if (stack.peek() == strike) {
                stack.pop();
            } else {
                stack.remove(strike);
            }
            if (stack.isEmpty()) {
                OPEN.remove();
            }
            synchronized (RECENT) {
                prune(gameTime);
                if (RECENT.size() >= MAX_REMEMBERED) {
                    Iterator<DamageSource> oldest = RECENT.keySet().iterator();
                    oldest.next();
                    oldest.remove();
                }
                RECENT.put(strike.source(), new Remembered(strike, gameTime + REMEMBER_TICKS));
            }
        }
    }

    /** The lawful strike this exact damage belongs to, if any: the open one, or a remembered one. */
    @Nullable
    public static Strike covering(@Nullable LivingEntity target, @Nullable DamageSource source) {
        return target == null ? null : covering(target.getUUID(), target.level().getGameTime(), source);
    }

    /** The same question by the target's id and the game time it is asked at. */
    @Nullable
    static Strike covering(@Nullable UUID target, long gameTime, @Nullable DamageSource source) {
        if (target == null || source == null) {
            return null;
        }
        for (Strike open : OPEN.get()) {
            if (open.source() == source && open.victim().equals(target)) {
                return open;
            }
        }
        synchronized (RECENT) {
            Remembered remembered = RECENT.get(source);
            if (remembered != null && remembered.strike().victim().equals(target) && gameTime <= remembered.until()) {
                return remembered.strike();
            }
        }
        return null;
    }

    /**
     * The open strike by {@code actor} on {@code target}, for a judgement that names the actor but not the
     * source (MCA: Reputation's query). Only an open scope answers: a remembered one would let a later,
     * different blow by the same actor borrow the execution.
     */
    @Nullable
    public static Strike open(@Nullable LivingEntity target, @Nullable UUID actor) {
        return target == null ? null : open(target.getUUID(), actor);
    }

    /** The same question by the target's id. */
    @Nullable
    static Strike open(@Nullable UUID target, @Nullable UUID actor) {
        if (target == null || actor == null) {
            return null;
        }
        for (Strike open : OPEN.get()) {
            if (actor.equals(open.actor()) && open.victim().equals(target)) {
                return open;
            }
        }
        return null;
    }

    private static void prune(long gameTime) {
        RECENT.values().removeIf(remembered -> remembered.until() < gameTime);
    }

    /** Server stop. */
    public static void clear() {
        synchronized (RECENT) {
            RECENT.clear();
        }
    }
}
