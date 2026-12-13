package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.network.PlayerReportsS2CPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Read-only view of the player's own accepted reports and canonical outcomes. */
public final class PlayerReportsScreen extends Screen {
    private static final int PANEL_W = 300;
    private static final int PANEL_H = 190;
    private final PlayerReportsS2CPacket packet;
    private int page;

    public PlayerReportsScreen(PlayerReportsS2CPacket packet) {
        super(Component.translatable("gui.mcacrime.reports.title"));
        this.packet = packet;
    }

    private int panelWidth() { return Math.min(PANEL_W, Math.max(1, width - 8)); }

    private int panelHeight() { return Math.min(PANEL_H, Math.max(1, height - 8)); }

    private int pageSize() { return Math.max(1, Math.min(8, (panelHeight() - 62) / 16)); }

    @Override protected void init() {
        clearWidgets();
        int left = (width - panelWidth()) / 2;
        int top = (height - panelHeight()) / 2;
        int perPage = pageSize();
        page = Math.min(page, Math.max(0, (packet.reports().size() - 1) / perPage));
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(left + panelWidth() / 2 - 40, top + panelHeight() - 27, 80, 20).build());
        if (page > 0) addRenderableWidget(Button.builder(Component.literal("<"), b -> { page--; init(); })
                .bounds(left + 10, top + panelHeight() - 27, 20, 20).build());
        if ((page + 1) * perPage < packet.reports().size())
            addRenderableWidget(Button.builder(Component.literal(">"), b -> { page++; init(); })
                    .bounds(left + panelWidth() - 30, top + panelHeight() - 27, 20, 20).build());
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int left = (width - panelWidth()) / 2;
        int top = (height - panelHeight()) / 2;
        CrimeSprites.panel(graphics, left, top, panelWidth(), panelHeight());
        ScreenText.drawFittedCentered(graphics, font, title, left + panelWidth() / 2, top + 10,
                panelWidth() - 24, PanelColours.TEXT, false);
        if (packet.reports().isEmpty()) {
            ScreenText.drawWrappedCentered(graphics, font, Component.translatable("gui.mcacrime.reports.empty"),
                    left + panelWidth() / 2, top + 28, panelHeight() - 60, panelWidth() - 24, font.lineHeight + 2,
                    PanelColours.TEXT, false);
        }
        List<Component> hoveredTooltip = null;
        int perPage = pageSize();
        int start = page * perPage;
        for (int i = 0; i < perPage && start + i < packet.reports().size(); i++) {
            var row = packet.reports().get(start + i);
            int y = top + 30 + i * 16;
            if ((i & 1) == 0) {
                graphics.fill(left + 10, y - 2, left + panelWidth() - 10, y + 12, 0x14000000);
            }
            Component status = Component.translatable("gui.mcacrime.report.status."
                    + row.status().name().toLowerCase(java.util.Locale.ROOT));
            ScreenText.drawFitted(graphics, font, row.suspectName(), left + 12, y, panelWidth() / 2 - 18, PanelColours.TEXT);
            ScreenText.drawFitted(graphics, font, status, left + panelWidth() / 2 + 5, y, panelWidth() / 2 - 17, PanelColours.TEXT);
            if (mouseX >= left + 12 && mouseX < left + panelWidth() - 12 && mouseY >= y && mouseY < y + 12) {
                hoveredTooltip = List.of(row.suspectName(), status);
            }
        }
        if (packet.reports().size() > perPage) {
            int totalPages = (packet.reports().size() + perPage - 1) / perPage;
            Component pageText = Component.literal((page + 1) + " / " + totalPages);
            ScreenText.drawFitted(graphics, font, pageText, left + 36, top + panelHeight() - 21,
                    70, PanelColours.TEXT_MUTED);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (hoveredTooltip != null) {
            graphics.renderComponentTooltip(font, hoveredTooltip, mouseX, mouseY);
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
