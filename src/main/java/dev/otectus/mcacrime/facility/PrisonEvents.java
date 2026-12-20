package dev.otectus.mcacrime.facility;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * One notification after any successful change to a jail registration: retirement, restoration, deletion, priority,
 * draining, rescans, cells, staff or local rules. Screens and caches subscribe here to refresh instead of polling.
 *
 * <p>Fired on the server thread, after the store accepted the change. A listener that throws is logged and skipped;
 * it never undoes the change or stops the other listeners. Independent of {@code PrisonManagement} on purpose.
 */
public final class PrisonEvents {
    private PrisonEvents() {}

    private static final Logger LOGGER = LoggerFactory.getLogger("mcacrime/prison-events");
    private static final List<BiConsumer<MinecraftServer, UUID>> listeners = new CopyOnWriteArrayList<>();

    /** Registers a listener for the life of the JVM. Registering the same instance twice is ignored. */
    public static void subscribe(BiConsumer<MinecraftServer, UUID> listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public static void unsubscribe(BiConsumer<MinecraftServer, UUID> listener) {
        listeners.remove(listener);
    }

    /** The jail {@code jail} (which may no longer exist, after a deletion) has just changed. */
    public static void onJailChanged(MinecraftServer server, UUID jail) {
        if (jail == null) return;
        for (var listener : listeners) {
            try {
                listener.accept(server, jail);
            } catch (RuntimeException failed) {
                LOGGER.warn("Prison change listener failed for jail {}: {}", jail, failed.toString());
            }
        }
    }

    static int listenerCount() {
        return listeners.size();
    }
}
