package dev.otectus.mcacrime.client.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientActionData;
import dev.otectus.mcacrime.client.ClientCaptiveData;
import dev.otectus.mcacrime.client.ClientGuardData;
import dev.otectus.mcacrime.client.ClientSelfData;
import dev.otectus.mcacrime.client.NameColors;
import dev.otectus.mcacrime.client.screen.CrimeSprites;
import dev.otectus.mcacrime.guard.PatrolPointFinder;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * The mod's heads-up display: an action channel bar, a legal-status indicator, and a custody
 * countdown.
 *
 * <p>Before this, every piece of information the mod produced arrived as chat text, and the two most
 * time-critical pieces — how far an action had progressed and why it stopped — arrived as action-bar
 * spam that overwrote itself and then simply ceased. Registered as GUI layers above the hotbar, so
 * there is no mixin here and none is needed.
 *
 * <p>Everything drawn is read from a client cache the server populated. Nothing here computes state.
 *
 * <p>The HUD is textured like vanilla's HUD, not like vanilla's containers: a translucent dark plate,
 * as the boss bar and the subtitle overlay use. The mod's screens went grey to match the inventory,
 * but a light grey slab floating over the world would match nothing — least of all the game.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class CrimeHudOverlays {

    private static final int BAR_W = 122;
    /** The one channel label that is somebody else's action against this player. */
    private static final String NPC_MUG_LABEL = "gui.mcacrime.action.npc_mug";
    private static final int PAD = 3;

    private CrimeHudOverlays() {
    }

    @SubscribeEvent
    public static void register(RegisterGuiLayersEvent event) {
        // Above the hotbar layer so the channel bar is never hidden behind it. Layer IDs are full
        // ResourceLocations now; the paths are the names the Forge overlays carried.
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_channel"),
                (graphics, deltaTracker) -> renderChannel(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_status"),
                (graphics, deltaTracker) -> renderStatus(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("crime_restraint"),
                (graphics, deltaTracker) ->
                        renderRestraints(graphics, graphics.guiWidth(), graphics.guiHeight()));
        event.registerAbove(VanillaGuiLayers.HOTBAR, McaCrime.id("guard_patrol_hud"),
                (graphics, deltaTracker) ->
                        renderGuardDuty(graphics, graphics.guiWidth(), graphics.guiHeight()));
    }

    /**
     * What is physically on the local player, and what they can do about it (0.7.5 M2.10).
     *
     * <p>Anchored like the status panel and stacked above it, so the two never overlap however the
     * player has moved the HUD: the restraint panel's own height is what the status panel is pushed
     * up by, rather than both being placed from the same edge and colliding on a small window.
     */
    private static void renderRestraints(GuiGraphics graphics, int width, int height) {
        if (suppressed()
                || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen
                || !McaCrimeConfig.CLIENT.hudRestraintPanel.get()) return;
        Minecraft mc = Minecraft.getInstance();
        java.util.List<RestraintHudSection.Row> rows =
                RestraintHudSection.rows(mc.player.getUUID());
        if (rows.isEmpty()) return;

        dev.otectus.mcacrime.restraint.PhysicalRestraintView view =
                dev.otectus.mcacrime.client.ClientPhysicalRestraintData.get(mc.player.getUUID())
                        .orElse(null);
        boolean held = view != null
                && view.tetherHolderEntityId() != dev.otectus.mcacrime.restraint.PhysicalRestraintView.NO_HOLDER;
        boolean detained = view != null && view.detained();

        int boxW = RestraintHudSection.width(mc);
        int boxH = RestraintHudSection.height(rows.size());
        int stackOffset = statusStackOffset(mc, width, height);
        CrimeHudLayout.Placement place = CrimeHudLayout.placeStacked(anchor(), width, height, boxW, boxH,
                offsetX(), offsetY(), stackOffset);
        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale(), place.scale(), 1F);
        RestraintHudSection.render(graphics, mc, rows, held, detained);
        graphics.pose().popPose();
    }

    /** True when the HUD should stay out of the way entirely. */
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

    /**
     * The action channel bar, and — for a few seconds after — how the action ended.
     *
     * <p>The outcome half of this is the point. Nine distinct cancellation reasons existed in the code
     * and none of them ever reached a player; "you moved, and the action broke off" is the difference
     * between a rule and a mystery.
     */
    private static void renderChannel(GuiGraphics graphics, int width, int height) {
        if (suppressed() || !McaCrimeConfig.CLIENT.hudChannelBar.get()) return;
        boolean channelling = ClientActionData.channelling();
        boolean outcome = ClientActionData.hasOutcome();
        if (!channelling && !outcome) return;

        Minecraft mc = Minecraft.getInstance();
        // Anchored above the hotbar rather than through the general anchor: this bar is about the
        // thing in your hands, and it belongs where the eye already is during an action.
        int x = (width - BAR_W) / 2;
        int y = height - 62;

        if (channelling) {
            boolean mugged = NPC_MUG_LABEL.equals(ClientActionData.labelKey());
            if (mugged && !McaCrimeConfig.CLIENT.showNpcMuggingHud.get()) return;
            Component label = Component.translatable(ClientActionData.labelKey());
            graphics.drawString(mc.font, label, x + (BAR_W - mc.font.width(label)) / 2, y - 10, 0xFFFFFF, true);
            CrimeSprites.bar(graphics, x, y, BAR_W, ClientActionData.fraction());
            if (mugged) {
                // The counterplay, under the bar that is counting down on it. A player being mugged by
                // an NPC has no menu open and no reason to know that a weapon is the answer.
                Component hint = Component.translatable("gui.mcacrime.action.npc_mug.hint");
                graphics.drawString(mc.font, hint, x + (BAR_W - mc.font.width(hint)) / 2,
                        y + CrimeSprites.BAR_H + 2, 0xFFD98A, true);
            }
        } else {
            Component line = ClientActionData.outcomeText();

            // Three-byte colours on purpose. The fade composes its own alpha into the top byte below,
            // so giving these an explicit 0xFF would pin the text opaque and the outcome would vanish
            // in one frame instead of dimming out. Font only force-opaques an alpha below 4, which the
            // floor of 16 already prevents.
            int colour = ClientActionData.outcomeWasCancellation() ? 0xFFAA55 : 0x99DD99;
            int alpha = Math.max(16, Math.round(255 * ClientActionData.outcomeAlpha())) << 24;
            RenderSystem.enableBlend();
            graphics.drawString(mc.font, line, (width - mc.font.width(line)) / 2, y - 10,
                    alpha | colour, true);
            RenderSystem.disableBlend();
        }
    }

    // ------------------------------------------------------------------ status indicator

    /** Standing, Heat and Wanted at a glance, so the player is never guessing what the law thinks. */
    private record StatusPanel(boolean showHeat, Component heat, Component custody, int width, int height) {}

    private static StatusPanel statusPanel(Minecraft mc) {
        // Nothing at all when there is nothing to say: a lawful player with no Heat should not have a
        // permanent badge telling them so.
        boolean interesting = ClientSelfData.heat() > 0 || ClientSelfData.wanted() || ClientSelfData.legalTarget();
        boolean showHeat = interesting && McaCrimeConfig.CLIENT.hudStatusIndicator.get();
        Component custody = McaCrimeConfig.CLIENT.hudCustodyIndicator.get() ? custodyLine() : null;
        if (!showHeat && custody == null) return null;

        Component heat = Component.translatable("gui.mcacrime.hud.heat", ClientSelfData.heat());
        Component badge = ClientSelfData.legalTarget()
                ? Component.translatable("gui.mcacrime.hud.legal_target")
                : ClientSelfData.wanted() ? Component.translatable("gui.mcacrime.hud.wanted") : null;
        if (badge != null) heat = heat.copy().append("  ").append(badge.copy().withStyle(
                style -> style.withColor(NameColors.RED_RGB)));

        int lineWidth = showHeat ? mc.font.width(heat) : 0;
        if (custody != null) lineWidth = Math.max(lineWidth, mc.font.width(custody));
        int boxW = lineWidth + PAD * 2;
        int boxH = (showHeat && custody != null ? 20 : 10) + PAD * 2;
        return new StatusPanel(showHeat, heat, custody, boxW, boxH);
    }

    private static int statusStackOffset(Minecraft mc, int width, int height) {
        StatusPanel status = statusPanel(mc);
        if (status == null) return 0;
        if (anchor() == HudAnchor.BOTTOM_LEFT) {
            CrimeHudLayout.Placement p = CrimeHudLayout.place(anchor(), width, height,
                    status.width(), status.height(), offsetX(), offsetY());
            return (int) Math.ceil(status.height() * p.scale()) + PAD;
        }
        return status.height() + PAD;
    }

    private static int topRightStackOffset(Minecraft mc, int width, int height) {
        if (anchor() != HudAnchor.TOP_RIGHT) return 6;
        int yOffset = offsetY();
        StatusPanel status = statusPanel(mc);
        if (status != null) {
            yOffset += status.height() + PAD;
        }
        if (McaCrimeConfig.CLIENT.hudRestraintPanel.get()) {
            java.util.List<RestraintHudSection.Row> rows = RestraintHudSection.rows(mc.player.getUUID());
            if (!rows.isEmpty()) {
                yOffset += RestraintHudSection.height(rows.size()) + PAD;
            }
        }
        return yOffset;
    }

    private static void renderStatus(GuiGraphics graphics, int width, int height) {
        if (suppressed() || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) return;
        Minecraft mc = Minecraft.getInstance();
        StatusPanel status = statusPanel(mc);
        if (status == null) return;

        CrimeHudLayout.Placement place = CrimeHudLayout.place(anchor(), width, height, status.width(), status.height(),
                offsetX(), offsetY());
        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale(), place.scale(), 1F);
        int x = 0;
        int y = 0;

        CrimeSprites.hudPlate(graphics, x, y, status.width(), status.height());
        // The band line stays a fill: it is one pixel tall and carries a colour, so a sprite for it
        // would be the same pixels plus a texture bind.
        CrimeSprites.rule(graphics, x, y, status.width(),
                0xFF000000 | (NameColors.rgb(ClientSelfData.band()) & 0xFFFFFF));
        if (status.showHeat()) graphics.drawString(mc.font, status.heat(), PAD, PAD, 0xFFCCCCCC, false);
        if (status.custody() != null) {
            graphics.drawString(mc.font, status.custody(), PAD, PAD + (status.showHeat() ? 10 : 0), 0xFFFFB060, false);
        }
        graphics.pose().popPose();
    }

    // ------------------------------------------------------------------ custody countdown

    /** The jail sentence or captivity clock, which previously existed only on the inventory card. */
    private static Component custodyLine() {
        long jailTicks = ClientSelfData.jailRemainingTicks();
        boolean captive = ClientCaptiveData.captive();
        if (jailTicks <= 0 && !captive) return null;

        Component line;
        if (jailTicks > 0) {
            line = Component.translatable(ClientSelfData.jailPaused()
                    ? "gui.mcacrime.hud.jail_paused" : "gui.mcacrime.hud.jail", TickFormat.compact(jailTicks));
        } else if (ClientCaptiveData.capRemainingTicks() > 0) {
            line = Component.translatable("gui.mcacrime.hud.captive_timed",
                    TickFormat.clock(ClientCaptiveData.capRemainingTicks()));
        } else {
            line = Component.translatable("gui.mcacrime.hud.captive");
        }

        return line;
    }

    // ------------------------------------------------------------------ guard duty / patrol tracker

    private static void renderGuardDuty(GuiGraphics graphics, int width, int height) {
        if (suppressed() || Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen) {
            return;
        }
        if (McaCrimeConfig.CLIENT.patrolWaypointStyle.get() == McaCrimeConfig.PatrolWaypointStyle.OFF) {
            return;
        }
        if (!ClientGuardData.hasTask()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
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

        int boxW = mc.font.width(header);
        for (FormattedCharSequence seq : line2Wrapped) {
            boxW = Math.max(boxW, mc.font.width(seq));
        }
        if (line3 != null) {
            boxW = Math.max(boxW, mc.font.width(line3));
        }
        boxW += PAD * 2 + 2;
        int lines = 1 + line2Wrapped.size() + (line3 != null ? 1 : 0);
        int boxH = lines * 10 + PAD * 2;

        int yOffset = topRightStackOffset(mc, width, height);
        int xOffset = anchor() == HudAnchor.TOP_RIGHT ? offsetX() : 6;
        CrimeHudLayout.Placement place = CrimeHudLayout.place(HudAnchor.TOP_RIGHT, width, height, boxW, boxH,
                xOffset, yOffset);
        graphics.pose().pushPose();
        graphics.pose().translate(place.x(), place.y(), 0);
        graphics.pose().scale(place.scale(), place.scale(), 1F);
        CrimeSprites.hudPlate(graphics, 0, 0, boxW, boxH);
        CrimeSprites.rule(graphics, 0, 0, boxW, 0xFFFFC845);
        graphics.drawString(mc.font, header, PAD, PAD, 0xFFFFE082, false);
        int drawY = PAD + 10;
        for (FormattedCharSequence seq : line2Wrapped) {
            graphics.drawString(mc.font, seq, PAD, drawY, 0xFFE6EDF3, false);
            drawY += 10;
        }
        if (line3 != null) {
            graphics.drawString(mc.font, line3, PAD, drawY, 0xFFFFA85C, false);
        }
        graphics.pose().popPose();
    }

    /** Eight-way relative arrow from player facing yaw to target delta (dx, dz). */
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
