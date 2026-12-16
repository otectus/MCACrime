package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.screen.CrimeSprites;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;

/**
 * Toggle button in the player's inventory screen opening/closing the Criminal Record / Standing card.
 */
final class PlayerCardButton extends AbstractButton {

    static final int SIZE = 14;

    private final AbstractContainerScreen<?> screen;
    private final int offsetX;
    private final int offsetY;

    PlayerCardButton(AbstractContainerScreen<?> screen, int offsetX, int offsetY) {
        super(0, 0, SIZE, SIZE, Component.translatable("mcacrime.card.button.tooltip"));
        this.screen = screen;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        setTooltip(Tooltip.create(Component.translatable("mcacrime.card.button.tooltip")));
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        setX(screen.getGuiLeft() + offsetX);
        setY(screen.getGuiTop() + offsetY);

        if (CrimeGuiTheme.isCinematic()) {
            boolean open = PlayerCardScreenHooks.isOpen();
            var tex = open ? CrimeCinematicTextures.ROW_SELECTED_CYAN
                    : (isHovered() ? CrimeCinematicTextures.BUTTON_HOVER : CrimeCinematicTextures.BUTTON_IDLE);
            CrimeNineSlice.draw(graphics, tex, 96, open ? 28 : 24, 4, getX(), getY(), SIZE, SIZE);
            CrimeCinematicTextures.Icon icon = ClientSelfData.wanted() || ClientSelfData.legalTarget()
                    ? CrimeCinematicTextures.Icon.SKULL
                    : CrimeCinematicTextures.Icon.BADGE;
            CrimeCinematicTextures.drawIcon(graphics, icon, getX() + 2, getY() + 2, 10, 1.0F);
            int dot;
            if (ClientSelfData.wanted() || ClientSelfData.legalTarget()) {
                dot = CrimeCinematicPalette.DARK_RED;
            } else {
                dot = switch (ClientSelfData.band()) {
                    case BLUE -> CrimeCinematicPalette.DARK_GREEN;
                    case RED -> CrimeCinematicPalette.DARK_RED;
                    case GREY -> CrimeCinematicPalette.GOLD_MID;
                };
            }
            graphics.fill(getX() + SIZE - 4, getY() + 1, getX() + SIZE, getY() + 5, 0xFF140F0B);
            graphics.fill(getX() + SIZE - 3, getY() + 2, getX() + SIZE - 1, getY() + 4, dot);
            if (isHovered()) {
                graphics.fill(getX(), getY(), getX() + SIZE, getY() + 1, CrimeCinematicPalette.GOLD_BRIGHT);
            }
            return;
        }

        CrimeSprites.cardButton(graphics, getX(), getY(), isHovered(), PlayerCardScreenHooks.isOpen());
        int inset = (12 - CrimeSprites.CHIP) / 2;
        CrimeSprites.chip(graphics, getX() + inset, getY() + inset,
                NameColors.rgb(ClientSelfData.band()), true);
    }

    @Override
    public void onPress() {
        PlayerCardScreenHooks.toggle();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
