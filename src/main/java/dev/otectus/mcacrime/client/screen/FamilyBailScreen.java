package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.network.BailQuoteS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.UUID;

/**
 * Bail notice & payment screen for a relative held in lawful custody.
 */
public final class FamilyBailScreen extends Screen {

    private static final int MIN_W = 248;
    private static final int BASE_H = 148;

    private final Screen parent;
    private final BailQuoteS2CPacket quote;
    private final long openedNanos = System.nanoTime();
    private int panelWidth = MIN_W;
    private int panelHeight = BASE_H;
    private int valueColumnX = 100;
    private Component hoveredTooltip;

    public FamilyBailScreen(Screen parent, BailQuoteS2CPacket quote) {
        super(Component.translatable("gui.mcacrime.bail.title"));
        this.parent = parent;
        this.quote = quote;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        panelWidth = cinematic ? Math.min(312, Math.max(MIN_W, width - 24)) : MIN_W;
        int maxLabel = Math.max(
                Math.max(font.width(Component.translatable("gui.mcacrime.bail.relative")),
                        font.width(Component.translatable("gui.mcacrime.bail.offence"))),
                Math.max(font.width(Component.translatable("gui.mcacrime.bail.cost")),
                        font.width(Component.translatable("gui.mcacrime.bail.remaining"))));
        valueColumnX = Math.max(88, Math.min(126, 14 + maxLabel + 10));

        int conditionLines = quote.releaseConditionKey().isEmpty() ? 0
                : font.split(Component.translatable(quote.releaseConditionKey()), panelWidth - 28).size();
        int conditionH = ScreenText.wrappedBlockHeight(conditionLines, font.lineHeight, font.lineHeight + 2);
        int desired = (cinematic ? 104 : 90) + conditionH + 34;
        panelHeight = Math.min(Math.max(BASE_H, desired), Math.max(132, height - 32));

        int left = (width - panelWidth) / 2;
        int top = Math.max(cinematic ? 26 : 12, (height - panelHeight) / 2 + (cinematic ? 6 : 0));
        int buttonY = top + panelHeight - 28;
        int halfW = (panelWidth - 32) / 2;

        Runnable payAction = () -> {
            send();
            if (minecraft != null) {
                minecraft.setScreen(null);
                KeyMapping.releaseAll();
            }
        };

        if (cinematic) {
            addRenderableWidget(new CinematicActionButton(
                    left + 12, buttonY, halfW, 19,
                    Component.translatable("gui.mcacrime.bail.pay", quote.costText()),
                    CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.COIN,
                    b -> payAction.run()));
            addRenderableWidget(new CinematicActionButton(
                    left + panelWidth - 12 - halfW, buttonY, halfW, 19,
                    Component.translatable("gui.mcacrime.bail.decline"),
                    CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.HAND_STOP,
                    b -> onClose()));
        } else {
            addRenderableWidget(Button.builder(
                            Component.translatable("gui.mcacrime.bail.pay", quote.costText()), b -> payAction.run())
                    .bounds(left + 10, buttonY, (panelWidth - 30) / 2, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("gui.mcacrime.bail.decline"), b -> onClose())
                    .bounds(left + panelWidth / 2 + 5, buttonY, (panelWidth - 30) / 2, 20).build());
        }
    }

    private void send() {
        CrimeNetwork.sendToServer(new StartActionC2SPacket(UUID.randomUUID(), quote.menuId(),
                quote.menuRevision(), CrimeActionIds.PAY_BAIL, quote.targetId()));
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
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        hoveredTooltip = null;
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int left = (width - panelWidth) / 2;
        int top = Math.max(cinematic ? 26 : 12, (height - panelHeight) / 2 + (cinematic ? 6 : 0));

        if (!cinematic) {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            CrimeSprites.panel(graphics, left, top, panelWidth, panelHeight);
            ScreenText.drawFitted(graphics, font, title, left + 8, top + 8, panelWidth - 16, PanelColours.TEXT);
            hoveredTooltip = renderLines(graphics, left, top + 26, mouseX, mouseY, false, 1.0F);
            if (!quote.releaseConditionKey().isEmpty()) {
                ScreenText.drawWrapped(graphics, font, Component.translatable(quote.releaseConditionKey()),
                        left + 8, top + 86, panelWidth - 16, Math.max(font.lineHeight, panelHeight - 86 - 30),
                        font.lineHeight + 2, PanelColours.TEXT_MUTED, false);
            }
            return;
        }

        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 160.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, left, top, panelWidth, panelHeight, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, left + panelWidth / 2, top,
                panelWidth - 28, title, open);

