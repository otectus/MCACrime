package dev.otectus.mcacrime;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ensures all shipped locale files stay complete and format-compatible with {@code en_us.json}.
 */
class LangParityTest {

    private static final Path LANG_DIR = Path.of("src", "main", "resources", "assets", "mcacrime", "lang");
    private static final Pattern FORMAT_SPEC = Pattern.compile("%(?:\\d+\\$)?[sdfx]");

    private static Map<String, String> load(String filename) throws IOException {
        JsonObject json = JsonParser.parseString(
                Files.readString(LANG_DIR.resolve(filename), StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, String> entries = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            entries.put(entry.getKey(), entry.getValue().getAsString());
        }
        return entries;
    }

    private static List<String> specifiers(String pattern) {
        List<String> specs = new ArrayList<>();
        Matcher matcher = FORMAT_SPEC.matcher(pattern);
        while (matcher.find()) {
            specs.add(matcher.group());
        }
        Collections.sort(specs);
        return specs;
    }

    @Test
    void spanishAndChineseMatchEnglishKeysAndFormatSpecifiers() throws IOException {
        Map<String, String> en = load("en_us.json");
        assertFalse(en.isEmpty(), "en_us.json must not be empty");

        for (String locale : List.of("es_es.json", "zh_cn.json")) {
            Map<String, String> other = load(locale);

            Set<String> missing = new LinkedHashSet<>(en.keySet());
            missing.removeAll(other.keySet());
            assertTrue(missing.isEmpty(), locale + " is missing keys: " + missing);

            Set<String> extra = new LinkedHashSet<>(other.keySet());
            extra.removeAll(en.keySet());
            assertTrue(extra.isEmpty(), locale + " has extra keys absent from en_us.json: " + extra);

            List<String> mismatches = new ArrayList<>();
            for (String key : en.keySet()) {
                List<String> expected = specifiers(en.get(key));
                List<String> actual = specifiers(other.get(key));
                if (!expected.equals(actual)) {
                    mismatches.add(key + " (en=" + expected + ", " + locale + "=" + actual + ")");
                }
            }
            assertEquals(List.of(), mismatches, locale + " has format specifier mismatches");
        }
    }
}
