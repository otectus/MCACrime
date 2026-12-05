package dev.otectus.mcacrime.guard;

import dev.otectus.mcacrime.TestPaths;
import dev.otectus.mcacrime.network.GuardStatusS2CPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardPatrolSupportTest {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    @Test
    void guardRanksAdvanceAtExpectedThresholds() {
        assertEquals(GuardRank.RECRUIT, GuardRank.forCompleted(0));
        assertEquals(GuardRank.RECRUIT, GuardRank.forCompleted(2));
        assertEquals(GuardRank.WATCHMAN, GuardRank.forCompleted(3));
        assertEquals(GuardRank.CONSTABLE, GuardRank.forCompleted(8));
        assertEquals(GuardRank.SERGEANT, GuardRank.forCompleted(15));
        assertEquals(GuardRank.CAPTAIN, GuardRank.forCompleted(30));
    }

    @Test
    void commissionTracksCompletedTasksAndReinstatesCleanly() {
        UUID officer = UUID.randomUUID();
        GuardCommission base = new GuardCommission(officer, OVERWORLD, 4, GuardCommission.Status.ACTIVE, 1,
                10L, 0L, true, "", "Oakvale");
        GuardCommission promoted = base.withCompletedTask().withCompletedTask().withCompletedTask();
        assertEquals(3, promoted.completedTasks());
        assertEquals(GuardRank.WATCHMAN, promoted.rank());

        GuardCommission suspended = promoted.end(GuardCommission.Status.SUSPENDED, 50L, "mcacrime.guard.note");
        assertFalse(suspended.active());
        GuardCommission reinstated = suspended.reinstate();
        assertTrue(reinstated.active());
        assertEquals(3, reinstated.completedTasks());

        CompoundTag saved = reinstated.save();
        assertEquals(reinstated, GuardCommission.load(saved));
    }

    @Test
    void taskPreservesLabelsAcrossWaypointResnapAndSave() {
        UUID officer = UUID.randomUUID();
        GuardTask task = new GuardTask(UUID.randomUUID(), OVERWORLD, 4, GuardTask.Kind.PATROL, null, null,
                List.of(new BlockPos(10, 64, 10), new BlockPos(20, 64, 20)),
                List.of("Bakery Approach", "North Watch"),
                0, officer, GuardTask.State.ACCEPTED, 100L, 5000L, 1);
        BlockPos snapped = new BlockPos(22, 65, 20);
        GuardTask updated = task.withWaypoint(1, snapped);
        assertEquals(snapped, updated.waypoints().get(1));
        assertEquals("North Watch", updated.labelAt(1));
        assertEquals(2, updated.revision());
        assertEquals(updated, GuardTask.load(updated.save()));
    }

    @Test
    void cardinalDirectionCoversAllCompassesAndHere() {
        BlockPos origin = new BlockPos(0, 64, 0);
        assertEquals("•", PatrolPointFinder.cardinalDirection(origin, origin));
        assertEquals("N", PatrolPointFinder.cardinalDirection(origin, new BlockPos(0, 64, -10)));
        assertEquals("NE", PatrolPointFinder.cardinalDirection(origin, new BlockPos(10, 64, -10)));
        assertEquals("E", PatrolPointFinder.cardinalDirection(origin, new BlockPos(10, 64, 0)));
        assertEquals("S", PatrolPointFinder.cardinalDirection(origin, new BlockPos(0, 64, 10)));
        assertEquals("W", PatrolPointFinder.cardinalDirection(origin, new BlockPos(-10, 64, 0)));
    }

    @Test
    void guardStatusPacketRoundTripsEmptyAndPopulatedPayloads() {
        FriendlyByteBuf emptyBuf = new FriendlyByteBuf(Unpooled.buffer());
        GuardStatusS2CPacket.encode(emptyBuf, GuardStatusS2CPacket.empty());
        GuardStatusS2CPacket emptyDecoded = GuardStatusS2CPacket.decode(emptyBuf);
        assertFalse(emptyDecoded.hasCommission());
        assertNull(emptyDecoded.lastReachedPos());

        GuardStatusS2CPacket full = new GuardStatusS2CPacket(
                true, "active", true, "Oakvale", "mcacrime.guard.rank.watchman", 4, 12L,
                true, "abc12345", "patrol", OVERWORLD, "Visit 2 points", 3600L, 1,
                List.of(new BlockPos(1, 64, 2), new BlockPos(12, 65, -8)),
                List.of("Town Well", "East Gate"),
                40, new BlockPos(1, 64, 2));
        FriendlyByteBuf fullBuf = new FriendlyByteBuf(Unpooled.buffer());
        GuardStatusS2CPacket.encode(fullBuf, full);
        GuardStatusS2CPacket decoded = GuardStatusS2CPacket.decode(fullBuf);
        assertEquals(full, decoded);
        assertNotEquals(emptyDecoded, decoded);
    }

    @Test
    void guardStoreFreshSentinelDoesNotOverflowCooldownArithmetic() throws Exception {
        GuardStore store = new GuardStore(() -> true, () -> { });
        UUID officer = UUID.randomUUID();
        assertEquals(Long.MIN_VALUE, store.lastPatrol(officer));
        assertEquals(Long.MIN_VALUE, store.lastHandover(officer, UUID.randomUUID()));

        String source = Files.readString(
                TestPaths.sources("dev", "otectus", "mcacrime", "guard", "GuardService.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("lastPatrol == Long.MIN_VALUE || now - lastPatrol >= patrolCooldownTicks()"));
        assertTrue(source.contains("lastHandover != Long.MIN_VALUE && now - lastHandover < REPEAT_HANDOVER_TICKS"));
    }
}
