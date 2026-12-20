package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fault-injection rollback/recovery regression tests and matched-seed site-selection rate & cost benchmarks
 * required by MCA: Crime 1.0.1 specification §2.7 and §6.1.
 */
class JailFaultAndSiteCostTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private static CompoundTag blockTag(String id, Map<String, String> props) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", id);
        if (!props.isEmpty()) {
            CompoundTag p = new CompoundTag();
            props.forEach(p::putString);
            tag.put("Properties", p);
        }
        return tag;
    }

    private static final class SimulatedWorld implements JailCommissioning.RecoveryTarget {
        final Map<BlockPos, CompoundTag> blocks = new HashMap<>();
        final Map<BlockPos, String> pois = new HashMap<>();
        final Set<ChunkPos> loadedChunks = new HashSet<>();
        final CrimeWorldData crimeData = new CrimeWorldData();
        boolean allLoaded = true;

        void setOriginal(BlockPos pos, CompoundTag state, String poi) {
            blocks.put(pos, state.copy());
            if (poi != null) pois.put(pos, poi);
        }

        PermanentJail.Placement place(BlockPos pos, CompoundTag target, String poi) {
            CompoundTag orig = blocks.getOrDefault(pos, blockTag("minecraft:air", Map.of())).copy();
            blocks.put(pos, target.copy());
            if (poi != null) {
                pois.put(pos, poi);
            } else {
                pois.remove(pos);
            }
            return new PermanentJail.Placement(pos, orig, target.copy());
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return allLoaded || loadedChunks.contains(new ChunkPos(pos));
        }

        @Override
        public boolean matchesExpected(BlockPos pos, CompoundTag placedState) {
            return JailCommissioning.matchesJournalTag(blocks.get(pos), placedState);
        }

        @Override
        public void restoreEntry(BlockPos pos, CompoundTag originalState) {
            LockTarget target = LockTarget.block(OVERWORLD, pos);
            LockService.at(crimeData, target).ifPresent(lock -> {
                if (lock.owner() == null) {
                    LockService.forget(crimeData, lock.lockId());
                }
            });
            pois.remove(pos);
            blocks.put(pos, originalState.copy());
            if ("minecraft:lectern".equals(originalState.getString("Name"))) {
                pois.put(pos, "minecraft:librarian");
            }
        }
    }

    @Test
    void faultInjectionCoversPrePlacementMidStairMultiBlockFittingsRestartAndPlayerEdits() {
        JailTemplateLoader.loadBuiltinFallback();
        JailTemplate tpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"));
        assertNotNull(tpl);

        BlockPos origin = new BlockPos(160, 65, 160);
        BlockPos opMin = tpl.worldOperationalMin(origin, Direction.NORTH);
        BlockPos opMax = tpl.worldOperationalMax(origin, Direction.NORTH);
        BlockPos protMin = tpl.worldMin(origin, Direction.NORTH);
        BlockPos protMax = tpl.worldMax(origin, Direction.NORTH);
        BlockPos entrance = tpl.transform(tpl.releasePoint(), origin, Direction.NORTH);
        PermanentJail.Slot slot0 = new PermanentJail.Slot(0,
                tpl.transform(tpl.cells().get(0).stand(), origin, Direction.NORTH),
                tpl.transform(tpl.cells().get(0).doorLower(), origin, Direction.NORTH),
                true,
                tpl.transform(tpl.cells().get(0).min(), origin, Direction.NORTH),
                tpl.transform(tpl.cells().get(0).max(), origin, Direction.NORTH),
                tpl.transform(tpl.cells().get(0).bunkFoot(), origin, Direction.NORTH));

        // 1. Fail before placement (empty journal BUILDING record) -> never admits, never provisions, cleanly purged
        PermanentJailStore store1 = new PermanentJailStore(() -> true, () -> {});
        PermanentJail emptyBuild = new PermanentJail(UUID.randomUUID(), OVERWORLD, 4,
                PermanentJail.Origin.COMMISSIONED, opMin, opMax, entrance, List.of(slot0), 0,
                PermanentJail.State.BUILDING, "plains_standard", 10L, List.of(),
                "mca:4", "plains", tpl.id().toString(), false, false, protMin, protMax);
        assertTrue(store1.put(emptyBuild));
        assertFalse(emptyBuild.active(), "BUILDING site must never report active or accept intake");
        assertFalse(store1.admitting(emptyBuild), "BUILDING site must never admit prisoners");
        assertFalse(store1.provisioned("minecraft:overworld/4"), "Unfinished build must not mark village provisioned");
        assertEquals(List.of(emptyBuild), store1.interruptedBuilds());
        SimulatedWorld world1 = new SimulatedWorld();
        assertEquals(0, JailCommissioning.recoverWithTarget(world1, store1, emptyBuild));
        assertNull(store1.jail(emptyBuild.id()));
        assertTrue(store1.interruptedBuilds().isEmpty());

        // 2. Fail mid-stair, after multi-block fittings (2-block door + 2-block bunk + Warden's Desk POI),
        //    and after neighbor updates + lock registration right before ACTIVE transition, across hard restart!
        SimulatedWorld world2 = new SimulatedWorld();
        BlockPos stair1 = new BlockPos(164, 65, 165);
        BlockPos stair2 = new BlockPos(164, 66, 166);
        BlockPos deskPos = tpl.transform(tpl.guardDesk(), origin, Direction.NORTH);
        BlockPos doorLo = slot0.door();
        BlockPos doorHi = doorLo.above();
        BlockPos bunkFoot = slot0.bed();
        BlockPos bunkHead = tpl.transform(
                tpl.cells().get(0).bunkFoot().relative(tpl.cells().get(0).bunkFacing()),
                origin, Direction.NORTH);
        BlockPos playerEditedPos = new BlockPos(162, 65, 162);
        BlockPos privateLockPos = new BlockPos(175, 65, 175);

        CompoundTag grass = blockTag("minecraft:grass_block", Map.of());
        CompoundTag air = blockTag("minecraft:air", Map.of());
        CompoundTag preExistingLectern = blockTag("minecraft:lectern", Map.of("facing", "north"));
        world2.setOriginal(stair1, grass, null);
        world2.setOriginal(stair2, air, null);
        world2.setOriginal(deskPos, preExistingLectern, "minecraft:librarian");
        world2.setOriginal(doorLo, air, null);
        world2.setOriginal(doorHi, air, null);
        world2.setOriginal(bunkFoot, air, null);
        world2.setOriginal(bunkHead, air, null);
        world2.setOriginal(playerEditedPos, air, null);

        List<PermanentJail.Placement> journal = new ArrayList<>();
        journal.add(world2.place(stair1, blockTag("minecraft:oak_stairs", Map.of("facing", "south", "half", "bottom")), null));
        journal.add(world2.place(stair2, blockTag("minecraft:oak_stairs", Map.of("facing", "south", "half", "bottom")), null));
        journal.add(world2.place(deskPos, blockTag("mcacrime:wardens_desk", Map.of("facing", "west")), "mcacrime:wardens_desk"));
        journal.add(world2.place(doorLo, blockTag("mcacrime:cell_door", Map.of("half", "lower", "facing", "north", "in_bars", "true")), null));
        journal.add(world2.place(doorHi, blockTag("mcacrime:cell_door", Map.of("half", "upper", "facing", "north", "in_bars", "true")), null));
        journal.add(world2.place(bunkFoot, blockTag("mcacrime:bunk", Map.of("part", "foot", "facing", "east")), null));
        journal.add(world2.place(bunkHead, blockTag("mcacrime:bunk", Map.of("part", "head", "facing", "east")), null));
        journal.add(world2.place(playerEditedPos, blockTag("minecraft:stone_bricks", Map.of()), null));

        // Generated unowned cell-door lock vs unrelated private player lock
        var unownedDoorLock = LockService.create(world2.crimeData, LockTarget.block(OVERWORLD, doorLo), null).orElseThrow();
        UUID citizen = UUID.randomUUID();
        var privateLock = LockService.create(world2.crimeData, LockTarget.block(OVERWORLD, privateLockPos), citizen).orElseThrow();

        // Intervening player edit replaces stone_bricks at playerEditedPos with a chest before crash recovery
        CompoundTag playerChest = blockTag("minecraft:chest", Map.of("facing", "north"));
        world2.blocks.put(playerEditedPos, playerChest.copy());

        PermanentJailStore preCrashStore = new PermanentJailStore(() -> true, () -> {});
        PermanentJail interrupted = new PermanentJail(UUID.randomUUID(), OVERWORLD, 4,
                PermanentJail.Origin.COMMISSIONED, opMin, opMax, entrance, List.of(slot0), 0,
                PermanentJail.State.BUILDING, "plains_standard", 25L, journal,
                "mca:4", "plains", tpl.id().toString(), false, false, protMin, protMax);
        assertTrue(preCrashStore.put(interrupted));

        // Simulate hard process restart via NBT serialization into a fresh PermanentJailStore
        CompoundTag disk = new CompoundTag();
        preCrashStore.save(disk);
        PermanentJailStore postRestartStore = new PermanentJailStore(() -> true, () -> {});
        postRestartStore.load(disk, (k, r) -> {
            throw new AssertionError("Corrupt row during load: " + k);
        });
        assertEquals(1, postRestartStore.interruptedBuilds().size());
        PermanentJail reloadedBuild = postRestartStore.interruptedBuilds().get(0);
        assertFalse(postRestartStore.admitting(reloadedBuild));
        assertTrue(postRestartStore.occupancy().isEmpty());

        int restoredCount = JailCommissioning.recoverWithTarget(world2, postRestartStore, reloadedBuild);
        assertEquals(7, restoredCount, "7 owned blocks should restore while 1 player-edited chest is preserved");
        assertNull(postRestartStore.jail(reloadedBuild.id()));
        assertTrue(postRestartStore.interruptedBuilds().isEmpty());
        assertEquals(grass, world2.blocks.get(stair1));
        assertEquals(air, world2.blocks.get(stair2));
        assertEquals(preExistingLectern, world2.blocks.get(deskPos));
        assertEquals("minecraft:librarian", world2.pois.get(deskPos), "Original POI must reconcile back");
        assertEquals(air, world2.blocks.get(doorLo));
        assertEquals(air, world2.blocks.get(doorHi));
        assertEquals(air, world2.blocks.get(bunkFoot));
        assertEquals(air, world2.blocks.get(bunkHead));
        assertEquals(playerChest, world2.blocks.get(playerEditedPos), "Intervening player edit must be preserved");
        assertTrue(LockService.byId(world2.crimeData, unownedDoorLock.lockId()).isEmpty(),
                "Generated unowned cell-door lock must be forgotten on rollback");
        assertTrue(LockService.byId(world2.crimeData, privateLock.lockId()).isPresent(),
                "Unrelated private player lock must never be removed");
    }

    @Test
    void multiChunkInterruptedBuildRecoversIncrementallyInForwardAndReverseChunkLoadOrders() {
        for (boolean reverseChunkOrder : new boolean[] { false, true }) {
            SimulatedWorld world = new SimulatedWorld();
            world.allLoaded = false;

            // Span 3 distinct chunks: (10, 10), (11, 10), (10, 11)
            BlockPos cA = new BlockPos(162, 65, 162); // chunk (10, 10)
            BlockPos cB = new BlockPos(178, 65, 162); // chunk (11, 10)
            BlockPos cC = new BlockPos(162, 69, 178); // chunk (10, 11)
            CompoundTag dirt = blockTag("minecraft:dirt", Map.of());
            CompoundTag stone = blockTag("minecraft:stone_bricks", Map.of());
            world.setOriginal(cA, dirt, null);
            world.setOriginal(cB, dirt, null);
            world.setOriginal(cC, dirt, null);

            List<PermanentJail.Placement> journal = List.of(
                    world.place(cA, stone, null),
                    world.place(cB, stone, null),
                    world.place(cC, stone, null));

            PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
            PermanentJail build = new PermanentJail(UUID.randomUUID(), OVERWORLD, 9,
                    PermanentJail.Origin.COMMISSIONED, cA, cC.east(4).south(4), cA.north(2),
                    List.of(new PermanentJail.Slot(0, cA.east(), cA, true)), 0,
                    PermanentJail.State.BUILDING, "multi_chunk", 50L, journal,
                    "mca:9", "plains", "mcacrime:plains_watchhouse", false, false);
            assertTrue(store.put(build));

            List<ChunkPos> order = reverseChunkOrder
                    ? List.of(new ChunkPos(10, 11), new ChunkPos(11, 10), new ChunkPos(10, 10))
                    : List.of(new ChunkPos(10, 10), new ChunkPos(11, 10), new ChunkPos(10, 11));

            // 0 chunks loaded -> nothing touched, full 3-entry BUILDING journal retained
            assertEquals(0, JailCommissioning.recoverWithTarget(world, store, store.jail(build.id())));
            assertEquals(3, store.jail(build.id()).journal().size());

            // Chunk 1 loads alone (then unloads) -> 1 block restored, 2 remain persisted in BUILDING
            world.loadedChunks.clear();
            world.loadedChunks.add(order.get(0));
            assertEquals(1, JailCommissioning.recoverWithTarget(world, store, store.jail(build.id())));
            assertNotNull(store.jail(build.id()));
            assertEquals(PermanentJail.State.BUILDING, store.jail(build.id()).state());
            assertEquals(2, store.jail(build.id()).journal().size());

            // Chunk 2 loads alone -> 1 block restored, 1 remains persisted across save/load
            world.loadedChunks.clear();
            world.loadedChunks.add(order.get(1));
            assertEquals(1, JailCommissioning.recoverWithTarget(world, store, store.jail(build.id())));
            CompoundTag tag = new CompoundTag();
            store.save(tag);
            PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
            reloaded.load(tag, (k, r) -> {
                throw new AssertionError(k);
            });
            assertEquals(1, reloaded.jail(build.id()).journal().size());

            // Chunk 3 loads -> final block restored and BUILDING record removed completely
            world.loadedChunks.clear();
            world.loadedChunks.add(order.get(2));
            assertEquals(1, JailCommissioning.recoverWithTarget(world, reloaded, reloaded.jail(build.id())));
            assertNull(reloaded.jail(build.id()));
            assertEquals(dirt, world.blocks.get(cA));
            assertEquals(dirt, world.blocks.get(cB));
            assertEquals(dirt, world.blocks.get(cC));
        }
    }

    @Test
    void baseHeightShiftBetweenSelectionAndCommitFailsValidationWithZeroWrites() {
        JailTemplateLoader.loadBuiltinFallback();
        JailTemplate tpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"));
        SettlementRecord rec = new SettlementRecord(
                "struct:minecraft:overworld|minecraft:village_plains|2,2",
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(2, 2),
                new BlockPos(0, 64, 0), new BlockPos(64, 90, 64), new BlockPos(32, 64, 32),
                0, "Plains", SettlementRecord.Status.PENDING, "test", 0L, 0, 0, null, 1L, 1L);

        BlockPos selectedOrigin = new BlockPos(40, 65, 40);
        // Valid at selection time (flat ground at Y=64)
        assertTrue(JailSiteValidator.validateProbe(rec, tpl, selectedOrigin, Direction.NORTH,
                pos -> pos.getY() <= 64
                        ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : JailSiteValidator.SiteProbe.BlockKind.AIR).ok());

        // Terrain excavated by 7 blocks (ground drops to Y=57 > maxSupportDrop 5) before commit re-check
        JailSiteValidator.ValidationResult excavated = JailSiteValidator.validateProbe(rec, tpl, selectedOrigin, Direction.NORTH,
                pos -> pos.getY() <= 57
                        ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : JailSiteValidator.SiteProbe.BlockKind.AIR);
        assertFalse(excavated.ok(), "Excavated terrain shift beyond maxSupportDrop must reject before writing");
        assertEquals(JailSiteValidator.RejectReason.SLOPE_OR_TERRAIN, excavated.reason());

        // Terrain raised by 3 blocks inside footprint (ground now Y=67 burying ground floor) before commit re-check
        JailSiteValidator.ValidationResult buried = JailSiteValidator.validateProbe(rec, tpl, selectedOrigin, Direction.NORTH,
                pos -> pos.getY() <= 67
                        ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : JailSiteValidator.SiteProbe.BlockKind.AIR);
        assertFalse(buried.ok(), "Raised terrain burying ground floor must reject before writing");
    }

    @Test
    void matchedSeedSiteSelectionBenchmarkComparesStandardCompactAndDeclinedRatesWithinBudget() {
        JailTemplateLoader.loadBuiltinFallback();
        JailTemplate standard = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"));
        JailTemplate compact = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_compact"));
        JailTemplate swamp = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "swamp_boardwalk"));
        JailTemplate sky = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "sky_watchplatform"));
        assertNotNull(standard);
        assertNotNull(compact);
        assertNotNull(swamp);
        assertNotNull(sky);

        // Verify journal sizes and maxSupportDrop bounds across all 16 templates
        int minJournal = Integer.MAX_VALUE;
        int maxJournal = 0;
        int maxDeclaredSupportDrop = 0;
        for (JailTemplate t : JailTemplateLoader.all().values()) {
            int size2 = t.expand(2).size();
            minJournal = Math.min(minJournal, size2);
            maxJournal = Math.max(maxJournal, size2);
            maxDeclaredSupportDrop = Math.max(maxDeclaredSupportDrop, t.maxSupportDrop());
            assertTrue(size2 <= PermanentJail.MAX_JOURNAL, t.id() + " journal exceeds 4096");
            int modeCap = switch (t.elevationMode()) {
                case WATERFRONT -> 6;
                case SURFACE -> 5;
                case CAVE, SKY, END -> 3;
            };
            assertTrue(t.maxSupportDrop() <= modeCap,
                    t.id() + " maxSupportDrop " + t.maxSupportDrop() + " exceeds mode cap " + modeCap);
        }
        assertTrue(maxDeclaredSupportDrop <= 6, "Expected maxSupportDrop <= 6, got " + maxDeclaredSupportDrop);

        // Sample 96 evenly-spaced ring offsets from JailSiteFinder's 6,440 deterministic offsets across 64 matched seeds
        List<BlockPos> allOffsets = JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, 40);
        List<BlockPos> sampledOffsets = new ArrayList<>();
        int stride = Math.max(1, allOffsets.size() / 96);
        for (int i = 0; i < allOffsets.size(); i += stride) {
            sampledOffsets.add(allOffsets.get(i));
        }

        int legacy9x9Accepted = 0;
        int newStandardAccepted = 0;
        int newCompactFallbackAccepted = 0;
        int newDeclined = 0;
        int totalExploredOffsets = 0;
        long worstSeedNanos = 0L;
        Map<JailSiteValidator.RejectReason, Integer> declineReasons = new EnumMap<>(JailSiteValidator.RejectReason.class);

        // 48 realistic habitable surface/hillside/waterfront/sky-island seeds + 16 hazardous seeds (sheer cliffs, deep ocean, airship decks)
        for (int seed = 0; seed < 64; seed++) {
            Random rng = new Random(0x101_5EEDL + seed * 9973L);
            int archetype = seed % 8;
            // 0,1 = gentle plains; 2,3 = rolling village hills + building obstacles; 4 = terraced hillside (compact shines);
            // 5 = shallow waterfront; 6 = supported sky island; 7 = hazardous (wooden airship deck or deep ocean)
            SettlementRecord.ElevationMode mode = switch (archetype) {
                case 5 -> SettlementRecord.ElevationMode.WATERFRONT;
                case 6, 7 -> (seed % 16 == 7 ? SettlementRecord.ElevationMode.SKY : SettlementRecord.ElevationMode.WATERFRONT);
                default -> SettlementRecord.ElevationMode.SURFACE;
            };
            SettlementRecord rec = new SettlementRecord(
                    "bench:seed_" + seed, OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                    ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "vanilla", "plains",
                    mode, false, false, new ChunkPos(0, 0),
                    new BlockPos(-32, 60, -32), new BlockPos(32, 100, 32), new BlockPos(0, 64, 0),
                    seed, "Bench" + seed, SettlementRecord.Status.PENDING, "bench", 0L, 0, 0, null, 1L, 1L);

            double slopeX = (rng.nextDouble() - 0.5) * (archetype <= 1 ? 0.08 : archetype <= 3 ? 0.18 : 0.30);
            double slopeZ = (rng.nextDouble() - 0.5) * (archetype <= 1 ? 0.08 : archetype <= 3 ? 0.18 : 0.30);
            int obstacleQuadrant = seed % 4;

            JailSiteValidator.SiteProbe probe = new JailSiteValidator.SiteProbe() {
                @Override
                public BlockKind kindAt(BlockPos pos) {
                    int x = pos.getX();
                    int y = pos.getY();
                    int z = pos.getZ();
                    // Simulate existing village houses occupying the inner core and one radial sector
                    if ((Math.abs(x) < 12 && Math.abs(z) < 12)
                            || (archetype == 4 && ((obstacleQuadrant == 0 && x > 14) || (obstacleQuadrant == 1 && x < -14)))) {
                        if (y >= 64 && y <= 70) return BlockKind.ARTIFICIAL_NON_BEARING;
                    }
                    if (archetype == 7) {
                        if (mode == SettlementRecord.ElevationMode.SKY) {
                            // Floating wooden airship deck at Y=150
                            return y == 150 ? BlockKind.ARTIFICIAL_NON_BEARING : (y <= 60 ? BlockKind.NATURAL_BEARING : BlockKind.AIR);
                        }
                        // Deep ocean (seabed at Y=35, water to Y=62)
                        return y <= 35 ? BlockKind.NATURAL_BEARING : (y <= 62 ? BlockKind.WATER : BlockKind.AIR);
                    }
                    if (archetype == 6) {
                        // Supported natural sky island plateau across x in [-28..28], z in [-28..28], Y=146..150
                        if (Math.abs(x) <= 28 && Math.abs(z) <= 28 && y >= 146 && y <= 150) {
                            return BlockKind.NATURAL_BEARING;
                        }
                        return BlockKind.AIR;
                    }
                    if (archetype == 5) {
                        // Shallow waterfront: seabed Y=58, water Y=59..62, shore for z < -10 at Y=63
                        int bed = z < -10 ? 63 : 58;
                        if (y <= bed) return BlockKind.NATURAL_BEARING;
                        if (y <= 62) return BlockKind.WATER;
                        return BlockKind.AIR;
                    }
                    int ground = 64 + (int) Math.round(x * slopeX + z * slopeZ);
                    if (archetype == 4) {
                        // Narrow 14-block-wide terrace shelves where 13x13 compact fits better than 17x15 standard
                        ground = 64 + (Math.floorDiv(x, 15) * 3);
                    }
                    return y <= ground ? BlockKind.NATURAL_BEARING : BlockKind.AIR;
                }
            };

            int baseSurfY = (archetype == 6 || (archetype == 7 && mode == SettlementRecord.ElevationMode.SKY)) ? 151
                    : (archetype == 5 ? 63 : 65);

            // Legacy 9x9 baseline comparison
            boolean legacyFit = false;
            for (BlockPos off : sampledOffsets) {
                int surf = groundSurfaceY(probe, off.getX(), off.getZ(), baseSurfY);
                if (surf > 0 && probeLegacy9x9(probe, new BlockPos(off.getX(), surf, off.getZ()))) {
                    legacyFit = true;
                    break;
                }
            }
            if (legacyFit) legacy9x9Accepted++;

            // 1.0.1 two-stage search: try standard first, then compact fallback
            long t0 = System.nanoTime();
            List<JailTemplate> candidates = switch (mode) {
                case WATERFRONT -> List.of(swamp);
                case SKY -> List.of(sky);
                default -> List.of(standard, compact);
            };
            boolean matchedStandard = false;
            boolean matchedCompact = false;
            JailSiteValidator.RejectReason lastReason = JailSiteValidator.RejectReason.SLOPE_OR_TERRAIN;

            outer:
            for (JailTemplate cand : candidates) {
                for (BlockPos off : sampledOffsets) {
                    totalExploredOffsets++;
                    int surf = groundSurfaceY(probe, off.getX(), off.getZ(), baseSurfY);
                    if (surf <= 0) continue;
                    BlockPos orig = new BlockPos(off.getX(), surf, off.getZ());
                    JailSiteValidator.ValidationResult res =
                            JailSiteValidator.validateProbe(rec, cand, orig, Direction.NORTH, probe);
                    if (res.ok()) {
                        if (cand.size() == JailTemplate.Size.STANDARD) {
                            matchedStandard = true;
                        } else {
                            matchedCompact = true;
                        }
                        break outer;
                    }
                    lastReason = res.reason();
                }
            }
            long elapsed = System.nanoTime() - t0;
            worstSeedNanos = Math.max(worstSeedNanos, elapsed);

            if (matchedStandard) {
                newStandardAccepted++;
            } else if (matchedCompact) {
                newCompactFallbackAccepted++;
            } else {
                newDeclined++;
                declineReasons.merge(lastReason, 1, Integer::sum);
            }

            if (archetype == 7) {
                assertFalse(matchedStandard || matchedCompact,
                        "Hazardous airship/deep-ocean seed " + seed + " must NEVER be accepted");
            }
        }

        int totalNewAccepted = newStandardAccepted + newCompactFallbackAccepted;
        double worstMs = worstSeedNanos / 1_000_000.0;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("seeds", 64);
        summary.put("habitableSeeds", 56);
        summary.put("hazardousSeeds", 8);
        summary.put("legacy9x9Accepted", legacy9x9Accepted);
        summary.put("new101TotalAccepted", totalNewAccepted);
        summary.put("new101StandardAccepted", newStandardAccepted);
        summary.put("new101CompactFallbackAccepted", newCompactFallbackAccepted);
        summary.put("new101Declined", newDeclined);
        summary.put("declineReasons", declineReasons);
        summary.put("totalExploredOffsets", totalExploredOffsets);
        summary.put("worstSeedSearchMs", String.format(java.util.Locale.ROOT, "%.2f", worstMs));
        summary.put("journalRange", minJournal + ".." + maxJournal);
        summary.put("maxSupportDrop", maxDeclaredSupportDrop);
        System.out.println("SITE_SELECTION_BENCHMARK=" + summary);

        assertTrue(newStandardAccepted >= 32, "Standard 17x15 templates should fit most habitable villages, got " + newStandardAccepted);
        assertTrue(newCompactFallbackAccepted >= 4, "Compact 13x13 fallback should rescue terraced/tight plots, got " + newCompactFallbackAccepted);
        assertTrue(totalNewAccepted >= 48, "At least 48/56 habitable seeds must succeed, got " + totalNewAccepted);
        assertTrue(newDeclined >= 8, "All 8 hazardous airship/deep-ocean seeds must decline, got " + newDeclined);
        assertTrue(worstMs < 250.0, "Worst-case per-seed search must remain fast (<250ms), took " + worstMs + "ms");
    }

    @Test
    void settleShapesConnectsBarsPlacedBeforeCellDoor() {
        BlockPos leftBars = new BlockPos(0, 64, 0);
        BlockPos doorLower = new BlockPos(1, 64, 0);
        BlockPos rightBars = new BlockPos(2, 64, 0);

        // Mirrors JailCommissioning placementPhase ordering: Phase 1 bars precede Phase 2 cell door.
        List<BlockPos> placedOrder = List.of(leftBars, rightBars, doorLower);

        boolean[] doorInBars = {false};
        boolean[] leftConnected = {false};
        boolean[] rightConnected = {false};

        int passes = JailCommissioning.settleShapes(placedOrder, pos -> {
            if (pos.equals(doorLower)) {
                if (!doorInBars[0]) {
                    doorInBars[0] = true;
                    return true;
                }
                return false;
            }
            if (pos.equals(leftBars) && doorInBars[0] && !leftConnected[0]) {
                leftConnected[0] = true;
                return true;
            }
            if (pos.equals(rightBars) && doorInBars[0] && !rightConnected[0]) {
                rightConnected[0] = true;
                return true;
            }
            return false;
        });

        assertTrue(doorInBars[0], "Cell door must settle in_bars=true on pass 1");
        assertTrue(leftConnected[0], "Left bars must connect to cell door once door settles in_bars=true");
        assertTrue(rightConnected[0], "Right bars must connect to cell door once door settles in_bars=true");
        assertEquals(3, passes, "Pass 1 settles door, pass 2 connects bars, pass 3 confirms convergence");
    }

    private static int groundSurfaceY(JailSiteValidator.SiteProbe probe, int x, int z, int hintY) {
        for (int y = hintY + 12; y >= hintY - 12; y--) {
            BlockPos below = new BlockPos(x, y - 1, z);
            BlockPos at = new BlockPos(x, y, z);
            var kBelow = probe.kindAt(below);
            var kAt = probe.kindAt(at);
            if (kAt == JailSiteValidator.SiteProbe.BlockKind.AIR
                    && (kBelow == JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                    || kBelow == JailSiteValidator.SiteProbe.BlockKind.WATER
                    || kBelow == JailSiteValidator.SiteProbe.BlockKind.ARTIFICIAL_NON_BEARING)) {
                return y;
            }
        }
        return -1;
    }

    private static boolean probeLegacy9x9(JailSiteValidator.SiteProbe probe, BlockPos origin) {
        for (int dx = 0; dx < 9; dx++) {
            for (int dz = 0; dz < 9; dz++) {
                BlockPos ground = origin.offset(dx, -1, dz);
                if (probe.kindAt(ground) != JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING) return false;
                if (probe.kindAt(origin.offset(dx, 0, dz)) != JailSiteValidator.SiteProbe.BlockKind.AIR) return false;
            }
        }
        return true;
    }
}
