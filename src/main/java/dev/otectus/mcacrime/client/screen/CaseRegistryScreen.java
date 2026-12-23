package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.civic.VillageSecurityView;
import dev.otectus.mcacrime.client.ClientCaseRegistryData;
import dev.otectus.mcacrime.client.ClientVillageSecurityData;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.network.CaseDetailS2CPacket;
import dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestCaseDetailC2SPacket;
import dev.otectus.mcacrime.network.RequestCaseRegistryPageC2SPacket;
import dev.otectus.mcacrime.network.RequestVillageSecurityC2SPacket;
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
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Primary server-backed Case Registry screen: CINEMATIC legal ledger & parchment dossier by default,
 * with VANILLA fallback preserved.
 */
public final class CaseRegistryScreen extends Screen {

    private static final int ROW_H = 15;

    @Nullable
    private final Screen parent;
    private CaseAccessPolicy.Tab activeTab;
    private CaseAccessPolicy.Filter activeFilter = CaseAccessPolicy.Filter.ALL_ACTIVE;
    private String scopeKey;
    private String searchText = "";
    private int currentPage = 0;

    private final long openedNanos = System.nanoTime();
    private int panelLeft;
    private int panelTop;
    private int panelW;
    private int panelH;
    private int listLeft;
    private int listTop;
    private int listW;
    private int paneH;
    private int rightLeft;
    private int rightW;

    private int listScrollY;
    private int maxListScrollY;
    private boolean draggingListScrollbar;
    @Nullable
    private CrimeCinematicChrome.ScrollbarGeometry lastListScrollbar;

    private EditBox searchBox;
    private net.minecraft.client.gui.components.AbstractButton prevBtn;
    private net.minecraft.client.gui.components.AbstractButton nextBtn;
    private net.minecraft.client.gui.components.AbstractButton newsToggleBtn;
    private net.minecraft.client.gui.components.AbstractButton catReportsBtn;
    private net.minecraft.client.gui.components.AbstractButton catArrestsBtn;
    private net.minecraft.client.gui.components.AbstractButton catEscapesBtn;
    private net.minecraft.client.gui.components.AbstractButton catOutcomesBtn;

    private int seenSeq = -1;
    private int refreshCooldownTicks = 0;
    private int updatedBannerTicks = 0;
    private int pendingPageRequest = -1;
    @Nullable
    private UUID pendingDetailCaseId = null;
    private String securityRequestedForScope = "";
    /** Ticks since the selected case was last asked about. */
    private int sinceDetailAsked;
    /** The caches outlive the screen, so what they hold when it opens is from whenever it was last open. */
    private boolean freshlyOpened = true;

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
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int topReserve = cinematic ? 28 : 12;
        panelW = Math.min(448, Math.max(300, width - 20));
        panelH = Math.min(268, Math.max(196, height - topReserve - 10));
        panelLeft = (width - panelW) / 2;
        panelTop = Math.max(topReserve, (height - panelH) / 2 + (cinematic ? 8 : 0));

        int padX = cinematic ? 12 : 8;
        listLeft = panelLeft + padX;
        listW = (panelW - padX * 2 - 8) * 50 / 100;
        rightLeft = listLeft + listW + 8;
        rightW = panelW - padX * 2 - listW - 8;
        listTop = panelTop + (cinematic ? 68 : 62);
        paneH = panelH - (cinematic ? 116 : 108);

        int tabY = panelTop + (cinematic ? 22 : 20);
        int tabW = Math.max(48, (panelW - padX * 2 - 9) / 4);
        CaseAccessPolicy.Tab[] tabs = CaseAccessPolicy.Tab.values();
        for (int i = 0; i < tabs.length; i++) {
            final CaseAccessPolicy.Tab tab = tabs[i];
            Component label = Component.translatable("gui.mcacrime.cases.tab." + tab.name().toLowerCase(Locale.ROOT));
            int tx = panelLeft + padX + i * (tabW + 3);
            if (cinematic) {
                CinematicActionButton btn = new CinematicActionButton(
                        tx, tabY, tabW, 16, label, CinematicActionButton.Variant.TAB, null,
                        b -> switchTab(tab));
                btn.setTabSelected(tab == activeTab);
                addRenderableWidget(btn);
            } else {
                Button btn = Button.builder(label, b -> switchTab(tab)).bounds(tx, tabY, tabW, 14).build();
                btn.active = tab != activeTab;
                addRenderableWidget(btn);
            }
        }

