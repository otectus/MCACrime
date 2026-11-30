package dev.otectus.mcacrime.jail;

import org.junit.jupiter.api.Test;

import static dev.otectus.mcacrime.jail.CellExpiry.Decision.DISMANTLE;
import static dev.otectus.mcacrime.jail.CellExpiry.Decision.KEEP;
import static dev.otectus.mcacrime.jail.CellExpiry.Decision.RECLAIM_AWAY;
import static dev.otectus.mcacrime.jail.CellExpiry.Decision.RETAIN_ACTIVE;
import static dev.otectus.mcacrime.jail.CellExpiry.Decision.RETAIN_AWAY;
import static dev.otectus.mcacrime.jail.CellExpiry.Occupancy.ACTIVE;
import static dev.otectus.mcacrime.jail.CellExpiry.Occupancy.AWAY;
import static dev.otectus.mcacrime.jail.CellExpiry.Occupancy.NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The holding-cell lifetime sweep (0.8.0 review R07): age never takes down a cell somebody is serving. */
class CellExpiryTest {

    private static final long LIFETIME = 1_000L;
    private static final long RETENTION = 500L;

    @Test
    void aCellInsideItsLifetimeIsKeptWhoeverIsInIt() {
        for (CellExpiry.Occupancy occupancy : CellExpiry.Occupancy.values()) {
            assertEquals(KEEP, CellExpiry.decide(occupancy, LIFETIME - 1, LIFETIME, RETENTION));
        }
    }

    @Test
    void anExpiredCellServingAnActiveSentenceIsNeverDemolished() {
        assertEquals(RETAIN_ACTIVE, CellExpiry.decide(ACTIVE, LIFETIME, LIFETIME, RETENTION));
        assertEquals(RETAIN_ACTIVE, CellExpiry.decide(ACTIVE, LIFETIME * 100, LIFETIME, 0L),
                "however old, and whatever the retention, an active sentence keeps its cell");
    }

    @Test
    void anAwayPrisonerIsRetainedThenRecoveredAdministratively() {
        assertEquals(RETAIN_AWAY, CellExpiry.decide(AWAY, LIFETIME + RETENTION - 1, LIFETIME, RETENTION));
        assertEquals(RECLAIM_AWAY, CellExpiry.decide(AWAY, LIFETIME + RETENTION, LIFETIME, RETENTION));
        assertEquals(RECLAIM_AWAY, CellExpiry.decide(AWAY, LIFETIME, LIFETIME, 0L), "0 recovers at the lifetime");
        assertEquals(RECLAIM_AWAY, CellExpiry.decide(AWAY, LIFETIME, LIFETIME, -5L), "a negative retention is none");
    }

    @Test
    void anEmptyExpiredCellComesDown() {
        assertEquals(DISMANTLE, CellExpiry.decide(NONE, LIFETIME, LIFETIME, RETENTION));
        assertEquals(DISMANTLE, CellExpiry.decide(null, LIFETIME, LIFETIME, RETENTION), "unknown reads as nobody");
    }

    @Test
    void aZeroLifetimeNeverExpires() {
        assertEquals(KEEP, CellExpiry.decide(NONE, Long.MAX_VALUE, 0L, RETENTION));
    }
}
