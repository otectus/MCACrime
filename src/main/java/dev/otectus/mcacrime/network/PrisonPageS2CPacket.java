package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public record PrisonPageS2CPacket(UUID context, String village, String name, String status, String entrance,
        @Nullable BlockPos manualExit, String exitFallback,
        int page, int total, int filter,
        int free, int occupied, int reserved, int slots,
        int ready, int damaged, int unloaded, int disabled,
        int actions, String feedback, @Nullable Feedback notice,
        @Nullable Cell cell, @Nullable Detail detail) implements CustomPacketPayload {

    public static final Type<PrisonPageS2CPacket> TYPE = new Type<>(McaCrime.id("prison_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrisonPageS2CPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), PrisonPageS2CPacket::decode);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    /**
     * Server-authoritative structured localized feedback. Travels as translation keys plus plain
     * language-neutral arguments so each client translates the summary and actionable hint in its own locale.
     */
    public record Feedback(String kind, String key, List<String> args, String hintKey, List<String> hintArgs) {
        public static final int MAX_ARGS = 6;

        public Feedback {
            kind = clamp(kind, 16);
            key = clamp(key, 128);
            args = clampArgs(args);
            hintKey = clamp(hintKey, 128);
            hintArgs = clampArgs(hintArgs);
        }

        private static String clamp(@Nullable String value, int limit) {
            if (value == null) return "";
            return value.length() > limit ? value.substring(0, limit) : value;
        }

        private static List<String> clampArgs(@Nullable List<String> raw) {
            if (raw == null || raw.isEmpty()) return List.of();
            List<String> out = new ArrayList<>(Math.min(raw.size(), MAX_ARGS));
            for (int i = 0; i < raw.size() && i < MAX_ARGS; i++) {
                out.add(clamp(raw.get(i), 128));
            }
            return List.copyOf(out);
        }

        public boolean hasSummary() {
            return !key.isEmpty();
        }

        public boolean hasHint() {
            return !hintKey.isEmpty();
        }

        public boolean isError() {
            return "error".equals(kind);
        }

        public boolean isSuccess() {
            return "success".equals(kind);
        }

        public Component summary() {
            return key.isEmpty() ? Component.empty() : Component.translatable(key, args.toArray());
        }

        public Component hint() {
            return hintKey.isEmpty() ? Component.empty() : Component.translatable(hintKey, hintArgs.toArray());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(kind, 16);
            buf.writeUtf(key, 128);
            buf.writeVarInt(args.size());
            for (String arg : args) {
                buf.writeUtf(arg, 128);
            }
            buf.writeUtf(hintKey, 128);
            buf.writeVarInt(hintArgs.size());
            for (String arg : hintArgs) {
                buf.writeUtf(arg, 128);
            }
        }

        private static Feedback read(FriendlyByteBuf buf) {
            String kind = buf.readUtf(16);
            String key = buf.readUtf(128);
            int argCount = Math.max(0, Math.min(buf.readVarInt(), MAX_ARGS));
            List<String> args = new ArrayList<>(argCount);
            for (int i = 0; i < argCount; i++) {
                args.add(buf.readUtf(128));
            }
            String hintKey = buf.readUtf(128);
            int hintCount = Math.max(0, Math.min(buf.readVarInt(), MAX_ARGS));
            List<String> hintArgs = new ArrayList<>(hintCount);
            for (int i = 0; i < hintCount; i++) {
                hintArgs.add(buf.readUtf(128));
            }
            return new Feedback(kind, key, args, hintKey, hintArgs);
        }
    }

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

    /** Only the selected cell travels. Occupancy, structural health, and admission availability are independent. */
    public record Cell(int page, int index, BlockPos stand, @Nullable BlockPos door, @Nullable BlockPos bed,
                       BlockPos min, BlockPos max, BlockPos exit, BlockPos effectiveExit, boolean manualExit,
                       String exitFallback, String dimension, String health, String occupancy,
                       boolean disabled, boolean admitting, String availability) {

        /** Compatibility constructor for tests/callers predating distinct availability state. */
        public Cell(int page, int index, BlockPos stand, @Nullable BlockPos door, @Nullable BlockPos bed,
                    BlockPos min, BlockPos max, BlockPos exit, BlockPos effectiveExit, boolean manualExit,
                    String exitFallback, String dimension, String health, String occupancy,
                    boolean disabled, boolean admitting) {
            this(page, index, stand, door, bed, min, max, exit, effectiveExit, manualExit, exitFallback,
                    dimension, health, occupancy, disabled, admitting,
                    disabled ? "disabled" : admitting ? "admitting" : "paused");
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(page);
            buf.writeVarInt(index);
            buf.writeBlockPos(stand);
            buf.writeNullable(door, (output, pos) -> output.writeBlockPos(pos));
            buf.writeNullable(bed, (output, pos) -> output.writeBlockPos(pos));
            buf.writeBlockPos(min);
            buf.writeBlockPos(max);
            buf.writeBlockPos(exit);
            buf.writeBlockPos(effectiveExit);
            buf.writeBoolean(manualExit);
            buf.writeUtf(exitFallback, 64);
            buf.writeUtf(dimension, 256);
            buf.writeUtf(health, 32);
            buf.writeUtf(occupancy, 32);
            buf.writeBoolean(disabled);
            buf.writeBoolean(admitting);
            buf.writeUtf(availability, 32);
        }

        private static Cell read(FriendlyByteBuf buf) {
            return new Cell(buf.readVarInt(), buf.readVarInt(), buf.readBlockPos(),
                    buf.readNullable(input -> input.readBlockPos()), buf.readNullable(input -> input.readBlockPos()),
                    buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos(),
                    buf.readBoolean(), buf.readUtf(64), buf.readUtf(256),
                    buf.readUtf(32), buf.readUtf(32), buf.readBoolean(), buf.readBoolean(),
                    buf.readUtf(32));
        }
    }

    /** Compatibility constructor for existing callers/tests. */
    public PrisonPageS2CPacket(UUID context, String village, String name, String status, String entrance,
                               @Nullable BlockPos manualExit, String exitFallback,
                               int page, int total, int filter, int free, int occupied, int reserved, int slots,
                               int actions, String feedback, @Nullable Cell cell, @Nullable Detail detail) {
        this(context, village, name, status, entrance, manualExit, exitFallback, page, total, filter,
                free, occupied, reserved, slots, free, 0, 0, 0, actions, feedback, null, cell, detail);
    }

    public static void encode(PrisonPageS2CPacket msg, FriendlyByteBuf buf) {
        buf.writeUUID(msg.context);
        buf.writeUtf(msg.village, 160);
        buf.writeUtf(msg.name, 160);
        buf.writeUtf(msg.status, 160);
        buf.writeUtf(msg.entrance, 160);
        buf.writeNullable(msg.manualExit, (out, pos) -> out.writeBlockPos(pos));
        buf.writeUtf(msg.exitFallback, 64);
        buf.writeVarInt(msg.page);
        buf.writeVarInt(msg.total);
        buf.writeVarInt(msg.filter);
        buf.writeVarInt(msg.free);
        buf.writeVarInt(msg.occupied);
        buf.writeVarInt(msg.reserved);
        buf.writeVarInt(msg.slots);
        buf.writeVarInt(msg.ready);
        buf.writeVarInt(msg.damaged);
        buf.writeVarInt(msg.unloaded);
        buf.writeVarInt(msg.disabled);
        buf.writeVarInt(msg.actions);
        buf.writeUtf(msg.feedback, 160);
        buf.writeNullable(msg.notice, (out, notice) -> notice.write(out));
        buf.writeNullable(msg.cell, (out, cell) -> cell.write(out));
        buf.writeNullable(msg.detail, (out, detail) -> detail.write(out));
    }

    public static PrisonPageS2CPacket decode(FriendlyByteBuf buf) {
        return new PrisonPageS2CPacket(buf.readUUID(), buf.readUtf(160), buf.readUtf(160), buf.readUtf(160), buf.readUtf(160),
                buf.readNullable(in -> in.readBlockPos()), buf.readUtf(64),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readUtf(160),
                buf.readNullable(Feedback::read), buf.readNullable(Cell::read), buf.readNullable(Detail::read));
    }
}
