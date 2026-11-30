package dev.otectus.mcacrime;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The README's count of built-in crimes is the number of crime files that ship (0.8.0 review R13: it said fourteen
 * while fifteen shipped). Counted from the resources, never from a constant.
 */
class ReadmeCrimeCountTest {

    private static final List<String> WORDS = List.of("zero", "one", "two", "three", "four", "five", "six", "seven",
            "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen", "twenty");

    @Test
    void theReadmeCountsTheCrimesThatShip() throws IOException {
        long shipped;
        try (Stream<Path> files = Files.list(Path.of("src", "main", "resources", "data", "mcacrime", "mcacrime",
                "crimes"))) {
            shipped = files.filter(file -> file.toString().endsWith(".json")).count();
        }
        String readme = Files.readString(Path.of("README.md"), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("(?i)\\*\\*Crimes are data\\.\\*\\* (\\w+) ship as JSON").matcher(readme);
        assertTrue(matcher.find(), "the README no longer says how many crimes ship");
        assertEquals(shipped, WORDS.indexOf(matcher.group(1).toLowerCase(java.util.Locale.ROOT)),
                "the README says " + matcher.group(1) + " crimes ship; " + shipped + " do");
        Matcher table = Pattern.compile("the (\\w+) built-in crimes").matcher(readme);
        while (table.find()) {
            assertEquals(shipped, WORDS.indexOf(table.group(1).toLowerCase(java.util.Locale.ROOT)), table.group());
        }
    }
}
