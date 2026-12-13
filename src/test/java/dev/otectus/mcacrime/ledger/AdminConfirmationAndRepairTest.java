package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.command.AdminConfirmationService;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminConfirmationAndRepairTest {

    private static final ResourceLocation OVERWORLD = new ResourceLocation("minecraft", "overworld");
    private static final ResourceLocation THEFT = new ResourceLocation("mcacrime", "theft");

    @AfterEach
    void cleanupTokens() {
        AdminConfirmationService.clearAll();
    }

    @Test
    void confirmationTokenIsSingleUseAndBoundToActorOperationScopeAndSelection() {
        List<UUID> targets = List.of(UUID.randomUUID(), UUID.randomUUID());
        AdminConfirmationService.PendingToken token = AdminConfirmationService.issue(
                "admin:alice", "clear_village", "minecraft:overworld/1", targets, 60);

        assertEquals(AdminConfirmationService.Status.MISSING_TOKEN,
                AdminConfirmationService.consume("admin:bob", token.token(), "clear_village", "minecraft:overworld/1", targets).status());
        assertEquals(AdminConfirmationService.Status.WRONG_TOKEN,
                AdminConfirmationService.consume("admin:alice", "deadbeef", "clear_village", "minecraft:overworld/1", targets).status());
        assertEquals(AdminConfirmationService.Status.MISMATCH_OPERATION,
                AdminConfirmationService.consume("admin:alice", token.token(), "clear_all", "minecraft:overworld/1", targets).status());
        assertEquals(AdminConfirmationService.Status.MISMATCH_SCOPE,
                AdminConfirmationService.consume("admin:alice", token.token(), "clear_village", "minecraft:overworld/2", targets).status());

        // Valid consume succeeds once and prevents replay
        AdminConfirmationService.CheckResult valid = AdminConfirmationService.consume(
                "admin:alice", token.token(), "clear_village", "minecraft:overworld/1", targets);
        assertTrue(valid.ok());
        assertEquals(AdminConfirmationService.Status.MISSING_TOKEN,
                AdminConfirmationService.consume("admin:alice", token.token(), "clear_village", "minecraft:overworld/1", targets).status());

        // Selection drift invalidates a fresh token
        AdminConfirmationService.PendingToken drift = AdminConfirmationService.issue(
                "admin:alice", "clear_village", "minecraft:overworld/1", targets, 60);
        List<UUID> changed = List.of(targets.get(0), UUID.randomUUID());
        assertEquals(AdminConfirmationService.Status.SELECTION_CHANGED,
                AdminConfirmationService.consume("admin:alice", drift.token(), "clear_village", "minecraft:overworld/1", changed).status());
    }

    @Test
    void repairDiagnoseIsReadOnlyAndApplySafeRepairsOnlySelectedSafeCategories() {
        assertEquals(
                Set.of(CaseRepairService.Category.MISSING_METADATA,
                        CaseRepairService.Category.ORPHAN_REPORT,
                        CaseRepairService.Category.STALE_SENTENCE_LINK,
                        CaseRepairService.Category.STALE_WARRANT,
                        CaseRepairService.Category.DESTROYED_JAIL_HOLD),
                CaseRepairService.Category.allSafe());

        CrimeWorldData data = new CrimeWorldData();
        CrimeCommunityKey comm = new CrimeCommunityKey(OVERWORLD, 1);
        UUID missingMetaId = UUID.randomUUID();
        UUID staleSentCaseId = UUID.randomUUID();
        UUID offender = UUID.randomUUID();
        UUID staleSentence = UUID.randomUUID();

        // 1) MISSING_METADATA
        data.addRecord(new CrimeRecord(missingMetaId, offender, null, THEFT, OptionalInt.of(1), comm,
                true, Set.of(), 100L, 10L, -5L, 0L, 0L, Resolution.UNRESOLVED, 0L, List.of(), null, null, Map.of(), false));

        // 2) STALE_SENTENCE_LINK + AMBIGUOUS_MANUAL_REVIEW (postClosureEvidenceFlag = true)
        CrimeRecord closedWithStaleSentence = new CrimeRecord(staleSentCaseId, offender, null, THEFT,
                OptionalInt.of(1), comm, true, Set.of(), 200L, 10L, -5L, 0L, 0L,
                Resolution.SERVED, 0L, List.of(), null, staleSentence, Map.of(), false);
        data.addRecord(closedWithStaleSentence);
        CaseManagementStore cases = data.store(CaseManagementStore.class);
        cases.putMetadata(new CaseMetadata(staleSentCaseId, 1, comm.asString(),
                CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 200L, "Rowan", "", "",
                false, false, 0L, 0L, 0L, true, 0));

        // 3) ORPHAN_REPORT
        UUID missingCase = UUID.randomUUID();
        data.addReport(new CrimeReport(UUID.randomUUID(), missingCase, UUID.randomUUID(), UUID.randomUUID(),
                offender, THEFT, comm, 300L, 24300L, 0.9F, false));

        // 4) STALE_WARRANT
        UUID warrantOffender = UUID.randomUUID();
        data.putWarrant(Warrant.open(UUID.randomUUID(), warrantOffender, THEFT, UUID.randomUUID(), 150L));

        CaseRepairService.DiagnosticReport before = CaseRepairService.diagnoseData(data, null, 500L);
        assertEquals(5, before.totalCount());
        assertEquals(4, before.safeCount());
        assertFalse(data.allReports().isEmpty(), "diagnose must never mutate reports");
        assertTrue(data.warrant(warrantOffender).open(), "diagnose must never mutate warrants");

        // Repair ONLY MISSING_METADATA + ORPHAN_REPORT first
        CaseRepairService.ApplyOutcome partial = CaseRepairService.applySafeData(
                data,
                Set.of(CaseRepairService.Category.MISSING_METADATA, CaseRepairService.Category.ORPHAN_REPORT),
                null, "admin:test", "TestAdmin", 500L);
        assertTrue(partial.ok());
        assertEquals(2, partial.fixed());
        assertNotNull(cases.metadata(missingMetaId));
        assertTrue(data.allReports().isEmpty());
        // STALE_WARRANT & STALE_SENTENCE_LINK untouched because not selected; manual review never auto-repaired
        assertTrue(data.warrant(warrantOffender).open());
        assertNotNull(data.recordById(staleSentCaseId).orElseThrow().sentenceId());

        // Repair remaining safe categories
        CaseRepairService.ApplyOutcome rest = CaseRepairService.applySafeData(
                data, CaseRepairService.Category.allSafe(), null, "admin:test", "TestAdmin", 600L);
        assertEquals(2, rest.fixed());
        assertEquals(1, rest.skippedManual());
        assertFalse(data.warrant(warrantOffender).open());
        assertTrue(data.recordById(staleSentCaseId).orElseThrow().sentenceId() == null);
        assertTrue(cases.metadata(staleSentCaseId).postClosureEvidenceFlag(),
                "manual-review flag must stay intact after safe repairs");
    }
}
