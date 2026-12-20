package dev.otectus.mcacrime.client.render;
import dev.otectus.mcacrime.McaCrime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import dev.otectus.mcacrime.client.screen.PrisonScreen;

@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class PrisonCellRenderer {
    private PrisonCellRenderer() {}

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        var mc = Minecraft.getInstance();
        if (!(mc.screen instanceof PrisonScreen screen) || mc.options.hideGui || mc.level == null || mc.player == null)
            return;
        var cell = screen.overlay();
        if (cell == null || !mc.level.dimension().location().toString().equals(cell.dimension())
                || !mc.player.blockPosition().closerThan(cell.stand(), 32) || !mc.level.isLoaded(cell.stand())) return;
        int color = switch (cell.health()) {
            case "unknown" -> 0xb499ff;
            case "invalid" -> 0xff524f;
            case "safe" -> switch (cell.occupancy()) {
                case "occupied" -> 0x549dff;
                case "reserved" -> 0xffd842;
                default -> cell.disabled() || !cell.admitting() ? 0xb0b2b6 : 0x56ea87;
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
        buffers.endBatch(RenderType.lines());
        pose.popPose();
        pose.pushPose();
        pose.translate(cell.stand().getX() + .5 - camera.x, cell.stand().getY() + 1.35 - camera.y,
                cell.stand().getZ() + .5 - camera.z);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(-.022f, -.022f, .022f);
        var text = PrisonScreen.label(cell.occupancy()).copy().append(" / ").append(PrisonScreen.label(cell.health()));
        if (cell.disabled() || !cell.admitting()) text.append(" / ").append(PrisonScreen.label("paused"));
        mc.font.drawInBatch(text, -mc.font.width(text) / 2f, 0, color | 0xff000000, false,
                pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0x99000000, LightTexture.FULL_BRIGHT);
        pose.popPose();
        buffers.endBatch();
    }
}
