package dev.otectus.mcacrime.mixin.client;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientRestraintRig;
import dev.otectus.mcacrime.client.render.restraint.RestraintAnimations;
import dev.otectus.mcacrime.client.render.restraint.RigAdapter;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Poses a restrained or detained entity from everything they are wearing and the device holding them
 * (0.7.5 M2.10; reworked in the 0.8.0 review, A1).
 *
 * <p>This exists because no NeoForge event can express the pose. {@code RenderLivingEvent.Pre} fires before
 * {@code setupAnim}, so anything it writes to the arms is overwritten a moment later; and no
 * {@code HumanoidModel.ArmPose} constant represents bound hands.
 *
 * <p><b>Why the renderer and not the model.</b> Injecting after the {@code setupAnim} call inside
 * {@code LivingEntityRenderer#render} is provably after <em>whatever</em> model that renderer owns has
 * finished animating, including MCA's villager model, whose own {@code setupAnim} copies the limbs into its
 * limb wear before returning. That is why the pose then re-copies the posed limbs into every overlay
 * {@link RigAdapter} resolved for the model class; without it MCA's clothing floats where the unbound arms
 * would have been.
 *
 * <p><b>Scoped.</b> Every part written is snapshotted first and restored at the end of {@code render}, after
 * the last layer (armour, clothing, held items, the worn-gear layer) has drawn from the pose. A render that
 * threw before reaching its end is restored at the start of the next one through the same renderer.
 *
 * <p><b>Gated.</b> The same rig answer the worn-gear layer uses decides whether to pose at all: a Townstead
 * stage drawn on a body without arms is not given a humanoid arm pose. An unsupported model class is drawn
 * unposed (once-logged by {@link RigAdapter}).
 *
 * <p><b>Discipline.</b> It reads a client cache the server populates and a client config key, nothing else.
 * It is {@code @Inject}, never {@code @Overwrite}, and listed only in the {@code client} array of
 * {@code mcacrime.mixins.json}, so a dedicated server never loads it.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class RestraintPoseMixin {

    @Unique
    private RestraintAnimations.Snapshot mcacrime$posed;

    @Inject(
            method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"))
    private void mcacrime$restoreStale(LivingEntity entity, float entityYaw, float partialTick,
                                       com.mojang.blaze3d.vertex.PoseStack poseStack,
                                       net.minecraft.client.renderer.MultiBufferSource buffers,
                                       int packedLight, CallbackInfo ci) {
        mcacrime$restore();
    }

    @Inject(
            method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/model/EntityModel;setupAnim"
                            + "(Lnet/minecraft/world/entity/Entity;FFFFF)V",
                    shift = At.Shift.AFTER))
    private void mcacrime$poseRestrained(LivingEntity entity, float entityYaw, float partialTick,
                                         com.mojang.blaze3d.vertex.PoseStack poseStack,
                                         net.minecraft.client.renderer.MultiBufferSource buffers,
                                         int packedLight, CallbackInfo ci) {
        if (!McaCrimeConfig.clientLoaded() || !McaCrimeConfig.CLIENT.renderRestraintPose.get()) {
            return;
        }
        RestraintAnimations.Pose pose = RestraintAnimations.poseFor(entity.getUUID());
        if (!pose.posesBody()) {
            return;
        }
        LivingEntityRenderer<?, ?> renderer = (LivingEntityRenderer<?, ?>) (Object) this;
        if (!(renderer.getModel() instanceof HumanoidModel<?> model) || !ClientRestraintRig.humanoid(entity)) {
            return;
        }
        RigAdapter.Layout layout = RigAdapter.layout(model);
        if (!layout.supported()) {
            return;
        }
        mcacrime$restore();
        mcacrime$posed = RestraintAnimations.apply(model, pose, layout, entity.isPassenger(), entity.isSleeping());
    }

    @Inject(
            method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("RETURN"))
    private void mcacrime$restorePose(LivingEntity entity, float entityYaw, float partialTick,
                                      com.mojang.blaze3d.vertex.PoseStack poseStack,
                                      net.minecraft.client.renderer.MultiBufferSource buffers,
                                      int packedLight, CallbackInfo ci) {
        mcacrime$restore();
    }

    @Unique
    private void mcacrime$restore() {
        RestraintAnimations.Snapshot posed = mcacrime$posed;
        if (posed != null) {
            mcacrime$posed = null;
            posed.restore();
        }
    }
}
