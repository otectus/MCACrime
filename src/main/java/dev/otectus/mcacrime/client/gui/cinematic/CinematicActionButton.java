package dev.otectus.mcacrime.client.gui.cinematic;

import dev.otectus.mcacrime.client.screen.ScreenText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/**
 * Themed button supporting CINEMATIC medieval plates (with idle/hover/pressed/disabled/danger states
 * and optional pixel iconography) plus clean VANILLA rendering fallback.
 */
public class CinematicActionButton extends AbstractButton {

    public enum Variant {
        STANDARD,
        DANGER,
        TAB
    }

    private final Consumer<CinematicActionButton> onPress;
    private final Variant variant;
    @Nullable
    private CrimeCinematicTextures.Icon icon;
    private boolean tabSelected;
    private boolean pressedVisual;

    public CinematicActionButton(int x, int y, int width, int height,
                                 Component message,
                                 Consumer<CinematicActionButton> onPress) {
        this(x, y, width, height, message, Variant.STANDARD, null, onPress);
    }

    public CinematicActionButton(int x, int y, int width, int height,
                                 Component message,
                                 Variant variant,
                                 @Nullable CrimeCinematicTextures.Icon icon,
                                 Consumer<CinematicActionButton> onPress) {
        super(x, y, width, height, message);
        this.variant = variant;
        this.icon = icon;
        this.onPress = onPress;
    }

    public void setIcon(@Nullable CrimeCinematicTextures.Icon icon) {
        this.icon = icon;
    }

    public void setTabSelected(boolean tabSelected) {
        this.tabSelected = tabSelected;
    }

    public CinematicActionButton withTooltip(net.minecraft.client.gui.components.Tooltip tooltip) {
        setTooltip(tooltip);
        return this;
    }

    @Override
    public void onPress() {
        onPress.accept(this);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.pressedVisual = true;
        super.onClick(mouseX, mouseY);
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        this.pressedVisual = false;
        super.onRelease(mouseX, mouseY);
    }

    @Override
    public void playDownSound(SoundManager handler) {
        if (!CrimeGuiTheme.isCinematic()) {
            super.playDownSound(handler);
            return;
        }
        CinematicUiSounds.playClick();
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!CrimeGuiTheme.isCinematic()) {
            if (variant == Variant.TAB && tabSelected) {
                graphics.fill(getX() - 1, getY() - 1, getX() + width + 1, getY() + height + 1, 0xFFE0B230);
            }
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        boolean hoveredOrFocused = this.isHoveredOrFocused();
        ResourceLocation tex = chooseTexture(hoveredOrFocused);
        int texW = variant == Variant.TAB ? 48 : 96;
        int texH = 24;
        CrimeNineSlice.draw(graphics, tex, texW, texH, 6, getX(), getY(), width, height, this.alpha);

        if (variant == Variant.TAB && tabSelected) {
            int mid = getX() + width / 2;
            graphics.fill(mid - 3, getY() + height - 3, mid + 3, getY() + height - 1,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.CYAN_BORDER, this.alpha));
        }
        if (this.active && hoveredOrFocused) {
            int mid = getY() + height / 2;
            graphics.fill(getX() + 2, mid - 4, getX() + 4, mid + 4,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.CYAN_BORDER, this.alpha));
        }

        int pad = 6;
        int textLeft = getX() + pad;
        int textRight = getX() + width - pad;
        if (icon != null && width >= 40) {
            int iconSize = height >= 20 ? 12 : 10;
            int iconY = getY() + (height - iconSize) / 2;
            CrimeCinematicTextures.drawIcon(graphics, icon, textLeft, iconY, iconSize,
                    this.active ? this.alpha : this.alpha * 0.55F);
            textLeft += iconSize + 4;
        }

        int textColor = textColor(hoveredOrFocused);
        textColor = CrimeCinematicPalette.withAlpha(textColor, this.alpha);
        int maxTextW = Math.max(10, textRight - textLeft);
        int textY = getY() + (height - font.lineHeight) / 2;
        if (icon == null) {
            ScreenText.drawFittedCentered(graphics, font, getMessage(), getX() + width / 2, textY,
                    Math.max(10, width - 12), textColor, true);
        } else {
            int measured = font.width(getMessage());
            if (measured <= maxTextW) {
                int blockW = 16 + measured;
                int startX = getX() + Math.max(pad, (width - blockW) / 2);
                if (width < 140) {
                    ScreenText.drawFitted(graphics, font, getMessage(), textLeft, textY, maxTextW, textColor, true);
                } else {
                    int centerTextX = startX + 16;
                    ScreenText.drawFitted(graphics, font, getMessage(), Math.max(textLeft, centerTextX), textY,
                            Math.max(10, getX() + width - pad - Math.max(textLeft, centerTextX)), textColor, true);
                }
            } else {
                ScreenText.drawFitted(graphics, font, getMessage(), textLeft, textY, maxTextW, textColor, true);
            }
        }
        this.pressedVisual = false;
    }

    private ResourceLocation chooseTexture(boolean hoveredOrFocused) {
        if (variant == Variant.TAB) {
            if (tabSelected) {
                return CrimeCinematicTextures.TAB_ACTIVE;
            }
            return hoveredOrFocused ? CrimeCinematicTextures.TAB_HOVER : CrimeCinematicTextures.TAB_IDLE;
        }
        if (!this.active) {
            return CrimeCinematicTextures.BUTTON_DISABLED;
        }
        if (pressedVisual && hoveredOrFocused) {
            return CrimeCinematicTextures.BUTTON_PRESSED;
        }
        if (variant == Variant.DANGER) {
            return hoveredOrFocused ? CrimeCinematicTextures.BUTTON_HOVER : CrimeCinematicTextures.BUTTON_DANGER;
        }
        return hoveredOrFocused ? CrimeCinematicTextures.BUTTON_HOVER : CrimeCinematicTextures.BUTTON_IDLE;
    }

    private int textColor(boolean hoveredOrFocused) {
        if (!this.active) {
            return CrimeCinematicPalette.TEXT_DISABLED;
        }
        if (variant == Variant.TAB && tabSelected) {
            return CrimeCinematicPalette.CYAN_TEXT;
        }
        if (variant == Variant.DANGER && !hoveredOrFocused) {
            return CrimeCinematicPalette.DARK_RED;
        }
        return hoveredOrFocused ? CrimeCinematicPalette.TEXT_FOCUSED : CrimeCinematicPalette.TEXT_PRIMARY;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narration) {
        defaultButtonNarrationText(narration);
    }
}
