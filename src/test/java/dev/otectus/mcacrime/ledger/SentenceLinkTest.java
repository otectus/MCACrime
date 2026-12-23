package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.ledger.CaseRepairService.Category;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a closed case keeps of the sentence that answered for it, and what repairing an old world does to the rest. */
class SentenceLinkTest {
    private static final ResourceLocation OVERWORLD = ResourceLocation.tryParse("minecraft:overworld");
    private static final ResourceLocation KIDNAP = ResourceLocation.tryParse("mcacrime:kidnap");
    private static final ResourceLocation SOURCE = ResourceLocation.tryParse("mcacrime:sentence");
    private static final Set<Category> LINKS = Set.of(Category.STALE_SENTENCE_LINK);

    private final CrimeWorldData data = new CrimeWorldData();
    private final UUID offender = UUID.randomUUID();
    private final UUID sentence = UUID.randomUUID();

    private CrimeRecord charge(UUID who, int village, UUID link) {
        return new CrimeRecord(UUID.randomUUID(), who, null, KIDNAP, OptionalInt.of(village),
                new CrimeCommunityKey(OVERWORLD, village), true, Set.of(), 10L, 35L, -40L, 50L, 2300L,
                Resolution.UNRESOLVED, 0L, List.of(), null, link, Map.of(), false);
    }

    /** As 1.0.3 left it. */
    private CrimeRecord oldServed(int village) {
        UUID term = UUID.randomUUID();
        return charge(UUID.randomUUID(), village, term).withResolution(Resolution.SERVED,
                new CrimeResolutionEntry(1L, Resolution.SERVED, SOURCE, "served:" + term, 40L, null, Map.of()));
    }

    private CrimeCaseService.Result close(CrimeRecord row, Resolution to, String key) {
        return CrimeCaseService.resolve(data, 100L, row.id(), to, SOURCE, key, null, Map.of(), true,
                CrimeCaseService.ResolutionGate.ALLOW_ALL);
    }

    private CrimeRecord read(CrimeRecord row) {
        return data.recordById(row.id()).orElseThrow();
    }

    private static CrimeWorldData reload(CrimeWorldData data) {
        return CrimeWorldData.load(data.save(new CompoundTag(), net.minecraft.core.RegistryAccess.EMPTY),
                net.minecraft.core.RegistryAccess.EMPTY);
    }

    private int links(CrimeWorldData in, String scope) {
        return CaseRepairService.diagnoseData(in, scope, 100L).counts().getOrDefault(Category.STALE_SENTENCE_LINK, 0);
    }

    @Test
    void everyWayACaseClosesFilesItsSentence() {
        for (Resolution end : Resolution.values()) {
            if (!CaseTransitions.isActionable(end)) {
                new SentenceLinkTest().closesAndFiles(end);
            }
        }
    }

    private void closesAndFiles(Resolution end) {
        CrimeRecord row = charge(offender, 1, sentence);
        CrimeRecord other = charge(offender, 1, sentence);
        data.addRecord(row);
        data.addRecord(other);

        assertTrue(close(row, end, "close:" + end).successful(), end.name());
        CrimeRecord closed = read(row);
        assertEquals(end, closed.resolution());
        assertNull(closed.sentenceId());
        assertEquals(Optional.of(sentence), closed.settledSentence());
        assertEquals(1, closed.resolutionHistory().size());
        assertSame(other, read(other), "closing one charge touched another under the same sentence");
        assertEquals(List.of(other), data.casesForSentence(offender, sentence));
        assertEquals(0, links(data, null));

        close(row, end, "close:" + end);
        assertSame(closed, read(row), "a replayed closing changed the record");
        assertEquals(closed, reload(data).recordById(row.id()).orElseThrow());
    }

    @Test
    void anEscapeKeepsTheLinkAndReopeningStartsAgain() {
        CrimeRecord row = charge(offender, 1, sentence);
        data.addRecord(row);
        close(row, Resolution.ESCAPED, "escape");
        assertEquals(sentence, read(row).sentenceId(), "an escapee still owes the same sentence");
        close(row, Resolution.SERVED, "served:" + sentence);
        assertEquals(Optional.of(sentence), read(row).settledSentence());
        close(row, Resolution.UNRESOLVED, "reopen");
        assertEquals(Optional.empty(), read(row).settledSentence());
        close(row, Resolution.FINED, "fine");
        assertEquals(Optional.empty(), read(row).settledSentence(), "a fine was credited to a term served before it");
    }

