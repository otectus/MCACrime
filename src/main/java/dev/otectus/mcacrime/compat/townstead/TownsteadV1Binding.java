package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.compat.TownsteadCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Binds Townstead's versioned integration surface, {@code api.v1}, by <em>exact</em> descriptor.
 *
 * <h2>Why a second manifest</h2>
 *
 * <p>Townstead 0.8.0 ships {@code api.v1.TownsteadApiV1}: interfaces and records that name only
 * {@code java.*}, stable {@code net.minecraft.*} types and themselves, frozen once shipped, with a
 * generation ({@code getApiVersion}, always 1 here) and an additive revision ({@code getApiRevision},
 * 2 in 0.8.0). That is the supported boundary, and it is preferred over the legacy facade wherever it
 * can answer. {@link TownsteadBinding} stays for everything v1 cannot express and for installations
 * that predate it; {@code ReflectiveTownsteadBridge} selects exactly one source per capability.
 *
 * <h2>Exact descriptors, not name and arity</h2>
 *
 * <p>The legacy manifest matches by owner, name and arity because Townstead's legacy descriptors carry
 * MCA types this mod may not name. The v1 surface carries none, so every member here is bound by its
 * full parameter list and its return type is checked. That matters: {@code VillagesApi.village} has two
 * two-argument overloads, {@code (MinecraftServer, VillageId)} and {@code (ServerLevel, int)}, and
 * {@code PoliticsApi.faction} has two more. Name and arity would pick whichever the JVM listed first.
 *
 * <h2>Still no static link</h2>
 *
 * <p>Townstead types are named here only as dotted strings and loaded through the class loader that
 * loaded this class; every handle is adapted to an erased shape, so a v1 record crosses as a plain
 * {@link Object} and is read through its accessors (the contract), never constructed (not the
 * contract). {@code NoTownsteadStaticLinkTest} scans this class like every other.
 *
 * <h2>Two steps: bind, then negotiate</h2>
 *
 * <p>{@link #resolveAgainst} only looks members up; it never runs a Townstead initialiser, which is
 * what lets {@code TownsteadV1BindingProbeTest} run it against a real jar outside a game.
 * {@link Resolution#negotiate()} then calls {@code TownsteadApiV1.get()}, reads the generation and the
 * revision, and gates each member on the revision that added it. Only a server does the second step.
 */
public final class TownsteadV1Binding {

    /** Townstead's package root, dotted; see {@link TownsteadBinding#resolveAgainst} for why. */
    static final String PACKAGE = "com.aetherianartificer.townstead.";

    /** The v1 package every member owner below is named relative to. */
    static final String V1 = PACKAGE + "api.v1.";

    /** The one generation this adapter speaks. A different answer degrades the whole v1 path. */
    public static final int SUPPORTED_GENERATION = 1;

    /** The revision this manifest was written against (Townstead 0.8.0). Higher is additive and fine. */
    public static final int REVIEWED_REVISION = 2;

    /** A later generation's entry point, probed by name only so diagnostics can say it exists. */
    private static final String NEXT_GENERATION_PROBE = PACKAGE + "api.v2.TownsteadApiV2";

    // ---------------------------------------------------------------------------------------------
    // Members
    // ---------------------------------------------------------------------------------------------

    /**
     * One v1 member: an interface method, a static entry point or a record accessor.
     *
     * <p>{@code ret} and {@code params} are each either a {@link Class} (JDK, vanilla, primitive) or a
     * {@link String} naming a v1 type relative to {@link #V1}. {@code capability} is null for the core
     * members every v1 binding needs (the entry point, the version reads and the facade accessors).
     */
    public static final class Member {

        private final boolean isStatic;
        private final String owner;
        private final String name;
        private final Object ret;
        private final Object[] params;
        @Nullable
        private final TownsteadCapability capability;
        private final int since;
        private final boolean optional;

        private Member(boolean isStatic, String owner, String name, Object ret, Object[] params,
                       @Nullable TownsteadCapability capability, int since, boolean optional) {
            this.isStatic = isStatic;
            this.owner = owner;
            this.name = name;
            this.ret = ret;
            this.params = params;
            this.capability = capability;
            this.since = since;
            this.optional = optional;
        }

        /** The same member, added in a later API revision: unbound below it even when present. */
        Member since(int revision) {
            return new Member(isStatic, owner, name, ret, params, capability, revision, optional);
        }

        /** The same member, enriching its capability without being required by it. */
        Member optional() {
            return new Member(isStatic, owner, name, ret, params, capability, since, true);
        }

        @Nullable
        public TownsteadCapability capability() {
            return capability;
        }

        public int since() {
            return since;
        }

        public boolean isOptional() {
            return optional;
        }

        /** The owner, relative to {@code api.v1}. */
        public String owner() {
            return owner;
        }

        /** The return type: a {@link Class}, or a v1 type name relative to {@code api.v1}. */
        public Object returnSpec() {
            return ret;
        }

        /** The parameter types, each a {@link Class} or a v1 type name relative to {@code api.v1}. */
        public List<Object> parameterSpecs() {
            return List.of(params);
        }

        public boolean isStatic() {
            return isStatic;
        }

        public String name() {
            return name;
        }

        @Override
        public String toString() {
            StringBuilder out = new StringBuilder(owner).append('#').append(name).append('(');
            for (int i = 0; i < params.length; i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(simple(params[i]));
            }
            return out.append(')').append(simple(ret)).toString();
        }

        private static String simple(Object type) {
            if (type instanceof Class<?> c) {
                return c.getSimpleName();
            }
            String s = String.valueOf(type);
            int dot = s.lastIndexOf('.');
            return dot < 0 ? s : s.substring(dot + 1);
        }

        /** Every reference type erased to Object, primitives kept, receiver first for an instance member. */
        MethodType erasedType() {
            List<Class<?>> types = new ArrayList<>();
            if (!isStatic) {
                types.add(Object.class);
            }
            for (Object param : params) {
                types.add(erase(param));
            }
            return MethodType.methodType(erase(ret), types);
        }

        private static Class<?> erase(Object type) {
            return type instanceof Class<?> c && c.isPrimitive() ? c : Object.class;
        }
    }

    private static Member core(String owner, String name, Object ret, Object... params) {
        return new Member(false, owner, name, ret, params, null, 1, false);
    }

    private static Member m(TownsteadCapability capability, String owner, String name, Object ret, Object... params) {
        return new Member(false, owner, name, ret, params, capability, 1, false);
    }

    private static Member get(TownsteadCapability capability, String record, String name, Object ret) {
        return new Member(false, record, name, ret, new Object[0], capability, 1, false);
    }

    // Owners, relative to api.v1.
    private static final String API = "TownsteadApiV1";
    private static final String VILLAGERS = "VillagersApi";
    private static final String VILLAGES = "VillagesApi";
    private static final String CALENDAR = "CalendarApi";
    private static final String SOCIAL = "SocialApi";
    private static final String EVENTS = "EventsApi";
    private static final String CHRONICLES = "ChroniclesApi";
    private static final String WORK = "WorkApi";
    private static final String SETTINGS = "SettingsApi";
    private static final String POLITICS = "PoliticsApi";
    private static final String M = "model.";
    private static final String VILLAGER_SNAPSHOT = M + "VillagerSnapshot";
    private static final String NEEDS_SNAPSHOT = M + "NeedsSnapshot";
    private static final String NEED_LEVEL = M + "NeedLevel";
    private static final String SCHEDULE_SNAPSHOT = M + "ScheduleSnapshot";
    private static final String VILLAGER_RECORD = M + "VillagerRecord";
    private static final String VILLAGE_SNAPSHOT = M + "VillageSnapshot";
    private static final String VILLAGE_ID = M + "VillageId";
    private static final String BUILDING_SNAPSHOT = M + "BuildingSnapshot";
    private static final String SPIRIT_SNAPSHOT = M + "SpiritSnapshot";
    private static final String CALENDAR_SNAPSHOT = M + "CalendarSnapshot";
    private static final String ROOT_SNAPSHOT = M + "RootSnapshot";
    private static final String LIFE_STAGE_INFO = M + "RootSnapshot$LifeStageInfo";
    private static final String FACTION_SNAPSHOT = M + "FactionSnapshot";
    private static final String GOVERNANCE_SNAPSHOT = M + "GovernanceSnapshot";
    private static final String OFFICE = M + "GovernanceSnapshot$Office";
    private static final String AUTHORITY_DECISION = M + "AuthorityDecision";
    private static final String WORKSITE_SNAPSHOT = M + "WorksiteSnapshot";
    private static final String SUBSCRIPTION = "event.Subscription";

    private static final TownsteadCapability VILLAGER = TownsteadCapability.READ_VILLAGER;
    private static final TownsteadCapability PROFESSION = TownsteadCapability.READ_PROFESSION;
    private static final TownsteadCapability NEEDS = TownsteadCapability.READ_NEEDS;
    private static final TownsteadCapability SCHEDULE = TownsteadCapability.READ_SCHEDULE;
    private static final TownsteadCapability RECORDS = TownsteadCapability.VILLAGER_RECORDS;
    private static final TownsteadCapability IDENTITY = TownsteadCapability.VILLAGE_IDENTITY;
    private static final TownsteadCapability BUILDING = TownsteadCapability.READ_BUILDING;
    private static final TownsteadCapability ENUMERATION = TownsteadCapability.BUILDING_ENUMERATION;
    private static final TownsteadCapability SPIRIT = TownsteadCapability.READ_SPIRIT;
    private static final TownsteadCapability CAL = TownsteadCapability.READ_CALENDAR;
    private static final TownsteadCapability ROOT = TownsteadCapability.READ_ROOT;
    private static final TownsteadCapability REACTION = TownsteadCapability.DISPATCH_REACTION;
    private static final TownsteadCapability EVENT = TownsteadCapability.EVENT_SUBSCRIPTIONS;
    private static final TownsteadCapability CHRONICLE = TownsteadCapability.CHRONICLE_EMIT;
    private static final TownsteadCapability WORLD = TownsteadCapability.WORLD_SETTINGS;
    private static final TownsteadCapability POLITICAL = TownsteadCapability.POLITICAL_CONTEXT;
    private static final TownsteadCapability WORKSITES = TownsteadCapability.WORKSITE_READS;

    // --- core: the entry point, the handshake and the facades ---------------------------------------

    public static final Member API_GET = new Member(true, API, "get", API, new Object[0], null, 1, false);
    public static final Member API_VERSION = core(API, "getApiVersion", int.class);
    public static final Member API_REVISION = core(API, "getApiRevision", int.class);
    public static final Member API_MOD_VERSION = core(API, "getModVersion", String.class);
    public static final Member API_VILLAGERS = core(API, "villagers", VILLAGERS);
    public static final Member API_VILLAGES = core(API, "villages", VILLAGES);
    public static final Member API_CALENDAR = core(API, "calendar", CALENDAR);
    public static final Member API_SOCIAL = core(API, "social", SOCIAL);
    public static final Member API_EVENTS = core(API, "events", EVENTS);
    public static final Member API_CHRONICLES = core(API, "chronicles", CHRONICLES);
    public static final Member API_WORK = core(API, "work", WORK);
    /** Default methods returning an empty facade before revision 2, hence gated on it. */
    public static final Member API_SETTINGS = m(WORLD, API, "settings", SETTINGS).since(2);
    public static final Member API_POLITICS = m(POLITICAL, API, "politics", POLITICS).since(2);

    // --- villagers ----------------------------------------------------------------------------------

    public static final Member VS_SNAPSHOT = m(VILLAGER, VILLAGERS, "snapshot", Optional.class, Entity.class);
    public static final Member VS_NEEDS = m(NEEDS, VILLAGERS, "needs", Optional.class, Entity.class);
    public static final Member VS_RECORD = m(RECORDS, VILLAGERS, "record", Optional.class,
            MinecraftServer.class, UUID.class);

    public static final Member V_UUID = get(VILLAGER, VILLAGER_SNAPSHOT, "uuid", UUID.class);
    public static final Member V_NAME = get(VILLAGER, VILLAGER_SNAPSHOT, "name", String.class);
    public static final Member V_ENTITY_TYPE = get(VILLAGER, VILLAGER_SNAPSHOT, "entityType", String.class);
    public static final Member V_PLAYER = get(VILLAGER, VILLAGER_SNAPSHOT, "player", boolean.class);
    public static final Member V_HOME = get(VILLAGER, VILLAGER_SNAPSHOT, "homeVillage", Optional.class);
    public static final Member V_ROOT_ID = get(VILLAGER, VILLAGER_SNAPSHOT, "rootId", String.class);
    public static final Member V_PERSONALITY = get(VILLAGER, VILLAGER_SNAPSHOT, "personalityId", String.class);
    public static final Member V_LIFE_STAGE = get(VILLAGER, VILLAGER_SNAPSHOT, "lifeStage", String.class);
    public static final Member V_AGE_DAYS = get(VILLAGER, VILLAGER_SNAPSHOT, "biologicalAgeDays", long.class);
    public static final Member V_AGE_YEARS = get(VILLAGER, VILLAGER_SNAPSHOT, "apparentAgeYears", int.class);
    public static final Member V_IMMORTAL = get(VILLAGER, VILLAGER_SNAPSHOT, "immortal", boolean.class);
    public static final Member V_AGELESS = get(VILLAGER, VILLAGER_SNAPSHOT, "ageless", boolean.class);
    public static final Member V_SENIOR = get(VILLAGER, VILLAGER_SNAPSHOT, "senior", boolean.class);
    public static final Member V_FERTILITY = get(VILLAGER, VILLAGER_SNAPSHOT, "fertility", float.class);
    public static final Member V_PROFESSION_ID = get(PROFESSION, VILLAGER_SNAPSHOT, "professionId", String.class);
    public static final Member V_PROFESSION_PATH = get(PROFESSION, VILLAGER_SNAPSHOT, "professionPathId", String.class);
    public static final Member V_PROFESSION_TIER = get(PROFESSION, VILLAGER_SNAPSHOT, "professionTier", int.class);
    public static final Member V_PROFESSION_XP = get(PROFESSION, VILLAGER_SNAPSHOT, "professionXp", int.class);
    public static final Member V_NEEDS = get(NEEDS, VILLAGER_SNAPSHOT, "needs", NEEDS_SNAPSHOT);
    public static final Member V_SCHEDULE = get(SCHEDULE, VILLAGER_SNAPSHOT, "schedule", SCHEDULE_SNAPSHOT);

    public static final Member N_HUNGER = get(NEEDS, NEEDS_SNAPSHOT, "hunger", int.class);
    public static final Member N_SATURATION = get(NEEDS, NEEDS_SNAPSHOT, "saturation", float.class);
    public static final Member N_HUNGER_EXHAUSTION = get(NEEDS, NEEDS_SNAPSHOT, "hungerExhaustion", float.class);
    public static final Member N_THIRST = get(NEEDS, NEEDS_SNAPSHOT, "thirst", int.class);
    public static final Member N_QUENCHED = get(NEEDS, NEEDS_SNAPSHOT, "quenched", int.class);
    public static final Member N_THIRST_EXHAUSTION = get(NEEDS, NEEDS_SNAPSHOT, "thirstExhaustion", float.class);
    public static final Member N_ENERGY = get(NEEDS, NEEDS_SNAPSHOT, "energy", int.class);
    public static final Member N_COLLAPSED = get(NEEDS, NEEDS_SNAPSHOT, "collapsed", boolean.class);
    public static final Member N_THIRST_SIMULATED = get(NEEDS, NEEDS_SNAPSHOT, "thirstSimulated", boolean.class);
    public static final Member N_BODY_TEMPERATURE =
            get(NEEDS, NEEDS_SNAPSHOT, "bodyTemperatureTenths", int.class);
    public static final Member N_AMBIENT_TEMPERATURE =
            get(NEEDS, NEEDS_SNAPSHOT, "ambientTemperatureTenths", int.class);
    public static final Member N_LEVELS = get(NEEDS, NEEDS_SNAPSHOT, "levels", Map.class);
    public static final Member L_ID = get(NEEDS, NEED_LEVEL, "needId", String.class);
    public static final Member L_VALUE = get(NEEDS, NEED_LEVEL, "value", int.class);
    public static final Member L_MIN = get(NEEDS, NEED_LEVEL, "min", int.class);
    public static final Member L_MAX = get(NEEDS, NEED_LEVEL, "max", int.class);
    public static final Member L_NEUTRAL = get(NEEDS, NEED_LEVEL, "neutral", int.class);
    public static final Member L_BAND = get(NEEDS, NEED_LEVEL, "band", String.class);
    public static final Member L_CRISIS = get(NEEDS, NEED_LEVEL, "crisis", boolean.class);
    public static final Member L_ENABLED = get(NEEDS, NEED_LEVEL, "enabled", boolean.class);

    public static final Member S_MODE = get(SCHEDULE, SCHEDULE_SNAPSHOT, "mode", String.class);
    public static final Member S_TEMPLATE_ID = get(SCHEDULE, SCHEDULE_SNAPSHOT, "templateId", String.class);
    public static final Member S_CUSTOM_SHIFTS = get(SCHEDULE, SCHEDULE_SNAPSHOT, "customShifts", boolean.class);
    public static final Member S_NON_DEFAULT_SHIFTS =
            get(SCHEDULE, SCHEDULE_SNAPSHOT, "nonDefaultCustomShifts", boolean.class);
    public static final Member S_TICK_HOUR = get(SCHEDULE, SCHEDULE_SNAPSHOT, "currentTickHour", int.class);
    public static final Member S_DISPLAY_HOUR = get(SCHEDULE, SCHEDULE_SNAPSHOT, "currentDisplayHour", int.class);
    public static final Member S_SHIFT_ORDINAL = get(SCHEDULE, SCHEDULE_SNAPSHOT, "currentShiftOrdinal", int.class);
    public static final Member S_CURRENT_ACTIVITY =
            get(SCHEDULE, SCHEDULE_SNAPSHOT, "currentActivity", String.class);
    public static final Member S_PLANNED_ACTIVITY =
            get(SCHEDULE, SCHEDULE_SNAPSHOT, "plannedActivity", String.class);
    public static final Member S_CURRENT_TEMPLATE =
            get(SCHEDULE, SCHEDULE_SNAPSHOT, "currentTemplateId", String.class);
    public static final Member S_SHIFTS = get(SCHEDULE, SCHEDULE_SNAPSHOT, "shifts", List.class);
    public static final Member S_WEEKDAYS = get(SCHEDULE, SCHEDULE_SNAPSHOT, "weekDayTemplates", List.class);

    public static final Member R_UUID = get(RECORDS, VILLAGER_RECORD, "uuid", UUID.class);
    public static final Member R_NAME = get(RECORDS, VILLAGER_RECORD, "name", String.class);
    public static final Member R_VILLAGE = get(RECORDS, VILLAGER_RECORD, "village", Optional.class);
    public static final Member R_PROFESSION = get(RECORDS, VILLAGER_RECORD, "professionId", String.class);
    public static final Member R_TIER = get(RECORDS, VILLAGER_RECORD, "professionTier", int.class);
    public static final Member R_LEVELS = get(RECORDS, VILLAGER_RECORD, "levels", Map.class);
    public static final Member R_COLLAPSED = get(RECORDS, VILLAGER_RECORD, "collapsed", boolean.class);
    public static final Member R_LOADED = get(RECORDS, VILLAGER_RECORD, "loaded", boolean.class);
    public static final Member R_LAST_SEEN_TIME = get(RECORDS, VILLAGER_RECORD, "lastSeenGameTime", long.class);
    public static final Member R_LAST_SEEN_DAY = get(RECORDS, VILLAGER_RECORD, "lastSeenWorldDay", long.class);
    public static final Member R_ALIVE = get(RECORDS, VILLAGER_RECORD, "alive", boolean.class);

    // --- villages and buildings ----------------------------------------------------------------------

    /** The (ServerLevel, int) overload; its (MinecraftServer, VillageId) sibling is never bound. */
    public static final Member VG_VILLAGE = m(IDENTITY, VILLAGES, "village", Optional.class,
            ServerLevel.class, int.class);
    public static final Member VG_NEAREST = m(IDENTITY, VILLAGES, "nearest", Optional.class,
            ServerLevel.class, BlockPos.class);
    /** Town-range containment with no nearest-village fallback. A default returning empty before rev 2. */
    public static final Member VG_WITHIN = m(IDENTITY, VILLAGES, "within", Optional.class,
            ServerLevel.class, BlockPos.class).since(2).optional();
    public static final Member VG_HOME = m(IDENTITY, VILLAGES, "homeOf", Optional.class, Entity.class);
    public static final Member VG_ALL = m(IDENTITY, VILLAGES, "all", List.class, ServerLevel.class);
    public static final Member VG_BUILDINGS = m(ENUMERATION, VILLAGES, "buildings", List.class,
            MinecraftServer.class, VILLAGE_ID);
    public static final Member VG_BUILDING_AT = m(BUILDING, VILLAGES, "buildingAt", Optional.class,
            ServerLevel.class, BlockPos.class);
    public static final Member VG_SPIRIT = m(SPIRIT, VILLAGES, "spirit", Optional.class,
            MinecraftServer.class, VILLAGE_ID);

    public static final Member VI_DIMENSION = get(IDENTITY, VILLAGE_ID, "dimension", ResourceLocation.class);
    public static final Member VI_ID = get(IDENTITY, VILLAGE_ID, "villageId", int.class);
    public static final Member VV_ID = get(IDENTITY, VILLAGE_SNAPSHOT, "id", VILLAGE_ID);
    public static final Member VV_NAME = get(IDENTITY, VILLAGE_SNAPSHOT, "name", String.class);
    public static final Member VV_CENTER = get(IDENTITY, VILLAGE_SNAPSHOT, "center", BlockPos.class);
    public static final Member VV_MIN = get(IDENTITY, VILLAGE_SNAPSHOT, "min", BlockPos.class);
    public static final Member VV_MAX = get(IDENTITY, VILLAGE_SNAPSHOT, "max", BlockPos.class);
    public static final Member VV_RESIDENTS = get(IDENTITY, VILLAGE_SNAPSHOT, "residentCount", int.class);
    public static final Member VV_LOADED_RESIDENTS =
            get(IDENTITY, VILLAGE_SNAPSHOT, "loadedResidentCount", int.class);
    public static final Member VV_BUILDING_COUNT = get(IDENTITY, VILLAGE_SNAPSHOT, "buildingCount", int.class);
    public static final Member VV_RANGE_MARGIN = get(IDENTITY, VILLAGE_SNAPSHOT, "rangeMargin", int.class);

    public static final Member B_VILLAGE = get(BUILDING, BUILDING_SNAPSHOT, "village", VILLAGE_ID);
    public static final Member B_ID = get(BUILDING, BUILDING_SNAPSHOT, "id", int.class);
    public static final Member B_TYPE = get(BUILDING, BUILDING_SNAPSHOT, "type", String.class);
    public static final Member B_FAMILY = get(BUILDING, BUILDING_SNAPSHOT, "family", String.class);
    public static final Member B_TIER = get(BUILDING, BUILDING_SNAPSHOT, "tier", int.class);
    public static final Member B_SIZE = get(BUILDING, BUILDING_SNAPSHOT, "size", int.class);
    public static final Member B_CENTER = get(BUILDING, BUILDING_SNAPSHOT, "center", BlockPos.class);
    public static final Member B_MIN = get(BUILDING, BUILDING_SNAPSHOT, "min", BlockPos.class);
    public static final Member B_MAX = get(BUILDING, BUILDING_SNAPSHOT, "max", BlockPos.class);
    public static final Member B_COMPLETE = get(BUILDING, BUILDING_SNAPSHOT, "complete", boolean.class);

    public static final Member SP_PER_SPIRIT = get(SPIRIT, SPIRIT_SNAPSHOT, "perSpirit", Map.class);
    public static final Member SP_TOTAL = get(SPIRIT, SPIRIT_SNAPSHOT, "total", int.class);
    public static final Member SP_CONTRIBUTING = get(SPIRIT, SPIRIT_SNAPSHOT, "contributingBuildings", int.class);
    public static final Member SP_CLASSIFICATION = get(SPIRIT, SPIRIT_SNAPSHOT, "classification", String.class);
    public static final Member SP_TIER = get(SPIRIT, SPIRIT_SNAPSHOT, "tierIndex", int.class);
    public static final Member SP_PRIMARY = get(SPIRIT, SPIRIT_SNAPSHOT, "primarySpiritId", Optional.class);
    public static final Member SP_SECONDARY = get(SPIRIT, SPIRIT_SNAPSHOT, "secondarySpiritId", Optional.class);

    // --- calendar ------------------------------------------------------------------------------------

    public static final Member C_TODAY = m(CAL, CALENDAR, "today", CALENDAR_SNAPSHOT, MinecraftServer.class);
    public static final Member K_PROFILE_ID = get(CAL, CALENDAR_SNAPSHOT, "profileId", String.class);
    public static final Member K_WORLD_DAY = get(CAL, CALENDAR_SNAPSHOT, "worldDay", long.class);
    public static final Member K_EPOCH_OFFSET = get(CAL, CALENDAR_SNAPSHOT, "epochYearOffset", int.class);
    public static final Member K_TIME_MODE = get(CAL, CALENDAR_SNAPSHOT, "timeMode", String.class);
    public static final Member K_YEAR = get(CAL, CALENDAR_SNAPSHOT, "year", int.class);
    public static final Member K_MONTH = get(CAL, CALENDAR_SNAPSHOT, "month", int.class);
    public static final Member K_DAY = get(CAL, CALENDAR_SNAPSHOT, "day", int.class);
    public static final Member K_DAY_OF_YEAR = get(CAL, CALENDAR_SNAPSHOT, "dayOfYear", int.class);
    public static final Member K_DAY_OF_WEEK = get(CAL, CALENDAR_SNAPSHOT, "dayOfWeek", int.class);
    public static final Member K_SEASON = get(CAL, CALENDAR_SNAPSHOT, "season", String.class);

    // --- social: roots and reactions -------------------------------------------------------------------

    public static final Member SO_ROOT = m(ROOT, SOCIAL, "root", Optional.class, ResourceLocation.class);
    public static final Member RT_ID = get(ROOT, ROOT_SNAPSHOT, "id", String.class);
    public static final Member RT_DISPLAY_NAME = get(ROOT, ROOT_SNAPSHOT, "displayName", String.class);
    public static final Member RT_SPECIES = get(ROOT, ROOT_SNAPSHOT, "species", String.class);
    public static final Member RT_EFFECTIVE_SPECIES = get(ROOT, ROOT_SNAPSHOT, "effectiveSpecies", String.class);
    public static final Member RT_LIFE_STAGES = get(ROOT, ROOT_SNAPSHOT, "lifeStages", List.class);
    public static final Member LS_ID = get(ROOT, LIFE_STAGE_INFO, "id", String.class);
    public static final Member LS_LABEL = get(ROOT, LIFE_STAGE_INFO, "label", String.class);
    public static final Member LS_DAYS = get(ROOT, LIFE_STAGE_INFO, "days", int.class);
    public static final Member LS_SCALE = get(ROOT, LIFE_STAGE_INFO, "scale", float.class);
    public static final Member LS_PRESENTS_AS = get(ROOT, LIFE_STAGE_INFO, "presentsAs", String.class);
    public static final Member LS_NARRATIVE_START = get(ROOT, LIFE_STAGE_INFO, "narrativeStart", float.class);
    public static final Member LS_NARRATIVE_END = get(ROOT, LIFE_STAGE_INFO, "narrativeEnd", float.class);

    public static final Member SO_DISPATCH = m(REACTION, SOCIAL, "dispatchTaskTransition", int.class,
            ServerLevel.class, LivingEntity.class, ResourceLocation.class, String.class);
    /** Whether a reaction holds a villager right now. Enriches the capability; not required by it. */
    public static final Member SO_REACTION_LOCKED = m(REACTION, SOCIAL, "reactionLocked", boolean.class,
            LivingEntity.class).optional();

    // --- events ------------------------------------------------------------------------------------------

    public static final Member EV_SUBSCRIBE = m(EVENT, EVENTS, "subscribe", SUBSCRIPTION,
            Class.class, Consumer.class);

    // --- chronicles --------------------------------------------------------------------------------------

    public static final Member CH_EMIT = m(CHRONICLE, CHRONICLES, "emit", OptionalLong.class,
            ServerLevel.class, LivingEntity.class, LivingEntity.class, String.class, float.class, Map.class);
    public static final Member CH_ARCHIVE = m(CHRONICLE, CHRONICLES, "archiveAvailable", boolean.class).optional();

    // --- settings (revision 2) -----------------------------------------------------------------------------

    public static final Member ST_SYSTEMS = m(WORLD, SETTINGS, "systems", List.class).since(2);
    public static final Member ST_SYSTEM_ENABLED = m(WORLD, SETTINGS, "systemEnabled", boolean.class,
            String.class).since(2);

    // --- politics (revision 2) -----------------------------------------------------------------------------

    /** The (MinecraftServer, VillageId) overload; the (MinecraftServer, ResourceLocation) one is not bound. */
    public static final Member PO_SETTLEMENT_FACTION = m(POLITICAL, POLITICS, "faction", Optional.class,
            MinecraftServer.class, VILLAGE_ID).since(2);
    public static final Member PO_GOVERNANCE = m(POLITICAL, POLITICS, "governance", Optional.class,
            MinecraftServer.class, ResourceLocation.class).since(2);
    public static final Member PO_LAND_HOLDER = m(POLITICAL, POLITICS, "landHolder", Optional.class,
            MinecraftServer.class, ResourceLocation.class, BlockPos.class).since(2);
    public static final Member PO_SOVEREIGN = m(POLITICAL, POLITICS, "sovereign", Optional.class,
            MinecraftServer.class, ResourceLocation.class).since(2);
    public static final Member PO_MAY_ACT = m(POLITICAL, POLITICS, "mayAct", AUTHORITY_DECISION,
            MinecraftServer.class, UUID.class, ResourceLocation.class, ResourceLocation.class).since(2);
    public static final Member FA_ID = get(POLITICAL, FACTION_SNAPSHOT, "id", ResourceLocation.class).since(2);
    public static final Member FA_NAME = get(POLITICAL, FACTION_SNAPSHOT, "name", String.class).since(2);
    public static final Member FA_STATUS = get(POLITICAL, FACTION_SNAPSHOT, "status", String.class).since(2);
    public static final Member GO_FORM = get(POLITICAL, GOVERNANCE_SNAPSHOT, "form", ResourceLocation.class).since(2);
    public static final Member GO_HEAD = get(POLITICAL, GOVERNANCE_SNAPSHOT, "head", Optional.class).since(2);
    public static final Member GO_OFFICES = get(POLITICAL, GOVERNANCE_SNAPSHOT, "offices", List.class).since(2);
    public static final Member GO_PROVIDER = get(POLITICAL, GOVERNANCE_SNAPSHOT, "provider", Optional.class).since(2);
    public static final Member OF_OFFICE = get(POLITICAL, OFFICE, "office", ResourceLocation.class).since(2);
    public static final Member OF_HOLDERS = get(POLITICAL, OFFICE, "holders", List.class).since(2);
    public static final Member AD_ALLOWED = get(POLITICAL, AUTHORITY_DECISION, "allowed", boolean.class).since(2);
    public static final Member AD_REASON = get(POLITICAL, AUTHORITY_DECISION, "reason", ResourceLocation.class).since(2);

    // --- work ----------------------------------------------------------------------------------------------

    public static final Member WK_WORKSITE_AT = m(WORKSITES, WORK, "worksiteAt", Optional.class,
            ServerLevel.class, BlockPos.class);
    public static final Member WK_STORAGE_ROLES = m(WORKSITES, WORK, "storageRolesAt", Set.class,
            ServerLevel.class, BlockPos.class);
    public static final Member WS_ID = get(WORKSITES, WORKSITE_SNAPSHOT, "id", long.class);
    public static final Member WS_BINDING = get(WORKSITES, WORKSITE_SNAPSHOT, "binding", ResourceLocation.class);
    public static final Member WS_NAME = get(WORKSITES, WORKSITE_SNAPSHOT, "name", String.class);
    public static final Member WS_VILLAGE = get(WORKSITES, WORKSITE_SNAPSHOT, "village", Optional.class);
    public static final Member WS_ORDER_COUNT = get(WORKSITES, WORKSITE_SNAPSHOT, "orderCount", int.class);

    /** Every member, in declaration order: the single list of what MCA: Crime reads from api.v1. */
    public static final List<Member> MANIFEST = List.of(
            API_GET, API_VERSION, API_REVISION, API_MOD_VERSION, API_VILLAGERS, API_VILLAGES, API_CALENDAR,
            API_SOCIAL, API_EVENTS, API_CHRONICLES, API_WORK, API_SETTINGS, API_POLITICS,
            VS_SNAPSHOT, VS_NEEDS, VS_RECORD,
            V_UUID, V_NAME, V_ENTITY_TYPE, V_PLAYER, V_HOME, V_ROOT_ID, V_PERSONALITY, V_LIFE_STAGE, V_AGE_DAYS,
            V_AGE_YEARS, V_IMMORTAL, V_AGELESS, V_SENIOR, V_FERTILITY, V_PROFESSION_ID, V_PROFESSION_PATH,
            V_PROFESSION_TIER, V_PROFESSION_XP, V_NEEDS, V_SCHEDULE,
            N_HUNGER, N_SATURATION, N_HUNGER_EXHAUSTION, N_THIRST, N_QUENCHED, N_THIRST_EXHAUSTION, N_ENERGY,
            N_COLLAPSED, N_THIRST_SIMULATED, N_BODY_TEMPERATURE, N_AMBIENT_TEMPERATURE, N_LEVELS,
            L_ID, L_VALUE, L_MIN, L_MAX, L_NEUTRAL, L_BAND, L_CRISIS, L_ENABLED,
            S_MODE, S_TEMPLATE_ID, S_CUSTOM_SHIFTS, S_NON_DEFAULT_SHIFTS, S_TICK_HOUR, S_DISPLAY_HOUR,
            S_SHIFT_ORDINAL, S_CURRENT_ACTIVITY, S_PLANNED_ACTIVITY, S_CURRENT_TEMPLATE, S_SHIFTS, S_WEEKDAYS,
            R_UUID, R_NAME, R_VILLAGE, R_PROFESSION, R_TIER, R_LEVELS, R_COLLAPSED, R_LOADED, R_LAST_SEEN_TIME,
            R_LAST_SEEN_DAY, R_ALIVE,
            VG_VILLAGE, VG_NEAREST, VG_WITHIN, VG_HOME, VG_ALL, VG_BUILDINGS, VG_BUILDING_AT, VG_SPIRIT,
            VI_DIMENSION, VI_ID, VV_ID, VV_NAME, VV_CENTER, VV_MIN, VV_MAX, VV_RESIDENTS, VV_LOADED_RESIDENTS,
            VV_BUILDING_COUNT, VV_RANGE_MARGIN,
            B_VILLAGE, B_ID, B_TYPE, B_FAMILY, B_TIER, B_SIZE, B_CENTER, B_MIN, B_MAX, B_COMPLETE,
            SP_PER_SPIRIT, SP_TOTAL, SP_CONTRIBUTING, SP_CLASSIFICATION, SP_TIER, SP_PRIMARY, SP_SECONDARY,
            C_TODAY, K_PROFILE_ID, K_WORLD_DAY, K_EPOCH_OFFSET, K_TIME_MODE, K_YEAR, K_MONTH, K_DAY,
            K_DAY_OF_YEAR, K_DAY_OF_WEEK, K_SEASON,
            SO_ROOT, RT_ID, RT_DISPLAY_NAME, RT_SPECIES, RT_EFFECTIVE_SPECIES, RT_LIFE_STAGES,
            LS_ID, LS_LABEL, LS_DAYS, LS_SCALE, LS_PRESENTS_AS, LS_NARRATIVE_START, LS_NARRATIVE_END,
            SO_DISPATCH, SO_REACTION_LOCKED,
            EV_SUBSCRIBE,
            CH_EMIT, CH_ARCHIVE,
            ST_SYSTEMS, ST_SYSTEM_ENABLED,
            PO_SETTLEMENT_FACTION, PO_GOVERNANCE, PO_LAND_HOLDER, PO_SOVEREIGN, PO_MAY_ACT,
            FA_ID, FA_NAME, FA_STATUS, GO_FORM, GO_HEAD, GO_OFFICES, GO_PROVIDER, OF_OFFICE, OF_HOLDERS,
            AD_ALLOWED, AD_REASON,
            WK_WORKSITE_AT, WK_STORAGE_ROLES, WS_ID, WS_BINDING, WS_NAME, WS_VILLAGE, WS_ORDER_COUNT);

    /**
     * Capabilities that are only meaningful when another one is also bound, because the value one of
     * them reads is the argument the other one needs: a building list is asked for by a {@code VillageId}
     * that only a village snapshot hands out, and so are spirit and the settlement's faction.
     */
    static final Map<TownsteadCapability, List<TownsteadCapability>> REQUIRES = Map.of(
            ENUMERATION, List.of(BUILDING, IDENTITY),
            SPIRIT, List.of(IDENTITY),
            POLITICAL, List.of(IDENTITY),
            PROFESSION, List.of(VILLAGER),
            SCHEDULE, List.of(VILLAGER));

    /** The capabilities this manifest can provide, required members only. */
    public static final Set<TownsteadCapability> DECLARED_CAPABILITIES = declared();

    private static Set<TownsteadCapability> declared() {
        EnumSet<TownsteadCapability> out = EnumSet.noneOf(TownsteadCapability.class);
        for (Member member : MANIFEST) {
            if (member.capability != null && !member.optional) {
                out.add(member.capability);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    // ---------------------------------------------------------------------------------------------
    // Resolution
    // ---------------------------------------------------------------------------------------------

    /** How the v1 surface stands on this installation. */
    public enum Status {
        /** No {@code api.v1} entry point in this Townstead: an older release. Not an error. */
        ABSENT,
        /** The entry point is there and every core member bound; awaiting {@link Resolution#negotiate()}. */
        BOUND,
        /** Negotiated: generation 1, revision read, capabilities gated on it. */
        NEGOTIATED,
        /** The entry point is there, but a core member did not bind. The v1 path is off. */
        MALFORMED,
        /** {@code get()} answered a generation this adapter does not speak. The v1 path is off. */
        UNSUPPORTED_GENERATION,
        /** {@code get()} threw: the implementation is missing or failed to start. The v1 path is off. */
        FAILED
    }

    /** The outcome of binding {@link #MANIFEST} against one class loader, then negotiating it. */
    public static final class Resolution {

        private final Status status;
        private final String reason;
        private final Map<Member, MethodHandle> handles;
        private final List<String> unresolved;
        private final Set<TownsteadCapability> capabilities;
        private final int generation;
        private final int revision;
        private final String modVersion;
        private final boolean nextGenerationPresent;
        @Nullable
        private final Object api;
        private final Map<Member, Object> facades;
        @Nullable
        private final ClassLoader loader;

        private Resolution(Status status, String reason, Map<Member, MethodHandle> handles,
                           List<String> unresolved, Set<TownsteadCapability> capabilities, int generation,
                           int revision, String modVersion, boolean nextGenerationPresent,
                           @Nullable Object api, Map<Member, Object> facades, @Nullable ClassLoader loader) {
            this.status = status;
            this.reason = reason == null ? "" : reason;
            this.handles = handles;
            this.unresolved = List.copyOf(unresolved);
            this.capabilities = capabilities;
            this.generation = generation;
            this.revision = revision;
            this.modVersion = modVersion == null ? "" : modVersion;
            this.nextGenerationPresent = nextGenerationPresent;
            this.api = api;
            this.facades = facades;
            this.loader = loader;
        }

        /** The loader the members were bound through; event classes are loaded from it too. */
        @Nullable
        ClassLoader loader() {
            return loader;
        }

        public Status status() {
            return status;
        }

        /** One line saying why the status is what it is; empty when there is nothing to explain. */
        public String reason() {
            return reason;
        }

        /** Members that did not bind (required ones only), for diagnostics and the probe test. */
        public List<String> unresolved() {
            return unresolved;
        }

        /**
         * The capabilities whose every required member bound <em>and</em>, once negotiated, whose
         * every member's revision is at or below the live API revision. Before negotiation this is the
         * set the jar could provide, which is what the probe asserts.
         */
        public Set<TownsteadCapability> capabilities() {
            return capabilities;
        }

        public boolean has(TownsteadCapability capability) {
            return capabilities.contains(capability);
        }

        /** Whether one member bound and is usable at the negotiated revision. */
        public boolean has(Member member) {
            return handles.containsKey(member) && (status != Status.NEGOTIATED || member.since <= revision);
        }

        /** {@code getApiVersion()}, or 0 before negotiation and on every failed path. */
        public int generation() {
            return generation;
        }

        /** {@code getApiRevision()}, or 0 before negotiation and on every failed path. */
        public int revision() {
            return revision;
        }

        /** Townstead's own version string as the API reports it, for logs. */
        public String modVersion() {
            return modVersion;
        }

        /** Whether a later API generation's entry point is in the jar. Diagnostics only. */
        public boolean nextGenerationPresent() {
            return nextGenerationPresent;
        }

        /** The live API object, or null until negotiated. Only ever passed back into a handle. */
        @Nullable
        Object api() {
            return api;
        }

        /** A facade object obtained at negotiation, or null. */
        @Nullable
        Object facade(Member accessor) {
            return facades.get(accessor);
        }

        /** The handle for a member; a stub returning the default value when it did not bind. */
        public MethodHandle handle(Member member) {
            MethodHandle handle = has(member) ? handles.get(member) : null;
            return handle != null ? handle : MethodHandles.empty(member.erasedType());
        }

        /**
         * Calls {@code TownsteadApiV1.get()}, reads the generation and the revision, and gates every
         * member on the revision that added it. Never throws: a failure becomes {@link Status#FAILED}
         * or {@link Status#UNSUPPORTED_GENERATION}, either of which turns the v1 path off and leaves the
         * legacy adapter to answer.
         */
        public Resolution negotiate() {
            if (status != Status.BOUND) {
                return this;
            }
            Object live;
            int liveGeneration;
            int liveRevision;
            String version;
            try {
                live = handles.get(API_GET).invoke();
                if (live == null) {
                    return failed("TownsteadApiV1.get() returned nothing");
                }
                liveGeneration = (int) handles.get(API_VERSION).invoke(live);
                liveRevision = (int) handles.get(API_REVISION).invoke(live);
                version = (String) handles.get(API_MOD_VERSION).invoke(live);
            } catch (Throwable t) {
                return failed("TownsteadApiV1.get() threw " + t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : ": " + t.getMessage()));
            }
            if (liveGeneration != SUPPORTED_GENERATION) {
                return new Resolution(Status.UNSUPPORTED_GENERATION,
                        "Townstead reports API generation " + liveGeneration + "; this MCA: Crime speaks "
                                + "generation " + SUPPORTED_GENERATION + " only, so the v1 adapter is off",
                        Map.of(), unresolved, Set.of(), liveGeneration, liveRevision, version,
                        nextGenerationPresent, null, Map.of(), loader);
            }
            Map<Member, Object> liveFacades = new IdentityHashMap<>();
            for (Member accessor : List.of(API_VILLAGERS, API_VILLAGES, API_CALENDAR, API_SOCIAL, API_EVENTS,
                    API_CHRONICLES, API_WORK, API_SETTINGS, API_POLITICS)) {
                if (!handles.containsKey(accessor) || accessor.since > liveRevision) {
                    continue;
                }
                try {
                    Object facade = handles.get(accessor).invoke(live);
                    if (facade != null) {
                        liveFacades.put(accessor, facade);
                    }
                } catch (Throwable ignored) {
                    // A facade that will not hand itself over disables only the capabilities behind it.
                }
            }
            EnumSet<TownsteadCapability> gated = EnumSet.noneOf(TownsteadCapability.class);
            gated.addAll(capabilities);
            for (Member member : MANIFEST) {
                if (member.capability != null && !member.optional && member.since > liveRevision) {
                    gated.remove(member.capability);
                }
            }
            // A capability whose facade could not be obtained is not there, however well it bound.
            removeWithoutFacade(gated, liveFacades, API_VILLAGERS, VILLAGER, NEEDS, RECORDS, PROFESSION, SCHEDULE);
            removeWithoutFacade(gated, liveFacades, API_VILLAGES, IDENTITY, BUILDING, ENUMERATION, SPIRIT);
            removeWithoutFacade(gated, liveFacades, API_CALENDAR, CAL);
            removeWithoutFacade(gated, liveFacades, API_SOCIAL, ROOT, REACTION);
            removeWithoutFacade(gated, liveFacades, API_EVENTS, EVENT);
            removeWithoutFacade(gated, liveFacades, API_CHRONICLES, CHRONICLE);
            removeWithoutFacade(gated, liveFacades, API_WORK, WORKSITES);
            removeWithoutFacade(gated, liveFacades, API_SETTINGS, WORLD);
            removeWithoutFacade(gated, liveFacades, API_POLITICS, POLITICAL);
            applyRequirements(gated);
            String note = liveRevision < REVIEWED_REVISION
                    ? "API revision " + liveRevision + " predates the reviewed revision " + REVIEWED_REVISION
                    + "; members added since are unbound"
                    : "";
            return new Resolution(Status.NEGOTIATED, note, handles, unresolved,
                    Collections.unmodifiableSet(gated), liveGeneration, liveRevision, version,
                    nextGenerationPresent, live, liveFacades, loader);
        }

        private Resolution failed(String why) {
            return new Resolution(Status.FAILED, why, Map.of(), unresolved, Set.of(), 0, 0, "",
                    nextGenerationPresent, null, Map.of(), loader);
        }

        private static void removeWithoutFacade(Set<TownsteadCapability> gated, Map<Member, Object> facades,
                                                Member accessor, TownsteadCapability... capabilities) {
            if (!facades.containsKey(accessor)) {
                for (TownsteadCapability capability : capabilities) {
                    gated.remove(capability);
                }
            }
        }
    }

    /** No v1 at all, as every pre-0.8.0 Townstead and every Townstead-less loader reads. */
    public static Resolution absent(String why) {
        return new Resolution(Status.ABSENT, why, Map.of(), List.of(), Set.of(), 0, 0, "", false, null, Map.of(),
                null);
    }

    /**
     * Binds the manifest against {@code loader}, without running any Townstead code. Never throws.
     *
     * <p>{@link Status#ABSENT} when the v1 entry point is not there at all, {@link Status#MALFORMED}
     * when it is but a core member did not bind (a broken or unknown surface), {@link Status#BOUND}
     * otherwise.
     */
    public static Resolution resolveAgainst(ClassLoader loader) {
        boolean nextGeneration = loadOrNull(loader, NEXT_GENERATION_PROBE) != null;
        if (loadOrNull(loader, V1 + API) == null) {
            return new Resolution(Status.ABSENT, nextGeneration
                    ? "this Townstead has no api.v1 entry point, but has a later generation (api.v2) this "
                    + "MCA: Crime does not speak" : "this Townstead predates the v1 API",
                    Map.of(), List.of(), Set.of(), 0, 0, "", nextGeneration, null, Map.of(), loader);
        }
        Map<Member, MethodHandle> handles = new IdentityHashMap<>();
        List<String> unresolved = new ArrayList<>();
        Map<String, Class<?>> types = new HashMap<>();
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        boolean coreMissing = false;
        for (Member member : MANIFEST) {
            MethodHandle handle = null;
            try {
                handle = bind(lookup, loader, types, member);
            } catch (Throwable ignored) {
                // Recorded as an ordinary miss below.
            }
            if (handle == null) {
                if (member.capability == null) {
                    coreMissing = true;
                }
                if (!member.optional) {
                    unresolved.add(member.toString());
                }
            } else {
                handles.put(member, handle);
            }
        }
        if (coreMissing) {
            return new Resolution(Status.MALFORMED,
                    "the v1 entry point is present but a core member did not bind: " + unresolved,
                    Map.of(), unresolved, Set.of(), 0, 0, "", nextGeneration, null, Map.of(), loader);
        }
        EnumSet<TownsteadCapability> bound = EnumSet.noneOf(TownsteadCapability.class);
        bound.addAll(DECLARED_CAPABILITIES);
        for (Member member : MANIFEST) {
            if (member.capability != null && !member.optional && !handles.containsKey(member)) {
                bound.remove(member.capability);
            }
        }
        applyRequirements(bound);
        return new Resolution(Status.BOUND, "", handles, unresolved, Collections.unmodifiableSet(bound),
                0, 0, "", nextGeneration, null, Map.of(), loader);
    }

    private static void applyRequirements(Set<TownsteadCapability> capabilities) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<TownsteadCapability, List<TownsteadCapability>> rule : REQUIRES.entrySet()) {
                if (capabilities.contains(rule.getKey()) && !capabilities.containsAll(rule.getValue())) {
                    capabilities.remove(rule.getKey());
                    changed = true;
                }
            }
        }
    }

    /**
     * One member by exact descriptor: {@code getMethod(name, exactParameterTypes)} picks the overload,
     * the return type is checked, and staticness must match. {@code initialize = false} throughout, so
     * a lookup never runs a Townstead initialiser.
     */
    @Nullable
    private static MethodHandle bind(MethodHandles.Lookup lookup, ClassLoader loader, Map<String, Class<?>> types,
                                     Member member) throws Throwable {
        Class<?> owner = type(loader, types, member.owner);
        if (owner == null) {
            return null;
        }
        Class<?>[] parameters = new Class<?>[member.params.length];
        for (int i = 0; i < parameters.length; i++) {
            parameters[i] = type(loader, types, member.params[i]);
            if (parameters[i] == null) {
                return null;
            }
        }
        Class<?> expectedReturn = type(loader, types, member.ret);
        if (expectedReturn == null) {
            return null;
        }
        Method method = owner.getMethod(member.name, parameters);
        if (method.getReturnType() != expectedReturn
                || Modifier.isStatic(method.getModifiers()) != member.isStatic) {
            return null;
        }
        try {
            method.setAccessible(true);
        } catch (Throwable ignored) {
            // Public members of public v1 types need no widening; this only helps unusual loaders.
        }
        return lookup.unreflect(method).asType(member.erasedType());
    }

    @Nullable
    private static Class<?> type(ClassLoader loader, Map<String, Class<?>> cache, Object spec) {
        if (spec instanceof Class<?> c) {
            return c;
        }
        String relative = String.valueOf(spec);
        return cache.computeIfAbsent(relative, name -> loadOrNull(loader, V1 + name));
    }

    @Nullable
    static Class<?> loadOrNull(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The capability groups this manifest provides, for the support matrix and diagnostics. */
    public static Map<TownsteadCapability, List<String>> membersByCapability() {
        Map<TownsteadCapability, List<String>> out = new EnumMap<>(TownsteadCapability.class);
        for (Member member : MANIFEST) {
            if (member.capability != null) {
                out.computeIfAbsent(member.capability, ignored -> new ArrayList<>()).add(member.toString());
            }
        }
        return out;
    }

    private TownsteadV1Binding() {
    }
}
