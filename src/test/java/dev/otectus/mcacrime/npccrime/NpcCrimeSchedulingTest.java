package dev.otectus.mcacrime.npccrime;

import dev.otectus.mcacrime.activity.CrimeActivityOperation;
import dev.otectus.mcacrime.activity.CrimeActivityView;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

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
    void captorOwnNpcCrimeClaimDoesNotSelfPreemptActiveCaptivity() {
        UUID actor = UUID.randomUUID();
        ResourceLocation dim = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        CrimeActivityView ownClaim = new CrimeActivityView(
                actor, dim, CrimeActivityView.Kind.NPC_CRIME, "npccrime/NpcCrimeDirector", 1L,
                CrimeActivityView.Authority.ROUTINE, EnumSet.noneOf(CrimeActivityOperation.class), 200L);
        CrimeActivityView arrestClaim = new CrimeActivityView(
                actor, dim, CrimeActivityView.Kind.ARREST, "guard", 2L,
                CrimeActivityView.Authority.ENFORCEMENT, EnumSet.noneOf(CrimeActivityOperation.class), 200L);
        CrimeActivityView foreignNpcCrime = new CrimeActivityView(
                actor, dim, CrimeActivityView.Kind.NPC_CRIME, "other/owner", 3L,
                CrimeActivityView.Authority.ROUTINE, EnumSet.noneOf(CrimeActivityOperation.class), 200L);

        assertFalse(NpcCrimeDirector.isPreemptedByOtherActivity(null));
        assertFalse(NpcCrimeDirector.isPreemptedByOtherActivity(ownClaim),
                "director's own NPC_CRIME claim must not cancel active kidnapping");
        assertTrue(NpcCrimeDirector.isPreemptedByOtherActivity(arrestClaim));
        assertTrue(NpcCrimeDirector.isPreemptedByOtherActivity(foreignNpcCrime));
    }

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
    void viableKindsAreEquallyLikelyWhenAnotherKindIsUnavailable() {
        var theft = NpcCrimeEpisode.Kind.THEFT;
        var assault = NpcCrimeEpisode.Kind.ASSAULT;
        var kidnap = NpcCrimeEpisode.Kind.KIDNAP;
        int assaults = 0;
        int kidnappings = 0;
        for (int draw = 0; draw < 6; draw++) {
            int seed = draw;
            var order = new java.util.ArrayList<>(List.of(theft, assault, kidnap));
            NpcCrimeDirector.shuffle(order, bound -> bound == 3 ? seed / 2 : seed % 2);
            if (order.stream().filter(kind -> kind != theft).findFirst().orElseThrow() == assault) assaults++;
            else kidnappings++;
        }

        assertEquals(3, assaults);
        assertEquals(3, kidnappings);
    }
}
