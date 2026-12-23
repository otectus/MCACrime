package dev.otectus.mcacrime.economy;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.CrimeResolutionEntry;
import dev.otectus.mcacrime.ledger.Resolution;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepeatSentencingTest {
    private final UUID offender = UUID.randomUUID();

    private CrimeRecord charge(int village, long tick) {
        var community = new CrimeCommunityKey(ResourceLocation.tryParse("minecraft:overworld"), village);
        return new CrimeRecord(UUID.randomUUID(), offender, null, ResourceLocation.tryParse("mcacrime:theft"),
                OptionalInt.of(village), community, true, Set.of(), tick, 10, 0, 5, 1200,
                Resolution.UNRESOLVED, 0, List.of(), null, null, Map.of());
    }

    private CrimeRecord served(int village, long tick, UUID term) {
        return charge(village, 10).withSentence(term).withResolution(Resolution.SERVED,
                new CrimeResolutionEntry(1, Resolution.SERVED, ResourceLocation.tryParse("mcacrime:sentence"),
                        "served:" + term, tick, offender, Map.of()));
    }

    @Test void sameTermCountsOnceAndCapIsExact() {
        var term = UUID.randomUUID();
        var first = served(0, 40, term);
        var charges = List.of(charge(0, 80));
        var rows = List.of(first, first, served(0, 40, term), served(0, 50, UUID.randomUUID()));
        assertEquals(60, RepeatSentencing.extra(offender, charges, rows, 100, 60, 30, 100));
        assertEquals(37, RepeatSentencing.extra(offender, charges, rows, 100, 60, 30, 37));
        assertEquals(0, RepeatSentencing.extra(offender, charges, rows, 100, 60, 0, 100));
    }

    @Test void ignoresExpiredLaterOverturnedAndOutOfScopeHistory() {
        var overturned = served(0, 50, UUID.randomUUID()).withResolution(Resolution.PARDONED,
                new CrimeResolutionEntry(2, Resolution.PARDONED, null, "pardon", 55, null, Map.of()));
        var history = List.of(overturned, charge(0, 10), served(0, 39, UUID.randomUUID()),
                served(0, 80, UUID.randomUUID()), served(1, 45, UUID.randomUUID()),
                served(0, 101, UUID.randomUUID()));
        assertEquals(0, RepeatSentencing.extra(offender, List.of(charge(0, 80)), history, 100, 60, 30, 100));
    }

    /** A closed case no longer points at its sentence (1.0.4). What it was served under still counts. */
    @Test void filingTheSentenceAwayKeepsTheHistory() {
        var old = served(0, 40, UUID.randomUUID());
        var filed = old.withSentenceFiled();
        org.junit.jupiter.api.Assertions.assertNull(filed.sentenceId());
        assertEquals(30, RepeatSentencing.extra(offender, List.of(charge(0, 80)), List.of(old), 100, 60, 30, 100));
        assertEquals(30, RepeatSentencing.extra(offender, List.of(charge(0, 80)), List.of(filed), 100, 60, 30, 100));
        assertEquals(30, RepeatSentencing.extra(offender, List.of(charge(0, 80)), List.of(old, filed), 100, 60, 30, 100));
    }
}
