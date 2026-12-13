package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.ClientCaseRegistryData;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.network.CaseDetailS2CPacket;
import dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestCaseDetailC2SPacket;
import dev.otectus.mcacrime.network.RequestCaseRegistryPageC2SPacket;
import dev.otectus.mcacrime.network.UpdateNewsPreferenceC2SPacket;
import dev.otectus.mcacrime.news.CrimeNewsData;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Primary server-backed Case Registry screen for ordinary players, officers, and reporters (0.9.7).
 * Uses {@link ScreenText} bounded helpers strictly so all labels fit cleanly across locales.
 */
public final class CaseRegistryScreen extends Screen {

    private static final int ROW_H = 13;

    @Nullable
    private final Screen parent;
    private CaseAccessPolicy.Tab activeTab;
    private CaseAccessPolicy.Filter activeFilter = CaseAccessPolicy.Filter.ALL_ACTIVE;
    private String scopeKey;
    private String searchText = "";
    private int currentPage = 0;

    private int panelLeft;
    private int panelTop;
    private int panelW;
    private int panelH;
    private int listLeft;
    private int listTop;
    private int listW;
    private int rightLeft;
    private int rightW;

    private EditBox searchBox;
    private Button prevBtn;
    private Button nextBtn;
    private Button newsToggleBtn;
    private Button catReportsBtn;
    private Button catArrestsBtn;
    private Button catEscapesBtn;
    private Button catOutcomesBtn;

    private int seenSeq = -1;
    private int refreshCooldownTicks = 0;
    private int updatedBannerTicks = 0;
    private int pendingPageRequest = -1;
    @Nullable
    private UUID pendingDetailCaseId = null;

    public CaseRegistryScreen(@Nullable Screen parent) {
        this(parent, CaseAccessPolicy.Tab.VILLAGE_DOCKET, "");
    }

    public CaseRegistryScreen(@Nullable Screen parent,
                              @Nullable CaseAccessPolicy.Tab initialTab,
                              @Nullable String initialScope) {
        super(Component.translatable("gui.mcacrime.cases.title"));
        this.parent = parent;
        this.activeTab = initialTab == null ? CaseAccessPolicy.Tab.VILLAGE_DOCKET : initialTab;
        this.scopeKey = initialScope == null ? "" : initialScope;
    }

    @Override
    protected void init() {
        clearWidgets();
        panelW = Math.min(430, Math.max(300, width - 20));
        panelH = Math.min(256, Math.max(196, height - 24));
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;

        listLeft = panelLeft + 8;
        listW = (panelW - 24) * 52 / 100;
        rightLeft = listLeft + listW + 8;
        rightW = panelW - 16 - listW - 8;
        listTop = panelTop + 62;

        // Row 1: 4 tabs
        int tabW = Math.max(48, (panelW - 16 - 9) / 4);
        CaseAccessPolicy.Tab[] tabs = CaseAccessPolicy.Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            final CaseAccessPolicy.Tab tab = tabs[i];
            Button btn = Button.builder(
                    Component.translatable("gui.mcacrime.cases.tab." + tab.name().toLowerCase(Locale.ROOT)),
                    b -> switchTab(tab))
                    .bounds(panelLeft + 8 + i * (tabW + 3), panelTop + 20, tabW, 14)
                    .build();
            btn.active = tab != activeTab;
            addRenderableWidget(btn);
        }

        // Row 2: Search + filter chips
        int searchW = Math.max(76, Math.min(118, panelW / 4));
        searchBox = new EditBox(font, panelLeft + 8, panelTop + 37, searchW, 14,
                Component.translatable("gui.mcacrime.cases.search"));
        searchBox.setMaxLength(48);
        searchBox.setValue(searchText);
        addRenderableWidget(searchBox);

        CaseAccessPolicy.Filter[] filters = CaseAccessPolicy.Filter.values();
        int fx = panelLeft + 12 + searchW;
        int fw = Math.max(34, (panelLeft + panelW - 8 - fx - (filters.length - 1) * 2) / filters.length);
        for (int i = 0; i < filters.length; i++) {
            final CaseAccessPolicy.Filter f = filters[i];
            Button fbtn = Button.builder(
                    Component.translatable("gui.mcacrime.cases.filter." + f.name().toLowerCase(Locale.ROOT)),
                    b -> switchFilter(f))
                    .bounds(fx + i * (fw + 2), panelTop + 37, fw, 14)
                    .build();
            fbtn.active = f != activeFilter;
            addRenderableWidget(fbtn);
        }

