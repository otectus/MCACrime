package dev.otectus.mcacrime.client.gui.cinematic;

import dev.otectus.mcacrime.McaCrimeConfig;

/**
 * Safe client configuration accessors for CINEMATIC theme, accessibility motion, HUD, and audio.
 */
public final class CrimeGuiTheme {

    private CrimeGuiTheme() {
    }

    public static McaCrimeConfig.GuiStyle guiStyle() {
        if (!McaCrimeConfig.clientLoaded()) {
            return McaCrimeConfig.GuiStyle.CINEMATIC;
        }
        return McaCrimeConfig.CLIENT.guiStyle.get();
    }

    public static boolean isCinematic() {
        return guiStyle() == McaCrimeConfig.GuiStyle.CINEMATIC;
    }

    public static float backgroundOpacity() {
        if (!McaCrimeConfig.clientLoaded()) {
            return 0.45F;
        }
        return clamp(McaCrimeConfig.CLIENT.guiBackgroundOpacity.get().floatValue(), 0.0F, 0.9F);
    }

    public static boolean animationsEnabled() {
        if (!McaCrimeConfig.clientLoaded()) {
            return true;
        }
        return McaCrimeConfig.CLIENT.guiAnimations.get() && !reducedMotion();
    }

    public static boolean reducedMotion() {
        return McaCrimeConfig.clientLoaded() && McaCrimeConfig.CLIENT.guiReducedMotion.get();
    }

    public static boolean soundsEnabled() {
        return !McaCrimeConfig.clientLoaded() || McaCrimeConfig.CLIENT.guiSounds.get();
    }

    public static float soundVolume() {
        if (!McaCrimeConfig.clientLoaded()) {
            return 0.55F;
        }
        return clamp(McaCrimeConfig.CLIENT.guiSoundVolume.get().floatValue(), 0.0F, 1.0F);
    }

    public static float hudScale() {
        if (!McaCrimeConfig.clientLoaded()) {
            return 1.0F;
        }
        return clamp(McaCrimeConfig.CLIENT.hudScale.get().floatValue(), 0.5F, 1.75F);
    }

    public static float hudOpacity() {
        if (!McaCrimeConfig.clientLoaded()) {
            return 0.90F;
        }
        return clamp(McaCrimeConfig.CLIENT.hudOpacity.get().floatValue(), 0.25F, 1.0F);
    }

    public static boolean notificationsEnabled() {
        return !McaCrimeConfig.clientLoaded() || McaCrimeConfig.CLIENT.notificationsEnabled.get();
    }

    public static long notificationDurationMs() {
        double secs = McaCrimeConfig.clientLoaded()
                ? McaCrimeConfig.CLIENT.notificationDurationSeconds.get()
                : 4.5D;
        return Math.round(Math.max(1.5D, Math.min(12.0D, secs)) * 1000.0D);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
