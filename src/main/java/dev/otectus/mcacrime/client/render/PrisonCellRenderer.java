package dev.otectus.mcacrime.client.render;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.client.ClientPrisonExitSelection;
import dev.otectus.mcacrime.client.screen.PrisonScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class PrisonCellRenderer {
    private PrisonCellRenderer() {}

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null || mc.player == null) return;
        if (ClientPrisonExitSelection.active()) {
            renderExitSelection(event, mc);
            return;
        }
        if (!(mc.screen instanceof PrisonScreen screen)) return;
        var cell = screen.overlay();
        if (cell == null || !mc.level.dimension().location().toString().equals(cell.dimension())
                || !mc.player.blockPosition().closerThan(cell.stand(), 32) || !mc.level.isLoaded(cell.stand())) return;
        int color = switch (cell.health()) {
            case "unknown" -> 0xb499ff;
            case "invalid", "door_locked" -> 0xff524f;
            case "safe" -> switch (cell.occupancy()) {
                case "occupied" -> 0x549dff;
                case "reserved", "transfer" -> 0xffd842;
                default -> "retired".equals(cell.availability()) ? 0x8dd4ff
                        : cell.disabled() || !cell.admitting() ? 0xb0b2b6 : 0x56ea87;
            };
            default -> 0xff982f;
        };
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        var bounds = new AABB(cell.min()).minmax(new AABB(cell.max()));
        if (bounds.getSize() <= 32) LevelRenderer.renderLineBox(pose, lines, bounds.deflate(.02),
                (color >> 16) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, .9f);
        for (BlockPos pos : new BlockPos[]{cell.stand(), cell.bed(), cell.door(), cell.exit()}) {
            if (pos == null || !pos.closerThan(cell.stand(), 32) || !mc.level.isLoaded(pos)) continue;
            LevelRenderer.renderLineBox(pose, lines, new AABB(pos).inflate(.01), .95f, .78f, .39f, .9f);
        }
        if (cell.effectiveExit() != null && !cell.effectiveExit().equals(cell.exit())
                && cell.effectiveExit().closerThan(mc.player.blockPosition(), 56)
                && mc.level.isLoaded(cell.effectiveExit())) {
            LevelRenderer.renderLineBox(pose, lines,
                    new AABB(cell.effectiveExit()).expandTowards(0, 1, 0).inflate(.02),
                    .48f, .91f, .78f, .95f);
        }
        buffers.endBatch(RenderType.lines());
        pose.popPose();
        pose.pushPose();
        pose.translate(cell.stand().getX() + .5 - camera.x, cell.stand().getY() + 1.35 - camera.y,
                cell.stand().getZ() + .5 - camera.z);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(-.022f, -.022f, .022f);
        var text = PrisonScreen.label(cell.occupancy()).copy().append(" / ").append(PrisonScreen.label(cell.health()));
        if ("retired".equals(cell.availability())) text.append(" / ").append(PrisonScreen.label("retired"));
        else if (cell.disabled()) text.append(" / ").append(PrisonScreen.label("availability.disabled"));
        else if (!cell.admitting()) text.append(" / ").append(PrisonScreen.label("paused"));
        mc.font.drawInBatch(text, -mc.font.width(text) / 2f, 0, color | 0xff000000, false,
                pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0x99000000, LightTexture.FULL_BRIGHT);
        pose.popPose();
        buffers.endBatch();
    }

    private static void renderExitSelection(RenderLevelStageEvent event, Minecraft mc) {
        if (!mc.level.dimension().location().toString().equals(ClientPrisonExitSelection.dimension())) {
            return;
        }
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        BlockPos currentExit = ClientPrisonExitSelection.currentExit();
        BlockPos floor = ClientPrisonExitSelection.previewFloor();
        BlockPos feet = ClientPrisonExitSelection.previewFeet();

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        if (currentExit != null && currentExit.closerThan(mc.player.blockPosition(), 64) && mc.level.isLoaded(currentExit)) {
            LevelRenderer.renderLineBox(pose, lines, new AABB(currentExit).expandTowards(0, 1, 0).inflate(.01),
                    .95f, .78f, .39f, .75f);
        }
        if (floor != null && feet != null && feet.closerThan(mc.player.blockPosition(), 64)) {
            boolean valid = ClientPrisonExitSelection.valid();
            float r = valid ? .34f : 1.0f;
            float g = valid ? .92f : .32f;
            float b = valid ? .53f : .31f;
            LevelRenderer.renderLineBox(pose, lines, new AABB(floor).inflate(.015), r, g, b, .95f);
            AABB stand = new AABB(
                    feet.getX() + 0.2D, feet.getY(), feet.getZ() + 0.2D,
                    feet.getX() + 0.8D, feet.getY() + 1.8D, feet.getZ() + 0.8D);
            LevelRenderer.renderLineBox(pose, lines, stand, r, g, b, .95f);
        }
        buffers.endBatch(RenderType.lines());
        pose.popPose();

        if (feet != null && feet.closerThan(mc.player.blockPosition(), 48)) {
            boolean valid = ClientPrisonExitSelection.valid();
            int color = valid ? 0xff56ea87 : 0xffff6663;
            Component line1 = Component.literal(ClientPrisonExitSelection.prisonName() + " · " + feet.toShortString());
            Component line2 = valid ? PrisonScreen.label("exit_valid")
                    : PrisonScreen.exitReasonLabel(ClientPrisonExitSelection.reasonCode());
            pose.pushPose();
            pose.translate(feet.getX() + 0.5D - camera.x, feet.getY() + 2.25D - camera.y,
                    feet.getZ() + 0.5D - camera.z);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            pose.scale(-0.022f, -0.022f, 0.022f);
            mc.font.drawInBatch(line1, -mc.font.width(line1) / 2f, -10, 0xfff8ead2, false,
                    pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0x99000000, LightTexture.FULL_BRIGHT);
            mc.font.drawInBatch(line2, -mc.font.width(line2) / 2f, 1, color, false,
                    pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0x99000000, LightTexture.FULL_BRIGHT);
            pose.popPose();
            buffers.endBatch();
        }
    }
}
