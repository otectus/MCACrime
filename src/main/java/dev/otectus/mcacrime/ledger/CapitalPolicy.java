package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.config.CrimeGameRules;
import dev.otectus.mcacrime.crime.type.CrimeTypeRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.GameRules;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.*;

/** Read-only sentencing and settlement policy. Execution authorization remains a separate live check. */
public final class CapitalPolicy {
    public static final Set<String> MURDERS = Set.of("mcacrime:kill_villager", "mcacrime:kill_guard",
            "mcacrime:mugging_murder", "mcacrime:murder_player");

    private CapitalPolicy() {}

    public record Decision(boolean capital, String reason, List<UUID> cases, Long heat, long threshold,
                           String mode, String basis, int revision, String crime) {
        public Decision {
            cases = List.copyOf(cases);
        }

        public net.minecraft.network.chat.Component message() {
            var line = net.minecraft.network.chat.Component.translatable(
                    capital ? "mcacrime.law.capital" : "mcacrime.law.custodial");
            if (!crime.isEmpty()) {
                var id = ResourceLocation.tryParse(crime);
                if (id != null) line.append(" · ").append(net.minecraft.network.chat.Component.translatableWithFallback(
                        CrimeTypeRegistry.translationKey(id), CrimeTypeRegistry.display(id)));
            }
            if (heat != null) line.append(" · ").append(net.minecraft.network.chat.Component.translatable(
                    "mcacrime.law.heat", heat, heat >= threshold ? "≥" : "<", threshold));
            return line;
        }

        public String summary() {
            return (capital ? "Capital" : "Custodial") + " · " + reason
                    + (crime.isEmpty() ? "" : " · " + crime)
                    + (heat == null ? "" : " · Heat " + heat + (heat >= threshold ? " ≥ " : " < ") + threshold)
                    + " (" + mode + ", " + basis + ")";
        }
    }

    public record Charge(UUID id, String type) {}

    public record Settings(boolean enabled, boolean npc, List<String> allow, List<String> deny,
                           boolean heat, int threshold, String mode, String basis, int max, String source) {
        public Settings {
            allow = List.copyOf(allow);
            deny = List.copyOf(deny);
        }
    }

    public record Policy(Settings settings, Set<String> allow, Set<String> deny, boolean valid,
                         List<String> warnings, int revision) {
        public Decision evaluate(Collection<Charge> charges, boolean npc, Long sentencing, Long original) {
            var s = settings;
            Long heat = npc || !s.heat ? null : "PRE_SURRENDER".equals(s.basis) ? original : sentencing;
            boolean meets = heat != null && heat >= s.threshold;
            List<UUID> eligible = new ArrayList<>();
            List<UUID> matched = new ArrayList<>();
            String crime = "";
            for (Charge charge : charges) {
                if (deny.contains("*") || deny.contains(charge.type)) continue;
                eligible.add(charge.id);
                if (allow.contains("*") || allow.contains(charge.type)) {
                    matched.add(charge.id);
                    if (crime.isEmpty()) crime = charge.type;
                }
            }
            boolean byCrime = !matched.isEmpty() && (!s.heat || !"HEAT_ONLY".equals(s.mode));
            boolean ok = !s.heat ? byCrime : switch (s.mode) {
                case "OR" -> byCrime || meets;
                case "AND" -> byCrime && meets;
                case "HEAT_ONLY" -> meets;
                default -> false;
            };
            String refusal = !valid ? "INVALID_POLICY" : !s.enabled ? "DISABLED" : npc && !s.npc ? "NPC"
                    : eligible.isEmpty() ? charges.isEmpty() ? "NO_CASE" : "BLACKLIST"
                    : ok ? null : "NEITHER";
            boolean capital = refusal == null;
            String reason = capital ? byCrime ? meets ? "BOTH" : "CRIME" : "HEAT" : refusal;
            // In OR mode a remaining eligible charge still supports a Heat finding after dismissal.
            var evidence = byCrime && !(meets && "OR".equals(s.mode)) ? matched : eligible;
            return new Decision(capital, reason, evidence, heat, s.threshold, s.heat ? s.mode : "OFF",
                    s.basis, revision, byCrime ? crime : "");
        }
    }

    public static Policy compile(Settings s, Map<String, Set<String>> groups, java.util.function.Predicate<String> known) {
        List<String> warnings = new ArrayList<>();
        Set<String> allow = new HashSet<>(), deny = new HashSet<>();
        boolean valid = resolve(s.allow, groups, known, allow, false, warnings)
                & resolve(s.deny, groups, known, deny, true, warnings);
        if (!Set.of("OR", "AND", "HEAT_ONLY").contains(s.mode)
                || !Set.of("SENTENCING", "PRE_SURRENDER").contains(s.basis)) {
            warnings.add("Invalid heatMode or heatBasis. Choose OR, AND or HEAT_ONLY and SENTENCING or PRE_SURRENDER.");
            valid = false;
        }
        if (s.threshold < 1 || s.threshold > s.max) {
            warnings.add("heatThreshold must be 1.." + s.max + " before enabling Heat.");
            if (s.heat) valid = false;
        }
        if (allow.isEmpty()) warnings.add("Empty crimeWhitelist matches no offenses.");
        if (!Collections.disjoint(allow, deny) || deny.contains("*") || allow.contains("*") && !deny.isEmpty())
            warnings.add("Overlapping selectors. crimeBlacklist wins per case, including for aggregate Heat.");
        if (!valid) warnings.add("New capital sentences withheld until corrected.");
        return new Policy(s, Set.copyOf(allow), Set.copyOf(deny), valid, List.copyOf(warnings),
                Objects.hash(s, allow, deny, valid));
    }

