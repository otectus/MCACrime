package dev.otectus.mcacrime.client.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientActionData;
import dev.otectus.mcacrime.client.ClientBountyEscortData;
import dev.otectus.mcacrime.client.ClientCaptiveData;
import dev.otectus.mcacrime.client.ClientGuardData;
import dev.otectus.mcacrime.client.ClientPrisonExitSelection;
import dev.otectus.mcacrime.client.ClientSelfData;
import dev.otectus.mcacrime.client.NameColors;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicPalette;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeNineSlice;
import dev.otectus.mcacrime.client.screen.CrimeSprites;
import dev.otectus.mcacrime.client.screen.ScreenText;
import dev.otectus.mcacrime.guard.PatrolPointFinder;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * The mod's HUD overlays: channel bar, legal/heat/wanted plate, restraints, guard duty tracker,
 * and consolidated legal notifications. Supports CINEMATIC (default) and VANILLA styles.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class CrimeHudOverlays {

    private static final int BAR_W = 128;
    private static final String NPC_MUG_LABEL = "gui.mcacrime.action.npc_mug";
    private static final int PAD = 4;

    private CrimeHudOverlays() {
    }

    @SubscribeEvent
    public static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_channel"),
                (graphics, deltaTracker) -> renderChannel(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_status"),
                (graphics, deltaTracker) -> renderStatus(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_restraint"),
                (graphics, deltaTracker) -> renderRestraints(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("guard_patrol_hud"),
                (graphics, deltaTracker) -> renderGuardDuty(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("bounty_escort_hud"),
                (graphics, deltaTracker) -> renderBountyEscort(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("prison_exit_select_hud"),
                (graphics, deltaTracker) -> renderPrisonExitSelect(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_notifications"),
                (graphics, deltaTracker) -> renderNotifications(graphics, graphics.guiWidth(), graphics.guiHeight()));
    }

    private static void renderNotifications(GuiGraphics graphics, int width, int height) {
        if (suppressed() || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        int startY = topRightNotificationStart(mc, width, height);
        CrimeNotificationHud.render(graphics, width, height, startY);
    }

    private static void renderRestraints(GuiGraphics graphics, int width, int height) {
        if (suppressed()
                || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen
                || !McaCrimeConfig.CLIENT.hudRestraintPanel.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        java.util.List<RestraintHudSection.Row> rows = RestraintHudSection.rows(mc.player.getUUID());
        if (rows.isEmpty()) {
            return;
        }

        var view = dev.otectus.mcacrime.client.ClientPhysicalRestraintData.get(mc.player.getUUID()).orElse(null);
        boolean held = view != null
                && view.tetherHolderEntityId() != dev.otectus.mcacrime.restraint.PhysicalRestraintView.NO_HOLDER;
        boolean detained = view != null && view.detained();

        float userScale = CrimeGuiTheme.hudScale();
        int rawW = RestraintHudSection.width(mc, rows);
        int rawH = RestraintHudSection.height(rows.size());
        int stackOffset = statusStackOffset(mc, width, height);
        CrimeHudLayout.Placement place = CrimeHudLayout.placeStacked(anchor(), width, height,
                Math.round(rawW * userScale), Math.round(rawH * userScale), offsetX(), offsetY(), stackOffset);
        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale() * userScale, place.scale() * userScale, 1F);
        RestraintHudSection.render(graphics, mc, rows, held, detained);
        graphics.pose().popPose();
    }

    private static boolean suppressed() {
        Minecraft mc = Minecraft.getInstance();
        return mc.options.hideGui
                || mc.player == null
                || mc.player.isSpectator()
                || !McaCrimeConfig.clientLoaded()
                || !McaCrimeConfig.CLIENT.hudEnabled.get();
    }

    private static HudAnchor anchor() {
        return McaCrimeConfig.CLIENT.hudAnchor.get();
    }

    private static int offsetX() {
        return McaCrimeConfig.CLIENT.hudOffsetX.get();
    }

    private static int offsetY() {
        return McaCrimeConfig.CLIENT.hudOffsetY.get();
    }

    // ------------------------------------------------------------------ channel bar

    private static void renderChannel(GuiGraphics graphics, int width, int height) {
        if (suppressed() || !McaCrimeConfig.CLIENT.hudChannelBar.get()) {
            return;
        }
        boolean channelling = ClientActionData.channelling();
        boolean outcome = ClientActionData.hasOutcome();
        if (!channelling && !outcome) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        int maxAllowedW = Math.min(220, Math.max(BAR_W, width - 24));
        int x = (width - BAR_W) / 2;
        int y = height - 62;

        if (channelling) {
            boolean mugged = NPC_MUG_LABEL.equals(ClientActionData.labelKey());
            if (mugged && !McaCrimeConfig.CLIENT.showNpcMuggingHud.get()) {
                return;
            }
            Component label = Component.translatable(ClientActionData.labelKey());
            if (cinematic) {
                int plateW = Math.max(BAR_W + 12, Math.min(maxAllowedW, mc.font.width(label) + 16));
                int px = (width - plateW) / 2;
                CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6,
                        px, y - 14, plateW, 25, hudOpacity);
                ScreenText.drawFittedCentered(graphics, mc.font, label, width / 2, y - 11, plateW - 10,
                        CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_PRIMARY, hudOpacity), true);
                int innerW = plateW - 12;
                int bx = px + 6;
                graphics.fill(bx, y + 1, bx + innerW, y + 6,
                        CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PROGRESS_TRACK_BG, hudOpacity));
                int filled = Math.round(innerW * Mth.clamp(ClientActionData.fraction(), 0.0F, 1.0F));
                if (filled > 0) {
                    graphics.fill(bx, y + 1, bx + filled, y + 6,
                            CrimeCinematicPalette.withAlpha(mugged
                                    ? CrimeCinematicPalette.PROGRESS_FILL_CRIMSON
                                    : CrimeCinematicPalette.PROGRESS_FILL_CYAN, hudOpacity));
                }
            } else {
                ScreenText.drawFittedCentered(graphics, mc.font, label, width / 2, y - 10, maxAllowedW, 0xFFFFFF, true);
                CrimeSprites.bar(graphics, x, y, BAR_W, ClientActionData.fraction());
            }
            if (mugged) {
                Component hint = Component.translatable("gui.mcacrime.action.npc_mug.hint");
                ScreenText.drawFittedCentered(graphics, mc.font, hint, width / 2,
                        y + (cinematic ? 14 : CrimeSprites.BAR_H + 2), maxAllowedW,
                        cinematic ? CrimeCinematicPalette.DARK_AMBER : 0xFFD98A, true);
            }
        } else {
            Component line = ClientActionData.outcomeText();
            int colour = ClientActionData.outcomeWasCancellation() ? 0xFFAA55 : 0x99DD99;
            int alpha = Math.max(16, Math.round(255 * hudOpacity * ClientActionData.outcomeAlpha())) << 24;
            RenderSystem.enableBlend();
            FormattedCharSequence fitted = ScreenText.fit(mc.font, line, maxAllowedW);
            graphics.drawString(mc.font, fitted, (width - mc.font.width(fitted)) / 2, y - 10, alpha | colour, true);
            RenderSystem.disableBlend();
        }
    }

    // ------------------------------------------------------------------ status indicator

    private record StatusPanel(boolean showHeat, Component heat, Component custody, int width, int height) {}

    private static StatusPanel statusPanel(Minecraft mc) {
        boolean interesting = ClientSelfData.heat() > 0 || ClientSelfData.wanted() || ClientSelfData.legalTarget();
        boolean showHeat = interesting && McaCrimeConfig.CLIENT.hudStatusIndicator.get();
        Component custody = McaCrimeConfig.CLIENT.hudCustodyIndicator.get() ? custodyLine() : null;
        if (!showHeat && custody == null) {
            return null;
        }

        Component heat = Component.translatable("gui.mcacrime.hud.heat", ClientSelfData.heat());
        Component badge = ClientSelfData.legalTarget()
                ? Component.translatable("gui.mcacrime.hud.legal_target")
                : ClientSelfData.wanted() ? Component.translatable("gui.mcacrime.hud.wanted") : null;
        if (badge != null) {
            heat = heat.copy().append("  ").append(badge.copy().withStyle(
                    style -> style.withColor(NameColors.RED_RGB)));
        }

        boolean cinematic = CrimeGuiTheme.isCinematic();
        int iconPad = cinematic ? 14 : 0;
        int lineWidth = showHeat ? mc.font.width(heat) + iconPad : 0;
        if (custody != null) {
            lineWidth = Math.max(lineWidth, mc.font.width(custody) + iconPad);
        }
        int boxW = lineWidth + PAD * 2;
        int boxH = (showHeat && custody != null ? 22 : 12) + PAD * 2;
        return new StatusPanel(showHeat, heat, custody, boxW, boxH);
    }

    private static int statusStackOffset(Minecraft mc, int width, int height) {
        StatusPanel status = statusPanel(mc);
        if (status == null) {
            return 0;
        }
        float userScale = CrimeGuiTheme.hudScale();
        int scaledW = Math.round(status.width() * userScale);
        int scaledH = Math.round(status.height() * userScale);
        if (anchor() == HudAnchor.BOTTOM_LEFT) {
            CrimeHudLayout.Placement p = CrimeHudLayout.place(anchor(), width, height,
                    scaledW, scaledH, offsetX(), offsetY());
            return (int) Math.ceil(scaledH * p.scale()) + PAD;
        }
        return scaledH + PAD;
    }

    private static int topRightStackOffset(Minecraft mc, int width, int height) {
        if (anchor() != HudAnchor.TOP_RIGHT) {
            return 6;
        }
        float userScale = CrimeGuiTheme.hudScale();
        int yOffset = offsetY();
        StatusPanel status = statusPanel(mc);
        if (status != null) {
            yOffset += Math.round(status.height() * userScale) + PAD;
        }
        if (McaCrimeConfig.CLIENT.hudRestraintPanel.get()) {
            java.util.List<RestraintHudSection.Row> rows = RestraintHudSection.rows(mc.player.getUUID());
            if (!rows.isEmpty()) {
                yOffset += Math.round(RestraintHudSection.height(rows.size()) * userScale) + PAD;
            }
        }
        return yOffset;
    }

    private static int topRightNotificationStart(Minecraft mc, int width, int height) {
        int topY = topRightStackOffset(mc, width, height);
        GuardPanelMetrics guard = guardPanelMetrics(mc);
        if (guard != null && McaCrimeConfig.CLIENT.patrolWaypointStyle.get() != McaCrimeConfig.PatrolWaypointStyle.OFF) {
            float userScale = CrimeGuiTheme.hudScale();
            topY += Math.round(guard.height() * userScale) + 6;
        }
        return topY;
    }

    private static void renderStatus(GuiGraphics graphics, int width, int height) {
        if (suppressed() || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        StatusPanel status = statusPanel(mc);
        if (status == null) {
            return;
        }

        float userScale = CrimeGuiTheme.hudScale();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        CrimeHudLayout.Placement place = CrimeHudLayout.place(anchor(), width, height,
                Math.round(status.width() * userScale), Math.round(status.height() * userScale),
                offsetX(), offsetY());
        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale() * userScale, place.scale() * userScale, 1F);

        if (cinematic) {
            CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6,
                    0, 0, status.width(), status.height(), hudOpacity);
            int bandAccent = switch (ClientSelfData.band()) {
                case BLUE -> CrimeCinematicPalette.DARK_GREEN;
                case RED -> CrimeCinematicPalette.DARK_RED;
                case GREY -> CrimeCinematicPalette.GOLD_MID;
            };
            int accent = ClientSelfData.wanted() || ClientSelfData.legalTarget()
                    ? CrimeCinematicPalette.DARK_RED
                    : bandAccent;
            graphics.fill(1, 2, status.width() - 1, 3, CrimeCinematicPalette.withAlpha(accent, hudOpacity));
        } else {
            CrimeSprites.hudPlate(graphics, 0, 0, status.width(), status.height());
            CrimeSprites.rule(graphics, 0, 0, status.width(),
                    0xFF000000 | (NameColors.rgb(ClientSelfData.band()) & 0xFFFFFF));
        }

        int lineY = PAD + 1;
        if (status.showHeat()) {
            if (cinematic) {
                CrimeCinematicTextures.Icon icon = (ClientSelfData.wanted() || ClientSelfData.legalTarget())
                        ? CrimeCinematicTextures.Icon.SKULL : CrimeCinematicTextures.Icon.EYE;
                CrimeCinematicTextures.drawIcon(graphics, icon, PAD, lineY - 1, 10, hudOpacity);
            }
            graphics.drawString(mc.font, status.heat(), PAD + (cinematic ? 13 : 0), lineY,
                    CrimeCinematicPalette.withAlpha(0xFFEAE2D6, hudOpacity), false);
            lineY += 11;
        }
        if (status.custody() != null) {
            if (cinematic) {
                CrimeCinematicTextures.drawIcon(graphics, CrimeCinematicTextures.Icon.JAIL_BARS,
                        PAD, lineY - 1, 10, hudOpacity);
            }
            graphics.drawString(mc.font, status.custody(), PAD + (cinematic ? 13 : 0), lineY,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.DARK_AMBER, hudOpacity), false);
        }
        graphics.pose().popPose();
    }

    // ------------------------------------------------------------------ custody countdown

    private static Component custodyLine() {
        long jailTicks = ClientSelfData.jailRemainingTicks();
        boolean captive = ClientCaptiveData.captive();
        if (jailTicks <= 0 && !captive) {
            return null;
        }
        if (jailTicks > 0) {
            return Component.translatable(ClientSelfData.jailPaused()
                    ? "gui.mcacrime.hud.jail_paused" : "gui.mcacrime.hud.jail", TickFormat.compact(jailTicks));
        }
        if (ClientCaptiveData.capRemainingTicks() > 0) {
            return Component.translatable("gui.mcacrime.hud.captive_timed",
                    TickFormat.clock(ClientCaptiveData.capRemainingTicks()));
        }
        return Component.translatable("gui.mcacrime.hud.captive");
    }

    // ------------------------------------------------------------------ guard duty / patrol tracker

    private record GuardPanelMetrics(Component header, java.util.List<FormattedCharSequence> line2,
                                     Component line3, int width, int height) {}

    private static GuardPanelMetrics guardPanelMetrics(Minecraft mc) {
        if (!ClientGuardData.hasTask()) {
            return null;
        }
        boolean patrol = ClientGuardData.isPatrol();
        Component header;
        Component line2;
        if (patrol) {
            int total = ClientGuardData.waypoints().size();
            int done = Math.min(total, ClientGuardData.progress());
            header = Component.translatable("gui.mcacrime.hud.patrol.progress", done, total,
                    ClientGuardData.villageName());
            BlockPos next = ClientGuardData.nextWaypoint();
            if (next == null) {
                line2 = Component.translatable("gui.mcacrime.hud.patrol.complete");
            } else if (!mc.level.dimension().location().equals(ClientGuardData.taskDimension())) {
                line2 = Component.translatable("gui.mcacrime.hud.patrol.wrong_dimension",
                        ClientGuardData.taskDimension().getPath());
            } else {
                double dx = (next.getX() + 0.5D) - mc.player.getX();
                double dz = (next.getZ() + 0.5D) - mc.player.getZ();
                int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
                String arrow = relativeArrow(mc.player.getYRot(), dx, dz);
                String cardinal = PatrolPointFinder.cardinalDirection(mc.player.blockPosition(), next);
                String label = ClientGuardData.labelAt(ClientGuardData.progress());
                String targetName = label.isEmpty()
                        ? next.getX() + ", " + next.getY() + ", " + next.getZ()
                        : label;
                line2 = Component.translatable("gui.mcacrime.hud.patrol.target",
                        arrow, cardinal, dist, targetName);
            }
        } else {
            header = Component.translatable("gui.mcacrime.hud.guard_task",
                    Component.translatable("mcacrime.guard.kind." + ClientGuardData.taskKind()),
                    ClientGuardData.villageName());
            line2 = Component.literal(ClientGuardData.taskSummary());
        }

        long rem = ClientGuardData.ticksRemaining();
        Component line3 = rem > 0L && rem <= 2400L
                ? Component.translatable("gui.mcacrime.hud.patrol.expires", TickFormat.clock(rem))
                : null;

        java.util.List<FormattedCharSequence> line2Wrapped = mc.font.split(line2, 220);
        if (line2Wrapped.isEmpty()) {
            line2Wrapped = java.util.List.of(line2.getVisualOrderText());
        } else if (line2Wrapped.size() > 2) {
            line2Wrapped = line2Wrapped.subList(0, 2);
        }

        int iconPad = CrimeGuiTheme.isCinematic() ? 14 : 0;
        int boxW = mc.font.width(header) + iconPad;
        for (FormattedCharSequence seq : line2Wrapped) {
            boxW = Math.max(boxW, mc.font.width(seq));
        }
        if (line3 != null) {
            boxW = Math.max(boxW, mc.font.width(line3));
        }
        boxW += PAD * 2 + 2;
        int lines = 1 + line2Wrapped.size() + (line3 != null ? 1 : 0);
        int boxH = lines * 11 + PAD * 2;
        return new GuardPanelMetrics(header, line2Wrapped, line3, boxW, boxH);
    }

    private static void renderGuardDuty(GuiGraphics graphics, int width, int height) {
        if (suppressed() || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        if (McaCrimeConfig.CLIENT.patrolWaypointStyle.get() == McaCrimeConfig.PatrolWaypointStyle.OFF) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        GuardPanelMetrics metrics = guardPanelMetrics(mc);
        if (metrics == null) {
            return;
        }

        float userScale = CrimeGuiTheme.hudScale();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        int yOffset = topRightStackOffset(mc, width, height);
        int xOffset = anchor() == HudAnchor.TOP_RIGHT ? offsetX() : 6;
        CrimeHudLayout.Placement place = CrimeHudLayout.place(HudAnchor.TOP_RIGHT, width, height,
                Math.round(metrics.width() * userScale), Math.round(metrics.height() * userScale),
                xOffset, yOffset);

        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale() * userScale, place.scale() * userScale, 1F);
        if (cinematic) {
            CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6,
                    0, 0, metrics.width(), metrics.height(), hudOpacity);
            graphics.fill(1, 2, metrics.width() - 1, 3,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_BRIGHT, hudOpacity));
            CrimeCinematicTextures.drawIcon(graphics,
                    ClientGuardData.isPatrol()
                            ? CrimeCinematicTextures.Icon.COMPASS : CrimeCinematicTextures.Icon.SHIELD,
                    PAD, PAD, 10, hudOpacity);
        } else {
            CrimeSprites.hudPlate(graphics, 0, 0, metrics.width(), metrics.height());
            CrimeSprites.rule(graphics, 0, 0, metrics.width(), 0xFFFFC845);
        }
        graphics.drawString(mc.font, metrics.header(), PAD + (cinematic ? 13 : 0), PAD + 1,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_SPEAKER, hudOpacity), false);
        int drawY = PAD + 12;
        for (FormattedCharSequence seq : metrics.line2()) {
            graphics.drawString(mc.font, seq, PAD, drawY,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_PRIMARY, hudOpacity), false);
            drawY += 10;
        }
        if (metrics.line3() != null) {
            graphics.drawString(mc.font, metrics.line3(), PAD, drawY,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.DARK_AMBER, hudOpacity), false);
        }
        graphics.pose().popPose();
    }

    private static void renderBountyEscort(GuiGraphics graphics, int width, int height) {
        if (suppressed() || !ClientBountyEscortData.active()
                || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean cinematic = CrimeGuiTheme.isCinematic();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        String dest = ClientBountyEscortData.destinationName().isEmpty()
                ? Component.translatable("mcacrime.bounty.hud.unknown_town").getString()
                : ClientBountyEscortData.destinationName();
        Component title = Component.translatable("mcacrime.bounty.hud.escort_line",
                dest, TickFormat.clock(ClientBountyEscortData.remainingTicks()));
        Component hint = Component.translatable(ClientBountyEscortData.guardsDistracted()
                ? "mcacrime.bounty.hud.distracted_hint"
                : "mcacrime.bounty.escort.hint_struggle");
        Component rescueHint = Component.translatable("mcacrime.bounty.hud.rescue_hint");

        int safeTopBannerMax = width >= 520 ? width - 332 : width - 24;
        int maxW = Math.min(336, Math.max(180, safeTopBannerMax));
        int contentW = Math.max(mc.font.width(title), Math.max(mc.font.width(hint), mc.font.width(rescueHint))) + 18;
        int plateW = Math.min(maxW, Math.max(180, contentW));
        int plateH = 44;
        int px = (width - plateW) / 2;
        int py = 10;

        if (cinematic) {
            CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6,
                    px, py, plateW, plateH, hudOpacity);
            graphics.fill(px + 1, py + 2, px + plateW - 1, py + 3,
                    CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_BRIGHT, hudOpacity));
        } else {
            CrimeSprites.hudPlate(graphics, px, py, plateW, plateH);
            CrimeSprites.rule(graphics, px, py, plateW, 0xFFFFC845);
        }
        ScreenText.drawFittedCentered(graphics, mc.font, title, width / 2, py + 6, plateW - 10,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_PRIMARY, hudOpacity), false);

        int barX = px + 8;
        int barW = plateW - 16;
        int barY = py + 17;
        graphics.fill(barX, barY, barX + barW, barY + 5,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.PROGRESS_TRACK_BG, hudOpacity));
        int fillW = Math.round(barW * ClientBountyEscortData.struggleFraction());
        if (fillW > 0) {
            int barColor = ClientBountyEscortData.guardsDistracted()
                    ? CrimeCinematicPalette.GOLD_BRIGHT
                    : CrimeCinematicPalette.PROGRESS_FILL_CYAN;
            graphics.fill(barX, barY, barX + fillW, barY + 5,
                    CrimeCinematicPalette.withAlpha(barColor, hudOpacity));
        }
        ScreenText.drawFittedCentered(graphics, mc.font, hint, width / 2, py + 24, plateW - 10,
                CrimeCinematicPalette.withAlpha(ClientBountyEscortData.guardsDistracted()
                        ? CrimeCinematicPalette.GOLD_SPEAKER
                        : CrimeCinematicPalette.DARK_AMBER, hudOpacity), false);
        ScreenText.drawFittedCentered(graphics, mc.font, rescueHint, width / 2, py + 33, plateW - 10,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_SECONDARY, hudOpacity), false);
    }

    private static void renderPrisonExitSelect(GuiGraphics graphics, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || !ClientPrisonExitSelection.active()
                || mc.screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        boolean cinematic = CrimeGuiTheme.isCinematic();
        float hudOpacity = CrimeGuiTheme.hudOpacity();
        int seconds = Math.max(1, (ClientPrisonExitSelection.remainingTicks() + 19) / 20);
        Component title = Component.translatable("gui.mcacrime.prison.exit_hud.title",
                ClientPrisonExitSelection.prisonName(), seconds);
        BlockPos previewFeet = ClientPrisonExitSelection.previewFeet();
        Component statusLine;
        Component hintLine;
        int accentColor;
        int statusColor;
        if (previewFeet == null) {
            statusLine = Component.translatable("gui.mcacrime.prison.exit_hud.pick");
            hintLine = Component.translatable("gui.mcacrime.prison.exit_hud.cancel_hint");
            accentColor = CrimeCinematicPalette.GOLD_BRIGHT;
            statusColor = CrimeCinematicPalette.TEXT_PRIMARY;
        } else if (ClientPrisonExitSelection.valid()) {
            statusLine = Component.translatable("gui.mcacrime.prison.exit_hud.valid", previewFeet.toShortString());
            hintLine = Component.translatable("gui.mcacrime.prison.exit_hud.confirm_hint");
            accentColor = 0xFF56EA87;
            statusColor = 0xFF7CE8C8;
        } else {
            Component reason = dev.otectus.mcacrime.client.screen.PrisonScreen.exitReasonLabel(
                    ClientPrisonExitSelection.reasonCode());
            statusLine = Component.translatable("gui.mcacrime.prison.exit_hud.invalid",
                    previewFeet.toShortString(), reason);
            hintLine = Component.translatable("gui.mcacrime.prison.exit_hud.retry_hint");
            accentColor = CrimeCinematicPalette.DARK_RED;
            statusColor = 0xFFFF8F5C;
        }

        int safeTopBannerMax = width >= 520 ? width - 260 : width - 20;
        int maxW = Math.min(430, Math.max(190, safeTopBannerMax));
        int contentW = Math.max(mc.font.width(title),
                Math.max(mc.font.width(statusLine), mc.font.width(hintLine))) + 18;
        int plateW = Math.min(maxW, Math.max(190, contentW));
        int plateH = 38;
        int px = (width - plateW) / 2;
        int py = ClientBountyEscortData.active() ? 58 : 10;

        if (cinematic) {
            CrimeNineSlice.draw(graphics, CrimeCinematicTextures.HUD_PLATE, 64, 32, 6,
                    px, py, plateW, plateH, hudOpacity);
            graphics.fill(px + 1, py + 2, px + plateW - 1, py + 3,
                    CrimeCinematicPalette.withAlpha(accentColor, hudOpacity));
        } else {
            CrimeSprites.hudPlate(graphics, px, py, plateW, plateH);
            CrimeSprites.rule(graphics, px, py, plateW, accentColor);
        }
        ScreenText.drawFittedCentered(graphics, mc.font, title, width / 2, py + 6, plateW - 10,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.GOLD_SPEAKER, hudOpacity), false);
        ScreenText.drawFittedCentered(graphics, mc.font, statusLine, width / 2, py + 16, plateW - 10,
                CrimeCinematicPalette.withAlpha(statusColor, hudOpacity), false);
        ScreenText.drawFittedCentered(graphics, mc.font, hintLine, width / 2, py + 26, plateW - 10,
                CrimeCinematicPalette.withAlpha(CrimeCinematicPalette.TEXT_SECONDARY, hudOpacity), false);
    }

    public static String relativeArrow(float playerYawDeg, double dx, double dz) {
        if (dx * dx + dz * dz < 1.0D) {
            return "*";
        }
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = Mth.wrapDegrees(targetYaw - playerYawDeg);
        int sector = Math.floorMod((int) Math.round(rel / 45.0D), 8);
        return switch (sector) {
            case 0 -> "\u2191";
            case 1 -> "\u2197";
            case 2 -> "\u2192";
            case 3 -> "\u2198";
            case 4 -> "\u2193";
            case 5 -> "\u2199";
            case 6 -> "\u2190";
            default -> "\u2196";
        };
    }
}
