package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.ledger.CaseManagementStore;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.server.MinecraftServer;

/**
 * Tells open case registries that somebody's custody moved (1.0.4).
 *
 * <p>An arrival, a release, a pause and a resumption all change what a registry shows and none of them is news.
 * Any number of them between two guard scans become one small packet, and a client with no registry open does
 * nothing with it, so a busy village costs the same as a quiet one.
 */
public final class CaseViewSync {
    private static volatile boolean moved;

    private CaseViewSync() {
    }

    public static void mark() {
        moved = true;
    }

    public static void clear() {
        moved = false;
    }

    /** Once per guard scan, on the server thread. */
    public static void flush(MinecraftServer server) {
        if (!moved || server == null) {
            return;
        }
        moved = false;
        CrimeNetwork.broadcastCaseInvalidated(server,
                CrimeWorldData.get(server).store(CaseManagementStore.class).worldCaseRevision(), true);
    }
}
