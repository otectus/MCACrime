package dev.otectus.mcacrime.guard;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The guard service's persisted half (0.8.0 review G, schema 19). */
class GuardStoreTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    @Test
    void commissionsTasksAndReceiptsRoundTrip() {
        GuardStore store = new GuardStore(() -> true, () -> { });
        UUID officer = UUID.randomUUID();
        GuardCommission commission = new GuardCommission(officer, OVERWORLD, 3, GuardCommission.Status.ACTIVE, 1,
                100L, 0L, true, "", "Oakvale");
        GuardTask task = new GuardTask(UUID.randomUUID(), OVERWORLD, 3, GuardTask.Kind.PATROL, null, null,
                List.of(new BlockPos(1, 64, 1), new BlockPos(9, 64, 9)), 1, officer, GuardTask.State.ACCEPTED, 100L,
                10_000L, 2);
        GuardReward reward = new GuardReward(task.id(), officer, 6L, 0L, "patrol", "", 120L);
        assertTrue(store.put(commission));
        assertTrue(store.put(task));
        assertTrue(store.record(reward));
        store.noteHandover(officer, UUID.randomUUID(), 130L);

        CompoundTag root = new CompoundTag();
        store.save(root);
        GuardStore loaded = new GuardStore(() -> true, () -> { });
        loaded.load(root, (what, tag) -> { throw new AssertionError("quarantined " + what); });
        assertEquals(commission, loaded.commission(officer));
        assertEquals(task, loaded.task(task.id()));
        assertEquals(reward, loaded.reward(task.id()));
    }

    @Test
    void aTaskIsPaidOnce() {
        GuardStore store = new GuardStore(() -> true, () -> { });
        UUID officer = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        assertTrue(store.record(new GuardReward(taskId, officer, 4L, 0L, "recover", "", 1L)));
        assertFalse(store.record(new GuardReward(taskId, officer, 4L, 0L, "recover", "", 2L)),
                "a second receipt for the same task is the double payment the store refuses");
        assertEquals(1, store.rewardsFor(officer).size());
    }

    @Test
    void aReadOnlyWorldRecordsNothing() {
        GuardStore store = new GuardStore(() -> false, () -> { });
        assertFalse(store.record(new GuardReward(UUID.randomUUID(), UUID.randomUUID(), 1L, 0L, "patrol", "", 0L)));
        assertFalse(store.put(new GuardCommission(UUID.randomUUID(), OVERWORLD, 1, GuardCommission.Status.ACTIVE, 0,
                0L, 0L, false, "", "")));
    }
}
