package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientActionData;
import dev.otectus.mcacrime.client.ClientCaptiveData;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The panel a held player gets (spec §14.3).
 *
 * <p>It is the action screen with a status header rather than a separate screen with its own row
 * logic, and that is deliberate: a captive's options are ordinary actions with ordinary server-side
 * validation, and giving them a bespoke list would be a second place for the rules to be written down
 * and drift.
 *
 * <p>What the header adds is the three facts a captive actually needs and previously had to piece
 * together from chat scrollback — who is holding them, how long the hard cap has left, and how their
 * escape work is going. The cap especially: it is the guarantee that captivity ends, and a guarantee
 * the player cannot see is not one they can rely on.
 */
public final class CaptiveActionScreen extends CrimeInteractionScreen {

    private static final int HEADER_LINES = 3;

    /** Being held unlawfully is the one line here a captive must not skim past. */
    private static final int UNLAWFUL = 0xFF5555;

    public CaptiveActionScreen(ActionMenuS2CPacket menu, net.minecraft.client.gui.screens.Screen parent) {
        super(menu, parent, Component.translatable("gui.mcacrime.captive.title"));
    }

    @Override
    protected int extraHeaderHeight() {
        int lines = ClientCaptiveData.hasRansom() ? 4 : HEADER_LINES;
        return lines * 12 + 4;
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

        if (ClientCaptiveData.hasRansom()) {
            long expires = ClientCaptiveData.ransomExpiresRemainingTicks();
            String expText = expires > 0L ? TickFormat.clock(expires) : ClientCaptiveData.ransomStatus();
            String contact = ClientCaptiveData.ransomContact().isEmpty()
                    ? "?" : ClientCaptiveData.ransomContact();
            String cur = ClientCaptiveData.ransomCurrencyText().isEmpty()
                    ? Long.toString(ClientCaptiveData.ransomAmount()) : ClientCaptiveData.ransomCurrencyText();
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.captive.ransom", cur, contact, expText),
                    left, y, width, PanelColours.onPanel(0xFFAA00));
            y += 12;
        }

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

        // The escape bar, when one is running, is drawn by the HUD overlay rather than duplicated here:
        // a captive working at their restraints is usually looking at the world, not at this panel.
        if (fittedProgress != null) {
            graphics.drawString(font, fittedProgress, left + width - progressW, y,
                    PanelColours.TEXT_MUTED, false);
        }
    }
}
