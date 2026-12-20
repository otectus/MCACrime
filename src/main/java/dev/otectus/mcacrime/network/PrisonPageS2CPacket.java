package dev.otectus.mcacrime.network;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import dev.otectus.mcacrime.McaCrime;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record PrisonPageS2CPacket(UUID context, String village, String name, String status, String entrance,
        int page, int total, int filter, int free, int occupied, int reserved, int slots, int actions, String feedback, Cell cell, Detail detail) implements CustomPacketPayload {

    public static final Type<PrisonPageS2CPacket> TYPE = new Type<>(McaCrime.id("prison_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrisonPageS2CPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), PrisonPageS2CPacket::decode);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }


    /** One role-filtered row. Mutable identities and the approval snapshot stay on the server. */
    public record Detail(int tab, int index, int count, int flags, String title, String note, String state,
                         boolean visits, boolean bail, int opens, int closes) {
        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(tab);
            buf.writeVarInt(index);
            buf.writeVarInt(count);
            buf.writeVarInt(flags);
            buf.writeUtf(title, 256);
            buf.writeUtf(note, 256);
            buf.writeUtf(state, 64);
            buf.writeBoolean(visits);
            buf.writeBoolean(bail);
            buf.writeVarInt(opens);
            buf.writeVarInt(closes);
        }

        private static Detail read(FriendlyByteBuf buf) {
            return new Detail(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readUtf(256), buf.readUtf(256), buf.readUtf(64), buf.readBoolean(), buf.readBoolean(),
                    buf.readVarInt(), buf.readVarInt());
        }
    }

    /** Only the selected cell travels. Occupancy and structural health are independent. */
    public record Cell(int page, int index, BlockPos stand, BlockPos door, BlockPos bed, BlockPos min,
                       BlockPos max, BlockPos exit, String dimension, String health, String occupancy,
                       boolean disabled, boolean admitting) {
        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(page);
            buf.writeVarInt(index);
            buf.writeBlockPos(stand);
            buf.writeNullable(door, (output, pos) -> output.writeBlockPos(pos));
            buf.writeNullable(bed, (output, pos) -> output.writeBlockPos(pos));
            buf.writeBlockPos(min);
            buf.writeBlockPos(max);
            buf.writeBlockPos(exit);
            buf.writeUtf(dimension, 256);
            buf.writeUtf(health, 32);
            buf.writeUtf(occupancy, 32);
            buf.writeBoolean(disabled);
            buf.writeBoolean(admitting);
        }

        private static Cell read(FriendlyByteBuf buf) {
            return new Cell(buf.readVarInt(), buf.readVarInt(), buf.readBlockPos(),
                    buf.readNullable(input -> input.readBlockPos()), buf.readNullable(input -> input.readBlockPos()),
                    buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos(), buf.readUtf(256),
                    buf.readUtf(32), buf.readUtf(32), buf.readBoolean(), buf.readBoolean());
        }
    }

    public static void encode(PrisonPageS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.context);
        buf.writeUtf(msg.village, 160);
        buf.writeUtf(msg.name, 160);
        buf.writeUtf(msg.status, 160);
        buf.writeUtf(msg.entrance, 160);
        buf.writeVarInt(msg.page);
        buf.writeVarInt(msg.total);
        buf.writeVarInt(msg.filter);
        buf.writeVarInt(msg.free);
        buf.writeVarInt(msg.occupied);
        buf.writeVarInt(msg.reserved);
        buf.writeVarInt(msg.slots);
        buf.writeVarInt(msg.actions);
        buf.writeUtf(msg.feedback, 160);
        buf.writeNullable(msg.cell, (out, cell) -> cell.write(out));
        buf.writeNullable(msg.detail, (out, detail) -> detail.write(out));
    }

    public static PrisonPageS2CPacket decode(FriendlyByteBuf buf) {
        return new PrisonPageS2CPacket(buf.readUUID(), buf.readUtf(160), buf.readUtf(160), buf.readUtf(160), buf.readUtf(160), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(160), buf.readNullable(Cell::read), buf.readNullable(Detail::read));
    }
}