    private static boolean resolve(List<String> selectors, Map<String, Set<String>> groups,
                                   java.util.function.Predicate<String> known, Set<String> result,
                                   boolean deny, List<String> warnings) {
        boolean valid = true;
        for (String selector : selectors) {
            boolean group = selector.startsWith("#");
            String id = group ? selector.substring(1) : selector;
            if ("*".equals(selector)) result.add("*");
            else if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                warnings.add("Invalid selector " + selector + ". Use namespace:id, #namespace:group or *.");
                valid = false;
            } else if (group ? !groups.containsKey(id) : !known.test(id)) {
                warnings.add("Unresolved selector " + selector + ". Restore the pack or remove this entry.");
                if (deny) valid = false;
            } else if (group) result.addAll(groups.get(id));
            else result.add(id);
        }
        return valid;
    }

    private static GameRules world() {
        var server = ServerLifecycleHooks.getCurrentServer();
        return server != null && server.overworld() != null && server.getGameRules().getBoolean(CrimeGameRules.USE_WORLD_RULES)
                ? server.getGameRules() : null;
    }

    public static boolean masterEnabled() {
        var w = world();
        return McaCrimeConfig.COMMON.capitalPunishmentEnabled.get()
                && (w == null || w.getInt(CrimeGameRules.CAPITAL) == 0);
    }

    private static Settings read() {
        var c = McaCrimeConfig.COMMON;
        var w = world();
        int heat = w == null ? 0 : w.getInt(CrimeGameRules.CAPITAL_HEAT);
        int threshold = w == null ? 0 : w.getInt(CrimeGameRules.CAPITAL_THRESHOLD);
        int mode = w == null ? 0 : w.getInt(CrimeGameRules.CAPITAL_MODE);
        int basis = w == null ? 0 : w.getInt(CrimeGameRules.CAPITAL_BASIS);
        if (heat < 0 || heat > 2 || threshold < 0 || threshold > 1_000_000_000
                || mode < 0 || mode > 3 || basis < 0 || basis > 2)
            throw new IllegalArgumentException("Invalid world Heat rule");
        return new Settings(masterEnabled() && c.requiresExecutionDevice.get(), c.npcOffendersEligible.get(),
                c.capitalWhitelist.get(), c.capitalBlacklist.get(), heat == 0 ? c.capitalHeatEnabled.get() : heat == 2,
                threshold == 0 ? c.capitalHeatThreshold.get() : threshold,
                new String[]{c.capitalHeatMode.get(), "OR", "AND", "HEAT_ONLY"}[mode],
                new String[]{c.capitalHeatBasis.get(), "SENTENCING", "PRE_SURRENDER"}[basis],
                c.heatMax.get(), w == null ? "COMMON" : "COMMON + world (0 inherits) master="
                        + w.getInt(CrimeGameRules.CAPITAL) + " heat=" + heat + " threshold=" + threshold
                        + " mode=" + mode + " basis=" + basis);
    }

    private record Cache(Object revision, Object overrides, Policy policy) {}
    private static volatile Cache cache;

    public static Policy current() {
        try {
            var groups = CrimeTypeRegistry.groups();
            if (!CrimeTypeRegistry.ready() && ServerLifecycleHooks.getCurrentServer() != null)
                return unavailable("Crime definitions unavailable");
            Settings settings = read();
            Object overrides = dev.otectus.mcacrime.config.LawOverrides.revision();
            Cache found = cache;
            if (found != null && found.overrides == overrides && found.revision == CrimeTypeRegistry.revision() && found.policy.settings.equals(settings)) return found.policy;
            if (!dev.otectus.mcacrime.config.LawOverrides.errors().isEmpty())
                return unavailable("Invalid lawOverrides. Run /crime validate before sentencing.");
            Policy policy = compile(settings, groups, id -> CrimeTypeRegistry.getOrBuiltin(ResourceLocation.tryParse(id)).isPresent());
            cache = new Cache(CrimeTypeRegistry.revision(), overrides, policy);
            return policy;
        } catch (RuntimeException invalid) {
            if (ServerLifecycleHooks.getCurrentServer() == null && invalid instanceof IllegalStateException)
                return compile(new Settings(true, false, List.copyOf(MURDERS), List.of(), false,
                        500, "OR", "SENTENCING", 1000000, "defaults"), Map.of(), MURDERS::contains);
            return unavailable("Invalid capital settings. Check lists, integers and mode: " + invalid.getMessage());
        }
    }

    private static Policy unavailable(String message) {
        return new Policy(new Settings(false, false, List.of(), List.of(), false, 500, "OR", "SENTENCING",
                0, "unavailable"), Set.of(), Set.of(), false, List.of(message), 0);
    }

    public static Decision assess(Collection<CrimeRecord> assessed, boolean npc, Long sentencingHeat, Long preSurrenderHeat) {
        return current().evaluate(assessed.stream().filter(Objects::nonNull).filter(CrimeRecord::actionable)
                .filter(r -> CrimeTypeRegistry.enabled(r.type()))
                .map(r -> new Charge(r.id(), r.type().toString())).toList(), npc, sentencingHeat, preSurrenderHeat);
    }
}
