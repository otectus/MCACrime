package dev.otectus.mcacrime.compat;

import net.minecraft.world.item.ItemStack;

import org.jetbrains.annotations.Nullable;

/**
 * Whether a stack is one of Townstead's display props: a copy put in a villager's hand only to be seen.
 *
 * <h2>Why this is not optional</h2>
 *
 * <p>Townstead 0.8.0 shows a work tool, a serving being eaten or a training weapon by putting a
 * <em>copy</em> in the hand; the real item stays in the inventory or in Townstead's own records, and
 * Townstead keeps props out of its own death drops. A prop that MCA: Crime turned into loot, a seized
 * item, payment, restitution or evidence would be an item minted out of nothing. So this check is a
 * conservation rule rather than a feature: it runs whether or not the Townstead integration is switched
 * on, and even with Townstead absent, because a prop can outlive the mod that made it in a save.
 *
 * <h2>How it is answered</h2>
 *
 * <ol>
 *   <li>Townstead's own predicate, {@code villager.HandProps#isProp}, when the internal adapter bound it.
 *       That is the authority: it is what Townstead uses for its own death-drop filter.</li>
 *   <li>Otherwise Townstead's documented mark, read as data: on 1.21.1 a {@value #MARKER} key in the
 *       stack's custom data, or MCA's {@code mca:temporary} component. That needs no Townstead class.</li>
 * </ol>
 *
 * <p>A prop is never deleted here. It is only never transferred: whatever holds it keeps it.
 */
public final class TownsteadProps {

    /** The mark Townstead 0.8.0 writes on every prop it makes (a custom-data key on 1.21.1). */
    public static final String MARKER = "townstead:prop";
    /** Shared temporary display-prop mark across the MCA add-on suite (XM-003). */
    public static final String SUITE_TEMPORARY_PROP = "mca_suite:temporary_prop";

    private TownsteadProps() {
    }

    /** Whether {@code stack} is a Townstead display prop. Never throws. */
    public static boolean isDisplayProp(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            TownsteadQueryResult<Boolean> adapter = TownsteadBridge.isDisplayProp(stack);
            if (adapter.isAvailable()) {
                return Boolean.TRUE.equals(adapter.orThrow()) || carriesMarker(stack);
            }
        } catch (Throwable ignored) {
            // Fall through to the mark, which needs nothing from Townstead.
        }
        return carriesMarker(stack);
    }

    /**
     * Townstead's mark, read as plain data: on 1.21.1 a {@code townstead:prop} key in the stack's
     * {@code CUSTOM_DATA} component. Townstead also stamps its props with MCA's {@code mca:temporary}
     * component where MCA registers it, which is the same mark MCA puts on equipment it generates for a
     * villager (a guard's uniform, a mourner's flower); no such stack is anybody's item either, so it is
     * recognised here too.
     */
    public static boolean carriesMarker(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.component.CustomData data =
                stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (data != null && (data.contains(MARKER)
                || (data.contains(SUITE_TEMPORARY_PROP) && data.copyTag().getBoolean(SUITE_TEMPORARY_PROP)))) {
            return true;
        }
        net.minecraft.core.component.DataComponentType<?> temporary = mcaTemporary();
        return temporary != null && Boolean.TRUE.equals(stack.get(temporary));
    }

    private static volatile boolean temporaryResolved;
    @Nullable
    private static volatile net.minecraft.core.component.DataComponentType<?> mcaTemporary;

    /** MCA's {@code mca:temporary} component, when this MCA registers it; resolved once. */
    @Nullable
    private static net.minecraft.core.component.DataComponentType<?> mcaTemporary() {
        if (!temporaryResolved) {
            try {
                mcaTemporary = net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mca", "temporary"));
            } catch (Throwable t) {
                mcaTemporary = null;
            }
            temporaryResolved = true;
        }
        return mcaTemporary;
    }
}
