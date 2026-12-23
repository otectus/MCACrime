package dev.otectus.mcacrime.compat;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Townstead 0.8.0's display props, recognised by their own mark with no Townstead class present: a prop is
 * never transferable, and two identical real tools stay two items. Runs in the bootstrapped JVM.
 */
class TownsteadPropsTest {

    private static boolean gameAvailable;

    @BeforeAll
    static void bootstrapGame() {
        try {
            net.minecraft.SharedConstants.tryDetectVersion();
            try {
                net.minecraft.server.Bootstrap.bootStrap();
            } catch (Throwable forgeNetworking) {
                // Vanilla registries are in place even when Forge's network hooks fail off the launcher.
            }
            gameAvailable = !new ItemStack(Items.IRON_HOE).isEmpty();
        } catch (Throwable unavailable) {
            gameAvailable = false;
        }
    }

    private static ItemStack prop(ItemStack real) {
        ItemStack copy = real.copy();
        copy.getOrCreateTag().putBoolean(TownsteadProps.MARKER, true); // exactly what HandProps.prop writes on 1.20.1
        return copy;
    }

    @Test
    void aMarkedCopyIsADisplayPropAndTheRealToolIsNot() {
        assumeTrue(gameAvailable, "no bootstrapped Minecraft");
        ItemStack hoe = new ItemStack(Items.IRON_HOE);
        assertFalse(TownsteadProps.isDisplayProp(hoe));
        assertTrue(TownsteadProps.isDisplayProp(prop(hoe)), "recognised without Townstead installed");
    }

    @Test
    void twoIdenticalRealToolsAreBothReal() {
        assumeTrue(gameAvailable, "no bootstrapped Minecraft");
        ItemStack first = new ItemStack(Items.IRON_HOE);
        ItemStack second = new ItemStack(Items.IRON_HOE);
        assertTrue(ItemStack.matches(first, second));
        assertFalse(TownsteadProps.isDisplayProp(first));
        assertFalse(TownsteadProps.isDisplayProp(second), "equality is not ownership, and not a prop either");
    }

    @Test
    void aPropIsADisplayCopyForDeathLootWhateverTheSwitches() {
        assumeTrue(gameAvailable, "no bootstrapped Minecraft");
        // With no entity, classify answers UNKNOWN; the decision itself is pinned on the pure overload.
        assertFalse(TownsteadEquipmentProvenance.Origin.TEMPORARY_DISPLAY.dropsAsEquipment());
        assertTrue(TownsteadProps.carriesMarker(prop(new ItemStack(Items.DIAMOND_SWORD))));
        assertFalse(TownsteadProps.carriesMarker(ItemStack.EMPTY));
    }

    @Test
    void sharedSuiteAndMcaTemporaryMarksAreRecognizedAsProps() {
        assumeTrue(gameAvailable, "no bootstrapped Minecraft");
        ItemStack suiteProp = new ItemStack(Items.WOODEN_SWORD);
        suiteProp.getOrCreateTag().putBoolean(TownsteadProps.SUITE_TEMPORARY_PROP, true);
        assertTrue(TownsteadProps.carriesMarker(suiteProp), "XM-003 mca_suite:temporary_prop mark");
        assertTrue(TownsteadProps.isDisplayProp(suiteProp));

        ItemStack mcaTemp = new ItemStack(Items.POPPY);
        mcaTemp.getOrCreateTag().putBoolean(TownsteadProps.MCA_TEMPORARY, true);
        assertTrue(TownsteadProps.carriesMarker(mcaTemp), "mca:temporary mark");
    }
}
