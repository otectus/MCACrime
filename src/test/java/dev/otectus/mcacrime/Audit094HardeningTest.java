package dev.otectus.mcacrime;

import dev.otectus.mcacrime.compat.CrimeAuthorityPolicy;
import dev.otectus.mcacrime.compat.CrimeIncidentMapping;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.config.ConfigValidator;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.detention.DetentionKind;
import dev.otectus.mcacrime.detention.DetentionRecord;
import dev.otectus.mcacrime.guard.GuardReward;
import dev.otectus.mcacrime.guard.GuardStore;
import dev.otectus.mcacrime.guard.GuardTask;
import dev.otectus.mcacrime.integration.CrimeIntegrationHooks;
import dev.otectus.mcacrime.property.PropertyActor;
import dev.otectus.mcacrime.property.PropertyOwnerKind;
import dev.otectus.mcacrime.property.PropertyReceipt;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.PropertyEscrow;
import dev.otectus.mcacrime.state.world.PropertyLot;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure unit regressions for the 0.9.4 audit and hardening pass.
 */
class Audit094HardeningTest {

    private static final ResourceLocation OVERWORLD = new ResourceLocation("minecraft", "overworld");

    @Test
    void reputationWriteRefusalRelinquishesAuthorityAndDisablesCanonicalRecording() {
        assertFalse(CrimeAuthorityPolicy.owns(
                CrimeAuthorityPolicy.KIND_VILLAGER_ASSAULT, true, true, true, false));
        assertTrue(CrimeAuthorityPolicy.owns(
                CrimeAuthorityPolicy.KIND_VILLAGER_ASSAULT, true, true, true, true));

        assertFalse(CrimeAuthorityPolicy.canDeliver(
                CrimeAuthorityPolicy.KIND_VILLAGER_KILL, true, true, true, false, true));
        assertTrue(CrimeAuthorityPolicy.canDeliver(
                CrimeAuthorityPolicy.KIND_VILLAGER_KILL, true, true, true, true, true));

        assertFalse(CrimeIntegrationHooks.willRecordCanonically(
                CrimeIds.HARM_VILLAGER, true, true, true, false, false, true));
        assertTrue(CrimeIntegrationHooks.willRecordCanonically(
                CrimeIds.HARM_VILLAGER, true, true, true, true, true, true));

        assertEquals(Optional.of(CrimeIncidentMapping.MUGGING_MURDER),
                CrimeIncidentMapping.incidentFor(CrimeIds.MUGGING_MURDER));
        assertTrue(CrimeIncidentMapping.overlapsNativeDetection(CrimeIds.MUGGING_MURDER));
    }

    @Test
    void detentionRecordWithKindReclassifiesWithoutLosingIdentityOrProgress() {
        DetentionRecord pillory = DetentionRecord.of(
                UUID.randomUUID(), UUID.randomUUID(), DetentionKind.PILLORY,
                OVERWORLD, new BlockPos(10, 64, -5), 7L, "pillory").withEscapeWork(42);
        DetentionRecord guillotine = pillory.withKind(DetentionKind.GUILLOTINE);

        assertEquals(DetentionKind.GUILLOTINE, guillotine.kind());
        assertEquals(pillory.id(), guillotine.id());
        assertEquals(pillory.subject(), guillotine.subject());
        assertEquals(pillory.dimension(), guillotine.dimension());
        assertEquals(pillory.devicePos(), guillotine.devicePos());
        assertEquals(7L, guillotine.occupantGeneration());
        assertEquals("pillory", guillotine.pose());
        assertEquals(42, guillotine.escapeWork());
        assertEquals(pillory.revision() + 1L, guillotine.revision());

        DetentionRecord roundTripped = DetentionRecord.load(guillotine.save()).orElseThrow();
        assertEquals(guillotine, roundTripped);
    }

    @Test
    void releaseAllCustodyHoldsFreesAllDistinctCustodiesForOneSubjectOnly() {
        CrimeWorldData data = new CrimeWorldData();
        UUID subjectA = UUID.randomUUID();
        UUID subjectB = UUID.randomUUID();
        UUID community = UUID.randomUUID();

        PropertyLot lotA1 = PropertyLot.ofCurrency(UUID.randomUUID(), subjectA, 12L,
                "mcacrime:emerald", community, 100L).withCustodyHold(UUID.randomUUID());
        PropertyLot lotA2 = PropertyLot.ofCurrency(UUID.randomUUID(), subjectA, 8L,
                "mcacrime:emerald", community, 110L).withCustodyHold(UUID.randomUUID());
        PropertyLot lotB1 = PropertyLot.ofCurrency(UUID.randomUUID(), subjectB, 16L,
                "mcacrime:emerald", community, 120L).withCustodyHold(UUID.randomUUID());

        data.putPropertyLot(lotA1);
        data.putPropertyLot(lotA2);
        data.putPropertyLot(lotB1);

        assertEquals(2, PropertyEscrow.releaseAllCustodyHolds(data, subjectA));
        assertFalse(data.propertyLot(lotA1.lotId()).heldForCustody());
        assertFalse(data.propertyLot(lotA2.lotId()).heldForCustody());
        assertTrue(data.propertyLot(lotB1.lotId()).heldForCustody());
    }

