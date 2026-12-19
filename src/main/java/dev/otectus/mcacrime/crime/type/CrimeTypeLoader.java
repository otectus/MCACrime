package dev.otectus.mcacrime.crime.type;

import com.google.gson.JsonParser;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.network.CrimeNetwork;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.io.IOException;
import java.util.*;

/** Compile a complete resource stack off-thread, then publish once on the reload executor. */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeTypeLoader extends SimplePreparableReloadListener<LawCompiler> {
    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(new CrimeTypeLoader());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        CrimeTypeRegistry.clear();
    }

    @Override
    protected LawCompiler prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<String, Integer> rank = new LinkedHashMap<>();
        manager.listPacks().forEachOrdered(pack -> rank.put(pack.packId(), rank.size()));
        List<LawCompiler.File> files = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (String folder : LawCompiler.FOLDERS) {
            String directory = "mcacrime/" + folder;
            manager.listResourceStacks(directory, path -> path.getPath().endsWith(".json")).forEach((path, stack) -> {
                String id = path.getNamespace() + ":" + path.getPath().substring(directory.length() + 1,
                        path.getPath().length() - 5);
                for (var resource : stack) {
                    String pack = resource.sourcePackId();
                    try (var reader = resource.openAsReader()) {
                        files.add(new LawCompiler.File(rank.getOrDefault(pack, -1), pack, folder, path.toString(),
                                id, JsonParser.parseReader(reader).getAsJsonObject()));
                    } catch (RuntimeException | IOException invalid) {
                        if (errors.size() < 100) errors.add(pack + " / " + path + " — expected JSON object. " + invalid);
                    }
                }
            });
        }
        var compiled = new LawCompiler(files);
        compiled.errors.addAll(errors);
        return compiled;
    }

    @Override
    protected void apply(LawCompiler law, ResourceManager manager, ProfilerFiller profiler) {
        if (!law.errors.isEmpty()) {
            CrimeTypeRegistry.reject(law.errors);
            law.errors.forEach(error -> McaCrime.LOGGER.error("Rejected law reload: {}", error));
            if (McaCrimeConfig.COMMON.strictJsonValidation.get()) throw new IllegalStateException(law.errors.get(0));
            return;
        }
        CrimeTypeRegistry.replaceSnapshot(law.types, law.groups, law.rules, List.of());
        McaCrime.LOGGER.info("Loaded {} crime types, {} groups and {} rules.", law.types.size(),
                law.groups.size(), CrimeTypeRegistry.rules().size());
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.getPlayerList() != null) {
            dev.otectus.mcacrime.ledger.CapitalPolicy.current().warnings().forEach(line -> McaCrime.LOGGER.warn("{}", line));
            CrimeNetwork.broadcastServerRules(server);
        }
    }
}
