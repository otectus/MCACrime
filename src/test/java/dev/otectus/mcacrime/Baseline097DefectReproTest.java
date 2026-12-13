package dev.otectus.mcacrime;

import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.economy.account.VillagerPurse;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.memory.VillagerCrimeProfile;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.restraint.CustodyTransitionService;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0.9.7 regression suite pinning the five baseline defects repaired in 0.9.7.
 */
class Baseline097DefectReproTest {

    @Test
    void permanentJailStoreScalesBeyond512AndJournalBeyond1024WithoutSilentTruncation() {
        assertTrue(PermanentJailStore.MAX_JAILS > 512,
                "MAX_JAILS must exceed 512: " + PermanentJailStore.MAX_JAILS);
        assertTrue(PermanentJail.MAX_JOURNAL >= 2048,
                "MAX_JOURNAL must be >= 2048: " + PermanentJail.MAX_JOURNAL);
        List<PermanentJail.Placement> entries = new ArrayList<>();
        for (int i = 0; i < 1500; i++) {
            entries.add(new PermanentJail.Placement(new BlockPos(i, 64, 0), new CompoundTag(), new CompoundTag()));
        }
        PermanentJail jail = new PermanentJail(UUID.randomUUID(), ResourceLocation.parse("minecraft:overworld"),
                1, PermanentJail.Origin.COMMISSIONED, new BlockPos(0, 63, 0), new BlockPos(10, 70, 10),
                new BlockPos(5, 64, 0), List.of(), 0, PermanentJail.State.BUILDING, "test", 0L, entries);
        assertEquals(1500, jail.journal().size(), "Construction journal must preserve >1024 placements");
    }

    @Test
    void permanentJailStoreReleaseClearsLiveOccupancyWhenLapsedRowAppearsFirst() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID jailA = UUID.randomUUID();
        UUID jailB = UUID.randomUUID();
        UUID prisoner = UUID.randomUUID();
        UUID sentence = UUID.randomUUID();

        // Slot A has an expired reservation for prisoner; at tick 1000 it is lapsed.
        assertTrue(store.claim(new CellOccupancy(jailA, 0, prisoner, sentence, false, 10L, 100L), 50L));
        // Slot B gets a live reservation for prisoner at tick 1000.
        assertTrue(store.claim(new CellOccupancy(jailB, 0, prisoner, sentence, true, 1000L, 7000L), 1000L));

        store.release(prisoner);
        assertFalse(store.forPrisoner(prisoner, 1000L).isPresent(),
                "Release must clear all live and lapsed rows for the prisoner");
    }

    @Test
    void dedicatedHouseholdSavingsCoversSpouseRansomWhileMuggingPocketPurseStaysBounded() {
        VillagerCrimeProfile profile = new VillagerCrimeProfile(UUID.randomUUID(),
                new VillagerPurse(3, 5, 1, 0L));
        VillagerPurse savings = profile.householdSavings(() -> new VillagerPurse(48, 160, 8, 0L));
        assertEquals(5, profile.purse().capacity());
        assertTrue(savings.balance() >= 32, "Default household savings must cover spouse ransom (32)");
        VillagerCrimeProfile reloaded = VillagerCrimeProfile.load(profile.save());
        assertTrue(reloaded != null && reloaded.householdSavings().isPresent());
        assertEquals(48, reloaded.householdSavings().get().balance());
    }

    @Test
    void npcCaptorDistinctionVsPlayerKidnapperInRansomAuthorization() {
        UUID captor = UUID.randomUUID();
        CustodyOwner npcCaptor = CustodyOwner.npcCaptor(captor);
        assertFalse(npcCaptor.isKidnapper(captor), "NPC_CAPTOR must remain distinct from player KIDNAPPER");
        assertTrue(npcCaptor.isNpcCaptor(captor));
        assertTrue(npcCaptor.isUnlawfulCaptor(captor));
        // CustodyTransitionService.anyClaimRemains remains pure when queried directly
        assertTrue(CustodyTransitionService.anyClaimRemains(false, false, true, false));
        // Whereas NPC_CAPTOR settlement frees custody cleanly once physical restraints reach empty
        var physicalStill = CustodyTransitionService.classifyRemoval(false, true, true, false);
        assertEquals(CustodyTransitionService.Removal.PHYSICAL_ONLY, physicalStill);
        var escapeClear = CustodyTransitionService.classifyRemoval(false, false, true, false);
        assertEquals(CustodyTransitionService.Removal.ESCAPE_FROM_UNLAWFUL_CUSTODY, escapeClear);
    }

    @Test
    void npcCrimeEpisodeStageTransitionPreservesStartedAtAndFixedCaptivityDeadline() {
        NpcCrimeEpisode ep = new NpcCrimeEpisode(UUID.randomUUID(), NpcCrimeEpisode.Kind.KIDNAP,
                UUID.randomUUID(), UUID.randomUUID(), true, ResourceLocation.parse("minecraft:overworld"),
                1, NpcCrimeEpisode.Stage.ESCORTING, 100L, 100L, null, false, 0, "")
                .withCaptivityDeadline(100L + 3600L);
        NpcCrimeEpisode holding = ep.to(NpcCrimeEpisode.Stage.HOLDING, 500L);
        assertEquals(100L, holding.startedAt());
        assertEquals(500L, holding.stageAt());
        assertEquals(3700L, holding.captivityDeadline(),
                "Stage transition must never extend fixed captivityDeadline");
    }
}
