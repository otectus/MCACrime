package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCalendarView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadNeedReading;
import dev.otectus.mcacrime.compat.TownsteadNeedsView;
import dev.otectus.mcacrime.compat.TownsteadPoliticalView;
import dev.otectus.mcacrime.compat.TownsteadQueryResult;
import dev.otectus.mcacrime.compat.TownsteadResidentView;
import dev.otectus.mcacrime.compat.TownsteadScheduleView;
import dev.otectus.mcacrime.compat.TownsteadSpiritView;
import dev.otectus.mcacrime.compat.TownsteadVillageView;
import dev.otectus.mcacrime.compat.TownsteadVillagerView;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import org.jetbrains.annotations.Nullable;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Typed reads over one negotiated {@link TownsteadV1Binding.Resolution}: v1 records go in, MCA: Crime's
 * own views come out, and <b>no Townstead value escapes this class</b>.
 *
 * <p>An instance per negotiation rather than static handles, because the v1 entry point is only asked
 * for at server start, after {@code ModList} and the master switch have both said yes.
 *
 * <h2>Rules every read keeps</h2>
 *
 * <ul>
 *   <li><b>Server thread only.</b> The v1 contract says so; a call from anywhere else answers
 *       unavailable rather than racing Townstead's own tick.</li>
 *   <li><b>Absent, empty and failed stay distinct.</b> Townstead turns its own internal failures into
 *       empty results, so an empty building list is cross-checked against the village's own building
 *       count, and one that disagrees is reported as failed. Nothing downstream may treat an empty
 *       answer as proof that a facility was demolished.</li>
 *   <li><b>Records through accessors only.</b> Nothing here constructs a v1 record; a {@code VillageId}
 *       needed as an argument is the one a village snapshot handed over.</li>
 * </ul>
 */
final class TownsteadV1Handles {

    private final TownsteadV1Binding.Resolution r;
    @Nullable
    private final Object villagers;
    @Nullable
    private final Object villages;
    @Nullable
    private final Object calendar;
    @Nullable
    private final Object social;
    @Nullable
    private final Object events;
    @Nullable
    private final Object chronicles;
    @Nullable
    private final Object work;
    @Nullable
    private final Object settings;
    @Nullable
    private final Object politics;

    TownsteadV1Handles(TownsteadV1Binding.Resolution resolution) {
        this.r = resolution;
        this.villagers = resolution.facade(TownsteadV1Binding.API_VILLAGERS);
        this.villages = resolution.facade(TownsteadV1Binding.API_VILLAGES);
        this.calendar = resolution.facade(TownsteadV1Binding.API_CALENDAR);
        this.social = resolution.facade(TownsteadV1Binding.API_SOCIAL);
        this.events = resolution.facade(TownsteadV1Binding.API_EVENTS);
        this.chronicles = resolution.facade(TownsteadV1Binding.API_CHRONICLES);
        this.work = resolution.facade(TownsteadV1Binding.API_WORK);
        this.settings = resolution.facade(TownsteadV1Binding.API_SETTINGS);
        this.politics = resolution.facade(TownsteadV1Binding.API_POLITICS);
    }

    TownsteadV1Binding.Resolution resolution() {
        return r;
    }

    boolean has(TownsteadCapability capability) {
        return r.has(capability);
    }

    // --- villagers -------------------------------------------------------------------------------

