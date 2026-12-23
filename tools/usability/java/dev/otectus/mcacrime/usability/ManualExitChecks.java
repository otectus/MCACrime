package dev.otectus.mcacrime.usability;

import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.JailRescan;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.PrisonExitSelection;
import dev.otectus.mcacrime.facility.PrisonManagement;
import dev.otectus.mcacrime.facility.PrisonReleaseExit;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.otectus.mcacrime.usability.UsabilityRuntimeChecks.require;

/**
 * Dedicated-server end-to-end verification for 1.0.3 Manual Prison Release Point across
 * four registered cells, players, MCA residents, Warden's Desk flows, commands, authorization,
 * invalid/blocked fallback, rescan/repair, retire/restore, server restart, reset, legacy saves
 * and deletion isolation.
 */
final class ManualExitChecks {

    private static final String PRISON_NAME = "Four-Cell Gatehouse";
    private static final BlockPos ORIGIN = new BlockPos(20, 4, 20);
    private static final BlockPos GATE_FLOOR = new BlockPos(40, 3, 26);
    private static final BlockPos GATE_FEET = GATE_FLOOR.above();
    private static final BlockPos GATE_FEET_2 = new BlockPos(42, 4, 26);
    private static final BlockPos BOUNDARY_FEET = new BlockPos(37, 4, 26);
    private static final BlockPos DESK_POS = new BlockPos(18, 4, 24);

    private final Fixtures f;
    private final UsabilityRuntimeChecks run;

    ManualExitChecks(Fixtures fixtures, UsabilityRuntimeChecks runner) {
        this.f = fixtures;
        this.run = runner;
    }

