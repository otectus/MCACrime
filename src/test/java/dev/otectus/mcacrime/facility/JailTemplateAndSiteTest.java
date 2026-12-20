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
    void allSixteenBuiltinTemplatesLoadAndPass128BaselineCombinationsAndLiveReload() {
        Set<ResourceLocation> expectedIds = new HashSet<>(List.of(
                ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_compact"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "desert_gatehouse"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "desert_compact"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "savanna_veranda"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "savanna_compact"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "taiga_gable"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "taiga_compact"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "snowy_lodge"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "snowy_compact"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "jungle_stilts"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "swamp_boardwalk"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "cherry_watchhouse"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "cave_bastion"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "sky_watchplatform"),
                ResourceLocation.fromNamespaceAndPath("mcacrime", "end_watchtower")
        ));
        assertEquals(expectedIds, new HashSet<>(JailTemplateLoader.builtinTemplateIds()));

        JailTemplateLoader.loadBuiltinFallback();
        Map<ResourceLocation, JailTemplate> all = JailTemplateLoader.all();
        assertEquals(expectedIds, all.keySet(), "Expected exact 16 builtin jail template IDs");

        // Also exercise the live SimpleJsonResourceReloadListener.apply(...) path
        Map<ResourceLocation, com.google.gson.JsonElement> reloadPayloads = new java.util.LinkedHashMap<>();
        for (ResourceLocation id : expectedIds) {
            String cp = "/data/mcacrime/mcacrime/jail_templates/" + id.getPath() + ".json";
            try (java.io.InputStream in = JailTemplateLoader.class.getResourceAsStream(cp)) {
                assertNotNull(in, "Missing packaged resource " + cp);
                reloadPayloads.put(id, com.google.gson.JsonParser.parseString(
                        new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.io.IOException ex) {
                throw new AssertionError(ex);
            }
        }
        long genBefore = JailTemplateLoader.generation();
        new JailTemplateLoader().apply(reloadPayloads, null, null);
        assertTrue(JailTemplateLoader.generation() > genBefore);
        assertEquals(expectedIds, JailTemplateLoader.all().keySet());

        int verifiedCombinations = 0;
        for (JailTemplate tpl : JailTemplateLoader.all().values()) {
            List<String> errs = JailTemplateValidator.validate(tpl);
            assertTrue(errs.isEmpty(), tpl.id() + " failed validation: " + errs);
            assertEquals(2, tpl.cells().size(), tpl.id() + " must provide 2 stacked cells (ground + upper)");
            assertNotNull(tpl.guardDesk(), tpl.id() + " must declare guard_desk");
            assertEquals(JailTemplate.Role.WARDENS_DESK,
                    tpl.roleAt(2, tpl.guardDesk().getX(), tpl.guardDesk().getY(), tpl.guardDesk().getZ()),
                    tpl.id() + " guard_desk must use real WARDENS_DESK role");
            assertFalse(tpl.oneCellLayers().isEmpty(), tpl.id() + " must provide one_cell_layers archive conversion");

            for (int cells : new int[] { 1, 2 }) {
                for (Direction outward : Direction.Plane.HORIZONTAL) {
                    List<JailTemplate.PlacedBlock> expanded = tpl.expand(cells);
                    assertFalse(expanded.isEmpty());
                    assertTrue(expanded.size() < 3300,
                            tpl.id() + " exceeds 3300 flat target at cells=" + cells + ": " + expanded.size());
                    assertTrue(expanded.size() <= PermanentJail.MAX_JOURNAL,
                            tpl.id() + " exceeds MAX_JOURNAL at cells=" + cells + ": " + expanded.size());
                    Set<BlockPos> seen = new HashSet<>();
                    for (JailTemplate.PlacedBlock pb : expanded) {
                        BlockPos w = tpl.transform(pb.local(), BlockPos.ZERO, outward);
                        assertTrue(seen.add(w), "Duplicate transformed block at " + w + " for " + tpl.id()
                                + " rot=" + outward);
                    }
                    BlockPos opMin = tpl.worldOperationalMin(BlockPos.ZERO, outward);
                    BlockPos opMax = tpl.worldOperationalMax(BlockPos.ZERO, outward);
                    BlockPos rel = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, outward);
                    boolean overlapsOp = rel.getX() >= opMin.getX() && rel.getX() <= opMax.getX()
                            && rel.getY() >= opMin.getY() && rel.getY() <= opMax.getY()
                            && rel.getZ() >= opMin.getZ() && rel.getZ() <= opMax.getZ();
                    assertFalse(overlapsOp, tpl.id() + " release landing overlaps operational bounds at rot=" + outward);
                    verifiedCombinations++;
                }
            }
        }
        assertEquals(128, verifiedCombinations, "Expected 16 templates * 4 rotations * 2 cell configs = 128 combinations");
    }

    @Test
    void controlsWhitelistBlacklistAirshipAndTerrainProbesEnforceAllContracts() {
        // 1. Airship rule preserves SKY classification while denying permanent jail construction by default
        VillageJailRules rules = VillageJailRulesLoader.active();
        VillageJailRules.Resolution airship = rules.resolve(
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("integrated_villages", "airship_village"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), Set.of(), null, false);
        assertTrue(airship.matched());
        assertEquals("sky", airship.styleId());
        assertEquals(SettlementRecord.ElevationMode.SKY, airship.elevationMode());
        assertTrue(airship.denyConstruction(), "integrated_villages:airship_village must default to deny_construction");

        // 2. VillageSelectionFilter: empty, exact, namespace:*, blacklist precedence, fail-closed invalid whitelist
        VillageSelectionFilter.Compiled emptyFilter = VillageSelectionFilter.compile(List.of(), List.of(), null, false);
        assertTrue(emptyFilter.diagnostics().isEmpty());
        assertTrue(emptyFilter.evaluate(ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"), null).allowed());
        assertFalse(emptyFilter.evaluate(ResourceLocation.fromNamespaceAndPath("integrated_villages", "airship_village"),
                airship).allowed());
        assertEquals(VillageSelectionFilter.Layer.DATAPACK_RULE,
                emptyFilter.evaluate(ResourceLocation.fromNamespaceAndPath("integrated_villages", "airship_village"), airship)
                        .denyingLayer());

        VillageSelectionFilter.Compiled overlap = VillageSelectionFilter.compile(
                List.of("ctov:*", "minecraft:village_plains"),
                List.of("ctov:medium/village_underground"),
                null, false);
        assertTrue(overlap.evaluate(ResourceLocation.fromNamespaceAndPath("ctov", "large/village_plains"), null).allowed());
        VillageSelectionFilter.Decision blockedByBlacklist = overlap.evaluate(
                ResourceLocation.fromNamespaceAndPath("ctov", "medium/village_underground"), null);
        assertFalse(blockedByBlacklist.allowed());
        assertEquals(VillageSelectionFilter.Layer.BLACKLIST, blockedByBlacklist.denyingLayer());
        assertFalse(overlap.evaluate(ResourceLocation.fromNamespaceAndPath("minecraft", "village_desert"), null).allowed());

        // Structureless MCA village is blocked when whitelist is non-empty unless mca:structureless listed
        assertFalse(overlap.evaluate(null, null).allowed());
        VillageSelectionFilter.Compiled allowMca = VillageSelectionFilter.compile(
                List.of("mca:structureless"), List.of(), null, false);
        assertTrue(allowMca.evaluate(null, null).allowed());

        // Non-empty whitelist with invalid entries fails closed on initial load and preserves previous on reload
        VillageSelectionFilter.Compiled invalidNonEmpty = VillageSelectionFilter.compile(
                List.of("not a valid id", ":::bad"), List.of(), null, false);
        assertFalse(invalidNonEmpty.diagnostics().isEmpty());
        assertTrue(invalidNonEmpty.whitelistBlockedByInvalidEntry());
        assertFalse(invalidNonEmpty.evaluate(ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"), null).allowed());

        VillageSelectionFilter.Compiled reloadRetainsPrev = VillageSelectionFilter.compile(
                List.of("not a valid id"), List.of(), overlap, true);
        assertTrue(reloadRetainsPrev.evaluate(ResourceLocation.fromNamespaceAndPath("ctov", "large/village_plains"), null).allowed());
        assertFalse(reloadRetainsPrev.evaluate(ResourceLocation.fromNamespaceAndPath("minecraft", "village_desert"), null).allowed());

        // 3. Auto-commission control matrix (§2.1): global build, common config, world setting, legacy policy
        assertTrue(JailCommissioning.evaluateAutoCommission(true, true, true, true,
                JailProvisioning.PREFER_PERMANENT).active());
        assertFalse(JailCommissioning.evaluateAutoCommission(false, true, true, true,
                JailProvisioning.PREFER_PERMANENT).active());
        assertEquals("global_build_disabled", JailCommissioning.evaluateAutoCommission(true, false, true, true,
                JailProvisioning.PREFER_PERMANENT).blockingReasonKey());
        assertEquals("common_config_disabled", JailCommissioning.evaluateAutoCommission(true, true, false, true,
                JailProvisioning.PREFER_PERMANENT).blockingReasonKey());
        assertEquals("world_disabled", JailCommissioning.evaluateAutoCommission(true, true, true, false,
                JailProvisioning.PREFER_PERMANENT).blockingReasonKey());
        assertEquals("legacy_policy", JailCommissioning.evaluateAutoCommission(true, true, true, true,
                JailProvisioning.LEGACY_TEMPORARY).blockingReasonKey());

        // 4. Physical terrain probes + Negative Fixture 8 (claimed approach support):
        // Even if airship rule exclusion were bypassed, SKY wooden airship deck at Y=160 over ground at Y=63 rejects!
        JailTemplate skyTpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "sky_watchplatform"));
        SettlementRecord skySettlement = new SettlementRecord(
                "struct:minecraft:overworld|integrated_villages:airship_village|0,0",
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("integrated_villages", "airship_village"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "integrated_villages", "sky",
                SettlementRecord.ElevationMode.SKY, false, false, new ChunkPos(0, 0),
                new BlockPos(-32, 150, -32), new BlockPos(32, 190, 32), new BlockPos(0, 160, 0),
                0, "Airship", SettlementRecord.Status.PENDING, "test", 0L, 0, 0, null, 1L, 1L);
        BlockPos skyOrigin = new BlockPos(0, 161, 0);
        JailSiteValidator.ValidationResult airshipDeckRes = JailSiteValidator.validateProbe(
                skySettlement, skyTpl, skyOrigin, Direction.NORTH,
                pos -> pos.getY() == 160
                        ? JailSiteValidator.SiteProbe.BlockKind.ARTIFICIAL_NON_BEARING
                        : (pos.getY() <= 63
                                ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                                : JailSiteValidator.SiteProbe.BlockKind.AIR));
        assertEquals(JailSiteValidator.RejectReason.SLOPE_OR_TERRAIN, airshipDeckRes.reason(),
                "Airship wooden deck must be physically rejected even in SKY mode");

        // Genuine 3-block-thick stone/dirt sky island at Y=158..160 succeeds cleanly
        JailSiteValidator.ValidationResult realIslandRes = JailSiteValidator.validateProbe(
                skySettlement, skyTpl, skyOrigin, Direction.NORTH,
                pos -> (pos.getY() >= 158 && pos.getY() <= 160)
                        ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : JailSiteValidator.SiteProbe.BlockKind.AIR);
        assertTrue(realIslandRes.ok(), "Expected supported sky island to pass, got " + realIslandRes);

        // Negative Fixture 8 (§6.1): Approach downward support column drops 2 blocks into a protected claim!
        JailTemplate plainsTpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"));
        SettlementRecord plainsSettlement = new SettlementRecord(
                "struct:minecraft:overworld|minecraft:village_plains|0,0",
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "vanilla", "plains",
                SettlementRecord.ElevationMode.SURFACE, false, false, new ChunkPos(0, 0),
                new BlockPos(-32, 64, -32), new BlockPos(32, 90, 32), new BlockPos(0, 64, 0),
                0, "Plains", SettlementRecord.Status.PENDING, "test", 0L, 0, 0, null, 1L, 1L);
        BlockPos surfaceOrigin = new BlockPos(0, 65, 0);
        BlockPos approachStep = plainsTpl.transform(new BlockPos(8, -1, -1), surfaceOrigin, Direction.NORTH);
        BlockPos claimedSupportBelow = approachStep.below(1);
        JailSiteValidator.ValidationResult claimedSupportRes = JailSiteValidator.validateProbe(
                plainsSettlement, plainsTpl, surfaceOrigin, Direction.NORTH,
                new JailSiteValidator.SiteProbe() {
                    @Override
                    public BlockKind kindAt(BlockPos pos) {
                        // 2-block dip right under the z=-1 approach strip while street at z<=-2 stays at y=64
                        int groundTop = pos.getZ() == -1 ? 62 : 64;
                        return pos.getY() <= groundTop ? BlockKind.NATURAL_BEARING : BlockKind.AIR;
                    }

                    @Override
                    public boolean claimAllows(BlockPos pos) {
                        return !pos.equals(claimedSupportBelow);
                    }
                });
        assertEquals(JailSiteValidator.RejectReason.CLAIMED_OR_PROTECTED, claimedSupportRes.reason(),
                "Approach support extending into a protected claim must fail with CLAIMED_OR_PROTECTED");

        // Deep ocean (> MAX_WATERFRONT_PILING = 16) rejected; shallow waterfront (depth 6) accepted
        JailTemplate swampTpl = JailTemplateLoader.all().get(ResourceLocation.fromNamespaceAndPath("mcacrime", "swamp_boardwalk"));
        SettlementRecord waterfrontSettlement = new SettlementRecord(
                "struct:minecraft:overworld|towns_and_towers:village_ocean|0,0",
                OVERWORLD, ResourceLocation.fromNamespaceAndPath("towns_and_towers", "village_ocean"),
                ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"), "towns_and_towers", "swamp",
                SettlementRecord.ElevationMode.WATERFRONT, false, false, new ChunkPos(0, 0),
                new BlockPos(-32, 60, -32), new BlockPos(32, 80, 32), new BlockPos(0, 63, 0),
                0, "Ocean", SettlementRecord.Status.PENDING, "test", 0L, 0, 0, null, 1L, 1L);
        BlockPos waterOrigin = new BlockPos(0, 64, 0);
        JailSiteValidator.ValidationResult deepOceanRes = JailSiteValidator.validateProbe(
                waterfrontSettlement, swampTpl, waterOrigin, Direction.NORTH,
                pos -> pos.getY() <= 40 ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : (pos.getY() <= 62 ? JailSiteValidator.SiteProbe.BlockKind.WATER
                                : JailSiteValidator.SiteProbe.BlockKind.AIR));
        assertEquals(JailSiteValidator.RejectReason.SLOPE_OR_TERRAIN, deepOceanRes.reason(),
                "Deep ocean exceeding MAX_WATERFRONT_PILING must reject without buoyant floating shortcut");

        JailSiteValidator.ValidationResult shallowWaterRes = JailSiteValidator.validateProbe(
                waterfrontSettlement, swampTpl, waterOrigin, Direction.NORTH,
                pos -> pos.getY() <= 57 ? JailSiteValidator.SiteProbe.BlockKind.NATURAL_BEARING
                        : (pos.getY() <= 62 ? JailSiteValidator.SiteProbe.BlockKind.WATER
                                : JailSiteValidator.SiteProbe.BlockKind.AIR));
        assertTrue(shallowWaterRes.ok(), "Shallow waterfront within MAX_WATERFRONT_PILING must pass");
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

    @Test
    void builtInTemplatesRestrictFoundationAndPillarRolesToSubfloorAndGround() {
        for (JailTemplate tpl : JailTemplateLoader.all().values()) {
            for (int cellCount : new int[]{ 2, 1 }) {
                for (int ly = 1; ly <= tpl.maxY(); ly++) {
                    for (int lz = 0; lz < tpl.depth(); lz++) {
                        for (int lx = 0; lx < tpl.width(); lx++) {
                            JailTemplate.PaletteEntry e = tpl.entryAt(cellCount, lx, ly, lz);
                            if (e != null) {
                                assertNotEquals(JailTemplate.Role.FOUNDATION, e.role(),
                                        tpl.id() + " uses FOUNDATION above y=0 at (" + lx + "," + ly + "," + lz + ")");
                                assertNotEquals(JailTemplate.Role.SUPPORT_PILLAR, e.role(),
                                        tpl.id() + " uses SUPPORT_PILLAR above y=0 at (" + lx + "," + ly + "," + lz + ")");
                            }
                        }
                    }
                }
            }
        }
    }
}
