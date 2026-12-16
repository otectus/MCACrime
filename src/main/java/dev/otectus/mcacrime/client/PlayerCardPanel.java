package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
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
 * Renders the docked player legal standing card beside the survival inventory, shifting cleanly when
 * the vanilla recipe book is expanded so controls never overlap.
 */
public final class PlayerCardPanel {

    private static final int CARD_W = 114;
    private static final int TITLE_PITCH = 17;
    private static final int LINE_PITCH = 12;
    private static final int PAD = 8;
    private static final int JAIL = 0xFFB060;

    private PlayerCardPanel() {
    }

    public static void renderCard(GuiGraphics g, InventoryScreen screen) {
        Font font = Minecraft.getInstance().font;
        Band band = ClientSelfData.band();
        boolean legalTarget = ClientSelfData.legalTarget();
        boolean captive = ClientCaptiveData.captive();
        boolean cinematic = CrimeGuiTheme.isCinematic();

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
                Math.max(font.width(title) + (cinematic ? 14 : 0), font.width(karma)),
                Math.max(font.width(bandLine) + CrimeSprites.CHIP + 8, font.width(heat)));
        neededContentW = Math.max(neededContentW, Math.max(font.width(status), font.width(jail)));
        if (legal != null) neededContentW = Math.max(neededContentW, font.width(legal));
        if (held != null) neededContentW = Math.max(neededContentW, font.width(held));

        // Account for vanilla recipe book drawer (extends ~147px left of guiLeft when visible).
        boolean recipeOpen = screen.getRecipeBookComponent() != null && screen.getRecipeBookComponent().isVisible();
        int leftSpaceEnd = recipeOpen ? Math.max(2, screen.getGuiLeft() - 150) : Math.max(2, screen.getGuiLeft() - 4);
        int lines = 6 + (legalTarget ? 1 : 0) + (captive ? 1 : 0);
        int cardHeight = PAD + TITLE_PITCH + (lines - 1) * LINE_PITCH + PAD;

        int cardWidth;
        int x;
        int y = screen.getGuiTop();
        if (leftSpaceEnd >= CARD_W + 6) {
            int maxAvailableW = Math.max(CARD_W, leftSpaceEnd - 4);
            cardWidth = Math.min(maxAvailableW, Math.max(CARD_W, neededContentW + PAD * 2));
            x = Math.max(2, leftSpaceEnd - cardWidth);
        } else {
            // Place cleanly to the right of inventory when left space is claimed by the recipe book
            cardWidth = Math.min(Math.max(CARD_W, neededContentW + PAD * 2),
                    Math.max(96, screen.width - (screen.getGuiLeft() + screen.getXSize() + 8)));
            x = Math.min(screen.width - cardWidth - 4, screen.getGuiLeft() + screen.getXSize() + 4);
        }
        int contentW = Math.max(16, cardWidth - PAD * 2);

        if (cinematic) {
            CrimeCinematicChrome.drawParchmentCard(g, x, y, cardWidth, cardHeight, 1.0F);
            CrimeCinematicTextures.drawIcon(g,
                    wanted || legalTarget ? CrimeCinematicTextures.Icon.SKULL : CrimeCinematicTextures.Icon.BADGE,
                    x + PAD, y + PAD - 1, 10, 1.0F);
        } else {
            CrimeSprites.panel(g, x, y, cardWidth, cardHeight);
        }

        int tx = x + PAD;
        int ty = y + PAD;
        int headingCol = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : PanelColours.TEXT;
        int inkCol = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : PanelColours.TEXT_MUTED;
        int mutedCol = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : PanelColours.TEXT_DISABLED;

        ScreenText.drawFitted(g, font, title.copy().withStyle(s -> s.withBold(cinematic)),
                tx + (cinematic ? 13 : 0), ty, Math.max(16, contentW - (cinematic ? 13 : 0)), headingCol);
        if (cinematic) {
            g.fill(tx, ty + 12, x + cardWidth - PAD, ty + 13, 0x77A97A39);
        }
        ty += TITLE_PITCH;
        ScreenText.drawFitted(g, font, karma, tx, ty, contentW, inkCol);
        ty += LINE_PITCH;

        int bandCol = cinematic ? switch (band) {
            case BLUE -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case RED -> CrimeCinematicPalette.PARCHMENT_RED;
            case GREY -> CrimeCinematicPalette.PARCHMENT_INK_MUTED;
        } : PanelColours.onPanel(NameColors.rgb(band));
        int sealW = cinematic ? 11 : CrimeSprites.CHIP;
        if (cinematic) {
            CrimeCinematicTextures.SealStyle seal = switch (band) {
                case BLUE -> CrimeCinematicTextures.SealStyle.GOLD;
                case RED -> CrimeCinematicTextures.SealStyle.CRIMSON;
                case GREY -> CrimeCinematicTextures.SealStyle.SLATE;
            };
            CrimeCinematicTextures.drawWaxSeal(g, seal, x + cardWidth - PAD - sealW, ty - 1, sealW, 1.0F);
        } else {
            CrimeSprites.chip(g, x + cardWidth - PAD - CrimeSprites.CHIP, ty, NameColors.rgb(band), true);
        }
        ScreenText.drawFitted(g, font, bandLine, tx, ty, Math.max(16, contentW - sealW - 6), bandCol);
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, heat, tx, ty, contentW, inkCol);
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, status, tx, ty, contentW,
                wanted ? (cinematic ? CrimeCinematicPalette.PARCHMENT_RED : PanelColours.onPanel(NameColors.RED_RGB))
                        : mutedCol);
        ty += LINE_PITCH;

        ScreenText.drawFitted(g, font, jail, tx, ty, contentW,
                jailTicks > 0 ? (cinematic ? CrimeCinematicPalette.PARCHMENT_AMBER : PanelColours.onPanel(JAIL))
                        : mutedCol);

        int alertCol = cinematic ? CrimeCinematicPalette.PARCHMENT_RED : PanelColours.onPanel(NameColors.RED_RGB);
        if (legal != null) {
            ty += LINE_PITCH;
            ScreenText.drawFitted(g, font, legal, tx, ty, contentW, alertCol);
        }
        if (held != null) {
            ty += LINE_PITCH;
            ScreenText.drawFitted(g, font, held, tx, ty, contentW, alertCol);
        }
    }
}
