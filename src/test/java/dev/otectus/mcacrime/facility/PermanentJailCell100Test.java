package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Package-local regression tests for {@link PermanentJail.Slot} interior bounds serialization,
 * thin-bar containment margins, and {@link CellInteriorScanner#discoverCellInterior} BFS flood-fill scanning.
 */
class PermanentJailCell100Test {

    @Test
    void slotNbtRoundTripsLegacyAndNormalizedBoundsAndScalesAnchorRadius() {
        BlockPos stand = new BlockPos(2, 64, 6);
        BlockPos door = new BlockPos(2, 64, 5);

        PermanentJail.Slot legacy = new PermanentJail.Slot(0, stand, door, true);
        assertFalse(legacy.hasBounds());
        assertEquals(2, legacy.anchorRadius());
        PermanentJail.Slot reloadedLegacy = PermanentJail.Slot.load(legacy.save());
        assertFalse(reloadedLegacy.hasBounds());
        assertEquals(stand, reloadedLegacy.stand());
        assertEquals(door, reloadedLegacy.door());
        assertTrue(reloadedLegacy.valid());

        // Deliberately pass inverted min/max corners; constructor must normalize them
        BlockPos rawA = new BlockPos(4, 66, 9);
        BlockPos rawB = new BlockPos(1, 64, 6);
        PermanentJail.Slot bounded = new PermanentJail.Slot(1, stand, door, true, rawA, rawB);
        assertTrue(bounded.hasBounds());
        assertEquals(rawB, bounded.min());
        assertEquals(rawA, bounded.max());
        assertTrue(bounded.anchorRadius() >= 2, "4x3x4 bounded slot should yield dynamic anchorRadius >= 2");

        CompoundTag saved = bounded.save();
        PermanentJail.Slot reloaded = PermanentJail.Slot.load(saved);
        assertTrue(reloaded.hasBounds());
        assertEquals(rawB, reloaded.min());
        assertEquals(rawA, reloaded.max());
        assertEquals(stand, reloaded.stand());
        assertEquals(door, reloaded.door());
        assertTrue(reloaded.valid());
    }

    @Test
    void slotContainmentAllowsFullCellRoamBunkAndThinBarPressWhileRejectingOutside() {
        BlockPos min = new BlockPos(1, 64, 6);
        BlockPos max = new BlockPos(4, 66, 9);
        BlockPos stand = new BlockPos(2, 64, 6);
        BlockPos door = new BlockPos(2, 64, 5);
        PermanentJail.Slot slot = new PermanentJail.Slot(0, stand, door, true, min, max);

        // Full interior roaming including far corner, upper bunk surface, and high jump
        assertTrue(slot.containsPosition(new Vec3(4.5, 64.0, 9.5)));
        assertTrue(slot.containsPosition(new Vec3(1.5, 65.56, 9.5)));
        assertTrue(slot.containsPosition(new Vec3(2.5, 66.2, 7.5)));

        // Pressing flush against closed z=5 thin bars (box minZ=6.0 -> allowed down to 5.55)
        assertTrue(slot.containsPosition(new Vec3(2.5, 64.0, 5.8625)));

        // Outside the bars in the corridor (z=5.1375 and z=4.5), outside side wall (x=5.5), adjacent cell, roof
        assertFalse(slot.containsPosition(new Vec3(2.5, 64.0, 5.1375)));
        assertFalse(slot.containsPosition(new Vec3(2.5, 64.0, 4.5)));
        assertFalse(slot.containsPosition(new Vec3(5.5, 64.0, 7.5)));
        assertFalse(slot.containsPosition(new Vec3(6.5, 64.0, 7.5)));
        assertFalse(slot.containsPosition(new Vec3(2.5, 67.5, 7.5)));

        // Structural shell covers 1-block perimeter wall/floor/ceiling around [1,64,6]..[4,66,9]
        assertTrue(slot.containsShell(door));
        assertTrue(slot.containsShell(new BlockPos(0, 64, 6)));
        assertTrue(slot.containsShell(new BlockPos(3, 67, 8)));
        assertFalse(slot.containsShell(new BlockPos(2, 64, 4)));
        assertFalse(slot.containsShell(new BlockPos(6, 64, 7)));
    }

    @Test
    void discoverCellInteriorFloodFillsRoomStopsAtDoorAndNeverCrossesWalls() {
        // Two 4x4x3 cells separated by x=5 solid wall:
        // Cell 0 interior: [1,64,6]..[4,66,9], door at [2,64,5], bunk at [1,64,9]..[2,64,9]
        // Cell 1 interior: [6,64,6]..[9,66,9], door at [7,64,5], bunk at [8,64,9]..[9,64,9]
        Set<BlockPos> passableFloor = new HashSet<>();
        Set<BlockPos> ceilingClear = new HashSet<>();
        for (int z = 6; z <= 9; z++) {
            for (int x : new int[]{1, 2, 3, 4, 6, 7, 8, 9}) {
                passableFloor.add(new BlockPos(x, 64, z));
                ceilingClear.add(new BlockPos(x, 66, z));
            }
        }
        // Corridor in front of cells must NEVER be included in discovered cell min/max
        for (int x = 1; x <= 9; x++) {
            passableFloor.add(new BlockPos(x, 64, 4));
            ceilingClear.add(new BlockPos(x, 66, 4));
        }

        BlockPos door0 = new BlockPos(2, 64, 5);
        BlockPos door1 = new BlockPos(7, 64, 5);
        Set<BlockPos> doors = Set.of(door0, door1);

        CellInteriorScanner.Probe probe = (kind, pos) -> switch (kind) {
            case PASSABLE_FLOOR -> passableFloor.contains(pos);
            case CEILING_CLEAR -> ceilingClear.contains(pos);
            case PRISON_DOOR -> doors.contains(pos);
        };

        BlockPos scanMin = new BlockPos(0, 64, 0);
        BlockPos scanMax = new BlockPos(10, 66, 10);
        BlockPos bunk0Foot = new BlockPos(1, 64, 9);
        BlockPos bunk0Head = new BlockPos(2, 64, 9);

        Optional<CellInteriorScanner.DiscoveredCell> cell0 = CellInteriorScanner.discoverCellInterior(
                probe, scanMin, scanMax, bunk0Foot, bunk0Head);
        assertTrue(cell0.isPresent(), "Expected BFS to discover spacious 4x4 cell interior");
        assertEquals(door0, cell0.get().door());
        assertEquals(new BlockPos(1, 64, 6), cell0.get().min());
        assertEquals(new BlockPos(4, 66, 9), cell0.get().max());
        assertNotEquals(door0, cell0.get().stand());
        assertTrue(passableFloor.contains(cell0.get().stand()));

        // Negative case: Cell 0 has NO door on its own room wall, only door1 behind solid x=5 wall -> empty
        CellInteriorScanner.Probe onlyDoor1Probe = (kind, pos) -> switch (kind) {
            case PASSABLE_FLOOR -> passableFloor.contains(pos);
            case CEILING_CLEAR -> ceilingClear.contains(pos);
            case PRISON_DOOR -> pos.equals(door1);
        };
        assertEquals(Optional.empty(), CellInteriorScanner.discoverCellInterior(
                onlyDoor1Probe, scanMin, scanMax, bunk0Foot, bunk0Head));
    }
}
