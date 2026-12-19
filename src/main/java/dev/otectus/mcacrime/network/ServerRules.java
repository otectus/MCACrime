package dev.otectus.mcacrime.network;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.config.CrimeWorldSettings;
import net.minecraft.server.MinecraftServer;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The effective server rules a client may quote (0.8.0 review B2): feature switches, limits and the legal force
 * policy, resolved on the server from the world's own game rules where they apply and from the COMMON config
 * otherwise. A client renders these; it never reads its own copy of the COMMON config as if it were the server's.
 *
 * <p>Values are short strings ({@code true}/{@code false}, numbers, enum names) keyed by stable ids, so a newer
 * server can add a rule without an older reader misplacing one. Nothing here is secret: every value is something
 * a player could learn by trying.
 */
public final class ServerRules {

    /** A ceiling on entries, enforced on both sides of the wire. */
    public static final int MAX_ENTRIES = 96;
    /** A ceiling on one key's and one value's length. */
    public static final int MAX_LENGTH = 64;

    private ServerRules() {
    }

    /** The rules in force on {@code server} now. */
    public static Map<String, String> build(@Nullable MinecraftServer server) {
        Map<String, String> out = new LinkedHashMap<>();
        CrimeWorldSettings world = server == null ? null : safely(() -> CrimeWorldSettings.resolve(server), null);
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (world != null) {
            put(out, "crime.detection", world.crimeDetection());
            put(out, "crime.observations", world.observations());
            put(out, "crime.pvp", world.pvpCrime());
            put(out, "crime.reports", world.playerReports());
            put(out, "crime.witness_for_heat", world.requireWitnessForHeat());
            put(out, "npc.thieves", world.thieves());
            put(out, "npc.mugging", world.npcMugging());
            put(out, "npc.serious", world.seriousNpcCrime());
            out.put("combat.thief_policy", world.thiefCombatPolicy().name());
        }
        put(out, "npc.theft", () -> c.npcCrimeTheft.get());
        put(out, "npc.violence", () -> c.npcCrimeViolence.get());
        put(out, "npc.kidnapping", () -> c.npcCrimeKidnapping.get());
        put(out, "npc.lethal", () -> c.npcLethalAttacks.get());
        put(out, "npc.kidnap_players", () -> c.npcKidnapPlayers.get());
        put(out, "combat.outlaw_legal", () -> c.outlawCombatLegal.get());
        put(out, "restraints.self_application", () -> c.allowSelfApplication.get());
        putInt(out, "restraints.channel_ticks", () -> c.applicationChannelTicks.get());
        putInt(out, "restraints.vulnerability_gates", () -> c.vulnerabilityGates.get().size());
        putNumber(out, "transport.chain_length", () -> c.maxChainLength.get());
        putNumber(out, "transport.break_length", () -> c.overextensionLength.get());
        put(out, "transport.fence_anchors", () -> c.allowFenceAnchors.get());
        put(out, "transport.hook_anchors", () -> c.allowTripwireHookAnchors.get());
        putNumber(out, "detention.load_radius", () -> c.deviceLoadRadiusBlocks.get());
        putInt(out, "detention.breakout", () -> c.pilloryBreakoutTransitions.get());
        var policy = dev.otectus.mcacrime.ledger.CapitalPolicy.current();
        var settings = policy.settings();
        put(out, "detention.capital", policy.valid() && settings.enabled());
        put(out, "capital.heat", settings.heat());
        out.put("capital.threshold", Integer.toString(settings.threshold()));
        out.put("capital.mode", settings.mode());
        out.put("capital.basis", settings.basis());
        put(out, "detention.guillotine", () -> c.guillotineEnabled.get());
        put(out, "detention.gallows", () -> c.gallowsEnabled.get());
        put(out, "detention.snare", () -> c.snareEnabled.get());
        put(out, "detention.unlawful_use", () -> c.allowUnlawfulDeviceUse.get());
        putInt(out, "locks.ring_capacity", () -> dev.otectus.mcacrime.locks.LockInteractions.maxKeysPerRing());
        out.put("locks.foreign_policy", safely(() -> c.foreignLockPolicy.get(), "REFUSE"));
        put(out, "locks.tampering_law", () -> c.lockTamperingLaw.get());
        put(out, "lockpicking.enabled", () -> c.enableLockpicking.get());
        put(out, "lockpicking.destructive", () -> c.lockpickDestructiveOutcome.get());
        put(out, "mask.enabled", () -> c.maskEnabled.get());
        put(out, "mask.defers_heat", () -> c.maskSuppressesHeat.get() && c.maskDefersHeat.get());
        put(out, "jail.build_cells", () -> c.buildHoldingCell.get());
        if (server != null) {
            out.put("jail.provisioning", safely(() -> dev.otectus.mcacrime.facility.JailProvisioning.effective(server).name(),
                    "LEGACY_TEMPORARY"));
        }
        put(out, "guard.enabled", () -> c.guardServiceEnabled.get());
        out.put("guard.standing", safely(() -> c.guardRequiredStanding.get(), "NEUTRAL"));
        put(out, "evidence.enabled", () -> c.evidenceEnabled.get());
        out.put("compat.locks_reforged", safely(dev.otectus.mcacrime.compat.LocksReforgedBridge::status, "unknown"));
        out.put("compat.townstead", safely(() -> dev.otectus.mcacrime.compat.TownsteadBridge.installed()
                ? "installed" : "absent", "unknown"));
        out.put("compat.reputation", safely(dev.otectus.mcacrime.compat.ReputationBridge::status, "unknown"));
        out.put("compat.quests", safely(dev.otectus.mcacrime.compat.McaQuestsBridge::status, "unknown"));
        out.put("compat.capitals", safely(dev.otectus.mcacrime.compat.CapitalsBridge::status, "unknown"));
        out.put("compat.evidence", safely(() -> dev.otectus.mcacrime.evidence.EvidenceAdapters.summary("evidence"),
                "unknown"));
        out.put("compat.exposure", safely(() -> dev.otectus.mcacrime.evidence.EvidenceAdapters.summary("exposure"),
                "unknown"));
        // Older clients ignore extra entries. Never evict an existing server rule to send a name.
        for (var type : dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.all().stream()
                .sorted(java.util.Comparator.comparing(t -> t.id().toString())).toList()) {
            if (out.size() + 2 > MAX_ENTRIES) break;
            String id = type.id().toString();
            if (id.length() + 2 > MAX_LENGTH) continue;
            String key = dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.translationKey(type.id());
            String fallback = dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.display(type.id());
            if (!id.equals(fallback)) out.put("n:" + id, fallback);
            if (key.length() <= MAX_LENGTH && !key.equals("crime." + type.id().getNamespace() + "." + type.id().getPath()))
                out.put("k:" + id, key);
        }
        return bounded(out);
    }

