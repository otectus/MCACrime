package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.api.result.CrimeMutationStatus;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.jail.SentenceDisposition;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseLifecycleMultiVillageTest {

    private static final ResourceLocation OVERWORLD = new ResourceLocation("minecraft", "overworld");
    private static final ResourceLocation THEFT = new ResourceLocation("mcacrime", "theft");

    @Test
    void dismissingOneOfTwoSharedCasesRetainsOtherHoldAndSurvivesRestart() {
        CrimeWorldData data = new CrimeWorldData();
        UUID suspect = UUID.randomUUID();
        UUID sentenceId = UUID.randomUUID();
        UUID caseA = UUID.randomUUID();
        UUID caseB = UUID.randomUUID();
        CrimeCommunityKey v1 = new CrimeCommunityKey(OVERWORLD, 1);
        CrimeCommunityKey v2 = new CrimeCommunityKey(OVERWORLD, 2);

        CrimeRecord recA = new CrimeRecord(caseA, suspect, null, THEFT, OptionalInt.of(1), v1,
                true, Set.of(), 100L, 30L, -20L, 40L, 600L, Resolution.UNRESOLVED,
                0L, List.of(), null, sentenceId, Map.of(), false);
        CrimeRecord recB = new CrimeRecord(caseB, suspect, null, THEFT, OptionalInt.of(2), v2,
                true, Set.of(), 120L, 30L, -20L, 40L, 600L, Resolution.UNRESOLVED,
                0L, List.of(), null, sentenceId, Map.of(), false);
        data.addRecord(recA);
        data.addRecord(recB);

        CaseManagementStore cases = data.store(CaseManagementStore.class);
        cases.ensureMetadata(recA, "Rowan", "", "Mill", CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 100L);
        cases.ensureMetadata(recB, "Rowan", "", "Bakery", CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 120L);
        cases.putSentenceShare(new SentenceShare(sentenceId, Map.of(caseA, 600, caseB, 600), 120L));

        // Dismiss Case A (privileged administrative operation)
        CrimeCaseService.Result first = CrimeCaseService.resolve(data, 500L, caseA, Resolution.DISMISSED,
                new ResourceLocation("mcacrime", "case_dismiss"), "dismiss:" + caseA, UUID.randomUUID(),
                Map.of("reason", "mistaken charge"), true, CrimeCaseService.ResolutionGate.ALLOW_ALL);
        assertTrue(first.successful());
        CrimeRecord afterA = data.recordById(caseA).orElseThrow();
        data.replaceRecord(afterA.withSentence(null));

        // Repeated dismissal must be recognized as DUPLICATE (already_settled) and stay idempotent
        CrimeCaseService.Result repeat = CrimeCaseService.resolve(data, 501L, caseA, Resolution.DISMISSED,
                new ResourceLocation("mcacrime", "case_dismiss"), "dismiss:" + caseA + ":2", UUID.randomUUID(),
                Map.of(), true, CrimeCaseService.ResolutionGate.ALLOW_ALL);
        assertEquals(CrimeMutationStatus.DUPLICATE, repeat.status());

        // Case B remains bound and keeps custodial sentence enforceable
        List<Resolution> boundRes = List.of(
                data.recordById(caseA).orElseThrow().resolution(),
                data.recordById(caseB).orElseThrow().resolution());
        assertNull(SentenceDisposition.resolvedBy(boundRes),
                "dismissing Case A must not release shared sentence while Case B is still UNRESOLVED");
        assertEquals(List.of(recB), data.recordsForSentence(sentenceId));
        assertEquals(1, data.activeRecordsInScope(v2.asString()).size());
        assertTrue(data.activeRecordsInScope(v1.asString()).isEmpty());

        // Queue offline reconciliation for suspect and restart via NBT save/load
        cases.putPendingReconcile(new PendingEntityReconcile(
                suspect, true, 30L, 0L, true, null, 600, false, 500L, 0));
        CompoundTag saved = data.save(new CompoundTag());
        CrimeWorldData reloaded = CrimeWorldData.load(saved);
        CaseManagementStore reloadedCases = reloaded.store(CaseManagementStore.class);

        assertEquals(Resolution.DISMISSED, reloaded.recordById(caseA).orElseThrow().resolution());
        assertEquals(Resolution.UNRESOLVED, reloaded.recordById(caseB).orElseThrow().resolution());
        assertEquals(1, reloaded.recordsForSentence(sentenceId).size());
        assertNotNull(reloadedCases.pendingReconcile(suspect));
        assertEquals(600, reloadedCases.sentenceShare(sentenceId).shareFor(caseB));

        // Dismissing final Case B ends the remaining hold with ADMIN release
        CrimeCaseService.resolve(reloaded, 900L, caseB, Resolution.DISMISSED,
                new ResourceLocation("mcacrime", "case_dismiss"), "dismiss:" + caseB, UUID.randomUUID(),
                Map.of(), true, CrimeCaseService.ResolutionGate.ALLOW_ALL);
        assertEquals(ReleaseReason.ADMIN, SentenceDisposition.resolvedBy(List.of(
                reloaded.recordById(caseA).orElseThrow().resolution(),
                reloaded.recordById(caseB).orElseThrow().resolution())));
    }

    @Test
    void reopenCreditsAndPendingReconcileMergeSurviveRoundTrip() {
        UUID caseId = UUID.randomUUID();
        CaseMetadata base = new CaseMetadata(caseId, 3, "minecraft:overworld/5",
                CaseMetadata.Attribution.PUBLICLY_IDENTIFIED, 100L, "Rowan", "", "",
                false, false, 0L, 0L, 0L, false, 0);
        CaseMetadata credited = base.withAddedCredits(1200L, 45L);
        assertFalse(credited.archived());
        assertEquals(1200L, credited.priorServedTicksCredit());
        assertEquals(45L, credited.priorFinePaidCredit());
        assertEquals(credited, CaseMetadata.load(credited.save()));

        UUID player = UUID.randomUUID();
        PendingEntityReconcile a = new PendingEntityReconcile(player, true, 15L, 10L, false, null, 1200, false, 100L, 0);
        PendingEntityReconcile b = new PendingEntityReconcile(player, true, 25L, 0L, true, UUID.randomUUID(), 600, true, 200L, 0);
        PendingEntityReconcile merged = PendingEntityReconcile.merge(a, b);
        assertEquals(40L, merged.maxHeatDeduction());
        assertEquals(0L, merged.heatFloor());
        assertTrue(merged.clearWantedIfNoActiveCases());
        assertEquals(600, merged.maxRemainingSentenceTicks());
        assertTrue(merged.walkOutIfInJail());
        assertEquals(merged, PendingEntityReconcile.load(merged.save()));
    }
}
