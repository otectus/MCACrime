package dev.otectus.mcacrime.client.render.restraint;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.RandomSource;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which parts of a humanoid model follow its arms and legs, resolved once per model class (0.8.0 review A1).
 *
 * <h2>Why this exists</h2>
 *
 * <p>A restraint pose is written after the owning model has finished animating, and every overlay that
 * the model's own {@code setupAnim} copied from a limb has, by then, already copied the <em>unrestrained</em>
 * limb. Vanilla's {@code PlayerModel} does that for its sleeves and trouser legs. MCA's villager model does
 * the same for its own {@code leftArmwear}/{@code rightArmwear}/{@code leftLegwear}/{@code rightLegwear},
 * which are separate fields on a class that is not a {@code PlayerModel} (verified with {@code javap} against
 * MCA 7.6.20, 7.7.0-beta.2, 7.7.1-alpha.2 and 7.7.1-beta.2, under both package roots). MCA's clothing, skin,
 * hair and face layers then copy those parts from the parent model with {@code copyPropertiesTo}, so an
 * overlay left behind on the parent is left behind on every clothing pass too.
 *
 * <h2>How a class is classified</h2>
 *
 * <ul>
 *   <li>Vanilla classes (anything under {@code net.minecraft.}) are supported. Only {@code PlayerModel} has
 *       limb overlays, and they are named fields of a type this mod links against.</li>
 *   <li>MCA's model classes are recognised by package shape ({@code ...mca.client.model.}) under any root,
 *       never by a hard-coded root, because MCA has moved it between releases. Their limb overlays are read
 *       by name, checked to be {@code ModelPart} fields, and cached as {@link Field}s.</li>
 *   <li>Any other subclass is supported only when it declares no extra {@code ModelPart} that reads like a
 *       limb overlay. One that does is <em>unsupported</em>: posing its arms would detach a part this mod
 *       cannot name, so it is drawn unposed with the worn-gear indicators, and a single line is logged.</li>
 * </ul>
 *
 * <p>Resolved through a {@link ClassValue}, so the reflection runs once per model class for the life of the
 * class, not once per frame; a resource reload rebuilds model <em>instances</em> of the same classes.
 */
public final class RigAdapter {

    /** How a model class is posed. */
    public enum Family {
        /** A vanilla humanoid model with no limb overlays. */
        VANILLA,
        /** A vanilla {@code PlayerModel} or a subclass of it: sleeves and trouser legs follow the limbs. */
        PLAYER,
        /** An MCA villager model with separately animated limb wear. */
        MCA_VILLAGER,
        /** Another MCA humanoid model with no limb overlays. */
        MCA_PLAIN,
        /** Another mod's subclass with no extra limb parts. */
        CUSTOM_PLAIN,
        /** A model with limb parts this mod cannot name: drawn unposed. */
        UNSUPPORTED
    }

    /**
     * The resolved layout of one model class.
     *
     * @param family    how it is posed
     * @param armwear   right then left arm overlay fields, for {@link Family#MCA_VILLAGER}; empty otherwise
     * @param legwear   right then left leg overlay fields, for {@link Family#MCA_VILLAGER}; empty otherwise
     * @param reason    why an unsupported class was refused; empty when supported
     */
    public record Layout(Family family, List<Field> armwear, List<Field> legwear, String reason) {

        public boolean supported() {
            return family != Family.UNSUPPORTED;
        }
    }

    /** MCA's own non-limb parts, which follow the body or head and are untouched by any pose here. */
    private static final Set<String> MCA_NON_LIMB = Set.of(
            "breasts", "breastsWear", "breastTransform", "bodyWear", "scythe");

    private static final String[] LIMB_WORDS = {"arm", "leg", "sleeve", "pant", "hand", "foot", "wrist", "ankle"};

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private static final Map<ModelPart, Boolean> SLIM_ARM_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ClassValue<Optional<HeadScaleReader>> HEAD_SCALE_READERS = new ClassValue<>() {
        @Override
        protected Optional<HeadScaleReader> computeValue(Class<?> type) {
            return resolveHeadScaleReader(type);
        }
    };

    private record HeadScaleReader(MethodHandle getDimensions, MethodHandle getHead) {
    }

    private static final ClassValue<Layout> LAYOUTS = new ClassValue<>() {
        @Override
        protected Layout computeValue(Class<?> type) {
            return resolve(type);
        }
    };

    private RigAdapter() {
    }

    /** The layout for {@code model}'s class. */
    public static Layout layout(HumanoidModel<?> model) {
        Layout layout = LAYOUTS.get(model.getClass());
        if (!layout.supported() && REPORTED.add(model.getClass().getName())) {
            McaCrime.LOGGER.info("MCA: Crime - restraint poses are not drawn on {} ({}); its gear is still shown "
                    + "as a worn indicator.", model.getClass().getName(), layout.reason());
        }
        return layout;
    }

    /** Whether {@code className} is one of MCA's model classes, under any package root. */
    public static boolean mcaModelClass(@Nullable String className) {
        return className != null && (className.contains(".mca.client.model.")
                || className.contains(".conczin.mca.client.model."));
    }

