package dev.otectus.mcacrime.help;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;

/**
 * One-time teaching moments (0.8.0 review B1/C1): the first chain attachment, the first join's field-guide
 * notice. Remembered per player in the persisted part of the player's own data, so a hint is never repeated
 * after death or relog and nothing about the law is stored there. Never gives an item.
 */
public final class GuideHints {

    /** The first time a player leads somebody on a chain. */
    public static final String CHAIN = "chain";
    /** The first join: the field guide exists. */
    public static final String GUIDE = "guide";
    /** The first time a player stands at an empty device with somebody in tow. */
    public static final String DEVICE = "device";

    private static final String ROOT = "mcacrime";
    private static final String KEY = "hintsShown";

    private GuideHints() {
    }

    /** Whether {@code hint} has already been shown to {@code player}. */
    public static boolean shown(@Nullable Player player, String hint) {
        return player == null || hints(player).getBoolean(hint);
    }

    /**
     * Sends {@code message} once per player per hint and remembers it. Returns whether it was sent now.
     */
    public static boolean once(@Nullable ServerPlayer player, String hint, Component message) {
        if (player == null || shown(player, hint)) {
            return false;
        }
        hints(player).putBoolean(hint, true);
        player.sendSystemMessage(message);
        return true;
    }

    private static CompoundTag hints(Player player) {
        CompoundTag persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        CompoundTag mod = persisted.getCompound(ROOT);
        CompoundTag hints = mod.getCompound(KEY);
        mod.put(KEY, hints);
        persisted.put(ROOT, mod);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, persisted);
        return hints;
    }
}
