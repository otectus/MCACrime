package dev.otectus.mcacrime.ledger;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CapitalPolicyTest {
    private static final String THEFT = "mcacrime:theft", MURDER = "mcacrime:kill_villager";
    private static final List<String> DEFAULTS = List.copyOf(CapitalPolicy.MURDERS);
    private static final String CUSTOM = "example:orchard_vandalism";

    private static CapitalPolicy.Policy law(List<String> allow, List<String> deny, String mode, String basis) {
        return CapitalPolicy.compile(new CapitalPolicy.Settings(true, true, allow, deny,
                !"OFF".equals(mode), 500, "OFF".equals(mode) ? "AND" : mode, basis, 1000, "test"),
                Map.of("example:property", Set.of(CUSTOM, THEFT)), id -> !id.startsWith("missing:"));
    }

    private static CapitalPolicy.Decision check(String mode, long heat, String... ids) {
        return law(DEFAULTS, List.of(), mode, "SENTENCING").evaluate(charges(ids), false, heat, 520L);
    }

    private static List<CapitalPolicy.Charge> charges(String... ids) {
        return Arrays.stream(ids).map(id -> new CapitalPolicy.Charge(UUID.randomUUID(), id)).toList();
    }

    @Test void boundaries() {
        for (String id : DEFAULTS) assertEquals("CRIME", check("OFF", 0, id).reason());
        assertFalse(check("OFF", 1000, THEFT, CUSTOM).capital());
        assertFalse(check("OR", 499, THEFT).capital());
        assertTrue(check("OR", 500, THEFT).capital());
        assertTrue(check("OR", 501, THEFT).capital());
        assertTrue(check("OR", 499, MURDER).capital());
        assertFalse(check("AND", 499, MURDER).capital());
        assertFalse(check("HEAT_ONLY", 499, MURDER).capital());
        assertFalse(check("AND", 501, THEFT).capital());
        assertEquals("BOTH", check("AND", 500, MURDER).reason());
        assertFalse(check("OR", 1000).capital());
    }

    @Test void exclusionIsPerCase() {
        var blocked = law(List.of("*"), List.of("#example:property"), "OR", "SENTENCING");
        assertFalse(blocked.evaluate(charges(THEFT, CUSTOM), false, 501L, null).capital());
        assertTrue(blocked.evaluate(charges(THEFT, MURDER), false, 0L, null).capital());
        var mixed = charges(MURDER, THEFT);
        var heat = law(DEFAULTS, List.of(MURDER), "OR", "SENTENCING").evaluate(mixed, false, 501L, null);
        assertEquals("HEAT", heat.reason());
        assertEquals(List.of(mixed.get(1).id()), heat.cases());
        assertFalse(law(DEFAULTS, List.of(MURDER), "OFF", "SENTENCING").evaluate(mixed, false, 501L, null).capital());
        assertTrue(law(List.of(CUSTOM), List.of(), "OFF", "SENTENCING").evaluate(charges(CUSTOM), false, 0L, null).capital());
        assertFalse(law(List.of(), List.of(), "OFF", "SENTENCING").evaluate(mixed, false, 500L, null).capital());
        assertTrue(law(List.of(), List.of(), "OR", "SENTENCING").evaluate(mixed, false, 500L, null).capital());
    }

    @Test void legacyAndMissingHeat() {
        var guard = law(List.of("mcacrime:kill_guard"), List.of(), "OFF", "SENTENCING");
        for (String id : DEFAULTS) assertEquals(id.endsWith(":kill_guard"),
                guard.evaluate(charges(id), false, 1000L, null).capital());
        for (String mode : List.of("OR", "AND", "HEAT_ONLY")) {
            var policy = law(DEFAULTS, List.of(), mode, "SENTENCING");
            assertEquals("OR".equals(mode), policy.evaluate(charges(MURDER), true, 1000L, 1000L).capital());
            assertEquals("OR".equals(mode), policy.evaluate(charges(MURDER), false, null, null).capital());
        }
        assertFalse(check("OR", 79L, THEFT).capital());
        assertTrue(law(DEFAULTS, List.of(), "OR", "PRE_SURRENDER")
                .evaluate(charges(THEFT), false, 79L, 520L).capital());
    }

    @Test void malformedLawCannotBroadenEligibility() {
        for (String bad : List.of("missing:theft", "#example:missing", "mcacrime:*", "theft")) {
            assertFalse(law(DEFAULTS, List.of(bad), "OR", "SENTENCING")
                    .evaluate(charges(MURDER), false, 501L, 501L).capital());
        }
        for (int threshold : List.of(-1, 0, 1001)) {
            var settings = new CapitalPolicy.Settings(true, false, DEFAULTS, List.of(), true, threshold,
                    "OR", "SENTENCING", 1000, "test");
            assertFalse(CapitalPolicy.compile(settings, Map.of(), id -> true).valid());
        }
    }
}
