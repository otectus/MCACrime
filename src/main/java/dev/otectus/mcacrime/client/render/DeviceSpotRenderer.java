package dev.otectus.mcacrime.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.block.PilloryBlock;
import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import javax.annotation.Nullable;

/**
 * Outlines where a device's occupant will stand (0.8.0 review C1), while the player aims at an open pillory
 * or gallows and is leading somebody.
 *
 * <p>Visual only, and built from what the server said: "leading somebody" is the server-synced tether holder of a
 * restrained subject this client tracks, and the colour compares that subject with the server's own load radius.
 * Nothing here can load anybody; using the boards asks the server, which checks everything again. It never draws
 * for a captive the server has not told this client about, so it cannot reveal one.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class DeviceSpotRenderer {

    private DeviceSpotRenderer() {
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui || minecraft.player == null || minecraft.level == null
                || !(minecraft.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos aimed = hit.getBlockPos();
        BlockState state = minecraft.level.getBlockState(aimed);
        Vec3 standing = standingSpot(state, aimed);
        if (standing == null) {
            return;
        }
        Entity led = ledSubject(minecraft);
        if (led == null) {
            return;
        }
        double radius = dev.otectus.mcacrime.network.ServerRulesView.value("detention.load_radius")
                .map(DeviceSpotRenderer::parse).orElse(4.0D);
        double dx = led.getX() - standing.x;
        double dz = led.getZ() - standing.z;
        boolean inReach = dx * dx + dz * dz <= radius * radius
                && dev.otectus.mcacrime.detention.DeviceLoading.sameFloor(standing,
                new Vec3(led.getX(), Math.round(led.getY() * 2.0D) / 2.0D, led.getZ()));
        float r = inReach ? 0.35F : 1.0F;
        float g = inReach ? 1.0F : 0.7F;
        float b = 0.3F;
        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        AABB box = new AABB(standing.x - 0.3D, standing.y, standing.z - 0.3D,
                standing.x + 0.3D, standing.y + 1.8D, standing.z + 0.3D).move(-camera.x, -camera.y, -camera.z);
        LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()), box, r, g, b, 0.9F);
        buffers.endBatch(RenderType.lines());
    }

    /** The standing spot of an open loadable device at {@code pos}, or null. */
    @Nullable
    static Vec3 standingSpot(BlockState state, BlockPos pos) {
        if (state.getBlock() instanceof PilloryBlock && !state.getValue(PilloryBlock.CLOSED)) {
            BlockPos device = PilloryBlock.devicePos(state, pos);
            return PilloryBlock.standingPosition(state.getValue(PilloryBlock.FACING), device);
        }
        if (state.getBlock() instanceof dev.otectus.mcacrime.block.GallowsBlock
                && dev.otectus.mcacrime.block.GallowsBlock.open(state)) {
            BlockPos device = dev.otectus.mcacrime.block.GallowsBlock.devicePos(state, pos);
            return dev.otectus.mcacrime.block.GallowsBlock.standingPosition(device);
        }
        return null;
    }

    /** The nearest subject the server says the local player is leading, or null. */
    @Nullable
    static Entity ledSubject(Minecraft minecraft) {
        int self = minecraft.player.getId();
        Entity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (PhysicalRestraintView view : ClientPhysicalRestraintData.all().values()) {
            if (view.tetherHolderEntityId() != self) {
                continue;
            }
            for (Entity entity : minecraft.level.entitiesForRendering()) {
                if (entity.getUUID().equals(view.subject())) {
                    double distance = entity.distanceToSqr(minecraft.player);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = entity;
                    }
                    break;
                }
            }
        }
        return best;
    }

    private static double parse(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException bad) {
            return 4.0D;
        }
    }
}
