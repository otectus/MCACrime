package dev.otectus.mcacrime.facility;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.otectus.mcacrime.McaCrime;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads editable village jail templates from {@code data/<ns>/mcacrime/jail_templates/*.json} with schema and
 * multi-rotation validation plus classpath fallback for headless unit tests (0.9.7).
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class JailTemplateLoader extends SimpleJsonResourceReloadListener {

    private static final Gson GSON = new GsonBuilder().create();
    private static final String FOLDER = "mcacrime/jail_templates";
    private static final List<String> BUILTIN_PATHS = List.of(
            "plains_watchhouse", "plains_compact",
            "desert_gatehouse", "desert_compact",
            "savanna_veranda", "savanna_compact",
            "taiga_gable", "taiga_compact",
            "snowy_lodge", "snowy_compact",
            "jungle_stilts", "swamp_boardwalk",
            "cherry_watchhouse", "cave_bastion",
            "sky_watchplatform", "end_watchtower"
    );

    private static volatile Map<ResourceLocation, JailTemplate> templates = Collections.emptyMap();

    public JailTemplateLoader() {
        super(GSON, FOLDER);
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new JailTemplateLoader());
    }

    public static Map<ResourceLocation, JailTemplate> all() {
        if (templates.isEmpty()) {
            loadBuiltinFallback();
        }
        return templates;
    }

    /** Selects ordered candidate templates: explicit overrides first, elevation-matched modes when non-surface, then style & plains fallback. */
    public static List<JailTemplate> selectTemplates(String style, SettlementRecord.ElevationMode mode,
                                                     @Nullable String overrideStandard,
                                                     @Nullable String overrideCompact) {
        Map<ResourceLocation, JailTemplate> map = all();
        List<JailTemplate> out = new ArrayList<>();
        addById(map, out, overrideStandard);
        addById(map, out, overrideCompact);
        // For non-surface settlements (WATERFRONT, SKY, CAVE, END), prioritize templates built for that elevation mode first.
        if (mode != SettlementRecord.ElevationMode.SURFACE) {
            for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
                for (JailTemplate tpl : map.values()) {
                    if (tpl.elevationMode() == mode && tpl.style().equalsIgnoreCase(style)
                            && tpl.size() == size && !out.contains(tpl)) {
                        out.add(tpl);
                    }
                }
            }
            for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
                for (JailTemplate tpl : map.values()) {
                    if (tpl.elevationMode() == mode && tpl.size() == size && !out.contains(tpl)) {
                        out.add(tpl);
                    }
                }
            }
        }
        // Matching style (standard then compact)
        for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
            for (JailTemplate tpl : map.values()) {
                if (tpl.style().equalsIgnoreCase(style) && tpl.size() == size && !out.contains(tpl)) {
                    out.add(tpl);
                }
            }
        }
        // Remaining matching elevation mode fallback
        for (JailTemplate tpl : map.values()) {
            if (tpl.elevationMode() == mode && !out.contains(tpl)) {
                out.add(tpl);
            }
        }
        // Plains standard & compact universal safe fallback
        for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
            for (JailTemplate tpl : map.values()) {
                if ("plains".equals(tpl.style()) && tpl.size() == size && !out.contains(tpl)) {
                    out.add(tpl);
                }
            }
        }
        return out;
    }

    private static void addById(Map<ResourceLocation, JailTemplate> map, List<JailTemplate> out, @Nullable String rawId) {
        if (rawId == null || rawId.isEmpty()) return;
        ResourceLocation rl = ResourceLocation.tryParse(rawId);
        if (rl != null && map.containsKey(rl) && !out.contains(map.get(rl))) {
            out.add(map.get(rl));
        }
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> objects, ResourceManager resourceManager,
                         ProfilerFiller profiler) {
        Map<ResourceLocation, JailTemplate> loaded = new LinkedHashMap<>();
        int invalid = 0;
        for (Map.Entry<ResourceLocation, JsonElement> entry : objects.entrySet()) {
            try {
                if (entry.getValue() != null && entry.getValue().isJsonObject()) {
                    JailTemplate tpl = JailTemplate.parseJson(entry.getKey(), entry.getValue().getAsJsonObject());
                    List<String> errs = JailTemplateValidator.validate(tpl);
                    if (errs.isEmpty()) {
                        loaded.put(entry.getKey(), tpl);
                    } else {
                        invalid++;
                        McaCrime.LOGGER.warn("Rejected jail template {}: {}", entry.getKey(), String.join("; ", errs));
                    }
                }
            } catch (Exception ex) {
                invalid++;
                McaCrime.LOGGER.warn("Invalid jail template {}: {}", entry.getKey(), ex.getMessage());
            }
        }
        if (loaded.isEmpty()) {
            loadBuiltinFallback();
        } else {
            templates = Collections.unmodifiableMap(loaded);
        }
        McaCrime.LOGGER.info("MCA: Crime loaded {} jail template(s) with {} invalid.", templates.size(), invalid);
    }

    public static synchronized void loadBuiltinFallback() {
        Map<ResourceLocation, JailTemplate> loaded = new LinkedHashMap<>();
        for (String name : BUILTIN_PATHS) {
            String cp = "/data/mcacrime/mcacrime/jail_templates/" + name + ".json";
            try (InputStream in = JailTemplateLoader.class.getResourceAsStream(cp)) {
                if (in == null) continue;
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(McaCrime.MOD_ID, name);
                JailTemplate tpl = JailTemplate.parseJson(id, JsonParser.parseString(json).getAsJsonObject());
                if (JailTemplateValidator.validate(tpl).isEmpty()) {
                    loaded.put(id, tpl);
                }
            } catch (Exception ex) {
                McaCrime.LOGGER.warn("Failed reading builtin template {}: {}", cp, ex.getMessage());
            }
        }
        if (!loaded.isEmpty()) {
            templates = Collections.unmodifiableMap(loaded);
        }
    }
}
