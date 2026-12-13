package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.hud.HudAnchor;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * The in-game settings screen, reached from Mods → MCA: Crime → Config.
 */
public final class CrimeConfigScreen extends Screen {

    private static final int PANEL_W = 372;
    private static final int COL_W = 168;
    private static final int COL_GAP = 10;
    private static final int ROW_H = 22;
    private static final int HEADER_H = 32;
    private static final int FOOTER_H = 30;

    private final Screen parent;
    private final List<Button> options = new ArrayList<>();

    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int totalRows;
    private int visibleRows;
    private int scrollRows;
    private int maxScrollRows;
    private boolean saved;

    public CrimeConfigScreen(Screen parent) {
        super(Component.translatable("gui.mcacrime.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        options.clear();
        saved = false;
        McaCrimeConfig.Client c = McaCrimeConfig.CLIENT;

        List<IntFunction<Button>> builders = new ArrayList<>();
        builders.add(idx -> toggle("gui.mcacrime.config.name_color", c.nameColorEnabled, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.player_card", c.showPlayerCardButton, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.mca_crime_button", c.showButtonOnMcaScreen, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.crime_button_anchor", c.crimeButtonAnchor,
                a -> Component.translatable("gui.mcacrime.config.crime_button_anchor." + a.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.confirm_hostile", c.confirmHostileActions, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.captive_screen", c.captiveScreenToggle, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud", c.hudEnabled, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_channel", c.hudChannelBar, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_status", c.hudStatusIndicator, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_custody", c.hudCustodyIndicator, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_restraints", c.hudRestraintPanel, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.hud_anchor", c.hudAnchor,
                a -> Component.translatable(a.labelKey()), idx));
        builders.add(idx -> cycle("gui.mcacrime.config.patrol_style", c.patrolWaypointStyle,
                s -> Component.translatable("gui.mcacrime.config.patrol_style." + s.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_pose", c.renderRestraintPose, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_restraints", c.renderWornRestraints, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_tether", c.renderTether, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.npc_mugging_hud", c.showNpcMuggingHud, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.mask_nametag", c.maskHidesNameTag, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.sand_particles", c.sandParticles,
                s -> Component.translatable("gui.mcacrime.config.sand_particles." + s.name().toLowerCase(Locale.ROOT)), idx));

        totalRows = (builders.size() + 1) / 2;
        int maxRowsFitting = Math.max(1, (Math.max(140, height - 16) - HEADER_H - FOOTER_H) / ROW_H);
        visibleRows = Math.min(totalRows, maxRowsFitting);
        maxScrollRows = Math.max(0, totalRows - visibleRows);
        scrollRows = Math.max(0, Math.min(maxScrollRows, scrollRows));
        panelHeight = HEADER_H + visibleRows * ROW_H + FOOTER_H;
        panelLeft = (width - PANEL_W) / 2;
        panelTop = (height - panelHeight) / 2;

        for (int i = 0; i < builders.size(); i++) {
            Button btn = builders.get(i).apply(i);
            options.add(btn);
            addRenderableWidget(btn);
        }
        layoutOptions();

        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(panelLeft + 8, panelTop + panelHeight - 24, PANEL_W - 16, 20).build());
    }

    private void layoutOptions() {
        for (int i = 0; i < options.size(); i++) {
            Button btn = options.get(i);
            int row = (i / 2) - scrollRows;
            boolean visible = row >= 0 && row < visibleRows;
            btn.visible = visible;
            if (visible) {
                btn.setY(panelTop + HEADER_H + row * ROW_H);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (maxScrollRows > 0 && mouseX >= panelLeft && mouseX <= panelLeft + PANEL_W
                && mouseY >= panelTop + HEADER_H && mouseY <= panelTop + panelHeight - FOOTER_H) {
            int next = Math.max(0, Math.min(maxScrollRows, scrollRows + (scrollY > 0 ? -1 : 1)));
            if (next != scrollRows) {
                scrollRows = next;
                layoutOptions();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private int buttonX(int index) {
        return panelLeft + 8 + (index % 2) * (COL_W + COL_GAP);
    }

    private int buttonY(int index) {
        return panelTop + HEADER_H + (index / 2) * ROW_H;
    }

    private Button toggle(String labelKey, ModConfigSpec.BooleanValue value, int index) {
        return Button.builder(label(labelKey, value.get()), b -> {
                    value.set(!value.get());
                    b.setMessage(label(labelKey, value.get()));
                })
                .bounds(buttonX(index), buttonY(index), COL_W, 20)
                .build();
    }

    private <E extends Enum<E>> Button cycle(String labelKey, ModConfigSpec.EnumValue<E> value,
                                             Function<E, Component> formatter, int index) {
        return Button.builder(cycleLabel(labelKey, formatter.apply(value.get())), b -> {
                    E current = value.get();
                    @SuppressWarnings("unchecked")
                    E[] all = (E[]) current.getDeclaringClass().getEnumConstants();
                    E next = all[(current.ordinal() + 1) % all.length];
                    value.set(next);
                    b.setMessage(cycleLabel(labelKey, formatter.apply(next)));
                })
                .bounds(buttonX(index), buttonY(index), COL_W, 20)
                .build();
    }

    private static Component label(String labelKey, boolean on) {
        return Component.translatable(labelKey).append(": ")
                .append(Component.translatable(on ? "options.on" : "options.off"));
    }

    private static Component cycleLabel(String labelKey, Component val) {
        return Component.translatable(labelKey).append(": ").append(val);
    }

    private void saveOnce() {
        if (!saved) {
            saved = true;
            McaCrimeConfig.CLIENT_SPEC.save();
        }
    }

    @Override
    public void onClose() {
        saveOnce();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void removed() {
        saveOnce();
        super.removed();
    }

    /** Drawn in renderBackground so 1.21.1's Screen.render blur runs once behind the panel and chrome. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        CrimeSprites.panel(graphics, panelLeft, panelTop, PANEL_W, panelHeight);
        ScreenText.drawFitted(graphics, font, title, panelLeft + 8, panelTop + 8, PANEL_W - 16, PanelColours.TEXT);
        ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.config.client_only"),
                panelLeft + 8, panelTop + 19, PANEL_W - 16, PanelColours.TEXT_MUTED);
        if (maxScrollRows > 0) {
            int trackTop = panelTop + HEADER_H;
            int trackBottom = panelTop + panelHeight - FOOTER_H - 2;
            int trackX = panelLeft + PANEL_W - 6;
            graphics.fill(trackX, trackTop, trackX + 2, trackBottom, 0x40000000);
            int trackH = Math.max(12, trackBottom - trackTop);
            int thumbH = Math.max(12, trackH * visibleRows / Math.max(1, totalRows));
            int thumbTop = trackTop + (trackH - thumbH) * scrollRows / Math.max(1, maxScrollRows);
            graphics.fill(trackX, thumbTop, trackX + 2, thumbTop + thumbH, 0xFF404040);
        }
    }
}
