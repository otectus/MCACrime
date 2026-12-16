package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientActionData;
import dev.otectus.mcacrime.client.ClientCaptiveData;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimePortraitRenderer;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;

/**
 * The panel a held player gets: CINEMATIC captivity dossier card + live ransom/escape status.
 */
public final class CaptiveActionScreen extends CrimeInteractionScreen {

    private static final int HEADER_LINES = 3;
    private static final int UNLAWFUL = 0xFF5555;
    private boolean lastHasRansom;

    public CaptiveActionScreen(ActionMenuS2CPacket menu, Screen parent) {
        super(menu, parent, Component.translatable("gui.mcacrime.captive.title"));
        this.lastHasRansom = ClientCaptiveData.hasRansom();
    }

    @Override
    public void tick() {
        super.tick();
        boolean hasRansom = ClientCaptiveData.hasRansom();
        if (hasRansom != lastHasRansom) {
            lastHasRansom = hasRansom;
            rebuildWidgets();
        }
    }

    @Override
    protected int cinematicHeaderHeight() {
        return ClientCaptiveData.hasRansom() ? 72 : 60;
    }

    @Override
    protected void renderCinematicHeader(GuiGraphics graphics, int cardX, int cardY, int cardW, int cardH,
                                         int mouseX, int mouseY, float alpha,
                                         @Nullable ActionMenuEntry activeEntry) {
        int portraitSize = Math.min(46, cardH - 12);
        int portraitX = cardX + 8;
        int portraitY = cardY + (cardH - portraitSize) / 2;
        LivingEntity captorEntity = findNearbyCaptor(ClientCaptiveData.captor());
        CrimePortraitRenderer.render(graphics, portraitX, portraitY, portraitSize, captorEntity,
                mouseX, mouseY, alpha);

        boolean lawful = ClientCaptiveData.lawful();
        CrimeCinematicTextures.drawWaxSeal(graphics,
                lawful ? CrimeCinematicTextures.SealStyle.SLATE : CrimeCinematicTextures.SealStyle.CRIMSON,
                cardX + cardW - 22, cardY + 8, 14, alpha);

        int tx = portraitX + portraitSize + 8;
        int tw = cardX + cardW - 26 - tx;
        int ink = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, alpha);
        int muted = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, alpha);
        int y = cardY + 9;

        String captor = ClientCaptiveData.captor();
        Component captorText = captor.isEmpty()
                ? Component.translatable("gui.mcacrime.captive.held_by_unknown")
                : Component.translatable("gui.mcacrime.captive.held_by", captor);
        ScreenText.drawFitted(graphics, font, captorText.copy().withStyle(s -> s.withBold(true)),
                tx, y, tw, ink, false);
        y += 12;

        Component authority = Component.translatable(
                lawful ? "gui.mcacrime.captive.lawful" : "gui.mcacrime.captive.unlawful");
        int authColor = CrimeCinematicPalette.withAlpha(
                lawful ? CrimeCinematicPalette.PARCHMENT_GREEN : CrimeCinematicPalette.PARCHMENT_RED, alpha);
        ScreenText.drawFitted(graphics, font, authority, tx, y, tw, authColor, false);
        y += 12;

        boolean working = ClientActionData.channelling();
        long cap = ClientCaptiveData.capRemainingTicks();
        Component capText = cap > 0L
                ? Component.translatable("gui.mcacrime.captive.cap", TickFormat.clock(cap))
                : Component.translatable("gui.mcacrime.captive.cap_none");
        if (working) {
            Component prog = Component.translatable("gui.mcacrime.captive.working");
            int progW = font.width(prog);
            ScreenText.drawFitted(graphics, font, capText, tx, y, Math.max(20, tw - progW - 8), muted, false);
            graphics.drawString(font, prog, tx + tw - progW, y,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_BLUE, alpha), false);
        } else {
            ScreenText.drawFitted(graphics, font, capText, tx, y, tw, muted, false);
        }

        if (ClientCaptiveData.hasRansom()) {
            y += 13;
            String who = ClientCaptiveData.ransomContact().isEmpty()
                    ? "Family" : ClientCaptiveData.ransomContact();
            String curr = ClientCaptiveData.ransomCurrencyText().isEmpty()
                    ? String.valueOf(ClientCaptiveData.ransomAmount()) : ClientCaptiveData.ransomCurrencyText();
            long rem = ClientCaptiveData.ransomExpiresRemainingTicks();
            CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.COIN, tx, y - 1, 10, alpha);
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.captive.ransom", curr, who, TickFormat.clock(rem)),
                    tx + 13, y, Math.max(20, tw - 13),
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_AMBER, alpha), false);
        }
    }

    @Nullable
    private LivingEntity findNearbyCaptor(String captorName) {
        if (minecraft == null || minecraft.level == null || captorName == null || captorName.isBlank()) {
            return null;
        }
        for (Player p : minecraft.level.players()) {
            if (captorName.equalsIgnoreCase(p.getName().getString())) {
                return p;
            }
        }
        return null;
    }

    @Override
    protected int extraHeaderHeight() {
        return (ClientCaptiveData.hasRansom() ? (HEADER_LINES + 1) : HEADER_LINES) * 12 + 4;
    }

    @Override
    protected void renderExtraHeader(GuiGraphics graphics, int left, int top, int width) {
        int y = top + 2;
        String captor = ClientCaptiveData.captor();
        ScreenText.drawFitted(graphics, font, captor.isEmpty()
                        ? Component.translatable("gui.mcacrime.captive.held_by_unknown")
                        : Component.translatable("gui.mcacrime.captive.held_by", captor),
                left, y, width, PanelColours.TEXT);
        y += 12;

        ScreenText.drawFitted(graphics, font, Component.translatable(
                        ClientCaptiveData.lawful() ? "gui.mcacrime.captive.lawful" : "gui.mcacrime.captive.unlawful"),
                left, y, width, ClientCaptiveData.lawful()
                        ? PanelColours.TEXT_MUTED : PanelColours.onPanel(UNLAWFUL));
        y += 12;

        boolean channelling = ClientActionData.channelling();
        Component progress = channelling ? Component.translatable("gui.mcacrime.captive.working") : null;
        FormattedCharSequence fittedProgress = null;
        int progressW = 0;
        if (progress != null) {
            fittedProgress = ScreenText.fit(font, progress, Math.max(20, width / 2));
            progressW = font.width(fittedProgress);
        }
        int capMaxW = fittedProgress != null ? Math.max(20, width - progressW - 6) : width;

        long cap = ClientCaptiveData.capRemainingTicks();
        Component capText = cap > 0L
                ? Component.translatable("gui.mcacrime.captive.cap", TickFormat.clock(cap))
                : Component.translatable("gui.mcacrime.captive.cap_none");
        ScreenText.drawFitted(graphics, font, capText, left, y, capMaxW, PanelColours.TEXT_MUTED);
        if (fittedProgress != null) {
            graphics.drawString(font, fittedProgress, left + width - progressW, y, PanelColours.TEXT_MUTED, false);
        }
        if (ClientCaptiveData.hasRansom()) {
            y += 12;
            String who = ClientCaptiveData.ransomContact().isEmpty()
                    ? "Family" : ClientCaptiveData.ransomContact();
            String curr = ClientCaptiveData.ransomCurrencyText().isEmpty()
                    ? String.valueOf(ClientCaptiveData.ransomAmount()) : ClientCaptiveData.ransomCurrencyText();
            long rem = ClientCaptiveData.ransomExpiresRemainingTicks();
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.captive.ransom",
                            curr, who, TickFormat.clock(rem)),
                    left, y, width, CrimeGuiTheme.isCinematic()
                            ? CrimeCinematicPalette.PARCHMENT_AMBER : PanelColours.onPanel(0xFF8C20));
        }
    }
}
