package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.neoforged.fml.ModList;

/**
 * Exposure, the photography mod, on NeoForge 1.21.1 (0.8.0 review I3).
 *
 * <p>The Forge 1.20.1 build verifies captures against Exposure 1.7.7's server-side frame event. No Exposure build for
 * NeoForge 1.21.1 has been verified, and its frames are data components rather than the 1.20.1 frame tag, so this port
 * binds nothing: with Exposure installed it reports {@code unverified}, and a photograph handed in is a descriptive
 * item attachment (a claim) like any other item. Nothing here names an Exposure type or string.
 */
public final class ExposureBridge {

    public static final String MOD_ID = "exposure";

    /** Why the port has no capture adapter; shown by {@code /crime evidence status}. */
    public static final String UNVERIFIED = "unverified: no Exposure build for NeoForge 1.21.1 has been verified; "
            + "photographs are attached as items (claims)";

    private static volatile boolean initialised;
    private static volatile String status = "not initialised";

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
        status = UNVERIFIED;
        McaCrime.LOGGER.info("MCA: Crime - Exposure detected; its captures are not verified on NeoForge 1.21.1, so "
                + "photographs can be attached to cases only as items.");
    }

    /** {@code absent}, {@code disabled by config} or {@code unverified...}. */
    public static String status() {
        return status;
    }

    private static boolean enabled() {
        try {
            return McaCrimeConfig.COMMON.exposureAdapter.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }
}
