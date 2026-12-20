package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads a volume and reports the cells in it and everything that stopped a bed from being one. Never writes. */
public final class CellSurvey {
    static final int MAX_FINDINGS = 24;
    private static final int OUTDOOR_REACH = 24;

    private CellSurvey() {}

    public enum Problem {
        TOO_BIG, NOT_LOADED, OVERLAPS, EXCLUDED, PROTECTED, IDENTITY, NO_VILLAGE, FULL, READ_ONLY,
        NO_BED, BED_INCOMPLETE, NO_DOOR, DOOR_INCOMPLETE, DOOR_UNSUITABLE, DOOR_BLOCKED,
        OPEN_ROOM, ROOM_TOO_LARGE, ROOM_HAS_NO_DOOR, NO_STAND, LOW_CEILING, NO_EXIT, OTHER_ROOM, TOO_MANY;

        public String key() {
            return "mcacrime.facility.finding." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** One rejection: what failed, and the block to look at when there is one. */
    public record Finding(Problem problem, @Nullable BlockPos at) {
        public Finding {
            at = at == null ? null : at.immutable();
        }

        /** The failed condition and the fix, with the position when one is known. */
        public MutableComponent text() {
            var line = Component.translatable(problem.key());
            return at == null ? line : Component.translatable("mcacrime.facility.finding.at", at.getX(), at.getY(),
                    at.getZ(), line);
        }
    }

    /** Report only to the requester. Coordinates come from the server survey. */
    public static void report(net.minecraft.commands.CommandSourceStack source, List<Finding> findings) {
        var level = source.getLevel();
        for (var finding : findings.stream().distinct().limit(MAX_FINDINGS).toList()) {
            source.sendSuccess(() -> finding.text().withStyle(net.minecraft.ChatFormatting.YELLOW), false);
            var at = finding.at();
            if (at != null && source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                    && player.serverLevel() == level && player.blockPosition().closerThan(at, 32) && level.isLoaded(at))
                level.sendParticles(player, net.minecraft.core.particles.ParticleTypes.FLAME, false,
                        at.getX() + .5, at.getY() + 1.1, at.getZ() + .5, 6, .15, .1, .15, .01);
        }
    }

    /** @param exit where a released prisoner is let out, or null when no cell can be left safely */
    public record Result(List<PermanentJail.Slot> slots, List<Finding> findings, @Nullable BlockPos exit) {
        public boolean usable() {
            return !slots.isEmpty() && exit != null;
        }
    }

    /**
     * Surveys {@code rooms}. {@code others} are rooms that belong to something else, so a cell reaching into one is
     * refused. {@code outdoors} looks past the corridor for open ground to release a prisoner onto. {@code known} maps
     * the beds of an existing registration to their standing places, which stay reserved for them.
     */
    static Result survey(ServerLevel level, List<PrisonRooms.Room> rooms, List<PrisonRooms.Room> others,
                         Set<BlockPos> taken, Map<BlockPos, BlockPos> known, boolean outdoors) {
        var findings = new ArrayList<Finding>();
        var slots = new ArrayList<PermanentJail.Slot>();
        var beds = new HashSet<BlockPos>();
        for (var room : rooms) scan(level, room, others, taken, known, beds, slots, findings);
        if (beds.isEmpty() && findings.stream().noneMatch(f -> f.problem() == Problem.BED_INCOMPLETE))
            add(findings, Problem.NO_BED, null);
        if (slots.isEmpty()) return new Result(List.of(), List.copyOf(findings), null);
        var egress = egress(level, PrisonRooms.min(rooms), PrisonRooms.max(rooms), slots, null, outdoors);
        findings.addAll(egress.findings());
        var usable = new ArrayList<PermanentJail.Slot>();
        for (var slot : slots) {
            if (egress.reachable().contains(slot.index())) usable.add(renumber(slot, usable.size()));
        }
        return new Result(List.copyOf(usable), List.copyOf(findings), egress.exit());
    }

    private static PermanentJail.Slot renumber(PermanentJail.Slot slot, int index) {
        return new PermanentJail.Slot(index, slot.stand(), slot.door(), slot.valid(), slot.min(), slot.max(),
                slot.bed(), slot.disabled());
    }

    private static void add(List<Finding> findings, Problem problem, @Nullable BlockPos at) {
        var finding = new Finding(problem, at);
        if (findings.size() < MAX_FINDINGS && !findings.contains(finding)) findings.add(finding);
    }

    /** MCA 7.8 leaves the walls out of a room, so doors are read from one block beyond it. Cells stay inside. */
    static void scan(ServerLevel level, PrisonRooms.Room room, List<PrisonRooms.Room> others, Set<BlockPos> taken,
                     Map<BlockPos, BlockPos> known, Set<BlockPos> beds, List<PermanentJail.Slot> slots, List<Finding> findings) {
        var min = room.min();
        var max = room.max();
        var doors = new HashSet<BlockPos>();
        BlockPos unsuitable = null;
        for (var pos : BlockPos.betweenClosed(min.offset(-1, 0, -1), max.offset(1, 0, 1))) {
            if (!level.isLoaded(pos)) continue;
            var state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof DoorBlock) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER)
                continue;
            if (!PermanentJails.isPrisonDoor(state)) unsuitable = pos.immutable();
            else if (PermanentJails.completeDoor(level, pos)) doors.add(pos.immutable());
            else add(findings, Problem.DOOR_INCOMPLETE, pos);
        }
        var stands = new HashSet<BlockPos>();
        slots.forEach(slot -> stands.add(slot.stand()));
        stands.addAll(known.values());
        CellInteriorScanner.Probe probe = (kind, pos) -> switch (kind) {
            case PASSABLE_FLOOR -> level.isLoaded(pos) && SafeCustodyDestination.isStructurallySafeStand(level, pos);
            case CEILING_CLEAR -> level.isLoaded(pos) && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
            case PRISON_DOOR -> doors.contains(pos);
        };
        for (var pos : BlockPos.betweenClosed(min, max)) {
            var state = level.getBlockState(pos);
            if (!PermanentJails.sleepingBlock(state) || state.getValue(BedBlock.PART) != BedPart.FOOT) continue;
            var bed = pos.immutable();
            if (!beds.add(bed)) continue;
            var head = PermanentJails.bedHead(level, bed);
            if (head == null || !room.contains(head)) {
                add(findings, Problem.BED_INCOMPLETE, bed);
                continue;
            }
            var own = known.get(bed);
            if (own != null) stands.remove(own);
            var found = CellInteriorScanner.inspect(probe, min, max, bed, head, stands);
            var cell = keep(probe, found.cell(), own);
            if (cell == null) {
                var problem = switch (found.failure()) {
                    case OPEN_ROOM -> Problem.OPEN_ROOM;
                    case TOO_LARGE -> Problem.ROOM_TOO_LARGE;
                    case NO_STAND -> Problem.NO_STAND;
                    case LOW_CEILING -> Problem.LOW_CEILING;
                    default -> unsuitable != null ? Problem.DOOR_UNSUITABLE : doors.isEmpty() ? Problem.NO_DOOR
                            : Problem.ROOM_HAS_NO_DOOR;
                };
                add(findings, problem, problem == Problem.DOOR_UNSUITABLE ? unsuitable : found.at());
            } else if (taken.contains(cell.door()) || taken.contains(bed)) {
                add(findings, Problem.OVERLAPS, bed);
            } else if (others.stream().anyMatch(other -> other.contains(bed) && other.contains(cell.stand())
                    && volume(other) <= volume(room))) {
                add(findings, Problem.OTHER_ROOM, bed);
            } else if (slots.size() >= PermanentJail.MAX_SLOTS) {
                add(findings, Problem.TOO_MANY, bed);
            } else {
                stands.add(cell.stand());
                slots.add(new PermanentJail.Slot(slots.size(), cell.stand(), cell.door(), true, cell.min(), cell.max(), bed));
            }
        }
    }

