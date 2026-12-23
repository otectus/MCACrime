package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonExitSelectC2SPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Intercepts client block/item clicks while manual prison exit selection is active, keeping exit selection
 * completely separate from corner selection and normal block/item use.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class PrisonExitSelectClientEvents {

    private PrisonExitSelectClientEvents() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getLevel().isClientSide() || !ClientPrisonExitSelection.active()) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (event.getEntity().isShiftKeyDown()) {
            CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        } else {
            CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_SELECT_FLOOR,
                    event.getPos().immutable()));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!event.getLevel().isClientSide() || !ClientPrisonExitSelection.active()) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getHand() == InteractionHand.MAIN_HAND && event.getEntity().isShiftKeyDown()) {
            CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickEmpty(PlayerInteractEvent.RightClickEmpty event) {
        if (!event.getLevel().isClientSide() || !ClientPrisonExitSelection.active()) {
            return;
        }
        if (event.getHand() == InteractionHand.MAIN_HAND && event.getEntity().isShiftKeyDown()) {
            CrimeNetwork.CHANNEL.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        }
    }
}
