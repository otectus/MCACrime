package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.client.screen.CrimeSprites;
import dev.otectus.mcacrime.client.screen.PanelColours;
import dev.otectus.mcacrime.client.screen.ScreenText;
import dev.otectus.mcacrime.crime.Band;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

/**
 * Draws the reputation player card (spec §10.3, per the user's inventory-card design). Pure
 * rendering from {@link ClientSelfData}; no game state is touched. Client-only.
 *
 * <p>It draws with {@link CrimeSprites} rather than with its own rectangles. It used to keep private
 * copies of the panel's background and accent colours, which is exactly how a card docked to the
 * inventory ends up looking like a different mod from the screens beside it.
 *
 * <p>The card's height follows its content. Two of its lines are conditional — being a legal target,
 * being held — so a fixed height either leaves a band of empty panel most of the time or clips the
 * lines that only appear when something has gone badly wrong for the player.
 */
public final class PlayerCardPanel {

    private static final int CARD_W = 108;
    /** Pitch between the title and the first value line, and between value lines after that. */
    private static final int TITLE_PITCH = 12;
    private static final int LINE_PITCH = 11;
    private static final int PAD = 6;
    /** Amber, the colour a sentence has been drawn in since the HUD gained one. */
    private static final int JAIL = 0xFFB060;

    private PlayerCardPanel() {
    }

    /** The card panel, rendered just to the left of the inventory GUI. */
    public static void renderCard(GuiGraphics g, InventoryScreen screen) {
        Font font = Minecraft.getInstance().font;
        Band band = ClientSelfData.band();
        boolean legalTarget = ClientSelfData.legalTarget();
        boolean captive = ClientCaptiveData.captive();

        Component title = Component.translatable("mcacrime.card.title");
        Component karma = Component.translatable("mcacrime.card.karma", ClientSelfData.karma());
        Component bandName = Component.translatable("mcacrime.band." + band.lower());
        Component bandLine = Component.translatable("mcacrime.card.band", bandName);
        Component heat = Component.translatable("mcacrime.card.heat", ClientSelfData.heat());
        boolean wanted = ClientSelfData.wanted();
        Component status = wanted
                ? Component.translatable("mcacrime.card.wanted")
                : Component.translatable("mcacrime.card.not_wanted");

        long jailTicks = ClientSelfData.jailRemainingTicks();
        // Nested rather than folded into mcacrime.card.jail, so the free branch stays "Jail: --" instead
        // of reading "Jail: -- remaining".
        Component jail = jailTicks > 0
                ? Component.translatable("mcacrime.card.jail", Component.translatable(
                        ClientSelfData.jailPaused() ? "mcacrime.card.jail.paused" : "mcacrime.card.jail.remaining",
                        TickFormat.compact(jailTicks)))
                : Component.translatable("mcacrime.card.jail", Component.translatable("mcacrime.card.jail.free"));

        Component legal = legalTarget ? Component.translatable("mcacrime.card.legaltarget") : null;
        Component held = null;
        if (captive) {
            String captor = ClientCaptiveData.captor();
            held = ClientCaptiveData.lawful()
                    ? Component.translatable("mcacrime.card.imprisoned")
                    : Component.translatable("mcacrime.card.captive", captor.isEmpty() ? "?" : captor);
        }

        int neededContentW = Math.max(
                Math.max(font.width(title), font.width(karma)),
                Math.max(font.width(bandLine) + CrimeSprites.CHIP + 4, font.width(heat)));
        neededContentW = Math.max(neededContentW, Math.max(font.width(status), font.width(jail)));
        if (legal != null) {
            neededContentW = Math.max(neededContentW, font.width(legal));
        }
        if (held != null) {
            neededContentW = Math.max(neededContentW, font.width(held));
        }

        int maxAvailableW = Math.max(CARD_W, screen.getGuiLeft() - 6);
        int cardWidth = Math.min(maxAvailableW, Math.max(CARD_W, neededContentW + PAD * 2));
        int contentW = Math.max(16, cardWidth - PAD * 2);

        // Title, Karma, Standing, Heat, Wanted, Jail, then the two that only sometimes apply.
        int lines = 6 + (legalTarget ? 1 : 0) + (captive ? 1 : 0);
        int cardHeight = PAD + TITLE_PITCH + (lines - 1) * LINE_PITCH + PAD - 2;

        int x = Math.max(2, screen.getGuiLeft() - cardWidth - 4);
        int y = screen.getGuiTop();
        CrimeSprites.panel(g, x, y, cardWidth, cardHeight);

        int tx = x + PAD;
        int ty = y + PAD;

        ScreenText.drawFitted(g, font, title, tx, ty, contentW, PanelColours.TEXT);
        ty += TITLE_PITCH;
        ScreenText.drawFitted(g, font, karma, tx, ty, contentW, PanelColours.TEXT_MUTED);
        ty += LINE_PITCH;

        // The band reads twice: as a word, and as the chip that colours it. The chip keeps the bright
        // value the darkened text cannot, and is what the eye finds first.
        CrimeSprites.chip(g, x + cardWidth - PAD - CrimeSprites.CHIP, ty - 1, NameColors.rgb(band), true);
        ScreenText.drawFitted(g, font, bandLine, tx, ty, Math.max(16, contentW - CrimeSprites.CHIP - 4),
                PanelColours.onPanel(NameColors.rgb(band)));
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, heat, tx, ty, contentW, PanelColours.TEXT_MUTED);
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, status, tx, ty, contentW,
                wanted ? PanelColours.onPanel(NameColors.RED_RGB) : PanelColours.TEXT_DISABLED);
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, jail, tx, ty, contentW,
                jailTicks > 0 ? PanelColours.onPanel(JAIL) : PanelColours.TEXT_DISABLED);

        if (legal != null) {
            ty += LINE_PITCH;
            ScreenText.drawFitted(g, font, legal, tx, ty, contentW, PanelColours.onPanel(NameColors.RED_RGB));
        }
        if (held != null) {
            ty += LINE_PITCH;
            ScreenText.drawFitted(g, font, held, tx, ty, contentW, PanelColours.onPanel(NameColors.RED_RGB));
        }
    }
}
