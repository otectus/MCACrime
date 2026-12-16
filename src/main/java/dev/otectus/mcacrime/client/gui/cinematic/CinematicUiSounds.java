package dev.otectus.mcacrime.client.gui.cinematic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * Restrained UI audio feedback gated strictly by client preferences.
 */
public final class CinematicUiSounds {

    private CinematicUiSounds() {
    }

    public static void playClick() {
        play(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F, 0.55F);
    }

    public static void playSelect() {
        play(SoundEvents.WOODEN_BUTTON_CLICK_ON, 1.15F, 0.38F);
    }

    public static void playPage() {
        play(SoundEvents.BOOK_PAGE_TURN, 1.0F, 0.60F);
    }

    public static void playOpen() {
        play(SoundEvents.BOOK_PAGE_TURN, 0.92F, 0.45F);
    }

    public static void playNotice() {
        play(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.05F, 0.35F);
    }

    public static void playAlert() {
        play(SoundEvents.NOTE_BLOCK_CHIME.value(), 0.75F, 0.48F);
    }

    public static void play(SoundEvent event, float pitch, float weight) {
        if (!CrimeGuiTheme.soundsEnabled() || event == null) {
            return;
        }
        float volume = CrimeGuiTheme.soundVolume() * weight;
        if (volume <= 0.01F) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
        }
    }
}
