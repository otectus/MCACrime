package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Server to client: the officer's current guard commission and active task/patrol state (0.8.1).
 *
 * <p>Sent only to the officer themselves, on login, respawn, dimension change, task accept/advance/ping/abandon/
 * completion, and commission status changes. Display-only.
 */
public record GuardStatusS2CPacket(
        boolean hasCommission,
        String commissionStatus,
        boolean onDuty,
        String villageName,
        String rankKey,
        int completedTasks,
        long unpaidEmeralds,
        boolean hasTask,
        String taskId,
        String taskKind,
        ResourceLocation taskDimension,
        String taskSummary,
        long ticksRemaining,
        int progress,
        List<BlockPos> waypoints,
        List<String> waypointLabels,
        int pingTicks,
        @Nullable BlockPos lastReachedPos
) implements CustomPacketPayload {

    public static final int MAX_WAYPOINTS = 8;
    public static final ResourceLocation DEFAULT_DIMENSION = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    public static final Type<GuardStatusS2CPacket> TYPE = new Type<>(McaCrime.id("guard_status"));

    public static final StreamCodec<FriendlyByteBuf, GuardStatusS2CPacket> STREAM_CODEC = StreamCodec.of(
            GuardStatusS2CPacket::encode, GuardStatusS2CPacket::decode);

    public GuardStatusS2CPacket {
        commissionStatus = safeId(commissionStatus);
        villageName = safeDisplay(villageName);
        rankKey = safeId(rankKey);
        completedTasks = Math.max(0, completedTasks);
        unpaidEmeralds = Math.max(0L, unpaidEmeralds);
        taskId = safeId(taskId);
        taskKind = safeId(taskKind);
        taskDimension = taskDimension == null ? DEFAULT_DIMENSION : taskDimension;
        taskSummary = safeDisplay(taskSummary);
        ticksRemaining = Math.max(0L, ticksRemaining);
        progress = Math.max(0, progress);
        waypoints = waypoints == null ? List.of()
                : List.copyOf(waypoints.size() > MAX_WAYPOINTS ? waypoints.subList(0, MAX_WAYPOINTS) : waypoints);
        List<String> labels = new ArrayList<>();
        if (waypointLabels != null) {
            int limit = Math.min(MAX_WAYPOINTS, waypointLabels.size());
            for (int i = 0; i < limit; i++) {
                labels.add(safeDisplay(waypointLabels.get(i)));
            }
        }
        waypointLabels = List.copyOf(labels);
        pingTicks = Math.max(0, pingTicks);
    }

    public static GuardStatusS2CPacket empty() {
        return new GuardStatusS2CPacket(false, "", false, "", "", 0, 0L,
                false, "", "", DEFAULT_DIMENSION, "", 0L, 0, List.of(), List.of(), 0, null);
    }

    private static String safeId(@Nullable String raw) {
        if (raw == null) return "";
        return raw.length() > PacketBounds.MAX_ID_LENGTH ? raw.substring(0, PacketBounds.MAX_ID_LENGTH) : raw;
    }

    private static String safeDisplay(@Nullable String raw) {
        if (raw == null) return "";
        return raw.length() > PacketBounds.MAX_DISPLAY_LENGTH ? raw.substring(0, PacketBounds.MAX_DISPLAY_LENGTH) : raw;
    }

    public static void encode(FriendlyByteBuf buf, GuardStatusS2CPacket msg) {
        buf.writeBoolean(msg.hasCommission);
        buf.writeUtf(msg.commissionStatus, PacketBounds.MAX_ID_LENGTH);
        buf.writeBoolean(msg.onDuty);
        buf.writeUtf(msg.villageName, PacketBounds.MAX_DISPLAY_LENGTH);
        buf.writeUtf(msg.rankKey, PacketBounds.MAX_ID_LENGTH);
        buf.writeVarInt(msg.completedTasks);
        buf.writeVarLong(msg.unpaidEmeralds);
        buf.writeBoolean(msg.hasTask);
        buf.writeUtf(msg.taskId, PacketBounds.MAX_ID_LENGTH);
        buf.writeUtf(msg.taskKind, PacketBounds.MAX_ID_LENGTH);
        buf.writeResourceLocation(msg.taskDimension);
        buf.writeUtf(msg.taskSummary, PacketBounds.MAX_DISPLAY_LENGTH);
        buf.writeVarLong(msg.ticksRemaining);
        buf.writeVarInt(msg.progress);
        buf.writeVarInt(msg.waypoints.size());
        for (BlockPos pos : msg.waypoints) {
            buf.writeBlockPos(pos);
        }
        buf.writeVarInt(msg.waypointLabels.size());
        for (String label : msg.waypointLabels) {
            buf.writeUtf(label, PacketBounds.MAX_DISPLAY_LENGTH);
        }
        buf.writeVarInt(msg.pingTicks);
        buf.writeBoolean(msg.lastReachedPos != null);
        if (msg.lastReachedPos != null) {
            buf.writeBlockPos(msg.lastReachedPos);
        }
    }

    public static GuardStatusS2CPacket decode(FriendlyByteBuf buf) {
        boolean hasCommission = buf.readBoolean();
        String commissionStatus = buf.readUtf(PacketBounds.MAX_ID_LENGTH);
        boolean onDuty = buf.readBoolean();
        String villageName = buf.readUtf(PacketBounds.MAX_DISPLAY_LENGTH);
        String rankKey = buf.readUtf(PacketBounds.MAX_ID_LENGTH);
        int completedTasks = Math.max(0, buf.readVarInt());
        long unpaidEmeralds = Math.max(0L, buf.readVarLong());
        boolean hasTask = buf.readBoolean();
        String taskId = buf.readUtf(PacketBounds.MAX_ID_LENGTH);
        String taskKind = buf.readUtf(PacketBounds.MAX_ID_LENGTH);
        ResourceLocation taskDimension = PacketBounds.readResourceLocation(buf);
        String taskSummary = buf.readUtf(PacketBounds.MAX_DISPLAY_LENGTH);
        long ticksRemaining = Math.max(0L, buf.readVarLong());
        int progress = Math.max(0, buf.readVarInt());
        int wpCount = buf.readVarInt();
        if (wpCount < 0 || wpCount > MAX_WAYPOINTS) {
            throw new DecoderException("Invalid guard waypoint count: " + wpCount);
        }
        List<BlockPos> waypoints = new ArrayList<>(wpCount);
        for (int i = 0; i < wpCount; i++) {
            waypoints.add(buf.readBlockPos());
        }
        int labelCount = buf.readVarInt();
        if (labelCount < 0 || labelCount > MAX_WAYPOINTS) {
            throw new DecoderException("Invalid guard waypoint label count: " + labelCount);
        }
        List<String> labels = new ArrayList<>(labelCount);
        for (int i = 0; i < labelCount; i++) {
            labels.add(buf.readUtf(PacketBounds.MAX_DISPLAY_LENGTH));
        }
        int pingTicks = Math.max(0, buf.readVarInt());
        BlockPos lastReached = buf.readBoolean() ? buf.readBlockPos() : null;
        return new GuardStatusS2CPacket(hasCommission, commissionStatus, onDuty, villageName, rankKey,
                completedTasks, unpaidEmeralds, hasTask, taskId, taskKind, taskDimension, taskSummary,
                ticksRemaining, progress, waypoints, labels, pingTicks, lastReached);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
