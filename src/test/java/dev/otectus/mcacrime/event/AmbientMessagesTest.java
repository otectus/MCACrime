package dev.otectus.mcacrime.event;

import dev.otectus.mcacrime.enforcement.LegalBasis;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmbientMessagesTest {

    private static final String RESISTING = LegalBasis.RESISTING_ARREST.reasonKey();
    private static final String WANTED = LegalBasis.WANTED.reasonKey();
    private static final String CAPTIVE = LegalBasis.HOLDING_CAPTIVE.reasonKey();

    @BeforeEach
    void resetBefore() {
        AmbientMessages.clearRuntime();
    }

    @AfterEach
    void resetAfter() {
        AmbientMessages.clearRuntime();
    }

    @Test
    void pursuitScansLeaveRefusalFeedbackToTheChallenge() {
        UUID player = UUID.randomUUID();
        assertFalse(AmbientMessages.recordGuardAggro(player, RESISTING, 1000L, 1000, 100));
        assertFalse(AmbientMessages.recordGuardAggro(player, RESISTING, 1100L, 1100, 100));

        AmbientMessages.clearGuardAggro(player);
        long resumed = 1100L + AmbientMessages.GUARD_AGGRO_DISENGAGE_TICKS;
        assertFalse(AmbientMessages.recordGuardAggro(player, RESISTING, resumed, (int) resumed, 0));
    }

    @Test
    void refusalDoesNotUseTheAmbientMessageThrottle() {
        UUID player = UUID.randomUUID();
        assertFalse(AmbientMessages.recordGuardAggro(player, RESISTING, 1000L, 1000, 100));
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 1010L, 1010, 100));
    }

    @Test
    void otherPursuitReasonSuppressesDuringContinuousChaseAndRearmsAfterDisengagement() {
        UUID player = UUID.randomUUID();
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 1000L, 1000, 100));

        for (long tick = 1100L; tick <= 5000L; tick += 100L) {
            assertFalse(AmbientMessages.recordGuardAggro(player, WANTED, tick, (int) tick, 100));
        }

        long afterDisengage = 5000L + AmbientMessages.GUARD_AGGRO_DISENGAGE_TICKS;
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, afterDisengage, (int) afterDisengage, 100));
        assertFalse(AmbientMessages.recordGuardAggro(player, WANTED, afterDisengage + 100L,
                (int) (afterDisengage + 100L), 100));
    }

    @Test
    void reasonChangeRespectsThrottleAndDeliversOnceWindowPasses() {
        UUID player = UUID.randomUUID();
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 1000L, 1000, 100));
        assertFalse(AmbientMessages.recordGuardAggro(player, CAPTIVE, 1050L, 1050, 100));
        assertTrue(AmbientMessages.recordGuardAggro(player, CAPTIVE, 1100L, 1100, 100));
        assertFalse(AmbientMessages.recordGuardAggro(player, CAPTIVE, 1300L, 1300, 100));
    }

    @Test
    void suppressesRepeatsEvenWhenThrottleWindowIsZero() {
        UUID player = UUID.randomUUID();
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 1000L, 1000, 0));
        assertFalse(AmbientMessages.recordGuardAggro(player, WANTED, 1010L, 1010, 0));
        assertFalse(AmbientMessages.recordGuardAggro(player, WANTED, 1500L, 1500, 0));
    }

    @Test
    void playersAreTrackedIndependentlyAndClearRuntimeResetsAll() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertTrue(AmbientMessages.recordGuardAggro(first, WANTED, 1000L, 1000, 100));
        assertTrue(AmbientMessages.recordGuardAggro(second, WANTED, 1000L, 1000, 100));
        assertFalse(AmbientMessages.recordGuardAggro(first, WANTED, 1200L, 1200, 100));
        assertFalse(AmbientMessages.recordGuardAggro(second, WANTED, 1200L, 1200, 100));

        AmbientMessages.clearRuntime();

        assertTrue(AmbientMessages.recordGuardAggro(first, WANTED, 1300L, 1300, 100));
        assertTrue(AmbientMessages.recordGuardAggro(second, WANTED, 1300L, 1300, 100));
    }

    @Test
    void backwardClockDoesNotSuppressForever() {
        UUID player = UUID.randomUUID();
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 5000L, 1000, 100));
        assertTrue(AmbientMessages.recordGuardAggro(player, WANTED, 100L, 1100, 100));
    }
}
