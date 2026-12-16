package dev.otectus.mcacrime.client.screen;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicActionButton;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicChrome;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicMotion;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraftforge.common.ForgeConfigSpec;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * In-game client settings screen (Mods -> MCA: Crime -> Config), exposing all 34 client keys with
 * CINEMATIC categories, live theme switching, and golden draggable scrollbar.
 */
public final class CrimeConfigScreen extends Screen {

    private static final int MAX_PANEL_W = 412;
    private static final int COL_GAP = 10;
    private static final int ROW_H = 23;
    private static final int FOOTER_H = 30;

    private final Screen parent;
    private final List<AbstractButton> options = new ArrayList<>();
    private final long openedNanos = System.nanoTime();

    private int panelW = 372;
    private int colW = 168;
    private int headerH = 42;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int totalRows;
    private int visibleRows;
    private int scrollRows;
    private int maxScrollRows;
    private boolean saved;
    private boolean draggingScrollbar;
    @Nullable
    private CrimeCinematicChrome.ScrollbarGeometry lastScrollbar;

    public CrimeConfigScreen(Screen parent) {
        super(Component.translatable("gui.mcacrime.config.title"));
        this.parent = parent;
        if (CrimeGuiTheme.isCinematic()) {
            CinematicUiSounds.playOpen();
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        options.clear();
        saved = false;
        boolean cinematic = CrimeGuiTheme.isCinematic();
        McaCrimeConfig.Client c = McaCrimeConfig.CLIENT;

        panelW = Math.min(cinematic ? MAX_PANEL_W : 372, Math.max(280, width - 20));
        headerH = cinematic ? 46 : 32;
        int innerPadX = cinematic ? 12 : 8;
        int scrollGap = cinematic ? 14 : 6;
        colW = Math.max(116, (panelW - innerPadX * 2 - scrollGap - COL_GAP) / 2);

        List<IntFunction<AbstractButton>> builders = new ArrayList<>();
        // Theme, Audio & Motion
        builders.add(idx -> cycleRebuild("gui.mcacrime.config.gui_style", c.guiStyle,
                s -> Component.translatable("gui.mcacrime.config.gui_style." + s.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> steppedDouble("gui.mcacrime.config.bg_opacity", c.guiBackgroundOpacity,
                0.0D, 0.9D, 0.05D, v -> Component.literal(Math.round(v * 100) + "%"), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.gui_animations", c.guiAnimations, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.reduced_motion", c.guiReducedMotion, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.gui_sounds", c.guiSounds, idx));
        builders.add(idx -> steppedDouble("gui.mcacrime.config.sound_volume", c.guiSoundVolume,
                0.0D, 1.0D, 0.05D, v -> Component.literal(Math.round(v * 100) + "%"), idx));

        // HUD & Notifications
        builders.add(idx -> toggle("gui.mcacrime.config.hud", c.hudEnabled, idx));
        builders.add(idx -> steppedDouble("gui.mcacrime.config.hud_scale", c.hudScale,
                0.5D, 1.75D, 0.05D, v -> Component.literal(String.format(Locale.ROOT, "%.2fx", v)), idx));
        builders.add(idx -> steppedDouble("gui.mcacrime.config.hud_opacity", c.hudOpacity,
                0.25D, 1.0D, 0.05D, v -> Component.literal(Math.round(v * 100) + "%"), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.notifications", c.notificationsEnabled, idx));
        builders.add(idx -> steppedDouble("gui.mcacrime.config.notification_duration", c.notificationDurationSeconds,
                1.5D, 12.0D, 0.5D, v -> Component.literal(String.format(Locale.ROOT, "%.1fs", v)), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_channel", c.hudChannelBar, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_status", c.hudStatusIndicator, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_custody", c.hudCustodyIndicator, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.hud_restraints", c.hudRestraintPanel, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.hud_anchor", c.hudAnchor,
                a -> Component.translatable(a.labelKey()), idx));
        builders.add(idx -> steppedInt("gui.mcacrime.config.hud_offset_x", c.hudOffsetX, -256, 256, 4, idx));
        builders.add(idx -> steppedInt("gui.mcacrime.config.hud_offset_y", c.hudOffsetY, -256, 256, 4, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.npc_mugging_hud", c.showNpcMuggingHud, idx));

        // Screens, Compatibility & Integrations
        builders.add(idx -> toggle("gui.mcacrime.config.player_card", c.showPlayerCardButton, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.player_card_open", c.playerCardOpenByDefault, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.mca_crime_button", c.showButtonOnMcaScreen, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.crime_button_anchor", c.crimeButtonAnchor,
                a -> Component.translatable("gui.mcacrime.config.crime_button_anchor." + a.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.confirm_hostile", c.confirmHostileActions, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.captive_screen", c.captiveScreenToggle, idx));

        // Visuals & World
        builders.add(idx -> toggle("gui.mcacrime.config.name_color", c.nameColorEnabled, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.name_color_mode", c.nameColorMode,
                m -> Component.translatable("gui.mcacrime.config.name_color_mode." + m.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> toggle("gui.mcacrime.config.mask_nametag", c.maskHidesNameTag, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_pose", c.renderRestraintPose, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_restraints", c.renderWornRestraints, idx));
        builders.add(idx -> toggle("gui.mcacrime.config.render_tether", c.renderTether, idx));
        builders.add(idx -> cycle("gui.mcacrime.config.sand_particles", c.sandParticles,
                s -> Component.translatable("gui.mcacrime.config.sand_particles." + s.name().toLowerCase(Locale.ROOT)), idx));
        builders.add(idx -> cycle("gui.mcacrime.config.patrol_style", c.patrolWaypointStyle,
                s -> Component.translatable("gui.mcacrime.config.patrol_style." + s.name().toLowerCase(Locale.ROOT)), idx));

        totalRows = (builders.size() + 1) / 2;
        int topReserve = cinematic ? 28 : 12;
        int maxRowsFitting = Math.max(2, (Math.max(160, height - topReserve - 16) - headerH - FOOTER_H) / ROW_H);
        visibleRows = Math.min(totalRows, maxRowsFitting);
        maxScrollRows = Math.max(0, totalRows - visibleRows);
        scrollRows = Math.max(0, Math.min(maxScrollRows, scrollRows));
        panelHeight = headerH + visibleRows * ROW_H + FOOTER_H;
        panelLeft = (width - panelW) / 2;
        panelTop = Math.max(topReserve, (height - panelHeight) / 2 + (cinematic ? 6 : 0));

        for (int i = 0; i < builders.size(); i++) {
            AbstractButton btn = builders.get(i).apply(i);
            options.add(btn);
            addRenderableWidget(btn);
        }
        layoutOptions();

        if (cinematic) {
            addRenderableWidget(new CinematicActionButton(
                    panelLeft + 12, panelTop + panelHeight - 25, panelW - 24, 18,
                    CommonComponents.GUI_DONE, b -> onClose()));
        } else {
            addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                    .bounds(panelLeft + 8, panelTop + panelHeight - 24, panelW - 16, 20).build());
        }
    }

    private void layoutOptions() {
        for (int i = 0; i < options.size(); i++) {
            AbstractButton btn = options.get(i);
            int row = (i / 2) - scrollRows;
            boolean visible = row >= 0 && row < visibleRows;
            btn.visible = visible;
            if (visible) {
                btn.setY(panelTop + headerH + row * ROW_H);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (maxScrollRows > 0 && mouseX >= panelLeft && mouseX <= panelLeft + panelW
                && mouseY >= panelTop + headerH && mouseY <= panelTop + panelHeight - FOOTER_H) {
            int next = Math.max(0, Math.min(maxScrollRows, scrollRows + (delta > 0 ? -1 : 1)));
            if (next != scrollRows) {
                scrollRows = next;
                layoutOptions();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && lastScrollbar != null && lastScrollbar.hasScroll()) {
            if (lastScrollbar.hitsUp(mouseX, mouseY)) {
                scrollRows = Mth.clamp(scrollRows - 1, 0, maxScrollRows);
                layoutOptions();
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastScrollbar.hitsDown(mouseX, mouseY)) {
                scrollRows = Mth.clamp(scrollRows + 1, 0, maxScrollRows);
                layoutOptions();
                CinematicUiSounds.playSelect();
                return true;
            }
            if (lastScrollbar.hitsThumb(mouseX, mouseY) || lastScrollbar.hitsTrack(mouseX, mouseY)) {
                draggingScrollbar = true;
                scrollRows = CrimeCinematicChrome.scrollFromDrag(lastScrollbar, mouseY);
                layoutOptions();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingScrollbar && lastScrollbar != null && button == 0) {
            scrollRows = CrimeCinematicChrome.scrollFromDrag(lastScrollbar, mouseY);
            layoutOptions();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            draggingScrollbar = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private int buttonX(int index) {
        int pad = CrimeGuiTheme.isCinematic() ? 12 : 8;
        return panelLeft + pad + (index % 2) * (colW + COL_GAP);
    }

    private int buttonY(int index) {
        return panelTop + headerH + (index / 2) * ROW_H;
    }

    private AbstractButton buildBtn(int x, int y, Component msg, java.util.function.Consumer<AbstractButton> onPress) {
        if (CrimeGuiTheme.isCinematic()) {
            return new CinematicActionButton(x, y, colW, 20, msg, onPress::accept);
        }
        return Button.builder(msg, onPress::accept).bounds(x, y, colW, 20).build();
    }

    private AbstractButton toggle(String labelKey, ForgeConfigSpec.BooleanValue value, int index) {
        return buildBtn(buttonX(index), buttonY(index), label(labelKey, value.get()), b -> {
            value.set(!value.get());
            b.setMessage(label(labelKey, value.get()));
        });
    }

    private <E extends Enum<E>> AbstractButton cycle(String labelKey, ForgeConfigSpec.EnumValue<E> value,
                                                     Function<E, Component> formatter, int index) {
        return buildBtn(buttonX(index), buttonY(index), cycleLabel(labelKey, formatter.apply(value.get())), b -> {
            E current = value.get();
            @SuppressWarnings("unchecked")
            E[] all = (E[]) current.getDeclaringClass().getEnumConstants();
            E next = all[(current.ordinal() + 1) % all.length];
            value.set(next);
            b.setMessage(cycleLabel(labelKey, formatter.apply(next)));
        });
    }

    private <E extends Enum<E>> AbstractButton cycleRebuild(String labelKey, ForgeConfigSpec.EnumValue<E> value,
                                                            Function<E, Component> formatter, int index) {
        return buildBtn(buttonX(index), buttonY(index), cycleLabel(labelKey, formatter.apply(value.get())), b -> {
            E current = value.get();
            @SuppressWarnings("unchecked")
            E[] all = (E[]) current.getDeclaringClass().getEnumConstants();
            E next = all[(current.ordinal() + 1) % all.length];
            value.set(next);
            init();
        });
    }

    private AbstractButton steppedDouble(String labelKey, ForgeConfigSpec.DoubleValue value,
                                         double min, double max, double step,
                                         Function<Double, Component> formatter, int index) {
        AbstractButton btn = buildBtn(buttonX(index), buttonY(index),
                cycleLabel(labelKey, formatter.apply(value.get())), b -> {
                    double next = value.get() + (hasShiftDown() ? -step : step);
                    if (next > max + 1e-6) {
                        next = min;
                    } else if (next < min - 1e-6) {
                        next = max;
                    }
                    next = Math.round(next * 100.0D) / 100.0D;
                    value.set(Mth.clamp(next, min, max));
                    b.setMessage(cycleLabel(labelKey, formatter.apply(value.get())));
                });
        btn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.config.step_hint")));
        return btn;
    }

    private AbstractButton steppedInt(String labelKey, ForgeConfigSpec.IntValue value,
                                      int min, int max, int step, int index) {
        AbstractButton btn = buildBtn(buttonX(index), buttonY(index),
                cycleLabel(labelKey, Component.literal(Integer.toString(value.get()))), b -> {
                    int delta = hasShiftDown() ? -step : step;
                    int next = value.get() + delta;
                    if (next > max) {
                        next = min;
                    } else if (next < min) {
                        next = max;
                    }
                    value.set(Mth.clamp(next, min, max));
                    b.setMessage(cycleLabel(labelKey, Component.literal(Integer.toString(value.get()))));
                });
        btn.setTooltip(Tooltip.create(Component.translatable("gui.mcacrime.config.step_hint")));
        return btn;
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

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean cinematic = CrimeGuiTheme.isCinematic();
        if (!cinematic) {
            renderBackground(graphics);
            CrimeSprites.panel(graphics, panelLeft, panelTop, panelW, panelHeight);
            ScreenText.drawFitted(graphics, font, title, panelLeft + 8, panelTop + 8, panelW - 16, PanelColours.TEXT);
            ScreenText.drawFitted(graphics, font, Component.translatable("gui.mcacrime.config.client_only"),
                    panelLeft + 8, panelTop + 19, panelW - 16, PanelColours.TEXT_MUTED);
            if (maxScrollRows > 0) {
                int trackTop = panelTop + headerH;
                int trackBottom = panelTop + panelHeight - FOOTER_H - 2;
                int trackX = panelLeft + panelW - 6;
                graphics.fill(trackX, trackTop, trackX + 2, trackBottom, 0x40000000);
                int trackH = Math.max(12, trackBottom - trackTop);
                int thumbH = Math.max(12, trackH * visibleRows / Math.max(1, totalRows));
                int thumbTop = trackTop + (trackH - thumbH) * scrollRows / Math.max(1, maxScrollRows);
                graphics.fill(trackX, thumbTop, trackX + 2, thumbTop + thumbH, 0xFF404040);
            }
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }

        float open = CrimeCinematicMotion.openProgress(openedNanos, System.nanoTime(), 150.0F,
                CrimeGuiTheme.animationsEnabled(), CrimeGuiTheme.reducedMotion());
        CrimeCinematicChrome.drawBackdropDim(graphics, width, height, open);
        CrimeCinematicChrome.drawPanelFrame(graphics, panelLeft, panelTop, panelW, panelHeight, open);
        CrimeCinematicChrome.drawHeaderBanner(graphics, font, panelLeft + panelW / 2, panelTop,
                panelW - 32, title, open);
        ScreenText.drawFittedCentered(graphics, font, Component.translatable("gui.mcacrime.config.client_only"),
                panelLeft + panelW / 2, panelTop + 21, panelW - 28,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_SPEAKER, open), true);

        int wellTop = panelTop + headerH - 4;
        int wellH = visibleRows * ROW_H + 6;
        CrimeCinematicChrome.drawSectionWell(graphics, panelLeft + 8, wellTop, panelW - 16, wellH, open);

        if (maxScrollRows > 0) {
            CrimeCinematicChrome.ScrollbarGeometry sb = CrimeCinematicChrome.computeScrollbar(
                    panelLeft + panelW - 20, wellTop + 3, wellH - 6,
                    scrollRows, maxScrollRows, totalRows, visibleRows);
            lastScrollbar = sb;
            CrimeCinematicChrome.drawScrollbar(graphics, sb, mouseX, mouseY, draggingScrollbar, open);
        } else {
            lastScrollbar = null;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