        // Bottom bar: News controls + pagination + Legacy Dossier + Done
        int bottomY = panelTop + panelH - 24;
        newsToggleBtn = addRenderableWidget(Button.builder(Component.empty(), b -> toggleNewsEnabled())
                .bounds(panelLeft + 8, bottomY - 18, 62, 14).build());
        catReportsBtn = addRenderableWidget(Button.builder(
                Component.translatable("gui.mcacrime.cases.news_cat.reports"),
                b -> toggleCategory(CrimeNewsData.CAT_REPORTS))
                .bounds(panelLeft + 72, bottomY - 18, 16, 14).build());
        catReportsBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.reports.tip")));
        catArrestsBtn = addRenderableWidget(Button.builder(
                Component.translatable("gui.mcacrime.cases.news_cat.arrests"),
                b -> toggleCategory(CrimeNewsData.CAT_ARRESTS))
                .bounds(panelLeft + 90, bottomY - 18, 16, 14).build());
        catArrestsBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.arrests.tip")));
        catEscapesBtn = addRenderableWidget(Button.builder(
                Component.translatable("gui.mcacrime.cases.news_cat.escapes"),
                b -> toggleCategory(CrimeNewsData.CAT_ESCAPES))
                .bounds(panelLeft + 108, bottomY - 18, 16, 14).build());
        catEscapesBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.escapes.tip")));
        catOutcomesBtn = addRenderableWidget(Button.builder(
                Component.translatable("gui.mcacrime.cases.news_cat.outcomes"),
                b -> toggleCategory(CrimeNewsData.CAT_OUTCOMES))
                .bounds(panelLeft + 126, bottomY - 18, 16, 14).build());
        catOutcomesBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.outcomes.tip")));

