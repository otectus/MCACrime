package dev.otectus.mcacrime.client.gui.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.action.ActionCategory;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;

/**
 * Texture registry and 16x16 pixel-art atlas helpers for the CINEMATIC MCA: Crime interface kit.
 */
public final class CrimeCinematicTextures {

    private CrimeCinematicTextures() {
    }

    public static final ResourceLocation PANEL_FRAME = tex("panel_frame.png");
    public static final ResourceLocation CREST_SCALES = tex("crest_scales.png");
    public static final ResourceLocation TITLE_BANNER = tex("title_banner.png");
    public static final ResourceLocation PANEL_PARCHMENT = tex("panel_parchment.png");
    public static final ResourceLocation PORTRAIT_FRAME = tex("portrait_frame.png");
    public static final ResourceLocation SECTION_WELL = tex("section_well.png");
    public static final ResourceLocation ROW_IDLE = tex("row_idle.png");
    public static final ResourceLocation ROW_HOVER = tex("row_hover.png");
    public static final ResourceLocation ROW_PRESSED = tex("row_pressed.png");
    public static final ResourceLocation ROW_DISABLED = tex("row_disabled.png");
    public static final ResourceLocation ROW_SELECTED_CYAN = tex("row_selected_cyan.png");
    public static final ResourceLocation BUTTON_IDLE = tex("button_idle.png");
    public static final ResourceLocation BUTTON_HOVER = tex("button_hover.png");
    public static final ResourceLocation BUTTON_PRESSED = tex("button_pressed.png");
    public static final ResourceLocation BUTTON_DISABLED = tex("button_disabled.png");
    public static final ResourceLocation BUTTON_DANGER = tex("button_danger.png");
    public static final ResourceLocation TAB_IDLE = tex("tab_idle.png");
    public static final ResourceLocation TAB_ACTIVE = tex("tab_active.png");
    public static final ResourceLocation TAB_HOVER = tex("tab_hover.png");
    public static final ResourceLocation HUD_PLATE = tex("hud_plate.png");
    public static final ResourceLocation TOAST_PLATE = tex("toast_plate.png");
    public static final ResourceLocation ORNAMENTS = tex("ornaments.png");
    public static final ResourceLocation ICONS = tex("icons.png");

    public static final int ORNAMENTS_W = 64;
    public static final int ORNAMENTS_H = 48;
    public static final int ICONS_W = 256;
    public static final int ICONS_H = 256;
    public static final int ICON_SIZE = 32;

    public enum SealStyle {
        CRIMSON(16),
        GOLD(32),
        SLATE(48);

        final int u;

        SealStyle(int u) {
            this.u = u;
        }
    }

    /** 16x16 pixel-art icons inside {@link #ICONS} (8x8 grid). */
    public enum Icon {
        PURSE(0, 0),
        SHACKLES(1, 0),
        MAGNIFIER(2, 0),
        HANDSHAKE(3, 0),
        WARNING(4, 0),
        EYE(5, 0),
        GAVEL(6, 0),
        HOURGLASS(7, 0),
        LIGHTNING(0, 1),
        SHIELD(1, 1),
        SCROLL(2, 1),
        QUILL(3, 1),
        SEAL(4, 1),
        JAIL_BARS(5, 1),
        MASK(6, 1),
        LOCKPICK(7, 1),
        BADGE(0, 2),
        BELL(1, 2),
        CHECK(2, 2),
        QUESTION(3, 2),
        PADLOCK(4, 2),
        HEART(5, 2),
        CROWN(6, 2),
        COIN(7, 2),
        SKULL(0, 3),
        COMPASS(1, 3),
        CHAIN(2, 3),
        BOOT(3, 3),
        SPEECH(4, 3),
        HAND_STOP(5, 3),
        STAR(6, 3),
        BOOK(7, 3);

        final int col;
        final int row;

        Icon(int col, int row) {
            this.col = col;
            this.row = row;
        }
    }

    public static Icon forCategory(ActionCategory category) {
        if (category == null) {
            return Icon.SCROLL;
        }
        return switch (category) {
            case COERCE -> Icon.PURSE;
            case RESTRAIN -> Icon.SHACKLES;
            case REPORT -> Icon.SCROLL;
            case INVESTIGATE -> Icon.MAGNIFIER;
            case ENFORCE -> Icon.SHIELD;
            case RESOLVE -> Icon.QUILL;
            case CONSPIRE -> Icon.MASK;
            case SPECIAL -> Icon.STAR;
        };
    }

