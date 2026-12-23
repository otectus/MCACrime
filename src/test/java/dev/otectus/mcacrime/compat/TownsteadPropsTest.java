package dev.otectus.mcacrime.compat;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Townstead 0.8.0's display props on 1.21.1, recognised by their own custom-data mark with no Townstead
 * class present: a prop is never transferable, and two identical real tools stay two items.
 */
class TownsteadPropsTest {

    /** Exactly what Townstead's {@code HandProps.prop} writes on 1.21.1 (its MCA temporary mark aside). */
    private static ItemStack prop(ItemStack real) {
        ItemStack copy = real.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, copy, tag -> tag.putBoolean(TownsteadProps.MARKER, true));
        return copy;
    }

    @Test
    void aMarkedCopyIsADisplayPropAndTheRealToolIsNot() {
        ItemStack hoe = new ItemStack(Items.IRON_HOE);
        assertFalse(TownsteadProps.isDisplayProp(hoe));
        assertTrue(TownsteadProps.isDisplayProp(prop(hoe)), "recognised without Townstead installed");
    }

    @Test
    void twoIdenticalRealToolsAreBothReal() {
        ItemStack first = new ItemStack(Items.IRON_HOE);
        ItemStack second = new ItemStack(Items.IRON_HOE);
        assertTrue(ItemStack.matches(first, second));
        assertFalse(TownsteadProps.isDisplayProp(first));
        assertFalse(TownsteadProps.isDisplayProp(second), "equality is not ownership, and not a prop either");
    }

    @Test
    void otherCustomDataIsNotAMark() {
        ItemStack named = new ItemStack(Items.DIAMOND_SWORD);
        CustomData.update(DataComponents.CUSTOM_DATA, named, tag -> tag.putString("owner", "somebody"));
        assertFalse(TownsteadProps.carriesMarker(named));
        assertTrue(TownsteadProps.carriesMarker(prop(named)));
        assertFalse(TownsteadProps.carriesMarker(ItemStack.EMPTY));
        assertFalse(TownsteadEquipmentProvenance.Origin.TEMPORARY_DISPLAY.dropsAsEquipment());
    }

    @Test
    void sharedSuiteTemporaryPropMarkIsRecognizedInCustomData() {
        ItemStack suiteProp = new ItemStack(Items.WOODEN_SWORD);
        CustomData.update(DataComponents.CUSTOM_DATA, suiteProp,
                tag -> tag.putBoolean(TownsteadProps.SUITE_TEMPORARY_PROP, true));
        assertTrue(TownsteadProps.carriesMarker(suiteProp), "XM-003 mca_suite:temporary_prop mark");
        assertTrue(TownsteadProps.isDisplayProp(suiteProp));

        ItemStack falseProp = new ItemStack(Items.WOODEN_SWORD);
        CustomData.update(DataComponents.CUSTOM_DATA, falseProp,
                tag -> tag.putBoolean(TownsteadProps.SUITE_TEMPORARY_PROP, false));
        assertFalse(TownsteadProps.carriesMarker(falseProp), "explicit false must not match");
    }
}
