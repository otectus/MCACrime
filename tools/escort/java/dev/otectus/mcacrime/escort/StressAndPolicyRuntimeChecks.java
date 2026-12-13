package dev.otectus.mcacrime.escort;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.enforcement.ActiveIncidentRegistry;
import dev.otectus.mcacrime.enforcement.NpcArrestService;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.JailSiteFinder;
import dev.otectus.mcacrime.facility.JailTemplate;
import dev.otectus.mcacrime.facility.JailTemplateLoader;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.SettlementIdentityResolver;
import dev.otectus.mcacrime.facility.SettlementRecord;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static dev.otectus.mcacrime.escort.EscortRuntimeChecks.Y;
import static dev.otectus.mcacrime.escort.EscortRuntimeChecks.require;

/**
 * Production Forge dedicated-server stress, scaling (>512), interrupted-build rollback across restart,
 * and 0.9.7 custody/policy/backfill checks.
 */
final class StressAndPolicyRuntimeChecks {

    private static final ResourceLocation OVERWORLD = new ResourceLocation("minecraft", "overworld");
    private static final ResourceLocation PLAINS_VILLAGE = new ResourceLocation("minecraft", "village_plains");
    private static final ResourceLocation JIGSAW = new ResourceLocation("minecraft", "jigsaw");

    private final EscortRuntimeChecks host;
    private boolean ran;

    StressAndPolicyRuntimeChecks(EscortRuntimeChecks host) {
        this.host = host;
    }

    void tick() throws Exception {
        if (host.ticks < 20 || ran) {
            return;
        }
        ran = true;
        if ("placement-stress".equals(EscortRuntimeChecks.SCENARIO)) {
            if (EscortRuntimeChecks.PHASE == 0) {
                runPlacementStressPhase0();
            } else {
                runPlacementStressPhase1();
            }
        } else {
            runCustody097();
        }
        host.finish();
    }

