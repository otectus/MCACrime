package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.compat.TownsteadCapability;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import org.jetbrains.annotations.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The few Townstead internals MCA: Crime reads because {@code api.v1} has no equivalent yet.
 *
 * <p>Public, vanilla-descriptor static methods in Townstead's implementation packages: useful, current,
 * and <b>not</b> a stable promise. Each one is bound by exact descriptor, belongs to one capability,
 * and is listed with the range it was tested against in the support matrix. A Townstead that moves one
 * disables exactly that capability; the request for a supported replacement is in
 * {@code docs/TOWNSTEAD_API_REQUESTS.md}.
 *
 * <ul>
 *   <li>{@link TownsteadCapability#PROP_DETECTION}: {@code villager.HandProps#isProp(ItemStack)}, the
 *       predicate Townstead itself uses to keep its display props out of death drops (0.8.0+). Before
 *       0.8.0 there are no props, and this class is not present.</li>
 *   <li>{@link TownsteadCapability#CONSUMABLE_SELECTION}: datapack consumables, consumer restrictions,
 *       diet foods and native-food refusal ({@code needs.Consumables}, {@code hunger.diet.Diets}), so a
 *       prisoner is offered what Townstead would let them eat or drink, not only vanilla food.</li>
 * </ul>
 */
public final class TownsteadInternals {

    private static final String PACKAGE = TownsteadV1Binding.PACKAGE;
    private static final String HAND_PROPS = PACKAGE + "villager.HandProps";
    private static final String CONSUMABLES = PACKAGE + "needs.Consumables";
    private static final String DIETS = PACKAGE + "hunger.diet.Diets";
    private static final String NOURISHMENT = PACKAGE + "hunger.diet.Diets$Nourishment";

    /** The outcome of binding against one class loader. Immutable; every handle is a working stub. */
    public static final class Resolution {

        private final Set<TownsteadCapability> capabilities;
        private final List<String> unresolved;
        final MethodHandle isProp;
        final MethodHandle hasEffects;
        final MethodHandle suppliesHydration;
        final MethodHandle permitsConsumer;
        final MethodHandle servings;
        final MethodHandle nourishment;
        final MethodHandle refusesNativeFood;

        private Resolution(Set<TownsteadCapability> capabilities, List<String> unresolved, MethodHandle isProp,
                           MethodHandle hasEffects, MethodHandle suppliesHydration,
                           MethodHandle permitsConsumer, MethodHandle servings, MethodHandle nourishment,
                           MethodHandle refusesNativeFood) {
            this.capabilities = capabilities;
            this.unresolved = List.copyOf(unresolved);
            this.isProp = isProp;
            this.hasEffects = hasEffects;
            this.suppliesHydration = suppliesHydration;
            this.permitsConsumer = permitsConsumer;
            this.servings = servings;
            this.nourishment = nourishment;
            this.refusesNativeFood = refusesNativeFood;
        }

        public Set<TownsteadCapability> capabilities() {
            return capabilities;
        }

        public boolean has(TownsteadCapability capability) {
            return capabilities.contains(capability);
        }

        /** Members expected for a capability whose owner class exists but did not bind. */
        public List<String> unresolved() {
            return unresolved;
        }
    }

    /** Binds every internal against {@code loader}. Never throws; never runs a Townstead initialiser. */
    public static Resolution resolveAgainst(ClassLoader loader) {
        List<String> unresolved = new ArrayList<>();
        EnumSet<TownsteadCapability> bound = EnumSet.noneOf(TownsteadCapability.class);
        MethodType predicate = MethodType.methodType(boolean.class, ItemStack.class);

        MethodHandle isProp = bindStatic(loader, HAND_PROPS, "isProp", boolean.class, unresolved, ItemStack.class);
        if (isProp != null) {
            bound.add(TownsteadCapability.PROP_DETECTION);
        }

        MethodHandle hasEffects = bindStatic(loader, CONSUMABLES, "hasEffects", boolean.class, unresolved,
                ItemStack.class);
        MethodHandle hydration = bindStatic(loader, CONSUMABLES, "suppliesHydration", boolean.class, unresolved,
                ItemStack.class);
        MethodHandle permits = bindStatic(loader, CONSUMABLES, "permitsConsumer", boolean.class, unresolved,
                LivingEntity.class, ItemStack.class);
        MethodHandle servings = bindStatic(loader, CONSUMABLES, "servings", int.class, unresolved, ItemStack.class);
        MethodHandle nourishment = bindStatic(loader, DIETS, "nourishment", NOURISHMENT, unresolved,
                LivingEntity.class, ItemStack.class);
        MethodHandle refuses = bindStatic(loader, DIETS, "refusesNativeFood", boolean.class, unresolved,
                LivingEntity.class, ItemStack.class);
        if (hasEffects != null && hydration != null && permits != null && servings != null
                && nourishment != null && refuses != null) {
            bound.add(TownsteadCapability.CONSUMABLE_SELECTION);
        }

        return new Resolution(Collections.unmodifiableSet(bound), unresolved,
                orStub(isProp, predicate),
                orStub(hasEffects, predicate),
                orStub(hydration, predicate),
                orStub(permits, MethodType.methodType(boolean.class, Object.class, Object.class)),
                orStub(servings, MethodType.methodType(int.class, Object.class)),
                orStub(nourishment, MethodType.methodType(Object.class, Object.class, Object.class)),
                orStub(refuses, MethodType.methodType(boolean.class, Object.class, Object.class)));
    }

    /** Nothing bound: no Townstead, or one older than every internal read here. */
    public static Resolution absent() {
        MethodType predicate = MethodType.methodType(boolean.class, ItemStack.class);
        return new Resolution(Set.of(), List.of(),
                MethodHandles.empty(predicate), MethodHandles.empty(predicate), MethodHandles.empty(predicate),
                MethodHandles.empty(MethodType.methodType(boolean.class, Object.class, Object.class)),
                MethodHandles.empty(MethodType.methodType(int.class, Object.class)),
                MethodHandles.empty(MethodType.methodType(Object.class, Object.class, Object.class)),
                MethodHandles.empty(MethodType.methodType(boolean.class, Object.class, Object.class)));
    }

    private static MethodHandle orStub(@Nullable MethodHandle handle, MethodType type) {
        return handle != null ? handle : MethodHandles.empty(type);
    }

    /**
     * One public static method by exact descriptor, adapted to an erased shape whose reference
     * parameters are Object, except an {@code ItemStack}-only predicate, which keeps its vanilla type.
     * A missing owner class is not news (an older Townstead); an owner that is there without the
     * method is, and is recorded.
     */
    @Nullable
    private static MethodHandle bindStatic(ClassLoader loader, String owner, String name, Object ret,
                                           List<String> unresolved, Class<?>... params) {
        Class<?> type = TownsteadV1Binding.loadOrNull(loader, owner);
        if (type == null) {
            return null;
        }
        String label = owner.substring(PACKAGE.length()) + "#" + name;
        try {
            Method method = type.getMethod(name, params);
            Class<?> expected = ret instanceof Class<?> c ? c : TownsteadV1Binding.loadOrNull(loader, (String) ret);
            if (expected == null || method.getReturnType() != expected || !Modifier.isStatic(method.getModifiers())) {
                unresolved.add(label);
                return null;
            }
            try {
                method.setAccessible(true);
            } catch (Throwable ignored) {
                // Public static members need no widening.
            }
            MethodHandle handle = MethodHandles.lookup().unreflect(method);
            boolean itemPredicate = params.length == 1 && params[0] == ItemStack.class
                    && method.getReturnType() == boolean.class;
            if (itemPredicate) {
                return handle;
            }
            List<Class<?>> erased = new ArrayList<>();
            for (int i = 0; i < params.length; i++) {
                erased.add(Object.class);
            }
            Class<?> erasedReturn = method.getReturnType().isPrimitive() ? method.getReturnType() : Object.class;
            return handle.asType(MethodType.methodType(erasedReturn, erased));
        } catch (Throwable t) {
            unresolved.add(label);
            return null;
        }
    }

    private TownsteadInternals() {
    }
}
