package dev.otectus.mcacrime.client.gui.cinematic;

/**
 * Centralized color tokens and WCAG contrast helpers for the CINEMATIC medieval-fantasy RPG UI.
 *
 * <p>Kept pure (no OpenGL or Minecraft client imports) so unit tests verify contrast ratios directly.
 */
public final class CrimeCinematicPalette {

    private CrimeCinematicPalette() {
    }

    // --- Charcoal & warm brown dark surfaces ---
    public static final int CHARCOAL_OBSIDIAN = 0xFF181A1C;
    public static final int CHARCOAL_PANEL = 0xF6242629;
    public static final int CHARCOAL_INNER = 0xF4242629;
    public static final int CHARCOAL_WELL = 0xF21D2023;
    public static final int CHARCOAL_HUD = 0xE01D2023;

    // --- Bronze & gold metallic trim ---
    public static final int BRONZE_DARK = 0xFF34373B;
    public static final int BRONZE_MID = 0xFF55595C;
    public static final int GOLD_MID = 0xFF9A896B;
    public static final int GOLD_LIGHT = 0xFFD0BFA0;
    public static final int GOLD_BRIGHT = 0xFFE3DFD4;
    public static final int GOLD_HIGHLIGHT = 0xFFF7F4E9;
    public static final int GOLD_SPEAKER = 0xFFE3DFD4;
    public static final int GOLD_DIVIDER = 0xAA55595C;

    // --- Parchment surface & sepia ink (tested >= 4.5:1 against PARCHMENT_BASE & Stoneborn shader safe) ---
    public static final int PARCHMENT_BASE = 0xFFD6CDBA;
    public static final int PARCHMENT_LIGHT = 0xFFE1D8C6;
    public static final int PARCHMENT_EDGE = 0xFFABA08D;
    public static final int PARCHMENT_INK = 0xFF302D29;
    public static final int PARCHMENT_INK_MUTED = 0xFF68513A;
    public static final int PARCHMENT_DIVIDER = 0x665A3E1A;

    // --- Dark-surface text (tested >= 4.5:1 against CHARCOAL_PANEL) ---
    public static final int TEXT_PRIMARY = 0xFFE3DFD4;
    public static final int TEXT_FOCUSED = 0xFFF7F4E9;
    public static final int TEXT_SECONDARY = 0xFFBDBAB1;
    public static final int TEXT_MUTED = 0xFFBDBAB1;
    public static final int TEXT_DISABLED = 0xFF929497;

    // --- Warm gold focus & hover accents (Stoneborn style) ---
    public static final int CYAN_BORDER = 0xFFC7B58E;
    public static final int CYAN_TEXT = 0xFFD0BFA0;
    public static final int CYAN_FILL = 0xEC41454A;

    // --- Restrained legal semantic colors (dark surface vs parchment surface) ---
    public static final int DARK_GREEN = 0xFFB2C3A9;
    public static final int DARK_AMBER = 0xFFD0B58A;
    public static final int DARK_RED = 0xFFDFA9A2;
    public static final int DARK_BLUE = 0xFFACBBC7;

    public static final int PARCHMENT_GREEN = 0xFF355D35;
    public static final int PARCHMENT_AMBER = 0xFF3F2C08;
    public static final int PARCHMENT_RED = 0xFF802D34;
    public static final int PARCHMENT_BLUE = 0xFF3F2D1C;

    // --- Bars, tracks & seals ---
    public static final int SCROLL_TRACK_BG = 0xCC181A1C;
    public static final int SCROLL_TRACK_EDGE = 0xFF34373B;
    public static final int PROGRESS_TRACK_BG = 0xD0181A1C;
    public static final int PROGRESS_FILL_GOLD = 0xFF9A896B;
    public static final int PROGRESS_FILL_CYAN = 0xFFACBBC7;
    public static final int PROGRESS_FILL_CRIMSON = 0xFFD69D96;

    /** Scales an ARGB color's alpha by {@code alpha} in {@code [0, 1]}. */
    public static int withAlpha(int argb, float alpha) {
        int baseAlpha = (argb >>> 24) & 0xFF;
        float clamped = Math.max(0.0F, Math.min(1.0F, alpha));
        int scaled = Math.round(clamped * baseAlpha);
        return (scaled << 24) | (argb & 0x00FFFFFF);
    }

    /** Replaces the alpha byte of {@code rgbOrArgb} cleanly. */
    public static int replaceAlpha(int rgbOrArgb, int alpha255) {
        int a = Math.max(0, Math.min(255, alpha255));
        return (a << 24) | (rgbOrArgb & 0x00FFFFFF);
    }

    /** WCAG 2.1 relative luminance for opaque or semi-opaque RGB color. */
    public static double relativeLuminance(int argb) {
        double r = linearize(((argb >>> 16) & 0xFF) / 255.0D);
        double g = linearize(((argb >>> 8) & 0xFF) / 255.0D);
        double b = linearize((argb & 0xFF) / 255.0D);
        return 0.2126D * r + 0.7152D * g + 0.0722D * b;
    }

    /** WCAG 2.1 contrast ratio between foreground and opaque background colors. */
    public static double contrastRatio(int fgArgb, int bgArgb) {
        double l1 = relativeLuminance(fgArgb);
        double l2 = relativeLuminance(bgArgb);
        double hi = Math.max(l1, l2);
        double lo = Math.min(l1, l2);
        return (hi + 0.05D) / (lo + 0.05D);
    }

    private static double linearize(double srgb) {
        return srgb <= 0.03928D ? srgb / 12.92D : Math.pow((srgb + 0.055D) / 1.055D, 2.4D);
    }
}
