package dev.otectus.mcacrime;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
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
 * Ensures all shipped locale files ({@code en_us.json}, {@code es_es.json}, {@code zh_cn.json}, {@code pt_br.json})
 * are valid strict UTF-8 without duplicate keys, blank values, missing/stale keys, or placeholder mismatches.
 */
class LangParityTest {

    private static final Path LANG_DIR = Path.of(System.getProperty("mcacrime.projectRoot", "."))
            .resolve("src/main/resources/assets/mcacrime/lang");
    private static final Pattern FORMAT_SPEC = Pattern.compile("%(?:\\d+\\$)?[sdfx]");

    private static String readStrictUtf8(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        try {
            String decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            assertFalse(decoded.contains("\uFFFD"), path.getFileName() + " contains UTF-8 replacement character");
            return decoded;
        } catch (CharacterCodingException ex) {
            throw new AssertionError(path.getFileName() + " is not valid UTF-8", ex);
        }
    }

    private static Map<String, String> loadWithDuplicateCheck(String filename) throws IOException {
        String raw = readStrictUtf8(LANG_DIR.resolve(filename));
        List<String> duplicates = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try (JsonReader reader = new JsonReader(new StringReader(raw))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) {
                    duplicates.add(name);
                }
                assertEquals(JsonToken.STRING, reader.peek(), filename + " key " + name + " must map to a string");
                reader.nextString();
            }
            reader.endObject();
        }
        assertEquals(List.of(), duplicates, filename + " has duplicate JSON keys before parsing");

        JsonObject json = JsonParser.parseString(raw).getAsJsonObject();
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
    void allLocalesMatchEnglishKeysUtf8DuplicatesBlanksAndFormatSpecifiers() throws IOException {
        Map<String, String> en = loadWithDuplicateCheck("en_us.json");
        assertFalse(en.isEmpty(), "en_us.json must not be empty");
        assertTrue(en.size() >= 2700, "Expected >= 2700 keys in 1.0.1 en_us.json, found " + en.size());

        for (String locale : List.of("es_es.json", "zh_cn.json", "pt_br.json")) {
            Map<String, String> other = loadWithDuplicateCheck(locale);

            Set<String> missing = new LinkedHashSet<>(en.keySet());
            missing.removeAll(other.keySet());
            assertTrue(missing.isEmpty(), locale + " is missing keys: " + missing);

            Set<String> extra = new LinkedHashSet<>(other.keySet());
            extra.removeAll(en.keySet());
            assertTrue(extra.isEmpty(), locale + " has extra keys absent from en_us.json: " + extra);

            List<String> blankValues = new ArrayList<>();
            List<String> mismatches = new ArrayList<>();
            for (String key : en.keySet()) {
                String enVal = en.get(key);
                String locVal = other.get(key);
                if (!enVal.isBlank() && locVal.isBlank()) {
                    blankValues.add(key);
                }
                List<String> expected = specifiers(enVal);
                List<String> actual = specifiers(locVal);
                if (!expected.equals(actual)) {
                    mismatches.add(key + " (en=" + expected + ", " + locale + "=" + actual + ")");
                }
            }
            assertEquals(List.of(), blankValues, locale + " has blank translations");
            assertEquals(List.of(), mismatches, locale + " has format specifier mismatches");
        }
    }
}
