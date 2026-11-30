package dev.otectus.mcacrime.help;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The field guide (0.8.0 review B) promises only what exists: every line it shows has text, every live rule it quotes
 * is one the server sends, every recipe and item it names is shipped, and every command it suggests is registered.
 */
class GuideCoverageTest {

    private static final Path RESOURCES = dev.otectus.mcacrime.TestPaths.resources();
    private static final Path COMMANDS = dev.otectus.mcacrime.TestPaths.sources("dev", "otectus", "mcacrime", "command");
    private static final Pattern LITERAL = Pattern.compile("literal\\(\"([a-z_]+)\"\\)");

    private static JsonObject english() throws IOException {
        return JsonParser.parseString(Files.readString(RESOURCES.resolve("assets/mcacrime/lang/en_us.json"),
                StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void everyLineOfEveryChapterHasEnglishText() throws IOException {
        JsonObject lang = english();
        List<String> missing = new ArrayList<>();
        for (GuideChapter chapter : GuideChapter.values()) {
            for (String key : chapter.contentKeys()) {
                if (!lang.has(key)) {
                    missing.add(chapter.id() + " -> " + key);
                }
            }
        }
        assertTrue(missing.isEmpty(), "guide lines with no en_us text: " + missing);
    }

    @Test
    void everyQuotedRuleIsLabelledAndSentByTheServer() throws IOException {
        JsonObject lang = english();
        String serverRules = Files.readString(dev.otectus.mcacrime.TestPaths.sources("dev", "otectus", "mcacrime", "network",
                "ServerRules.java"), StandardCharsets.UTF_8);
        List<String> problems = new ArrayList<>();
        for (GuideChapter chapter : GuideChapter.values()) {
            for (String rule : GuideText.rules(chapter)) {
                if (!lang.has(GuideText.ruleKey(rule))) {
                    problems.add(rule + " has no label");
                }
                if (!serverRules.contains("\"" + rule + "\"")) {
                    problems.add(rule + " is never sent by ServerRules");
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("; ", problems));
    }

    @Test
    void everyRecipeAndItemTheGuideNamesIsShipped() {
        List<String> missing = new ArrayList<>();
        for (GuideChapter chapter : GuideChapter.values()) {
            List<String> items = new ArrayList<>(List.of(chapter.icon()));
            for (GuideBlock block : chapter.blocks()) {
                if (block instanceof GuideBlock.Recipe recipe) {
                    String[] id = recipe.recipeId().split(":", 2);
                    if ("mcacrime".equals(id[0])
                            && !Files.exists(RESOURCES.resolve("data/mcacrime/recipe/" + id[1] + ".json"))) {
                        missing.add(chapter.id() + " recipe " + recipe.recipeId());
                    }
                } else if (block instanceof GuideBlock.Items list) {
                    items.addAll(list.itemIds());
                } else if (block instanceof GuideBlock.Diagram diagram) {
                    diagram.cells().forEach(cell -> items.add(cell.itemId()));
                }
            }
            for (String item : items) {
                String[] id = item.split(":", 2);
                if ("mcacrime".equals(id[0])
                        && !Files.exists(RESOURCES.resolve("assets/mcacrime/models/item/" + id[1] + ".json"))) {
                    missing.add(chapter.id() + " item " + item);
                }
            }
        }
        assertTrue(missing.isEmpty(), "named by the guide but not shipped: " + missing);
    }

    @Test
    void everySuggestedCommandIsRegistered() throws IOException {
        Set<String> literals = new HashSet<>();
        try (Stream<Path> files = Files.walk(COMMANDS)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher matcher = LITERAL.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    literals.add(matcher.group(1));
                }
            }
        }
        List<String> unknown = new ArrayList<>();
        for (GuideChapter chapter : GuideChapter.values()) {
            for (GuideBlock block : chapter.blocks()) {
                if (block instanceof GuideBlock.Command command) {
                    String[] words = command.command().trim().split("\\s+");
                    assertEquals("/crime", words[0], command.command() + " is not a /crime command");
                    for (int i = 1; i < words.length; i++) {
                        if (!words[i].startsWith("<") && !words[i].startsWith("[") && !literals.contains(words[i])) {
                            unknown.add(command.command() + " (" + words[i] + ")");
                        }
                    }
                }
            }
        }
        assertTrue(unknown.isEmpty(), "the guide suggests commands that are not registered: " + unknown);
    }

    @Test
    void everyChapterIsFoundByItsNameAndAliases() {
        Set<String> seen = new HashSet<>();
        for (GuideChapter chapter : GuideChapter.values()) {
            assertTrue(seen.add(chapter.id()), "two chapters share the id " + chapter.id());
            assertEquals(chapter, GuideChapter.byName(chapter.id()).orElseThrow());
            for (String alias : chapter.aliases()) {
                assertEquals(chapter, GuideChapter.byName(alias).orElseThrow(), alias + " finds another chapter");
            }
        }
    }

    @Test
    void theFieldGuideIsCraftableAndUnlocked() {
        assertTrue(Files.exists(RESOURCES.resolve("data/mcacrime/recipe/field_guide.json")));
        assertTrue(Files.exists(RESOURCES.resolve("assets/mcacrime/models/item/field_guide.json")));
    }
}
