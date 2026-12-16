package dev.otectus.mcacrime.client.gui.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.otectus.mcacrime.client.screen.ScreenText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Reusable CINEMATIC RPG layout chrome, scrollbars, section headers, keycap hints, and badges.
 */
public final class CrimeCinematicChrome {

    public record ScrollbarGeometry(int trackX, int trackY, int trackW, int trackH,
                                    int upX, int upY, int downX, int downY, int btnSize,
                                    int thumbY, int thumbH,
                                    int maxScroll) {
        public boolean hasScroll() {
            return maxScroll > 0;
        }

        public boolean hitsUp(double mx, double my) {
            return hasScroll() && mx >= upX && mx < upX + btnSize && my >= upY && my < upY + btnSize;
        }

        public boolean hitsDown(double mx, double my) {
            return hasScroll() && mx >= downX && mx < downX + btnSize && my >= downY && my < downY + btnSize;
        }

        public boolean hitsThumb(double mx, double my) {
            return hasScroll() && mx >= trackX - 2 && mx < trackX + trackW + 2
                    && my >= thumbY && my < thumbY + thumbH;
        }

        public boolean hitsTrack(double mx, double my) {
            return hasScroll() && mx >= trackX - 2 && mx < trackX + trackW + 2
                    && my >= trackY && my < trackY + trackH;
        }
    }

    public record KeyHint(String keycap, Component label) {
    }

    private CrimeCinematicChrome() {
    }

    /** Subtle world-preserving dim veil behind open screens. */
    public static void drawBackdropDim(GuiGraphics graphics, int width, int height, float openProgress) {
        float opacity = CrimeGuiTheme.backgroundOpacity() * Mth.clamp(openProgress, 0.0F, 1.0F);
        if (opacity <= 0.01F) {
            return;
        }
        int topAlpha = Math.round(opacity * 200.0F);
        int botAlpha = Math.round(Math.min(0.95F, opacity + 0.12F) * 235.0F);
        graphics.fillGradient(0, 0, width, height,
                CrimeCinematicPalette.replaceAlpha(0x0B0908, topAlpha),
                CrimeCinematicPalette.replaceAlpha(0x080706, botAlpha));
    }

    public static void drawPanelFrame(GuiGraphics graphics, int x, int y, int w, int h, float alpha) {
        CrimeNineSlice.draw(graphics, CrimeCinematicTextures.PANEL_FRAME, 64, 64, 10, x, y, w, h, alpha);
    }

    public static void drawParchmentCard(GuiGraphics graphics, int x, int y, int w, int h, float alpha) {
        CrimeNineSlice.draw(graphics, CrimeCinematicTextures.PANEL_PARCHMENT, 64, 64, 10, x, y, w, h, alpha);
    }

    public static void drawSectionWell(GuiGraphics graphics, int x, int y, int w, int h, float alpha) {
        CrimeNineSlice.draw(graphics, CrimeCinematicTextures.SECTION_WELL, 48, 48, 6, x, y, w, h, alpha);
    }

    public static void drawPortraitFrame(GuiGraphics graphics, int x, int y, int size, float alpha) {
        CrimeNineSlice.draw(graphics, CrimeCinematicTextures.PORTRAIT_FRAME, 48, 48, 6, x, y, size, size, alpha);
    }

    /**
     * Draws the centered golden Scales of Justice crest + chamfered title banner centered on
     * {@code panelLeft + panelWidth / 2}, rising slightly above {@code panelTop}.
     */
    public static void drawHeaderBanner(GuiGraphics graphics, Font font, int centerX, int panelTop,
                                        int maxBannerWidth, Component title, float alpha) {
        int bannerW = Math.min(maxBannerWidth, Math.max(152, Math.min(260, font.width(title) + 74)));
        int bannerH = 26;
        int bannerX = centerX - bannerW / 2;
        int bannerY = panelTop - 12;

        // Golden scales crest just above banner
        int crestW = 64;
        int crestH = 24;
        int crestX = centerX - crestW / 2;
        int crestY = bannerY - 17;
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(CrimeCinematicTextures.CREST_SCALES, crestX, crestY, crestW, crestH,
                    0F, 0F, 64, 24, 64, 24);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }

