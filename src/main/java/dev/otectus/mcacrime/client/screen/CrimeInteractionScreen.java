package dev.otectus.mcacrime.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.ActionCategory;
import dev.otectus.mcacrime.action.ActionDuration;
import dev.otectus.mcacrime.action.ActionLegality;
import dev.otectus.mcacrime.action.ActionMenuContext;
import dev.otectus.mcacrime.action.ActionMenuKind;
import dev.otectus.mcacrime.client.compat.ConversationsClientBridge;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiExtensions;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.gui.cinematic.CrimePortraitRenderer;
import dev.otectus.mcacrime.client.screen.widget.CrimeHeaderWidget;
import dev.otectus.mcacrime.client.screen.widget.CrimeRowList;
import dev.otectus.mcacrime.client.screen.widget.CrimeRowWidget;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The primary crime/legal interaction interface: CINEMATIC medieval-fantasy presentation by default,
 * with VANILLA fallback preserved cleanly when configured.
 *
 * <p>Preserves {@code menu} field name and constructor signature for reflective optional integrations.
 */
public class CrimeInteractionScreen extends Screen {

    private static final int VANILLA_PANEL_W = 232;
    private static final int VANILLA_ROW_H = 22;
    private static final int VANILLA_HEADER_H = 34;
    private static final int VANILLA_FOOTER_H = 28;
    private static final int VANILLA_LIST_INSET = 6;

    private static final int CINE_SECTION_HDR_H = 19;
    private static final int CINE_ACTION_ROW_H = 25;
    private static final int CINE_ACTION_GAP = 3;
    private static final int CINE_WELL_PAD_X = 6;
    private static final int CINE_WELL_PAD_BOTTOM = 6;
    private static final int CINE_SECTION_GAP = 6;

    private record CategorySection(ActionCategory category, List<ActionMenuEntry> entries,
                                   int contentTop, int height) {
    }