    @Test
    void aLinkNoClosingStepExplainsIsStillKept() {
        CrimeRecord bare = new CrimeRecord(UUID.randomUUID(), offender, null, KIDNAP, OptionalInt.of(1),
                new CrimeCommunityKey(OVERWORLD, 1), true, Set.of(), 10L, 1L, 0L, 0L, 0L, Resolution.PARDONED, 1L,
                List.of(), null, sentence, Map.of(), false).withSentenceFiled();
        assertNull(bare.sentenceId());
        assertEquals(sentence.toString(), bare.context().get(CrimeContext.FORMER_SENTENCE));
        CrimeRecord crossed = charge(offender, 1, sentence).withResolution(Resolution.SERVED, new CrimeResolutionEntry(1L,
                Resolution.SERVED, SOURCE, "served:" + UUID.randomUUID(), 50L, null, Map.of())).withSentenceFiled();
        assertEquals(sentence.toString(), crossed.context().get(CrimeContext.FORMER_SENTENCE));
        assertSame(crossed, crossed.withSentenceFiled());
    }

    @Test
    void repairStaysInItsVillageLeavesLiveHoldsAndDoesNothingTwice() {
        for (int i = 0; i < 884; i++) data.addRecord(oldServed(1));
        CrimeRecord elsewhere = oldServed(2);
        data.addRecord(elsewhere);
        CrimeRecord held = charge(offender, 1, sentence).withResolution(Resolution.SERVED, new CrimeResolutionEntry(1L,
                Resolution.SERVED, SOURCE, "served:" + sentence, 50L, null, Map.of()));
        data.addRecord(held);
        assertTrue(CustodyService.captureLawful(data, offender, false,
                CustodyOwner.jail(1, BlockPos.ZERO, OVERWORLD), 0L, BlockPos.ZERO, OVERWORLD).ok());
        data.getCustody(offender).setSentenceId(sentence);
        data.getCustody(offender).setRemainingJailTicks(2300L);
        String scope = "minecraft:overworld/1";

        var found = CaseRepairService.diagnoseData(data, scope, 100L);
        assertEquals(884, found.counts().get(Category.STALE_SENTENCE_LINK));
        assertEquals(1, found.counts().get(Category.AMBIGUOUS_MANUAL_REVIEW));

        // One of them is reopened between being found and being repaired.
        CrimeRecord moved = data.recordById(found.findings().get(0).targetId()).orElseThrow();
        close(moved, Resolution.UNRESOLVED, "reopen");
        CrimeRecord reopened = read(moved);
        var outcome = CaseRepairService.applySafeData(data, found, LINKS, scope, "admin:test", "Test", 100L);
        assertEquals(883, outcome.fixed());
        assertEquals(1, outcome.changed());
        assertSame(reopened, read(moved));
        assertSame(held, read(held));
        assertSame(elsewhere, read(elsewhere));
        assertEquals(2300L, data.getCustody(offender).getRemainingJailTicks());

        assertEquals(0, CaseRepairService.applySafeData(data, LINKS, scope, "admin:test", "Test", 100L).fixed());
        CrimeWorldData restarted = reload(data);
        assertEquals(0, links(restarted, scope));
        assertEquals(1, links(restarted, "minecraft:overworld/2"));
        assertEquals(884 + 2, restarted.allRecords().size());
        assertEquals(sentence, restarted.getCustody(offender).getSentenceId());
    }

    @Test
    void orphanReportsGoTogether() {
        UUID missing = UUID.randomUUID();
        for (int i = 0; i < 500; i++) {
            data.addReport(new dev.otectus.mcacrime.memory.CrimeReport(UUID.randomUUID(), i < 2 ? missing : UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), offender, KIDNAP, new CrimeCommunityKey(OVERWORLD, 1),
                    300L, 24300L, 0.9F, false));
        }
        int held = data.allReports().size();
        var outcome = CaseRepairService.applySafeData(data, Set.of(Category.ORPHAN_REPORT), null, "admin:test", "Test", 500L);
        assertEquals(held, outcome.fixed(), "two reports about one missing case are two repairs");
        assertTrue(data.allReports().isEmpty());
    }
}
