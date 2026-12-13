package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.news.CrimeNewsData;
import dev.otectus.mcacrime.news.CrimeNewsService;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Updates the sender's own village-news enabled toggle and category subscription bitmask. */
public record UpdateNewsPreferenceC2SPacket(boolean enabled, int categoryMask) implements CustomPacketPayload {

    public static final Type<UpdateNewsPreferenceC2SPacket> TYPE =
            new Type<>(McaCrime.id("update_news_preference"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateNewsPreferenceC2SPacket> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, UpdateNewsPreferenceC2SPacket::enabled,
                    ByteBufCodecs.VAR_INT, UpdateNewsPreferenceC2SPacket::categoryMask,
                    UpdateNewsPreferenceC2SPacket::new);

    public UpdateNewsPreferenceC2SPacket {
        categoryMask = categoryMask & CrimeNewsData.CAT_ALL;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    static void handle(UpdateNewsPreferenceC2SPacket msg, IPayloadContext context) {
        ServerPacketGuard.accept(context, RequestBudget.Category.ACTION,
                sender -> CrimeNewsService.updatePreferences(sender, msg.enabled, msg.categoryMask));
    }
}
