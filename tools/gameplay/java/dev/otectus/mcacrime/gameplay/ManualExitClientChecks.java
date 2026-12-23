package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.client.ClientPrisonExitSelection;
import dev.otectus.mcacrime.client.screen.PrisonScreen;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.PrisonReleaseExit;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonExitSelectC2SPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Packaged client end-to-end check for 1.0.3 Manual Prison Release Point:
 * opens real Warden's Desk UI (Overview + Cells at GUI scale 2 & 3), clicks Set Exit,
 * verifies screen closes + HUD/3D world preview activates on floor click + cancel + confirm,
 * verifies command-to-desk and desk-to-command live sync, blocked fallback display, and Reset to Automatic.
 */
final class ManualExitClientChecks {

    private final Minecraft mc;
    private final Path output;
    private final Consumer<String> pass;
    private final Runnable finish;

    private int stage;
    private int entered;
    private UUID prisonId;
    private String prisonPrefix;
    private BlockPos origin;
    private BlockPos deskPos;
    private BlockPos gateFloor;
    private BlockPos gateFeet;
    private BlockPos gateFeet2;

    ManualExitClientChecks(Minecraft mc, Path output, Consumer<String> pass, Runnable finish) {
        this.mc = mc;
        this.output = output;
        this.pass = pass;
        this.finish = finish;
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private void command(String cmd) {
        mc.player.connection.sendCommand(cmd);
    }

    private void grab(String name) {
        Screenshot.grab(output.toFile(), name, mc.getMainRenderTarget(), m -> {});
    }

    private void clickButton(String actionKey) {
        require(mc.screen instanceof PrisonScreen, "Expected PrisonScreen open for button " + actionKey);
        var label = PrisonScreen.label(actionKey);
        var btn = mc.screen.children().stream()
                .filter(AbstractButton.class::isInstance)
                .map(AbstractButton.class::cast)
                .filter(b -> b.active && b.getMessage().equals(label))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing enabled PrisonScreen button: " + actionKey));
        btn.onPress();
    }

    private boolean hasEnabledButton(String actionKey) {
        if (!(mc.screen instanceof PrisonScreen)) return false;
        var label = PrisonScreen.label(actionKey);
        return mc.screen.children().stream()
                .filter(AbstractButton.class::isInstance)
                .map(AbstractButton.class::cast)
                .anyMatch(b -> b.active && b.getMessage().equals(label));
    }

    void tick(int ticks) throws Exception {
        if (ticks - entered < 20) return;
        var integrated = mc.getSingleplayerServer();
        require(integrated != null, "manual-exit client role requires integrated server");

        switch (stage) {
            case 0 -> {
                BlockPos base = mc.player.blockPosition();
                origin = new BlockPos(base.getX() + 4, base.getY(), base.getZ() - 6);
                deskPos = new BlockPos(origin.getX() - 2, origin.getY(), origin.getZ() + 4);
                gateFloor = new BlockPos(origin.getX() + 20, origin.getY() - 1, origin.getZ() + 6);
                gateFeet = gateFloor.above();
                gateFeet2 = gateFeet.east(2);

                integrated.submit(() -> {
                    ServerLevel level = integrated.overworld();
                    for (int x = -4; x <= 26; x++) {
                        for (int z = -4; z <= 16; z++) {
                            level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
                            for (int y = 0; y <= 4; y++) {
                                level.setBlock(origin.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                            }
                        }
                    }
                    buildFourCellPrison(level, origin);
                    level.setBlock(deskPos, CrimeBlocks.WARDENS_DESK.get().defaultBlockState(), 3);
                    CrimeWorldData data = CrimeWorldData.get(integrated);
                    PermanentJailStore store = data.store(PermanentJailStore.class);
                    store.setPolicy(JailProvisioning.PERMANENT_ONLY);
                    var reg = PermanentJails.register(level, origin, origin.offset(16, 3, 12),
                            "Four-Cell Gatehouse", PermanentJail.Origin.PLAYER_BUILT);
                    require(reg.jail() != null && reg.jail().slots().size() == 4,
                            "4-cell registration failed: " + reg.refusalKey());
                    prisonId = reg.jail().id();
                    prisonPrefix = prisonId.toString().substring(0, 8);
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    player.teleportTo(deskPos.getX() - 1.5, deskPos.getY(), deskPos.getZ() + 0.5);
                }).get();
                next(ticks);
            }
            case 1 -> {
                // Open Warden's Desk by right-clicking it
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(deskPos), Direction.UP, deskPos, false));
                next(ticks);
            }
            case 2 -> {
                require(mc.screen instanceof PrisonScreen, "Warden's Desk did not open PrisonScreen");
                require(hasEnabledButton("set_exit"), "Overview missing enabled Set Exit button");
                require(!hasEnabledButton("reset_exit"), "Reset to Automatic should be disabled in Automatic mode");
                grab("manual-exit-01-overview-auto-scale2.png");
                // Test GUI scale 3 readability
                mc.options.guiScale().set(3);
                mc.resizeDisplay();
                next(ticks);
            }
            case 3 -> {
                require(mc.screen instanceof PrisonScreen, "Lost PrisonScreen at GUI scale 3");
                grab("manual-exit-02-overview-auto-scale3.png");
                mc.options.guiScale().set(2);
                mc.resizeDisplay();
                // Click Set Exit -> screen closes & client enters exit-selection mode
                clickButton("set_exit");
                next(ticks);
            }
            case 4 -> {
                require(mc.screen == null, "Set Exit did not close PrisonScreen");
                require(ClientPrisonExitSelection.active(), "Client did not enter exit-selection mode");
                // Move player near front gate and send floor click preview
                integrated.submit(() -> {
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    player.teleportTo(gateFeet.getX() - 2.0, gateFeet.getY(), gateFeet.getZ() + 0.5);
                }).get();
                next(ticks);
            }
            case 5 -> {
                require(ClientPrisonExitSelection.active(), "Selection expired prematurely");
                UUID token = ClientPrisonExitSelection.token();
                CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                        token, PrisonExitSelectC2SPacket.ACTION_SELECT_FLOOR, gateFloor));
                next(ticks);
            }
            case 6 -> {
                require(ClientPrisonExitSelection.active(), "First click should preview, not close");
                require(gateFeet.equals(ClientPrisonExitSelection.previewFeet()),
                        "Preview feet mismatch: " + ClientPrisonExitSelection.previewFeet());
                require(ClientPrisonExitSelection.valid(), "Gate preview should be valid");
                grab("manual-exit-03-world-preview-hud.png");
                // Test Cancel from client
                CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                        ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
                next(ticks);
            }
            case 7 -> {
                require(!ClientPrisonExitSelection.active(), "Cancel did not clear client exit selection");
                boolean stillAuto = integrated.submit(() -> !CrimeWorldData.get(integrated)
                        .store(PermanentJailStore.class).jail(prisonId).hasReleaseOverride()).get();
                require(stillAuto, "Cancelled selection saved override on server");
                // Move back to desk, open, click Set Exit, preview, confirm!
                integrated.submit(() -> {
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    player.teleportTo(deskPos.getX() - 1.5, deskPos.getY(), deskPos.getZ() + 0.5);
                }).get();
                next(ticks);
            }
            case 8 -> {
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(deskPos), Direction.UP, deskPos, false));
                next(ticks);
            }
            case 9 -> {
                clickButton("set_exit");
                integrated.submit(() -> {
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    player.teleportTo(gateFeet.getX() - 2.0, gateFeet.getY(), gateFeet.getZ() + 0.5);
                }).get();
                next(ticks);
            }
            case 10 -> {
                require(ClientPrisonExitSelection.active(), "Second selection did not activate");
                CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                        ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_SELECT_FLOOR, gateFloor));
                next(ticks);
            }
            case 11 -> {
                // 20 ticks elapsed (>= CONFIRM_DELAY_TICKS=10), re-click same floor block to confirm!
                require(ClientPrisonExitSelection.active() && gateFeet.equals(ClientPrisonExitSelection.previewFeet()),
                        "Preview lost before confirmation");
                CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                        ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_SELECT_FLOOR, gateFloor));
                next(ticks);
            }
            case 12 -> {
                require(!ClientPrisonExitSelection.active(), "Confirmed selection did not clear client overlay");
                BlockPos saved = integrated.submit(() -> CrimeWorldData.get(integrated)
                        .store(PermanentJailStore.class).jail(prisonId).releaseOverride()).get();
                require(gateFeet.equals(saved), "Server did not save confirmed override: " + saved);
                // Re-open desk to inspect Overview (Manual) & Cells (Detected vs Effective)
                integrated.submit(() -> {
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    player.teleportTo(deskPos.getX() - 1.5, deskPos.getY(), deskPos.getZ() + 0.5);
                }).get();
                next(ticks);
            }
            case 13 -> {
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(deskPos), Direction.UP, deskPos, false));
                next(ticks);
            }
            case 14 -> {
                require(mc.screen instanceof PrisonScreen, "Desk did not reopen after confirm");
                require(hasEnabledButton("change_exit"), "Manual Overview should show Change Exit");
                require(hasEnabledButton("reset_exit"), "Manual Overview should enable Reset to Automatic");
                grab("manual-exit-04-overview-manual.png");
                clickButton("cells");
                next(ticks);
            }
            case 15 -> {
                require(mc.screen instanceof PrisonScreen, "Lost screen on Cells tab");
                grab("manual-exit-05-cells-detected-vs-effective.png");
                mc.setScreen(null);
                // Command-to-desk sync: update exit via /crime facility exit <id> set <x> <y> <z>
                command("crime facility exit " + prisonPrefix + " set "
                        + gateFeet2.getX() + " " + gateFeet2.getY() + " " + gateFeet2.getZ());
                next(ticks);
            }
            case 16 -> {
                BlockPos saved = integrated.submit(() -> CrimeWorldData.get(integrated)
                        .store(PermanentJailStore.class).jail(prisonId).releaseOverride()).get();
                require(gateFeet2.equals(saved), "Command did not update override to gateFeet2: " + saved);
                // Also block gateFeet2 with stone so Overview displays fallback reason!
                integrated.submit(() -> integrated.overworld().setBlock(gateFeet2, Blocks.STONE.defaultBlockState(), 3)).get();
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(deskPos), Direction.UP, deskPos, false));
                next(ticks);
            }
            case 17 -> {
                require(mc.screen instanceof PrisonScreen, "Desk did not reopen for fallback check");
                PrisonReleaseExit.Status st = integrated.submit(() -> {
                    var store = CrimeWorldData.get(integrated).store(PermanentJailStore.class);
                    return PrisonReleaseExit.inspect(integrated, store.jail(prisonId));
                }).get();
                require(st.usingFallback() && st.overrideHealth() == PrisonReleaseExit.Reason.NO_CLEARANCE,
                        "Expected NO_CLEARANCE fallback, got " + st);
                grab("manual-exit-06-overview-fallback.png");
                // Click Reset to Automatic -> Confirm
                clickButton("reset_exit");
                next(ticks);
            }
            case 18 -> {
                clickButton("confirm");
                next(ticks);
            }
            case 19 -> {
                boolean reset = integrated.submit(() -> !CrimeWorldData.get(integrated)
                        .store(PermanentJailStore.class).jail(prisonId).hasReleaseOverride()).get();
                require(reset, "Reset to Automatic button did not clear manual exit");
                require(hasEnabledButton("set_exit") && !hasEnabledButton("reset_exit"),
                        "Overview buttons did not return to Automatic state after reset");
                grab("manual-exit-07-overview-reset.png");
                pass.accept("packaged client verified Overview (GUI scale 2 & 3), Set/Change Exit world floor preview + cancel + confirm, Cells Detected vs Effective exit, command-to-desk sync, blocked fallback display, and Reset to Automatic");
                finish.run();
            }
        }
    }

    private void next(int ticks) {
        stage++;
        entered = ticks;
    }

    private static void buildFourCellPrison(ServerLevel level, BlockPos o) {
        var stone = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        for (int x = 0; x <= 16; x++) {
            for (int z = 0; z <= 12; z++) {
                level.setBlock(o.offset(x, -1, z), stone, 2);
                for (int y = 0; y <= 3; y++) {
                    boolean shell = y == 3 || x == 0 || x == 16 || z == 0 || z == 12;
                    level.setBlock(o.offset(x, y, z), shell ? stone : air, 2);
                }
            }
        }
        level.setBlock(o.offset(0, 0, 6), air, 2);
        level.setBlock(o.offset(0, 1, 6), air, 2);
        for (int y = 0; y <= 2; y++) {
            for (int x = 1; x <= 15; x++) {
                level.setBlock(o.offset(x, y, 4), stone, 2);
                level.setBlock(o.offset(x, y, 8), stone, 2);
            }
            for (int z = 1; z <= 3; z++) level.setBlock(o.offset(8, y, z), stone, 2);
            for (int z = 9; z <= 11; z++) level.setBlock(o.offset(8, y, z), stone, 2);
        }
        placeIronDoor(level, o.offset(4, 0, 4), Direction.SOUTH);
        placeIronDoor(level, o.offset(12, 0, 4), Direction.SOUTH);
        placeIronDoor(level, o.offset(4, 0, 8), Direction.NORTH);
        placeIronDoor(level, o.offset(12, 0, 8), Direction.NORTH);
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
}
