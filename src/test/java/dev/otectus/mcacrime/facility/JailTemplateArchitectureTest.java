package dev.otectus.mcacrime.facility;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.Half;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Architectural integrity regressions for all 16 built-in jail templates and the example datapack template:
 * watertight roofs/walls, properly oriented roof and trim stairs, no stray entrance seats, no floating
 * slab/stair stacks or cantilevered roof ears, and complete upper-ceiling perimeter roof coverage.
 */
class JailTemplateArchitectureTest {

    private static final Path PROJECT_ROOT = Path.of(System.getProperty("mcacrime.projectRoot", "."));
    private static final Path TEMPLATES_DIR = PROJECT_ROOT.resolve(
            "src/main/resources/data/mcacrime/mcacrime/jail_templates");
    private static final Path EXAMPLE_TEMPLATE = PROJECT_ROOT.resolve(
            "docs/examples/custom-village-jail-datapack/data/example_pack/mcacrime/jail_templates/custom_watchpost.json");

    @Test
    void allBuiltInAndExampleTemplatesPassStrictArchitecturalIntegrityChecks() throws IOException {
        Map<ResourceLocation, JailTemplate> all = new java.util.LinkedHashMap<>(JailTemplateLoader.all());
        JsonObject exampleObj = JsonParser.parseString(Files.readString(EXAMPLE_TEMPLATE, StandardCharsets.UTF_8))
                .getAsJsonObject();
        ResourceLocation exampleId = ResourceLocation.fromNamespaceAndPath("example_pack", "custom_watchpost");
        all.put(exampleId, JailTemplate.parseJson(exampleId, exampleObj));

        List<String> failures = new ArrayList<>();
        for (Map.Entry<ResourceLocation, JailTemplate> entry : all.entrySet()) {
            ResourceLocation id = entry.getKey();
            JailTemplate tpl = entry.getValue();

            // 1. Full validator (including 2x2x2 sub-voxel roof/wall leak check, connectivity, slab/stair stacks)
            for (String err : JailTemplateValidator.validate(tpl, true)) {
                failures.add(id + ": " + err);
            }

            // 2. Additional exterior trim / stray seat / roof ear / ceiling perimeter checks
            int w = tpl.width();
            int d = tpl.depth();
            for (JailTemplate.Layer layer : tpl.layers()) {
                int y = layer.y();
                for (int z = 0; z < d; z++) {
                    for (int x = 0; x < w; x++) {
                        JailTemplate.PaletteEntry pe = tpl.entryAt(tpl.cells().size(), x, y, z);
                        if (pe == null || pe.role() == JailTemplate.Role.EMPTY) continue;

                        // No stray exterior SEAT_STAIRS on entrance margin or outer edges
                        if (pe.role() == JailTemplate.Role.SEAT_STAIRS
                                && (z <= 1 || x == 0 || x == w - 1 || z == d - 1)) {
                            failures.add(id + ": stray exterior SEAT_STAIRS at (" + x + "," + y + "," + z + ")");
                        }

                        // Upside-down corbel trim stairs must face a wall, never away from it
                        if (pe.role() == JailTemplate.Role.TRIM_STAIRS && pe.stairHalf() == Half.TOP
                                && pe.facing() != null && pe.facing().getAxis().isHorizontal()) {
                            Direction f = pe.facing();
                            boolean backTouch = hasBlock(tpl, x + f.getStepX(), y, z + f.getStepZ())
                                    || hasBlock(tpl, x + f.getStepX(), y + 1, z + f.getStepZ());
                            boolean frontTouch = hasBlock(tpl, x - f.getStepX(), y, z - f.getStepZ())
                                    || hasBlock(tpl, x - f.getStepX(), y + 1, z - f.getStepZ());
                            if (!backTouch && frontTouch) {
                                failures.add(id + ": backwards corbel TRIM_STAIRS at (" + x + "," + y + "," + z + ")");
                            }
                        }

                        // No cantilevered roof ears with no support below/diagonally-below and <= 1 horizontal neighbor
                        if (y >= 8 && pe.role() != JailTemplate.Role.LANTERN && !hasBlock(tpl, x, y - 1, z)) {
                            int horiz = 0;
                            int diagBelow = 0;
                            for (Direction dir : Direction.Plane.HORIZONTAL) {
                                if (hasBlock(tpl, x + dir.getStepX(), y, z + dir.getStepZ())) horiz++;
                                if (hasBlock(tpl, x + dir.getStepX(), y - 1, z + dir.getStepZ())) diagBelow++;
                            }
                            if (horiz <= 1 && diagBelow == 0) {
                                failures.add(id + ": floating roof ear at (" + x + "," + y + "," + z + ")");
                            }
                        }

                        // Every y=7 upper ceiling perimeter block must have roof/parapet coverage at y >= 8
                        if (y == 7 && (x == 1 || x == w - 2 || z == 2 || z == d - 2)
                                && (pe.role() == JailTemplate.Role.PILLAR
                                || pe.role() == JailTemplate.Role.FLOOR_UPPER
                                || pe.role() == JailTemplate.Role.FLOOR_CELL
                                || pe.role() == JailTemplate.Role.LAMP)) {
                            boolean covered = false;
                            for (int yy = 8; yy <= tpl.maxY(); yy++) {
                                if (hasBlock(tpl, x, yy, z)) {
                                    covered = true;
                                    break;
                                }
                            }
                            if (!covered) {
                                failures.add(id + ": uncovered y=7 ceiling perimeter at (" + x + ",7," + z + ")");
                            }
                        }
                    }
                }
            }
        }

        assertTrue(failures.isEmpty(), "Architectural defects found:\n" + String.join("\n", failures));
    }

