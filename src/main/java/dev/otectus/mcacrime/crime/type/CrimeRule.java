package dev.otectus.mcacrime.crime.type;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Rules for an existing classification must explicitly name its base charge. */
record CrimeRule(String id, String trigger, ResourceLocation crime, int priority, boolean enabled,
                 int cooldownTicks, Set<String> bases, boolean suppress, boolean additional,
                 Boolean witnessed, CrimeRuleCondition condition, String selector, String explanation) {
    static final Set<String> ACTIONS = Set.of("mcacrime:block_break", "mcacrime:block_place", "mcacrime:item_use");
    static final Set<String> DOMAIN = Set.of("mcacrime:harm", "mcacrime:kill", "mcacrime:theft",
            "mcacrime:lock_tampering", "mcacrime:contraband", "mcacrime:kidnap", "mcacrime:mugging",
            "mcacrime:jailbreak", "mcacrime:extortion", "mcacrime:aiding_a_criminal");
    private static final Set<String> KEYS = Set.of("id", "trigger", "crime", "base", "priority", "enabled",
            "cooldownTicks", "conditions", "suppress", "additional", "witnessed");

    static CrimeRule parse(String id, JsonObject json, Map<String, Set<String>> groups) {
        for (String key : json.keySet()) if (!KEYS.contains(key))
            throw new IllegalArgumentException("Unknown rule field " + key + ". Expected " + KEYS);
        String trigger = required(json, "trigger");
        if (trigger.startsWith("mcacrime:") && !ACTIONS.contains(trigger) && !DOMAIN.contains(trigger))
            throw new IllegalArgumentException("Unsupported trigger " + trigger + ". Use your own namespace for external events.");
        boolean suppress = flag(json, "suppress", false);
        boolean additional = flag(json, "additional", false);
        ResourceLocation crime = suppress ? null : ResourceLocation.tryParse(required(json, "crime"));
        if (suppress && json.has("witnessed") && !DOMAIN.contains(trigger))
            throw new IllegalArgumentException("Standalone suppression lacks an awareness profile. Remove witnessed.");
        if (suppress && (additional || json.has("crime"))) throw new IllegalArgumentException("suppression cannot add a charge");
        Set<String> bases = Set.of();
        if (DOMAIN.contains(trigger)) {
            if (!json.has("base")) throw new IllegalArgumentException("Specify base crime ID or #group to replace");
            String base = json.get("base").getAsString();
            bases = base.startsWith("#") ? groups.get(base.substring(1)) : Set.of(required(json, "base"));
            if (bases == null) throw new IllegalArgumentException("Unknown base group " + base);
        } else if (json.has("base")) throw new IllegalArgumentException("No base charge for " + trigger);
        int cooldown = integer(json, "cooldownTicks");
        if (cooldown < 0 || cooldown > 72000) throw new IllegalArgumentException("cooldownTicks must be 0..72000");
        return new CrimeRule(id, trigger, crime, integer(json, "priority"), flag(json, "enabled", true),
                cooldown, Set.copyOf(bases), suppress, additional,
                json.has("witnessed") ? flag(json, "witnessed", false) : null,
                json.has("conditions") ? CrimeRuleCondition.parse(json.get("conditions"), 0, new int[]{128}, trigger)
                        : context -> true, CrimeRuleIndex.selector(json.getAsJsonObject("conditions")), json.toString());
    }

    String explain() { return id + " · priority " + priority + " · " + explanation; }

    private static int integer(JsonObject json, String key) {
        if (!json.has(key)) return 0;
        if (!json.getAsJsonPrimitive(key).isNumber()) throw new IllegalArgumentException(key + " must be integer");
        return json.get(key).getAsBigDecimal().intValueExact();
    }

    private static boolean flag(JsonObject json, String key, boolean fallback) {
        if (!json.has(key)) return fallback;
        if (!json.getAsJsonPrimitive(key).isBoolean()) throw new IllegalArgumentException(key + " must be boolean");
        return json.get(key).getAsBoolean();
    }

    private static String required(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).getAsString().matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
            throw new IllegalArgumentException(key + " requires namespace:path");
        return json.get(key).getAsString();
    }
}
