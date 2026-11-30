package dev.otectus.mcacrime.compat;

import net.minecraft.server.MinecraftServer;

import org.jetbrains.annotations.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Townstead's per-world system switches and settlement political context, cached between the events
 * that change them.
 *
 * <p>Both are read through Townstead's v1 API (revision 2). The system list is what makes
 * {@link #systemEnabled} trustworthy: Townstead answers "on" for an id it has never heard of, so an id is
 * only ever reported for a system Townstead actually advertises. Invalidated by
 * {@code WorldSettingsChangedEvent} and the political events, and re-read after a bounded interval
 * regardless, so a change no event reported is still picked up.
 */
public final class TownsteadSettingsCache {

    /** How long a reading is reused without an event. Thirty seconds of game time. */
    public static final int CACHE_TICKS = 600;

    private record Systems(Map<String, Boolean> enabled, long readAt) {
    }

    private record Politics(TownsteadQueryResult<TownsteadPoliticalView> result, long readAt) {
    }

    private static volatile Systems systems;
    private static final Map<String, Politics> POLITICS = new ConcurrentHashMap<>();

    private TownsteadSettingsCache() {
    }

    /**
     * Whether a Townstead system runs in this world. Empty when Townstead does not advertise the system
     * (or the settings capability did not bind): the caller keeps its own default and says so.
     */
    public static Optional<Boolean> systemEnabled(@Nullable MinecraftServer server, String system) {
        Map<String, Boolean> map = systems(server);
        return Optional.ofNullable(map.get(system));
    }

    /** Every advertised system and whether it is on. Empty without the capability. */
    public static Map<String, Boolean> systems(@Nullable MinecraftServer server) {
        if (server == null || !TownsteadBridge.has(TownsteadCapability.WORLD_SETTINGS)) {
            return Map.of();
        }
        long now = server.overworld() == null ? 0L : server.overworld().getGameTime();
        Systems cached = systems;
        if (cached != null && now >= cached.readAt() && now - cached.readAt() < CACHE_TICKS) {
            return cached.enabled();
        }
        Map<String, Boolean> fresh = new java.util.LinkedHashMap<>();
        for (String system : TownsteadBridge.systems().orElse(List.of())) {
            TownsteadBridge.systemEnabled(system).asOptional().ifPresent(on -> fresh.put(system, on));
        }
        Map<String, Boolean> copy = Map.copyOf(fresh);
        systems = new Systems(copy, now);
        return copy;
    }

    /** The political context of one settlement, cached per settlement. */
    public static TownsteadQueryResult<TownsteadPoliticalView> politics(@Nullable net.minecraft.server.level.ServerLevel level,
                                                                       int villageId) {
        if (level == null) {
            return TownsteadQueryResult.unavailable("no level");
        }
        String key = level.dimension().location() + "/" + villageId;
        long now = level.getGameTime();
        Politics cached = POLITICS.get(key);
        if (cached != null && now >= cached.readAt() && now - cached.readAt() < CACHE_TICKS) {
            return cached.result();
        }
        TownsteadQueryResult<TownsteadPoliticalView> fresh = TownsteadBridge.settlementPolitics(level, villageId);
        if (fresh.isFailed()) {
            POLITICS.remove(key);
        } else {
            POLITICS.put(key, new Politics(fresh, now));
        }
        return fresh;
    }

    public static void invalidate() {
        systems = null;
    }

    public static void invalidatePolitics() {
        POLITICS.clear();
    }

    public static void clearAll() {
        systems = null;
        POLITICS.clear();
    }
}
