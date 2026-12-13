package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.ReportMenuS2CPacket;
import dev.otectus.mcacrime.network.SubmitPlayerReportC2SPacket;
import dev.otectus.mcacrime.report.PlayerCrimeReportService;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/** Compact two-step picker: choose one server-offered account, then press Report. */
public final class PlayerReportScreen extends Screen {
    private static final int PANEL_W = 300;
    private static final int PANEL_H = 190;
    private final ReportMenuS2CPacket packet;
    private final Screen parent;
    private int page;
    private int selected = -1;
    @Nullable
    private Component hoveredFooter;

    public PlayerReportScreen(ReportMenuS2CPacket packet, Screen parent) {
        super(Component.translatable("gui.mcacrime.report.title"));
        this.packet = packet;
        this.parent = parent;
    }

    private int panelWidth() { return Math.min(PANEL_W, Math.max(1, width - 8)); }

    private int panelHeight() { return Math.min(PANEL_H, Math.max(1, height - 8)); }

    private int pageSize() { return Math.max(1, Math.min(5, (panelHeight() - 70) / 23)); }

    @Override protected void init() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        int left = (width - panelWidth()) / 2;
        int top = (height - panelHeight()) / 2;
        List<PlayerCrimeReportService.Choice> rows = packet.menu().choices();
        int perPage = pageSize();
        page = Math.min(page, Math.max(0, (rows.size() - 1) / perPage));
        int start = page * perPage;
        for (int slot = 0; slot < perPage && start + slot < rows.size(); slot++) {
            int index = start + slot;
            var row = rows.get(index);
            Component base = Component.empty().append(row.suspectName()).append(" — ")
                    .append(Component.translatable(crimeKey(row)));
            Component label = index == selected
                    ? Component.literal("> ").append(base).append(" <") : base;
            addRenderableWidget(Button.builder(label, button -> { selected = index; rebuild(); })
                    .bounds(left + 10, top + 30 + slot * 23, panelWidth() - 20, 20).build());
        }
        int buttonWidth = Math.max(1, Math.min(90, (panelWidth() - 72) / 2));
        Button report = Button.builder(Component.translatable("gui.mcacrime.report.submit"), b -> submit())
                .bounds(left + panelWidth() / 2 - buttonWidth - 4, top + panelHeight() - 27, buttonWidth, 20).build();
        report.active = selected >= 0 && selected < rows.size();
        addRenderableWidget(report);
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(left + panelWidth() / 2 + 4, top + panelHeight() - 27, buttonWidth, 20).build());
        if (page > 0) addRenderableWidget(Button.builder(Component.literal("<"), b -> { page--; selected = -1; rebuild(); })
                .bounds(left + 10, top + panelHeight() - 27, 20, 20).build());
        if ((page + 1) * perPage < rows.size()) addRenderableWidget(Button.builder(Component.literal(">"), b -> { page++; selected = -1; rebuild(); })
                .bounds(left + panelWidth() - 30, top + panelHeight() - 27, 20, 20).build());
    }

    private void submit() {
        if (selected < 0 || selected >= packet.menu().choices().size()) return;
        CrimeNetwork.sendToServer(new SubmitPlayerReportC2SPacket(UUID.randomUUID(),
                packet.menu().id(), packet.menu().revision(), packet.menu().responderId(),
                packet.menu().choices().get(selected).evidenceId()));
        if (minecraft != null) minecraft.setScreen(null);
    }

    /**
     * The panel, its title and the selected account's place and age.
     *
     * <p>Drawn from {@code renderBackground} rather than from {@code render}: 1.21.1's
     * {@code Screen.render} calls {@code renderBackground} itself, so chrome drawn in {@code render}
     * before {@code super.render} would be painted over by the blur and the menu background.
     */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        hoveredFooter = null;
        int left = (width - panelWidth()) / 2;
        int top = (height - panelHeight()) / 2;
        CrimeSprites.panel(graphics, left, top, panelWidth(), panelHeight());
        ScreenText.drawFittedCentered(graphics, font, title, left + panelWidth() / 2, top + 10,
                panelWidth() - 24, PanelColours.TEXT, false);
        if (packet.menu().choices().isEmpty()) {
            String key = packet.menu().emptyReasonKey();
            Component empty = Component.translatable(
                    key == null || key.isEmpty() ? "mcacrime.report.empty" : key);
            ScreenText.drawWrappedCentered(graphics, font, empty, left + panelWidth() / 2,
                    top + 28, panelHeight() - 60, panelWidth() - 24, font.lineHeight + 2, PanelColours.TEXT, false);
        } else if (selected >= 0 && selected < packet.menu().choices().size()) {
            var row = packet.menu().choices().get(selected);
            int footerY = top + panelHeight() - 40;
            int half = panelWidth() / 2;
            boolean areaTruncated = ScreenText.drawFitted(graphics, font, row.area(),
                    left + 12, footerY, half - 20, PanelColours.TEXT);
            Component age = Component.translatable("gui.mcacrime.report.age",
                    TickFormat.compact(Math.max(0L, packet.menu().issuedAt() - row.occurredAt())));
            boolean ageTruncated = ScreenText.drawFitted(graphics, font, age,
                    left + half, footerY, half - 12, PanelColours.TEXT);
            if (mouseY >= footerY && mouseY < footerY + font.lineHeight) {
                if (areaTruncated && mouseX >= left + 12 && mouseX < left + half - 8) {
                    hoveredFooter = row.area();
                } else if (ageTruncated && mouseX >= left + half && mouseX < left + panelWidth() - 12) {
                    hoveredFooter = age;
                }
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (hoveredFooter != null) {
            graphics.renderTooltip(font, font.split(hoveredFooter, 220), mouseX, mouseY);
        }
    }

    private static String crimeKey(PlayerCrimeReportService.Choice row) {
        return "crime." + row.incidentType().getNamespace() + "." + row.incidentType().getPath();
    }

    @Override public void onClose() { if (minecraft != null) minecraft.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
}