    private record HitAction(ActionMenuEntry entry, int index, int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final ActionMenuS2CPacket menu;
    private final Screen parent;
    private final List<Object> rows = new ArrayList<>();
    private final List<CategorySection> sections = new ArrayList<>();
    private final List<ActionMenuEntry> flatEntries = new ArrayList<>();
    private final List<HitAction> hitActions = new ArrayList<>();

    private int extraHeader;
    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int panelHeight;

    // Vanilla fallback list
    private CrimeRowList list;
    private double scrollAmount;

    // Cinematic scroll/focus state
    private final long openedNanos = System.nanoTime();
    private int headerTop;
    private int headerHeight;
    private int scrollViewTop;
    private int scrollViewBottom;
    private int scrollViewLeft;
    private int scrollViewWidth;
    private int totalContentHeight;
    private int cineScrollY;
    private int maxCineScrollY;
    private int selectedIndex = -1;
    private int pressedIndex = -1;
    private boolean draggingScrollbar;
    private int lastBackClickX;
    private int lastBackClickW;
    private int lastCloseClickX;
    private int lastCloseClickW;
    private int footerHitY;
    @Nullable
    private CrimeCinematicChrome.ScrollbarGeometry lastScrollbar;

    public CrimeInteractionScreen(ActionMenuS2CPacket menu, Screen parent) {
        this(menu, parent, Component.translatable("gui.mcacrime.actions"));
    }

    protected CrimeInteractionScreen(ActionMenuS2CPacket menu, Screen parent, Component title) {
        super(title);
        this.menu = menu;
        this.parent = parent;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    protected int extraHeaderHeight() {
        return 0;
    }

    protected void renderExtraHeader(GuiGraphics graphics, int left, int top, int width) {
    }

    protected int cinematicHeaderHeight() {
        return 60;
    }

    protected void renderCinematicHeader(GuiGraphics graphics, int cardX, int cardY, int cardW, int cardH,
                                         int mouseX, int mouseY, float alpha,
                                         @Nullable ActionMenuEntry activeEntry) {
        renderDefaultParchmentHeader(graphics, cardX, cardY, cardW, cardH, mouseX, mouseY, alpha, activeEntry);
    }

    protected final ActionMenuS2CPacket menu() {
        return menu;
    }

    @Override
    protected void init() {
        buildRows();
        if (!CrimeGuiTheme.isCinematic()) {
            initVanilla();
            return;
        }
        initCinematic();
    }

    private void initVanilla() {
        extraHeader = Math.max(0, extraHeaderHeight());
        panelWidth = VANILLA_PANEL_W;
        int header = VANILLA_HEADER_H + extraHeader;
        int desired = header + rows.size() * VANILLA_ROW_H + VANILLA_FOOTER_H;
        panelHeight = Math.min(desired, Math.max(header + VANILLA_ROW_H + VANILLA_FOOTER_H, height - 40));
        panelLeft = (width - VANILLA_PANEL_W) / 2;
        panelTop = (height - panelHeight) / 2;

        int listTop = panelTop + header;
        int listHeight = panelHeight - header - VANILLA_FOOTER_H;
        list = new CrimeRowList(minecraft, panelLeft + VANILLA_LIST_INSET, listTop, listTop + listHeight,
                VANILLA_PANEL_W - 2 * VANILLA_LIST_INSET, VANILLA_ROW_H);
        for (Object row : rows) {
            if (row instanceof ActionCategory category) {
                list.addRow(new CrimeHeaderWidget(Component.translatable(category.labelKey())));
            } else if (row instanceof ActionMenuEntry entry) {
                list.addRow(actionRow(entry));
            }
        }
        list.setScrollAmount(scrollAmount);
        addRenderableWidget(list);

        boolean selfRestraint = menu.kind() == ActionMenuKind.SELF && minecraft != null
                && SelfRestraintScreen.available(minecraft.player);
        int footerWidth = selfRestraint ? (VANILLA_PANEL_W - 12 - 4) / 2 : VANILLA_PANEL_W - 12;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(panelLeft + 6, panelTop + panelHeight - 24, footerWidth, 20).build());
        if (selfRestraint) {
            addRenderableWidget(Button.builder(
                            Component.translatable("gui.mcacrime.self_restraint.open"),
                            b -> minecraft.setScreen(new SelfRestraintScreen(this)))
                    .tooltip(Tooltip.create(Component.translatable("gui.mcacrime.self_restraint.open.tooltip")))
                    .bounds(panelLeft + 6 + footerWidth + 4, panelTop + panelHeight - 24, footerWidth, 20)
                    .build());
        }
    }

    private void initCinematic() {
        list = null;
        sections.clear();
        flatEntries.clear();

        Map<ActionCategory, List<ActionMenuEntry>> grouped = new EnumMap<>(ActionCategory.class);
        for (ActionMenuEntry entry : menu.actions()) {
            grouped.computeIfAbsent(entry.category(), ignored -> new ArrayList<>()).add(entry);
        }
        int cursorY = 0;
        for (ActionCategory category : ActionCategory.displayOrder()) {
            List<ActionMenuEntry> entries = grouped.get(category);
            if (entries == null || entries.isEmpty()) {
                continue;
            }
            int secH = CINE_SECTION_HDR_H + entries.size() * CINE_ACTION_ROW_H
                    + Math.max(0, entries.size() - 1) * CINE_ACTION_GAP + CINE_WELL_PAD_BOTTOM;
            sections.add(new CategorySection(category, List.copyOf(entries), cursorY, secH));
            flatEntries.addAll(entries);
            cursorY += secH + CINE_SECTION_GAP;
        }
        totalContentHeight = sections.isEmpty() ? 32 : Math.max(32, cursorY - CINE_SECTION_GAP);

        if (selectedIndex < 0 || selectedIndex >= flatEntries.size()) {
            selectedIndex = findFirstAvailableIndex();
        }

        panelWidth = Math.min(392, Math.max(248, width - 28));
        headerHeight = Math.max(54, cinematicHeaderHeight());
        boolean selfRestraint = menu.kind() == ActionMenuKind.SELF && minecraft != null
                && SelfRestraintScreen.available(minecraft.player);

        int bannerReservedTop = 28;
        int footerAreaH = selfRestraint ? 42 : 24;
        int headerPad = 18;
        int desiredHeight = headerPad + headerHeight + 8 + totalContentHeight + footerAreaH;
        int maxAllowedH = Math.max(185, height - bannerReservedTop - 10);
        panelHeight = Math.min(desiredHeight, maxAllowedH);
        panelLeft = (width - panelWidth) / 2;
        panelTop = Math.max(bannerReservedTop, (height - panelHeight) / 2 + 8);

        headerTop = panelTop + headerPad;
        scrollViewTop = headerTop + headerHeight + 8;
        scrollViewBottom = panelTop + panelHeight - footerAreaH;
        scrollViewLeft = panelLeft + 12;
        scrollViewWidth = panelWidth - 24;

        int viewportH = Math.max(24, scrollViewBottom - scrollViewTop);
        maxCineScrollY = Math.max(0, totalContentHeight - viewportH);
        cineScrollY = Mth.clamp(cineScrollY, 0, maxCineScrollY);

        if (selfRestraint) {
            int btnW = Math.min(180, panelWidth - 36);
            addRenderableWidget(new CinematicActionButton(
                    panelLeft + (panelWidth - btnW) / 2,
                    panelTop + panelHeight - 40,
                    btnW, 18,
                    Component.translatable("gui.mcacrime.self_restraint.open"),
                    CinematicActionButton.Variant.STANDARD,
                    CrimeCinematicTextures.Icon.SHACKLES,
                    b -> minecraft.setScreen(new SelfRestraintScreen(this)))
                    .withTooltip(Tooltip.create(Component.translatable("gui.mcacrime.self_restraint.open.tooltip"))));
        }
    }

    private int findFirstAvailableIndex() {
        for (int i = 0; i < flatEntries.size(); i++) {
            if (flatEntries.get(i).available()) {
                return i;
            }
        }
        return flatEntries.isEmpty() ? -1 : 0;
    }

    private CrimeRowWidget actionRow(ActionMenuEntry entry) {
        CrimeRowWidget widget = new CrimeRowWidget(
                Component.translatable(entry.labelKey()),
                entry.legality().rgb(),
                Component.translatable(entry.duration().labelKey()),
                PanelColours.TEXT_MUTED,
                entry.available(),
                () -> activate(entry));
        widget.setTooltip(Tooltip.create(describe(entry), Component.translatable(entry.descriptionKey())));
        return widget;
    }

    private static Component describe(ActionMenuEntry entry) {
        MutableComponent body = Component.translatable(entry.labelKey());
        body.append("\n").append(Component.translatable(entry.descriptionKey())
                .withStyle(s -> s.withColor(0xD0C5B4)));
        body.append("\n").append(Component.translatable(entry.legality().labelKey())
                .withStyle(s -> s.withColor(entry.legality().rgb())));
        for (String requirement : entry.requirementKeys()) {
            body.append("\n").append(Component.literal("- ")
                    .append(Component.translatable(requirement)).withStyle(s -> s.withColor(0xFFD8C3A5)));
        }
        if (!entry.available() && !entry.reasonKey().isEmpty()) {
            body.append("\n").append(Component.translatable(entry.reasonKey())
                    .withStyle(s -> s.withColor(0xFF7A7A)));
        }
        return body;
    }

    private void buildRows() {
        rows.clear();
        Map<ActionCategory, List<ActionMenuEntry>> grouped = new EnumMap<>(ActionCategory.class);
        for (ActionMenuEntry entry : menu.actions()) {
            grouped.computeIfAbsent(entry.category(), ignored -> new ArrayList<>()).add(entry);
        }
        for (ActionCategory category : ActionCategory.displayOrder()) {
            List<ActionMenuEntry> entries = grouped.get(category);
            if (entries == null || entries.isEmpty()) {
                continue;
            }
            rows.add(category);
            rows.addAll(entries);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (menu.kind() == ActionMenuKind.VILLAGER && minecraft != null
                && !ConversationsClientBridge.isTargetReachable(minecraft, menu.targetId())) {
            onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        ConversationsClientBridge.returnToParent(minecraft, parent, menu.targetId());
    }

    private void activate(ActionMenuEntry entry) {
        if (!entry.available()) {
            return;
        }
        if (entry.hostile() && McaCrimeConfig.CLIENT.confirmHostileActions.get()) {
            if (minecraft != null) {
                minecraft.setScreen(new CrimeConfirmationScreen(this,
                        Component.translatable(entry.labelKey()), menu.targetName(), entry.legality(),
                        () -> dispatchFromMenu(entry)));
            }
            return;
        }
        dispatchFromMenu(entry);
        boolean keepOpen = this instanceof CaptiveActionScreen
                && (dev.otectus.mcacrime.action.CrimeActionIds.ESCAPE.equals(entry.actionId())
                || dev.otectus.mcacrime.action.CrimeActionIds.CALL_FOR_HELP.equals(entry.actionId()));
        if (!keepOpen && minecraft != null
                && (minecraft.screen == this || minecraft.screen instanceof CrimeConfirmationScreen)) {
            minecraft.setScreen(null);
            KeyMapping.releaseAll();
        }
    }

    private void dispatchFromMenu(ActionMenuEntry entry) {
        if (parent != null && dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge
                .isInteractScreen(parent.getClass().getName())) {
            try {
                parent.onClose();
            } catch (RuntimeException ignored) {
            }
        }
        CrimeNetwork.CHANNEL.sendToServer(new StartActionC2SPacket(UUID.randomUUID(), menu.menuId(),
                menu.revision(), entry.actionId(), menu.targetId()));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (CrimeGuiTheme.isCinematic() && maxCineScrollY > 0
                && mouseX >= panelLeft && mouseX <= panelLeft + panelWidth
                && mouseY >= scrollViewTop && mouseY <= scrollViewBottom) {
            int step = Math.round((float) (-delta * 20.0D));
            int next = Mth.clamp(cineScrollY + step, 0, maxCineScrollY);
            if (next != cineScrollY) {
                cineScrollY = next;
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!CrimeGuiTheme.isCinematic()) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        if (lastScrollbar != null && lastScrollbar.hasScroll()) {
            if (lastScrollbar.hitsUp(mouseX, mouseY)) {
                cineScrollY = Mth.clamp(cineScrollY - 24, 0, maxCineScrollY);
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastScrollbar.hitsDown(mouseX, mouseY)) {
                cineScrollY = Mth.clamp(cineScrollY + 24, 0, maxCineScrollY);
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastScrollbar.hitsThumb(mouseX, mouseY) || lastScrollbar.hitsTrack(mouseX, mouseY)) {
                draggingScrollbar = true;
                cineScrollY = CrimeCinematicChrome.scrollFromDrag(lastScrollbar, mouseY);
                return true;
            }
        }
        if (mouseY >= scrollViewTop && mouseY <= scrollViewBottom) {
            for (HitAction hit : hitActions) {
                if (hit.contains(mouseX, mouseY)) {
                    selectedIndex = hit.index();
                    pressedIndex = hit.index();
                    return true;
                }
            }
        }
        if (mouseY >= footerHitY - 2 && mouseY <= footerHitY + 16) {
            if (lastBackClickW > 0 && mouseX >= lastBackClickX && mouseX <= lastBackClickX + lastBackClickW) {
                CinematicUiSounds.playClick();
                onClose();
                return true;
            }
            if (lastCloseClickW > 0 && mouseX >= lastCloseClickX && mouseX <= lastCloseClickX + lastCloseClickW) {
                CinematicUiSounds.playClick();
                if (minecraft != null) {
                    minecraft.setScreen(null);
                    KeyMapping.releaseAll();
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (CrimeGuiTheme.isCinematic() && draggingScrollbar && lastScrollbar != null && button == 0) {
            cineScrollY = CrimeCinematicChrome.scrollFromDrag(lastScrollbar, mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            draggingScrollbar = false;
            if (CrimeGuiTheme.isCinematic() && pressedIndex >= 0 && pressedIndex < flatEntries.size()) {
                int idx = pressedIndex;
                pressedIndex = -1;
                if (mouseY >= scrollViewTop && mouseY <= scrollViewBottom) {
                    for (HitAction hit : hitActions) {
                        if (hit.index() == idx && hit.contains(mouseX, mouseY)) {
                            ActionMenuEntry entry = hit.entry();
                            if (entry.available()) {
                                CinematicUiSounds.playClick();
                                activate(entry);
                            }
                            return true;
                        }
                    }
                }
            }
            pressedIndex = -1;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!CrimeGuiTheme.isCinematic()) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == InputConstants.KEY_W || keyCode == InputConstants.KEY_UP) {
            moveSelection(-1);
            return true;
        }
        if (keyCode == InputConstants.KEY_S || keyCode == InputConstants.KEY_DOWN) {
            moveSelection(1);
            return true;
        }
        if (keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER
                || keyCode == InputConstants.KEY_SPACE) {
            if (selectedIndex >= 0 && selectedIndex < flatEntries.size()) {
                ActionMenuEntry chosen = flatEntries.get(selectedIndex);
                if (chosen.available()) {
                    CinematicUiSounds.playClick();
                    activate(chosen);
                }
                return true;
            }
        }
        if (keyCode == InputConstants.KEY_BACKSPACE) {
            CinematicUiSounds.playClick();
            onClose();
            return true;
        }
        if (keyCode == InputConstants.KEY_ESCAPE) {
            CinematicUiSounds.playClick();
            if (minecraft != null) {
                minecraft.setScreen(null);
                KeyMapping.releaseAll();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void moveSelection(int delta) {
        if (flatEntries.isEmpty()) {
            return;
        }
        int size = flatEntries.size();
        int next = selectedIndex < 0 ? 0 : Math.floorMod(selectedIndex + delta, size);
        selectedIndex = next;
        CinematicUiSounds.playSelect();
        ensureSelectedVisible();
    }

    private void ensureSelectedVisible() {
        if (selectedIndex < 0 || selectedIndex >= flatEntries.size()) {
            return;
        }
        int running = 0;
        for (CategorySection section : sections) {
            int rowStart = section.contentTop() + CINE_SECTION_HDR_H;
            for (int i = 0; i < section.entries().size(); i++) {
                if (running == selectedIndex) {
                    int itemTop = rowStart + i * (CINE_ACTION_ROW_H + CINE_ACTION_GAP);
                    int itemBot = itemTop + CINE_ACTION_ROW_H;
                    int viewH = scrollViewBottom - scrollViewTop;
                    if (itemTop - CINE_SECTION_HDR_H < cineScrollY) {
                        cineScrollY = Math.max(0, itemTop - CINE_SECTION_HDR_H);
                    } else if (itemBot + 4 > cineScrollY + viewH) {
                        cineScrollY = Math.min(maxCineScrollY, itemBot + 4 - viewH);
                    }
                    return;
                }
                running++;
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!CrimeGuiTheme.isCinematic()) {
            renderVanilla(graphics, mouseX, mouseY, partialTick);
            return;
        }
        renderCinematic(graphics, mouseX, mouseY, partialTick);
    }

    private void renderVanilla(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (list != null) {
            scrollAmount = list.getScrollAmount();
        }
        renderBackground(graphics);
        CrimeSprites.panel(graphics, panelLeft, panelTop, VANILLA_PANEL_W, panelHeight);
        ScreenText.drawFitted(graphics, font, title, panelLeft + 8, panelTop + 8,
                VANILLA_PANEL_W - 16, PanelColours.TEXT);
        if (menu.targetName() != null) {
            ScreenText.drawFitted(graphics, font, menu.targetName(), panelLeft + 8, panelTop + 20,
                    VANILLA_PANEL_W - 16, PanelColours.TEXT_MUTED);
        }
        if (extraHeader > 0) {
            renderExtraHeader(graphics, panelLeft + 8, panelTop + VANILLA_HEADER_H - 2, VANILLA_PANEL_W - 16);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderCinematic(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 170.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop, panelWidth, panelHeight, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font,
                panelLeft + panelWidth / 2, panelTop, panelWidth - 28, title, open);

        // Identify hovered action (if any) for live legal info preview
        ActionMenuEntry hoveredEntry = null;
        if (mouseY >= scrollViewTop && mouseY <= scrollViewBottom) {
            for (HitAction hit : hitActions) {
                if (hit.contains(mouseX, mouseY)) {
                    hoveredEntry = hit.entry();
                    break;
                }
            }
        }
        ActionMenuEntry contextEntry = hoveredEntry != null ? hoveredEntry
                : (selectedIndex >= 0 && selectedIndex < flatEntries.size() ? flatEntries.get(selectedIndex) : null);

        int cardX = panelLeft + 12;
        int cardW = panelWidth - 24;
        CrimeCinematicChrome.drawParchmentCard(graphics, cardX, headerTop, cardW, headerHeight, open);
        renderCinematicHeader(graphics, cardX, headerTop, cardW, headerHeight,
                mouseX, mouseY, open, contextEntry);

        // Scrollbar & row viewport geometry
        int viewportH = Math.max(24, scrollViewBottom - scrollViewTop);
        CrimeCinematicChrome.ScrollbarGeometry sb = maxCineScrollY > 0
                ? CrimeCinematicChrome.computeScrollbar(
                scrollViewLeft + scrollViewWidth - 11, scrollViewTop + 2, viewportH - 4,
                cineScrollY, maxCineScrollY, totalContentHeight, viewportH)
                : null;
        lastScrollbar = sb;
        int contentW = sb != null ? scrollViewWidth - 15 : scrollViewWidth;

        hitActions.clear();
        ActionMenuEntry tooltipEntry = null;

        graphics.enableScissor(scrollViewLeft, scrollViewTop, scrollViewLeft + contentW, scrollViewBottom);
        try {
            if (sections.isEmpty()) {
                ScreenText.drawFittedCentered(graphics, font,
                        Component.translatable("gui.mcacrime.context.no_actions"),
                        scrollViewLeft + contentW / 2, scrollViewTop + 14, contentW - 12,
                        CrimeCinematicPalette.TEXT_MUTED, false);
            } else {
                int flatIdx = 0;
                for (CategorySection section : sections) {
                    int secTop = scrollViewTop + section.contentTop() - cineScrollY;
                    int secBot = secTop + section.height();
                    if (secBot < scrollViewTop || secTop > scrollViewBottom) {
                        flatIdx += section.entries().size();
                        continue;
                    }
                    CrimeCinematicChrome.drawSectionWell(graphics, scrollViewLeft, secTop, contentW,
                            section.height(), open);
                    CrimeCinematicChrome.drawSectionHeader(graphics, font,
                            CrimeCinematicTextures.forCategory(section.category()),
                            Component.translatable(section.category().labelKey()),
                            scrollViewLeft + 2, secTop + 5, contentW - 4, open);

                    int rowY = secTop + CINE_SECTION_HDR_H;
                    int rowX = scrollViewLeft + CINE_WELL_PAD_X;
                    int rowW = contentW - CINE_WELL_PAD_X * 2;
                    for (ActionMenuEntry entry : section.entries()) {
                        HitAction hit = new HitAction(entry, flatIdx, rowX, rowY, rowW, CINE_ACTION_ROW_H);
                        hitActions.add(hit);
                        boolean isHovered = mouseY >= scrollViewTop && mouseY <= scrollViewBottom
                                && hit.contains(mouseX, mouseY);
                        boolean isSelected = flatIdx == selectedIndex;
                        boolean isPressed = flatIdx == pressedIndex && isHovered;
                        if (isHovered) {
                            tooltipEntry = entry;
                        }
                        renderActionRow(graphics, entry, rowX, rowY, rowW, CINE_ACTION_ROW_H,
                                isHovered, isSelected, isPressed, open);
                        rowY += CINE_ACTION_ROW_H + CINE_ACTION_GAP;
                        flatIdx++;
                    }
                }
            }
        } finally {
            graphics.disableScissor();
        }

        if (sb != null) {
            CrimeCinematicChrome.drawScrollbar(graphics, sb, mouseX, mouseY, draggingScrollbar, open);
        }

        // Draw child widgets (e.g. Self Restraint button) and keycap hint bar
        super.render(graphics, mouseX, mouseY, partialTick);
        renderFooterHints(graphics, open);

        if (tooltipEntry != null) {
            setTooltipForNextRenderPass(Tooltip.create(describe(tooltipEntry),
                    Component.translatable(tooltipEntry.descriptionKey())),
                    net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner.INSTANCE,
                    true);
        }
    }

    private void renderActionRow(GuiGraphics graphics, ActionMenuEntry entry,
                                 int x, int y, int w, int h,
                                 boolean hovered, boolean selected, boolean pressed, float alpha) {
        ResourceLocation bgTex;
        if (!entry.available()) {
            bgTex = hovered ? CrimeCinematicTextures.ROW_HOVER : CrimeCinematicTextures.ROW_DISABLED;
        } else if (pressed) {
            bgTex = CrimeCinematicTextures.ROW_PRESSED;
        } else if (selected || hovered) {
            bgTex = CrimeCinematicTextures.ROW_SELECTED_CYAN;
        } else {
            bgTex = CrimeCinematicTextures.ROW_IDLE;
        }
        CrimeNineSlice.draw(graphics, bgTex, 96, 28, 6, x, y, w, h, alpha);

        int iconSize = 14;
        float contentAlpha = entry.available() ? alpha : alpha * 0.65F;
        CrimeCinematicTextures.Icon actionIcon = CrimeCinematicTextures.forAction(
                entry.actionId().getPath(), entry.category());
        CrimeCinematicTextures.drawIcon(graphics, actionIcon, x + 7, y + (h - iconSize) / 2, iconSize, contentAlpha);

        Component durText = Component.translatable(entry.duration().labelKey());
        int durTextW = font.width(durText);
        int durBlockW = durTextW + 18;
        int rightEdge = x + w - 8;
        int stripeX = rightEdge - durBlockW - 6;

        // Vertical legality accent stripe before duration tag
        int legalityCol = CrimeCinematicPalette.withAlpha(0xFF000000 | entry.legality().rgb(), contentAlpha);
        graphics.fill(stripeX, y + 6, stripeX + 1, y + h - 6, legalityCol);

        CrimeCinematicTextures.Icon durIcon = entry.duration() == ActionDuration.INSTANT
                ? CrimeCinematicTextures.Icon.LIGHTNING
                : CrimeCinematicTextures.Icon.HOURGLASS;
        CrimeCinematicTextures.drawIcon(graphics, durIcon, stripeX + 6, y + (h - 12) / 2, 12, contentAlpha);
        int durCol = CrimeCinematicPalette.withAlpha(
                entry.available() ? CrimeCinematicPalette.TEXT_SECONDARY : CrimeCinematicPalette.TEXT_DISABLED,
                alpha);
        graphics.drawString(font, durText, rightEdge - durTextW, y + (h - font.lineHeight) / 2, durCol, false);

        int labelLeft = x + 7 + iconSize + 7;
        int labelMaxW = Math.max(24, stripeX - 6 - labelLeft);
        int labelColor;
        if (!entry.available()) {
            labelColor = CrimeCinematicPalette.TEXT_DISABLED;
        } else if (selected || hovered) {
            labelColor = CrimeCinematicPalette.TEXT_FOCUSED;
        } else {
            labelColor = CrimeCinematicPalette.TEXT_PRIMARY;
        }
        ScreenText.drawFitted(graphics, font, Component.translatable(entry.labelKey()),
                labelLeft, y + (h - font.lineHeight) / 2, labelMaxW,
                CrimeCinematicPalette.withAlpha(labelColor, alpha), true);
    }

    private void renderDefaultParchmentHeader(GuiGraphics graphics, int cardX, int cardY, int cardW, int cardH,
                                              int mouseX, int mouseY, float alpha,
                                              @Nullable ActionMenuEntry activeEntry) {
        int portraitSize = Math.min(46, cardH - 12);
        int portraitX = cardX + 8;
        int portraitY = cardY + (cardH - portraitSize) / 2;
        LivingEntity portraitEntity = ConversationsClientBridge.findLivingTarget(minecraft, menu.targetId());
        CrimePortraitRenderer.render(graphics, portraitX, portraitY, portraitSize, portraitEntity,
                mouseX, mouseY, alpha);

        int legalColW = Math.min(134, Math.max(106, cardW / 3));
        int dividerX = cardX + cardW - legalColW - 8;
        int midX = portraitX + portraitSize + 8;
        int midW = Math.max(40, dividerX - midX - 8);

        // Character identity (Name, Context Subtitle, Relation/Status)
        Component nameComp = menu.targetName() == null ? Component.empty() : menu.targetName();
        ScreenText.drawFitted(graphics, font, nameComp.copy().withStyle(s -> s.withBold(true)),
                midX, cardY + 10, midW,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, alpha), false);

        ActionMenuContext ctx = menu.context();
        Component subtitle = !ctx.subtitle().isBlank()
                ? Component.literal(localizeContext(ctx.subtitle(), " \u2022 ")).withStyle(s -> s.withItalic(true))
                : Component.translatable("gui.mcacrime.context.default_subtitle").withStyle(s -> s.withItalic(true));
        ScreenText.drawFitted(graphics, font, subtitle, midX, cardY + 23, midW,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, alpha), false);

        List<String> metaParts = new ArrayList<>();
        if (!ctx.relationSummary().isBlank()) {
            metaParts.add(localizeContext(ctx.relationSummary(), " | "));
        }
        if (ctx.masked()) {
            metaParts.add(Component.translatable("gui.mcacrime.context.masked_tag").getString());
        }
        String extraLine = !metaParts.isEmpty()
                ? String.join(" | ", metaParts)
                : Component.translatable(ctx.legalStatusKey()).getString();
        ScreenText.drawFitted(graphics, font, Component.literal(extraLine), midX, cardY + 37, midW,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK_MUTED, alpha), false);

        // Vertical sepia divider
        graphics.fill(dividerX, cardY + 8, dividerX + 1, cardY + cardH - 8,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_DIVIDER, alpha));

        // Right legal info column: Risk, Suspicion, Legality
        int rx = dividerX + 7;
        int rw = cardX + cardW - 8 - rx;
        int ink = CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PARCHMENT_INK, alpha);

        RiskReadout risk = resolveRisk(ctx, activeEntry);
        drawLegalStatRow(graphics, CrimeCinematicTextures.Icon.WARNING,
                Component.translatable("gui.mcacrime.context.risk_prefix"),
                risk.label(), rx, cardY + 10, rw, ink,
                CrimeCinematicPalette.withAlpha(risk.parchmentColor(), alpha), alpha);

        int scrutinyCol = switch (ctx.scrutiny()) {
            case CLEAR, LOW -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case ELEVATED -> CrimeCinematicPalette.PARCHMENT_AMBER;
            case HIGH, WANTED -> CrimeCinematicPalette.PARCHMENT_RED;
        };
        drawLegalStatRow(graphics, CrimeCinematicTextures.Icon.EYE,
                Component.translatable("gui.mcacrime.context.suspicion_prefix"),
                Component.translatable(ctx.scrutiny().labelKey()), rx, cardY + 25, rw, ink,
                CrimeCinematicPalette.withAlpha(scrutinyCol, alpha), alpha);

        Component legalityVal = activeEntry != null
                ? Component.translatable(activeEntry.legality().labelKey())
                : Component.translatable(ctx.legalStatusKey());
        int legalityCol = activeEntry == null ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : switch (activeEntry.legality()) {
            case LAWFUL -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case SUSPICIOUS -> CrimeCinematicPalette.PARCHMENT_AMBER;
            case CRIMINAL -> CrimeCinematicPalette.PARCHMENT_RED;
            case CONTEXTUAL -> CrimeCinematicPalette.PARCHMENT_BLUE;
        };
        drawLegalStatRow(graphics, CrimeCinematicTextures.Icon.GAVEL,
                Component.translatable("gui.mcacrime.context.legality_prefix"),
                legalityVal, rx, cardY + 40, rw, ink,
                CrimeCinematicPalette.withAlpha(legalityCol, alpha), alpha);

        // Legal hover breakdown (jurisdiction + witness visibility + witness heat note)
        if (mouseX >= dividerX && mouseX <= cardX + cardW - 6 && mouseY >= cardY + 4 && mouseY <= cardY + cardH - 4) {
            MutableComponent tip = Component.translatable("gui.mcacrime.context.jurisdiction_tip",
                    localizedJurisdiction(ctx.jurisdictionLabel()).isBlank() ? "-" : localizedJurisdiction(ctx.jurisdictionLabel()));
            tip.append("\n").append(Component.translatable("gui.mcacrime.context.witness_tip",
                    Component.translatable(ctx.witnesses().labelKey())));
            tip.append("\n").append(Component.translatable(
                    ctx.requireWitnessForHeat()
                            ? "gui.mcacrime.context.heat_witness_required"
                            : "gui.mcacrime.context.heat_strict"));
            List<CrimeGuiExtensions.ContextBadge> badges = CrimeGuiExtensions.collectContextBadges(
                    menu.kind(), portraitEntity);
            for (CrimeGuiExtensions.ContextBadge badge : badges) {
                tip.append("\n").append(badge.label());
            }
            setTooltipForNextRenderPass(Tooltip.create(tip),
                    net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner.INSTANCE, true);
        }
    }

    private void drawLegalStatRow(GuiGraphics graphics, CrimeCinematicTextures.Icon icon,
                                  Component prefix, Component value,
                                  int x, int y, int maxW, int prefixCol, int valueCol, float alpha) {
        CrimeCinematicTextures.drawIcon(graphics, icon, x, y - 1, 10, alpha);
        int textX = x + 13;
        int prefixW = font.width(prefix);
        if (prefixW + 10 >= maxW) {
            ScreenText.drawFitted(graphics, font, value, textX, y, Math.max(10, maxW - 13), valueCol, false);
            return;
        }
        graphics.drawString(font, prefix, textX, y, prefixCol, false);
        int valX = textX + prefixW + 3;
        int remW = Math.max(8, x + maxW - valX);
        ScreenText.drawFitted(graphics, font, value, valX, y, remW, valueCol, false);
    }

    private record RiskReadout(Component label, int parchmentColor) {
    }

    private static RiskReadout resolveRisk(ActionMenuContext ctx, @Nullable ActionMenuEntry activeEntry) {
        ActionMenuContext.RiskLevel level = ctx.baseRisk();
        if (activeEntry != null) {
            if (activeEntry.legality() == ActionLegality.LAWFUL) {
                level = ActionMenuContext.RiskLevel.NONE;
            } else if (activeEntry.legality() == ActionLegality.CRIMINAL) {
                if (level == ActionMenuContext.RiskLevel.LOW) {
                    level = ActionMenuContext.RiskLevel.MEDIUM;
                } else if (level == ActionMenuContext.RiskLevel.MEDIUM) {
                    level = ActionMenuContext.RiskLevel.HIGH;
                }
            }
        }
        int col = switch (level) {
            case NONE, LOW -> CrimeCinematicPalette.PARCHMENT_GREEN;
            case MEDIUM -> CrimeCinematicPalette.PARCHMENT_AMBER;
            case HIGH -> CrimeCinematicPalette.PARCHMENT_RED;
        };
        return new RiskReadout(Component.translatable(level.labelKey()), col);
    }

    private void renderFooterHints(GuiGraphics graphics, float alpha) {
        footerHitY = panelTop + panelHeight - 20;
        List<CrimeCinematicChrome.KeyHint> hints = List.of(
                new CrimeCinematicChrome.KeyHint("Enter", Component.translatable("gui.mcacrime.hint.select")),
                new CrimeCinematicChrome.KeyHint("W/S", Component.translatable("gui.mcacrime.hint.navigate")),
                new CrimeCinematicChrome.KeyHint("Backspace", Component.translatable("gui.mcacrime.hint.back")),
                new CrimeCinematicChrome.KeyHint("Esc", Component.translatable("gui.mcacrime.hint.close"))
        );
        int maxW = panelWidth - 20;
        CrimeCinematicChrome.drawKeycapFooter(graphics, font, panelLeft + panelWidth / 2,
                footerHitY, maxW, hints, alpha);

        // Record approximate clickable spans for Back and Close in case the player clicks the footer text
        int approxCenter = panelLeft + panelWidth / 2;
        lastCloseClickW = 54;
        lastCloseClickX = Math.min(panelLeft + panelWidth - 10 - lastCloseClickW, approxCenter + maxW / 2 - lastCloseClickW);
        lastBackClickW = 74;
        lastBackClickX = lastCloseClickX - lastBackClickW - 8;
    }
    // Keep the bounded packet fields readable by older peers. Translate only known labels.
    private static String localizedJurisdiction(String text) {
        return text.replace("(@capital)", "(" + Component.translatable("gui.mcacrime.context.tag.capital").getString() + ")");
    }

    private static String localizeContext(String text, String delimiter) {
        String[] parts = text.split(java.util.regex.Pattern.quote(delimiter), -1);
        for (int i = 0; i < parts.length; i++) {
            String label = parts[i];
            parts[i] = switch (label) {
                case "@guard" -> Component.translatable("gui.mcacrime.context.status.guard").getString();
                case "@npc", "@spouse", "@parent", "@child", "@sibling", "@on_duty" ->
                        Component.translatable("gui.mcacrime.context.tag." + label.substring(1)).getString();
                default -> {
                    if (label.startsWith("@standing:")) {
                        yield Component.translatable("gui.mcacrime.context.tag.standing", label.substring(10)).getString();
                    }
                    if (label.startsWith("@profession:")) {
                        String[] prof = label.split(":", 4);
                        if (prof.length == 4) {
                            String id = "minecraft".equals(prof[1]) ? prof[2] : prof[1] + "." + prof[2];
                            yield Component.translatableWithFallback("entity.minecraft.villager." + id, prof[3]).getString();
                        }
                    }
                    yield label;
                }
            };
        }
        return String.join(delimiter, parts);
    }
}
