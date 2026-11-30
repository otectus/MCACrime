package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server to client: the few server settings a tooltip quotes as a number (0.8.0, protocol 21).
 *
 * <p>Today that is the key ring's capacity. The client's own COMMON file is not the one the server
 * enforces, so a ring tooltip that read it would state a client default as if it were the server's limit;
 * with this payload the tooltip says the server's number, and before it arrives it says the number is
 * the server's to set. Sent on login and re-sent after a config reload, like the weapon policy, and
 * display only: every limit is still checked on the server.
 */
public record ServerRulesS2CPacket(int maxKeysPerRing, java.util.Map<String, String> values)
        implements CustomPacketPayload {

    public static final Type<ServerRulesS2CPacket> TYPE = new Type<>(McaCrime.id("server_rules"));

    /** Protocol 22 (0.8.0 review B2): the ring capacity, then the effective rules the field guide quotes. */
    public static final StreamCodec<FriendlyByteBuf, ServerRulesS2CPacket> STREAM_CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.maxKeysPerRing);
                buf.writeVarInt(msg.values.size());
                msg.values.forEach((key, value) -> {
                    buf.writeUtf(key, ServerRules.MAX_LENGTH);
                    buf.writeUtf(value, ServerRules.MAX_LENGTH);
                });
            },
            buf -> {
                int capacity = buf.readVarInt();
                if (capacity < 0 || capacity > dev.otectus.mcacrime.locks.KeyRingBindings.MAX_CAPACITY) {
                    throw new io.netty.handler.codec.DecoderException("key ring capacity " + capacity + " out of range");
                }
                int count = PacketBounds.readCount(buf, ServerRules.MAX_ENTRIES);
                java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
                for (int i = 0; i < count; i++) {
                    values.put(buf.readUtf(ServerRules.MAX_LENGTH), buf.readUtf(ServerRules.MAX_LENGTH));
                }
                return new ServerRulesS2CPacket(capacity, values);
            });

    public ServerRulesS2CPacket {
        values = values == null ? java.util.Map.of()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(ServerRules.bounded(values)));
    }

    /** The pre-review shape: the ring capacity only. */
    public ServerRulesS2CPacket(int maxKeysPerRing) {
        this(maxKeysPerRing, java.util.Map.of());
    }

    /** The rules in force on {@code server}. */
    public static ServerRulesS2CPacket of(@javax.annotation.Nullable net.minecraft.server.MinecraftServer server) {
        return new ServerRulesS2CPacket(dev.otectus.mcacrime.locks.LockInteractions.maxKeysPerRing(),
                ServerRules.build(server));
    }

    public static ServerRulesS2CPacket fromConfig() {
        return of(net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
