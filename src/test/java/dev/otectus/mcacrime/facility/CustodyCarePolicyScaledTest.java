package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.TownsteadNeedReading;
import dev.otectus.mcacrime.compat.TownsteadNeedsView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Custody care against Townstead 0.8.0's scaled needs: disabled needs decide nothing, Townstead's own
 * crisis band decides "critical", and heat or cold is answered with shelter rather than food.
 */
class CustodyCarePolicyScaledTest {

    private static TownsteadNeedReading reading(String id, int value, int max, int neutral, boolean crisis,
                                                boolean enabled) {
        return new TownsteadNeedReading(id, value, 0, max, neutral, "", crisis, enabled);
    }

    private static TownsteadNeedsView needs(TownsteadNeedReading... readings) {
        return new TownsteadNeedsView(true, 0, 0f, 0f, 0, 0, 0f, 0, false, false,
                TownsteadNeedsView.levelsOf(List.of(readings)), true, TownsteadNeedsView.NO_TEMPERATURE, 0, false);
    }

    private static final List<CustodyCarePolicy.Supply> WATER_ONLY = List.of(new CustodyCarePolicy.Supply(0, false, true));
    private static final List<CustodyCarePolicy.Supply> BREAD = List.of(new CustodyCarePolicy.Supply(0, true, false));

    @Test
    void disabledThirstNeverPutsAPrisonerIntoRecovery() {
        TownsteadNeedsView view = needs(
                reading(TownsteadNeedReading.HUNGER, 90, 100, 80, false, true),
                reading(TownsteadNeedReading.THIRST, 0, 20, 16, true, false)); // crisis number, system off
        var decision = CustodyCarePolicy.decide(view, List.of(), true, null);
        assertEquals(CustodyCarePolicy.Action.OK, decision.action(), decision.reason());
    }

    @Test
    void townsteadsCrisisBandDecidesCriticalOnItsOwnScale() {
        TownsteadNeedsView starving = needs(reading(TownsteadNeedReading.HUNGER, 10, 100, 80, true, true));
        assertEquals(CustodyCarePolicy.Action.CUSTODY_RECOVERY,
                CustodyCarePolicy.decide(starving, WATER_ONLY, true, null).action(),
                "water does not feed a starving prisoner");
        assertEquals(CustodyCarePolicy.Action.FEED, CustodyCarePolicy.decide(starving, BREAD, true, null).action());
    }

    @Test
    void aLowButNotCriticalReadingIsOfferedAMealOnItsOwnScale() {
        TownsteadNeedsView peckish = needs(reading(TownsteadNeedReading.HUNGER, 40, 100, 80, false, true));
        assertEquals(CustodyCarePolicy.Action.FEED, CustodyCarePolicy.decide(peckish, BREAD, true, null).action());
        TownsteadNeedsView fed = needs(reading(TownsteadNeedReading.HUNGER, 70, 100, 80, false, true));
        assertEquals(CustodyCarePolicy.Action.OK, CustodyCarePolicy.decide(fed, BREAD, true, null).action());
    }

    @Test
    void coldAndHeatAskForShelterNotFood() {
        TownsteadNeedsView cold = needs(reading(TownsteadNeedReading.TEMPERATURE, 300, 600, 370, true, true));
        var coldDecision = CustodyCarePolicy.decide(cold, BREAD, true, null);
        assertEquals(CustodyCarePolicy.Action.CUSTODY_RECOVERY, coldDecision.action());
        assertTrue(coldDecision.reason().contains("warm shelter"), coldDecision.reason());
        TownsteadNeedsView hot = needs(reading(TownsteadNeedReading.TEMPERATURE, 430, 600, 370, true, true));
        assertTrue(CustodyCarePolicy.decide(hot, BREAD, true, null).reason().contains("cooler shelter"));
    }

    @Test
    void aTemperatureSystemThatIsOffDecidesNothing() {
        TownsteadNeedsView off = needs(reading(TownsteadNeedReading.TEMPERATURE, 300, 600, 370, true, false));
        assertEquals(CustodyCarePolicy.Action.OK, CustodyCarePolicy.decide(off, List.of(), true, null).action());
    }

    @Test
    void theLegacyShapeKeepsItsFixedThresholds() {
        TownsteadNeedsView legacy = new TownsteadNeedsView(true, 10, 0f, 0f, 20, 20, 0f, 0, false, false);
        assertEquals(CustodyCarePolicy.Action.CUSTODY_RECOVERY,
                CustodyCarePolicy.decide(legacy, List.of(), true, null).action());
        assertEquals(Map.of(), legacy.levels());
    }
}
