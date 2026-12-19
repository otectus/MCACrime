package dev.otectus.mcacrime.crime.type;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.otectus.mcacrime.config.LawOverrides;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

/** Pure compilation of a resource stack, in ascending pack priority. Nothing is published here. */
final class LawCompiler {
    static final List<String> FOLDERS = List.of("crimes", "crime_rules", "crime_groups", "consequence_profiles");
    private static final Set<String> CONSEQUENCES = Set.of("fineMultiplier", "jailMultiplier", "mandatoryCustody",
            "settleable", "responses", "witnessedMultiplier");
    private static final Set<String> DEFINITION = Set.of("id", "karmaDelta", "heatDelta", "witnessedMultiplier",
            "victimTag", "awareness", "enabled", "translationKey", "display", "description", "groups", "profile",
            "responses", "fineMultiplier", "jailMultiplier", "mandatoryCustody", "settleable");

    record File(int rank, String pack, String folder, String path, String name, JsonObject json) {
        String label() { return pack + " / " + path; }
        String id() { return json.has("id") ? identifier(json.get("id").getAsString()) : name; }
    }

    final Map<ResourceLocation, CrimeType> types = new LinkedHashMap<>();
    final Map<String, Set<String>> groups = new LinkedHashMap<>();
    final Map<String, List<CrimeRule>> rules = new LinkedHashMap<>();
    final List<String> errors = new ArrayList<>();
    private final Map<String, Set<String>> members = new LinkedHashMap<>();
    private final Map<String, File> definitions = new LinkedHashMap<>(), profiles = new LinkedHashMap<>(),
            bindings = new LinkedHashMap<>(), sources = new LinkedHashMap<>();

    LawCompiler(List<File> input) {
        input.stream().sorted(Comparator.comparingInt(File::rank).thenComparing(File::path)).forEach(file ->
                check(file, () -> {
                    switch (file.folder) {
                        case "crimes" -> select(definitions, file);
                        case "crime_rules" -> select(bindings, file);
                        case "consequence_profiles" -> select(profiles, file);
                        case "crime_groups" -> group(file);
                        default -> throw new IllegalArgumentException("Unsupported resource folder");
                    }
                }));
        profiles.values().forEach(file -> check(file, () -> {
            fields(file.json, CONSEQUENCES);
            validateConsequences(file.json.deepCopy());
        }));
        definitions.values().forEach(file -> check(file, () -> {
            CrimeType type = decode(file.json.deepCopy());
            types.put(type.id(), type);
            for (String id : type.groups()) {
                members.computeIfAbsent(identifier(id), key -> new LinkedHashSet<>()).add(type.id().toString());
                sources.putIfAbsent(id, file);
            }
        }));
        members.keySet().forEach(id -> check(sources.get(id), () -> resolve(id, new LinkedHashSet<>())));
        bindings.values().forEach(file -> check(file, () -> {
            CrimeRule rule = CrimeRule.parse(file.id(), file.json, groups);
            rule.bases().forEach(this::requireCrime);
            if (rule.crime() != null) {
                requireCrime(rule.crime().toString());
                if (dev.otectus.mcacrime.ledger.CapitalPolicy.MURDERS.contains(rule.crime().toString())
                        && (!rule.trigger().equals("mcacrime:kill") || rule.additional()
                        || !rule.bases().equals(Set.of(rule.crime().toString()))))
                    throw new IllegalArgumentException("A built-in murder charge requires its own confirmed kill classification");
            }
            rules.computeIfAbsent(rule.trigger(), k -> new ArrayList<>()).add(rule);
        }));
        rules.values().forEach(list -> list.sort(Comparator.comparingInt(CrimeRule::priority).reversed()
                .thenComparing(CrimeRule::id)));
    }

