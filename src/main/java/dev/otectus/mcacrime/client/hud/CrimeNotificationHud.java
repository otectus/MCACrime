package dev.otectus.mcacrime.client.hud;

import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.screen.CrimeSprites;
import dev.otectus.mcacrime.client.screen.ScreenText;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Renders consolidated legal-status and enforcement notifications in CINEMATIC (or VANILLA) style.
 */
public final class CrimeNotificationHud {

    private static final int TOAST_W = 166;
    private static final int TOAST_GAP = 4;

    private CrimeNotificationHud() {
    }

    public static void render(GuiGraphics graphics, int width, int height, int startTopY) {
        if (!CrimeGuiTheme.notificationsEnabled()) {
            return;
        }
        long nowMs = Util.getMillis();
        List<CrimeNotificationFeed.Toast> toasts = CrimeNotificationFeed.active(nowMs);
        if (toasts.isEmpty()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        float hudScale = CrimeGuiTheme.hudScale();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        boolean animate = CrimeGuiTheme.animationsEnabled();
        boolean reduced = CrimeGuiTheme.reducedMotion();

        int yCursor = startTopY;
        for (CrimeNotificationFeed.Toast toast : toasts) {
            boolean hasDetail = !toast.detail().getString().isBlank();
            int boxH = hasDetail ? 31 : 21;
            float fadeIn = animate ? CrimeCinematicMotion.easeOutCubic(Math.min(1.0F, toast.ageMs(nowMs) / 180.0F)) : 1.0F;
            float rem = toast.remainingFraction(nowMs);
            float fadeOut = (animate && rem < 0.12F) ? Math.max(0.0F, rem / 0.12F) : 1.0F;
            float alpha = hudOpacity * Math.min(fadeIn, fadeOut);
            if (alpha <= 0.03F) {
                continue;
            }

            int slidePx = (animate && !reduced) ? Math.round((1.0F - fadeIn) * 14.0F) : 0;
            int scaledW = Math.round(TOAST_W * hudScale);
            int scaledH = Math.round(boxH * hudScale);
            if (yCursor + scaledH > height - 10) {
                break;
            }

            int x = width - scaledW - 6 + slidePx;
            graphics.pose().pushPose();
            graphics.pose().translate(x, yCursor, 0);
            graphics.pose().scale(hudScale, hudScale, 1.0F);

            if (cinematic) {
                CrimeNineSlice.draw(graphics, CrimeCinematicTextures.TOAST_PLATE, 96, 32, 6,
                        0, 0, TOAST_W, boxH, alpha);
            } else {
                CrimeSprites.hudPlate(graphics, 0, 0, TOAST_W, boxH);
            }

            int accent = accentColor(toast.severity());
            graphics.fill(1, 2, 3, boxH - 2, CrimeCinematicPalette.withAlpha(accent, alpha));

            if (cinematic) {
                CrimeCinematicTextures.drawIcon(graphics, iconFor(toast.severity()),
                        7, hasDetail ? 8 : 4, 12, alpha);
            }

            int textLeft = cinematic ? 23 : 7;
            Component heading = toast.repeatCount() > 1
                    ? Component.empty().append(toast.title()).append(" (x" + toast.repeatCount() + ")")
                    : toast.title();
            int titleCol = CrimeCinematicPalette.withAlpha(accent, alpha);
            ScreenText.drawFitted(graphics, mc.font, heading, textLeft, hasDetail ? 5 : 6,
                    TOAST_W - textLeft - 6, titleCol, true);
            if (hasDetail) {
                int detailCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_SECONDARY, alpha);
                ScreenText.drawFitted(graphics, mc.font, toast.detail(), textLeft, 16,
                        TOAST_W - textLeft - 6, detailCol, false);
            }

            int barW = Math.max(0, Math.round((TOAST_W - 6) * rem));
            if (barW > 0) {
                graphics.fill(3, boxH - 2, 3 + barW, boxH - 1,
                        CrimeCinematicPalette.withAlpha(accent, alpha * 0.75F));
            }
            graphics.pose().popPose();

            yCursor += scaledH + TOAST_GAP;
        }
    }

    private static int accentColor(CrimeNotificationFeed.Severity severity) {
        return switch (severity) {
            case DANGER -> CrimeCinematicPalette.DARK_RED;
            case WARNING -> CrimeCinematicPalette.DARK_AMBER;
            case SUCCESS -> CrimeCinematicPalette.DARK_GREEN;
            case INFO -> CrimeCinematicPalette.GOLD_SPEAKER;
        };
    }

    private static CrimeCinematicTextures.Icon iconFor(CrimeNotificationFeed.Severity severity) {
        return switch (severity) {
            case DANGER -> CrimeCinematicTextures.Icon.SKULL;
            case WARNING -> CrimeCinematicTextures.Icon.BELL;
            case SUCCESS -> CrimeCinematicTextures.Icon.CHECK;
            case INFO -> CrimeCinematicTextures.Icon.SCROLL;
        };
    }
}
