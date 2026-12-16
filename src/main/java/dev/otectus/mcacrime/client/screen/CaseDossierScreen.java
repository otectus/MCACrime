package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientCaseData;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.screen.widget.CrimeRowList;
import dev.otectus.mcacrime.client.screen.widget.CrimeRowWidget;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.network.CaseLedgerS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestCaseLedgerC2SPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Locale;

/**
 * The player's own criminal dossier screen: CINEMATIC parchment ledger by default, with VANILLA
 * fallback preserved cleanly.
 */
public final class CaseDossierScreen extends Screen {

    private static final int VANILLA_W = 260;
    private static final int ROW_H = 22;
    private static final int VANILLA_HEADER_H = 46;
    private static final int FOOTER_H = 30;
    private static final int LIST_INSET = 6;
    private static final int VISIBLE_ROWS = 9;

    private final Screen parent;
    private final long openedNanos = System.nanoTime();

    private int panelW;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private CrimeRowList list;
    private int lastRevision = -1;

    public CaseDossierScreen(Screen parent) {
        super(Component.translatable("gui.mcacrime.dossier.title"));
        this.parent = parent;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    @Override
    protected void init() {
        CrimeNetwork.CHANNEL.sendToServer(new RequestCaseLedgerC2SPacket());
        boolean cinematic = CrimeGuiTheme.isCinematic();
        panelW = cinematic ? Math.min(340, Math.max(256, width - 28)) : VANILLA_W;
        int headerH = cinematic ? 64 : VANILLA_HEADER_H;
        int topReserve = cinematic ? 28 : 16;

        panelHeight = Math.min(headerH + VISIBLE_ROWS * ROW_H + FOOTER_H,
                Math.max(150, height - topReserve - 12));
        panelLeft = (width - panelW) / 2;
        panelTop = Math.max(topReserve, (height - panelHeight) / 2 + (cinematic ? 6 : 0));

        int listTop = panelTop + headerH;
        int listHeight = panelHeight - headerH - FOOTER_H;
        int inset = cinematic ? 12 : LIST_INSET;

        list = new CrimeRowList(minecraft, panelLeft + inset, listTop, listTop + listHeight,
                panelW - 2 * inset, ROW_H);
        lastRevision = -1;
        rebuildRows();

        addRenderableWidget(list);
        if (cinematic) {
            addRenderableWidget(new CinematicActionButton(
                    panelLeft + 12, panelTop + panelHeight - 25, panelW - 24, 18,
                    CommonComponents.GUI_BACK, b -> onClose()));
        } else {
            addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                    .bounds(panelLeft + 6, panelTop + panelHeight - 24, panelW - 12, 20).build());
        }
    }

    @Override
    public void tick() {
        if (ClientCaseData.revision() != lastRevision) {
            rebuildRows();
        }
    }

    private void rebuildRows() {
        lastRevision = ClientCaseData.revision();
        list.clearRows();

        List<CaseLedgerS2CPacket.Row> rows = ClientCaseData.rows();
        if (rows.isEmpty()) {
            list.addRow(new CrimeRowWidget(
                    Component.translatable(ClientCaseData.received()
                            ? "gui.mcacrime.dossier.clean" : "gui.mcacrime.dossier.loading"),
                    0xAAAAAA, Component.empty(), PanelColours.TEXT_MUTED, false, null));
            return;
        }
        for (CaseLedgerS2CPacket.Row row : rows) {
            list.addRow(caseRow(row));
        }
    }

    private CrimeRowWidget caseRow(CaseLedgerS2CPacket.Row row) {
        boolean open = row.resolution() == Resolution.UNRESOLVED || row.resolution() == Resolution.ESCAPED;
        int resolutionRgb = PanelColours.resolution(row.resolution());

        CrimeRowWidget widget = new CrimeRowWidget(
                Component.translatable(crimeKey(row)),
                resolutionRgb,
                Component.translatable(resolutionKey(row.resolution())),
                open ? PanelColours.onPanel(resolutionRgb) : PanelColours.TEXT_DISABLED,
                open,
                null);
        widget.setTooltip(Tooltip.create(describe(row), Component.translatable(crimeKey(row))));
        return widget;
    }

