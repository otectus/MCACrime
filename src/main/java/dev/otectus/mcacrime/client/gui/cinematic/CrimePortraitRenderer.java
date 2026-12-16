package dev.otectus.mcacrime.client.gui.cinematic;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;

/**
 * Renders a live character portrait clipped safely inside a CINEMATIC {@code portrait_frame}, or a
 * clean silhouette crest fallback when no live target entity is loaded.
 */
public final class CrimePortraitRenderer {

    private CrimePortraitRenderer() {
    }

    public static void render(GuiGraphics graphics, int frameX, int frameY, int frameSize,
                              @Nullable LivingEntity target, int mouseX, int mouseY, float alpha) {
        CrimeCinematicChrome.drawPortraitFrame(graphics, frameX, frameY, frameSize, alpha);
        int innerX = frameX + 4;
        int innerY = frameY + 4;
        int innerSize = Math.max(8, frameSize - 8);

        if (target == null || !target.isAlive() || Minecraft.getInstance().level == null) {
            int iconSize = Math.min(20, innerSize - 4);
            CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.SHIELD,
                    innerX + (innerSize - iconSize) / 2,
                    innerY + (innerSize - iconSize) / 2,
                    iconSize, alpha * 0.85F);
            return;
        }

        float clampedHeight = Mth.clamp(target.getBbHeight(), 0.75F, 2.6F);
        float heightNorm = 1.95F / clampedHeight;
        int scale = Math.max(12, Math.round(innerSize * 0.95F * heightNorm));
        int anchorY = innerY + Math.round(scale * clampedHeight) + Math.max(3, Math.round(innerSize * 0.09F));
        float entityScale = Math.max(0.01F, target.getScale());
        float centerY = innerY + innerSize * 0.5F;
        float yOffset = ((anchorY - centerY) / (float) scale - target.getBbHeight() * 0.5F) / entityScale;

        float centerX = innerX + innerSize * 0.5F;
        float lookX = Mth.clamp((centerX - mouseX) / 140.0F, -0.45F, 0.45F) - 0.30F;
        float lookY = Mth.clamp((centerY - mouseY) / 160.0F, -0.25F, 0.25F);

        Minecraft mc = Minecraft.getInstance();
        net.minecraft.world.entity.Entity prevPick = mc.getEntityRenderDispatcher().crosshairPickEntity;
        mc.getEntityRenderDispatcher().crosshairPickEntity = null;
        try {
            InventoryScreen.renderEntityInInventoryFollowsAngle(
                    graphics, innerX, innerY, innerX + innerSize, innerY + innerSize,
                    scale, yOffset, lookX, lookY, target);
        } catch (RuntimeException ignored) {
            CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.SHIELD,
                    innerX + (innerSize - 16) / 2,
                    innerY + (innerSize - 16) / 2,
                    16, alpha * 0.85F);
        } finally {
            mc.getEntityRenderDispatcher().crosshairPickEntity = prevPick;
        }
    }
}
