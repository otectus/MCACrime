package dev.otectus.mcacrime.evidence;

import dev.otectus.mcacrime.compat.ExposureBridge;

/**
 * What each optional evidence provider can do on this server (0.8.0 review I2/I3), for the guide's live rules and
 * {@code /crime evidence status}. Each answer separates attachment-only support from admissible server facts.
 */
public final class EvidenceAdapters {

    /**
     * Why the Evidence mod has no adapter: no build of it was available to verify, so its mod id, its sample items and
     * how their metadata is produced are all unconfirmed, and an adapter written against a guess could turn a forged
     * or disinfected sample into a fact. Its samples can still be handed in as items: claims, never admissible.
     */
    public static final String EVIDENCE_UNVERIFIED = "unverified: no Evidence mod build was verified for this release; "
            + "samples can be attached as items (claims), never as admissible facts";

    private EvidenceAdapters() {
    }

    /**
     * The same answer short enough for the guide's live rules (which clip at 64 characters): what a player can
     * rely on, not the diagnostics.
     */
    public static String summary(String provider) {
        if ("evidence".equals(provider)) {
            return "unverified: items only, never admissible";
        }
        if ("exposure".equals(provider)) {
            String status = ExposureBridge.status();
            if (status.startsWith("ready")) {
                return "verified captures; the image is never read";
            }
            if (status.startsWith("unverified")) {
                return "unverified on NeoForge: photographs are claims";
            }
            return status.startsWith("unsupported") ? "unsupported here: photographs are claims" : status;
        }
        return "absent";
    }

    /** A short status for one provider id. */
    public static String status(String provider) {
        if ("exposure".equals(provider)) {
            return ExposureBridge.status();
        }
        if ("evidence".equals(provider)) {
            return EVIDENCE_UNVERIFIED;
        }
        return "absent";
    }
}
