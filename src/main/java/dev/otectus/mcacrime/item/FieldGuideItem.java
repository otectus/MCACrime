package dev.otectus.mcacrime.item;

import dev.otectus.mcacrime.help.GuideChapter;
import dev.otectus.mcacrime.network.CrimeNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * The field guide (0.8.0 review B1): a craftable book that opens the guide screen.
 *
 * <p>Using it asks the server to open the guide, so the screen always starts with the server's live rules; the
 * book itself stores nothing, and copying or losing one changes nothing ({@code /crime guide} opens the same
 * screen). Common code: the screen is opened by the client handler of the packet, never named here.
 */
public class FieldGuideItem extends Item {

    public FieldGuideItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server) {
            CrimeNetwork.openGuide(server, "");
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.mcacrime.field_guide.tooltip").withStyle(ChatFormatting.GRAY));
        tooltip.add(GuideChapter.FIRST_STEPS.tooltipHint());
    }
}
