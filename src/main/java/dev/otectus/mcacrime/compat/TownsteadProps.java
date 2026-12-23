package dev.otectus.mcacrime.compat;

import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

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
 *   <li>Otherwise Townstead's documented mark, read as data: on 1.20.1 a root NBT boolean
 *       {@value #MARKER}. That needs no Townstead class at all.</li>
 * </ol>
 *
 * <p>A prop is never deleted here. It is only never transferred: whatever holds it keeps it.
 */
public final class TownsteadProps {

    /** The mark Townstead 0.8.0 writes on every prop it makes (root NBT boolean on 1.20.1). */
    public static final String MARKER = "townstead:prop";
    /** Shared temporary display-prop mark across the MCA add-on suite (XM-003). */
    public static final String SUITE_TEMPORARY_PROP = "mca_suite:temporary_prop";
    /** MCA's temporary equipment mark. */
    public static final String MCA_TEMPORARY = "mca:temporary";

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

    /** Townstead, MCA, and shared MCA-suite temporary prop marks, read as plain data (XM-003). */
    public static boolean carriesMarker(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasTag()) {
            return false;
        }
        var tag = stack.getTag();
        return tag != null && (tag.getBoolean(MARKER)
                || tag.getBoolean(SUITE_TEMPORARY_PROP)
                || tag.getBoolean(MCA_TEMPORARY));
    }
}
