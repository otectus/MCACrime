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

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Loads datapack {@code data/<ns>/mcacrime/village_rules/*.json} cleanly with safe fallback on malformed entries (0.9.7).
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class VillageJailRulesLoader extends SimpleJsonResourceReloadListener {

    private static final Gson GSON = new GsonBuilder().create();
    private static final String FOLDER = "mcacrime/village_rules";
    private static final List<String> BUILTIN_PATHS = List.of(
            "vanilla_and_shared", "overhauls", "special_villages"
    );

    private static volatile VillageJailRules active = new VillageJailRules(List.of());

    public VillageJailRulesLoader() {
        super(GSON, FOLDER);
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new VillageJailRulesLoader());
    }

    public static VillageJailRules active() {
        if (active.rules().isEmpty()) {
            loadBuiltinFallback();
        }
        return active;
    }

    public static synchronized void loadBuiltinFallback() {
        List<VillageJailRules.Rule> parsed = new ArrayList<>();
        for (String name : BUILTIN_PATHS) {
            String cp = "/data/mcacrime/mcacrime/village_rules/" + name + ".json";
            try (InputStream in = VillageJailRulesLoader.class.getResourceAsStream(cp)) {
                if (in == null) continue;
                String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                parsed.addAll(VillageJailRules.parseJson(
                        ResourceLocation.fromNamespaceAndPath(McaCrime.MOD_ID, name),
                        JsonParser.parseString(json).getAsJsonObject()));
            } catch (Exception ex) {
                McaCrime.LOGGER.warn("Failed reading builtin village rules {}: {}", cp, ex.getMessage());
            }
        }
        if (!parsed.isEmpty()) {
            active = new VillageJailRules(parsed);
        }
    }

    static void setActiveForTests(VillageJailRules rules) {
        active = rules == null ? new VillageJailRules(List.of()) : rules;
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> objects, ResourceManager resourceManager,
                         ProfilerFiller profiler) {
        List<VillageJailRules.Rule> parsed = new ArrayList<>();
        int errors = 0;
        for (Map.Entry<ResourceLocation, JsonElement> entry : objects.entrySet()) {
            try {
                if (entry.getValue() != null && entry.getValue().isJsonObject()) {
                    List<VillageJailRules.Rule> rules = VillageJailRules.parseJson(
                            entry.getKey(), entry.getValue().getAsJsonObject());
                    if (rules.isEmpty()) {
                        errors++;
                        McaCrime.LOGGER.warn("Ignoring empty village jail rule file {}", entry.getKey());
                    } else {
                        parsed.addAll(rules);
                    }
                } else {
                    errors++;
                    McaCrime.LOGGER.warn("Ignoring non-object village jail rule {}", entry.getKey());
                }
            } catch (Exception ex) {
                errors++;
                McaCrime.LOGGER.warn("Invalid village jail rule {}: {}", entry.getKey(), ex.getMessage());
            }
        }
        if (!parsed.isEmpty() || active.rules().isEmpty()) {
            active = new VillageJailRules(parsed);
        }
        McaCrime.LOGGER.info("MCA: Crime loaded {} village jail rule(s) with {} warning(s).",
                parsed.size(), errors);
    }
}
