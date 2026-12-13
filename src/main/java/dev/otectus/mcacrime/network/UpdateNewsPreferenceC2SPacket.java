package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.news.CrimeNewsData;
import dev.otectus.mcacrime.news.CrimeNewsService;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** Updates the sender's own village-news enabled toggle and category subscription bitmask. */
public record UpdateNewsPreferenceC2SPacket(boolean enabled, int categoryMask) {

    public UpdateNewsPreferenceC2SPacket {
        categoryMask = categoryMask & CrimeNewsData.CAT_ALL;
    }

    public static void encode(UpdateNewsPreferenceC2SPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.enabled);
        buf.writeVarInt(msg.categoryMask);
    }

    public static UpdateNewsPreferenceC2SPacket decode(FriendlyByteBuf buf) {
        return new UpdateNewsPreferenceC2SPacket(buf.readBoolean(), buf.readVarInt() & CrimeNewsData.CAT_ALL);
    }

    public static void handle(UpdateNewsPreferenceC2SPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ServerPacketGuard.accept(ctx, RequestBudget.Category.ACTION,
                sender -> CrimeNewsService.updatePreferences(sender, msg.enabled, msg.categoryMask));
    }
}
