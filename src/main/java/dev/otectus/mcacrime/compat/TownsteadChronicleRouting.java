package dev.otectus.mcacrime.compat;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Who publishes each family of public legal consequence into Townstead's Chronicles: one publisher per
 * family, decided by what is actually negotiated rather than by which mods are present.
 *
 * <h2>The table</h2>
 *
 * <p>Townstead 0.8.0's own bridge listens to MCA: Crime's events by class name. With MCA: Reputation
 * installed it takes player deeds from Reputation's incident feed instead of {@code CrimeCommittedEvent} —
 * on mod presence alone. That is right while MCA: Crime is actually delivering its deeds to Reputation,
 * and leaves a gap when Reputation is installed but that delivery is off or degraded: nobody publishes
 * the deed. This class names that gap and, only when an operator asks for it, fills it.
 *
 * <table>
 *   <tr><th>Family</th><th>Crime alone</th><th>Crime + Reputation, delivery live</th>
 *       <th>Reputation installed, delivery off</th></tr>
 *   <tr><td>player deed</td><td>Townstead (Crime event)</td><td>Townstead (Reputation incident)</td>
 *       <td>MCA: Crime emit if enabled, else none</td></tr>
 *   <tr><td>NPC deed, report, jail/release, captivity/release, fine, warrant</td>
 *       <td colspan="3">Townstead (Crime event); MCA: Crime never publishes these</td></tr>
 *   <tr><td>restitution, civic service, facility recovery</td>
 *       <td colspan="3">MCA: Crime emit if enabled; nothing else publishes these</td></tr>
 * </table>
 *
 * <p>"If enabled" is {@code townstead.chronicleConsequences} (off by default), the Chronicles emit
 * capability, and Townstead's {@code chronicles} system being on in this world. Narrative is cosmetic and
 * at-most-once: legal state never depends on a story having been written.
 */
public final class TownsteadChronicleRouting {

    /** A family of public consequence, as the routing table groups them. */
    public enum Family {
        PLAYER_DEED,
        NPC_DEED,
        REPORT,
        CUSTODY,
        FINE,
        WARRANT,
        RESTITUTION,
        CIVIC_SERVICE,
        FACILITY_RECOVERY
    }

    /** Who publishes one family. */
    public enum Publisher {
        /** Townstead's own bridge, from MCA: Crime's event. */
        TOWNSTEAD_FROM_CRIME_EVENT,
        /** Townstead's own bridge, from MCA: Reputation's incident feed. */
        TOWNSTEAD_FROM_REPUTATION,
        /** MCA: Crime, through {@code ChroniclesApi.emit} under its own namespace. */
        CRIME_EMIT,
        /** Nobody. Reported, never silently assumed to be somebody. */
        NONE
    }

    /** One routing decision with the reason an operator reads. */
    public record Route(Publisher publisher, String reason) {
    }

    /**
     * Everything the decision reads, as plain facts.
     *
     * @param nativeBridge        Townstead's own Chronicles bridge is installed
     * @param reputationInstalled MCA: Reputation is present (which is all Townstead's bridge asks)
     * @param reputationDelivery  MCA: Crime is actually delivering deeds to Reputation right now
     * @param crimeEmitEnabled    {@code townstead.chronicleConsequences} is on
     * @param emitCapability      the Chronicles emit capability is bound
     * @param chroniclesSystemOn  Townstead's {@code chronicles} system runs in this world (true if unknown)
     */
    public record Facts(boolean nativeBridge, boolean reputationInstalled, boolean reputationDelivery,
                        boolean crimeEmitEnabled, boolean emitCapability, boolean chroniclesSystemOn) {
    }

    private TownsteadChronicleRouting() {
    }

    /** The publisher for one family, as a pure function of the facts. */
    public static Route route(Family family, Facts facts) {
        boolean crimeMay = facts.crimeEmitEnabled() && facts.emitCapability() && facts.chroniclesSystemOn();
        String crimeWhyNot = !facts.crimeEmitEnabled() ? "townstead.chronicleConsequences is off"
                : !facts.emitCapability() ? "the Chronicles emit capability is not bound"
                : "Townstead's chronicles system is switched off in this world";
        return switch (family) {
            case PLAYER_DEED -> {
                if (!facts.nativeBridge()) {
                    yield crimeMay ? new Route(Publisher.CRIME_EMIT, "Townstead has no bridge of its own here")
                            : new Route(Publisher.NONE, "Townstead has no bridge of its own, and " + crimeWhyNot);
                }
                if (!facts.reputationInstalled()) {
                    yield new Route(Publisher.TOWNSTEAD_FROM_CRIME_EVENT,
                            "Townstead's bridge subscribes to CrimeCommittedEvent while MCA: Reputation is absent");
                }
                if (facts.reputationDelivery()) {
                    yield new Route(Publisher.TOWNSTEAD_FROM_REPUTATION,
                            "MCA: Crime files its deeds into MCA: Reputation, whose incident feed Townstead reads");
                }
                yield crimeMay
                        ? new Route(Publisher.CRIME_EMIT, "MCA: Reputation is installed, so Townstead does not read "
                        + "CrimeCommittedEvent, but MCA: Crime is not delivering to it; MCA: Crime fills the gap")
                        : new Route(Publisher.NONE, "GAP: MCA: Reputation is installed, so Townstead does not read "
                        + "CrimeCommittedEvent, and MCA: Crime is not delivering deeds to it; " + crimeWhyNot);
            }
            case NPC_DEED, REPORT, CUSTODY, FINE, WARRANT -> facts.nativeBridge()
                    ? new Route(Publisher.TOWNSTEAD_FROM_CRIME_EVENT, "Townstead's bridge subscribes to this event")
                    : new Route(Publisher.NONE, "Townstead has no bridge of its own; MCA: Crime does not publish this");
            case RESTITUTION, CIVIC_SERVICE, FACILITY_RECOVERY -> crimeMay
                    ? new Route(Publisher.CRIME_EMIT, "no other bridge publishes this consequence")
                    : new Route(Publisher.NONE, crimeWhyNot);
        };
    }

    /** The whole table for one set of facts. */
    public static Map<Family, Route> table(Facts facts) {
        Map<Family, Route> out = new EnumMap<>(Family.class);
        for (Family family : Family.values()) {
            out.put(family, route(family, facts));
        }
        return out;
    }

    /** Whether MCA: Crime is the publisher for one family right now. */
    public static boolean crimePublishes(Family family, Facts facts) {
        return route(family, facts).publisher() == Publisher.CRIME_EMIT;
    }

    /** One line per family, for {@code /crime debug townstead}. */
    public static List<String> describe(Facts facts) {
        List<String> lines = new ArrayList<>();
        table(facts).forEach((family, route) -> lines.add(family.name().toLowerCase(Locale.ROOT) + " -> "
                + route.publisher().name().toLowerCase(Locale.ROOT) + " (" + route.reason() + ")"));
        return lines;
    }
}
