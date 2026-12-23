package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit regression suite for 1.0.5 permanent-jail retirement, restoration, structured refusal codes,
 * priority reconciliation, reference diagnostics, persistence, and Warden's Desk packet fidelity.
 */
class JailRestorationTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.tryParse("minecraft:overworld");

    /** Two-cell player-built secondary registration modeled after Stagharbor #2 (`be697cab`). */
    private static PermanentJail stagharborSecondary(UUID id) {
        BlockPos min = new BlockPos(-151, 70, -305);
        BlockPos max = new BlockPos(-147, 71, -302);
        BlockPos entrance = new BlockPos(-149, 70, -306);
        List<PermanentJail.Slot> slots = List.of(
                new PermanentJail.Slot(0, new BlockPos(-151, 70, -304), new BlockPos(-150, 70, -305), true,
                        new BlockPos(-151, 70, -305), new BlockPos(-150, 71, -302), new BlockPos(-151, 70, -303), false),
                new PermanentJail.Slot(1, new BlockPos(-148, 70, -304), new BlockPos(-148, 70, -305), true,
                        new BlockPos(-148, 70, -305), new BlockPos(-147, 71, -302), new BlockPos(-147, 70, -303), true));
        return new PermanentJail(id, OVERWORLD, 2, PermanentJail.Origin.PLAYER_BUILT,
                min, max, entrance, slots, 0, PermanentJail.State.ACTIVE, "Stagharbor Annex", 500L, List.of());
    }

    @Test
    void retiredPrimaryCanBeDemotedAndCompetingPrimaryNamesConflict() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();

        PermanentJail first = stagharborSecondary(firstId).withName("Old Keep");
        PermanentJail second = new PermanentJail(secondId, OVERWORLD, 2, PermanentJail.Origin.PLAYER_BUILT,
                new BlockPos(0, 70, 0), new BlockPos(8, 73, 6), new BlockPos(4, 70, -1),
                List.of(new PermanentJail.Slot(0, new BlockPos(2, 70, 2), new BlockPos(2, 70, 0), true,
                        new BlockPos(1, 70, 1), new BlockPos(3, 72, 3), new BlockPos(1, 70, 2))),
                0, PermanentJail.State.ACTIVE, "New Keep", 600L, List.of());

        assertTrue(store.put(first));
        assertTrue(store.setPriorityDetailed(store.jail(firstId), PermanentJailStore.Priority.PRIMARY).ok());
        assertTrue(store.retire(store.jail(firstId)));

        assertTrue(store.put(second));
        assertTrue(store.setPriorityDetailed(store.jail(secondId), PermanentJailStore.Priority.PRIMARY).ok());

        PermanentJail retiredFirst = store.jail(firstId);
        assertEquals(PermanentJail.State.RETIRED, retiredFirst.state());
        assertEquals(PermanentJailStore.Priority.PRIMARY, store.priority(firstId));

        // Conflicting active primary is identified by name & short ID.
        PermanentJail conflict = store.conflictingPrimary(retiredFirst);
        assertNotNull(conflict);
        assertEquals(secondId, conflict.id());

        // Attempting to set PRIMARY on retired jail while another active PRIMARY exists fails with PRIMARY_CONFLICT.
        FacilityActionResult conflictRes = store.setPriorityDetailed(retiredFirst, PermanentJailStore.Priority.PRIMARY);
        assertFalse(conflictRes.ok());
        assertEquals(FacilityActionResult.Code.PRIMARY_CONFLICT, conflictRes.code());
        assertEquals(List.of(FacilityActionResult.jailLabel(store.jail(secondId))), conflictRes.args());

        // Demoting the RETIRED jail to SECONDARY is permitted without deleting/re-registering it.
        FacilityActionResult demoteRes = store.setPriorityDetailed(retiredFirst, PermanentJailStore.Priority.SECONDARY);
        assertTrue(demoteRes.ok(), "Retired jail must allow priority change to break primary-conflict deadlock");
        assertEquals(PermanentJailStore.Priority.SECONDARY, store.priority(firstId));
        assertEquals(PermanentJail.State.RETIRED, store.jail(firstId).state());
        assertEquals(PermanentJailStore.Priority.PRIMARY, store.priority(secondId), "Active primary untouched");

        // Guardrails remain intact: BUILDING rejects priority change; draining rejects priority change; RETIRED rejects drain.
        PermanentJail building = stagharborSecondary(UUID.randomUUID()).withState(PermanentJail.State.BUILDING);
        assertTrue(store.put(building));
        assertEquals(FacilityActionResult.Code.BUILDING_IN_PROGRESS,
                store.setPriorityDetailed(store.jail(building.id()), PermanentJailStore.Priority.SECONDARY).code());

        assertEquals(FacilityActionResult.Code.NOT_ACTIVE,
                store.setDrainingDetailed(store.jail(firstId), true).code());
        assertTrue(store.setDrainingDetailed(store.jail(secondId), true).ok());
        assertEquals(FacilityActionResult.Code.ALREADY_DRAINING,
                store.setDrainingDetailed(store.jail(secondId), true).code());
        assertEquals(FacilityActionResult.Code.DRAINING_ACTIVE,
                store.setPriorityDetailed(store.jail(secondId), PermanentJailStore.Priority.SECONDARY).code());
        assertTrue(store.setDrainingDetailed(store.jail(secondId), false).ok());
        assertEquals(FacilityActionResult.Code.NOT_DRAINING,
                store.setDrainingDetailed(store.jail(secondId), false).code());
    }

    @Test
    void diagnoseReferencesDistinguishesExpiredReservationFromLiveOccupiedReservedTransferAndOrphan() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID jailId = UUID.randomUUID();
        PermanentJail jail = stagharborSecondary(jailId);
        assertTrue(store.put(jail));
        long now = 1000L;

        // 1) Expired reservation is pruned conservatively and no longer blocks.
        UUID expiredPrisoner = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(jailId, 0, expiredPrisoner, null, false, now - 100, now - 5), now - 100));
        assertNotNull(store.diagnoseReferences(jail, now), "Unpruned reservation blocks until pruned");
        store.prune(now);
        assertNull(store.diagnoseReferences(jail, now), "Pruned expired reservation must clear");

        // 2) Live reservation reports ACTIVE_RESERVATION with count & cell index.
        UUID liveReserved = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(jailId, 0, liveReserved, null, false, now, now + 500), now));
        FacilityActionResult reservedRes = store.diagnoseReferences(jail, now);
        assertNotNull(reservedRes);
        assertEquals(FacilityActionResult.Code.ACTIVE_RESERVATION, reservedRes.code());
        assertEquals(0, reservedRes.cellIndex());
        assertEquals(List.of("1", "0"), reservedRes.args());
        store.release(liveReserved);

        // 3) Live occupied hold reports OCCUPIED_HOLD with count, cell index, and prisoner short ID.
        UUID inmate = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(jailId, 1, inmate, UUID.randomUUID(), true, now, now + 500), now));
        FacilityActionResult occupiedRes = store.diagnoseReferences(jail, now);
        assertNotNull(occupiedRes);
        assertEquals(FacilityActionResult.Code.OCCUPIED_HOLD, occupiedRes.code());
        assertEquals(1, occupiedRes.cellIndex());
        assertEquals(List.of("1", "1", inmate.toString().substring(0, 8)), occupiedRes.args());
        store.release(inmate);

        // 4) Orphaned hold on missing cell index reports ORPHANED_HOLD with missing cell index.
        UUID orphan = UUID.randomUUID();
        assertTrue(store.claim(new CellOccupancy(jailId, 9, orphan, null, false, now, now + 500), now));
        FacilityActionResult orphanRes = store.diagnoseReferences(jail, now);
        assertNotNull(orphanRes);
        assertEquals(FacilityActionResult.Code.ORPHANED_HOLD, orphanRes.code());
        assertEquals(9, orphanRes.cellIndex());
        assertEquals(List.of("1", "9"), orphanRes.args());
        store.release(orphan);

        // 5) Incoming transfer reports INCOMING_TRANSFER with destination cell index.
        UUID otherJailId = UUID.randomUUID();
        PermanentJail other = stagharborSecondary(otherJailId).withName("Other");
        assertTrue(store.put(other));
        UUID transferee = UUID.randomUUID();
        CellOccupancy originHold = new CellOccupancy(otherJailId, 0, transferee, UUID.randomUUID(), true, now, now + 500);
        assertTrue(store.claim(originHold, now));
        assertNotNull(store.schedule(UUID.randomUUID(), UUID.randomUUID(), 1L, originHold, jail, 0, now));
        FacilityActionResult transferRes = store.diagnoseReferences(jail, now);
        assertNotNull(transferRes);
        assertEquals(FacilityActionResult.Code.INCOMING_TRANSFER, transferRes.code());
        assertEquals(0, transferRes.cellIndex());
        assertEquals(List.of("1", "0"), transferRes.args());
    }

    @Test
    void repeatedRetireRestoreCyclesPreserveAllMetadataAcrossRestart() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        PrisonRecords records = new PrisonRecords(() -> true, () -> {});
        UUID jailId = UUID.fromString("be697cab-0000-4000-8000-000000000001");
        BlockPos manualExit = new BlockPos(-149, 70, -308);
        PermanentJail initial = stagharborSecondary(jailId);
        assertTrue(store.put(initial));
        assertTrue(store.setPriorityDetailed(store.jail(jailId), PermanentJailStore.Priority.SECONDARY).ok());
        assertTrue(store.setReleaseOverride(store.jail(jailId), manualExit));
        PrisonRecords.Rules customRules = new PrisonRecords.Rules(false, 1000, 12000, true);
        assertTrue(records.setRules(jailId, customRules));
        records.log(jailId, new PrisonRecords.Entry(100L, null, "warden", "rules", "visits=false"));

        for (int cycle = 1; cycle <= 3; cycle++) {
            PermanentJail active = store.jail(jailId);
            assertNotNull(active);
            assertEquals(PermanentJail.State.ACTIVE, active.state());
            assertTrue(store.retire(active, new PermanentJailStore.Retirement(
                    1000L * cycle, null, "warden", "cycle " + cycle)));
            records.log(jailId, new PrisonRecords.Entry(1000L * cycle, null, "warden", "retired", "ACTIVE → RETIRED"));

            // Simulate full server restart while retired.
            CompoundTag storeTag = new CompoundTag();
            CompoundTag recordsTag = new CompoundTag();
            store.save(storeTag);
            records.save(recordsTag);
            store = new PermanentJailStore(() -> true, () -> {});
            records = new PrisonRecords(() -> true, () -> {});
            store.load(storeTag, (r, t) -> fail("Unexpected quarantine on retired reload: " + r));
            records.load(recordsTag, (r, t) -> fail("Unexpected records quarantine: " + r));

            PermanentJail retired = store.jail(jailId);
            assertNotNull(retired);
            assertEquals(PermanentJail.State.RETIRED, retired.state());
            assertEquals(PermanentJailStore.Priority.SECONDARY, store.priority(jailId));
            assertEquals(manualExit, retired.releaseOverride());

            // Restore in-place via withStateAndSlots (single revision bump).
            PermanentJail restored = retired.withStateAndSlots(PermanentJail.State.ACTIVE, retired.slots());
            assertEquals(retired.revision() + 1, restored.revision());
            assertTrue(store.put(restored));
            records.log(jailId, new PrisonRecords.Entry(1000L * cycle + 50, null, "warden", "restored", "RETIRED → ACTIVE"));

            // Simulate full server restart after restore.
            CompoundTag storeTag2 = new CompoundTag();
            CompoundTag recordsTag2 = new CompoundTag();
            store.save(storeTag2);
            records.save(recordsTag2);
            store = new PermanentJailStore(() -> true, () -> {});
            records = new PrisonRecords(() -> true, () -> {});
            store.load(storeTag2, (r, t) -> fail("Unexpected quarantine on active reload: " + r));
            records.load(recordsTag2, (r, t) -> fail("Unexpected records quarantine: " + r));

            PermanentJail afterRestart = store.jail(jailId);
            assertNotNull(afterRestart);
            assertEquals(jailId, afterRestart.id());
            assertEquals(PermanentJail.State.ACTIVE, afterRestart.state());
            assertEquals(2, afterRestart.villageId());
            assertEquals("Stagharbor Annex", afterRestart.name());
            assertEquals(PermanentJailStore.Priority.SECONDARY, store.priority(jailId));
            assertEquals(manualExit, afterRestart.releaseOverride());
            assertEquals(initial.entrance(), afterRestart.entrance());
            assertEquals(2, afterRestart.slots().size());
            assertFalse(afterRestart.slot(0).disabled());
            assertTrue(afterRestart.slot(1).disabled(), "Disabled cell flag must survive retire/restore/restart");
            assertEquals(customRules, records.rules(jailId), "Local rules must survive retire/restore/restart");
        }
        assertEquals(7, records.history(jailId).size(), "All audit history entries preserved across 3 cycles");
    }

    @Test
    void withStateAndSlotsUpgradesLegacyAndInvalidSlotsAtomically() {
        UUID id = UUID.randomUUID();
        PermanentJail.Slot legacyInvalid = new PermanentJail.Slot(
                0, new BlockPos(-151, 70, -304), new BlockPos(-150, 70, -305), false,
                null, null, null, true);
        PermanentJail retired = new PermanentJail(id, OVERWORLD, 2, PermanentJail.Origin.PLAYER_BUILT,
                new BlockPos(-151, 70, -305), new BlockPos(-147, 71, -302), new BlockPos(-149, 70, -306),
                List.of(legacyInvalid), 4, PermanentJail.State.RETIRED, "Legacy Jail", 10L, List.of());

        PermanentJail.Slot upgraded = new PermanentJail.Slot(
                0, legacyInvalid.stand(), legacyInvalid.door(), true,
                new BlockPos(-151, 70, -305), new BlockPos(-150, 71, -302), new BlockPos(-151, 70, -303),
                legacyInvalid.disabled());

        PermanentJail restored = retired.withStateAndSlots(PermanentJail.State.ACTIVE, List.of(upgraded));
        assertEquals(PermanentJail.State.ACTIVE, restored.state());
        assertEquals(5, restored.revision(), "Single atomic revision bump");
        assertEquals(id, restored.id());
        assertTrue(restored.slot(0).valid());
        assertTrue(restored.slot(0).hasBounds());
        assertTrue(restored.slot(0).disabled(), "Disabled flag preserved during upgrade");
        assertEquals(new BlockPos(-151, 70, -303), restored.slot(0).bed());
    }

    @Test
    void prisonPagePacketRoundTripsStructuredFeedbackBreakdownAndAvailability() {
        UUID ctx = UUID.randomUUID();
        PrisonPageS2CPacket.Feedback errorNotice = new PrisonPageS2CPacket.Feedback(
                "error",
                FacilityActionResult.Code.CELL_BROKEN_DOOR.messageKey(),
                List.of("0", "-150, 70, -305"),
                FacilityActionResult.Code.CELL_BROKEN_DOOR.hintKey(),
                List.of());
        PrisonPageS2CPacket.Cell cell = new PrisonPageS2CPacket.Cell(
                0, 0, new BlockPos(-151, 70, -304), new BlockPos(-150, 70, -305), new BlockPos(-151, 70, -303),
                new BlockPos(-151, 70, -305), new BlockPos(-150, 71, -302),
                new BlockPos(-149, 70, -306), new BlockPos(-149, 70, -306), false, "",
                "minecraft:overworld", "door_fault", "vacant", false, false, "retired");
        PrisonPageS2CPacket page = new PrisonPageS2CPacket(
                ctx, "Stagharbor", "Stagharbor Annex · be697cab", "PLAYER_BUILT · RETIRED · SECONDARY",
                "-149, 70, -306", null, "", 0, 1, 1, 0, 0, 0, 2,
                1, 1, 0, 0, 6, "blocked", errorNotice, cell, null);

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PrisonPageS2CPacket.encode(page, buf);
        PrisonPageS2CPacket decoded = PrisonPageS2CPacket.decode(buf);
        assertEquals(page, decoded);
        assertEquals(1, decoded.ready());
        assertEquals(1, decoded.damaged());
        assertEquals(0, decoded.unloaded());
        assertEquals(0, decoded.disabled());
        assertNotNull(decoded.notice());
        assertTrue(decoded.notice().isError());
        assertTrue(decoded.notice().hasHint());
        assertEquals(List.of("0", "-150, 70, -305"), decoded.notice().args());
        assertEquals("retired", decoded.cell().availability());

        // Null notice and success notice round-trip cleanly too.
        PrisonPageS2CPacket.Feedback okNotice = FacilityActionResult.ok(
                FacilityActionResult.Code.RESTORED, null, "Stagharbor Annex (be697cab)").toPacketFeedback();
        assertTrue(okNotice.isSuccess());
        assertFalse(okNotice.hasHint());
        PrisonPageS2CPacket okPage = new PrisonPageS2CPacket(
                ctx, "Stagharbor", "Stagharbor Annex · be697cab", "PLAYER_BUILT · ACTIVE · SECONDARY",
                "-149, 70, -306", null, "", 0, 1, 0, 2, 0, 0, 2,
                2, 0, 0, 0, 1, "updated", okNotice, null, null);
        FriendlyByteBuf buf2 = new FriendlyByteBuf(Unpooled.buffer());
        PrisonPageS2CPacket.encode(okPage, buf2);
        assertEquals(okPage, PrisonPageS2CPacket.decode(buf2));
    }

    @Test
    void facilityActionResultMapsProtectionSurveyAndLegacyKeysConsistently() {
        for (FacilityActionResult.Code code : FacilityActionResult.Code.values()) {
            assertFalse(code.slug().isBlank());
            assertTrue(code.messageKey().startsWith("mcacrime.facility.reason."));
            assertTrue(code.hintKey().startsWith("mcacrime.facility.hint."));
        }
        BlockPos where = new BlockPos(-151, 70, -304);
        assertEquals(FacilityActionResult.Code.PROTECTED_SPAWN,
                FacilityActionResult.fromProtection(JailConstructionPolicy.CheckResult.blocked(
                        JailConstructionPolicy.ProtectionSource.SPAWN_PROTECTION, where)).code());
        assertEquals(FacilityActionResult.Code.PROTECTED_FTB_CHUNKS,
                FacilityActionResult.fromProtection(JailConstructionPolicy.CheckResult.blocked(
                        JailConstructionPolicy.ProtectionSource.FTB_CHUNKS, where)).code());
        assertEquals(FacilityActionResult.Code.PROTECTED_OPEN_PAC,
                FacilityActionResult.fromProtection(JailConstructionPolicy.CheckResult.blocked(
                        JailConstructionPolicy.ProtectionSource.OPEN_PAC, where)).code());
        assertEquals(FacilityActionResult.Code.PROTECTED_MOD,
                FacilityActionResult.fromProtection(JailConstructionPolicy.CheckResult.blocked(
                        JailConstructionPolicy.ProtectionSource.MOD_EVENT, where)).code());

        for (CellSurvey.Problem problem : CellSurvey.Problem.values()) {
            assertNotNull(FacilityActionResult.fromSurveyProblem(problem));
        }

        assertEquals("priority.conflict",
                FacilityActionResult.refuse(FacilityActionResult.Code.PRIMARY_CONFLICT, "Other").legacyRestoreKey());
        assertEquals("register.not_loaded",
                FacilityActionResult.refuse(FacilityActionResult.Code.NOT_LOADED, "0, 70, 0").legacyRestoreKey());
        assertEquals("restore.protected",
                FacilityActionResult.refuse(FacilityActionResult.Code.PROTECTED_FTB_CHUNKS, "0, 70, 0").legacyRestoreKey());
        assertEquals("register.no_exit",
                FacilityActionResult.refuse(FacilityActionResult.Code.CELL_NO_ROUTE, "0", "1,70,1", "2,70,2").legacyRestoreKey());
        assertEquals("", FacilityActionResult.ok(null).legacyRestoreKey());
    }
}
