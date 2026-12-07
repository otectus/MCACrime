package dev.otectus.mcacrime.npccrime;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0.9.3: with {@code npccrime.enableNpcCrime} on, no serious NPC crime episode ever started. A village that had never
 * had one answered {@link Long#MIN_VALUE} for its last start, and {@code now - Long.MIN_VALUE} overflowed into "too
 * soon" on every pass for the rest of the save.
 */
class NpcCrimeSchedulingTest {

    @Test
    void aVillageThatNeverHadAnEpisodeMayStartOne() {
        NpcCrimeStore store = new NpcCrimeStore(() -> true, () -> { });
        long never = store.lastStart("minecraft:overworld/0");
        assertEquals(Long.MIN_VALUE, never, "the store's sentinel for a village that never started");
        assertTrue(NpcCrimeDirector.villageCooledDown(0L, never, 6000L));
        assertTrue(NpcCrimeDirector.villageCooledDown(1_000_000L, never, 6000L));
    }

    @Test
    void theConfiguredGapBetweenEpisodesIsStillHonoured() {
        assertFalse(NpcCrimeDirector.villageCooledDown(10_000L, 5_000L, 6000L));
        assertFalse(NpcCrimeDirector.villageCooledDown(10_999L, 5_000L, 6000L));
        assertTrue(NpcCrimeDirector.villageCooledDown(11_000L, 5_000L, 6000L));
        assertTrue(NpcCrimeDirector.villageCooledDown(5_000L, 5_000L, 0L), "no gap configured");
    }

    @Test
    void aClockThatWentBackwardsDoesNotLockAVillageOut() {
        assertTrue(NpcCrimeDirector.villageCooledDown(100L, 50_000L, 6000L));
    }

    @Test
    void theDrawnKindIsTriedFirstThenTheOthersInOrder() {
        List<NpcCrimeEpisode.Kind> all = List.of(NpcCrimeEpisode.Kind.THEFT, NpcCrimeEpisode.Kind.ASSAULT,
                NpcCrimeEpisode.Kind.KIDNAP);
        assertEquals(List.of(NpcCrimeEpisode.Kind.ASSAULT, NpcCrimeEpisode.Kind.KIDNAP, NpcCrimeEpisode.Kind.THEFT),
                NpcCrimeDirector.attemptOrder(all, 1));
        assertEquals(all, NpcCrimeDirector.attemptOrder(all, 0));
        assertEquals(List.of(NpcCrimeEpisode.Kind.THEFT), NpcCrimeDirector.attemptOrder(
                List.of(NpcCrimeEpisode.Kind.THEFT), 2), "one enabled kind is the only attempt");
        assertTrue(NpcCrimeDirector.attemptOrder(List.of(), 0).isEmpty());
    }
}
