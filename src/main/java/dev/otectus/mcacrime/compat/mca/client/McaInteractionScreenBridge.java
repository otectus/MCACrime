package dev.otectus.mcacrime.compat.mca.client;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.client.ClientCriminalJobData;
import dev.otectus.mcacrime.client.ClientWeaponPolicy;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.job.CriminalJob;
import dev.otectus.mcacrime.mixin.client.ScreenAccessor;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestActionMenuC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Client-only, package-root-neutral bridge that injects a "Crime" button into MCA's native villager
 * interaction screen ({@code InteractScreen}) without modifying MCA assets or naming any MCA type.
 *
 * <p>MCA's {@code InteractScreen#init()} adds no widgets; the server response ({@code GetInteractDataResponse})
 * calls {@code setLayout("main")} a tick later, which runs {@code clearWidgets()}. Subscribing to both
 * {@link ScreenEvent.Init.Post} and {@link ScreenEvent.Render.Pre} re-inserts the button whenever MCA
 * builds or returns to its {@code "main"} layout, while avoiding overlaps with MCA, Townstead, and
 * companion addon buttons (such as MCA: Quests).
 */
@EventBusSubscriber(modid = McaCrime.MOD_ID, value = Dist.CLIENT)
public final class McaInteractionScreenBridge {
    private static volatile boolean applied;
    private static volatile boolean warned;

    private static final String INTERACT_SCREEN_SUFFIX = ".client.gui.InteractScreen";
    private static final String MAIN_LAYOUT_MARKER = "gui.button.interact";
    private static final String TALK_BUTTON = "gui.button.talk";
    private static final Component CRIME_LABEL = Component.translatable("gui.mcacrime.crime.button");

    private static final int DEFAULT_WIDTH = 80;
    private static final int DEFAULT_HEIGHT = 20;
    private static final int TOP_MARGIN = 6;
    private static final int SCREEN_EDGE_MARGIN = 4;

    /** The screen the live button belongs to, so frame updates stay scoped. */
    @Nullable
    private static Screen host;
    @Nullable
    private static Button button;
    @Nullable
    private static UUID target;

    private McaInteractionScreenBridge() {}

    /** Pure layout slot for the Crime button. */
    public record Slot(int x, int y, int width, int height) {}

    /** Pure bounds snapshot of an existing widget on the screen. */
    public record Bounds(int x, int y, int width, int height, boolean visible) {
        boolean overlaps(int ox, int oy, int ow, int oh) {
            return visible && x < ox + ow && x + width > ox && y < oy + oh && y + height > oy;
        }
    }

    /**
     * Whether the button can be clicked, and what tooltip explains its state.
     */
    public record ButtonState(boolean active, @Nullable String tooltipKey) {

        /** Uses the default weapon requirement for coercive actions. */
        public static ButtonState compute(boolean targetFound, boolean armed, boolean fence,
                                          boolean allowOffHand) {
            return compute(targetFound, armed, fence, allowOffHand, true);
        }

        public static ButtonState compute(boolean targetFound, boolean armed, boolean fence,
                                          boolean allowOffHand, boolean weaponRequired) {
            boolean effectivelyArmed = armed || !weaponRequired;
            boolean active = targetFound;
            if (effectivelyArmed) {
                return new ButtonState(active, null);
            }
            if (fence) {
                return new ButtonState(active, "gui.mcacrime.crime.fence_trade");
            }
            return new ButtonState(active, "gui.mcacrime.crime.peaceful");
        }
    }

    public static boolean shouldAttach(String screenClass, BooleanSupplier configLoaded, BooleanSupplier enabled) {
        return isInteractScreen(screenClass) && configLoaded.getAsBoolean() && enabled.getAsBoolean();
    }

