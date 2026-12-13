package dev.otectus.mcacrime.client.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * Shared text fitting, wrapping, and layout helpers so screen labels stay inside their panels across
 * locales and custom resource-pack fonts.
 */
public final class ScreenText {

    private static final String ELLIPSIS = "...";

    private ScreenText() {
    }

    /** Returns how many lines fit inside {@code areaHeight} at {@code lineHeight} and {@code lineStep}. */
    public static int maxLinesThatFit(int areaHeight, int lineHeight, int lineStep) {
        if (areaHeight < lineHeight || lineHeight <= 0 || lineStep <= 0) {
            return 0;
        }
        return 1 + (areaHeight - lineHeight) / lineStep;
    }

    /** Returns the pixel height occupied by {@code lineCount} stacked lines. */
    public static int wrappedBlockHeight(int lineCount, int lineHeight, int lineStep) {
        if (lineCount <= 0 || lineHeight <= 0) {
            return 0;
        }
        return (lineCount - 1) * Math.max(0, lineStep) + lineHeight;
    }

    /** Computes the top Y that vertically centres up to the fittable lines within {@code areaTop..areaTop+areaHeight}. */
    public static int centeredBlockTop(int areaTop, int areaHeight, int lineCount, int lineHeight, int lineStep) {
        int visible = Math.min(lineCount, maxLinesThatFit(areaHeight, lineHeight, lineStep));
        int textH = wrappedBlockHeight(visible, lineHeight, lineStep);
        return areaTop + Math.max(0, (areaHeight - textH) / 2);
    }

    /** Truncates {@code text} with an ASCII ellipsis when it exceeds {@code maxWidth}. */
    public static FormattedCharSequence fit(Font font, Component text, int maxWidth) {
        if (maxWidth <= 0) {
            return FormattedCharSequence.EMPTY;
        }
        if (font.width(text) <= maxWidth) {
            return text.getVisualOrderText();
        }
        int ellipsisW = font.width(ELLIPSIS);
        if (maxWidth <= ellipsisW) {
            return Language.getInstance().getVisualOrder(font.substrByWidth(text, maxWidth));
        }
        return Language.getInstance().getVisualOrder(
                FormattedText.composite(font.substrByWidth(text, maxWidth - ellipsisW), FormattedText.of(ELLIPSIS)));
    }

    /** Draws {@code text} fitted within {@code maxWidth} without drop shadow; returns true if truncated. */
    public static boolean drawFitted(GuiGraphics graphics, Font font, Component text,
                                     int x, int y, int maxWidth, int colour) {
        return drawFitted(graphics, font, text, x, y, maxWidth, colour, false);
    }

    /** Draws {@code text} fitted within {@code maxWidth}; returns true if truncated. */
    public static boolean drawFitted(GuiGraphics graphics, Font font, Component text,
                                     int x, int y, int maxWidth, int colour, boolean dropShadow) {
        if (maxWidth <= 0) {
            return false;
        }
        boolean truncated = font.width(text) > maxWidth;
        FormattedCharSequence line = truncated ? fit(font, text, maxWidth) : text.getVisualOrderText();
        graphics.drawString(font, line, x, y, colour, dropShadow);
        return truncated;
    }

    /** Draws {@code text} horizontally centred around {@code centerX} and fitted to {@code maxWidth}. */
    public static boolean drawFittedCentered(GuiGraphics graphics, Font font, Component text,
                                             int centerX, int y, int maxWidth, int colour, boolean dropShadow) {
        if (maxWidth <= 0) {
            return false;
        }
        boolean truncated = font.width(text) > maxWidth;
        FormattedCharSequence line = truncated ? fit(font, text, maxWidth) : text.getVisualOrderText();
        graphics.drawString(font, line, centerX - font.width(line) / 2, y, colour, dropShadow);
        return truncated;
    }

    /** Draws {@code text} wrapped to {@code maxWidth} within {@code maxHeight}; returns drawn line count. */
    public static int drawWrapped(GuiGraphics graphics, Font font, Component text,
                                  int x, int y, int maxWidth, int maxHeight, int lineStep,
                                  int colour, boolean dropShadow) {
        if (maxWidth <= 0 || maxHeight < font.lineHeight) {
            return 0;
        }
        List<FormattedCharSequence> lines = font.split(text, maxWidth);
        int count = Math.min(lines.size(), maxLinesThatFit(maxHeight, font.lineHeight, lineStep));
        for (int i = 0; i < count; i++) {
            graphics.drawString(font, lines.get(i), x, y + i * lineStep, colour, dropShadow);
        }
        return count;
    }

    /** Draws {@code text} wrapped and centred both horizontally and vertically inside a bounded region. */
    public static int drawWrappedCentered(GuiGraphics graphics, Font font, Component text,
                                          int centerX, int areaTop, int areaHeight, int maxWidth, int lineStep,
                                          int colour, boolean dropShadow) {
        if (maxWidth <= 0 || areaHeight < font.lineHeight) {
            return 0;
        }
        List<FormattedCharSequence> lines = font.split(text, maxWidth);
        int count = Math.min(lines.size(), maxLinesThatFit(areaHeight, font.lineHeight, lineStep));
        int startY = centeredBlockTop(areaTop, areaHeight, count, font.lineHeight, lineStep);
        for (int i = 0; i < count; i++) {
            FormattedCharSequence line = lines.get(i);
            graphics.drawString(font, line, centerX - font.width(line) / 2, startY + i * lineStep,
                    colour, dropShadow);
        }
        return count;
    }
}
