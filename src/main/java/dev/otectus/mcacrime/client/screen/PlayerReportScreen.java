package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.ReportMenuS2CPacket;
import dev.otectus.mcacrime.network.SubmitPlayerReportC2SPacket;
import dev.otectus.mcacrime.report.PlayerCrimeReportService;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.UUID;

/**
 * Crime report filing screen: parchment declaration & evidence selection in CINEMATIC mode, with
 * VANILLA fallback preserved.
 */
public final class PlayerReportScreen extends Screen {

    private static final int PANEL_W = 316;
    private static final int PANEL_H = 204;
    private final ReportMenuS2CPacket packet;
    private final Screen parent;
    private final long openedNanos = System.nanoTime();
    private int page;
    private int selected = -1;

    public PlayerReportScreen(ReportMenuS2CPacket packet, Screen parent) {
        super(Component.translatable("gui.mcacrime.report.title"));
        this.packet = packet;
        this.parent = parent;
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
        return Math.max(1, Math.min(5, (panelHeight() - 78) / 23));
    }

    @Override
    protected void init() {
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int pw = panelWidth();
        int ph = panelHeight();
        int left = (width - pw) / 2;
        int top = Math.max(cinematic ? 26 : 8, (height - ph) / 2 + (cinematic ? 6 : 0));

        List<PlayerCrimeReportService.Choice> rows = packet.menu().choices();
        int perPage = pageSize();
        page = Math.min(page, Math.max(0, Math.max(0, rows.size() - 1) / perPage));
        int start = page * perPage;
        int listTop = top + (cinematic ? 34 : 30);

        for (int slot = 0; slot < perPage && start + slot < rows.size(); slot++) {
            int index = start + slot;
            var row = rows.get(index);
            Component base = Component.empty().append(row.suspectName()).append(" \u2014 ")
                    .append(Component.translatable(crimeKey(row)));
            Component label = index == selected
                    ? Component.literal("> ").append(base).append(" <") : base;
            AbstractButton b = themedBtn(left + 12, listTop + slot * 23, pw - 24, 20, label,
                    cinematic && index == selected ? CinematicActionButton.Variant.TAB
                            : CinematicActionButton.Variant.STANDARD,
                    CrimeCinematicTextures.Icon.QUILL, btn -> {
                        selected = index;
                        rebuild();
                    });
            if (b instanceof CinematicActionButton cb) {
                cb.setTabSelected(index == selected);
            }
            addRenderableWidget(b);
        }

        int btnY = top + ph - 27;
        int buttonWidth = Math.max(44, Math.min(92, (pw - 82) / 2));
        AbstractButton report = themedBtn(left + pw / 2 - buttonWidth - 4, btnY, buttonWidth, 19,
                Component.translatable("gui.mcacrime.report.submit"),
                CinematicActionButton.Variant.STANDARD, CrimeCinematicTextures.Icon.SEAL, b -> submit());
        report.active = selected >= 0 && selected < rows.size();
        addRenderableWidget(report);

        addRenderableWidget(themedBtn(left + pw / 2 + 4, btnY, buttonWidth, 19,
                Component.translatable("gui.cancel"), CinematicActionButton.Variant.STANDARD, null, b -> onClose()));

        if (page > 0) {
            addRenderableWidget(themedBtn(left + 12, btnY, 20, 19, Component.literal("<"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        page--;
                        selected = -1;
                        rebuild();
                    }));
        }
        if ((page + 1) * perPage < rows.size()) {
            addRenderableWidget(themedBtn(left + pw - 32, btnY, 20, 19, Component.literal(">"),
                    CinematicActionButton.Variant.STANDARD, null, b -> {
                        page++;
                        selected = -1;
                        rebuild();
                    }));
        }
    }

