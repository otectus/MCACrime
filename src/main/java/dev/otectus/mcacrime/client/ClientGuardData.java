package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.network.GuardStatusS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Client-side cache of the local player's guard commission and active patrol/task state (0.8.1).
 * Display-only; fed solely by {@link GuardStatusS2CPacket}.
 */
public final class ClientGuardData {

    private static volatile GuardStatusS2CPacket current = GuardStatusS2CPacket.empty();
    private static volatile long localTicksRemaining = 0L;
    private static volatile int localPingTicks = 0;
    private static volatile int celebrationTicks = 0;
    @Nullable
    private static volatile BlockPos celebrationPos = null;
    @Nullable
    private static volatile ResourceLocation celebrationDimension = null;

    private ClientGuardData() {
    }

    public static void update(GuardStatusS2CPacket packet) {
        GuardStatusS2CPacket safe = packet == null ? GuardStatusS2CPacket.empty() : packet;
        current = safe;
        localTicksRemaining = safe.ticksRemaining();
        if (safe.pingTicks() > 0) {
            localPingTicks = safe.pingTicks();
        } else if (!safe.hasTask()) {
            localPingTicks = 0;
        }
        if (safe.lastReachedPos() != null) {
            celebrationPos = safe.lastReachedPos();
            celebrationDimension = safe.taskDimension();
            celebrationTicks = 40;
        }
    }

    public static void clear() {
        current = GuardStatusS2CPacket.empty();
        localTicksRemaining = 0L;
        localPingTicks = 0;
        celebrationTicks = 0;
        celebrationPos = null;
        celebrationDimension = null;
    }

    public static void tick() {
        if (localTicksRemaining > 0L) {
            localTicksRemaining--;
        }
        if (localPingTicks > 0) {
            localPingTicks--;
        }
        if (celebrationTicks > 0) {
            celebrationTicks--;
            if (celebrationTicks == 0) {
                celebrationPos = null;
                celebrationDimension = null;
            }
        }
    }

    public static GuardStatusS2CPacket current() {
        return current;
    }

    public static boolean hasCommission() {
        return current.hasCommission();
    }

    public static boolean onDuty() {
        return current.onDuty();
    }

    public static boolean hasTask() {
        return current.hasTask();
    }

    public static boolean isPatrol() {
        return current.hasTask() && "patrol".equals(current.taskKind());
    }

    public static String villageName() {
        return current.villageName();
    }

    public static String rankKey() {
        return current.rankKey();
    }

    public static int completedTasks() {
        return current.completedTasks();
    }

    public static long unpaidEmeralds() {
        return current.unpaidEmeralds();
    }

    public static String taskKind() {
        return current.taskKind();
    }

    public static ResourceLocation taskDimension() {
        return current.taskDimension();
    }

    public static String taskSummary() {
        return current.taskSummary();
    }

    public static long ticksRemaining() {
        return localTicksRemaining;
    }

    public static int progress() {
        return current.progress();
    }

    public static List<BlockPos> waypoints() {
        return current.waypoints();
    }

    public static String labelAt(int index) {
        List<String> labels = current.waypointLabels();
        return index >= 0 && index < labels.size() ? labels.get(index) : "";
    }

    @Nullable
    public static BlockPos nextWaypoint() {
        List<BlockPos> pts = current.waypoints();
        int idx = current.progress();
        return idx >= 0 && idx < pts.size() ? pts.get(idx) : null;
    }

    public static boolean pingActive() {
        return localPingTicks > 0;
    }

    public static int pingTicks() {
        return localPingTicks;
    }

    @Nullable
    public static BlockPos celebrationPos() {
        return celebrationTicks > 0 ? celebrationPos : null;
    }

    @Nullable
    public static ResourceLocation celebrationDimension() {
        return celebrationTicks > 0 ? celebrationDimension : null;
    }
}
