package dev.otectus.mcacrime.crime.type;

import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Index only necessary positive conditions. Disjunctions, negations and tags stay in the general bucket. */
final class CrimeRuleIndex {
    private static final Comparator<CrimeRule> ORDER = Comparator.comparingInt(CrimeRule::priority)
            .reversed().thenComparing(CrimeRule::id);
    private final Map<String, Map<String, List<CrimeRule>>> buckets = new HashMap<>();

    CrimeRuleIndex(Map<String, List<CrimeRule>> rules) {
        rules.forEach((trigger, entries) -> {
            var index = new HashMap<String, List<CrimeRule>>();
            for (var rule : entries) {
                if (!rule.enabled()) continue;
                if (!rule.bases().isEmpty() && rule.bases().size() <= 32) {
                    for (String base : rule.bases())
                        index.computeIfAbsent("base/" + base, k -> new ArrayList<>()).add(rule);
                } else index.computeIfAbsent(rule.selector(), k -> new ArrayList<>()).add(rule);
            }
            index.replaceAll((key, value) -> List.copyOf(value));
            buckets.put(trigger, Map.copyOf(index));
        });
    }

    static String selector(JsonObject node) {
        if (node == null) return "";
        for (String key : List.of("block", "item", "tool")) {
            if (node.has(key) && !node.get(key).getAsString().startsWith("#"))
                return (key.equals("block") ? "block/" : "item/") + node.get(key).getAsString();
        }
        if (node.has("all")) for (var child : node.getAsJsonArray("all")) {
            String mandatory = selector(child.getAsJsonObject());
            if (!mandatory.isEmpty()) return mandatory;
        }
        return "";
    }

    List<CrimeRule> candidates(String trigger, ResourceLocation base, CrimeRuleContext c) {
        var index = buckets.get(trigger);
        if (index == null) return List.of();
        var result = index.getOrDefault("", List.of());
        if (base != null) result = merge(result, index.get("base/" + base));
        if (c.block() != null) result = merge(result, index.get("block/" + BuiltInRegistries.BLOCK.getKey(c.block().getBlock())));
        if (c.item() != null) result = merge(result, index.get("item/" + BuiltInRegistries.ITEM.getKey(c.item().getItem())));
        return result;
    }

    private static List<CrimeRule> merge(List<CrimeRule> left, List<CrimeRule> right) {
        if (right == null) return left;
        if (left.isEmpty()) return right;
        var combined = new ArrayList<>(left);
        combined.addAll(right);
        combined.sort(ORDER);
        return combined;
    }
}
