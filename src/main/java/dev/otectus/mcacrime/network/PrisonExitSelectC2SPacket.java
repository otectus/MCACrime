package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.facility.PrisonExitSelection;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import javax.annotation.Nullable;
import java.util.UUID;
import java.util.function.Supplier;

/** Client -> server intent during manual prison release exit selection. */
public record PrisonExitSelectC2SPacket(UUID token, int action, @Nullable BlockPos pos) {

    public static final int ACTION_CANCEL = 0;
    public static final int ACTION_SELECT_FLOOR = 1;
    public static final int ACTION_CONFIRM = 2;

    public static void encode(PrisonExitSelectC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.token);
        buf.writeVarInt(msg.action);
        buf.writeNullable(msg.pos, FriendlyByteBuf::writeBlockPos);
    }

    public static PrisonExitSelectC2SPacket decode(FriendlyByteBuf buf) {
        return new PrisonExitSelectC2SPacket(
                buf.readUUID(),
                buf.readVarInt(),
                buf.readNullable(FriendlyByteBuf::readBlockPos));
    }

    public static void handle(PrisonExitSelectC2SPacket msg, Supplier<NetworkEvent.Context> ctx) {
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
