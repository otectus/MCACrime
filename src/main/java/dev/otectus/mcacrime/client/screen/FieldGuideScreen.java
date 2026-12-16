package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.help.GuideBlock;
import dev.otectus.mcacrime.help.GuideChapter;
import dev.otectus.mcacrime.help.GuideText;
import dev.otectus.mcacrime.network.ServerRulesView;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The field guide (0.8.0 review B1). Contents and search on the left, the chapter on the right.
 *
 * <p>Everything it says comes from {@link GuideChapter} (the same registry {@code /crime guide} prints), from
 * the recipes this client was sent by the server (so a datapack that changes a recipe changes the picture), and
 * from {@link ServerRulesView} (the server's effective rules; "server rules unavailable" without them, never this
 * client's own COMMON config). It decides nothing and sends nothing.
 *
 * <p>Keyboard: Up/Down, Page Up/Down, Home/End scroll; Alt+Left/Right go back and forward; [ and ] move between
 * chapters; Ctrl+F searches; Enter in the search box opens the first match; Esc closes. The Read aloud button
 * speaks the chapter through the game narrator.
 */
public final class FieldGuideScreen extends Screen {

    private static final int MARGIN = 8;
    private static final int ROW = 11;
    private static final int SLOT = 18;
    private static final int PANEL = 0xE014100C;
    private static final int PANEL_EDGE = 0xFF4A3724;
    private static final int TEXT = 0xFFF2ECE1;
    private static final int MUTED = 0xFFB0A698;
    private static final int HEADING = 0xFFF5D88B;
    private static final int LINK = 0xFFE8C374;

    /** Where the reader left off this session. Presentation state only; nothing is stored on the server. */
    @Nullable
    private static GuideChapter lastRead;

    @Nullable
    private final Screen parent;
    private GuideChapter chapter;
    private final Deque<GuideChapter> back = new ArrayDeque<>();
    private final Deque<GuideChapter> forward = new ArrayDeque<>();
    private final Map<GuideChapter, String> searchText = new EnumMap<>(GuideChapter.class);

    private EditBox search;
    private net.minecraft.client.gui.components.AbstractButton backButton;
    private net.minecraft.client.gui.components.AbstractButton forwardButton;
    private List<GuideChapter> listed = List.of(GuideChapter.values());
    private final List<Row> rows = new ArrayList<>();
    private int contentHeight;
    private double scroll;
    private double listScroll;

    private int panelLeft;
    private int panelTop;
    private int panelW;
    private int panelH;
    private int listX;
    private int listY;
    private int listW;
    private int listH;
    private int bodyX;
    private int bodyY;
    private int bodyW;
    private int bodyH;

    public FieldGuideScreen(@Nullable GuideChapter chapter, @Nullable Screen parent) {
        super(Component.translatable("mcacrime.guide.title"));
        this.parent = parent;
        this.chapter = chapter != null ? chapter : lastRead != null ? lastRead : GuideChapter.FIRST_STEPS;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    // --- layout --------------------------------------------------------------------------------------------

    @Override
    protected void init() {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int topReserve = cinematic ? 28 : 0;
        panelLeft = cinematic ? 10 : 0;
        panelTop = cinematic ? topReserve : 0;
        panelW = cinematic ? Math.max(260, width - 20) : width;
        panelH = cinematic ? Math.max(180, height - topReserve - 8) : height;

        int innerLeft = panelLeft + (cinematic ? 12 : MARGIN);
        int innerTop = panelTop + (cinematic ? 20 : MARGIN);
        int innerRight = panelLeft + panelW - (cinematic ? 12 : MARGIN);
        int innerBottom = panelTop + panelH - (cinematic ? 10 : MARGIN);

        listW = Math.max(110, Math.min(170, (innerRight - innerLeft) / 4));
        listX = innerLeft;
        listY = innerTop + 22;
        listH = innerBottom - listY - 24;
        bodyX = listX + listW + MARGIN;
        bodyY = innerTop + 14;
        bodyW = innerRight - bodyX;
        bodyH = innerBottom - bodyY - 24;

        String query = search == null ? "" : search.getValue();
        search = new EditBox(font,
                listX + (cinematic ? 3 : 0),
                innerTop + (cinematic ? 3 : 0),
                listW - (cinematic ? 16 : 0),
                cinematic ? 10 : 16,
                Component.translatable("mcacrime.guide.search"));
        if (cinematic) {
            search.setBordered(false);
            search.setTextColor(CrimeCinematicPalette.TEXT_PRIMARY);
            search.setTextColorUneditable(CrimeCinematicPalette.TEXT_MUTED);
        }
        search.setHint(Component.translatable("mcacrime.guide.search")
                .withStyle(s -> s.withColor(cinematic ? CrimeCinematicPalette.TEXT_MUTED : 0x555555)));
        search.setMaxLength(64);
        search.setValue(query);
        search.setResponder(this::filter);
        addRenderableWidget(search);

        int y = innerBottom - 20;
        int doneW = 54;
        int doneX = innerRight - doneW;
        int avail = Math.max(132, doneX - 4 - bodyX);
        int gap = 4;
        int[] pref = {60, 60, 80, 80};
        int sumPref = pref[0] + pref[1] + pref[2] + pref[3];
        int totalBtns = avail - gap * 3;
        int[] widths = new int[4];
        if (totalBtns >= sumPref) {
            widths = pref;
        } else {
            int used = 0;
            for (int i = 0; i < 4; i++) {
                widths[i] = i < 3 ? Math.max(28, (pref[i] * totalBtns) / sumPref) : Math.max(28, totalBtns - used);
                used += widths[i];
            }
        }
        int x = bodyX;
        backButton = addRenderableWidget(guideBtn(x, y, widths[0], 20,
                Component.translatable("mcacrime.guide.back"), this::goBack));
        x += widths[0] + gap;
        forwardButton = addRenderableWidget(guideBtn(x, y, widths[1], 20,
                Component.translatable("mcacrime.guide.forward"), this::goForward));
        x += widths[1] + gap;
        addRenderableWidget(guideBtn(x, y, widths[2], 20,
                Component.translatable("mcacrime.guide.read_aloud"), this::readAloud));
        x += widths[2] + gap;
        addRenderableWidget(guideBtn(x, y, widths[3], 20,
                Component.translatable("mcacrime.guide.next_button"), () -> open(chapter.next(), true)));
        addRenderableWidget(guideBtn(doneX, y, doneW, 20,
                Component.translatable("gui.done"), this::onClose));
        filter(search.getValue());
        ensureChapterVisible();
        layout();
    }

    private net.minecraft.client.gui.components.AbstractButton guideBtn(
            int x, int y, int w, int h, Component msg, Runnable action) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, w, h, msg, b -> action.run());
        }
        return Button.builder(msg, b -> action.run()).bounds(x, y, w, h).build();
    }

    /** Rebuilds the current chapter's live server-rule rows when {@code ServerRulesS2CPacket} updates. */
    public void refreshRules() {
        searchText.clear();
        layout();
        if (search != null) {
            filter(search.getValue());
        }
    }

    /** Lays the chapter out as rows for the current width. */
    private void layout() {
        rows.clear();
        int wrap = Math.max(60, bodyW - 12);
        boolean operator = minecraft != null && minecraft.player != null;
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int headingCol = cinematic ? CrimeCinematicPalette.PARCHMENT_AMBER : HEADING;
        int bodyCol = cinematic ? CrimeCinematicPalette.PARCHMENT_INK : TEXT;
        int mutedCol = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : MUTED;

        for (GuideBlock block : chapter.blocks()) {
            if (block instanceof GuideBlock.Heading heading) {
                gap(4);
                text(Component.translatable(heading.key()), headingCol, 0, wrap);
            } else if (block instanceof GuideBlock.Text text) {
                Component line = Component.translatable(text.key(), GuideText.keybinds(text.keybinds()));
                text(cinematic ? parchmentSafe(line) : line, bodyCol, 0, wrap);
                gap(2);
            } else if (block instanceof GuideBlock.Step step) {
                List<Component> lines = GuideText.step(step);
                text(cinematic ? parchmentSafe(lines.get(0)) : lines.get(0), bodyCol, 0, wrap);
                for (int i = 1; i < lines.size(); i++) {
                    text(cinematic ? parchmentSafe(lines.get(i)) : lines.get(i), mutedCol, 8, wrap - 8);
                }
                gap(3);
            } else if (block instanceof GuideBlock.Items items) {
                List<ItemStack> stacks = new ArrayList<>();
                for (String id : items.itemIds()) {
                    ItemStack stack = GuideText.stack(id);
                    if (!stack.isEmpty()) {
                        stacks.add(stack);
                    }
                }
                if (!stacks.isEmpty()) {
                    rows.add(new ItemsRow(stacks));
                }
            } else if (block instanceof GuideBlock.Recipe recipe) {
                rows.add(new RecipeRow(recipe.recipeId()));
            } else if (block instanceof GuideBlock.Diagram diagram) {
                rows.add(diagramRow(diagram, wrap));
            } else if (block instanceof GuideBlock.Command command) {
                if (command.permission() <= 0 || operator && minecraft.player.hasPermissions(command.permission())) {
                    text(Component.literal(command.command())
                            .withStyle(s -> s.withColor(cinematic ? CrimeCinematicPalette.PARCHMENT_RED : 0xFFFF55))
                            .append(" ")
                            .append(Component.translatable(command.key())
                                    .withStyle(s -> s.withColor(cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : 0xAAAAAA))),
                            bodyCol, 0, wrap);
                }
            } else if (block instanceof GuideBlock.Live) {
                gap(4);
                text(Component.translatable("mcacrime.guide.rules.header"), headingCol, 0, wrap);
                if (!ServerRulesView.available()) {
                    text(Component.translatable("mcacrime.guide.rules.unavailable"), mutedCol, 8, wrap - 8);
                } else {
                    for (String rule : GuideText.rules(chapter)) {
                        Component ruleLine = Component.translatable(GuideText.ruleKey(rule),
                                GuideText.ruleValue(ServerRulesView.value(rule).orElse(null)));
                        text(cinematic ? parchmentSafe(ruleLine) : ruleLine, mutedCol, 8, wrap - 8);
                    }
                }
            }
        }
        gap(6);
        rows.add(linkRow(Component.translatable("mcacrime.guide.related"), chapter.related(), wrap));
        rows.add(linkRow(Component.translatable("mcacrime.guide.next_label"), List.of(chapter.next()), wrap));
        contentHeight = 0;
        for (Row row : rows) {
            contentHeight += row.height();
        }
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        updateButtons();
    }

    private void text(Component component, int color, int indent, int wrap) {
        for (FormattedCharSequence line : font.split(component, Math.max(20, wrap))) {
            rows.add(new TextRow(line, color, indent));
        }
    }

    private void gap(int pixels) {
        rows.add(new GapRow(pixels));
    }

    private LinkRow linkRow(Component label, List<GuideChapter> targets, int wrap) {
        int curX = font.width(label) + 6;
        int curY = 0;
        boolean lineHasItem = curX > 6;
        List<LinkHit> hits = new ArrayList<>(targets.size());
        for (GuideChapter target : targets) {
            Component title = Component.translatable(target.titleKey());
            int titleW = font.width(title);
            if (lineHasItem && curX + titleW > wrap) {
                curX = Math.min(8, Math.max(0, wrap - 20));
                curY += ROW + 2;
                lineHasItem = false;
            }
            int maxTargetW = Math.max(20, wrap - curX);
            int hitW = Math.min(titleW, maxTargetW);
            hits.add(new LinkHit(target, title, curX, curY, hitW));
            curX += hitW + 10;
            lineHasItem = true;
        }
        return new LinkRow(label, hits, curY + ROW + 2);
    }

    private DiagramRow diagramRow(GuideBlock.Diagram diagram, int wrap) {
        int cells = Math.max(1, diagram.cells().size());
        int cellW = Math.max(40, Math.min(90, wrap / cells));
        List<ItemStack> stacks = new ArrayList<>();
        List<List<FormattedCharSequence>> captions = new ArrayList<>();
        int captionLines = 1;
        for (GuideBlock.Diagram.Cell cell : diagram.cells()) {
            stacks.add(GuideText.stack(cell.itemId()));
            List<FormattedCharSequence> caption = font.split(Component.translatable(cell.captionKey()), cellW - 4);
            captions.add(caption);
            captionLines = Math.max(captionLines, caption.size());
        }
        return new DiagramRow(stacks, captions, cellW, SLOT + 2 + captionLines * ROW + 4);
    }

    // --- navigation ----------------------------------------------------------------------------------------

    private void open(GuideChapter next, boolean remember) {
        if (next == null || next == chapter) {
            return;
        }
        if (remember) {
            back.push(chapter);
            forward.clear();
        }
        chapter = next;
        lastRead = next;
        scroll = 0;
        ensureChapterVisible();
        layout();
        triggerImmediateNarration(false);
    }

    private void goBack() {
        if (!back.isEmpty()) {
            forward.push(chapter);
            GuideChapter previous = back.pop();
            chapter = previous;
            lastRead = previous;
            scroll = 0;
            ensureChapterVisible();
            layout();
        }
    }

    private void goForward() {
        if (!forward.isEmpty()) {
            back.push(chapter);
            GuideChapter next = forward.pop();
            chapter = next;
            lastRead = next;
            scroll = 0;
            ensureChapterVisible();
            layout();
        }
    }

    private void updateButtons() {
        if (backButton != null) {
            backButton.active = !back.isEmpty();
        }
        if (forwardButton != null) {
            forwardButton.active = !forward.isEmpty();
        }
    }

    private void filter(String query) {
        String wanted = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) {
            listed = List.of(GuideChapter.values());
            listScroll = Math.max(0, Math.min(listMaxScroll(), listScroll));
            return;
        }
        List<GuideChapter> matches = new ArrayList<>();
        for (GuideChapter each : GuideChapter.values()) {
            if (searchable(each).contains(wanted)) {
                matches.add(each);
            }
        }
        listed = matches;
        listScroll = Math.max(0, Math.min(listMaxScroll(), listScroll));
    }

    private void ensureChapterVisible() {
        int index = listed.indexOf(chapter);
        if (index < 0) {
            return;
        }
        int rowTop = 2 + index * (ROW + 2);
        int rowBottom = rowTop + ROW;
        if (rowTop < listScroll) {
            listScroll = rowTop - 2;
        } else if (rowBottom > listScroll + listH) {
            listScroll = rowBottom - listH + 2;
        }
        listScroll = Math.max(0, Math.min(listMaxScroll(), listScroll));
    }

    /** Everything a chapter says, in this client's language, lower case. Built once per chapter per screen. */
    private String searchable(GuideChapter each) {
        return searchText.computeIfAbsent(each, unused -> {
            StringBuilder text = new StringBuilder(each.id()).append(' ');
            each.aliases().forEach(alias -> text.append(alias).append(' '));
            for (String key : each.contentKeys()) {
                text.append(I18n.get(key)).append(' ');
            }
            return text.toString().toLowerCase(Locale.ROOT);
        });
    }

    private void readAloud() {
        if (minecraft == null) {
            return;
        }
        MutableComponent all = Component.translatable(chapter.titleKey()).append(". ");
        java.util.function.Function<String, String> rules = null;
        if (ServerRulesView.available()) {
            rules = rule -> ServerRulesView.value(rule).orElse(null);
        }
        for (Component line : GuideText.lines(chapter, rules,
                level -> minecraft.player != null && minecraft.player.hasPermissions(level),
                id -> Component.translatable("mcacrime.guide.recipe.see_screen"), List.of())) {
            all.append(line).append(". ");
        }
        minecraft.getNarrator().sayNow(all);
    }

    // --- input ---------------------------------------------------------------------------------------------

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (search.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (!listed.isEmpty()) {
                    open(listed.get(0), true);
                }
                search.setFocused(false);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                search.setFocused(false);
                return true;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        if (key == GLFW.GLFW_KEY_F && hasControlDown()) {
            setFocused(search);
            search.setFocused(true);
            return true;
        }
        if (hasAltDown() && key == GLFW.GLFW_KEY_LEFT) {
            goBack();
            return true;
        }
        if (hasAltDown() && key == GLFW.GLFW_KEY_RIGHT) {
            goForward();
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_UP -> scrollBy(-ROW);
            case GLFW.GLFW_KEY_DOWN -> scrollBy(ROW);
            case GLFW.GLFW_KEY_PAGE_UP -> scrollBy(-(bodyH - ROW));
            case GLFW.GLFW_KEY_PAGE_DOWN -> scrollBy(bodyH - ROW);
            case GLFW.GLFW_KEY_HOME -> scroll = 0;
            case GLFW.GLFW_KEY_END -> scroll = maxScroll();
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> open(chapter.next(), true);
            case GLFW.GLFW_KEY_LEFT_BRACKET -> open(previous(chapter), true);
            default -> {
                return super.keyPressed(key, scanCode, modifiers);
            }
        }
        return true;
    }

    private static GuideChapter previous(GuideChapter of) {
        GuideChapter[] all = GuideChapter.values();
        return all[(of.ordinal() + all.length - 1) % all.length];
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= listX && mouseX < listX + listW && mouseY >= listY && mouseY < listY + listH) {
            listScroll = Math.max(0, Math.min(listMaxScroll(), listScroll - scrollY * (ROW + 2)));
            return true;
        }
        if (mouseX >= bodyX && mouseX <= bodyX + bodyW) {
            scrollBy(-scrollY * ROW * 3);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= listX && mouseX < listX + listW && mouseY >= listY + 2 && mouseY < listY + listH) {
            int index = (int) ((mouseY - listY + listScroll - 2) / (ROW + 2));
            if (index >= 0 && index < listed.size()) {
                open(listed.get(index), true);
                return true;
            }
        }
        if (button == 0 && mouseX >= bodyX && mouseX < bodyX + bodyW && mouseY >= bodyY && mouseY < bodyY + bodyH) {
            GuideChapter link = linkAt(mouseX, mouseY);
            if (link != null) {
                open(link, true);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void scrollBy(double amount) {
        scroll = Math.max(0, Math.min(maxScroll(), scroll + amount));
    }

    private int maxScroll() {
        return Math.max(0, contentHeight - bodyH + 4);
    }

    private int listMaxScroll() {
        return Math.max(0, listed.size() * (ROW + 2) + 2 - listH);
    }

    @Nullable
    private GuideChapter linkAt(double mouseX, double mouseY) {
        int y = bodyY + 2 - (int) scroll;
        int x = bodyX + 6;
        for (Row row : rows) {
            if (row instanceof LinkRow link && mouseY >= y && mouseY < y + row.height()) {
                for (LinkHit hit : link.hits()) {
                    int lx = x + hit.relX();
                    int ly = y + hit.relY();
                    if (mouseX >= lx && mouseX < lx + hit.width() && mouseY >= ly && mouseY < ly + ROW) {
                        return hit.target();
                    }
                }
            }
            y += row.height();
        }
        return null;
    }

    // --- drawing -------------------------------------------------------------------------------------------

    /** The item under the cursor in the body this frame, for the tooltip drawn after the widgets. */
    @Nullable
    private ItemStack hoveredThisFrame;

    /**
     * The panels, the chapter list and the body. Drawn from {@code renderBackground} because 1.21.1's
     * {@code Screen.render} calls it itself, before the widgets: drawn in {@code render}, the page would either be
     * painted over by the background or blur twice in one frame.
     */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        if (cinematic) {
            CrimeCinematicChrome.drawBackdropDim(graphics, width, height, 1.0F);
            CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop, panelW, panelH, 1.0F);
            CrimeCinematicChrome.drawHeaderBanner(graphics, font, panelLeft + panelW / 2, panelTop,
                    panelW - 32, title, 1.0F);
            int wellX = listX;
            int wellY = search.getY() - 3;
            int wellW = listW;
            int wellH = 15;
            CrimeCinematicChrome.drawSectionWell(graphics, wellX, wellY, wellW, wellH, 1.0F);
            if (search.isFocused()) {
                graphics.fill(wellX, wellY, wellX + wellW, wellY + 1, CrimeCinematicPalette.GOLD_BRIGHT);
                graphics.fill(wellX, wellY + wellH - 1, wellX + wellW, wellY + wellH, CrimeCinematicPalette.GOLD_BRIGHT);
                graphics.fill(wellX, wellY, wellX + 1, wellY + wellH, CrimeCinematicPalette.GOLD_BRIGHT);
                graphics.fill(wellX + wellW - 1, wellY, wellX + wellW, wellY + wellH, CrimeCinematicPalette.GOLD_BRIGHT);
            }
            if (search.getValue().isEmpty()) {
                CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.MAGNIFIER,
                        wellX + wellW - 13, wellY + 2, 10, 0.85F);
            }
            CrimeCinematicChrome.drawSectionWell(graphics, listX - 4, listY - 4, listW + 8, listH + 8, 1.0F);
            CrimeCinematicChrome.drawParchmentCard(graphics, bodyX - 4, bodyY - 4, bodyW + 8, bodyH + 8, 1.0F);
        } else {
            super.renderBackground(graphics, mouseX, mouseY, partialTick);
            panel(graphics, listX - 2, listY - 2, listW + 4, listH + 4);
            panel(graphics, bodyX - 2, bodyY - 2, bodyW + 4, bodyH + 4);
        }
        drawContents(graphics, mouseX, mouseY);
        ScreenText.drawFitted(graphics, font,
                Component.translatable(chapter.titleKey()).withStyle(ChatFormatting.BOLD),
                bodyX, bodyY - 13, bodyW,
                cinematic ? CrimeCinematicPalette.GOLD_SPEAKER : HEADING, cinematic);
        hoveredThisFrame = drawBody(graphics, mouseX, mouseY);
        List<FormattedCharSequence> keyLines = font.split(Component.translatable("mcacrime.guide.keys"), listW);
        int keyY = (cinematic ? panelTop + panelH - 10 : height - MARGIN) - 19;
        for (int i = 0; i < Math.min(2, keyLines.size()); i++) {
            graphics.drawString(font, keyLines.get(i), listX, keyY + i * 9,
                    cinematic ? CrimeCinematicPalette.TEXT_SECONDARY : MUTED, false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        ItemStack hovered = hoveredThisFrame;
        if (hovered != null && !hovered.isEmpty()) {
            graphics.renderTooltip(font, hovered, mouseX, mouseY);
        }
    }

    private void panel(GuiGraphics graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + h, PANEL);
        graphics.fill(x, y, x + w, y + 1, PANEL_EDGE);
        graphics.fill(x, y + h - 1, x + w, y + h, PANEL_EDGE);
        graphics.fill(x, y, x + 1, y + h, PANEL_EDGE);
        graphics.fill(x + w - 1, y, x + w, y + h, PANEL_EDGE);
    }

    private void drawContents(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = listY + 2 - (int) listScroll;
        if (listed.isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("mcacrime.guide.search.none"),
                    listX + 4, listY + 2, Math.max(20, listW - 8), Math.max(font.lineHeight, listH - 4),
                    ROW, MUTED, false);
            return;
        }
        int listMax = listMaxScroll();
        int textRightMargin = listMax > 0 ? 10 : 8;
        boolean cinematic = CrimeGuiTheme.isCinematic();
        graphics.enableScissor(listX, listY, listX + listW, listY + listH);
        for (GuideChapter each : listed) {
            if (y + ROW >= listY && y <= listY + listH) {
                boolean current = each == chapter;
                boolean hover = mouseX >= listX && mouseX < listX + listW && mouseY >= listY && mouseY < listY + listH
                        && mouseY >= y - 1 && mouseY < y + ROW + 1;
                if (current || hover) {
                    if (cinematic) {
                        ResourceLocation rowTex = current
                                ? CrimeCinematicTextures.ROW_SELECTED_CYAN
                                : CrimeCinematicTextures.ROW_HOVER;
                        CrimeNineSlice.draw(graphics, rowTex, 96, 28, 6,
                                listX, y - 1, listW - (listMax > 0 ? 8 : 0), ROW + 1, 1.0F);
                    } else {
                        graphics.fill(listX, y - 1, listX + listW, y + ROW, current ? 0x60FFC857 : 0x30FFFFFF);
                    }
                }
                int titleCol = cinematic
                        ? (current ? CrimeCinematicPalette.GOLD_SPEAKER : CrimeCinematicPalette.TEXT_PRIMARY)
                        : (current ? HEADING : TEXT);
                ScreenText.drawFitted(graphics, font, Component.translatable(each.titleKey()),
                        listX + 4, y + 1, Math.max(10, listW - textRightMargin), titleCol);
            }
            y += ROW + 2;
        }
        graphics.disableScissor();
        if (listMax > 0) {
            int contentH = listed.size() * (ROW + 2) + 2;
            int track = Math.max(12, listH - 4);
            int thumb = Math.max(12, track * listH / Math.max(listH, contentH));
            int top = listY + 2 + (int) ((track - thumb) * (listScroll / Math.max(1, listMax)));
            if (cinematic) {
                int trackX = listX + listW - 6;
                graphics.fill(trackX - 1, listY + 1, trackX + 7, listY + listH - 1,
                        CrimeCinematicPalette.SCROLL_TRACK_EDGE);
                graphics.fill(trackX, listY + 2, trackX + 6, listY + listH - 2,
                        CrimeCinematicPalette.SCROLL_TRACK_BG);
                CrimeCinematicTextures.drawScrollThumb(graphics, trackX, top, thumb, 1.0F);
            } else {
                graphics.fill(listX + listW - 3, top, listX + listW - 1, top + thumb, 0xA0FFFFFF);
            }
        }
    }

    @Nullable
    private ItemStack drawBody(GuiGraphics graphics, int mouseX, int mouseY) {
        ItemStack hovered = null;
        graphics.enableScissor(bodyX, bodyY, bodyX + bodyW, bodyY + bodyH);
        int y = bodyY + 2 - (int) scroll;
        int x = bodyX + 6;
        for (Row row : rows) {
            int h = row.height();
            if (y + h >= bodyY && y <= bodyY + bodyH) {
                ItemStack over = drawRow(graphics, row, x, y, mouseX, mouseY);
                if (over != null) {
                    hovered = over;
                }
            }
            y += h;
        }
        graphics.disableScissor();
        if (contentHeight > bodyH) {
            int track = bodyH - 4;
            int thumb = Math.max(12, track * bodyH / contentHeight);
            int top = bodyY + 2 + (int) ((track - thumb) * (scroll / Math.max(1, maxScroll())));
            if (CrimeGuiTheme.isCinematic()) {
                int trackX = bodyX + bodyW - 6;
                graphics.fill(trackX - 1, bodyY + 1, trackX + 7, bodyY + bodyH - 1,
                        CrimeCinematicPalette.SCROLL_TRACK_EDGE);
                graphics.fill(trackX, bodyY + 2, trackX + 6, bodyY + bodyH - 2,
                        CrimeCinematicPalette.SCROLL_TRACK_BG);
                CrimeCinematicTextures.drawScrollThumb(graphics, trackX, top, thumb, 1.0F);
            } else {
                graphics.fill(bodyX + bodyW - 4, top, bodyX + bodyW - 2, top + thumb, 0xA0FFFFFF);
            }
        }
        boolean inside = mouseY >= bodyY && mouseY <= bodyY + bodyH;
        return inside ? hovered : null;
    }

    @Nullable
    private ItemStack drawRow(GuiGraphics graphics, Row row, int x, int y, int mouseX, int mouseY) {
        if (row instanceof TextRow text) {
            graphics.drawString(font, text.line(), x + text.indent(), y, text.color(), false);
        } else if (row instanceof ItemsRow items) {
            int ix = x;
            ItemStack over = null;
            for (ItemStack stack : items.stacks()) {
                graphics.renderItem(stack, ix, y);
                if (mouseX >= ix && mouseX < ix + 16 && mouseY >= y && mouseY < y + 16) {
                    over = stack;
                }
                ix += SLOT + 2;
            }
            return over;
        } else if (row instanceof RecipeRow recipe) {
            return drawRecipe(graphics, recipe.recipeId(), x, y, mouseX, mouseY);
        } else if (row instanceof DiagramRow diagram) {
            boolean cinematic = CrimeGuiTheme.isCinematic();
            int capColor = cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : MUTED;
            ItemStack over = null;
            for (int i = 0; i < diagram.stacks().size(); i++) {
                int cx = x + i * diagram.cellWidth();
                ItemStack stack = diagram.stacks().get(i);
                int iconX = cx + (diagram.cellWidth() - 16) / 2 - 6;
                if (!stack.isEmpty()) {
                    graphics.renderItem(stack, iconX, y);
                    if (mouseX >= iconX && mouseX < iconX + 16 && mouseY >= y && mouseY < y + 16) {
                        over = stack;
                    }
                }
                if (i + 1 < diagram.stacks().size()) {
                    graphics.drawString(font, "\u2192", cx + diagram.cellWidth() - 10, y + 4, capColor, false);
                }
                int ly = y + SLOT + 2;
                for (FormattedCharSequence line : diagram.captions().get(i)) {
                    graphics.drawString(font, line, cx, ly, capColor, false);
                    ly += ROW;
                }
            }
            return over;
        } else if (row instanceof LinkRow link) {
            boolean cinematic = CrimeGuiTheme.isCinematic();
            int maxW = Math.max(40, bodyW - 12);
            ScreenText.drawFitted(graphics, font, link.label(), x, y, maxW,
                    cinematic ? CrimeCinematicPalette.PARCHMENT_INK_MUTED : MUTED);
            for (LinkHit hit : link.hits()) {
                int lx = x + hit.relX();
                int ly = y + hit.relY();
                boolean hover = mouseY >= ly && mouseY < ly + ROW && mouseX >= lx && mouseX < lx + hit.width();
                Component styled = hit.title().copy().withStyle(hover ? ChatFormatting.UNDERLINE : ChatFormatting.RESET);
                ScreenText.drawFitted(graphics, font, styled, lx, ly, hit.width(),
                        cinematic ? CrimeCinematicPalette.PARCHMENT_BLUE : LINK);
            }
        }
        return null;
    }

    /** One loaded recipe: the grid, an arrow and the result. Never asserts a recipe the server did not send. */
    @Nullable
    private ItemStack drawRecipe(GuiGraphics graphics, String id, int x, int y, int mouseX, int mouseY) {
        int maxW = Math.max(40, bodyW - 12);
        Recipe<?> recipe = loaded(id);
        if (recipe == null) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("mcacrime.guide.recipe.missing", id),
                    x, y + 2, maxW, SLOT * 3, ROW, MUTED, false);
            return null;
        }
        var access = minecraft == null || minecraft.level == null ? null : minecraft.level.registryAccess();
        ItemStack result = access == null ? ItemStack.EMPTY : recipe.getResultItem(access);
        if (result.isEmpty()) {
            ScreenText.drawWrapped(graphics, font, Component.translatable("mcacrime.guide.recipe.special"),
                    x, y + 2, maxW, SLOT * 3, ROW, MUTED, false);
            return null;
        }
        List<Ingredient> ingredients = recipe.getIngredients();
        ItemStack over = null;
        int gridW = 3;
        int gridH = 3;
        boolean single = recipe instanceof AbstractCookingRecipe || recipe instanceof SingleItemRecipe;
        if (single) {
            gridW = 1;
            gridH = 1;
        }
        int shapedW = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : 0;
        long tick = Util.getMillis() / 1000L;
        for (int i = 0; i < ingredients.size() && i < 9; i++) {
            int column = shapedW > 0 ? i % shapedW : i % gridW;
            int line = shapedW > 0 ? i / shapedW : i / gridW;
            int sx = x + column * SLOT;
            int sy = y + line * SLOT;
            slot(graphics, sx, sy);
            ItemStack[] options = ingredients.get(i).getItems();
            if (options.length > 0) {
                ItemStack shown = options[(int) (tick % options.length)];
                graphics.renderItem(shown, sx + 1, sy + 1);
                if (mouseX >= sx && mouseX < sx + SLOT && mouseY >= sy && mouseY < sy + SLOT) {
                    over = shown;
                }
            }
        }
        for (int i = ingredients.size(); i < gridW * gridH; i++) {
            slot(graphics, x + (i % gridW) * SLOT, y + (i / gridW) * SLOT);
        }
        int arrowX = x + gridW * SLOT + 8;
        int midY = y + (gridH * SLOT) / 2 - 4;
        graphics.drawString(font, single ? "♨ →" : "→", arrowX, midY,
                CrimeGuiTheme.isCinematic() ? CrimeCinematicPalette.PARCHMENT_INK : TEXT, false);
        int resultX = arrowX + (single ? 26 : 16);
        slot(graphics, resultX, midY - 5);
        graphics.renderItem(result, resultX + 1, midY - 4);
        graphics.renderItemDecorations(font, result, resultX + 1, midY - 4);
        if (mouseX >= resultX && mouseX < resultX + SLOT && mouseY >= midY - 5 && mouseY < midY + 13) {
            over = result;
        }
        int nameX = resultX + SLOT + 6;
        int nameMaxW = Math.max(24, bodyX + bodyW - 6 - nameX);
        ScreenText.drawWrapped(graphics, font, result.getHoverName(), nameX, midY, nameMaxW,
                Math.max(font.lineHeight, SLOT * 3 - (midY - y)), ROW,
                CrimeGuiTheme.isCinematic() ? CrimeCinematicPalette.PARCHMENT_INK : TEXT, false);
        return over;
    }

    private void slot(GuiGraphics graphics, int x, int y) {
        if (CrimeGuiTheme.isCinematic()) {
            graphics.fill(x, y, x + SLOT, y + SLOT, 0xFFB59668);
            graphics.fill(x, y, x + SLOT - 1, y + SLOT - 1, 0xFF5A3E1A);
            graphics.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xFF2D2016);
        } else {
            graphics.fill(x, y, x + SLOT, y + SLOT, 0xFF8B8B8B);
            graphics.fill(x, y, x + SLOT - 1, y + SLOT - 1, 0xFF373737);
            graphics.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, 0xFF555555);
        }
    }

    @Nullable
    private Recipe<?> loaded(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        if (key == null || minecraft == null || minecraft.level == null) {
            return null;
        }
        return minecraft.level.getRecipeManager().byKey(key).map(RecipeHolder::value).orElse(null);
    }

    // --- narration and lifecycle -----------------------------------------------------------------------------

    @Override
    protected void updateNarrationState(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("mcacrime.guide.narration",
                Component.translatable(chapter.titleKey()), Component.translatable(chapter.summaryKey())));
        super.updateNarratedWidget(output);
    }

    private static Component parchmentSafe(Component src) {
        MutableComponent out = Component.empty();
        src.visit((style, str) -> {
            out.append(Component.literal(str).withStyle(mapParchmentStyle(style)));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    private static Style mapParchmentStyle(Style style) {
        TextColor col = style.getColor();
        if (col == null) {
            return style;
        }
        int rgb = col.getValue() & 0xFFFFFF;
        if (rgb == 0x55FFFF || rgb == 0x00AAAA || rgb == 0x5555FF || rgb == 0x0000AA) {
            return style.withColor(CrimeCinematicPalette.PARCHMENT_INK).withBold(true);
        }
        if (rgb == 0xFFFF55 || rgb == 0xFFAA00) {
            return style.withColor(CrimeCinematicPalette.PARCHMENT_AMBER).withBold(true);
        }
        if (rgb == 0xAAAAAA || rgb == 0xFFFFFF) {
            return style.withColor(CrimeCinematicPalette.PARCHMENT_INK_MUTED);
        }
        if (rgb == 0x55FF55 || rgb == 0x00AA00) {
            return style.withColor(CrimeCinematicPalette.PARCHMENT_GREEN);
        }
        if (rgb == 0xFF5555 || rgb == 0xAA0000) {
            return style.withColor(CrimeCinematicPalette.PARCHMENT_RED);
        }
        return style;
    }

    @Override
    public void onClose() {
        lastRead = chapter;
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // --- rows ----------------------------------------------------------------------------------------------

    private sealed interface Row permits TextRow, ItemsRow, RecipeRow, DiagramRow, GapRow, LinkRow {
        int height();
    }

    private record TextRow(FormattedCharSequence line, int color, int indent) implements Row {
        @Override
        public int height() {
            return ROW;
        }
    }

    private record ItemsRow(List<ItemStack> stacks) implements Row {
        @Override
        public int height() {
            return SLOT + 4;
        }
    }

    private record RecipeRow(String recipeId) implements Row {
        @Override
        public int height() {
            return SLOT * 3 + 6;
        }
    }

    private record DiagramRow(List<ItemStack> stacks, List<List<FormattedCharSequence>> captions, int cellWidth,
                              int height) implements Row {
    }

    private record GapRow(int height) implements Row {
    }

    private record LinkHit(GuideChapter target, Component title, int relX, int relY, int width) {
    }

    private record LinkRow(Component label, List<LinkHit> hits, int height) implements Row {
    }

    /** Test and reload hook: forget the bookmark. */
    public static void forgetBookmark() {
        lastRead = null;
    }

}
