package dev.otectus.mcacrime.config;

import com.electronwill.nightconfig.toml.TomlParser;
import dev.otectus.mcacrime.McaCrime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

/** Run before either loader corrects missing COMMON keys. Preserve unrelated TOML and comments. */
public final class CapitalMigration {
    private static final String PREFIX = "sentencing.capitalPunishment.";
    private static final Pattern HEADER = Pattern.compile(
            "(?m)^[ \\t]*\\[\\s*sentencing\\s*\\.\\s*capitalPunishment\\s*][^\\r\\n]*");
    private CapitalMigration() {}

    public static void beforeRegistration(Path file) {
        if (!Files.isRegularFile(file)) return;
        try {
            String original = Files.readString(file);
            String updated = migrate(original);
            if (updated.equals(original)) return;
            Path temp = Files.createTempFile(file.getParent(), "mcacrime-law", ".toml");
            try {
                Files.writeString(temp, updated);
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
            McaCrime.LOGGER.warn("Migrated {} to lawVersion 1. {} Heat remains opt-in.", file,
                    updated.contains("crimeWhitelist = []") ? "Legacy opt-out preserved with an empty whitelist."
                            : "Eligibility expands from guard killing to all four murder charges.");
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Cannot safely migrate capital settings in " + file
                    + ". Check TOML and set crimeWhitelist explicitly.", failure);
        }
    }

    static String migrate(String text) {
        var config = new TomlParser().parse(text);
        if (config.contains(PREFIX + "lawVersion") || config.contains(PREFIX + "crimeWhitelist")
                || config.contains(PREFIX + "crimeBlacklist") || !config.contains(PREFIX + "guardKillingIsCapital"))
            return text;
        var header = HEADER.matcher(text);
        if (!header.find()) throw new IllegalArgumentException("Expected [sentencing.capitalPunishment]");
        boolean expand = Boolean.TRUE.equals(config.get(PREFIX + "guardKillingIsCapital"));
        String insert = "\nlawVersion = 1\ncrimeWhitelist = " + (expand
                ? "[\"mcacrime:kill_villager\", \"mcacrime:kill_guard\", \"mcacrime:mugging_murder\", \"mcacrime:murder_player\"]"
                : "[]");
        String result = text.substring(0, header.end()) + insert + text.substring(header.end());
        if (!new TomlParser().parse(result).contains(PREFIX + "crimeWhitelist"))
            throw new IllegalArgumentException("Verify capital settings table");
        return result;
    }
}
