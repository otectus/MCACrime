package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.event.JailConstructionCheckEvent;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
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

    public enum ProtectionSource {
        NONE, INVALID, SPAWN_PROTECTION, FTB_CHUNKS, OPEN_PAC, MOD_EVENT
    }

    public record CheckResult(boolean allowed, ProtectionSource source, @Nullable BlockPos pos) {
        public static CheckResult ok() {
            return new CheckResult(true, ProtectionSource.NONE, null);
        }

        public static CheckResult blocked(ProtectionSource source, @Nullable BlockPos pos) {
            return new CheckResult(false, source, pos == null ? null : pos.immutable());
        }
    }

    private JailConstructionPolicy() {}

    public static boolean allows(ServerLevel level, List<BlockPos> footprint) {
        return diagnose(level, footprint).allowed();
    }

    public static CheckResult diagnose(ServerLevel level, List<BlockPos> footprint) {
        if (level == null || footprint == null || footprint.isEmpty()) {
            return CheckResult.blocked(ProtectionSource.INVALID, null);
        }
        var minecraft = level.getServer();
        if (level == minecraft.overworld() && !minecraft.getPlayerList().getOps().isEmpty()) {
            BlockPos spawn = level.getSharedSpawnPos();
            int radius = minecraft.getSpawnProtectionRadius();
            if (radius > 0) {
                for (BlockPos pos : footprint) {
                    if (Math.abs(pos.getX() - spawn.getX()) <= radius
                            && Math.abs(pos.getZ() - spawn.getZ()) <= radius) {
                        return CheckResult.blocked(ProtectionSource.SPAWN_PROTECTION, pos);
                    }
                }
            }
        }
        if (ModList.get().isLoaded("ftbchunks")) {
            BlockPos claimed = blockedByProvider(level, footprint, "ftbchunks", true);
            if (claimed != null) {
                return CheckResult.blocked(ProtectionSource.FTB_CHUNKS, claimed);
            }
        }
        if (ModList.get().isLoaded("openpartiesandclaims")) {
            BlockPos claimed = blockedByProvider(level, footprint, "openpartiesandclaims", false);
            if (claimed != null) {
                return CheckResult.blocked(ProtectionSource.OPEN_PAC, claimed);
            }
        }
        JailConstructionCheckEvent event = new JailConstructionCheckEvent(level, footprint);
        MinecraftForge.EVENT_BUS.post(event);
        if (event.isCanceled()) {
            return CheckResult.blocked(ProtectionSource.MOD_EVENT, footprint.get(0));
        }
        return CheckResult.ok();
    }

    @Nullable
    private static BlockPos blockedByProvider(ServerLevel level, List<BlockPos> footprint, String modId, boolean ftb) {
        Map<ChunkPos, BlockPos> chunks = new LinkedHashMap<>();
        for (BlockPos pos : footprint) {
            chunks.putIfAbsent(new ChunkPos(pos), pos);
        }
        try {
            return ftb ? claimedByFtb(level, chunks) : claimedByOpenPac(level, chunks);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            if (FAILED_PROVIDERS.add(modId)) {
                McaCrime.LOGGER.warn("MCA: Crime could not consult {} for automatic jail construction", modId, failure);
            }
            return footprint.get(0);
        }
    }

    @Nullable
    private static BlockPos claimedByFtb(ServerLevel level, Map<ChunkPos, BlockPos> chunks)
            throws ReflectiveOperationException {
        Class<?> facade = Class.forName("dev.ftb.mods.ftbchunks.api.FTBChunksAPI");
        Class<?> apiType = Class.forName("dev.ftb.mods.ftbchunks.api.FTBChunksAPI$API");
        Object api = facade.getMethod("api").invoke(null);
        if (!Boolean.TRUE.equals(apiType.getMethod("isManagerLoaded").invoke(api))) {
            return chunks.values().iterator().next();
        }
        Object manager = apiType.getMethod("getManager").invoke(api);
        Class<?> coordinate = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
        var encode = coordinate.getConstructor(ResourceKey.class, int.class, int.class);
        var get = Class.forName("dev.ftb.mods.ftbchunks.api.ClaimedChunkManager").getMethod("getChunk", coordinate);
        for (Map.Entry<ChunkPos, BlockPos> entry : chunks.entrySet()) {
            ChunkPos chunk = entry.getKey();
            if (get.invoke(manager, encode.newInstance(level.dimension(), chunk.x, chunk.z)) != null) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Nullable
    private static BlockPos claimedByOpenPac(ServerLevel level, Map<ChunkPos, BlockPos> chunks)
            throws ReflectiveOperationException {
        Class<?> facade = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
        Object api = facade.getMethod("get", MinecraftServer.class).invoke(null, level.getServer());
        Object manager = facade.getMethod("getServerClaimsManager").invoke(api);
        var get = Class.forName("xaero.pac.common.claims.api.IClaimsManagerAPI")
                .getMethod("get", ResourceLocation.class, int.class, int.class);
        for (Map.Entry<ChunkPos, BlockPos> entry : chunks.entrySet()) {
            ChunkPos chunk = entry.getKey();
            if (get.invoke(manager, level.dimension().location(), chunk.x, chunk.z) != null) {
                return entry.getValue();
            }
        }
        return null;
    }
}
