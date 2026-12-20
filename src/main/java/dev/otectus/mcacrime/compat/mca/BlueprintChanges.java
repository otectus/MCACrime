package dev.otectus.mcacrime.compat.mca;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Receives MCA's building edits from {@code McaJusticeMixinPlugin}. The callback runs inside MCA's own method, so it
 * only remembers which village was touched. Nothing is read or changed until the next server tick.
 */
public final class BlueprintChanges {
    private static final int LIMIT = 512;
    private static final ArrayDeque<Change> changes = new ArrayDeque<>();

    private BlueprintChanges() {}

    /** @param owner MCA's village manager or village; @param hint a village, a position inside one, or its id */
    public record Change(WeakReference<Object> owner, @Nullable Object hint) {
        private boolean same(Object otherOwner, @Nullable Object otherHint) {
            return owner.get() == otherOwner && java.util.Objects.equals(hint, otherHint);
        }

        @Nullable
        public ServerLevel level(MinecraftServer server) {
            var source = owner.get();
            if (source == null) return null;
            var direct = McaHandles.levelOf(server, source);
            if (direct != null) return direct;
            int id = McaHandles.villageIdOf(source);
            if (id >= 0) for (var level : server.getAllLevels()) {
                if (McaHandles.village(level, id) == source) return level;
            }
            return null;
        }

        /** The affected village id, or -1. */
        public int village(ServerLevel level) {
            if (hint instanceof BlockPos pos) {
                var exact = McaHandles.villageAt(level, pos);
                return exact.isPresent() ? exact.getAsInt() : McaHandles.nearestVillageId(level, pos, 64).orElse(-1);
            }
            if (hint instanceof Integer id) return id;
            return McaHandles.villageIdOf(owner.get());
        }
    }

    /** Called from instrumented MCA code. Must never throw. */
    public static void touched(Object owner, @Nullable Object hint) {
        try {
            Object key = hint instanceof BlockPos pos ? pos.immutable() : hint;
            if (key != null && !(key instanceof BlockPos)) {
                int id = McaHandles.villageIdOf(key);
                key = id >= 0 ? id : null;
            }
            synchronized (changes) {
                for (var change : changes) if (change.same(owner, key)) return;
                if (changes.size() < LIMIT) changes.add(new Change(new WeakReference<>(owner), key));
            }
        } catch (Throwable ignored) {
            // The slow sweep finds whatever this missed.
        }
    }

    public static List<Change> drain(int limit) {
        synchronized (changes) {
            var result = new ArrayList<Change>();
            while (result.size() < limit && !changes.isEmpty()) result.add(changes.remove());
            return result;
        }
    }

    public static void clear() {
        synchronized (changes) {
            changes.clear();
        }
    }
}
