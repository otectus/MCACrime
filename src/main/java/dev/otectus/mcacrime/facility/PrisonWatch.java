package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.mca.BlueprintChanges;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailService;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Keeps jails in step with MCA's Blueprint. A building edit queues its village, a slow sweep covers edits that were
 * never reported, and one village is measured per tick at most. Everything here is a cache: losing it costs one sweep.
 */
public final class PrisonWatch {
    static final int MAX_QUEUE = 256;
    private static final int SWEEP_TICKS = 100;
    private static final int CONFIRM_TICKS = 200;
    private static final long[] BACKOFF = {20, 100, 400, 1200};

    private PrisonWatch() {}

    record Village(ResourceLocation dimension, int id) {}

    private static final class Pending {
        private long due;
        private int attempts;

        private Pending(long due) {
            this.due = due;
        }
    }

    private static final Map<Village, Pending> queue = new LinkedHashMap<>();
    /** When a linked building was first seen missing. One empty reading proves nothing. */
    private static final Map<java.util.UUID, Long> missing = new HashMap<>();
    private static int sweepCursor;
    private static long nextSweep;
    private static long surveyed;

    static void clear() {
        queue.clear();
        missing.clear();
        sweepCursor = 0;
        nextSweep = 0;
        surveyed = 0;
        BlueprintChanges.clear();
    }

    /** Villages waiting to be measured, for diagnostics. */
    public static int backlog() {
        return queue.size();
    }

    /** Villages measured since the server started, for diagnostics. */
    public static long measured() {
        return surveyed;
    }

    static void enqueue(ResourceLocation dimension, int village, long now) {
        var key = new Village(dimension, village);
        var pending = queue.get(key);
        if (pending != null) {
            // A fresh edit restarts the retries of one already queued.
            pending.attempts = 0;
            pending.due = Math.min(pending.due, now + BACKOFF[0]);
        } else if (queue.size() < MAX_QUEUE) queue.put(key, new Pending(now + BACKOFF[0]));
    }

    static boolean automatic(PermanentJailStore store) {
        return store.policy() != JailProvisioning.LEGACY_TEMPORARY && enabled();
    }

    private static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.blueprintPrisonSync.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    static void tick(MinecraftServer server, PermanentJailStore store, long now) {
        for (var change : BlueprintChanges.drain(64)) {
            var level = change.level(server);
            if (level == null) continue;
            int village = change.village(level);
            if (village >= 0) enqueue(level.dimension().location(), village, now);
        }
        if (!automatic(store)) {
            queue.clear();
            return;
        }
        if (now >= nextSweep || nextSweep > now + SWEEP_TICKS) {
            nextSweep = now + SWEEP_TICKS;
            sweep(server, store, now);
        }
        Village chosen = null;
        boolean near = false;
        for (var entry : queue.entrySet()) {
            if (entry.getValue().due > now) continue;
            boolean visited = playerNear(server, entry.getKey());
            if (chosen == null || visited && !near) {
                chosen = entry.getKey();
                near = visited;
            }
            if (near) break;
        }
        if (chosen == null) return;
        var pending = queue.get(chosen);
        var level = JailService.resolveLevel(server, chosen.dimension());
        boolean settled = level == null || reconcile(level, store, chosen.id(), now);
        if (settled || ++pending.attempts >= BACKOFF.length) queue.remove(chosen);
        else pending.due = now + BACKOFF[pending.attempts];
    }

    private static boolean playerNear(MinecraftServer server, Village village) {
        for (var player : server.getPlayerList().getPlayers()) {
            if (player.level().dimension().location().equals(village.dimension())
                    && McaHandles.nearestVillageId(player.serverLevel(), player.blockPosition(), 16).orElse(-1) == village.id())
                return true;
        }
        return false;
    }

    /** One known settlement per pass. Covers MCA builds whose edits cannot be observed. */
    private static void sweep(MinecraftServer server, PermanentJailStore store, long now) {
        var settlements = store.settlements();
        if (settlements.isEmpty()) return;
        var next = settlements.get(Math.floorMod(sweepCursor++, settlements.size()));
        if (next.linkedMcaVillageId() < 0) return;
        var level = JailService.resolveLevel(server, next.dimension());
        if (level != null && level.isLoaded(next.center())) enqueue(next.dimension(), next.linkedMcaVillageId(), now);
    }

    /** Returns false when the village should be looked at again soon. */
    static boolean reconcile(ServerLevel level, PermanentJailStore store, int villageId, long now) {
        if (!McaHandles.villageGeometryAvailable() || !McaHandles.villageManagerReadable(level)) return true;
        var village = McaHandles.village(level, villageId);
        var buildings = village == null ? List.<McaHandles.BuildingView>of() : McaHandles.villageBuildings(village);
        surveyed++;
        var dim = level.dimension().location();
        boolean settled = true;
        for (var jail : store.jailsIn(dim)) {
            if (jail.villageId() == villageId && jail.active() && jail.origin() == PermanentJail.Origin.MCA_PRISON)
                settled &= follow(level, store, jail, buildings, now);
        }
        if (village == null || buildings.isEmpty()) return settled;
        for (var rooms : candidates(store, dim, villageId, buildings)) {
            if (!rooms.stream().allMatch(room -> level.isLoaded(room.min()) && level.isLoaded(room.max()))) {
                settled = false;
                continue;
            }
            if (!McaHandles.isRealVillage(village) || !store.autoCommission()) continue;
            if (adopt(level, store, villageId, rooms, now)) return false;
        }
        return settled;
    }

