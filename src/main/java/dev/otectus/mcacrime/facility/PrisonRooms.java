package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Groups the rooms MCA calls a prison into facilities. MCA 7.8 registers every cell as a room of its own, older
 * builds register the whole building once, and one jail has to come out of both.
 */
public final class PrisonRooms {
    static final int MAX_ROOMS = 16;
    static final long MAX_VOLUME = 16384;

    private PrisonRooms() {}

    /** One MCA room exactly as MCA measured it. The id alone never proves identity. */
    public record Room(int id, BlockPos min, BlockPos max) {
        public Room {
            min = min.immutable();
            max = max.immutable();
        }

        static Room of(McaHandles.BuildingView view) {
            return new Room(view.id(), view.min(), view.max());
        }

        boolean matches(McaHandles.BuildingView view) {
            return view.id() == id && view.min().equals(min) && view.max().equals(max);
        }

        boolean contains(BlockPos pos) {
            return JailBounds.overlaps(min, max, pos, pos);
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putInt("id", id);
            tag.putLong("min", min.asLong());
            tag.putLong("max", max.asLong());
            return tag;
        }

        static Room load(CompoundTag tag) {
            if (!tag.contains("id", Tag.TAG_INT) || tag.getInt("id") < 0 || !tag.contains("min", Tag.TAG_LONG)
                    || !tag.contains("max", Tag.TAG_LONG)) return null;
            var room = new Room(tag.getInt("id"), BlockPos.of(tag.getLong("min")), BlockPos.of(tag.getLong("max")));
            return JailBounds.bounded(room.min(), room.max(), MAX_VOLUME) ? room : null;
        }
    }

    static boolean prison(McaHandles.BuildingView view) {
        return "prison".equals(view.type());
    }

    static BlockPos min(List<Room> rooms) {
        var min = rooms.get(0).min();
        for (var room : rooms) min = lower(min, room.min());
        return min;
    }

    static BlockPos max(List<Room> rooms) {
        var max = rooms.get(0).max();
        for (var room : rooms) max = upper(max, room.max());
        return max;
    }

    static BlockPos lower(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
    }

    static BlockPos upper(BlockPos a, BlockPos b) {
        return new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
    }

    /** Prison rooms of one MCA structure, or separated by no more than a wall, are one facility. Order is stable. */
    static List<List<Room>> facilities(List<McaHandles.BuildingView> buildings) {
        var open = new ArrayList<>(buildings.stream().filter(PrisonRooms::prison)
                .filter(b -> JailBounds.bounded(b.min(), b.max(), MAX_VOLUME))
                .sorted(Comparator.comparingInt(McaHandles.BuildingView::id)).toList());
        var result = new ArrayList<List<Room>>();
        while (!open.isEmpty()) {
            var group = new ArrayList<McaHandles.BuildingView>();
            group.add(open.remove(0));
            for (int i = 0; i < group.size(); i++) {
                var from = group.get(i);
                for (var iterator = open.iterator(); iterator.hasNext() && group.size() < MAX_ROOMS; ) {
                    var next = iterator.next();
                    boolean linked = from.structure() >= 0 && from.structure() == next.structure()
                            || JailBounds.adjacent(from.min(), from.max(), next.min(), next.max());
                    if (!linked) continue;
                    var min = next.min();
                    var max = next.max();
                    for (var member : group) {
                        min = lower(min, member.min());
                        max = upper(max, member.max());
                    }
                    if (!JailBounds.bounded(min, max, MAX_VOLUME)) continue;
                    group.add(next);
                    iterator.remove();
                }
            }
            group.sort(Comparator.comparingInt(McaHandles.BuildingView::id));
            result.add(group.stream().map(Room::of).toList());
        }
        return List.copyOf(result);
    }
}
