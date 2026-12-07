package dev.otectus.mcacrime.util;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Whether an id belongs to a player, online or not (0.9.3).
 *
 * <p>Absence from the loaded entity list is not evidence of an NPC: an offline player is absent too. A player who has
 * ever joined this world has a save under {@code playerdata}, which no villager ever has, so that file is the test,
 * the same one the 0.8.2 stolen-goods migration uses. Unreadable storage answers "player", the side that never
 * frees anything a person may still be serving in.
 */
public final class PlayerIdentity {
    private PlayerIdentity() {
    }

    public static boolean isKnownPlayer(@Nullable MinecraftServer server, @Nullable UUID id) {
        if (server == null || id == null) {
            return true;
        }
        if (server.getPlayerList().getPlayer(id) != null) {
            return true;
        }
        try {
            Path directory = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
            return Files.exists(directory.resolve(id + ".dat")) || Files.exists(directory.resolve(id + ".dat_old"));
        } catch (RuntimeException unreadable) {
            return true;
        }
    }
}