    /** The place somebody already stands in outranks a better-centred one. */
    private static CellInteriorScanner.DiscoveredCell keep(CellInteriorScanner.Probe probe,
                                                           @Nullable CellInteriorScanner.DiscoveredCell cell,
                                                           @Nullable BlockPos own) {
        return cell == null || own == null || !JailBounds.overlaps(cell.min(), cell.max(), own, own)
                || !probe.test(CellInteriorScanner.Probe.Kind.PASSABLE_FLOOR, own) ? cell
                : new CellInteriorScanner.DiscoveredCell(own, cell.door(), cell.min(), cell.max());
    }

    private static long volume(PrisonRooms.Room room) {
        var size = room.max().subtract(room.min()).offset(1, 1, 1);
        return (long) size.getX() * size.getY() * size.getZ();
    }

    /** Which cells share a way out, and where it ends. */
    record Egress(@Nullable BlockPos exit, Set<Integer> reachable, List<Finding> findings) {}

    private record Route(Set<Integer> cells, @Nullable BlockPos exit) {}

    static Egress egress(ServerLevel level, BlockPos min, BlockPos max, List<PermanentJail.Slot> slots,
                         @Nullable BlockPos required, boolean outdoors) {
        var findings = new ArrayList<Finding>();
        Map<Integer, BlockPos> access = new LinkedHashMap<>();
        for (var slot : slots) {
            var door = slot.door();
            if (door == null) {
                add(findings, Problem.ROOM_HAS_NO_DOOR, slot.stand());
                continue;
            }
            if (!PermanentJails.completeDoor(level, door)) {
                add(findings, Problem.DOOR_INCOMPLETE, door);
                continue;
            }
            Direction normal = level.getBlockState(door).getValue(DoorBlock.FACING);
            var front = door.relative(normal);
            var back = door.relative(normal.getOpposite());
            boolean inFront = slot.containsInterior(front);
            if (inFront == slot.containsInterior(back)) {
                add(findings, Problem.DOOR_BLOCKED, door);
            } else if (!SafeCustodyDestination.isStructurallySafeStand(level, front)) {
                add(findings, Problem.DOOR_BLOCKED, front);
            } else if (!SafeCustodyDestination.isStructurallySafeStand(level, back)) {
                add(findings, Problem.DOOR_BLOCKED, back);
            } else access.put(slot.index(), inFront ? back : front);
        }
        Route best = null;
        var open = new LinkedHashMap<>(access);
        while (!open.isEmpty()) {
            var route = walk(level, min, max, slots, open, required, outdoors);
            open.keySet().removeAll(route.cells());
            if (route.exit() != null && (best == null || route.cells().size() > best.cells().size())) best = route;
            else if (route.exit() == null)
                for (int cell : route.cells()) add(findings, Problem.NO_EXIT, access.get(cell));
        }
        if (best == null) return new Egress(null, Set.of(), List.copyOf(findings));
        for (int cell : access.keySet()) {
            if (!best.cells().contains(cell)) add(findings, Problem.NO_EXIT, access.get(cell));
        }
        return new Egress(best.exit(), Set.copyOf(best.cells()), List.copyOf(findings));
    }