    void runPhase0() {
        f.arena(10, 52, 14, 40, 4);
        CrimeWorldData data = CrimeWorldData.get(f.server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        store.setPolicy(JailProvisioning.PERMANENT_ONLY);

        buildFourCellPrison(f.level, ORIGIN);
        f.set(DESK_POS.getX(), DESK_POS.getY(), DESK_POS.getZ(), CrimeBlocks.WARDENS_DESK.get().defaultBlockState());

        ServerPlayer admin = f.player("ExitAdmin", 19.5, 4.0, 26.5);
        f.server.getPlayerList().op(admin.getGameProfile());
        ServerPlayer nonOp = f.player("ExitCitizen", 19.5, 4.0, 27.5);
        ServerPlayer inmateP1 = f.player("InmateOne", 14.5, 4.0, 26.5);
        ServerPlayer inmateP2 = f.player("InmateTwo", 14.5, 4.0, 28.5);

        PermanentJail[] holder = new PermanentJail[1];

        run.check("four_cell_registration_and_automatic_default", () -> {
            PermanentJails.Registration reg = PermanentJails.register(
                    f.level, ORIGIN, ORIGIN.offset(16, 3, 12), PRISON_NAME, PermanentJail.Origin.PLAYER_BUILT);
            require(reg.jail() != null, "4-cell registration failed: " + reg.refusalKey() + " / " + reg.findings());
            PermanentJail jail = reg.jail();
            require(jail.slots().size() == 4, "Expected 4 registered cells, got " + jail.slots().size());
            require(!jail.hasReleaseOverride(), "New prison should start Automatic");
            holder[0] = jail;

            PrisonReleaseExit.Status status = PrisonReleaseExit.inspect(f.server, jail);
            require(status.mode() == PrisonReleaseExit.Mode.AUTOMATIC, "Expected AUTOMATIC mode, got " + status.mode());

            String prefix = jail.id().toString().substring(0, 8);
            f.forget(admin);
            require(f.run(admin, 3, "crime facility exit " + prefix + " show") == 1, "exit show failed");
            require(f.wasTold(admin, "mcacrime.facility.exit.show.automatic"),
                    "Expected automatic show message, got " + f.toldTo(admin));
            f.forget(admin);
            require(f.run(admin, 2, "crime facility inspect " + prefix) == 1, "facility inspect failed");
            require(f.wasTold(admin, "mcacrime.facility.exit.show.automatic"),
                    "Inspect did not report automatic release exit: " + f.toldTo(admin));
        });

        PermanentJail baseJail = holder[0];
        String prefix = baseJail.id().toString().substring(0, 8);

        run.check("legacy_save_without_releaseOverride_loads_automatic", () -> {
            CompoundTag raw = baseJail.save();
            raw.remove("releaseOverride");
            PermanentJail legacy = PermanentJail.load(raw);
            require(legacy != null && !legacy.hasReleaseOverride() && legacy.slots().size() == 4,
                    "Legacy NBT failed to load cleanly as Automatic");
        });

        LivingEntity resident1 = f.mcaOfType("male_villager", 15.5, 4.0, 22.5, false);
        LivingEntity resident2 = f.mcaOfType("female_villager", 15.5, 4.0, 24.5, false);
        UUID r1Sentence = UUID.randomUUID();
        UUID r2Sentence = UUID.randomUUID();

        run.check("occupy_all_four_cells_players_and_mca_residents", () -> {
            require(JailService.jail(inmateP1, 2400L, null), "Failed to jail InmateOne");
            require(JailService.jail(inmateP2, 2400L, null), "Failed to jail InmateTwo");
            List<Integer> free = freeSlotIndices(store, baseJail);
            require(free.size() == 2, "Expected 2 free slots after jailing 2 players, got " + free);
            jailResident(baseJail, free.get(0), resident1, r1Sentence);
            jailResident(baseJail, free.get(1), resident2, r2Sentence);

            long occ = store.occupancy().stream().filter(o -> o.jailId().equals(baseJail.id())).count();
            require(occ == 4, "Expected 4 occupied cells, got " + occ);
            require(PermanentJails.freeCells(f.server, store.jail(baseJail.id())) == 0,
                    "Expected 0 free cells while all 4 are occupied");
        });

        run.check("desk_selection_cancel_and_confirm_while_occupied_without_disturbing_inmates", () -> {
            BlockPos p1Before = inmateP1.blockPosition();
            BlockPos p2Before = inmateP2.blockPosition();
            BlockPos r1Before = resident1.blockPosition();
            BlockPos r2Before = resident2.blockPosition();
            long p1RemBefore = JailService.remainingTicks(inmateP1);
            long p2RemBefore = JailService.remainingTicks(inmateP2);

            // Open desk and trigger action 38 (begin world floor selection)
            admin.setPos(DESK_POS.getX() + 0.5, DESK_POS.getY(), DESK_POS.getZ() + 0.5);
            PrisonManagement.openDesk(admin);
            UUID deskCtx = activeDeskContext(admin);
            require(deskCtx != null, "Failed to open Warden's Desk session");
            PrisonManagement.handle(admin, new PrisonRequestC2SPacket(deskCtx, 38));
            require(PrisonExitSelection.isActive(admin), "Desk action 38 did not start exit selection");

            // Move near gate, click floor once for preview, then cancel
            admin.setPos(GATE_FEET.getX() - 1.5, GATE_FEET.getY(), GATE_FEET.getZ() + 0.5);
            UUID token1 = activeSelectToken(admin);
            require(token1 != null, "Missing selection token");
            PrisonExitSelection.handleFloorClick(admin, token1, GATE_FLOOR);
            require(PrisonExitSelection.isActive(admin), "First click should preview, not close");
            require(!store.jail(baseJail.id()).hasReleaseOverride(), "Preview must not save yet");
            PrisonExitSelection.handleCancel(admin, token1);
            require(!PrisonExitSelection.isActive(admin), "Cancel did not end selection");
            require(!store.jail(baseJail.id()).hasReleaseOverride(), "Cancelled selection saved override");

            // Start again, preview, advance debounce, confirm
            admin.setPos(DESK_POS.getX() + 0.5, DESK_POS.getY(), DESK_POS.getZ() + 0.5);
            PrisonManagement.openDesk(admin);
            PrisonManagement.handle(admin, new PrisonRequestC2SPacket(activeDeskContext(admin), 38));
            admin.setPos(GATE_FEET.getX() - 1.5, GATE_FEET.getY(), GATE_FEET.getZ() + 0.5);
            UUID token2 = activeSelectToken(admin);
            PrisonExitSelection.handleFloorClick(admin, token2, GATE_FLOOR);
            backdateSelectPreview(admin, PrisonExitSelection.CONFIRM_DELAY_TICKS + 2);
            PrisonExitSelection.handleFloorClick(admin, token2, GATE_FLOOR);
            require(!PrisonExitSelection.isActive(admin), "Confirmed selection did not close");

            PermanentJail updated = store.jail(baseJail.id());
            require(GATE_FEET.equals(updated.releaseOverride()),
                    "Expected override " + GATE_FEET + ", got " + updated.releaseOverride());

            // Verify occupied prisoners did NOT move and sentences were NOT reset
            require(inmateP1.blockPosition().equals(p1Before), "InmateOne moved early");
            require(inmateP2.blockPosition().equals(p2Before), "InmateTwo moved early");
            require(resident1.blockPosition().equals(r1Before), "Resident1 moved early");
            require(resident2.blockPosition().equals(r2Before), "Resident2 moved early");
            require(JailService.remainingTicks(inmateP1) == p1RemBefore,
                    "InmateOne sentence changed");
            require(JailService.remainingTicks(inmateP2) == p2RemBefore,
                    "InmateTwo sentence changed");

            // Desk-to-command sync
            f.forget(admin);
            require(f.run(admin, 3, "crime facility exit " + prefix + " show") == 1, "exit show after desk set failed");
            require(f.wasTold(admin, "mcacrime.facility.exit.show.manual"),
                    "Desk-to-command sync failed: " + f.toldTo(admin));
        });

        run.check("command_set_coords_relative_here_and_command_to_desk_sync", () -> {
            // Explicit coordinates
            require(f.run(admin, 3, "crime facility exit " + prefix + " set "
                    + GATE_FEET_2.getX() + " " + GATE_FEET_2.getY() + " " + GATE_FEET_2.getZ()) == 1,
                    "set <x> <y> <z> failed");
            require(GATE_FEET_2.equals(store.jail(baseJail.id()).releaseOverride()), "set <x> <y> <z> did not save");

            // Just outside prison boundary (1 block beyond max.X)
            require(f.run(admin, 3, "crime facility exit " + prefix + " set "
                    + BOUNDARY_FEET.getX() + " " + BOUNDARY_FEET.getY() + " " + BOUNDARY_FEET.getZ()) == 1,
                    "just-outside boundary spot should be accepted");
            require(BOUNDARY_FEET.equals(store.jail(baseJail.id()).releaseOverride()),
                    "boundary spot did not save");

            // Relative coordinates (~1 ~ ~)
            admin.setPos(GATE_FEET.getX() + 0.5, GATE_FEET.getY(), GATE_FEET.getZ() + 0.5);
            require(f.run(admin, 3, "crime facility exit " + prefix + " set ~1 ~ ~") == 1,
                    "relative coords set failed");
            require(GATE_FEET.east().equals(store.jail(baseJail.id()).releaseOverride()),
                    "relative coords resolved to wrong pos: " + store.jail(baseJail.id()).releaseOverride());

            // set here
            require(f.run(admin, 3, "crime facility exit " + prefix + " set here") == 1, "set here failed");
            // Step away from GATE_FEET so admin does not occupy the release point during inspection/release
            admin.setPos(19.5, 4.0, 26.5);
            PermanentJail live = store.jail(baseJail.id());
            require(GATE_FEET.equals(live.releaseOverride()), "set here did not save " + GATE_FEET);

            // Command-to-desk inspection & preserved automatic cell exits
            PrisonReleaseExit.Status st = PrisonReleaseExit.inspect(f.server, live);
            require(st.mode() == PrisonReleaseExit.Mode.MANUAL && GATE_FEET.equals(st.effectiveExit()),
                    "Command-to-desk status mismatch: " + st);
            for (PermanentJail.Slot slot : live.slots()) {
                require(!GATE_FEET.equals(slot.door()) && !GATE_FEET.equals(slot.stand()),
                        "Detected cell geometry should remain distinct from manual exit");
            }
        });

        run.check("unauthorized_ambiguous_stale_and_invalid_destinations_rejected", () -> {
            // Unauthorized player (perm 0, non-mayor)
            f.forget(nonOp);
            require(f.run(nonOp, 0, "crime facility exit " + prefix + " show") == 0,
                    "Unauthorized player allowed to show exit");
            require(f.run(nonOp, 0, "crime facility exit " + prefix + " set here") == 0,
                    "Unauthorized player allowed to set exit");
            require(f.run(nonOp, 0, "crime facility exit " + prefix + " reset") == 0,
                    "Unauthorized player allowed to reset exit");
            require(!PrisonExitSelection.begin(nonOp, store.jail(baseJail.id())),
                    "Unauthorized player allowed to begin exit selection");

            // Ambiguous ID rejection (add temporary second jail sharing first hex char)
            PermanentJail live = store.jail(baseJail.id());
            char firstHex = live.id().toString().charAt(0);
            UUID twinId = UUID.fromString(firstHex + "fffffff-1111-4111-8111-111111111111");
            if (twinId.equals(live.id())) {
                twinId = UUID.fromString(firstHex + "ffffffe-1111-4111-8111-111111111111");
            }
            PermanentJail twin = new PermanentJail(twinId, live.dimension(), -1, PermanentJail.Origin.PLAYER_BUILT,
                    new BlockPos(200, 4, 200), new BlockPos(204, 7, 204), new BlockPos(199, 4, 202),
                    List.of(new PermanentJail.Slot(0, new BlockPos(202, 4, 202), new BlockPos(200, 4, 202), true)),
                    0, PermanentJail.State.ACTIVE, "Ambiguous Twin", 10L, List.of());
            require(store.put(twin), "Failed to insert ambiguous twin");
            try {
                require(f.run(admin, 3, "crime facility exit " + firstHex + " show") == 0,
                        "Ambiguous ID prefix was not rejected");
            } finally {
                store.remove(twinId);
            }

            // Stale token rejected
            require(PrisonExitSelection.begin(admin, store.jail(baseJail.id())), "Begin failed");
            PrisonExitSelection.handleConfirm(admin, UUID.randomUUID());
            require(PrisonExitSelection.isActive(admin), "Wrong token should not consume active session");
            PrisonExitSelection.cancelQuietly(admin);

            // Invalid destinations
            BlockPos cellInside = live.slot(0).stand();
            require(PrisonReleaseExit.validate(f.level, store, live, cellInside, null)
                    == PrisonReleaseExit.Reason.INSIDE_CONFINEMENT, "Cell interior should be rejected");
            require(PrisonReleaseExit.validate(f.level, store, live, live.slot(0).door(), null)
                    == PrisonReleaseExit.Reason.INSIDE_CONFINEMENT, "Cell door should be rejected");
            require(PrisonReleaseExit.validate(f.level, store, live, new BlockPos(90, 4, 26), null)
                    == PrisonReleaseExit.Reason.TOO_FAR, ">48 blocks should be rejected");

            // Hazard (lava)
            BlockPos hazardPos = new BlockPos(44, 4, 26);
            f.set(hazardPos.getX(), hazardPos.getY(), hazardPos.getZ(), Blocks.LAVA.defaultBlockState());
            try {
                require(PrisonReleaseExit.validate(f.level, store, live, hazardPos, null)
                        == PrisonReleaseExit.Reason.HAZARD, "Lava should be rejected as HAZARD");
            } finally {
                f.set(hazardPos.getX(), hazardPos.getY(), hazardPos.getZ(), Blocks.AIR.defaultBlockState());
            }

            // No footing (air below)
            BlockPos noFoot = new BlockPos(44, 5, 26);
            require(PrisonReleaseExit.validate(f.level, store, live, noFoot, null)
                    == PrisonReleaseExit.Reason.NO_FOOTING, "Air below should be rejected as NO_FOOTING");

            // No clearance (solid stone at feet)
            BlockPos blocked = new BlockPos(44, 4, 28);
            f.set(blocked.getX(), blocked.getY(), blocked.getZ(), Blocks.STONE.defaultBlockState());
            try {
                require(PrisonReleaseExit.validate(f.level, store, live, blocked, null)
                        == PrisonReleaseExit.Reason.NO_CLEARANCE, "Solid block should be rejected as NO_CLEARANCE");
            } finally {
                f.set(blocked.getX(), blocked.getY(), blocked.getZ(), Blocks.AIR.defaultBlockState());
            }

            // Occupied spot
            BlockPos occPos = new BlockPos(44, 4, 30);
            LivingEntity blocker = f.vanilla(EntityType.VILLAGER, occPos.getX() + 0.5, occPos.getY(), occPos.getZ() + 0.5);
            try {
                require(PrisonReleaseExit.validate(f.level, store, live, occPos, null)
                        == PrisonReleaseExit.Reason.OCCUPIED, "Occupied spot should be rejected as OCCUPIED");
            } finally {
                Fixtures.discard(blocker);
            }

            // Unloaded chunk (within distance? wait: test far unloaded chunk won't force-load!)
            int chunksBefore = f.level.getChunkSource().getLoadedChunksCount();
            BlockPos unloadedPos = new BlockPos(4000, 4, 4000);
            PrisonReleaseExit.Reason farReason = PrisonReleaseExit.validate(f.level, store, live, unloadedPos, null);
            require(farReason == PrisonReleaseExit.Reason.TOO_FAR || farReason == PrisonReleaseExit.Reason.UNLOADED,
                    "Far unloaded spot should be rejected, got " + farReason);
            require(f.level.getChunkSource().getLoadedChunksCount() == chunksBefore,
                    "Validation force-loaded an unloaded chunk!");
        });

        run.check("all_four_cells_lawful_release_uses_manual_exit_players_and_mca_residents", () -> {
            // Cell 0 (Player 1 - time served)
            JailService.release(inmateP1, ReleaseReason.SENTENCE_SERVED);
            require(near(inmateP1.blockPosition(), GATE_FEET, 1),
                    "Cell 0 (time served) did not land at manual exit: " + inmateP1.blockPosition());
            inmateP1.setPos(14.5, 4.0, 26.5);

            // Cell 1 (Player 2 - admin /crime release)
            require(f.run(admin, 3, "crime release InmateTwo") == 1, "/crime release failed");
            require(near(inmateP2.blockPosition(), GATE_FEET, 1),
                    "Cell 1 (admin release) did not land at manual exit: " + inmateP2.blockPosition());
            inmateP2.setPos(14.5, 4.0, 28.5);

            // Cell 2 (MCA Resident 1 - time served)
            CustodyService.release(f.server, resident1.getUUID(), CustodyReleaseReason.SENTENCE_SERVED);
            require(near(resident1.blockPosition(), GATE_FEET, 1),
                    "Cell 2 (MCA resident time served) did not land at manual exit: " + resident1.blockPosition());
            resident1.setPos(15.5, 4.0, 22.5);

            // Cell 3 (MCA Resident 2 - admin / bail release)
            CustodyService.release(f.server, resident2.getUUID(), CustodyReleaseReason.ADMIN);
            require(near(resident2.blockPosition(), GATE_FEET, 1),
                    "Cell 3 (MCA resident admin release) did not land at manual exit: " + resident2.blockPosition());
            resident2.setPos(15.5, 4.0, 24.5);
        });

        run.check("subsequently_blocked_exit_retains_override_and_falls_back_safely", () -> {
            // Re-jail Player 1 & MCA Resident 1
            require(JailService.jail(inmateP1, 2400L, null), "Re-jail InmateOne failed");
            List<Integer> free = freeSlotIndices(store, store.jail(baseJail.id()));
            require(!free.isEmpty(), "No free slot for resident re-jail");
            jailResident(store.jail(baseJail.id()), free.get(0), resident1, UUID.randomUUID());

            // Block manual exit with lava + stone!
            f.set(GATE_FEET.getX(), GATE_FEET.getY(), GATE_FEET.getZ(), Blocks.LAVA.defaultBlockState());
            try {
                PermanentJail live = store.jail(baseJail.id());
                PrisonReleaseExit.Status st = PrisonReleaseExit.inspect(f.server, live);
                require(st.mode() == PrisonReleaseExit.Mode.MANUAL && st.usingFallback(),
                        "Expected MANUAL with fallback active when blocked with lava, got " + st);
                require(st.overrideHealth() == PrisonReleaseExit.Reason.HAZARD,
                        "Expected HAZARD fallback reason, got " + st.overrideHealth());
                require(GATE_FEET.equals(live.releaseOverride()), "Override should be retained during fallback");

                // Release both player and MCA resident: MUST NOT land in lava!
                JailService.release(inmateP1, ReleaseReason.SENTENCE_SERVED);
                CustodyService.release(f.server, resident1.getUUID(), CustodyReleaseReason.SENTENCE_SERVED);
                require(!inmateP1.blockPosition().equals(GATE_FEET), "Player teleported into lava!");
                require(!resident1.blockPosition().equals(GATE_FEET), "MCA resident teleported into lava!");
                require(GATE_FEET.equals(store.jail(baseJail.id()).releaseOverride()),
                        "Fallback release cleared saved override instead of retaining it");
            } finally {
                f.set(GATE_FEET.getX(), GATE_FEET.getY(), GATE_FEET.getZ(), Blocks.AIR.defaultBlockState());
            }

            // Clearing obstruction immediately restores MANUAL mode
            PrisonReleaseExit.Status restored = PrisonReleaseExit.inspect(f.server, store.jail(baseJail.id()));
            require(restored.mode() == PrisonReleaseExit.Mode.MANUAL,
                    "Clearing obstruction did not restore MANUAL mode: " + restored);
        });

        run.check("rescan_repair_retire_and_restore_preserve_manual_override", () -> {
            PermanentJail before = store.jail(baseJail.id());
            var preview = JailRescan.preview(f.level, before).orElseThrow();
            JailRescan.apply(f.level, preview);
            require(GATE_FEET.equals(store.jail(baseJail.id()).releaseOverride()),
                    "Rescan/repair lost releaseOverride");

            // Retire and restore
            var why = new PermanentJailStore.Retirement(f.level.getGameTime(), admin.getUUID(), admin.getScoreboardName(), "test");
            require(store.retire(store.jail(baseJail.id()), why), "Retire failed");
            PermanentJails.retired(f.server, store.jail(baseJail.id()), why);
            require(GATE_FEET.equals(store.jail(baseJail.id()).releaseOverride()),
                    "Retirement lost releaseOverride");
            String restoreErr = PermanentJails.restore(f.level, store.jail(baseJail.id()));
            require(restoreErr == null || restoreErr.isEmpty(), "Restore failed: " + restoreErr);
            require(store.jail(baseJail.id()).active(), "Restored prison is not ACTIVE");
            require(GATE_FEET.equals(store.jail(baseJail.id()).releaseOverride()),
                    "Restoration lost releaseOverride");
        });

        Fixtures.discard(resident1, resident2);
        f.remove(admin);
        f.remove(nonOp);
        f.remove(inmateP1);
        f.remove(inmateP2);
    }

    void runPhase1AfterRestart() {
        CrimeWorldData data = CrimeWorldData.get(f.server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        ServerPlayer admin = f.player("ExitAdmin", 19.5, 4.0, 26.5);
        f.server.getPlayerList().op(admin.getGameProfile());
        ServerPlayer inmate = f.player("InmateRestart", 14.5, 4.0, 26.5);

        PermanentJail[] holder = new PermanentJail[1];

        run.check("restart_persists_manual_override_and_four_cells", () -> {
            PermanentJail jail = store.jails().stream()
                    .filter(j -> PRISON_NAME.equals(j.name()))
                    .findFirst().orElse(null);
            require(jail != null, "Prison did not persist across restart");
            require(jail.slots().size() == 4, "Expected 4 cells after restart, got " + jail.slots().size());
            require(GATE_FEET.equals(jail.releaseOverride()),
                    "Manual release override lost across restart: " + jail.releaseOverride());
            PrisonReleaseExit.Status st = PrisonReleaseExit.inspect(f.server, jail);
            require(st.mode() == PrisonReleaseExit.Mode.MANUAL, "Expected MANUAL after restart, got " + st);
            holder[0] = jail;
        });

        PermanentJail jail = holder[0];
        String prefix = jail.id().toString().substring(0, 8);

        run.check("reset_restores_automatic_release_immediately", () -> {
            require(f.run(admin, 3, "crime facility exit " + prefix + " reset") == 1, "exit reset failed");
            PermanentJail after = store.jail(jail.id());
            require(!after.hasReleaseOverride(), "Reset did not clear releaseOverride");
            require(PrisonReleaseExit.inspect(f.server, after).mode() == PrisonReleaseExit.Mode.AUTOMATIC,
                    "Mode did not return to AUTOMATIC after reset");

            // Also verify desk action 39 reset path
            require(f.run(admin, 3, "crime facility exit " + prefix + " set "
                    + GATE_FEET.getX() + " " + GATE_FEET.getY() + " " + GATE_FEET.getZ()) == 1, "re-set failed");
            admin.setPos(DESK_POS.getX() + 0.5, DESK_POS.getY(), DESK_POS.getZ() + 0.5);
            PrisonManagement.openDesk(admin);
            PrisonManagement.handle(admin, new PrisonRequestC2SPacket(activeDeskContext(admin), 39));
            require(!store.jail(jail.id()).hasReleaseOverride(), "Desk action 39 did not reset override");

            // Next lawful release now uses automatic exit (NOT GATE_FEET)
            require(JailService.jail(inmate, 2400L, null), "Jail after reset failed");
            JailService.release(inmate, ReleaseReason.SENTENCE_SERVED);
            require(!near(inmate.blockPosition(), GATE_FEET, 1),
                    "Release after reset still used old manual exit: " + inmate.blockPosition());
        });

        run.check("deleted_prison_override_never_inherited_by_new_registration", () -> {
            require(f.run(admin, 3, "crime facility exit " + prefix + " set "
                    + GATE_FEET.getX() + " " + GATE_FEET.getY() + " " + GATE_FEET.getZ()) == 1, "set before delete failed");
            var why = new PermanentJailStore.Retirement(f.level.getGameTime(), admin.getUUID(), admin.getScoreboardName(), "test");
            require(store.retire(store.jail(jail.id()), why), "Retire before delete failed");
            PermanentJails.retired(f.server, store.jail(jail.id()), why);
            UUID oldId = jail.id();
            store.remove(oldId);
            require(store.jail(oldId) == null, "Old prison not removed");

            PermanentJails.Registration fresh = PermanentJails.register(
                    f.level, ORIGIN, ORIGIN.offset(16, 3, 12), PRISON_NAME + " Rebuilt", PermanentJail.Origin.PLAYER_BUILT);
            require(fresh.jail() != null, "Fresh re-registration failed: " + fresh.refusalKey());
            require(!fresh.jail().id().equals(oldId), "Fresh registration reused deleted UUID");
            require(!fresh.jail().hasReleaseOverride(),
                    "Fresh registration inherited deleted prison's releaseOverride!");
        });

        f.remove(admin);
        f.remove(inmate);
    }

    private static List<Integer> freeSlotIndices(PermanentJailStore store, PermanentJail jail) {
        var taken = store.occupancy().stream()
                .filter(o -> o.jailId().equals(jail.id()))
                .map(CellOccupancy::slot)
                .collect(java.util.stream.Collectors.toSet());
        var out = new java.util.ArrayList<Integer>();
        for (PermanentJail.Slot s : jail.slots()) {
            if (!taken.contains(s.index())) out.add(s.index());
        }
        return out;
    }

    private void jailResident(PermanentJail jail, int slotIndex, LivingEntity mob, UUID sentenceId) {
        CrimeWorldData data = CrimeWorldData.get(f.server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        BlockPos stand = jail.slot(slotIndex).stand();
        mob.setPos(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
        long now = f.level.getGameTime();
        require(CustodyService.captureNpcLawful(f.server, mob,
                CustodyOwner.jail(Math.max(0, jail.villageId()), stand, jail.dimension()),
                stand, jail.dimension()).ok(), "captureNpcLawful failed for slot " + slotIndex);
        var rec = data.getCustody(mob.getUUID());
        rec.setSentenceId(sentenceId);
        rec.setRemainingJailTicks(2400L);
        require(store.claim(new CellOccupancy(jail.id(), slotIndex, mob.getUUID(), sentenceId, true, now, now), now),
                "claim failed for slot " + slotIndex);
        require(PermanentJails.onArrived(f.server, mob.getUUID(), sentenceId), "onArrived failed for slot " + slotIndex);
    }

    private static void buildFourCellPrison(ServerLevel level, BlockPos o) {
        var stone = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        // Outer shell 17x4x13: x=0..16, y=0..3, z=0..12
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 12; z++) {
                level.setBlock(o.offset(x, -1, z), stone, 2);
                for (int y = 0; y <= 3; y++) {
                    boolean shell = y == 3 || x == 0 || x == 16 || z == 0 || z == 12;
                    level.setBlock(o.offset(x, y, z), shell ? stone : air, 2);
                }
            }
        }
        // Public entrance on West wall at x=0, z=6, y=0..1
        level.setBlock(o.offset(0, 0, 6), air, 2);
        level.setBlock(o.offset(0, 1, 6), air, 2);

        // Interior cell partition walls:
        // North cells: z=0..4 (corridor wall z=4, divider x=8)
        // South cells: z=8..12 (corridor wall z=8, divider x=8)
        for (int y = 0; y <= 2; y++) {
            for (int x = 1; x <= 15; x++) {
                level.setBlock(o.offset(x, y, 4), stone, 2);
                level.setBlock(o.offset(x, y, 8), stone, 2);
            }
            for (int z = 1; z <= 3; z++) {
                level.setBlock(o.offset(8, y, z), stone, 2);
            }
            for (int z = 9; z <= 11; z++) {
                level.setBlock(o.offset(8, y, z), stone, 2);
            }
        }

        // 4 iron cell doors opening into central corridor (z=5..7)
        placeIronDoor(level, o.offset(4, 0, 4), Direction.SOUTH);
        placeIronDoor(level, o.offset(12, 0, 4), Direction.SOUTH);
        placeIronDoor(level, o.offset(4, 0, 8), Direction.NORTH);
        placeIronDoor(level, o.offset(12, 0, 8), Direction.NORTH);

        // 4 beds inside the 4 cells
        placeBed(level, o.offset(2, 0, 2), Direction.NORTH);
        placeBed(level, o.offset(10, 0, 2), Direction.NORTH);
        placeBed(level, o.offset(2, 0, 10), Direction.SOUTH);
        placeBed(level, o.offset(10, 0, 10), Direction.SOUTH);
    }

    private static void placeIronDoor(ServerLevel level, BlockPos lower, Direction facing) {
        var base = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
        level.setBlock(lower, base.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 2);
        level.setBlock(lower.above(), base.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
    }

    private static void placeBed(ServerLevel level, BlockPos foot, Direction facing) {
        var base = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing);
        level.setBlock(foot, base.setValue(BedBlock.PART, BedPart.FOOT), 2);
        level.setBlock(foot.relative(facing), base.setValue(BedBlock.PART, BedPart.HEAD), 2);
    }

    private static boolean near(BlockPos a, BlockPos b, int radius) {
        return Math.abs(a.getX() - b.getX()) <= radius
                && Math.abs(a.getY() - b.getY()) <= radius
                && Math.abs(a.getZ() - b.getZ()) <= radius;
    }

    private static Object invokeRecord(Object record, String name) throws Exception {
        var m = record.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(record);
    }

    private static UUID activeDeskContext(ServerPlayer player) throws Exception {
        Field f = PrisonManagement.class.getDeclaredField("sessions");
        f.setAccessible(true);
        Object session = ((Map<?, ?>) f.get(null)).get(player);
        if (session == null) return null;
        return (UUID) invokeRecord(session, "context");
    }

    private static UUID activeSelectToken(ServerPlayer player) throws Exception {
        Field f = PrisonExitSelection.class.getDeclaredField("SESSIONS");
        f.setAccessible(true);
        Object session = ((Map<?, ?>) f.get(null)).get(player);
        if (session == null) return null;
        return (UUID) invokeRecord(session, "token");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void backdateSelectPreview(ServerPlayer player, long deltaTicks) throws Exception {
        Field f = PrisonExitSelection.class.getDeclaredField("SESSIONS");
        f.setAccessible(true);
        Map map = (Map) f.get(null);
        Object s = map.get(player);
        if (s == null) return;
        var cls = s.getClass();
        var ctor = cls.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object rebuilt = ctor.newInstance(
                invokeRecord(s, "token"),
                invokeRecord(s, "jailId"),
                invokeRecord(s, "prisonName"),
                invokeRecord(s, "dimension"),
                invokeRecord(s, "previewFloor"),
                invokeRecord(s, "previewFeet"),
                invokeRecord(s, "previewReason"),
                ((Long) invokeRecord(s, "previewedAt")) - deltaTicks,
                invokeRecord(s, "expiresAt"));
        map.put(player, rebuilt);
    }
}
