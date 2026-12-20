package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.mca.McaHandles.BuildingView;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** How a jail follows the rooms MCA draws, without a world. */
class PrisonBlueprintTest {
    private static final ResourceLocation DIM = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static BlockPos at(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    private static BuildingView prison(int id, int x0, int x1, int structure) {
        return new BuildingView(id, "prison", at(x0, 64, 0), at(x1, 67, 5), structure);
    }

    private static PermanentJail.Slot slot(int index, int x) {
        return new PermanentJail.Slot(index, at(x, 64, 1), at(x, 64, 4), true, at(x, 64, 1), at(x + 1, 66, 3),
                at(x + 1, 64, 2));
    }

    private static PermanentJail jail(BlockPos min, BlockPos max, PermanentJail.Slot... slots) {
        return new PermanentJail(UUID.randomUUID(), DIM, 3, PermanentJail.Origin.MCA_PRISON, min, max, at(0, 64, 9),
                List.of(slots), 0, PermanentJail.State.ACTIVE, "jail", 0, List.of(), "", "", "", false, false);
    }

    private static PermanentJailStore store() {
        return new PermanentJailStore(() -> true, () -> {});
    }

    @Test
    void buildingsThatShareOneWallDoNotConflict() {
        assertFalse(JailBounds.conflicts(at(0, 0, 0), at(5, 3, 5), at(5, 0, 0), at(9, 3, 5)));
        assertTrue(JailBounds.conflicts(at(0, 0, 0), at(5, 3, 5), at(4, 0, 0), at(9, 3, 5)));
        assertTrue(JailBounds.conflicts(at(0, 0, 0), at(5, 3, 5), at(1, 1, 1), at(2, 2, 2)));
        assertTrue(JailBounds.adjacent(at(0, 0, 0), at(3, 3, 3), at(5, 0, 0), at(8, 3, 3)), "one wall between floors");
        assertFalse(JailBounds.adjacent(at(0, 0, 0), at(3, 3, 3), at(6, 0, 0), at(8, 3, 3)));
    }

    @Test
    void roomsOfOneStructureOrOneWallApartAreOneFacility() {
        var linked = PrisonRooms.facilities(List.of(prison(4, 20, 23, 9), prison(2, 0, 3, 9), prison(7, 60, 63, -1)));
        assertEquals(2, linked.size());
        assertEquals(List.of(2, 4), linked.get(0).stream().map(PrisonRooms.Room::id).toList());
        var walled = PrisonRooms.facilities(List.of(prison(1, 0, 3, -1), prison(2, 5, 8, -1), prison(3, 10, 13, -1)));
        assertEquals(1, walled.size());
        assertEquals(3, walled.get(0).size());
        var other = new BuildingView(5, "library", at(5, 64, 0), at(8, 67, 5));
        assertEquals(List.of(1), PrisonRooms.facilities(List.of(prison(1, 0, 3, -1), other)).get(0).stream()
                .map(PrisonRooms.Room::id).toList());
    }

    @Test
    void aMovedCellKeepsItsNumberAndAHeldOneStaysOnTheBooks() {
        var first = slot(0, 0);
        var second = slot(1, 10).withDisabled(true);
        var third = slot(2, 20);
        var widened = new PermanentJail.Slot(0, at(11, 64, 1), second.door(), true, at(9, 64, 1), at(11, 66, 3), second.bed());
        var fresh = slot(1, 40);
        var next = JailRescan.adapt(List.of(first, second, third), List.of(widened, fresh), Set.of(2)).orElseThrow();
        assertEquals(Set.of(1, 2, 3), next.stream().map(PermanentJail.Slot::index)
                .collect(java.util.stream.Collectors.toSet()), "a dropped number is not handed to another cell");
        var moved = next.stream().filter(s -> s.index() == 1).findFirst().orElseThrow();
        assertTrue(moved.disabled(), "a closed cell stays closed");
        assertEquals(second.stand(), moved.stand(), "the anchor does not move while it is still inside the cell");
        assertFalse(next.stream().filter(s -> s.index() == 2).findFirst().orElseThrow().valid(), "held but gone");
        assertTrue(next.stream().noneMatch(s -> first.bed().equals(s.bed())), "empty and gone");
        assertTrue(JailRescan.adapt(List.of(first), List.of(), Set.of()).isEmpty(), "a jail never loses its last cell silently");
    }

    @Test
    void redrawingKeepsHeldCellsAndClearsTheReview() {
        var store = store();
        var jail = jail(at(0, 64, 0), at(30, 67, 5), slot(0, 0), slot(1, 10));
        var room = new PrisonRooms.Room(4, jail.min(), jail.max());
        assertTrue(store.registerRooms(jail, List.of(room), 5));
        assertTrue(store.claim(new CellOccupancy(jail.id(), 1, UUID.randomUUID(), null, true, 0, 0), 1));
        assertTrue(store.setReview(jail.id(), PermanentJailStore.Review.CHANGED));
        var grown = List.of(room, new PrisonRooms.Room(5, at(32, 64, 0), at(40, 67, 5)));
        var dropped = jail.withLayout(jail.min(), at(40, 67, 5), jail.entrance(), List.of(slot(0, 0)));
        assertFalse(store.redraw(jail, dropped, grown, 9), "an occupied cell cannot be dropped");
        assertEquals(jail, store.jail(jail.id()));
        var next = jail.withLayout(jail.min(), at(40, 67, 5), jail.entrance(), List.of(slot(0, 0), slot(1, 10), slot(2, 34)));
        assertTrue(store.redraw(jail, next, grown, 9));
        assertNull(store.review(jail.id()));
        assertFalse(store.redraw(jail, next, grown, 9), "a stale preview does nothing");

        assertTrue(store.setReview(jail.id(), PermanentJailStore.Review.REPURPOSED));
        assertFalse(store.admitting(store.jail(jail.id())), "a repurposed building takes nobody new");
        var root = new CompoundTag();
        store.save(root);
        var copy = store();
        copy.load(root, (kind, tag) -> fail(kind));
        assertEquals(next, copy.jail(jail.id()));
        assertEquals(grown, copy.rooms(next));
        assertEquals(PermanentJailStore.Review.REPURPOSED, copy.review(jail.id()));
        assertNotNull(copy.at(jail.id(), 1, 10));
    }

    @Test
    void anEditIsClassifiedBeforeAnythingChanges() {
        var store = store();
        var jail = jail(at(0, 64, 0), at(8, 67, 5), slot(0, 0), slot(1, 5));
        assertTrue(store.registerRooms(jail, List.of(new PrisonRooms.Room(1, at(0, 64, 0), at(3, 67, 5)),
                new PrisonRooms.Room(2, at(5, 64, 0), at(8, 67, 5))), 0));
        assertEquals(PrisonWatch.Change.SAME, PrisonWatch.compare(store, jail, List.of(prison(1, 0, 3, -1), prison(2, 5, 8, -1))));
        assertEquals(PrisonWatch.Change.RENUMBERED, PrisonWatch.compare(store, jail, List.of(prison(8, 0, 3, -1), prison(9, 5, 8, -1))));
        assertEquals(PrisonWatch.Change.REDRAWN, PrisonWatch.compare(store, jail,
                List.of(prison(1, 0, 3, -1), prison(2, 5, 8, -1), prison(3, 10, 13, -1))), "a cell was added");
        assertEquals(PrisonWatch.Change.REDRAWN, PrisonWatch.compare(store, jail, List.of(prison(1, 0, 3, -1))));
        assertEquals(PrisonWatch.Change.REMOVED, PrisonWatch.compare(store, jail, List.of(prison(6, 40, 44, -1))));
        assertEquals(PrisonWatch.Change.REPURPOSED, PrisonWatch.compare(store, jail, List.of(
                new BuildingView(1, "library", at(0, 64, 0), at(3, 67, 5)),
                new BuildingView(2, "library", at(5, 64, 0), at(8, 67, 5)))));
        assertEquals(3, PrisonWatch.currentRooms(store, jail,
                List.of(prison(1, 0, 3, -1), prison(2, 5, 8, -1), prison(3, 10, 13, -1))).size());
        assertTrue(PrisonWatch.candidates(store, DIM, 3, List.of(prison(1, 0, 3, -1))).isEmpty(), "already registered");
        assertEquals(1, PrisonWatch.candidates(store, DIM, 3, List.of(prison(6, 40, 44, -1))).size());
    }

    @Test
    void theRejectionListStaysShortAndEveryReasonHasAKey() {
        for (var problem : CellSurvey.Problem.values()) assertTrue(problem.key().matches("mcacrime\\.facility\\.finding\\.[a-z_]+"));
        assertTrue(CellSurvey.MAX_FINDINGS <= 24);
    }

    @Test
    void townsteadsViewOfThePrisonItselfIsNotAnObstacle() {
        var min = at(0, 64, 0);
        var max = at(5, 67, 5);
        assertTrue(JailSiteValidator.compatible(townstead("prison", 0, 5), min, max));
        assertTrue(JailSiteValidator.compatible(townstead("library", 5, 9), min, max), "a party wall is shared");
        assertFalse(JailSiteValidator.compatible(townstead("library", 3, 9), min, max));
    }

    @Test
    void verticallyStackedTwoStoryPrisonRoomsMergeIntoOneFacility() {
        var groundRoom = new BuildingView(11, "prison", at(0, 64, 0), at(10, 66, 8), -1);
        var upperRoom = new BuildingView(12, "prison", at(0, 68, 0), at(10, 70, 8), -1);
        var detachedShop = new BuildingView(13, "bakery", at(0, 68, 12), at(8, 70, 18), -1);
        assertTrue(JailBounds.adjacent(groundRoom.min(), groundRoom.max(), upperRoom.min(), upperRoom.max()),
                "one floor slab between ground Y=64..66 and upper Y=68..70 is adjacent");
        var facilities = PrisonRooms.facilities(List.of(upperRoom, groundRoom, detachedShop));
        assertEquals(1, facilities.size(), "stacked prison floors form a single multi-story prison facility");
        assertEquals(List.of(11, 12), facilities.get(0).stream().map(PrisonRooms.Room::id).toList());
    }

    @Test
    void stackedCellsResolveStrictlyIn3DAndKeepStableIndicesAcrossRescan() {
        var groundSlot = new PermanentJail.Slot(0, at(3, 64, 9), at(4, 64, 8), true,
                at(2, 64, 9), at(5, 66, 12), at(2, 64, 11));
        var upperSlot = new PermanentJail.Slot(1, at(3, 68, 9), at(4, 68, 8), true,
                at(2, 68, 9), at(5, 70, 12), at(2, 68, 11));

        // Standing on bunk (+0.5625..+1.0), jumping (+1.25), and pressing cell bars (+0.45 horiz) stay inside groundSlot
        assertTrue(groundSlot.containsPosition(new net.minecraft.world.phys.Vec3(2.5, 64.5625, 11.5)),
                "standing/lying on bunk stays inside ground cell");
        assertTrue(groundSlot.containsPosition(new net.minecraft.world.phys.Vec3(3.5, 65.25, 9.5)),
                "jumping inside ground cell stays inside ground cell");
        assertTrue(groundSlot.containsPosition(new net.minecraft.world.phys.Vec3(6.44, 64.0, 10.5)),
                "0.45 horizontal bar-press allowance preserved");
        assertFalse(groundSlot.containsPosition(new net.minecraft.world.phys.Vec3(6.51, 64.0, 10.5)),
                "crossing doorway/bar midline (+0.51) leaves cell containment");

        // Same X/Z on upper floor NEVER satisfies ground cell containment and vice versa
        assertFalse(groundSlot.containsPosition(new net.minecraft.world.phys.Vec3(3.5, 68.0, 9.5)),
                "upper floor X/Z must not satisfy ground cell");
        assertTrue(upperSlot.containsPosition(new net.minecraft.world.phys.Vec3(3.5, 68.0, 9.5)),
                "upper floor X/Z satisfies upper cell");
        assertFalse(upperSlot.containsPosition(new net.minecraft.world.phys.Vec3(3.5, 64.0, 9.5)),
                "ground floor X/Z must not satisfy upper cell");

        // Additive rescan preserves ground=#0 and upper=#1 even if scanned order is reversed
        var reconciled = JailRescan.reconcile(List.of(groundSlot, upperSlot), List.of(upperSlot, groundSlot)).orElseThrow();
        assertEquals(0, reconciled.get(0).index());
        assertEquals(groundSlot.stand(), reconciled.get(0).stand());
        assertEquals(1, reconciled.get(1).index());
        assertEquals(upperSlot.stand(), reconciled.get(1).stand());
    }

    private static dev.otectus.mcacrime.compat.TownsteadBuildingView townstead(String type, int x0, int x1) {
        return new dev.otectus.mcacrime.compat.TownsteadBuildingView(1, 3, type, 4, x0, 65, 2, x0, 64, 0, x1, 67, 5, "", -1);
    }
}
