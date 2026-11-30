package dev.otectus.mcacrime.compat;

import org.junit.jupiter.api.Test;

import static dev.otectus.mcacrime.compat.TownsteadChronicleRouting.Family;
import static dev.otectus.mcacrime.compat.TownsteadChronicleRouting.Publisher;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The routing table: one publisher per consequence, decided by what is negotiated rather than by which
 * mods are present. The three configurations the spec names are Crime alone, Crime with Reputation
 * delivering, and Reputation installed with that delivery off.
 */
class TownsteadChronicleRoutingTest {

    private static TownsteadChronicleRouting.Facts facts(boolean reputationInstalled, boolean delivery,
                                                        boolean crimeSwitch) {
        return new TownsteadChronicleRouting.Facts(true, reputationInstalled, delivery, crimeSwitch, true, true);
    }

    @Test
    void crimeAloneLeavesPlayerDeedsToTownsteadsOwnBridge() {
        var route = TownsteadChronicleRouting.route(Family.PLAYER_DEED, facts(false, false, true));
        assertEquals(Publisher.TOWNSTEAD_FROM_CRIME_EVENT, route.publisher());
    }

    @Test
    void reputationDeliveringMeansTownsteadReadsReputation() {
        var route = TownsteadChronicleRouting.route(Family.PLAYER_DEED, facts(true, true, true));
        assertEquals(Publisher.TOWNSTEAD_FROM_REPUTATION, route.publisher());
    }

    @Test
    void reputationInstalledWithoutDeliveryIsAGapCrimeFillsOnlyWhenAsked() {
        assertEquals(Publisher.CRIME_EMIT,
                TownsteadChronicleRouting.route(Family.PLAYER_DEED, facts(true, false, true)).publisher());
        var off = TownsteadChronicleRouting.route(Family.PLAYER_DEED, facts(true, false, false));
        assertEquals(Publisher.NONE, off.publisher());
        assertTrue(off.reason().startsWith("GAP"), "an unfilled gap is named as one: " + off.reason());
    }

    @Test
    void consequencesTownsteadAlreadyPublishesAreNeverPublishedTwice() {
        for (Family family : new Family[] {Family.NPC_DEED, Family.REPORT, Family.CUSTODY, Family.FINE,
                Family.WARRANT}) {
            for (boolean reputation : new boolean[] {false, true}) {
                assertEquals(Publisher.TOWNSTEAD_FROM_CRIME_EVENT,
                        TownsteadChronicleRouting.route(family, facts(reputation, reputation, true)).publisher(),
                        family + " belongs to Townstead's bridge whatever MCA: Crime is configured to do");
            }
        }
    }

    @Test
    void crimeOnlyConsequencesNeedTheSwitchTheCapabilityAndTheWorldSystem() {
        assertEquals(Publisher.CRIME_EMIT,
                TownsteadChronicleRouting.route(Family.RESTITUTION, facts(false, false, true)).publisher());
        assertEquals(Publisher.NONE,
                TownsteadChronicleRouting.route(Family.RESTITUTION, facts(false, false, false)).publisher());
        var noCapability = new TownsteadChronicleRouting.Facts(true, false, false, true, false, true);
        assertEquals(Publisher.NONE, TownsteadChronicleRouting.route(Family.CIVIC_SERVICE, noCapability).publisher());
        var systemOff = new TownsteadChronicleRouting.Facts(true, false, false, true, true, false);
        assertEquals(Publisher.NONE, TownsteadChronicleRouting.route(Family.FACILITY_RECOVERY, systemOff).publisher());
    }
}
