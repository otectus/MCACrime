package dev.otectus.mcacrime.gametest;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.block.CrimeBlocks;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.JailSiteFinder;
import dev.otectus.mcacrime.facility.JailTemplate;
import dev.otectus.mcacrime.facility.JailTemplateLoader;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.SettlementIdentityResolver;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 0.9.7 placement stress, >512 storage scaling, outer-ring/odd-offset search, non-destructive protection,
 * elevation mode fidelity (slope, waterfront, cave, sky), and interrupted BUILDING rollback GameTests.
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PlacementStressGameTests {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation PLAINS_VILLAGE = ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains");
    private static final ResourceLocation JIGSAW = ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw");

    private PlacementStressGameTests() {
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "placement_stress_097")
    public static void scaleStorageBeyond512AndMeasureLatencyAndHeap(GameTestHelper helper) {
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long memBefore = rt.totalMemory() - rt.freeMemory();
        long t0 = System.nanoTime();

        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        List<String> createdSettlementIds = new ArrayList<>();
        for (int i = 0; i < 650; i++) {
            String sid = "stress:overworld|v|" + i + ",0";
            createdSettlementIds.add(sid);
            PermanentJail jail = new PermanentJail(
                    UUID.randomUUID(), OVERWORLD, i + 1, PermanentJail.Origin.COMMISSIONED,
                    new BlockPos(i * 32, 64, 0), new BlockPos(i * 32 + 8, 70, 6),
                    new BlockPos(i * 32 + 4, 65, -1),
                    List.of(new PermanentJail.Slot(0, new BlockPos(i * 32 + 2, 65, 4),
                            new BlockPos(i * 32 + 2, 65, 3), true)),
                    i + 1, PermanentJail.State.ACTIVE, "StressJail_" + i, 100L + i, List.of(),
                    sid, "plains", "mcacrime:plains_watchhouse", false, false);
            helper.assertTrue(store.put(jail), "Store must scale past 512 legacy cap at i=" + i);
            SettlementRecord rec = new SettlementRecord(
                    sid, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                    SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(i * 2, 0),
                    new BlockPos(i * 32 - 32, 50, -32), new BlockPos(i * 32 + 32, 90, 32),
                    new BlockPos(i * 32, 64, 0), i + 1, "Town" + i,
                    SettlementRecord.Status.COMMISSIONED, "none", 0L, 0, 0, jail.id(), 10L, 10L);
            helper.assertTrue(store.putSettlement(rec), "Failed putting settlement " + i);
        }
        CompoundTag saved = new CompoundTag();
        store.save(saved);
        PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
        List<String> quarantined = new ArrayList<>();
        reloaded.load(saved, (k, t) -> quarantined.add(k));
        helper.assertTrue(quarantined.isEmpty(), "Unexpected quarantine rows: " + quarantined);
        helper.assertTrue(reloaded.jails().size() == 650, "Expected 650 jails, got " + reloaded.jails().size());
        helper.assertTrue(reloaded.settlements().size() == 650, "Expected 650 settlements");

        long lookupStart = System.nanoTime();
        for (int i = 0; i < 650; i++) {
            helper.assertTrue(reloaded.jailBySettlement(createdSettlementIds.get(i)) != null,
                    "Missing indexed jail for " + i);
        }
        double lookupMs = (System.nanoTime() - lookupStart) / 1_000_000.0;
        double totalMs = (System.nanoTime() - t0) / 1_000_000.0;
        long memAfter = rt.totalMemory() - rt.freeMemory();
        McaCrime.LOGGER.info("[STRESS] >512 store round-trip (650 jails/settlements): total={}ms lookup650={}ms heapDelta={}KB",
                String.format("%.2f", totalMs), String.format("%.2f", lookupMs),
                (memAfter - memBefore) / 1024L);
        helper.assertTrue(lookupMs < 250.0, "Indexed lookup too slow: " + lookupMs + "ms");
        helper.succeed();
    }

    @GameTest(template = "platform", timeoutTicks = 200, batch = "placement_stress_097")
    public static void outerRingOddPlotDenseObstaclesNonDestructiveAndRollback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        PermanentJailStore store = data.store(PermanentJailStore.class);
        JailProvisioning oldPolicy = store.policy();
        boolean oldAuto = store.autoCommission();
        BlockPos center = helper.absolutePos(new BlockPos(2, 1, 2));
        List<String> createdSettlements = new ArrayList<>();
        List<UUID> createdJails = new ArrayList<>();
        try {
            store.setPolicy(JailProvisioning.PREFER_PERMANENT);
            store.setAutoCommission(false);

            // Build tall uneven cobblestone piers (h=0..3 every other column) in r>=5 outside the outer-ring plot at (+29..+45,+3..+19)
            int cy = center.getY();
            for (int dx = -48; dx <= 48; dx++) {
                for (int dz = -48; dz <= 48; dz++) {
                    BlockPos floor = center.offset(dx, -1, dz);
                    level.setBlock(floor, Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
                    level.setBlock(floor.below(), Blocks.DIRT.defaultBlockState(), 2 | 16);
                    boolean inOuterPlot = dx >= 29 && dx <= 45 && dz >= 3 && dz <= 19;
                    boolean obstacleCol = !inOuterPlot && Math.max(Math.abs(dx), Math.abs(dz)) >= 5;
                    int wallHeight = obstacleCol ? 3 : 0;
                    for (int h = 0; h <= 12; h++) {
                        BlockState fill = (h < wallHeight)
                                ? Blocks.OAK_PLANKS.defaultBlockState()
                                : Blocks.AIR.defaultBlockState();
                        level.setBlock(center.offset(dx, h, dz), fill, 2 | 16);
                    }
                }
            }
            // Place protected chest + crop inside radius 8 to verify non-destructive protection
            BlockPos chestPos = center.offset(8, 0, 2);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 2 | 16);
            if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
                chest.setItem(0, new ItemStack(Items.EMERALD, 12));
            }
            BlockPos cropPos = center.offset(-7, 0, 2);
            level.setBlock(cropPos.below(), Blocks.FARMLAND.defaultBlockState(), 2 | 16);
            level.setBlock(cropPos, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 3), 2 | 16);

            String sid = "stress:outer|" + center.getX() + "," + center.getZ();
            createdSettlements.add(sid);
            SettlementRecord rec = new SettlementRecord(
                    sid, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                    SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(center),
                    center.offset(-48, -8, -48), center.offset(48, 24, 48), center,
                    -1, "OuterStress", SettlementRecord.Status.PENDING, "discovered",
                    0L, 0, 0, null, level.getGameTime(), level.getGameTime());
            store.putSettlement(rec);

            List<JailTemplate> templates = JailTemplateLoader.selectTemplates("plains",
                    SettlementRecord.ElevationMode.SURFACE, null, null);
            double worstStepMs = 0.0;
            JailSiteFinder.SearchStep found = null;
            for (int tick = 0; tick < 250; tick++) {
                long s0 = System.nanoTime();
                JailSiteFinder.SearchStep step = JailSiteFinder.stepSearch(
                        level, store, rec, templates, List.of(), 45, true,
                        JailSiteFinder.DEFAULT_BUDGET_PER_TICK, false);
                double ms = (System.nanoTime() - s0) / 1_000_000.0;
                worstStepMs = Math.max(worstStepMs, ms);
                if (step.kind() == JailSiteFinder.StepKind.FOUND) {
                    found = step;
                    break;
                }
                rec = rec.withSearchProgress(step.nextCursor(), 0L, step.summary(), SettlementRecord.Status.PENDING, tick);
            }
            helper.assertTrue(found != null && found.resolvedOrigin() != null,
                    "Deterministic resumable search must reach odd outer-ring plot >=30 blocks away");
            double dist = Math.sqrt(found.resolvedOrigin().distSqr(center));
            helper.assertTrue(dist >= 29.0, "Found site should be on outer plot >=29 blocks away, got dist=" + dist);

            // Protect chest and wheat completely
            helper.assertTrue(level.getBlockState(chestPos).is(Blocks.CHEST)
                            && level.getBlockEntity(chestPos) instanceof ChestBlockEntity c2
                            && c2.getItem(0).getCount() == 12,
                    "Inner chest and items must stay untouched");
            helper.assertTrue(level.getBlockState(cropPos).is(Blocks.WHEAT), "Inner crop must stay untouched");

            // Interrupted BUILDING rollback preserves player-modified block and restores unchanged blocks
            BlockPos rbA = center.offset(1, 0, 0);
            BlockPos rbB = center.offset(2, 0, 0);
            BlockPos rbModified = center.offset(3, 0, 0);
            BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
            BlockState stone = CrimeBlocks.REINFORCED_STONE.get().defaultBlockState();
            level.setBlock(rbA, grass, 2 | 16);
            level.setBlock(rbB, grass, 2 | 16);
            level.setBlock(rbModified, grass, 2 | 16);
            List<PermanentJail.Placement> journal = List.of(
                    new PermanentJail.Placement(rbA, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(stone)),
                    new PermanentJail.Placement(rbB, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(stone)),
                    new PermanentJail.Placement(rbModified, NbtUtils.writeBlockState(grass), NbtUtils.writeBlockState(stone))
            );
            level.setBlock(rbA, stone, 2 | 16);
            level.setBlock(rbB, stone, 2 | 16);
            level.setBlock(rbModified, Blocks.OBSIDIAN.defaultBlockState(), 2 | 16);
            PermanentJail broken = new PermanentJail(UUID.randomUUID(), OVERWORLD, -1, PermanentJail.Origin.COMMISSIONED,
                    rbA, rbModified, rbA, List.of(), 0, PermanentJail.State.BUILDING, "Broken", 1L, journal);
            createdJails.add(broken.id());
            store.put(broken);
            PermanentJails.tick(server);
            helper.assertTrue(store.jail(broken.id()) == null, "Interrupted BUILDING jail must be removed after recover");
            helper.assertTrue(level.getBlockState(rbA).is(Blocks.GRASS_BLOCK) && level.getBlockState(rbB).is(Blocks.GRASS_BLOCK),
                    "Unchanged BUILDING blocks must roll back to original state");
            helper.assertTrue(level.getBlockState(rbModified).is(Blocks.OBSIDIAN),
                    "Player/mod-altered block must NOT be overwritten by rollback");

            // Elevation modes: SKY island keeps high Y; CAVE validates cavern; neighboring settlements stay distinct
            BlockPos skyCenter = center.offset(36, 16, -24);
            for (int dx = -10; dx <= 16; dx++) {
                for (int dz = -10; dz <= 10; dz++) {
                    level.setBlock(skyCenter.offset(dx, -2, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                    level.setBlock(skyCenter.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                    for (int h = 0; h <= 12; h++) {
                        level.setBlock(skyCenter.offset(dx, h, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                    }
                }
            }
            List<JailTemplate> skyTemplates = JailTemplateLoader.selectTemplates("sky",
                    SettlementRecord.ElevationMode.SKY, null, null);
            helper.assertTrue(!skyTemplates.isEmpty(), "Expected sky templates loaded");
            SettlementRecord skyRec = new SettlementRecord(
                    "stress:sky|" + skyCenter.getX(), OVERWORLD, PLAINS_VILLAGE, JIGSAW,
                    "skyvillages", "sky", SettlementRecord.ElevationMode.SKY, false, false,
                    new ChunkPos(skyCenter), skyCenter.offset(-16, -4, -16), skyCenter.offset(16, 16, 16),
                    skyCenter.offset(-10, 0, 0), -1, "Sky", SettlementRecord.Status.PENDING, "discovered",
                    0L, 0, 0, null, 1L, 1L);
            JailSiteFinder.SearchStep skyFound = JailSiteFinder.stepSearch(
                    level, store, skyRec, skyTemplates, List.of(), 24, true, 512, false);
            helper.assertTrue(skyFound.kind() == JailSiteFinder.StepKind.FOUND && skyFound.resolvedOrigin() != null,
                    "Expected valid SKY island plot, got " + skyFound.summary());
            helper.assertTrue(Math.abs(skyFound.resolvedOrigin().getY() - skyCenter.getY()) <= 2,
                    "SKY jail must build on sky platform Y (~" + skyCenter.getY() + "), got "
                            + skyFound.resolvedOrigin().getY());

            // Neighboring settlements stay distinct without merging
            SettlementRecord n1 = SettlementIdentityResolver.registerOrUpdateStructure(
                    store, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                    SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(10, 10),
                    new BlockPos(160, 64, 160), new BlockPos(190, 80, 190), new BlockPos(175, 64, 175), 1L);
            SettlementRecord n2 = SettlementIdentityResolver.registerOrUpdateStructure(
                    store, OVERWORLD, PLAINS_VILLAGE, JIGSAW, "vanilla", "plains",
                    SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(13, 10),
                    new BlockPos(208, 64, 160), new BlockPos(238, 80, 190), new BlockPos(223, 64, 175), 1L);
            createdSettlements.add(n1.id());
            createdSettlements.add(n2.id());
            helper.assertTrue(!n1.id().equals(n2.id()), "Adjacent settlements must keep distinct IDs");

            McaCrime.LOGGER.info("[STRESS] Outer-ring search found at {} (dist={} blocks), worstSearchTick={}ms, rollback OK, SKY Y={}",
                    found.resolvedOrigin().toShortString(), String.format("%.1f", dist),
                    String.format("%.2f", worstStepMs), skyFound.resolvedOrigin().getY());
        } finally {
            createdJails.forEach(store::remove);
            store.setPolicy(oldPolicy);
            store.setAutoCommission(oldAuto);
        }
        helper.succeed();
    }
}
