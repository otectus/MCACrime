package dev.otectus.mcacrime.compat.mca;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The typed facade over {@link McaBinding}: MCA's API expressed entirely in vanilla and JDK types.
 *
 * <p>Every field here is {@code static final} and assigned once in {@code <clinit>}, which is what
 * keeps this fast — HotSpot constant-folds a {@code static final} {@link Class} or
 * {@link MethodHandle}, so {@link #isVillager} folds to the same check {@code instanceof} would emit
 * and a bound handle inlines through to MCA's method. That matters more here than in the sibling mods:
 * {@code CrimeGate#resolveOffender} calls {@link #isVillager} on every {@code LivingHurtEvent} in the
 * world, so this is the hottest MCA read in the suite.
 *
 * <p><b>Nothing in this class can throw.</b> Unbound members are constant stubs (see
 * {@link McaBinding.Resolution#handle}), and every accessor below additionally swallows
 * {@link Throwable} and returns its documented empty value. That is deliberate belt-and-braces, and it
 * is the whole point of the layer: the bare {@code instanceof VillagerEntityMCA} this replaced could
 * not be caught at all, because the failure happened while the JVM resolved the type rather than
 * inside the method, and it crash-looped dedicated servers on MCA 7.7.1.
 *
 * <p>Keep {@link McaBinding}'s core (root probe, {@code Member}, {@code Resolution}, stub synthesis)
 * identical to the copies in MCA: Quests, MCA: Reputation and MCA: Conversations. Only the manifest
 * and this facade differ per mod.
 */
public final class McaHandles {

    private static final McaBinding.Resolution R = resolveQuietly();

    private McaHandles() {
    }

    private static McaBinding.Resolution resolveQuietly() {
        try {
            return McaBinding.resolveAgainst(McaHandles.class.getClassLoader());
        } catch (Throwable t) {
            return McaBinding.absent();
        }
    }

    /** The live resolution, for logging and {@code /crime debug mca}. */
    public static McaBinding.Resolution resolution() {
        return R;
    }

    /** True when MCA bound well enough to be useful. */
    public static boolean available() {
        return VILLAGER != null;
    }

    // --- classes -------------------------------------------------------------------------------
    private static final Class<?> VILLAGER = R.cls(McaBinding.VILLAGER_CLASS);
    private static final Class<?> VILLAGER_LIKE = R.cls(McaBinding.VILLAGER_LIKE_CLASS);

    // --- handles -------------------------------------------------------------------------------
    private static final MethodHandle H_BRAIN = R.handle(McaBinding.GET_VILLAGER_BRAIN);
    private static final MethodHandle H_PERSONALITY = R.handle(McaBinding.GET_PERSONALITY);
    private static final MethodHandle H_SET_ARMOR_WEAR = R.handle(McaBinding.VILLAGER_BRAIN_SET_ARMOR_WEAR);
    private static final MethodHandle H_IS_PANICKING = R.handle(McaBinding.VILLAGER_BRAIN_IS_PANICKING);
    private static final MethodHandle H_DOMINANT_SLOT = R.handle(McaBinding.VILLAGER_LIKE_GET_DOMINANT_SLOT);
    private static final MethodHandle H_GET_TRAITS = R.handle(McaBinding.VILLAGER_LIKE_GET_TRAITS);
    private static final MethodHandle H_HAS_TRAIT_NAME = R.handle(McaBinding.TRAITS_HAS_TRAIT_NAME);
    private static final MethodHandle H_VILLAGE_MANAGER_UNREADABLE = R.handle(McaBinding.VILLAGE_MANAGER_UNREADABLE);
    private static final MethodHandle H_UNREACHABLE_COMBAT_CONTAINS = R.handle(McaBinding.UNREACHABLE_COMBAT_CONTAINS);

    /** Whether {@code entity} carries the named MCA trait (e.g. {@code "athletic"}), safe-false when unbound. */
    public static boolean hasTrait(Object entity, String traitName) {
        if (!isVillagerLike(entity) || traitName == null || traitName.isBlank()
                || !R.has(McaBinding.VILLAGER_LIKE_GET_TRAITS) || !R.has(McaBinding.TRAITS_HAS_TRAIT_NAME)) {
            return false;
        }
        Object traits = ref(H_GET_TRAITS, entity);
        if (traits == null) {
            return false;
        }
        try {
            return (boolean) H_HAS_TRAIT_NAME.invoke(traits, traitName);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when MCA 7.8.5+ has marked {@code target} as an unreachable combat target for {@code guard}. */
    public static boolean isUnreachableCombatTarget(Object guard, Object target) {
        if (!isVillager(guard) || target == null || !R.has(McaBinding.UNREACHABLE_COMBAT_CONTAINS)) {
            return false;
        }
        try {
            return (boolean) H_UNREACHABLE_COMBAT_CONTAINS.invoke(guard, target);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String personalityName(Object entity) {
        return isVillager(entity) ? personalityNameFromValue(ref(H_PERSONALITY, ref(H_BRAIN, entity))) : null;
    }

    /**
     * Extracts a lowercased personality name from either an MCA enum (7.6–7.7) or an extensible
     * registry-backed Personality object / ResourceLocation (MCA 7.8+, whose {@code toString()} is
     * {@code "mca:<name>"}). Returns {@code null} on null, blank, or unprintable {@code Object@hash}.
     */
    public static String personalityNameFromValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Enum<?> e) {
            return e.name().toLowerCase(Locale.ROOT);
        }
        if (value instanceof ResourceLocation rl) {
            String path = rl.getPath();
            return path.isBlank() ? null : path.toLowerCase(Locale.ROOT);
        }
        String raw = value.toString();
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('@') >= 0) {
            return null;
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            trimmed = trimmed.substring(colon + 1);
        }
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }
    private static final MethodHandle H_RESIDENCY = R.handle(McaBinding.GET_RESIDENCY);
    private static final MethodHandle H_PROFESSION_ID = R.handle(McaBinding.GET_PROFESSION_ID);
    private static final MethodHandle H_AGE_STATE = R.handle(McaBinding.GET_AGE_STATE);
    private static final MethodHandle H_MEMORIES_FOR = R.handle(McaBinding.GET_MEMORIES_FOR_PLAYER);
    private static final MethodHandle H_REWARD_HEARTS = R.handle(McaBinding.REWARD_HEARTS);
    private static final MethodHandle H_HEARTS = R.handle(McaBinding.GET_HEARTS);
    private static final MethodHandle H_HOME_VILLAGE = R.handle(McaBinding.GET_HOME_VILLAGE);
    private static final MethodHandle H_VILLAGE_ID = R.handle(McaBinding.VILLAGE_GET_ID);
    private static final MethodHandle H_RANK = R.handle(McaBinding.TASKS_RANK);
    private static final MethodHandle H_VILLAGE_NAME = R.handle(McaBinding.VILLAGE_GET_NAME);
    private static final MethodHandle H_VILLAGE_MANAGER = R.handle(McaBinding.VILLAGE_MANAGER_GET);
    private static final MethodHandle H_VILLAGE_CENTER = R.handle(McaBinding.VILLAGE_GET_CENTER);
    private static final MethodHandle H_VILLAGE_BUILDINGS = R.handle(McaBinding.VILLAGE_GET_BUILDINGS);
    private static final MethodHandle H_BUILDING_POS0 = R.handle(McaBinding.BUILDING_GET_POS0);
    private static final MethodHandle H_BUILDING_POS1 = R.handle(McaBinding.BUILDING_GET_POS1);
    private static final MethodHandle H_BUILDING_TYPE = R.handle(McaBinding.BUILDING_GET_TYPE);
    private static final MethodHandle H_BUILDING_STRUCTURE = R.handle(McaBinding.BUILDING_GET_STRUCTURE);
    private static final MethodHandle H_VILLAGE_AT = R.handle(McaBinding.VILLAGE_MANAGER_AT_POSITION);
    private static final MethodHandle H_VILLAGE_BY_ID = R.handle(McaBinding.VILLAGE_MANAGER_GET_OR_EMPTY);
    private static final MethodHandle H_VILLAGE_RESIDENTS = R.handle(McaBinding.VILLAGE_GET_RESIDENTS);
    private static final MethodHandle H_VILLAGE_POPULATION = R.handle(McaBinding.VILLAGE_GET_POPULATION);
    private static final MethodHandle H_VILLAGE_IS_VILLAGE = R.handle(McaBinding.VILLAGE_IS_VILLAGE);
    private static final MethodHandle H_IS_GUARD = R.handle(McaBinding.VILLAGER_IS_GUARD);
    private static final MethodHandle H_PROFESSION_IMPORTANT = R.handle(McaBinding.VILLAGER_IS_PROFESSION_IMPORTANT);
    private static final MethodHandle H_SET_PROFESSION = R.handle(McaBinding.VILLAGER_SET_PROFESSION);
    private static final boolean POPULATION_BOUND =
            R.has(McaBinding.VILLAGE_GET_RESIDENTS)
                    && R.has(McaBinding.VILLAGE_GET_POPULATION)
                    && R.has(McaBinding.VILLAGER_SET_PROFESSION);
    private static final MethodHandle H_RELATIONSHIP_OF = R.handle(McaBinding.RELATIONSHIP_OF);
    private static final MethodHandle H_PARTNER_UUID = R.handle(McaBinding.GET_PARTNER_UUID);
    private static final MethodHandle H_FAMILY_ENTRY = R.handle(McaBinding.GET_FAMILY_ENTRY);
    private static final MethodHandle H_STREAM_PARENTS = R.handle(McaBinding.NODE_STREAM_PARENTS);
    private static final MethodHandle H_CHILDREN = R.handle(McaBinding.NODE_CHILDREN);
    private static final MethodHandle H_SIBLINGS = R.handle(McaBinding.NODE_SIBLINGS);
    private static final MethodHandle H_ALL_RELATIVES = R.handle(McaBinding.NODE_ALL_RELATIVES);
    private static final MethodHandle H_FAMILY_TREE_GET = R.handle(McaBinding.FAMILY_TREE_GET);
    private static final MethodHandle H_FAMILY_TREE_GET_OR_EMPTY = R.handle(McaBinding.FAMILY_TREE_GET_OR_EMPTY);
    private static final MethodHandle H_NODE_IS_DECEASED = R.handle(McaBinding.NODE_IS_DECEASED);
    private static final MethodHandle H_NODE_IS_PLAYER = R.handle(McaBinding.NODE_IS_PLAYER);
    private static final MethodHandle H_NODE_GET_NAME = R.handle(McaBinding.NODE_GET_NAME);
    private static final MethodHandle H_NODE_PARTNER = R.handle(McaBinding.NODE_PARTNER);
    private static final MethodHandle H_RELATIONSHIP_IS_MARRIED = R.handle(McaBinding.RELATIONSHIP_IS_MARRIED);
    private static final MethodHandle H_RELATIONSHIP_GET_STATE = R.handle(McaBinding.RELATIONSHIP_GET_STATE);

    // --- type tests ----------------------------------------------------------------------------

    /**
     * True for an MCA human villager. This is the replacement for {@code instanceof VillagerEntityMCA}
     * and, unlike it, cannot throw when MCA is absent or has moved: an unbound class is simply null.
     */
    public static boolean isVillager(Object entity) {
        Class<?> type = VILLAGER;
        return type != null && type.isInstance(entity);
    }

    /** True for anything implementing MCA's {@code VillagerLike} (villagers and the zombie variant). */
    public static boolean isVillagerLike(Object entity) {
        Class<?> type = VILLAGER_LIKE;
        return type != null && type.isInstance(entity);
    }

    // --- villager reads ------------------------------------------------------------------------

    /** The villager's profession id, or null. */
    public static ResourceLocation professionId(Object entity) {
        if (!isVillagerLike(entity)) {
            return null;
        }
        return ref(H_PROFESSION_ID, entity) instanceof ResourceLocation id ? id : null;
    }

    /**
     * Lowercased {@code name()} of the villager's MCA age state (e.g. {@code adult}), or null. MCA
     * enums never leave this class as MCA types — comparing the name is what lets one binary span a
     * version where the enum was reshaped.
     */
    public static String ageStateName(Object entity) {
        return isVillagerLike(entity) ? enumName(ref(H_AGE_STATE, entity)) : null;
    }

    /** The player's relationship hearts with this villager. Safe default: 0. */
    public static int hearts(Object villager, Player player) {
        if (!isVillager(villager) || player == null) {
            return 0;
        }
        Object memories = ref(H_MEMORIES_FOR, ref(H_BRAIN, villager), player);
        if (memories == null) {
            return 0;
        }
        try {
            return (int) H_HEARTS.invoke(memories);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Adds relationship hearts through MCA's own reward path. No-op on any failure. */
    public static void rewardHearts(Object villager, ServerPlayer player, int amount) {
        Object brain = isVillager(villager) ? ref(H_BRAIN, villager) : null;
        if (brain == null || player == null) {
            return;
        }
        try {
            H_REWARD_HEARTS.invoke(brain, player, amount);
        } catch (Throwable ignored) {
            // Hearts are progression, never correctness; a failed payout must not kill the tick.
        }
    }

    /** The id of the villager's MCA home village, or empty when it has none. */
    public static OptionalInt homeVillageId(Object villager) {
        Object residency = isVillager(villager) ? ref(H_RESIDENCY, villager) : null;
        Object village = unwrap(ref(H_HOME_VILLAGE, residency));
        if (village == null) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of((int) H_VILLAGE_ID.invoke(village));
        } catch (Throwable t) {
            // Distinguished from a real id of 0: an unreadable village is "no village", not village 0.
            return OptionalInt.empty();
        }
    }

    /**
     * The display name of a village in {@code level}, by MCA's own village id, or empty.
     *
     * <p>Empty covers every way this can fail to mean anything: MCA absent, the id belonging to a
     * village that has since been dissolved, or a village whose name is blank. A caller that gets
     * empty must fall back to something a player can read — never to the {@code dimension/id} key,
     * which is a storage detail.
     *
     * <p>Looked up per call rather than cached. Villages are renameable in MCA's own UI, and a name
     * cached at world load would go stale the first time somebody used it; this runs when a screen
     * opens, not in any tick loop.
     */
    public static boolean managesVillage(ServerPlayer player, int villageId) {
        Object village = village(player.serverLevel(), villageId);
        if (village == null || !isRealVillage(village) || villageIdOf(village) != villageId) return false;
        try {
            Object rank = H_RANK.invoke(village, player);
            return rank instanceof Enum<?> value && ("MAYOR".equals(value.name()) || "MONARCH".equals(value.name()));
        } catch (Throwable unavailable) {
            return false;
        }
    }

    public static Optional<String> villageName(Object serverLevel, int villageId) {
        if (serverLevel == null || villageId < 0) {
            return Optional.empty();
        }
        Object manager;
        try {
            manager = H_VILLAGE_MANAGER.invoke(serverLevel);
        } catch (Throwable t) {
            return Optional.empty();
        }
        Object village = unwrap(ref(H_VILLAGE_BY_ID, manager, villageId));
        if (village == null) {
            return Optional.empty();
        }
        Object name = ref(H_VILLAGE_NAME, village);
        return name instanceof String text && !text.isBlank() ? Optional.of(text) : Optional.empty();
    }

    /**
     * The nearest MCA village whose border, expanded by {@code radius} blocks, contains the position.
     *
     * <p>The community a crime is charged to when its victim has no home village of their own — a
     * bridged guard's hidden stand-in, a villager between homes. MCA: Reputation resolves the same
     * case the same way, so the two mods name one community for one deed.
     */
    public static OptionalInt nearestVillageId(net.minecraft.server.level.ServerLevel level,
                                               net.minecraft.core.BlockPos pos, int radius) {
        if (level == null || pos == null || radius < 0
                || !R.has(McaBinding.VILLAGE_MANAGER_AT_POSITION) || !R.has(McaBinding.VILLAGE_MANAGER_GET)) {
            return OptionalInt.empty();
        }
        try {
            Object village = unwrap(H_VILLAGE_AT.invoke(H_VILLAGE_MANAGER.invoke(level), pos, radius));
            return village == null ? OptionalInt.empty() : OptionalInt.of((int) H_VILLAGE_ID.invoke(village));
        } catch (Throwable unavailable) {
            return OptionalInt.empty();
        }
    }

    // --- village geometry (0.8.0 review) -------------------------------------------------------------

    /** One MCA building as plain values: its type and its inclusive box. */
    public record BuildingView(int id, String type, net.minecraft.core.BlockPos min, net.minecraft.core.BlockPos max,
                               int structure) {
        public BuildingView(int id, String type, net.minecraft.core.BlockPos min, net.minecraft.core.BlockPos max) {
            this(id, type, min, max, -1);
        }

        public boolean contains(net.minecraft.core.BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY()
                    && pos.getY() <= max.getY() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
        }
    }

    /** Whether everything a village's geometry needs bound, as a unit. */
    public static boolean villageGeometryAvailable() {
        return available() && R.capabilityMissing(McaBinding.VILLAGE_GEOMETRY_CAPABILITY).isEmpty();
    }

    /**
     * Whether MCA's {@code VillageManager} is reachable and readable for {@code serverLevel}.
     * False when MCA is absent, the manager cannot be obtained, or MCA 7.8.5+ flags unreadable saved data.
     */
    public static boolean villageManagerReadable(Object serverLevel) {
        if (serverLevel == null || !R.has(McaBinding.VILLAGE_MANAGER_GET)) {
            return false;
        }
        try {
            Object manager = H_VILLAGE_MANAGER.invoke(serverLevel);
            if (manager == null) {
                return false;
            }
            if (R.has(McaBinding.VILLAGE_MANAGER_UNREADABLE)) {
                return !(boolean) H_VILLAGE_MANAGER_UNREADABLE.invoke(manager);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The MCA village with this id in {@code serverLevel}, or null. */
    @javax.annotation.Nullable
    public static Object village(Object serverLevel, int villageId) {
        if (serverLevel == null || villageId < 0) {
            return null;
        }
        try {
            return unwrap(ref(H_VILLAGE_BY_ID, H_VILLAGE_MANAGER.invoke(serverLevel), villageId));
        } catch (Throwable t) {
            return null;
        }
    }

    /** A village's centre, or empty. */
    public static java.util.Optional<net.minecraft.core.BlockPos> villageCenter(Object village) {
        Object center = village == null ? null : ref(H_VILLAGE_CENTER, village);
        return center instanceof net.minecraft.core.Vec3i vec
                ? java.util.Optional.of(new net.minecraft.core.BlockPos(vec)) : java.util.Optional.empty();
    }

    /** A village's buildings, each as a box and a type. Empty when any part cannot be read. */
    public static List<BuildingView> villageBuildings(Object village) {
        Object buildings = village == null ? null : ref(H_VILLAGE_BUILDINGS, village);
        if (!(buildings instanceof java.util.Map<?, ?> map)) {
            return List.of();
        }
        List<BuildingView> out = new ArrayList<>();
        try {
            for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
                Object building = entry.getValue();
                Object type = ref(H_BUILDING_TYPE, building);
                Object a = ref(H_BUILDING_POS0, building);
                Object b = ref(H_BUILDING_POS1, building);
                if (!(entry.getKey() instanceof Integer id) || !(type instanceof String name)
                        || !(a instanceof net.minecraft.core.BlockPos p0) || !(b instanceof net.minecraft.core.BlockPos p1)) {
                    continue;
                }
                out.add(new BuildingView(id, name,
                        new net.minecraft.core.BlockPos(Math.min(p0.getX(), p1.getX()), Math.min(p0.getY(), p1.getY()),
                                Math.min(p0.getZ(), p1.getZ())),
                        new net.minecraft.core.BlockPos(Math.max(p0.getX(), p1.getX()), Math.max(p0.getY(), p1.getY()),
                                Math.max(p0.getZ(), p1.getZ())), structureOf(building)));
            }
        } catch (RuntimeException concurrentChange) {
            return List.copyOf(out);
        }
        return out;
    }

    private static int structureOf(Object building) {
        if (!R.has(McaBinding.BUILDING_GET_STRUCTURE)) return -1;
        try {
            return (int) H_BUILDING_STRUCTURE.invoke(building);
        } catch (Throwable unreadable) {
            return -1;
        }
    }

    /** The level whose MCA village manager this is, or null. */
    @javax.annotation.Nullable
    public static net.minecraft.server.level.ServerLevel levelOf(net.minecraft.server.MinecraftServer server, Object manager) {
        if (server == null || manager == null || !R.has(McaBinding.VILLAGE_MANAGER_GET)) return null;
        for (var level : server.getAllLevels()) {
            try {
                if (H_VILLAGE_MANAGER.invoke(level) == manager) return level;
            } catch (Throwable unavailable) {
                return null;
            }
        }
        return null;
    }

    // --- village population (guard top-up) ------------------------------------------------------

    /**
     * True when everything the guard-population pass needs actually bound.
     *
     * <p>Checked as a set rather than per call: converting villagers with only half the picture --
     * residents but no population, say -- would produce a target computed from nothing and a village
     * full of guards. Absent means the feature silently does not run, which is the correct behaviour
     * for an opt-in convenience on a soft dependency.
     */
    public static boolean populationAvailable() {
        return available() && POPULATION_BOUND;
    }

    /**
     * Every village in {@code serverLevel}.
     *
     * <p>No binding is needed to enumerate them: MCA's {@code VillageManager} implements
     * {@code java.lang.Iterable<Village>}, so a plain JDK type check on the already-bound manager is
     * enough and there is no extra member to drift.
     */
    public static List<Object> villagesIn(Object serverLevel) {
        if (serverLevel == null || !R.has(McaBinding.VILLAGE_MANAGER_GET)) {
            return List.of();
        }
        Object manager;
        try {
            manager = H_VILLAGE_MANAGER.invoke(serverLevel);
        } catch (Throwable t) {
            return List.of();
        }
        if (!(manager instanceof Iterable<?> villages)) {
            return List.of();
        }
        List<Object> out = new ArrayList<>();
        try {
            for (Object village : villages) {
                if (village != null) {
                    out.add(village);
                }
            }
        } catch (Throwable t) {
            return List.copyOf(out);
        }
        return out;
    }

    /**
     * MCA's actual bounds at this position, with zero expansion; never uses a resident's home (0.7.7 on
     * this port, from the Forge tree). The Thief combat policy asks it for the community whose warrants
     * cover a target standing here.
     */
    public static OptionalInt villageAt(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (!R.has(McaBinding.VILLAGE_MANAGER_AT_POSITION) || !R.has(McaBinding.VILLAGE_MANAGER_GET)) return OptionalInt.empty();
        try {
            Object village = unwrap(H_VILLAGE_AT.invoke(H_VILLAGE_MANAGER.invoke(level), pos, 0));
            return village == null ? OptionalInt.empty() : OptionalInt.of((int) H_VILLAGE_ID.invoke(village));
        } catch (Throwable unavailable) { return OptionalInt.empty(); }
    }

    /**
     * Whether MCA considers this a real village rather than a couple of huts.
     *
     * <p>Defaults to <b>true</b> when unbound. An unreadable check should not stop the feature working;
     * the population figure below is what actually bounds it.
     */
    public static boolean isRealVillage(Object village) {
        if (village == null) {
            return false;
        }
        if (!R.has(McaBinding.VILLAGE_IS_VILLAGE)) {
            return true;
        }
        try {
            return (boolean) H_VILLAGE_IS_VILLAGE.invoke(village);
        } catch (Throwable t) {
            return true;
        }
    }

    /** The village population MCA itself uses for its guard target. Zero when unreadable. */
    public static int villagePopulation(Object village) {
        if (village == null || !R.has(McaBinding.VILLAGE_GET_POPULATION)) {
            return 0;
        }
        try {
            return Math.max(0, (int) H_VILLAGE_POPULATION.invoke(village));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** MCA's own id for a village object, or -1 when unreadable. Used only for logging and keys. */
    public static int villageIdOf(Object village) {
        if (village == null) {
            return -1;
        }
        try {
            return (int) H_VILLAGE_ID.invoke(village);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** The loaded residents of a village, or empty when unreadable. */
    public static List<Object> villageResidents(Object village, Object serverLevel) {
        if (village == null || serverLevel == null || !R.has(McaBinding.VILLAGE_GET_RESIDENTS)) {
            return List.of();
        }
        Object result;
        try {
            result = H_VILLAGE_RESIDENTS.invoke(village, serverLevel);
        } catch (Throwable t) {
            return List.of();
        }
        if (!(result instanceof List<?> list)) {
            return List.of();
        }
        List<Object> out = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry != null) {
                out.add(entry);
            }
        }
        return out;
    }

    /**
     * MCA's own guard test, which covers its archers as well as its guards.
     *
     * <p>Broader than {@code McaCompat.isGuard}, which matches the {@code guard} profession path only.
     * The population count deliberately uses the broader one: an archer MCA spawned is a guard as far
     * as MCA's own target is concerned, and counting it as an ordinary villager would have this mod
     * convert past the target it shares with MCA.
     */
    public static boolean isMcaGuard(Object villager) {
        if (!isVillager(villager) || !R.has(McaBinding.VILLAGER_IS_GUARD)) {
            return false;
        }
        try {
            return (boolean) H_IS_GUARD.invoke(villager);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Whether MCA considers this villager's profession too important to overwrite.
     *
     * <p>Defaults to <b>true</b> when unbound, the opposite way round from {@link #isRealVillage} and
     * deliberately so: an unreadable permissive check costs nothing, while an unreadable protective one
     * would let this mod convert a village's only cleric into a guard.
     */
    public static boolean isProfessionImportant(Object villager) {
        if (!isVillager(villager)) {
            return true;
        }
        if (!R.has(McaBinding.VILLAGER_IS_PROFESSION_IMPORTANT)) {
            return true;
        }
        try {
            return (boolean) H_PROFESSION_IMPORTANT.invoke(villager);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Sets a villager's profession through MCA's own setter.
     *
     * <p><b>False does not mean nothing happened.</b> MCA's setter writes villager data, randomises
     * clothing and rewrites the family-tree profession before it refreshes the brain, so a throw part
     * way through leaves a partially changed villager. The old contract here claimed the opposite and
     * callers relied on it; the occupation transaction (0.7.2) verifies by reading the profession back
     * and rolls back what it captured rather than trusting this return value.
     */
    public static boolean setProfession(Object villager, Object profession) {
        if (!isVillager(villager) || profession == null || !R.has(McaBinding.VILLAGER_SET_PROFESSION)) {
            return false;
        }
        try {
            H_SET_PROFESSION.invoke(villager, profession);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // --- thief occupation (0.7.2) ----------------------------------------------------------------

    private static final MethodHandle H_GET_CLOTHES = R.handle(McaBinding.VILLAGER_GET_CLOTHES);
    private static final MethodHandle H_SET_CLOTHES = R.handle(McaBinding.VILLAGER_SET_CLOTHES);
    private static final MethodHandle H_NODE_PROFESSION_ID = R.handle(McaBinding.NODE_GET_PROFESSION_ID);
    private static final MethodHandle H_NODE_SET_PROFESSION = R.handle(McaBinding.NODE_SET_PROFESSION);
    private static final MethodHandle H_DESPAWN_DELAY = R.handle(McaBinding.VILLAGER_GET_DESPAWN_DELAY);
    private static final MethodHandle H_SET_DESPAWN_DELAY = R.handle(McaBinding.VILLAGER_SET_DESPAWN_DELAY);

    /**
     * The members of the thief-occupation bundle that are missing, or an empty list when it is whole.
     *
     * <p>Asked once per transaction rather than per call, so the rejection names the capability
     * instead of surfacing as a clothing string that silently failed to restore.
     */
    public static List<String> thiefOccupationCapability() {
        return R.capabilityMissing(McaBinding.THIEF_OCCUPATION_CAPABILITY);
    }

    /** True when every member of the thief-occupation bundle bound. */
    public static boolean thiefOccupationAvailable() {
        return available() && thiefOccupationCapability().isEmpty();
    }

    /** The villager's MCA clothing identifier, or empty when it could not be read. */
    public static Optional<String> clothes(Object villager) {
        if (!isVillagerLike(villager) || !R.has(McaBinding.VILLAGER_GET_CLOTHES)) {
            return Optional.empty();
        }
        Object value = ref(H_GET_CLOTHES, villager);
        return value instanceof String s ? Optional.of(s) : Optional.empty();
    }

    /**
     * Restores a captured clothing identifier. False on any failure.
     *
     * <p>MCA 7.7 added a clothing-lock flag that its own randomisation respects; writing through
     * {@code setClothes(String)} does not touch that flag, so a player who locked an outfit keeps it
     * locked after a rollback.
     */
    public static boolean setClothes(Object villager, String clothes) {
        if (!isVillagerLike(villager) || clothes == null || !R.has(McaBinding.VILLAGER_SET_CLOTHES)) {
            return false;
        }
        try {
            H_SET_CLOTHES.invoke(villager, clothes);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The profession id MCA's family tree records for this villager, or empty. */
    public static Optional<ResourceLocation> familyProfessionId(Object entity) {
        if (!R.has(McaBinding.NODE_GET_PROFESSION_ID)) {
            return Optional.empty();
        }
        Object value = ref(H_NODE_PROFESSION_ID, familyEntry(entity));
        return value instanceof ResourceLocation id ? Optional.of(id) : Optional.empty();
    }

    /**
     * Writes the family-tree profession, which MCA's own setter keeps in step with the entity.
     *
     * <p>Takes a <em>vanilla</em> {@code VillagerProfession} as an opaque {@link Object}, so the
     * no-static-linkage rule holds on both sides of the call.
     */
    public static boolean setFamilyProfession(Object entity, Object profession) {
        if (profession == null || !R.has(McaBinding.NODE_SET_PROFESSION)) {
            return false;
        }
        Object node = familyEntry(entity);
        if (node == null) {
            return false;
        }
        try {
            H_NODE_SET_PROFESSION.invoke(node, profession);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * MCA's despawn countdown for a temporary inn occupant, or 0 for a permanent villager.
     *
     * <p>Positive means the entity is scheduled to vanish or be reset regardless of its trading XP,
     * so it must never be recruited: the XP floor that protects every other committed Thief from
     * MCA's reset does not protect this one.
     */
    public static int despawnDelay(Object villager) {
        if (!isVillager(villager) || !R.has(McaBinding.VILLAGER_GET_DESPAWN_DELAY)) {
            return 0;
        }
        try {
            return (int) H_DESPAWN_DELAY.invoke(villager);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Marks a spawned MCA villager as a temporary non-resident (preventing bed claiming and village
     * population drift while {@code ticks > 0}). Refreshed periodically while a dispatched bounty guard
     * remains active, and discarded explicitly on withdrawal before reaching {@code 1}.
     */
    public static boolean setDespawnDelay(Object villager, int ticks) {
        if (!isVillager(villager) || !R.has(McaBinding.VILLAGER_SET_DESPAWN_DELAY)) {
            return false;
        }
        try {
            H_SET_DESPAWN_DELAY.invoke(villager, ticks);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Instructs MCA's {@code VillagerBrain} whether this villager keeps armor equipped off-duty. */
    public static boolean setArmorWear(Object villager, boolean wear) {
        if (!isVillager(villager) || !R.has(McaBinding.VILLAGER_BRAIN_SET_ARMOR_WEAR)) {
            return false;
        }
        Object brain = ref(H_BRAIN, villager);
        if (brain == null) {
            return false;
        }
        try {
            H_SET_ARMOR_WEAR.invoke(brain, wear);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when MCA's {@code VillagerBrain} currently reports panic activity. */
    public static boolean isPanicking(Object villager) {
        if (!isVillager(villager) || !R.has(McaBinding.VILLAGER_BRAIN_IS_PANICKING)) {
            return false;
        }
        Object brain = ref(H_BRAIN, villager);
        if (brain == null) {
            return false;
        }
        try {
            return (boolean) H_IS_PANICKING.invoke(brain);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Returns MCA's dominant weapon slot (respecting left-handed traits), defaulting to MAINHAND. */
    public static net.minecraft.world.entity.EquipmentSlot dominantSlot(Object villager) {
        if (!isVillagerLike(villager) || !R.has(McaBinding.VILLAGER_LIKE_GET_DOMINANT_SLOT)) {
            return net.minecraft.world.entity.EquipmentSlot.MAINHAND;
        }
        Object slot = ref(H_DOMINANT_SLOT, villager);
        return slot instanceof net.minecraft.world.entity.EquipmentSlot eq
                ? eq : net.minecraft.world.entity.EquipmentSlot.MAINHAND;
    }

    // --- relationship graph --------------------------------------------------------------------

    /** True once MCA's relationship API bound; {@code RansomService} falls back when it did not. */
    public static boolean relationshipApiAvailable() {
        return R.has(McaBinding.RELATIONSHIP_OF) && R.has(McaBinding.GET_FAMILY_ENTRY);
    }

    /** The entity's MCA spouse UUID, or empty. Works for players as well as villagers. */
    public static Optional<UUID> partnerUuid(Object entity) {
        Object relationship = relationshipOf(entity);
        return unwrap(ref(H_PARTNER_UUID, relationship)) instanceof UUID id ? Optional.of(id) : Optional.empty();
    }

    public static List<UUID> parentUuids(Object entity) {
        return uuids(ref(H_STREAM_PARENTS, familyEntry(entity)));
    }

    public static List<UUID> childUuids(Object entity) {
        return uuids(ref(H_CHILDREN, familyEntry(entity)));
    }

    public static List<UUID> siblingUuids(Object entity) {
        return uuids(ref(H_SIBLINGS, familyEntry(entity)));
    }

    /** UUIDs of relatives up to {@code generations} away (grandparents, grandchildren, and so on). */
    public static List<UUID> closeRelativeUuids(Object entity, int generations) {
        return uuids(ref(H_ALL_RELATIVES, familyEntry(entity), generations));
    }

    public static boolean isMarried(Object entity) {
        Object rel = relationshipOf(entity);
        if (rel == null || !R.has(McaBinding.RELATIONSHIP_IS_MARRIED)) {
            return false;
        }
        try {
            return (boolean) H_RELATIONSHIP_IS_MARRIED.invoke(rel);
        } catch (Throwable t) {
            return false;
        }
    }

    public static Optional<String> relationshipState(Object entity) {
        return Optional.ofNullable(enumName(ref(H_RELATIONSHIP_GET_STATE, relationshipOf(entity))));
    }

    public static boolean isDeceasedInFamilyTree(ServerLevel level, UUID uuid) {
        Object node = familyTreeNode(level, uuid);
        if (node == null || !R.has(McaBinding.NODE_IS_DECEASED)) {
            return false;
        }
        try {
            return (boolean) H_NODE_IS_DECEASED.invoke(node);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isPlayerInFamilyTree(ServerLevel level, UUID uuid) {
        Object node = familyTreeNode(level, uuid);
        if (node == null || !R.has(McaBinding.NODE_IS_PLAYER)) {
            return false;
        }
        try {
            return (boolean) H_NODE_IS_PLAYER.invoke(node);
        } catch (Throwable t) {
            return false;
        }
    }

    public static Optional<String> familyTreeName(ServerLevel level, UUID uuid) {
        Object name = ref(H_NODE_GET_NAME, familyTreeNode(level, uuid));
        return name instanceof String s && !s.isBlank() ? Optional.of(s) : Optional.empty();
    }

    public static Optional<UUID> familyTreePartner(ServerLevel level, UUID uuid) {
        Object partner = ref(H_NODE_PARTNER, familyTreeNode(level, uuid));
        return partner instanceof UUID id && (id.getMostSignificantBits() != 0L || id.getLeastSignificantBits() != 0L)
                ? Optional.of(id) : Optional.empty();
    }

    public static List<UUID> familyTreeParents(ServerLevel level, UUID uuid) {
        return uuids(ref(H_STREAM_PARENTS, familyTreeNode(level, uuid)));
    }

    public static List<UUID> familyTreeChildren(ServerLevel level, UUID uuid) {
        return uuids(ref(H_CHILDREN, familyTreeNode(level, uuid)));
    }

    public static List<UUID> familyTreeSiblings(ServerLevel level, UUID uuid) {
        return uuids(ref(H_SIBLINGS, familyTreeNode(level, uuid)));
    }

    public static List<UUID> familyTreeRelatives(ServerLevel level, UUID uuid, int generations) {
        return uuids(ref(H_ALL_RELATIVES, familyTreeNode(level, uuid), generations));
    }

    private static Object familyTreeNode(ServerLevel level, UUID uuid) {
        if (level == null || uuid == null || !R.has(McaBinding.FAMILY_TREE_GET)
                || !R.has(McaBinding.FAMILY_TREE_GET_OR_EMPTY)) {
            return null;
        }
        try {
            Object tree = H_FAMILY_TREE_GET.invoke(level);
            return unwrap(ref(H_FAMILY_TREE_GET_OR_EMPTY, tree, uuid));
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object relationshipOf(Object entity) {
        if (entity == null) {
            return null;
        }
        try {
            return unwrap(H_RELATIONSHIP_OF.invoke(entity));
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object familyEntry(Object entity) {
        return ref(H_FAMILY_ENTRY, relationshipOf(entity));
    }

    // --- shared containment --------------------------------------------------------------------

    private static Object ref(MethodHandle handle, Object receiver) {
        // The receiver null-check is not redundant with the stub contract: a *bound* handle would
        // throw NullPointerException on the receiver cast that asType inserted.
        if (receiver == null) {
            return null;
        }
        try {
            return handle.invoke(receiver);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object ref(MethodHandle handle, Object receiver, Object a) {
        if (receiver == null) {
            return null;
        }
        try {
            return handle.invoke(receiver, a);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object unwrap(Object maybeOptional) {
        return maybeOptional instanceof Optional<?> opt ? opt.orElse(null) : null;
    }

    /** Lowercased {@code name()} of an MCA enum value, or null — how every enum read leaves this class. */
    private static String enumName(Object value) {
        return value instanceof Enum<?> e ? e.name().toLowerCase(Locale.ROOT) : null;
    }

    /**
     * MCA's family-graph accessors are not uniform — {@code streamParents} and {@code getAllRelatives}
     * return a {@code Stream<UUID>} while {@code children} and {@code siblings} return a
     * {@code Set<UUID>} — so both shapes are accepted and anything else reads as empty.
     */
    private static List<UUID> uuids(Object value) {
        List<UUID> out = new ArrayList<>();
        try {
            if (value instanceof Stream<?> stream) {
                stream.forEach(e -> {
                    if (e instanceof UUID id) {
                        out.add(id);
                    }
                });
            } else if (value instanceof Collection<?> collection) {
                for (Object e : collection) {
                    if (e instanceof UUID id) {
                        out.add(id);
                    }
                }
            }
        } catch (Throwable t) {
            return List.of();
        }
        return out;
    }
}
