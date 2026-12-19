package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.crime.type.CrimeIds;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapitalSentenceEligibilityTest {

    private static final UUID OFFENDER = UUID.randomUUID();

    private static CrimeRecord caseOf(ResourceLocation type, Resolution resolution) {
        return new CrimeRecord(UUID.randomUUID(), OFFENDER, null, type, OptionalInt.empty(),
                true, 10L, 40L, -50L, 0L, 600L, resolution);
    }

    @Test
    void defaultsCoverAllShippedDefinitions() throws Exception {
        var path = java.nio.file.Path.of(System.getProperty("mcacrime.projectRoot", "."),
                "src/main/resources/data/mcacrime/mcacrime/crimes");
        int found = 0;
        try (var files = java.nio.file.Files.walk(path)) {
            for (var file : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String raw = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file))
                        .getAsJsonObject().get("id").getAsString();
                ResourceLocation id = ResourceLocation.tryParse(raw);
                boolean murder = java.util.Set.of(CrimeIds.KILL_GUARD, CrimeIds.KILL_VILLAGER,
                        CrimeIds.MURDER_PLAYER, CrimeIds.MUGGING_MURDER).contains(id);
                if (murder) found++;
                org.junit.jupiter.api.Assertions.assertEquals(murder, CapitalSentenceService.qualifies(
                        List.of(caseOf(id, Resolution.UNRESOLVED)), true, true, false, false), raw);
                org.junit.jupiter.api.Assertions.assertEquals(murder, CapitalPolicy.MURDERS.contains(raw));
            }
        }
        org.junit.jupiter.api.Assertions.assertEquals(4, found);
    }

    @Test
    void disabledConfigNeverEscalates() {
        List<CrimeRecord> guardKilling = List.of(caseOf(CrimeIds.KILL_GUARD, Resolution.UNRESOLVED));
        assertFalse(CapitalSentenceService.qualifies(guardKilling, false, true, false, false),
                "with the feature disabled a guard killing is an ordinary custodial sentence");
        assertFalse(CapitalSentenceService.qualifies(guardKilling, true, false, false, false),
                "with guardKillingIsCapital off nothing qualifies at all");
    }

    @Test
    void aSettledGuardKillingDoesNotQualify() {
        for (Resolution resolution : List.of(Resolution.SERVED, Resolution.FINED, Resolution.PARDONED,
                Resolution.EXPIRED)) {
            assertFalse(CapitalSentenceService.qualifies(
                            List.of(caseOf(CrimeIds.KILL_GUARD, resolution)), true, true, false, false),
                    "a " + resolution + " case has been answered for and cannot condemn anybody again");
        }
    }

    /** Escaping is not forgiveness, here as everywhere else in the ledger. */
    @Test
    void anEscapedGuardKillingStillQualifies() {
        assertTrue(CapitalSentenceService.qualifies(
                List.of(caseOf(CrimeIds.KILL_GUARD, Resolution.ESCAPED)), true, true, false, false));
    }

    @Test
    void anEmptyOrNullAssessmentQualifiesNobody() {
        assertFalse(CapitalSentenceService.qualifies(List.of(), true, true, false, false));
        assertFalse(CapitalSentenceService.qualifies(null, true, true, false, false));
    }

    @Test
    void npcOffendersAreOnlyEligibleWhenTheOperatorSaysSo() {
        List<CrimeRecord> guardKilling = List.of(caseOf(CrimeIds.KILL_GUARD, Resolution.UNRESOLVED));
        assertFalse(CapitalSentenceService.qualifies(guardKilling, true, true, true, false),
                "a villager offender is not eligible by default");
        assertTrue(CapitalSentenceService.qualifies(guardKilling, true, true, true, true));
        assertTrue(CapitalSentenceService.qualifies(guardKilling, true, true, false, false),
                "the opt-in is about NPC offenders and must not affect players");
    }
}
