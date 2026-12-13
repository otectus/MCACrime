package dev.otectus.mcacrime.item;

import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.help.GuideChapter;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * The guard badge (0.8.0 review G1). Presentation only: the tooltip shows the village written on it when it was
 * issued, and nothing anywhere reads the badge to decide what its holder may do. Authority is the server's
 * commission record, checked at every act.
 */
public class GuardBadgeItem extends Item {

    /** The display text written on issue, in the stack's custom data. Never read by any authority check. */
    public static final String TAG_ISSUED_FOR = "IssuedFor";

    public GuardBadgeItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            if (player.isShiftKeyDown()) {
                if (GuardService.onDuty(serverPlayer) != null) {
                    GuardService.boardLines(serverPlayer).forEach(serverPlayer::sendSystemMessage);
                } else {
                    GuardService.statusLines(serverPlayer).forEach(serverPlayer::sendSystemMessage);
                }
            } else if (GuardService.currentTask(serverPlayer).isPresent()) {
                GuardService.Result ping = GuardService.ping(serverPlayer);
                serverPlayer.sendSystemMessage(ping.message());
            } else {
                GuardService.statusLines(serverPlayer).forEach(serverPlayer::sendSystemMessage);
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        String issued = issuedFor(stack);
        if (!issued.isEmpty()) {
            tooltip.add(Component.translatable("item.mcacrime.guard_badge.issued", issued).withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("item.mcacrime.guard_badge.tooltip").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(GuideChapter.GUARD.tooltipHint());
    }

    /** Writes the village a badge was issued for. Display only. */
    public static void writeIssuedFor(ItemStack stack, String villageName) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(TAG_ISSUED_FOR, villageName));
    }

    /** The village a badge says it was issued for, or empty. */
    public static String issuedFor(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getString(TAG_ISSUED_FOR);
    }
}