    TownsteadQueryResult<TownsteadVillagerView> villager(@Nullable Entity entity) {
        if (!r.has(TownsteadCapability.READ_VILLAGER)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_VILLAGER);
        }
        if (entity == null) {
            return TownsteadQueryResult.unavailable("no entity");
        }
        if (!onServerThread(entity.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VS_SNAPSHOT, villagers, entity));
        if (snapshot == null) {
            return TownsteadQueryResult.unavailable("Townstead has no state for this entity");
        }
        Object uuid = call(TownsteadV1Binding.V_UUID, snapshot);
        if (!(uuid instanceof UUID id)) {
            return TownsteadQueryResult.failed("Townstead returned an unreadable villager uuid");
        }
        boolean player = bool(TownsteadV1Binding.V_PLAYER, snapshot);
        TownsteadNeedsView needs = player || !r.has(TownsteadCapability.READ_NEEDS)
                ? TownsteadNeedsView.untracked()
                : needsOf(call(TownsteadV1Binding.V_NEEDS, snapshot));
        TownsteadScheduleView schedule = r.has(TownsteadCapability.READ_SCHEDULE)
                ? scheduleOf(call(TownsteadV1Binding.V_SCHEDULE, snapshot)) : TownsteadScheduleView.unknown();
        boolean profession = r.has(TownsteadCapability.READ_PROFESSION);
        return TownsteadQueryResult.available(new TownsteadVillagerView(
                id,
                str(TownsteadV1Binding.V_NAME, snapshot),
                str(TownsteadV1Binding.V_ENTITY_TYPE, snapshot),
                str(TownsteadV1Binding.V_ROOT_ID, snapshot),
                str(TownsteadV1Binding.V_LIFE_STAGE, snapshot),
                lng(TownsteadV1Binding.V_AGE_DAYS, snapshot),
                integer(TownsteadV1Binding.V_AGE_YEARS, snapshot),
                bool(TownsteadV1Binding.V_IMMORTAL, snapshot),
                bool(TownsteadV1Binding.V_AGELESS, snapshot),
                bool(TownsteadV1Binding.V_SENIOR, snapshot),
                str(TownsteadV1Binding.V_PERSONALITY, snapshot),
                profession ? str(TownsteadV1Binding.V_PROFESSION_ID, snapshot) : "",
                profession ? integer(TownsteadV1Binding.V_PROFESSION_TIER, snapshot) : 0,
                profession ? integer(TownsteadV1Binding.V_PROFESSION_XP, snapshot) : 0,
                flt(TownsteadV1Binding.V_FERTILITY, snapshot),
                schedule,
                needs,
                profession ? str(TownsteadV1Binding.V_PROFESSION_PATH, snapshot) : "",
                player,
                community(optional(call(TownsteadV1Binding.V_HOME, snapshot)))));
    }

    /** Just the needs, through Townstead's cheaper read. Players and non-villagers read unavailable. */
    TownsteadQueryResult<TownsteadNeedsView> needs(@Nullable Entity entity) {
        if (!r.has(TownsteadCapability.READ_NEEDS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_NEEDS);
        }
        if (entity == null) {
            return TownsteadQueryResult.unavailable("no entity");
        }
        if (!onServerThread(entity.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VS_NEEDS, villagers, entity));
        if (snapshot == null) {
            return TownsteadQueryResult.unavailable("Townstead has no needs for this entity");
        }
        return TownsteadQueryResult.available(needsOf(snapshot));
    }

    TownsteadQueryResult<TownsteadScheduleView> schedule(@Nullable Entity entity) {
        if (!r.has(TownsteadCapability.READ_SCHEDULE)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_SCHEDULE);
        }
        return villager(entity).map(TownsteadVillagerView::schedule);
    }

    TownsteadQueryResult<TownsteadResidentView> resident(@Nullable MinecraftServer server, @Nullable UUID id) {
        if (!r.has(TownsteadCapability.VILLAGER_RECORDS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGER_RECORDS);
        }
        if (server == null || id == null) {
            return TownsteadQueryResult.unavailable("no resident");
        }
        if (!onServerThread(server)) {
            return offThread();
        }
        Object record = optional(call(TownsteadV1Binding.VS_RECORD, villagers, server, id));
        if (record == null) {
            return TownsteadQueryResult.unavailable("Townstead has never recorded this resident");
        }
        return TownsteadQueryResult.available(new TownsteadResidentView(
                id,
                str(TownsteadV1Binding.R_NAME, record),
                community(optional(call(TownsteadV1Binding.R_VILLAGE, record))),
                str(TownsteadV1Binding.R_PROFESSION, record),
                integer(TownsteadV1Binding.R_TIER, record),
                levelsOf(call(TownsteadV1Binding.R_LEVELS, record)),
                bool(TownsteadV1Binding.R_COLLAPSED, record),
                bool(TownsteadV1Binding.R_LOADED, record),
                lng(TownsteadV1Binding.R_LAST_SEEN_TIME, record),
                lng(TownsteadV1Binding.R_LAST_SEEN_DAY, record),
                bool(TownsteadV1Binding.R_ALIVE, record)));
    }

    /**
     * A v1 needs record, with every need carried on its own scale.
     *
     * <p>{@code fatigue} is filled from energy exactly once, as {@code max - energy} on energy's own
     * scale, for the operator line and the few legacy-shaped readers; every judgement reads the levels.
     * The fatigue recovery gate is not in this record, so it is left unknown here and merged in from the
     * legacy facade by the bridge when that capability binds.
     */
    TownsteadNeedsView needsOf(@Nullable Object snapshot) {
        if (snapshot == null) {
            return TownsteadNeedsView.untracked();
        }
        Map<String, TownsteadNeedReading> levels = levelsOf(call(TownsteadV1Binding.N_LEVELS, snapshot));
        int energy = integer(TownsteadV1Binding.N_ENERGY, snapshot);
        TownsteadNeedReading energyLevel = levels.get(TownsteadNeedReading.ENERGY);
        int fatigue = energyLevel != null ? Math.max(0, energyLevel.max() - energyLevel.value())
                : Math.max(0, TownsteadNeedsView.FATIGUE_MAX - energy);
        return new TownsteadNeedsView(
                true,
                integer(TownsteadV1Binding.N_HUNGER, snapshot),
                flt(TownsteadV1Binding.N_SATURATION, snapshot),
                flt(TownsteadV1Binding.N_HUNGER_EXHAUSTION, snapshot),
                integer(TownsteadV1Binding.N_THIRST, snapshot),
                integer(TownsteadV1Binding.N_QUENCHED, snapshot),
                flt(TownsteadV1Binding.N_THIRST_EXHAUSTION, snapshot),
                fatigue,
                bool(TownsteadV1Binding.N_COLLAPSED, snapshot),
                false,
                levels,
                bool(TownsteadV1Binding.N_THIRST_SIMULATED, snapshot),
                integer(TownsteadV1Binding.N_BODY_TEMPERATURE, snapshot),
                integer(TownsteadV1Binding.N_AMBIENT_TEMPERATURE, snapshot),
                false);
    }

    private Map<String, TownsteadNeedReading> levelsOf(@Nullable Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return Map.of();
        }
        List<TownsteadNeedReading> readings = new ArrayList<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object level = entry.getValue();
            if (level == null) {
                continue;
            }
            String id = str(TownsteadV1Binding.L_ID, level);
            if (id.isEmpty() && entry.getKey() instanceof String key) {
                id = key;
            }
            readings.add(new TownsteadNeedReading(id,
                    integer(TownsteadV1Binding.L_VALUE, level),
                    integer(TownsteadV1Binding.L_MIN, level),
                    integer(TownsteadV1Binding.L_MAX, level),
                    integer(TownsteadV1Binding.L_NEUTRAL, level),
                    str(TownsteadV1Binding.L_BAND, level),
                    bool(TownsteadV1Binding.L_CRISIS, level),
                    bool(TownsteadV1Binding.L_ENABLED, level)));
        }
        return TownsteadNeedsView.levelsOf(readings);
    }

    private TownsteadScheduleView scheduleOf(@Nullable Object snapshot) {
        if (snapshot == null) {
            return TownsteadScheduleView.unknown();
        }
        return new TownsteadScheduleView(
                true,
                str(TownsteadV1Binding.S_MODE, snapshot),
                str(TownsteadV1Binding.S_TEMPLATE_ID, snapshot),
                bool(TownsteadV1Binding.S_CUSTOM_SHIFTS, snapshot),
                bool(TownsteadV1Binding.S_NON_DEFAULT_SHIFTS, snapshot),
                integer(TownsteadV1Binding.S_TICK_HOUR, snapshot),
                integer(TownsteadV1Binding.S_DISPLAY_HOUR, snapshot),
                integer(TownsteadV1Binding.S_SHIFT_ORDINAL, snapshot),
                str(TownsteadV1Binding.S_CURRENT_ACTIVITY, snapshot),
                str(TownsteadV1Binding.S_PLANNED_ACTIVITY, snapshot),
                str(TownsteadV1Binding.S_CURRENT_TEMPLATE, snapshot),
                ints(call(TownsteadV1Binding.S_SHIFTS, snapshot)),
                strings(call(TownsteadV1Binding.S_WEEKDAYS, snapshot)));
    }

    // --- villages ----------------------------------------------------------------------------------

    TownsteadQueryResult<TownsteadVillageView> village(@Nullable ServerLevel level, int villageId) {
        if (!r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }
        if (level == null || villageId < 0) {
            return TownsteadQueryResult.unavailable("no village");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_VILLAGE, villages, level, villageId));
        return snapshot == null ? TownsteadQueryResult.unavailable("MCA has no village " + villageId + " here")
                : TownsteadQueryResult.available(villageOf(snapshot, TownsteadVillageView.MATCH_ID));
    }

    /** Town-range containment with no fallback (API revision 2). */
    TownsteadQueryResult<TownsteadVillageView> within(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (!r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }
        if (!r.has(TownsteadV1Binding.VG_WITHIN)) {
            return TownsteadQueryResult.unavailable("this Townstead's API revision has no town-range query");
        }
        if (level == null || pos == null) {
            return TownsteadQueryResult.unavailable("no position");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_WITHIN, villages, level, pos));
        return snapshot == null ? TownsteadQueryResult.unavailable("no settlement's town range contains this position")
                : TownsteadQueryResult.available(villageOf(snapshot, TownsteadVillageView.MATCH_WITHIN));
    }

    /** The containing village, or the nearest within MCA's merge margin. Proximity, not jurisdiction. */
    TownsteadQueryResult<TownsteadVillageView> nearest(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (!r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }
        if (level == null || pos == null) {
            return TownsteadQueryResult.unavailable("no position");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_NEAREST, villages, level, pos));
        return snapshot == null ? TownsteadQueryResult.unavailable("no settlement near this position")
                : TownsteadQueryResult.available(villageOf(snapshot, TownsteadVillageView.MATCH_NEAREST));
    }

    /** A villager's home, falling back (inside Townstead) to the nearest. Context, not jurisdiction. */
    TownsteadQueryResult<TownsteadVillageView> home(@Nullable Entity entity) {
        if (!r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }
        if (entity == null || !(entity.level() instanceof ServerLevel here)) {
            return TownsteadQueryResult.unavailable("no entity");
        }
        if (!onServerThread(here.getServer())) {
            return offThread();
        }
        Object id = optional(call(TownsteadV1Binding.VG_HOME, villages, entity));
        if (id == null) {
            return TownsteadQueryResult.unavailable("Townstead resolves no home for this entity");
        }
        ResourceLocation dimension = ref(TownsteadV1Binding.VI_DIMENSION, id) instanceof ResourceLocation d ? d : null;
        int villageId = integer(TownsteadV1Binding.VI_ID, id);
        ServerLevel level = dimension == null ? null : levelOf(here.getServer(), dimension);
        if (level == null) {
            return TownsteadQueryResult.unavailable("the home village's dimension is not loaded");
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_VILLAGE, villages, level, villageId));
        return snapshot == null ? TownsteadQueryResult.unavailable("MCA has no village " + villageId)
                : TownsteadQueryResult.available(villageOf(snapshot, TownsteadVillageView.MATCH_HOME));
    }

    TownsteadQueryResult<List<TownsteadVillageView>> villagesIn(@Nullable ServerLevel level) {
        if (!r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }
        if (level == null) {
            return TownsteadQueryResult.unavailable("no level");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        List<TownsteadVillageView> out = new ArrayList<>();
        for (Object snapshot : list(call(TownsteadV1Binding.VG_ALL, villages, level))) {
            out.add(villageOf(snapshot, TownsteadVillageView.MATCH_ID));
        }
        return TownsteadQueryResult.available(List.copyOf(out));
    }

    private TownsteadVillageView villageOf(Object snapshot, String match) {
        Object id = ref(TownsteadV1Binding.VV_ID, snapshot);
        ResourceLocation dimension = ref(TownsteadV1Binding.VI_DIMENSION, id) instanceof ResourceLocation d
                ? d : ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        BlockPos center = pos(ref(TownsteadV1Binding.VV_CENTER, snapshot));
        BlockPos min = pos(ref(TownsteadV1Binding.VV_MIN, snapshot));
        BlockPos max = pos(ref(TownsteadV1Binding.VV_MAX, snapshot));
        return new TownsteadVillageView(dimension, integer(TownsteadV1Binding.VI_ID, id),
                str(TownsteadV1Binding.VV_NAME, snapshot),
                center.getX(), center.getY(), center.getZ(),
                Math.min(min.getX(), max.getX()), Math.min(min.getY(), max.getY()), Math.min(min.getZ(), max.getZ()),
                Math.max(min.getX(), max.getX()), Math.max(min.getY(), max.getY()), Math.max(min.getZ(), max.getZ()),
                integer(TownsteadV1Binding.VV_RESIDENTS, snapshot),
                integer(TownsteadV1Binding.VV_LOADED_RESIDENTS, snapshot),
                integer(TownsteadV1Binding.VV_BUILDING_COUNT, snapshot),
                integer(TownsteadV1Binding.VV_RANGE_MARGIN, snapshot),
                match);
    }

    // --- buildings ---------------------------------------------------------------------------------

    TownsteadQueryResult<TownsteadBuildingView> buildingAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (!r.has(TownsteadCapability.READ_BUILDING)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_BUILDING);
        }
        if (level == null || pos == null) {
            return TownsteadQueryResult.unavailable("no position");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_BUILDING_AT, villages, level, pos));
        return snapshot == null ? TownsteadQueryResult.unavailable("no registered building at this position")
                : TownsteadQueryResult.available(buildingOf(snapshot));
    }

    /**
     * Every building MCA lists for one village, with completion and tier.
     *
     * <p>Failed rather than an empty list when the village says it has buildings and the enumeration
     * returned none: Townstead swallows its own internal failures into empty lists, and a caller deciding
     * whether a jail still exists must be able to tell "none" from "could not tell".
     */
    TownsteadQueryResult<List<TownsteadBuildingView>> buildingsOf(@Nullable ServerLevel level, int villageId) {
        if (!r.has(TownsteadCapability.BUILDING_ENUMERATION)) {
            return TownsteadQueryResult.missing(TownsteadCapability.BUILDING_ENUMERATION);
        }
        if (level == null || villageId < 0) {
            return TownsteadQueryResult.unavailable("no village");
        }
        MinecraftServer server = level.getServer();
        if (!onServerThread(server)) {
            return offThread();
        }
        Object village = optional(call(TownsteadV1Binding.VG_VILLAGE, villages, level, villageId));
        if (village == null) {
            return TownsteadQueryResult.unavailable("MCA has no village " + villageId + " in this level");
        }
        int expected = integer(TownsteadV1Binding.VV_BUILDING_COUNT, village);
        Object id = ref(TownsteadV1Binding.VV_ID, village);
        List<Object> raw = list(call(TownsteadV1Binding.VG_BUILDINGS, villages, server, id));
        if (raw.isEmpty() && expected > 0) {
            return TownsteadQueryResult.failed("village " + villageId + " lists " + expected
                    + " building(s) but Townstead's enumeration returned none");
        }
        List<TownsteadBuildingView> out = new ArrayList<>(raw.size());
        for (Object snapshot : raw) {
            out.add(buildingOf(snapshot));
        }
        return TownsteadQueryResult.available(List.copyOf(out));
    }

    private TownsteadBuildingView buildingOf(Object snapshot) {
        Object village = ref(TownsteadV1Binding.B_VILLAGE, snapshot);
        BlockPos center = pos(ref(TownsteadV1Binding.B_CENTER, snapshot));
        BlockPos min = pos(ref(TownsteadV1Binding.B_MIN, snapshot));
        BlockPos max = pos(ref(TownsteadV1Binding.B_MAX, snapshot));
        String type = str(TownsteadV1Binding.B_TYPE, snapshot);
        return new TownsteadBuildingView(
                integer(TownsteadV1Binding.B_ID, snapshot),
                integer(TownsteadV1Binding.VI_ID, village),
                type,
                integer(TownsteadV1Binding.B_SIZE, snapshot),
                center.getX(), center.getY(), center.getZ(),
                Math.min(min.getX(), max.getX()), Math.min(min.getY(), max.getY()), Math.min(min.getZ(), max.getZ()),
                Math.max(min.getX(), max.getX()), Math.max(min.getY(), max.getY()), Math.max(min.getZ(), max.getZ()),
                "",
                TownsteadBuildingView.UNKNOWN_REVISION,
                str(TownsteadV1Binding.B_FAMILY, snapshot),
                integer(TownsteadV1Binding.B_TIER, snapshot),
                bool(TownsteadV1Binding.B_COMPLETE, snapshot),
                TownsteadBuildingView.SOURCE_V1);
    }

    // --- spirit and calendar -------------------------------------------------------------------------

    TownsteadQueryResult<TownsteadSpiritView> spirit(@Nullable ServerLevel level, int villageId) {
        if (!r.has(TownsteadCapability.READ_SPIRIT)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_SPIRIT);
        }
        if (level == null) {
            return TownsteadQueryResult.unavailable("no level");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        Object village = optional(call(TownsteadV1Binding.VG_VILLAGE, villages, level, villageId));
        if (village == null) {
            return TownsteadQueryResult.unavailable("MCA has no village " + villageId + " in this level");
        }
        Object snapshot = optional(call(TownsteadV1Binding.VG_SPIRIT, villages, level.getServer(),
                ref(TownsteadV1Binding.VV_ID, village)));
        if (snapshot == null) {
            return TownsteadQueryResult.failed("Townstead returned no spirit for village " + villageId);
        }
        return TownsteadQueryResult.available(new TownsteadSpiritView(
                villageId,
                intMap(call(TownsteadV1Binding.SP_PER_SPIRIT, snapshot)),
                integer(TownsteadV1Binding.SP_TOTAL, snapshot),
                integer(TownsteadV1Binding.SP_CONTRIBUTING, snapshot),
                integer(TownsteadV1Binding.SP_TIER, snapshot),
                str(TownsteadV1Binding.SP_CLASSIFICATION, snapshot),
                optionalString(call(TownsteadV1Binding.SP_PRIMARY, snapshot)),
                optionalString(call(TownsteadV1Binding.SP_SECONDARY, snapshot))));
    }

    TownsteadQueryResult<TownsteadCalendarView> calendar(@Nullable MinecraftServer server) {
        if (!r.has(TownsteadCapability.READ_CALENDAR)) {
            return TownsteadQueryResult.missing(TownsteadCapability.READ_CALENDAR);
        }
        if (server == null) {
            return TownsteadQueryResult.unavailable("no server");
        }
        if (!onServerThread(server)) {
            return offThread();
        }
        Object snapshot = call(TownsteadV1Binding.C_TODAY, calendar, server);
        if (snapshot == null) {
            return TownsteadQueryResult.unavailable("Townstead has no calendar for this server");
        }
        return TownsteadQueryResult.available(new TownsteadCalendarView(
                str(TownsteadV1Binding.K_PROFILE_ID, snapshot),
                lng(TownsteadV1Binding.K_WORLD_DAY, snapshot),
                integer(TownsteadV1Binding.K_EPOCH_OFFSET, snapshot),
                str(TownsteadV1Binding.K_TIME_MODE, snapshot),
                integer(TownsteadV1Binding.K_YEAR, snapshot),
                integer(TownsteadV1Binding.K_MONTH, snapshot),
                integer(TownsteadV1Binding.K_DAY, snapshot),
                integer(TownsteadV1Binding.K_DAY_OF_YEAR, snapshot),
                integer(TownsteadV1Binding.K_DAY_OF_WEEK, snapshot),
                str(TownsteadV1Binding.K_SEASON, snapshot)));
    }

    // --- roots ---------------------------------------------------------------------------------------

    /** One life stage of a root, from the public v1 root record; null when the root or stage is unknown. */
    @Nullable
    StageShape stage(String rootId, String stageId) {
        if (!r.has(TownsteadCapability.READ_ROOT)) {
            return null;
        }
        ResourceLocation root = ResourceLocation.tryParse(rootId);
        if (root == null || stageId.isEmpty()) {
            return null;
        }
        Object snapshot = optional(call(TownsteadV1Binding.SO_ROOT, social, root));
        if (snapshot == null) {
            return null;
        }
        for (Object stage : list(call(TownsteadV1Binding.RT_LIFE_STAGES, snapshot))) {
            if (stageId.equals(str(TownsteadV1Binding.LS_ID, stage))) {
                return new StageShape(str(TownsteadV1Binding.LS_ID, stage), str(TownsteadV1Binding.LS_LABEL, stage),
                        integer(TownsteadV1Binding.LS_DAYS, stage), flt(TownsteadV1Binding.LS_SCALE, stage),
                        str(TownsteadV1Binding.LS_PRESENTS_AS, stage),
                        flt(TownsteadV1Binding.LS_NARRATIVE_START, stage),
                        flt(TownsteadV1Binding.LS_NARRATIVE_END, stage));
            }
        }
        return null;
    }

    /** The public shape of a life stage; the behaviour flags are not on it and come from the legacy reads. */
    record StageShape(String id, String label, int days, float scale, String presentsAs, float narrativeStart,
                      float narrativeEnd) {
    }

    // --- reactions -----------------------------------------------------------------------------------

    TownsteadQueryResult<Integer> dispatchReaction(@Nullable ServerLevel level, @Nullable LivingEntity villager,
                                                   @Nullable ResourceLocation taskId, String phase) {
        if (!r.has(TownsteadCapability.DISPATCH_REACTION)) {
            return TownsteadQueryResult.missing(TownsteadCapability.DISPATCH_REACTION);
        }
        if (level == null || villager == null || taskId == null) {
            return TownsteadQueryResult.unavailable("no target");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        try {
            int played = (int) r.handle(TownsteadV1Binding.SO_DISPATCH).invoke(social, level, villager, taskId,
                    phase == null ? "" : phase);
            return TownsteadQueryResult.available(played);
        } catch (Throwable t) {
            return TownsteadQueryResult.failed("reaction dispatch threw " + t.getClass().getSimpleName());
        }
    }

    TownsteadQueryResult<Boolean> reactionLocked(@Nullable LivingEntity villager) {
        if (!r.has(TownsteadV1Binding.SO_REACTION_LOCKED)) {
            return TownsteadQueryResult.unavailable("this Townstead does not report reaction locks");
        }
        if (villager == null || !onServerThread(villager.getServer())) {
            return TownsteadQueryResult.unavailable("no villager");
        }
        return TownsteadQueryResult.available(bool(TownsteadV1Binding.SO_REACTION_LOCKED, social, villager));
    }

    // --- settings ------------------------------------------------------------------------------------

    TownsteadQueryResult<List<String>> systems() {
        if (!r.has(TownsteadCapability.WORLD_SETTINGS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS);
        }
        return TownsteadQueryResult.available(strings(call(TownsteadV1Binding.ST_SYSTEMS, settings)));
    }

    /**
     * Whether a Townstead system runs in this world.
     *
     * <p>Townstead answers "on" for an id it does not know, so an id that is not in its advertised list
     * is reported unavailable here instead: that default must never be read as proof the system exists.
     */
    TownsteadQueryResult<Boolean> systemEnabled(@Nullable String system) {
        if (!r.has(TownsteadCapability.WORLD_SETTINGS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS);
        }
        if (system == null || system.isBlank()) {
            return TownsteadQueryResult.unavailable("no system named");
        }
        if (!strings(call(TownsteadV1Binding.ST_SYSTEMS, settings)).contains(system)) {
            return TownsteadQueryResult.unavailable("Townstead does not advertise a system called " + system);
        }
        return TownsteadQueryResult.available(bool(TownsteadV1Binding.ST_SYSTEM_ENABLED, settings, system));
    }

    // --- chronicles -----------------------------------------------------------------------------------

    /**
     * Records one public consequence. The value is the Chronicle event id, or empty when no template
     * produced a story (an ordinary answer). Townstead's emit takes no idempotency key, so this is
     * at-most-once by the caller's discipline, never exactly-once.
     */
    TownsteadQueryResult<OptionalLong> emitChronicle(@Nullable ServerLevel level, @Nullable LivingEntity actor,
                                                    @Nullable LivingEntity other, @Nullable String triggerKey,
                                                    float magnitude, @Nullable Map<String, String> params) {
        if (!r.has(TownsteadCapability.CHRONICLE_EMIT)) {
            return TownsteadQueryResult.missing(TownsteadCapability.CHRONICLE_EMIT);
        }
        if (level == null || actor == null || triggerKey == null || triggerKey.isBlank()) {
            return TownsteadQueryResult.unavailable("nothing to record");
        }
        if (!onServerThread(level.getServer())) {
            return offThread();
        }
        try {
            Object result = r.handle(TownsteadV1Binding.CH_EMIT).invoke(chronicles, level, actor, other, triggerKey,
                    magnitude, params == null ? Map.of() : Map.copyOf(params));
            return TownsteadQueryResult.available(result instanceof OptionalLong id ? id : OptionalLong.empty());
        } catch (Throwable t) {
            return TownsteadQueryResult.failed("chronicle emit threw " + t.getClass().getSimpleName());
        }
    }

    // --- politics -------------------------------------------------------------------------------------

    TownsteadQueryResult<TownsteadPoliticalView> settlementPolitics(@Nullable ServerLevel level, int villageId) {
        if (!r.has(TownsteadCapability.POLITICAL_CONTEXT)) {
            return TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT);
        }
        if (level == null) {
            return TownsteadQueryResult.unavailable("no level");
        }
        MinecraftServer server = level.getServer();
        if (!onServerThread(server)) {
            return offThread();
        }
        Object village = optional(call(TownsteadV1Binding.VG_VILLAGE, villages, level, villageId));
        if (village == null) {
            return TownsteadQueryResult.unavailable("MCA has no village " + villageId + " in this level");
        }
        Object faction = optional(call(TownsteadV1Binding.PO_SETTLEMENT_FACTION, politics, server,
                ref(TownsteadV1Binding.VV_ID, village)));
        if (faction == null) {
            return TownsteadQueryResult.unavailable("no faction holds this settlement");
        }
        if (!(ref(TownsteadV1Binding.FA_ID, faction) instanceof ResourceLocation factionId)) {
            return TownsteadQueryResult.failed("Townstead returned a faction with no id");
        }
        Object governance = optional(call(TownsteadV1Binding.PO_GOVERNANCE, politics, server, factionId));
        Map<ResourceLocation, List<UUID>> offices = new LinkedHashMap<>();
        Optional<ResourceLocation> form = Optional.empty();
        Optional<UUID> head = Optional.empty();
        Optional<String> provider = Optional.empty();
        if (governance != null) {
            form = ref(TownsteadV1Binding.GO_FORM, governance) instanceof ResourceLocation f ? Optional.of(f)
                    : Optional.empty();
            head = optional(call(TownsteadV1Binding.GO_HEAD, governance)) instanceof UUID h ? Optional.of(h)
                    : Optional.empty();
            provider = Optional.ofNullable(optionalString(call(TownsteadV1Binding.GO_PROVIDER, governance)))
                    .filter(p -> !p.isBlank());
            for (Object office : list(call(TownsteadV1Binding.GO_OFFICES, governance))) {
                if (ref(TownsteadV1Binding.OF_OFFICE, office) instanceof ResourceLocation officeId) {
                    List<UUID> holders = new ArrayList<>();
                    for (Object holder : list(call(TownsteadV1Binding.OF_HOLDERS, office))) {
                        if (holder instanceof UUID uuid) {
                            holders.add(uuid);
                        }
                    }
                    offices.put(officeId, List.copyOf(holders));
                }
            }
        }
        return TownsteadQueryResult.available(new TownsteadPoliticalView(factionId,
                str(TownsteadV1Binding.FA_NAME, faction), str(TownsteadV1Binding.FA_STATUS, faction),
                form, head, offices, provider));
    }

    /**
     * Townstead's answer to "may this person use this capability for this faction". The capability id is
     * whatever an operator mapped; nothing here invents one, and a yes is only ever one input to Crime's
     * own authorisation.
     */
    TownsteadQueryResult<Boolean> mayAct(@Nullable MinecraftServer server, @Nullable UUID person,
                                         @Nullable ResourceLocation faction, @Nullable ResourceLocation capability) {
        if (!r.has(TownsteadCapability.POLITICAL_CONTEXT)) {
            return TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT);
        }
        if (server == null || person == null || faction == null || capability == null) {
            return TownsteadQueryResult.unavailable("incomplete authority question");
        }
        if (!onServerThread(server)) {
            return offThread();
        }
        Object decision = call(TownsteadV1Binding.PO_MAY_ACT, politics, server, person, faction, capability);
        if (decision == null) {
            return TownsteadQueryResult.failed("Townstead returned no authority decision");
        }
        return TownsteadQueryResult.available(bool(TownsteadV1Binding.AD_ALLOWED, decision));
    }

    // --- work ----------------------------------------------------------------------------------------

    /** The storage roles a block carries. Purpose, never ownership. */
    TownsteadQueryResult<Set<String>> storageRolesAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (!r.has(TownsteadCapability.WORKSITE_READS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS);
        }
        if (level == null || pos == null || !onServerThread(level.getServer())) {
            return TownsteadQueryResult.unavailable("no position");
        }
        Object raw = call(TownsteadV1Binding.WK_STORAGE_ROLES, work, level, pos);
        if (!(raw instanceof Set<?> set)) {
            return TownsteadQueryResult.available(Set.of());
        }
        Set<String> out = new java.util.LinkedHashSet<>();
        for (Object role : set) {
            if (role instanceof String s) {
                out.add(s);
            }
        }
        return TownsteadQueryResult.available(Set.copyOf(out));
    }

    /** The name and binding of the worksite anchored at a position, if any. */
    TownsteadQueryResult<String> worksiteAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (!r.has(TownsteadCapability.WORKSITE_READS)) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS);
        }
        if (level == null || pos == null || !onServerThread(level.getServer())) {
            return TownsteadQueryResult.unavailable("no position");
        }
        Object worksite = optional(call(TownsteadV1Binding.WK_WORKSITE_AT, work, level, pos));
        if (worksite == null) {
            return TownsteadQueryResult.unavailable("no worksite is anchored here");
        }
        Object binding = ref(TownsteadV1Binding.WS_BINDING, worksite);
        return TownsteadQueryResult.available(str(TownsteadV1Binding.WS_NAME, worksite)
                + (binding == null ? "" : " (" + binding + ")"));
    }

    // --- events --------------------------------------------------------------------------------------

    /**
     * Subscribes one listener to one v1 event class, by name. Returns the subscription as an
     * {@link AutoCloseable} (which Townstead's {@code Subscription} is), or null when the event class or
     * the events facade is not there. The listener receives the raw event record and must read it only
     * through {@link #read}.
     */
    @Nullable
    AutoCloseable subscribe(String eventRelative, Consumer<Object> listener) {
        if (!r.has(TownsteadCapability.EVENT_SUBSCRIPTIONS) || events == null) {
            return null;
        }
        ClassLoader loader = r.loader() != null ? r.loader() : TownsteadV1Handles.class.getClassLoader();
        Class<?> type = TownsteadV1Binding.loadOrNull(loader, TownsteadV1Binding.V1 + eventRelative);
        if (type == null) {
            return null;
        }
        try {
            Object subscription = r.handle(TownsteadV1Binding.EV_SUBSCRIBE).invoke(events, type, listener);
            return subscription instanceof AutoCloseable closeable ? closeable : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // --- invocation helpers -----------------------------------------------------------------------------

    private static boolean onServerThread(@Nullable MinecraftServer server) {
        return server != null && server.isSameThread();
    }

    private static <T> TownsteadQueryResult<T> offThread() {
        return TownsteadQueryResult.unavailable("Townstead's API is server-thread only");
    }

    @Nullable
    private static ServerLevel levelOf(@Nullable MinecraftServer server, ResourceLocation dimension) {
        if (server == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.dimension().location().equals(dimension)) {
                return level;
            }
        }
        return null;
    }

    @Nullable
    private Object call(TownsteadV1Binding.Member member, @Nullable Object receiver, Object... args) {
        if (receiver == null || !r.has(member)) {
            return null;
        }
        try {
            MethodHandle handle = r.handle(member);
            return switch (args.length) {
                case 0 -> handle.invoke(receiver);
                case 1 -> handle.invoke(receiver, args[0]);
                case 2 -> handle.invoke(receiver, args[0], args[1]);
                case 3 -> handle.invoke(receiver, args[0], args[1], args[2]);
                case 4 -> handle.invoke(receiver, args[0], args[1], args[2], args[3]);
                default -> null;
            };
        } catch (Throwable t) {
            return null;
        }
    }

    /** One accessor on an event or record, for the event listeners. */
    @Nullable
    Object read(TownsteadV1Binding.Member accessor, @Nullable Object receiver) {
        return call(accessor, receiver);
    }

    @Nullable
    private Object ref(TownsteadV1Binding.Member member, @Nullable Object receiver) {
        return call(member, receiver);
    }

    private String str(TownsteadV1Binding.Member member, @Nullable Object receiver) {
        return call(member, receiver) instanceof String s ? s : "";
    }

    private int integer(TownsteadV1Binding.Member member, @Nullable Object receiver) {
        if (receiver == null || !r.has(member)) {
            return 0;
        }
        try {
            return (int) r.handle(member).invoke(receiver);
        } catch (Throwable t) {
            return 0;
        }
    }

    private long lng(TownsteadV1Binding.Member member, @Nullable Object receiver) {
        if (receiver == null || !r.has(member)) {
            return 0L;
        }
        try {
            return (long) r.handle(member).invoke(receiver);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private float flt(TownsteadV1Binding.Member member, @Nullable Object receiver) {
        if (receiver == null || !r.has(member)) {
            return 0f;
        }
        try {
            return (float) r.handle(member).invoke(receiver);
        } catch (Throwable t) {
            return 0f;
        }
    }

    private boolean bool(TownsteadV1Binding.Member member, @Nullable Object receiver, Object... args) {
        if (receiver == null || !r.has(member)) {
            return false;
        }
        try {
            MethodHandle handle = r.handle(member);
            return args.length == 0 ? (boolean) handle.invoke(receiver) : (boolean) handle.invoke(receiver, args[0]);
        } catch (Throwable t) {
            return false;
        }
    }

    @Nullable
    private static Object optional(@Nullable Object value) {
        return value instanceof Optional<?> optional ? optional.orElse(null) : null;
    }

    @Nullable
    private static String optionalString(@Nullable Object value) {
        Object inner = optional(value);
        return inner instanceof String s ? s : null;
    }

    private Optional<CrimeCommunityKey> community(@Nullable Object villageId) {
        if (villageId == null || !r.has(TownsteadCapability.VILLAGE_IDENTITY)) {
            return Optional.empty();
        }
        Object dimension = ref(TownsteadV1Binding.VI_DIMENSION, villageId);
        if (!(dimension instanceof ResourceLocation d)) {
            return Optional.empty();
        }
        return CrimeCommunityKey.of(d, integer(TownsteadV1Binding.VI_ID, villageId));
    }

    private static BlockPos pos(@Nullable Object value) {
        return value instanceof BlockPos p ? p : BlockPos.ZERO;
    }

    private static List<Object> list(@Nullable Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Object> out = new ArrayList<>(raw.size());
        for (Object element : raw) {
            if (element != null) {
                out.add(element);
            }
        }
        return out;
    }

    private static List<String> strings(@Nullable Object value) {
        List<String> out = new ArrayList<>();
        for (Object element : list(value)) {
            if (element instanceof String s) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    private static List<Integer> ints(@Nullable Object value) {
        List<Integer> out = new ArrayList<>();
        for (Object element : list(value)) {
            if (element instanceof Integer i) {
                out.add(i);
            }
        }
        return List.copyOf(out);
    }

    private static Map<String, Integer> intMap(@Nullable Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() instanceof String key && entry.getValue() instanceof Number number) {
                out.put(key, number.intValue());
            }
        }
        return Map.copyOf(out);
    }
}
