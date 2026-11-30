package dev.otectus.mcacrime.item;

import dev.otectus.mcacrime.help.GuideChapter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * The guard badge (0.8.0 review G1). Presentation only: the tooltip shows the village written on it when it was
 * issued, and nothing anywhere reads the badge to decide what its holder may do. Authority is the server's
 * commission record, checked at every act.
 */
public class GuardBadgeItem extends Item {

    /** The display text written on issue. Never read by any authority check. */
    public static final String TAG_ISSUED_FOR = "IssuedFor";

    public GuardBadgeItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        String issued = stack.hasTag() ? stack.getTag().getString(TAG_ISSUED_FOR) : "";
        if (!issued.isEmpty()) {
            tooltip.add(Component.translatable("item.mcacrime.guard_badge.issued", issued).withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("item.mcacrime.guard_badge.tooltip").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(GuideChapter.GUARD.tooltipHint());
    }
}
