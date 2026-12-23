package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.facility.PrisonExitSelection;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.UUID;

/** Client -> server intent during manual prison release exit selection. */
public record PrisonExitSelectC2SPacket(UUID token, int action, @Nullable BlockPos pos) implements CustomPacketPayload {

    public static final int ACTION_CANCEL = 0;
    public static final int ACTION_SELECT_FLOOR = 1;
    public static final int ACTION_CONFIRM = 2;

    public static final Type<PrisonExitSelectC2SPacket> TYPE = new Type<>(McaCrime.id("prison_exit_select"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrisonExitSelectC2SPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), PrisonExitSelectC2SPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(PrisonExitSelectC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.token);
        buf.writeVarInt(msg.action);
        buf.writeNullable(msg.pos, (out, p) -> out.writeBlockPos(p));
    }

    public static PrisonExitSelectC2SPacket decode(FriendlyByteBuf buf) {
        return new PrisonExitSelectC2SPacket(
                buf.readUUID(),
                buf.readVarInt(),
                buf.readNullable(in -> in.readBlockPos()));
    }

    public static void handle(PrisonExitSelectC2SPacket msg, IPayloadContext ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.CASE_REGISTRY, sender -> {
            switch (msg.action) {
                case ACTION_CANCEL -> PrisonExitSelection.handleCancel(sender, msg.token);
                case ACTION_SELECT_FLOOR -> PrisonExitSelection.handleFloorClick(sender, msg.token, msg.pos);
                case ACTION_CONFIRM -> PrisonExitSelection.handleConfirm(sender, msg.token);
                default -> { }
            }
        });
    }
}