    /** Whether a field name reads like a part that follows a limb. */
    static boolean limbLike(String fieldName) {
        String lower = fieldName.toLowerCase(Locale.ROOT);
        for (String word : LIMB_WORDS) {
            if (lower.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** Classifies one class. Package-private for the tests. */
    static Layout resolve(Class<?> type) {
        if (!HumanoidModel.class.isAssignableFrom(type)) {
            return new Layout(Family.UNSUPPORTED, List.of(), List.of(), "not a humanoid model");
        }
        boolean player = PlayerModel.class.isAssignableFrom(type);
        List<Field> armwear = new ArrayList<>(2);
        List<Field> legwear = new ArrayList<>(2);
        boolean mca = false;
        for (Class<?> c = type; c != null && c != HumanoidModel.class && c != PlayerModel.class; c = c.getSuperclass()) {
            boolean vanilla = c.getName().startsWith("net.minecraft.");
            boolean mcaClass = mcaModelClass(c.getName());
            mca |= mcaClass;
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != ModelPart.class) {
                    continue;
                }
                String name = field.getName();
                if (vanilla) {
                    continue; // vanilla subclasses other than PlayerModel carry no limb overlays
                }
                if (mcaClass) {
                    if (MCA_NON_LIMB.contains(name)) {
                        continue;
                    }
                    Field accessible = accessible(field);
                    if (accessible == null) {
                        return new Layout(Family.UNSUPPORTED, List.of(), List.of(),
                                "MCA part " + name + " is not readable");
                    }
                    switch (name) {
                        case "rightArmwear", "leftArmwear" -> armwear.add(accessible);
                        case "rightLegwear", "leftLegwear" -> legwear.add(accessible);
                        default -> {
                            if (limbLike(name)) {
                                return new Layout(Family.UNSUPPORTED, List.of(), List.of(),
                                        "unknown MCA limb part " + name);
                            }
                        }
                    }
                    continue;
                }
                if (limbLike(name)) {
                    return new Layout(Family.UNSUPPORTED, List.of(), List.of(), "unknown limb part " + name);
                }
            }
        }
        armwear.sort(RigAdapter::rightFirst);
        legwear.sort(RigAdapter::rightFirst);
        if (!armwear.isEmpty() || !legwear.isEmpty()) {
            if (armwear.size() != 2 || legwear.size() != 2) {
                return new Layout(Family.UNSUPPORTED, List.of(), List.of(), "incomplete MCA limb wear");
            }
            return new Layout(Family.MCA_VILLAGER, List.copyOf(armwear), List.copyOf(legwear), "");
        }
        if (player) {
            return new Layout(Family.PLAYER, List.of(), List.of(), "");
        }
        if (mca) {
            return new Layout(Family.MCA_PLAIN, List.of(), List.of(), "");
        }
        return new Layout(type.getName().startsWith("net.minecraft.") ? Family.VANILLA : Family.CUSTOM_PLAIN,
                List.of(), List.of(), "");
    }

    private static int rightFirst(Field a, Field b) {
        return Boolean.compare(!a.getName().startsWith("right"), !b.getName().startsWith("right"));
    }

    @Nullable
    private static Field accessible(Field field) {
        try {
            field.setAccessible(true);
            return field;
        } catch (RuntimeException denied) {
            return null;
        }
    }

    /** Reads one cached overlay field from a model instance, or null. */
    @Nullable
    static ModelPart part(Field field, Object model) {
        try {
            return (ModelPart) field.get(model);
        } catch (ReflectiveOperationException | RuntimeException failed) {
            return null;
        }
    }

    /**
     * Whether {@code model}'s arms are slim (3px wide rather than 4px wide).
     * Inspects the baked {@code rightArm} cube once and caches the result per {@link ModelPart}.
     */
    public static boolean slimArms(@Nullable HumanoidModel<?> model) {
        if (model == null || model.rightArm == null) {
            return false;
        }
        Boolean cached = SLIM_ARM_CACHE.get(model.rightArm);
        if (cached != null) {
            return cached;
        }
        boolean slim = false;
        if (!model.rightArm.isEmpty()) {
            try {
                ModelPart.Cube cube = model.rightArm.getRandomCube(RandomSource.create(0L));
                if (cube != null) {
                    slim = (cube.maxX - cube.minX) <= 3.25F;
                }
            } catch (RuntimeException ignored) {
                slim = false;
            }
        }
        SLIM_ARM_CACHE.put(model.rightArm, slim);
        return slim;
    }

    /**
     * Additional head scale applied by MCA 7.7.x {@code CommonVillagerModel#renderCommon} on models that
     * scale the pose stack via {@code getDimensions().getHead()} rather than {@code model.head.xScale}.
     * MCA 7.8.1+/7.8.5 {@code VillagerPlayerModel} writes head scaling directly onto {@code model.head.xScale},
     * which the {@code Math.abs(model.head.xScale - 1.0F) > 0.01F} guard skips so head restraints are never
     * double-scaled. Returns {@code 1.0F} when none applies.
     */
    public static float headScale(@Nullable HumanoidModel<?> model) {
        if (model == null || model.head == null || Math.abs(model.head.xScale - 1.0F) > 0.01F) {
            return 1.0F;
        }
        Optional<HeadScaleReader> reader = HEAD_SCALE_READERS.get(model.getClass());
        if (reader.isEmpty()) {
            return 1.0F;
        }
        try {
            Object dims = reader.get().getDimensions().invoke(model);
            if (dims == null) {
                return 1.0F;
            }
            float scale = ((Number) reader.get().getHead().invoke(dims)).floatValue();
            return Float.isFinite(scale) && scale > 0.2F && scale < 3.0F ? scale : 1.0F;
        } catch (Throwable ignored) {
            return 1.0F;
        }
    }

    private static Optional<HeadScaleReader> resolveHeadScaleReader(Class<?> type) {
        if (!mcaModelClass(type.getName())) {
            return Optional.empty();
        }
        try {
            Method getDims = type.getMethod("getDimensions");
            Method getHead = getDims.getReturnType().getMethod("getHead");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            return Optional.of(new HeadScaleReader(lookup.unreflect(getDims), lookup.unreflect(getHead)));
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return Optional.empty();
        }
    }
}