    /** {@code map}, with every key and value clipped and no more than {@link #MAX_ENTRIES} entries. */
    public static Map<String, String> bounded(Map<String, String> map) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (out.size() >= MAX_ENTRIES) {
                break;
            }
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            out.put(clip(entry.getKey()), clip(entry.getValue()));
        }
        return out;
    }

    private static String clip(String value) {
        return value.length() > MAX_LENGTH ? value.substring(0, MAX_LENGTH) : value;
    }

    private static void put(Map<String, String> out, String key, boolean value) {
        out.put(key, Boolean.toString(value));
    }

    private static void put(Map<String, String> out, String key, Supplier<Boolean> value) {
        Boolean read = safely(value, null);
        if (read != null) {
            out.put(key, read.toString());
        }
    }

    private static void putInt(Map<String, String> out, String key, Supplier<Integer> value) {
        Integer read = safely(value, null);
        if (read != null) {
            out.put(key, read.toString());
        }
    }

    private static void putNumber(Map<String, String> out, String key, Supplier<? extends Number> value) {
        Number read = safely(value, null);
        if (read != null) {
            double d = read.doubleValue();
            out.put(key, d == Math.rint(d) ? Long.toString((long) d) : String.format(java.util.Locale.ROOT, "%.1f", d));
        }
    }

    private static <T> T safely(Supplier<T> read, T fallback) {
        try {
            T value = read.get();
            return value == null ? fallback : value;
        } catch (RuntimeException | LinkageError notAvailable) {
            return fallback;
        }
    }
}
