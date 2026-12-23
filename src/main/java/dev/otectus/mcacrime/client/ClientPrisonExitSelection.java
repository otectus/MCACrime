package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.client.screen.PrisonScreen;
import dev.otectus.mcacrime.network.PrisonExitSelectS2CPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;
import java.util.UUID;

/** Client-side state for an active manual prison release exit selection session. */
public final class ClientPrisonExitSelection {

    private static boolean active;
    private static UUID token = new UUID(0L, 0L);
    private static String prisonName = "";
    private static String dimension = "";
    @Nullable
    private static BlockPos currentExit;
    @Nullable
    private static BlockPos previewFloor;
    @Nullable
    private static BlockPos previewFeet;
    private static boolean valid;
    private static String reasonCode = "";
    private static int remainingTicks;

    private ClientPrisonExitSelection() {
    }

    public static void accept(PrisonExitSelectS2CPacket msg) {
        if (msg == null || !msg.active()) {
            clear();
            return;
        }
        active = true;
        token = msg.token();
        prisonName = msg.prisonName();
        dimension = msg.dimension();
        currentExit = msg.currentExit();
        previewFloor = msg.previewFloor();
        previewFeet = msg.previewFeet();
        valid = msg.valid();
        reasonCode = msg.reasonCode();
        remainingTicks = Math.max(0, msg.remainingTicks());
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof PrisonScreen) {
            mc.setScreen(null);
        }
    }

    public static void tickClient() {
        if (!active) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null
                || !mc.level.dimension().location().toString().equals(dimension)) {
            clear();
            return;
        }
        if (remainingTicks > 0) {
            remainingTicks--;
        }
        if (remainingTicks <= 0) {
            clear();
        }
    }

    public static void clear() {
        active = false;
        token = new UUID(0L, 0L);
        prisonName = "";
        dimension = "";
        currentExit = null;
        previewFloor = null;
        previewFeet = null;
        valid = false;
        reasonCode = "";
        remainingTicks = 0;
    }

    public static boolean active() {
        return active;
    }

    public static UUID token() {
        return token;
    }

    public static String prisonName() {
        return prisonName;
    }

    public static String dimension() {
        return dimension;
    }

    @Nullable
    public static BlockPos currentExit() {
        return currentExit;
    }

    @Nullable
    public static BlockPos previewFloor() {
        return previewFloor;
    }

    @Nullable
    public static BlockPos previewFeet() {
        return previewFeet;
    }

    public static boolean valid() {
        return valid;
    }

    public static String reasonCode() {
        return reasonCode;
    }

    public static int remainingTicks() {
        return remainingTicks;
    }
}