    @Test
    void validatorRejectsRoofLeakBackwardsRoofStairAndSlabOnSlabStack() throws IOException {
        // 1. Punch a roof hole into plains_watchhouse attic at (10, 11..12, 5)
        JsonObject leaky = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        setChar(leaky, 11, 10, 5, ' ');
        setChar(leaky, 12, 10, 5, ' ');
        List<String> leakErrs = JailTemplateValidator.validate(
                JailTemplate.parseJson(ResourceLocation.fromNamespaceAndPath("mcacrime", "test_roof_leak"), leaky),
                true);
        assertTrue(leakErrs.stream().anyMatch(e -> e.contains("Roof/wall envelope leak")),
                () -> "Expected envelope leak error, got: " + leakErrs);

        // 2. Flip a roof stair backwards on plains_watchhouse north eave (8, 8, 1: N -> S)
        JsonObject backwards = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        setChar(backwards, 8, 8, 1, 'S');
        List<String> backErrs = JailTemplateValidator.validate(
                JailTemplate.parseJson(ResourceLocation.fromNamespaceAndPath("mcacrime", "test_backwards_stair"),
                        backwards),
                true);
        assertTrue(backErrs.stream().anyMatch(e -> e.contains("Backwards roof stair")),
                () -> "Expected backwards roof stair error, got: " + backErrs);

        // 3. Stack a slab directly onto a bottom slab (floating 0.5-block gap)
        JsonObject stacked = readJson(TEMPLATES_DIR.resolve("plains_watchhouse.json"));
        setChar(stacked, 14, 8, 8, 'Q');
        List<String> stackErrs = JailTemplateValidator.validate(
                JailTemplate.parseJson(ResourceLocation.fromNamespaceAndPath("mcacrime", "test_slab_stack"), stacked),
                true);
        assertFalse(stackErrs.isEmpty(), "Expected bottom-slab stack error");
        assertTrue(stackErrs.stream().anyMatch(e -> e.contains("sits on bottom slab")),
                () -> "Expected bottom-slab stack error, got: " + stackErrs);
    }

    private static boolean hasBlock(JailTemplate tpl, int x, int y, int z) {
        JailTemplate.PaletteEntry pe = tpl.entryAt(tpl.cells().size(), x, y, z);
        return pe != null && pe.role() != JailTemplate.Role.EMPTY;
    }

    private static JsonObject readJson(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void setChar(JsonObject root, int y, int x, int z, char ch) {
        JsonArray layers = root.getAsJsonArray("layers");
        for (int i = 0; i < layers.size(); i++) {
            JsonObject layer = layers.get(i).getAsJsonObject();
            if (layer.get("y").getAsInt() == y) {
                JsonArray rows = layer.getAsJsonArray("rows");
                String row = rows.get(z).getAsString();
                rows.set(z, JsonParser.parseString("\"" + row.substring(0, x) + ch + row.substring(x + 1) + "\""));
                return;
            }
        }
        throw new IllegalArgumentException("Layer y=" + y + " not found");
    }
}
