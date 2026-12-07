package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.enforcement.ArrestPhase;
import dev.otectus.mcacrime.enforcement.ArrestReconcile;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression suite for 0.9.4 physical jail escape & recapture placement invariants:
 * - Split booking rejection (booking at Cell A vs generated Cell B or wrong dimension)
 * - Final placed interior bounds & full 0.6x1.8 collision box enclosure
 * - Permanent cell radius=1 vertical/horizontal clamping (no roof landing)
 * - Escaped & mid-handoff login reconciliation
 * - Adjacent temporary cell exclusion buffer
 */
final class EscapeRecapturePlacementTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.tryParse("minecraft:overworld");
    private static final ResourceLocation NETHER = ResourceLocation.tryParse("minecraft:the_nether");

    @Test
    void rejectsHoldingCellAtSiteBWhenBookingPointsToCellAOrOtherDim() {
        UUID prisoner = UUID.randomUUID();
        UUID sentenceId = UUID.randomUUID();
        BlockPos cellAFloor = new BlockPos(0, 100, 0);
        BlockPos cellBFloor = new BlockPos(80, 100, 0);

        HoldingCell cellA = new HoldingCell(prisoner, sentenceId, cellAFloor, OVERWORLD,
                CellBlueprint.RADIUS, 100L, Map.of(), Map.of());
        HoldingCell cellB = new HoldingCell(prisoner, sentenceId, cellBFloor, OVERWORLD,
                CellBlueprint.RADIUS, 200L, Map.of(), Map.of());

        assertTrue(cellA.matchesAnchor(cellA.toAnchor().pos(), OVERWORLD));
        assertFalse(cellB.matchesAnchor(cellA.toAnchor().pos(), OVERWORLD),
                "Cell B at capture site must never match a JailState anchor still pointing at Cell A");
        assertFalse(cellB.matchesAnchor(cellB.toAnchor().pos(), NETHER),
                "Cell in Overworld must never match a Nether JailState dimension");
        assertFalse(cellB.matchesAnchor(null, OVERWORLD));
        assertFalse(cellB.matchesAnchor(cellB.toAnchor().pos(), null));
    }

    @Test
    void rejectsStandsJustOutsideInteriorBoundsAndValidatesFullBodyBox() {
        BlockPos anchor = new BlockPos(12, 100, -4);
        AABB interior = CellBlueprint.interiorBounds(anchor);

        // Center and corner floor stands inside the 3x3x3 interior strictly enclose a 0.6x1.8 player.
        assertTrue(SafeCustodyDestination.enclosedIn(interior, SafeCustodyDestination.standingBox(anchor)));
        assertTrue(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(anchor)));
        BlockPos innerCorner = anchor.offset(1, 0, -1);
        assertTrue(SafeCustodyDestination.enclosedIn(interior, SafeCustodyDestination.standingBox(innerCorner)));
        assertTrue(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(innerCorner)));

        // Stepping 1 block onto the wall/doorway ring or through the ceiling/floor fails interior bounds.
        assertFalse(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(anchor.offset(2, 0, 0))));
        assertFalse(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(anchor.offset(-2, 0, 0))));
        assertFalse(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(anchor.above(2))));
        assertFalse(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(anchor.below())));

        // Box straddling the East wall by 0.25 blocks is caught even though block pos looks close.
        AABB straddlingWall = new AABB(13.6, 100.0, -4.3, 14.2, 101.8, -3.7);
        assertFalse(CellBlueprint.enclosesBody(anchor, straddlingWall));
    }

    @Test
    void resolveInteriorShiftsToUnoccupiedOrTerrainSteppedInteriorStandNeverOutsideCell() {
        BlockPos anchor = new BlockPos(50, 100, 10);

        // Scenario A: Center occupied -> picks interior neighbor, ignores safe spots outside the 3x3 interior.
        Set<BlockPos> occupiedCenterValidCorner = Set.of(anchor.offset(1, 0, 1), anchor.offset(4, 0, 0));
        SafeCustodyDestination.BlockProbe probeA = (check, pos) -> switch (check) {
            case LOADED, IN_BORDER, SAFE -> true;
            case PASSABLE -> pos.getY() >= 100;
            case SUPPORTED -> occupiedCenterValidCorner.contains(pos);
            case UNOCCUPIED -> !pos.equals(anchor);
        };
        Optional<BlockPos> chosenA = SafeCustodyDestination.resolveInterior(probeA, anchor,
                CellBlueprint.INTERIOR_RADIUS, CellBlueprint.INTERIOR_HEIGHT);
        assertEquals(Optional.of(anchor.offset(1, 0, 1)), chosenA);
        assertTrue(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(chosenA.orElseThrow())));

        // Scenario B: Sloped interior floor where only dy=+1 stand inside the 3-high interior is supported;
        // headroom ends at y+3, so dy=+1 fits (y+1 .. y+2.8 <= y+3.0), while dy=+2 (roof!) is rejected.
        BlockPos stepInside = anchor.offset(0, 1, 1);
        BlockPos onRoof = anchor.offset(0, 2, 0);
        SafeCustodyDestination.BlockProbe probeB = (check, pos) -> switch (check) {
            case LOADED, IN_BORDER, SAFE, UNOCCUPIED -> true;
            case PASSABLE -> pos.equals(stepInside) || pos.equals(stepInside.above())
                    || pos.equals(onRoof) || pos.equals(onRoof.above());
            case SUPPORTED -> pos.equals(stepInside) || pos.equals(onRoof);
        };
        Optional<BlockPos> chosenB = SafeCustodyDestination.resolveInterior(probeB, anchor,
                CellBlueprint.INTERIOR_RADIUS, CellBlueprint.INTERIOR_HEIGHT);
        assertEquals(Optional.of(stepInside), chosenB);
        assertTrue(CellBlueprint.enclosesBody(anchor, SafeCustodyDestination.standingBox(chosenB.orElseThrow())));

        // Scenario C: Only roof (dy=+2) is passable/supported -> must return empty rather than placing on roof.
        SafeCustodyDestination.BlockProbe onlyRoof = (check, pos) -> switch (check) {
            case LOADED, IN_BORDER, SAFE, UNOCCUPIED -> true;
            case PASSABLE -> pos.getY() >= anchor.getY() + 2;
            case SUPPORTED -> pos.equals(onRoof);
        };
        assertEquals(Optional.empty(), SafeCustodyDestination.resolveInterior(onlyRoof, anchor,
                CellBlueprint.INTERIOR_RADIUS, CellBlueprint.INTERIOR_HEIGHT));
    }

    @Test
    void permanentSlotRadiusOneClampsVerticalSearchAndRejectsRoofLanding() {
        BlockPos slotStand = new BlockPos(10, 100, 0);
        BlockPos roofAbove = slotStand.above(2);
        BlockPos outsideRing = slotStand.offset(2, 0, 0);

        // Old Math.max(2, radius) logic would jump +2 up onto the permanent jail roof or 2 blocks outside walls.
        SafeCustodyDestination.BlockProbe roofOnlyProbe = (check, pos) -> switch (check) {
            case LOADED, IN_BORDER, SAFE, UNOCCUPIED -> true;
            case PASSABLE -> pos.getY() >= 102 || pos.equals(outsideRing) || pos.equals(outsideRing.above());
            case SUPPORTED -> pos.equals(roofAbove) || pos.equals(outsideRing);
        };
        assertEquals(Optional.empty(),
                SafeCustodyDestination.resolveWithinRegion(roofOnlyProbe, slotStand, 1, slotStand));

        // Adjacent safe floor tile within radius=1 still resolves.
        BlockPos besideBunk = slotStand.west();
        SafeCustodyDestination.BlockProbe insideSlotProbe = (check, pos) -> switch (check) {
            case LOADED, IN_BORDER, SAFE, UNOCCUPIED -> true;
            case PASSABLE -> pos.equals(besideBunk) || pos.equals(besideBunk.above());
            case SUPPORTED -> pos.equals(besideBunk);
        };
        assertEquals(Optional.of(besideBunk),
                SafeCustodyDestination.resolveWithinRegion(insideSlotProbe, slotStand, 1, slotStand));
    }

    @Test
    void loginReconciliationHandlesBetweenEscapeAndMidHandoffWithoutFalselyMarkingJailed() {
        // Escaped prisoner has JailService.isJailed == true AND sentencePaused == true, so serving == false.
        // Between escape and recapture with stale JAILED phase: clears stale phase without erasing JailState.
        assertEquals(ArrestReconcile.Outcome.CLEAR,
                ArrestReconcile.decide(ArrestPhase.JAILED, false, false, false, false, false));

        // Escaped prisoner logged out MID-ESCORT toward generated Cell B: resumes escort when guard & cell exist.
        assertEquals(ArrestReconcile.Outcome.RESUME_ESCORT,
                ArrestReconcile.decide(ArrestPhase.ESCORTING, false, true, true, true, false));

        // Escaped prisoner logged out MID-ESCORT and guard vanished -> completes into resolved Cell B.
        assertEquals(ArrestReconcile.Outcome.COMPLETE_NOW,
                ArrestReconcile.decide(ArrestPhase.ESCORTING, false, true, true, false, false));

        // Escaped prisoner logged out MID-ESCORT and destination vanished -> enters RECOVERY cleanly.
        assertEquals(ArrestReconcile.Outcome.RECOVER,
                ArrestReconcile.decide(ArrestPhase.ESCORTING, false, true, false, false, false));
    }

    @Test
    void adjacentTemporaryCellsKeepOneBlockFootprintBuffer() {
        BlockPos cellA = new BlockPos(0, 100, 0);
        BlockPos tooClose = new BlockPos(5, 100, 0); // walls touch cleanly at x=2/3 -> zero gap
        BlockPos clearSite = new BlockPos(7, 100, 0);

        AABB bufferedA = CellBlueprint.bounds(cellA).inflate(1.0D, 0.0D, 1.0D);
        assertTrue(bufferedA.intersects(CellBlueprint.bounds(tooClose)));
        assertFalse(bufferedA.intersects(CellBlueprint.bounds(clearSite)));

        // Physical breakout marks escaped and never snaps back into previous cell coordinates afterward.
        assertEquals(JailConfine.Outside.ESCAPE, JailConfine.outside(JailContainmentMode.PHYSICAL, false, false));
        assertEquals(JailConfine.Outside.ALREADY_OUT, JailConfine.outside(JailContainmentMode.PHYSICAL, false, true));
    }
}
