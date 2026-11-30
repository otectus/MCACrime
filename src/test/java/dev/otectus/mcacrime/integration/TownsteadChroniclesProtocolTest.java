package dev.otectus.mcacrime.integration;

import org.junit.jupiter.api.Test;

import static dev.otectus.mcacrime.integration.TownsteadChronicles.Step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The at-most-once protocol for MCA: Crime's Chronicle entries: claim, wait for a save to make the claim
 * durable, emit once; a claim found on load from an earlier session is dropped, never replayed.
 */
class TownsteadChroniclesProtocolTest {

    @Test
    void aReadyUnclaimedOperationIsClaimedFirstNotEmitted() {
        assertEquals(Step.CLAIM, TownsteadChronicles.step(false, null, 5L, false, false, true));
    }

    @Test
    void aClaimWaitsUntilASaveHasCompletedSinceIt() {
        assertEquals(Step.WAIT_DURABLE, TownsteadChronicles.step(true, 5L, 5L, false, false, true));
        assertEquals(Step.EMIT, TownsteadChronicles.step(true, 5L, 6L, false, false, true));
    }

    @Test
    void aClaimFromAnEarlierSessionIsDroppedBecauseItMayAlreadyHaveBeenEmitted() {
        assertEquals(Step.DROP, TownsteadChronicles.step(true, null, 99L, false, false, true));
    }

    @Test
    void anAbsentActorOrCapabilityWaitsAndNeverClaims() {
        assertEquals(Step.WAIT, TownsteadChronicles.step(false, null, 5L, false, false, false));
    }

    @Test
    void expiredOrAlreadyReceivedIsDropped() {
        assertEquals(Step.DROP, TownsteadChronicles.step(false, null, 5L, true, false, true));
        assertEquals(Step.DROP, TownsteadChronicles.step(true, 5L, 9L, false, true, true));
    }

    /**
     * The pump hands {@code record} the copy it started the pass with, while the claim pass has already
     * stored a newer one. Backing off must keep the claim, or it never reaches disk and a crash after the
     * emit would replay the story.
     */
    @Test
    void backingOffAfterAClaimKeepsTheClaimThroughASave() {
        dev.otectus.mcacrime.state.world.CrimeWorldData data = new dev.otectus.mcacrime.state.world.CrimeWorldData();
        net.minecraft.nbt.CompoundTag payload = new net.minecraft.nbt.CompoundTag();
        payload.putString("trigger", TownsteadChronicles.KEY_CUSTODY_CARE);
        CrimeIntegrationOperation started = CrimeIntegrationOperation.create(java.util.UUID.randomUUID(),
                IntegrationTargets.TOWNSTEAD_CHRONICLE, java.util.UUID.randomUUID(), null,
                IntegrationTargets.ACTION_EMIT, payload, 100L);
        org.junit.jupiter.api.Assertions.assertTrue(data.enqueueOperation(started));
        net.minecraft.nbt.CompoundTag claimed = payload.copy();
        claimed.putBoolean("claimed", true); // what the claim pass stores
        data.updateOperation(started.withPayload(claimed));

        TownsteadChronicles.record(data, started, DeliveryOutcome.AWAITING_LINK, 100L);

        net.minecraft.core.RegistryAccess registries = net.minecraft.core.RegistryAccess.EMPTY;
        CrimeIntegrationOperation after = dev.otectus.mcacrime.state.world.CrimeWorldData
                .load(data.save(new net.minecraft.nbt.CompoundTag(), registries), registries)
                .pendingOperations(IntegrationTargets.TOWNSTEAD_CHRONICLE).get(0);
        org.junit.jupiter.api.Assertions.assertTrue(after.payload().getBoolean("claimed"),
                "the pass's older copy overwrote the claim");
        assertEquals(1, after.attempts());
        assertEquals(120L, after.nextAttemptGameTime());
    }

    @Test
    void theOperationIdIsDeterministicPerConsequence() {
        var family = dev.otectus.mcacrime.compat.TownsteadChronicleRouting.Family.CIVIC_SERVICE;
        assertEquals(TownsteadChronicles.operationIdFor(family, "contract-1"),
                TownsteadChronicles.operationIdFor(family, "contract-1"));
        assertNotEquals(TownsteadChronicles.operationIdFor(family, "contract-1"),
                TownsteadChronicles.operationIdFor(family, "contract-2"));
    }
}