    /** What became of one linked jail. A prisoner is never moved by any of these. */
    enum Change { SAME, RENUMBERED, REDRAWN, REMOVED, REPURPOSED, CONFLICT }

    static Change compare(PermanentJailStore store, PermanentJail jail, List<McaHandles.BuildingView> buildings) {
        var old = store.rooms(jail);
        int exact = 0, renumbered = 0, moved = 0, retyped = 0;
        var groups = PrisonRooms.facilities(buildings);
        var touched = new HashSet<List<PrisonRooms.Room>>();
        for (var room : old) {
            var same = buildings.stream().filter(b -> b.min().equals(room.min()) && b.max().equals(room.max())).toList();
            var here = same.stream().filter(PrisonRooms::prison).findFirst().orElse(null);
            if (here != null) {
                if (here.id() == room.id()) exact++;
                else renumbered++;
            } else if (buildings.stream().anyMatch(b -> PrisonRooms.prison(b)
                    && JailBounds.conflicts(b.min(), b.max(), room.min(), room.max()))) {
                moved++;
            } else if (buildings.stream().anyMatch(b -> b.id() == room.id()
                    && JailBounds.overlaps(b.min(), b.max(), room.min(), room.max())) || !same.isEmpty()) {
                retyped++;
            }
            for (var group : groups) if (group.stream().anyMatch(b ->
                    JailBounds.conflicts(b.min(), b.max(), room.min(), room.max()))) touched.add(group);
        }
        if (exact + renumbered + moved == 0) return retyped > 0 ? Change.REPURPOSED : Change.REMOVED;
        if (touched.size() > 1 || touched.stream().anyMatch(group -> claimed(store, jail, group))) return Change.CONFLICT;
        int size = touched.isEmpty() ? 0 : touched.iterator().next().size();
        if (moved > 0 || retyped > 0 || exact + renumbered < old.size() || size != old.size()) return Change.REDRAWN;
        return renumbered > 0 ? Change.RENUMBERED : Change.SAME;
    }

    private static boolean claimed(PermanentJailStore store, PermanentJail jail, List<PrisonRooms.Room> group) {
        return store.jailsIn(jail.dimension()).stream().anyMatch(other -> !other.id().equals(jail.id())
                && group.stream().anyMatch(room -> JailBounds.conflicts(room.min(), room.max(), other.min(), other.max())));
    }

    /** The rooms now standing where this jail's rooms were, or empty when that has no single answer. */
    static List<PrisonRooms.Room> currentRooms(PermanentJailStore store, PermanentJail jail,
                                                List<McaHandles.BuildingView> buildings) {
        return switch (compare(store, jail, buildings)) {
            case REMOVED, REPURPOSED, CONFLICT -> List.of();
            default -> PrisonRooms.facilities(buildings).stream().filter(group -> group.stream().anyMatch(room ->
                    store.rooms(jail).stream().anyMatch(old -> JailBounds.conflicts(room.min(), room.max(),
                            old.min(), old.max())))).findFirst().orElse(List.of());
        };
    }

    private static boolean follow(ServerLevel level, PermanentJailStore store, PermanentJail jail,
                                  List<McaHandles.BuildingView> buildings, long now) {
        if (!level.isLoaded(jail.min()) || !level.isLoaded(jail.max())) return true;
        var change = compare(store, jail, buildings);
        if (change != Change.REMOVED && change != Change.REPURPOSED) missing.remove(jail.id());
        switch (change) {
            case SAME, RENUMBERED, REDRAWN -> {
                var rooms = currentRooms(store, jail, buildings);
                if (change == Change.RENUMBERED) store.relink(jail, rooms, now);
                var preview = JailRescan.preview(level, jail).orElse(null);
                if (preview == null) {
                    // The room stands but nothing in it can be measured right now. The health check closes bad cells.
                    if (change == Change.REDRAWN) review(store, jail, PermanentJailStore.Review.CHANGED);
                    return true;
                }
                if (!preview.changes()) review(store, jail, null);
                else if (preview.additive() && JailRescan.apply(level, preview)) {
                    McaCrime.LOGGER.info("Jail {} follows its MCA building: {} cell(s) added, {} reopened",
                            jail.id(), preview.added(), preview.repaired());
                } else review(store, jail, PermanentJailStore.Review.CHANGED);
                return true;
            }
            case CONFLICT -> {
                review(store, jail, PermanentJailStore.Review.CONFLICT);
                return true;
            }
            default -> {
                var next = change == Change.REMOVED ? PermanentJailStore.Review.REMOVED
                        : PermanentJailStore.Review.REPURPOSED;
                if (store.review(jail.id()) == next) return true;
                long first = missing.computeIfAbsent(jail.id(), unused -> now);
                if (now - first < CONFIRM_TICKS) return false;
                missing.remove(jail.id());
                review(store, jail, next);
                return true;
            }
        }
    }