        int filterY = panelTop + (cinematic ? 41 : 37);
        int searchW = Math.max(76, Math.min(118, panelW / 4));
        searchBox = new EditBox(font,
                panelLeft + padX + (cinematic ? 3 : 0),
                filterY + (cinematic ? 3 : 0),
                searchW - (cinematic ? 16 : 0),
                cinematic ? 10 : 14,
                Component.translatable("gui.mcacrime.cases.search"));
        if (cinematic) {
            searchBox.setBordered(false);
            searchBox.setTextColor(CrimeCinematicPalette.TEXT_PRIMARY);
            searchBox.setTextColorUneditable(CrimeCinematicPalette.TEXT_MUTED);
        }
        searchBox.setMaxLength(48);
        searchBox.setValue(searchText);
        addRenderableWidget(searchBox);

        CaseAccessPolicy.Filter[] filters = CaseAccessPolicy.Filter.values();
        int fx = panelLeft + padX + 4 + searchW;
        int fw = Math.max(34, (panelLeft + panelW - padX - fx - (filters.length - 1) * 2) / filters.length);
        for (int i = 0; i < filters.length; i++) {
            final CaseAccessPolicy.Filter f = filters[i];
            Component label = Component.translatable("gui.mcacrime.cases.filter." + f.name().toLowerCase(Locale.ROOT));
            int bx = fx + i * (fw + 2);
            if (cinematic) {
                CinematicActionButton fbtn = new CinematicActionButton(
                        bx, filterY, fw, 15, label, CinematicActionButton.Variant.TAB, null,
                        b -> switchFilter(f));
                fbtn.setTabSelected(f == activeFilter);
                addRenderableWidget(fbtn);
            } else {
                Button fbtn = Button.builder(label, b -> switchFilter(f)).bounds(bx, filterY, fw, 14).build();
                fbtn.active = f != activeFilter;
                addRenderableWidget(fbtn);
            }
        }

        int bottomY = panelTop + panelH - 25;
        int newsY = bottomY - 19;
        newsToggleBtn = addRenderableWidget(themedBtn(panelLeft + padX, newsY, 64, 15, Component.empty(), b -> toggleNewsEnabled()));
        catReportsBtn = addRenderableWidget(themedBtn(panelLeft + padX + 66, newsY, 18, 15,
                Component.translatable("gui.mcacrime.cases.news_cat.reports"),
                b -> toggleCategory(CrimeNewsData.CAT_REPORTS)));
        catReportsBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.reports.tip")));
        catArrestsBtn = addRenderableWidget(themedBtn(panelLeft + padX + 86, newsY, 18, 15,
                Component.translatable("gui.mcacrime.cases.news_cat.arrests"),
                b -> toggleCategory(CrimeNewsData.CAT_ARRESTS)));
        catArrestsBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.arrests.tip")));
        catEscapesBtn = addRenderableWidget(themedBtn(panelLeft + padX + 106, newsY, 18, 15,
                Component.translatable("gui.mcacrime.cases.news_cat.escapes"),
                b -> toggleCategory(CrimeNewsData.CAT_ESCAPES)));
        catEscapesBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.escapes.tip")));
        catOutcomesBtn = addRenderableWidget(themedBtn(panelLeft + padX + 126, newsY, 18, 15,
                Component.translatable("gui.mcacrime.cases.news_cat.outcomes"),
                b -> toggleCategory(CrimeNewsData.CAT_OUTCOMES)));
        catOutcomesBtn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.cases.news_cat.outcomes.tip")));

