package dev.otectus.mcacrime.enforcement;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.ledger.CaseMetadata;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.memory.CrimeReport;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostSceneNpcGuardArrestTest {

    private static final ResourceLocation OVERWORLD = new ResourceLocation("minecraft", "overworld");
    private static final ResourceLocation THEFT = new ResourceLocation("mcacrime", "theft");

    @Test
    void selectsOnlyActionablePubliclyIdentifiedReportedNpcCaseInJurisdictionWhenEnabled() {
        UUID caseId = UUID.randomUUID();
        UUID npcSuspect = UUID.randomUUID();
        UUID reporter = UUID.randomUUID();
        CrimeCommunityKey homeVillage = new CrimeCommunityKey(OVERWORLD, 1);
        CrimeCommunityKey otherVillage = new CrimeCommunityKey(OVERWORLD, 2);
        long now = 5000L;
        long retention = 30L * 24_000L;

        CrimeRecord openCase = new CrimeRecord(caseId, npcSuspect, null, THEFT, OptionalInt.of(1), homeVillage,
                false, Set.of(), 1000L, 20L, -10L, 20L, 600L, Resolution.UNRESOLVED, 0L, List.of(),
                null, null, Map.of(), false);
        CrimeReport validReport = new CrimeReport(UUID.randomUUID(), caseId, UUID.randomUUID(), reporter,
                npcSuspect, THEFT, homeVillage, 1200L, 25200L, 0.9F, false);

        CaseMetadata pubMeta = new CaseMetadata(caseId, 1, homeVillage.asString(),
                CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 1200L, "Garrick", "", "",
                false, false, 0L, 0L, 0L, false, 0);
        CaseMetadata hiddenMeta = new CaseMetadata(caseId, 1, homeVillage.asString(),
                CaseMetadata.Attribution.UNIDENTIFIED, 0L, "", "", "",
                false, false, 0L, 0L, 0L, false, 0);
        CaseMetadata internalMeta = new CaseMetadata(caseId, 1, homeVillage.asString(),
                CaseMetadata.Attribution.IDENTIFIED_INTERNAL, 1200L, "Garrick", "", "",
                false, false, 0L, 0L, 0L, false, 1);

        assertTrue(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, pubMeta, List.of(validReport), homeVillage, now, true, false, retention));

        // Feature toggle disabled
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, pubMeta, List.of(validReport), homeVillage, now, false, false, retention));

        // Hidden / internal-only attribution must NOT trigger public guard arrest
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, hiddenMeta, List.of(validReport), homeVillage, now, true, false, retention));
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, internalMeta, List.of(validReport), homeVillage, now, true, false, retention));

        // Unreported case ignored
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, pubMeta, List.of(), homeVillage, now, true, false, retention));

        // Wrong jurisdiction rejected unless globalPropagation=true
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, pubMeta, List.of(validReport), otherVillage, now, true, false, retention));
        assertTrue(GuardEnforcement.isEligiblePostSceneNpcCharge(
                openCase, pubMeta, List.of(validReport), otherVillage, now, true, true, retention));

        // Terminal case (DISMISSED / SERVED / PARDONED) rejected; ESCAPED remains actionable
        CrimeRecord dismissed = new CrimeRecord(caseId, npcSuspect, null, THEFT, OptionalInt.of(1), homeVillage,
                false, Set.of(), 1000L, 20L, -10L, 20L, 600L, Resolution.DISMISSED, 1L, List.of(),
                null, null, Map.of(), false);
        assertFalse(GuardEnforcement.isEligiblePostSceneNpcCharge(
                dismissed, pubMeta, List.of(validReport), homeVillage, now, true, false, retention));
        CrimeRecord escaped = new CrimeRecord(caseId, npcSuspect, null, THEFT, OptionalInt.of(1), homeVillage,
                false, Set.of(), 1000L, 20L, -10L, 20L, 600L, Resolution.ESCAPED, 1L, List.of(),
                null, null, Map.of(), false);
        assertTrue(GuardEnforcement.isEligiblePostSceneNpcCharge(
                escaped, pubMeta, List.of(validReport), homeVillage, now, true, false, retention));
    }
}
