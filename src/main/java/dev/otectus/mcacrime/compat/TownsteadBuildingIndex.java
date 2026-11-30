package dev.otectus.mcacrime.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A per-village spatial index of recognised buildings, built from Townstead's per-village enumeration,
 * so an overlap question does not rescan a settlement for every block.
 *
 * <h2>All overlaps, not one</h2>
 *
 * <p>{@code buildingAt} answers with the first building in the nearest village, which is enough for a
 * tooltip and not for a decision such as "may a temporary cell go here": a dock, the yard around it and
 * a neighbouring village's claim can all contain the same block. {@link #buildingsAt} returns every
 * overlapping building in every village whose town range contains the position, and reports failure
 * rather than a partial list when any of those villages could not be read — a cell-site exclusion
 * must not be told "nothing here" because one village's enumeration failed.
 *
 * <h2>Freshness</h2>
 *
 * <p>Entries are invalidated by Townstead's building events for exactly the village they name, and are
 * otherwise re-read after a bounded interval: Townstead documents no merge, split or id-reuse event, so
 * the interval is the reconciliation that catches what no event reported. Nothing here is a revision,
 * and nothing here is persisted; a facility's own validation still re-reads its building.
 */
public final class TownsteadBuildingIndex {

    /** How long a level's village list is reused. Ten seconds of game time. */
    public static final int VILLAGE_LIST_TICKS = 200;

    /** How long one village's building list is reused without an event. One minute of game time. */
    public static final int BUILDING_LIST_TICKS = 1200;

    /** Where readings come from; the bridge supplies it, so this class names nothing of Townstead's. */
    public interface Source {
        TownsteadQueryResult<List<TownsteadVillageView>> villages(ServerLevel level);

        TownsteadQueryResult<List<TownsteadBuildingView>> buildings(ServerLevel level, int villageId);
    }

    private record VillageKey(ResourceLocation dimension, int villageId) {
    }

    private record VillageList(List<TownsteadVillageView> villages, long readAt) {
    }

    private record Buildings(TownsteadQueryResult<List<TownsteadBuildingView>> result, long readAt) {
    }

    private static final Map<ResourceLocation, VillageList> VILLAGES = new ConcurrentHashMap<>();
    private static final Map<VillageKey, Buildings> BUILDINGS = new ConcurrentHashMap<>();

    private TownsteadBuildingIndex() {
    }

    /** Every recognised building overlapping {@code pos}, or failed when completeness cannot be shown. */
    public static TownsteadQueryResult<List<TownsteadBuildingView>> buildingsAt(@Nullable ServerLevel level,
                                                                                @Nullable BlockPos pos,
                                                                                Source source) {
        if (level == null || pos == null) {
            return TownsteadQueryResult.unavailable("no position");
        }
        TownsteadQueryResult<List<TownsteadVillageView>> villages = villages(level, source);
        List<TownsteadVillageView> inLevel = villages.orElse(null);
        if (inLevel == null) {
            return villages.isFailed() ? TownsteadQueryResult.failed(villages.describe())
                    : TownsteadQueryResult.unavailable(villages.describe());
        }
        List<TownsteadBuildingView> overlapping = new ArrayList<>();
        for (TownsteadVillageView village : inLevel) {
            if (!village.inTownRange(pos.getX(), pos.getY(), pos.getZ())) {
                continue;
            }
            TownsteadQueryResult<List<TownsteadBuildingView>> buildings = buildings(level, village.villageId(), source);
            List<TownsteadBuildingView> list = buildings.orElse(null);
            if (list == null) {
                // One village that could not be read makes the whole answer incomplete. Saying "nothing
                // here" would let a cell be placed inside a building nobody looked at.
                return TownsteadQueryResult.failed("village " + village.villageId() + ": " + buildings.describe());
            }
            for (TownsteadBuildingView building : list) {
                if (building.contains(pos.getX(), pos.getY(), pos.getZ())) {
                    overlapping.add(building);
                }
            }
        }
        return TownsteadQueryResult.available(List.copyOf(overlapping));
    }

    /** One village's buildings, cached for {@link #BUILDING_LIST_TICKS} or until an event names it. */
    public static TownsteadQueryResult<List<TownsteadBuildingView>> buildings(ServerLevel level, int villageId,
                                                                             Source source) {
        VillageKey key = new VillageKey(level.dimension().location(), villageId);
        long now = level.getGameTime();
        Buildings cached = BUILDINGS.get(key);
        if (cached != null && now >= cached.readAt() && now - cached.readAt() < BUILDING_LIST_TICKS) {
            return cached.result();
        }
        TownsteadQueryResult<List<TownsteadBuildingView>> fresh = source.buildings(level, villageId);
        if (fresh.isAvailable()) {
            BUILDINGS.put(key, new Buildings(fresh, now));
        } else {
            // A failure is never cached: the next question asks again rather than inheriting it.
            BUILDINGS.remove(key);
        }
        return fresh;
    }

    private static TownsteadQueryResult<List<TownsteadVillageView>> villages(ServerLevel level, Source source) {
        ResourceLocation dimension = level.dimension().location();
        long now = level.getGameTime();
        VillageList cached = VILLAGES.get(dimension);
        if (cached != null && now >= cached.readAt() && now - cached.readAt() < VILLAGE_LIST_TICKS) {
            return TownsteadQueryResult.available(cached.villages());
        }
        TownsteadQueryResult<List<TownsteadVillageView>> fresh = source.villages(level);
        List<TownsteadVillageView> list = fresh.orElse(null);
        if (list != null) {
            VILLAGES.put(dimension, new VillageList(list, now));
        } else {
            VILLAGES.remove(dimension);
        }
        return fresh;
    }

    /** One village's buildings changed: drop exactly that entry. */
    public static void invalidate(ResourceLocation dimension, int villageId) {
        BUILDINGS.remove(new VillageKey(dimension, villageId));
        // A new building can grow a village's bounds, which the prefilter reads from the village list.
        VILLAGES.remove(dimension);
    }

    /** A level's village list changed. */
    public static void invalidateVillageList(ResourceLocation dimension) {
        VILLAGES.remove(dimension);
    }

    /** Drops entries older than their interval. Called from the server tick that sweeps the other caches. */
    public static void sweep(long now) {
        BUILDINGS.values().removeIf(entry -> now < entry.readAt() || now - entry.readAt() >= BUILDING_LIST_TICKS);
        VILLAGES.values().removeIf(entry -> now < entry.readAt() || now - entry.readAt() >= VILLAGE_LIST_TICKS);
    }

    /** Server stop, release and reload: every entry belongs to one world session and one adapter. */
    public static void clearAll() {
        BUILDINGS.clear();
        VILLAGES.clear();
    }

    public static int size() {
        return BUILDINGS.size();
    }
}
