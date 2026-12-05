package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.TestPaths;
import dev.otectus.mcacrime.lockpick.PickWear;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocksReforgedIntegrationParityTest {

    @Test
    void lockpickTagsSupportBidirectionalLocksReforgedInterop() throws Exception {
        String locksTag = Files.readString(
                TestPaths.resources("data", "locks", "tags", "item", "lock_picks.json"),
                StandardCharsets.UTF_8);
        assertTrue(locksTag.contains("\"mcacrime:lockpick\""));

        String crimeTag = Files.readString(
                TestPaths.resources("data", "mcacrime", "tags", "item", "lockpicks.json"),
                StandardCharsets.UTF_8);
        assertTrue(crimeTag.contains("\"#locks:lock_picks\""));
        assertTrue(crimeTag.contains("\"required\": false"));

        String enchantable = Files.readString(
                TestPaths.resources("data", "minecraft", "tags", "item", "enchantable", "durability.json"),
                StandardCharsets.UTF_8);
        assertTrue(enchantable.contains("\"mcacrime:lockpick\""));
    }

    @Test
    void nativePickWearAndEnchantabilityMatchRebalance() throws Exception {
        assertEquals(12, PickWear.NATIVE_PICK_WEAR);
        String items = Files.readString(
                TestPaths.sources("dev", "otectus", "mcacrime", "item", "CrimeItems.java"),
                StandardCharsets.UTF_8);
        assertTrue(items.contains(".durability(48)"));
        String lockpick = Files.readString(
                TestPaths.sources("dev", "otectus", "mcacrime", "item", "lock", "LockpickItem.java"),
                StandardCharsets.UTF_8);
        assertTrue(lockpick.contains("return 10;"));
    }

    @Test
    void locksCompatRegistersStatsReflectivelyWithoutStaticImport() throws Exception {
        String compat = Files.readString(
                TestPaths.sources("dev", "otectus", "mcacrime", "compat", "locksreforged", "LocksReforgedCompat.java"),
                StandardCharsets.UTF_8);
        assertFalse(compat.contains("import melonslise"));
        assertTrue(compat.contains("registerLockpickStats"));
    }
}
