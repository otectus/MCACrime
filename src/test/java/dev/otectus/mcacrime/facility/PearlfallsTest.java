package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PearlfallsTest {
    private static final UUID CELL2 = UUID.fromString("de606039-0000-4000-8000-000000000002");

    private PermanentJailStore fixture() {
        var store = new PermanentJailStore(() -> true, () -> {});
        for (int i = 0; i < 6; i++) {
            var entrance = switch (i) {
                case 0 -> new BlockPos(-342, 84, 1008);
                case 2 -> new BlockPos(-230, 63, 879);
                default -> new BlockPos(100 * i, 64, 200);
            };
            assertTrue(store.put(new PermanentJail(i == 2 ? CELL2 : new UUID(0, i + 1),
                    ResourceLocation.tryParse("minecraft:overworld"), i < 3 ? 0 : 2,
                    i < 2 ? PermanentJail.Origin.COMMISSIONED : PermanentJail.Origin.PLAYER_BUILT,
                    entrance.west(), entrance.east(4), entrance,
                    List.of(new PermanentJail.Slot(0, entrance.east(2), entrance.east(), true)),
                    0, PermanentJail.State.ACTIVE, "Cell" + i, 10, List.of())));
        }
        return store;
    }

    @Test void aSecondFacilityCanBeFullWithoutBeingDamagedOrInConflict() {
        var store = fixture();
        var jail = store.jail(CELL2);
        var other = store.jail(new UUID(0, 1));
        assertTrue(store.setPriority(other, PermanentJailStore.Priority.PRIMARY));
        assertTrue(store.primaryConflict(jail));
        assertEquals("FULL", new PermanentJails.Capacity(0, 1, 0, 0, 0, 1).condition(store, jail));
        assertEquals("FULL", new PermanentJails.Capacity(0, 0, 1, 0, 0, 1).condition(store, jail));
        assertEquals("DAMAGED", new PermanentJails.Capacity(0, 0, 0, 1, 0, 1).condition(store, jail));
        assertEquals("DAMAGED", new PermanentJails.Capacity(0, 1, 0, 1, 0, 2).condition(store, jail));
        assertEquals("UNVERIFIED", new PermanentJails.Capacity(0, 0, 0, 0, 1, 1).condition(store, jail));
        assertEquals("UNVERIFIED", new PermanentJails.Capacity(0, 1, 0, 0, 1, 2).condition(store, jail));
        assertEquals("NO_CELLS", new PermanentJails.Capacity(0, 0, 0, 0, 0, 0).condition(store, jail));
        assertEquals("ACTIVE", new PermanentJails.Capacity(1, 0, 0, 0, 0, 1).condition(store, jail));
    }

    @Test void queuedReleaseCannotReopenAnOccupiedOrRetiredDoor() {
        var store = fixture();
        var jail = store.jail(CELL2);
        var door = jail.slot(0).door();
        var pending = new PermanentJailStore.PendingDoorOpen(jail.dimension(), door);
        assertTrue(store.queueDoorOpen(jail.dimension(), door));
        assertTrue(store.releaseDoorStillFree(pending, 100));
        var next = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(CELL2, 0, next, null, false, 100, 200), 100));
        assertFalse(store.releaseDoorStillFree(pending, 101));
        store.cancelDoorOpen(jail.dimension(), door);
        assertTrue(store.drainDoorOpensInChunk(jail.dimension(), new net.minecraft.world.level.ChunkPos(door)).isEmpty());
        store.release(next);
        assertTrue(store.retire(jail));
        assertFalse(store.releaseDoorStillFree(pending, 102));
        assertFalse(store.releaseDoorStillFree(new PermanentJailStore.PendingDoorOpen(jail.dimension(), door.north()), 102));
    }

    @Test void onlyAssignedDesksSurviveAsManagedWorkstations() {
        var records = new PrisonRecords(() -> true, () -> {});
        var staff = new PrisonRecords.Staff(UUID.randomUUID(), "Maya", PrisonRecords.Shift.DAY,
                UUID.randomUUID(), 10, new BlockPos(-10, 72, 100));
        assertTrue(records.appoint(CELL2, staff));
        assertTrue(records.appoint(CELL2, staff.on(PrisonRecords.Shift.NIGHT)));
        var tag = new CompoundTag();
        records.save(tag);
        var copy = new PrisonRecords(() -> true, () -> {});
        copy.load(tag, (key, row) -> fail(key));
        assertEquals(staff.on(PrisonRecords.Shift.NIGHT), copy.member(CELL2, staff.resident()));
        assertTrue(copy.dismiss(CELL2, staff.resident()));
        assertNull(copy.workplace(staff.resident()));
    }

    @Test void relatedRecordsCountOnceWithoutLinkingAcrossDimensionsOrResurrectingRetiredSites() {
        var store = fixture();
        var jail = store.jail(CELL2);
        var dim = jail.dimension();
        var other = ResourceLocation.tryParse("minecraft:the_nether");
        var assignment = FacilityAssignment.of(TownsteadBuildingRef.unbound(dim), FacilityRole.JAIL_CELL,
                jail.entrance().east(2), "operator", 5);
        var anchors = List.of(new dev.otectus.mcacrime.jail.JailAnchor(jail.entrance(), dim, 4),
                new dev.otectus.mcacrime.jail.JailAnchor(jail.entrance(), other, 4));
        var temp = new dev.otectus.mcacrime.jail.HoldingCell(UUID.randomUUID(), UUID.randomUUID(),
                jail.entrance(), other, 2, 10, java.util.Map.of(), java.util.Map.of());
        var page = PrisonDirectory.group(store, j -> j.villageId() == 0, (d, pos) -> true,
                List.of(assignment), anchors, List.of(temp));
        assertEquals(4, page.sites().size());
        assertEquals(List.of(new PrisonDirectory.Registered(jail), new PrisonDirectory.Assigned(assignment),
                new PrisonDirectory.Manual(anchors.get(0))), page.sites().get(2).entries());
        assertEquals(2, page.sites().get(3).entries().size());
        assertTrue(store.retire(jail));
        var local = PrisonDirectory.group(store, j -> j.villageId() == 0, (d, pos) -> dim.equals(d),
                List.of(assignment), anchors, List.of(temp));
        assertEquals(1, local.retired());
        assertEquals(2, local.sites().size());
        assertEquals(1, store.matching("de606039").size());
    }

    @Test void authoritySeparatesRoyalReviewFromLocalAdministration() {
        var royal = PrisonAuthority.powers(PrisonAuthority.Role.RULER);
        assertTrue(royal.contains(PrisonAuthority.Power.PETITIONS));
        assertFalse(royal.contains(PrisonAuthority.Power.STAFF));
        assertFalse(royal.contains(PrisonAuthority.Power.MANAGE));
        for (var role : PrisonAuthority.Role.values())
            assertEquals(role == PrisonAuthority.Role.OPERATOR, PrisonAuthority.powers(role).contains(PrisonAuthority.Power.WORLD));
        assertFalse(PrisonAuthority.powers(PrisonAuthority.Role.GUARD).contains(PrisonAuthority.Power.BAIL));
    }

    @Test void retirementSurvivesReload() {
        var store = fixture();
        assertEquals(6, store.jails().size());
        assertEquals(List.of(store.jail(CELL2)), store.matching("DE606039"));
        var why = new PermanentJailStore.Retirement(510, new UUID(5, 10), "Mayor", "management");
        assertTrue(store.retire(store.jail(CELL2), why));
        assertFalse(store.retire(store.jail(CELL2)));
        assertEquals(5, store.visible(PermanentJailStore.View.CURRENT).size());
        assertEquals(6, store.jails().size());
        var tag = new CompoundTag();
        store.save(tag);
        var loaded = new PermanentJailStore(() -> true, () -> {});
        loaded.load(tag, (key, row) -> fail(key));
        assertEquals(why, loaded.retirement(CELL2));
        assertEquals(6, loaded.jails().size());
        assertEquals(PermanentJail.State.RETIRED, loaded.jail(CELL2).state());
    }

    @Test void orphanedHoldBlocksRetirementAndRemoval() {
        var store = fixture();
        assertTrue(store.claim(new CellOccupancy(CELL2, 7, new UUID(1, 2), null, false, 1, 100), 1));
        assertFalse(store.retire(store.jail(CELL2)));
        assertFalse(store.remove(CELL2));
        assertEquals(6, store.visible(PermanentJailStore.View.CURRENT).size());
        assertEquals(1, store.occupancy().size());
        store.prune(101);
        assertTrue(store.retire(store.jail(CELL2)));
    }

    @Test void hiddenRowsCannotRedirectPrefixes() {
        var store = fixture();
        assertTrue(store.retire(store.jail(CELL2)));
        assertEquals(5, store.matching("0000").size());
        assertEquals(1, store.matching("de606039").size());
        assertEquals(1, store.visible(PermanentJailStore.View.RETIRED).size());
        assertEquals(6, store.visible(PermanentJailStore.View.ALL).size());
        for (var jail : store.visible(PermanentJailStore.View.CURRENT)) assertTrue(store.retire(jail));
        assertTrue(store.visible(PermanentJailStore.View.CURRENT).isEmpty());
        assertEquals(6, store.visible(PermanentJailStore.View.RETIRED).size());
    }

    @Test void drainingAndPrioritySurviveReload() {
        var store = fixture();
        var jail = store.jail(CELL2);
        assertEquals(PermanentJailStore.Priority.SECONDARY, store.priority(CELL2));
        assertTrue(store.setPriority(jail, PermanentJailStore.Priority.PRIMARY));
        assertFalse(store.setPriority(store.jail(new UUID(0, 1)), PermanentJailStore.Priority.PRIMARY));
        assertTrue(store.setDraining(jail, true));
        assertFalse(store.admitting(jail));
        var tag = new CompoundTag();
        store.save(tag);
        var loaded = new PermanentJailStore(() -> true, () -> {});
        loaded.load(tag, (key, row) -> fail(key));
        assertTrue(loaded.draining(CELL2));
        assertEquals(PermanentJailStore.Priority.PRIMARY, loaded.priority(CELL2));
        assertTrue(loaded.setDraining(loaded.jail(CELL2), false));
        assertTrue(loaded.admitting(loaded.jail(CELL2)));
        assertTrue(loaded.setPriority(loaded.jail(CELL2), PermanentJailStore.Priority.INACTIVE));
        assertFalse(loaded.admitting(loaded.jail(CELL2)));
    }

    @Test void earlierBedCannotRenumberOldSlots() {
        var old = fixture().jail(CELL2).slots().get(0);
        var second = new PermanentJail.Slot(1, old.stand().east(6), old.door().east(6), true);
        var earlier = new PermanentJail.Slot(0, old.stand().west(6), old.door().west(6), true);
        var result = JailRescan.reconcile(List.of(old, second), List.of(earlier, second, old)).orElseThrow();
        assertEquals(List.of(old, second), result.subList(0, 2));
        assertEquals(2, result.get(2).index());
        assertEquals(earlier.stand(), result.get(2).stand());
        assertTrue(JailRescan.reconcile(List.of(old), List.of(earlier)).isEmpty());
        assertTrue(JailRescan.reconcile(List.of(old), List.of(old, old)).isEmpty());
    }

    @Test void deletionIsAtomicAndSpatiallyScoped() {
        var store = fixture();
        var original = store.jail(CELL2);
        assertFalse(store.deleteEmpty(original, "operator", 1));
        assertTrue(store.retire(original));
        var retired = store.jail(CELL2);
        assertTrue(store.deleteEmpty(retired, "operator", 2));
        assertFalse(store.deleteEmpty(retired, "operator", 3));
        assertEquals(5, store.jails().size());
        var tag = new CompoundTag();
        store.save(tag);
        assertEquals(1, tag.getList("removedJailSites", 10).size());
        var loaded = new PermanentJailStore(() -> true, () -> {});
        loaded.load(tag, (key, row) -> fail(key));
        assertNull(loaded.jail(CELL2));
        assertTrue(loaded.excluded(original.dimension(), original.min(), original.max(), false));
        assertFalse(loaded.excluded(original.dimension(), original.min().east(40), original.max().east(40), false));
        assertFalse(loaded.registerSite(original));
        var fresh = new PermanentJail(new UUID(8, 8), original.dimension(), 0, PermanentJail.Origin.PLAYER_BUILT,
                original.min(), original.max(), original.entrance(), original.slots(), 0,
                PermanentJail.State.ACTIVE, "Replacement", 20, List.of());
        assertTrue(loaded.registerSite(fresh));
        assertFalse(loaded.excluded(original.dimension(), original.min(), original.max(), false));
        assertNull(loaded.jail(CELL2));
    }

    @Test void damagedPolicyCannotReopenIntake() {
        var store = fixture();
        assertTrue(store.setDraining(store.jail(CELL2), true));
        for (var key : List.of("intakeVersion", "priority", "draining")) {
            var tag = new CompoundTag();
            store.save(tag);
            var rows = tag.getList(PermanentJailStore.TAG_JAILS, 10);
            for (int i = 0; i < rows.size(); i++) rows.getCompound(i).remove(key);
            var copy = new PermanentJailStore(() -> true, () -> {});
            var errors = new java.util.ArrayList<String>();
            copy.load(tag, (reason, row) -> errors.add(reason));
            assertEquals(List.of("jail intake policy"), errors);
            assertFalse(copy.admitting(copy.jail(CELL2)));
        }
    }

    @Test void replacementChecksBothSitesAndKeepsCustodyAcrossRestart() {
        for (var choice : PermanentJailStore.Replacement.values()) {
            var store = fixture();
            var incoming = store.jail(CELL2);
            var old = store.jail(new UUID(0, 1));
            assertTrue(store.setPriority(incoming, PermanentJailStore.Priority.INACTIVE));
            assertNull(store.propose(incoming, 1));
            assertTrue(store.retire(store.jail(new UUID(0, 2))));
            assertTrue(store.setPriority(old, PermanentJailStore.Priority.PRIMARY));
            var stale = store.propose(incoming, 1);
            assertNotNull(stale);
            assertFalse(store.replace(stale, choice, 0));
            var hold = new CellOccupancy(old.id(), 0, new UUID(1, 4), null, false, 1, 100);
            assertTrue(store.claim(hold, 1));
            assertFalse(store.replace(stale, choice, 1));
            assertFalse(store.admitting(incoming));
            var preview = store.propose(incoming, 1);
            assertTrue(store.replace(preview, choice, 1));
            assertFalse(store.replace(preview, choice, 1));
            var tag = new CompoundTag();
            store.save(tag);
            var copy = new PermanentJailStore(() -> true, () -> {});
            copy.load(tag, (key, row) -> fail(key));
            assertEquals(hold, copy.at(old.id(), 0, 2));
            assertEquals(choice == PermanentJailStore.Replacement.DRAIN, copy.draining(old.id()));
            assertEquals(choice == PermanentJailStore.Replacement.KEEP ? PermanentJailStore.Priority.SECONDARY
                    : PermanentJailStore.Priority.PRIMARY, copy.priority(CELL2));
            assertEquals(switch (choice) {
                case OVERFLOW -> PermanentJailStore.Priority.OVERFLOW;
                case KEEP -> PermanentJailStore.Priority.PRIMARY;
                case DRAIN -> PermanentJailStore.Priority.SECONDARY;
            }, copy.priority(old.id()));
        }
    }

    @Test void villageAndSpatialEvidenceSurviveBuildingIdReuse() {
        var source = fixture().jail(CELL2);
        var jail = new PermanentJail(CELL2, source.dimension(), 0, PermanentJail.Origin.MCA_PRISON,
                source.min(), source.max(), source.entrance(), source.slots(), 0,
                PermanentJail.State.ACTIVE, "Prison", 10, List.of());
        var store = new PermanentJailStore(() -> true, () -> {});
        assertTrue(store.registerBuilding(jail, 7, 42));
        assertFalse(store.put(jail.withVillageId(2)));
        var tag = new CompoundTag();
        store.save(tag);
        store.load(tag, (key, row) -> fail(key));
        assertEquals(42, store.buildingLink(CELL2).orElseThrow().verifiedTick());
        assertTrue(store.matchesBuilding(jail, 0, 7, jail.min(), jail.max()));
        assertFalse(store.matchesBuilding(jail, 2, 7, jail.min(), jail.max()));
        assertFalse(store.matchesBuilding(jail, 0, 8, jail.min(), jail.max()));
        assertFalse(store.matchesBuilding(jail, 0, 7, jail.min().east(), jail.max().east()));
        assertTrue(store.retire(jail));
        assertTrue(store.deleteEmpty(store.jail(CELL2), "operator", 45));
        assertTrue(store.buildingLink(CELL2).isEmpty());
    }

    @Test void clippingAnOpenRoomDoesNotCreateAWall() {
        var door = new BlockPos(2, 0, 0);
        CellInteriorScanner.Probe probe = (kind, pos) -> switch (kind) {
            case PASSABLE_FLOOR -> pos.getZ() > 0;
            case CEILING_CLEAR -> true;
            case PRISON_DOOR -> pos.equals(door);
        };
        assertTrue(CellInteriorScanner.discoverCellInterior(probe, BlockPos.ZERO, new BlockPos(4, 3, 4),
                new BlockPos(2, 0, 2), new BlockPos(2, 0, 3)).isEmpty());
    }

    @Test void bedIdentityCannotMoveOrDoubleOnRescan() {
        var original = fixture().jail(CELL2).slot(0);
        var bed = original.stand().north();
        var assigned = new PermanentJail.Slot(0, original.stand(), original.door(), true, null, null, bed);
        var moved = new PermanentJail.Slot(0, original.stand(), original.door(), true, null, null, bed.east());
        var duplicate = new PermanentJail.Slot(1, original.stand().east(), original.door(), true, null, null, bed);
        assertTrue(JailRescan.reconcile(List.of(assigned), List.of(moved)).isEmpty());
        assertTrue(JailRescan.reconcile(List.of(assigned), List.of(assigned, duplicate)).isEmpty());
        assertEquals(List.of(assigned), JailRescan.reconcile(List.of(original), List.of(assigned)).orElseThrow());
    }

    @Test void disabledCellsSurviveRepairAndReload() {
        var store = fixture();
        var jail = store.jail(CELL2);
        var closed = jail.slot(0).withDisabled(true);
        assertTrue(store.put(jail.withSlots(List.of(closed))));
        var tag = new CompoundTag();
        store.save(tag);
        store.load(tag, (key, row) -> fail(key));
        var slot = store.jail(CELL2).slot(0);
        assertTrue(slot.disabled());
        assertTrue(slot.invalid().repaired().disabled());
        assertTrue(JailRescan.reconcile(List.of(slot), jail.slots()).orElseThrow().get(0).disabled());
    }

    @Test void duplicateBlueprintEventsCoalesceAndBacklogIsBounded() {
        var dim = fixture().jail(CELL2).dimension();
        PrisonWatch.clear();
        try {
            for (int i = 0; i < 10000; i++) PrisonWatch.enqueue(dim, 0, i);
            assertEquals(1, PrisonWatch.backlog());
            for (int i = 0; i < 512; i++) PrisonWatch.enqueue(dim, i, 10001);
            assertEquals(PrisonWatch.MAX_QUEUE, PrisonWatch.backlog());
        } finally {
            PrisonWatch.clear();
        }
    }

    @Test void largeRegistryKeepsHistoryOutOfCurrentResults() {
        var source = fixture().jail(CELL2);
        var rows = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < 512; i++) {
            var pos = new BlockPos(16 * i, 64, 100);
            var slot = new PermanentJail.Slot(0, pos.east(), pos, true);
            rows.add(new PermanentJail(new UUID(52, i), source.dimension(), i % 8, source.origin(),
                    pos.west(), pos.east(4), pos, List.of(slot), 0,
                    i % 5 == 0 ? PermanentJail.State.RETIRED : PermanentJail.State.ACTIVE, "Jail " + i,
                    20, List.of()).save());
        }
        var root = new CompoundTag();
        root.put(PermanentJailStore.TAG_JAILS, rows);
        var store = new PermanentJailStore(() -> true, () -> {});
        store.load(root, (key, row) -> fail(key));
        assertEquals(512, store.jails().size());
        assertEquals(store.jails(), store.validationOrder());
        assertTrue(store.interruptedBuilds().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> store.validationOrder().clear());
        var last = store.jail(new UUID(52, 511));
        var stand = last.slot(0).stand();
        assertEquals(last, store.atStand(last.dimension(), stand).get(0).jail());
        assertTrue(store.atStand(ResourceLocation.tryParse("minecraft:the_nether"), stand).isEmpty());
        assertEquals(103, store.visible(PermanentJailStore.View.RETIRED).size());
        long[] nanos = new long[500];
        for (int i = -50; i < nanos.length; i++) {
            long start = System.nanoTime();
            var current = store.visible(PermanentJailStore.View.CURRENT);
            if (i >= 0) nanos[i] = System.nanoTime() - start;
            assertEquals(409, current.size());
        }
        java.util.Arrays.sort(nanos);
        System.out.printf("512 jail current view, 500 reads. Median %d ns, p95 %d ns, worst %d ns%n",
                nanos[250], nanos[474], nanos[499]);
    }

    @Test void arrivalCannotReplaceAnotherPrisonerOrSentence() {
        var store = fixture();
        UUID prisoner = new UUID(1, 4);
        UUID sentence = new UUID(1, 5);
        var hold = new CellOccupancy(CELL2, 0, prisoner, sentence, false, 10, 110);
        assertTrue(store.claim(hold, 10));
        assertFalse(store.update(hold.occupy(new UUID(2, 1))));
        assertFalse(store.update(new CellOccupancy(CELL2, 0, new UUID(3, 1), sentence, true, 10, 110)));
        assertEquals(hold, store.at(CELL2, 0, 20));
        assertTrue(store.update(hold.occupy(sentence)));
        assertFalse(store.update(hold));
        assertEquals(hold.occupy(sentence), store.forPrisoner(prisoner, 20).orElseThrow());
    }

    @Test void destinationLeaseSurvivesRestartAndCommitsOnlyOnce() {
        var store = fixture();
        var target = store.jail(new UUID(0, 1));
        var prisoner = new UUID(6, 1);
        var origin = new CellOccupancy(CELL2, 0, prisoner, new UUID(6, 2), true, 4, 8);
        assertTrue(store.claim(origin, 5));
        var job = store.schedule(new UUID(6, 3), new UUID(6, 4), 1, origin, target, 0, 6);
        assertNotNull(job);
        assertFalse(store.retire(target));
        assertFalse(store.remove(target.id()));
        assertTrue(store.start(job, new UUID(6, 5), 7));
        var saved = new CompoundTag();
        store.save(saved);
        var loaded = new PermanentJailStore(() -> true, () -> {});
        loaded.load(saved, (key, row) -> fail(key));
        assertEquals(List.of(origin), loaded.occupancy());
        assertTrue(loaded.incoming(target.id(), 0));
        assertFalse(loaded.claim(new CellOccupancy(target.id(), 0, new UUID(7, 1), null, false, 8, 50), 8));
        var walking = loaded.transfer(prisoner);
        assertEquals(job.walking(new UUID(6, 5), 7), walking);
        assertFalse(loaded.cancel(job));
        assertFalse(loaded.arrive(walking, 9, () -> false));
        assertEquals(List.of(origin), loaded.occupancy());
        assertTrue(loaded.arrive(walking, 10, () -> true));
        assertFalse(loaded.arrive(walking, 11, () -> fail("replayed writer")));
        assertFalse(loaded.incoming(target.id(), 0));
        assertNull(loaded.at(CELL2, 0, 11));
        assertEquals(1, loaded.occupancy().size());
        assertEquals(origin.sentenceId(), loaded.at(target.id(), 0, 11).sentenceId());
    }

    @Test void lateTransfersCannotConsumeNewBookings() {
        var store = fixture();
        var target = store.jail(new UUID(0, 1));
        var origin = new CellOccupancy(CELL2, 0, new UUID(6, 1), new UUID(6, 2), true, 4, 8);
        assertTrue(store.claim(origin, 5));
        var escort = new UUID(6, 3);
        var custody = new UUID(6, 4);
        assertNull(store.schedule(escort, custody, 1, origin, store.jail(new UUID(0, 4)), 0, 6));
        var job = store.schedule(escort, custody, 1, origin, target, 0, 6);
        assertNotNull(job);
        assertFalse(store.start(job, new UUID(6, 5), job.expires()));
        assertTrue(store.cancel(job));
        assertFalse(store.incoming(target.id(), 0));
        var second = store.schedule(escort, custody, 1, origin, target, 0, job.expires());
        assertNotNull(second);
        assertFalse(store.cancel(job));
        store.release(origin.prisoner());
        assertFalse(store.incoming(target.id(), 0));
        assertTrue(store.transfers().isEmpty());
    }

    @Test void indexedStandTracksLifecycleAndRemoval() {
        var store = fixture();
        var jail = store.jail(CELL2);
        var stand = jail.slot(0).stand();
        assertTrue(store.atStand(jail.dimension(), stand).get(0).jail().active());
        assertTrue(store.retire(jail));
        assertFalse(store.atStand(jail.dimension(), stand).get(0).jail().active());
        assertTrue(store.remove(CELL2));
        assertTrue(store.atStand(jail.dimension(), stand).isEmpty());
    }

    @Test void offlineDirectoryCountsCurrentFilesAndRejectsAnOrphanBackup(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        for (int i = 0; i < 200; i++) {
            var name = new UUID(17, i).toString();
            java.nio.file.Files.createFile(dir.resolve(name + ".dat"));
            java.nio.file.Files.createFile(dir.resolve(name + ".dat_old"));
        }
        assertEquals(199, JailDeletion.manifest(dir, java.util.Set.of(new UUID(17, 0))).size());
        java.nio.file.Files.createFile(dir.resolve(UUID.randomUUID() + ".dat_old"));
        assertThrows(java.io.IOException.class, () -> JailDeletion.manifest(dir, java.util.Set.of()));
    }

    @Test void offlineEscortsAndSentencesBlockTheirExactSites() throws Exception {
        for (String key : List.of("ForgeCaps", "neoforge:attachments")) {
            var root = new CompoundTag();
            var caps = new CompoundTag();
            var crime = new CompoundTag();
            root.put(key, caps);
            caps.put("mcacrime:player_crime", crime);
            var arrest = new CompoundTag();
            arrest.putString("phase", "ESCORTING");
            arrest.putString("adim", "minecraft:overworld");
            arrest.putInt("ax", -230);
            arrest.putInt("ay", 63);
            arrest.putInt("az", 879);
            crime.put("arrest", arrest);
            var jail = fixture().jail(CELL2);
            var anchor = JailDeletion.readAnchors(root).get(0);
            assertTrue(jail.contains(anchor.dim(), anchor.pos()));
            crime.put("jail", new CompoundTag());
            assertThrows(java.io.IOException.class, () -> JailDeletion.readAnchors(root));
            var sentence = arrest.copy();
            sentence.putString("dim", "minecraft:the_nether");
            crime.put("jail", sentence);
            assertEquals(2, JailDeletion.readAnchors(root).size());
            assertFalse(jail.contains(JailDeletion.readAnchors(root).get(0).dim(), anchor.pos()));
        }
    }

    @Test void visitsRequireBothPartiesIndependentReviewAndCurrentCustody() {
        var store = fixture();
        var guest = new UUID(10, 1);
        var inmate = new UUID(10, 2);
        var sentence = new UUID(10, 3);
        var reviewer = new UUID(10, 4);
        var request = new PrisonVisit(new UUID(10, 5), CELL2, sentence, inmate, guest, guest,
                PrisonVisit.Kind.PLAYER, PrisonVisit.Stage.CONSENT, 100, 24100, null);
        assertFalse(store.changeVisit(null, request));
        assertTrue(store.claim(new CellOccupancy(CELL2, 0, inmate, sentence, true, 90, 90), 100));
        assertTrue(store.changeVisit(null, request));
        assertNull(request.accept(guest, 102));
        assertNull(request.accept(reviewer, 102));
        assertNull(request.approve(reviewer, 102));
        assertNull(request.accept(inmate, 24100));
        var review = request.accept(inmate, 101);
        assertTrue(store.changeVisit(request, review));
        assertFalse(store.changeVisit(request, review));
        assertNull(review.approve(guest, 102));
        assertNull(review.approve(inmate, 102));
        var accepted = review.approve(reviewer, 102);
        assertTrue(store.changeVisit(review, accepted));
        var tag = new CompoundTag();
        store.save(tag);
        var restored = new PermanentJailStore(() -> true, () -> {});
        restored.load(tag, (key, row) -> fail(key));
        assertEquals(accepted, restored.visit(accepted.id()));
        assertTrue(restored.changeVisit(accepted, accepted.begin(120)));
        assertFalse(restored.visit(accepted.id()).live(1320));
        restored.release(inmate);
        assertTrue(restored.visits().isEmpty());
        assertFalse(restored.changeVisit(accepted, accepted.begin(130)));
    }

    @Test void visitingHoursFollowTheLocalDay() {
        assertFalse(PrisonRecords.Rules.DEFAULT.visiting(999));
        assertTrue(PrisonRecords.Rules.DEFAULT.visiting(1000));
        assertTrue(PrisonRecords.Rules.DEFAULT.visiting(34999));
        assertFalse(PrisonRecords.Rules.DEFAULT.visiting(35000));
    }

    @Test void redesignedCommissionedJailSeparatesProtectionOperationalAndPublicLandingAcrossSaveReload() {
        JailTemplateLoader.loadBuiltinFallback();
        var tpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"));
        assertNotNull(tpl);
        BlockPos base = new BlockPos(200, 64, 300);
        net.minecraft.core.Direction outward = net.minecraft.core.Direction.NORTH;
        var placedSlots = new java.util.ArrayList<PermanentJail.Slot>();
        for (int i = 0; i < tpl.cells().size(); i++) {
            var cs = tpl.cells().get(i);
            placedSlots.add(new PermanentJail.Slot(
                    i,
                    tpl.transform(cs.stand(), base, outward),
                    tpl.transform(cs.doorLower(), base, outward),
                    true,
                    tpl.transform(cs.min(), base, outward),
                    tpl.transform(cs.max(), base, outward),
                    tpl.transform(cs.bunkFoot(), base, outward)));
        }
        assertEquals(2, placedSlots.size(), "standard template defines ground + upper cell slots");
        assertTrue(placedSlots.get(1).stand().getY() >= placedSlots.get(0).stand().getY() + 4,
                "Cell B sits on upper floor >= 4 blocks above Cell A");

        BlockPos opMin = tpl.worldOperationalMin(base, outward);
        BlockPos opMax = tpl.worldOperationalMax(base, outward);
        BlockPos protMin = tpl.worldProtectionMin(base, outward);
        BlockPos protMax = tpl.worldProtectionMax(base, outward);
        BlockPos landing = tpl.transform(tpl.releasePoint(), base, outward);

        var jail = new PermanentJail(UUID.randomUUID(), ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), 5,
                PermanentJail.Origin.COMMISSIONED, opMin, opMax, landing, placedSlots, 0,
                PermanentJail.State.ACTIVE, "Plains Watchhouse", 100L, List.of(),
                "mca:5", "plains", "mcacrime:plains_watchhouse", false, false,
                protMin, protMax);

        assertNotEquals(jail.min(), jail.protectionMin(),
                "protection envelope extends beyond operational bounds");
        assertFalse(jail.contains(jail.dimension(), landing),
                "public visitor/release landing must sit outside operational prison bounds");
        assertTrue(jail.containsProtection(jail.dimension(), landing),
                "build/protection envelope covers the porch/approach landing");

        // 1-cell conversion drops upper Cell B bunk and converts it to archive office while keeping ground Cell #0
        var oneCellEntries = tpl.expand(1);
        assertTrue(oneCellEntries.stream().noneMatch(e -> e.local().getY() == 4
                        && e.role().name().startsWith("BUNK_")),
                "1-cell conversion removes upper floor bunk");

        // NBT save/load preserves operational bounds, protection bounds, and multi-floor occupancy
        var store = new PermanentJailStore(() -> true, () -> {});
        assertTrue(store.put(jail));
        UUID inmateGround = UUID.randomUUID();
        UUID inmateUpper = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(jail.id(), 0, inmateGround, UUID.randomUUID(), true, 10, 500), 10));
        assertTrue(store.claim(new CellOccupancy(jail.id(), 1, inmateUpper, UUID.randomUUID(), true, 12, 600), 12));

        var saved = new CompoundTag();
        store.save(saved);
        var loaded = new PermanentJailStore(() -> true, () -> {});
        loaded.load(saved, (k, r) -> fail(k));

        var restored = loaded.jail(jail.id());
        assertEquals(opMin, restored.min());
        assertEquals(opMax, restored.max());
        assertEquals(protMin, restored.protectionMin());
        assertEquals(protMax, restored.protectionMax());
        assertFalse(restored.contains(restored.dimension(), landing));
        assertTrue(restored.containsProtection(restored.dimension(), landing));
        assertNotNull(loaded.at(jail.id(), 0, 20));
        assertNotNull(loaded.at(jail.id(), 1, 20));
    }
}