    private static void review(PermanentJailStore store, PermanentJail jail, PermanentJailStore.Review next) {
        var old = store.review(jail.id());
        if (old == next || !store.setReview(jail.id(), next)) return;
        McaCrime.LOGGER.info("Jail {} in village {} Blueprint review: {}", jail.id(), jail.villageId(),
                next == null ? "cleared" : next);
    }

    /** Facilities MCA calls a prison that no registration, retired or not, already covers. */
    static List<List<PrisonRooms.Room>> candidates(PermanentJailStore store, ResourceLocation dim, int village,
                                                   List<McaHandles.BuildingView> buildings) {
        var jails = store.jailsIn(dim);
        var result = new ArrayList<List<PrisonRooms.Room>>();
        for (var rooms : PrisonRooms.facilities(buildings)) {
            if (store.excluded(dim, PrisonRooms.min(rooms), PrisonRooms.max(rooms), false)) continue;
            if (jails.stream().noneMatch(jail -> rooms.stream().anyMatch(room ->
                    JailBounds.conflicts(room.min(), room.max(), jail.min(), jail.max())))) result.add(rooms);
        }
        return result;
    }

    /** A building that could become a jail, and what stands in the way. */
    public record Candidate(int village, List<PrisonRooms.Room> rooms, PermanentJails.Registration survey) {
        public BlockPos min() { return PrisonRooms.min(rooms); }
        public BlockPos max() { return PrisonRooms.max(rooms); }
        public boolean ready() { return survey.jail() != null; }
    }

    /** Read-only. Measures at most {@code limit} unregistered prisons of one village. */
    public static List<Candidate> candidates(ServerLevel level, int villageId, int limit) {
        var store = PermanentJails.store(level.getServer());
        var village = McaHandles.village(level, villageId);
        if (store == null || village == null) return List.of();
        return candidates(store, level.dimension().location(), villageId, McaHandles.villageBuildings(village)).stream()
                .limit(limit).map(rooms -> new Candidate(villageId, rooms,
                        PermanentJails.previewAdoption(level, villageId, rooms, "prison"))).toList();
    }

    private static boolean adopt(ServerLevel level, PermanentJailStore store, int villageId,
                                 List<PrisonRooms.Room> rooms, long now) {
        var dim = level.dimension().location();
        var settlement = store.settlementsIn(dim).stream().filter(rec -> rec.linkedMcaVillageId() == villageId)
                .findFirst().orElse(null);
        if (settlement == null || settlement.abandoned() || settlement.intakeDeferred()
                || settlement.status() == SettlementRecord.Status.EXCLUDED
                || settlement.status() == SettlementRecord.Status.DEFERRED_ABANDONED) return false;
        return register(level, store, settlement, villageId, rooms, now) != null;
    }

    /**
     * Registers one candidate. A village that already has a working jail keeps sending prisoners there: the new one
     * waits, inactive, until somebody with authority chooses what to do with it.
     */
    static PermanentJail register(ServerLevel level, PermanentJailStore store, SettlementRecord settlement,
                                  int villageId, List<PrisonRooms.Room> rooms, long now) {
        var dim = level.dimension().location();
        boolean additional = store.jailsIn(dim).stream().anyMatch(jail -> jail.state() != PermanentJail.State.RETIRED
                && (jail.villageId() == villageId || settlement != null && settlement.id().equals(jail.settlementId())));
        var name = McaHandles.villageName(level, villageId).map(v -> v + " prison").orElse("prison");
        var found = PermanentJails.previewAdoption(level, villageId, rooms, name).jail();
        if (found == null) return null;
        if (settlement != null) found = found.withSettlementMetadata(settlement.id(), settlement.styleId(),
                "mca_prison", settlement.abandoned(), settlement.intakeDeferred());
        if (PermanentJails.commitAdoption(level, found, rooms).jail() == null) return null;
        if (additional) store.setPriority(found, PermanentJailStore.Priority.INACTIVE);
        if (settlement != null) {
            if (!additional) store.putSettlement(settlement.withJail(found.id(), SettlementRecord.Status.ADOPTED, now));
            store.markProvisioned(settlement.id());
        }
        store.markProvisioned(PermanentJails.villageKey(dim, villageId));
        McaCrime.LOGGER.info("MCA prison {} in village {} registered as jail {} with {} cell(s), intake {}",
                rooms.stream().map(PrisonRooms.Room::id).map(Objects::toString).toList(), villageId, found.id(),
                found.slots().size(), store.priority(found.id()));
        return found;
    }
}
