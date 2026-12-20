package dev.otectus.mcacrime.client.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

/** Optional Conversations v1 cinematic action. No provider type in class descriptors. */
public final class JusticeConversations {
    private JusticeConversations() {}
    private static final String API = "dev.otectus.mcaconversations.api.v1.";
    private static final ResourceLocation ID = McaCrime.id("justice");

    public static void install() {
        if (!ConversationsClientBridge.isConversationsLoaded()) return;
        try {
            if (!Integer.valueOf(1).equals(Class.forName(API + "McaConversationsApi")
                    .getMethod("apiVersion").invoke(null))) return;
            var registry = Class.forName(API + "spi.SocialExtensionRegistry");
            var spi = Class.forName(API + "spi.CinematicGuiExtensionSpi");
            var ctx = Class.forName(API + "model.CinematicExtensionContext");
            var speaker = ctx.getMethod("villagerId");
            var group = ctx.getMethod("inGroupConversation");
            var spec = Class.forName(API + "model.CinematicHeaderActionSpec");
            var action = spec.getMethod("simple", ResourceLocation.class, Component.class, ResourceLocation.class,
                    boolean.class, int.class).invoke(null, ID, Component.translatable("mcacrime.justice.title"),
                    McaCrime.id("textures/item/guard_badge.png"), false, 20);
            spi.getMethod("headerActions", ctx);
            spi.getMethod("invokeHeaderAction", ResourceLocation.class, ctx);
            Object provider = Proxy.newProxyInstance(spi.getClassLoader(), new Class<?>[]{spi}, (self, method, args) ->
                    switch (method.getName()) {
                        case "id" -> ID;
                        case "toString" -> ID.toString();
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> self == args[0];
                        case "headerActions" -> McaCrimeConfig.CLIENT.justiceConversations.get()
                                && !Boolean.TRUE.equals(group.invoke(args[0])) && speaker.invoke(args[0]) instanceof UUID
                                ? List.of(action) : List.of();
                        case "invokeHeaderAction" -> {
                            var mc = Minecraft.getInstance();
                            if (!ID.equals(args[0]) || !McaCrimeConfig.CLIENT.justiceConversations.get()
                                    || mc.player == null || Boolean.TRUE.equals(group.invoke(args[1]))
                                    || !(speaker.invoke(args[1]) instanceof UUID id)) yield false;
                            mc.player.connection.sendCommand("crime justice " + id);
                            mc.setScreen(new net.minecraft.client.gui.screens.ChatScreen(""));
                            yield true;
                        }
                        default -> InvocationHandler.invokeDefault(self, method, args == null ? new Object[0] : args);
                    });
            registry.getMethod("registerCinematicGuiExtension", spi).invoke(registry.getMethod("instance").invoke(null), provider);
            McaCrime.LOGGER.info("Registered mcacrime:justice with MCA Conversations cinematic extensions");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            McaCrime.LOGGER.warn("MCA Conversations cinematic actions unavailable. Use /crime justice", incompatible);
        }
    }
}