    private void runPlacementStressPhase0() throws Exception {
        MinecraftServer server = host.server;
        ServerLevel level = server.overworld();
        PermanentJailStore store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        store.setAutoCommission(false);

        Runtime rt = Runtime.getRuntime();
        System.gc();
        long heapBefore = rt.totalMemory() - rt.freeMemory();

        // 1. Seed 600 jails & 600 settlements (exceeding legacy 512 ceiling)
        for (int i = 0; i < 600; i++) {
            String sid = "stress:bulk|" + i;
            PermanentJail j = new PermanentJail(
                    UUID.randomUUID(), OVERWORLD, i + 1, PermanentJail.Origin.COMMISSIONED,
                    new BlockPos(2000 + i * 24, 64, 2000), new BlockPos(2000 + i * 24 + 8, 70, 2006),
                    new BlockPos(2000 + i * 24 + 4, 65, 1999),
                    List.of(new PermanentJail.Slot(0, new BlockPos(2000 + i * 24 + 2, 65, 2004),
                            new BlockPos(2000 + i * 24 + 2, 65, 2003), true)),
                    i + 1, PermanentJail.State.ACTIVE, "Bulk_" + i, 100L + i, List.of(),
                    sid, "plains", "mcacrime:plains_watchhouse", false, false);
            require(store.put(j), "Failed storing jail past 512 cap at " + i);
            SettlementRecord s = new SettlementRecord(
                    sid, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                    SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(100 + i, 100),
                    new BlockPos(2000 + i * 24 - 24, 50, 1976), new BlockPos(2000 + i * 24 + 24, 90, 2024),
                    new BlockPos(2000 + i * 24, 64, 2000), i + 1, "BulkTown" + i,
                    SettlementRecord.Status.COMMISSIONED, "none", 0L, 0, 0, j.id(), 1L, 1L);
            require(store.putSettlement(s), "Failed storing settlement " + i);
        }
        require(store.jails().size() == 600 && store.settlements().size() == 600,
                "Expected 600 bulk jails & settlements");

        // 2. Build tall uneven cobblestone piers (dy=0..3 every other col) covering -46..46 except outer-ring odd plot (+31..+43, +3..+15)
        BlockPos center = new BlockPos(0, Y, 0);
        for (int dx = -46; dx <= 46; dx++) {
            for (int dz = -46; dz <= 46; dz++) {
                level.setBlock(center.offset(dx, -2, dz), Blocks.DIRT.defaultBlockState(), 2 | 16);
                level.setBlock(center.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
                boolean openOuter = dx >= 29 && dx <= 43 && dz >= 3 && dz <= 15;
                boolean obstacleCol = !openOuter && Math.max(Math.abs(dx), Math.abs(dz)) >= 5;
                int wallH = obstacleCol ? 3 : 0;
                for (int dy = 0; dy <= 7; dy++) {
                    BlockState fill = (dy < wallH)
                            ? Blocks.OAK_PLANKS.defaultBlockState()
                            : Blocks.AIR.defaultBlockState();
                    level.setBlock(center.offset(dx, dy, dz), fill, 2 | 16);
                }
            }
        }
        BlockPos chestPos = center.offset(8, 0, 2);
        level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 2 | 16);
        if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
            chest.setItem(0, new ItemStack(Items.EMERALD, 12));
        }
        BlockPos cropPos = center.offset(-7, 0, 2);
        level.setBlock(cropPos.below(), Blocks.FARMLAND.defaultBlockState(), 2 | 16);
        level.setBlock(cropPos, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 3), 2 | 16);

        SettlementRecord outerRec = new SettlementRecord(
                "stress:outer|0,0", OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(center),
                center.offset(-48, -8, -48), center.offset(48, 24, 48), center, -1, "OuterForge",
                SettlementRecord.Status.PENDING, "discovered", 0L, 0, 0, null, 1L, 1L);
        store.putSettlement(outerRec);

        List<JailTemplate> templates = JailTemplateLoader.selectTemplates("plains",
                SettlementRecord.ElevationMode.SURFACE, null, null);
        double worstStepMs = 0.0;
        JailSiteFinder.SearchStep found = null;
        for (int t = 0; t < 250; t++) {
            long s0 = System.nanoTime();
            JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                    level, store, outerRec, templates, List.of(), 45, true,
                    JailSiteFinder.DEFAULT_BUDGET_PER_TICK, false);
            worstStepMs = Math.max(worstStepMs, (System.nanoTime() - s0) / 1_000_000.0);
            if (step.kind() == JailSiteFinder.StepKind.FOUND) {
                found = step;
                break;
            }
            outerRec = outerRec.withSearchProgress(step.nextCursor(), 0L, step.summary(), SettlementRecord.Status.PENDING, t);
        }
        require(found != null && found.resolvedOrigin() != null, "Outer-ring odd search failed");
        double dist = Math.sqrt(found.resolvedOrigin().distSqr(center));
        require(dist >= 29.0, "Expected outer-ring distance >=29, got " + dist);
        require(level.getBlockState(chestPos).is(Blocks.CHEST)
                        && level.getBlockEntity(chestPos) instanceof ChestBlockEntity c2
                        && c2.getItem(0).getCount() == 12,
                "Inner chest/items damaged during search");
        require(level.getBlockState(cropPos).is(Blocks.WHEAT), "Inner crop damaged during search");

        var builtOuter = dev.otectus.mcacrime.facility.JailCommissioning.commission(
                level, -1, found.resolvedOrigin(), "outer_perm");
        require(builtOuter.jail() != null, "Commissioning outer plot refused: " + builtOuter.refusal());
        store.putSettlement(outerRec.withJail(builtOuter.jail().id(), SettlementRecord.Status.COMMISSIONED, level.getGameTime()));

        // SKY elevation mode check + Neighboring settlements distinctness
        BlockPos skyBase = new BlockPos(36, Y + 18, -26);
        for (int dx = -4; dx <= 8; dx++) {
            for (int dz = -4; dz <= 8; dz++) {
                level.setBlock(skyBase.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                for (int dy = 0; dy <= 6; dy++) {
                    level.setBlock(skyBase.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
        SettlementRecord skyRec = new SettlementRecord(
                "stress:sky|36,-26", OVERWORLD, PLAINS_VILLAGE, JIGSAW, "skyvillages", "sky",
                SettlementRecord.ElevationMode.SKY, false, false, new ChunkPos(skyBase),
                skyBase.offset(-16, -4, -16), skyBase.offset(16, 16, 16), skyBase.offset(-10, 0, 0),
                -1, "SkyForge", SettlementRecord.Status.PENDING, "discovered", 0L, 0, 0, null, 1L, 1L);
        JailSiteFinder.SearchStep skyFound = JailSiteFinder.stepSearch(
                level, store, skyRec,
                JailTemplateLoader.selectTemplates("sky", SettlementRecord.ElevationMode.SKY, null, null),
                List.of(), 24, true, 512, false);
        require(skyFound.kind() == JailSiteFinder.StepKind.FOUND && skyFound.resolvedOrigin() != null
                        && Math.abs(skyFound.resolvedOrigin().getY() - skyBase.getY()) <= 2,
                "SKY search must keep sky island elevation, got " + skyFound);

        SettlementRecord n1 = SettlementIdentityResolver.registerOrUpdateStructure(
                store, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(20, 20),
                new BlockPos(320, 64, 320), new BlockPos(352, 80, 352), new BlockPos(336, 64, 336), 1L);
        SettlementRecord n2 = SettlementIdentityResolver.registerOrUpdateStructure(
                store, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(23, 20),
                new BlockPos(368, 64, 320), new BlockPos(400, 80, 352), new BlockPos(384, 64, 336), 1L);
        require(!n1.id().equals(n2.id()), "Neighboring settlements must stay distinct");

        // 3. Leave interrupted State.BUILDING jail in chunk (0,0) for Phase 1 restart rollback verification
        BlockPos rbA = new BlockPos(1, Y, 1);
        BlockPos rbB = new BlockPos(2, Y, 1);
        BlockPos rbMod = new BlockPos(3, Y, 1);
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        Block stone = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "reinforced_stone"));
        BlockState rStone = stone.defaultBlockState();
        level.setBlock(rbA, grass, 2 | 16);
        level.setBlock(rbB, grass, 2 | 16);
        level.setBlock(rbMod, grass, 2 | 16);
        List<PermanentJail.Placement> journal = List.of(
                new PermanentJail.Placement(rbA, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(rStone)),
                new PermanentJail.Placement(rbB, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(rStone)),
                new PermanentJail.Placement(rbMod, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(rStone)));
        level.setBlock(rbA, rStone, 2 | 16);
        level.setBlock(rbB, rStone, 2 | 16);
        level.setBlock(rbMod, Blocks.OBSIDIAN.defaultBlockState(), 2 | 16);
        UUID brokenId = UUID.randomUUID();
        PermanentJail broken = new PermanentJail(brokenId, OVERWORLD, -1, PermanentJail.Origin.COMMISSIONED,
                rbA, rbMod, rbA, List.of(), 0, PermanentJail.State.BUILDING, "BrokenPhase0", 1L, journal);
        require(store.put(broken), "Failed saving interrupted BUILDING jail");

        Files.writeString(Path.of("stress-broken-id.txt"), brokenId + "\n" + builtOuter.jail().id());
        System.gc();
        long heapAfter = rt.totalMemory() - rt.freeMemory();
        host.results.add(String.format("NOTE phase 0 metrics: jails=%d settlements=%d outerDist=%.1f worstSearchTickMs=%.2f heapDeltaKB=%d",
                store.jails().size(), store.settlements().size(), dist, worstStepMs, (heapAfter - heapBefore) / 1024L));
        host.results.add("PASS phase 0 seeded >512 store, outer-ring plot, SKY elevation, and interrupted BUILDING state");
    }

    private void runPlacementStressPhase1() throws Exception {
        MinecraftServer server = host.server;
        ServerLevel level = server.overworld();
        PermanentJailStore store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        String[] meta = Files.readString(Path.of("stress-broken-id.txt")).trim().split("\\R");
        UUID brokenId = UUID.fromString(meta[0]);
        UUID outerId = UUID.fromString(meta[1]);

        long t0 = System.nanoTime();
        PermanentJails.tick(server);
        dev.otectus.mcacrime.facility.JailCommissioning.tick(server);
        double recoveryMs = (System.nanoTime() - t0) / 1_000_000.0;

        require(store.jail(brokenId) == null, "Interrupted BUILDING jail must be rolled back on restart");
        require(store.jail(outerId) != null, "Outer permanent jail must survive restart");
        require(store.jails().size() >= 601, "Expected >=601 jails persisted across restart, got " + store.jails().size());
        require(level.getBlockState(new BlockPos(1, Y, 1)).is(Blocks.GRASS_BLOCK)
                        && level.getBlockState(new BlockPos(2, Y, 1)).is(Blocks.GRASS_BLOCK),
                "Rollback must restore unchanged BUILDING blocks");
        require(level.getBlockState(new BlockPos(3, Y, 1)).is(Blocks.OBSIDIAN),
                "Rollback must NOT overwrite modified obsidian block");
        long outerCount = store.jails().stream().filter(j -> "stress:outer|0,0".equals(j.settlementId())).count();
        require(outerCount == 1L, "Second pass must produce zero duplicates for outer settlement, count=" + outerCount);

        host.results.add(String.format("NOTE phase 1 reload: persistedJails=%d recoveryTickMs=%.2f outerDuplicates=%d",
                store.jails().size(), recoveryMs, outerCount - 1));
        host.results.add("PASS phase 1 restart recovery, >512 persistence, selective rollback & zero duplicates verified");
    }

    private void runCustody097() throws Exception {
        MinecraftServer server = host.server;
        ServerLevel level = server.overworld();
        CrimeWorldData data = CrimeWorldData.get(server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        store.setAutoCommission(false);
        McaCrimeConfig.COMMON.npcOffendersEligible.set(true);
        McaCrimeConfig.COMMON.enableNpcCrime.set(true);
        McaCrimeConfig.COMMON.npcCrimeKidnapping.set(true);
        McaCrimeConfig.COMMON.npcKidnapPlayers.set(true);

        host.platform(level, -4, 24, -4, 16);
        PermanentJail jail = buildTwoCellPermanentJail(level, new BlockPos(8, Y, 0), "custody_097_perm");
        LivingEntity kidnapper = host.villager(2.5, 2.5, null);
        LivingEntity guard = host.villager(3.5, 2.5, new ResourceLocation("mca", "guard"));
        ServerPlayer victim = host.player(UUID.randomUUID(), 2.5, Y, 3.5);

        CaptureCommitResult cap = CustodyService.captureByNpcQuiet(server, kidnapper, victim);
        require(cap == CaptureCommitResult.CAPTURED, "Expected kidnap capture, got " + cap);
        CustodyRecord vicCustody = data.getCustody(victim.getUUID());
        RestraintService.applySystemIssued(victim, RestraintDefinitions.DUCK_TAPE_HEAD,
                RestraintSlot.HEAD, AppliedRestraint.ApplicationContext.UNLAWFUL, vicCustody.getCustodyId());
        RestraintService.applySystemIssued(victim, RestraintDefinitions.DUCK_TAPE_ARMS,
                RestraintSlot.ARMS, AppliedRestraint.ApplicationContext.UNLAWFUL, vicCustody.getCustodyId());
        TetherService.escort(kidnapper, victim);

        long now = level.getGameTime();
        NpcCrimeStore epStore = data.store(NpcCrimeStore.class);
        NpcCrimeEpisode ep = new NpcCrimeEpisode(UUID.randomUUID(), NpcCrimeEpisode.Kind.KIDNAP,
                kidnapper.getUUID(), victim.getUUID(), true, OVERWORLD, -1,
                NpcCrimeEpisode.Stage.HOLDING, now, now, new BlockPos(2, Y, 2), false, 0, "");
        epStore.put(ep);

        UUID recordId = UUID.randomUUID();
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

        require(NpcArrestService.arrest(level, kidnapper, guard, incident), "Witnessed NPC kidnapper arrest failed");
        for (int t = 0; t < 12; t++) {
            NpcCrimeDirector.tick(server);
        }
        require(!CustodyRegistry.isCaptive(server, victim.getUUID()), "Victim was not freed on kidnapper arrest");
        require(TetherService.active(data, victim.getUUID()).isEmpty(), "Victim tether remained after arrest");

        var res = PermanentJails.reserve(level, kidnapper.getUUID(),
                data.getCustody(kidnapper.getUUID()).getSentenceId(), kidnapper.blockPosition());
        require(res.isPresent(), "Expected permanent jail cell reservation for kidnapper");
        kidnapper.teleportTo(res.get().anchor().pos().getX() + 0.5, res.get().anchor().pos().getY(),
                res.get().anchor().pos().getZ() + 0.5);
        require(PermanentJails.onArrived(server, kidnapper.getUUID(),
                data.getCustody(kidnapper.getUUID()).getSentenceId()), "PermanentJails.onArrived failed");
        require(PermanentJails.holds(server, kidnapper.getUUID()), "PermanentJails must hold kidnapper");
        require(data.holdingCells().isEmpty(), "Temporary cage created despite permanent jail!");

        // Simultaneous arrests, damaged slot skipping, policy/fallback & backfill commands
        PermanentJails.releaseFor(server, kidnapper.getUUID());
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var rA = PermanentJails.reserve(level, a, UUID.randomUUID(), new BlockPos(8, Y, 0));
        var rB = PermanentJails.reserve(level, b, UUID.randomUUID(), new BlockPos(8, Y, 0));
        var rC = PermanentJails.reserve(level, c, UUID.randomUUID(), new BlockPos(8, Y, 0));
        require(rA.isPresent() && rB.isPresent() && rA.get().slot().index() != rB.get().slot().index(),
                "Simultaneous arrests must get distinct slots");
        require(rC.isEmpty(), "Third simultaneous arrest must see full jail");
        PermanentJails.releaseFor(server, a);
        PermanentJails.releaseFor(server, b);

        level.setBlock(jail.slots().get(0).door(), Blocks.AIR.defaultBlockState(), 2 | 16);
        var damagedCheck = PermanentJails.reserve(level, a, UUID.randomUUID(), new BlockPos(8, Y, 0));
        require(damagedCheck.isPresent() && damagedCheck.get().slot().index() == 1,
                "Damaged slot #0 must be skipped for healthy slot #1");
        PermanentJails.releaseFor(server, a);

        store.setPolicy(JailProvisioning.PERMANENT_ONLY);
        require(!PermanentJails.temporaryCellsAllowed(server), "PERMANENT_ONLY must never allow temp cages");
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(false);
        require(!PermanentJails.temporaryCellsAllowed(server), "emergencyTemporaryFallback=false must disable temp cages");
        McaCrimeConfig.COMMON.emergencyTemporaryFallback.set(true);
        McaCrimeConfig.COMMON.buildHoldingCell.set(false);
        require(!PermanentJails.temporaryCellsAllowed(server), "buildHoldingCell=false must disable temp cages");

        var disp = server.getCommands().getDispatcher();
        var src = server.createCommandSourceStack();
        require(disp.execute("crime facility autocommission on", src) == 1 && store.autoCommission(),
                "autocommission on failed");
        require(disp.execute("crime facility autocommission off", src) == 0 && !store.autoCommission(),
                "autocommission off failed");
        require(disp.execute("crime facility policy permanent_only", src) > 0 && store.policy() == JailProvisioning.PERMANENT_ONLY,
                "policy permanent_only failed");
        require(disp.execute("crime facility policy prefer_permanent", src) > 0
                && disp.execute("crime facility backfill preview", src) >= 0
                && disp.execute("crime facility backfill start", src) > 0 && store.backfillActive(),
                "backfill command flow failed");
        host.results.add("PASS custody-097: NPC kidnapper arrest -> victim freed + permanent jail (0 temp cages), simultaneous/damaged/policies/backfill verified");
    }

    private PermanentJail buildTwoCellPermanentJail(ServerLevel level, BlockPos origin, String name) {
        Block wall = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "reinforced_stone"));
        Block bunk = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "bunk"));
        Block door = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "cell_door"));
        for (int dx = 0; dx <= 8; dx++) {
            for (int dz = 0; dz <= 6; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                for (int dy = 0; dy <= 3; dy++) {
                    boolean shell = dx == 0 || dx == 8 || dz == 0 || dz == 6 || dy == 3;
                    level.setBlock(origin.offset(dx, dy, dz),
                            shell ? wall.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
        for (int dy = 0; dy <= 2; dy++) {
            for (int dx : new int[] { 1, 3, 5, 7 }) {
                level.setBlock(origin.offset(dx, dy, 3), wall.defaultBlockState(), 2 | 16);
            }
            level.setBlock(origin.offset(4, dy, 1), wall.defaultBlockState(), 2 | 16);
            level.setBlock(origin.offset(4, dy, 2), wall.defaultBlockState(), 2 | 16);
        }
        for (int doorX : new int[] { 2, 6 }) {
            BlockPos lower = origin.offset(doorX, 0, 3);
            BlockState base = door.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                    .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT)
                    .setValue(BlockStateProperties.OPEN, true);
            level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
            level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
        }
        BlockPos ext = origin.offset(4, 0, 6);
        BlockState oak = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT)
                .setValue(BlockStateProperties.OPEN, false);
        level.setBlock(ext, oak.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
        level.setBlock(ext.above(), oak.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
        level.setBlock(origin.offset(4, -1, 7), Blocks.COBBLESTONE.defaultBlockState(), 2 | 16);
        for (int bx : new int[] { 1, 7 }) {
            BlockPos foot = origin.offset(bx, 0, 1);
            BlockState bs = bunk.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
            level.setBlock(foot, bs.setValue(BlockStateProperties.BED_PART, BedPart.FOOT), 2 | 16);
            level.setBlock(foot.south(), bs.setValue(BlockStateProperties.BED_PART, BedPart.HEAD), 2 | 16);
        }
        var reg = PermanentJails.register(level, origin, origin.offset(8, 3, 6), name, PermanentJail.Origin.PLAYER_BUILT);
        require(reg.jail() != null, "Failed registering two-cell test jail: " + reg.refusalKey());
        return reg.jail();
    }
}