    @Test
    void propertyReceiptsEvictRestoredAtCapacityAndPruneByAge() {
        CrimeWorldData data = new CrimeWorldData();
        UUID actor = UUID.randomUUID();
        UUID policy = UUID.randomUUID();
        UUID owner = UUID.randomUUID();

        UUID oldestRestoredId = UUID.randomUUID();
        data.putPropertyReceipt(receipt(oldestRestoredId, actor, policy, owner,
                100L, PropertyReceipt.Outcome.RESTORED, 1_000L));
        for (int i = 1; i < 512; i++) {
            data.putPropertyReceipt(receipt(UUID.randomUUID(), actor, policy, owner,
                    100L + i, PropertyReceipt.Outcome.RESTORED, 2_000L + i));
        }
        assertEquals(512, data.propertyReceipts().size());

        UUID lostId = UUID.randomUUID();
        assertTrue(data.putPropertyReceipt(receipt(lostId, actor, policy, owner,
                900L, PropertyReceipt.Outcome.LOST, 0L)));
        assertEquals(512, data.propertyReceipts().size());
        assertNotNull(data.propertyReceipt(lostId));
        assertNull(data.propertyReceipt(oldestRestoredId));

        CrimeWorldData aged = new CrimeWorldData();
        UUID agedRestored = UUID.randomUUID();
        UUID freshRestored = UUID.randomUUID();
        UUID activeLost = UUID.randomUUID();
        aged.putPropertyReceipt(receipt(agedRestored, actor, policy, owner,
                100L, PropertyReceipt.Outcome.RESTORED, 10_000L));
        aged.putPropertyReceipt(receipt(freshRestored, actor, policy, owner,
                200L, PropertyReceipt.Outcome.RESTORED, 80_000L));
        aged.putPropertyReceipt(receipt(activeLost, actor, policy, owner,
                300L, PropertyReceipt.Outcome.LOST, 0L));

        assertEquals(1, aged.pruneRestoredPropertyReceipts(100_000L, 72_000L));
        assertNull(aged.propertyReceipt(agedRestored));
        assertNotNull(aged.propertyReceipt(freshRestored));
        assertNotNull(aged.propertyReceipt(activeLost));
    }

    @Test
    void guardStoreRemovesPatrolTasksAndPrunesOldSettledRewardsOnly() {
        GuardStore store = new GuardStore(() -> true, () -> { });
        UUID officer = UUID.randomUUID();

        GuardTask task = new GuardTask(UUID.randomUUID(), OVERWORLD, 5, GuardTask.Kind.PATROL,
                null, null, List.of(new BlockPos(1, 64, 1)), 0, officer,
                GuardTask.State.ACCEPTED, 100L, 10_000L, 1);
        assertTrue(store.put(task));
        assertNotNull(store.task(task.id()));
        assertTrue(store.removeTask(task.id()));
        assertNull(store.task(task.id()));
        assertFalse(store.removeTask(task.id()));

        GuardReward oldSettled = new GuardReward(UUID.randomUUID(), officer, 4L, 4L, "patrol", "", 1_000L);
        GuardReward oldUnsettled = new GuardReward(UUID.randomUUID(), officer, 4L, 1L, "patrol", "", 1_000L);
        GuardReward recentSettled = new GuardReward(UUID.randomUUID(), officer, 4L, 4L, "patrol", "", 20_000L);
        assertTrue(store.record(oldSettled));
        assertTrue(store.record(oldUnsettled));
        assertTrue(store.record(recentSettled));

        store.prune(30_000L);

        assertNull(store.reward(oldSettled.taskId()));
        assertNotNull(store.reward(oldUnsettled.taskId()));
        assertNotNull(store.reward(recentSettled.taskId()));
        assertEquals(2, store.rewardsFor(officer).size());
    }

    @Test
    void configValidatorChecksEnchantmentCountExecutionTimingAndTownsteadBounds() {
        List<String> enchantProblems = ConfigValidator.validateEnchantments(
                List.of("bogus"), 0.25D, 0.8D, 8, 0.005D, 100, 1);
        assertFalse(enchantProblems.isEmpty());
        assertTrue(enchantProblems.get(0).contains("five"));
        assertFalse(enchantProblems.get(0).contains("six"));

        List<String> disabledBladeProblems = ConfigValidator.validateDetention(100, false, 200);
        assertEquals(1, disabledBladeProblems.size());
        assertFalse(disabledBladeProblems.get(0).contains("is over"));

        assertTrue(ConfigValidator.validateExecutionTiming(false, 5, 40, 40).isEmpty());
        assertTrue(ConfigValidator.validateExecutionTiming(true, 50, 0, 20).isEmpty());
        List<String> gallowsWindowProblems = ConfigValidator.validateExecutionTiming(true, 10, 0, 40);
        assertFalse(gallowsWindowProblems.isEmpty());
        assertTrue(gallowsWindowProblems.stream().anyMatch(p -> p.contains("gallowsWindupTicks")));

        List<String> townsteadBoundsProblems = ConfigValidator.validateTownstead(
                true, true, false,
                Map.of("respectIncapacity", true),
                cap -> cap == TownsteadCapability.READ_VILLAGER,
                50, 20, 40, 96);
        assertFalse(townsteadBoundsProblems.isEmpty());
        assertTrue(townsteadBoundsProblems.stream().anyMatch(p -> p.contains("snapshotCacheTicks")));
    }

    private static PropertyReceipt receipt(UUID transferId, UUID actor, UUID policyId, UUID owner,
                                           long gameTime, PropertyReceipt.Outcome outcome, long resolvedAt) {
        return new PropertyReceipt(transferId, "group-" + transferId, policyId, 1,
                actor, PropertyActor.Kind.PLAYER, PropertyOwnerKind.VILLAGER, owner,
                OVERWORLD, new BlockPos(2, 64, 3), "1x Emerald", "minecraft:emerald", 1,
                gameTime, outcome, null, resolvedAt);
    }
}
