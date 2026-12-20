package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.facility.JailRescan;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Synchronous subsystem costs in the disposable integrated test world, excluding rendering and unrelated tick work. */
final class PrisonProfile {
    private static void sample(String label, int count, Runnable work) {
        long[] samples = new long[count];
        for (int i = -10; i < count; i++) {
            long start = System.nanoTime();
            work.run();
            if (i >= 0) samples[i] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        System.out.println("PRISON_PROFILE " + label + " samples=" + count + " median_ns=" + samples[count / 2]
                + " p95_ns=" + samples[count * 95 / 100 - 1] + " max_ns=" + samples[count - 1]
                + " operations_per_second=" + (long) (1e9 / Arrays.stream(samples).average().orElseThrow()));
    }

    static void measure(ServerLevel level, PermanentJailStore store, PermanentJail jail) {
        var original = new CompoundTag();
        store.save(original);
        var large = original.copy();
        var rows = large.getList("permanentJails", 10);
        if (rows.size() != 1) throw new AssertionError("profile needs one live desk selection");
        for (int i = 1; i < 512; i++) {
            var pos = new BlockPos(100000 + 16 * i, 64, 100000);
            rows.add(new PermanentJail(new UUID(52, i), jail.dimension(), 0, PermanentJail.Origin.PLAYER_BUILT,
                    pos.west(), pos.east(4), pos, List.of(new PermanentJail.Slot(0, pos.east(), pos, true)),
                    0, PermanentJail.State.ACTIVE, "Jail " + i, 20, List.of()).save());
        }
        Runnable tick = () -> PermanentJails.tick(level.getServer());
        int chunks = level.getChunkSource().getLoadedChunksCount();
        try {
            sample("single_tick", 256, tick);
            store.load(large, (key, row) -> { throw new AssertionError(key); });
            if (store.jails().size() != 512) throw new AssertionError("profile load lost rows");
            sample("512_tick", 512, tick);
            sample("512_tick_with_scan", 64, () -> {
                tick.run();
                JailRescan.preview(level, jail).orElseThrow();
            });
            if (level.getChunkSource().getLoadedChunksCount() > chunks) throw new AssertionError("profile loaded chunks");
        } finally {
            store.load(original, (key, row) -> { throw new AssertionError(key); });
        }
        if (!jail.equals(store.jail(jail.id()))) throw new AssertionError("desk selection changed");
    }
}
