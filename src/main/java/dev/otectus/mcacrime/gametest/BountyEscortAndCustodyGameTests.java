package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.bounty.pursuit.BountyEncounter;
import dev.otectus.mcacrime.bounty.pursuit.BountyGuardSpawner;
import dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService;
import dev.otectus.mcacrime.bounty.pursuit.BountyPursuitStore;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.enforcement.ArrestService;
import dev.otectus.mcacrime.ledger.Warrant;
import dev.otectus.mcacrime.ledger.WarrantService;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.EscortTransport;
import dev.otectus.mcacrime.tether.TetherRecord;
import dev.otectus.mcacrime.tether.TetherService;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Live-server regressions with real MCA Reborn loaded for:
 * <ol>
 *   <li>Elite bounty hunter profession/brain persistence, zero item drops on spawn/reload,
 *       resistance to barehanded attacks and {@code refreshBrain}, and intact ordinary villagers.</li>
 *   <li>Escort defense against Vindicators and ranged Pillagers (&gt;12 blocks), tether slack while
 *       defending, and clean escort resumption once threats are neutralized.</li>
 *   <li>Pre-intake escort custody preservation across {@link ArrestService#reconcileOnLogin} and
 *       bounded fatal-blow emergency breakout without blanket invulnerability.</li>
 * </ol>
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BountyEscortAndCustodyGameTests {

    private static final ResourceLocation MCA_MALE = ResourceLocation.fromNamespaceAndPath("mca", "male_villager");

    private BountyEscortAndCustodyGameTests() {
    }

    @GameTest(template = "cell_parity", timeoutTicks = 120, batch = "bounty_escort_guard")
    public static void eliteBountyGuardSurvivesBarehandedAttackAndBrainRefresh(GameTestHelper helper) {
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> savedBlocks = wideFloor(helper, 34);
        ServerLevel level = helper.getLevel();
        ServerPlayer outlaw = mockPlayer(helper, "bounty-gt-1", new BlockPos(6, 1, 6));
        AutoCloseable online = online(helper, outlaw);
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        BountyPursuitStore store = BountyPursuitService.store(level.getServer());
        List<Mob> spawned = List.of();
        Mob civilian = null;
        try {
            BlockPos center = helper.absolutePos(new BlockPos(6, 1, 6));
            // Clear any pre-existing ground items in spawn search radius
            clearItemsAround(level, center, 40.0D);

            spawned = BountyGuardSpawner.spawnParty(level, center, 2, 40.0D);
            helper.assertTrue(!spawned.isEmpty(), "BountyGuardSpawner.spawnParty must spawn live MCA bounty guards");

            // Zero Netherite/gear drops on spawn (fixes MCA setItemSlot overflow bug)
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class,
                    new AABB(center).inflate(40.0D));
            helper.assertTrue(dropped.isEmpty(),
                    "Spawning elite bounty guards must drop 0 items on the ground, found " + dropped.size());

            Mob guard = spawned.get(0);
            guard.setPos(center.getX() + 2.5D, center.getY(), center.getZ() + 0.5D);
            helper.assertTrue(BountyGuardSpawner.isBountyGuard(guard), "Spawned entity must carry bounty guard tag");
            helper.assertTrue(McaCompat.isGuard(guard), "Elite bounty guard must have mca:guard profession");
            helper.assertTrue(McaHandles.despawnDelay(guard) >= BountyGuardSpawner.TEMPORARY_DESPAWN_DELAY,
                    "Elite bounty guard must keep positive DespawnDelay to avoid bed/village claims");
            helper.assertTrue(guard.getItemBySlot(EquipmentSlot.HEAD).is(Items.NETHERITE_HELMET)
                            && guard.getItemBySlot(EquipmentSlot.CHEST).is(Items.NETHERITE_CHESTPLATE)
                            && guard.getItemBySlot(EquipmentSlot.LEGS).is(Items.NETHERITE_LEGGINGS)
                            && guard.getItemBySlot(EquipmentSlot.FEET).is(Items.NETHERITE_BOOTS),
                    "Elite bounty guard must wear full Netherite armor");
            helper.assertFalse(McaCompat.isPanicking(guard), "Healthy elite bounty guard must not panic on spawn");
            helper.assertTrue(guard.getBrain().getMemory(MemoryModuleType.HOME).isEmpty()
                            && guard.getBrain().getMemory(MemoryModuleType.JOB_SITE).isEmpty(),
                    "Temporary bounty guard must not hold residential POI memories");

            // Register active PURSUIT encounter for this guard + outlaw
            Warrant warrant = openWarrant(data, outlaw.getUUID(), level.getGameTime());
            BountyEncounter enc = new BountyEncounter(
                    UUID.randomUUID(), outlaw.getUUID(), warrant.id(), warrant.revision(),
                    new CrimeCommunityKey(level.dimension().location(), 1), "TestHold", center,
                    BountyEncounter.State.PURSUIT, spawned.stream().map(Entity::getUUID).toList(),
                    guard.getUUID(), false, level.getGameTime(), level.getGameTime(),
                    center, 0, 0, 0, 76, 0, false);
            store.put(enc);
            McaCompat.setGuardTarget(guard, outlaw);

            // Force MCA VillagerEntityMCA.refreshBrain(level) (what vanilla/MCA/chunk-reload triggers!)
            if (guard instanceof Villager villager) {
                villager.refreshBrain(level);
            }
            helper.assertTrue(McaCompat.isGuard(guard),
                    "Elite bounty guard must remain mca:guard across Villager.refreshBrain");
            helper.assertTrue(McaHandles.despawnDelay(guard) >= BountyGuardSpawner.TEMPORARY_DESPAWN_DELAY,
                    "DespawnDelay must be restored after refreshBrain");
            helper.assertFalse(McaCompat.isPanicking(guard),
                    "Elite bounty guard must not panic after refreshBrain");

            // Barehanded punch from outlaw -> must NOT revert, must NOT panic, must keep targeting outlaw!
            for (int i = 0; i < 3; i++) {
                guard.invulnerableTime = 0;
                guard.hurt(level.damageSources().playerAttack(outlaw), 1.0F);
                BountyPursuitService.onBountyGuardDamaged(guard, level.damageSources().playerAttack(outlaw));
            }
            helper.assertTrue(McaCompat.isGuard(guard),
                    "Elite bounty guard must remain mca:guard after repeated barehanded punches");
            helper.assertFalse(McaCompat.isPanicking(guard),
                    "Healthy elite bounty guard must NOT panic when punched barehanded");
            LivingEntity activeTarget = McaCompat.getActiveAttackTarget(guard).orElse(null);
            helper.assertTrue(activeTarget != null && activeTarget.getUUID().equals(outlaw.getUUID()),
                    "Elite bounty guard must keep targeting the outlaw after barehanded hits, got " + activeTarget);
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(40.0D)).isEmpty(),
                    "Fighting elite bounty guards must not drop any bounty gear");

            // Ordinary MCA villager sanity check: never tagged as bounty guard
            civilian = spawnMcaVillager(helper, new BlockPos(9, 1, 9));
            helper.assertFalse(BountyGuardSpawner.isBountyGuard(civilian),
                    "Ordinary MCA villager must not be flagged as a bounty guard");

            helper.succeed();
        } finally {
            BountyEncounter active = store.activeForTarget(outlaw.getUUID());
            if (active != null) {
                store.close(active.encounterId());
            }
            for (Mob g : spawned) {
                BountyGuardSpawner.withdrawGuard(g);
            }
            if (civilian != null && !civilian.isRemoved()) {
                civilian.discard();
            }
            BountyPursuitService.clearRuntimeCaches();
            restoreBlocks(level, savedBlocks);
            close(online);
        }
    }

    @GameTest(template = "cell_parity", timeoutTicks = 120, batch = "bounty_escort_guard")
    public static void escortDefendsCaptiveAgainstVindicatorAndRangedPillagerAndResumes(GameTestHelper helper) {
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> savedBlocks = wideFloor(helper, 34);
        ServerLevel level = helper.getLevel();
        ServerPlayer captive = mockPlayer(helper, "bounty-gt-2", new BlockPos(6, 1, 6));
        AutoCloseable online = online(helper, captive);
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        BountyPursuitStore store = BountyPursuitService.store(level.getServer());
        List<Mob> guards = List.of();
        Vindicator vindicator = null;
        Pillager pillager = null;
        try {
            BlockPos center = helper.absolutePos(new BlockPos(6, 1, 6));
            Warrant warrant = openWarrant(data, captive.getUUID(), level.getGameTime());

            guards = BountyGuardSpawner.spawnParty(level, center, 2, 40.0D);
            helper.assertTrue(guards.size() >= 2, "Need 2 elite guards for escort defense test");
            Mob lead = guards.get(0);
            Mob wing = guards.get(1);
            lead.setPos(center.getX() + 2.0D, center.getY(), center.getZ());
            wing.setPos(center.getX() + 3.0D, center.getY(), center.getZ() + 1.0D);

            BountyEncounter pursuit = new BountyEncounter(
                    UUID.randomUUID(), captive.getUUID(), warrant.id(), warrant.revision(),
                    new CrimeCommunityKey(level.dimension().location(), 1), "TestHold", center,
                    BountyEncounter.State.PURSUIT, List.of(lead.getUUID(), wing.getUUID()),
                    lead.getUUID(), false, level.getGameTime(), level.getGameTime(),
                    center, 0, 0, 0, 76, 0, false);
            store.put(pursuit);
            helper.assertTrue(BountyPursuitService.beginEscortFromCapture(captive, lead),
                    "beginEscortFromCapture must establish active escort custody and tether");

            // Spawn a Vindicator at 5 blocks and a ranged Pillager at 16 blocks (> old 9-block radius!)
            vindicator = EntityType.VINDICATOR.create(level);
            pillager = EntityType.PILLAGER.create(level);
            helper.assertTrue(vindicator != null && pillager != null, "Failed to create illager test mobs");
            vindicator.setPos(center.getX() - 5.0D, center.getY(), center.getZ());
            pillager.setPos(center.getX() + 16.0D, center.getY(), center.getZ());
            vindicator.setTarget(captive);
            pillager.setTarget(captive);
            level.addFreshEntity(vindicator);
            level.addFreshEntity(pillager);

            // Simulate ranged Pillager hitting the cuffed captive at 16 blocks!
            BountyPursuitService.onEscortCaptiveHostileDamage(captive, level.damageSources().mobAttack(pillager));
            BountyPursuitService.tickServer(level.getServer());

            long now = level.getGameTime();
            LivingEntity leadTarget = McaCompat.getActiveAttackTarget(lead).orElse(null);
            LivingEntity wingTarget = McaCompat.getActiveAttackTarget(wing).orElse(null);
            helper.assertTrue(leadTarget != null && (leadTarget.getUUID().equals(pillager.getUUID())
                            || leadTarget.getUUID().equals(vindicator.getUUID())),
                    "Lead escort guard must engage active illager threat, got " + leadTarget);
            helper.assertTrue(wingTarget != null && (wingTarget.getUUID().equals(pillager.getUUID())
                            || wingTarget.getUUID().equals(vindicator.getUUID())),
                    "Wingman escort guard must engage active illager threat (incl. 16-block Pillager), got " + wingTarget);
            helper.assertTrue(BountyPursuitService.isGuardDefendingEscort(lead.getUUID(), now),
                    "Lead guard must be flagged as defending escort during active illager threat");

            // While lead is defending, EscortTransport must NOT yank the captive toward the fighting lead!
            List<TetherRecord> tethers = TetherService.forSubject(data, captive.getUUID());
            helper.assertTrue(!tethers.isEmpty(), "Escort tether must exist");
            lead.setPos(center.getX() + 8.0D, center.getY(), center.getZ());
            captive.setDeltaMovement(Vec3.ZERO);
            EscortTransport.Step stepWhileDefending = EscortTransport.tick(
                    level.getServer(), data, captive, tethers.get(0));
            helper.assertTrue(stepWhileDefending == EscortTransport.Step.SLACK,
                    "Escort tether must go SLACK while lead guard defends captive, got " + stepWhileDefending);

            // Eliminate both threats -> guards must clear stale targets and resume escort cleanly!
            vindicator.discard();
            pillager.discard();
            BountyPursuitService.tickServer(level.getServer());
            helper.assertFalse(BountyPursuitService.isGuardDefendingEscort(lead.getUUID(), level.getGameTime()),
                    "Lead guard defending flag must clear once threats are gone");
            helper.assertTrue(McaCompat.getActiveAttackTarget(lead).isEmpty(),
                    "Lead guard must clear stale threat target after threats die");
            helper.assertTrue(McaCompat.getActiveAttackTarget(wing).isEmpty(),
                    "Wingman guard must clear stale threat target after threats die");
            helper.assertTrue(BountyPursuitService.isActiveEscortCaptive(level.getServer(), captive.getUUID()),
                    "Escort must still be active and resumed after threats are cleared");

            helper.succeed();
        } finally {
            BountyEncounter active = store.activeForTarget(captive.getUUID());
            if (active != null) {
                BountyPursuitService.releaseFromEscort(level.getServer(), store, active, captive,
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN, 0L, null);
            }
            for (Mob g : guards) {
                BountyGuardSpawner.withdrawGuard(g);
            }
            if (vindicator != null && !vindicator.isRemoved()) vindicator.discard();
            if (pillager != null && !pillager.isRemoved()) pillager.discard();
            BountyPursuitService.clearRuntimeCaches();
            restoreBlocks(level, savedBlocks);
            close(online);
        }
    }

    @GameTest(template = "cell_parity", timeoutTicks = 120, batch = "bounty_escort_guard")
    public static void escortRelogPreservesCustodyAndFatalMobBlowTriggersBoundedBreakout(GameTestHelper helper) {
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> savedBlocks = wideFloor(helper, 34);
        ServerLevel level = helper.getLevel();
        net.minecraft.world.Difficulty prevDifficulty = level.getDifficulty();
        ServerPlayer captive = mockPlayer(helper, "bounty-gt-3", new BlockPos(6, 1, 6));
        AutoCloseable online = online(helper, captive);
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        BountyPursuitStore store = BountyPursuitService.store(level.getServer());
        List<Mob> guards = List.of();
        Vindicator vindicator = null;
        try {
            if (prevDifficulty == net.minecraft.world.Difficulty.PEACEFUL) {
                level.getServer().setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
            }
            BlockPos center = helper.absolutePos(new BlockPos(6, 1, 6));
            Warrant warrant = openWarrant(data, captive.getUUID(), level.getGameTime());

            guards = BountyGuardSpawner.spawnParty(level, center, 1, 40.0D);
            helper.assertTrue(!guards.isEmpty(), "Need at least 1 elite guard");
            Mob lead = guards.get(0);
            lead.setPos(center.getX() + 2.0D, center.getY(), center.getZ());

            BountyEncounter pursuit = new BountyEncounter(
                    UUID.randomUUID(), captive.getUUID(), warrant.id(), warrant.revision(),
                    new CrimeCommunityKey(level.dimension().location(), 1), "TestHold", center,
                    BountyEncounter.State.PURSUIT, List.of(lead.getUUID()),
                    lead.getUUID(), false, level.getGameTime(), level.getGameTime(),
                    center, 0, 0, 0, 76, 0, false);
            store.put(pursuit);
            helper.assertTrue(BountyPursuitService.beginEscortFromCapture(captive, lead),
                    "Escort capture must succeed");

            // 1. Simulate relog/restart reconciliation: ArrestService.reconcileOnLogin MUST NOT wipe bounty escort custody!
            ArrestService.reconcileOnLogin(captive);
            BountyPursuitService.onPlayerLogin(captive);
            CustodyRecord custodyAfterRelog = data.getCustody(captive.getUUID());
            helper.assertTrue(custodyAfterRelog != null && custodyAfterRelog.isLawful(),
                    "ArrestService.reconcileOnLogin must preserve active bounty escort GUARD custody across relogs");
            helper.assertTrue(RestraintService.state(captive).restrained(),
                    "Cuffed captive must remain restrained across relog reconciliation");
            helper.assertTrue(BountyPursuitService.isActiveEscortCaptive(level.getServer(), captive.getUUID()),
                    "Bounty escort must remain active after relog reconciliation");

            // 2. Nonlethal mob hit passes through normally (NO blanket invulnerability)
            vindicator = EntityType.VINDICATOR.create(level);
            helper.assertTrue(vindicator != null, "Failed to spawn vindicator");
            vindicator.setPos(center.getX() - 2.0D, center.getY(), center.getZ());
            level.addFreshEntity(vindicator);
            captive.setHealth(6.0F);
            captive.invulnerableTime = 0;
            captive.hurt(level.damageSources().mobAttack(vindicator), 2.0F);
            helper.assertTrue(captive.getHealth() < 6.0F && captive.getHealth() > 1.0F,
                    "Nonlethal hostile blow must damage captive normally (no blanket invulnerability), HP=" + captive.getHealth());
            helper.assertTrue(BountyPursuitService.isActiveEscortCaptive(level.getServer(), captive.getUUID()),
                    "Nonlethal hostile blow must NOT break escort");

            // 3. Fatal Vindicator hit clamps captive to 1.0F HP, breaks out of escort, and preserves open warrant!
            captive.setHealth(4.0F);
            captive.invulnerableTime = 0;
            captive.hurt(level.damageSources().mobAttack(vindicator), 18.0F);
            helper.assertTrue(captive.isAlive() && captive.getHealth() >= 0.99F && captive.getHealth() <= 1.01F,
                    "Fatal hostile blow on helpless cuffed captive must clamp to 1.0F HP, got " + captive.getHealth());
            helper.assertFalse(BountyPursuitService.isActiveEscortCaptive(level.getServer(), captive.getUUID()),
                    "Emergency breakout must release active escort so player can defend themselves");
            helper.assertFalse(RestraintService.state(captive).restrained(),
                    "Emergency breakout must clear physical restraints");
            helper.assertTrue(WarrantService.open(level.getServer(), captive.getUUID()).isPresent(),
                    "Emergency breakout must preserve the player's open warrant");

            helper.succeed();
        } finally {
            BountyEncounter active = store.activeForTarget(captive.getUUID());
            if (active != null) {
                BountyPursuitService.releaseFromEscort(level.getServer(), store, active, captive,
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN, 0L, null);
            }
            for (Mob g : guards) {
                BountyGuardSpawner.withdrawGuard(g);
            }
            if (vindicator != null && !vindicator.isRemoved()) vindicator.discard();
            BountyPursuitService.clearRuntimeCaches();
            if (level.getDifficulty() != prevDifficulty) {
                level.getServer().setDifficulty(prevDifficulty, true);
            }
            restoreBlocks(level, savedBlocks);
            close(online);
        }
    }

    private static Warrant openWarrant(CrimeWorldData data, UUID offender, long now) {
        Warrant w = Warrant.open(UUID.randomUUID(), offender, CrimeIds.HARM_VILLAGER, UUID.randomUUID(), now);
        data.putWarrant(w);
        return w;
    }

    private static void clearItemsAround(ServerLevel level, BlockPos center, double radius) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(radius))) {
            item.discard();
        }
    }

    private static Map<BlockPos, net.minecraft.world.level.block.state.BlockState> wideFloor(
            GameTestHelper helper, int radius) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(6, 0, 6));
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> saved = new java.util.LinkedHashMap<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                BlockPos floorPos = origin.offset(dx, 0, dz);
                net.minecraft.world.level.block.state.BlockState existing = level.getBlockState(floorPos);
                if (existing.isAir()) {
                    saved.put(floorPos.immutable(), existing);
                    level.setBlock(floorPos, Blocks.STONE.defaultBlockState(), 2);
                }
            }
        }
        return saved;
    }

    private static void restoreBlocks(ServerLevel level,
                                      Map<BlockPos, net.minecraft.world.level.block.state.BlockState> saved) {
        for (Map.Entry<BlockPos, net.minecraft.world.level.block.state.BlockState> entry : saved.entrySet()) {
            level.setBlock(entry.getKey(), entry.getValue(), 2);
        }
    }

    @SuppressWarnings("unchecked")
    private static Mob spawnMcaVillager(GameTestHelper helper, BlockPos at) {
        EntityType<? extends Mob> type = (EntityType<? extends Mob>) BuiltInRegistries.ENTITY_TYPE
                .getOptional(MCA_MALE).orElseThrow();
        Mob mob = helper.spawn(type, at);
        if (mob instanceof Villager v) {
            v.setAge(0);
        }
        mob.setOnGround(true);
        return mob;
    }

    private static ServerPlayer mockPlayer(GameTestHelper helper, String name, BlockPos rel) {
        ServerLevel level = helper.getLevel();
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), connection,
                player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        BlockPos pos = helper.absolutePos(rel);
        player.setPos(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        player.setGameMode(GameType.SURVIVAL);
        try {
            var invField = ServerPlayer.class.getDeclaredField("spawnInvulnerableTime");
            invField.setAccessible(true);
            invField.setInt(player, 0);
        } catch (ReflectiveOperationException ignored) {
        }
        return player;
    }

    @SuppressWarnings("unchecked")
    private static AutoCloseable online(GameTestHelper helper, ServerPlayer player) {
        try {
            PlayerList playerList = helper.getLevel().getServer().getPlayerList();
            var listField = PlayerList.class.getDeclaredField("players");
            var mapField = PlayerList.class.getDeclaredField("playersByUUID");
            listField.setAccessible(true);
            mapField.setAccessible(true);
            List<ServerPlayer> players = (List<ServerPlayer>) listField.get(playerList);
            Map<UUID, ServerPlayer> byId = (Map<UUID, ServerPlayer>) mapField.get(playerList);
            players.add(player);
            byId.put(player.getUUID(), player);
            return () -> {
                byId.remove(player.getUUID(), player);
                players.remove(player);
            };
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void close(AutoCloseable online) {
        try {
            online.close();
        } catch (Exception ignored) {
        }
    }
}
