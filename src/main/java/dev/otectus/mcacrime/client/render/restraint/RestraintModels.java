package dev.otectus.mcacrime.client.render.restraint;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The eight worn restraint models (with wide and slim arm variants) and their connector metadata.
 */
public final class RestraintModels {

    // --- the body parts a worn model may attach to ------------------------------------------------

    public static final String HEAD = "head";
    public static final String BODY = "body";
    public static final String RIGHT_ARM = "right_arm";
    public static final String LEFT_ARM = "left_arm";
    public static final String RIGHT_LEG = "right_leg";
    public static final String LEFT_LEG = "left_leg";

    /** Wide band: 5 x 2 x 5 at texOffs(0, 0). */
    private static final int WIDE_BAND_U = 0;
    private static final int WIDE_BAND_V = 0;

    /** Slim band: 4 x 2 x 5 at texOffs(0, 8). */
    private static final int SLIM_BAND_U = 0;
    private static final int SLIM_BAND_V = 8;

    /** A vanilla arm hangs 10 units below the shoulder pivot; the wrist band sits cleanly at y = 7..9. */
    private static final float WRIST_Y = 7.0F;

    /** A leg is 12 units from the hip pivot; the ankle band sits at y = 9..11. */
    private static final float ANKLE_Y = 9.0F;

    private static final CubeDeformation CUFF_FIT = new CubeDeformation(-0.15F);
    private static final CubeDeformation TAPE_LEG_FIT = new CubeDeformation(-0.15F, 0.0F, -0.5F);
    private static final CubeDeformation TAPE_HEAD_FIT = new CubeDeformation(-0.20F, -0.10F, -0.15F);

    private RestraintModels() {
    }

    /** Dynamic bridge drawn between paired limb bands so wrists/ankles connect cleanly in any pose. */
    public enum ConnectorKind {
        NONE,
        CHAIN_ARMS,
        CHAIN_LEGS,
        TAPE_ARMS,
        TAPE_LEGS
    }

    /**
     * One worn model: where its geometry lives, what texture it draws with, which parts it uses,
     * and an optional slim-arm variant layer.
     */
    public record Worn(ModelLayerLocation layer,
                       @Nullable ModelLayerLocation slimLayer,
                       ResourceLocation texture,
                       List<String> attachments,
                       ConnectorKind connector) {

        public Worn {
            attachments = List.copyOf(attachments);
            connector = connector == null ? ConnectorKind.NONE : connector;
        }
    }

    private static ModelLayerLocation layer(String path) {
        return new ModelLayerLocation(McaCrime.id("restraint/" + path), "main");
    }

    private static ResourceLocation texture(String path) {
        return McaCrime.id("textures/entity/restraint/" + path + ".png");
    }

    private static final Map<ResourceLocation, Worn> WORN = build();

    private static Map<ResourceLocation, Worn> build() {
        Map<ResourceLocation, Worn> map = new LinkedHashMap<>();
        map.put(RestraintDefinitions.HANDCUFFS_ARMS, new Worn(
                layer("handcuffs_arms"), layer("handcuffs_arms_slim"),
                texture("handcuffs"), List.of(RIGHT_ARM, LEFT_ARM), ConnectorKind.CHAIN_ARMS));
        map.put(RestraintDefinitions.HANDCUFFS_LEGS, new Worn(
                layer("handcuffs_legs"), null,
                texture("handcuffs"), List.of(RIGHT_LEG, LEFT_LEG), ConnectorKind.CHAIN_LEGS));
        map.put(RestraintDefinitions.SHACKLES_ARMS, new Worn(
                layer("shackles_arms"), layer("shackles_arms_slim"),
                texture("shackles"), List.of(RIGHT_ARM, LEFT_ARM), ConnectorKind.CHAIN_ARMS));
        map.put(RestraintDefinitions.SHACKLES_LEGS, new Worn(
                layer("shackles_legs"), null,
                texture("shackles"), List.of(RIGHT_LEG, LEFT_LEG), ConnectorKind.CHAIN_LEGS));
        map.put(RestraintDefinitions.DUCK_TAPE_ARMS, new Worn(
                layer("duck_tape_arms"), layer("duck_tape_arms_slim"),
                texture("duck_tape"), List.of(RIGHT_ARM, LEFT_ARM), ConnectorKind.TAPE_ARMS));
        map.put(RestraintDefinitions.DUCK_TAPE_LEGS, new Worn(
                layer("duck_tape_legs"), null,
                texture("duck_tape"), List.of(RIGHT_LEG, LEFT_LEG), ConnectorKind.TAPE_LEGS));
        map.put(RestraintDefinitions.DUCK_TAPE_HEAD, new Worn(
                layer("duck_tape_head"), null,
                texture("duck_tape"), List.of(HEAD), ConnectorKind.NONE));
        map.put(RestraintDefinitions.BUNDLE, new Worn(
                layer("bundle"), null,
                texture("bundle"), List.of(HEAD), ConnectorKind.NONE));
        return Map.copyOf(map);
    }

    /** Every worn model, for registration. */
    public static Map<ResourceLocation, Worn> all() {
        return WORN;
    }

    /** The worn model for one definition, empty for a definition nothing is drawn for. */
    public static Optional<Worn> forDefinition(@Nullable ResourceLocation definitionId) {
        return definitionId == null ? Optional.empty() : Optional.ofNullable(WORN.get(definitionId));
    }

