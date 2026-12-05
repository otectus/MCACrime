package dev.otectus.mcacrime.action;

import dev.otectus.mcacrime.McaCrime;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Legacy weapon-in-hand right-click trigger (retired in 0.8.1).
 *
 * <p>Right-clicking an MCA villager while holding a weapon now opens MCA's native interaction screen,
 * where the "Crime" button opens MCA: Crime's menu without hijacking normal villager interactions or
 * gifting. The {@code key.mcacrime.crime_menu} keybind remains available as a direct shortcut.
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class CrimeActionInteractHandler {
    private CrimeActionInteractHandler() {}

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        // Weapon right-click hijack removed in 0.8.1; MCA's interaction screen hosts the "Crime" button.
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        // Weapon right-click hijack removed in 0.8.1; MCA's interaction screen hosts the "Crime" button.
    }
}
