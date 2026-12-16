package dev.otectus.mcacrime.client.compat;

import dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Reflection-only integration between MCA: Crime screens and MCA: Conversations.
 *
 * <p>Preserves character context and resumes {@code ClientChoiceMessages} claim cleanly when
 * returning from a Crime screen back into an MCA {@code InteractScreen}, without creating any
 * hard dependency or constant-pool reference to {@code dev/otectus/mcaconversations/}.
 */
public final class ConversationsClientBridge {

    private static final String CHOICE_MESSAGES_CLASS =
            "dev.otectus.mcaconversations.client.dialogue.ClientChoiceMessages";
    private static final double RETURN_MAX_DISTANCE_SQR = 12.0D * 12.0D;

    @Nullable
    private static Method screenOpenedMethod;
    private static boolean lookupAttempted;

    private ConversationsClientBridge() {
    }

    public static boolean isConversationsLoaded() {
        return ModList.get().isLoaded("mcaconversations");
    }

    /** Returns true if {@code targetUuid} refers to an alive, nearby entity in the client level. */
    public static boolean isTargetReachable(@Nullable Minecraft mc, @Nullable UUID targetUuid) {
        if (mc == null || mc.level == null || mc.player == null || targetUuid == null) {
            return false;
        }
        if (targetUuid.equals(mc.player.getUUID())) {
            return mc.player.isAlive();
        }
        Entity found = findEntity(mc, targetUuid);
        if (!(found instanceof LivingEntity living) || !living.isAlive()) {
            return false;
        }
        return living.distanceToSqr(mc.player) <= RETURN_MAX_DISTANCE_SQR;
    }

    @Nullable
    public static LivingEntity findLivingTarget(@Nullable Minecraft mc, @Nullable UUID targetUuid) {
        if (mc == null || mc.level == null || targetUuid == null) {
            return null;
        }
        if (mc.player != null && targetUuid.equals(mc.player.getUUID())) {
            return mc.player;
        }
        Entity entity = findEntity(mc, targetUuid);
        return entity instanceof LivingEntity living ? living : null;
    }

    public static boolean isConversationsScreen(@Nullable Screen screen) {
        if (screen == null) {
            return false;
        }
        try {
            Class<?> cls = Class.forName("dev.otectus.mcaconversations.client.dialogue.ClientChoiceMessages");
            Object res = cls.getMethod("isOwnedDialogueScreen", Object.class).invoke(null, screen);
            if (Boolean.TRUE.equals(res)) {
                return true;
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return false;
    }

    /**
     * Restores {@code parent} safely, re-asserting MCA: Conversations' GUI claim and camera state
     * when returning to an MCA {@code InteractScreen}, or closing cleanly if the villager moved out
     * of reach or died while the menu was open.
     */
    public static void returnToParent(@Nullable Minecraft mc, @Nullable Screen parent, @Nullable UUID targetUuid) {
        if (mc == null) {
            return;
        }
        if (parent != null && (McaInteractionScreenBridge.isInteractScreen(parent.getClass().getName())
                || isConversationsScreen(parent))) {
            if (targetUuid != null && !isTargetReachable(mc, targetUuid)) {
                mc.setScreen(null);
                KeyMapping.releaseAll();
                return;
            }
            mc.setScreen(parent);
            if (targetUuid != null) {
                notifyScreenOpened(parent, targetUuid);
            }
            return;
        }
        mc.setScreen(parent);
        if (parent == null) {
            KeyMapping.releaseAll();
        }
    }

    public static void notifyScreenOpened(@Nullable Screen owner, @Nullable UUID villagerId) {
        if (owner == null || villagerId == null || !isConversationsLoaded()) {
            return;
        }
        Method method = resolveScreenOpenedMethod();
        if (method == null) {
            return;
        }
        try {
            method.invoke(null, owner, villagerId);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    @Nullable
    private static Entity findEntity(Minecraft mc, UUID uuid) {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (uuid.equals(e.getUUID())) {
                return e;
            }
        }
        return null;
    }

    @Nullable
    private static Method resolveScreenOpenedMethod() {
        if (lookupAttempted) {
            return screenOpenedMethod;
        }
        lookupAttempted = true;
        try {
            Class<?> type = Class.forName(CHOICE_MESSAGES_CLASS, false, ConversationsClientBridge.class.getClassLoader());
            screenOpenedMethod = type.getMethod("screenOpened", Object.class, UUID.class);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            screenOpenedMethod = null;
        }
        return screenOpenedMethod;
    }
}