    /** The standard (4px wide arm) layer definition for one definition id, or null. */
    @Nullable
    public static LayerDefinition create(ResourceLocation definitionId) {
        if (RestraintDefinitions.HANDCUFFS_ARMS.equals(definitionId)
                || RestraintDefinitions.SHACKLES_ARMS.equals(definitionId)) {
            return wristBands(false);
        }
        if (RestraintDefinitions.HANDCUFFS_LEGS.equals(definitionId)
                || RestraintDefinitions.SHACKLES_LEGS.equals(definitionId)) {
            return ankleBands();
        }
        if (RestraintDefinitions.DUCK_TAPE_ARMS.equals(definitionId)) {
            return tapeArms(false);
        }
        if (RestraintDefinitions.DUCK_TAPE_LEGS.equals(definitionId)) {
            return tapeLegs();
        }
        if (RestraintDefinitions.DUCK_TAPE_HEAD.equals(definitionId)) {
            return tapeHead();
        }
        if (RestraintDefinitions.BUNDLE.equals(definitionId)) {
            return hood();
        }
        return null;
    }

    /** The slim (3px wide arm) layer definition for arm restraints, or null. */
    @Nullable
    public static LayerDefinition createSlim(ResourceLocation definitionId) {
        if (RestraintDefinitions.HANDCUFFS_ARMS.equals(definitionId)
                || RestraintDefinitions.SHACKLES_ARMS.equals(definitionId)) {
            return wristBands(true);
        }
        if (RestraintDefinitions.DUCK_TAPE_ARMS.equals(definitionId)) {
            return tapeArms(true);
        }
        return null;
    }

    /**
     * Snug cuff bands centered directly over each arm box (wide: [-3,+1]/[-1,+3], slim: [-2,+1]/[-1,+2]).
     * The linking chain is drawn dynamically between inner cuff anchors by {@link RestraintSlotLayer}.
     */
    private static LayerDefinition wristBands(boolean slim) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        int u = slim ? SLIM_BAND_U : WIDE_BAND_U;
        int v = slim ? SLIM_BAND_V : WIDE_BAND_V;
        float w = slim ? 4.0F : 5.0F;
        float rightX = slim ? -2.5F : -3.5F;
        float leftX = -1.5F;

        root.addOrReplaceChild(RIGHT_ARM,
                CubeListBuilder.create().texOffs(u, v)
                        .addBox(rightX, WRIST_Y, -2.5F, w, 2.0F, 5.0F, CUFF_FIT),
                PartPose.ZERO);
        root.addOrReplaceChild(LEFT_ARM,
                CubeListBuilder.create().texOffs(u, v).mirror()
                        .addBox(leftX, WRIST_Y, -2.5F, w, 2.0F, 5.0F, CUFF_FIT).mirror(false),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 32);
    }

    /** Snug ankle bands centered directly over each leg box ([-2, +2]). */
    private static LayerDefinition ankleBands() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(RIGHT_LEG,
                CubeListBuilder.create().texOffs(WIDE_BAND_U, WIDE_BAND_V)
                        .addBox(-2.5F, ANKLE_Y, -2.5F, 5.0F, 2.0F, 5.0F, CUFF_FIT),
                PartPose.ZERO);
        root.addOrReplaceChild(LEFT_LEG,
                CubeListBuilder.create().texOffs(WIDE_BAND_U, WIDE_BAND_V).mirror()
                        .addBox(-2.5F, ANKLE_Y, -2.5F, 5.0F, 2.0F, 5.0F, CUFF_FIT).mirror(false),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 32);
    }

    /** Snug duct tape wraps directly around each wrist, matching {@code duck_tape.png} at (0, 9). */
    private static LayerDefinition tapeArms(boolean slim) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        float w = slim ? 4.0F : 5.0F;
        float rightX = slim ? -3.5F : -3.5F;
        if (slim) {
            rightX = -2.5F;
        }
        root.addOrReplaceChild(RIGHT_ARM,
                CubeListBuilder.create().texOffs(0, 9)
                        .addBox(rightX, 6.5F, -2.5F, w, 2.0F, 5.0F, CUFF_FIT),
                PartPose.ZERO);
        root.addOrReplaceChild(LEFT_ARM,
                CubeListBuilder.create().texOffs(0, 9).mirror()
                        .addBox(-1.5F, 6.5F, -2.5F, w, 2.0F, 5.0F, CUFF_FIT).mirror(false),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 32);
    }

    /** Snug ankle tape wraps matching {@code duck_tape.png} rows y=30..31 (d=6 -> texOffs(0, 24)). */
    private static LayerDefinition tapeLegs() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(RIGHT_LEG,
                CubeListBuilder.create().texOffs(0, 24)
                        .addBox(-2.5F, 8.5F, -3.0F, 5.0F, 2.0F, 6.0F, TAPE_LEG_FIT),
                PartPose.ZERO);
        root.addOrReplaceChild(LEFT_LEG,
                CubeListBuilder.create().texOffs(0, 24).mirror()
                        .addBox(-2.5F, 8.5F, -3.0F, 5.0F, 2.0F, 6.0F, TAPE_LEG_FIT).mirror(false),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 32);
    }

    /** Flush mouth gag matching {@code duck_tape.png} rows y=6..7. */
    private static LayerDefinition tapeHead() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(HEAD,
                CubeListBuilder.create().texOffs(0, 1)
                        .addBox(-4.5F, -4.5F, -4.25F, 9.0F, 5.0F, 3.0F, TAPE_HEAD_FIT),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 32, 32);
    }

    /** A sack over the head on its own 64 x 64 sheet. */
    private static LayerDefinition hood() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(HEAD,
                CubeListBuilder.create().texOffs(0, 0).addBox(-4.5F, -8.5F, -4.5F, 9.0F, 9.0F, 9.0F),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64);
    }
}
