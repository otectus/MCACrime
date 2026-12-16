package dev.otectus.mcacrime.client.render.restraint;

import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.detention.DetentionKind;
import dev.otectus.mcacrime.restraint.PhysicalRestraintView;
import dev.otectus.mcacrime.restraint.RestraintDefinition;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * How a restrained or detained body is posed (0.7.5 M2.10; reworked in the 0.8.0 review, A1/A2).
 *
 * <p>Multi-slot, because the state is: a subject may be hooded and cuffed and shackled, and each of those
 * says something different about how the body stands. The pose is derived from the definitions' own render
 * profiles rather than from a flag, so a definition added later poses correctly without a second table.
 *
 * <h2>Precedence</h2>
 * A valid device pose first (the pillory and guillotine hold the hands at the boards; the gallows binds them
 * behind), then the arm and leg restrictions of the worn gear, then ordinary movement, which stays on every
 * limb nothing restrains: an unbound subject's legs still walk. Bound hands never swing, because the arm
 * rotations are replaced, not added to. The hood is independent of all of it.
 *
 * <h2>What is touched, and how it is put back</h2>
 * Rotations of bound limbs are absolute, because a bound limb's pose is the binding's, not the animation's.
 * Pivots are never forced to a vanilla constant: an arm pushed behind the back moves by an offset from the
 * frame's own animated baseline, so a model with its own arm origin keeps it. Every part written here,
 * including the overlays that follow a limb ({@link RigAdapter}), is snapshotted before the first write and
 * restored by {@link Snapshot#restore()} after the entity's last render layer, so nothing posed for one
 * subject is left on a model instance shared with the next. Nothing else is reset: a blanket
 * {@code resetPose} would erase legitimate animation.
 */
public final class RestraintAnimations {

    /** Arms bound in front: forward, wrists brought cleanly together in front of torso. */
    private static final float FRONT_X_ROT = -0.78F;
    private static final float FRONT_Y_ROT = 0.44F;
    private static final float FRONT_Z_ROT = 0.26F;

    /** Arms bound behind: angled back and inward behind the lower torso, shoulders attached. */
    private static final float BEHIND_X_ROT = 0.44F;
    private static final float BEHIND_Y_ROT = 0.34F;
    private static final float BEHIND_Z_ROT = 0.36F;
    /** Subtle setback from this frame's animated pivot so shoulders stay flush with the torso. */
    private static final float BEHIND_Z_OFFSET = 0.5F;

    /** Legs bound: ankles drawn slightly inward. Radians, model space. */
    private static final float LEGS_Z_ROT = 0.04F;
    /** Maximum stride angle when walking in leg shackles. */
    private static final float SHACKLED_MAX_STRIDE = 0.22F;

    /** Hands held at a device's boards: forward at shoulder height, a little inward. */
    private static final float BOARD_X_ROT = -1.45F;
    private static final float BOARD_Y_ROT = 0.12F;
    /** Head through a pillory's board: bowed a little. */
    private static final float PILLORY_HEAD_X_ROT = 0.25F;
    /** Neck in a guillotine's lunette: bowed further. */
    private static final float GUILLOTINE_HEAD_X_ROT = 0.55F;
    /** Head under a gallows' beam: bowed slightly. */
    private static final float GALLOWS_HEAD_X_ROT = 0.2F;

    private RestraintAnimations() {
    }

    /** The arm poses a restraint can impose. */
    public enum ArmPose {
        FREE,
        /** Weak or loose gear: hands still in front and still usable. */
        ARMS_TIED_FRONT,
        /** Strong gear: hands behind the back, nothing usable. */
        ARMS_TIED_BEHIND
    }

    /** The device poses a detention can impose. */
    public enum DevicePose {
        NONE,
        /** Hands held at the boards, head through them. */
        PILLORY,
        /** The pillory's hands, with the neck bowed into the lunette. */
        GUILLOTINE,
        /** Hands bound behind, legs together, head bowed. */
        GALLOWS
    }

    /**
     * What to draw for one subject.
     *
     * @param arms       which arm pose, if any
     * @param legsTied   whether the legs are drawn bound together
     * @param hooded     whether the head carries a hood, for the first-person overlay
     * @param device     which device pose, if any; it outranks {@code arms}
     * @param legsLocked whether walking stride is completely frozen (e.g. leg cuffs/tape or gallows)
     */
    public record Pose(ArmPose arms, boolean legsTied, boolean hooded, DevicePose device,
                       boolean legsLocked) {

        public static final Pose FREE = new Pose(ArmPose.FREE, false, false, DevicePose.NONE, false);

        public Pose(ArmPose arms, boolean legsTied, boolean hooded) {
            this(arms, legsTied, hooded, DevicePose.NONE, false);
        }

        public Pose(ArmPose arms, boolean legsTied, boolean hooded, DevicePose device) {
            this(arms, legsTied, hooded, device, false);
        }

        public Pose {
            arms = arms == null ? ArmPose.FREE : arms;
            device = device == null ? DevicePose.NONE : device;
        }

        public boolean any() {
            return arms != ArmPose.FREE || legsTied || hooded || device != DevicePose.NONE;
        }

        /** Whether anything about this pose moves a body part (a hood alone does not). */
        public boolean posesBody() {
            return arms != ArmPose.FREE || legsTied || device != DevicePose.NONE;
        }
    }

    /**
     * The pose for whatever the client has been told is on {@code subject}.
     *
     * <p>Derived from the definitions' {@code RenderProfile}, which is the same table the server uses to
     * decide restrictions, and from the device descriptor the server reads off the detention record. A
     * device-only prisoner, with nothing worn, is posed by the device.
     */
    public static Pose poseFor(UUID subject) {
        PhysicalRestraintView view = ClientPhysicalRestraintData.get(subject).orElse(null);
        return view == null ? Pose.FREE : poseFor(view);
    }

    /** The pose for one view. Pure apart from the definition table. */
    public static Pose poseFor(PhysicalRestraintView view) {
        if (view == null) {
            return Pose.FREE;
        }
        ArmPose arms = ArmPose.FREE;
        boolean legs = false;
        boolean legsLocked = false;
        boolean hooded = false;
        for (RestraintSlot slot : RestraintSlot.values()) {
            RestraintDefinition definition = view.slot(slot)
                    .flatMap(slotView -> RestraintDefinitions.get(slotView.definitionId()))
                    .orElse(null);
            if (definition == null) {
                continue;
            }
            switch (definition.render().pose()) {
                case ARMS_BOUND -> arms = ArmPose.ARMS_TIED_BEHIND;
                // Loose gear only upgrades the pose from free: "behind the back" is the stricter
                // answer and a second, weaker restraint must not relax it.
                case ARMS_LOOSE -> arms = arms == ArmPose.FREE ? ArmPose.ARMS_TIED_FRONT : arms;
                case LEGS_BOUND -> {
                    legs = true;
                    if (!definition.restrictions().voluntaryMovement()) {
                        legsLocked = true;
                    }
                }
                case HOODED -> hooded = true;
                case DETAINED, NONE -> {
                }
            }
            if (definition.render().firstPersonOverlay()) {
                hooded = true;
            }
        }
        return new Pose(arms, legs, hooded, devicePose(view.device()), legsLocked);
    }

    /** Which pose a device descriptor imposes. A bunk occupies without posing. */
    public static DevicePose devicePose(@Nullable PhysicalRestraintView.DeviceView device) {
        if (device == null || !device.poses()) {
            return DevicePose.NONE;
        }
        DetentionKind kind = device.kind();
        return switch (kind) {
            case PILLORY -> DevicePose.PILLORY;
            case GUILLOTINE -> DevicePose.GUILLOTINE;
            case GALLOWS -> DevicePose.GALLOWS;
            case BUNK -> DevicePose.NONE;
        };
    }

    /**
     * The parts written for one subject, with their poses before the first write.
     *
     * <p>Restored after the entity's last render layer, so a part posed for one subject is never left on a
     * model instance the next subject of the same type is drawn with.
     */
    public static final class Snapshot {
        private final List<ModelPart> parts = new ArrayList<>(12);
        private final List<PartPose> poses = new ArrayList<>(12);

        void keep(@Nullable ModelPart part) {
            if (part == null || parts.contains(part)) {
                return;
            }
            parts.add(part);
            poses.add(part.storePose());
        }

        /** Puts every recorded part back as it was. Safe to call more than once. */
        public void restore() {
            for (int i = 0; i < parts.size(); i++) {
                parts.get(i).loadPose(poses.get(i));
            }
            parts.clear();
            poses.clear();
        }

        public int size() {
            return parts.size();
        }
    }

    /**
     * Applies {@code pose} to a humanoid model that has already finished animating, returning what to
     * restore once the entity has been drawn. Returns null when nothing was written.
     *
     * @param riding   whether the subject is seated: bound legs are then drawn knees-together rather than
     *                 ankles-together, which a seated body cannot do
     * @param sleeping whether the subject is lying in a bed: no device pose applies to a sleeper
     */
    @Nullable
    public static Snapshot apply(HumanoidModel<?> model, Pose pose, RigAdapter.Layout layout, boolean riding,
                                 boolean sleeping) {
        if (model == null || pose == null || !pose.posesBody() || layout == null || !layout.supported()) {
            return null;
        }
        Snapshot snapshot = new Snapshot();
        DevicePose device = sleeping ? DevicePose.NONE : pose.device();
        ArmPose arms = device == DevicePose.GALLOWS ? ArmPose.ARMS_TIED_BEHIND : pose.arms();
        boolean legs = pose.legsTied() || device == DevicePose.GALLOWS;
        boolean armsTouched = device == DevicePose.PILLORY || device == DevicePose.GUILLOTINE
                || arms != ArmPose.FREE;
        boolean headTouched = device != DevicePose.NONE;
        if (armsTouched) {
            snapshot.keep(model.rightArm);
            snapshot.keep(model.leftArm);
        }
        if (legs) {
            snapshot.keep(model.rightLeg);
            snapshot.keep(model.leftLeg);
        }
        if (headTouched) {
            snapshot.keep(model.head);
            snapshot.keep(model.hat);
        }
        List<ModelPart> armOverlays = armsTouched ? overlays(model, layout, true) : List.of();
        List<ModelPart> legOverlays = legs ? overlays(model, layout, false) : List.of();
        armOverlays.forEach(snapshot::keep);
        legOverlays.forEach(snapshot::keep);

        switch (device) {
            case PILLORY -> {
                atBoards(model);
                model.head.xRot = PILLORY_HEAD_X_ROT;
            }
            case GUILLOTINE -> {
                atBoards(model);
                model.head.xRot = GUILLOTINE_HEAD_X_ROT;
            }
            case GALLOWS -> {
                armsBehind(model);
                model.head.xRot = GALLOWS_HEAD_X_ROT;
            }
            case NONE -> {
                switch (arms) {
                    case ARMS_TIED_BEHIND -> armsBehind(model);
                    case ARMS_TIED_FRONT -> armsFront(model);
                    case FREE -> {
                    }
                }
            }
        }
        if (headTouched) {
            model.hat.copyFrom(model.head);
        }
        if (legs) {
            if (riding) {
                // Seated legs are already forward; keep knees aligned straight ahead.
                model.rightLeg.yRot = 0.0F;
                model.leftLeg.yRot = 0.0F;
                model.rightLeg.zRot = 0.0F;
                model.leftLeg.zRot = 0.0F;
            } else {
                model.rightLeg.zRot = -LEGS_Z_ROT;
                model.leftLeg.zRot = LEGS_Z_ROT;
                if (pose.legsLocked() || device == DevicePose.GALLOWS) {
                    model.rightLeg.xRot = 0.0F;
                    model.leftLeg.xRot = 0.0F;
                } else {
                    model.rightLeg.xRot = net.minecraft.util.Mth.clamp(
                            model.rightLeg.xRot, -SHACKLED_MAX_STRIDE, SHACKLED_MAX_STRIDE);
                    model.leftLeg.xRot = net.minecraft.util.Mth.clamp(
                            model.leftLeg.xRot, -SHACKLED_MAX_STRIDE, SHACKLED_MAX_STRIDE);
                }
            }
        }
        copyOverlays(model, armOverlays, legOverlays);
        return snapshot;
    }

    /** The pre-review entry point: poses with the model's resolved layout, standing and awake. */
    @Nullable
    public static Snapshot apply(HumanoidModel<?> model, Pose pose) {
        return model == null ? null : apply(model, pose, RigAdapter.layout(model), model.riding, false);
    }

    /** Convenience for the render path: pose {@code entity}'s model from the client's own cache. */
    @Nullable
    public static Snapshot apply(HumanoidModel<?> model, LivingEntity entity) {
        return model == null || entity == null ? null : apply(model, poseFor(entity.getUUID()),
                RigAdapter.layout(model), entity.isPassenger(), entity.isSleeping());
    }

    private static void atBoards(HumanoidModel<?> model) {
        model.rightArm.xRot = BOARD_X_ROT;
        model.rightArm.yRot = -BOARD_Y_ROT;
        model.rightArm.zRot = 0.0F;
        model.leftArm.xRot = BOARD_X_ROT;
        model.leftArm.yRot = BOARD_Y_ROT;
        model.leftArm.zRot = 0.0F;
    }

    private static void armsBehind(HumanoidModel<?> model) {
        // Follow the torso's lean (crouching tilts it), so the hands stay angled behind the lower back.
        float lean = model.body.xRot;
        model.rightArm.xRot = BEHIND_X_ROT + lean;
        model.rightArm.yRot = BEHIND_Y_ROT;
        model.rightArm.zRot = -BEHIND_Z_ROT;
        model.leftArm.xRot = BEHIND_X_ROT + lean;
        model.leftArm.yRot = -BEHIND_Y_ROT;
        model.leftArm.zRot = BEHIND_Z_ROT;
        model.rightArm.z += BEHIND_Z_OFFSET;
        model.leftArm.z += BEHIND_Z_OFFSET;
    }

    private static void armsFront(HumanoidModel<?> model) {
        float lean = model.body.xRot;
        model.rightArm.xRot = FRONT_X_ROT + lean;
        model.rightArm.yRot = -FRONT_Y_ROT;
        model.rightArm.zRot = -FRONT_Z_ROT;
        model.leftArm.xRot = FRONT_X_ROT + lean;
        model.leftArm.yRot = FRONT_Y_ROT;
        model.leftArm.zRot = FRONT_Z_ROT;
    }

    /** The overlay parts that follow the arms (or the legs) on this model, right then left. */
    static List<ModelPart> overlays(HumanoidModel<?> model, RigAdapter.Layout layout, boolean arms) {
        List<ModelPart> out = new ArrayList<>(2);
        if (model instanceof PlayerModel<?> player) {
            out.add(arms ? player.rightSleeve : player.rightPants);
            out.add(arms ? player.leftSleeve : player.leftPants);
        }
        if (layout.family() == RigAdapter.Family.MCA_VILLAGER) {
            for (Field field : arms ? layout.armwear() : layout.legwear()) {
                ModelPart part = RigAdapter.part(field, model);
                if (part != null) {
                    out.add(part);
                }
            }
        }
        return out;
    }

    /**
     * Re-copies each posed limb into the overlays that follow it.
     *
     * <p>Both vanilla's {@code PlayerModel.setupAnim} and MCA's villager model end by doing exactly this, and
     * this runs after them. Without repeating it, the outer layer keeps the pose the model left and floats
     * detached from the limb it belongs to; on MCA villagers every clothing layer copies that detached wear.
     */
    private static void copyOverlays(HumanoidModel<?> model, List<ModelPart> armOverlays, List<ModelPart> legOverlays) {
        if (armOverlays.size() >= 2) {
            for (int i = 0; i < armOverlays.size(); i++) {
                armOverlays.get(i).copyFrom(i % 2 == 0 ? model.rightArm : model.leftArm);
            }
        }
        if (legOverlays.size() >= 2) {
            for (int i = 0; i < legOverlays.size(); i++) {
                legOverlays.get(i).copyFrom(i % 2 == 0 ? model.rightLeg : model.leftLeg);
            }
        }
    }
}
