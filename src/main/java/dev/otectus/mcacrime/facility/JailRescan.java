package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Re-measures a jail and proposes the difference. Nothing is written until the exact preview is applied. */
public final class JailRescan {
    private JailRescan() {}

    /**
     * @param slots    the cells the jail would have, each keeping its index
     * @param holds    who is in or on the way to this jail
     * @param rooms    the MCA rooms behind the new layout
     * @param findings what stopped the remaining beds from being cells
     * @param additive every known cell is unchanged, so nobody's position is in question
     */
    public record Preview(PermanentJail original, List<PermanentJail.Slot> slots, List<CellOccupancy> holds,
                          PermanentJail target, List<PrisonRooms.Room> rooms, List<CellSurvey.Finding> findings,
                          boolean additive) {
        public int added() {
            return (int) slots.stream().filter(slot -> original.slot(slot.index()) == null).count();
        }

        public int repaired() {
            return (int) original.slots().stream().filter(slot -> !slot.valid() && slots.stream()
                    .anyMatch(next -> next.index() == slot.index() && next.valid())).count();
        }

        /** Cells that stay on the books but take nobody new. */
        public int closed() {
            return (int) slots.stream().filter(slot -> !slot.valid()).count();
        }

        /** Empty cells that are no longer there. */
        public int removed() {
            return (int) original.slots().stream().filter(old -> slots.stream().noneMatch(s -> s.index() == old.index())).count();
        }

        public boolean changes() {
            return !slots.equals(original.slots()) || !target.min().equals(original.min())
                    || !target.max().equals(original.max()) || !target.entrance().equals(original.entrance());
        }
    }

    static Optional<List<PermanentJail.Slot>> reconcile(List<PermanentJail.Slot> original,
                                                       List<PermanentJail.Slot> scanned) {
        if (scanned.isEmpty() || scanned.size() > PermanentJail.MAX_SLOTS) return Optional.empty();
        var beds = new HashSet<BlockPos>();
        if (scanned.stream().anyMatch(s -> s.bed() != null && !beds.add(s.bed()))) return Optional.empty();
        var unmatched = new ArrayList<>(scanned);
        var result = new ArrayList<PermanentJail.Slot>();
        var used = new HashSet<Integer>();
        var stands = new HashSet<BlockPos>();
        for (var old : original) {
            if (old.index() < 0 || old.index() >= PermanentJail.MAX_SLOTS || !used.add(old.index())
                    || !stands.add(old.stand())) return Optional.empty();
            var same = unmatched.stream().filter(cell -> old.stand().equals(cell.stand())
                    && (old.bed() == null || old.bed().equals(cell.bed()))
                    && Objects.equals(old.door(), cell.door()) && (!old.hasBounds()
                    || old.min().equals(cell.min()) && old.max().equals(cell.max()))).toList();
            if (same.size() != 1) return Optional.empty();
            unmatched.remove(same.get(0));
            var cell = same.get(0);
            result.add(new PermanentJail.Slot(old.index(), old.stand(), old.door(), true, cell.min(), cell.max(), cell.bed(), old.disabled()));
        }
        int index = 0;
        for (var cell : unmatched) {
            if (!stands.add(cell.stand())) return Optional.empty();
            while (used.contains(index)) index++;
            result.add(new PermanentJail.Slot(index++, cell.stand(), cell.door(), true, cell.min(), cell.max(), cell.bed()));
        }
        return Optional.of(List.copyOf(result));
    }

    /**
     * The same cells after a wall, door or bed moved. A cell is recognised by its bed, or by its door when the bed
     * was never recorded. One that is gone stays closed while somebody depends on it and is dropped otherwise.
     */
    static Optional<List<PermanentJail.Slot>> adapt(List<PermanentJail.Slot> original,
                                                   List<PermanentJail.Slot> scanned, Set<Integer> held) {
        if (scanned.size() > PermanentJail.MAX_SLOTS) return Optional.empty();
        var unmatched = new ArrayList<>(scanned);
        var result = new ArrayList<PermanentJail.Slot>();
        var used = new HashSet<Integer>();
        for (var old : original) {
            if (old.index() < 0 || old.index() >= PermanentJail.MAX_SLOTS || !used.add(old.index())) return Optional.empty();
            var same = unmatched.stream().filter(cell -> old.bed() != null ? old.bed().equals(cell.bed())
                    : old.door() != null && old.door().equals(cell.door()) && cell.containsInterior(old.stand())).toList();
            if (same.size() > 1) return Optional.empty();
            if (same.isEmpty()) {
                if (held.contains(old.index())) result.add(old.invalid());
                continue;
            }
            var cell = same.get(0);
            unmatched.remove(cell);
            // The stand is where the sentence is anchored. Keep it while it is still inside the same cell.
            var stand = cell.containsInterior(old.stand()) && Objects.equals(old.door(), cell.door())
                    ? old.stand() : cell.stand();
            result.add(new PermanentJail.Slot(old.index(), stand, cell.door(), true, cell.min(), cell.max(),
                    cell.bed(), old.disabled()));
        }
        int index = 0;
        for (var cell : unmatched) {
            while (used.contains(index)) index++;
            if (index >= PermanentJail.MAX_SLOTS) return Optional.empty();
            used.add(index);
            result.add(new PermanentJail.Slot(index, cell.stand(), cell.door(), true, cell.min(), cell.max(), cell.bed()));
        }
        var stands = new HashSet<BlockPos>();
        if (result.isEmpty() || result.stream().anyMatch(slot -> !stands.add(slot.stand()))) return Optional.empty();
        return Optional.of(List.copyOf(result));
    }

