package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import javax.annotation.Nullable;
import java.util.UUID;

/** Server -> client sync of the active manual prison release exit selection overlay. */
public record PrisonExitSelectS2CPacket(boolean active, UUID token, String prisonName, String dimension,
                                        @Nullable BlockPos currentExit, @Nullable BlockPos previewFloor,
                                        @Nullable BlockPos previewFeet, boolean valid, String reasonCode,
                                        int remainingTicks) implements CustomPacketPayload {

    public static final Type<PrisonExitSelectS2CPacket> TYPE = new Type<>(McaCrime.id("prison_exit_select_sync"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrisonExitSelectS2CPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), PrisonExitSelectS2CPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static PrisonExitSelectS2CPacket inactive() {
        return new PrisonExitSelectS2CPacket(false, new UUID(0L, 0L), "", "", null, null, null, false, "", 0);
    }

    public static void encode(PrisonExitSelectS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.active);
        buf.writeUUID(msg.token);
        buf.writeUtf(msg.prisonName, 160);
        buf.writeUtf(msg.dimension, 256);
        buf.writeNullable(msg.currentExit, (out, pos) -> out.writeBlockPos(pos));
        buf.writeNullable(msg.previewFloor, (out, pos) -> out.writeBlockPos(pos));
        buf.writeNullable(msg.previewFeet, (out, pos) -> out.writeBlockPos(pos));
        buf.writeBoolean(msg.valid);
        buf.writeUtf(msg.reasonCode, 64);
        buf.writeVarInt(msg.remainingTicks);
    }

    public static PrisonExitSelectS2CPacket decode(FriendlyByteBuf buf) {
        return new PrisonExitSelectS2CPacket(
                buf.readBoolean(),
                buf.readUUID(),
                buf.readUtf(160),
                buf.readUtf(256),
                buf.readNullable(in -> in.readBlockPos()),
                buf.readNullable(in -> in.readBlockPos()),
                buf.readNullable(in -> in.readBlockPos()),
                buf.readBoolean(),
                buf.readUtf(64),
                buf.readVarInt());
    }
}
