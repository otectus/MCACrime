package dev.otectus.mcacrime.client.gui.cinematic;

/**
 * Pure, reduced-motion-aware animation math shared across CINEMATIC screens and HUD toasts.
 */
public final class CrimeCinematicMotion {

    private CrimeCinematicMotion() {
    }

    public static float easeOutCubic(float t) {
        float clamped = Math.max(0.0F, Math.min(1.0F, t));
        float inv = 1.0F - clamped;
        return 1.0F - inv * inv * inv;
    }

    public static float openProgress(long openedNanos, long nowNanos, float durationMs,
                                     boolean animationsEnabled, boolean reducedMotion) {
        if (!animationsEnabled || reducedMotion || durationMs <= 0.0F) {
            return 1.0F;
        }
        float elapsedMs = Math.max(0.0F, (nowNanos - openedNanos) / 1_000_000.0F);
        return easeOutCubic(elapsedMs / durationMs);
    }

    public static float approach(float current, float target, float speed,
                                 boolean animationsEnabled, boolean reducedMotion) {
        if (!animationsEnabled || reducedMotion) {
            return target;
        }
        return current + (target - current) * Math.max(0.0F, Math.min(1.0F, speed));
    }
}