        int actionWidth = (panelW - 2 * padX - 150) / 2;
        for (int index = 0; index < 2; index++) {
            String command = index == 0 ? "visit" : "petition";
            addRenderableWidget(themedBtn(panelLeft + padX + 148 + index * (actionWidth + 2), newsY, actionWidth, 15,
                    Component.translatable("gui.mcacrime.cases." + command), b -> {
                        if (minecraft == null || minecraft.player == null) return;
                        minecraft.player.connection.sendCommand("crime " + command);
                        minecraft.setScreen(new net.minecraft.client.gui.screens.ChatScreen(""));
                    }));
        }

        prevBtn = addRenderableWidget(themedBtn(panelLeft + padX, bottomY, 20, 17,
                Component.literal("<"), b -> requestPage(Math.max(0, currentPage - 1))));
        nextBtn = addRenderableWidget(themedBtn(panelLeft + padX + 22, bottomY, 20, 17,
                Component.literal(">"), b -> requestPage(currentPage + 1)));

        int dossierW = 72;
        int doneW = 54;
        addRenderableWidget(themedBtn(panelLeft + panelW - padX - doneW - 4 - dossierW, bottomY, dossierW, 17,
                Component.translatable("gui.mcacrime.cases.dossier_btn"), b -> {
                    if (minecraft != null) {
                        minecraft.setScreen(new CaseDossierScreen(this));
                    }
                }));
        addRenderableWidget(themedBtn(panelLeft + panelW - padX - doneW, bottomY, doneW, 17,
                CommonComponents.GUI_DONE, b -> onClose()));

