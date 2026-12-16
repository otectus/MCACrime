package dev.otectus.mcacrime.action;

/**
 * Server-derived, non-leaking contextual legal metadata carried with {@code ActionMenuS2CPacket}.
 *
 * <p>Reflects only authoritative public/player-known context (jurisdiction, visible role, own
 * legal scrutiny, and directly visible onlookers) — never hidden NPC loyalty, purse amounts,
 * guard search watch timers, or unseen observers.
 */
public record ActionMenuContext(
        String subtitle,
        String jurisdictionLabel,
        String legalStatusKey,
        String relationSummary,
        RiskLevel baseRisk,
        ScrutinyLevel scrutiny,
        WitnessVisibility witnesses,
        boolean masked,
        boolean requireWitnessForHeat) {

    public enum RiskLevel {
        NONE("none"),
        LOW("low"),
        MEDIUM("medium"),
        HIGH("high");

        private final String lower;

        RiskLevel(String lower) {
            this.lower = lower;
        }

        public String labelKey() {
            return "gui.mcacrime.context.risk." + lower;
        }
    }

    public enum ScrutinyLevel {
        CLEAR("clear"),
        LOW("low"),
        ELEVATED("elevated"),
        HIGH("high"),
        WANTED("wanted");

        private final String lower;

        ScrutinyLevel(String lower) {
            this.lower = lower;
        }

        public String labelKey() {
            return "gui.mcacrime.context.scrutiny." + lower;
        }
    }

    public enum WitnessVisibility {
        CLEAR("clear"),
        BYSTANDERS_VISIBLE("bystanders"),
        GUARD_VISIBLE("guard");

        private final String lower;

        WitnessVisibility(String lower) {
            this.lower = lower;
        }

        public String labelKey() {
            return "gui.mcacrime.context.witness." + lower;
        }
    }

    public static final ActionMenuContext EMPTY = new ActionMenuContext(
            "", "", "gui.mcacrime.context.status.neutral", "",
            RiskLevel.LOW, ScrutinyLevel.CLEAR, WitnessVisibility.CLEAR, false, true);

    public ActionMenuContext {
        subtitle = clamp(subtitle, 256);
        jurisdictionLabel = clamp(jurisdictionLabel, 128);
        legalStatusKey = legalStatusKey == null || legalStatusKey.isBlank()
                ? "gui.mcacrime.context.status.neutral"
                : clamp(legalStatusKey, 128);
        relationSummary = clamp(relationSummary, 128);
        baseRisk = baseRisk == null ? RiskLevel.LOW : baseRisk;
        scrutiny = scrutiny == null ? ScrutinyLevel.CLEAR : scrutiny;
        witnesses = witnesses == null ? WitnessVisibility.CLEAR : witnesses;
    }

    private static String clamp(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
