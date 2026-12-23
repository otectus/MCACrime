package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.network.PrisonExitSelectC2SPacket;
import dev.otectus.mcacrime.network.PrisonExitSelectS2CPacket;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class PrisonReleaseExitTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.tryParse("minecraft:overworld");
    private static final ResourceLocation NETHER = ResourceLocation.tryParse("minecraft:the_nether");

    private static PermanentJail fourCellJail(UUID id) {
        BlockPos min = new BlockPos(100, 64, 200);
        BlockPos max = new BlockPos(116, 70, 212);
        BlockPos entrance = new BlockPos(99, 64, 206);
        List<PermanentJail.Slot> slots = List.of(
                new PermanentJail.Slot(0, new BlockPos(103, 64, 203), new BlockPos(105, 64, 203), true,
                        new BlockPos(102, 64, 202), new BlockPos(104, 66, 204), new BlockPos(102, 64, 202)),
                new PermanentJail.Slot(1, new BlockPos(103, 64, 209), new BlockPos(105, 64, 209), true,
                        new BlockPos(102, 64, 208), new BlockPos(104, 66, 210), new BlockPos(102, 64, 208)),
                new PermanentJail.Slot(2, new BlockPos(113, 64, 203), new BlockPos(111, 64, 203), true,
                        new BlockPos(112, 64, 202), new BlockPos(114, 66, 204), new BlockPos(114, 64, 202)),
                new PermanentJail.Slot(3, new BlockPos(113, 64, 209), new BlockPos(111, 64, 209), true,
                        new BlockPos(112, 64, 208), new BlockPos(114, 66, 210), new BlockPos(114, 64, 208)));
        return new PermanentJail(id, OVERWORLD, 7, PermanentJail.Origin.PLAYER_BUILT,
                min, max, entrance, slots, 0, PermanentJail.State.ACTIVE, "Four-Cell Gatehouse", 100L, List.of());
    }

    private static PrisonReleaseExit.Probe allSafeProbe() {
        return (question, pos) -> switch (question) {
            case FLOOR_HAZARD, BODY_HAZARD -> false;
            default -> true;
        };
    }

    @Test
    void validationAcceptsSpotJustBeyondBoundaryAndUpToDistanceLimit() {
        PermanentJail jail = fourCellJail(UUID.randomUUID());
        BlockPos justOutsideWest = new BlockPos(99, 64, 204);
        BlockPos justOutsideEast = new BlockPos(117, 64, 206);
        BlockPos atLimit = new BlockPos(116 + PrisonReleaseExit.MAX_OVERRIDE_DISTANCE, 64, 206);
        BlockPos beyondLimit = new BlockPos(116 + PrisonReleaseExit.MAX_OVERRIDE_DISTANCE + 1, 64, 206);

        assertEquals(PrisonReleaseExit.Reason.OK,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, justOutsideWest, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.OK,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, justOutsideEast, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.OK,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, atLimit, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.TOO_FAR,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, beyondLimit, pos -> false));
    }

    @Test
    void validationRejectsEveryInvalidStateWithClearReasonAndNeverProbesUnloadedBlocks() {
        PermanentJail jail = fourCellJail(UUID.randomUUID());
        BlockPos gateSpot = new BlockPos(120, 64, 206);

        assertEquals(PrisonReleaseExit.Reason.NOT_ACTIVE,
                PrisonReleaseExit.validate(allSafeProbe(), jail.withState(PermanentJail.State.RETIRED), OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.WRONG_DIMENSION,
                PrisonReleaseExit.validate(allSafeProbe(), jail, NETHER, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.INSIDE_CONFINEMENT,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, jail.slot(0).stand(), pos -> false));
        assertEquals(PrisonReleaseExit.Reason.INSIDE_CONFINEMENT,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, jail.slot(3).door(), pos -> false));
        assertEquals(PrisonReleaseExit.Reason.INSIDE_CONFINEMENT,
                PrisonReleaseExit.validate(allSafeProbe(), jail, OVERWORLD, gateSpot, pos -> true));

        // Unloaded check must short-circuit before inspecting floor/body/occupancy (never force-load chunks).
        AtomicBoolean probedBlocks = new AtomicBoolean(false);
        PrisonReleaseExit.Probe unloadedProbe = (q, p) -> {
            if (q == PrisonReleaseExit.Probe.Question.LOADED) return false;
            probedBlocks.set(true);
            return true;
        };
        assertEquals(PrisonReleaseExit.Reason.UNLOADED,
                PrisonReleaseExit.validate(unloadedProbe, jail, OVERWORLD, gateSpot, pos -> false));
        assertFalse(probedBlocks.get(), "Unloaded position must never inspect block or entity state");

        assertEquals(PrisonReleaseExit.Reason.OUT_OF_BOUNDS,
                PrisonReleaseExit.validate((q, p) -> q != PrisonReleaseExit.Probe.Question.IN_BOUNDS && allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.HAZARD,
                PrisonReleaseExit.validate((q, p) -> q == PrisonReleaseExit.Probe.Question.FLOOR_HAZARD || allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.HAZARD,
                PrisonReleaseExit.validate((q, p) -> q == PrisonReleaseExit.Probe.Question.BODY_HAZARD || allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.NO_FOOTING,
                PrisonReleaseExit.validate((q, p) -> q != PrisonReleaseExit.Probe.Question.FLOOR_SOLID && allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.NO_CLEARANCE,
                PrisonReleaseExit.validate((q, p) -> q != PrisonReleaseExit.Probe.Question.BODY_CLEAR && allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
        assertEquals(PrisonReleaseExit.Reason.OCCUPIED,
                PrisonReleaseExit.validate((q, p) -> q != PrisonReleaseExit.Probe.Question.UNOCCUPIED && allSafeProbe().test(q, p),
                        jail, OVERWORLD, gateSpot, pos -> false));
    }

    @Test
    void overridePersistsAcrossRestartsRescansRepairsAndRestorationWithoutMovingOccupancy() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID jailId = UUID.randomUUID();
        PermanentJail jail = fourCellJail(jailId);
        assertTrue(store.put(jail));

        // Occupy all four cells while setting/changing/resetting the exit override.
        UUID[] prisoners = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
        for (int i = 0; i < 4; i++) {
            assertTrue(store.claim(new CellOccupancy(jailId, i, prisoners[i], UUID.randomUUID(), true, 10L, 1000L), 10L));
        }

        BlockPos newGate = new BlockPos(122, 64, 206);
        assertTrue(store.setReleaseOverride(jail, newGate));
        // Stale copy with old revision must be rejected.
        assertFalse(store.setReleaseOverride(jail, new BlockPos(123, 64, 206)));

        PermanentJail updated = store.jail(jailId);
        assertNotNull(updated);
        assertEquals(newGate, updated.releaseOverride());
        assertEquals(jail.entrance(), updated.entrance(), "Detected automatic exit must be preserved");
        assertEquals(jail.revision() + 1, updated.revision());
        for (int i = 0; i < 4; i++) {
            assertNotNull(store.at(jailId, i, 20L), "Occupied cell " + i + " must remain occupied");
        }

        // Rescan/repair layout change and metadata updates must preserve the manual override.
        PermanentJail rescanned = updated.withLayout(updated.min(), updated.max(), updated.entrance(), updated.slots())
                .withName("Renamed Gatehouse")
                .withSlots(updated.slots());
        assertEquals(newGate, rescanned.releaseOverride());
        assertTrue(store.put(rescanned));

        // Save/load restart round-trip preserves override, detected exit, and all 4 cell occupancies.
        CompoundTag saved = new CompoundTag();
        store.save(saved);
        PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
        reloaded.load(saved, (reason, tag) -> fail("Unexpected quarantine: " + reason));
        PermanentJail afterRestart = reloaded.jail(jailId);
        assertNotNull(afterRestart);
        assertEquals(newGate, afterRestart.releaseOverride());
        assertEquals(jail.entrance(), afterRestart.entrance());
        for (int i = 0; i < 4; i++) {
            assertNotNull(reloaded.at(jailId, i, 30L));
        }

        // Empty, retire, reload, and restore: override survives retirement and restoration of the same registration.
        for (UUID prisoner : prisoners) {
            reloaded.release(prisoner);
        }
        assertTrue(reloaded.retire(afterRestart));
        assertEquals(newGate, reloaded.jail(jailId).releaseOverride());
        assertTrue(reloaded.put(reloaded.jail(jailId).withState(PermanentJail.State.ACTIVE)));
        assertEquals(newGate, reloaded.jail(jailId).releaseOverride());

        // Reset restores automatic mode immediately.
        assertTrue(reloaded.setReleaseOverride(reloaded.jail(jailId), null));
        assertNull(reloaded.jail(jailId).releaseOverride());
        assertFalse(reloaded.jail(jailId).hasReleaseOverride());
    }

    @Test
    void legacySavesDefaultToAutomaticAndNewRegistrationNeverInheritsDeletedOverride() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        UUID oldId = UUID.randomUUID();
        PermanentJail oldJail = fourCellJail(oldId);
        assertTrue(store.put(oldJail));
        BlockPos oldOverride = new BlockPos(125, 64, 206);
        assertTrue(store.setReleaseOverride(oldJail, oldOverride));

        // Legacy NBT without releaseOverride loads cleanly in Automatic mode.
        CompoundTag legacyTag = store.jail(oldId).save();
        legacyTag.remove("releaseOverride");
        PermanentJail legacyLoaded = PermanentJail.load(legacyTag);
        assertNotNull(legacyLoaded);
        assertNull(legacyLoaded.releaseOverride());
        assertEquals(oldJail.entrance(), legacyLoaded.entrance());

        // Malformed releaseOverride type is refused for quarantine rather than silently corrupted.
        CompoundTag badTag = store.jail(oldId).save();
        badTag.putString("releaseOverride", "not-a-pos");
        assertNull(PermanentJail.load(badTag));

        // Retire and permanently delete the old prison, then register a brand-new prison on the same bounds.
        assertTrue(store.retire(store.jail(oldId)));
        assertTrue(store.deleteEmpty(store.jail(oldId), "operator", 500L));
        assertNull(store.jail(oldId));

        UUID newId = UUID.randomUUID();
        PermanentJail replacement = fourCellJail(newId);
        assertTrue(store.registerSite(replacement));
        PermanentJail liveReplacement = store.jail(newId);
        assertNotNull(liveReplacement);
        assertNull(liveReplacement.releaseOverride(), "A new registration must never inherit a deleted prison's override");
    }

    @Test
    void packetsRoundTripManualExitStatusAndSelectionPayloads() {
        UUID ctx = UUID.randomUUID();
        BlockPos manual = new BlockPos(122, 64, 206);
        BlockPos detected = new BlockPos(99, 64, 206);
        PrisonPageS2CPacket.Cell cell = new PrisonPageS2CPacket.Cell(
                0, 2, new BlockPos(113, 64, 203), new BlockPos(111, 64, 203), new BlockPos(114, 64, 202),
                new BlockPos(112, 64, 202), new BlockPos(114, 66, 204), detected, manual, true, "",
                "minecraft:overworld", "safe", "occupied", false, true);
        PrisonPageS2CPacket page = new PrisonPageS2CPacket(
                ctx, "Oakridge", "Gatehouse · 12345678", "PLAYER_BUILT · ACTIVE · PRIMARY", "99, 64, 206",
                manual, "no_clearance", 0, 1, 0, 3, 1, 0, 4, 1, "updated", cell, null);

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PrisonPageS2CPacket.encode(page, buf);
        PrisonPageS2CPacket decodedPage = PrisonPageS2CPacket.decode(buf);
        assertEquals(page, decodedPage);
        assertEquals(manual, decodedPage.manualExit());
        assertEquals("no_clearance", decodedPage.exitFallback());
        assertEquals(detected, decodedPage.cell().exit());
        assertEquals(manual, decodedPage.cell().effectiveExit());

        UUID token = UUID.randomUUID();
        PrisonExitSelectS2CPacket selectS2C = new PrisonExitSelectS2CPacket(
                true, token, "Gatehouse", "minecraft:overworld", detected,
                manual.below(), manual, true, "", 1180);
        FriendlyByteBuf buf2 = new FriendlyByteBuf(Unpooled.buffer());
        PrisonExitSelectS2CPacket.encode(selectS2C, buf2);
        assertEquals(selectS2C, PrisonExitSelectS2CPacket.decode(buf2));

        PrisonExitSelectC2SPacket selectC2S = new PrisonExitSelectC2SPacket(
                token, PrisonExitSelectC2SPacket.ACTION_SELECT_FLOOR, manual.below());
        FriendlyByteBuf buf3 = new FriendlyByteBuf(Unpooled.buffer());
        PrisonExitSelectC2SPacket.encode(selectC2S, buf3);
        assertEquals(selectC2S, PrisonExitSelectC2SPacket.decode(buf3));
    }

    @Test
    void authorityMatchesOperatorAndLocalMayorManageRules() {
        assertTrue(PrisonAuthority.powers(PrisonAuthority.Role.OPERATOR).contains(PrisonAuthority.Power.MANAGE));
        assertTrue(PrisonAuthority.powers(PrisonAuthority.Role.MAYOR).contains(PrisonAuthority.Power.MANAGE));
        assertFalse(PrisonAuthority.powers(PrisonAuthority.Role.RULER).contains(PrisonAuthority.Power.MANAGE));
        assertFalse(PrisonAuthority.powers(PrisonAuthority.Role.GUARD).contains(PrisonAuthority.Power.MANAGE));
        assertFalse(PrisonAuthority.powers(PrisonAuthority.Role.NONE).contains(PrisonAuthority.Power.MANAGE));
    }
}
