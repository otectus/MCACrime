package dev.otectus.mcacrime.enforcement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0.9.3: a guard who cuffed a mugger walked them to a permanent cell and then stood there with them until the escort
 * timeout. The arrival rule demanded the prisoner within four blocks while the leash only pulls beyond five, and a
 * guard who could not reach the cell had nothing to judge arrival against. These pin the rule that replaced it.
 */
class EscortArrivalTest {

    /** The shipped defaults: a five-block leash on a sixteen-block tether. */
    private static final double WAIT = JailEscortNavigation.waitDistance(5.0D, 16.0D);

    @Test
    void theGuardWaitsForItsPrisonerOneBlockPastTheLeash() {
        assertEquals(6.0D, WAIT, 1e-9);
        assertEquals(3.0D, JailEscortNavigation.waitDistance(5.0D, 4.0D), 1e-9, "never past the breaking length");
        assertEquals(1.0D, JailEscortNavigation.waitDistance(0.0D, 1.0D), 1e-9, "never less than a block");
    }

    @Test
    void aPrisonerTrailingInsideTheLeashSlackHasArrived() {
        // The 0.9.2 dead band: 4.12 blocks behind (observed at the jail in the dusk run) was neither close enough to
        // arrive nor far enough for the tether to pull.
        assertTrue(JailEscortNavigation.arrived(0.5D, 4.12D * 4.12D, WAIT));
        assertTrue(JailEscortNavigation.arrived(2.25D, WAIT * WAIT, WAIT));
    }

    @Test
    void neitherAGuardShortOfItsStandNorAStragglerHasArrived() {
        assertFalse(JailEscortNavigation.arrived(2.26D, 1.0D, WAIT), "the guard is not on its intake stand");
        assertFalse(JailEscortNavigation.arrived(0.5D, 6.01D * 6.01D, WAIT), "the prisoner is past the slack");
    }

    @Test
    void aGuardAtTheDoorWaitsTwoStuckWindowsAndNoLonger() {
        int window = 2 * 6; // escortStuckScans default 6, doubled at the door
        assertFalse(JailEscortNavigation.waitedOut(window - 1, window));
        assertTrue(JailEscortNavigation.waitedOut(window, window));
        assertTrue(JailEscortNavigation.waitedOut(1, 0), "a zero limit still ends the wait");
    }
}
