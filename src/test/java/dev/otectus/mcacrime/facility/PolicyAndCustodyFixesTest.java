package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.JailConfine;
import dev.otectus.mcacrime.jail.JailContainmentMode;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyAndCustodyFixesTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    @Test
    void storePreservesOldWorldPolicyOptOutAndOptInBackfillState() {
        PermanentJailStore upgraded = new PermanentJailStore(() -> true, () -> {});
        upgraded.initialiseFor(200_000L, 1200L);
        assertEquals(JailProvisioning.LEGACY_TEMPORARY, upgraded.policy());
        assertFalse(upgraded.autoCommission());
        assertFalse(upgraded.backfillActive());

        CompoundTag tag = new CompoundTag();
        upgraded.save(tag);
        PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
        List<String> quarantined = new ArrayList<>();
        reloaded.load(tag, (k, t) -> quarantined.add(k));
        assertTrue(quarantined.isEmpty());
        assertEquals(JailProvisioning.LEGACY_TEMPORARY, reloaded.policy());
        assertFalse(reloaded.autoCommission());
        assertFalse(reloaded.backfillActive());

        assertTrue(reloaded.setPolicy(JailProvisioning.PREFER_PERMANENT));
        assertTrue(reloaded.setBackfillActive(true));
        CompoundTag tag2 = new CompoundTag();
        reloaded.save(tag2);
        PermanentJailStore reloaded2 = new PermanentJailStore(() -> true, () -> {});
        reloaded2.load(tag2, (k, t) -> quarantined.add(k));
        assertTrue(reloaded2.backfillActive());
        assertEquals(JailProvisioning.PREFER_PERMANENT, reloaded2.policy());
    }

    @Test
    void storeReleaseClearsAllRowsAndSettlementAbandonedReconcilesToLive() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID jailA = UUID.randomUUID();
        UUID jailB = UUID.randomUUID();
        UUID prisoner = UUID.randomUUID();
        UUID sentence = UUID.randomUUID();

        assertTrue(store.claim(new CellOccupancy(jailA, 0, prisoner, sentence, false, 10L, 100L), 50L));
        assertTrue(store.claim(new CellOccupancy(jailB, 0, prisoner, sentence, true, 1000L, 7000L), 1000L));
        assertTrue(store.release(prisoner).isPresent());
        assertTrue(store.forPrisoner(prisoner, 1000L).isEmpty());

        SettlementRecord abandoned = new SettlementRecord(
                "struct:minecraft:overworld|minecraft:village_plains|0,0",
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, true, true, new ChunkPos(0, 0),
                new BlockPos(-16, 64, -16), new BlockPos(16, 80, 16), new BlockPos(0, 64, 0),
                -1, "", SettlementRecord.Status.DEFERRED_ABANDONED, "abandoned_deferred",
                0L, 0, 0, null, 1L, 1L);
        SettlementRecord restored = abandoned.withMcaLink(7, "Oakdale", true, 500L);
        assertEquals(SettlementRecord.Status.PENDING, restored.status());
        assertFalse(restored.intakeDeferred());
        assertEquals(7, restored.linkedMcaVillageId());

        SettlementRecord demolished = restored.withStatus(SettlementRecord.Status.DEMOLISHED, "demolished", 0L, 600L);
        assertTrue(demolished.status().terminal());
    }

    @Test
    void exitIsEscapeTreatsBreachedPermanentDoorSameAsHoldingCell() {
        assertFalse(JailConfine.exitIsEscape(JailContainmentMode.CONTAINMENT, false));
        assertTrue(JailConfine.exitIsEscape(JailContainmentMode.CONTAINMENT, true));
        assertFalse(JailConfine.exitIsEscape(JailContainmentMode.REINFORCED, false));
        assertTrue(JailConfine.exitIsEscape(JailContainmentMode.REINFORCED, true));
        assertTrue(JailConfine.exitIsEscape(JailContainmentMode.PHYSICAL, false));
    }
}
