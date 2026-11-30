package dev.otectus.mcacrime.compat;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Where Townstead's committed-change events land, as plain keys MCA: Crime owns.
 *
 * <p>The v1 listeners in {@code compat.townstead} translate an event into one of these calls and
 * nothing else; everything here is scoped to the villager, village or building the event named, so one
 * established house does not empty every cache on the server. Events are never trusted as complete:
 * Townstead documents no merge, split or id-reuse event, so the building index also reconciles on a
 * bounded period, and a facility's own validation still re-reads the building it names.
 *
 * <h2>Building lifecycle memory</h2>
 *
 * <p>A removal Townstead reported is positive evidence, unlike an empty read, and is remembered (bounded,
 * per session) so facility validation can say "Townstead reported this building removed" instead of
 * guessing. A building later established under the same id in the same village is the id-reuse case,
 * and is remembered as such: a reference to the old building must not silently attach to the new one.
 */
public final class TownsteadInvalidation {

    /** How many building lifecycle facts are kept. A ceiling on memory, not on buildings. */
    private static final int MAX_LIFECYCLE = 1024;

    /** What Townstead last reported about one building. */
    public record Lifecycle(String kind, long gameTime, boolean reused) {
    }

    private record BuildingKey(ResourceLocation dimension, int villageId, int buildingId) {
    }

    private static final Map<BuildingKey, Lifecycle> LIFECYCLE = new LinkedHashMap<>();
    private static final AtomicLong VILLAGER_EVENTS = new AtomicLong();
    private static final AtomicLong BUILDING_EVENTS = new AtomicLong();
    private static final AtomicLong VILLAGE_EVENTS = new AtomicLong();
    private static final AtomicLong SETTINGS_EVENTS = new AtomicLong();
    private static final AtomicLong POLITICAL_EVENTS = new AtomicLong();

    private TownsteadInvalidation() {
    }

    /** A villager's village, profession, tier, root, stage, collapse, crisis or life changed. */
    public static void villagerChanged(@Nullable UUID villager, String kind) {
        if (villager == null) {
            return;
        }
        VILLAGER_EVENTS.incrementAndGet();
        TownsteadSnapshotCache.invalidate(villager);
        // A stage change may change the rig a restrained villager is drawn on; republish it to clients that
        // already track them rather than waiting for the next tracking start (0.8.0 review A3).
        dev.otectus.mcacrime.restraint.RestraintSyncService.rigMayHaveChanged(villager);
    }

    /** A building was established, removed or upgraded. */
    public static void buildingChanged(@Nullable ResourceLocation dimension, int villageId, int buildingId,
                                       String kind, long gameTime) {
        if (dimension == null || villageId < 0) {
            return;
        }
        BUILDING_EVENTS.incrementAndGet();
        TownsteadBuildingIndex.invalidate(dimension, villageId);
        synchronized (LIFECYCLE) {
            BuildingKey key = new BuildingKey(dimension, villageId, buildingId);
            Lifecycle previous = LIFECYCLE.remove(key);
            boolean reused = "established".equals(kind) && previous != null && "removed".equals(previous.kind());
            if (LIFECYCLE.size() >= MAX_LIFECYCLE) {
                LIFECYCLE.remove(LIFECYCLE.keySet().iterator().next());
            }
            LIFECYCLE.put(key, new Lifecycle(kind, gameTime, reused || (previous != null && previous.reused())));
        }
    }

    /** A village-level reading changed (spirit). */
    public static void villageChanged(@Nullable ResourceLocation dimension, int villageId, String kind) {
        if (dimension == null || villageId < 0) {
            return;
        }
        VILLAGE_EVENTS.incrementAndGet();
        TownsteadBuildingIndex.invalidateVillageList(dimension);
    }

    /** Townstead's world settings changed: the system switches are re-read on the next question. */
    public static void settingsChanged(Set<String> systemsOn, Set<String> systemsOff) {
        SETTINGS_EVENTS.incrementAndGet();
        TownsteadSettingsCache.invalidate();
    }

    /** A faction, bond, seat or legitimacy changed: cached political context is dropped. */
    public static void politicsChanged(String kind) {
        POLITICAL_EVENTS.incrementAndGet();
        TownsteadSettingsCache.invalidatePolitics();
    }

    /** What Townstead last reported for one building in this session, if anything. */
    public static java.util.Optional<Lifecycle> lifecycle(@Nullable ResourceLocation dimension, int villageId,
                                                          int buildingId) {
        if (dimension == null) {
            return java.util.Optional.empty();
        }
        synchronized (LIFECYCLE) {
            return java.util.Optional.ofNullable(LIFECYCLE.get(new BuildingKey(dimension, villageId, buildingId)));
        }
    }

    /** Server stop: lifecycle facts belong to one world session. */
    public static void clearAll() {
        synchronized (LIFECYCLE) {
            LIFECYCLE.clear();
        }
        VILLAGER_EVENTS.set(0);
        BUILDING_EVENTS.set(0);
        VILLAGE_EVENTS.set(0);
        SETTINGS_EVENTS.set(0);
        POLITICAL_EVENTS.set(0);
    }

    /** One line per counter, for {@code /crime debug townstead}. */
    public static List<String> describe() {
        List<String> lines = new ArrayList<>();
        int remembered;
        synchronized (LIFECYCLE) {
            remembered = LIFECYCLE.size();
        }
        lines.add("events received this session: villager " + VILLAGER_EVENTS.get() + ", building "
                + BUILDING_EVENTS.get() + ", village " + VILLAGE_EVENTS.get() + ", settings "
                + SETTINGS_EVENTS.get() + ", political " + POLITICAL_EVENTS.get()
                + "; building lifecycle facts remembered: " + remembered);
        return lines;
    }
}