    private void check(File file, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException invalid) {
            if (errors.size() < 100) errors.add(file.label() + " — " + invalid.getMessage());
        }
    }

    private static void select(Map<String, File> entries, File file) {
        String id = file.id();
        File old = entries.put(id, file);
        if (old != null && old.rank == file.rank)
            throw new IllegalArgumentException("duplicate id " + id + " also in " + old.label()
                    + ". Remove one definition or move it to a higher pack.");
    }

    private void group(File file) {
        JsonObject json = file.json;
        fields(json, Set.of("id", "members", "replace"));
        String id = file.id();
        File previous = sources.put(id, file);
        if (previous != null && previous.rank() == file.rank())
            throw new IllegalArgumentException("Duplicate group " + id + " also defined in " + previous.label());
        Set<String> result = members.computeIfAbsent(id, key -> new LinkedHashSet<>());
        if (json.has("replace") && bool(json, "replace")) result.clear();
        if (!json.has("members") || !json.get("members").isJsonArray())
            throw new IllegalArgumentException("members must be an array of crime IDs or #groups");
        for (JsonElement item : json.getAsJsonArray("members")) result.add(item.getAsString());
    }

    private Set<String> resolve(String id, Set<String> path) {
        if (groups.containsKey(id)) return groups.get(id);
        if (path.size() >= 32 || !path.add(id))
            throw new IllegalArgumentException("cyclic or deep group " + path + " -> " + id);
        if (!members.containsKey(id)) throw new IllegalArgumentException("unknown nested group #" + id);
        Set<String> out = new LinkedHashSet<>();
        for (String entry : members.get(id)) {
            if (entry.startsWith("#")) out.addAll(resolve(identifier(entry.substring(1)), path));
            else {
                requireCrime(entry);
                out.add(entry);
            }
        }
        path.remove(id);
        groups.put(id, Set.copyOf(out));
        return groups.get(id);
    }

    private void requireCrime(String id) {
        ResourceLocation key = ResourceLocation.tryParse(identifier(id));
        if (!types.containsKey(key) && BuiltinCrimeTypes.get(key).isEmpty())
            throw new IllegalArgumentException("unknown crime " + id + ". Supply its definition or remove this reference.");
    }

    private CrimeType decode(JsonObject json) {
        fields(json, DEFINITION);
        if (!json.has("id")) throw new IllegalArgumentException("missing id (namespace:path)");
        identifier(json.get("id").getAsString());
        if (json.has("profile")) {
            String key = identifier(json.remove("profile").getAsString());
            File profile = profiles.get(key);
            if (profile == null) throw new IllegalArgumentException("unknown profile " + key);
            profile.json.entrySet().forEach(e -> {
                if (!json.has(e.getKey())) json.add(e.getKey(), e.getValue().deepCopy());
            });
        }
        for (String key : List.of("heatDelta", "karmaDelta")) {
            if (!json.has(key) || !json.getAsJsonPrimitive(key).isNumber())
                throw new IllegalArgumentException(key + " must be an integer");
            long value;
            try {
                value = json.get(key).getAsBigDecimal().longValueExact();
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException(key + " outside signed 64-bit integer range");
            }
            if (value < 0 && key.equals("heatDelta")) throw new IllegalArgumentException("heatDelta must be nonnegative");
        }
        if (json.has("display") && json.get("display").isJsonObject()) {
            JsonObject display = json.remove("display").getAsJsonObject();
            fields(display, Set.of("translationKey", "fallback"));
            if (display.has("translationKey")) json.add("translationKey", display.get("translationKey"));
            if (display.has("fallback")) json.add("display", display.get("fallback"));
        }
        for (String key : List.of("display", "description", "translationKey", "victimTag")) {
            if (!json.has(key)) continue;
            var value = json.getAsJsonPrimitive(key);
            String text = value.getAsString();
            if (!value.isString() || text.length() > (key.equals("description") ? 256 : 128)
                    || text.codePoints().anyMatch(c -> c == 167 || Character.isISOControl(c)
                            || Character.getType(c) == Character.FORMAT))
                throw new IllegalArgumentException(key + " must be short, plain text");
            if (key.equals("translationKey") && !text.matches("crime\\.[a-z0-9_./-]+"))
                throw new IllegalArgumentException("translationKey must start with crime.");
        }
        if (json.has("awareness")) {
            var awareness = json.getAsJsonObject("awareness");
            fields(awareness, Set.of("visualRadius", "soundRadius", "severity", "violent", "memoryDays"));
            if (awareness.has("violent")) bool(awareness, "violent");
            if (awareness.has("memoryDays")) awareness.get("memoryDays").getAsBigDecimal().intValueExact();
        }
        if (json.has("groups")) {
            for (var group : json.getAsJsonArray("groups")) identifier(group.getAsString());
        }
        if (json.has("enabled")) bool(json, "enabled");
        validateConsequences(json);
        var parsed = CrimeType.CODEC.parse(JsonOps.INSTANCE, json);
        return parsed.result().orElseThrow(() -> new IllegalArgumentException("Invalid crime fields " + parsed.error()));
    }

    private static void validateConsequences(JsonObject json) {
        for (String flag : List.of("mandatoryCustody", "settleable")) if (json.has(flag)) bool(json, flag);
        for (String key : List.of("witnessedMultiplier", "fineMultiplier", "jailMultiplier")) {
            if (json.has(key) && (!json.getAsJsonPrimitive(key).isNumber()
                    || !LawOverrides.valid(key, json.get(key).getAsString())))
                throw new IllegalArgumentException(key + " must be a number in 0..100");
        }
        if (json.has("responses")) {
            JsonObject normalized = new JsonObject();
            for (var entry : json.getAsJsonObject("responses").entrySet()) {
                String field = entry.getKey();
                String value = entry.getValue().getAsString();
                if (DEFINITION.contains(field) || !LawOverrides.valid(field, value))
                    throw new IllegalArgumentException("Invalid responses." + field + " = " + value);
                normalized.addProperty(field, value);
            }
            json.add("responses", normalized);
        }
    }

    private static boolean bool(JsonObject json, String key) {
        if (!json.getAsJsonPrimitive(key).isBoolean()) throw new IllegalArgumentException(key + " must be boolean");
        return json.get(key).getAsBoolean();
    }

    private static String identifier(String id) {
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Expected namespace:path, got " + id);
        return id;
    }

    private static void fields(JsonObject json, Set<String> allowed) {
        for (String key : json.keySet()) if (!allowed.contains(key))
            throw new IllegalArgumentException("Unknown field '" + key + "'. Expected " + allowed);
    }
}
