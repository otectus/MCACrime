package dev.otectus.mcacrime.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.UUID;
import java.util.function.Supplier;

/** Server -> client sync of the active manual prison release exit selection overlay. */
public record PrisonExitSelectS2CPacket(boolean active, UUID token, String prisonName, String dimension,
                                        @Nullable BlockPos currentExit, @Nullable BlockPos previewFloor,
                                        @Nullable BlockPos previewFeet, boolean valid, String reasonCode,
                                        int remainingTicks) {

    public static PrisonExitSelectS2CPacket inactive() {
        return new PrisonExitSelectS2CPacket(false, new UUID(0L, 0L), "", "", null, null, null, false, "", 0);
    }

    public static void encode(PrisonExitSelectS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.active);
        buf.writeUUID(msg.token);
        buf.writeUtf(msg.prisonName, 160);
        buf.writeUtf(msg.dimension, 256);
        buf.writeNullable(msg.currentExit, FriendlyByteBuf::writeBlockPos);
        buf.writeNullable(msg.previewFloor, FriendlyByteBuf::writeBlockPos);
        buf.writeNullable(msg.previewFeet, FriendlyByteBuf::writeBlockPos);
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
                buf.readNullable(FriendlyByteBuf::readBlockPos),
                buf.readNullable(FriendlyByteBuf::readBlockPos),
                buf.readNullable(FriendlyByteBuf::readBlockPos),
                buf.readBoolean(),
                buf.readUtf(64),
                buf.readVarInt());
    }

    public static void handle(PrisonExitSelectS2CPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.setPacketHandled(true);
        if (context.getDirection().getReceptionSide().isClient()) {
            context.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> dev.otectus.mcacrime.client.ClientPrisonExitSelection.accept(msg)));
        }
    }
}
