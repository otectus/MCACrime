package dev.otectus.mcacrime.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientGuardData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Renders client-only in-world visual markers for the local officer's active guard patrol waypoints (0.8.1).
 *
 * <p>Visible only to the assigned player, only in the patrol's dimension, and controlled by
 * {@link McaCrimeConfig.Client#patrolWaypointStyle}.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class GuardPatrolWaypointRenderer {

    private static final double LABEL_RANGE_SQR = 96.0D * 96.0D;
    private static final double PARTICLE_RANGE_SQR = 64.0D * 64.0D;
    private static final double RENDER_RANGE_SQR = 256.0D * 256.0D;

    private static int particleTicker;

    private GuardPatrolWaypointRenderer() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused() || mc.player == null || mc.level == null || !McaCrimeConfig.clientLoaded()) {
            return;
        }
        if (McaCrimeConfig.CLIENT.patrolWaypointStyle.get() != McaCrimeConfig.PatrolWaypointStyle.FULL) {
            return;
        }
        boolean activePatrol = ClientGuardData.isPatrol()
                && mc.level.dimension().location().equals(ClientGuardData.taskDimension());
        BlockPos celebrated = ClientGuardData.celebrationPos();
        net.minecraft.resources.ResourceLocation celebratedDim = ClientGuardData.celebrationDimension();
        boolean activeCelebration = celebrated != null
                && (celebratedDim == null || mc.level.dimension().location().equals(celebratedDim));
        if (!activePatrol && !activeCelebration) {
            return;
        }
        if (++particleTicker < 4) {
            return;
        }
        particleTicker = 0;
        BlockPos next = activePatrol ? ClientGuardData.nextWaypoint() : null;
        if (next != null && mc.player.distanceToSqr(next.getX() + 0.5D, next.getY() + 0.5D, next.getZ() + 0.5D)
                <= PARTICLE_RANGE_SQR) {
            double angle = mc.level.random.nextDouble() * Math.PI * 2.0D;
            double radius = 0.65D + mc.level.random.nextDouble() * 0.35D;
            mc.level.addParticle(ParticleTypes.END_ROD,
                    next.getX() + 0.5D + Math.cos(angle) * radius,
                    next.getY() + 0.25D + mc.level.random.nextDouble() * 1.4D,
                    next.getZ() + 0.5D + Math.sin(angle) * radius,
                    0.0D, 0.03D, 0.0D);
        }
        if (activeCelebration && mc.player.distanceToSqr(celebrated.getX() + 0.5D, celebrated.getY() + 0.5D,
                celebrated.getZ() + 0.5D) <= PARTICLE_RANGE_SQR) {
            mc.level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                    celebrated.getX() + 0.5D + (mc.level.random.nextDouble() - 0.5D) * 1.4D,
                    celebrated.getY() + 0.8D + mc.level.random.nextDouble() * 0.8D,
                    celebrated.getZ() + 0.5D + (mc.level.random.nextDouble() - 0.5D) * 1.4D,
                    0.0D, 0.04D, 0.0D);
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.level == null || !McaCrimeConfig.clientLoaded()) {
            return;
        }
        McaCrimeConfig.PatrolWaypointStyle style = McaCrimeConfig.CLIENT.patrolWaypointStyle.get();
        if (style == McaCrimeConfig.PatrolWaypointStyle.OFF
                || style == McaCrimeConfig.PatrolWaypointStyle.HUD_ONLY) {
            return;
        }
        if (!ClientGuardData.isPatrol()
                || !mc.level.dimension().location().equals(ClientGuardData.taskDimension())) {
            return;
        }
        List<BlockPos> waypoints = ClientGuardData.waypoints();
        int progress = ClientGuardData.progress();
        if (waypoints.isEmpty() || progress >= waypoints.size()) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());

        boolean full = style == McaCrimeConfig.PatrolWaypointStyle.FULL;
        boolean pulsing = ClientGuardData.pingActive();

        for (int i = progress; i < waypoints.size(); i++) {
            BlockPos pos = waypoints.get(i);
            if (mc.player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D)
                    > RENDER_RANGE_SQR) {
                continue;
            }
            boolean active = (i == progress);
            if (!active && !full) {
                continue;
            }
            double cx = pos.getX() + 0.5D - camera.x;
            double cy = pos.getY() - camera.y;
            double cz = pos.getZ() + 0.5D - camera.z;

            if (active) {
                float pulse = pulsing
                        ? (0.65F + 0.35F * (float) Math.sin((mc.level.getGameTime()
                                + event.getPartialTick().getGameTimeDeltaPartialTick(false)) * 0.35D))
                        : 0.92F;
                float r = 1.0F;
                float g = pulsing ? 0.92F : 0.82F;
                float b = pulsing ? 0.35F : 0.22F;

                // Ground target ring
                AABB ring = new AABB(cx - 1.1D, cy + 0.03D, cz - 1.1D, cx + 1.1D, cy + 0.16D, cz + 1.1D);
                LevelRenderer.renderLineBox(pose, lines, ring, r, g, b, pulse);

                // Vertical beacon column
                double desiredHeight = full ? (pulsing ? 26.0D : 16.0D) : 3.5D;
                double height = clampColumnHeight(mc.level, pos, desiredHeight);
                double half = pulsing ? 0.26D : 0.18D;
                AABB column = new AABB(cx - half, cy + 0.16D, cz - half, cx + half, cy + height, cz + half);
                LevelRenderer.renderLineBox(pose, lines, column, 0.25F, 0.92F, 1.0F, full ? 0.78F : 0.6F);
            } else {
                // Dimmer cyan ground marker for upcoming unvisited points
                AABB ring = new AABB(cx - 0.75D, cy + 0.03D, cz - 0.75D, cx + 0.75D, cy + 0.14D, cz + 0.75D);
                LevelRenderer.renderLineBox(pose, lines, ring, 0.25F, 0.78F, 0.95F, 0.45F);
            }
        }
        buffers.endBatch(RenderType.lines());

        // Floating distance label above the next/active point when within render range
        BlockPos next = waypoints.get(progress);
        double distSqr = mc.player.distanceToSqr(next.getX() + 0.5D, next.getY() + 0.5D, next.getZ() + 0.5D);
        if (distSqr <= LABEL_RANGE_SQR) {
            int meters = (int) Math.round(Math.hypot(
                    next.getX() + 0.5D - mc.player.getX(),
                    next.getZ() + 0.5D - mc.player.getZ()));
            String label = ClientGuardData.labelAt(progress);
            Component text = label.isEmpty()
                    ? Component.translatable("gui.mcacrime.patrol.marker_plain", progress + 1, meters)
                    : Component.translatable("gui.mcacrime.patrol.marker", progress + 1, label, meters);

            double lx = next.getX() + 0.5D - camera.x;
            double ly = next.getY() + (full ? 2.6D : 2.1D) - camera.y;
            double lz = next.getZ() + 0.5D - camera.z;

            pose.pushPose();
            pose.translate(lx, ly, lz);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            pose.scale(-0.028F, -0.028F, 0.028F);
            Matrix4f mat = pose.last().pose();
            float xOff = -mc.font.width(text) / 2.0F;
            int bg = (int) (mc.options.getBackgroundOpacity(0.35F) * 255.0F) << 24;
            mc.font.drawInBatch(text, xOff, 0.0F, 0x55FFE082, false, mat, buffers,
                    Font.DisplayMode.SEE_THROUGH, bg, LightTexture.FULL_BRIGHT);
            mc.font.drawInBatch(text, xOff, 0.0F, 0xFFFFE082, false, mat, buffers,
                    Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
            pose.popPose();
            buffers.endBatch();
        }
    }

    private static double clampColumnHeight(net.minecraft.world.level.Level level, BlockPos base, double desiredHeight) {
        int maxSteps = Math.max(1, (int) Math.ceil(desiredHeight));
        for (int dy = 1; dy <= maxSteps; dy++) {
            BlockPos check = base.above(dy);
            net.minecraft.world.level.block.state.BlockState state = level.getBlockState(check);
            if (state.canOcclude() && state.isSolidRender(level, check)) {
                return Math.max(0.5D, dy - 0.1D);
            }
        }
        return desiredHeight;
    }
}
