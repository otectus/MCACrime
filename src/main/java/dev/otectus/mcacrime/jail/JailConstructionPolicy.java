package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.event.JailConstructionCheckEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.common.MinecraftForge;

public final class JailConstructionPolicy {
    private static final Set<String> FAILED_PROVIDERS = new HashSet<>();

    private JailConstructionPolicy() {}

    public static boolean allows(ServerLevel level, List<BlockPos> footprint) {
        if (level == null || footprint.isEmpty()) return false;
        var minecraft = level.getServer();
        if (level == minecraft.overworld() && !minecraft.getPlayerList().getOps().isEmpty()) {
            BlockPos spawn = level.getSharedSpawnPos();
            int radius = minecraft.getSpawnProtectionRadius();
            if (radius > 0 && footprint.stream().anyMatch(pos ->
                    Math.abs(pos.getX() - spawn.getX()) <= radius && Math.abs(pos.getZ() - spawn.getZ()) <= radius)) {
                return false;
            }
        }
        if (ModList.get().isLoaded("ftbchunks") && !allowsProvider(level, footprint, "ftbchunks", true)) return false;
        if (ModList.get().isLoaded("openpartiesandclaims")
                && !allowsProvider(level, footprint, "openpartiesandclaims", false)) return false;
        JailConstructionCheckEvent event = new JailConstructionCheckEvent(level, footprint);
        MinecraftForge.EVENT_BUS.post(event);
        return !event.isCanceled();
    }

    private static boolean allowsProvider(ServerLevel level, List<BlockPos> footprint, String modId, boolean ftb) {
        Set<ChunkPos> chunks = new HashSet<>();
        for (BlockPos pos : footprint) chunks.add(new ChunkPos(pos));
        try {
            return ftb ? unclaimedByFtb(level, chunks) : unclaimedByOpenPac(level, chunks);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            if (FAILED_PROVIDERS.add(modId)) {
                McaCrime.LOGGER.warn("MCA: Crime could not consult {} for automatic jail construction", modId, failure);
            }
            return false;
        }
    }

    private static boolean unclaimedByFtb(ServerLevel level, Set<ChunkPos> chunks) throws ReflectiveOperationException {
        Class<?> facade = Class.forName("dev.ftb.mods.ftbchunks.api.FTBChunksAPI");
        Class<?> apiType = Class.forName("dev.ftb.mods.ftbchunks.api.FTBChunksAPI$API");
        Object api = facade.getMethod("api").invoke(null);
        if (!Boolean.TRUE.equals(apiType.getMethod("isManagerLoaded").invoke(api))) return false;
        Object manager = apiType.getMethod("getManager").invoke(api);
        Class<?> coordinate = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
        var encode = coordinate.getConstructor(ResourceKey.class, int.class, int.class);
        var get = Class.forName("dev.ftb.mods.ftbchunks.api.ClaimedChunkManager").getMethod("getChunk", coordinate);
        for (ChunkPos chunk : chunks) {
            if (get.invoke(manager, encode.newInstance(level.dimension(), chunk.x, chunk.z)) != null) return false;
        }
        return true;
    }

    private static boolean unclaimedByOpenPac(ServerLevel level, Set<ChunkPos> chunks)
            throws ReflectiveOperationException {
        Class<?> facade = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
        Object api = facade.getMethod("get", MinecraftServer.class).invoke(null, level.getServer());
        Object manager = facade.getMethod("getServerClaimsManager").invoke(api);
        var get = Class.forName("xaero.pac.common.claims.api.IClaimsManagerAPI")
                .getMethod("get", ResourceLocation.class, int.class, int.class);
        for (ChunkPos chunk : chunks) {
            if (get.invoke(manager, level.dimension().location(), chunk.x, chunk.z) != null) return false;
        }
        return true;
    }
}
