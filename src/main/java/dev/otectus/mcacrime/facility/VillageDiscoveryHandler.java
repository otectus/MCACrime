package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Discovers generated village structures on the server thread as chunks load without touching worldgen workers
 * or force-loading neighboring chunks (0.9.7).
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class VillageDiscoveryHandler {

    private VillageDiscoveryHandler() {
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !server.isSameThread()) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        PermanentJails.flushPendingDoorOpens(level, chunk.getPos());
        if (!ServerMutationGate.allows(server)) {
            return;
        }
        PermanentJailStore store = PermanentJails.store(server);
        if (store == null || !store.hasSettlementCapacity()) {
            return;
        }
        Registry<Structure> structReg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        long now = server.overworld().getGameTime();
        Map<Structure, StructureStart> starts = chunk.getAllStarts();
        if (starts.isEmpty()) {
            return;
        }
        for (Map.Entry<Structure, StructureStart> entry : starts.entrySet()) {
            StructureStart start = entry.getValue();
            if (start == null || !start.isValid() || start.getPieces().isEmpty()) {
                continue;
            }
            inspectStart(level, store, structReg, entry.getKey(), start, now);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        JailCommissioning.clearRuntimeCaches();
        JailSiteFinder.clearRuntimeCaches();
    }

    public static void inspectStart(ServerLevel level, PermanentJailStore store, Registry<Structure> structReg,
                                    Structure structure, StructureStart start, long now) {
        ResourceLocation structId = structReg.getKey(structure);
        if (structId == null) {
            return;
        }
        ResourceLocation typeId = BuiltInRegistries.STRUCTURE_TYPE.getKey(structure.type());
        Set<ResourceLocation> tags = new HashSet<>();
        structReg.getResourceKey(structure).flatMap(structReg::getHolder).ifPresent(holder ->
                holder.tags().map(TagKey::location).forEach(tags::add));

        List<String> pieceLabels = new ArrayList<>();
        List<String> variants = new ArrayList<>();
        String localStyleHint = null;
        for (StructurePiece piece : start.getPieces()) {
            if (piece instanceof PoolElementStructurePiece poolPiece) {
                pieceLabels.add(poolPiece.getElement().toString().toLowerCase(Locale.ROOT));
            } else {
                pieceLabels.add(piece.toString().toLowerCase(Locale.ROOT));
                // Non-jigsaw mods (e.g. TONI's McPiece) may store variant strings inside piece NBT.
                try {
                    CompoundTag tag = piece.createTag(StructurePieceSerializationContext.fromLevel(level));
                    String variant = tag.getString("Variant").toLowerCase(Locale.ROOT);
                    if (!variant.isEmpty()) {
                        variants.add(variant);
                        if (localStyleHint == null) {
                            localStyleHint = variant;
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        boolean abandonedHint = isAbandonedSettlement(pieceLabels, variants);

        ResourceLocation dim = level.dimension().location();
        VillageJailRules.Resolution res = VillageJailRulesLoader.active()
                .resolve(dim, structId, typeId, tags, localStyleHint, abandonedHint);
        if (!res.matched()) {
            return;
        }
        BoundingBox bb = start.getBoundingBox();
        BlockPos min = new BlockPos(bb.minX(), bb.minY(), bb.minZ());
        BlockPos max = new BlockPos(bb.maxX(), bb.maxY(), bb.maxZ());
        BlockPos center = bb.getCenter();
        ChunkPos startChunk = start.getChunkPos();

        VillageSelectionFilter.Decision selection = VillageSelectionFilter.active().evaluate(structId, res);
        boolean excluded = !selection.allowed();
        String denyReason = excluded ? selection.reason() : null;

        // Persist excluded/denied records as Status.EXCLUDED so MCA village formation or manual commands
        // retain authoritative source provenance and never bypass the exclusion with a synthetic mca:/adhoc: record.
        SettlementRecord rec = SettlementIdentityResolver.registerOrUpdateStructure(
                store, dim, structId, typeId, res.providerId(),
                "none".equals(res.styleId()) ? SettlementIdentityResolver.inferBiomeStyle(level, center) : res.styleId(),
                res.elevationMode(), abandonedHint, excluded, denyReason, startChunk, min, max, center, now);

        // If a rule specifies custom radius or giant-piece metadata, search logic reads active rules on demand.
        if (rec.status() == SettlementRecord.Status.PENDING && rec.nextRetryTick() > now) {
            store.putSettlement(rec.withStatus(SettlementRecord.Status.PENDING, "chunk_loaded", now, now));
        }
    }

    static boolean isAbandonedSettlement(List<String> pieceLabels, List<String> variants) {
        for (String variant : variants) {
            if (variant != null && !variant.isEmpty()) {
                String v = variant.toLowerCase(Locale.ROOT);
                if (v.contains("abandoned") || v.contains("zombie")) {
                    return true;
                }
            }
        }
        if (pieceLabels.isEmpty()) {
            return false;
        }
        String first = pieceLabels.get(0).toLowerCase(Locale.ROOT);
        if (first.contains("zombie") || first.contains("abandoned")) {
            return true;
        }
        int abandonedPieces = 0;
        int livingPieces = 0;
        for (String raw : pieceLabels) {
            String label = raw.toLowerCase(Locale.ROOT);
            boolean abandoned = label.contains("zombie") || label.contains("abandoned");
            if (abandoned) {
                abandonedPieces++;
            } else if (label.contains("villager") || label.contains("/houses/") || label.contains("/poi/")) {
                livingPieces++;
            }
        }
        return abandonedPieces > 0
                && abandonedPieces * 3 >= pieceLabels.size()
                && abandonedPieces > livingPieces;
    }
}