    public static Optional<Preview> preview(ServerLevel level, PermanentJail jail) {
        return preview(level, jail, findings -> {});
    }

    public static Optional<Preview> preview(ServerLevel level, PermanentJail jail,
                                             java.util.function.Consumer<List<CellSurvey.Finding>> report) {
        var store = PermanentJails.store(level.getServer());
        if (store == null || !jail.equals(store.jail(jail.id()))) return Optional.empty();
        var rooms = store.rooms(jail);
        if (jail.origin() == PermanentJail.Origin.MCA_PRISON) {
            var village = McaHandles.village(level, jail.villageId());
            if (village == null) return Optional.empty();
            var buildings = McaHandles.villageBuildings(village);
            rooms = PrisonWatch.currentRooms(store, jail, buildings);
            if (rooms.isEmpty()) return Optional.empty();
        } else if (rooms.isEmpty()) {
            rooms = List.of(new PrisonRooms.Room(0, jail.min(), jail.max()));
        }
        return measure(level, store, jail, rooms, report);
    }

    /** A selection that contains the whole jail may grow it. */
    static Optional<Preview> extend(ServerLevel level, PermanentJail jail, BlockPos from, BlockPos to) {
        var store = PermanentJails.store(level.getServer());
        var min = PrisonRooms.lower(from, to);
        var max = PrisonRooms.upper(from, to);
        if (store == null || jail.origin() != PermanentJail.Origin.PLAYER_BUILT
                || !PrisonRooms.lower(min, jail.min()).equals(min) || !PrisonRooms.upper(max, jail.max()).equals(max))
            return Optional.empty();
        return measure(level, store, jail, List.of(new PrisonRooms.Room(0, min, max)));
    }

    private static Optional<Preview> measure(ServerLevel level, PermanentJailStore store, PermanentJail jail,
                                             List<PrisonRooms.Room> rooms) {
        return measure(level, store, jail, rooms, findings -> {});
    }

    private static Optional<Preview> measure(ServerLevel level, PermanentJailStore store, PermanentJail jail,
                                             List<PrisonRooms.Room> rooms,
                                             java.util.function.Consumer<List<CellSurvey.Finding>> report) {
        if (!jail.active() || !jail.equals(store.jail(jail.id()))
                || !level.dimension().location().equals(jail.dimension())) return Optional.empty();
        var surveyed = PermanentJails.survey(level, rooms, jail.name(), jail.origin(), jail.villageId(), jail);
        report.accept(surveyed.findings());
        var found = surveyed.jail();
        if (found == null) return Optional.empty();
        var holds = store.occupancy().stream().filter(row -> row.jailId().equals(jail.id())).toList();
        if (holds.stream().anyMatch(row -> jail.slot(row.slot()) == null)) return Optional.empty();
        var held = new HashSet<Integer>();
        holds.forEach(row -> held.add(row.slot()));
        for (var slot : jail.slots()) if (store.incoming(jail.id(), slot.index())) held.add(slot.index());
        boolean additive = reconcile(jail.slots(), found.slots()).isPresent();
        var slots = reconcile(jail.slots(), found.slots()).or(() -> adapt(jail.slots(), found.slots(), held)).orElse(null);
        if (slots == null) return Optional.empty();
        // A release point that still works is not moved.
        var exit = PermanentJails.entranceFor(level, found.min(), found.max(), found.slots(), jail.entrance())
                .orElse(found.entrance());
        var target = jail.withLayout(found.min(), found.max(), exit, slots);
        return Optional.of(new Preview(jail, slots, holds, target, List.copyOf(rooms), surveyed.findings(), additive));
    }

    public static boolean apply(ServerLevel level, Preview expected) {
        var server = level.getServer();
        var jail = expected.original();
        var store = PermanentJails.store(server);
        if (!server.isSameThread() || !ServerMutationGate.allows(server) || store == null) return false;
        var fresh = jail.origin() == PermanentJail.Origin.MCA_PRISON ? preview(level, jail)
                : measure(level, store, jail, expected.rooms());
        if (!expected.equals(fresh.orElse(null))
                || !store.redraw(jail, expected.target(), expected.rooms(), server.overworld().getGameTime())) return false;
        PermanentJails.ensureLocks(level, expected.target());
        PermanentJails.evictCivilianBedClaims(level, expected.target(),
                dev.otectus.mcacrime.state.world.CrimeWorldData.get(server));
        return true;
    }
}
