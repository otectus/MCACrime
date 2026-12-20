package dev.otectus.mcacrime.jail;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.otectus.mcacrime.block.BunkPlacement;
import dev.otectus.mcacrime.facility.JailTemplate;
import dev.otectus.mcacrime.facility.JailTemplateLoader;
import dev.otectus.mcacrime.facility.JailTemplateValidator;
import dev.otectus.mcacrime.facility.PermanentJail;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Rotation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression suite for the 1.0.0 jail cell overhaul covering built-in and example templates,
 * validator hardening, structural vs. occupancy validation, doorway clearance, and bunk wall mounting.
 */
class JailCell100OverhaulTest {

    private static final Path PROJECT_ROOT = Path.of(System.getProperty("mcacrime.projectRoot", "."));
    private static final Path TEMPLATES_DIR = PROJECT_ROOT.resolve("src/main/resources/data/mcacrime/mcacrime/jail_templates");
    private static final Path EXAMPLE_TEMPLATE = PROJECT_ROOT.resolve(
            "docs/examples/custom-village-jail-datapack/data/example_pack/mcacrime/jail_templates/custom_watchpost.json");

    @Test
    void allBuiltInAndExampleTemplatesValidateCleanlyAcrossRotations() throws IOException {
        Map<ResourceLocation, JailTemplate> loaded = JailTemplateLoader.all();
        assertFalse(loaded.isEmpty(), "Expected built-in templates from JailTemplateLoader.all()");

        List<Path> templateFiles;
        try (Stream<Path> stream = Files.list(TEMPLATES_DIR)) {
            templateFiles = stream
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        assertEquals(16, templateFiles.size(), "Expected all 16 built-in jail template files");

        for (Path file : templateFiles) {
            String name = file.getFileName().toString().replace(".json", "");
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mcacrime", name);
            JailTemplate parsed = parseTemplate(id, file);
            assertTemplateHealthy(id, parsed);
        }

        ResourceLocation exampleId = ResourceLocation.fromNamespaceAndPath("example_pack", "custom_watchpost");
        JailTemplate exampleTpl = parseTemplate(exampleId, EXAMPLE_TEMPLATE);
        assertTemplateHealthy(exampleId, exampleTpl);
    }

    private static void assertTemplateHealthy(ResourceLocation id, JailTemplate tpl) {
        List<String> errors = JailTemplateValidator.validate(tpl);
        assertTrue(errors.isEmpty(), () -> "Template " + id + " failed validation: " + String.join("; ", errors));
        assertFalse(tpl.cells().isEmpty(), () -> "Template " + id + " must define at least one cell");

        for (JailTemplate.CellSpec cell : tpl.cells()) {
            int dx = cell.max().getX() - cell.min().getX() + 1;
            int dy = cell.max().getY() - cell.min().getY() + 1;
            int dz = cell.max().getZ() - cell.min().getZ() + 1;
            assertTrue(dx >= 3 && dy >= 3 && dz >= 3,
                    () -> id + " cell " + cell.index() + " too small: " + dx + "x" + dy + "x" + dz);
            assertNotEquals(cell.doorLower(), cell.stand(),
                    () -> id + " cell " + cell.index() + " stand must not sit on door threshold");
            assertEquals(cell.bunkFacing().getClockWise(), JailTemplate.bunkWallSide(cell.bunkFacing()),
                    () -> id + " cell " + cell.index() + " bunk wall side must be clockwise of facing");

            for (Rotation rot : Rotation.values()) {
                BlockPos minR = cell.min().rotate(rot);
                BlockPos maxR = cell.max().rotate(rot);
                BlockPos standR = cell.stand().rotate(rot);
                BlockPos doorR = cell.doorLower().rotate(rot);
                BlockPos bunkR = cell.bunkFoot().rotate(rot);

                PermanentJail.Slot slot = new PermanentJail.Slot(cell.index(), standR, doorR, true, minR, maxR);
                assertTrue(slot.hasBounds());
                assertTrue(slot.containsInterior(standR), () -> id + " rotated stand outside bounds under " + rot);
                assertTrue(slot.containsInterior(bunkR), () -> id + " rotated bunk outside bounds under " + rot);
                assertFalse(slot.containsInterior(doorR), () -> id + " rotated door counted inside bounds under " + rot);

                int rdx = slot.max().getX() - slot.min().getX() + 1;
                int rdy = slot.max().getY() - slot.min().getY() + 1;
                int rdz = slot.max().getZ() - slot.min().getZ() + 1;
                assertEquals(dx * dy * dz, rdx * rdy * rdz,
                        () -> id + " rotated cell volume mismatch under " + rot);
            }
        }
    }

    @Test
    void validatorRejectsEightRequiredNegativeFixturesPlusCrampedAndUnsupportedLanternDefects() throws IOException {
        // Negative Fixture 1 (§6.1): Remove one stair tread (y=1, x=2..3, z=6) -> cuts off upper floor
        JsonObject missingTread = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        replacePaletteCharInLayer(missingTread, 1, 2, 6, '.');
        replacePaletteCharInLayer(missingTread, 1, 3, 6, '.');
        assertValidationContains("missing_stair_tread", missingTread, "no stair-reachable upper floor");

        // Negative Fixture 2 (§6.1): Obstruct the upper landing (y=4, x=2..3, z=2..3) -> cuts off upper floor
        JsonObject blockedUpperLanding = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        replacePaletteCharInLayer(blockedUpperLanding, 4, 2, 3, 'W');
        replacePaletteCharInLayer(blockedUpperLanding, 4, 3, 3, 'W');
        assertValidationContains("obstructed_upper_landing", blockedUpperLanding, "no stair-reachable upper floor");

        // Negative Fixture 3 (§6.1): Open a hole in the shared floor/ceiling deck at y=3 inside cell stack (11,3,10)
        JsonObject holeInSharedFloor = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        replacePaletteCharInLayer(holeInSharedFloor, 3, 11, 10, '.');
        List<String> sharedErrors = assertValidationFails("hole_in_shared_cell_floor", holeInSharedFloor);
        assertTrue(sharedErrors.stream().anyMatch(e -> e.contains("missing full secure ceiling")),
                () -> "Expected Cell 0 ceiling error, got: " + sharedErrors);
        assertTrue(sharedErrors.stream().anyMatch(e -> e.contains("missing full secure floor")),
                () -> "Expected Cell 1 floor error, got: " + sharedErrors);

        // Negative Fixture 4 (§6.1): Break bunk support wall clockwise (SOUTH, z=13) of east-facing bunk at (10,0,12)
        JsonObject badBunk = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        replacePaletteCharInLayer(badBunk, 1, 10, 13, 'b');
        assertValidationContains("unattached_bunk", badBunk, "lacks solid wall attachment");

        // Negative Fixture 5 (§6.1): Overlap public release landing with operational building bounds
        JsonObject overlappingLanding = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        JsonArray badRelease = new JsonArray();
        badRelease.add(8);
        badRelease.add(0);
        badRelease.add(3);
        overlappingLanding.add("release_point", badRelease);
        assertValidationContains("overlapping_public_landing", overlappingLanding, "overlaps operational building bounds");

        // Negative Fixture 6 (§6.1): Forbidden explicit modded block rejected at parse time + validator + sampler
        JsonObject forbiddenBlock = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        JsonObject doorEntry = forbiddenBlock.getAsJsonObject("palette").getAsJsonObject("E");
        doorEntry.addProperty("block", "othermod:fancy_oak_door");
        IllegalArgumentException parseEx = assertThrows(IllegalArgumentException.class,
                () -> JailTemplate.parseJson(ResourceLocation.fromNamespaceAndPath("mcacrime", "test_forbidden"), forbiddenBlock));
        assertTrue(parseEx.getMessage().contains("forbidden"), () -> "Unexpected message: " + parseEx.getMessage());
        // Direct programmatic bypass of parseJson is ALSO caught by JailTemplateValidator:
        JailTemplate validPlains = parseTemplate(
                ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_watchhouse"), TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        java.util.Map<Character, JailTemplate.PaletteEntry> tamperedPalette = new java.util.LinkedHashMap<>(validPlains.palette());
        tamperedPalette.put('E', new JailTemplate.PaletteEntry('E', JailTemplate.Role.ENTRANCE_DOOR, "othermod:fancy_oak_door"));
        JailTemplate tamperedTpl = new JailTemplate(
                validPlains.id(), validPlains.style(), validPlains.size(), validPlains.elevationMode(),
                validPlains.width(), validPlains.depth(), validPlains.minY(), validPlains.maxY(),
                validPlains.maxSupportDrop(), validPlains.entranceDoor(), validPlains.releasePoint(),
                validPlains.approachPath(), validPlains.guardDesk(), validPlains.guardDeskFacing(),
                validPlains.cells(), tamperedPalette, validPlains.layers(), validPlains.oneCellLayers());
        List<String> tamperedErrs = JailTemplateValidator.validate(tamperedTpl);
        assertTrue(tamperedErrs.stream().anyMatch(e -> e.contains("uses forbidden block")),
                () -> "Expected validator namespace rejection, got: " + tamperedErrs);
        assertFalse(dev.otectus.mcacrime.facility.LocalArchitectureSampler.isAllowedNamespace(
                ResourceLocation.fromNamespaceAndPath("othermod", "fancy_oak_door")));
        assertTrue(dev.otectus.mcacrime.facility.LocalArchitectureSampler.isAllowedNamespace(
                ResourceLocation.fromNamespaceAndPath("minecraft", "oak_door")));
        assertTrue(dev.otectus.mcacrime.facility.LocalArchitectureSampler.isAllowedNamespace(
                ResourceLocation.fromNamespaceAndPath("mcacrime", "wardens_desk")));

        // Negative Fixture 7 (§6.1): Exceed PermanentJail.MAX_JOURNAL (4,096 blocks)
        JsonObject oversizedJournal = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        JsonArray bigLayers = oversizedJournal.getAsJsonArray("layers");
        String denseRow = "WWWWWWWWWWWWWWWWW";
        for (int extraY = 15; extraY <= 26; extraY++) {
            JsonObject extraLayer = new JsonObject();
            extraLayer.addProperty("y", extraY);
            JsonArray rows = new JsonArray();
            for (int r = 0; r < 15; r++) {
                rows.add(denseRow);
            }
            extraLayer.add("rows", rows);
            bigLayers.add(extraLayer);
        }
        assertValidationContains("exceeds_max_journal", oversizedJournal, "exceeds MAX_JOURNAL");

        // Additional defects: Desk placed right outside compact plains_compact cell 0 doorway [8,0,6] -> corridor [8,0,5]
        JsonObject deskBlocksDoor = readJson(TEMPLATES_DIR.resolve("plains_compact.json"));
        JsonArray deskPos = new JsonArray();
        deskPos.add(8);
        deskPos.add(0);
        deskPos.add(5);
        deskBlocksDoor.add("guard_desk", deskPos);
        replacePaletteCharInLayer(deskBlocksDoor, 0, 8, 5, 'D');
        assertValidationContains("desk_blocking_door", deskBlocksDoor, "door outside obstructed");

        // Cramped < 3x3x3 cell interior
        JsonObject cramped = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        JsonObject crampedCell = cramped.getAsJsonArray("cells").get(0).getAsJsonObject();
        JsonArray crampedMax = crampedCell.getAsJsonArray("max");
        int minX = crampedCell.getAsJsonArray("min").get(0).getAsInt();
        crampedMax.set(0, JsonParser.parseString(String.valueOf(minX + 1)));
        assertValidationContains("cramped_cell", cramped, "interior too small");

        // Hanging lantern beneath a top slab ('q') instead of solid/bottom support above porch lantern (7,2,1) -> (7,3,1)
        JsonObject unsupportedLantern = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        replacePaletteCharInLayer(unsupportedLantern, 3, 7, 1, 'q');
        assertValidationContains("unsupported_lantern", unsupportedLantern, "lacks full solid support above");
    }

    @Test
    void compatibleLegacySingleFloorCustomDatapackTemplateRemainsSupported() {
        String legacyCustomJson = """
                {
                  "style": "plains",
                  "size": "compact",
                  "elevation_mode": "surface",
                  "width": 9,
                  "depth": 9,
                  "max_support_drop": 3,
                  "entrance_door": [4, 0, 1],
                  "release_point": [4, 0, -1],
                  "approach_path": [[3, -1, 0], [4, -1, 0], [5, -1, 0], [4, -1, -1]],
                  "cells": [
                    {
                      "index": 0,
                      "door": [5, 0, 4],
                      "hinge": "left",
                      "door_facing": "north",
                      "stand": [5, 0, 6],
                      "bunk_foot": [4, 0, 7],
                      "bunk_facing": "east",
                      "min": [4, 0, 5],
                      "max": [6, 2, 7]
                    }
                  ],
                  "palette": {
                    ".": "EMPTY",
                    "F": "FOUNDATION",
                    "f": "FLOOR_EXTERIOR",
                    "C": "FLOOR_CELL",
                    "W": "WALL_PRIMARY",
                    "K": "WALL_CELL",
                    "R": "ROOF_PRIMARY",
                    "E": "ENTRANCE_DOOR",
                    "O": "CELL_DOOR",
                    "B": "BARS_INTERIOR",
                    "1": "BUNK_EAST"
                  },
                  "layers": [
                    { "y": -1, "rows": ["   FFF   ", " FFFFFFF ", " FffffffF", " FfCCCCCF", " FfCCCCCF", " FfCCCCCF", " FfCCCCCF", " FfCCCCCF", " FFFFFFFF"] },
                    { "y": 0,  "rows": ["   ...   ", " WWWEWWW ", " W.....W ", " W.....W ", " W.KBOBKW", " W.K...KW", " W.K...KW", " W.K11.KW", " WWKKKKKW"] },
                    { "y": 1,  "rows": ["   ...   ", " WWWEWWW ", " W.....W ", " W.....W ", " W.KBOBKW", " W.K...KW", " W.K...KW", " W.K...KW", " WWKKKKKW"] },
                    { "y": 2,  "rows": ["         ", " WWWWWWW ", " W.....W ", " W.....W ", " W.KBBBKW", " W.K...KW", " W.K...KW", " W.K...KW", " WWKKKKKW"] },
                    { "y": 3,  "rows": ["         ", " RRRRRRR ", " RRRRRRR ", " RRCCCCCR", " RRCCCCCR", " RRCCCCCR", " RRCCCCCR", " RRCCCCCR", " RRCCCCCR"] }
                  ]
                }
                """;
        JsonObject legacyObj = JsonParser.parseString(legacyCustomJson).getAsJsonObject();

        // Custom datapack namespace is permitted as a legacy single-floor watchpost:
        JailTemplate customTpl = JailTemplate.parseJson(
                ResourceLocation.fromNamespaceAndPath("custom_pack", "legacy_single_floor"), legacyObj);
        List<String> customErrs = JailTemplateValidator.validate(customTpl);
        assertTrue(customErrs.isEmpty(), () -> "Expected legacy custom template to validate, got: " + customErrs);

        // Attempting to reuse a built-in 1.0.1 mcacrime:* ID for a single-floor box is rejected:
        JailTemplate hijackedBuiltin = JailTemplate.parseJson(
                ResourceLocation.fromNamespaceAndPath("mcacrime", "plains_compact"), legacyObj);
        List<String> builtinErrs = JailTemplateValidator.validate(hijackedBuiltin);
        assertFalse(builtinErrs.isEmpty(), "Overriding a built-in 1.0.1 ID with a single-floor box must fail");
    }

    private static List<String> assertValidationFails(String label, JsonObject json) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("mcacrime", "test_" + label);
        JailTemplate tpl = JailTemplate.parseJson(id, json);
        List<String> errors = JailTemplateValidator.validate(tpl);
        assertFalse(errors.isEmpty(), () -> "Expected validation errors for defect case: " + label);
        return errors;
    }

    private static void assertValidationContains(String label, JsonObject json, String expectedSubstring) {
        List<String> errors = assertValidationFails(label, json);
        assertTrue(errors.stream().anyMatch(e -> e.contains(expectedSubstring)),
                () -> "Expected '" + expectedSubstring + "' in errors for " + label + ", got: " + errors);
    }

    @Test
    void structuralValidationIgnoresSelfOccupancyWhileLiveValidationChecksUnoccupied() {
        BlockPos feet = new BlockPos(10, 64, 10);
        SafeCustodyDestination.BlockProbe occupiedStandProbe = (check, pos) -> {
            if (!pos.equals(feet) && !pos.equals(feet.above())) {
                return check != SafeCustodyDestination.BlockProbe.Check.PASSABLE;
            }
            return switch (check) {
                case LOADED, PASSABLE, SUPPORTED, SAFE, IN_BORDER -> true;
                case UNOCCUPIED -> false;
            };
        };

        assertTrue(SafeCustodyDestination.isStructurallySafeStand(occupiedStandProbe, feet));
        assertEquals(Optional.of(feet), SafeCustodyDestination.validateStructural(occupiedStandProbe, feet, 2));
        assertEquals(Optional.empty(), SafeCustodyDestination.validate(occupiedStandProbe, feet, 2));

        // Ensure structural validation still fails on unsafe/unsupported ground or void/unloaded positions
        for (SafeCustodyDestination.BlockProbe.Check failingCheck : EnumSet.of(
                SafeCustodyDestination.BlockProbe.Check.LOADED,
                SafeCustodyDestination.BlockProbe.Check.PASSABLE,
                SafeCustodyDestination.BlockProbe.Check.SUPPORTED,
                SafeCustodyDestination.BlockProbe.Check.SAFE,
                SafeCustodyDestination.BlockProbe.Check.IN_BORDER)) {
            SafeCustodyDestination.BlockProbe badProbe = (check, pos) -> check != failingCheck;
            assertFalse(SafeCustodyDestination.isStructurallySafeStand(badProbe, feet),
                    () -> "Expected structural failure when " + failingCheck + " is false");
            assertEquals(Optional.empty(), SafeCustodyDestination.validateStructural(badProbe, feet, 1),
                    () -> "Expected validateStructural empty when " + failingCheck + " fails everywhere");
        }

        // Box interior helpers stay strictly inside [min..max] even when preferred stand is unsafe
        BlockPos min = new BlockPos(10, 64, 10);
        BlockPos max = new BlockPos(12, 66, 12);
        BlockPos fallbackTile = new BlockPos(11, 64, 12);
        SafeCustodyDestination.BlockProbe boxStructuralProbe = (check, pos) -> {
            if (check == SafeCustodyDestination.BlockProbe.Check.UNOCCUPIED) {
                return false;
            }
            if (check == SafeCustodyDestination.BlockProbe.Check.PASSABLE) {
                return pos.equals(fallbackTile) || pos.equals(fallbackTile.above());
            }
            return true;
        };
        SafeCustodyDestination.BlockProbe boxResolveProbe = (check, pos) -> {
            if (check == SafeCustodyDestination.BlockProbe.Check.PASSABLE) {
                return pos.equals(fallbackTile) || pos.equals(fallbackTile.above());
            }
            return true;
        };
        assertTrue(SafeCustodyDestination.hasStructurallySafeStandInBox(boxStructuralProbe, min, max, feet));
        assertEquals(Optional.of(fallbackTile),
                SafeCustodyDestination.resolveBoxInterior(boxResolveProbe, min, max, feet));
    }

    @Test
    void holdingCellDoorwayClearanceRequiresTwoHighSpaceAndValidFooting() {
        BlockPos anchor = new BlockPos(0, 64, 0);
        Direction dir = Direction.NORTH;
        BlockPos stepOut = anchor.relative(dir, CellBlueprint.RADIUS + 1);
        BlockPos headOut = stepOut.above();
        BlockPos dropOut = stepOut.below();

        // 1. Clean level exit: stepOut & headOut passable, stepOut supported (ground beneath)
        SafeCustodyDestination.BlockProbe levelProbe = probeFor(Set.of(stepOut, headOut), Set.of(stepOut));
        assertTrue(CellBuilder.isDoorwayClear(levelProbe, anchor, dir));

        // 2. Clean 1-block step down: stepOut, headOut, dropOut passable, dropOut supported
        SafeCustodyDestination.BlockProbe stepDownProbe = probeFor(Set.of(stepOut, headOut, dropOut), Set.of(dropOut));
        assertTrue(CellBuilder.isDoorwayClear(stepDownProbe, anchor, dir));

        // 3. Steep drop: dropOut passable & unsupported -> rejected
        SafeCustodyDestination.BlockProbe pitProbe = probeFor(Set.of(stepOut, headOut, dropOut), Set.of());
        assertFalse(CellBuilder.isDoorwayClear(pitProbe, anchor, dir));

        // 4. Lower doorway blocked even with headroom open -> rejected
        SafeCustodyDestination.BlockProbe blockedStepProbe = probeFor(Set.of(headOut), Set.of(stepOut));
        assertFalse(CellBuilder.isDoorwayClear(blockedStepProbe, anchor, dir));

        // 5. Headroom blocked at dy=+1 -> rejected
        SafeCustodyDestination.BlockProbe blockedHeadProbe = probeFor(Set.of(stepOut), Set.of(stepOut));
        assertFalse(CellBuilder.isDoorwayClear(blockedHeadProbe, anchor, dir));
    }

    @Test
    void bunkPlacementPrefersSturdyWallOnClockwiseChainSide() {
        assertEquals(Direction.EAST, BunkPlacement.wallSide(Direction.NORTH));
        assertEquals(Direction.SOUTH, BunkPlacement.wallSide(Direction.EAST));
        assertEquals(Direction.WEST, BunkPlacement.wallSide(Direction.SOUTH));
        assertEquals(Direction.NORTH, BunkPlacement.wallSide(Direction.WEST));

        // Player looking SOUTH: normally prefers SOUTH, but only NORTH puts clockwise chain side (EAST) against a wall
        Direction resolved = BunkPlacement.resolvePlacementFacing(
                null,
                Direction.SOUTH,
                d -> d == Direction.NORTH || d == Direction.SOUTH,
                d -> d == Direction.NORTH);
        assertEquals(Direction.NORTH, resolved);

        // No wall support on any fitting orientation: still yields a valid fitting facing
        Direction noWallFallback = BunkPlacement.resolvePlacementFacing(
                null,
                Direction.EAST,
                d -> d == Direction.WEST || d == Direction.EAST,
                d -> false);
        assertEquals(Direction.EAST, noWallFallback);

        // Nowhere fits -> null
        assertNull(BunkPlacement.resolvePlacementFacing(Direction.UP, Direction.NORTH, d -> false, d -> true));
    }

    private static SafeCustodyDestination.BlockProbe probeFor(Set<BlockPos> passable, Set<BlockPos> supported) {
        return (check, pos) -> switch (check) {
            case LOADED, SAFE, IN_BORDER, UNOCCUPIED -> true;
            case PASSABLE -> passable.contains(pos);
            case SUPPORTED -> supported.contains(pos);
        };
    }

    private static JailTemplate parseTemplate(ResourceLocation id, Path path) throws IOException {
        return JailTemplate.parseJson(id, readJson(path));
    }

    private static JsonObject readJson(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void replacePaletteCharInLayer(JsonObject template, int targetY, int lx, int lz, char replacement) {
        JsonArray layers = template.getAsJsonArray("layers");
        for (int i = 0; i < layers.size(); i++) {
            JsonObject layer = layers.get(i).getAsJsonObject();
            if (layer.get("y").getAsInt() == targetY) {
                JsonArray rows = layer.getAsJsonArray("rows");
                String row = rows.get(lz).getAsString();
                StringBuilder sb = new StringBuilder(row);
                sb.setCharAt(lx, replacement);
                rows.set(lz, JsonParser.parseString("\"" + sb + "\""));
                return;
            }
        }
        fail("Layer y=" + targetY + " not found");
    }
}
