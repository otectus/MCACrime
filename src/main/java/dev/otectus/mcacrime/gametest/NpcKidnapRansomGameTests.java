package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.economy.account.VillagerPurse;
import dev.otectus.mcacrime.ledger.CrimeLedger;
import dev.otectus.mcacrime.memory.CrimeMemoryService;
import dev.otectus.mcacrime.network.CaptiveStatusS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.ransom.PayerTier;
import dev.otectus.mcacrime.ransom.RansomService;
import dev.otectus.mcacrime.ransom.RansomState;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.EscapeService;
import dev.otectus.mcacrime.restraint.RemovalService;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.restraint.StruggleInput;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side 0.9.7 integration checks for NPC kidnapping container reconciliation, HEAD -> ARMS struggle
 * ordering without charging jailbreak, and autonomous funded NPC spouse ransom settlement.
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NpcKidnapRansomGameTests {

    private NpcKidnapRansomGameTests() {
    }

    @SuppressWarnings("unchecked")
    private static Mob spawnMcaVillager(GameTestHelper helper, BlockPos rel) {
        ServerLevel level = helper.getLevel();
        var type = (EntityType<? extends Mob>) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.fromNamespaceAndPath("mca", "male_villager")).orElseThrow();
        Mob mob = helper.spawn(type, rel);
        if (mob instanceof net.minecraft.world.entity.npc.Villager v) {
            v.setAge(0);
        }
        mob.setNoAi(true);
        mob.setOnGround(true);
        helper.assertTrue(level.getEntity(mob.getUUID()) == mob, "MCA villager was not added");
        return mob;
    }

    private static ServerPlayer player(ServerLevel level, GameTestHelper helper, BlockPos at,
                                       List<Packet<?>> sent) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), "mcacrime-kidnap-gt");
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile,
                ClientInformation.createDefault());
        BlockPos abs = helper.absolutePos(at);
        player.setPos(abs.getX() + 0.5, abs.getY(), abs.getZ() + 0.5);
        List<Packet<?>> sink = sent == null ? new ArrayList<>() : sent;
        player.connection = new ServerGamePacketListenerImpl(level.getServer(),
                new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet) {
                sink.add(packet);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                sink.add(packet);
            }
        };
        return player;
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "npc_kidnap_ransom")
    public static void npcCaptureReconcilesContainersAndEnforcesHeadFirstEscape(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Mob captor = spawnMcaVillager(helper, new BlockPos(1, 1, 1));
        List<Packet<?>> sent = new ArrayList<>();
        ServerPlayer captive = player(level, helper, new BlockPos(2, 1, 2), sent);
        level.addNewPlayer(captive);
        try {
            // Open an active container menu with a carried stack before capture
            captive.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> ChestMenu.threeRows(id, inv, new SimpleContainer(27)),
                    Component.literal("Trade")));
            captive.containerMenu.setCarried(new ItemStack(Items.EMERALD, 5));

            CaptureCommitResult res = CustodyService.captureByNpcQuiet(level.getServer(), captor, captive);
            helper.assertTrue(res == CaptureCommitResult.CAPTURED, "Expected CAPTURED, got " + res);
            helper.assertTrue(captive.containerMenu == captive.inventoryMenu,
                    "Container menu must close safely on NPC capture");
            helper.assertTrue(captive.containerMenu.getCarried().isEmpty(),
                    "Carried stack must be returned rather than remaining on cursor");
            helper.assertTrue(captive.getInventory().countItem(Items.EMERALD) == 5,
                    "Returned emeralds must land safely in captive inventory");

            CustodyRecord record = CrimeWorldData.get(level.getServer()).getCustody(captive.getUUID());
            helper.assertTrue(record != null, "Missing custody record after capture");
            Map<RestraintSlot, ResourceLocation> desired = new LinkedHashMap<>();
            desired.put(RestraintSlot.HEAD, RestraintDefinitions.DUCK_TAPE_HEAD);
            desired.put(RestraintSlot.ARMS, RestraintDefinitions.DUCK_TAPE_ARMS);
            List<RestraintSlot> applied = RestraintService.applySystemIssuedBatchOrRollback(
                    captive, desired, true, AppliedRestraint.ApplicationContext.UNLAWFUL, record.getCustodyId());
            helper.assertTrue(applied.contains(RestraintSlot.HEAD) && applied.contains(RestraintSlot.ARMS),
                    "Expected HEAD and ARMS tape applied");
            helper.assertTrue(TetherService.escort(captor, captive).isPresent(), "Expected escort tether");
            helper.assertTrue(RestraintService.policy(captive).voiceGag(), "Head tape must engage voiceGag");

            // Client requesting LEGS must still be forced onto HEAD first
            EscapeService.resetBudgets();
            EscapeService.Attempt firstAttempt = EscapeService.struggleFromClient(
                    captive, 0L, RestraintSlot.LEGS, StruggleInput.ATTACK, 1);
            helper.assertTrue(firstAttempt.targetSlot() == RestraintSlot.HEAD
                    || firstAttempt.outcome() == EscapeService.Outcome.MISSED
                    || firstAttempt.outcome() == EscapeService.Outcome.PROGRESS
                    || firstAttempt.outcome() == EscapeService.Outcome.BROKEN,
                    "Struggle must target HEAD while head tape is worn, got " + firstAttempt);
            if (firstAttempt.targetSlot() != null) {
                helper.assertTrue(firstAttempt.targetSlot() == RestraintSlot.HEAD,
                        "Expected enforced targetSlot HEAD, got " + firstAttempt.targetSlot());
            }

            // Breaking head tape clears speech gag while ARMS + custody remain active
            RemovalService.remove(captive, RestraintSlot.HEAD, RemovalService.Reason.BROKEN, null);
            helper.assertTrue(!RestraintService.policy(captive).voiceGag(), "Voice gag must lift after HEAD breaks");
            helper.assertTrue(CustodyRegistry.isCaptive(level.getServer(), captive.getUUID()),
                    "ARMS tape must still keep captive held after HEAD breaks");

            // Breaking final restraint (ARMS) frees captive cleanly from escort without charging jailbreak
            int jailbreaksBefore = (int) CrimeLedger.forOffender(level.getServer(), captive.getUUID()).stream()
                    .filter(r -> CrimeIds.JAILBREAK.equals(r.type())).count();
            RemovalService.remove(captive, RestraintSlot.ARMS, RemovalService.Reason.BROKEN, null);
            helper.assertTrue(!CustodyRegistry.isCaptive(level.getServer(), captive.getUUID()),
                    "NPC escort alone must not hold unrestrained captive");
            int jailbreaksAfter = (int) CrimeLedger.forOffender(level.getServer(), captive.getUUID()).stream()
                    .filter(r -> CrimeIds.JAILBREAK.equals(r.type())).count();
            helper.assertTrue(jailbreaksBefore == jailbreaksAfter,
                    "Escaping an NPC kidnapper must never charge jailbreak");
        } finally {
            CustodyService.releaseQuiet(level.getServer(), captive.getUUID(),
                    dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            level.removePlayerImmediately(captive, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            captor.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "npc_kidnap_ransom")
    public static void fundedNpcSpouseAutonomousRansomCreditsEscrowAndFreesOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Mob captor = spawnMcaVillager(helper, new BlockPos(1, 1, 1));
        Mob spouse = spawnMcaVillager(helper, new BlockPos(3, 1, 3));
        List<Packet<?>> sent = new ArrayList<>();
        ServerPlayer captive = player(level, helper, new BlockPos(2, 1, 2), sent);
        level.addNewPlayer(captive);
        try {
            CrimeWorldData world = CrimeWorldData.get(level.getServer());
            long escrowBefore = world.npcRansomEscrowBalance(captor.getUUID());
            long now = level.getGameTime();
            VillagerPurse savings = CrimeMemoryService.householdSavings(level.getServer(), spouse.getUUID(), now / 24000L);
            helper.assertTrue(savings != null && savings.balance() >= 32,
                    "Spouse household savings must start funded");
            int savingsBefore = savings.balance();

            CustodyService.captureByNpcQuiet(level.getServer(), captor, captive);
            CustodyRecord record = world.getCustody(captive.getUUID());
            helper.assertTrue(record != null, "Missing custody record");
            RestraintService.applySystemIssued(captive, RestraintDefinitions.DUCK_TAPE_ARMS, RestraintSlot.ARMS,
                    AppliedRestraint.ApplicationContext.UNLAWFUL, record.getCustodyId());

            RansomState state = new RansomState(UUID.randomUUID(), captive.getUUID(), captor.getUUID(),
                    spouse.getUUID(), PayerTier.SPOUSE, 32L, now, now + 4000L)
                    .configureNpcEncounter(UUID.randomUUID(), record.getCustodyId(), true, "Spouse",
                            now, now + 4000L, List.of());
            world.putRansom(state);
            CrimeNetwork.sendCaptiveStatus(captive);
            helper.assertTrue(sent.stream().anyMatch(p -> p instanceof ClientboundCustomPayloadPacket c
                            && c.payload() instanceof CaptiveStatusS2CPacket),
                    "CaptiveStatusS2CPacket should publish ransom details to captive");

            RansomService.validateOpenDemands(level.getServer());
            helper.assertTrue(savings.balance() == savingsBefore - 32,
                    "Expected savings debited by 32, was " + savings.balance());
            helper.assertTrue(world.npcRansomEscrowBalance(captor.getUUID()) == escrowBefore + 32L,
                    "Expected captor escrow credited by 32");
            helper.assertTrue(!CustodyRegistry.isCaptive(level.getServer(), captive.getUUID()),
                    "Autonomous NPC payment must release captive immediately");

            // Replay tick must never pay again
            RansomService.validateOpenDemands(level.getServer());
            helper.assertTrue(savings.balance() == savingsBefore - 32,
                    "Replay validateOpenDemands must not double-charge");
        } finally {
            CustodyService.releaseQuiet(level.getServer(), captive.getUUID(),
                    dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            CrimeWorldData.get(level.getServer()).removeRansom(captive.getUUID());
            level.removePlayerImmediately(captive, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            captor.discard();
            spouse.discard();
        }
        helper.succeed();
    }
}
