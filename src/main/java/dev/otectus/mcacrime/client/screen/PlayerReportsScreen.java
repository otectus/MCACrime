package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.network.PlayerReportsS2CPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/** Read-only parchment ledger of the player's own accepted reports and canonical outcomes. */
public final class PlayerReportsScreen extends Screen {

    private static final int PANEL_W = 312;
    private static final int PANEL_H = 198;
    private final PlayerReportsS2CPacket packet;
    private final long openedNanos = System.nanoTime();
    private int page;

    public PlayerReportsScreen(PlayerReportsS2CPacket packet) {
        super(Component.translatable("gui.mcacrime.reports.title"));
        this.packet = packet;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    private int panelWidth() {
        return Math.min(CrimeGuiTheme.isCinematic() ? PANEL_W : 300, Math.max(180, width - 16));
    }

    private int panelHeight() {
        int reserve = CrimeGuiTheme.isCinematic() ? 32 : 12;
        return Math.min(CrimeGuiTheme.isCinematic() ? PANEL_H : 190, Math.max(140, height - reserve));
    }

    private int pageSize() {
        return Math.max(1, Math.min(8, (panelHeight() - 72) / 16));
    }

    @Override
    protected void init() {
        clearWidgets();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = panelWidth();
        int ph = panelHeight();
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 8, (height - ph) / 2 + (cinematic ? 6 : 0));
        int perPage = pageSize();
        page = Math.min(page, Math.max(0, Math.max(0, packet.reports().size() - 1) / perPage));

        int btnY = top + ph - 27;
        addRenderableWidget(themedBtn(left + pw / 2 - 40, btnY, 80, 19,
                Component.translatable("gui.done"), b -> onClose()));
        if (page > 0) {
            addRenderableWidget(themedBtn(left + 12, btnY, 20, 19, Component.literal("<"), b -> {
                page--;
                init();
            }));
        }
        if ((page + 1) * perPage < packet.reports().size()) {
            addRenderableWidget(themedBtn(left + pw - 32, btnY, 20, 19, Component.literal(">"), b -> {
                page++;
                init();
            }));
        }
    }

    private AbstractButton themedBtn(int x, int y, int w, int h, Component msg,
                                     java.util.function.Consumer<AbstractButton> onPress) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, w, h, msg, onPress::accept);
        }
        return Button.builder(msg, onPress::accept).bounds(x, y, w, h).build();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = panelWidth();
        int ph = panelHeight();
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 8, (height - ph) / 2 + (cinematic ? 6 : 0));

        float open = cinematic
                ? CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 160.0F,
                        CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion())
                : 1.0F;

        if (cinematic) {
            CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
            CrimeCinematicChrome.drawPanelFrame(graphics, left, top, pw, ph, open);
            CrimeCinematicChrome.drawHeaderBanner(graphics, font, left + pw / 2, top, pw - 28, title, open);
            CrimeCinematicChrome.drawParchmentCard(graphics, left + 10, top + 20, pw - 20, ph - 54, open);
            CrimeCinematicTextures.drawWaxSeal(graphics, CrimeCinematicTextures.SealStyle.GOLD,
                    left + pw - 28, top + 25, 13, open);
        } else {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            CrimeSprites.panel(graphics, left, top, pw, ph);
            ScreenText.drawFittedCentered(graphics, font, title, left + pw / 2, top + 10,
                    pw - 24, PanelColours.TEXT, false);
        }

        int ink = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : PanelColours.TEXT;
        if (packet.reports().isEmpty()) {
            ScreenText.drawWrappedCentered(graphics, font, Component.translatable("gui.mcacrime.reports.empty"),
                    left + pw / 2, top + 32, ph - 66, pw - 28, font.lineHeight + 2, ink, false);
        }
        int perPage = pageSize();
        int start = page * perPage;
        for (int i = 0; i < perPage && start + i < packet.reports().size(); i++) {
            var row = packet.reports().get(start + i);
            int y = top + (cinematic ? 32 : 30) + i * 16;
            if ((i & 1) == 0) {
                graphics.fill(left + 14, y - 2, left + pw - 14, y + 12,
                        cinematic ? 0x165A3E1A : 0x14000000);
            }
            Component status = Component.translatable("gui.mcacrime.report.status."
                    + row.status().name().toLowerCase(Locale.ROOT));
            ScreenText.drawFitted(graphics, font, row.suspectName(), left + 16, y, pw / 2 - 22, ink);
            ScreenText.drawFitted(graphics, font, status, left + pw / 2 + 4, y, pw / 2 - 24,
                    cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : PanelColours.TEXT);
        }
        if (packet.reports().size() > perPage) {
            int totalPages = (packet.reports().size() + perPage - 1) / perPage;
            Component pageText = Component.literal((page + 1) + "/" + totalPages);
            int maxPageW = Math.max(20, (pw / 2 - 40) - 38);
            ScreenText.drawFitted(graphics, font, pageText, left + 34, top + ph - 21, maxPageW,
                    cinematic ? CrimeCinematicPalette.TEXT_SECONDARY : PanelColours.TEXT_MUTED);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = panelWidth();
        int ph = panelHeight();
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 8, (height - ph) / 2 + (cinematic ? 6 : 0));
        int perPage = pageSize();
        int start = page * perPage;
        for (int i = 0; i < perPage && start + i < packet.reports().size(); i++) {
            var row = packet.reports().get(start + i);
            int y = top + (cinematic ? 32 : 30) + i * 16;
            if (mouseX >= left + 14 && mouseX < left + pw - 14 && mouseY >= y && mouseY < y + 12) {
                Component status = Component.translatable("gui.mcacrime.report.status."
                        + row.status().name().toLowerCase(Locale.ROOT));
                graphics.renderComponentTooltip(font, List.of(row.suspectName(), status), mouseX, mouseY);
                break;
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
