package dev.otectus.mcacrime.restraint;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which living entities each connected player is actually tracking, as Forge reported it (0.8.0 review A3).
 *
 * <p>Fed only by {@code PlayerEvent.StartTracking} and {@code StopTracking}, so it is the server's real
 * visibility set rather than a range query: a subject behind the view distance, in another dimension or
 * hidden from this viewer is simply not in it. The scoped physical-state snapshot a client receives on
 * login, respawn and dimension change is drawn from this set and from nothing else, which is what keeps
 * the prison roster of the whole world off a client that has never seen it.
 *
 * <p>Entity tracking can begin before the login event fires (the chunk map pairs a fresh player with the
 * entities around it while adding them), which is why the snapshot has to include what is already tracked
 * rather than relying on the tracking-start packets alone: a reset sent after them would erase them.
 *
 * <p>Bounded per viewer. A missed stop-tracking event cannot grow the set without limit; the oldest entry
 * is dropped first, and the worst outcome of dropping one is a subject left out of the next snapshot,
 * which the following tracking start or delta repairs.
 */
public final class RestraintViewers {

    /** A ceiling per viewer, far above any real tracking set of living entities. */
    public static final int MAX_TRACKED_PER_VIEWER = 4096;

    private static final Map<UUID, Set<UUID>> TRACKED = new ConcurrentHashMap<>();

    private RestraintViewers() {
    }

    /** {@code viewer} started tracking {@code subject}. */
    public static void startTracking(@Nullable UUID viewer, @Nullable UUID subject) {
        if (viewer == null || subject == null || viewer.equals(subject)) {
            return;
        }
        Set<UUID> set = TRACKED.computeIfAbsent(viewer, unused -> Collections.synchronizedSet(new LinkedHashSet<>()));
        synchronized (set) {
            if (set.size() >= MAX_TRACKED_PER_VIEWER && !set.contains(subject)) {
                var oldest = set.iterator();
                if (oldest.hasNext()) {
                    oldest.next();
                    oldest.remove();
                }
            }
            set.add(subject);
        }
    }

    /** {@code viewer} stopped tracking {@code subject}. */
    public static void stopTracking(@Nullable UUID viewer, @Nullable UUID subject) {
        if (viewer == null || subject == null) {
            return;
        }
        Set<UUID> set = TRACKED.get(viewer);
        if (set != null) {
            set.remove(subject);
        }
    }

    /** Whether {@code viewer} is currently tracking {@code subject}. */
    public static boolean tracking(@Nullable UUID viewer, @Nullable UUID subject) {
        if (viewer == null || subject == null) {
            return false;
        }
        Set<UUID> set = TRACKED.get(viewer);
        return set != null && set.contains(subject);
    }

    /** A copy of what {@code viewer} is tracking now. */
    public static Set<UUID> tracked(@Nullable UUID viewer) {
        Set<UUID> set = viewer == null ? null : TRACKED.get(viewer);
        if (set == null) {
            return Set.of();
        }
        synchronized (set) {
            return Set.copyOf(set);
        }
    }

    /** The viewer left: nothing it tracked is relevant any more. */
    public static void forget(@Nullable UUID viewer) {
        if (viewer != null) {
            TRACKED.remove(viewer);
        }
    }

    /** Server stop. */
    public static void clear() {
        TRACKED.clear();
    }

    /** How many viewers are recorded, for diagnostics. */
    public static int viewers() {
        return TRACKED.size();
    }
}
