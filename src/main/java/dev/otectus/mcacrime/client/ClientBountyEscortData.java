package dev.otectus.mcacrime.client;

import javax.annotation.Nullable;

/**
 * Client-side display snapshot for an active pre-intake bounty-guard escort (1.0.1 §4).
 * Pure display state synced by {@code BountyEscortStatusS2CPacket}.
 */
public final class ClientBountyEscortData {

    private static volatile boolean active;
    private static volatile String destinationName = "";
    private static volatile int remainingTicks;
    private static volatile int totalTicks;
    private static volatile int struggleProgress;
    private static volatile int struggleRequired = 76;
    private static volatile boolean guardsDistracted;

    private ClientBountyEscortData() {
    }

    public static void update(boolean isActive, @Nullable String destination, int remaining, int total,
                              int progress, int required, boolean distracted) {
        if (!isActive) {
            clear();
            return;
        }
        active = true;
        destinationName = destination == null ? "" : destination;
        remainingTicks = Math.max(0, remaining);
        totalTicks = Math.max(1, total);
        struggleProgress = Math.max(0, progress);
        struggleRequired = Math.max(1, required);
        guardsDistracted = distracted;
    }

    public static void tickClient() {
        if (active && remainingTicks > 0) {
            remainingTicks--;
        }
    }

    public static void clear() {
        active = false;
        destinationName = "";
        remainingTicks = 0;
        totalTicks = 0;
        struggleProgress = 0;
        struggleRequired = 76;
        guardsDistracted = false;
    }

    public static boolean active() {
        return active;
    }

    public static String destinationName() {
        return destinationName;
    }

    public static int remainingTicks() {
        return remainingTicks;
    }

    public static int totalTicks() {
        return totalTicks;
    }

    public static int struggleProgress() {
        return struggleProgress;
    }

    public static int struggleRequired() {
        return struggleRequired;
    }

    public static float struggleFraction() {
        return Math.min(1.0F, Math.max(0.0F, (float) struggleProgress / (float) Math.max(1, struggleRequired)));
    }

    public static boolean guardsDistracted() {
        return guardsDistracted;
    }
}
