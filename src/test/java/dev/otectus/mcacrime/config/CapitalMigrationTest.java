package dev.otectus.mcacrime.config;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CapitalMigrationTest {
    @Test void legacyPreservesMasterAndExplicitLists() {
        String base = "# keep\n[sentencing.capitalPunishment]\nenabled = false\nguardKillingIsCapital = ";
        for (boolean old : List.of(true, false)) {
            String input = base + old + "\n";
            String migrated = CapitalMigration.migrate(input);
            assertTrue(migrated.contains("enabled = false"));
            assertTrue(migrated.startsWith("# keep"));
            assertEquals(old, migrated.contains("mcacrime:kill_villager"));
            assertEquals(!old, migrated.contains("crimeWhitelist = []"));
            assertEquals(migrated, CapitalMigration.migrate(migrated));
            for (String list : List.of("crimeWhitelist", "crimeBlacklist")) {
                String explicit = input + list + " = []\n";
                assertEquals(explicit, CapitalMigration.migrate(explicit));
            }
        }
        assertEquals("", CapitalMigration.migrate(""));
    }

    @Test void overrideOrderAndValidation() {
        var index = LawOverrides.compile(List.of("#test:property fineMultiplier=2", "test:apple fineMultiplier=1.5",
                "test:apple enabled=maybe", "test:apple jailMultiplier=Infinity", "test:apple capital=true"),
                Map.of("test:property", Set.of("test:apple", "test:pear")));
        assertEquals("1.5", index.values().get("test:apple").get("fineMultiplier"));
        assertEquals("2", index.values().get("test:pear").get("fineMultiplier"));
        assertEquals(3, index.errors().size());
    }
}
