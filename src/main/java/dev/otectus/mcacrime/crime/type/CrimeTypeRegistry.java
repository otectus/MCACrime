package dev.otectus.mcacrime.crime.type;

import net.minecraft.resources.ResourceLocation;

import dev.otectus.mcacrime.detect.WitnessChecker;
import dev.otectus.mcacrime.detect.WitnessResult;
import dev.otectus.mcacrime.incident.IncidentContext;
import dev.otectus.mcacrime.incident.IncidentService;
import dev.otectus.mcacrime.incident.ObservationSnapshot;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The loaded crime-type table (spec §5.1), swapped atomically by {@link CrimeTypeLoader} on datapack
 * load/reload. Mirrors {@code mca-quests}' QuestRegistry: {@code volatile} immutable snapshots, with the
 * last load's parse errors exposed for {@code /crime validate}.
 *
 * <p>{@link #getOrBuiltin} is the detector's lookup: datapack entry first, then the hardcoded
 * {@link BuiltinCrimeTypes} fallback, then empty (the detector then aborts that event safely).
 */
public final class CrimeTypeRegistry {

    private record Snapshot(Map<ResourceLocation, CrimeType> types, Map<String, Set<String>> groups,
                            Map<String, List<CrimeRule>> rules, List<String> errors, boolean ready, CrimeRuleIndex index) { }
    private static volatile Snapshot snapshot = new Snapshot(Map.of(), Map.of(), Map.of(), List.of(), false, new CrimeRuleIndex(Map.of()));

    private CrimeTypeRegistry() {
    }

    static void replaceAll(Map<ResourceLocation, CrimeType> loaded, List<String> errors) {
        replaceSnapshot(loaded, groups(), snapshot.rules(), errors);
    }

    static void replaceSnapshot(Map<ResourceLocation, CrimeType> types, Map<String, Set<String>> groups,
                                Map<String, List<CrimeRule>> rules, List<String> errors) {
        java.util.LinkedHashMap<String, Set<String>> groupCopy = new java.util.LinkedHashMap<>();
        groups.forEach((key, value) -> groupCopy.put(key, Set.copyOf(value)));
        java.util.LinkedHashMap<String, List<CrimeRule>> ruleCopy = new java.util.LinkedHashMap<>();
        rules.forEach((key, value) -> ruleCopy.put(key, List.copyOf(value)));
        cooldowns.clear();
        snapshot = new Snapshot(Map.copyOf(types), Map.copyOf(groupCopy), Map.copyOf(ruleCopy), List.copyOf(errors), true, new CrimeRuleIndex(ruleCopy));
    }

    /** Reject a candidate reload without exposing a partial law table. */
    static void reject(List<String> errors) {
        Snapshot old = snapshot;
        snapshot = new Snapshot(old.types(), old.groups(), old.rules(), List.copyOf(errors), old.ready(), old.index());
    }

    /** Server-stop hook: no datapack result may leak into a later integrated server. */
    static void clear() { operations.clear(); cooldowns.clear(); snapshot = new Snapshot(Map.of(), Map.of(), Map.of(), List.of(), false, new CrimeRuleIndex(Map.of())); }

    /** Opaque immutable snapshot identity for policy memoization. */
    public static Object revision() { return snapshot; }

    public static Optional<CrimeType> get(ResourceLocation id) {
        return Optional.ofNullable(snapshot.types().get(id));
    }

    /** Datapack entry, else the built-in fallback, else empty. */
    public static Optional<CrimeType> getOrBuiltin(ResourceLocation id) {
        CrimeType loaded = snapshot.types().get(id);
        return loaded != null ? Optional.of(loaded) : BuiltinCrimeTypes.get(id);
    }

    /** Whether this definition can create new charges. Built-ins remain available before datapacks load. */
    public static boolean enabled(ResourceLocation id) {
        Optional<CrimeType> type = getOrBuiltin(id);
        return type.isPresent() && dev.otectus.mcacrime.config.LawOverrides.flag(id, "enabled", type.get().enabled());
    }

    /** Immutable group snapshot, keyed without the selector's leading {@code #}. */
    public static Map<String, Set<String>> groups() { return snapshot.groups(); }

    public static String translationKey(ResourceLocation id) {
        return getOrBuiltin(id).map(CrimeType::translationKey)
                .orElse("crime." + id.getNamespace() + "." + id.getPath().replace('/', '.'));
    }

    public static String display(ResourceLocation id) {
        return getOrBuiltin(id).map(type -> type.display().isBlank() ? type.id().toString() : type.display())
                .orElse(id.toString());
    }

    public static double fineMultiplier(ResourceLocation id) { return dev.otectus.mcacrime.config.LawOverrides.number(id, "fineMultiplier", getOrBuiltin(id).map(CrimeType::fineMultiplier).orElse(1.0D)); }
    public static double jailMultiplier(ResourceLocation id) { return dev.otectus.mcacrime.config.LawOverrides.number(id, "jailMultiplier", getOrBuiltin(id).map(CrimeType::jailMultiplier).orElse(1.0D)); }
    public static boolean mandatoryCustody(ResourceLocation id) { return dev.otectus.mcacrime.config.LawOverrides.flag(id, "mandatoryCustody", getOrBuiltin(id).map(CrimeType::mandatoryCustody).orElse(false)); }
    public static boolean settleable(ResourceLocation id) { return dev.otectus.mcacrime.config.LawOverrides.flag(id, "settleable", getOrBuiltin(id).map(CrimeType::settleable).orElse(true)); }
    public static List<String> rules() { return snapshot.rules().values().stream().flatMap(List::stream).map(CrimeRule::id).sorted().toList(); }
    public static String explain(String ruleId) {
        return snapshot.rules().values().stream().flatMap(List::stream).filter(rule -> rule.id().equals(ruleId)).findFirst()
                .map(CrimeRule::explain).orElse("Unknown crime rule: " + ruleId);
    }
    public static boolean ready() { return snapshot.ready(); }
    static boolean listens(String trigger) { return snapshot.rules.containsKey(trigger); }

    /** External submissions cannot simulate a native action or bypass a classifier. */
    public static boolean submit(ServerPlayer player, String eventId, UUID operationId) {
        if (player == null || eventId == null || operationId == null || eventId.startsWith("mcacrime:")
                || !eventId.contains(":") || ResourceLocation.tryParse(eventId) == null) return false;
        return action(player, eventId, operationId, player.blockPosition(), null, null, null);
    }

    static boolean action(ServerPlayer player, String trigger, UUID operation, BlockPos pos,
                          BlockState block, ItemStack item, LivingEntity victim) {
        if (player == null || operation == null || pos == null || !snapshot.rules.containsKey(trigger)
                || player.getServer() == null || !player.getServer().isSameThread()
                || player instanceof net.neoforged.neoforge.common.util.FakePlayer || player.isRemoved() || !player.isAlive() || player.isSpectator()
                || player.getServer().getPlayerList().getPlayer(player.getUUID()) != player
                || !player.serverLevel().hasChunkAt(pos) || active
                || !dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(player.serverLevel()).crimeDetection())
            return false;
        ServerLevel level = player.serverLevel();
        UUID incident = named(player.getUUID(), trigger + "/" + operation);
        if (operations.containsKey(incident) || CrimeWorldData.get(level.getServer()).recordById(incident).isPresent())
            return false;
        active = true;
        try {
            var context = new CrimeRuleContext(player, victim, level, pos, block, item, null, null, null);
            var choices = select(trigger, null, incident, context, null);
            if (choices.isEmpty()) return false;
            remember(operations, incident, true);
            boolean committed = false;
            for (var choice : choices) {
                committed |= IncidentService.commitPlayer(choice.incident, player, choice.type, victim, level,
                        WitnessResult.none(), "rule", Map.of("rule", choice.rule, "trigger", trigger,
                                "operation", operation.toString()), null, null, choice.observation,
                        IncidentContext.at(level.dimension().location(), pos)).isPresent();
            }
            return committed;
        } finally {
            active = false;
        }
    }

    private static UUID named(UUID operation, String detail) {
        return UUID.nameUUIDFromBytes((operation + "/" + detail).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static boolean active;
    private static final Map<UUID, Boolean> operations = new LinkedHashMap<>();
    private static final Map<String, Long> cooldowns = new LinkedHashMap<>();

    private static <K, V> void remember(Map<K, V> map, K key, V value) {
        map.put(key, value);
        if (map.size() > 16384) map.remove(map.keySet().iterator().next());
    }

    public record Choice(UUID incident, ResourceLocation type, String rule, ObservationSnapshot observation) {}

    public static List<Choice> classify(UUID operation, LivingEntity actor, LivingEntity victim, ServerLevel level,
                                        ResourceLocation base, String detection, IncidentContext context,
                                        Map<String, String> facts, ObservationSnapshot observed) {
        var fallback = new Choice(operation, base, "", observed);
        if (snapshot.rules.isEmpty() || "command".equals(detection) || "rule".equals(detection))
            return List.of(fallback);
        String trigger = switch (detection == null ? "" : detection) {
            case "damage" -> "kill".equals(facts.get("damage_outcome")) ? "kill" : "harm";
            case "mug_attempt" -> "mugging";
            case "contraband" -> "contraband";
            default -> base.equals(CrimeIds.ATTEMPTED_MUGGING) ? "mugging"
                    : base.equals(CrimeIds.POSSESS_CONTRABAND) ? "contraband" : base.getPath();
        };
        trigger = "mcacrime:" + trigger;
        if (!snapshot.rules.containsKey(trigger)) return List.of(fallback);
        BlockPos pos = context == null ? actor.blockPosition() : context.position();
        BlockState block = context != null && level.hasChunkAt(pos) ? level.getBlockState(pos) : null;
        Boolean owner = null, permitted = null;
        if ("property_theft".equals(detection) && context != null && context.propertyId() != null) {
            var policy = CrimeWorldData.get(level.getServer()).propertyPolicy(context.propertyId());
            if (policy != null && policy.revision() == context.propertyRevision()) {
                permitted = false;
                if (policy.ownerId() != null) owner = actor.getUUID().equals(policy.ownerId());
            }
        } else if ("lock_tampering".equals(detection)) {
            permitted = false;
            if (facts.containsKey("lock_owner")) owner = actor.getUUID().toString().equals(facts.get("lock_owner"));
        }
        ItemStack item = actor.getMainHandItem();
        if ("contraband".equals(detection)) {
            var id = ResourceLocation.tryParse(facts.getOrDefault("contraband.item", ""));
            item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(null);
        }
        var authority = context == null ? dev.otectus.mcacrime.detect.CrimeCommunityResolver.resolve(
                actor instanceof ServerPlayer ? victim : actor, level) : context.selected();
        return select(trigger, base, operation, new CrimeRuleContext(actor, victim, level, pos, block,
                item, owner, permitted, authority.orElse(null)), observed);
    }

    /** A delayed NPC receipt may outlive either entity. Use only facts established at the transfer. */
    public static List<Choice> receipt(UUID operation, UUID actor, ResourceLocation base, ServerLevel level,
                                       BlockPos pos, dev.otectus.mcacrime.api.model.CrimeCommunityKey authority) {
        String trigger = base.equals(CrimeIds.ATTEMPTED_MUGGING) ? "mcacrime:mugging" : base.toString();
        return select(trigger, base, operation, new CrimeRuleContext(null, null, level, pos, null, null,
                null, null, authority, actor), null);
    }

    private static List<Choice> select(String trigger, ResourceLocation base, UUID operation, CrimeRuleContext c,
                                       ObservationSnapshot observed) {
        Choice primary = null;
        Map<ResourceLocation, Choice> additions = new LinkedHashMap<>();
        long now = c.level().getGameTime();
        Map<CrimeAwareness, ObservationSnapshot> scans = null;
        for (var rule : snapshot.index.candidates(trigger, base, c)) {
            if (!rule.enabled() || (!rule.additional() && primary != null)
                    || base != null && !rule.bases().contains(base.toString())
                    || !Boolean.TRUE.equals(rule.condition().test(c))) continue;
            var type = rule.suppress() ? base : rule.crime();
            if (type != null && !enabled(type)) continue;
            String key = c.actorId() + "/" + rule.id();
            if (cooldowns.getOrDefault(key, Long.MIN_VALUE) > now) {
                if (rule.additional()) continue;
                return List.of();
            }
            ObservationSnapshot scan = observed;
            if (rule.witnessed() != null) {
                if (type == null) continue;
                if (c.actor() == null) {
                    if (!rule.witnessed()) continue;
                } else if (scan == null) {
                    var awareness = getOrBuiltin(type).orElseThrow().awareness();
                    if (scans == null) scans = new java.util.HashMap<>();
                    scan = scans.computeIfAbsent(awareness, profile -> new ObservationSnapshot(
                            WitnessChecker.resolve(c.level(), c.actor(), c.victim(), profile),
                            c.actor() instanceof ServerPlayer player && dev.otectus.mcacrime.mask.Masks.isMasked(player), now));
                }
                if (scan != null && scan.witnesses().witnessed() != rule.witnessed()) continue;
            }
            if (rule.cooldownTicks() > 0) remember(cooldowns, key, now + rule.cooldownTicks());
            if (rule.suppress()) return List.of();
            if (rule.additional()) {
                if (additions.size() < 8) additions.putIfAbsent(type,
                        new Choice(named(operation, rule.id()), type, rule.id(), scan));
            } else primary = new Choice(operation, type, rule.id(), scan);
        }
        if (primary == null && base != null) primary = new Choice(operation, base, "", observed);
        List<Choice> result = new ArrayList<>();
        if (primary != null) {
            result.add(primary);
            additions.remove(primary.type());
        }
        result.addAll(additions.values());
        return result;
    }

    public static Collection<CrimeType> all() {
        return snapshot.types().values();
    }

    public static int size() {
        return snapshot.types().size();
    }

    public static List<String> lastErrors() {
        return snapshot.errors();
    }

    /** No-op; exists only to force class-load (and thus the built-in id constants) during setup. */
    public static void bootstrap() {
    }
}
