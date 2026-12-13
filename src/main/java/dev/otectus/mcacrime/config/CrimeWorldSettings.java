package dev.otectus.mcacrime.config;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.justice.ThiefCombatPolicy;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * One coherent, immutable read of the gameplay settings that may be owned by a world's game rules.
 * Every dimension resolves through the server's shared {@link GameRules} instance.
 */
public record CrimeWorldSettings(
        boolean useWorldRules,
        boolean crimeDetection,
        boolean observations,
        boolean thieves,
        boolean npcMugging,
        boolean seriousNpcCrime,
        boolean pvpCrime,
        boolean requireWitnessForHeat,
        boolean playerReports,
        ThiefCombatPolicy thiefCombatPolicy,
        boolean crimeNews,
        int newsIntervalDays,
        int newsMaxStories,
        int thiefMugCooldownTicks,
        int playerMugProtectionTicks,
        int maxMuggingsPerDay,
        int thiefJailTicks,
        boolean thiefProtectHotbar,
        int caseExpiryDays) {

    public static final int OVERRIDABLE_VALUE_COUNT = 18;

    /** Compatibility constructor retaining the 18-parameter 0.9.6 signature. */
    public CrimeWorldSettings(
            boolean useWorldRules,
            boolean crimeDetection,
            boolean observations,
            boolean thieves,
            boolean npcMugging,
            boolean seriousNpcCrime,
            boolean pvpCrime,
            boolean requireWitnessForHeat,
            boolean playerReports,
            ThiefCombatPolicy thiefCombatPolicy,
            boolean crimeNews,
            int newsIntervalDays,
            int newsMaxStories,
            int thiefMugCooldownTicks,
            int playerMugProtectionTicks,
            int maxMuggingsPerDay,
            int thiefJailTicks,
            boolean thiefProtectHotbar) {
        this(useWorldRules, crimeDetection, observations, thieves, npcMugging, seriousNpcCrime, pvpCrime,
                requireWitnessForHeat, playerReports, thiefCombatPolicy, crimeNews, newsIntervalDays,
                newsMaxStories, thiefMugCooldownTicks, playerMugProtectionTicks, maxMuggingsPerDay,
                thiefJailTicks, thiefProtectHotbar, 7);
    }

    /** The last resolution, reused for the rest of the same server tick; see {@link #resolve(MinecraftServer)}. */
    private static volatile Memo memo;

    /** Holds the server weakly, so a stopped integrated server is not kept alive by its last answer. */
    private record Memo(WeakReference<Object> server, int tick, CrimeWorldSettings settings) {
    }

    private static final ThreadLocal<Boolean> APPLYING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static boolean isApplying() {
        return Boolean.TRUE.equals(APPLYING.get());
    }

    public CrimeWorldSettings {
        Objects.requireNonNull(thiefCombatPolicy, "thiefCombatPolicy");
    }

    public static CrimeWorldSettings resolve(ServerLevel level) {
        Objects.requireNonNull(level, "level");
        return resolve(level.getServer());
    }

    /**
     * The settings in force, resolved at most once per server tick.
     *
     * <p>This is asked from every crime event, and MCA: Reputation asks it again through the detection
     * authority for every core incident it evaluates, from its damage and death handlers. Resolving the
     * whole record on each call (up to seventeen config or game-rule reads, plus the selector) cost that
     * path far more than the one flag it needed, so the answer is kept for the rest of the tick. A
     * change made through {@link #apply}, through {@code /gamerule}, or by code setting one of
     * {@link CrimeGameRules}' rules clears it at once (every rule carries a change listener that calls
     * {@link #invalidate}); a config file reload is seen from the next tick.
     */
    public static CrimeWorldSettings resolve(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return memoized(server, server.getTickCount(), () -> compute(server));
    }

    /** Reads only the source in force; the config values used to be read and then discarded. */
    private static CrimeWorldSettings compute(MinecraftServer server) {
        GameRules rules = server.getGameRules();
        return rules.getBoolean(CrimeGameRules.USE_WORLD_RULES) ? fromRules(rules, server) : fromConfig();
    }

    /**
     * The memo itself, with the server and its tick passed in so the rules run in a plain unit test:
     * the same server in the same tick reuses the answer, and anything else computes afresh.
     */
    static CrimeWorldSettings memoized(Object server, int tick, Supplier<CrimeWorldSettings> compute) {
        Memo current = memo;
        if (current != null && current.tick() == tick && current.server().get() == server) {
            return current.settings();
        }
        CrimeWorldSettings settings = compute.get();
        memo = new Memo(new WeakReference<>(server), tick, settings);
        return settings;
    }

    /** Forgets the memoized answer, so the next {@link #resolve} reads the live values. */
    public static void invalidate() {
        memo = null;
    }

    /** Validated COMMON values, used while the selector is off and by {@code /crime rules import}. */
    public static CrimeWorldSettings fromConfig() {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        return new CrimeWorldSettings(false,
                c.enableCrimeDetection.get(), c.enableObservations.get(), c.enableThieves.get(),
                c.enableNpcMugging.get(), c.enableNpcCrime.get(), c.pvpCountsAsCrime.get(),
                c.requireWitnessForHeat.get(), c.enablePlayerReports.get(), c.thiefCombatPolicy.get(),
                c.enableCrimeNews.get(), c.crimeNewsIntervalDays.get(), c.crimeNewsMaxStories.get(),
                c.thiefMugCooldownTicks.get(), c.playerMugProtectionTicks.get(),
                c.maxMuggingsPerPlayerPerDay.get(), c.thiefJailTicks.get(), c.thiefProtectHotbar.get(),
                c.casesInvestigationExpiryDays.get());
    }

    /** Fixed shipped defaults. They never depend on one server's config file. */
    public static CrimeWorldSettings defaults() {
        return new CrimeWorldSettings(true, true, true, true, true, false, false, true, true,
                ThiefCombatPolicy.ALL_THIEVES, true, 1, 4, 24_000, 36_000, 2, 12_000, true, 7);
    }

    static CrimeWorldSettings fromRules(GameRules rules, MinecraftServer server) {
        return new CrimeWorldSettings(true,
                rules.getBoolean(CrimeGameRules.CRIME_DETECTION),
                rules.getBoolean(CrimeGameRules.OBSERVATIONS),
                rules.getBoolean(CrimeGameRules.THIEVES),
                rules.getBoolean(CrimeGameRules.NPC_MUGGING),
                rules.getBoolean(CrimeGameRules.SERIOUS_NPC_CRIME),
                rules.getBoolean(CrimeGameRules.PVP_CRIME),
                rules.getBoolean(CrimeGameRules.REQUIRE_WITNESS_FOR_HEAT),
                rules.getBoolean(CrimeGameRules.PLAYER_REPORTS),
                ThiefCombatPolicy.fromRule(CrimeGameRules.normalized(rules,
                        CrimeGameRules.THIEF_COMBAT_POLICY, 0, 2, server)),
                rules.getBoolean(CrimeGameRules.CRIME_NEWS),
                CrimeGameRules.normalized(rules, CrimeGameRules.NEWS_INTERVAL_DAYS, 1, 30, server),
                CrimeGameRules.normalized(rules, CrimeGameRules.NEWS_MAX_STORIES, 1, 8, server),
                CrimeGameRules.normalized(rules, CrimeGameRules.THIEF_MUG_COOLDOWN_TICKS,
                        0, 240_000, server),
                CrimeGameRules.normalized(rules, CrimeGameRules.PLAYER_MUG_PROTECTION_TICKS,
                        0, 1_728_000, server),
                CrimeGameRules.normalized(rules, CrimeGameRules.MAX_MUGGINGS_PER_DAY, 0, 64, server),
                CrimeGameRules.normalized(rules, CrimeGameRules.THIEF_JAIL_TICKS, 200, 240_000, server),
                rules.getBoolean(CrimeGameRules.THIEF_PROTECT_HOTBAR),
                CrimeGameRules.normalized(rules, CrimeGameRules.CASE_EXPIRY_DAYS, 1, 365, server));
    }

    /** Pure precedence seam used by tests and transition code. */
    static CrimeWorldSettings select(boolean useWorldRules, CrimeWorldSettings config,
                                     CrimeWorldSettings world) {
        return useWorldRules ? world : config;
    }

    /** Writes every listed value before switching the selector, so a command publishes one final policy. */
    public static void apply(MinecraftServer server, CrimeWorldSettings settings) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(settings, "settings");
        GameRules rules = server.getGameRules();
        APPLYING.set(Boolean.TRUE);
        try {
            rules.getRule(CrimeGameRules.CRIME_DETECTION).set(settings.crimeDetection(), server);
            rules.getRule(CrimeGameRules.OBSERVATIONS).set(settings.observations(), server);
            rules.getRule(CrimeGameRules.THIEVES).set(settings.thieves(), server);
            rules.getRule(CrimeGameRules.NPC_MUGGING).set(settings.npcMugging(), server);
            rules.getRule(CrimeGameRules.SERIOUS_NPC_CRIME).set(settings.seriousNpcCrime(), server);
            rules.getRule(CrimeGameRules.PVP_CRIME).set(settings.pvpCrime(), server);
            rules.getRule(CrimeGameRules.REQUIRE_WITNESS_FOR_HEAT).set(settings.requireWitnessForHeat(), server);
            rules.getRule(CrimeGameRules.PLAYER_REPORTS).set(settings.playerReports(), server);
            rules.getRule(CrimeGameRules.THIEF_COMBAT_POLICY).set(settings.thiefCombatPolicy().ruleValue(), server);
            rules.getRule(CrimeGameRules.CRIME_NEWS).set(settings.crimeNews(), server);
            rules.getRule(CrimeGameRules.NEWS_INTERVAL_DAYS).set(settings.newsIntervalDays(), server);
            rules.getRule(CrimeGameRules.NEWS_MAX_STORIES).set(settings.newsMaxStories(), server);
            rules.getRule(CrimeGameRules.THIEF_MUG_COOLDOWN_TICKS).set(settings.thiefMugCooldownTicks(), server);
            rules.getRule(CrimeGameRules.PLAYER_MUG_PROTECTION_TICKS).set(settings.playerMugProtectionTicks(), server);
            rules.getRule(CrimeGameRules.MAX_MUGGINGS_PER_DAY).set(settings.maxMuggingsPerDay(), server);
            rules.getRule(CrimeGameRules.THIEF_JAIL_TICKS).set(settings.thiefJailTicks(), server);
            rules.getRule(CrimeGameRules.THIEF_PROTECT_HOTBAR).set(settings.thiefProtectHotbar(), server);
            rules.getRule(CrimeGameRules.CASE_EXPIRY_DAYS).set(settings.caseExpiryDays(), server);
            rules.getRule(CrimeGameRules.USE_WORLD_RULES).set(true, server);
        } finally {
            APPLYING.remove();
        }
        // Every set above already cleared the memo through its rule's change listener; said once more
        // here so the command's next read cannot depend on that wiring.
        invalidate();
        dev.otectus.mcacrime.network.CrimeNetwork.broadcastServerRules(server);
    }

    public String sourceName() {
        return useWorldRules ? "world rules" : "COMMON config";
    }

    /** Stable public names and effective values for operator diagnostics. */
    public List<Setting> settings() {
        return List.of(
                new Setting("mcaCrimeDetection", Boolean.toString(crimeDetection)),
                new Setting("mcaCrimeObservations", Boolean.toString(observations)),
                new Setting("mcaCrimeThieves", Boolean.toString(thieves)),
                new Setting("mcaCrimeNpcMugging", Boolean.toString(npcMugging)),
                new Setting("mcaCrimeSeriousNpcCrime", Boolean.toString(seriousNpcCrime)),
                new Setting("mcaCrimePvpCrime", Boolean.toString(pvpCrime)),
                new Setting("mcaCrimeRequireWitnessForHeat", Boolean.toString(requireWitnessForHeat)),
                new Setting("mcaCrimePlayerReports", Boolean.toString(playerReports)),
                new Setting("mcaCrimeThiefCombatPolicy", Integer.toString(thiefCombatPolicy.ruleValue())),
                new Setting("mcaCrimeNews", Boolean.toString(crimeNews)),
                new Setting("mcaCrimeNewsIntervalDays", Integer.toString(newsIntervalDays)),
                new Setting("mcaCrimeNewsMaxStories", Integer.toString(newsMaxStories)),
                new Setting("mcaCrimeThiefMugCooldownTicks", Integer.toString(thiefMugCooldownTicks)),
                new Setting("mcaCrimePlayerMugProtectionTicks", Integer.toString(playerMugProtectionTicks)),
                new Setting("mcaCrimeMaxMuggingsPerDay", Integer.toString(maxMuggingsPerDay)),
                new Setting("mcaCrimeThiefJailTicks", Integer.toString(thiefJailTicks)),
                new Setting("mcaCrimeThiefProtectHotbar", Boolean.toString(thiefProtectHotbar)),
                new Setting("mcaCrimeCaseExpiryDays", Integer.toString(caseExpiryDays)));
    }

    public record Setting(String name, String value) {
    }
}