    /** MCA's interaction screen, by its class name's tail: its package root moves between releases. */
    public static boolean isInteractScreen(@Nullable String screenClass) {
        return screenClass != null && screenClass.endsWith(INTERACT_SCREEN_SUFFIX);
    }

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        String screenName = screen.getClass().getName();
        Entity resident = isInteractScreen(screenName) ? findVillager(screen) : null;
        boolean guard = resident != null && (dev.otectus.mcacrime.compat.mca.McaHandles.isMcaGuard(resident)
                || dev.otectus.mcacrime.compat.McaCompat.getProfessionId(resident)
                .filter(dev.otectus.mcacrime.job.CriminalProfessions.JAILER_ID::equals).isPresent());
        if ((guard || screenName.endsWith(".mca.client.gui.BlueprintScreen"))
                && McaCrimeConfig.clientLoaded() && McaCrimeConfig.CLIENT.showButtonOnMcaScreen.get()
                || screen instanceof dev.otectus.mcacrime.client.screen.CaseRegistryScreen) {
            event.addListener(Button.builder(dev.otectus.mcacrime.client.screen.PrisonScreen.label("title"),
                    b -> net.minecraft.client.Minecraft.getInstance().setScreen(
                            new dev.otectus.mcacrime.client.screen.PrisonScreen(screen)))
                    .bounds(4, screen.height - 22, 108, 18).build());
        }
        tryPlace(event.getScreen());
    }

    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Pre event) {
        tryPlace(event.getScreen());
    }

    @SubscribeEvent
    public static void onScreenClosing(ScreenEvent.Closing event) {
        if (event.getScreen() == host) {
            clearAttachment();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clearAttachment();
    }

    private static void clearAttachment() {
        host = null;
        button = null;
        target = null;
    }

    private static void detach(Screen screen, @Nullable Button targetButton) {
        if (targetButton == null) {
            return;
        }
        ScreenAccessor lists = (ScreenAccessor) screen;
        lists.mcacrime$getRenderables().remove(targetButton);
        lists.mcacrime$getChildren().remove(targetButton);
        lists.mcacrime$getNarratables().remove(targetButton);
    }

    private static void tryPlace(Screen screen) {
        if (screen == null) {
            return;
        }
        String name = screen.getClass().getName();
        if (!shouldAttach(name, McaCrimeConfig::clientLoaded,
                () -> McaCrimeConfig.CLIENT.showButtonOnMcaScreen.get())) {
            return;
        }
        Button interact = findButton(screen, MAIN_LAYOUT_MARKER);
        if (interact == null || !interact.visible) {
            // Either waiting on GetInteractDataResponse or viewing a sub-menu (e.g. interact/work/gift).
            if (host == screen) {
                detach(screen, button);
                clearAttachment();
            }
            return;
        }

        Entity villager = findVillager(screen);
        if (villager == null) {
            warnOnce(name);
            return;
        }
        UUID villagerId = villager.getUUID();
        Button talk = findButton(screen, TALK_BUTTON);

        Button existingCrime = (host == screen && button != null && screen.children().contains(button))
                ? button : findButton(screen, CRIME_LABEL);

        List<Bounds> others = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget && widget != existingCrime && widget.visible) {
                others.add(new Bounds(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight(), true));
            }
        }

        Slot slot = computeSlot(
                screen.width,
                screen.height,
                new Bounds(interact.getX(), interact.getY(), interact.getWidth(), interact.getHeight(), interact.visible),
                talk == null ? null : new Bounds(talk.getX(), talk.getY(), talk.getWidth(), talk.getHeight(), talk.visible),
                others,
                McaCrimeConfig.CLIENT.crimeButtonAnchor.get());

        if (existingCrime == null) {
            Button crime = Button.builder(CRIME_LABEL, b -> {
                        if (b.active) {
                            CrimeNetwork.sendToServer(new RequestActionMenuC2SPacket(villagerId));
                        }
                    })
                    .bounds(slot.x(), slot.y(), slot.width(), slot.height())
                    .build();
            refresh(crime, villagerId);
            ScreenAccessor lists = (ScreenAccessor) screen;
            lists.mcacrime$getRenderables().add(crime);
            lists.mcacrime$getChildren().add(crime);
            lists.mcacrime$getNarratables().add(crime);
            host = screen;
            button = crime;
            target = villagerId;
            applied = true;
        } else {
            if (existingCrime.getX() != slot.x() || existingCrime.getY() != slot.y()
                    || existingCrime.getWidth() != slot.width() || existingCrime.getHeight() != slot.height()) {
                existingCrime.setPosition(slot.x(), slot.y());
                existingCrime.setWidth(slot.width());
                existingCrime.setHeight(slot.height());
            }
            refresh(existingCrime, villagerId);
            host = screen;
            button = existingCrime;
            target = villagerId;
        }
    }

    /**
     * Computes a collision-free slot matching MCA's native button sizing and spacing.
     */
    public static Slot computeSlot(int screenWidth, int screenHeight, Bounds interact,
                                   @Nullable Bounds talk, List<Bounds> others,
                                   McaCrimeConfig.CrimeButtonAnchor anchor) {
        int width = interact.width() > 0 ? interact.width() : DEFAULT_WIDTH;
        int height = interact.height() > 0 ? interact.height() : DEFAULT_HEIGHT;
        int rowStride = (talk != null && talk.y() != interact.y())
                ? Math.abs(interact.y() - talk.y())
                : height + 2;
        if (rowStride < height) {
            rowStride = height + 2;
        }

        if (anchor == McaCrimeConfig.CrimeButtonAnchor.TOP_RIGHT) {
            int x = Math.max(SCREEN_EDGE_MARGIN, screenWidth - width - TOP_MARGIN);
            int y = TOP_MARGIN;
            while (overlapsAny(x, y, width, height, others) && y + rowStride + height <= screenHeight - SCREEN_EDGE_MARGIN) {
                y += rowStride;
            }
            return new Slot(x, y, width, height);
        }

        int x = interact.x();
        int y = interact.y() + rowStride;
        while (overlapsAny(x, y, width, height, others)) {
            y += rowStride;
        }
        // If stacking below MCA's/addon's column hits the bottom edge on small GUI scales, step one column left.
        if (y + height > screenHeight - SCREEN_EDGE_MARGIN) {
            int altX = Math.max(SCREEN_EDGE_MARGIN, x - (width + 4));
            int altY = interact.y();
            while (overlapsAny(altX, altY, width, height, others)
                    && altY + rowStride + height <= screenHeight - SCREEN_EDGE_MARGIN) {
                altY += rowStride;
            }
            if (!overlapsAny(altX, altY, width, height, others)
                    && altY + height <= screenHeight - SCREEN_EDGE_MARGIN) {
                return new Slot(altX, altY, width, height);
            }
            y = Math.max(SCREEN_EDGE_MARGIN, screenHeight - height - SCREEN_EDGE_MARGIN);
        }
        return new Slot(x, y, width, height);
    }

    private static boolean overlapsAny(int x, int y, int width, int height, List<Bounds> others) {
        for (Bounds other : others) {
            if (other.overlaps(x, y, width, height)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static Button findButton(Screen screen, String translationKey) {
        return findButton(screen, Component.translatable(translationKey));
    }

    @Nullable
    private static Button findButton(Screen screen, Component message) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button candidate && message.equals(candidate.getMessage())) {
                return candidate;
            }
        }
        return null;
    }

    private static void refresh(Button crime, @Nullable UUID villagerId) {
        Player player = Minecraft.getInstance().player;
        boolean armed = ClientWeaponPolicy.hasQualifyingDrawnWeapon(player);
        boolean fence = villagerId != null && ClientCriminalJobData.job(villagerId) == CriminalJob.FENCE;
        ButtonState state = ButtonState.compute(villagerId != null, armed, fence,
                ClientWeaponPolicy.allowOffHand(), ClientWeaponPolicy.crimeMenuRequiresWeapon());
        crime.active = state.active();
        crime.setTooltip(state.tooltipKey() == null
                ? null
                : Tooltip.create(Component.translatable(state.tooltipKey())));
    }

    public static boolean wasApplied() { return applied; }

    private static void warnOnce(String screenClass) {
        if (warned) return;
        warned = true;
        McaCrime.LOGGER.warn("No villager field found on {}; the MCA: Crime button is not being added. "
                + "MCA's interaction screen has probably changed shape.", screenClass);
    }

    @Nullable
    private static Entity findVillager(Screen screen) {
        Class<?> type = screen.getClass();
        while (type != null && type != Object.class) {
            for (Field field : type.getDeclaredFields()) {
                try {
                    field.setAccessible(true);
                    Object value = field.get(screen);
                    if (value instanceof Entity entity && McaCompat.isMcaVillager(entity)) {
                        return entity;
                    }
                    if (value != null && !(value instanceof Entity)) {
                        try {
                            Object asEntity = value.getClass().getMethod("asEntity").invoke(value);
                            if (asEntity instanceof Entity entity && McaCompat.isMcaVillager(entity)) {
                                return entity;
                            }
                        } catch (ReflectiveOperationException | RuntimeException ignored) {
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // Try the next field; an MCA layout change must not break the base interaction screen.
                }
            }
            type = type.getSuperclass();
        }
        return null;
    }
}
