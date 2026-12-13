package dev.otectus.mcacrime.facility;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JailTemplateAndSiteTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation THE_END = ResourceLocation.fromNamespaceAndPath("minecraft", "the_end");

    @Test
    void allSixteenBuiltinTemplatesLoadAndPassFourRotationValidation() {
        Map<ResourceLocation, JailTemplate> all = JailTemplateLoader.all();
        assertEquals(16, all.size(), "Expected 16 builtin jail templates, got " + all.keySet());
        for (JailTemplate tpl : all.values()) {
            List<String> errs = JailTemplateValidator.validate(tpl);
            assertTrue(errs.isEmpty(), tpl.id() + " failed validation: " + errs);
            for (int cells : new int[] { 1, tpl.cells().size() }) {
                for (Direction outward : Direction.Plane.HORIZONTAL) {
                    List<JailTemplate.PlacedBlock> expanded = tpl.expand(cells);
                    assertFalse(expanded.isEmpty());
                    assertTrue(expanded.size() <= PermanentJail.MAX_JOURNAL,
                            tpl.id() + " exceeds MAX_JOURNAL at cells=" + cells + ": " + expanded.size());
                    Set<BlockPos> seen = new HashSet<>();
                    for (JailTemplate.PlacedBlock pb : expanded) {
                        BlockPos w = tpl.transform(pb.local(), BlockPos.ZERO, outward);
                        assertTrue(seen.add(w), "Duplicate transformed block at " + w + " for " + tpl.id()
                                + " rot=" + outward);
                    }
                }
            }
        }
    }

    @Test
    void siteFinderCoversOuterRingAndOddCoordinatesDeterministically() {
        List<BlockPos> offsets = JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, 40);
        assertTrue(offsets.contains(new BlockPos(30, 0, 0)), "Missing outer-ring plot (30, 0, 0)");
        assertTrue(offsets.contains(new BlockPos(30, 0, 5)), "Missing odd-coordinate plot (30, 0, 5)");
        assertTrue(offsets.contains(new BlockPos(-40, 0, 39)), "Missing radius-40 corner-adjacent odd offset");
        // Verify full square ring area [6..40] minus interior [0..5] = (81^2 - 11^2) = 6561 - 121 = 6440
        assertEquals(6440, offsets.size());
        assertEquals(6440, new HashSet<>(offsets).size());
        assertEquals(offsets, JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, 40));

        // Giant-town radius 112: (225^2 - 11^2) = 50504 unique points, Pass 1 reaches ring >= 60 within first 1500
        List<BlockPos> giant = JailSiteFinder.candidateOffsets(JailSiteFinder.MIN_RING, 112);
        assertEquals(50504, giant.size());
        assertEquals(50504, new HashSet<>(giant).size());
        int maxRingInFirst1500 = giant.stream().limit(1500)
                .mapToInt(p -> Math.max(Math.abs(p.getX()), Math.abs(p.getZ()))).max().orElse(0);
        assertTrue(maxRingInFirst1500 >= 60, "Pass 1 must reach ring >= 60 within first 1500 candidates, got " + maxRingInFirst1500);
    }

    @Test
    void permanentJailStoreScalesBeyond512AndEnforcesJournalAndPendingDoorRoundTrip() {
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        for (int i = 0; i < 600; i++) {
            UUID id = UUID.randomUUID();
            PermanentJail jail = new PermanentJail(
                    id, OVERWORLD, i + 1, PermanentJail.Origin.COMMISSIONED,
                    new BlockPos(i * 32, 64, 0), new BlockPos(i * 32 + 8, 70, 6),
                    new BlockPos(i * 32 + 4, 65, -1),
                    List.of(new PermanentJail.Slot(0, new BlockPos(i * 32 + 2, 65, 4),
                            new BlockPos(i * 32 + 2, 65, 3), true)),
                    i + 1, PermanentJail.State.ACTIVE, "Settlement " + i, 100L + i, List.of(),
                    "struct:s" + i, "plains", "mcacrime:plains_watchhouse", false, false);
            assertTrue(store.put(jail), "Failed inserting jail " + i);
        }
        assertEquals(600, store.jails().size());

        for (int i = 0; i < 1000; i++) {
            SettlementRecord rec = new SettlementRecord(
                    "struct:minecraft:overworld|minecraft:village_plains|" + i + ",0",
                    OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                    ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                    "vanilla", "plains", SettlementRecord.ElevationMode.SURFACE,
                    false, false, new ChunkPos(i, 0),
                    new BlockPos(i * 64, 64, 0), new BlockPos(i * 64 + 40, 80, 40),
                    new BlockPos(i * 64 + 20, 64, 20), i, "Village " + i,
                    SettlementRecord.Status.PENDING, "discovered", 0L, 0, i % 50, null, 1L, 1L);
            assertTrue(store.putSettlement(rec));
        }
        assertEquals(1000, store.settlements().size());

        assertTrue(store.queueDoorOpen(OVERWORLD, new BlockPos(16, 65, 16)));
        assertTrue(store.queueDoorOpen(OVERWORLD, new BlockPos(200, 65, 16)));

        CompoundTag saved = new CompoundTag();
        store.save(saved);
        PermanentJailStore reloaded = new PermanentJailStore(() -> true, () -> {});
        List<String> quarantined = new java.util.ArrayList<>();
        reloaded.load(saved, (kind, tag) -> quarantined.add(kind));
        assertTrue(quarantined.isEmpty(), "Unexpected quarantine entries: " + quarantined);
        assertEquals(600, reloaded.jails().size());
        assertEquals(1000, reloaded.settlements().size());

        List<PermanentJailStore.PendingDoorOpen> drained = reloaded.drainDoorOpensInChunk(
                OVERWORLD, new ChunkPos(1, 1));
        assertEquals(1, drained.size());
        assertEquals(new BlockPos(16, 65, 16), drained.get(0).door());

        // Journal beyond MAX_JOURNAL refuses explicitly instead of silently truncating
        List<PermanentJail.Placement> oversized = new java.util.ArrayList<>();
        for (int i = 0; i < PermanentJail.MAX_JOURNAL + 1; i++) {
            oversized.add(new PermanentJail.Placement(new BlockPos(i, 64, 0), new CompoundTag(), new CompoundTag()));
        }
        boolean threw = false;
        try {
            new PermanentJail(UUID.randomUUID(), OVERWORLD, 9999, PermanentJail.Origin.COMMISSIONED,
                    BlockPos.ZERO, new BlockPos(5, 5, 5), BlockPos.ZERO, List.of(), 0,
                    PermanentJail.State.BUILDING, "TooBig", 0L, oversized);
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        assertTrue(threw, "Oversized journal must throw instead of silently truncating");
        assertNull(reloaded.jailBySettlement("nonexistent"));
    }

    @Test
    void villageRulesResolveAllTargetModProvidersAndKeepNeighboringSettlementsDistinct() {
        VillageJailRules rules = VillageJailRulesLoader.active();
        assertFalse(rules.rules().isEmpty(), "Builtin village rules should load automatically");

        // TONI's replaces vanilla IDs and sets tonisvillages:village type + giant piece flag
        VillageJailRules.Resolution tonis = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                ResourceLocation.fromNamespaceAndPath("tonisvillages", "village"), Set.of(), null, false);
        assertTrue(tonis.matched());
        assertFalse(tonis.excluded());
        assertEquals("tonisvillages", tonis.providerId());
        assertTrue(tonis.singleGiantPieceBox());
        assertTrue(tonis.searchRadiusOverride() >= 84);

        // CTOV via tag
        VillageJailRules.Resolution ctov = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("ctov", "medium/village_desert"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("ctov", "village")), null, false);
        assertTrue(ctov.matched());
        assertEquals("ctov", ctov.providerId());
        assertEquals("desert", ctov.styleId());

        // Towns & Towers Piglin / Wandering Trader Camp / Repurposed Nether excluded
        VillageJailRules.Resolution ttPiglin = rules.resolve(
                ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether"),
                ResourceLocation.fromNamespaceAndPath("towns_and_towers", "exclusives/village_piglin"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("towns_and_towers", "town")), null, false);
        assertTrue(ttPiglin.excluded());

        VillageJailRules.Resolution ttCamp = rules.resolve(
                OVERWORLD,
                ResourceLocation.fromNamespaceAndPath("towns_and_towers", "exclusives/village_wandering_trader_camp"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("towns_and_towers", "town")), null, false);
        assertTrue(ttCamp.excluded());

        VillageJailRules.Resolution rsCrimson = rules.resolve(
                ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether"),
                ResourceLocation.fromNamespaceAndPath("repurposed_structures", "village_crimson"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("repurposed_structures", "collections/villages")), null, false);
        assertTrue(rsCrimson.excluded());

        // Towns & Towers regular town & ocean supported; CTOV underground resolves CAVE
        VillageJailRules.Resolution ttTaiga = rules.resolve(
                OVERWORLD,
                ResourceLocation.fromNamespaceAndPath("towns_and_towers", "village_snowy_taiga"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("towns_and_towers", "town")), null, false);
        assertTrue(ttTaiga.matched());
        assertFalse(ttTaiga.excluded());

        VillageJailRules.Resolution ttOcean = rules.resolve(
                OVERWORLD,
                ResourceLocation.fromNamespaceAndPath("towns_and_towers", "village_ocean"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("towns_and_towers", "town")), null, false);
        assertTrue(ttOcean.matched());
        assertFalse(ttOcean.excluded());
        assertEquals(SettlementRecord.ElevationMode.WATERFRONT, ttOcean.elevationMode());

        VillageJailRules.Resolution ctovUnderground = rules.resolve(
                OVERWORLD,
                ResourceLocation.fromNamespaceAndPath("ctov", "medium/village_underground"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                Set.of(ResourceLocation.fromNamespaceAndPath("ctov", "village")), null, false);
        assertTrue(ctovUnderground.matched());
        assertFalse(ctovUnderground.excluded());
        assertEquals(SettlementRecord.ElevationMode.CAVE, ctovUnderground.elevationMode());

        // Integrated Villages sky / pirate / sunken / mangrove
        VillageJailRules.Resolution airship = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("integrated_villages", "airship_village"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), Set.of(), null, false);
        assertEquals(SettlementRecord.ElevationMode.SKY, airship.elevationMode());

        VillageJailRules.Resolution pirate = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("integrated_villages", "pirate_village"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), Set.of(), null, false);
        assertEquals(SettlementRecord.ElevationMode.WATERFRONT, pirate.elevationMode());

        // Additional providers
        for (String[] pair : new String[][] {
                { "repurposed_structures", "village_badlands", "SURFACE" },
                { "terralith", "fortified_desert_village", "SURFACE" },
                { "mmv", "village_jungle", "SURFACE" },
                { "cherry_village", "village_sakura", "SURFACE" },
                { "skyvillages", "skyvillage", "SKY" },
                { "underground_villages", "underground_village", "CAVE" },
                { "underground_village", "underground_village", "CAVE" },
                { "lios_outlandish_villages", "spiral_tower_village", "SURFACE" },
                { "lios_outlandish_villages", "spiral_tower_village_sea", "WATERFRONT" },
                { "endervillages", "village_end", "END" }
        }) {
            ResourceLocation dim = "END".equals(pair[2]) ? THE_END : OVERWORLD;
            VillageJailRules.Resolution res = rules.resolve(
                    dim, ResourceLocation.fromNamespaceAndPath(pair[0], pair[1]),
                    ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), Set.of(), null, false);
            assertTrue(res.matched(), "Unmatched " + pair[0] + ":" + pair[1]);
            assertFalse(res.excluded(), "Unexpectedly excluded " + pair[0] + ":" + pair[1]);
            assertEquals(SettlementRecord.ElevationMode.valueOf(pair[2]), res.elevationMode(),
                    "Elevation mismatch for " + pair[0] + ":" + pair[1]);
        }

        // Decorative Underwater Village excluded
        VillageJailRules.Resolution underwaterRuins = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("underwater_village", "underwater_village"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), Set.of(), null, false);
        assertTrue(underwaterRuins.excluded());

        // Distinct neighboring settlements keep separate identities
        PermanentJailStore store = new PermanentJailStore(() -> true, () -> {});
        SettlementRecord a = SettlementIdentityResolver.registerOrUpdateStructure(
                store, OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"), null,
                "vanilla", "plains", SettlementRecord.ElevationMode.SURFACE, false, false,
                new ChunkPos(0, 0), new BlockPos(-16, 64, -16), new BlockPos(16, 80, 16),
                new BlockPos(0, 64, 0), 1L);
        SettlementRecord b = SettlementIdentityResolver.registerOrUpdateStructure(
                store, OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"), null,
                "vanilla", "plains", SettlementRecord.ElevationMode.SURFACE, false, false,
                new ChunkPos(3, 0), new BlockPos(32, 64, -16), new BlockPos(64, 80, 16),
                new BlockPos(48, 64, 0), 1L);
        assertNotEquals(a.id(), b.id());
        assertEquals(2, store.settlements().size());
        assertNotNull(JailTemplateLoader.selectTemplates(tonis.styleId(), tonis.elevationMode(), null, null).get(0));
        assertEquals(SettlementRecord.ElevationMode.WATERFRONT,
                JailTemplateLoader.selectTemplates("plains", SettlementRecord.ElevationMode.WATERFRONT, null, null)
                        .get(0).elevationMode());

        // Abandoned classification: zombie start piece and TONI's variant defer, while Stoneholm with optional abandoned wing stays live
        assertTrue(VillageDiscoveryHandler.isAbandonedSettlement(
                List.of("underground_villages:village/underground/zombie/town_centers/meeting_point_1",
                        "underground_villages:village/underground/houses/h1"),
                List.of()));
        assertTrue(VillageDiscoveryHandler.isAbandonedSettlement(
                List.of("tonisvillages:piece"),
                List.of("abandoned")));
        assertFalse(VillageDiscoveryHandler.isAbandonedSettlement(
                List.of("stoneholm:entrance_03",
                        "stoneholm:entities/villagers/regular", "stoneholm:entities/villagers/regular",
                        "stoneholm:entities/villagers/regular", "stoneholm:entities/villagers/regular",
                        "stoneholm:entities/villagers/regular", "stoneholm:entities/villagers/regular",
                        "stoneholm:entities/villagers/regular", "stoneholm:entities/villagers/regular",
                        "stoneholm:entities/villagers/regular", "stoneholm:entities/villagers/regular",
                        "stoneholm:abandoned_hallways/hallway_01", "stoneholm:abandoned_poi/crypt"),
                List.of()));
    }

    @Test
    void floatingYRangeClampsSkySettlementsAboveLowerGround() {
        assertArrayEquals(new int[]{-51, -19},
                JailSiteValidator.floatingYRange(-64, 320, -43, -47, -27, true));
        assertArrayEquals(new int[]{221, 261},
                JailSiteValidator.floatingYRange(-64, 320, 237, 220, 265, true));
        assertArrayEquals(new int[]{44, 79},
                JailSiteValidator.floatingYRange(0, 256, 55, 48, 72, false));
    }
}