    private static Component describe(CaseLedgerS2CPacket.Row row) {
        MutableComponent body = Component.translatable(crimeKey(row));
        body.append("\n").append(Component.translatable(resolutionKey(row.resolution()))
                .withStyle(s -> s.withColor(PanelColours.resolution(row.resolution()))));
        body.append("\n").append(Component.translatable(row.witnessed()
                        ? "gui.mcacrime.dossier.witnessed" : "gui.mcacrime.dossier.unwitnessed")
                .withStyle(s -> s.withColor(0xD0C5B4)));
        if (!row.community().isEmpty()) {
            body.append("\n").append(Component.translatable("gui.mcacrime.dossier.community", row.community())
                    .withStyle(s -> s.withColor(0xFFD8C3A5)));
        }
        if (row.fine() > 0L) {
            body.append("\n").append(Component.translatable("gui.mcacrime.dossier.fine", row.fineText())
                    .withStyle(s -> s.withColor(0xEDD082)));
        }
        return body;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!CrimeGuiTheme.isCinematic()) {
            renderVanilla(graphics, mouseX, mouseY, partialTick);
            return;
        }
        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 160.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop, panelW, panelHeight, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, panelLeft + panelW / 2, panelTop,
                panelW - 32, title, open);

        int cardX = panelLeft + 12;
        int cardY = panelTop + 18;
        int cardW = panelW - 24;
        CrimeCinematicChrome.drawParchmentCard(graphics, cardX, cardY, cardW, 40, open);

        int openCount = ClientCaseData.totalOpen();
        CrimeCinematicTextures.drawWaxSeal(graphics,
                openCount > 0 ? CrimeCinematicTextures.SealStyle.CRIMSON : CrimeCinematicTextures.SealStyle.SLATE,
                cardX + cardW - 21, cardY + 7, 14, open);

        int maxLineW = cardW - 32;
        int dueWidth = 0;
        if (ClientCaseData.totalDue() > 0L) {
            Component due = Component.translatable("gui.mcacrime.dossier.due", ClientCaseData.totalDueText());
            FormattedCharSequence fittedDue = ScreenText.fit(font, due, maxLineW * 2 / 3);
            dueWidth = font.width(fittedDue);
            graphics.drawString(font, fittedDue, cardX + cardW - 26 - dueWidth, cardY + 9,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_AMBER, open), false);
        }
        int openMaxW = dueWidth > 0 ? Math.max(0, maxLineW - dueWidth - 6) : maxLineW;
        ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.dossier.open", openCount)
                        .copy().withStyle(s -> s.withBold(true)),
                cardX + 8, cardY + 9, openMaxW,
                openCount > 0 ? CrimeCinematicPalette.PARCHMENT_RED : CrimeCinematicPalette.PARCHMENT_GREEN, false);
        ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.dossier.columns"),
                cardX + 8, cardY + 23, cardW - 16, CrimeCinematicPalette.PARCHMENT_INK_MUTED, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderVanilla(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        CrimeSprites.panel(graphics, panelLeft, panelTop, VANILLA_W, panelHeight);
        int maxLineW = VANILLA_W - 16;
        ScreenText.drawFitted(graphics, font, title, panelLeft + 8, panelTop + 8, maxLineW, PanelColours.TEXT);

        int dueWidth = 0;
        if (ClientCaseData.totalDue() > 0L) {
            Component due = Component.translatable("gui.mcacrime.dossier.due", ClientCaseData.totalDueText());
            FormattedCharSequence fittedDue = ScreenText.fit(font, due, maxLineW * 2 / 3);
            dueWidth = font.width(fittedDue);
            graphics.drawString(font, fittedDue, panelLeft + VANILLA_W - 8 - dueWidth, panelTop + 22,
                    PanelColours.TEXT_MUTED, false);
        }
        int openMaxW = dueWidth > 0 ? Math.max(0, maxLineW - dueWidth - 6) : maxLineW;
        int openCount = ClientCaseData.totalOpen();
        ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.dossier.open", openCount),
                panelLeft + 8, panelTop + 22, openMaxW,
                openCount > 0 ? PanelColours.onPanel(0xFF5555) : PanelColours.TEXT_MUTED);
        ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.dossier.columns"),
                panelLeft + 8, panelTop + 34, maxLineW, PanelColours.TEXT_DISABLED);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private static String crimeKey(CaseLedgerS2CPacket.Row row) {
        return "crime." + row.crimeType().getNamespace() + "." + row.crimeType().getPath();
    }

    private static String resolutionKey(Resolution resolution) {
        return "gui.mcacrime.resolution." + resolution.name().toLowerCase(Locale.ROOT);
    }
}
