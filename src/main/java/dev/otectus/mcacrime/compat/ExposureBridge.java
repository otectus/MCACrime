package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraftforge.fml.ModList;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The optional-classloading seam for Exposure, the photography mod (0.8.0 review I3), built to the same discipline as
 * {@link LocksReforgedBridge}: the adapter is reached by name, after a mod-presence check, and reports what it found
 * rather than claiming support it cannot prove.
 *
 * <p>Verified against Exposure 1.7.7 for Forge 1.20.1. Its server-side {@code ModifyFrameDataEvent} carries the
 * photographer and the frame, which the server stamps with the photographer, position, dimension and time. The list of
 * entities "in frame" is the camera client's own claim, resolved by UUID and not checked by Exposure, so the adapter
 * re-checks every one itself and uses only those it confirms. The image is never looked at.
 */
public final class ExposureBridge {

    public static final String MOD_ID = "exposure";

    private static volatile boolean initialised;
    private static volatile String status = "not initialised";
    private static final AtomicLong CAPTURES = new AtomicLong();
    private static final AtomicLong ATTACHED = new AtomicLong();

    private ExposureBridge() {
    }

    public static synchronized void init() {
        if (initialised) {
            return;
        }
        initialised = true;
        if (!enabled()) {
            status = "disabled by config";
            return;
        }
        if (ModList.get() == null || !ModList.get().isLoaded(MOD_ID)) {
            status = "absent";
            return;
        }
        try {
            Object answer = Class.forName("dev.otectus.mcacrime.compat.exposure.ExposureCaptureAdapter")
                    .getMethod("register").invoke(null);
            status = String.valueOf(answer);
            McaCrime.LOGGER.info("MCA: Crime - Exposure detected; capture adapter: {}", status);
        } catch (Throwable t) {
            status = "unsupported:" + t.getClass().getSimpleName();
            McaCrime.LOGGER.warn("MCA: Crime - Exposure is installed but its capture adapter could not start; "
                    + "photographs can still be attached as unverified items.", t);
        }
    }

    /** {@code absent}, {@code disabled by config}, {@code ready...} or {@code unsupported:<reason>}. */
    public static String status() {
        if (status.startsWith("ready")) {
            return status + " captures=" + CAPTURES.get() + " attached=" + ATTACHED.get();
        }
        return status;
    }

    /** Called by the adapter for every server-side capture it was handed. */
    public static void captured(int attached) {
        CAPTURES.incrementAndGet();
        if (attached > 0) {
            ATTACHED.addAndGet(attached);
        }
    }

    private static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.exposureAdapter.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }
}
