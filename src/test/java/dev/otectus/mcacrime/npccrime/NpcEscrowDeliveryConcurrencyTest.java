package dev.otectus.mcacrime.npccrime;

import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.PropertyEscrow;
import dev.otectus.mcacrime.state.world.PropertyLot;
import org.junit.jupiter.api.Test;

import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The nightly server tick crash (0.9.5): {@code NpcEscrowDelivery.tick} walked the live escrow view and
 * delivered as it went, and a delivery that closed a lot removed it from the map under the walk. A player
 * report: "ConcurrentModificationException, originating from NpcEscrowDelivery.tick()".
 */
class NpcEscrowDeliveryConcurrencyTest {

    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-0000000000c2");

    private static CrimeWorldData twoOwnersOwed() {
        CrimeWorldData data = new CrimeWorldData();
        data.putPropertyLot(PropertyLot.ofCurrency(UUID.randomUUID(), FIRST, 5L, "mcacrime:test", null, 0L));
        data.putPropertyLot(PropertyLot.ofCurrency(UUID.randomUUID(), FIRST, 6L, "mcacrime:test", null, 1L));
        data.putPropertyLot(PropertyLot.ofCurrency(UUID.randomUUID(), SECOND, 7L, "mcacrime:test", null, 2L));
        return data;
    }

    @Test
    void walkingTheLiveViewWhileDeliveringIsWhatCrashed() {
        CrimeWorldData data = twoOwnersOwed();
        assertThrows(ConcurrentModificationException.class, () -> {
            for (PropertyLot lot : data.propertyLotsView()) {
                PropertyEscrow.deliverPending(data, lot.owner(), owed -> owed.remaining(null, 0L));
            }
        }, "the regression premise no longer holds; revisit this test");
    }

    @Test
    void theOwnerSnapshotSurvivesEveryLotClosing() {
        CrimeWorldData data = twoOwnersOwed();
        List<UUID> owners = NpcEscrowDelivery.deliverableOwners(data.propertyLotsView());
        assertEquals(List.of(FIRST, SECOND), owners, "owners must be distinct and oldest-lot first");

        assertDoesNotThrow(() -> {
            for (UUID owner : owners) {
                PropertyEscrow.deliverPending(data, owner, owed -> owed.remaining(null, 0L));
            }
        });
        assertTrue(data.propertyEscrow().isEmpty(), "every lot was deliverable and should be closed");
    }
}
