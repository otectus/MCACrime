package dev.otectus.mcacrime.client;

/**
 * Client-side cache of the local player's captivity status (spec §10.3; 0.9.7 adds live tick countdown and open
 * ransom display fields). Display-only; never classloaded on a dedicated server.
 */
public final class ClientCaptiveData {

    private static volatile boolean captive;
    private static volatile boolean lawful;
    private static volatile String captor = "";
    private static volatile long capRemainingTicks;
    private static volatile long ransomAmount;
    private static volatile String ransomCurrencyText = "";
    private static volatile String ransomContact = "";
    private static volatile long ransomExpiresRemainingTicks;
    private static volatile String ransomStatus = "";

    private ClientCaptiveData() {
    }

    public static void update(boolean captive, boolean lawful, String captor, long capRemainingTicks) {
        update(captive, lawful, captor, capRemainingTicks, 0L, "", "", 0L, "");
    }

    public static void update(boolean captive, boolean lawful, String captor, long capRemainingTicks,
                              long ransomAmount, String ransomCurrencyText, String ransomContact,
                              long ransomExpiresRemainingTicks, String ransomStatus) {
        ClientCaptiveData.captive = captive;
        ClientCaptiveData.lawful = lawful;
        ClientCaptiveData.captor = captor == null ? "" : captor;
        ClientCaptiveData.capRemainingTicks = Math.max(0L, capRemainingTicks);
        ClientCaptiveData.ransomAmount = Math.max(0L, ransomAmount);
        ClientCaptiveData.ransomCurrencyText = ransomCurrencyText == null ? "" : ransomCurrencyText;
        ClientCaptiveData.ransomContact = ransomContact == null ? "" : ransomContact;
        ClientCaptiveData.ransomExpiresRemainingTicks = Math.max(0L, ransomExpiresRemainingTicks);
        ClientCaptiveData.ransomStatus = ransomStatus == null ? "" : ransomStatus;
    }

    public static void tick() {
        if (!captive) {
            return;
        }
        if (capRemainingTicks > 0L) {
            capRemainingTicks = Math.max(0L, capRemainingTicks - 1L);
        }
        if (ransomExpiresRemainingTicks > 0L) {
            ransomExpiresRemainingTicks = Math.max(0L, ransomExpiresRemainingTicks - 1L);
        }
    }

    public static void clear() {
        captive = false;
        lawful = false;
        captor = "";
        capRemainingTicks = 0L;
        ransomAmount = 0L;
        ransomCurrencyText = "";
        ransomContact = "";
        ransomExpiresRemainingTicks = 0L;
        ransomStatus = "";
    }

    public static boolean captive() {
        return captive;
    }

    public static boolean lawful() {
        return lawful;
    }

    public static String captor() {
        return captor;
    }

    public static long capRemainingTicks() {
        return capRemainingTicks;
    }

    public static boolean hasRansom() {
        return captive && ransomAmount > 0L && !ransomStatus.isEmpty();
    }

    public static long ransomAmount() {
        return ransomAmount;
    }

    public static String ransomCurrencyText() {
        return ransomCurrencyText;
    }

    public static String ransomContact() {
        return ransomContact;
    }

    public static long ransomExpiresRemainingTicks() {
        return ransomExpiresRemainingTicks;
    }

    public static String ransomStatus() {
        return ransomStatus;
    }
}