        int cardX = left + 12;
        int cardY = top + 20;
        int cardW = panelWidth - 24;
        int cardH = panelHeight - 54;
        CrimeCinematicChrome.drawParchmentCard(graphics, cardX, cardY, cardW, cardH, open);
        CrimeCinematicTextures.drawWaxSeal(graphics, CrimeCinematicTextures.SealStyle.GOLD,
                cardX + cardW - 22, cardY + 8, 14, open);

        hoveredTooltip = renderLines(graphics, left + 4, cardY + 10, mouseX, mouseY, true, open);
        if (!quote.releaseConditionKey().isEmpty()) {
            int condTop = cardY + 68;
            int maxCondH = Math.max(font.lineHeight, cardY + cardH - 8 - condTop);
            ScreenText.drawWrapped(graphics, font, Component.translatable(quote.releaseConditionKey()),
                    cardX + 8, condTop, cardW - 16, maxCondH, font.lineHeight + 2,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, open), false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (hoveredTooltip != null) {
            graphics.renderTooltip(font, font.split(hoveredTooltip, 220), mouseX, mouseY);
        }
    }

    private Component renderLines(GuiGraphics graphics, int left, int y0, int mouseX, int mouseY,
                                  boolean cinematic, float alpha) {
        Component hovered = line(graphics, left, y0, "gui.mcacrime.bail.relative",
                Component.literal(quote.relativeName()), mouseX, mouseY, cinematic, alpha);
        Component tip = line(graphics, left, y0 + 14, "gui.mcacrime.bail.offence",
                Component.translatable(quote.offenceKey()), mouseX, mouseY, cinematic, alpha);
        if (hovered == null) hovered = tip;
        tip = line(graphics, left, y0 + 28, "gui.mcacrime.bail.cost",
                quote.costText(), mouseX, mouseY, cinematic, alpha);
        if (hovered == null) hovered = tip;
        tip = line(graphics, left, y0 + 42, "gui.mcacrime.bail.remaining",
                Component.literal(TickFormat.compact(quote.remainingTicks())), mouseX, mouseY, cinematic, alpha);
        if (hovered == null) hovered = tip;
        return hovered;
    }

    private Component line(GuiGraphics graphics, int left, int y, String labelKey, Component value,
                           int mouseX, int mouseY, boolean cinematic, float alpha) {
        Component label = Component.translatable(labelKey);
        int labelCol = cinematic
                ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, alpha)
                : PanelColours.TEXT_MUTED;
        int valCol = cinematic
                ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, alpha)
                : PanelColours.TEXT;
        int labelMaxW = Math.max(20, valueColumnX - 16);
        boolean labelTruncated = ScreenText.drawFitted(graphics, font, label, left + 8, y, labelMaxW, labelCol, false);
        int valueX = left + valueColumnX;
        int valueMaxW = Math.max(20, panelWidth - valueColumnX - (cinematic ? 30 : 12));
        boolean valueTruncated = ScreenText.drawFitted(graphics, font, value, valueX, y, valueMaxW, valCol, false);
        if (mouseY >= y && mouseY < y + font.lineHeight) {
            if (labelTruncated && mouseX >= left + 8 && mouseX < left + 8 + labelMaxW) {
                return label;
            }
            if (valueTruncated && mouseX >= valueX && mouseX < valueX + valueMaxW) {
                return value;
            }
        }
        return null;
    }
}
