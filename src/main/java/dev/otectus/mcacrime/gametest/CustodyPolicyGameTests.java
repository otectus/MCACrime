package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.enforcement.ActiveIncidentRegistry;
import dev.otectus.mcacrime.enforcement.NpcArrestService;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.ledger.CrimeFlag;
import dev.otectus.mcacrime.ledger.CrimeLedger;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.npccrime.NpcCrimeDirector;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.npccrime.NpcCrimeStore;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * 0.9.7 custody, permanent jail reservation, policy enforcement, and opt-in backfill GameTests.
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CustodyPolicyGameTests {

    private CustodyPolicyGameTests() {
    }

    @SuppressWarnings("unchecked")
    private static Mob spawnMca(ServerLevel level, BlockPos at, boolean guard) {
        var type = (EntityType<? extends Mob>) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.fromNamespaceAndPath("mca", "male_villager")).orElseThrow();
        Mob mob = type.create(level);
        if (mob == null) throw new IllegalStateException("Failed creating MCA villager");
        if (mob instanceof Villager v) {
            v.setAge(0);
            if (guard) {
                VillagerProfession prof = BuiltInRegistries.VILLAGER_PROFESSION
                        .getOptional(ResourceLocation.fromNamespaceAndPath("mca", "guard"))
                        .orElse(VillagerProfession.NONE);
                v.setVillagerData(v.getVillagerData().setProfession(prof));
            }
        }
        mob.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        mob.setNoAi(true);
        mob.setOnGround(true);
        level.addFreshEntity(mob);
        return mob;
    }

    private static ServerPlayer player(ServerLevel level, BlockPos at, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        player.connection = new ServerGamePacketListenerImpl(level.getServer(),
                new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        level.addNewPlayer(player);
        return player;
    }

    private static PermanentJail buildTwoCellPermanentJail(ServerLevel level, BlockPos origin, String name) {
        // 7x4x5 flat stone box with 2 iron-door cells + 2 bunks + exterior south entrance door
        for (int dx = 0; dx <= 8; dx++) {
            for (int dz = 0; dz <= 6; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                for (int dy = 0; dy <= 3; dy++) {
                    boolean shell = dx == 0 || dx == 8 || dz == 0 || dz == 6 || dy == 3;
                    BlockState fill = shell ? CrimeBlocks.REINFORCED_STONE.get().defaultBlockState()
                            : Blocks.AIR.defaultBlockState();
                    level.setBlock(origin.offset(dx, dy, dz), fill, 2 | 16);
                }
            }
        }
        // Cell partition walls at x=3 and x=5 from z=3..6 and south cell fronts
        for (int dy = 0; dy <= 2; dy++) {
            level.setBlock(origin.offset(4, dy, 1), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(4, dy, 2), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(1, dy, 3), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(3, dy, 3), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(5, dy, 3), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(7, dy, 3), CrimeBlocks.REINFORCED_STONE.get().defaultBlockState(), 2 | 16);
        }
        // Two cell doors at (2,0,3) and (6,0,3) facing south (into hallway z=4)
        Block cellDoor = CrimeBlocks.CELL_DOOR.get();
        for (int doorX : new int[] { 2, 6 }) {
            BlockPos lower = origin.offset(doorX, 0, 3);
            BlockState base = cellDoor.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                    .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT)
                    .setValue(BlockStateProperties.OPEN, true);
            level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
            level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
        }
        // Exterior oak door at (4, 0, 6)
        BlockPos extDoor = origin.offset(4, 0, 6);
        BlockState oak = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT)
                .setValue(BlockStateProperties.OPEN, false);
        level.setBlock(extDoor, oak.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
        level.setBlock(extDoor.above(), oak.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
        level.setBlock(origin.offset(4, -1, 7), Blocks.COBBLESTONE.defaultBlockState(), 2 | 16);
        // Two bunks at x=1,z=1 and x=7,z=1
        Block bunk = CrimeBlocks.BUNK.get();
        for (int bx : new int[] { 1, 7 }) {
            BlockPos foot = origin.offset(bx, 0, 1);
            BlockState bs = bunk.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
            level.setBlock(foot, bs.setValue(BlockStateProperties.BED_PART, BedPart.FOOT), 2 | 16);
            level.setBlock(foot.south(), bs.setValue(BlockStateProperties.BED_PART, BedPart.HEAD), 2 | 16);
        }
        PermanentJails.Registration reg = PermanentJails.register(level, origin, origin.offset(8, 3, 6),
                name, PermanentJail.Origin.PLAYER_BUILT);
        if (reg.jail() == null) {
            throw new AssertionError("Failed registering two-cell test jail: " + reg.refusalKey());
        }
        return reg.jail();
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "custody_policy_097")
    public static void npcKidnapperArrestFreesVictimConfinesOffenderInPermanentJailNoTempCage(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        JailProvisioning oldPolicy = store.policy();
        boolean oldNpcEligible = McaCrimeConfig.COMMON.npcOffendersEligible.get();
        boolean oldNpcCrime = McaCrimeConfig.COMMON.enableNpcCrime.get();
        boolean oldKidnappers = McaCrimeConfig.COMMON.npcCrimeKidnapping.get();
        boolean oldKidnapPlayers = McaCrimeConfig.COMMON.npcKidnapPlayers.get();

        BlockPos base = helper.absolutePos(new BlockPos(2, 1, 2));
        for (int dx = -4; dx <= 16; dx++) {
            for (int dz = -4; dz <= 16; dz++) {
                level.setBlock(base.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
        PermanentJail jail = buildTwoCellPermanentJail(level, base.offset(6, 0, 0), "kidnap_arrest_perm");
        Mob kidnapper = spawnMca(level, base.offset(1, 0, 2), false);
        Mob guard = spawnMca(level, base.offset(1, 0, 3), true);
        ServerPlayer victim = player(level, base.offset(2, 0, 2), "gt-kidnap-victim");
        UUID recordId = UUID.randomUUID();
        UUID epId = UUID.randomUUID();

        try {
            store.setPolicy(JailProvisioning.PREFER_PERMANENT);
            McaCrimeConfig.COMMON.npcOffendersEligible.set(true);
            McaCrimeConfig.COMMON.enableNpcCrime.set(true);
            McaCrimeConfig.COMMON.npcCrimeKidnapping.set(true);
            McaCrimeConfig.COMMON.npcKidnapPlayers.set(true);

            CaptureCommitResult cap = CustodyService.captureByNpcQuiet(server, kidnapper, victim);
            helper.assertTrue(cap == CaptureCommitResult.CAPTURED, "Expected kidnap capture, got " + cap);
            CustodyRecord vicCustody = data.getCustody(victim.getUUID());
            RestraintService.applySystemIssued(victim, RestraintDefinitions.DUCK_TAPE_HEAD,
                    RestraintSlot.HEAD, AppliedRestraint.ApplicationContext.UNLAWFUL, vicCustody.getCustodyId());
            RestraintService.applySystemIssued(victim, RestraintDefinitions.DUCK_TAPE_ARMS,
                    RestraintSlot.ARMS, AppliedRestraint.ApplicationContext.UNLAWFUL, vicCustody.getCustodyId());
            TetherService.escort(kidnapper, victim);

            long now = level.getGameTime();
            NpcCrimeStore epStore = data.store(NpcCrimeStore.class);
            NpcCrimeEpisode ep = new NpcCrimeEpisode(epId, NpcCrimeEpisode.Kind.KIDNAP, kidnapper.getUUID(),
                    victim.getUUID(), true, level.dimension().location(), -1,
                    NpcCrimeEpisode.Stage.HOLDING, now, now, base.offset(1, 0, 2), false, 0, "");
            epStore.put(ep);

            CrimeRecord witnessed = new CrimeRecord(
                    recordId, kidnapper.getUUID(), victim.getUUID(), CrimeIds.KIDNAP,
                    OptionalInt.empty(), null, true, Set.of(guard.getUUID()), now,
                    120L, -120L, 120L, 2400L, Resolution.UNRESOLVED, 0L, List.of(), null, null,
                    java.util.Map.of(CrimeFlag.CONTEXT_KEY,
                            CrimeFlag.encode(EnumSet.of(CrimeFlag.NPC_OFFENDER, CrimeFlag.CAUGHT_IN_ACT))), false);
            CrimeLedger.record(server, witnessed);
            ActiveIncidentRegistry.ActiveIncident incident = new ActiveIncidentRegistry.ActiveIncident(
                    recordId, kidnapper.getUUID(), victim.getUUID(), level.dimension(), now,
                    EnumSet.of(CrimeFlag.NPC_OFFENDER, CrimeFlag.CAUGHT_IN_ACT),
                    ActiveIncidentRegistry.Phase.COMMITTED);

            boolean arrested = NpcArrestService.arrest(level, kidnapper, guard, incident);
            helper.assertTrue(arrested, "Guard must arrest witnessed NPC kidnapper");

            // Director advance tick notices captor is in custody and frees the victim
            for (int t = 0; t < 12; t++) {
                NpcCrimeDirector.tick(server);
            }
            helper.assertTrue(!CustodyRegistry.isCaptive(server, victim.getUUID()),
                    "Victim must be freed when NPC kidnapper is arrested");
            helper.assertTrue(TetherService.active(data, victim.getUUID()).isEmpty(),
                    "Victim tether must clear after kidnapper arrest");

            // Guard reserves a slot in the permanent jail and confines offender (zero temp cages!)
            var reserved = PermanentJails.reserve(level, kidnapper.getUUID(),
                    data.getCustody(kidnapper.getUUID()).getSentenceId(), kidnapper.blockPosition());
            helper.assertTrue(reserved.isPresent(), "Expected permanent jail cell reserved for NPC kidnapper");
            kidnapper.teleportTo(reserved.get().anchor().pos().getX() + 0.5,
                    reserved.get().anchor().pos().getY(), reserved.get().anchor().pos().getZ() + 0.5);
            helper.assertTrue(PermanentJails.onArrived(server, kidnapper.getUUID(),
                    data.getCustody(kidnapper.getUUID()).getSentenceId()),
                    "PermanentJails.onArrived must seat NPC offender in cell");
            helper.assertTrue(PermanentJails.holds(server, kidnapper.getUUID()),
                    "PermanentJails must hold NPC kidnapper in permanent cell");
            helper.assertTrue(data.holdingCells().isEmpty(),
                    "No temporary cage may appear when permanent jail has a free cell");
        } finally {
            CustodyService.releaseQuiet(server, victim.getUUID(), CustodyReleaseReason.ADMIN);
            CustodyService.releaseQuiet(server, kidnapper.getUUID(), CustodyReleaseReason.ADMIN);
            PermanentJails.releaseFor(server, kidnapper.getUUID());
            NpcCrimeEpisode epLeft = data.store(NpcCrimeStore.class).episode(epId);
            if (epLeft != null && epLeft.live()) {
                data.store(NpcCrimeStore.class).put(epLeft.to(NpcCrimeEpisode.Stage.RECOVERED, level.getGameTime()));
            }
            store.remove(jail.id());
            store.setPolicy(oldPolicy);
            McaCrimeConfig.COMMON.npcOffendersEligible.set(oldNpcEligible);
            McaCrimeConfig.COMMON.enableNpcCrime.set(oldNpcCrime);
            McaCrimeConfig.COMMON.npcCrimeKidnapping.set(oldKidnappers);
            McaCrimeConfig.COMMON.npcKidnapPlayers.set(oldKidnapPlayers);
            level.removePlayerImmediately(victim, Entity.RemovalReason.DISCARDED);
            kidnapper.discard();
            guard.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "custody_policy_097")
    public static void simultaneousArrestsDamagedSlotPoliciesAndBackfillCommands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        JailProvisioning oldPolicy = store.policy();
        boolean oldAuto = store.autoCommission();
        boolean oldBackfill = store.backfillActive();
        boolean oldEmergency = McaCrimeConfig.COMMON.emergencyTemporaryFallback.get();
        boolean oldBuildHolding = McaCrimeConfig.COMMON.buildHoldingCell.get();

        BlockPos base = helper.absolutePos(new BlockPos(2, 1, 2));
        for (int dx = -2; dx <= 12; dx++) {
            for (int dz = -2; dz <= 10; dz++) {
                level.setBlock(base.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
        PermanentJail jail = buildTwoCellPermanentJail(level, base.offset(1, 0, 1), "policy_perm_jail");
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        SettlementRecord queued = null;

        try {
            store.setPolicy(JailProvisioning.PREFER_PERMANENT);
            var r1 = PermanentJails.reserve(level, p1, UUID.randomUUID(), base);
            var r2 = PermanentJails.reserve(level, p2, UUID.randomUUID(), base);
            var r3 = PermanentJails.reserve(level, p3, UUID.randomUUID(), base);
            helper.assertTrue(r1.isPresent() && r2.isPresent(), "Two prisoners must fit in two-cell jail");
            helper.assertTrue(r1.get().slot().index() != r2.get().slot().index(),
                    "Simultaneous reservations must never assign the same slot twice");
            helper.assertTrue(r3.isEmpty(), "Third simultaneous arrest must see full permanent jail");
            PermanentJails.releaseFor(server, p1);
            PermanentJails.releaseFor(server, p2);

            // Break slot 0's cell door -> damaged slot #0 skipped cleanly, slot #1 reserved instead!
            BlockPos damagedDoor = jail.slots().get(0).door();
            level.setBlock(damagedDoor, Blocks.AIR.defaultBlockState(), 2 | 16);
            var afterDamage = PermanentJails.reserve(level, p1, UUID.randomUUID(), base);
            helper.assertTrue(afterDamage.isPresent() && afterDamage.get().slot().index() == 1,
                    "Damaged slot #0 must be skipped in favor of healthy slot #1");
            PermanentJails.releaseFor(server, p1);

            // Policy switches & temporary cage fallback matrix
            store.setPolicy(JailProvisioning.PREFER_PERMANENT);
            McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(true);
            McaCrimeConfig.COMMON.buildHoldingCell.set(true);
            helper.assertTrue(PermanentJails.temporaryCellsAllowed(server),
                    "PREFER_PERMANENT + fallback + buildHoldingCell must allow emergency temp fallback");

            McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(false);
            helper.assertTrue(!PermanentJails.temporaryCellsAllowed(server),
                    "Disabling emergencyTemporaryFallback must forbid temp cages while permanent jails stay active");

            McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(true);
            McaCrimeConfig.COMMON.buildHoldingCell.set(false);
            helper.assertTrue(!PermanentJails.temporaryCellsAllowed(server),
                    "buildHoldingCell=false must continue to suppress automatic temp cage building");

            store.setPolicy(JailProvisioning.PERMANENT_ONLY);
            McaCrimeConfig.COMMON.buildHoldingCell.set(true);
            McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(true);
            helper.assertTrue(!PermanentJails.temporaryCellsAllowed(server),
                    "PERMANENT_ONLY must never build a temporary holding cell");

            // Commands: policy, autocommission off, backfill preview & start
            store.setPolicy(JailProvisioning.LEGACY_TEMPORARY);
            helper.assertTrue(PermanentJails.reserve(level, p1, UUID.randomUUID(), base).isEmpty(),
                    "LEGACY_TEMPORARY must not reserve permanent cells");

            try {
                var dispatcher = server.getCommands().getDispatcher();
                var src = server.createCommandSourceStack();
                helper.assertTrue(dispatcher.execute("crime facility policy prefer_permanent", src) > 0,
                        "Command /crime facility policy prefer_permanent must succeed");
                helper.assertTrue(store.policy() == JailProvisioning.PREFER_PERMANENT, "Expected PREFER_PERMANENT");
                helper.assertTrue(dispatcher.execute("crime facility autocommission on", src) == 1 && store.autoCommission(),
                        "Command /crime facility autocommission on must enable autocommission");
                helper.assertTrue(dispatcher.execute("crime facility autocommission off", src) == 0 && !store.autoCommission(),
                        "Command /crime facility autocommission off must disable autocommission");
                // Something to queue. In a new world there is no settlement yet, and an empty batch is not active.
                queued = new SettlementRecord("mcacrime:policy_test", McaCrime.id("policy_test"), null, null, "test",
                        "", SettlementRecord.ElevationMode.SURFACE, false, false, null, base, base, base, -1, "",
                        SettlementRecord.Status.PENDING, "", 0L, 0, 0, null, level.getGameTime(), level.getGameTime());
                helper.assertTrue(store.putSettlement(queued), "The test settlement must be stored");
                helper.assertTrue(dispatcher.execute("crime facility backfill preview", src) >= 0,
                        "Command /crime facility backfill preview must succeed");
                helper.assertTrue(dispatcher.execute("crime facility backfill start", src) > 0,
                        "Command /crime facility backfill start must succeed");
                helper.assertTrue(store.backfillActive(), "Expected backfillActive=true");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
                throw new AssertionError(ex);
            }
        } finally {
            PermanentJails.releaseFor(server, p1);
            PermanentJails.releaseFor(server, p2);
            PermanentJails.releaseFor(server, p3);
            store.remove(jail.id());
            store.setPolicy(oldPolicy);
            store.setAutoCommission(oldAuto);
            if (queued != null) {
                store.putSettlement(queued.withStatus(SettlementRecord.Status.EXCLUDED, "test", 0L, level.getGameTime()));
            }
            store.setBackfillActive(oldBackfill);
            McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(oldEmergency);
            McaCrimeConfig.COMMON.buildHoldingCell.set(oldBuildHolding);
        }
        helper.succeed();
    }
}
