package dev.otectus.mcacrime.facility;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Datapack-driven settlement classification, provider mapping, exclusion and template override rules (0.9.7).
 */
public final class VillageJailRules {

    public record Rule(
            ResourceLocation ruleId,
            int priority,
            boolean exclude,
            boolean denyConstruction,
            String provider,
            String style,
            @Nullable String templateOverride,
            @Nullable String compactTemplateOverride,
            @Nullable SettlementRecord.ElevationMode elevationMode,
            int searchRadiusOverride,
            boolean singleGiantPieceBox,
            List<ResourceLocation> structureIds,
            List<ResourceLocation> structureTags,
            List<ResourceLocation> structureTypes,
            List<String> idPrefixes,
            List<ResourceLocation> excludeIds,
            List<ResourceLocation> excludeTags,
            List<ResourceLocation> excludeTypes,
            List<ResourceLocation> excludeDimensions) {

        public Rule(
                ResourceLocation ruleId,
                int priority,
                boolean exclude,
                String provider,
                String style,
                @Nullable String templateOverride,
                @Nullable String compactTemplateOverride,
                @Nullable SettlementRecord.ElevationMode elevationMode,
                int searchRadiusOverride,
                boolean singleGiantPieceBox,
                List<ResourceLocation> structureIds,
                List<ResourceLocation> structureTags,
                List<ResourceLocation> structureTypes,
                List<String> idPrefixes,
                List<ResourceLocation> excludeIds,
                List<ResourceLocation> excludeTags,
                List<ResourceLocation> excludeTypes,
                List<ResourceLocation> excludeDimensions) {
            this(ruleId, priority, exclude, false, provider, style, templateOverride, compactTemplateOverride,
                    elevationMode, searchRadiusOverride, singleGiantPieceBox, structureIds, structureTags,
                    structureTypes, idPrefixes, excludeIds, excludeTags, excludeTypes, excludeDimensions);
        }

        public boolean matches(ResourceLocation dim, ResourceLocation structId, @Nullable ResourceLocation typeId,
                               Set<ResourceLocation> memberTags) {
            if (excludeDimensions.contains(dim) || excludeIds.contains(structId)
                    || (typeId != null && excludeTypes.contains(typeId))) {
                return false;
            }
            for (ResourceLocation t : excludeTags) {
                if (memberTags.contains(t)) {
                    return false;
                }
            }
            if (structureIds.contains(structId)) {
                return true;
            }
            if (typeId != null && structureTypes.contains(typeId)) {
                return true;
            }
            for (ResourceLocation t : structureTags) {
                if (memberTags.contains(t)) {
                    return true;
                }
            }
            String full = structId.toString();
            for (String prefix : idPrefixes) {
                if (full.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }

    public record Resolution(
            boolean matched,
            boolean excluded,
            boolean denyConstruction,
            @Nullable ResourceLocation ruleId,
            String providerId,
            String styleId,
            @Nullable String templateOverride,
            @Nullable String compactTemplateOverride,
            SettlementRecord.ElevationMode elevationMode,
            int searchRadiusOverride,
            boolean singleGiantPieceBox) {

        public Resolution(
                boolean matched,
                boolean excluded,
                String providerId,
                String styleId,
                @Nullable String templateOverride,
                @Nullable String compactTemplateOverride,
                SettlementRecord.ElevationMode elevationMode,
                int searchRadiusOverride,
                boolean singleGiantPieceBox) {
            this(matched, excluded, false, null, providerId, styleId, templateOverride, compactTemplateOverride,
                    elevationMode, searchRadiusOverride, singleGiantPieceBox);
        }

        public static Resolution unmatched() {
            return new Resolution(false, false, false, null, "unknown", "auto", null, null,
                    SettlementRecord.ElevationMode.SURFACE, 0, false);
        }
    }

    private final List<Rule> rules;

    public VillageJailRules(List<Rule> rules) {
        List<Rule> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt(Rule::priority).reversed()
                .thenComparing(r -> r.ruleId().toString()));
        this.rules = List.copyOf(sorted);
    }

    public List<Rule> rules() {
        return rules;
    }

    public Resolution resolve(ResourceLocation dimension, ResourceLocation structureId,
                              @Nullable ResourceLocation structureTypeId, Set<ResourceLocation> memberTags,
                              @Nullable String localStyleHint, boolean abandonedHint) {
        Rule winner = null;
        for (Rule r : rules) {
            if (r.matches(dimension, structureId, structureTypeId, memberTags)) {
                winner = r;
                break;
            }
        }
        if (winner == null) {
            return Resolution.unmatched();
        }
        if (winner.exclude()) {
            return new Resolution(true, true, true, winner.ruleId(), winner.provider(), "none", null, null,
                    SettlementRecord.ElevationMode.SURFACE, 0, false);
        }
        String provider = winner.provider();
        String style = winner.style();
        if (style.isEmpty() || "auto".equalsIgnoreCase(style)) {
            style = inferStyleFromIds(dimension, structureId, localStyleHint);
        }
        SettlementRecord.ElevationMode elev = winner.elevationMode() != null
                ? winner.elevationMode()
                : inferElevationFromStyle(dimension, structureId, style);
        int radius = winner.searchRadiusOverride();
        // If local evidence indicates TONI's single-piece town even if matched by tag, ensure flag is active.
        boolean giantPiece = winner.singleGiantPieceBox()
                || (structureTypeId != null && "tonisvillages".equals(structureTypeId.getNamespace()));
        if (giantPiece && radius < 84) {
            radius = 84;
        }
        return new Resolution(true, false, winner.denyConstruction(), winner.ruleId(), provider, style,
                winner.templateOverride(), winner.compactTemplateOverride(), elev, radius, giantPiece);
    }

    public static String inferStyleFromIds(ResourceLocation dim, ResourceLocation structId,
                                           @Nullable String localStyleHint) {
        if (dim.getPath().contains("the_end")) {
            return "end";
        }
        String p = structId.getPath().toLowerCase(Locale.ROOT);
        String hint = localStyleHint == null ? "" : localStyleHint.toLowerCase(Locale.ROOT);
        String combined = p + " " + hint;
        if (combined.contains("desert") || combined.contains("badlands") || combined.contains("mesa")
                || combined.contains("oasis") || combined.contains("nilotic") || combined.contains("sand")) {
            return "desert";
        }
        if (combined.contains("savanna") || combined.contains("acacia") || combined.contains("kutcha")) {
            return "savanna";
        }
        if (combined.contains("snow") || combined.contains("christmas") || combined.contains("ice")
                || combined.contains("alpine") || combined.contains("glacial") || combined.contains("igloo")) {
            return "snowy";
        }
        if (combined.contains("taiga") || combined.contains("spruce") || combined.contains("cabin")
                || combined.contains("rustic") || combined.contains("swedish") || combined.contains("giant_taiga")) {
            return "taiga";
        }
        if (combined.contains("jungle") || combined.contains("bamboo")) {
            return "jungle";
        }
        if (combined.contains("swamp") || combined.contains("mangrove")) {
            return "swamp";
        }
        if (combined.contains("sakura") || combined.contains("cherry")) {
            return "cherry";
        }
        if (combined.contains("underground") || combined.contains("cave")) {
            return "cave";
        }
        if (combined.contains("sky") || combined.contains("airship")) {
            return "sky";
        }
        if (combined.contains("end") && !combined.contains("endless") && !combined.contains("legend")) {
            return "end";
        }
        if (combined.contains("plains") || combined.contains("meadow") || combined.contains("oak")) {
            return "plains";
        }
        return "plains";
    }

    public static SettlementRecord.ElevationMode inferElevationFromStyle(ResourceLocation dim,
                                                                       ResourceLocation structId, String style) {
        if (dim.getPath().contains("the_end") || "end".equals(style)) {
            return SettlementRecord.ElevationMode.END;
        }
        String p = structId.getPath().toLowerCase(Locale.ROOT);
        if ("sky".equals(style) || p.contains("skyvillage") || p.contains("airship")) {
            return SettlementRecord.ElevationMode.SKY;
        }
        if ("cave".equals(style) || p.contains("underground")) {
            return SettlementRecord.ElevationMode.CAVE;
        }
        if (p.contains("ocean") || p.contains("pirate") || p.contains("sunken") || p.contains("beach")
                || p.contains("spiral_tower_village_sea")) {
            return SettlementRecord.ElevationMode.WATERFRONT;
        }
        return SettlementRecord.ElevationMode.SURFACE;
    }

    public static List<Rule> parseJson(ResourceLocation fileId, JsonObject root) {
        List<Rule> out = new ArrayList<>();
        if (root.has("entries") && root.get("entries").isJsonArray()) {
            JsonArray arr = root.getAsJsonArray("entries");
            for (int i = 0; i < arr.size(); i++) {
                JsonElement el = arr.get(i);
                if (el.isJsonObject()) {
                    Rule r = parseSingle(ResourceLocation.fromNamespaceAndPath(fileId.getNamespace(),
                            fileId.getPath() + "/" + i), el.getAsJsonObject());
                    if (r != null) {
                        out.add(r);
                    }
                }
            }
        } else {
            Rule r = parseSingle(fileId, root);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    @Nullable
    private static Rule parseSingle(ResourceLocation id, JsonObject obj) {
        int priority = obj.has("priority") ? obj.get("priority").getAsInt() : 100;
        boolean exclude = obj.has("exclude") && obj.get("exclude").getAsBoolean();
        boolean denyConstruction = (obj.has("deny_construction") && obj.get("deny_construction").getAsBoolean())
                || (obj.has("allow_construction") && !obj.get("allow_construction").getAsBoolean());
        String provider = obj.has("provider") ? obj.get("provider").getAsString() : id.getNamespace();
        String style = obj.has("style") ? obj.get("style").getAsString() : "auto";
        String tpl = obj.has("template") && !obj.get("template").isJsonNull() ? obj.get("template").getAsString() : null;
        String ctpl = obj.has("compact_template") && !obj.get("compact_template").isJsonNull()
                ? obj.get("compact_template").getAsString()
                : null;
        SettlementRecord.ElevationMode elev = obj.has("elevation_mode") && !obj.get("elevation_mode").isJsonNull()
                ? SettlementRecord.ElevationMode.parse(obj.get("elevation_mode").getAsString())
                : null;
        int radius = obj.has("search_radius") ? Math.max(0, obj.get("search_radius").getAsInt()) : 0;
        boolean giantPiece = obj.has("single_giant_piece_box") && obj.get("single_giant_piece_box").getAsBoolean();

        List<ResourceLocation> ids = readRls(obj, "structure_ids", false);
        List<ResourceLocation> tags = readRls(obj, "structure_tags", true);
        List<ResourceLocation> types = readRls(obj, "structure_types", false);
        List<String> prefixes = readStrings(obj, "id_prefixes");
        List<ResourceLocation> exIds = readRls(obj, "exclude_ids", false);
        List<ResourceLocation> exTags = readRls(obj, "exclude_tags", true);
        List<ResourceLocation> exTypes = readRls(obj, "exclude_types", false);
        List<ResourceLocation> exDims = readRls(obj, "exclude_dimensions", false);

        if (ids.isEmpty() && tags.isEmpty() && types.isEmpty() && prefixes.isEmpty()) {
            return null;
        }
        return new Rule(id, priority, exclude, denyConstruction, provider, style, tpl, ctpl, elev, radius, giantPiece,
                ids, tags, types, prefixes, exIds, exTags, exTypes, exDims);
    }

    private static List<ResourceLocation> readRls(JsonObject obj, String key, boolean stripHash) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return List.of();
        }
        List<ResourceLocation> list = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray(key)) {
            if (!el.isJsonPrimitive()) continue;
            String s = el.getAsString().trim();
            if (stripHash && s.startsWith("#")) {
                s = s.substring(1);
            }
            ResourceLocation rl = ResourceLocation.tryParse(s);
            if (rl != null) {
                list.add(rl);
            }
        }
        return List.copyOf(list);
    }

    private static List<String> readStrings(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray(key)) {
            if (el.isJsonPrimitive()) {
                String s = el.getAsString().trim();
                if (!s.isEmpty()) {
                    list.add(s);
                }
            }
        }
        return List.copyOf(list);
    }
}