    /** Resolves an icon for a server-registered crime interaction id & category. */
    public static Icon forAction(String actionId, @Nullable ActionCategory category) {
        Icon override = CrimeGuiExtensions.iconOverride(actionId);
        if (override != null) {
            return override;
        }
        if (actionId != null) {
            String key = actionId.toLowerCase(java.util.Locale.ROOT);
            if (key.contains("mug") || key.contains("rob") || key.contains("steal")) {
                return Icon.PURSE;
            }
            if (key.contains("cuff") || key.contains("restrain") || key.contains("tie")) {
                return Icon.SHACKLES;
            }
            if (key.contains("search") || key.contains("frisk")) {
                return Icon.MAGNIFIER;
            }
            if (key.contains("apologize") || key.contains("sorry")) {
                return Icon.HANDSHAKE;
            }
            if (key.contains("report") || key.contains("accuse")) {
                return Icon.QUILL;
            }
            if (key.contains("case") || key.contains("ledger") || key.contains("inspect")) {
                return Icon.SCROLL;
            }
            if (key.contains("interview") || key.contains("question") || key.contains("witness")) {
                return Icon.SPEECH;
            }
            if (key.contains("enlist") || key.contains("badge") || key.contains("duty")) {
                return Icon.BADGE;
            }
            if (key.contains("handover") || key.contains("escort") || key.contains("arrest")) {
                return Icon.JAIL_BARS;
            }
            if (key.contains("decree") || key.contains("royal")) {
                return Icon.CROWN;
            }
            if (key.contains("bail") || key.contains("ransom") || key.contains("fine")) {
                return Icon.COIN;
            }
            if (key.contains("escape") || key.contains("flee") || key.contains("pick")) {
                return Icon.LOCKPICK;
            }
            if (key.contains("help") || key.contains("alarm")) {
                return Icon.BELL;
            }
            if (key.contains("surrender")) {
                return Icon.HAND_STOP;
            }
            if (key.contains("mask")) {
                return Icon.MASK;
            }
        }
        return forCategory(category);
    }

    public static void drawIcon(GuiGraphics graphics, Icon icon, int x, int y, int size) {
        drawIcon(graphics, icon, x, y, size, 1.0F);
    }

    public static void drawIcon(GuiGraphics graphics, Icon icon, int x, int y, int size, float alpha) {
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(ICONS, x, y, size, size,
                    (float) (icon.col * ICON_SIZE), (float) (icon.row * ICON_SIZE),
                    ICON_SIZE, ICON_SIZE, ICONS_W, ICONS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawDividerDiamond(GuiGraphics graphics, int cx, int cy, float alpha) {
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(ORNAMENTS, cx - 6, cy - 4, 13, 9, 0F, 0F, 13, 9, ORNAMENTS_W, ORNAMENTS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawWaxSeal(GuiGraphics graphics, SealStyle style, int x, int y, int size, float alpha) {
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(ORNAMENTS, x, y, size, size, (float) style.u, 0F, 14, 14, ORNAMENTS_W, ORNAMENTS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawEvidenceCrest(GuiGraphics graphics, int colIndex, int x, int y, int size, float alpha) {
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(ORNAMENTS, x, y, size, size,
                    (float) (colIndex * 16), 32F, 16, 16, ORNAMENTS_W, ORNAMENTS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawScrollArrow(GuiGraphics graphics, boolean up, boolean hovered, int x, int y, float alpha) {
        int u = (up ? 18 : 38) + (hovered ? 10 : 0);
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            graphics.blit(ORNAMENTS, x, y, 10, 10, (float) u, 16F, 10, 10, ORNAMENTS_W, ORNAMENTS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawScrollThumb(GuiGraphics graphics, int x, int y, int h, float alpha) {
        if (h <= 0) {
            return;
        }
        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            int cap = Math.min(4, h / 2);
            int midH = h - 2 * cap;
            graphics.blit(ORNAMENTS, x, y, 6, cap, 58F, 16F, 6, cap, ORNAMENTS_W, ORNAMENTS_H);
            if (midH > 0) {
                graphics.blit(ORNAMENTS, x, y + cap, 6, midH, 58F, 20F, 6, 8, ORNAMENTS_W, ORNAMENTS_H);
            }
            graphics.blit(ORNAMENTS, x, y + cap + midH, 6, cap, 58F, (float) (32 - cap), 6, cap, ORNAMENTS_W, ORNAMENTS_H);
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    public static void drawKeycap(GuiGraphics graphics, int x, int y, int w, int h, float alpha) {
        int left = Math.min(4, w / 2);
        int right = Math.min(4, w - left);
        int top = Math.min(4, h / 2);
        int bottom = Math.min(4, h - top);
        int midW = Math.max(0, w - left - right);
        int midH = Math.max(0, h - top - bottom);

        int[] dxs = {x, x + left, x + left + midW};
        int[] dws = {left, midW, right};
        int[] us = {0, 4, 16 - right};
        int[] uws = {left, 8, right};

        int[] dys = {y, y + top, y + top + midH};
        int[] dhs = {top, midH, bottom};
        int[] vs = {16, 20, 30 - bottom};
        int[] vhs = {top, 6, bottom};

        RenderSystem.enableBlend();
        graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            for (int r = 0; r < 3; r++) {
                if (dhs[r] <= 0 || vhs[r] <= 0) {
                    continue;
                }
                for (int c = 0; c < 3; c++) {
                    if (dws[c] <= 0 || uws[c] <= 0) {
                        continue;
                    }
                    graphics.blit(ORNAMENTS, dxs[c], dys[r], dws[c], dhs[r],
                            (float) us[c], (float) vs[r], uws[c], vhs[r], ORNAMENTS_W, ORNAMENTS_H);
                }
            }
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    private static ResourceLocation tex(String file) {
        return McaCrime.id("textures/gui/cinematic/" + file);
    }
}