        // 3-slice horizontal stretch for banner so teal side ribbons and crimson jewel stay crisp
        int sideSlice = 28;
        int midW = Math.max(8, bannerW - 2 * sideSlice);
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(CrimeCinematicTextures.TITLE_BANNER, bannerX, bannerY, sideSlice, bannerH,
                    0F, 0F, sideSlice, 28, 160, 28);
            graphics.blit(CrimeCinematicTextures.TITLE_BANNER, bannerX + sideSlice, bannerY, midW, bannerH,
                    (float) sideSlice, 0F, 160 - 2 * sideSlice, 28, 160, 28);
            graphics.blit(CrimeCinematicTextures.TITLE_BANNER, bannerX + sideSlice + midW, bannerY, sideSlice, bannerH,
                    (float) (160 - sideSlice), 0F, sideSlice, 28, 160, 28);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }

        int titleCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_PRIMARY, alpha);
        ScreenText.drawFittedCentered(graphics, font, title, centerX, bannerY + 7, bannerW - 44, titleCol, true);
    }

    /**
     * Draws a section title with pixel icon, warm gold text, and flanking horizontal gold rules with
     * centered diamond ornament matching the reference category headings.
     */
    public static void drawSectionHeader(GuiGraphics graphics, Font font,
                                         @Nullable CrimeCinematicTextures.Icon icon,
                                         Component title,
                                         int x, int y, int width, float alpha) {
        int textX = x + 6;
        if (icon != null) {
            CrimeCinematicTextures.drawIcon(graphics, icon, textX, y - 2, 12, alpha);
            textX += 16;
        }
        int titleCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_SPEAKER, alpha);
        int maxTitleW = Math.min(width - (textX - x) - 24, font.width(title) + 2);
        ScreenText.drawFitted(graphics, font, title, textX, y, Math.max(20, maxTitleW), titleCol, true);

        int ruleStart = textX + Math.max(20, maxTitleW) + 8;
        int ruleEnd = x + width - 6;
        if (ruleEnd - ruleStart >= 22) {
            int ruleY = y + 4;
            int lineCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_DIVIDER, alpha);
            int centerX = (ruleStart + ruleEnd) / 2;
            graphics.fill(ruleStart, ruleY, centerX - 8, ruleY + 1, lineCol);
            graphics.fill(centerX + 8, ruleY, ruleEnd, ruleY + 1, lineCol);
            CrimeCinematicTextures.drawDividerDiamond(graphics, centerX, ruleY, alpha);
        }
    }

    /** Computes scrollbar geometry so screens can both draw and drag-handle consistently. */
    public static ScrollbarGeometry computeScrollbar(int x, int y, int height,
                                                     int scrollOffset, int maxScroll,
                                                     int totalContent, int viewportExtent) {
        int btnSize = 10;
        int trackW = 6;
        int trackX = x + 2;
        int upY = y;
        int downY = y + height - btnSize;
        int trackY = upY + btnSize + 2;
        int trackH = Math.max(16, downY - trackY - 2);

        int thumbH = trackH;
        int thumbY = trackY;
        if (maxScroll > 0 && totalContent > 0) {
            float ratio = Mth.clamp((float) viewportExtent / (float) totalContent, 0.14F, 1.0F);
            thumbH = Math.max(14, Math.round(trackH * ratio));
            int travel = Math.max(0, trackH - thumbH);
            thumbY = trackY + Math.round((scrollOffset / (float) maxScroll) * travel);
        }
        return new ScrollbarGeometry(trackX, trackY, trackW, trackH,
                x, upY, x, downY, btnSize, thumbY, thumbH, maxScroll);
    }

    public static void drawScrollbar(GuiGraphics graphics, ScrollbarGeometry sb,
                                     int mouseX, int mouseY, boolean dragging, float alpha) {
        if (!sb.hasScroll()) {
            return;
        }
        boolean upHover = sb.hitsUp(mouseX, mouseY);
        boolean downHover = sb.hitsDown(mouseX, mouseY);
        CrimeCinematicTextures.drawScrollArrow(graphics, true, upHover, sb.upX(), sb.upY(), alpha);
        CrimeCinematicTextures.drawScrollArrow(graphics, false, downHover, sb.downX(), sb.downY(), alpha);

        int bg = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.SCROLL_TRACK_BG, alpha);
        int edge = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.SCROLL_TRACK_EDGE, alpha);
        graphics.fill(sb.trackX() - 1, sb.trackY() - 1, sb.trackX() + sb.trackW() + 1,
                sb.trackY() + sb.trackH() + 1, edge);
        graphics.fill(sb.trackX(), sb.trackY(), sb.trackX() + sb.trackW(),
                sb.trackY() + sb.trackH(), bg);

        float thumbAlpha = (dragging || sb.hitsThumb(mouseX, mouseY)) ? alpha : alpha * 0.92F;
        CrimeCinematicTextures.drawScrollThumb(graphics, sb.trackX(), sb.thumbY(), sb.thumbH(), thumbAlpha);
    }

    public static int scrollFromDrag(ScrollbarGeometry sb, double mouseY) {
        if (!sb.hasScroll()) {
            return 0;
        }
        int travel = Math.max(1, sb.trackH() - sb.thumbH());
        float frac = Mth.clamp((float) (mouseY - sb.trackY() - sb.thumbH() / 2.0D) / (float) travel, 0.0F, 1.0F);
        return Mth.clamp(Math.round(frac * sb.maxScroll()), 0, sb.maxScroll());
    }

    /** Renders a bottom bar of keycap hints like {@code [Enter] Select | [W][S] Navigate | [Esc] Close}. */
    public static void drawKeycapFooter(GuiGraphics graphics, Font font, int centerX, int y,
                                        int maxWidth, List<KeyHint> hints, float alpha) {
        if (hints.isEmpty() || maxWidth < 60) {
            return;
        }
        int totalW = 0;
        int sepW = font.width(" | ");
        int[] capWidths = new int[hints.size()];
        int[] labelWidths = new int[hints.size()];
        for (int i = 0; i < hints.size(); i++) {
            KeyHint h = hints.get(i);
            capWidths[i] = Math.max(14, font.width(h.keycap()) + 8);
            labelWidths[i] = font.width(h.label());
            if (i > 0) {
                totalW += sepW;
            }
            totalW += capWidths[i] + 4 + labelWidths[i];
        }

        // Trim rightmost hints if screen is narrow so hints never collide or overflow.
        int count = hints.size();
        while (count > 1 && totalW > maxWidth) {
            count--;
            totalW -= sepW + capWidths[count] + 4 + labelWidths[count];
        }

        int cursorX = centerX - Math.min(totalW, maxWidth) / 2;
        int capCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_BRIGHT, alpha);
        int textCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_SECONDARY, alpha);
        int sepCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_MUTED, alpha);

        for (int i = 0; i < count; i++) {
            if (i > 0) {
                graphics.drawString(font, "|", cursorX + 3, y + 3, sepCol, false);
                cursorX += sepW;
            }
            KeyHint hint = hints.get(i);
            CrimeCinematicTextures.drawKeycap(graphics, cursorX, y, capWidths[i], 14, alpha);
            graphics.drawString(font, hint.keycap(), cursorX + (capWidths[i] - font.width(hint.keycap())) / 2,
                    y + 3, capCol, false);
            cursorX += capWidths[i] + 4;
            int remaining = (centerX + maxWidth / 2) - cursorX;
            if (remaining > 8) {
                ScreenText.drawFitted(graphics, font, hint.label(), cursorX, y + 3, remaining, textCol, false);
                cursorX += Math.min(labelWidths[i], remaining);
            }
        }
    }

    /** Renders warm parchment body text without drop shadow in readable sepia ink. */
    public static int drawParchmentLines(GuiGraphics graphics, Font font, Component text,
                                         int x, int y, int maxWidth, int maxHeight,
                                         int lineStep, int color, float alpha) {
        int ink = CrimeCinematicPalette.withAlpha(color, alpha);
        List<FormattedCharSequence> lines = font.split(text, Math.max(24, maxWidth));
        int maxLines = ScreenText.maxLinesThatFit(maxHeight, font.lineHeight, lineStep);
        int count = Math.min(lines.size(), maxLines);
        for (int i = 0; i < count; i++) {
            graphics.drawString(font, lines.get(i), x, y + i * lineStep, ink, false);
        }
        return count;
    }
}
