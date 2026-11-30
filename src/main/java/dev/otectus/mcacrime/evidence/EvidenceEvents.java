package dev.otectus.mcacrime.evidence;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;

/** The evidence retention sweep (0.8.0 review I1): every five minutes, never touching a case. */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class EvidenceEvents {

    static final int SWEEP_INTERVAL_TICKS = 6_000;

    private EvidenceEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.getTickCount() % SWEEP_INTERVAL_TICKS == 0) {
            EvidenceService.prune(server);
        }
    }
}
