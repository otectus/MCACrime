package dev.otectus.mcacrime.client.hud;

import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.screen.CrimeSprites;
import dev.otectus.mcacrime.client.screen.ScreenText;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The restraint HUD panel: shows equipped restraints, durability, and escape/help input hints.
 */
public final class RestraintHudSection {

    private static final int PAD = 4;
    private static final int ROW_HEIGHT = 17;
    private static final int BAR_WIDTH = 66;

    private RestraintHudSection() {
    }

    public record Row(Component label, float fraction, boolean keyless) {
        public Row(Component label, float fraction) {
            this(label, fraction, false);
        }
    }

    public static List<Row> rows(UUID subject) {
        PhysicalRestraintView view = ClientPhysicalRestraintData.get(subject).orElse(null);
        List<Row> rows = new ArrayList<>(3);
        if (view == null) {
            return rows;
        }
        for (RestraintSlot slot : RestraintSlot.values()) {
            view.slot(slot).ifPresent(slotView -> rows.add(new Row(
                    name(slotView.definitionId()), slotView.durabilityFraction(),
                    isStruggleBreakable(slotView.definitionId()))));
        }
        return rows;
    }

    private static boolean isStruggleBreakable(net.minecraft.resources.ResourceLocation definitionId) {
        return RestraintDefinitions.get(definitionId)
                .map(def -> def.escape().struggleBreakable())
                .orElse(false);
    }

    private static Component name(net.minecraft.resources.ResourceLocation definitionId) {
        if (RestraintDefinitions.exists(definitionId)) {
            return Component.translatable("mcacrime.restraint." + definitionId.getPath() + ".name");
        }
        return Component.translatable("mcacrime.hud.restraint.title");
    }

    public static int height(int rowCount) {
        return rowCount <= 0 ? 0 : PAD * 2 + 12 + rowCount * ROW_HEIGHT + 11;
    }

    public static int width(Minecraft mc) {
        return width(mc, List.of());
    }

    public static int width(Minecraft mc, List<Row> rows) {
        int titleWidth = Math.max(
                mc.font.width(Component.translatable("mcacrime.hud.restraint.detained")),
                Math.max(
                        mc.font.width(Component.translatable("mcacrime.hud.restraint.held")),
                        mc.font.width(Component.translatable("mcacrime.hud.restraint.title"))));
        int hintWidth = Math.max(
                mc.font.width(Component.translatable("mcacrime.hud.restraint.struggle")),
                mc.font.width(Component.translatable("mcacrime.hud.restraint.help_required")));
        int rowLabelW = 0;
        for (Row row : rows) {
            rowLabelW = Math.max(rowLabelW, mc.font.width(row.label()));
        }
        int iconLead = CrimeGuiTheme.isCinematic() ? 14 : 0;
        return PAD * 2 + Math.max(BAR_WIDTH, Math.max(Math.max(titleWidth + iconLead, hintWidth), rowLabelW));
    }

    public static void render(GuiGraphics graphics, Minecraft mc, List<Row> rows, boolean held, boolean detained) {
        if (rows.isEmpty()) {
            return;
        }
        boolean cinematic = CrimeGuiTheme.isCinematic();
        float alpha = CrimeGuiTheme.hudOpacity();
        int boxW = width(mc, rows);
        int boxH = height(rows.size());
        int contentW = Math.max(BAR_WIDTH, boxW - PAD * 2);

        if (cinematic) {
            CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6, 0, 0, boxW, boxH, alpha);
            CrimeCinematicTextures.drawIcon(graphics,
                    detained ? CrimeCinematicTextures.Icon.JAIL_BARS : CrimeCinematicTextures.Icon.SHACKLES,
                    PAD, PAD - 1, 10, alpha);
        } else {
            CrimeSprites.hudPlate(graphics, 0, 0, boxW, boxH);
        }

        Component title = detained
                ? Component.translatable("mcacrime.hud.restraint.detained")
                : held ? Component.translatable("mcacrime.hud.restraint.held")
                : Component.translatable("mcacrime.hud.restraint.title");
        int titleX = PAD + (cinematic ? 13 : 0);
        int titleCol = cinematic ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.DARK_AMBER, alpha) : 0xFFFFB060;
        ScreenText.drawFitted(graphics, mc.font, title, titleX, PAD, Math.max(20, boxW - titleX - PAD), titleCol);

        int y = PAD + 12;
        int labelCol = cinematic ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_PRIMARY, alpha) : 0xFFCCCCCC;
        for (Row row : rows) {
            ScreenText.drawFitted(graphics, mc.font, row.label(), PAD, y, contentW, labelCol);
            if (cinematic) {
                int barW = Math.max(BAR_WIDTH, contentW);
                graphics.fill(PAD, y + 10, PAD + barW, y + 14,
                        CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PROGRESS_TRACK_BG, alpha));
                int filled = Math.round(barW * Math.max(0.0F, Math.min(1.0F, row.fraction())));
                int fillCol = row.fraction() > 0.35F
                        ? CrimeCinematicPalette.GOLD_BRIGHT : CrimeCinematicPalette.DARK_RED;
                if (filled > 0) {
                    graphics.fill(PAD, y + 10, PAD + filled, y + 14, CrimeCinematicPalette.withAlpha(fillCol, alpha));
                }
            } else {
                CrimeSprites.bar(graphics, PAD, y + 9, BAR_WIDTH, row.fraction());
            }
            y += ROW_HEIGHT;
        }
        boolean canStruggle = rows.stream().anyMatch(Row::keyless);
        Component hint = Component.translatable(
                canStruggle ? "mcacrime.hud.restraint.struggle" : "mcacrime.hud.restraint.help_required");
        int hintCol = cinematic ? CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_SECONDARY, alpha) : 0xFFA8B3BD;
        ScreenText.drawFitted(graphics, mc.font, hint, PAD, y + 1, contentW, hintCol);
    }
}
