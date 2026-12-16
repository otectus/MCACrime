package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientChallengeData;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.enforcement.ChallengeResponse;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.GuardChallengeResponseC2SPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.UUID;

/**
 * The guard challenge confrontation screen: CINEMATIC official warrant notice by default, with
 * VANILLA fallback preserved cleanly.
 *
 * <p>Render order invariant checked by {@code ScreenRenderLifecycleTest}:
 * {@code super.render} -> {@code drawStatusLine} -> {@code ClientChallengeData.menuDisplayed},
 * each occurring exactly once in {@link #render}.
 */
public final class GuardChallengeScreen extends Screen {

    private static final int URGENT = 0xFF5555;
    private static final long URGENT_TICKS = 60L;

    private ChallengePanelLayout layout = ChallengePanelLayout.of(4);
    private int panelLeft;
    private int panelTop;
    private long revision;
    private AbstractButton payButton;
    private boolean paymentPending;

    public GuardChallengeScreen() {
        super(Component.translatable("gui.mcacrime.challenge.title"));
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playAlert();
        }
    }

    @Override
    protected void init() {
        payButton = null;
        var challenge = ClientChallengeData.current();
        if (challenge == null) {
            onClose();
            return;
        }
        layout = ChallengePanelLayout.of(challenge.canPay() ? 4 : 3);
        panelLeft = (width - layout.panelWidth()) / 2;
        panelTop = Math.max(CrimeGuiTheme.isCinematic() ? 28 : 10,
                (height - layout.panelHeight()) / 2 + (CrimeGuiTheme.isCinematic() ? 6 : 0));

        UUID encounter = challenge.encounterId();
        revision = challenge.revision();
        int index = 0;
        addResponse(encounter, ChallengeResponse.SURRENDER,
                Component.translatable(ChallengeResponse.SURRENDER.labelKey()),
                CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.HAND_STOP, index++);
        if (challenge.canPay()) {
            addResponse(encounter, ChallengeResponse.PAY_FINE,
                    Component.translatable("gui.mcacrime.challenge.pay_fine.amount", challenge.assessedFineText()),
                    CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.COIN, index++);
        }
        addResponse(encounter, ChallengeResponse.ASK_CHARGES,
                Component.translatable(ChallengeResponse.ASK_CHARGES.labelKey()),
                CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.SCROLL, index++);
        addResponse(encounter, ChallengeResponse.REFUSE,
                Component.translatable(ChallengeResponse.REFUSE.labelKey()),
                CinematicActionButton.Variant.DANGER, CrimeCinematicTextures.Icon.BOOT, index);
    }

    private void addResponse(UUID encounter, ChallengeResponse response, Component label,
                             CinematicActionButton.Variant variant, CrimeCinematicTextures.Icon icon, int index) {
        int x = panelLeft + layout.contentLeft();
        int y = panelTop + layout.buttonY(index);
        int w = layout.buttonWidth();
        int h = layout.buttonHeight();
        AbstractButton button;
        if (CrimeGuiTheme.isCinematic()) {
            button = new CinematicActionButton(x, y, w, h, label, variant, icon, b -> respond(encounter, response));
        } else {
            button = Button.builder(label, b -> respond(encounter, response)).bounds(x, y, w, h).build();
        }
        button.setTooltip(Tooltip.create(Component.translatable(
                "gui.mcacrime.challenge.tip." + response.name().toLowerCase(java.util.Locale.ROOT))));
        addRenderableWidget(button);
        if (response == ChallengeResponse.PAY_FINE) {
            payButton = button;
            payButton.active = !paymentPending;
        }
    }

    public void refreshOffer() {
        paymentPending = false;
        rebuildWidgets();
    }

    private void respond(UUID encounter, ChallengeResponse response) {
        if (response == ChallengeResponse.PAY_FINE) {
            if (paymentPending) return;
            paymentPending = true;
            if (payButton != null) payButton.active = false;
        }
        CrimeNetwork.sendToServer(new GuardChallengeResponseC2SPacket(encounter, response, revision));
        if (response != ChallengeResponse.PAY_FINE && response.closesEncounter() && minecraft != null) {
            minecraft.setScreen(null);
            KeyMapping.releaseAll();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!ClientChallengeData.active() && minecraft != null) {
            minecraft.setScreen(null);
            KeyMapping.releaseAll();
            return;
        }

        super.render(graphics, mouseX, mouseY, partialTick);

        drawStatusLine(graphics, ClientChallengeData.current());
        ClientChallengeData.menuDisplayed();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        var challenge = ClientChallengeData.current();
        if (!CrimeGuiTheme.isCinematic()) {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            CrimeSprites.panel(graphics, panelLeft, panelTop, layout.panelWidth(), layout.panelHeight());
            CrimeSprites.chip(graphics, panelLeft + layout.panelWidth() - 18, panelTop + 7, URGENT, true);
            ScreenText.drawFitted(graphics, font, title, panelLeft + 10, panelTop + layout.titleY(),
                    layout.panelWidth() - 32, PanelColours.TEXT);
            if (challenge != null) {
                ScreenText.drawFitted(graphics, font, challenge.guardName(), panelLeft + 10,
                        panelTop + layout.guardNameY(), layout.panelWidth() - 20, PanelColours.TEXT_MUTED);
                ScreenText.drawFitted(graphics, font,
                        challenge.chargeCount() > 0
                                ? Component.translatable("gui.mcacrime.challenge.charges", challenge.chargeCount())
                                : Component.translatable("gui.mcacrime.challenge.detention"),
                        panelLeft + 10, panelTop + layout.chargesY(), layout.panelWidth() - 20, PanelColours.TEXT);
            }
            return;
        }

        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, 1.0F);
        CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop,
                layout.panelWidth(), layout.panelHeight(), 1.0F);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font,
                panelLeft + layout.panelWidth() / 2, panelTop, layout.panelWidth() - 18, title, 1.0F);

        int cardX = panelLeft + 10;
        int cardY = panelTop + layout.guardNameY() - 3;
        int cardW = layout.panelWidth() - 20;
        int cardH = (layout.statusY() + 12) - cardY;
        CrimeCinematicChrome.drawParchmentCard(graphics, cardX, cardY, cardW, cardH, 1.0F);
        CrimeCinematicTextures.drawWaxSeal(graphics, CrimeCinematicTextures.SealStyle.CRIMSON,
                cardX + cardW - 20, cardY + 5, 13, 1.0F);

        if (challenge != null) {
            ScreenText.drawFitted(graphics, font, challenge.guardName().copy().withStyle(s -> s.withBold(true)),
                    cardX + 7, panelTop + layout.guardNameY() + 1, cardW - 30,
                    CrimeCinematicPalette.PARCHMENT_INK, false);
            ScreenText.drawFitted(graphics, font,
                    challenge.chargeCount() > 0
                            ? Component.translatable("gui.mcacrime.challenge.charges", challenge.chargeCount())
                            : Component.translatable("gui.mcacrime.challenge.detention"),
                    cardX + 7, panelTop + layout.chargesY(), cardW - 14,
                    CrimeCinematicPalette.PARCHMENT_RED, false);
        }
    }

    private void drawStatusLine(GuiGraphics graphics, dev.otectus.mcacrime.network.GuardChallengeS2CPacket challenge) {
        long remaining = ClientChallengeData.remainingTicks();
        Component countdown = Component.translatable("gui.mcacrime.challenge.remaining",
                TickFormat.clock(remaining));
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int leftEdge = panelLeft + (cinematic ? 17 : 10);
        int rightEdge = panelLeft + layout.panelWidth() - (cinematic ? 17 : 10);
        int maxStatusW = Math.max(20, rightEdge - leftEdge);
        FormattedCharSequence fittedCountdown = ScreenText.fit(font, countdown, maxStatusW);
        int countdownWidth = font.width(fittedCountdown);
        int y = panelTop + layout.statusY();

        int timerColor = cinematic
                ? (remaining < URGENT_TICKS ? CrimeCinematicPalette.PARCHMENT_RED : CrimeCinematicPalette.PARCHMENT_AMBER)
                : (remaining < URGENT_TICKS ? PanelColours.onPanel(URGENT) : PanelColours.TEXT_MUTED);
        graphics.drawString(font, fittedCountdown, rightEdge - countdownWidth, y, timerColor, false);

        if (challenge == null) {
            return;
        }
        Component jurisdiction = Component.translatable("gui.mcacrime.challenge.jurisdiction",
                challenge.jurisdiction());
        int available = Math.max(0, maxStatusW - countdownWidth - 6);
        int jurisColor = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : PanelColours.TEXT_MUTED;
        ScreenText.drawFitted(graphics, font, jurisdiction, leftEdge, y, available, jurisColor, false);
    }
}
