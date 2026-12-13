package dev.otectus.mcacrime.npccrime;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/** Carries the director's nonlethal policy through the synchronous damage callback. */
public final class NonlethalNpcHit {
    private record Hit(LivingEntity target, DamageSource source) {}

    private static final ThreadLocal<Hit> ACTIVE = new ThreadLocal<>();

    private NonlethalNpcHit() {}

    static boolean hurt(LivingEntity target, DamageSource source, float amount) {
        Hit previous = ACTIVE.get();
        ACTIVE.set(new Hit(target, source));
        try {
            return target.hurt(source, amount);
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
        }
    }

    public static float clamp(LivingEntity target, DamageSource source, float amount) {
        Hit hit = ACTIVE.get();
        if (hit == null || hit.target() != target || hit.source() != source) return amount;
        return Math.min(amount, Math.max(0.0F, target.getHealth() - 1.0F));
    }
}
