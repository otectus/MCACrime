package dev.otectus.mcacrime.config;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.crime.type.CrimeTypeRegistry;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

/** Server owner overrides. Compile once per config or group change. Later entries win by field. */
public final class LawOverrides {
    private static final Set<String> FLAGS = Set.of("enabled", "mandatoryCustody", "settleable", "memory",
            "report", "guard", "warrant", "bounty", "relationship", "dialogue", "restitution");
    private static final Set<String> FACTORS = Set.of("fineMultiplier", "jailMultiplier",
            "unwitnessedKarmaFactor", "witnessedMultiplier");
    private static final Set<String> INCIDENTS = Set.of("none", "harm_villager", "kill_villager",
            "assault_guard", "kill_guard", "theft", "jailbreak", "kidnap", "mugging_murder");
    private LawOverrides() {}

    record Index(List<String> raw, Map<String, Set<String>> groups,
                 Map<String, Map<String, String>> values, List<String> errors) {}
    private static final Index EMPTY = new Index(List.of(), Map.of(), Map.of(), List.of());
    private static volatile Index index = EMPTY;

    private static Index current() {
        List<? extends String> entries;
        try {
            entries = McaCrimeConfig.COMMON.lawOverrides.get();
        } catch (IllegalStateException | NullPointerException notLoaded) {
            return EMPTY;
        }
        if (entries.isEmpty()) return EMPTY;
        var groups = CrimeTypeRegistry.groups();
        Index cached = index;
        if (groups == cached.groups && entries.equals(cached.raw)) return cached;
        return index = compile(entries, groups);
    }

    static Index compile(List<? extends String> entries, Map<String, Set<String>> groups) {
        var errors = new ArrayList<String>();
        Map<String, Map<String, String>> values = new HashMap<>();
        for (String row : entries) {
            String[] parts = row.strip().split("\\s+|=", -1);
            if (parts.length != 3 || !parts[0].matches("#?[a-z0-9_.-]+:[a-z0-9_./-]+")
                    || !valid(parts[1], parts[2])) {
                errors.add("Invalid lawOverrides entry '" + row + "'. Expected namespace:id field=value.");
                continue;
            }
            Set<String> targets = parts[0].startsWith("#") ? groups.get(parts[0].substring(1)) : Set.of(parts[0]);
            if (targets == null) {
                errors.add("Unresolved lawOverrides group " + parts[0]);
                continue;
            }
            for (String id : targets)
                values.computeIfAbsent(id, ignored -> new HashMap<>()).put(parts[1], parts[2]);
        }
        values.replaceAll((id, fields) -> Map.copyOf(fields));
        return new Index(List.copyOf(entries), groups, Map.copyOf(values), List.copyOf(errors));
    }

    public static boolean valid(String field, String value) {
        if (FLAGS.contains(field)) return value.equals("true") || value.equals("false");
        if (field.equals("incident")) return INCIDENTS.contains(value);
        if (!FACTORS.contains(field)) return false;
        try {
            double n = Double.parseDouble(value);
            return n >= 0 && n <= 100;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    public static Object revision() { return current(); }

    public static List<String> errors() { return current().errors; }

    public static String value(ResourceLocation id, String field) {
        if (id == null) return null;
        String owner = current().values.getOrDefault(id.toString(), Map.of()).get(field);
        if (owner != null) return owner;
        return CrimeTypeRegistry.get(id).map(type -> type.responses().get(field)).orElse(null);
    }

    public static boolean flag(ResourceLocation id, String field, boolean fallback) {
        String value = value(id, field);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    public static double number(ResourceLocation id, String field, double fallback) {
        String value = value(id, field);
        return value == null ? fallback : Double.parseDouble(value);
    }
}