    /** One connected corridor. Never crosses a cell, a locked door or unloaded ground. */
    private static Route walk(ServerLevel level, BlockPos min, BlockPos max, List<PermanentJail.Slot> slots,
                              Map<Integer, BlockPos> open, @Nullable BlockPos required, boolean outdoors) {
        int reach = outdoors ? OUTDOOR_REACH : 2;
        int rise = outdoors ? 12 : 0;
        var queue = new ArrayDeque<BlockPos>();
        var visited = new HashSet<BlockPos>();
        queue.add(open.values().iterator().next());
        visited.add(queue.element());
        BlockPos near = null, sky = null;
        boolean street = outdoors && required == null;
        var waiting = new LinkedHashSet<>(open.values());
        while (!queue.isEmpty() && visited.size() <= 2048) {
            var current = queue.remove();
            waiting.remove(current);
            boolean outside = (current.getX() < min.getX() || current.getX() > max.getX()
                    || current.getZ() < min.getZ() || current.getZ() > max.getZ())
                    && !isIsolatedUpperBalcony(level, current, min.getY(), required);
            if ((outside || (required != null && required.equals(current)))
                    && near == null
                    && (required == null ? SafeCustodyDestination.isSafeStand(level, current)
                        : required.equals(current))) near = current;
            if (outside && street && sky == null && level.canSeeSky(current)
                    && SafeCustodyDestination.isSafeStand(level, current)) sky = current;
            if (waiting.isEmpty() && (street ? sky != null : near != null)) break;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                var adjacent = current.relative(dir);
                if (adjacent.getX() < min.getX() - reach || adjacent.getX() > max.getX() + reach
                        || adjacent.getZ() < min.getZ() - reach || adjacent.getZ() > max.getZ() + reach
                        || !level.isLoaded(adjacent)) continue;
                var state = level.getBlockState(adjacent);
                if (passableDoor(level, adjacent, state, dir)) {
                    for (int doorDy : new int[] { 0, -1 }) {
                        var landing = adjacent.relative(dir).above(doorDy);
                        if (doorDy == -1 && !level.getBlockState(adjacent.relative(dir).above()).getCollisionShape(
                                level, adjacent.relative(dir).above()).isEmpty()) {
                            continue;
                        }
                        if (level.isLoaded(landing) && !visited.contains(landing)
                                && SafeCustodyDestination.isStructurallySafeStand(level, landing)
                                && slots.stream().noneMatch(s -> s.containsInterior(landing))) {
                            visited.add(landing);
                            queue.add(landing);
                            break;
                        }
                    }
                    continue;
                }
                for (int offset = -1; offset <= 1; offset++) {
                    var step = adjacent.above(offset);
                    if (step.getY() < min.getY() - 1 - rise || step.getY() > max.getY() + rise || visited.contains(step)
                            || !SafeCustodyDestination.isStructurallySafeStand(level, step)) continue;
                    if (offset != 0) {
                        var clearance = (offset > 0 ? current : step).above(2);
                        if (!level.getBlockState(clearance).getCollisionShape(level, clearance).isEmpty()) continue;
                    }
                    if (slots.stream().anyMatch(s -> s.containsInterior(step))) continue;
                    visited.add(step);
                    queue.add(step);
                }
            }
        }
        var cells = new LinkedHashSet<Integer>();
        open.forEach((index, at) -> { if (visited.contains(at)) cells.add(index); });
        return new Route(cells, sky != null ? sky : near);
    }

    private static boolean passableDoor(ServerLevel level, BlockPos pos, BlockState state, Direction dir) {
        if (!(state.getBlock() instanceof DoorBlock) || !state.is(BlockTags.WOODEN_DOORS)
                || PermanentJails.isPrisonDoor(state) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || state.getValue(DoorBlock.FACING).getAxis() != dir.getAxis()) return false;
        var upper = level.getBlockState(pos.above());
        if (!upper.is(state.getBlock()) || upper.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER
                || upper.getValue(DoorBlock.FACING) != state.getValue(DoorBlock.FACING)
                || !state.canSurvive(level, pos)) return false;
        var lock = LockTargetNormalizer.forBlock(level, level.dimension().location(), pos);
        return LockService.at(CrimeWorldData.get(level.getServer()), lock).filter(l -> l.locked()).isEmpty();
    }

    /** Rejects upper-floor window ledges or roof balconies protruding outside X/Z bounds without ground bearing. */
    private static boolean isIsolatedUpperBalcony(ServerLevel level, BlockPos pos, int buildingMinY,
                                                  @Nullable BlockPos required) {
        if (required != null && required.equals(pos)) {
            return false;
        }
        if (pos.getY() <= buildingMinY + 2) {
            return false;
        }
        // High above the ground floor: require solid ground column continuing >= 2 blocks below (hillside terrain),
        // not a thin 1-block balcony or eave overhanging air!
        BlockPos under1 = pos.below();
        BlockPos under2 = pos.below(2);
        BlockPos under3 = pos.below(3);
        if (!level.isLoaded(under1) || level.isOutsideBuildHeight(under3)) {
            return true;
        }
        return level.getBlockState(under2).getCollisionShape(level, under2).isEmpty()
                || level.getBlockState(under3).getCollisionShape(level, under3).isEmpty();
    }
}