        refreshControlStates();
        if (freshlyOpened || ClientCaseRegistryData.page() == null || ClientCaseRegistryData.page().tab() != activeTab) {
            requestPage(0);
        }
        if (freshlyOpened) {
            freshlyOpened = false;
            pendingDetailCaseId = ClientCaseRegistryData.selectedCaseId();
        }
        maybeRequestVillageSecurity();
    }

    private net.minecraft.client.gui.components.AbstractButton themedBtn(
            int x, int y, int w, int h, Component msg,
            java.util.function.Consumer<net.minecraft.client.gui.components.AbstractButton> onPress) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, w, h, msg, onPress::accept);
        }
        return Button.builder(msg, onPress::accept).bounds(x, y, w, h).build();
    }

    private void maybeRequestVillageSecurity() {
        String key = scopeKey == null ? "" : scopeKey;
        if (!key.equals(securityRequestedForScope) || !ClientVillageSecurityData.answered()) {
            securityRequestedForScope = key;
            CrimeNetwork.CHANNEL.sendToServer(new RequestVillageSecurityC2SPacket());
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
            CrimeNetwork.CHANNEL.sendToServer(new RequestVillageSecurityC2SPacket());
        }
        sinceDetailAsked++;
        if (pendingDetailCaseId == null && ClientCaseRegistryData.detailDue(sinceDetailAsked)) {
            pendingDetailCaseId = ClientCaseRegistryData.selectedCaseId();
        }
        if (ClientCaseRegistryData.takeListStale() && pendingPageRequest < 0) {
            pendingPageRequest = currentPage;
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
                sinceDetailAsked = 0;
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
            maybeRequestVillageSecurity();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (maxListScrollY > 0 && mouseX >= listLeft && mouseX < listLeft + listW
                && mouseY >= listTop && mouseY < listTop + paneH) {
            int step = delta > 0 ? -1 : 1;
            listScrollY = Mth.clamp(listScrollY + step, 0, maxListScrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && lastListScrollbar != null && lastListScrollbar.hasScroll()) {
            if (lastListScrollbar.hitsUp(mouseX, mouseY)) {
                listScrollY = Mth.clamp(listScrollY - 1, 0, maxListScrollY);
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastListScrollbar.hitsDown(mouseX, mouseY)) {
                listScrollY = Mth.clamp(listScrollY + 1, 0, maxListScrollY);
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastListScrollbar.hitsThumb(mouseX, mouseY) || lastListScrollbar.hitsTrack(mouseX, mouseY)) {
                draggingListScrollbar = true;
                listScrollY = CrimeCinematicChrome.scrollFromDrag(lastListScrollbar, mouseY);
                return true;
            }
        }
        // Strict upper AND lower bounds so clicks never intercept News buttons underneath.
        int clickRight = lastListScrollbar != null && lastListScrollbar.hasScroll()
                ? listLeft + listW - 14 : listLeft + listW;
        if (button == 0 && mouseX >= listLeft && mouseX < clickRight
                && mouseY >= listTop && mouseY < listTop + paneH) {
            CaseRegistryPageS2CPacket page = ClientCaseRegistryData.page();
            if (page != null && !page.rows().isEmpty()) {
                int idx = listScrollY + (int) ((mouseY - listTop) / ROW_H);
                if (idx >= 0 && idx < page.rows().size()) {
                    CaseAccessPolicy.SummaryRow row = page.rows().get(idx);
                    ClientCaseRegistryData.selectCase(row.caseId());
                    pendingDetailCaseId = row.caseId();
                    if (CrimeGuiTheme.isCinematic()) {
                        CinematicUiSounds.playSelect();
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingListScrollbar && lastListScrollbar != null && button == 0) {
            listScrollY = CrimeCinematicChrome.scrollFromDrag(lastListScrollbar, mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            draggingListScrollbar = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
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
        listScrollY = 0;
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
        listScrollY = 0;
        requestPage(0);
        init();
    }

    private void requestPage(int page) {
        currentPage = Math.max(0, page);
        pendingPageRequest = currentPage;
        listScrollY = 0;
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
            int visibleCap = Math.max(1, paneH / ROW_H);
            maxListScrollY = Math.max(0, page.rows().size() - visibleCap);
            listScrollY = Mth.clamp(listScrollY, 0, maxListScrollY);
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

    private void updateCategoryLabel(@Nullable net.minecraft.client.gui.components.AbstractButton btn,
                                     String name, boolean on) {
        if (btn != null) {
            Component label = Component.translatable("gui.mcacrime.cases.news_cat." + name);
            btn.setMessage(on ? label : Component.literal(label.getString().toLowerCase(Locale.ROOT)));
            btn.setAlpha(on ? 1.0F : 0.55F);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!CrimeGuiTheme.isCinematic()) {
            renderBackground(graphics);
            renderVanillaPanel(graphics, mouseX, mouseY);
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 170.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop, panelW, panelH, open);
        CaseRegistryPageS2CPacket page = ClientCaseRegistryData.page();
        Component bannerTitle = page == null || page.jurisdictionLabel().isEmpty()
                ? title
                : Component.literal(title.getString() + " — " + page.jurisdictionLabel());
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, panelLeft + panelW / 2, panelTop,
                panelW - 32, bannerTitle, open);

        if (updatedBannerTicks > 0) {
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.updated"),
                    panelLeft + panelW - 76, panelTop + 8, 64,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.DARK_GREEN, open), false);
        }

        // Left case list well + right parchment investigative dossier card
        int wellX = searchBox.getX() - 3;
        int wellY = searchBox.getY() - 3;
        int wellW = searchBox.getWidth() + 16;
        int wellH = 15;
        CrimeCinematicChrome.drawSectionWell(graphics, wellX, wellY, wellW, wellH, open);
        if (searchBox.isFocused()) {
            int focusCol = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_BRIGHT, open);
            graphics.fill(wellX, wellY, wellX + wellW, wellY + 1, focusCol);
            graphics.fill(wellX, wellY + wellH - 1, wellX + wellW, wellY + wellH, focusCol);
            graphics.fill(wellX, wellY, wellX + 1, wellY + wellH, focusCol);
            graphics.fill(wellX + wellW - 1, wellY, wellX + wellW, wellY + wellH, focusCol);
        }
        if (searchBox.getValue().isEmpty()) {
            CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.MAGNIFIER,
                    wellX + wellW - 13, wellY + 2, 10, open * 0.85F);
        }
        CrimeCinematicChrome.drawSectionWell(graphics, listLeft - 3, listTop - 3, listW + 6, paneH + 6, open);
        CrimeCinematicChrome.drawParchmentCard(graphics, rightLeft - 3, listTop - 3, rightW + 6, paneH + 6, open);

        renderLeftRows(graphics, page, mouseX, mouseY, true, open);
        renderRightPane(graphics, page, rightLeft + 5, listTop + 5, rightW - 10, paneH - 10, true, open);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderVanillaPanel(GuiGraphics graphics, int mouseX, int mouseY) {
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

        graphics.fill(listLeft - 2, listTop - 2, listLeft + listW + 2, listTop + paneH, 0x22000000);
        graphics.fill(rightLeft - 2, listTop - 2, rightLeft + rightW + 2, listTop + paneH, 0x22000000);

        renderLeftRows(graphics, page, mouseX, mouseY, false, 1.0F);
        renderRightPane(graphics, page, rightLeft + 4, listTop + 4, rightW - 8, paneH - 8, false, 1.0F);
    }

    private void renderLeftRows(GuiGraphics graphics, @Nullable CaseRegistryPageS2CPacket page,
                                int mouseX, int mouseY, boolean cinematic, float alpha) {
        if (page == null) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.loading"),
                    listLeft + 4, listTop + 6, listW - 8, paneH - 12, 11,
                    cinematic ? CrimeCinematicPalette.TEXT_MUTED : PanelColours.TEXT_MUTED, false);
            lastListScrollbar = null;
            return;
        }
        if (page.rows().isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.empty"),
                    listLeft + 4, listTop + 6, listW - 8, paneH - 12, 11,
                    cinematic ? CrimeCinematicPalette.TEXT_MUTED : PanelColours.TEXT_MUTED, false);
            lastListScrollbar = null;
            return;
        }

        UUID selected = ClientCaseRegistryData.selectedCaseId();
        int visibleCap = Math.max(1, paneH / ROW_H);
        int totalRows = page.rows().size();
        maxListScrollY = Math.max(0, totalRows - visibleCap);
        listScrollY = Mth.clamp(listScrollY, 0, maxListScrollY);

        CrimeCinematicChrome.ScrollbarGeometry sb = maxListScrollY > 0
                ? CrimeCinematicChrome.computeScrollbar(listLeft + listW - 11, listTop + 1, paneH - 2,
                listScrollY, maxListScrollY, totalRows, visibleCap)
                : null;
        lastListScrollbar = sb;
        int rowW = sb != null ? listW - 14 : listW;

        int end = Math.min(totalRows, listScrollY + visibleCap);
        for (int i = listScrollY; i < end; i++) {
            CaseAccessPolicy.SummaryRow row = page.rows().get(i);
            int ry = listTop + (i - listScrollY) * ROW_H;
            boolean isSel = selected != null && selected.equals(row.caseId());
            boolean hovered = mouseX >= listLeft && mouseX < listLeft + rowW
                    && mouseY >= ry && mouseY < ry + ROW_H && mouseY < listTop + paneH;

            if (cinematic) {
                ResourceLocation bg = isSel ? CrimeCinematicTextures.ROW_SELECTED_CYAN
                        : hovered ? CrimeCinematicTextures.ROW_HOVER : CrimeCinematicTextures.ROW_IDLE;
                CrimeNineSlice.draw(graphics, bg, 96, 28, 6, listLeft, ry, rowW, ROW_H - 1, alpha);
            } else {
                if (isSel) {
                    graphics.fill(listLeft, ry, listLeft + rowW, ry + ROW_H - 1, 0x44336699);
                } else if (hovered) {
                    graphics.fill(listLeft, ry, listLeft + rowW, ry + ROW_H - 1, 0x22FFFFFF);
                }
            }

            String suspect = row.suspectDisplay().isEmpty() ? "?" : row.suspectDisplay();
            String numPrefix = row.caseNumber() > 0 ? "#" + row.caseNumber() + " " : "";
            Component leftLabel = Component.literal(numPrefix)
                    .append(dev.otectus.mcacrime.network.ServerRulesView.crime(row.crimeType()))
                    .append(" · " + suspect);
            int textColor = cinematic
                    ? (isSel ? CrimeCinematicPalette.TEXT_FOCUSED : CrimeCinematicPalette.TEXT_PRIMARY)
                    : PanelColours.TEXT;
            ScreenText.drawFitted(graphics, font, leftLabel, listLeft + 4, ry + 3,
                    Math.max(20, rowW - 56), textColor, cinematic);

            Component badge = Component.translatable("gui.mcacrime.resolution."
                    + row.resolution().name().toLowerCase(Locale.ROOT));
            int badgeCol = cinematic
                    ? resolutionDarkColor(row.resolution())
                    : PanelColours.onPanel(PanelColours.resolution(row.resolution()));
            ScreenText.drawFitted(graphics, font, badge, listLeft + rowW - 50, ry + 3, 47, badgeCol, cinematic);
        }

        if (sb != null) {
            if (cinematic) {
                CrimeCinematicChrome.drawScrollbar(graphics, sb, mouseX, mouseY, draggingListScrollbar, alpha);
            } else {
                graphics.fill(sb.trackX() - 1, sb.trackY() - 1, sb.trackX() + sb.trackW() + 1,
                        sb.trackY() + sb.trackH() + 1, 0xFF1A1A1A);
                graphics.fill(sb.trackX(), sb.trackY(), sb.trackX() + sb.trackW(),
                        sb.trackY() + sb.trackH(), 0xFF3A3A3A);
                int thumbCol = (draggingListScrollbar || sb.hitsThumb(mouseX, mouseY)) ? 0xFFC6C6C6 : 0xFF8B8B8B;
                graphics.fill(sb.trackX(), sb.thumbY(), sb.trackX() + sb.trackW(),
                        sb.thumbY() + sb.thumbH(), thumbCol);
            }
        }

        ScreenText.drawFitted(graphics, font,
                Component.translatable("gui.mcacrime.cases.page",
                        page.page() + 1, page.totalPages(), page.totalVisible()),
                panelLeft + (cinematic ? 58 : 52), panelTop + panelH - 21, 96,
                cinematic ? CrimeCinematicPalette.TEXT_SECONDARY : PanelColours.TEXT_MUTED, false);
    }

    private void renderRightPane(GuiGraphics graphics, @Nullable CaseRegistryPageS2CPacket page,
                                 int x, int y, int w, int h, boolean cinematic, float alpha) {
        int curY = y;
        int primaryInk = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : PanelColours.TEXT;
        int mutedInk = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : PanelColours.TEXT_MUTED;

        // Compact settlement security telemetry strip when answered
        var secOpt = ClientVillageSecurityData.current();
        if (secOpt.isPresent()) {
            var sec = secOpt.get();
            VillageSecurityView.Rating rating = sec.ratingValue();
            int secCol = switch (rating) {
                case SECURE, STEADY -> cinematic ? CrimeCinematicPalette.PARCHMENT_GREEN : PanelColours.onPanel(0x55FF55);
                case STRAINED -> cinematic ? CrimeCinematicPalette.PARCHMENT_AMBER : PanelColours.onPanel(0xFFAA00);
                case LAWLESS -> cinematic ? CrimeCinematicPalette.PARCHMENT_RED : PanelColours.onPanel(0xFF5555);
            };
            if (cinematic) {
                CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.SHIELD, x, curY - 1, 10, alpha);
            }
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.security_line",
                            sec.guardsOnDuty(), sec.guards(), sec.cells(), sec.score()),
                    x + (cinematic ? 13 : 0), curY, w - (cinematic ? 13 : 0), secCol, false);
            curY += 12;
        }

        if (activeTab == CaseAccessPolicy.Tab.JAILS_AND_HISTORY && page != null) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.jails_header",
                            page.jurisdictionLabel().isEmpty() ? "-" : page.jurisdictionLabel()),
                    x, curY, w, primaryInk);
            curY += 11;
            if (page.jails().isEmpty()) {
                ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.no_jails"),
                        x, curY, w, mutedInk);
                curY += 12;
            } else {
                for (CaseAccessPolicy.PublicJailView jail : page.jails().stream().limit(2).toList()) {
                    ScreenText.drawFitted(graphics, font,
                            Component.translatable("gui.mcacrime.cases.jail_entry",
                                    jail.name(), jail.occupiedCells(), jail.totalCells(),
                                    jail.entranceX(), jail.entranceY(), jail.entranceZ(), jail.directionKey()),
                            x, curY, w, cinematic ? CrimeCinematicPalette.PARCHMENT_BLUE : PanelColours.onPanel(0x66CCFF));
                    curY += 11;
                }
                curY += 3;
            }
        }

        CaseDetailS2CPacket detailPkt = ClientCaseRegistryData.detail();
        UUID selected = ClientCaseRegistryData.selectedCaseId();
        if (selected == null || detailPkt == null || !selected.equals(detailPkt.caseId())) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.select_hint"),
                    x, curY, w, Math.max(20, y + h - curY), 11, mutedInk, false);
            return;
        }
        if (!detailPkt.available() || detailPkt.detail() == null) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("gui.mcacrime.cases.unavailable"),
                    x, curY, w, Math.max(20, y + h - curY), 11,
                    cinematic ? CrimeCinematicPalette.PARCHMENT_RED : PanelColours.onPanel(0xFF6666), false);
            return;
        }

        CaseAccessPolicy.DetailView d = detailPkt.detail();
        if (cinematic) {
            CrimeCinematicTextures.SealStyle seal = d.hasWarrant() ? CrimeCinematicTextures.SealStyle.CRIMSON
                    : (d.resolution() == Resolution.UNRESOLVED ? CrimeCinematicTextures.SealStyle.GOLD
                    : CrimeCinematicTextures.SealStyle.SLATE);
            CrimeCinematicTextures.drawWaxSeal(graphics, seal, x + w - 15, curY - 1, 14, alpha);
        }

        String caseNumStr = d.caseNumber() > 0 ? Integer.toString(d.caseNumber()) : d.caseId().toString().substring(0, 6);
        ScreenText.drawFitted(graphics, font,
                Component.translatable("gui.mcacrime.cases.header_case",
                        caseNumStr, dev.otectus.mcacrime.network.ServerRulesView.crime(d.crimeType()), d.jurisdictionLabel())
                        .copy().withStyle(s -> s.withBold(true)),
                x, curY, w - (cinematic ? 18 : 0), primaryInk);
        curY += 12;

        // Confirmed attribution vs alleged / unidentified visual crest
        boolean confirmedId = !d.suspectDisplay().isEmpty() && !d.attributionKey().contains("lead");
        if (cinematic) {
            CrimeCinematicTextures.drawEvidenceCrest(graphics,
                    d.suspectDisplay().isEmpty() ? 2 : (confirmedId ? 0 : 1), x, curY - 1, 10, alpha);
        }
        Component attrComp = d.suspectDisplay().isEmpty()
                ? Component.translatable("gui.mcacrime.cases.attr.unidentified")
                : Component.translatable("gui.mcacrime.cases.attr." + d.attributionKey(), d.suspectDisplay());
        ScreenText.drawFitted(graphics, font, attrComp, x + (cinematic ? 13 : 0), curY,
                w - (cinematic ? 13 : 0), mutedInk);
        curY += 11;

        Component victimComp = d.victimDisplay().isEmpty()
                ? Component.translatable("gui.mcacrime.cases.victim.anonymous")
                : Component.translatable("gui.mcacrime.cases.victim", d.victimDisplay());
        ScreenText.drawFitted(graphics, font, victimComp, x, curY, w, mutedInk);
        curY += 11;

        long day = d.committedAt() / 24000L + 1L;
        if (!d.landmarkHint().isEmpty()) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.landmark", d.landmarkHint(), day),
                    x, curY, w, mutedInk);
            curY += 11;
        }

        Component custodyComp;
        if ("imprisoned".equals(d.custodyStatusKey())) {
            Component fac = d.facilityName().isEmpty()
                    ? Component.translatable("gui.mcacrime.cases.cell_generic")
                    : Component.literal(d.facilityName());
            String left = TickFormat.compact(ClientCaseRegistryData.sentenceTicksLeft());
            custodyComp = d.remainingJailTicks() <= 0
                    ? Component.translatable("gui.mcacrime.cases.custody.imprisoned", fac)
                    : d.pauseKey().isEmpty()
                    ? Component.translatable("gui.mcacrime.cases.custody.imprisoned.term", fac, left)
                    : Component.translatable("gui.mcacrime.cases.custody.imprisoned.paused", fac, left);
        } else if ("settled".equals(d.custodyStatusKey())) {
            custodyComp = Component.translatable("gui.mcacrime.cases.custody.settled",
                    Component.translatable("gui.mcacrime.resolution." + d.resolution().name().toLowerCase(Locale.ROOT)));
        } else {
            custodyComp = Component.translatable("gui.mcacrime.cases.custody." + d.custodyStatusKey());
        }
        int resColor = cinematic ? resolutionParchmentColor(d.resolution())
                : PanelColours.onPanel(PanelColours.resolution(d.resolution()));
        // Wrapped, not cut: a long jail name would otherwise push the time left off the end of the line.
        curY += 10 * Math.max(1, ScreenText.drawWrapped(graphics, font, custodyComp, x, curY, w, 22, 10, resColor, false)) + 1;
        if ("imprisoned".equals(d.custodyStatusKey()) && !d.pauseKey().isEmpty()) {
            curY += 10 * Math.max(1, ScreenText.drawWrapped(graphics, font,
                    Component.translatable("gui.mcacrime.cases.pause." + d.pauseKey()), x, curY, w, Math.min(42, y + h - curY), 10,
                    cinematic ? CrimeCinematicPalette.PARCHMENT_AMBER : PanelColours.onPanel(0xFFAA00), false)) + 1;
        }

        if (d.hasWarrant()) {
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.cases.warrant_active"),
                    x, curY, w, cinematic ? CrimeCinematicPalette.PARCHMENT_RED : PanelColours.onPanel(0xFF7755));
            curY += 11;
        }
        if (d.fineAmount() > 0L) {
            ScreenText.drawFitted(graphics, font,
                    Component.translatable("gui.mcacrime.cases.fine", d.fineText()),
                    x, curY, w, mutedInk);
            curY += 11;
        }
        if (!d.ownStatement().isEmpty() && curY + 11 < y + h) {
            int lines = ScreenText.drawWrapped(graphics, font,
                    Component.translatable("gui.mcacrime.cases.statement", d.ownStatement()),
                    x, curY, w, Math.max(11, y + h - curY), 10,
                    cinematic ? CrimeCinematicPalette.PARCHMENT_BLUE : PanelColours.onPanel(0xAADDFF), false);
            curY += 10 * Math.max(1, lines) + 2;
        }
        if (!d.ownEvidenceLines().isEmpty() && curY + 11 < y + h) {
            ScreenText.drawWrapped(graphics, font,
                    Component.translatable("gui.mcacrime.cases.evidence",
                            d.ownEvidenceLines().size(), String.join("; ", d.ownEvidenceLines())),
                    x, curY, w, Math.max(11, y + h - curY), 10, mutedInk, false);
        }
    }

    private static int resolutionDarkColor(Resolution res) {
        return switch (res) {
            case UNRESOLVED, ESCAPED -> CrimeCinematicPalette.DARK_RED;
            case SERVED, FINED, PARDONED, EXPIRED, DISMISSED -> CrimeCinematicPalette.DARK_GREEN;
            case DECEASED -> CrimeCinematicPalette.DARK_AMBER;
        };
    }

    private static int resolutionParchmentColor(Resolution res) {
        return switch (res) {
            case UNRESOLVED, ESCAPED -> CrimeCinematicPalette.PARCHMENT_RED;
            case SERVED, FINED, PARDONED, EXPIRED, DISMISSED -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case DECEASED -> CrimeCinematicPalette.PARCHMENT_AMBER;
        };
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
