package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadInvalidation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Facility revalidation against Townstead 0.8.0's v1 building record, which carries geometry, tier and
 * completion but no revision: an explicitly limited signature check, an honest "unverified" for anything
 * it cannot show, and never a deletion from an empty answer.
 */
class TownsteadFacilitySignatureTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static TownsteadBuildingView v1(int id, String type, int tier, int maxX, boolean complete) {
        return new TownsteadBuildingView(id, 3, type, 40, 5, 64, 5, 0, 60, 0, maxX, 70, 10, "",
                TownsteadBuildingView.UNKNOWN_REVISION, type.replaceAll("_l\\d+$", ""), tier, complete,
                TownsteadBuildingView.SOURCE_V1);
    }

    private static TownsteadBuildingRef signedRef(TownsteadBuildingView building) {
        return TownsteadBuildingRef.of(OVERWORLD, building);
    }

    @Test
    void anUnchangedBuildingIsValidByItsSignature() {
        TownsteadBuildingView jail = v1(7, "guardhouse", 1, 10, true);
        var validation = CrimeFacilityService.validate(signedRef(jail), List.of(jail), true, true);
        assertEquals(CrimeFacilityService.Status.VALID, validation.status());
        assertTrue(validation.reason().contains("signature"), validation.reason());
        assertEquals(TownsteadBuildingRef.UNKNOWN_REVISION, validation.currentRevision(),
                "no revision is fabricated from a signature");
    }

    @Test
    void aChangedTierOrFootprintIsStaleNotValid() {
        TownsteadBuildingRef ref = signedRef(v1(7, "guardhouse", 1, 10, true));
        var retiered = CrimeFacilityService.validate(ref, List.of(v1(7, "guardhouse_l2", 2, 10, true)), true, true);
        assertEquals(CrimeFacilityService.Status.STALE, retiered.status());
        var moved = CrimeFacilityService.validate(ref, List.of(v1(7, "guardhouse", 1, 14, true)), true, true);
        assertEquals(CrimeFacilityService.Status.STALE, moved.status());
        assertFalse(moved.usable());
    }

    @Test
    void anIncompleteBuildingIsNotUsable() {
        TownsteadBuildingView jail = v1(7, "guardhouse", 1, 10, true);
        var validation = CrimeFacilityService.validate(signedRef(jail), List.of(v1(7, "guardhouse", 1, 10, false)),
                true, true);
        assertEquals(CrimeFacilityService.Status.STALE, validation.status());
    }

    @Test
    void aReusedIdIsStaleEvenWhenTheNewBuildingLooksTheSame() {
        TownsteadBuildingView jail = v1(7, "guardhouse", 1, 10, true);
        var reused = new TownsteadInvalidation.Lifecycle("established", 100L, true);
        var validation = CrimeFacilityService.validate(signedRef(jail), List.of(jail), true, true, reused);
        assertEquals(CrimeFacilityService.Status.STALE, validation.status(),
                "an id Townstead removed and established again may name a different building");
    }

    @Test
    void aReportedRemovalIsMissingButAnEmptyAnswerIsOnlyUnverified() {
        TownsteadBuildingRef ref = signedRef(v1(7, "guardhouse", 1, 10, true));
        var removed = new TownsteadInvalidation.Lifecycle("removed", 100L, false);
        assertEquals(CrimeFacilityService.Status.MISSING,
                CrimeFacilityService.validate(ref, List.of(), true, true, removed).status());
        var empty = CrimeFacilityService.validate(ref, List.of(), true, true, null);
        assertEquals(CrimeFacilityService.Status.UNVERIFIED, empty.status(),
                "Townstead turns failures into empty results; an empty answer is not proof of demolition");
        assertTrue(empty.usable());
    }

    @Test
    void aReferenceFromBeforeSignaturesIsUnverifiedAndStampedNotStale() {
        // A 0.7.x reference: overlay revision recorded, no source, no signature.
        TownsteadBuildingRef legacy = new TownsteadBuildingRef(OVERWORLD, 3, 7, 12);
        TownsteadBuildingView jail = v1(7, "guardhouse", 1, 10, true);
        var validation = CrimeFacilityService.validate(legacy, List.of(jail), true, true);
        assertEquals(CrimeFacilityService.Status.UNVERIFIED, validation.status());
        assertEquals(jail.signature(), validation.currentSignature(), "the arrival re-stamps it with this");
        TownsteadBuildingRef stamped = legacy.signedAs(validation.currentSignature(), validation.currentSource());
        assertTrue(stamped.signed());
        assertEquals(CrimeFacilityService.Status.VALID,
                CrimeFacilityService.validate(stamped, List.of(jail), true, true).status());
    }

    @Test
    void sourceAndSignatureSurviveASaveAndAPreSignatureTagStillLoads() {
        TownsteadBuildingRef ref = signedRef(v1(7, "guardhouse", 1, 10, true));
        assertEquals(ref, TownsteadBuildingRef.load(ref.save()));
        CompoundTag old = new CompoundTag();
        old.putString("dim", "minecraft:overworld");
        old.putInt("village", 3);
        old.putInt("building", 7);
        old.putInt("revision", 12);
        TownsteadBuildingRef loaded = TownsteadBuildingRef.load(old);
        assertEquals(12, loaded.observedRevision());
        assertFalse(loaded.signed());
        assertEquals("", loaded.source());
    }
}