    private AbstractButton themedBtn(int x, int y, int w, int h, Component msg,
                                     CinematicActionButton.Variant variant,
                                     CrimeCinematicTextures.Icon icon,
                                     java.util.function.Consumer<AbstractButton> onPress) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, w, h, msg, variant, icon, onPress::accept);
        }
        return Button.builder(msg, onPress::accept).bounds(x, y, w, h).build();
    }

    private void submit() {
        if (selected < 0 || selected >= packet.menu().choices().size()) {
            return;
        }
        CrimeNetwork.sendToServer(new SubmitPlayerReportC2SPacket(UUID.randomUUID(),
                packet.menu().id(), packet.menu().revision(), packet.menu().responderId(),
                packet.menu().choices().get(selected).evidenceId()));
        if (minecraft != null) {
            minecraft.setScreen(null);
            KeyMapping.releaseAll();
        }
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
        } else {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            CrimeSprites.panel(graphics, left, top, pw, ph);
            ScreenText.drawFittedCentered(graphics, font, title, left + pw / 2, top + 10,
                    pw - 24, PanelColours.TEXT, false);
        }

        int primaryInk = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : PanelColours.TEXT;
        int mutedInk = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : PanelColours.TEXT_MUTED;
        if (packet.menu().choices().isEmpty()) {
            String key = packet.menu().emptyReasonKey();
            Component empty = Component.translatable(
                    key == null || key.isEmpty() ? "mcacrime.report.empty" : key);
            ScreenText.drawWrappedCentered(graphics, font, empty, left + pw / 2,
                    top + 32, ph - 66, pw - 28, font.lineHeight + 2, primaryInk, false);
        } else if (selected >= 0 && selected < packet.menu().choices().size()) {
            var row = packet.menu().choices().get(selected);
            int footerY = top + ph - 46;
            int half = pw / 2;
            ScreenText.drawFitted(graphics, font, row.area(), left + 16, footerY, half - 22, primaryInk);
            Component age = Component.translatable("gui.mcacrime.report.age",
                    TickFormat.compact(Math.max(0L, packet.menu().issuedAt() - row.occurredAt())));
            ScreenText.drawFitted(graphics, font, age, left + half, footerY, half - 16, mutedInk);
        }

        int perPage = pageSize();
        if (packet.menu().choices().size() > perPage) {
            int totalPages = (packet.menu().choices().size() + perPage - 1) / perPage;
            ScreenText.drawFitted(graphics, font, Component.literal((page + 1) + "/" + totalPages),
                    left + 35, top + ph - 21, 30,
                    cinematic ? CrimeCinematicPalette.TEXT_SECONDARY : PanelColours.TEXT_MUTED, false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (selected >= 0 && selected < packet.menu().choices().size()) {
            boolean cinematic = CrimeGuiTheme.isCinematic();
            int pw = panelWidth();
            int ph = panelHeight();
            int left = (width - pw) / 2;
            int top = Math.max(cinematic ? 26 : 8, (height - ph) / 2 + (cinematic ? 6 : 0));
            int footerY = top + ph - 46;
            int half = pw / 2;
            var row = packet.menu().choices().get(selected);
            if (mouseY >= footerY && mouseY < footerY + font.lineHeight) {
                Component hoveredFooter = null;
                if (font.width(row.area()) > half - 22 && mouseX >= left + 16 && mouseX < left + half - 6) {
                    hoveredFooter = row.area();
                } else {
                    Component age = Component.translatable("gui.mcacrime.report.age",
                            TickFormat.compact(Math.max(0L, packet.menu().issuedAt() - row.occurredAt())));
                    if (font.width(age) > half - 16 && mouseX >= left + half && mouseX < left + pw - 16) {
                        hoveredFooter = age;
                    }
                }
                if (hoveredFooter != null) {
                    graphics.renderTooltip(font, font.split(hoveredFooter, 220), mouseX, mouseY);
                }
            }
        }
    }

    private static String crimeKey(PlayerCrimeReportService.Choice row) {
        return "crime." + row.incidentType().getNamespace() + "." + row.incidentType().getPath();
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
    public boolean isPauseScreen() {
        return false;
    }
}
