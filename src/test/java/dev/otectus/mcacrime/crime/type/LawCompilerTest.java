package dev.otectus.mcacrime.crime.type;

import com.google.gson.JsonParser;
import dev.otectus.mcacrime.detect.CrimeDetector;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class LawCompilerTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final String LEGACY = "{\"id\":\"mcacrime:theft\",\"karmaDelta\":-3,\"heatDelta\":5}";
    private static LawCompiler.File file(int rank, String folder, String id, String json) {
        return new LawCompiler.File(rank, "pack" + rank, folder, folder + "/" + id + ".json", id,
                JsonParser.parseString(json).getAsJsonObject());
    }

    @Test void priorityAndFailures() {
        var base = file(0, "crimes", "mcacrime:theft", LEGACY);
        var override = file(1, "crimes", "other:theft", LEGACY.replace("5}", "14,\"enabled\":false}"));
        var law = new LawCompiler(List.of(override, base));
        assertEquals(List.of(), law.errors);
        assertEquals(14, law.types.get(CrimeIds.THEFT).heatDelta());
        assertFalse(law.types.get(CrimeIds.THEFT).enabled());
        var duplicate = new LawCompiler(List.of(base, file(0, "crimes", "other:copy", LEGACY)));
        assertTrue(duplicate.errors.get(0).contains("other:copy") && duplicate.errors.get(0).contains("mcacrime:theft"));
        for (String invalid : List.of("-1", "0.5", "999999999999999999999", "5,\"capital\":true",
                "5,\"heatDleta\":15", "5,\"awareness\":{\"visualRadius\":90}", "5,\"enabled\":\"yes\"")) {
            var bad = new LawCompiler(List.of(file(0, "crimes", "example:invalid", LEGACY.replace("5}", invalid + "}"))));
            assertFalse(bad.errors.isEmpty(), invalid);
        }
    }

    @Test void groupsAndReferences() {
        var a = file(0, "crime_groups", "example:a", "{\"members\":[\"#example:b\"]}");
        var b = file(0, "crime_groups", "example:b", "{\"members\":[\"mcacrime:theft\"]}");
        var c = file(1, "crime_groups", "example:b", "{\"members\":[\"mcacrime:jailbreak\"]}");
        assertEquals(2, new LawCompiler(List.of(a,b,c)).groups.get("example:a").size());
        var replace = file(2, "crime_groups", "example:b", "{\"replace\":true,\"members\":[\"mcacrime:kidnap\"]}");
        assertEquals(Set.of("mcacrime:kidnap"), new LawCompiler(List.of(a,b,c,replace)).groups.get("example:a"));
        assertFalse(new LawCompiler(List.of(a)).errors.isEmpty());
        assertFalse(new LawCompiler(List.of(a,
                file(0, "crime_groups", "example:b", "{\"members\":[\"#example:a\"]}"))).errors.isEmpty());
    }

    @Test void shippedExampleAndBuiltins() throws Exception {
        Path root = Path.of(System.getProperty("mcacrime.projectRoot", "."));
        Path example = root.resolve("docs/examples/orchard-vandalism");
        int format = JsonParser.parseString(Files.readString(example.resolve("pack.mcmeta")))
                .getAsJsonObject().getAsJsonObject("pack").get("pack_format").getAsInt();
        assertEquals(48, format);
        var tag = example.resolve("data/example/tags/" + (format == 15 ? "blocks" : "block") + "/orchard_blocks.json");
        assertTrue(JsonParser.parseString(Files.readString(tag)).getAsJsonObject().getAsJsonArray("values").size() >= 2);
        var files = new ArrayList<LawCompiler.File>();
        for (String namespace : List.of("mcacrime", "example")) {
            Path dir = (namespace.equals("example") ? example : root.resolve("src/main/resources"))
                    .resolve("data/" + namespace + "/mcacrime");
            for (String folder : LawCompiler.FOLDERS) {
                Path folderPath = dir.resolve(folder);
                if (!Files.exists(folderPath)) continue;
                try (var stream = Files.list(folderPath)) {
                    for (Path path : stream.filter(p -> p.toString().endsWith(".json")).toList())
                        files.add(file(0, folder, namespace + ":" + path.getFileName().toString().replace(".json", ""),
                                Files.readString(path)));
                }
            }
        }
        var law = new LawCompiler(files);
        assertEquals(List.of(), law.errors);
        assertEquals(3, law.rules.size());
        var type = law.types.get(ResourceLocation.tryParse("example:orchard_vandalism"));
        assertEquals("Orchard vandalism", type.display());
        assertEquals(-12, CrimeDetector.karmaFor(type, true, 1));
        assertEquals(18, CrimeDetector.heatFor(type, true, true));
        assertEquals(0, CrimeDetector.heatFor(type, false, true));
        assertEquals(12, CrimeDetector.heatFor(type, false, false));
        assertEquals(0.5, law.types.get(ResourceLocation.tryParse("example:festival_disruption")).jailMultiplier());
    }

    @Test void missingPermissionStaysUnknown() {
        var condition = CrimeRuleCondition.parse(JsonParser.parseString("{\"not\":{\"permitted\":true}}"),
                0, new int[]{128}, "mcacrime:theft");
        assertNull(condition.test(new CrimeRuleContext(null, null, null, null, null, null, null, null, null)));
    }

    @Test void sameTriggerSkipsUnrelatedBlocks() {
        var c = new CrimeRuleContext(null, null, null, null,
                net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState(), null, null, null, null);
        for (int count : List.of(0, 4096)) {
            var files = new ArrayList<LawCompiler.File>();
            for (int i = 0; i < count; i++) files.add(file(0, "crime_rules", "example:r" + i,
                    """
                    {"trigger":"mcacrime:block_break","crime":"mcacrime:theft",
                     "conditions":{"all":[{"block":"minecraft:stone"},{"actor":"player"}]}}
                    """));
            var compiled = new LawCompiler(files);
            assertEquals(List.of(), compiled.errors);
            var index = new CrimeRuleIndex(compiled.rules);
            long start = System.nanoTime();
            int total = 0;
            for (int i = 0; i < 1000000; i++)
                total += index.candidates("mcacrime:block_break", null, c).size();
            System.out.printf("Law block_break count=%d lookups=1000000 candidates=%d elapsedNs=%d%n",
                    count, total, System.nanoTime() - start);
            assertEquals(0, total);
            var stone = new CrimeRuleContext(null, null, null, null,
                    net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), null, null, null, null);
            assertEquals(count, index.candidates("mcacrime:block_break", null, stone).size());
        }
    }

    @Test void unrelatedTriggersAreSkipped() {
        try {
            for (int count : List.of(0, 4096)) {
                var files = new ArrayList<LawCompiler.File>();
                for (int i = 0; i < count; i++) files.add(file(0, "crime_rules", "example:r" + i,
                        "{\"trigger\":\"example:event_" + i + "\",\"crime\":\"mcacrime:theft\"}"));
                var compiled = new LawCompiler(files);
                assertEquals(List.of(), compiled.errors);
                CrimeTypeRegistry.replaceSnapshot(compiled.types, compiled.groups, compiled.rules, List.of());
                long start = System.nanoTime();
                int candidates = 0;
                for (int i = 0; i < 1000000; i++)
                    if (CrimeTypeRegistry.listens("mcacrime:block_break")) candidates++;
                System.out.printf("Law index count=%d unrelated=1000000 candidates=%d elapsedNs=%d%n",
                        count, candidates, System.nanoTime() - start);
                assertEquals(0, candidates);
                CrimeTypeRegistry.reject(List.of("broken"));
                assertEquals(count, CrimeTypeRegistry.rules().size());
            }
        } finally {
            CrimeTypeRegistry.clear();
        }
    }
}
