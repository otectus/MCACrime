package dev.otectus.mcacrime.evidence;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** The evidence retention sweep (0.8.0 review I1): every five minutes, never touching a case. */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class EvidenceEvents {

    static final int SWEEP_INTERVAL_TICKS = 6_000;

    private EvidenceEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.getTickCount() % SWEEP_INTERVAL_TICKS == 0) {
            EvidenceService.prune(server);
        }
    }
}
