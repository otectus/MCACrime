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

    public static List<ResourceLocation> builtinTemplateIds() {
        List<ResourceLocation> ids = new ArrayList<>(BUILTIN_PATHS.size());
        for (String path : BUILTIN_PATHS) {
            ids.add(ResourceLocation.fromNamespaceAndPath(McaCrime.MOD_ID, path));
        }
        return Collections.unmodifiableList(ids);
    }

    public static boolean isBuiltInTemplateId(@Nullable ResourceLocation id) {
        return id != null && McaCrime.MOD_ID.equals(id.getNamespace()) && BUILTIN_PATHS.contains(id.getPath());
    }

    private static volatile Map<ResourceLocation, JailTemplate> templates = Collections.emptyMap();
    private static volatile long generation = 1L;

    public JailTemplateLoader() {
        super(GSON, FOLDER);
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new JailTemplateLoader());
    }

    public static long generation() {
        return generation;
    }

    public static Map<ResourceLocation, JailTemplate> all() {
        if (templates.isEmpty()) {
            loadBuiltinFallback();
        }
        return templates;
    }

    /**
     * Selects ordered candidate templates compatible with {@code mode}: explicit overrides (when compatible with
     * {@code mode}), style-matched templates in {@code mode}, then safe mode-compatible fallbacks. Never silently
     * crosses incompatible special elevation modes (SKY, END, CAVE, WATERFRONT) into a generic surface template.
     */
    public static List<JailTemplate> selectTemplates(String style, SettlementRecord.ElevationMode mode,
                                                     @Nullable String overrideStandard,
                                                     @Nullable String overrideCompact) {
        Map<ResourceLocation, JailTemplate> map = all();
        List<JailTemplate> out = new ArrayList<>();
        addByIdIfCompatible(map, out, overrideStandard, mode);
        addByIdIfCompatible(map, out, overrideCompact, mode);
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
            return out;
        }
        // SURFACE settlements: matching style (standard then compact), then remaining surface plains fallback
        for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
            for (JailTemplate tpl : map.values()) {
                if (tpl.elevationMode() == SettlementRecord.ElevationMode.SURFACE
                        && tpl.style().equalsIgnoreCase(style) && tpl.size() == size && !out.contains(tpl)) {
                    out.add(tpl);
                }
            }
        }
        for (JailTemplate.Size size : new JailTemplate.Size[] { JailTemplate.Size.STANDARD, JailTemplate.Size.COMPACT }) {
            for (JailTemplate tpl : map.values()) {
                if (tpl.elevationMode() == SettlementRecord.ElevationMode.SURFACE
                        && "plains".equals(tpl.style()) && tpl.size() == size && !out.contains(tpl)) {
                    out.add(tpl);
                }
            }
        }
        return out;
    }

    private static void addByIdIfCompatible(Map<ResourceLocation, JailTemplate> map, List<JailTemplate> out,
                                            @Nullable String rawId, SettlementRecord.ElevationMode mode) {
        if (rawId == null || rawId.isEmpty()) return;
        ResourceLocation rl = ResourceLocation.tryParse(rawId);
        if (rl != null && map.containsKey(rl)) {
            JailTemplate tpl = map.get(rl);
            if (tpl.elevationMode() == mode && !out.contains(tpl)) {
                out.add(tpl);
            }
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
            generation++;
            JailSiteFinder.clearRuntimeCaches();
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
                List<String> errs = JailTemplateValidator.validate(tpl);
                if (errs.isEmpty()) {
                    loaded.put(id, tpl);
                } else {
                    McaCrime.LOGGER.warn("Builtin template {} failed validation: {}", id, String.join("; ", errs));
                }
            } catch (Exception ex) {
                McaCrime.LOGGER.warn("Failed reading builtin template {}: {}", cp, ex.getMessage());
            }
        }
        if (!loaded.isEmpty()) {
            templates = Collections.unmodifiableMap(loaded);
            generation++;
            JailSiteFinder.clearRuntimeCaches();
        }
    }
}
