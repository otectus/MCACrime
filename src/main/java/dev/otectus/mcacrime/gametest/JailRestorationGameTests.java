package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.FacilityActionResult;
import dev.otectus.mcacrime.facility.FacilityAssignment;
import dev.otectus.mcacrime.facility.FacilityRole;
import dev.otectus.mcacrime.facility.JailDeletion;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.PrisonManagement;
import dev.otectus.mcacrime.facility.PrisonRecords;
import dev.otectus.mcacrime.facility.PrisonReleaseExit;
import dev.otectus.mcacrime.facility.TownsteadBuildingRef;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailRegistry;
import dev.otectus.mcacrime.network.PrisonPageS2CPacket;
import dev.otectus.mcacrime.network.PrisonRequestC2SPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * End-to-end GameTest regression suite for 1.0.5 permanent-jail retirement and restoration across
 * both {@code /crime facility} commands and the Warden's Desk ({@link PrisonManagement}).
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JailRestorationGameTests {

    private static final int VILLAGE = 2;

    private JailRestorationGameTests() {}

    /** Built 2-cell player-built secondary jail structure with known coordinates for surgical fault injection. */
    private record TwoCellRig(
            BlockPos origin,
            BlockPos min,
            BlockPos max,
            BlockPos door0,
            BlockPos door1,
            BlockPos bed0Foot,
            BlockPos bed0Head,
            BlockPos bed1Foot,
            BlockPos bed1Head,
            BlockPos stand0,
            BlockPos stand1,
            BlockPos dividingWall,
            BlockPos outerWall0,
            BlockPos corridor0,
            BlockPos manualExitSpot) {}

    private static TwoCellRig buildTwoCellJail(ServerLevel level, BlockPos origin) {
        // Clear & lay solid stone-brick platform across x=0..8, z=0..6, y=0 (floor), air y=1..4
        for (int x = -1; x <= 9; x++) {
            for (int z = -1; z <= 7; z++) {
                level.setBlock(origin.offset(x, 0, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
                for (int y = 1; y <= 4; y++) {
                    level.setBlock(origin.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        // Build enclosed 2-cell jail at x=0..8, z=0..3, y=1..2 with ceiling at y=3:
        // Cell 0 interior: x=1..3, z=1..2; dividing wall x=4; Cell 1 interior: x=5..7, z=1..2.
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 3; z++) {
                boolean perimeter = x == 0 || x == 8 || z == 0 || z == 3;
                boolean divider = x == 4;
                if (perimeter || divider) {
                    level.setBlock(origin.offset(x, 1, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
                    level.setBlock(origin.offset(x, 2, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
                }
                level.setBlock(origin.offset(x, 3, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            }
        }
        BlockPos door0 = origin.offset(2, 1, 3);
        BlockPos door1 = origin.offset(6, 1, 3);
        placeIronDoor(level, door0, Direction.SOUTH);
        placeIronDoor(level, door1, Direction.SOUTH);

        BlockPos bed0Foot = origin.offset(1, 1, 2);
        BlockPos bed0Head = origin.offset(1, 1, 1);
        BlockPos bed1Foot = origin.offset(7, 1, 2);
        BlockPos bed1Head = origin.offset(7, 1, 1);
        placeBed(level, bed0Foot, bed0Head, Direction.NORTH);
        placeBed(level, bed1Foot, bed1Head, Direction.NORTH);

        return new TwoCellRig(
                origin,
                origin.offset(0, 1, 0),
                origin.offset(8, 3, 3),
                door0, door1,
                bed0Foot, bed0Head, bed1Foot, bed1Head,
                origin.offset(2, 1, 2),
                origin.offset(6, 1, 2),
                origin.offset(4, 1, 2),
                origin.offset(0, 1, 2),
                origin.offset(2, 1, 4),
                origin.offset(4, 1, 6));
    }

    private static void clearRig(ServerLevel level, TwoCellRig rig) {
        for (int x = -1; x <= 9; x++) {
            for (int z = -1; z <= 7; z++) {
                for (int y = 1; y <= 4; y++) {
                    level.setBlock(rig.origin().offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    private static void placeIronDoor(ServerLevel level, BlockPos lower, Direction facing) {
        BlockState base = Blocks.IRON_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.OPEN, false);
        level.setBlock(lower, base.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 2);
        level.setBlock(lower.above(), base.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
    }

    private static void placeBed(ServerLevel level, BlockPos foot, BlockPos head, Direction facing) {
        BlockState base = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing);
        level.setBlock(foot, base.setValue(BedBlock.PART, BedPart.FOOT), 2);
        level.setBlock(head, base.setValue(BedBlock.PART, BedPart.HEAD), 2);
    }

    private static PermanentJail surveyAndRegister(GameTestHelper helper, ServerLevel level, TwoCellRig rig, String name) {
        var store = CrimeWorldData.get(level.getServer()).store(PermanentJailStore.class);
        var reg = PermanentJails.register(level, rig.min(), rig.max(), name, PermanentJail.Origin.PLAYER_BUILT);
        helper.assertTrue(reg.jail() != null, "Expected valid 2-cell register, refusal=" + reg.refusalKey() + " findings=" + reg.findings());
        helper.assertTrue(reg.jail().slots().size() == 2, "Expected 2 cells, got " + reg.jail().slots().size());
        PermanentJail tagged = store.jail(reg.jail().id()).withVillageId(VILLAGE);
        helper.assertTrue(store.put(tagged), "tag villageId failed");
        return store.jail(tagged.id());
    }

    @SuppressWarnings("unchecked")
    private static void removeManualAnchor(CrimeWorldData data, JailAnchor target) {
        try {
            var field = CrimeWorldData.class.getDeclaredField("jailAnchors");
            field.setAccessible(true);
            ((List<JailAnchor>) field.get(data)).remove(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private record DeskViewer(ServerPlayer player, List<PrisonPageS2CPacket> packets) {
        PrisonPageS2CPacket last() {
            return packets.isEmpty() ? null : packets.get(packets.size() - 1);
        }
    }

    @SuppressWarnings("unchecked")
    private static DeskViewer spawnOpViewer(ServerLevel level, BlockPos at, String name) {
        List<PrisonPageS2CPacket> captured = new ArrayList<>();
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
                capturePage(packet, captured);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                capturePage(packet, captured);
            }
        };
        new EmbeddedChannel(connection);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile) {
            @Override
            public boolean hasPermissions(int perm) {
                return true;
            }
        };
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), connection, player) {
            @Override
            public void send(Packet<?> packet) {
                capturePage(packet, captured);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                capturePage(packet, captured);
            }
        };
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        try {
            var list = PlayerList.class.getDeclaredField("players");
            var map = PlayerList.class.getDeclaredField("playersByUUID");
            list.setAccessible(true);
            map.setAccessible(true);
            var pl = level.getServer().getPlayerList();
            ((List<ServerPlayer>) list.get(pl)).add(player);
            ((Map<UUID, ServerPlayer>) map.get(pl)).put(player.getUUID(), player);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        return new DeskViewer(player, captured);
    }

    private static void capturePage(Packet<?> packet, List<PrisonPageS2CPacket> out) {
        if (!(packet instanceof ClientboundCustomPayloadPacket cp)) return;
        if (!McaCrime.id("main").equals(cp.getIdentifier())) return;
        FriendlyByteBuf buf = cp.getData();
        if (buf.readableBytes() < 20) return;
        try {
            buf.readUnsignedByte();
            PrisonPageS2CPacket decoded = PrisonPageS2CPacket.decode(buf);
            if (decoded != null && decoded.context() != null && buf.readableBytes() == 0) {
                out.add(decoded);
            }
        } catch (RuntimeException ignored) {
            // Non-PrisonPageS2CPacket message on main channel.
        }
    }

    @SuppressWarnings("unchecked")
    private static void removeViewer(ServerLevel level, DeskViewer viewer) {
        try {
            var list = PlayerList.class.getDeclaredField("players");
            var map = PlayerList.class.getDeclaredField("playersByUUID");
            list.setAccessible(true);
            map.setAccessible(true);
            var pl = level.getServer().getPlayerList();
            ((List<ServerPlayer>) list.get(pl)).remove(viewer.player());
            ((Map<UUID, ServerPlayer>) map.get(pl)).remove(viewer.player().getUUID());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static int runFacility(ServerLevel level, BlockPos at, String suffix, List<String> lines) {
        lines.clear();
        CommandSource recorder = new CommandSource() {
            @Override public void sendSystemMessage(Component msg) { lines.add(msg.getString()); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        CommandSourceStack source = new CommandSourceStack(
                recorder, Vec3.atCenterOf(at), Vec2.ZERO, level, 4, "Ops", Component.literal("Ops"),
                level.getServer(), null);
        try {
            return level.getServer().getCommands().getDispatcher().execute("crime facility " + suffix, source);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(suffix, e);
        }
    }

    /** Full lifecycle: retire & restore via both command and Warden's Desk, multiplayer live sync, and restart persistence. */
    @GameTest(template = "platform", timeoutTicks = 200, batch = "jail_restore_lifecycle")
    public static void retiredSecondaryJailRestoresViaCommandAndWardensDesk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        var records = PrisonRecords.of(server);
        CompoundTag savedStore = new CompoundTag();
        CompoundTag savedRecords = new CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        TwoCellRig rig = buildTwoCellJail(level, helper.absolutePos(new BlockPos(0, 12, 0)));
        DeskViewer actor = null;
        DeskViewer bystander = null;
        try {
            PermanentJail jail = surveyAndRegister(helper, level, rig, "Stagharbor Annex");
            UUID jailId = jail.id();
            String shortId = jailId.toString().substring(0, 8);
            helper.assertTrue(store.setPriorityDetailed(jail, PermanentJailStore.Priority.SECONDARY).ok(), "set secondary");
            // Disable cell #1 and set custom rules + manual exit to verify full metadata preservation.
            jail = store.jail(jailId);
            List<PermanentJail.Slot> withDisabled = jail.slots().stream()
                    .map(s -> s.index() == 1 ? s.withDisabled(true) : s).toList();
            helper.assertTrue(store.put(jail.withSlots(withDisabled)), "disable cell 1");
            helper.assertTrue(store.setReleaseOverride(store.jail(jailId), rig.manualExitSpot()), "set manual exit");
            PrisonRecords.Rules initialRules = records.rules(jailId);

            // 1) Command retire -> verify retired capacity breakdown (1 ready, 1 disabled, 0 damaged, 0 unloaded).
            List<String> out = new ArrayList<>();
            int retireRes = runFacility(level, rig.origin(), "retire " + shortId, out);
            if (retireRes == 0 && JailDeletion.checking(server)) {
                helper.runAfterDelay(2, () -> retiredSecondaryJailRestoresViaCommandAndWardensDesk(helper));
                return;
            }
            helper.assertTrue(retireRes == 1, "cmd retire: " + out);
            PermanentJail retired = store.jail(jailId);
            helper.assertTrue(retired.state() == PermanentJail.State.RETIRED, "expected RETIRED");
            var cap = PermanentJails.capacity(server, retired, store);
            helper.assertTrue(cap.available() == 1 && cap.disabled() == 1 && cap.damaged() == 0 && cap.unknown() == 0,
                    "retired capacity wrong: " + cap);
            helper.assertTrue(runFacility(level, rig.origin(), "inspect " + shortId, out) == 1, "inspect failed");
            helper.assertTrue(out.stream().anyMatch(s -> s.contains("1 ready") && s.contains("1 disabled")),
                    "inspect missing cell breakdown: " + out);

            // 2) Command restore -> verify UUID, slots, disabled flag, priority, exit, rules, and history preserved.
            helper.assertTrue(runFacility(level, rig.origin(), "restore " + shortId, out) == 1, "cmd restore: " + out);
            PermanentJail afterCmd = store.jail(jailId);
            helper.assertTrue(afterCmd.state() == PermanentJail.State.ACTIVE, "expected ACTIVE after cmd restore");
            helper.assertTrue(afterCmd.id().equals(jailId), "UUID changed");
            helper.assertTrue(afterCmd.slots().size() == 2 && !afterCmd.slot(0).disabled() && afterCmd.slot(1).disabled(),
                    "disabled slot state lost");
            helper.assertTrue(store.priority(jailId) == PermanentJailStore.Priority.SECONDARY, "priority lost");
            helper.assertTrue(rig.manualExitSpot().equals(afterCmd.releaseOverride()), "manual exit lost");
            helper.assertTrue(initialRules.equals(records.rules(jailId)), "rules lost");
            helper.assertTrue(records.last(jailId, "restored") != null, "missing restored history entry");

            // 3) Warden's Desk retire & restore with TWO online viewers verifying immediate sync & tab auto-switch.
            actor = spawnOpViewer(level, rig.manualExitSpot(), "WardenActor");
            bystander = spawnOpViewer(level, rig.manualExitSpot(), "WardenPeer");
            PrisonManagement.openDesk(actor.player());
            PrisonManagement.openDesk(bystander.player());
            helper.assertTrue(actor.last() != null && bystander.last() != null, "both viewers receive initial page");
            int peerPacketsBefore = bystander.packets().size();

            // Actor retires active jail via desk (action 11).
            PrisonManagement.handle(actor.player(), new PrisonRequestC2SPacket(actor.last().context(), 11));
            PrisonPageS2CPacket retiredResp = actor.last();
            helper.assertTrue(retiredResp.notice() != null && retiredResp.notice().isSuccess()
                    && FacilityActionResult.Code.RETIRED.messageKey().equals(retiredResp.notice().key()),
                    "expected RETIRED notice: " + retiredResp.notice());
            helper.assertTrue(bystander.packets().size() > peerPacketsBefore, "bystander not refreshed on retire");

            // Actor switches to Retired tab (action 4) and verifies retired ready/disabled counts + Cells view availability.
            PrisonManagement.handle(actor.player(), new PrisonRequestC2SPacket(actor.last().context(), 4));
            PrisonPageS2CPacket retiredTab = actor.last();
            helper.assertTrue(retiredTab.filter() == 1 && retiredTab.status().contains("RETIRED")
                    && retiredTab.ready() == 1 && retiredTab.disabled() == 1 && retiredTab.free() == 0
                    && (retiredTab.actions() & 2) != 0, "retired tab page mismatch: " + retiredTab);

            // Inspect Cell #0 in Cells view (action 20) -> availability must be "retired", health "safe".
            PrisonManagement.handle(actor.player(), new PrisonRequestC2SPacket(actor.last().context(), 20));
            PrisonPageS2CPacket cellView = actor.last();
            helper.assertTrue(cellView.cell() != null && "retired".equals(cellView.cell().availability())
                    && "safe".equals(cellView.cell().health()), "retired cell view wrong: " + cellView.cell());

            // Return to Overview (action 24) and click Restore (action 11).
            PrisonManagement.handle(actor.player(), new PrisonRequestC2SPacket(actor.last().context(), 24));
            int peerBeforeRestore = bystander.packets().size();
            PrisonManagement.handle(actor.player(), new PrisonRequestC2SPacket(actor.last().context(), 11));
            PrisonPageS2CPacket restoredPage = actor.last();
            helper.assertTrue(restoredPage.filter() == 0 && restoredPage.status().contains("ACTIVE")
                    && restoredPage.free() == 1 && restoredPage.ready() == 1 && restoredPage.disabled() == 1,
                    "desk did not auto-switch to Current active view: " + restoredPage);
            helper.assertTrue(restoredPage.notice() != null && restoredPage.notice().isSuccess()
                    && FacilityActionResult.Code.RESTORED.messageKey().equals(restoredPage.notice().key()),
                    "missing RESTORED notice: " + restoredPage.notice());
            helper.assertTrue(bystander.packets().size() > peerBeforeRestore, "bystander not refreshed on restore");
            helper.assertTrue(bystander.last().status().contains("ACTIVE"), "bystander saw stale status");

            // 4) Persistence across NBT save/reload round-trip.
            CompoundTag persisted = new CompoundTag();
            store.save(persisted);
            PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
            reloaded.load(persisted, (k, t) -> { throw new AssertionError("quarantine: " + k); });
            PermanentJail persistedJail = reloaded.jail(jailId);
            helper.assertTrue(persistedJail != null && persistedJail.active()
                    && rig.manualExitSpot().equals(persistedJail.releaseOverride())
                    && persistedJail.slot(1).disabled(), "persistence check failed");
        } finally {
            if (actor != null) removeViewer(level, actor);
            if (bystander != null) removeViewer(level, bystander);
            PrisonManagement.clearSessions();
            clearRig(level, rig);
            store.load(savedStore, (k, t) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, t) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }

    /** Stale slot.valid=false and pre-1.0.0 legacy slots without bounds/bed restore cleanly without circular deadlock. */
    @GameTest(template = "platform", timeoutTicks = 120, batch = "jail_restore_legacy")
    public static void staleInvalidSlotAndLegacyRegistrationRestoreWithoutCircularDeadlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        var records = PrisonRecords.of(server);
        CompoundTag savedStore = new CompoundTag();
        CompoundTag savedRecords = new CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        TwoCellRig rig = buildTwoCellJail(level, helper.absolutePos(new BlockPos(0, 12, 0)));
        try {
            PermanentJail fresh = surveyAndRegister(helper, level, rig, "Legacy Stagharbor");
            // Rewrite slots to simulate a pre-1.0.0 legacy retired jail with stale valid=false and missing bounds/bed.
            List<PermanentJail.Slot> legacySlots = List.of(
                    new PermanentJail.Slot(0, rig.stand0(), rig.door0(), false, null, null, null, false),
                    new PermanentJail.Slot(1, rig.stand1(), rig.door1(), false, null, null, null, true));
            PermanentJail retiredLegacy = fresh.withStateAndSlots(PermanentJail.State.RETIRED, legacySlots);
            helper.assertTrue(store.put(retiredLegacy), "store legacy retired");

            FacilityActionResult res = PermanentJails.restoreDetailed(level, store.jail(fresh.id()), null, "qa");
            helper.assertTrue(res.ok() && res.code() == FacilityActionResult.Code.RESTORED,
                    "Legacy + stale-invalid retired jail failed to restore: " + res);
            PermanentJail restored = store.jail(fresh.id());
            helper.assertTrue(restored.active() && restored.slot(0).valid() && restored.slot(1).valid(),
                    "Slots not marked valid on restore");
            helper.assertTrue(restored.slot(0).hasBounds() && restored.slot(0).bed() != null
                    && restored.slot(1).hasBounds() && restored.slot(1).bed() != null
                    && restored.slot(1).disabled(),
                    "Legacy slot bounds/bed/disabled reconciliation failed: " + restored.slots());
        } finally {
            clearRig(level, rig);
            store.load(savedStore, (k, t) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, t) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }

    /** Every physical failure mode and unloaded chunk returns an exact structured refusal naming cell & coordinates. */
    @GameTest(template = "platform", timeoutTicks = 160, batch = "jail_restore_damage")
    public static void damagedCellsAndUnloadedChunksReturnExactStructuredReasons(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        var records = PrisonRecords.of(server);
        CompoundTag savedStore = new CompoundTag();
        CompoundTag savedRecords = new CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        TwoCellRig rig = buildTwoCellJail(level, helper.absolutePos(new BlockPos(0, 12, 0)));
        try {
            PermanentJail active = surveyAndRegister(helper, level, rig, "Damage Matrix");
            helper.assertTrue(store.retire(active), "retire");
            PermanentJail retired = store.jail(active.id());

            // 1) Broken door on cell #0.
            level.setBlock(rig.door0(), Blocks.AIR.defaultBlockState(), 2);
            var rDoor = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rDoor.ok() && rDoor.code() == FacilityActionResult.Code.CELL_BROKEN_DOOR
                    && rDoor.cellIndex() == 0 && rig.door0().equals(rDoor.at()), "expected CELL_BROKEN_DOOR, got " + rDoor);
            placeIronDoor(level, rig.door0(), Direction.SOUTH);

            // 2) Broken bed half on cell #1.
            level.setBlock(rig.bed1Head(), Blocks.AIR.defaultBlockState(), 2);
            var rBed = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rBed.ok() && rBed.code() == FacilityActionResult.Code.CELL_BROKEN_BED
                    && rBed.cellIndex() == 1, "expected CELL_BROKEN_BED, got " + rBed);
            placeBed(level, rig.bed1Foot(), rig.bed1Head(), Direction.NORTH);

            // 3) Obstructed stand on cell #0.
            BlockPos stand0 = retired.slot(0).stand();
            level.setBlock(stand0, Blocks.COBBLESTONE.defaultBlockState(), 2);
            var rStand = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rStand.ok() && rStand.code() == FacilityActionResult.Code.CELL_OBSTRUCTED_STAND
                    && rStand.cellIndex() == 0 && stand0.equals(rStand.at()), "expected CELL_OBSTRUCTED_STAND, got " + rStand);
            level.setBlock(stand0, Blocks.AIR.defaultBlockState(), 2);

            // 4) Breached dividing wall between cell #0 and cell #1.
            level.setBlock(rig.dividingWall(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(rig.dividingWall().above(), Blocks.AIR.defaultBlockState(), 2);
            var rWall = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rWall.ok() && rWall.code() == FacilityActionResult.Code.CELL_WALL_BREACHED,
                    "expected CELL_WALL_BREACHED, got " + rWall);
            level.setBlock(rig.dividingWall(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            level.setBlock(rig.dividingWall().above(), Blocks.STONE_BRICKS.defaultBlockState(), 2);

            // 5) Open outer wall on cell #0.
            level.setBlock(rig.outerWall0(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(rig.outerWall0().above(), Blocks.AIR.defaultBlockState(), 2);
            var rOpen = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rOpen.ok() && (rOpen.code() == FacilityActionResult.Code.CELL_OPEN_ROOM
                    || rOpen.code() == FacilityActionResult.Code.CELL_TOO_LARGE
                    || rOpen.code() == FacilityActionResult.Code.CELL_LAYOUT_MISMATCH)
                    && rOpen.cellIndex() == 0, "expected open room error, got " + rOpen);
            level.setBlock(rig.outerWall0(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            level.setBlock(rig.outerWall0().above(), Blocks.STONE_BRICKS.defaultBlockState(), 2);

            // 6) Blocked automatic release exit.
            BlockPos exit = retired.entrance();
            level.setBlock(exit, Blocks.STONE_BRICKS.defaultBlockState(), 2);
            var rExit = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rExit.ok() && rExit.code() == FacilityActionResult.Code.EXIT_BLOCKED
                    && exit.equals(rExit.at()), "expected EXIT_BLOCKED, got " + rExit);
            level.setBlock(exit, Blocks.AIR.defaultBlockState(), 2);

            // 7) Blocked doorway directly outside cell #0 door.
            level.setBlock(rig.corridor0(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            level.setBlock(rig.corridor0().above(), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            var rRoute = PermanentJails.restoreDetailed(level, retired, null, "qa");
            helper.assertTrue(!rRoute.ok() && (rRoute.code() == FacilityActionResult.Code.CELL_DOOR_BLOCKED
                    || rRoute.code() == FacilityActionResult.Code.CELL_NO_ROUTE
                    || rRoute.code() == FacilityActionResult.Code.EXIT_BLOCKED),
                    "expected doorway/route error, got " + rRoute);
            level.setBlock(rig.corridor0(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(rig.corridor0().above(), Blocks.AIR.defaultBlockState(), 2);

            // 8) Unloaded chunk refusal without force-loading.
            BlockPos far = new BlockPos(250_000, 70, 250_000);
            PermanentJail farRetired = new PermanentJail(UUID.randomUUID(), level.dimension().location(), VILLAGE,
                    PermanentJail.Origin.PLAYER_BUILT, far, far.offset(4, 3, 4), far.south(5),
                    List.of(new PermanentJail.Slot(0, far.offset(2, 0, 2), far.offset(2, 0, 4), true,
                            far.offset(1, 0, 1), far.offset(3, 2, 3), far.offset(1, 0, 2))),
                    0, PermanentJail.State.RETIRED, "Far Unloaded", 10L, List.of());
            helper.assertTrue(store.put(farRetired), "put far retired");
            var rUnloaded = PermanentJails.restoreDetailed(level, store.jail(farRetired.id()), null, "qa");
            helper.assertTrue(!rUnloaded.ok() && rUnloaded.code() == FacilityActionResult.Code.NOT_LOADED,
                    "expected NOT_LOADED, got " + rUnloaded);
            helper.assertTrue(!level.isLoaded(far), "restoreDetailed must never force-load unloaded chunks");

            // 9) After all repairs, original jail restores cleanly.
            var rFixed = PermanentJails.restoreDetailed(level, store.jail(active.id()), null, "qa");
            helper.assertTrue(rFixed.ok() && rFixed.code() == FacilityActionResult.Code.RESTORED,
                    "repaired jail failed to restore: " + rFixed);
        } finally {
            clearRig(level, rig);
            store.load(savedStore, (k, t) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, t) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }

    /** Holds (expired vs live), overlaps, shared fixtures, competing primary, and assignment/anchor conflicts. */
    @GameTest(template = "platform", timeoutTicks = 160, batch = "jail_restore_conflicts")
    public static void holdsOverlapsCompetingPrimaryAndAnchorConflicts(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        var records = PrisonRecords.of(server);
        CompoundTag savedStore = new CompoundTag();
        CompoundTag savedRecords = new CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        TwoCellRig rig = buildTwoCellJail(level, helper.absolutePos(new BlockPos(0, 12, 0)));
        UUID assignId = UUID.randomUUID();
        JailAnchor manualAnchor = new JailAnchor(rig.stand0(), level.dimension().location(), 3);
        try {
            PermanentJail base = surveyAndRegister(helper, level, rig, "Conflict Target");
            UUID jailId = base.id();
            long now = server.overworld().getGameTime();
            helper.assertTrue(store.setPriorityDetailed(base, PermanentJailStore.Priority.PRIMARY).ok(), "primary");
            helper.assertTrue(store.retire(store.jail(jailId)), "retire");

            // 1) Expired reservation is automatically pruned and does NOT block restore!
            UUID staleReserver = UUID.randomUUID();
            helper.assertTrue(store.claim(new CellOccupancy(jailId, 0, staleReserver, null, false, now - 50, now - 5), now - 50),
                    "seed expired reservation");
            var rAfterPrune = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(rAfterPrune.ok(), "expired reservation blocked restore: " + rAfterPrune);
            helper.assertTrue(store.retire(store.jail(jailId)), "re-retire");

            // 2) Live reservation refuses with ACTIVE_RESERVATION.
            UUID liveReserver = UUID.randomUUID();
            helper.assertTrue(store.claim(new CellOccupancy(jailId, 0, liveReserver, null, false, now, now + 500), now),
                    "seed live reservation");
            var rLiveRes = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rLiveRes.ok() && rLiveRes.code() == FacilityActionResult.Code.ACTIVE_RESERVATION,
                    "expected ACTIVE_RESERVATION, got " + rLiveRes);
            store.release(liveReserver);

            // 3) Live occupied hold refuses with OCCUPIED_HOLD.
            UUID inmate = UUID.randomUUID();
            helper.assertTrue(store.claim(new CellOccupancy(jailId, 1, inmate, UUID.randomUUID(), true, now, now + 500), now),
                    "seed occupied");
            var rOcc = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rOcc.ok() && rOcc.code() == FacilityActionResult.Code.OCCUPIED_HOLD,
                    "expected OCCUPIED_HOLD, got " + rOcc);
            store.release(inmate);

            // 4) Orphaned hold refuses with ORPHANED_HOLD.
            UUID orphan = UUID.randomUUID();
            helper.assertTrue(store.claim(new CellOccupancy(jailId, 9, orphan, null, false, now, now + 500), now),
                    "seed orphan");
            var rOrph = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rOrph.ok() && rOrph.code() == FacilityActionResult.Code.ORPHANED_HOLD,
                    "expected ORPHANED_HOLD, got " + rOrph);
            store.release(orphan);

            // 5) Overlapping active jail refuses with OVERLAPS_JAIL.
            PermanentJail overlap = new PermanentJail(UUID.randomUUID(), level.dimension().location(), VILLAGE,
                    PermanentJail.Origin.PLAYER_BUILT, rig.min(), rig.max(), rig.manualExitSpot(),
                    List.of(new PermanentJail.Slot(0, rig.stand0(), rig.door0(), true)),
                    0, PermanentJail.State.ACTIVE, "Overlap Jail", now, List.of());
            helper.assertTrue(store.put(overlap), "put overlap");
            var rOver = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rOver.ok() && rOver.code() == FacilityActionResult.Code.OVERLAPS_JAIL,
                    "expected OVERLAPS_JAIL, got " + rOver);
            store.remove(overlap.id());

            // 6) Adjacent active jail sharing cell #0 door refuses with SHARED_CELL_FIXTURE.
            PermanentJail adjacent = new PermanentJail(UUID.randomUUID(), level.dimension().location(), VILLAGE,
                    PermanentJail.Origin.PLAYER_BUILT, rig.min().offset(0, 0, 4), rig.max().offset(0, 0, 4), rig.manualExitSpot(),
                    List.of(new PermanentJail.Slot(0, rig.corridor0(), rig.door0(), true)),
                    0, PermanentJail.State.ACTIVE, "Shared Door Jail", now, List.of());
            helper.assertTrue(store.put(adjacent), "put adjacent");
            var rShared = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rShared.ok() && rShared.code() == FacilityActionResult.Code.SHARED_CELL_FIXTURE,
                    "expected SHARED_CELL_FIXTURE, got " + rShared);
            store.remove(adjacent.id());

            // 7) Competing active PRIMARY refuses with PRIMARY_CONFLICT; demoting retired jail resolves it cleanly.
            BlockPos away = rig.origin().offset(40, 0, 40);
            PermanentJail competingPrimary = new PermanentJail(UUID.randomUUID(), level.dimension().location(), VILLAGE,
                    PermanentJail.Origin.PLAYER_BUILT, away, away.offset(4, 3, 4), away.south(5),
                    List.of(new PermanentJail.Slot(0, away.offset(2, 0, 2), away.offset(2, 0, 4), true)),
                    0, PermanentJail.State.ACTIVE, "Stagharbor Main", now, List.of());
            helper.assertTrue(store.put(competingPrimary), "put competing primary");
            helper.assertTrue(store.setPriorityDetailed(store.jail(competingPrimary.id()),
                    PermanentJailStore.Priority.PRIMARY).ok(), "promote competing");
            var rPrimary = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rPrimary.ok() && rPrimary.code() == FacilityActionResult.Code.PRIMARY_CONFLICT
                    && rPrimary.args().get(0).contains("Stagharbor Main"),
                    "expected PRIMARY_CONFLICT naming Stagharbor Main, got " + rPrimary);
            // Demote the retired jail via command `/crime facility priority <id> secondary`.
            List<String> out = new ArrayList<>();
            helper.assertTrue(runFacility(level, rig.origin(),
                    "priority " + jailId.toString().substring(0, 8) + " secondary", out) == 1,
                    "retired priority demotion via command failed: " + out);

            // 8) Conflicting civic assignment & manual anchor inside bounds.
            FacilityAssignment assignment = new FacilityAssignment(assignId,
                    TownsteadBuildingRef.unbound(level.dimension().location()),
                    FacilityRole.JAIL_CELL, rig.stand0(), VILLAGE, "Stagharbor", now);
            helper.assertTrue(data.putFacility(assignment), "put civic assignment");
            var rAssign = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rAssign.ok() && rAssign.code() == FacilityActionResult.Code.CONFLICTING_ASSIGNMENT,
                    "expected CONFLICTING_ASSIGNMENT, got " + rAssign);
            data.removeFacility(assignId);

            JailRegistry.assign(server, manualAnchor);
            var rAnchor = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(!rAnchor.ok() && rAnchor.code() == FacilityActionResult.Code.CONFLICTING_ANCHOR,
                    "expected CONFLICTING_ANCHOR, got " + rAnchor);
            removeManualAnchor(data, manualAnchor);

            // 9) Now restore succeeds cleanly while competing PRIMARY remains ACTIVE & PRIMARY!
            var rOk = PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa");
            helper.assertTrue(rOk.ok() && store.jail(jailId).active()
                    && store.priority(jailId) == PermanentJailStore.Priority.SECONDARY
                    && store.jail(competingPrimary.id()).active()
                    && store.priority(competingPrimary.id()) == PermanentJailStore.Priority.PRIMARY,
                    "final restore after conflict resolution failed: " + rOk);
        } finally {
            data.removeFacility(assignId);
            removeManualAnchor(data, manualAnchor);
            clearRig(level, rig);
            store.load(savedStore, (k, t) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, t) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }

    /** Manual and automatic release exits both survive repeated retire/restore cycles intact. */
    @GameTest(template = "platform", timeoutTicks = 120, batch = "jail_restore_exits")
    public static void manualAndAutomaticExitsSurviveRetireRestoreCycles(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        var records = PrisonRecords.of(server);
        CompoundTag savedStore = new CompoundTag();
        CompoundTag savedRecords = new CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        TwoCellRig rig = buildTwoCellJail(level, helper.absolutePos(new BlockPos(0, 12, 0)));
        try {
            PermanentJail jail = surveyAndRegister(helper, level, rig, "Exit Parity Jail");
            UUID jailId = jail.id();
            BlockPos autoExit = jail.entrance();

            // Automatic mode round-trip.
            helper.assertTrue(PrisonReleaseExit.inspect(server, jail).mode() == PrisonReleaseExit.Mode.AUTOMATIC, "auto mode");
            helper.assertTrue(store.retire(store.jail(jailId)), "retire auto");
            helper.assertTrue(PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa").ok(), "restore auto");
            var afterAuto = PrisonReleaseExit.inspect(server, store.jail(jailId));
            helper.assertTrue(afterAuto.mode() == PrisonReleaseExit.Mode.AUTOMATIC && autoExit.equals(afterAuto.effectiveExit()),
                    "auto exit altered: " + afterAuto);

            // Manual mode round-trip.
            helper.assertTrue(store.setReleaseOverride(store.jail(jailId), rig.manualExitSpot()), "set manual");
            helper.assertTrue(store.retire(store.jail(jailId)), "retire manual");
            helper.assertTrue(PermanentJails.restoreDetailed(level, store.jail(jailId), null, "qa").ok(), "restore manual");
            var afterManual = PrisonReleaseExit.inspect(server, store.jail(jailId));
            helper.assertTrue(afterManual.mode() == PrisonReleaseExit.Mode.MANUAL
                    && rig.manualExitSpot().equals(afterManual.manualExit())
                    && rig.manualExitSpot().equals(afterManual.effectiveExit())
                    && autoExit.equals(store.jail(jailId).entrance()),
                    "manual exit lost or corrupted: " + afterManual);
        } finally {
            clearRig(level, rig);
            store.load(savedStore, (k, t) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, t) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }
}
