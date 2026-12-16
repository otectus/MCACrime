package dev.otectus.mcacrime.client.render.restraint;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.client.ClientRestraintRig;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/**
 * Draws every worn restraint a subject is wearing across all three slots (wide &amp; slim rigs),
 * plus dynamic 3D catenary chains/tape bridges connecting paired cuffs/ankles cleanly in any pose.
 */
public class RestraintSlotLayer<T extends LivingEntity, M extends HumanoidModel<T>>
        extends RenderLayer<T, M> {

    private static final float MODEL_ORIGIN_HEIGHT = 1.501F;
    private static final float UNITS_PER_BLOCK = 16.0F;
    private static final float BAND_HALF_WIDTH = 2.5F;
    private static final int CONNECTOR_SEGMENTS = 6;
    private static final float CHAIN_HALF_WIDTH = 0.036F;
    private static final float TAPE_HALF_WIDTH = 0.030F;

    private final Map<ResourceLocation, ModelPart> baked = new HashMap<>();
    private final Map<ResourceLocation, ModelPart> bakedSlim = new HashMap<>();

    private final ModelPart fallbackBand;

    // Frame-local scratch math objects (safe on the single render thread, zero per-frame heap alloc).
    private final Quaternionf scratchRot = new Quaternionf();
    private final Vector3f scratchA = new Vector3f();
    private final Vector3f scratchB = new Vector3f();

    public RestraintSlotLayer(RenderLayerParent<T, M> parent, EntityModelSet models) {
        super(parent);
        RestraintModels.all().forEach((definitionId, worn) -> {
            baked.put(definitionId, models.bakeLayer(worn.layer()));
            if (worn.slimLayer() != null) {
                bakedSlim.put(definitionId, models.bakeLayer(worn.slimLayer()));
            }
        });
        ModelPart handcuffs = baked.get(RestraintDefinitions.HANDCUFFS_ARMS);
        this.fallbackBand = handcuffs == null ? null : handcuffs.getChild(RestraintModels.RIGHT_ARM);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, T entity,
                       float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (!McaCrimeConfig.clientLoaded() || !McaCrimeConfig.CLIENT.renderWornRestraints.get()
                || entity.isInvisible()) {
            return;
        }
        PhysicalRestraintView view = ClientPhysicalRestraintData.get(entity.getUUID()).orElse(null);
        if (view == null || view.slots().isEmpty()) {
            return;
        }
        M model = getParentModel();
        if (!hasLimbs(model, entity)) {
            renderFallbackBand(pose, buffers, light, entity);
            return;
        }
        boolean slim = RigAdapter.slimArms(model);
        float headScale = RigAdapter.headScale(model);
        for (RestraintSlot slot : RestraintSlot.values()) {
            view.slot(slot).ifPresent(slotView ->
                    renderWorn(pose, buffers, light, model, slotView.definitionId(), slim, headScale));
        }
    }

    private void renderWorn(PoseStack pose, MultiBufferSource buffers, int light, M model,
                            ResourceLocation definitionId, boolean slim, float headScale) {
        RestraintModels.Worn worn = RestraintModels.forDefinition(definitionId).orElse(null);
        ModelPart root = slim && bakedSlim.containsKey(definitionId)
                ? bakedSlim.get(definitionId) : baked.get(definitionId);
        if (worn == null || root == null) {
            return;
        }
        VertexConsumer buffer = buffers.getBuffer(RenderType.entityCutoutNoCull(worn.texture()));
        for (String attachment : worn.attachments()) {
            ModelPart part = child(root, attachment);
            ModelPart source = bodyPart(model, attachment);
            if (part == null || source == null || !source.visible) {
                continue;
            }
            part.copyFrom(source);
            if (RestraintModels.HEAD.equals(attachment) && Math.abs(headScale - 1.0F) > 0.01F) {
                pose.pushPose();
                pose.scale(headScale, headScale, headScale);
                part.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
                pose.popPose();
            } else {
                part.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
            }
        }
        renderConnector(pose, buffer, light, model, worn.connector(), slim);
    }

    private void renderConnector(PoseStack pose, VertexConsumer buffer, int light, M model,
                                 RestraintModels.ConnectorKind connector, boolean slim) {
        if (connector == RestraintModels.ConnectorKind.NONE) {
            return;
        }
        ModelPart rightPart;
        ModelPart leftPart;
        float rightLocalX;
        float leftLocalX;
        float localY;
        boolean isTape = connector == RestraintModels.ConnectorKind.TAPE_ARMS
                || connector == RestraintModels.ConnectorKind.TAPE_LEGS;
        if (connector == RestraintModels.ConnectorKind.CHAIN_ARMS
                || connector == RestraintModels.ConnectorKind.TAPE_ARMS) {
            rightPart = model.rightArm;
            leftPart = model.leftArm;
            rightLocalX = slim ? 1.1F : 1.15F;
            leftLocalX = slim ? -1.1F : -1.15F;
            localY = connector == RestraintModels.ConnectorKind.TAPE_ARMS ? 7.5F : 8.0F;
        } else {
            rightPart = model.rightLeg;
            leftPart = model.leftLeg;
            rightLocalX = 2.15F;
            leftLocalX = -2.15F;
            localY = connector == RestraintModels.ConnectorKind.TAPE_LEGS ? 9.5F : 10.0F;
        }
        if (rightPart == null || leftPart == null || !rightPart.visible || !leftPart.visible) {
            return;
        }
        transformAnchor(rightPart, rightLocalX, localY, 0.0F, scratchA);
        transformAnchor(leftPart, leftLocalX, localY, 0.0F, scratchB);

        float dx = scratchB.x - scratchA.x;
        float dy = scratchB.y - scratchA.y;
        float dz = scratchB.z - scratchA.z;
        float dist = Mth.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 0.015F || dist >= 1.35F) {
            return;
        }

        float sagMax = isTape ? Math.min(0.010F, dist * 0.03F) : Math.min(0.065F, dist * 0.22F);
        float halfW = isTape ? TAPE_HALF_WIDTH : CHAIN_HALF_WIDTH;

        // Build two orthogonal unit vectors perpendicular to the chord AB for a crisp X cross-section.
        float dirX = dx / dist;
        float dirY = dy / dist;
        float dirZ = dz / dist;
        float upX = 0.0F;
        float upY = 1.0F;
        float upZ = 0.0F;
        if (Math.abs(dirY) > 0.92F) {
            upY = 0.0F;
            upZ = 1.0F;
        }
        // n1 = normalize(dir x up)
        float n1x = dirY * upZ - dirZ * upY;
        float n1y = dirZ * upX - dirX * upZ;
        float n1z = dirX * upY - dirY * upX;
        float n1Len = Mth.sqrt(n1x * n1x + n1y * n1y + n1z * n1z);
        if (n1Len < 1.0E-4F) {
            return;
        }
        n1x /= n1Len;
        n1y /= n1Len;
        n1z /= n1Len;
        // n2 = dir x n1 (already unit length)
        float n2x = dirY * n1z - dirZ * n1y;
        float n2y = dirZ * n1x - dirX * n1z;
        float n2z = dirX * n1y - dirY * n1x;

        // Rotate both normals 45 deg so crossed planes read cleanly from front/top/side angles.
        float p1x = (n1x + n2x) * 0.7071F * halfW;
        float p1y = (n1y + n2y) * 0.7071F * halfW;
        float p1z = (n1z + n2z) * 0.7071F * halfW;
        float p2x = (n1x - n2x) * 0.7071F * halfW;
        float p2y = (n1y - n2y) * 0.7071F * halfW;
        float p2z = (n1z - n2z) * 0.7071F * halfW;

        // UV coords on the 32x32 sheet: chain strip at (0..16, 16..20), tape strip at (0..16, 18..20).
        float vMin = isTape ? 18.0F / 32.0F : 16.0F / 32.0F;
        float vMax = isTape ? 20.0F / 32.0F : 20.0F / 32.0F;
        float uSpan = Mth.clamp(dist / 0.45F, 0.25F, 1.0F) * (16.0F / 32.0F);

        Matrix4f mat = pose.last().pose();
        var normalMat = pose.last().normal();

        for (int i = 0; i < CONNECTOR_SEGMENTS; i++) {
            float t0 = i / (float) CONNECTOR_SEGMENTS;
            float t1 = (i + 1) / (float) CONNECTOR_SEGMENTS;
            float sag0 = 4.0F * t0 * (1.0F - t0) * sagMax;
            float sag1 = 4.0F * t1 * (1.0F - t1) * sagMax;

            float x0 = scratchA.x + dx * t0;
            float y0 = scratchA.y + dy * t0 + sag0; // +Y is downward in model space
            float z0 = scratchA.z + dz * t0;

            float x1 = scratchA.x + dx * t1;
            float y1 = scratchA.y + dy * t1 + sag1;
            float z1 = scratchA.z + dz * t1;

            float u0 = t0 * uSpan;
            float u1 = t1 * uSpan;

            emitQuad(buffer, mat, normalMat, x0, y0, z0, x1, y1, z1, p1x, p1y, p1z, u0, u1, vMin, vMax, light);
            emitQuad(buffer, mat, normalMat, x0, y0, z0, x1, y1, z1, p2x, p2y, p2z, u0, u1, vMin, vMax, light);
        }
    }

    private static void emitQuad(VertexConsumer buffer, Matrix4f mat, org.joml.Matrix3f normalMat,
                                 float x0, float y0, float z0, float x1, float y1, float z1,
                                 float ox, float oy, float oz,
                                 float u0, float u1, float v0, float v1, int light) {
        buffer.vertex(mat, x0 - ox, y0 - oy, z0 - oz).color(255, 255, 255, 255)
                .uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(normalMat, 0.0F, -1.0F, 0.0F).endVertex();
        buffer.vertex(mat, x1 - ox, y1 - oy, z1 - oz).color(255, 255, 255, 255)
                .uv(u1, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(normalMat, 0.0F, -1.0F, 0.0F).endVertex();
        buffer.vertex(mat, x1 + ox, y1 + oy, z1 + oz).color(255, 255, 255, 255)
                .uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(normalMat, 0.0F, -1.0F, 0.0F).endVertex();
        buffer.vertex(mat, x0 + ox, y0 + oy, z0 + oz).color(255, 255, 255, 255)
                .uv(u0, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(normalMat, 0.0F, -1.0F, 0.0F).endVertex();
    }

    /** Matches {@link ModelPart#translateAndRotate}: translate(pivot/16) * rotationZYX(z, y, x) * scale. */
    private void transformAnchor(ModelPart part, float localX, float localY, float localZ, Vector3f out) {
        out.set((localX / UNITS_PER_BLOCK) * part.xScale,
                (localY / UNITS_PER_BLOCK) * part.yScale,
                (localZ / UNITS_PER_BLOCK) * part.zScale);
        if (part.xRot != 0.0F || part.yRot != 0.0F || part.zRot != 0.0F) {
            scratchRot.rotationZYX(part.zRot, part.yRot, part.xRot);
            out.rotate(scratchRot);
        }
        out.add(part.x / UNITS_PER_BLOCK, part.y / UNITS_PER_BLOCK, part.z / UNITS_PER_BLOCK);
    }

    @Nullable
    private static ModelPart child(ModelPart root, String name) {
        return root.hasChild(name) ? root.getChild(name) : null;
    }

    @Nullable
    private ModelPart bodyPart(M model, String attachment) {
        return switch (attachment) {
            case RestraintModels.HEAD -> model.head;
            case RestraintModels.BODY -> model.body;
            case RestraintModels.RIGHT_ARM -> model.rightArm;
            case RestraintModels.LEFT_ARM -> model.leftArm;
            case RestraintModels.RIGHT_LEG -> model.rightLeg;
            case RestraintModels.LEFT_LEG -> model.leftLeg;
            default -> null;
        };
    }

    private boolean hasLimbs(M model, T entity) {
        return model.rightArm.visible && model.leftArm.visible && ClientRestraintRig.humanoid(entity);
    }

    private void renderFallbackBand(PoseStack pose, MultiBufferSource buffers, int light, T entity) {
        if (fallbackBand == null) {
            return;
        }
        RestraintModels.Worn worn = RestraintModels.forDefinition(RestraintDefinitions.HANDCUFFS_ARMS).orElse(null);
        if (worn == null) {
            return;
        }
        VertexConsumer buffer = buffers.getBuffer(RenderType.entityCutoutNoCull(worn.texture()));
        float half = Math.max(0.05F, entity.getBbWidth() * 0.5F);
        float scale = (half * UNITS_PER_BLOCK + 0.6F) / BAND_HALF_WIDTH;
        float y = MODEL_ORIGIN_HEIGHT - entity.getBbHeight() * 0.5F;

        fallbackBand.loadPose(PartPose.ZERO);
        pose.pushPose();
        pose.translate(0.0F, y, 0.0F);
        pose.scale(scale, 1.0F, scale);
        fallbackBand.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }
}
