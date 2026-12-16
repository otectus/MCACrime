package dev.otectus.mcacrime;

import dev.otectus.mcacrime.client.render.restraint.RestraintAnimations;
import dev.otectus.mcacrime.client.render.restraint.RestraintAnimations.ArmPose;
import dev.otectus.mcacrime.client.render.restraint.RestraintAnimations.DevicePose;
import dev.otectus.mcacrime.client.render.restraint.RestraintAnimations.Pose;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.world.entity.LivingEntity;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies restrained limb rotations keep wrists inward, shoulders attached, and leg strides bounded.
 */
class RestraintAnimationsTest {

    private static HumanoidModel<LivingEntity> dummyHumanoid() {
        return new HumanoidModel<>(HumanoidModel.createMesh(CubeDeformation.NONE, 0.0F).getRoot().bake(64, 64));
    }

    @Test
    void frontArmBindingRotatesWristsInwardNotSplayedOutward() {
        HumanoidModel<LivingEntity> model = dummyHumanoid();
        float origRightZ = model.rightArm.zRot;
        float origLeftZ = model.leftArm.zRot;

        var snap = RestraintAnimations.apply(model, new Pose(ArmPose.ARMS_TIED_FRONT, false, false));
        assertNotNull(snap);
        assertTrue(model.rightArm.zRot < 0.0F, "right arm must angle inward (negative Z), got " + model.rightArm.zRot);
        assertTrue(model.leftArm.zRot > 0.0F, "left arm must angle inward (positive Z), got " + model.leftArm.zRot);
        assertTrue(model.rightArm.yRot < 0.0F && model.leftArm.yRot > 0.0F, "wrists must turn inward toward center");

        snap.restore();
        assertEquals(origRightZ, model.rightArm.zRot, 1e-5F);
        assertEquals(origLeftZ, model.leftArm.zRot, 1e-5F);
    }

    @Test
    void behindArmBindingKeepsShouldersFlushAndWristsInward() {
        HumanoidModel<LivingEntity> model = dummyHumanoid();
        float origZ = model.rightArm.z;

        var snap = RestraintAnimations.apply(model, new Pose(ArmPose.ARMS_TIED_BEHIND, false, false));
        assertNotNull(snap);
        assertTrue(model.rightArm.zRot < 0.0F && model.leftArm.zRot > 0.0F,
                "behind-back wrists must angle inward rather than flaring outward");
        assertTrue(model.rightArm.z - origZ <= 0.6F && model.rightArm.z >= origZ,
                "shoulder z setback must remain <= 0.6F so upper arms never detach");

        snap.restore();
        assertEquals(origZ, model.rightArm.z, 1e-5F);
    }

    @Test
    void legBindingClampsShackledStrideAndFreezesLockedLegs() {
        HumanoidModel<LivingEntity> shackled = dummyHumanoid();
        shackled.rightLeg.xRot = 0.85F;
        shackled.leftLeg.xRot = -0.85F;
        RestraintAnimations.apply(shackled, new Pose(ArmPose.FREE, true, false, DevicePose.NONE, false));
        assertEquals(0.22F, shackled.rightLeg.xRot, 1e-4F);
        assertEquals(-0.22F, shackled.leftLeg.xRot, 1e-4F);
        assertTrue(shackled.rightLeg.zRot < 0.0F && shackled.leftLeg.zRot > 0.0F,
                "shackled legs must angle inward at ankles");

        HumanoidModel<LivingEntity> locked = dummyHumanoid();
        locked.rightLeg.xRot = 0.75F;
        locked.leftLeg.xRot = -0.75F;
        RestraintAnimations.apply(locked, new Pose(ArmPose.FREE, true, false, DevicePose.NONE, true));
        assertEquals(0.0F, locked.rightLeg.xRot, 1e-5F);
        assertEquals(0.0F, locked.leftLeg.xRot, 1e-5F);
    }

    @Test
    void poseForDistinguishesShacklesFromVoluntaryBlockingTape() {
        UUID id = UUID.fromString("12345678-1234-1234-1234-123456789012");
        PhysicalRestraintView shackledView = new PhysicalRestraintView(id, 1L, 1L,
                Map.of(RestraintSlot.LEGS, new PhysicalRestraintView.SlotView(
                        RestraintDefinitions.SHACKLES_LEGS, 1.0F, false)),
                PhysicalRestraintView.NO_HOLDER, false);
        Pose shackledPose = RestraintAnimations.poseFor(shackledView);
        assertTrue(shackledPose.legsTied());
        assertFalse(shackledPose.legsLocked(), "iron shackles allow short shuffling steps");

        PhysicalRestraintView tapedView = new PhysicalRestraintView(id, 1L, 2L,
                Map.of(RestraintSlot.LEGS, new PhysicalRestraintView.SlotView(
                        RestraintDefinitions.DUCK_TAPE_LEGS, 1.0F, true)),
                PhysicalRestraintView.NO_HOLDER, false);
        Pose tapedPose = RestraintAnimations.poseFor(tapedView);
        assertTrue(tapedPose.legsTied());
        assertTrue(tapedPose.legsLocked(), "taped legs block voluntary walking and freeze stride");
    }
}
