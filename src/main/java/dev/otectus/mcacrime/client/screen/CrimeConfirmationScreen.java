package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Consequential action confirmation dialog: high-contrast warning & semantic icon badge.
 */
public final class CrimeConfirmationScreen extends Screen {

    private static final int MAX_W = 264;
    private static final int PANEL_H = 122;

    private final Screen parent;
    private final Component actionName;
    private final Component targetName;
    private final ActionLegality legality;
    private final Runnable onConfirm;
    private final long openedNanos = System.nanoTime();
    private int panelWidth = 240;

    public CrimeConfirmationScreen(Screen parent, Component actionName, Component targetName,
                                   ActionLegality legality, Runnable onConfirm) {
        super(Component.translatable("gui.mcacrime.confirm.title"));
        this.parent = parent;
        this.actionName = actionName;
        this.targetName = targetName;
        this.legality = legality;
        this.onConfirm = onConfirm;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playNotice();
        }
    }

    @Override
    protected void init() {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        panelWidth = Math.min(cinematic ? MAX_W : 240, Math.max(196, width - 20));
        int ph = cinematic ? PANEL_H : 108;
        int left = (width - panelWidth) / 2;
        int top = Math.max(cinematic ? 26 : 10, (height - ph) / 2 + (cinematic ? 6 : 0));
        int buttonY = top + ph - 28;
        int btnW = (panelWidth - 32) / 2;

        Runnable confirm = () -> {
            onConfirm.run();
            if (minecraft != null) {
                minecraft.setScreen(null);
                KeyMapping.releaseAll();
            }
        };

        if (cinematic) {
            CinematicActionButton.Variant yesVariant = legality == ActionLegality.CRIMINAL
                    ? CinematicActionButton.Variant.DANGER : CinematicActionButton.Variant.STANDARD;
            CrimeCinematicTextures.Icon yesIcon = legality == ActionLegality.CRIMINAL
                    ? CrimeCinematicTextures.Icon.WARNING : CrimeCinematicTextures.Icon.CHECK;
            addRenderableWidget(new CinematicActionButton(
                    left + 12, buttonY, btnW, 19,
                    Component.translatable("gui.mcacrime.confirm.yes"),
                    yesVariant, yesIcon, b -> confirm.run()));
            addRenderableWidget(new CinematicActionButton(
                    left + panelWidth - 12 - btnW, buttonY, btnW, 19,
                    Component.translatable("gui.mcacrime.confirm.no"),
                    CinematicActionButton.Variant.STANDARD, null, b -> onClose()));
        } else {
            addRenderableWidget(Button.builder(Component.translatable("gui.mcacrime.confirm.yes"), b -> confirm.run())
                    .bounds(left + 10, buttonY, (panelWidth - 30) / 2, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("gui.mcacrime.confirm.no"), b -> onClose())
                    .bounds(left + panelWidth / 2 + 5, buttonY, (panelWidth - 30) / 2, 20).build());
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
            if (parent == null) {
                KeyMapping.releaseAll();
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int ph = cinematic ? PANEL_H : 108;
        int left = (width - panelWidth) / 2;
        int top = Math.max(cinematic ? 26 : 10, (height - ph) / 2 + (cinematic ? 6 : 0));

        if (!cinematic) {
            renderBackground(graphics);
            CrimeSprites.panel(graphics, left, top, panelWidth, ph);
            int centerX = left + panelWidth / 2;
            int maxTextW = panelWidth - 20;
            ScreenText.drawFittedCentered(graphics, font, title, centerX, top + 10, maxTextW, PanelColours.TEXT, false);
            ScreenText.drawFittedCentered(graphics, font, actionName, centerX, top + 30, maxTextW,
                    PanelColours.onPanel(legality.rgb()), false);
            ScreenText.drawFittedCentered(graphics, font, Component.translatable("gui.mcacrime.confirm.body", targetName),
                    centerX, top + 46, maxTextW, PanelColours.TEXT_MUTED, false);

            Component label = Component.translatable(legality.labelKey());
            FormattedCharSequence fittedLabel = ScreenText.fit(font, label, maxTextW - CrimeSprites.CHIP - 4);
            int labelWidth = font.width(fittedLabel) + CrimeSprites.CHIP + 4;
            int labelLeft = left + (panelWidth - labelWidth) / 2;
            CrimeSprites.chip(graphics, labelLeft, top + 60, legality.rgb(), true);
            graphics.drawString(font, fittedLabel, labelLeft + CrimeSprites.CHIP + 4, top + 60,
                    PanelColours.onPanel(legality.rgb()), false);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 150.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, left, top, panelWidth, ph, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, left + panelWidth / 2, top,
                panelWidth - 24, title, open);

        int cardX = left + 12;
        int cardY = top + 20;
        int cardW = panelWidth - 24;
        int cardH = ph - 54;
        CrimeCinematicChrome.drawParchmentCard(graphics, cardX, cardY, cardW, cardH, open);

        int centerX = left + panelWidth / 2;
        int maxTextW = cardW - 18;
        int actColor = switch (legality) {
            case LAWFUL -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case SUSPICIOUS -> CrimeCinematicPalette.PARCHMENT_AMBER;
            case CRIMINAL -> CrimeCinematicPalette.PARCHMENT_RED;
            case CONTEXTUAL -> CrimeCinematicPalette.PARCHMENT_BLUE;
        };
        ScreenText.drawFittedCentered(graphics, font, actionName.copy().withStyle(s -> s.withBold(true)),
                centerX, cardY + 10, maxTextW, CrimeCinematicPalette.withAlpha(actColor, open), false);
        ScreenText.drawFittedCentered(graphics, font, Component.translatable("gui.mcacrime.confirm.body", targetName),
                centerX, cardY + 25, maxTextW,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, open), false);

        Component label = Component.translatable(legality.labelKey());
        FormattedCharSequence fittedLabel = ScreenText.fit(font, label, maxTextW - 18);
        int labelWidth = font.width(fittedLabel) + 15;
        int labelLeft = left + (panelWidth - labelWidth) / 2;
        CrimeCinematicTextures.drawIcon(graphics,
                legality == ActionLegality.CRIMINAL
                        ? CrimeCinematicTextures.Icon.WARNING
                        : CrimeCinematicTextures.Icon.GAVEL,
                labelLeft, cardY + 41, 11, open);
        graphics.drawString(font, fittedLabel, labelLeft + 15, cardY + 43,
                CrimeCinematicPalette.withAlpha(actColor, open), false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
