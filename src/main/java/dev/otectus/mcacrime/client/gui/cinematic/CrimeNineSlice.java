package dev.otectus.mcacrime.client.gui.cinematic;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Nine-slice renderer backed by explicit 9-argument {@link GuiGraphics#blit} calls.
 *
 * <p>Geometry calculation is factored into {@link #computePatches} so unit tests can verify corner
 * clamping, edge sizing, and stretch centers without needing a live OpenGL context.
 */
public final class CrimeNineSlice {

    private CrimeNineSlice() {
    }

    public record Patch(int dx, int dy, int dw, int dh, int u, int v, int uw, int vh) {
    }

    public static List<Patch> computePatches(int x, int y, int w, int h,
                                             int texW, int texH,
                                             int borderL, int borderT, int borderR, int borderB) {
        if (w <= 0 || h <= 0 || texW <= 0 || texH <= 0) {
            return List.of();
        }
        int left = Math.min(Math.max(0, borderL), w / 2);
        int right = Math.min(Math.max(0, borderR), w - left);
        int top = Math.min(Math.max(0, borderT), h / 2);
        int bottom = Math.min(Math.max(0, borderB), h - top);

        int srcLeft = Math.min(Math.max(0, borderL), texW / 2);
        int srcRight = Math.min(Math.max(0, borderR), texW - srcLeft);
        int srcTop = Math.min(Math.max(0, borderT), texH / 2);
        int srcBottom = Math.min(Math.max(0, borderB), texH - srcTop);

        int midW = w - left - right;
        int midH = h - top - bottom;
        int srcMidW = Math.max(1, texW - srcLeft - srcRight);
        int srcMidH = Math.max(1, texH - srcTop - srcBottom);

        int[] dxs = {x, x + left, x + left + midW};
        int[] dws = {left, midW, right};
        int[] us = {0, srcLeft, texW - srcRight};
        int[] uws = {Math.min(left, srcLeft), srcMidW, Math.min(right, srcRight)};

        int[] dys = {y, y + top, y + top + midH};
        int[] dhs = {top, midH, bottom};
        int[] vs = {0, srcTop, texH - srcBottom};
        int[] vhs = {Math.min(top, srcTop), srcMidH, Math.min(bottom, srcBottom)};

        List<Patch> patches = new ArrayList<>(9);
        for (int row = 0; row < 3; row++) {
            if (dhs[row] <= 0 || vhs[row] <= 0) {
                continue;
            }
            for (int col = 0; col < 3; col++) {
                if (dws[col] <= 0 || uws[col] <= 0) {
                    continue;
                }
                patches.add(new Patch(dxs[col], dys[row], dws[col], dhs[row],
                        us[col], vs[row], uws[col], vhs[row]));
            }
        }
        return patches;
    }

    public static void draw(GuiGraphics graphics, ResourceLocation tex,
                            int texW, int texH, int border,
                            int x, int y, int w, int h) {
        draw(graphics, tex, texW, texH, border, border, border, border, x, y, w, h, 1.0F, 1.0F, 1.0F, 1.0F);
    }

    public static void draw(GuiGraphics graphics, ResourceLocation tex,
                            int texW, int texH, int border,
                            int x, int y, int w, int h, float alpha) {
        draw(graphics, tex, texW, texH, border, border, border, border, x, y, w, h, 1.0F, 1.0F, 1.0F, alpha);
    }

    public static void draw(GuiGraphics graphics, ResourceLocation tex,
                            int texW, int texH,
                            int borderL, int borderT, int borderR, int borderB,
                            int x, int y, int w, int h,
                            float r, float g, float b, float alpha) {
        List<Patch> patches = computePatches(x, y, w, h, texW, texH, borderL, borderT, borderR, borderB);
        if (patches.isEmpty()) {
            return;
        }
        RenderSystem.enableBlend();
        graphics.setColor(r, g, b, alpha);
        try {
            for (Patch p : patches) {
                graphics.blit(tex, p.dx(), p.dy(), p.dw(), p.dh(),
                        (float) p.u(), (float) p.v(), p.uw(), p.vh(), texW, texH);
            }
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }
}