        prevBtn = addRenderableWidget(Button.builder(Component.literal("<"), b -> requestPage(Math.max(0, currentPage - 1)))
                .bounds(panelLeft + 8, bottomY, 18, 16).build());
        nextBtn = addRenderableWidget(Button.builder(Component.literal(">"), b -> requestPage(currentPage + 1))
                .bounds(panelLeft + 28, bottomY, 18, 16).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.mcacrime.cases.dossier_btn"),
                b -> {
                    if (minecraft != null) {
                        minecraft.setScreen(new CaseDossierScreen(this));
                    }
                }).bounds(panelLeft + panelW - 134, bottomY, 68, 16).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(panelLeft + panelW - 62, bottomY, 54, 16).build());

        refreshControlStates();
        if (ClientCaseRegistryData.page() == null
                || ClientCaseRegistryData.page().tab() != activeTab) {
            requestPage(0);
        }
    }

    @Override
    public void tick() {
        searchBox.tick();
        if (refreshCooldownTicks > 0) {
            refreshCooldownTicks--;
        }
        if (updatedBannerTicks > 0) {
            updatedBannerTicks--;
        }
        String typed = searchBox.getValue();
        if (!typed.equals(searchText)) {
            searchText = typed;
            currentPage = 0;
            pendingPageRequest = 0;
        }
        if (ClientCaseRegistryData.invalidationPending() && refreshCooldownTicks == 0) {
            ClientCaseRegistryData.clearInvalidation();
            updatedBannerTicks = 40;
            if (pendingPageRequest < 0) {
                pendingPageRequest = currentPage;
            }
            UUID selected = ClientCaseRegistryData.selectedCaseId();
            if (selected != null && pendingDetailCaseId == null) {
                pendingDetailCaseId = selected;
            }
        }
        if (refreshCooldownTicks == 0 && (pendingPageRequest >= 0 || pendingDetailCaseId != null)) {
            boolean sent = false;
            if (pendingPageRequest >= 0) {
                int pageToSend = pendingPageRequest;
                pendingPageRequest = -1;
                sendPageRequest(pageToSend);
                sent = true;
            }
            if (pendingDetailCaseId != null) {
                UUID detailId = pendingDetailCaseId;
                pendingDetailCaseId = null;
                CrimeNetwork.CHANNEL.sendToServer(new RequestCaseDetailC2SPacket(detailId));
                sent = true;
            }
            if (sent) {
                refreshCooldownTicks = 6;
            }
        }
        if (seenSeq != ClientCaseRegistryData.seq()) {
            seenSeq = ClientCaseRegistryData.seq();
            refreshControlStates();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= listLeft && mouseX < listLeft + listW && mouseY >= listTop) {
            CaseRegistryPageS2CPacket page = ClientCaseRegistryData.page();
            if (page != null && !page.rows().isEmpty()) {
                int idx = (int) ((mouseY - listTop) / ROW_H);
                if (idx >= 0 && idx < page.rows().size()) {
                    CaseAccessPolicy.SummaryRow row = page.rows().get(idx);
                    ClientCaseRegistryData.selectCase(row.caseId());
                    pendingDetailCaseId = row.caseId();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == 257 || keyCode == 335) && searchBox.isFocused()) {
            searchText = searchBox.getValue();
            requestPage(0);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void switchTab(CaseAccessPolicy.Tab next) {
        activeTab = next;
        if (next == CaseAccessPolicy.Tab.JAILS_AND_HISTORY) {
            activeFilter = CaseAccessPolicy.Filter.RESOLVED;
        } else if (activeFilter == CaseAccessPolicy.Filter.RESOLVED) {
            activeFilter = CaseAccessPolicy.Filter.ALL_ACTIVE;
        }
        requestPage(0);
        init();
    }

    private void switchFilter(CaseAccessPolicy.Filter next) {
        activeFilter = next;
        requestPage(0);
        init();
    }

    private void requestPage(int page) {
        currentPage = Math.max(0, page);
        pendingPageRequest = currentPage;
    }

    private void sendPageRequest(int page) {
        currentPage = Math.max(0, page);
        CrimeNetwork.CHANNEL.sendToServer(new RequestCaseRegistryPageC2SPacket(
                activeTab, activeFilter, scopeKey, searchText, currentPage));
    }

    private void toggleNewsEnabled() {
        boolean next = !ClientCaseRegistryData.newsEnabled();
        int mask = ClientCaseRegistryData.newsCategoryMask();
        CrimeNetwork.CHANNEL.sendToServer(new UpdateNewsPreferenceC2SPacket(next, mask));
        requestPage(currentPage);
    }

    private void toggleCategory(int bit) {
        int cur = ClientCaseRegistryData.newsCategoryMask();
        int next = cur ^ bit;
        CrimeNetwork.CHANNEL.sendToServer(new UpdateNewsPreferenceC2SPacket(ClientCaseRegistryData.newsEnabled(), next));
        requestPage(currentPage);
    }

    private void refreshControlStates() {
        CaseRegistryPageS2CPacket page = ClientCaseRegistryData.page();
        if (page != null) {
            currentPage = page.page();
            if (!page.scopeKey().isEmpty() && scopeKey.isEmpty()) {
                scopeKey = page.scopeKey();
            }
            if (prevBtn != null) {
                prevBtn.active = page.page() > 0;
            }
            if (nextBtn != null) {
                nextBtn.active = page.page() + 1 < page.totalPages();
            }
        }
        boolean newsOn = ClientCaseRegistryData.newsEnabled();
        if (newsToggleBtn != null) {
            newsToggleBtn.setMessage(Component.translatable(newsOn
                    ? "gui.mcacrime.cases.news_toggle.on" : "gui.mcacrime.cases.news_toggle.off"));
        }
        int mask = ClientCaseRegistryData.newsCategoryMask();
        updateCategoryLabel(catReportsBtn, "reports", (mask & CrimeNewsData.CAT_REPORTS) != 0);
        updateCategoryLabel(catArrestsBtn, "arrests", (mask & CrimeNewsData.CAT_ARRESTS) != 0);
        updateCategoryLabel(catEscapesBtn, "escapes", (mask & CrimeNewsData.CAT_ESCAPES) != 0);
        updateCategoryLabel(catOutcomesBtn, "outcomes", (mask & CrimeNewsData.CAT_OUTCOMES) != 0);
    }

    private void updateCategoryLabel(@Nullable Button btn, String name, boolean on) {
        if (btn != null) {
            Component label = Component.translatable("gui.mcacrime.cases.news_cat." + name);
            btn.setMessage(on ? label : Component.literal(label.getString().toLowerCase(Locale.ROOT)));
            btn.setAlpha(on ? 1.0F : 0.55F);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        renderPanelContents(graphics, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderPanelContents(GuiGraphics graphics, int mouseX, int mouseY) {
        CrimeSprites.panel(graphics, panelLeft, panelTop, panelW, panelH);
        CaseRegistryPageS2CPacket page = ClientCaseRegistryData.page();
        String placeTitle = page == null || page.jurisdictionLabel().isEmpty()
                ? title.getString() : title.getString() + " — " + page.jurisdictionLabel();
        ScreenText.drawFitted(graphics, font, Component.literal(placeTitle),
                panelLeft + 8, panelTop + 8, panelW - 80, PanelColours.TEXT);
        if (updatedBannerTicks > 0) {
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.updated"),
                    panelLeft + panelW - 68, panelTop + 8, 60, PanelColours.onPanel(0x55FF55));
        }

        // Pane frames
        int paneH = panelH - 108;
        graphics.fill(listLeft - 2, listTop - 2, listLeft + listW + 2, listTop + paneH, 0x22000000);
        graphics.fill(rightLeft - 2, listTop - 2, rightLeft + rightW + 2, listTop + paneH, 0x22000000);

        if (page == null) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.loading"),
                    listLeft + 4, listTop + 6, listW - 8, paneH - 12, 11, PanelColours.TEXT_MUTED, false);
        } else if (page.rows().isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.empty"),
                    listLeft + 4, listTop + 6, listW - 8, paneH - 12, 11, PanelColours.TEXT_MUTED, false);
        } else {
            UUID selected = ClientCaseRegistryData.selectedCaseId();
            int maxRows = Math.min(page.rows().size(), Math.max(1, paneH / ROW_H));
            for (int i = 0; i < maxRows; i++) {
                CaseAccessPolicy.SummaryRow row = page.rows().get(i);
                int ry = listTop + i * ROW_H;
                boolean isSel = selected != null && selected.equals(row.caseId());
                boolean hovered = mouseX >= listLeft && mouseX < listLeft + listW && mouseY >= ry && mouseY < ry + ROW_H;
                if (isSel) {
                    graphics.fill(listLeft, ry, listLeft + listW, ry + ROW_H - 1, 0x44336699);
                } else if (hovered) {
                    graphics.fill(listLeft, ry, listLeft + listW, ry + ROW_H - 1, 0x22FFFFFF);
                }
                String suspect = row.suspectDisplay().isEmpty() ? "?" : row.suspectDisplay();
                String numPrefix = row.caseNumber() > 0 ? "#" + row.caseNumber() + " " : "";
                Component leftLabel = Component.literal(numPrefix)
                        .append(Component.translatable(crimeKey(row.crimeType())))
                        .append(" · " + suspect);
                ScreenText.drawFitted(graphics, font, leftLabel, listLeft + 3, ry + 2,
                        listW - 58, PanelColours.TEXT);
                Component badge = Component.translatable("gui.mcacrime.resolution."
                        + row.resolution().name().toLowerCase(Locale.ROOT));
                ScreenText.drawFitted(graphics, font, badge, listLeft + listW - 52, ry + 2, 50,
                        PanelColours.onPanel(PanelColours.resolution(row.resolution())));
            }
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.page",
                            page.page() + 1, page.totalPages(), page.totalVisible()),
                    panelLeft + 52, panelTop + panelH - 20, 96, PanelColours.TEXT_MUTED);
        }

        renderRightPane(graphics, page, rightLeft + 4, listTop + 4, rightW - 8, paneH - 8);
    }

    private void renderRightPane(GuiGraphics graphics, @Nullable CaseRegistryPageS2CPacket page,
                                 int x, int y, int w, int h) {
        int curY = y;
        if (activeTab == CaseAccessPolicy.Tab.JAILS_AND_HISTORY && page != null) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.jails_header",
                            page.jurisdictionLabel().isEmpty() ? "-" : page.jurisdictionLabel()),
                    x, curY, w, PanelColours.TEXT);
            curY += 11;
            if (page.jails().isEmpty()) {
                ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.no_jails"),
                        x, curY, w, PanelColours.TEXT_MUTED);
                curY += 12;
            } else {
                for (CaseAccessPolicy.PublicJailView jail : page.jails().stream().limit(3).toList()) {
                    ScreenText.drawFitted(graphics, font,
                            Component.translatable("gui.mcacrime.cases.jail_entry",
                                    jail.name(), jail.occupiedCells(), jail.totalCells(),
                                    jail.entranceX(), jail.entranceY(), jail.entranceZ(), jail.directionKey()),
                            x, curY, w, PanelColours.onPanel(0x66CCFF));
                    curY += 11;
                }
                curY += 4;
            }
        }

        CaseDetailS2CPacket detailPkt = ClientCaseRegistryData.detail();
        UUID selected = ClientCaseRegistryData.selectedCaseId();
        if (selected == null || detailPkt == null || !selected.equals(detailPkt.caseId())) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.select_hint"),
                    x, curY, w, Math.max(20, y + h - curY), 11, PanelColours.TEXT_MUTED, false);
            return;
        }
        if (!detailPkt.available() || detailPkt.detail() == null) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.unavailable"),
                    x, curY, w, Math.max(20, y + h - curY), 11, PanelColours.onPanel(0xFF6666), false);
            return;
        }
        CaseAccessPolicy.DetailView d = detailPkt.detail();
        String caseNumStr = d.caseNumber() > 0 ? Integer.toString(d.caseNumber()) : d.caseId().toString().substring(0, 6);
        ScreenText.drawFitted(graphics, font,
                Component.translatable("gui.mcacrime.cases.header_case",
                        caseNumStr, Component.translatable(crimeKey(d.crimeType())), d.jurisdictionLabel()),
                x, curY, w, PanelColours.TEXT);
        curY += 12;

        Component attrComp = d.suspectDisplay().isEmpty()
                ? Component.translatable("gui.mcacrime.cases.attr.unidentified")
                : Component.translatable("gui.mcacrime.cases.attr." + d.attributionKey(), d.suspectDisplay());
        ScreenText.drawFitted(graphics, font, attrComp, x, curY, w, PanelColours.TEXT_MUTED);
        curY += 11;

        Component victimComp = d.victimDisplay().isEmpty()
                ? Component.translatable("gui.mcacrime.cases.victim.anonymous")
                : Component.translatable("gui.mcacrime.cases.victim", d.victimDisplay());
        ScreenText.drawFitted(graphics, font, victimComp, x, curY, w, PanelColours.TEXT_MUTED);
        curY += 11;

        long day = d.committedAt() / 24000L + 1L;
        if (!d.landmarkHint().isEmpty()) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.landmark", d.landmarkHint(), day),
                    x, curY, w, PanelColours.TEXT_MUTED);
            curY += 11;
        }

        Component custodyComp;
        if ("imprisoned".equals(d.custodyStatusKey())) {
            Component fac = d.facilityName().isEmpty()
                    ? Component.translatable("gui.mcacrime.cases.cell_generic")
                    : Component.literal(d.facilityName());
            custodyComp = d.remainingJailTicks() > 0
                    ? Component.translatable("gui.mcacrime.cases.custody.imprisoned.term",
                    fac, TickFormat.compact(d.remainingJailTicks()))
                    : Component.translatable("gui.mcacrime.cases.custody.imprisoned", fac);
        } else if ("settled".equals(d.custodyStatusKey())) {
            custodyComp = Component.translatable("gui.mcacrime.cases.custody.settled",
                    Component.translatable("gui.mcacrime.resolution." + d.resolution().name().toLowerCase(Locale.ROOT)));
        } else {
            custodyComp = Component.translatable("gui.mcacrime.cases.custody." + d.custodyStatusKey());
        }
        ScreenText.drawFitted(graphics, font, custodyComp, x, curY, w,
                PanelColours.onPanel(PanelColours.resolution(d.resolution())));
        curY += 11;

        if (d.hasWarrant()) {
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.warrant_active"),
                    x, curY, w, PanelColours.onPanel(0xFF7755));
            curY += 11;
        }
        if (d.fineAmount() > 0L) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.fine", d.fineText()),
                    x, curY, w, PanelColours.TEXT_MUTED);
            curY += 11;
        }
        if (!d.ownStatement().isEmpty() && curY + 12 < y + h) {
            curY += 10 * Math.max(1, ScreenText.drawWrapped(graphics, font,
                    Component.translatable("gui.mcacrime.cases.statement", d.ownStatement()),
                    x, curY, w, Math.max(12, y + h - curY), 10, PanelColours.onPanel(0xAADDFF), false)) + 2;
        }
        if (!d.ownEvidenceLines().isEmpty() && curY + 11 < y + h) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.evidence",
                            d.ownEvidenceLines().size(), String.join("; ", d.ownEvidenceLines())),
                    x, curY, w, PanelColours.TEXT_DISABLED);
        }
    }

    private static String crimeKey(ResourceLocation type) {
        return "crime." + type.getNamespace() + "." + type.getPath();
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
}
