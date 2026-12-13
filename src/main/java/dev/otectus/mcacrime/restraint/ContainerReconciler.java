package dev.otectus.mcacrime.restraint;

import dev.otectus.mcacrime.enforcement.RestraintHandlers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Safely reconciles carried stacks, crafting grids, and open container/merchant menus when a player is captured or
 * restrained so neither items nor villager trading locks remain trapped or trigger {@code ItemTossEvent} recursion
 * (0.9.7).
 */
public final class ContainerReconciler {

    private ContainerReconciler() {
    }

    public static void reconcileOnCapture(@Nullable ServerPlayer player) {
        if (player == null || player.level().isClientSide()) {
            return;
        }
        RestraintHandlers.runReconcilingDrop(() -> {
            AbstractContainerMenu active = player.containerMenu;
            if (active != null && active != player.inventoryMenu) {
                returnCarried(player, active);
                // closeContainer() invokes MerchantMenu/CraftingMenu/etc. removed(), returning inputs and clearing trader lock
                player.closeContainer();
            }
            returnCarried(player, player.inventoryMenu);
            CraftingContainer craft = player.inventoryMenu.getCraftSlots();
            boolean returnedCraft = false;
            for (int i = 0; i < craft.getContainerSize(); i++) {
                ItemStack stack = craft.removeItemNoUpdate(i);
                if (!stack.isEmpty()) {
                    player.getInventory().placeItemBackInInventory(stack);
                    returnedCraft = true;
                }
            }
            if (returnedCraft) {
                player.inventoryMenu.slotsChanged(craft);
            }
            player.inventoryMenu.broadcastChanges();
            player.inventoryMenu.sendAllDataToRemote();
        });
    }

    private static void returnCarried(ServerPlayer player, AbstractContainerMenu menu) {
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty()) {
            menu.setCarried(ItemStack.EMPTY);
            player.getInventory().placeItemBackInInventory(carried);
        }
    }
}
