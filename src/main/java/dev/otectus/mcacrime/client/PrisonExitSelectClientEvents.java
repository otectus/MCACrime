package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.PrisonExitSelectC2SPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Intercepts client block/item clicks while manual prison exit selection is active, keeping exit selection
 * completely separate from corner selection and normal block/item use.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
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
            CrimeNetwork.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        } else {
            CrimeNetwork.sendToServer(new PrisonExitSelectC2SPacket(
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
            CrimeNetwork.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickEmpty(PlayerInteractEvent.RightClickEmpty event) {
        if (!event.getLevel().isClientSide() || !ClientPrisonExitSelection.active()) {
            return;
        }
        if (event.getHand() == InteractionHand.MAIN_HAND && event.getEntity().isShiftKeyDown()) {
            CrimeNetwork.sendToServer(new PrisonExitSelectC2SPacket(
                    ClientPrisonExitSelection.token(), PrisonExitSelectC2SPacket.ACTION_CANCEL, null));
        }
    }
}
