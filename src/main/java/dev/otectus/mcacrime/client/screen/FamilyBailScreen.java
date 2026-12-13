package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.network.BailQuoteS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * What bailing out a relative costs, and what it buys.
 *
 * <p>{@link CrimeConfirmationScreen} could not serve here and that is why this exists: its body is a
 * fixed "are you sure" line about an action and a target, with nowhere to put a price, an offence, or
 * how long the sentence still has to run. Asking somebody to spend emeralds without telling them how
 * many is not a confirmation.
 *
 * <p>The Pay button sends the ordinary {@link StartActionC2SPacket} through the same menu session the
 * quote was issued against, with a fresh nonce like every other action. Nothing on this screen is
 * trusted: the server re-prices the sentence and re-checks custody before a single emerald moves, so a
 * stale quote left open on screen can cost the player nothing it did not say it would.
 */
public final class FamilyBailScreen extends Screen {

    private static final int PANEL_W = 248;
    private static final int PANEL_H = 136;

    private final Screen parent;
    private final BailQuoteS2CPacket quote;
    private int panelHeight = PANEL_H;
    private int valueColumnX = 100;
    @Nullable
    private Component hoveredTooltip;

    public FamilyBailScreen(Screen parent, BailQuoteS2CPacket quote) {
        super(Component.translatable("gui.mcacrime.bail.title"));
        this.parent = parent;
        this.quote = quote;
    }

    @Override
    protected void init() {
        clearWidgets();
        int maxLabel = Math.max(
                Math.max(font.width(Component.translatable("gui.mcacrime.bail.relative")),
                        font.width(Component.translatable("gui.mcacrime.bail.offence"))),
                Math.max(font.width(Component.translatable("gui.mcacrime.bail.cost")),
                        font.width(Component.translatable("gui.mcacrime.bail.remaining"))));
        valueColumnX = Math.max(84, Math.min(116, 8 + maxLabel + 10));

        int conditionLines = quote.releaseConditionKey().isEmpty() ? 0
                : font.split(Component.translatable(quote.releaseConditionKey()), PANEL_W - 16).size();
        int conditionH = ScreenText.wrappedBlockHeight(conditionLines, font.lineHeight, font.lineHeight + 2);
        panelHeight = Math.max(PANEL_H, 86 + conditionH + 8 + 28);

        int left = (width - PANEL_W) / 2;
        int top = (height - panelHeight) / 2;
        int buttonY = top + panelHeight - 28;

        addRenderableWidget(Button.builder(
                        Component.translatable("gui.mcacrime.bail.pay", quote.costText()), b -> {
                            send();
                            if (minecraft != null) minecraft.setScreen(null);
                        })
                .bounds(left + 10, buttonY, (PANEL_W - 30) / 2, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.mcacrime.bail.decline"), b -> onClose())
                .bounds(left + PANEL_W / 2 + 5, buttonY, (PANEL_W - 30) / 2, 20).build());
    }

    private void send() {
        CrimeNetwork.sendToServer(new StartActionC2SPacket(UUID.randomUUID(), quote.menuId(),
                quote.menuRevision(), CrimeActionIds.PAY_BAIL, quote.targetId()));
    }

    /** Never pauses the integrated server: the sentence this is pricing is still running. */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    /**
     * The panel and the four lines that justify the price.
     *
     * <p>Drawn from {@code renderBackground} for the reason {@code GuardChallengeScreen} draws its
     * chrome there: 1.21.1's {@code Screen.render} calls this hook itself, so anything painted in
     * {@code render} before {@code super.render} is covered by the blur and the menu background.
     * Never call {@code super.render} here: it reenters this hook and overflows the stack.
     */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        hoveredTooltip = null;
        int left = (width - PANEL_W) / 2;
        int top = (height - panelHeight) / 2;
        CrimeSprites.panel(graphics, left, top, PANEL_W, panelHeight);

        ScreenText.drawFitted(graphics, font, title, left + 8, top + 8, PANEL_W - 16, PanelColours.TEXT);
        hoveredTooltip = line(graphics, left, top + 26, "gui.mcacrime.bail.relative",
                Component.literal(quote.relativeName()), mouseX, mouseY);
        Component offenceTip = line(graphics, left, top + 40, "gui.mcacrime.bail.offence",
                Component.translatable(quote.offenceKey()), mouseX, mouseY);
        if (hoveredTooltip == null) hoveredTooltip = offenceTip;
        Component costTip = line(graphics, left, top + 54, "gui.mcacrime.bail.cost",
                quote.costText(), mouseX, mouseY);
        if (hoveredTooltip == null) hoveredTooltip = costTip;
        Component remainingTip = line(graphics, left, top + 68, "gui.mcacrime.bail.remaining",
                Component.literal(TickFormat.compact(quote.remainingTicks())), mouseX, mouseY);
        if (hoveredTooltip == null) hoveredTooltip = remainingTip;

        if (!quote.releaseConditionKey().isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable(quote.releaseConditionKey()),
                    left + 8, top + 86, PANEL_W - 16, Math.max(font.lineHeight, panelHeight - 86 - 30),
                    font.lineHeight + 2, PanelColours.TEXT_MUTED, false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (hoveredTooltip != null) {
            graphics.renderTooltip(font, font.split(hoveredTooltip, 220), mouseX, mouseY);
        }
    }

    @Nullable
    private Component line(GuiGraphics graphics, int left, int y, String labelKey, Component value,
                           int mouseX, int mouseY) {
        Component label = Component.translatable(labelKey);
        int labelMaxW = Math.max(20, valueColumnX - 14);
        boolean labelTruncated = ScreenText.drawFitted(graphics, font, label, left + 8, y, labelMaxW,
                PanelColours.TEXT_MUTED);
        int valueX = left + valueColumnX;
        int valueMaxW = Math.max(20, PANEL_W - valueColumnX - 8);
        boolean valueTruncated = ScreenText.drawFitted(graphics, font, value, valueX, y, valueMaxW,
                PanelColours.TEXT);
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
