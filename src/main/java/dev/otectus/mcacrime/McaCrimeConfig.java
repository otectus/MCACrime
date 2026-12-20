package dev.otectus.mcacrime;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import dev.otectus.mcacrime.jail.JailContainmentMode;
import dev.otectus.mcacrime.mug.npc.TheftPolicy;
import net.minecraftforge.common.ForgeConfigSpec;
import org.apache.commons.lang3.tuple.Pair;

import java.util.List;

/**
 * Forge common + client configuration (spec §12). "Everything is config" (spec §0 rule 5): every
 * number, chance, threshold, duration, and toggle is a default here, not a constant.
 *
 * <p>The full §12 key set is declared up front so the generated TOML is complete from day one and
 * server owners can see the whole design surface. Many keys are consumed only by later phases (crime
 * detection, jail, kidnapping, NPC crime); those are present-but-inert in 0.1.0. The keys the Karma/Heat
 * engine, band derivation, name coloring, and {@code /crime validate} actually read today are exercised.
 */
public final class McaCrimeConfig {

    public static final Common COMMON;
    public static final ForgeConfigSpec COMMON_SPEC;
    public static final Client CLIENT;
    public static final ForgeConfigSpec CLIENT_SPEC;

    static {
        final Pair<Common, ForgeConfigSpec> common = new ForgeConfigSpec.Builder().configure(Common::new);
        COMMON = common.getLeft();
        COMMON_SPEC = common.getRight();

        final Pair<Client, ForgeConfigSpec> client = new ForgeConfigSpec.Builder().configure(Client::new);
        CLIENT = client.getLeft();
        CLIENT_SPEC = client.getRight();
    }

    private McaCrimeConfig() {
    }

    /**
     * Whether the client spec is loaded and its values may be read (0.7.7).
     *
     * <p>Client game-bus callbacks run before any world exists -- on the title screen and on the
     * loader's error screen when a launch has failed -- and the client config is only loaded once mod
     * loading succeeds. Reading a value earlier throws ("Cannot get config value before config is
     * loaded"), which on the error screen replaced the loader's own report with a crash. Every such
     * callback asks this first and does nothing until it is true; nothing is cached, so the first
     * callback after loading behaves normally.
     */
    public static boolean clientLoaded() {
        return CLIENT_SPEC.isLoaded();
    }

    /**
     * Rewrites every enum-typed value held in {@code data} to its constant's exact name, in place, and
     * returns how many it rewrote. Leaves invalid non-enum names for the loader's validation and leaves
     * all non-enum keys untouched.
     */
    public static int canonicalizeEnumValues(UnmodifiableConfig spec, Config data) {
        int rewritten = 0;
        for (UnmodifiableConfig.Entry entry : spec.entrySet()) {
            List<String> key = List.of(entry.getKey());
            Object specValue = entry.getValue();
            Object stored = data.get(key);
            if (specValue instanceof UnmodifiableConfig section) {
                if (stored instanceof Config child) {
                    rewritten += canonicalizeEnumValues(section, child);
                }
            } else if (specValue instanceof ForgeConfigSpec.ValueSpec value
                    && value.getDefault() instanceof Enum<?> fallback) {
                String canonical = canonicalEnumName(fallback.getDeclaringClass(), stored);
                if (canonical != null && !canonical.equals(stored)) {
                    data.set(key, canonical);
                    rewritten++;
                }
            }
        }
        return rewritten;
    }

    private static String canonicalEnumName(Class<?> type, Object stored) {
        if (stored instanceof Enum<?> constant) {
            return type.isInstance(constant) ? constant.name() : null;
        }
        if (stored instanceof String name) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equalsIgnoreCase(name)) {
                    return ((Enum<?>) constant).name();
                }
            }
        }
        return null;
    }

    // The sand defaults live in the policy that implements them; naming them here would be a second
    // copy of a tuning table the spec asks to be playtested as one.
    private static final int SAND_DEFAULT_COOLDOWN =
            dev.otectus.mcacrime.effect.SandExposurePolicy.DEFAULT_COOLDOWN_TICKS;
    private static final int SAND_DEFAULT_DIRECT =
            dev.otectus.mcacrime.effect.SandExposurePolicy.DEFAULT_DIRECT_DURATION_TICKS;
    private static final int SAND_DEFAULT_SPLASH =
            dev.otectus.mcacrime.effect.SandExposurePolicy.DEFAULT_SPLASH_DURATION_TICKS;
    private static final double SAND_DEFAULT_RADIUS =
            dev.otectus.mcacrime.effect.SandExposurePolicy.DEFAULT_RADIUS;
    private static final int SAND_DEFAULT_RECOVERY =
            dev.otectus.mcacrime.effect.SandExposurePolicy.DEFAULT_RECOVERY_TICKS;

    public static final class Common {
        public final ForgeConfigSpec.BooleanValue enablePlayerReports;
        public final ForgeConfigSpec.BooleanValue enableCrimeNews;
        public final ForgeConfigSpec.IntValue crimeNewsIntervalDays;
        public final ForgeConfigSpec.IntValue crimeNewsMaxStories;
        public final ForgeConfigSpec.IntValue thiefDefenseGraceTicks;
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.justice.ThiefCombatPolicy> thiefCombatPolicy;

        // bands (§1.1) — read by the engine + validator
        public final ForgeConfigSpec.IntValue karmaBlueThreshold;
        public final ForgeConfigSpec.IntValue karmaRedThreshold;
        public final ForgeConfigSpec.IntValue wantedHeatThreshold;

        // karma (§3) — read by the engine
        public final ForgeConfigSpec.IntValue karmaMin;
        public final ForgeConfigSpec.IntValue karmaMax;
        public final ForgeConfigSpec.IntValue karmaDecayPerDay;
        public final ForgeConfigSpec.DoubleValue unwitnessedKarmaFactor;

        // positive-reward karma weights (§3.2) — skeleton for the reward/quest phases. Crime PENALTIES
        // are now data-driven in data/mcacrime/mcacrime/crimes/*.json (the single source of truth), so the
        // harm/kill/theft/vandalism/trespass weights moved there.
        public final ForgeConfigSpec.IntValue tradeKarma;
        public final ForgeConfigSpec.IntValue giftKarma;
        public final ForgeConfigSpec.IntValue questCompleteKarma;
        public final ForgeConfigSpec.IntValue defendVillageKarma;
        public final ForgeConfigSpec.IntValue protectVillagerKarma;
        public final ForgeConfigSpec.IntValue failQuestKarma;

        // heat (§3) — read by the engine
        public final ForgeConfigSpec.IntValue heatMax;
        public final ForgeConfigSpec.IntValue heatDecayPerMinute;
        public final ForgeConfigSpec.BooleanValue requireWitnessForHeat;

        // --- mask (0.7.0) ---
        public final ForgeConfigSpec.BooleanValue maskEnabled;
        public final ForgeConfigSpec.BooleanValue maskSuppressesHeat;
        public final ForgeConfigSpec.BooleanValue maskDefersHeat;
        public final ForgeConfigSpec.BooleanValue maskHidesIdentityFromWitnesses;
        public final ForgeConfigSpec.IntValue maskedPursuitTicks;
        public final ForgeConfigSpec.BooleanValue maskedOffenderLethalForce;
        public final ForgeConfigSpec.BooleanValue maskSuppressesRedBandTargeting;
        public final ForgeConfigSpec.BooleanValue guardsChallengeMaskWearers;
        public final ForgeConfigSpec.IntValue maskedHeatExpiryTicks;
        public final ForgeConfigSpec.DoubleValue maskRemovalWitnessRadius;
        public final ForgeConfigSpec.BooleanValue maskDurabilityEnabled;

        // --- mask station (0.7.2 §6, §8) ---
        public final ForgeConfigSpec.BooleanValue enableMaskStationCrafting;
        public final ForgeConfigSpec.BooleanValue enableMaskRestyling;

        // --- sand bottle (0.7.2 §13) ---
        public final ForgeConfigSpec.BooleanValue enableSandBottles;
        public final ForgeConfigSpec.IntValue sandCooldownTicks;
        public final ForgeConfigSpec.IntValue sandDirectDurationTicks;
        public final ForgeConfigSpec.IntValue sandSplashDurationTicks;
        public final ForgeConfigSpec.DoubleValue sandRadius;
        public final ForgeConfigSpec.IntValue sandRecoveryTicks;
        public final ForgeConfigSpec.BooleanValue sandAffectsPlayers;

        // detection (§5) — read by the crime detector
        public final ForgeConfigSpec.BooleanValue enableCrimeDetection;
        public final ForgeConfigSpec.IntValue witnessRadius;
        public final ForgeConfigSpec.IntValue communitySearchRadius;
        public final ForgeConfigSpec.IntValue harmCooldownTicks;
        // minor friendly fire (0.7.7) — read by detect/MinorHarmPolicy through DamageIncidentService
        public final ForgeConfigSpec.BooleanValue enableMinorHarmForgiveness;
        public final ForgeConfigSpec.DoubleValue minorHarmMaxDamage;
        public final ForgeConfigSpec.IntValue minorHarmWindowTicks;
        public final ForgeConfigSpec.IntValue minorHarmMaxVictimsPerWindow;
        public final ForgeConfigSpec.IntValue maxStoredWitnesses;
        public final ForgeConfigSpec.BooleanValue enableWitnessSystem;
        public final ForgeConfigSpec.DoubleValue visualWitnessRadiusMultiplier;
        public final ForgeConfigSpec.DoubleValue auditoryWitnessRadiusMultiplier;
        public final ForgeConfigSpec.BooleanValue enableWitnessGossip;
        public final ForgeConfigSpec.BooleanValue enableDynamicCompliance;
        public final ForgeConfigSpec.BooleanValue enablePanic;
        public final ForgeConfigSpec.BooleanValue enableStalling;
        public final ForgeConfigSpec.BooleanValue enablePleading;
        public final ForgeConfigSpec.IntValue threatReevaluationTicks;
        public final ForgeConfigSpec.DoubleValue meleeThreatRange;
        public final ForgeConfigSpec.DoubleValue rangedThreatRange;
        public final ForgeConfigSpec.BooleanValue enableVictimMemory;
        public final ForgeConfigSpec.BooleanValue enableFamilyMemory;
        public final ForgeConfigSpec.BooleanValue enableMemoryRestitution;
        public final ForgeConfigSpec.BooleanValue enableApologies;
        public final ForgeConfigSpec.DoubleValue memoryDecayMultiplier;
        public final ForgeConfigSpec.IntValue maximumMemoriesPerVillager;
        public final ForgeConfigSpec.IntValue apologyCooldownTicks;
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.memory.ApologyInteractionPolicy.Mode> emptyHandApologyMode;

        // observations and reports (§12) — the identity-carrying replacement for the witness count
        public final ForgeConfigSpec.BooleanValue enableObservations;
        public final ForgeConfigSpec.IntValue hearingWitnessRadius;
        public final ForgeConfigSpec.IntValue reportRadius;
        public final ForgeConfigSpec.IntValue observationStatuteTicks;
        public final ForgeConfigSpec.DoubleValue reportConfidenceThreshold;

        // villager reaction state machine (§11.2)
        public final ForgeConfigSpec.BooleanValue enableVillagerReactions;
        public final ForgeConfigSpec.IntValue reactionTickIntervalTicks;
        public final ForgeConfigSpec.IntValue reactionNavigationIntervalTicks;
        public final ForgeConfigSpec.IntValue maxActiveReactions;
        public final ForgeConfigSpec.IntValue reactionThreatenedTicks;
        public final ForgeConfigSpec.IntValue reactionFleeTicks;
        public final ForgeConfigSpec.IntValue reactionSeekHelpTicks;
        public final ForgeConfigSpec.IntValue reactionHideTicks;
        public final ForgeConfigSpec.IntValue reactionRecoveryTicks;
        public final ForgeConfigSpec.IntValue safeDestinationSamples;
        public final ForgeConfigSpec.DoubleValue civilianCrimeReactionSpeedMultiplier;
        public final ForgeConfigSpec.BooleanValue freezeComplyingVictims;
        public final ForgeConfigSpec.BooleanValue armedVillagersCanResist;
        public final ForgeConfigSpec.DoubleValue complianceResistThreshold;
        public final ForgeConfigSpec.DoubleValue complianceHelpThreshold;

        // dialogue (§16)
        public final ForgeConfigSpec.BooleanValue enableDialogue;
        public final ForgeConfigSpec.IntValue dialogueCooldownTicks;
        public final ForgeConfigSpec.DoubleValue speechRadius;
        public final ForgeConfigSpec.ConfigValue<String> dialogueMessageFormat;
        public final ForgeConfigSpec.ConfigValue<String> dialogueNameColor;
        public final ForgeConfigSpec.BooleanValue dialogueNameBold;

        // guard challenge (§13.2)
        public final ForgeConfigSpec.BooleanValue enableGuardChallenge;
        public final ForgeConfigSpec.IntValue guardChallengeWindowTicks;
        public final ForgeConfigSpec.DoubleValue guardChallengeRadius;
        public final ForgeConfigSpec.IntValue resistingArrestTicks;
        public final ForgeConfigSpec.BooleanValue manageGuardPopulation;
        public final ForgeConfigSpec.DoubleValue guardPopulationRatio;
        public final ForgeConfigSpec.IntValue guardPopulationMinimum;
        public final ForgeConfigSpec.IntValue guardPopulationMaxPerPass;
        public final ForgeConfigSpec.IntValue guardPopulationScanIntervalTicks;
        public final ForgeConfigSpec.IntValue guardPopulationCooldownTicks;

        // rescue (§14.3)
        public final ForgeConfigSpec.BooleanValue enableRescue;
        public final ForgeConfigSpec.IntValue rescueChannelTicks;

        // bail (§13.4) — the previously-inert enableBail switch, given a price
        public final ForgeConfigSpec.IntValue bailCostPerMinute;
        public final ForgeConfigSpec.DoubleValue bailMinServedFraction;

        // anti-farm caps (§3.3) — skeleton
        public final ForgeConfigSpec.IntValue perVillagerDailyKarmaCap;
        public final ForgeConfigSpec.IntValue perVillageDailyKarmaCap;
        public final ForgeConfigSpec.IntValue perPlayerDailyKarmaCap;
        public final ForgeConfigSpec.DoubleValue diminishingReturnsFactor;

        // enforcement (§4, §5.2)
        public final ForgeConfigSpec.BooleanValue pvpCountsAsCrime;
        public final ForgeConfigSpec.BooleanValue raidGrace;
        public final ForgeConfigSpec.BooleanValue redIsLegalTarget;
        public final ForgeConfigSpec.BooleanValue allowKillingRed;
        public final ForgeConfigSpec.BooleanValue outlawCombatLegal;
        public final ForgeConfigSpec.BooleanValue globalCrimePropagation;
        public final ForgeConfigSpec.DoubleValue guardAggroRadius;
        public final ForgeConfigSpec.IntValue guardScanIntervalTicks;
        public final ForgeConfigSpec.DoubleValue guardThiefResponseRadius;
        public final ForgeConfigSpec.IntValue guardThiefPursuitTimeoutTicks;
        public final ForgeConfigSpec.BooleanValue guardsUseForceOnArmedThieves;
        public final ForgeConfigSpec.BooleanValue returnStolenGoodsOnArrest;
        public final ForgeConfigSpec.DoubleValue stolenGoodsReturnRadius;
        public final ForgeConfigSpec.IntValue npcEscortOrphanTicks;
        public final ForgeConfigSpec.BooleanValue enableVillagerFlee;
        public final ForgeConfigSpec.DoubleValue villagerFleeRadius;

        // kidnapping (§8) — the legal half only. Everything physical about a capture moved to
        // [restraints] in 0.7.5; the channel, vulnerability and timed-escape keys went with it.
        public final ForgeConfigSpec.BooleanValue enableKidnappingNpc;
        public final ForgeConfigSpec.BooleanValue enableKidnappingPlayer;
        public final ForgeConfigSpec.BooleanValue npcCaptiveVirtualizeWhenUnloaded;
        public final ForgeConfigSpec.IntValue maxUnlawfulCaptivesPerCaptor;
        public final ForgeConfigSpec.IntValue captorDisconnectGraceTicks;

        // Physical restraints (0.7.5 §3.12) — the new top-level group. The legal kidnapping keys stay
        // where they are; this group owns the physical engine's own limits.
        public final ForgeConfigSpec.EnumValue<RestraintPreset> preset;
        public final ForgeConfigSpec.ConfigValue<String> appliedPreset;
        public final ForgeConfigSpec.IntValue maxConcurrentSessions;
        public final ForgeConfigSpec.IntValue sessionTimeoutTicks;
        // [restraints.definitions] -- the durability source of truth (0.7.5 M2.2). Arm and leg tape
        // are independent keys on purpose: the source reads the arm setting for both.
        public final ForgeConfigSpec.IntValue durabilityHandcuffs;
        public final ForgeConfigSpec.IntValue durabilityShackles;
        public final ForgeConfigSpec.IntValue durabilityDuckTapeArms;
        public final ForgeConfigSpec.IntValue durabilityDuckTapeLegs;
        public final ForgeConfigSpec.IntValue durabilityDuckTapeHead;
        public final ForgeConfigSpec.IntValue durabilityBundleHood;
        public final ForgeConfigSpec.BooleanValue headTapeMufflesTextChat;
        // [restraints.application]
        public final ForgeConfigSpec.BooleanValue allowSelfApplication;
        public final ForgeConfigSpec.IntValue applicationChannelTicks;
        public final ForgeConfigSpec.DoubleValue applicationMaxRangeBlocks;
        public final ForgeConfigSpec.BooleanValue applicationRequireLineOfSight;
        public final ForgeConfigSpec.DoubleValue lowHealthFraction;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> vulnerabilityGates;
        // [restraints.escape]
        public final ForgeConfigSpec.IntValue escapeMinWorkIntervalTicks;
        public final ForgeConfigSpec.IntValue escapeMaxInputsPerSecond;
        public final ForgeConfigSpec.BooleanValue escapeReturnsWornItem;
        public final ForgeConfigSpec.BooleanValue dropItemWhenBroken;

        // Locks and lockpicking (0.7.5 §3.7, §3.16, M3). Two top-level groups: [locks] owns identity,
        // capacity and what protection covers; [lockpicking] owns the mini-game's parity numbers.
        public final ForgeConfigSpec.IntValue maxKeysPerRing;
        public final ForgeConfigSpec.ConfigValue<String> foreignLockPolicy;
        public final ForgeConfigSpec.ConfigValue<String> lockAutomationPolicy;
        public final ForgeConfigSpec.BooleanValue protectLockedBlocksFromBreaking;
        public final ForgeConfigSpec.BooleanValue protectLockedBlocksFromExplosions;
        public final ForgeConfigSpec.BooleanValue protectLockedBlocksFromPistons;
        public final ForgeConfigSpec.BooleanValue allowPadlockReinforcement;
        public final ForgeConfigSpec.BooleanValue enableLockpicking;
        public final ForgeConfigSpec.IntValue lockpickDrainPerTickDivisor;
        public final ForgeConfigSpec.IntValue lockpickMinAttemptIntervalTicks;
        public final ForgeConfigSpec.DoubleValue lockpickWindowBelowDegrees;
        public final ForgeConfigSpec.DoubleValue lockpickWindowAboveDegrees;
        public final ForgeConfigSpec.DoubleValue lockpickMaxRangeBlocks;
        public final ForgeConfigSpec.BooleanValue lockpickDestructiveOutcome;
        // Prison content (0.7.5 M3.5, M5.4-M5.7).
        public final ForgeConfigSpec.IntValue safeSlots;
        public final ForgeConfigSpec.ConfigValue<String> reinforcedBreakingPolicy;
        public final ForgeConfigSpec.BooleanValue reinforcedResistsExplosions;
        public final ForgeConfigSpec.BooleanValue reinforcedResistsPistons;
        public final ForgeConfigSpec.BooleanValue reinforcedAuthorisedRemovalOnly;

        // Frisking and possessions boxes (0.7.5 §3.8, M5.1-M5.3).
        public final ForgeConfigSpec.DoubleValue friskMaxRangeBlocks;
        public final ForgeConfigSpec.IntValue friskSessionTimeoutTicks;
        public final ForgeConfigSpec.IntValue friskTransferIntervalTicks;
        public final ForgeConfigSpec.BooleanValue friskRequiresArmRestraint;
        public final ForgeConfigSpec.BooleanValue friskLawfulSeizureToEscrow;

        // Compatibility: what MCA: Crime does about optional mods (0.7.5 §3.17, M6.2).
        public final ForgeConfigSpec.ConfigValue<String> cuffedCoexistence;
        public final ForgeConfigSpec.BooleanValue optionalAdaptersEnabled;
        public final ForgeConfigSpec.BooleanValue reportAdapterVersions;

        // Enchantments: the five restraint enchantments (0.7.5 §3.10, M6.1).
        public final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> allowedEnchantments;
        public final ForgeConfigSpec.IntValue enchantMaxLevelImbue;
        public final ForgeConfigSpec.IntValue enchantMaxLevelFamine;
        public final ForgeConfigSpec.IntValue enchantMaxLevelShroud;
        public final ForgeConfigSpec.IntValue enchantMaxLevelExhaust;
        public final ForgeConfigSpec.IntValue enchantMaxLevelSilence;
        public final ForgeConfigSpec.IntValue enchantEffectDurationTicks;
        public final ForgeConfigSpec.IntValue enchantEffectAmplifier;
        public final ForgeConfigSpec.DoubleValue manaDrainPerTick;
        public final ForgeConfigSpec.DoubleValue imbueTransferPerLevel;
        public final ForgeConfigSpec.DoubleValue imbueMaxTransferFraction;
        public final ForgeConfigSpec.IntValue imbueMaxRecipients;

        // Transport: escorts, chains and anchors (0.7.5 §3.6, M4.1-M4.4).
        public final ForgeConfigSpec.DoubleValue maxChainLength;
        public final ForgeConfigSpec.DoubleValue overextensionLength;
        public final ForgeConfigSpec.BooleanValue guardTransportHarmless;
        public final ForgeConfigSpec.DoubleValue suspensionDamagePerTick;
        public final ForgeConfigSpec.BooleanValue anchorOnlyWhenRestrained;
        public final ForgeConfigSpec.BooleanValue allowFenceAnchors;
        public final ForgeConfigSpec.BooleanValue allowTripwireHookAnchors;
        public final ForgeConfigSpec.IntValue maxTethersPerHolder;
        public final ForgeConfigSpec.BooleanValue forcedMountingEnabled;

        // Detention devices (0.7.5 §3.9, M4.5-M4.7, M4.10).
        public final ForgeConfigSpec.IntValue pilloryBreakoutTransitions;
        public final ForgeConfigSpec.BooleanValue guillotineEnabled;
        public final ForgeConfigSpec.BooleanValue guillotineDropsHead;
        public final ForgeConfigSpec.IntValue guillotineActivationDelayTicks;
        public final ForgeConfigSpec.BooleanValue bunkSetsRespawn;

        // Capital sentencing (0.7.5 §3.19). M4.10 owns the device half; M6.6 adds the offence,
        // eligibility and clemency keys beside these.
        public final ForgeConfigSpec.BooleanValue capitalPunishmentEnabled;
        public final ForgeConfigSpec.BooleanValue guardMayExecute;
        public final ForgeConfigSpec.IntValue executionDelayTicks;
        public final ForgeConfigSpec.BooleanValue requiresExecutionDevice;
        public final ForgeConfigSpec.BooleanValue guardKillingIsCapital;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> lawOverrides;
        public final ForgeConfigSpec.IntValue capitalLawVersion;
        public final ForgeConfigSpec.ConfigValue<List<String>> capitalWhitelist, capitalBlacklist;
        public final ForgeConfigSpec.BooleanValue capitalHeatEnabled;
        public final ForgeConfigSpec.ConfigValue<Integer> capitalHeatThreshold;
        public final ForgeConfigSpec.ConfigValue<String> capitalHeatMode, capitalHeatBasis;
        public final ForgeConfigSpec.BooleanValue npcOffendersEligible;
        public final ForgeConfigSpec.IntValue condemnedEscortTimeoutTicks;
        public final ForgeConfigSpec.IntValue executionSiteSearchRadius;
        public final ForgeConfigSpec.BooleanValue capitalRefusesRansom;
        public final ForgeConfigSpec.BooleanValue capitalRefusesBail;
        public final ForgeConfigSpec.BooleanValue dropPossessionsOnExecution;

        // NPC crime (§9) — skeleton
        public final ForgeConfigSpec.BooleanValue enableNpcCrime;
        public final ForgeConfigSpec.IntValue maxActiveNpcCrimesPerVillage;
        public final ForgeConfigSpec.IntValue minTimeBetweenNpcCrimes;
        public final ForgeConfigSpec.IntValue npcMugHudUpdateIntervalTicks;
        public final ForgeConfigSpec.IntValue npcMugWeaponCheckIntervalTicks;

        // family accomplices and family bail (0.7.0) -- [npccrime.accomplices]. Player-initiated, so
        // deliberately not gated on enableNpcCrime: a recruited relative is the player's crime.
        public final ForgeConfigSpec.BooleanValue enableAccomplices;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> accompliceScope;
        public final ForgeConfigSpec.IntValue accompliceHeartsRequired;
        public final ForgeConfigSpec.IntValue accompliceRecruitCooldownTicks;
        public final ForgeConfigSpec.IntValue lookoutDurationTicks;
        public final ForgeConfigSpec.DoubleValue lookoutWitnessRadiusMultiplier;
        public final ForgeConfigSpec.DoubleValue lookoutWarnRadius;
        public final ForgeConfigSpec.IntValue lookoutWarnCooldownTicks;
        public final ForgeConfigSpec.IntValue distractionDurationTicks;
        public final ForgeConfigSpec.DoubleValue distractionRadius;
        public final ForgeConfigSpec.IntValue escapeHelpDurationTicks;
        public final ForgeConfigSpec.DoubleValue escapeHelpEscapeBonus;
        public final ForgeConfigSpec.BooleanValue implicateOnPrincipalArrest;
        public final ForgeConfigSpec.IntValue accompliceJailTicks;
        public final ForgeConfigSpec.BooleanValue notifyFamilyOnArrest;
        public final ForgeConfigSpec.BooleanValue enableFamilyBail;
        public final ForgeConfigSpec.IntValue bailBase;
        public final ForgeConfigSpec.DoubleValue bailPerThousandTicks;
        public final ForgeConfigSpec.IntValue bailMin;
        public final ForgeConfigSpec.IntValue bailMax;
        public final ForgeConfigSpec.DoubleValue bailRepeatMultiplier;

        // criminal jobs (0.5.1) — read by the job package
        public final ForgeConfigSpec.BooleanValue enableThieves;
        public final ForgeConfigSpec.BooleanValue enableFences;
        public final ForgeConfigSpec.DoubleValue villageThiefChance;
        public final ForgeConfigSpec.DoubleValue villageFenceChance;
        public final ForgeConfigSpec.DoubleValue wildThiefChance;
        public final ForgeConfigSpec.IntValue minVillagePopulationForFence;
        public final ForgeConfigSpec.IntValue criminalAssignmentCooldownDays;
        public final ForgeConfigSpec.IntValue assignmentScanIntervalTicks;
        public final ForgeConfigSpec.BooleanValue presentFenceAsMcaProfession;
        public final ForgeConfigSpec.BooleanValue presentThiefAsMcaProfession;
        public final ForgeConfigSpec.IntValue staleRecordGraceDays;

        // criminalJobs.thief (0.5.1) -- read by the ai/thief package through ThiefPolicy
        public final ForgeConfigSpec.IntValue thiefMugDurationTicks;
        public final ForgeConfigSpec.IntValue thiefMugCooldownTicks;
        public final ForgeConfigSpec.IntValue thiefMugProtectionHearts;
        public final ForgeConfigSpec.IntValue thiefScanIntervalTicks;
        public final ForgeConfigSpec.DoubleValue thiefTargetSearchRadius;
        public final ForgeConfigSpec.DoubleValue thiefGuardAvoidRadius;
        public final ForgeConfigSpec.DoubleValue thiefGuardHardAbortRadius;
        public final ForgeConfigSpec.DoubleValue thiefGuardRiskAbortThreshold;
        public final ForgeConfigSpec.IntValue thiefMinCurrencySteal;
        public final ForgeConfigSpec.IntValue thiefMaxCurrencySteal;
        public final ForgeConfigSpec.BooleanValue thiefStealAllIfBelowMinimum;
        public final ForgeConfigSpec.BooleanValue thiefProtectHotbar;
        public final ForgeConfigSpec.BooleanValue thiefProtectArmor;
        public final ForgeConfigSpec.BooleanValue thiefProtectOffhand;
        public final ForgeConfigSpec.EnumValue<TheftPolicy.ItemTheftMode> thiefItemTheftMode;
        public final ForgeConfigSpec.IntValue thiefStolenGoodsPersistenceDays;
        public final ForgeConfigSpec.IntValue thiefJailTicks;

        // criminalJobs.thief mugging frequency (0.7.0) -- read by mug/npc through MugProtection
        public final ForgeConfigSpec.BooleanValue enableNpcMugging;
        public final ForgeConfigSpec.DoubleValue muggingFrequencyMultiplier;
        public final ForgeConfigSpec.IntValue playerMugProtectionTicks;
        public final ForgeConfigSpec.IntValue respawnMugProtectionTicks;
        public final ForgeConfigSpec.IntValue loginMugProtectionTicks;
        public final ForgeConfigSpec.IntValue releaseMugProtectionTicks;
        public final ForgeConfigSpec.IntValue thiefVictimRepeatCooldownTicks;
        public final ForgeConfigSpec.IntValue maxMuggingsPerPlayerPerDay;
        public final ForgeConfigSpec.IntValue maxActiveThievesPerJurisdiction;

        // contraband (0.7.0) -- read by item/contraband and enforcement/Contraband*
        public final ForgeConfigSpec.BooleanValue enableContraband;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> illegalItems;
        public final ForgeConfigSpec.IntValue contrabandHeat;
        public final ForgeConfigSpec.IntValue contrabandKarma;
        public final ForgeConfigSpec.BooleanValue perItemStackHeat;
        public final ForgeConfigSpec.ConfigValue<String> contrabandDiscoveryMode;
        public final ForgeConfigSpec.DoubleValue contrabandSearchRadius;
        public final ForgeConfigSpec.IntValue contrabandSearchIntervalTicks;
        public final ForgeConfigSpec.IntValue contrabandSearchLosTicksRequired;
        public final ForgeConfigSpec.DoubleValue contrabandSearchChance;
        public final ForgeConfigSpec.BooleanValue contrabandSearchRequiresSuspicion;
        public final ForgeConfigSpec.BooleanValue contrabandIncludeEquipped;
        public final ForgeConfigSpec.BooleanValue contrabandIncludeOffhand;
        public final ForgeConfigSpec.BooleanValue contrabandSearchNestedContainers;
        public final ForgeConfigSpec.IntValue contrabandRechargeTicks;
        public final ForgeConfigSpec.BooleanValue confiscateOnDiscovery;

        // criminalJobs.fence (0.5.1) -- read by economy/fence through FencePolicy
        public final ForgeConfigSpec.DoubleValue fenceMaxKarmaDiscount;
        public final ForgeConfigSpec.DoubleValue fenceMaxHeatMarkup;
        public final ForgeConfigSpec.DoubleValue fenceWantedMarkup;
        public final ForgeConfigSpec.DoubleValue fenceMinimumPriceMultiplier;
        public final ForgeConfigSpec.DoubleValue fenceMaximumPriceMultiplier;
        public final ForgeConfigSpec.DoubleValue fenceBuyPriceRatio;
        public final ForgeConfigSpec.IntValue fenceDefaultBasePrice;
        public final ForgeConfigSpec.IntValue fenceOfferCount;
        public final ForgeConfigSpec.IntValue fenceOfferMaxUses;
        public final ForgeConfigSpec.IntValue fenceRestockIntervalDays;

        // bounty (0.5.1; pursuit & live capture added in 1.0.1) -- read by the bounty package
        public final ForgeConfigSpec.BooleanValue bountyEnabled;
        public final ForgeConfigSpec.IntValue baseBounty;
        public final ForgeConfigSpec.IntValue minBounty;
        public final ForgeConfigSpec.IntValue maxBounty;
        public final ForgeConfigSpec.DoubleValue severityRewardScale;
        public final ForgeConfigSpec.DoubleValue fineRewardShare;
        public final ForgeConfigSpec.IntValue repeatOffenderBonus;
        public final ForgeConfigSpec.BooleanValue payForKills;
        public final ForgeConfigSpec.BooleanValue payForAliveCapture;
        public final ForgeConfigSpec.DoubleValue killMultiplier;
        public final ForgeConfigSpec.DoubleValue aliveCaptureMultiplier;
        public final ForgeConfigSpec.IntValue bountyKarmaReward;
        public final ForgeConfigSpec.BooleanValue redBandBountyEligible;
        public final ForgeConfigSpec.IntValue claimRetentionDays;
        public final ForgeConfigSpec.DoubleValue bountyDeliveryRadius;
        public final ForgeConfigSpec.BooleanValue enableBountyGuards;
        public final ForgeConfigSpec.IntValue bountyGuardsPerParty;
        public final ForgeConfigSpec.IntValue bountyMaxActiveParties;
        public final ForgeConfigSpec.IntValue bountyDispatchIntervalTicks;
        public final ForgeConfigSpec.IntValue bountySearchDurationTicks;
        public final ForgeConfigSpec.IntValue bountyPursuitCooldownTicks;
        public final ForgeConfigSpec.DoubleValue bountyGuardHealth;
        public final ForgeConfigSpec.DoubleValue bountyCaptureHealthFraction;
        public final ForgeConfigSpec.IntValue bountyEscortDurationTicks;
        public final ForgeConfigSpec.IntValue bountyStruggleRequiredInputs;
        public final ForgeConfigSpec.IntValue bountyEscapeGraceTicks;

        // jail (§6, §7)
        public final ForgeConfigSpec.BooleanValue enableFines;
        public final ForgeConfigSpec.BooleanValue enableBail;
        public final ForgeConfigSpec.IntValue maxCaptivityRealMinutes;
        public final ForgeConfigSpec.EnumValue<JailContainmentMode> jailContainmentMode;
        public final ForgeConfigSpec.IntValue maxJailCommandTicks;
        public final ForgeConfigSpec.IntValue jailRadiusDefault;
        public final ForgeConfigSpec.BooleanValue buildHoldingCell;
        public final ForgeConfigSpec.IntValue holdingCellSearchRadius;
        public final ForgeConfigSpec.IntValue holdingCellLifetimeTicks;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> villageWhitelist;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> villageBlacklist;
        public final ForgeConfigSpec.IntValue sentenceBaseTicks;
        public final ForgeConfigSpec.IntValue sentenceTicksPerHeat;
        public final ForgeConfigSpec.IntValue sentenceTicksPerCharge;
        public final ForgeConfigSpec.IntValue repeatSentenceWindowDays;
        public final ForgeConfigSpec.IntValue repeatSentenceCapTicks;
        public final ForgeConfigSpec.IntValue repeatSentenceTicks;
        public final ForgeConfigSpec.IntValue arrestEscortTimeoutTicks;
        public final ForgeConfigSpec.DoubleValue escortTetherBlocks;
        public final ForgeConfigSpec.DoubleValue escortLeashBlocks;
        public final ForgeConfigSpec.DoubleValue escortSpeedPenalty;
        public final ForgeConfigSpec.DoubleValue escortWalkSpeed;
        public final ForgeConfigSpec.IntValue escortNavigationIntervalTicks;
        public final ForgeConfigSpec.IntValue escortStuckScans;
        public final ForgeConfigSpec.BooleanValue restrainedPlayerRestrictions;
        public final ForgeConfigSpec.IntValue arrestRecoveryTicks;
        public final ForgeConfigSpec.IntValue adminReleaseRecoveryTicks;
        public final ForgeConfigSpec.DoubleValue jailAssignedMaxDistance;
        public final ForgeConfigSpec.BooleanValue jailFallbackEnabled;
        public final ForgeConfigSpec.ConfigValue<List<? extends Integer>> jailFallbackPos;
        public final ForgeConfigSpec.ConfigValue<String> jailFallbackDim;

        // fines + surrender (§6)
        public final ForgeConfigSpec.IntValue fineBase;
        public final ForgeConfigSpec.IntValue finePerHeat;
        public final ForgeConfigSpec.IntValue jailableHeatThreshold;
        public final ForgeConfigSpec.DoubleValue blueFineMultiplier;
        public final ForgeConfigSpec.BooleanValue redCanPayFine;
        public final ForgeConfigSpec.IntValue maxCasesPerFinePayment;
        public final ForgeConfigSpec.DoubleValue surrenderNearRadius;
        public final ForgeConfigSpec.IntValue surrenderHeatReduction;
        public final ForgeConfigSpec.IntValue surrenderSentenceReductionPct;

        // protected / responder entities (§9, §15) — validated by /crime validate
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> protectedEntities;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> responderEntities;

        // weapon-in-hand trigger + weapon classification (0.5.0) — read by item.weapon and the interact handler
        public final ForgeConfigSpec.BooleanValue weaponTriggerEnabled;
        public final ForgeConfigSpec.BooleanValue weaponTriggerRequireSneak;
        public final ForgeConfigSpec.BooleanValue weaponTriggerAllowOffHand;
        public final ForgeConfigSpec.BooleanValue requireWeaponForCrimeMenu;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> weaponWhitelist;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> weaponBlacklist;
        public final ForgeConfigSpec.BooleanValue weaponAutoDetect;
        public final ForgeConfigSpec.DoubleValue weaponAutoDetectMinAttackDamage;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> weaponGunKeywords;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> weaponMods;
        public final ForgeConfigSpec.BooleanValue mugRequiresWeapon;

        // ransom (§8.5) — read by the ransom service
        public final ForgeConfigSpec.IntValue ransomCooldownPerVictimTicks;
        public final ForgeConfigSpec.IntValue ransomCooldownPerVillageTicks;
        public final ForgeConfigSpec.IntValue ransomCooldownPerFamilyTicks;
        public final ForgeConfigSpec.IntValue ransomBaseAmount;
        public final ForgeConfigSpec.DoubleValue ransomSpouseMultiplier;
        public final ForgeConfigSpec.DoubleValue ransomParentMultiplier;
        public final ForgeConfigSpec.DoubleValue ransomChildMultiplier;
        public final ForgeConfigSpec.DoubleValue ransomSiblingMultiplier;
        public final ForgeConfigSpec.DoubleValue ransomRelativeMultiplier;
        public final ForgeConfigSpec.DoubleValue ransomVillageMultiplier;
        public final ForgeConfigSpec.BooleanValue enableVillageRansomFallback;
        public final ForgeConfigSpec.BooleanValue enableCloseFriendTier;
        public final ForgeConfigSpec.IntValue ransomDemandTtlTicks;
        public final ForgeConfigSpec.IntValue villageTreasuryInitialBalance;
        public final ForgeConfigSpec.BooleanValue enableNpcKidnapRansom;
        public final ForgeConfigSpec.BooleanValue enableNpcFamilyAutoPay;
        public final ForgeConfigSpec.IntValue npcFamilyRansomResponseTicks;
        public final ForgeConfigSpec.IntValue npcRansomLoyaltyThreshold;
        public final ForgeConfigSpec.IntValue villagerHouseholdSavingsInitial;
        public final ForgeConfigSpec.IntValue villagerHouseholdSavingsMax;
        public final ForgeConfigSpec.IntValue villagerHouseholdSavingsDailyIncome;

        // mugging (§8.6) — read by the mugging service
        public final ForgeConfigSpec.BooleanValue enableMugging;
        public final ForgeConfigSpec.IntValue muggingBaseLoot;
        public final ForgeConfigSpec.BooleanValue enableProfessionDeathDrops;
        public final ForgeConfigSpec.BooleanValue dropVillagerEquipment;
        public final ForgeConfigSpec.BooleanValue dropVillagerTradeStock;
        public final ForgeConfigSpec.IntValue maxTradeDeathDropStacks;
        public final ForgeConfigSpec.IntValue muggingChannelTicks;
        public final ForgeConfigSpec.IntValue muggingAttemptCooldownTicks;
        public final ForgeConfigSpec.IntValue muggingVictimRecoveryTicks;
        public final ForgeConfigSpec.IntValue muggingFearMemoryTicks;
        public final ForgeConfigSpec.IntValue muggingPanicTicks;
        public final ForgeConfigSpec.IntValue muggingActorSuccessCapPerDay;
        public final ForgeConfigSpec.IntValue muggingActorValueCapPerDay;
        public final ForgeConfigSpec.IntValue muggingVillageValueCapPerDay;
        public final ForgeConfigSpec.IntValue muggingPurseCapacity;
        public final ForgeConfigSpec.IntValue muggingPurseInitialMax;
        public final ForgeConfigSpec.IntValue muggingPurseDailyIncome;
        public final ForgeConfigSpec.BooleanValue allowHostileActionsAgainstChildren;
        public final ForgeConfigSpec.BooleanValue allowGameplayCommandFallback;

        // relationship consequences (§10.1, §11.3) — read by RelationshipConsequences
        public final ForgeConfigSpec.IntValue directVictimHeartLoss;
        public final ForgeConfigSpec.IntValue familyHeartLoss;
        public final ForgeConfigSpec.IntValue witnessTrustLoss;
        public final ForgeConfigSpec.IntValue villageRepDrop;
        public final ForgeConfigSpec.IntValue rescueHeartGain;
        public final ForgeConfigSpec.IntValue familyHeartGain;
        public final ForgeConfigSpec.IntValue villageRepRise;
        public final ForgeConfigSpec.IntValue restitutionHeartGain;
        public final ForgeConfigSpec.DoubleValue restitutionFractionOfFine;
        // murder hearts (0.7.7) — read by relationship/NativeHeartPolicy and RelationshipConsequences
        public final ForgeConfigSpec.BooleanValue murderHeartPenalty;
        public final ForgeConfigSpec.BooleanValue murderHeartsRequireWitness;

        // family loyalty (§ relationship.familyLoyalty) — read at witness selection by WitnessChecker
        public final ForgeConfigSpec.BooleanValue enableFamilyLoyalty;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> familyLoyaltyScope;
        public final ForgeConfigSpec.IntValue familyLoyaltyGenerations;
        public final ForgeConfigSpec.DoubleValue loyaltyHeartsWeight;
        public final ForgeConfigSpec.IntValue loyaltyThreshold;
        public final ForgeConfigSpec.IntValue loyaltyTierBonusSpouse;
        public final ForgeConfigSpec.IntValue loyaltyTierBonusImmediate;
        public final ForgeConfigSpec.IntValue loyaltyTierBonusExtended;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> loyalPersonalities;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> lawfulPersonalities;
        public final ForgeConfigSpec.IntValue personalityLoyaltyBonus;
        public final ForgeConfigSpec.IntValue personalityLoyaltyPenalty;
        public final ForgeConfigSpec.IntValue loyaltyMaxCrimeHeat;
        public final ForgeConfigSpec.BooleanValue notifyOnLoyalWitness;

        // ambient messages + chat coloring (§10.3) — read by AmbientMessages / ChatNameColor
        public final ForgeConfigSpec.BooleanValue ambientMessagesEnabled;
        public final ForgeConfigSpec.IntValue ambientMessageThrottleTicks;
        public final ForgeConfigSpec.BooleanValue chatNameColorEnabled;
        public final ForgeConfigSpec.EnumValue<NameColorMode> chatNameColorMode;

        // matching (§12) — skeleton (used when profession gating lands)
        public final ForgeConfigSpec.EnumValue<ProfessionMatchingMode> professionMatchingMode;

        // debug (§12.3)
        public final ForgeConfigSpec.BooleanValue strictJsonValidation;
        public final ForgeConfigSpec.BooleanValue debugLogging;

        // --- integrations (optional companion mods) ---
        public final ForgeConfigSpec.ConfigValue<String> currencyId;
        public final ForgeConfigSpec.ConfigValue<String> currencyItem;
        public final ForgeConfigSpec.BooleanValue locksReforgedFenceTrades;
        public final ForgeConfigSpec.BooleanValue mcaQuestsBounties;
        public final ForgeConfigSpec.BooleanValue enableReputation;
        public final ForgeConfigSpec.BooleanValue mirrorReputationFallback;
        public final ForgeConfigSpec.BooleanValue suppressLocalVillagePenalty;
        public final ForgeConfigSpec.BooleanValue replayPendingOperations;
        public final ForgeConfigSpec.IntValue pumpIntervalTicks;
        public final ForgeConfigSpec.IntValue pumpBudgetPerTick;
        public final ForgeConfigSpec.IntValue maxDeliveryAttempts;
        public final ForgeConfigSpec.IntValue retryBaseDelayTicks;
        public final ForgeConfigSpec.IntValue retryMaxDelayTicks;
        public final ForgeConfigSpec.IntValue dedupeRetentionTicks;
        public final ForgeConfigSpec.ConfigValue<String> fineResolutionStatus;
        public final ForgeConfigSpec.ConfigValue<String> servedResolutionStatus;
        public final ForgeConfigSpec.IntValue reputationSupersedeWindowTicks;

        // --- townstead (optional settlement companion) ---
        // Every switch here is a no-op without Townstead installed. The ones defaulting to false need
        // a Townstead cooperation surface that does not exist yet; they are declared now so an
        // operator can see them reported as unavailable rather than wonder why nothing happened.
        public final ForgeConfigSpec.BooleanValue townsteadEnabled;
        public final ForgeConfigSpec.BooleanValue townsteadRespectIncapacity;
        public final ForgeConfigSpec.BooleanValue townsteadProtectWorkerAssignments;
        public final ForgeConfigSpec.BooleanValue townsteadExcludeWorksitesFromTemporaryCells;
        public final ForgeConfigSpec.BooleanValue townsteadEquipmentProvenance;
        public final ForgeConfigSpec.BooleanValue townsteadPublicReactions;
        public final ForgeConfigSpec.BooleanValue townsteadNeedResponseModifiers;
        public final ForgeConfigSpec.BooleanValue townsteadPropertyLaw;
        public final ForgeConfigSpec.BooleanValue townsteadAutoProtectGeneratedProperty;
        public final ForgeConfigSpec.BooleanValue townsteadServiceRestrictions;
        public final ForgeConfigSpec.BooleanValue townsteadCommunityService;
        public final ForgeConfigSpec.BooleanValue townsteadEconomyProfiles;
        public final ForgeConfigSpec.BooleanValue townsteadAutomaticShiftAssignment;
        public final ForgeConfigSpec.BooleanValue townsteadChronicleConsequences;
        public final ForgeConfigSpec.BooleanValue townsteadPoliticalContext;
        public final ForgeConfigSpec.IntValue townsteadSnapshotCacheTicks;
        public final ForgeConfigSpec.IntValue townsteadActivityLeaseTicks;
        public final ForgeConfigSpec.IntValue townsteadFacilitySearchRadius;

        // MCA Capitals (0.7.8): royal decrees and the read-only Capitals seam.
        public final ForgeConfigSpec.BooleanValue capitalsEnabled;
        public final ForgeConfigSpec.BooleanValue capitalsReadPlayerWarrants;
        public final ForgeConfigSpec.BooleanValue decreesEnabled;
        public final ForgeConfigSpec.BooleanValue externalWarrantsEnabled;
        public final ForgeConfigSpec.IntValue decreesDurationTicks;
        public final ForgeConfigSpec.IntValue decreesCooldownTicks;
        public final ForgeConfigSpec.IntValue decreesMaxOpenPerCapital;
        public final ForgeConfigSpec.IntValue decreesSentenceTicks;
        public final ForgeConfigSpec.IntValue decreesFineAmount;
        public final ForgeConfigSpec.BooleanValue decreesChronicle;
        public final ForgeConfigSpec.BooleanValue decreesChronicleHerald;

        // --- 0.8.0 comprehensive review --------------------------------------------------------------
        public final ForgeConfigSpec.BooleanValue lockTamperingLaw;
        public final ForgeConfigSpec.BooleanValue wildernessTamperingIsCrime;
        public final ForgeConfigSpec.BooleanValue villageOwnsUnownedLocks;
        public final ForgeConfigSpec.DoubleValue deviceLoadRadiusBlocks;
        public final ForgeConfigSpec.IntValue deviceLoadTimeoutTicks;
        public final ForgeConfigSpec.BooleanValue allowUnlawfulDeviceUse;
        public final ForgeConfigSpec.IntValue unlawfulDeviceConfirmTicks;
        public final ForgeConfigSpec.BooleanValue gallowsEnabled;
        public final ForgeConfigSpec.IntValue gallowsWindupTicks;
        public final ForgeConfigSpec.BooleanValue snareEnabled;
        public final ForgeConfigSpec.IntValue holdingCellOfflineRetentionTicks;
        public final ForgeConfigSpec.BooleanValue blueprintPrisonSync;
        public final ForgeConfigSpec.BooleanValue mayorPrisonManagement;
        public final ForgeConfigSpec.BooleanValue kingdomsJustice;
        public final ForgeConfigSpec.BooleanValue depositBail;
        public final ForgeConfigSpec.BooleanValue jailerGrantsBail;
        public final ForgeConfigSpec.DoubleValue bailDepositMultiplier;
        public final ForgeConfigSpec.IntValue bailHearingDays;
        public final ForgeConfigSpec.IntValue bailBreachDays;
        public final ForgeConfigSpec.BooleanValue jailerRounds;
        public final ForgeConfigSpec.IntValue prisonPickProgress;
        public final ForgeConfigSpec.BooleanValue prisonKeys;
        public final ForgeConfigSpec.BooleanValue prisonRepairService;
        public final ForgeConfigSpec.BooleanValue jailerMeals;
        public final ForgeConfigSpec.BooleanValue prisonVisits;
        public final ForgeConfigSpec.BooleanValue casePetitions;
        public final ForgeConfigSpec.BooleanValue fineHelp;
        public final ForgeConfigSpec.IntValue familyFineLimit;
        public final ForgeConfigSpec.BooleanValue autoCommissionVillageJails;
        public final ForgeConfigSpec.IntValue commissionSearchRadius;
        public final ForgeConfigSpec.IntValue permanentCellsPerJail;
        public final ForgeConfigSpec.BooleanValue emergencyTemporaryFallback;
        public final ForgeConfigSpec.BooleanValue npcCrimeTheft;
        public final ForgeConfigSpec.BooleanValue npcCrimeViolence;
        public final ForgeConfigSpec.BooleanValue npcCrimeKidnapping;
        public final ForgeConfigSpec.BooleanValue npcLethalAttacks;
        public final ForgeConfigSpec.BooleanValue npcKidnapPlayers;
        public final ForgeConfigSpec.BooleanValue npcKidnapApplyHeadTape;
        public final ForgeConfigSpec.BooleanValue npcKidnapApplyLegTape;
        public final ForgeConfigSpec.IntValue captiveCallForHelpCooldownTicks;
        public final ForgeConfigSpec.DoubleValue captiveCallForHelpRadius;
        public final ForgeConfigSpec.IntValue npcPlayerCaptivityMaxTicks;
        public final ForgeConfigSpec.IntValue npcVillagerCaptivityMaxTicks;
        public final ForgeConfigSpec.IntValue npcCrimeVictimCooldownTicks;
        public final ForgeConfigSpec.IntValue npcCrimeActorCooldownTicks;
        public final ForgeConfigSpec.IntValue npcCrimeMaxCasualtiesPerDay;
        public final ForgeConfigSpec.IntValue npcCrimeDirectorIntervalTicks;
        public final ForgeConfigSpec.BooleanValue guardServiceEnabled;
        public final ForgeConfigSpec.ConfigValue<String> guardRequiredStanding;
        public final ForgeConfigSpec.BooleanValue guardDutyEndsOnLogout;
        public final ForgeConfigSpec.IntValue guardMaxOpenTasksPerVillage;
        public final ForgeConfigSpec.IntValue guardPatrolCooldownTicks;
        public final ForgeConfigSpec.IntValue guardPatrolWaypoints;
        public final ForgeConfigSpec.IntValue guardRewardPatrol;
        public final ForgeConfigSpec.IntValue guardRewardHandover;
        public final ForgeConfigSpec.IntValue guardRewardRecovery;
        public final ForgeConfigSpec.IntValue guardRewardRescue;
        public final ForgeConfigSpec.IntValue guardRewardInvestigation;
        public final ForgeConfigSpec.IntValue guardTaskExpiryTicks;
        public final ForgeConfigSpec.BooleanValue evidenceEnabled;
        public final ForgeConfigSpec.IntValue evidenceMaxPerCase;
        public final ForgeConfigSpec.IntValue evidenceMaxTotal;
        public final ForgeConfigSpec.IntValue evidenceRetentionDays;
        public final ForgeConfigSpec.BooleanValue exposureAdapter;
        public final ForgeConfigSpec.BooleanValue guideDiscoveryNotice;

        // 0.9.7: Village News & Case Management
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.config.SuspectDisclosurePolicy> newsSuspectDisclosure;
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.config.PublicNameAnonymization> newsPublicNameAnonymization;
        public final ForgeConfigSpec.BooleanValue newsVictimDisclosure;
        public final ForgeConfigSpec.BooleanValue newsShowJailLocation;
        public final ForgeConfigSpec.BooleanValue newsUrgentEscapeBypass;
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.config.PublicRegistryAccess> casesPublicRegistryAccess;
        public final ForgeConfigSpec.IntValue casesInvestigationExpiryDays;
        public final ForgeConfigSpec.IntValue casesArchiveAfterDays;
        public final ForgeConfigSpec.IntValue casesReportRetentionDays;
        public final ForgeConfigSpec.IntValue casesAdminConfirmationSeconds;
        public final ForgeConfigSpec.BooleanValue casesPostSceneNpcGuardArrests;

        Common(ForgeConfigSpec.Builder b) {
            b.push("villageJustice");
            enablePlayerReports = b.comment("Players may report server-recorded robbery evidence to nearby guards.").define("enablePlayerReports", true);
            enableCrimeNews = b.comment("Deliver relevant factual village news through MCA mail; MCA mailing and personal preference still apply.").define("enableCrimeNews", true);
            crimeNewsIntervalDays = b.defineInRange("crimeNewsIntervalDays", 1, 1, 30);
            crimeNewsMaxStories = b.defineInRange("crimeNewsMaxStories", 4, 1, 8);
            thiefDefenseGraceTicks = b.comment(
                    "How long, in ticks, being held up by a thief keeps justifying the victim's force after the",
                    "mugging ends -- a mugger running off with the purse is still the aggressor to the player",
                    "chasing them. Also the window in which, under EVIDENCE_REQUIRED, a robbery the player",
                    "witnessed counts as evidence. 0 ends it with the mugging. Custody ends eligibility",
                    "immediately.")
                    .defineInRange("thiefDefenseGraceTicks", 1200, 0, 240000);
            thiefCombatPolicy = b.comment(
                    "ALL_THIEVES exempts adult canonical Thieves from combat blame, even after release; children,",
                    "guards and restrained prisoners remain protected. This creates neither report evidence nor",
                    "rewards. EVIDENCE_REQUIRED requires recent evidence or a local actionable report. NORMAL_LAW",
                    "gives Thieves no special status. Under every policy the victim of a mugging may fight the",
                    "mugger off; under NORMAL_LAW killing one is still charged as excessive force.")
                    .defineEnum("thiefCombatPolicy", dev.otectus.mcacrime.justice.ThiefCombatPolicy.ALL_THIEVES);
            b.pop();
            b.push("bands");
            karmaBlueThreshold = b.comment("Karma at or above this is the Blue (lawful) band. Must be > redThreshold.")
                    .defineInRange("karmaBlueThreshold", 100, -1_000_000, 1_000_000);
            karmaRedThreshold = b.comment("Karma at or below this is the Red (outlaw) band. Must be < blueThreshold.")
                    .defineInRange("karmaRedThreshold", -100, -1_000_000, 1_000_000);
            wantedHeatThreshold = b.comment(
                    "Heat at or above this makes a player Wanted. Nearby available guards and archers",
                    "pursue and challenge them even without a crime report, including Heat set by commands.")
                    .defineInRange("wantedHeatThreshold", 50, 0, 1_000_000);
            b.pop();

            b.push("karma");
            karmaMin = b.comment("Lower clamp on Karma.")
                    .defineInRange("karmaMin", -1_000_000, -1_000_000_000, 0);
            karmaMax = b.comment("Upper clamp on Karma.")
                    .defineInRange("karmaMax", 1_000_000, 0, 1_000_000_000);
            karmaDecayPerDay = b.comment("Karma normalised toward 0 by this much per online MC day (24000 ticks).")
                    .defineInRange("karmaDecayPerDay", 1, 0, 1_000_000);
            unwitnessedKarmaFactor = b.comment("Fraction of Karma penalty applied for unwitnessed crime (1.0 = full).")
                    .defineInRange("unwitnessedKarmaFactor", 1.0, 0.0, 1.0);
            b.comment("RESERVED, no effect in this release. Nothing in MCA: Crime awards Karma for trading,",
                    "gifts, quests or defending a village; those rewards belong to the mod that owns the",
                    "deed. The only positive Karma sources are decay and bounty.karmaReward.")
                    .push("rewardWeights");
            tradeKarma = b.defineInRange("tradeKarma", 1, -1000, 1000);
            giftKarma = b.defineInRange("giftKarma", 1, -1000, 1000);
            questCompleteKarma = b.defineInRange("questCompleteKarma", 5, -1000, 1000);
            defendVillageKarma = b.defineInRange("defendVillageKarma", 5, -1000, 1000);
            protectVillagerKarma = b.defineInRange("protectVillagerKarma", 10, -1000, 1000);
            failQuestKarma = b.defineInRange("failQuestKarma", -2, -1000, 1000);
            b.pop();
            b.pop();

            b.push("heat");
            heatMax = b.comment("Upper clamp on Heat.")
                    .defineInRange("heatMax", 1_000_000, 0, 1_000_000_000);
            heatDecayPerMinute = b.comment("Heat bled off by this much per online minute (1200 ticks).")
                    .defineInRange("heatDecayPerMinute", 1, 0, 1_000_000);
            requireWitnessForHeat = b.comment("If true, only witnessed crimes generate Heat (spec §3.5).")
                    .define("requireWitnessForHeat", true);
            b.pop();

            b.push("mask");
            maskEnabled = b.comment("Master switch for masks. Off leaves them as ordinary wearables with no legal effect.")
                    .define("maskEnabled", true);
            maskSuppressesHeat = b.comment(
                    "Crimes committed while masked apply 0 Heat. Karma still applies immediately: what a",
                    "player did is not in question, only whether anybody can say who did it.")
                    .define("maskSuppressesHeat", true);
            maskDefersHeat = b.comment(
                    "Suppressed Heat is parked against the player and lands all at once if a witness sees",
                    "the mask come off (or at jail intake). Off voids it instead.")
                    .define("maskDefersHeat", true);
            maskHidesIdentityFromWitnesses = b.comment(
                    "Masked crimes write no identity-attributed villager observation or victim memory, and",
                    "no responder files one on the spot. Only that attribution is hidden: the victim and",
                    "any bystanders still react in real time to the figure in front of them.")
                    .define("maskHidesIdentityFromWitnesses", true);
            maskedPursuitTicks = b.comment(
                    "How long a responder who witnessed a masked crime keeps hunting the figure they saw,",
                    "in online ticks. 0 disables masked pursuit entirely.")
                    .defineInRange("maskedPursuitTicks", 1200, 0, 432_000);
            maskedOffenderLethalForce = b.comment(
                    "Whether masked pursuit on its own authorises lethal force, or only subdual.")
                    .define("maskedOffenderLethalForce", false);
            maskSuppressesRedBandTargeting = b.comment(
                    "While masked, the Red-band legal-target term does not apply. Closes the hole where a",
                    "masked offender's Karma turns them Red and makes them a lawful target anyway.",
                    "Being Wanted is never suppressed this way.")
                    .define("maskSuppressesRedBandTargeting", false);
            guardsChallengeMaskWearers = b.comment(
                    "Guards challenge anyone they see wearing a mask, with no crime behind it. A challenge",
                    "only -- the guard walks over and asks; it never authorises force on its own.")
                    .define("guardsChallengeMaskWearers", false);
            maskedHeatExpiryTicks = b.comment(
                    "Deferred Heat older than this many online ticks is dropped. 0 means it never lapses.")
                    .defineInRange("maskedHeatExpiryTicks", 0, 0, 1_000_000_000);
            maskRemovalWitnessRadius = b.comment(
                    "Block radius of the witness scan run when a mask comes off. 0 means an unmask is",
                    "never seen, which leaves deferred Heat parked indefinitely.")
                    .defineInRange("maskRemovalWitnessRadius", 12.0, 0.0, 64.0);
            maskDurabilityEnabled = b.comment("Off makes masks take no damage from wear.")
                    .define("maskDurabilityEnabled", true);
            b.pop();

            b.comment("The Mask Station (0.7.2 §6). Server-authoritative: the client previews a style,",
                            "the server decides whether it is one it offers and whether it was paid for.")
                    .push("maskStation");
            enableMaskStationCrafting = b.comment(
                    "Master switch for station crafting. Off closes any open station menu at the next",
                    "tick and hands the inputs back; the block, its recipes and its worksite claim are",
                    "untouched.")
                    .define("enableMaskStationCrafting", true);
            enableMaskRestyling = b.comment(
                    "Whether a mask can be remade as another style of the same family. Off hides every",
                    "restyle recipe from the catalogue; ordinary crafting is unaffected.")
                    .define("enableMaskRestyling", true);
            b.pop();

            b.comment("Sand Bottles (0.7.2 §13): a thrown disruption tool, not a weapon. Nothing here",
                            "can make sand deal damage, break blocks or erase what a witness already saw.")
                    .push("sandBottle");
            enableSandBottles = b.comment(
                    "Master switch. Off stops new throws immediately; a bottle already in flight stops",
                    "applying anything and discards itself, ammunition already spent is not refunded, and",
                    "an effect already running finishes normally.")
                    .define("enableSandBottles", true);
            sandCooldownTicks = b.comment(
                    "Ticks between throws, shared across every Sand Bottle stack and both hands.")
                    .defineInRange("sandCooldownTicks", SAND_DEFAULT_COOLDOWN, 0, 1200);
            sandDirectDurationTicks = b.comment(
                    "How long a directly struck target is blinded, in ticks.")
                    .defineInRange("sandDirectDurationTicks", SAND_DEFAULT_DIRECT, 1, 200);
            sandSplashDurationTicks = b.comment(
                    "The most a splash victim at the centre of the burst is blinded for, falling off",
                    "linearly to nothing at the rim. Should not exceed sandDirectDurationTicks.")
                    .defineInRange("sandSplashDurationTicks", SAND_DEFAULT_SPLASH, 0, 200);
            sandRadius = b.comment("Splash radius in blocks. 0 leaves only the directly struck target.")
                    .defineInRange("sandRadius", SAND_DEFAULT_RADIUS, 0.0, 4.0);
            sandRecoveryTicks = b.comment(
                    "After the effect ends or is cured, how long sand cannot take hold on that target",
                    "again -- from any thrower, which is what stops two players alternating bottles.")
                    .defineInRange("sandRecoveryTicks", SAND_DEFAULT_RECOVERY, 1, 1200);
            sandAffectsPlayers = b.comment(
                    "Whether sand can blind other players. The server's own PvP setting and team",
                    "friendly-fire rules are still obeyed when this is on; it can only ever subtract.",
                    "Catching yourself in your own splash is never PvP and always possible.")
                    .define("sandAffectsPlayers", false);
            b.pop();

            b.push("detection");
            enableCrimeDetection = b.comment("Master switch for crime detection (harm/kill of protected NPCs).")
                    .define("enableCrimeDetection", true);
            witnessRadius = b.comment("Block radius in which an MCA villager/guard with line of sight witnesses a crime.")
                    .defineInRange("witnessRadius", 12, 1, 64);
            communitySearchRadius = b.comment(
                    "How far (blocks) beyond a village's border a victim with NO home village is still",
                    "charged to that village. A bridged Guard Villagers guard's hidden MCA stand-in has no",
                    "residency; without this a crime against it named no community and MCA: Reputation",
                    "refused it. 0 restores the old home-village-only rule.")
                    .defineInRange("communitySearchRadius", 64, 0, 256);
            harmCooldownTicks = b.comment(
                    "Minimum ticks between counted harm crimes against the same victim by the same player",
                    "(anti-spam so a melee flurry is one crime, not many; 0 = every hit counts).")
                    .defineInRange("harmCooldownTicks", 20, 0, 6000);
            maxStoredWitnesses = b.comment(
                    "How many witness identities a single crime record keeps. The nearest ones are kept and",
                    "the true crowd size is still recorded, so a riot outside a busy village does not write an",
                    "unbounded list into the save file.")
                    .defineInRange("maxStoredWitnesses", 8, 1, 64);
            b.comment(
                    "Observations record who saw a crime, in what role, and how sure they are -- the thing a",
                    "bare witness count cannot express. Three radii, because seeing and hearing are not the",
                    "same act and neither is walking to a guard afterwards.")
                    .push("observations");
            enableObservations = b.comment(
                    "Record identity-carrying observations. Off falls back to the count-only witness scan,",
                    "which means no reports, no reaction triggers, and guards that only know what Heat says.")
                    .define("enableObservations", true);
            hearingWitnessRadius = b.comment(
                    "DEPRECATED, no effect. Since 0.6.0 how far a crime carries is each crime type's own",
                    "soundRadius (crime datapack), scaled by crimeAwareness.auditoryWitnessRadiusMultiplier.",
                    "Kept only so an existing file still parses.")
                    .defineInRange("hearingWitnessRadius", 16, 0, 64);
            reportRadius = b.comment("How far a witness will search for a guard or authority to report to.")
                    .defineInRange("reportRadius", 24, 1, 128);
            observationStatuteTicks = b.comment(
                    "How long an undelivered observation stays reportable. Past this it is marked expired",
                    "rather than deleted -- 'they saw it and never told anyone in time' is a different fact",
                    "from 'nobody saw it', and dialogue needs the difference.")
                    .defineInRange("observationStatuteTicks", 168_000, 1200, 10_000_000);
            reportConfidenceThreshold = b.comment(
                    "Report confidence at or above which an arrest is justified. Below it a guard",
                    "investigates instead, which is what a heard-but-unseen crime should produce.")
                    .defineInRange("reportConfidenceThreshold", 0.6, 0.0, 1.0);
            b.pop();
            b.comment(
                    "Minor friendly fire. One light, accidental-looking hit on a protected villager is",
                    "forgiven with a warning instead of becoming an assault. It is never lethal, never a",
                    "pet's or a mugging's, never against somebody who already remembers you, and only once",
                    "per attacker and victim inside the window: every later hit in the window is charged",
                    "normally, so repeated taps gain nothing. The grace ledger is kept in memory; a server",
                    "restart clears it, relogging does not.")
                    .push("minorHarm");
            enableMinorHarmForgiveness = b.comment("Forgive one minor hit per attacker and victim per window.")
                    .define("enableMinorHarmForgiveness", true);
            minorHarmMaxDamage = b.comment(
                    "Largest final damage (after armour and every other modifier) that can be forgiven.",
                    "2.0 is one heart, which covers an unarmed punch. 0 forgives nothing.")
                    .defineInRange("minorHarmMaxDamage", 2.0, 0.0, 10.0);
            minorHarmWindowTicks = b.comment(
                    "How long one forgiven hit protects nobody from the next. Any further hit by the same",
                    "attacker on the same victim inside this window is charged as normal.",
                    "Must not be shorter than detection.harmCooldownTicks.")
                    .defineInRange("minorHarmWindowTicks", 6000, 200, 72000);
            minorHarmMaxVictimsPerWindow = b.comment(
                    "How many different victims one attacker can be forgiven for inside the window,",
                    "so walking down a street tapping everybody is still assault.")
                    .defineInRange("minorHarmMaxVictimsPerWindow", 3, 1, 16);
            b.pop();
            b.pop();

            b.comment(
                    "Villagers with an active reaction are driven by a bounded server-side controller. Only",
                    "villagers actually reacting are ticked -- there is no per-tick scan of every villager in",
                    "the world, and a villager with no reaction is left entirely to MCA's own AI.")
                    .push("reactions");
            enableVillagerReactions = b.comment("Master switch for the reaction state machine.")
                    .define("enableVillagerReactions", true);
            reactionTickIntervalTicks = b.comment("Ticks between state evaluations for an active reaction.")
                    .defineInRange("reactionTickIntervalTicks", 5, 1, 100);
            reactionNavigationIntervalTicks = b.comment(
                    "Ticks between path reissues. Reissuing every tick fights MCA's own sensors and produces",
                    "visible jitter, so navigation is deliberately slower than state evaluation.")
                    .defineInRange("reactionNavigationIntervalTicks", 10, 1, 200);
            maxActiveReactions = b.comment(
                    "Hard ceiling on simultaneously reacting villagers. Past it, new reactions are refused",
                    "rather than queued: a village-wide panic must not become unbounded tick work.")
                    .defineInRange("maxActiveReactions", 64, 1, 512);
            reactionThreatenedTicks = b.defineInRange("reactionThreatenedTicks", 60, 0, 12000);
            reactionFleeTicks = b.defineInRange("reactionFleeTicks", 200, 0, 12000);
            reactionSeekHelpTicks = b.defineInRange("reactionSeekHelpTicks", 400, 0, 24000);
            reactionHideTicks = b.defineInRange("reactionHideTicks", 600, 0, 24000);
            reactionRecoveryTicks = b.comment(
                    "How long a villager keeps refusing or altering interaction with the offender after the"
                            + " reaction itself ends. Memory outlives this; only the behaviour stops.")
                    .defineInRange("reactionRecoveryTicks", 1200, 0, 72000);
            safeDestinationSamples = b.comment(
                    "How many candidate destinations a fleeing villager scores. Bounded sampling, never an"
                            + " unbounded POI search on the server thread.")
                    .defineInRange("safeDestinationSamples", 8, 1, 32);
            civilianCrimeReactionSpeedMultiplier = b.comment(
                    "Movement speed of an unarmed villager while this mod is steering them, as a fraction of",
                    "normal. A frightened farmer who runs at trading speed reads as a bug. Applied as a",
                    "transient attribute modifier and removed on every exit path, so it can never persist.")
                    .defineInRange("civilianCrimeReactionSpeedMultiplier", 0.65, 0.10, 1.00);
            freezeComplyingVictims = b.comment(
                    "Whether an unarmed villager holds still while a coercive action (a mugging, a capture)",
                    "is actually running against them. It takes a live session naming that villager -- being",
                    "near an armed player never freezes anybody. Off makes them run instead.")
                    .define("freezeComplyingVictims", true);
            armedVillagersCanResist = b.comment(
                    "Whether guards, archers, weapon-holders and tagged combatants fight back instead of",
                    "complying. Off means even a guard can be mugged, which is a legitimate but very",
                    "different game.")
                    .define("armedVillagersCanResist", true);
            complianceResistThreshold = b.comment(
                    "Bravery at or above which an unthreatened villager fights rather than runs.")
                    .defineInRange("complianceResistThreshold", 0.6, 0.0, 1.0);
            complianceHelpThreshold = b.comment(
                    "Score at or above which a villager goes and fetches a responder rather than running,",
                    "when there is one to fetch.")
                    .defineInRange("complianceHelpThreshold", 0.5, 0.0, 1.0);
            b.pop();

            b.push("crimeAwareness");
            enableWitnessSystem = b.define("enableWitnessSystem", true);
            visualWitnessRadiusMultiplier = b.defineInRange("visualWitnessRadiusMultiplier", 1.0, 0.0, 2.0);
            auditoryWitnessRadiusMultiplier = b.defineInRange("auditoryWitnessRadiusMultiplier", 1.0, 0.0, 2.0);
            enableWitnessGossip = b.comment("Allow a direct witness to inform one nearby relative after a delay.")
                    .define("enableWitnessGossip", true);
            b.pop();
            b.push("intimidation");
            enableDynamicCompliance = b.define("enableDynamicCompliance", true);
            enablePanic = b.define("enablePanic", true);
            enableStalling = b.define("enableStalling", true);
            enablePleading = b.define("enablePleading", true);
            threatReevaluationTicks = b.defineInRange("threatReevaluationTicks", 10, 5, 100);
            meleeThreatRange = b.defineInRange("meleeThreatRange", 6.0, 1.0, 12.0);
            rangedThreatRange = b.defineInRange("rangedThreatRange", 24.0, 4.0, 64.0);
            b.pop();
            b.push("victimMemory");
            enableVictimMemory = b.define("enableVictimMemory", true);
            enableFamilyMemory = b.define("enableFamilyMemory", true);
            enableMemoryRestitution = b.define("enableRestitution", true);
            enableApologies = b.define("enableApologies", true);
            memoryDecayMultiplier = b.defineInRange("memoryDecayMultiplier", 1.0, 0.0, 10.0);
            maximumMemoriesPerVillager = b.defineInRange("maximumMemoriesPerVillager", 24, 1, 64);
            apologyCooldownTicks = b.defineInRange("apologyCooldownTicks", 24000, 1200, 168000);
            emptyHandApologyMode = b.comment(
                    "How the empty-hand apology gesture behaves. CONTEXTUAL_DIRECT: right-clicking a villager",
                    "you wronged while not sneaking, with an empty main hand and no weapon in the off hand,",
                    "apologizes directly. MENU_ONLY: only the Crime menu, its keybind and the screen button",
                    "offer the apology. Neither mode changes settling time, cooldowns or how much is repaired.")
                    .defineEnum("emptyHandApologyMode",
                            dev.otectus.mcacrime.memory.ApologyInteractionPolicy.Mode.CONTEXTUAL_DIRECT);
            b.pop();

            b.comment("Data-driven villager lines. The server picks the line; the client renders the key.")
                    .push("dialogue");
            enableDialogue = b.define("enableDialogue", true);
            dialogueCooldownTicks = b.comment("Minimum ticks between spoken lines from one villager to one player.")
                    .defineInRange("dialogueCooldownTicks", 40, 0, 12000);
            speechRadius = b.comment(
                    "How far (blocks) a villager's spoken line carries. A player in another dimension or",
                    "farther away than this hears nothing, so a villager whose chunk another player keeps",
                    "loaded cannot speak to somebody across the map. Refusals obey it too.")
                    .defineInRange("speechRadius", 16.0, 4.0, 64.0);
            dialogueMessageFormat = b.comment(
                    "How a spoken line is laid out in chat. %1$s is the villager's name, %2$s the line.",
                    "Defaults to MCA's \"%1$s: %2$s\" style;",
                    "a template missing either placeholder falls back to \"%1$s: %2$s\".")
                    .define("dialogueMessageFormat", "%1$s: %2$s");
            dialogueNameColor = b.comment(
                    "Hex colour (#RRGGBB) for the villager's name in spoken lines, or empty for MCA's default plain white.",
                    "An unparseable value leaves the name uncoloured.")
                    .define("dialogueNameColor", "");
            dialogueNameBold = b.comment("Whether the villager's name in spoken lines is bold (false matches MCA).")
                    .define("dialogueNameBold", false);
            b.pop();

            b.comment("RESERVED, no effect in this release. These cap the reward sources in",
                    "karma.rewardWeights, none of which exists yet, so there is nothing to cap.")
                    .push("antifarm");
            perVillagerDailyKarmaCap = b.defineInRange("perVillagerDailyKarmaCap", 20, 0, 1_000_000);
            perVillageDailyKarmaCap = b.defineInRange("perVillageDailyKarmaCap", 50, 0, 1_000_000);
            perPlayerDailyKarmaCap = b.defineInRange("perPlayerDailyKarmaCap", 100, 0, 1_000_000);
            diminishingReturnsFactor = b.defineInRange("diminishingReturnsFactor", 0.5, 0.0, 1.0);
            b.pop();

            b.push("enforcement");
            pvpCountsAsCrime = b.define("pvpCountsAsCrime", false);
            raidGrace = b.comment("Forgive one nonlethal indirect explosion against a protected non-player, non-responder per combat encounter during an active raid. Direct/repeated attacks and killing remain crimes.")
                    .define("raidGrace", true);
            redIsLegalTarget = b.comment(
                    "Whether being an Outlaw (Red band) is grounds for the law itself: guards pursue a Red",
                    "player with no Wanted status, and force against them is lawful. Whether another player",
                    "may fight one without a charge is outlawCombatLegal's question, not this one.")
                    .define("redIsLegalTarget", false);
            allowKillingRed = b.comment(
                    "Whether lethal force is lawful against a player who is a legal target only because",
                    "redIsLegalTarget makes Red one. outlawCombatLegal, when on, already makes killing an",
                    "outlaw uncharged; Wanted, an escape or holding a captive justify it either way.")
                    .define("allowKillingRed", false);
            outlawCombatLegal = b.comment(
                    "Attacking or killing an outlaw is never a crime: a Red-band player, or an adult MCA",
                    "Outlaw villager who is not restrained or held. No Wanted status or bounty is needed,",
                    "and no charge, Heat, Karma, memory, heart loss or guard response follows the fight.",
                    "A player victim is only ever a crime with pvpCountsAsCrime on. This does not make guards",
                    "hunt Red players (redIsLegalTarget) and never makes anybody bounty-eligible",
                    "(bounty.redBandEligible). maskSuppressesRedBandTargeting hides a masked Red player from",
                    "it too. Off restores redIsLegalTarget and allowKillingRed as the only Red-band rules.")
                    .define("outlawCombatLegal", true);
            globalCrimePropagation = b.comment("If true, a crime in one village sours every village.")
                    .define("globalCrimePropagation", false);
            guardAggroRadius = b.comment("How far (blocks) a guard is made to pursue a Legal-Target player.")
                    .defineInRange("guardAggroRadius", 16.0, 1.0, 128.0);
            guardScanIntervalTicks = b.comment("Server ticks between guard-pursuit scans (also the re-apply cadence).")
                    .defineInRange("guardScanIntervalTicks", 10, 1, 200);
            enableVillagerFlee = b.comment("Make villagers flee Red players.")
                    .define("enableVillagerFlee", true);
            villagerFleeRadius = b.comment("How close (blocks) a Red player must be for villagers to flee.")
                    .defineInRange("villagerFleeRadius", 10.0, 1.0, 64.0);
            enableGuardChallenge = b.comment(
                    "Guards and archers challenge Wanted players or reported suspects before attacking.",
                    "They state the reason and open a window to surrender, pay, or refuse.",
                    "Off returns guards to attacking a Wanted player",
                    "on sight, which is the behaviour this replaces.")
                    .define("enableGuardChallenge", true);
            guardChallengeWindowTicks = b.comment(
                    "How long a challenged player has to answer. No answer is a refusal, not a pardon.",
                    "At least 300 ticks (15 seconds), starting when the menu is displayed; delivery grace is bounded.")
                    .defineInRange("guardChallengeWindowTicks", 300, 300, 12000);
            guardChallengeRadius = b.comment("How close a guard must be to issue or keep a challenge.")
                    .defineInRange("guardChallengeRadius", 6.0, 1.0, 32.0);
            resistingArrestTicks = b.comment(
                    "How long refusing a guard's challenge keeps you a lawful target, in online ticks.",
                    "This is what makes refusal a decision rather than a message: for the duration,",
                    "guards may use force whether or not your Heat would otherwise justify it.")
                    .defineInRange("resistingArrestTicks", 2400, 20, 1_728_000);

            b.push("guards");
            manageGuardPopulation = b.comment(
                    "Keep villages topped up to guardPopulationRatio by converting eligible adult",
                    "villagers to the guard profession.",
                    "",
                    "OFF BY DEFAULT, and read this before turning it on: MCA Reborn already does this. Its",
                    "own guardSpawnFraction defaults to 0.175, which is higher than the 0.10 default here,",
                    "so with both systems running MCA reaches its target first and this pass finds nothing",
                    "to do. Enable this only if you have turned the MCA fraction down, or want a floor that",
                    "MCA does not provide. Whichever target is higher wins; the two do not add up.",
                    "",
                    "This pass only ever adds guards. It never converts a guard back into a villager, so a",
                    "village whose population dips cannot lose the guards it already has.")
                    .define("manageGuardPopulation", false);
            guardPopulationRatio = b.comment(
                    "Fraction of a village's eligible villagers that should be guards. 0.10 = 10%.",
                    "The target is ceil(population x ratio), floored at guardPopulationMinimum, so 10",
                    "villagers ask for 1 guard, 20 ask for 2, and 50 ask for 5.")
                    .defineInRange("guardPopulationRatio", 0.10, 0.0, 1.0);
            guardPopulationMinimum = b.comment(
                    "Fewest guards a village with any population at all should have. An empty village is",
                    "still left alone -- the minimum is a floor, not a way to conjure a guard from nobody.")
                    .defineInRange("guardPopulationMinimum", 1, 0, 64);
            guardPopulationMaxPerPass = b.comment(
                    "How many villagers may be converted in a single pass. Kept at one so a village grows",
                    "its guard force gradually rather than a third of the population changing clothes at once.")
                    .defineInRange("guardPopulationMaxPerPass", 1, 1, 16);
            guardPopulationScanIntervalTicks = b.comment(
                    "Game ticks between population passes. One village in one dimension is examined per",
                    "pass, and only dimensions with players in them are considered at all.")
                    .defineInRange("guardPopulationScanIntervalTicks", 1200, 200, 72_000);
            guardPopulationCooldownTicks = b.comment(
                    "Game ticks before the same village is examined again. This is what stops a population",
                    "wobbling by one from causing repeated re-evaluation; it should be comfortably longer",
                    "than guardPopulationScanIntervalTicks.")
                    .defineInRange("guardPopulationCooldownTicks", 6000, 1200, 1_728_000);
            guardThiefResponseRadius = b.comment(
                    "How far a guard will notice a mugging in progress. Line of sight is required as",
                    "well, so this is the range at which a guard who can already see the threat reacts",
                    "to it -- not a radius within which guards become psychic. Keep it no larger than",
                    "guardAggroRadius: the chase that follows ends as soon as the thief is further away",
                    "than that, so a guard who notices from beyond it gives up on the next tick.")
                    .defineInRange("guardThiefResponseRadius", 16.0, 4.0, 64.0);
            guardThiefPursuitTimeoutTicks = b.comment(
                    "How long a guard chases a thief before giving up. The chase also ends when the",
                    "thief gets further away than guardAggroRadius.")
                    .defineInRange("guardThiefPursuitTimeoutTicks", 600, 40, 24_000);
            guardsUseForceOnArmedThieves = b.comment(
                    "An armed thief is fought rather than merely chased. Off makes every arrest a",
                    "non-lethal capture, which is safer for the thief and slower for the guard.")
                    .define("guardsUseForceOnArmedThieves", true);
            returnStolenGoodsOnArrest = b.comment(
                    "A guard hands back what the thief took, to any victim standing nearby. Off leaves",
                    "killing the prisoner as the only way to recover property, which is exactly the",
                    "incentive this exists to remove.")
                    .define("returnStolenGoodsOnArrest", true);
            stolenGoodsReturnRadius = b.comment(
                    "How close a victim must be to the arrest to be handed their property back. Owners",
                    "further away keep their claim: the ledger entry is untouched.")
                    .defineInRange("stolenGoodsReturnRadius", 16.0, 1.0, 64.0);
            npcEscortOrphanTicks = b.comment(
                    "How long a restrained thief waits for a replacement escort after its guard dies or",
                    "wanders off, before being jailed where it stands. This is the backstop against a",
                    "cuffed villager standing in a field forever.")
                    .defineInRange("npcEscortOrphanTicks", 1200, 100, 24_000);
            b.pop();

            b.pop();

            b.push("kidnapping");
            enableKidnappingNpc = b.define("enableKidnappingNpc", true);
            enableKidnappingPlayer = b.define("enableKidnappingPlayer", true);
            npcCaptiveVirtualizeWhenUnloaded = b.comment("If true, an NPC captive in an unloaded chunk is virtually contained instead of force-loading the chunk.")
                    .define("npcCaptiveVirtualizeWhenUnloaded", true);
            maxUnlawfulCaptivesPerCaptor = b.comment("Maximum simultaneous unlawful captives owned by one captor.")
                    .defineInRange("maxUnlawfulCaptivesPerCaptor", 1, 1, 16);
            captorDisconnectGraceTicks = b.comment("Player captive release grace after their captor disconnects.")
                    .defineInRange("captorDisconnectGraceTicks", 1200, 0, 72000);
            enableRescue = b.comment(
                    "Let a third party free somebody else's captive. This is the counterplay to kidnapping:",
                    "with it off, only the captor or the captive can ever end a captivity.")
                    .define("enableRescue", true);
            rescueChannelTicks = b.comment("Channel duration to cut or unlock another player's captive free.")
                    .defineInRange("rescueChannelTicks", 40, 0, 6000);
            b.pop();

            b.push("restraints");
            preset = b.comment(
                    "Which tuning this server wants for the physical restraint system (0.7.5 M7.2).",
                    "CUFFED_PARITY is the shipped behaviour: immediate application, no vulnerability",
                    "requirement, and upstream's destructive lock picking. BALANCED_VILLAGE adds an",
                    "application duration, vulnerability requirements, stricter player-capture",
                    "permissions and non-destructive picking.",
                    "One deliberate exception: lockpicking.destructiveOutcome ships false while",
                    "CUFFED_PARITY holds true, so the shipped defaults are this preset apart from that",
                    "one key. Selecting CUFFED_PARITY explicitly -- that is, switching back to it from",
                    "BALANCED_VILLAGE -- turns destructive picking on, which is what asking for parity",
                    "means. A file that has never recorded a preset is left alone.",
                    "A preset is never imposed silently. Nothing is rewritten while this matches",
                    "appliedPreset below; changing it rewrites exactly the keys the preset owns, once,",
                    "and every change is named in the log. Editing one of those keys afterwards is",
                    "respected -- the preset is not re-applied until this value changes again.")
                    .defineEnum("preset", RestraintPreset.CUFFED_PARITY);
            appliedPreset = b.comment(
                    "The preset this config was last written from. Managed automatically; it exists so a",
                    "preset is applied once rather than overwriting an operator's own edits at every load.")
                    .define("appliedPreset", RestraintPreset.CUFFED_PARITY.name());
            maxConcurrentSessions = b.comment(
                    "How many restraint, lockpicking and frisking sessions the server will run at once.",
                    "A refusal, never an eviction: at the cap a new session is declined rather than",
                    "cancelling somebody else's work, because evicting would make a busy server a way to",
                    "interrupt other players.")
                    .defineInRange("maxConcurrentSessions", 64, 1, 4096);
            sessionTimeoutTicks = b.comment(
                    "How long a session may go without input before the server drops it. Sessions are never",
                    "saved, so this only bounds a session whose owner walked away in the same sitting.")
                    .defineInRange("sessionTimeoutTicks", 200, 20, 24000);

            b.push("definitions");
            durabilityHandcuffs = b.comment(
                    "Struggle work a pair of handcuffs withstands, in accepted struggle inputs. This is",
                    "the restraint's durability, not the item's: it lives on the worn instance, so two",
                    "prisoners never share one counter.")
                    .defineInRange("durabilityHandcuffs", 40, 1, 4096);
            durabilityShackles = b.defineInRange("durabilityShackles", 15, 1, 4096);
            durabilityDuckTapeArms = b.comment(
                    "Arm and leg tape are configured independently. The source reads its arm setting for",
                    "both, which makes the leg key look configurable and do nothing.")
                    .defineInRange("durabilityDuckTapeArms", 5, 1, 4096);
            durabilityDuckTapeLegs = b.defineInRange("durabilityDuckTapeLegs", 5, 1, 4096);
            durabilityDuckTapeHead = b.defineInRange("durabilityDuckTapeHead", 5, 1, 4096);
            durabilityBundleHood = b.defineInRange("durabilityBundleHood", 5, 1, 4096);
            headTapeMufflesTextChat = b.comment(
                    "Whether a gag (head tape) also muffles typed chat: the message is still sent, but its",
                    "words arrive as 'mmph'. Off by default: a gag is about voice, and taking away a",
                    "player's ability to say 'let me out' is a moderation problem, not a mechanic. Turn it",
                    "on only with a server that wants it.")
                    .define("headTapeMufflesTextChat", false);
            b.pop();

            b.push("application");
            allowSelfApplication = b.comment(
                    "Whether a subject may put a restraint on themselves. A self-applied restraint is never",
                    "a kidnapping and files no case.")
                    .define("allowSelfApplication", true);
            applicationChannelTicks = b.comment(
                    "How long applying a restraint to somebody else takes, in ticks. 0 applies instantly,",
                    "which is the shipped parity behaviour and the replacement for the retired",
                    "kidnapping.captureChannelTicks. The BALANCED_VILLAGE preset sets 60 instead.")
                    .defineInRange("channelTicks", 0, 0, 6000);
            applicationMaxRangeBlocks = b.comment("How far away a subject may be when a restraint is applied.")
                    .defineInRange("maxRangeBlocks", 4.0, 0.5, 64.0);
            applicationRequireLineOfSight = b.define("requireLineOfSight", true);
            lowHealthFraction = b.comment(
                    "What counts as 'low health' for the low_health vulnerability gate, as a fraction of",
                    "the subject's maximum health. Only consulted when that gate is listed below; it",
                    "replaces the retired kidnapping.captureLowHealthFraction.")
                    .defineInRange("lowHealthFraction", 0.35, 0.0, 1.0);
            vulnerabilityGates = b.comment(
                    "Conditions a subject must meet before a restraint can be applied to them. Empty is the",
                    "parity preset: the source gates nothing. Known gates: low_health, sleeping, unconscious,",
                    "already_restrained, surrendered, detained.")
                    .defineList("vulnerabilityGates", List.of(), o -> o instanceof String);
            b.pop();

            b.push("escape");
            escapeMinWorkIntervalTicks = b.comment(
                    "Minimum ticks between two accepted struggle inputs. The floor a hold-to-struggle",
                    "accessibility binding hits, so an auto-clicker gains nothing over a human.")
                    .defineInRange("minWorkIntervalTicks", 4, 1, 200);
            escapeMaxInputsPerSecond = b.comment(
                    "Per-player ceiling on struggle packets the server will consider in one second.",
                    "Counts refused inputs too, so a client that spams the key costs the server a",
                    "bounded amount of work. Keep it at or below 20 / escapeMinWorkIntervalTicks, since",
                    "anything above that can never be reached.")
                    .defineInRange("maxInputsPerSecond", 5, 1, 100);
            escapeReturnsWornItem = b.comment(
                    "Whether removing a restraint gives its item back. Only gear somebody actually supplied",
                    "is ever returned; system-issued gear returns nothing whatever this says.")
                    .define("returnsWornItem", true);
            dropItemWhenBroken = b.comment(
                    "Whether a restraint that was struggled to pieces still drops its item. Off: gear that",
                    "somebody broke out of is broken, and dropping it would make struggling free the",
                    "cheapest way to keep a spare pair of cuffs.")
                    .define("dropItemWhenBroken", false);
            b.pop();
            b.pop();

            b.comment("Physical locks: padlocks, cell doors, safes, keys and key rings (0.7.5 §3.7).",
                            "These are physical access control and nothing else: a key is not a warrant, and",
                            "having one proves no ownership to the legal system.")
                    .push("locks");
            maxKeysPerRing = b.comment(
                    "How many keys one key ring holds. Lowering this never erases keys from a ring that",
                    "is already fuller than the new limit -- it only refuses further additions until the",
                    "ring is back within it.")
                    .defineInRange("maxKeysPerRing", 16, 1, 64);
            foreignLockPolicy = b.comment(
                    "What to do when another lock mod already owns the target: REFUSE or IGNORE.",
                    "REFUSE is the default and declines to be the second lock on one block. Two",
                    "independent access checks on one chest is how a player gets locked out of their own",
                    "container by whichever mod answered last.")
                    .define("foreignLockPolicy", "REFUSE");
            lockTamperingLaw = b.comment(
                    "Whether picking somebody else's lock without authority is the lock_tampering crime (0.8.0",
                    "review D2). One incident per picking session, judged when it ends: real progress on a lock",
                    "that held is an attempt, an opened lock a bypass, a broken one a breach. The owner, anybody",
                    "carrying a key or ring that opens it, an on-duty officer whose task names it, and a captive",
                    "escaping unlawful custody are authorised; a prisoner breaking out is charged once, by the",
                    "jailbreak rules, not here. Off makes picking a purely physical act again.")
                    .define("tamperingLaw", true);
            wildernessTamperingIsCrime = b.comment(
                    "Whether a lock with no owner outside every village is still protected. Off (default): a",
                    "wilderness or dungeon lock with no legal owner is no village's offence.")
                    .define("wildernessTamperingIsCrime", false);
            villageOwnsUnownedLocks = b.comment(
                    "Whether a lock with no recorded owner inside a village belongs to that village for the",
                    "purposes of tampering. On (default): picking it is tampering with village property.")
                    .define("villageOwnsUnownedLocks", true);
            lockAutomationPolicy = b.comment(
                    "What automation may do to a locked container: BLOCK_ALL, ALLOW_INSERT or ALLOW_ALL.",
                    "Hoppers, hopper minecarts, droppers and any pipe mod holding an IItemHandler are all",
                    "covered. Checked on every single operation, so a handler fetched while the safe was",
                    "open stops working the moment it is locked.")
                    .define("lockAutomationPolicy", "BLOCK_ALL");
            protectLockedBlocksFromBreaking = b.comment(
                    "Whether a locked block resists being broken by hand. Off makes every lock a formality:",
                    "the chest opens with a pickaxe instead of a key.")
                    .define("protectLockedBlocksFromBreaking", true);
            protectLockedBlocksFromExplosions = b.comment(
                    "Whether a locked block survives explosions. Off restores the obvious TNT route in.")
                    .define("protectLockedBlocksFromExplosions", true);
            protectLockedBlocksFromPistons = b.comment(
                    "Whether a locked block refuses to be pushed or pulled. Off allows a piston to move a",
                    "locked container away from its lock, which is the oldest protection bypass there is.")
                    .define("protectLockedBlocksFromPistons", true);
            allowPadlockReinforcement = b.comment(
                    "Whether a padlock can be reinforced with an item from the mcacrime:can_reinforce_padlock",
                    "tag. Reinforcement only makes the lock harder to pick; it is never impossible.")
                    .define("allowPadlockReinforcement", true);
            b.pop();

            b.comment("The native lockpicking mini-game (0.7.5 §3.5). The server owns the outcome: a client",
                            "sends aiming attempts and nothing else. The drain below is a tick reinterpretation",
                            "of the source's per-rendered-frame drain and is deliberately not claimed to be",
                            "frame-identical to it.")
                    .push("lockpicking");
            enableLockpicking = b.comment(
                    "Master switch. Off leaves keys as the only way through a lock.")
                    .define("enabled", true);
            lockpickDrainPerTickDivisor = b.comment(
                    "The divisor in the per-tick meter drain, (phase + 1) * speedIncrease / divisor.",
                    "Larger is slower and therefore easier. 200 reproduces the source's numbers at the",
                    "tick rate; the source ran the same arithmetic once per rendered frame, so its real",
                    "difficulty depended on the picker's frame rate.")
                    .defineInRange("drainPerTickDivisor", 200, 20, 4000);
            lockpickMinAttemptIntervalTicks = b.comment(
                    "Minimum ticks between two accepted alignment attempts. The floor an automated client",
                    "hits; it cannot be made to hit it faster.")
                    .defineInRange("minAttemptIntervalTicks", 2, 1, 100);
            lockpickWindowBelowDegrees = b.comment(
                    "How far below the phase target an alignment still counts. The source's window is",
                    "asymmetric -- ten degrees below, five above -- and both halves are configurable here",
                    "as the accessibility setting the specification asks for.")
                    .defineInRange("windowBelowDegrees", 10.0, 0.5, 180.0);
            lockpickWindowAboveDegrees = b.defineInRange("windowAboveDegrees", 5.0, 0.5, 180.0);
            lockpickMaxRangeBlocks = b.comment(
                    "How far a picker may drift from what they are picking before the session ends.")
                    .defineInRange("maxRangeBlocks", 5.0, 1.0, 32.0);
            lockpickDestructiveOutcome = b.comment(
                    "What a successful pick does to a door or a safe. False unlocks it, which is the",
                    "default. True reproduces the source outcome and destroys the block -- a safe moves its",
                    "contents out exactly once before it goes. Padlocks and restraints are unaffected:",
                    "picking those always removes the lock and leaves the block or the prisoner intact.",
                    "This is the one key the shipped defaults hold differently from the CUFFED_PARITY",
                    "preset (restraints.preset): destroying a player's safe is not an outcome anybody",
                    "should arrive at by accident, so it is off until an operator asks for parity.")
                    .define("destructiveOutcome", false);
            b.pop();

            b.comment("Prison fittings (0.7.5 M3.5).")
                    .push("prison");
            safeSlots = b.comment(
                    "How many slots a safe holds. 36 is the source-derived value the specification asks",
                    "for; the source's own live value is 27 and its 36 is a setting nothing reads.",
                    "Rounded down to a multiple of nine. Lowering it never destroys stored items: a safe",
                    "holding more than the new size keeps the surplus and simply does not show it until",
                    "the size goes back up.")
                    .defineInRange("safeSlots", 36, 9, 54);
            reinforcedBreakingPolicy = b.comment(
                    "How reinforced blocks resist being taken apart.",
                    "PICKAXE_QUALIFIED (default): they are ordinary blocks that need an iron pickaxe and",
                    "take a long time. That is what the code does and the documentation says so;",
                    "nothing here is unbreakable.",
                    "HARD_CONTAINMENT: a subject in custody cannot break one at all. Anybody else still",
                    "can, under the same pickaxe rules.")
                    .define("reinforcedBreakingPolicy", "PICKAXE_QUALIFIED");
            reinforcedResistsExplosions = b.comment(
                    "Whether an explosion may remove a reinforced block. Configured separately from the",
                    "breaking policy on purpose: a cell that a pickaxe opens in a minute and a bed does",
                    "not open at all are two different decisions.")
                    .define("reinforcedResistsExplosions", true);
            reinforcedResistsPistons = b.comment(
                    "Whether a piston may push or pull a reinforced block. A wall a piston can walk away",
                    "from is not a wall.")
                    .define("reinforcedResistsPistons", true);
            reinforcedAuthorisedRemovalOnly = b.comment(
                    "Whether only an operator or a facility-authorised actor may break a reinforced block.",
                    "Off by default: this is a survival building set, not a protection plugin.")
                    .define("reinforcedAuthorisedRemovalOnly", false);
            b.pop();

            b.comment("Frisking (0.7.5 §3.8, M5.2-M5.3). Opened from the crime menu on a restrained",
                            "subject. The screen is a read-only projection; every confiscation is one server",
                            "transaction with its own id, and nothing a client sends decides what moved.",
                            "What is taken goes to the searcher's own inventory, or into the property",
                            "escrow when a lawful search seals it as evidence.")
                    .push("frisking");
            friskMaxRangeBlocks = b.comment(
                    "How far the searcher may get from the subject before the search ends. Re-checked",
                    "every tick, not only when the menu opens.")
                    .defineInRange("maxRangeBlocks", 5.0, 1.0, 16.0);
            friskSessionTimeoutTicks = b.comment(
                    "How long a frisk session may stay open with no accepted transfer.")
                    .defineInRange("sessionTimeoutTicks", 1200, 20, 24000);
            friskTransferIntervalTicks = b.comment(
                    "The minimum number of ticks between two accepted transfers in one session. The",
                    "search delay is server-owned: a disabled button on a client is not enforcement.")
                    .defineInRange("transferIntervalTicks", 5, 0, 200);
            friskRequiresArmRestraint = b.comment(
                    "Whether the subject's arms must be restrained before they can be searched.")
                    .define("requiresArmRestraint", true);
            friskLawfulSeizureToEscrow = b.comment(
                    "Whether a lawful search's seizures are recorded in the property escrow so they come",
                    "back when custody ends. Off makes a guard search an ordinary transfer into the",
                    "searcher's own inventory, which is honest but forgets who owned what.")
                    .define("lawfulSeizureToEscrow", true);
            b.pop();

            b.comment("Compatibility with optional mods (0.7.5 §3.17, M6.2, specification §15.1). No",
                            "setting here selects a dependency, and no adapter may change a user's own",
                            "configuration: a restriction is a refusal to perform an action, never an edit",
                            "to somebody's settings file.")
                    .push("compatibility");
            cuffedCoexistence = b.comment(
                    "What to do when the Cuffed mod -- the mod this release absorbs -- is installed",
                    "alongside it: WARN or REFUSE. WARN logs one line at startup and proceeds. REFUSE",
                    "additionally stops MCA: Crime applying new restraints; removal, recovery and loading",
                    "existing ones stay enabled, because a disabled mechanic must still let an operator",
                    "get equipment off somebody. No Cuffed data is read, cleared or disabled either way.")
                    .define("cuffedCoexistence", "WARN");
            optionalAdaptersEnabled = b.comment(
                    "Master switch for every optional-mod adapter. Off leaves the mods installed and",
                    "simply binds nothing: Silence drains no pool, foreign inventory slots are not",
                    "searchable, and a downed player reads as an ordinary one.")
                    .define("optionalAdaptersEnabled", true);
            reportAdapterVersions = b.comment(
                    "Whether the startup log names each installed optional mod, its version and exactly",
                    "what MCA: Crime does about it. On by default: 'unsupported' has to be visible rather",
                    "than inferred from a feature quietly doing nothing.")
                    .define("reportAdapterVersions", true);
            b.pop();

            b.comment("The five restraint enchantments (0.7.5 §3.10, M6.1). The enchantment objects are",
                            "inert: everything here is read by the services that apply the effects, so an",
                            "operator can retune or switch one off without any registry changing shape and",
                            "without an existing enchanted item becoming unloadable.")
                    .push("enchantments");
            allowedEnchantments = b.comment(
                    "Which of the five may be applied at all: imbue, famine, shroud, exhaust, silence.",
                    "A name removed here stops being offered, stops being applicable and stops",
                    "having any effect -- but an item already carrying it still loads and can still be",
                    "removed, because disabling a mechanic must never make saved data undeserialisable.")
                    .defineList("allowed",
                            java.util.List.of("imbue", "famine", "shroud", "exhaust", "silence"),
                            entry -> entry instanceof String);
            enchantMaxLevelImbue = b.comment(
                    "Maximum level of Imbue. Every level is clamped to this before any arithmetic reads it,",
                    "which is the fix for the source's unbounded transfer percentage.")
                    .defineInRange("maxLevelImbue", 1, 1, 5);
            enchantMaxLevelFamine = b.comment("Maximum level of Famine.")
                    .defineInRange("maxLevelFamine", 1, 1, 5);
            enchantMaxLevelShroud = b.comment("Maximum level of Shroud.")
                    .defineInRange("maxLevelShroud", 1, 1, 5);
            enchantMaxLevelExhaust = b.comment("Maximum level of Exhaust.")
                    .defineInRange("maxLevelExhaust", 1, 1, 5);
            enchantMaxLevelSilence = b.comment("Maximum level of Silence.")
                    .defineInRange("maxLevelSilence", 1, 1, 5);
            enchantEffectDurationTicks = b.comment(
                    "How long one applied Famine, Shroud or Exhaust instance lasts. Re-offered every",
                    "second while the enchanted restraint is worn, so a shorter foreign instance of the",
                    "same effect is never stomped and a longer one is never shortened.")
                    .defineInRange("effectDurationTicks", 100, 20, 1200);
            enchantEffectAmplifier = b.comment(
                    "The amplifier those instances carry. 1 is the source's own figure.")
                    .defineInRange("effectAmplifier", 1, 0, 4);
            manaDrainPerTick = b.comment(
                    "What share of a Silenced subject's maximum spell pool drains per tick, per level.",
                    "The source hard-codes 0.005 with a TODO; this is that number, made a setting. With no",
                    "supported spell mod installed nothing drains and the startup log says so.")
                    .defineInRange("manaDrainPerTick", 0.005D, 0.0D, 1.0D);
            imbueTransferPerLevel = b.comment(
                    "What share of the captor's damage each level of Imbue moves onto the prisoners they",
                    "hold. The default is the source's own (level / 3) * 0.8 at level one.")
                    .defineInRange("imbueTransferPerLevel", 0.2666D, 0.0D, 1.0D);
            imbueMaxTransferFraction = b.comment(
                    "The ceiling on that share whatever the level, so the captor always keeps some of what",
                    "they were dealt and no configuration turns a prison into immortality.")
                    .defineInRange("imbueMaxTransferFraction", 0.8D, 0.0D, 1.0D);
            imbueMaxRecipients = b.comment(
                    "How many distinct prisoners may share one transfer. The budget does not grow with the",
                    "number of recipients: more prisoners means a smaller share each, never more damage.")
                    .defineInRange("imbueMaxRecipients", 8, 1, 64);
            b.pop();

            b.comment("Transport: escorts, chains and fixed anchors (0.7.5 §3.6, M4). One engine holds",
                            "every subject, so these numbers govern a guard's escort, a kidnapper's chain and",
                            "a prisoner tied to a fence alike.")
                    .push("transport");
            maxChainLength = b.comment(
                    "How far a tethered subject may get before the tether starts pulling them back.")
                    .defineInRange("maxChainLength", 5.0, 1.0, 64.0);
            overextensionLength = b.comment(
                    "How far past the anchor a subject may be dragged before the tether begins to hurt",
                    "them -- suspension damage. Must be greater than maxChainLength; ConfigValidator",
                    "refuses any other ordering, because a shorter overextension than pull length would",
                    "mean the first tick of tension is also the first tick of damage.")
                    .defineInRange("overextensionLength", 12.0, 1.0, 128.0);
            guardTransportHarmless = b.comment(
                    "Whether a lawful escort's tether refuses to injure the prisoner it is walking. On by",
                    "default: a guard taking somebody to a cell is not trying to kill them, and a prisoner",
                    "who dies on the way to trial is a bug report, not a feature.")
                    .define("guardTransportHarmless", true);
            suspensionDamagePerTick = b.comment(
                    "Damage per tick past overextensionLength, through the mcacrime:hang damage type.",
                    "Attributed to whoever or whatever holds the other end -- never to the victim.")
                    .defineInRange("suspensionDamagePerTick", 2.0, 0.0, 20.0);
            anchorOnlyWhenRestrained = b.comment(
                    "Whether a chain may only be attached to a subject who is already restrained.")
                    .define("anchorOnlyWhenRestrained", false);
            allowFenceAnchors = b.comment("Whether a chain may be tied to a fence.")
                    .define("allowFenceAnchors", true);
            allowTripwireHookAnchors = b.comment("Whether a chain may be tied to a tripwire hook.")
                    .define("allowTripwireHookAnchors", true);
            maxTethersPerHolder = b.comment(
                    "How many subjects one holder may lead at once. A bound on a hostile client's",
                    "right-clicking as much as on a hoarder's chain collection.")
                    .defineInRange("maxTethersPerHolder", 8, 1, 64);
            forcedMountingEnabled = b.comment(
                    "Whether a holder may put the subject they are leading into a seat, a boat, a mount",
                    "or a bunk. Off leaves every mount voluntary.")
                    .define("forcedMountingEnabled", true);
            b.pop();

            b.comment("Detention devices: the pillory, the guillotine and the prison bunk (0.7.5 §3.9, M4).",
                            "Occupancy is world data keyed by the device, never a flag on the occupant, so a",
                            "chunk unload is not a jailbreak and a broken device releases exactly once.")
                    .push("detention");
            pilloryBreakoutTransitions = b.comment(
                    "How many crouch transitions break a pillory open from the inside. 0 disables breaking",
                    "out entirely; stale-occupancy cleanup runs either way, which is the coupling the",
                    "source got wrong.")
                    .defineInRange("pilloryBreakoutTransitions", 100, 0, 10000);
            guillotineEnabled = b.comment(
                    "Whether the guillotine may carry out an authorised execution at all. Off leaves the",
                    "block placeable and usable as a restraint device that never takes a life.")
                    .define("guillotineEnabled", true);
            guillotineDropsHead = b.comment(
                    "Whether an executed player's head drops at the device. A non-player victim never",
                    "fabricates a player head whatever this says.")
                    .define("guillotineDropsHead", true);
            guillotineActivationDelayTicks = b.comment(
                    "Ticks between the blade being released and the blow landing. The fall is persisted so a",
                    "reload neither repeats a blow nor freezes the blade, but the execution order is not: an",
                    "unload or restart inside this delay cancels the order and the blade then harms nobody.")
                    .defineInRange("guillotineActivationDelayTicks", 5, 1, 200);
            bunkSetsRespawn = b.comment(
                    "Whether sleeping in a bunk sets the sleeper's respawn point. The previous point is",
                    "restored on release only while this system still owns the override: a player who has",
                    "since chosen a newer spawn keeps it.")
                    .define("bunkSetsRespawn", true);
            deviceLoadRadiusBlocks = b.comment(
                    "How far (blocks) a prisoner you are leading may be from a pillory, guillotine or gallows",
                    "standing spot when you use its empty boards (0.8.0 review C2). A villager you lead walks the",
                    "rest of the way; a player must be brought to the spot. 4 matches the gameplay reach.")
                    .defineInRange("loadRadiusBlocks", 4.0, 1.0, 8.0);
            deviceLoadTimeoutTicks = b.comment(
                    "How long a led villager may take to walk onto a device's standing spot before loading is",
                    "abandoned with a reason. Nothing is spent and no custody changes when it times out.")
                    .defineInRange("loadTimeoutTicks", 100, 20, 1200);
            allowUnlawfulDeviceUse = b.comment(
                    "Whether a player may deliberately work a guillotine or gallows on somebody with no lawful",
                    "execution order (0.8.0 review H3). Off (default): the blade or trap harms nobody without",
                    "an order, as before. On: a second, deliberate activation inside unlawfulConfirmTicks",
                    "causes ordinary attributed harm, and whatever happens is charged like any other attack or",
                    "killing. It is never an execution, never serves a sentence, and NPC guards never use it.")
                    .define("allowUnlawfulDeviceUse", false);
            unlawfulDeviceConfirmTicks = b.comment(
                    "How long the unlawful-use warning waits for the confirming second activation.")
                    .defineInRange("unlawfulConfirmTicks", 60, 10, 400);
            gallowsEnabled = b.comment(
                    "Whether the gallows may carry out an authorised execution at all. Off leaves it placeable",
                    "and usable as a detention device that never takes a life.")
                    .define("gallowsEnabled", true);
            gallowsWindupTicks = b.comment(
                    "Ticks between a gallows' lever being pulled and the trap opening: the visible warning in",
                    "which a pardon, a rescue or a changed occupant cancels the act.")
                    .defineInRange("gallowsWindupTicks", 40, 10, 400);
            snareEnabled = b.comment(
                    "Whether cord snares may be placed and armed. A snare is a capture device: it applies the",
                    "cord it was loaded with once, under the ordinary restraint rules, and never harms anybody.")
                    .define("snareEnabled", true);
            b.pop();

            b.comment("Capital sentencing (0.7.5 §3.19). Never automatic: no timer, redstone circuit,",
                            "packet or scheduled task carries out a sentence, and the device acts only while a",
                            "live execution authorisation names this subject, this device and this actor.")
                    .push("sentencing").push("capitalPunishment");
            lawOverrides = b.comment("Owner overrides in priority order, e.g. #example:property fineMultiplier=1.5.",
                            "Last matching field wins. See docs/LAW.md for fields.")
                    .defineListAllowEmpty("lawOverrides", List.<String>of(), value -> value instanceof String);
            capitalPunishmentEnabled = b.comment(
                    "Master switch for the whole feature. Off leaves the guillotine a usable device that",
                    "never receives a lawful execution order.")
                    .define("enabled", true);
            guardMayExecute = b.comment(
                    "Whether an on-duty enforcement guard may carry out a sentence. Off leaves execution",
                    "to players only.")
                    .define("guardMayExecute", true);
            executionDelayTicks = b.comment(
                    "How long an execution order stays valid once armed. A guard arms it on placing the",
                    "condemned in the device and drops the blade at the end of this window (the ceremony,",
                    "the rescue and pardon window); a player's lever arms it and releases the blade at once,",
                    "with no ceremony. Clemency, rescue, escape, guard death, device destruction or a chunk",
                    "unload inside it cancels the order and returns the condemned to custody, never to",
                    "freedom. Never shorter in effect than the blade's fall plus 3 ticks.")
                    .defineInRange("executionDelayTicks", 1200, 0, 72000);
            requiresExecutionDevice = b.comment(
                    "Whether a capital sentence needs a real device to be carried out. May only be false",
                    "while enabled is false; ConfigValidator refuses any other combination, because a",
                    "capital sentence with no device requirement is an automatic death.")
                    .define("requiresExecutionDevice", true);
            guardKillingIsCapital = b.comment("Legacy migration input only. Use crimeWhitelist after upgrade.")
                    .define("guardKillingIsCapital", true);
            capitalLawVersion = b.comment("Migration marker. Leave at 1.").defineInRange("lawVersion", 1, 1, 1);
            // Validate the entire policy together. Loader list correction can silently remove denials.
            capitalWhitelist = b.comment("Exact crime IDs, #namespace:group or *. Empty matches no crime.")
                    .define("crimeWhitelist", List.of("mcacrime:kill_villager", "mcacrime:kill_guard",
                            "mcacrime:mugging_murder", "mcacrime:murder_player"), value -> value != null);
            capitalBlacklist = b.comment("Exclude each matching case from both routes. Other charges can still qualify using aggregate Heat.")
                    .define("crimeBlacklist", List.<String>of(), value -> value != null);
            capitalHeatEnabled = b.comment("Allow aggregate player Heat to qualify an eligible case at first binding.")
                    .define("heatEnabled", false);
            capitalHeatThreshold = b.comment("Inclusive minimum Heat, 1 through heatMax. Changing this never activates Heat.")
                    .define("heatThreshold", 500, value -> value != null);
            capitalHeatMode = b.comment("OR, AND or HEAT_ONLY. Ignored while heatEnabled is false.")
                    .define("heatMode", "OR", value -> value != null);
            capitalHeatBasis = b.comment("SENTENCING uses surrender-adjusted Heat. PRE_SURRENDER uses the original value.")
                    .define("heatBasis", "SENTENCING", value -> value != null);
            npcOffendersEligible = b.comment(
                    "Whether a villager offender may be capitally sentenced at all. Off by default: an NPC",
                    "arrest is carried out by another NPC with no player in the loop, and a village that",
                    "executes its own by itself is a different game than the one this defaults to.")
                    .define("npcOffendersEligible", false);
            condemnedEscortTimeoutTicks = b.comment(
                    "How long a guard may spend walking a condemned captive to a device before giving up",
                    "and returning them to a cell. The captive stays condemned and stays held; only the",
                    "walk ends.")
                    .defineInRange("condemnedEscortTimeoutTicks", 2400, 20, 216000);
            executionSiteSearchRadius = b.comment(
                    "How far a guard looks for an assigned execution site. A site is an explicit facility",
                    "assignment an operator made, never a guillotine somebody happened to place.")
                    .defineInRange("executionSiteSearchRadius", 48, 8, 128);
            capitalRefusesRansom = b.comment(
                    "Whether a capital captive cannot be ransomed. On, the demand is refused with its own",
                    "reason rather than quoting a price nobody may accept.")
                    .define("refuseRansom", true);
            capitalRefusesBail = b.comment(
                    "Whether a capital sentence has no bail price. On, bail is refused with its own reason;",
                    "a fine never clears a capital case either way.")
                    .define("refuseBail", true);
            dropPossessionsOnExecution = b.comment(
                    "Whether the possessions held in escrow for the condemned spill at the device. Off",
                    "banks them instead, so an operator can return them to a family or to the village.")
                    .define("dropPossessionsOnExecution", true);
            b.pop();
            b.pop();

            b.push("npccrime");
            enableNpcCrime = b.comment("Master switch for serious NPC crime (petty stays low even when false).")
                    .define("enableNpcCrime", false);
            maxActiveNpcCrimesPerVillage = b.comment(
                    "How many serious NPC crime episodes (theft from villagers, violent offenders, kidnappers) may",
                    "run at once in one village (0.8.0 review F3). Keyed by dimension and village id. 0 allows",
                    "none. The existing thief mugging loop is not counted and stays on its own switches.")
                    .defineInRange("maxActiveNpcCrimesPerVillage", 2, 0, 1000);
            minTimeBetweenNpcCrimes = b.comment(
                    "Minimum game ticks between two serious NPC crime episodes starting in one village. Measured",
                    "in world time; missed episodes are never replayed after an unload.")
                    .defineInRange("minTimeBetweenNpcCrimes", 6000, 0, 1_000_000);
            npcCrimeTheft = b.comment(
                    "With serious NPC crime on: whether opportunist thieves also steal from villagers and from",
                    "explicitly owned village storage. Real items move, with their owner and provenance kept.")
                    .define("villagerTheft", true);
            npcCrimeViolence = b.comment(
                    "With serious NPC crime on: whether violent offenders threaten and attack players and adult",
                    "villagers. Non-lethal unless lethalAttacks is on.")
                    .define("violentOffenders", true);
            npcCrimeKidnapping = b.comment(
                    "With serious NPC crime on: whether kidnappers restrain and carry off villagers. Players are",
                    "taken only with kidnapPlayers on as well.")
                    .define("kidnappers", true);
            npcLethalAttacks = b.comment(
                    "Whether a violent offender's attack may kill. Off (default): it stops at injury, still with",
                    "a report and consequences.")
                    .define("lethalAttacks", false);
            npcKidnapPlayers = b.comment(
                    "Whether kidnappers may take players. Off (default). A player's captivity is capped by",
                    "playerCaptivityMaxTicks and ends at logout, restart or the captor's unload.")
                    .define("kidnapPlayers", false);
            npcKidnapApplyHeadTape = b.comment(
                    "When an NPC kidnapper takes a player (requires kidnapPlayers = true), whether it also",
                    "applies head/mouth tape (mcacrime:duck_tape_head) so the captive breaks head tape before",
                    "arm tape. Text chat still follows headTapeMufflesTextChat (off by default).")
                    .define("npcKidnapApplyHeadTape", true);
            npcKidnapApplyLegTape = b.comment(
                    "When an NPC kidnapper takes a player, whether it also applies leg tape",
                    "(mcacrime:duck_tape_legs) after arm tape. Off by default.")
                    .define("npcKidnapApplyLegTape", false);
            captiveCallForHelpCooldownTicks = b.comment(
                    "Minimum game ticks between captive 'Call for help' shouts or muffled cries.")
                    .defineInRange("captiveCallForHelpCooldownTicks", 120, 20, 2400);
            captiveCallForHelpRadius = b.comment(
                    "Radius in blocks within which nearby players and eligible responders hear a captive's",
                    "'Call for help' shout (muffled cries reach half this range).")
                    .defineInRange("captiveCallForHelpRadius", 32.0D, 8.0D, 96.0D);
            npcPlayerCaptivityMaxTicks = b.comment(
                    "Longest an NPC kidnapper may hold a player, in ticks. The captive is released once, with",
                    "the crime case kept.")
                    .defineInRange("playerCaptivityMaxTicks", 6000, 600, 72000);
            npcVillagerCaptivityMaxTicks = b.comment(
                    "Longest an NPC kidnapper may hold a villager, in ticks, before the captive is released.")
                    .defineInRange("villagerCaptivityMaxTicks", 24000, 1200, 240000);
            npcCrimeVictimCooldownTicks = b.comment(
                    "Minimum ticks before the same victim may be chosen for another serious NPC crime.")
                    .defineInRange("victimCooldownTicks", 24000, 0, 1_000_000);
            npcCrimeActorCooldownTicks = b.comment(
                    "Minimum ticks before the same offender may start another episode.")
                    .defineInRange("actorCooldownTicks", 12000, 0, 1_000_000);
            npcCrimeMaxCasualtiesPerDay = b.comment(
                    "How many villagers serious NPC crime may kill in one village per in-game day. A village at",
                    "the limit gets no lethal episodes until the next day.")
                    .defineInRange("maxCasualtiesPerVillagePerDay", 1, 0, 100);
            npcCrimeDirectorIntervalTicks = b.comment(
                    "How often the serious NPC crime director considers one loaded village. One village per",
                    "pass, on a rotating cursor, so cost does not grow with the number of villages.")
                    .defineInRange("directorIntervalTicks", 200, 20, 6000);
            npcMugHudUpdateIntervalTicks = b.comment(
                    "Ticks between progress packets for a thief's mugging bar. The client interpolates",
                    "between them, so this is packet volume rather than smoothness.")
                    .defineInRange("npcMugHudUpdateIntervalTicks", 3, 1, 20);
            npcMugWeaponCheckIntervalTicks = b.comment(
                    "Ticks between weapon checks on a mugging victim. 1 is every tick, which is what the",
                    "counterplay deserves: drawing a sword should stop the mug now, not in a moment.")
                    .defineInRange("npcMugWeaponCheckIntervalTicks", 1, 1, 10);

            b.comment("Family who help you commit a crime, and family who can buy them out of jail again.",
                            "This is player-initiated crime with a villager accomplice, so it is NOT gated on",
                            "enableNpcCrime above: a relative only ever acts because a player asked them to.",
                            "An accomplice is individually wanted, arrestable and bailable for what they did.")
                    .push("accomplices");
            enableAccomplices = b.define("enableAccomplices", true);
            accompliceScope = b.comment("Which relatives may be recruited: SPOUSE, PARENT, CHILD, SIBLING, EXTENDED, IN_LAW.")
                    .defineList("accompliceScope", List.of("SPOUSE", "CHILD", "SIBLING"), o -> o instanceof String);
            accompliceHeartsRequired = b.comment("MCA relationship hearts needed before a relative will help at all.")
                    .defineInRange("accompliceHeartsRequired", 65, 0, 100);
            accompliceRecruitCooldownTicks = b.comment("Ticks a relative waits after helping before they will be asked again.")
                    .defineInRange("accompliceRecruitCooldownTicks", 6000, 0, 240000);
            lookoutDurationTicks = b.comment("How long a lookout watches the street for you.")
                    .defineInRange("lookoutDurationTicks", 2400, 200, 24000);
            lookoutWitnessRadiusMultiplier = b.comment("Witness radius multiplier while a lookout is posted. Lower is safer.")
                    .defineInRange("lookoutWitnessRadiusMultiplier", 0.6D, 0.1D, 1.0D);
            lookoutWarnRadius = b.comment("How far a lookout looks for an approaching guard, in blocks.")
                    .defineInRange("lookoutWarnRadius", 24.0D, 4.0D, 64.0D);
            lookoutWarnCooldownTicks = b.comment("Minimum ticks between two warnings from the same lookout.")
                    .defineInRange("lookoutWarnCooldownTicks", 100, 20, 1200);
            distractionDurationTicks = b.comment("How long a distraction holds ordinary villagers' attention.")
                    .defineInRange("distractionDurationTicks", 600, 100, 6000);
            distractionRadius = b.comment("Blocks around the distraction inside which a civilian sees nothing else. Guards are never distracted.")
                    .defineInRange("distractionRadius", 10.0D, 2.0D, 32.0D);
            escapeHelpDurationTicks = b.comment("How long a relative's interference keeps guards off you.")
                    .defineInRange("escapeHelpDurationTicks", 400, 100, 6000);
            escapeHelpEscapeBonus = b.comment("How much faster a restraint comes off during that window; 0.5 is half again as fast.")
                    .defineInRange("escapeHelpEscapeBonus", 0.5D, 0.0D, 5.0D);
            implicateOnPrincipalArrest = b.comment("If true, arresting the player also makes any active accomplice wanted.")
                    .define("implicateOnPrincipalArrest", true);
            accompliceJailTicks = b.comment("Sentence served by an arrested accomplice.")
                    .defineInRange("accompliceJailTicks", 6000, 0, 240000);
            notifyFamilyOnArrest = b.comment("Tell online relatives of an accomplice when they are arrested and when they are released.")
                    .define("notifyFamilyOnArrest", true);
            enableFamilyBail = b.comment("Let a relative buy an arrested accomplice out of the rest of their sentence.")
                    .define("enableFamilyBail", true);
            bailBase = b.comment("Flat part of the bail price, in units of the active currency.")
                    .defineInRange("bailBase", 64, 0, 1_000_000);
            bailPerThousandTicks = b.comment("Currency units added per thousand ticks of sentence still to serve.")
                    .defineInRange("bailPerThousandTicks", 8.0D, 0.0D, 1000.0D);
            bailMin = b.defineInRange("bailMin", 16, 0, 1_000_000);
            bailMax = b.defineInRange("bailMax", 4096, 0, 1_000_000);
            bailRepeatMultiplier = b.comment("Price multiplier compounded once per prior arrest of that relative.")
                    .defineInRange("bailRepeatMultiplier", 1.5D, 1.0D, 10.0D);
            b.pop();
            b.pop();

            b.comment(
                    "Thief and Fence occupations, persisted by this mod rather than by MCA. A criminal job",
                    "survives arrest: going to jail does not stop somebody being a thief.")
                    .push("criminalJobs");
            enableThieves = b.define("enableThieves", true);
            enableFences = b.define("enableFences", true);
            villageThiefChance = b.comment("Chance an eligible village adult is made a thief when the sweep considers them.")
                    .defineInRange("villageThiefChance", 0.01D, 0.0D, 1.0D);
            villageFenceChance = b.comment("As above, for fences. Fences belong to settlements, not the wilderness.")
                    .defineInRange("villageFenceChance", 0.010D, 0.0D, 1.0D);
            wildThiefChance = b.comment("Chance for a villager with no home village. Independent criminals should be rare.")
                    .defineInRange("wildThiefChance", 0.0025D, 0.0D, 1.0D);
            minVillagePopulationForFence = b.comment("A village smaller than this never produces a fence.")
                    .defineInRange("minVillagePopulationForFence", 5, 1, 200);
            criminalAssignmentCooldownDays = b.comment("Days a village waits after producing one criminal before it may produce another.")
                    .defineInRange("criminalAssignmentCooldownDays", 3, 0, 365);
            assignmentScanIntervalTicks = b.comment("Server ticks between assignment passes.")
                    .defineInRange("assignmentScanIntervalTicks", 2400, 200, 24000);
            presentFenceAsMcaProfession = b.comment(
                    "Show a fence as the 'mcacrime:fence' villager profession. On by default: a fence",
                    "nobody can identify is a shop with no sign. The previous profession is remembered and",
                    "restored if this is turned off again.")
                    .define("presentFenceAsMcaProfession", true);
            presentThiefAsMcaProfession = b.comment(
                    "DEPRECATED, no effect. Since 0.7.2 a thief is always the visible 'mcacrime:thief'",
                    "villager profession with its own Mask Station workplace; a hidden thief is no longer a",
                    "supported state. Kept only so an existing file still parses. Setting it to false logs",
                    "one notice at startup saying exactly that.")
                    .define("presentThiefAsMcaProfession", true);
            staleRecordGraceDays = b.comment("Days a criminal record is kept after the villager was last seen loaded.")
                    .defineInRange("staleRecordGraceDays", 14, 1, 365);

            b.comment(
                    "How a thief goes about a mugging. Radii are in blocks and every interval is in",
                    "server ticks; the scan interval is jittered by a quarter either way so thieves in",
                    "one village never all look around on the same tick.")
                    .push("thief");
            thiefMugDurationTicks = b.comment("How long the victim's bar takes to fill. Four seconds by default.")
                    .defineInRange("mugDurationTicks", 80, 20, 600);
            thiefMugCooldownTicks = b.comment("How long a thief waits after one mugging before looking for another.")
                    .defineInRange("mugCooldownTicks", 24000, 0, 240000);
            thiefMugProtectionHearts = b.comment(
                    "A villager will not mug a player whose MCA relationship hearts with that villager",
                    "are at or above this threshold. Checked during approach and throughout the mug,",
                    "including before theft. 0 protects neutral and positive relationships; -1 disables",
                    "only this relationship protection. Uses hearts, not Karma or village reputation.")
                    .defineInRange("mugProtectionHearts", 50, -1, 1000);
            thiefScanIntervalTicks = b.comment("Ticks between a scouting thief's target scans.")
                    .defineInRange("scanIntervalTicks", 30, 10, 200);
            thiefTargetSearchRadius = b.comment("How far a thief will consider a victim.")
                    .defineInRange("targetSearchRadius", 20.0D, 4.0D, 64.0D);
            thiefGuardAvoidRadius = b.comment("Guards within this distance contribute to the thief's risk score.")
                    .defineInRange("guardAvoidRadius", 16.0D, 0.0D, 64.0D);
            thiefGuardHardAbortRadius = b.comment(
                    "A guard this close is a problem whatever else is true: the risk score jumps and the",
                    "thief breaks off rather than robbing somebody beside the police station.")
                    .defineInRange("guardHardAbortRadius", 8.0D, 0.0D, 64.0D);
            thiefGuardRiskAbortThreshold = b.comment("Risk score at or above which a target is refused and an approach broken off.")
                    .defineInRange("guardRiskAbortThreshold", 0.6D, 0.0D, 1.0D);
            thiefMinCurrencySteal = b.comment(
                    "Smallest amount of the active currency one mugging takes, when there is that much",
                    "to take.")
                    .defineInRange("minCurrencySteal", 1, 0, 1_000_000);
            thiefMaxCurrencySteal = b.comment("Largest amount one mugging takes. Must not be below the minimum.")
                    .defineInRange("maxCurrencySteal", 8, 0, 1_000_000);
            thiefStealAllIfBelowMinimum = b.comment(
                    "When the victim holds less than minCurrencySteal, take all of it. Off instead skips",
                    "currency entirely and falls through to the item, so a thief who will not take four",
                    "units takes a spare pickaxe.")
                    .define("stealAllIfBelowMinimum", true);
            thiefProtectHotbar = b.comment("Thieves never reach into the hotbar. On by default: what you are holding is yours.")
                    .define("protectHotbar", true);
            thiefProtectArmor = b.comment("Thieves never take worn armor.")
                    .define("protectArmor", true);
            thiefProtectOffhand = b.comment("Thieves never take the offhand item.")
                    .define("protectOffhand", true);
            thiefItemTheftMode = b.comment(
                    "How much of the chosen slot goes: SINGLE_ITEM takes one count, WHOLE_STACK takes",
                    "the slot, RANDOM_COUNT takes somewhere between. SINGLE_ITEM is the default because",
                    "it is the only one whose punishment does not depend on how the victim stacked.")
                    .defineEnum("itemTheftMode", TheftPolicy.ItemTheftMode.SINGLE_ITEM);
            thiefStolenGoodsPersistenceDays = b.comment(
                    "Days a stolen item stays attributable to its owner before it is laundered out of",
                    "the world data. 0 keeps stolen goods forever. Goods are never expired out from",
                    "under a thief who is still mugging or fleeing.")
                    .defineInRange("stolenGoodsPersistenceDays", 7, 0, 365);
            thiefJailTicks = b.comment(
                    "How long an arrested thief serves. Ten minutes by default. A criminal job survives",
                    "the sentence: a thief comes out of jail still a thief.")
                    .defineInRange("thiefJailTicks", 12000, 200, 240_000);

            enableNpcMugging = b.comment(
                    "Villager thieves may mug players. Off leaves thieves and fences in place as",
                    "occupations -- they simply never rob anybody.",
                    "",
                    "The keys below bound how often a player may be mugged at all. Every other cooldown",
                    "in this block belongs to the thief; these belong to the victim, and are therefore",
                    "shared by every thief in the world. Without them one player can be robbed by four",
                    "different thieves in as many minutes, each of them well inside its own limit.")
                    .define("enableNpcMugging", true);
            muggingFrequencyMultiplier = b.comment(
                    "Scales every victim-scoped cooldown below. Above 1 means muggings more often (the",
                    "windows get shorter); below 1 means less often.")
                    .defineInRange("muggingFrequencyMultiplier", 1.0D, 0.1D, 10.0D);
            playerMugProtectionTicks = b.comment(
                    "How long after any mugging, successful or not, no thief may rob this player again.",
                    "30 in-game minutes by default.")
                    .defineInRange("playerMugProtectionTicks", 36000, 0, 1_728_000);
            respawnMugProtectionTicks = b.comment("Grace period after respawning.")
                    .defineInRange("respawnMugProtectionTicks", 6000, 0, 1_728_000);
            loginMugProtectionTicks = b.comment("Grace period after logging in.")
                    .defineInRange("loginMugProtectionTicks", 1200, 0, 1_728_000);
            releaseMugProtectionTicks = b.comment("Grace period after release from a cell or from custody.")
                    .defineInRange("releaseMugProtectionTicks", 12000, 0, 1_728_000);
            thiefVictimRepeatCooldownTicks = b.comment(
                    "How long before the same thief may rob the same player again. Longer than the",
                    "shared protection on purpose: being robbed twice by a face you recognise is the",
                    "part that reads as harassment.")
                    .defineInRange("thiefVictimRepeatCooldownTicks", 72000, 0, 1_728_000);
            maxMuggingsPerPlayerPerDay = b.comment(
                    "Most muggings one player may suffer in an in-game day. Only completed muggings",
                    "count. 0 disables the cap.")
                    .defineInRange("maxMuggingsPerPlayerPerDay", 2, 0, 64);
            maxActiveThievesPerJurisdiction = b.comment(
                    "Most thieves one village may have at once. The assignment cooldown throttles how",
                    "often a village produces one; this is the count nothing used to keep.")
                    .defineInRange("maxActiveThievesPerJurisdiction", 2, 0, 64);
            b.pop();

            b.comment(
                    "What a fence charges. Karma and Heat are deliberately not collapsed into one",
                    "number: Karma says whether the player is one of us, Heat says how much attention",
                    "doing business with them attracts, and a notorious outlaw the guards are actively",
                    "hunting pays the surcharge despite the discount.")
                    .push("fence");
            fenceMaxKarmaDiscount = b.comment(
                    "Largest discount criminal standing earns, at the Red band threshold. 0.25 = 25% off.")
                    .defineInRange("maxKarmaDiscount", 0.25D, 0.0D, 1.0D);
            fenceMaxHeatMarkup = b.comment(
                    "Largest surcharge Heat adds, at the Wanted threshold. Stacks with the discount above.")
                    .defineInRange("maxHeatMarkup", 0.35D, 0.0D, 1.0D);
            fenceWantedMarkup = b.comment("Flat surcharge added on top while the player is Wanted.")
                    .defineInRange("wantedMarkup", 0.20D, 0.0D, 1.0D);
            fenceMinimumPriceMultiplier = b.comment(
                    "Floor on the combined multiplier. Must be below maximumPriceMultiplier.")
                    .defineInRange("minimumPriceMultiplier", 0.55D, 0.05D, 1.0D);
            fenceMaximumPriceMultiplier = b.comment("Ceiling on the combined multiplier.")
                    .defineInRange("maximumPriceMultiplier", 2.50D, 1.0D, 10.0D);
            fenceBuyPriceRatio = b.comment(
                    "What a fence pays for goods, as a fraction of what it sells them for. Always",
                    "resolved to strictly less than the sale price, so buying and re-selling the same",
                    "item can never turn a profit.")
                    .defineInRange("buyPriceRatio", 0.5D, 0.05D, 0.95D);
            fenceDefaultBasePrice = b.comment(
                    "Price used for contraband that a tag names but no fence_prices file gives a value.")
                    .defineInRange("defaultBasePrice", 8, 1, 100000);
            fenceOfferCount = b.comment("How many trades one fence offers at a time.")
                    .defineInRange("offerCount", 6, 1, 12);
            fenceOfferMaxUses = b.comment(
                    "How many times one of a fence's trades may be repeated before that stock runs out.",
                    "Uses are persisted per fence and survive closing the screen, relogging and a",
                    "restart; they reset when the fence restocks.")
                    .defineInRange("offerMaxUses", 8, 1, 4096);
            fenceRestockIntervalDays = b.comment(
                    "In-game days a fence keeps the same stock. 0 re-rolls it every time it is opened.")
                    .defineInRange("restockIntervalDays", 1, 0, 30);
            b.pop();
            b.pop();

            b.comment(
                    "Prices on the heads of outlaws, and how they may be collected.",
                    "",
                    "A bounty is priced off the ledger, not off the kill: what somebody is worth is what",
                    "they have outstanding. Payment is keyed on (target, warrant, revision), so one",
                    "wanted state pays exactly once however many times the target dies.")
                    .push("bounty");
            bountyEnabled = b.define("enabled", true);
            baseBounty = b.comment("What a freshly Wanted outlaw is worth before their record is counted.")
                    .defineInRange("baseBounty", 8, 0, 1_000_000);
            minBounty = b.comment("Floor on the payout. A bounty worth nothing is a bounty nobody hunts.")
                    .defineInRange("minBounty", 1, 0, 1_000_000);
            maxBounty = b.comment("Ceiling on the payout, so a career criminal is not a jackpot.")
                    .defineInRange("maxBounty", 128, 0, 1_000_000);
            severityRewardScale = b.comment("Multiplier on the Heat of the target's unresolved cases.")
                    .defineInRange("severityRewardScale", 2.0D, 0.0D, 100.0D);
            fineRewardShare = b.comment("Fraction of the target's outstanding fines folded into the price.")
                    .defineInRange("fineRewardShare", 0.25D, 0.0D, 1.0D);
            repeatOffenderBonus = b.comment("Added per warrant already closed against the target.")
                    .defineInRange("repeatOffenderBonus", 4, 0, 100_000);
            payForKills = b.comment("Whether killing a bounty-eligible outlaw pays.")
                    .define("payForKills", true);
            payForAliveCapture = b.comment(
                    "Whether taking a bounty-eligible outlaw alive pays. This is also the switch that",
                    "makes restraining one a citizen's arrest rather than a kidnapping: with it off,",
                    "cuffing an outlaw is the crime it has always been.")
                    .define("payForAliveCapture", true);
            killMultiplier = b.defineInRange("killMultiplier", 1.0D, 0.0D, 10.0D);
            aliveCaptureMultiplier = b.comment(
                    "Alive is worth more than dead by default, which is the entire reason the restraint",
                    "and jail mechanics are worth a hunter's trouble.")
                    .defineInRange("aliveCaptureMultiplier", 1.25D, 0.0D, 10.0D);
            bountyKarmaReward = b.comment("Karma granted to the claimant. Bounty hunting is lawful work.")
                    .defineInRange("karmaReward", 2, 0, 50);
            redBandBountyEligible = b.comment(
                    "Whether a Red-band player with no Wanted status can carry a bounty. Off by default:",
                    "a reputation is not a warrant, and redIsLegalTarget already decides whether it is",
                    "grounds for force.")
                    .define("redBandEligible", false);
            claimRetentionDays = b.comment("In-game days a paid claim is remembered before it is forgotten.")
                    .defineInRange("claimRetentionDays", 30, 1, 3650);
            bountyDeliveryRadius = b.comment(
                    "How close a hunter holding an outlaw must bring them to a guard for the arrest to",
                    "count as a delivery.")
                    .defineInRange("deliveryRadius", 4.0D, 1.0D, 16.0D);
            enableBountyGuards = b.comment(
                    "Whether settlements with an open bounty against an online outlaw dispatch elite temporary",
                    "town guards in netherite gear to pursue and capture them alive.")
                    .define("enableBountyGuards", true);
            bountyGuardsPerParty = b.comment(
                    "How many elite guards are dispatched per pursuit party. At most one party pursues a",
                    "warrant at any time.")
                    .defineInRange("bountyGuardsPerParty", 2, 1, 4);
            bountyMaxActiveParties = b.comment(
                    "Server-wide ceiling on active dispatched bounty guard parties across all dimensions.")
                    .defineInRange("bountyMaxActiveParties", 4, 1, 32);
            bountyDispatchIntervalTicks = b.comment(
                    "How often (ticks; 400 = 20 seconds) the server checks eligible bounties for guard dispatch.")
                    .defineInRange("bountyDispatchIntervalTicks", 400, 100, 24000);
            bountySearchDurationTicks = b.comment(
                    "How long (ticks; 600 = 30 seconds) dispatched bounty guards search the outlaw's last known",
                    "position after losing line of sight before withdrawing.")
                    .defineInRange("bountySearchDurationTicks", 600, 100, 6000);
            bountyPursuitCooldownTicks = b.comment(
                    "Cooldown (ticks; 6000 = 5 minutes) after an outlaw evades pursuit or is released from an",
                    "undeliverable escort before another party may be dispatched.")
                    .defineInRange("bountyPursuitCooldownTicks", 6000, 600, 172800);
            bountyGuardHealth = b.comment("Maximum health of each dispatched elite bounty guard.")
                    .defineInRange("bountyGuardHealth", 40.0D, 20.0D, 200.0D);
            bountyCaptureHealthFraction = b.comment(
                    "Fraction of actual maximum health at or below which a dispatched bounty guard's blow",
                    "subdues the outlaw alive into an escapable pre-intake escort instead of killing them.",
                    "Set to 0.0 to disable live subdual by dispatched bounty guards.")
                    .defineInRange("bountyCaptureHealthFraction", 0.25D, 0.0D, 0.90D);
            bountyEscortDurationTicks = b.comment(
                    "Online server ticks (6000 = 5 minutes minimum at 20 TPS) a captured outlaw walks under",
                    "bounty guard escort with a chance to struggle free or be rescued before intake commits",
                    "at the issuing settlement.")
                    .defineInRange("bountyEscortDurationTicks", 6000, 6000, 72000);
            bountyStruggleRequiredInputs = b.comment(
                    "Sustained valid alternating Attack/Use inputs required for a solo prisoner to break free",
                    "from a bounty escort (~30-45 seconds normal; progresses twice as fast when escorts are",
                    "distracted in combat).")
                    .defineInRange("bountyStruggleRequiredInputs", 76, 16, 400);
            bountyEscapeGraceTicks = b.comment(
                    "Recapture grace period (ticks; 2400 = 2 minutes) after breaking free or being rescued from",
                    "a bounty escort, preventing an immediate fresh five-minute capture loop.")
                    .defineInRange("bountyEscapeGraceTicks", 2400, 400, 72000);
            b.pop();

            b.comment("Player guard service (0.8.0 review G). An explicit, revocable commission to keep the",
                            "peace in one village: tasks, lawful powers within them, rewards for verified outcomes.",
                            "A badge is presentation only; the server's commission record is the authority.")
                    .push("guardService");
            guardServiceEnabled = b.comment("Whether players may enrol as village guards at all.")
                    .define("enabled", true);
            guardRequiredStanding = b.comment(
                    "Lowest standing a recruit needs in the village: LAWFUL or NEUTRAL (default). An Outlaw never",
                    "qualifies, and nobody with an open arrest, a capital sentence or a local open case does.")
                    .define("requiredStanding", "NEUTRAL");
            guardDutyEndsOnLogout = b.comment(
                    "Whether going offline ends a guard's duty. The commission itself persists either way.")
                    .define("dutyEndsOnLogout", true);
            guardMaxOpenTasksPerVillage = b.comment("How many open tasks one village's board holds at most.")
                    .defineInRange("maxOpenTasksPerVillage", 8, 1, 64);
            guardPatrolCooldownTicks = b.comment(
                    "Minimum ticks between two rewarded patrols by one guard. Standing still on duty earns",
                    "nothing; a patrol pays only when every waypoint is visited.")
                    .defineInRange("patrolCooldownTicks", 12000, 1200, 240000);
            guardPatrolWaypoints = b.comment("How many waypoints a patrol route has.")
                    .defineInRange("patrolWaypoints", 4, 2, 8);
            guardRewardPatrol = b.comment("Reward (in active currency units) for a completed patrol.")
                    .defineInRange("rewardPatrol", 2, 0, 64);
            guardRewardHandover = b.comment(
                    "Reward (in active currency units) for delivering a lawfully captured suspect into a cell. Never paid for a",
                    "cooperative re-arrest of the same person, a prisoner moved between cells, or a crime the",
                    "officer or an accomplice caused.")
                    .defineInRange("rewardHandover", 6, 0, 64);
            guardRewardRecovery = b.comment("Reward (in active currency units) for returning somebody else's stolen goods to their escrow.")
                    .defineInRange("rewardRecovery", 4, 0, 64);
            guardRewardRescue = b.comment("Reward (in active currency units) for rescuing a captive held by somebody else.")
                    .defineInRange("rewardRescue", 8, 0, 64);
            guardRewardInvestigation = b.comment("Reward (in active currency units) for closing an investigation task with a witness account.")
                    .defineInRange("rewardInvestigation", 3, 0, 64);
            guardTaskExpiryTicks = b.comment("How long an accepted task stays open before it lapses.")
                    .defineInRange("taskExpiryTicks", 48000, 2400, 1_000_000);
            b.pop();

            b.comment("Evidence attachments (0.8.0 review I). What can be inspected and submitted to a case:",
                            "witness accounts, recovered goods, verified scenes, notes, and optional Evidence or",
                            "Exposure material. An attachment supports an investigation; it never authorises an arrest.")
                    .push("evidence");
            evidenceEnabled = b.comment("Whether evidence may be attached to cases.")
                    .define("enabled", true);
            evidenceMaxPerCase = b.comment("Most attachments one case holds.")
                    .defineInRange("maxAttachmentsPerCase", 16, 1, 64);
            evidenceMaxTotal = b.comment("Most attachments the world keeps; the oldest expired ones go first.")
                    .defineInRange("maxAttachments", 2048, 64, 65536);
            evidenceRetentionDays = b.comment(
                    "In-game days an attachment is kept after its case is closed. Cleanup never changes a case's",
                    "disposition.")
                    .defineInRange("retentionDays", 60, 1, 3650);
            exposureAdapter = b.comment(
                    "Whether a verified Exposure capture (1.7.7's server-side frame event) may be attached to a case.",
                    "Off: photographs can still be attached as items, which are claims. There is no Evidence mod",
                    "adapter: no build of it was verified, so its samples are attachable as items only.")
                    .define("exposureAdapter", true);
            b.pop();

            b.comment("The field guide (0.8.0 review B).").push("guide");
            guideDiscoveryNotice = b.comment(
                    "Whether a player is told once, on their first join, that /crime guide opens the field guide.",
                    "Nothing is given; the notice is remembered so it never repeats.")
                    .define("discoveryNotice", true);
            b.pop();

            b.push("jail");
            enableFines = b.define("enableFines", true);
            enableBail = b.comment(
                    "Let a jailed player buy out the rest of a sentence. Off is the historical default and",
                    "keeps a sentence something you serve rather than something you price.")
                    .define("enableBail", false);
            bailCostPerMinute = b.comment("Currency units charged per remaining real minute of sentence.")
                    .defineInRange("bailCostPerMinute", 4, 0, 100_000);
            bailMinServedFraction = b.comment(
                    "Fraction of the sentence that must already be served before bail is offered. 0 lets a"
                            + " sentence be bought out the instant it starts.")
                    .defineInRange("bailMinServedFraction", 0.25, 0.0, 1.0);
            maxCaptivityRealMinutes = b.comment("Hard real-online-time ceiling on how long any player can be held.")
                    .defineInRange("maxCaptivityRealMinutes", 360, 1, 100_000);
            jailContainmentMode = b.comment(
                    "How a jail holds its prisoners. Applies to every sentence, including those already being",
                    "served. CONTAINMENT (default): a prisoner cannot break blocks inside their jail region, and",
                    "one who gets out another way is put back. PHYSICAL: a prisoner may break their way out of",
                    "an assigned jail or a built holding cell, and walking out is a jailbreak -- one charge, the",
                    "escaped flag, guards pursue, the sentence pauses -- with no teleport back. REINFORCED",
                    "behaves as CONTAINMENT. In every mode worn restraints that forbid mining, locks, and the",
                    "prison reinforced-block settings still refuse a break, and walking out through a cell door",
                    "whose padlock was picked or opened is an escape. A built cell's blocks never drop.")
                    .defineEnum("jailContainmentMode", JailContainmentMode.CONTAINMENT);
            maxJailCommandTicks = b.comment("Upper clamp on a /crime jail sentence (online ticks; 72000 = 1 online hour).")
                    .defineInRange("maxJailCommandTicks", 72000, 1, 100_000_000);
            jailRadiusDefault = b.comment("Default jail-region radius for /crime assignjail and the fallback.")
                    .defineInRange("jailRadiusDefault", 8, 1, 64);
            buildHoldingCell = b.comment(
                    "When no jail anchor is assigned and no fallback is configured, build a temporary",
                    "holding cell near the arrest -- reinforced stone and bars around a padlocked cell",
                    "door -- and take it down again on release, restoring every block it replaced. The",
                    "padlock can be picked, from outside or through the door; a prisoner who then walks",
                    "out has escaped, and the cell comes down without a release. Off means an arrest with",
                    "nowhere to put the prisoner is refused instead, and surrender does nothing until an",
                    "operator runs /crime assignjail.")
                    .define("buildHoldingCell", true);
            holdingCellSearchRadius = b.comment(
                    "How far (blocks) from the arrest to look for ground clear enough to build a cell on.")
                    .defineInRange("holdingCellSearchRadius", 24, 4, 96);
            holdingCellLifetimeTicks = b.comment(
                    "Hard ceiling on how long a built holding cell may stand, in game ticks (24000 = one",
                    "Minecraft day). This is the leak guard: a player who is arrested and never logs in",
                    "again would otherwise leave a cage in somebody's village for the life of the save.")
                    .defineInRange("holdingCellLifetimeTicks", 1_728_000, 1200, 100_000_000);
            holdingCellOfflineRetentionTicks = b.comment(
                    "How long past holdingCellLifetimeTicks a cell still holding an offline prisoner's live",
                    "sentence is kept (0.8.0 review R07). A cell whose sentence is being served by somebody online",
                    "or loaded is never taken down by the lifetime sweep. After this, the sentence is moved to",
                    "administrative recovery: the prisoner is released at their next login with their cases",
                    "still open, never charged with an escape the server caused. 0 recovers at the lifetime.")
                    .defineInRange("holdingCellOfflineRetentionTicks", 3_456_000, 0, 100_000_000);
            fineHelp = b.comment("Allow a nearby player to voluntarily settle an eligible fine after a request.")
                    .define("fineHelp", false);
            familyFineLimit = b.comment("Maximum fine a willing MCA friend or relative can cover once per game day.",
                    "Requires fineHelp. Never spends more than half the household savings. Zero disables NPC help.")
                    .defineInRange("familyFineLimit", 0, 0, 1000000);
            casePetitions = b.comment("Allow appeals and pardon requests for unresolved non-capital prison cases.",
                    "Review lasts one game day. Filing does not stop a sentence. Independent level 3 operators decide,",
                    "and the mayor or ruler of the village concerned when mayorPrisonManagement is on.")
                    .define("casePetitions", false);
            prisonVisits = b.comment("Allow supervised visits at the outside entrance during daylight.",
                    "Players must consent. Staff must approve. Disabling cancels pending and active visits.")
                    .define("prisonVisits", false);
            depositBail = b.comment("Allow prisoners to ask for release on a returnable deposit until a hearing.",
                    "Separate from the buy-out at the jail. The charges stay open and the rest of the term is still owed.")
                    .define("depositBail", false);
            jailerGrantsBail = b.comment("Let a jailer agree to bail on rounds. Otherwise a local mayor or level 3 operator decides.",
                    "Requires depositBail and jailerRounds.")
                    .define("jailerGrantsBail", true);
            bailDepositMultiplier = b.comment("Deposit as a multiple of bailCostPerMinute for the time still to serve,",
                    "kept between bailMin and bailMax.")
                    .defineInRange("bailDepositMultiplier", 2.0, 0.0, 100.0);
            bailHearingDays = b.comment("Game days a prisoner on bail has to come back to the prison entrance.",
                    "The deadline waits for a prisoner who is offline.")
                    .defineInRange("bailHearingDays", 3, 1, 100);
            bailBreachDays = b.comment("Game days after a missed hearing in which that player is refused bail.")
                    .defineInRange("bailBreachDays", 30, 0, 3650);
            kingdomsJustice = b.comment("Read MCA: Kingdoms for rulers, royal officers and wars when it is installed.",
                    "Rulers also need mayorPrisonManagement. No effect without MCA: Kingdoms.")
                    .define("kingdomsJustice", true);
            prisonPickProgress = b.comment("Progress for each successful lockpick alignment on a registered cell door.",
                    "A smaller gain makes picking harder. The global lockpicking switch still applies.")
                    .defineInRange("prisonPickProgress", 6, 1, 10);
            prisonKeys = b.comment("Loan one minute of local cell-door access at a Warden's Desk to a held key ring.",
                    "Operators and local mayors may use facility doors. Guards need an active linked transfer.")
                    .define("prisonKeys", false);
            prisonRepairService = b.comment("Offer prison repair deliveries at a Warden's Desk independently of Townstead.",
                    "The existing Townstead community service setting also enables these contracts.")
                    .define("prisonRepairService", false);
            jailerMeals = b.comment("On rounds, serve hungry players plain bread from an unlocked barrel named mcacrime:meals",
                    "directly under the assigned desk. No food is taken when this is disabled.")
                    .define("jailerMeals", false);
            jailerRounds = b.comment("Allow adult MCA jailers to inspect a nearby prison during native work hours.",
                    "The desk must be within 16 blocks of exactly one active prison entrance.")
                    .define("jailerRounds", true);
            blueprintPrisonSync = b.comment("Register buildings MCA's Blueprint calls a prison, and follow later edits to them.",
                    "Nothing is built or demolished. A second prison waits for a decision before it takes anybody.",
                    "Has no effect under LEGACY_TEMPORARY or while automatic commissioning is off for the world.")
                    .define("blueprintPrisonSync", true);
            mayorPrisonManagement = b.comment("Allow MCA mayors and monarchs to manage the prisons of the village they stand in.",
                    "Operators retain exclusive access to permanent registration deletion.")
                    .define("mayorPrisonManagement", false);
            autoCommissionVillageJails = b.comment(
                    "Whether a settlement in a world whose jail provisioning prefers permanent jails gets one",
                    "native Crime-built jail in a bounded commissioning pass before anybody is arrested (0.8.0+).",
                    "Turning either this or world '/crime facility autocommission' off stops all automatic placement,",
                    "including queued work, while leaving existing jails, manual facilities and active sentences intact.",
                    "Pre-existing worlds stay opted out unless an operator commissions them or starts",
                    "'/crime facility backfill start'. buildHoldingCell = false preserves its global",
                    "no-automatic-building meaning on upgrade.")
                    .define("autoCommissionVillageJails", true);
            villageWhitelist = b.comment(
                    "Optional allowlist of canonical village structure registry IDs ('namespace:path' or",
                    "'namespace:*') eligible for permanent jail construction. Empty allows all safe supported",
                    "villages not excluded by datapack rules or villageBlacklist. When nonempty, unknown or",
                    "structureless settlements are also skipped.")
                    .defineListAllowEmpty("villageWhitelist", List.<String>of(), o -> o instanceof String);
            villageBlacklist = b.comment(
                    "Deny-list of canonical village structure registry IDs ('namespace:path' or 'namespace:*')",
                    "excluded from permanent jail construction. Takes precedence over villageWhitelist.",
                    "Integrated Villages Airship Villages are already denied construction by default via",
                    "village_rules/overhauls.json independently of this list.")
                    .defineListAllowEmpty("villageBlacklist", List.<String>of(), o -> o instanceof String);
            commissionSearchRadius = b.comment(
                    "Base radius (blocks) from a settlement's centre the commissioning pass searches for a valid",
                    "plot (widened automatically for large modded town bounds).")
                    .defineInRange("commissionSearchRadius", 40, 8, 128);
            permanentCellsPerJail = b.comment(
                    "How many independently reservable cells a Crime-built jail has: 1 or 2.")
                    .defineInRange("permanentCellsPerJail", 2, 1, 2);
            emergencyTemporaryFallback = b.comment(
                    "Under PREFER_PERMANENT, whether an arrest with no free permanent cell may still build a",
                    "temporary holding cell (subject to buildHoldingCell). Turning this off leaves permanent",
                    "village commissioning working while refusing temporary cages. PERMANENT_ONLY never builds one.")
                    .define("emergencyTemporaryFallback", true);
            sentenceBaseTicks = b.comment("Fixed part of a sentence, in online ticks (1200 = one online minute).")
                    .defineInRange("sentenceBaseTicks", 1200, 0, 100_000_000);
            sentenceTicksPerHeat = b.comment("Added sentence length per point of Heat at the time of arrest.")
                    .defineInRange("sentenceTicksPerHeat", 30, 0, 1_000_000);
            repeatSentenceTicks = b.comment("Extra ticks per prior served term for the same local offense. Zero disables repeat sentencing.")
                    .defineInRange("repeatSentenceTicks", 0, 0, 1000000);
            repeatSentenceCapTicks = b.comment("Maximum total extra ticks per fresh term, also subject to maxJailCommandTicks.")
                    .defineInRange("repeatSentenceCapTicks", 1200, 0, 1000000);
            repeatSentenceWindowDays = b.comment("Look back this many Minecraft days at arrest. Count only terms served before the new offense.")
                    .defineInRange("repeatSentenceWindowDays", 30, 1, 3650);
            sentenceTicksPerCharge = b.comment("Added sentence length per outstanding charge being answered for.")
                    .defineInRange("sentenceTicksPerCharge", 200, 0, 1_000_000);
            arrestEscortTimeoutTicks = b.comment(
                    "How long a guard is given to walk an arrested player to the cell before the arrest",
                    "completes by teleport instead. An escort that cannot finish must never be able to",
                    "strand a player outside a cell with a sentence already running.")
                    .defineInRange("arrestEscortTimeoutTicks", 600, 0, 24000);
            escortTetherBlocks = b.comment(
                    "How far an arrested player may get from their escort before the arrest is abandoned",
                    "and they are marked resisting instead. Running from a surrender is a decision, so it",
                    "gets a consequence rather than a teleport back, which would read as a bug.")
                    .defineInRange("escortTetherBlocks", 16.0, 4.0, 64.0);
            escortLeashBlocks = b.comment(
                    "Soft radius: past this many blocks from the escorting guard an arrested player is",
                    "pulled back toward them. It is what makes the escort a lead rather than a suggestion.",
                    "Must stay comfortably below escortTetherBlocks, or the escort is abandoned before the",
                    "leash ever engages.")
                    .defineInRange("escortLeashBlocks", 5.0, 1.0, 32.0);
            escortSpeedPenalty = b.comment(
                    "How much of a restrained player's movement speed is taken away, as a fraction.",
                    "0.35 = they move at 65% of normal. Applied as an attribute modifier rather than a",
                    "potion effect, so it is not visible, not dispellable with milk, and emits no particles.")
                    .defineInRange("escortSpeedPenalty", 0.35, 0.0, 0.9);
            escortWalkSpeed = b.comment(
                    "Walking pace relative to normal villager navigation. MCA's raw navigation multiplier",
                    "is halved, with an effective movement cap; the guard waits before the lead gets taut.")
                    .defineInRange("escortWalkSpeed", 0.9, 0.1, 2.0);
            escortNavigationIntervalTicks = b.comment(
                    "How often the escort reissues its walk order. MCA villagers run their own brain, so a",
                    "navigation order issued every tick fights it and the guard visibly stutters; this is",
                    "reissued on a cadence and whenever the previous path finishes.")
                    .defineInRange("escortNavigationIntervalTicks", 20, 1, 200);
            escortStuckScans = b.comment(
                    "How many consecutive escort scans may pass without either guard or prisoner moving toward the",
                    "next part of the route before intake completes by teleport. Detours count as progress.",
                    "This is the door, terrain and",
                    "pathfinding failsafe: a guard that cannot find its way must never be able to cancel a",
                    "sentence, only to finish it less gracefully.")
                    .defineInRange("escortStuckScans", 6, 1, 100);
            restrainedPlayerRestrictions = b.comment(
                    "While restrained, suppress attacking, interacting, breaking blocks, jumping, mounting,",
                    "and sprinting. Off leaves the escort and the visuals intact but lets a cuffed player",
                    "act normally, for servers that find the restriction too heavy-handed.")
                    .define("restrainedPlayerRestrictions", true);
            arrestRecoveryTicks = b.comment(
                    "How long, in online ticks, guards stand down after an arrest could not be completed",
                    "-- no cell, no sentence, or nowhere to put the prisoner. This is a state the arrest",
                    "genuinely reached, not a cooldown on the confrontation screen: without it a guard that",
                    "just failed to arrest somebody re-opens the same screen on the next scan and fails",
                    "again, which is what the repeating confrontation menu actually was.")
                    .defineInRange("arrestRecoveryTicks", 200, 20, 24000);
            adminReleaseRecoveryTicks = b.comment(
                    "How long, in online ticks, guards stand down after an operator's /crime release or a jail",
                    "that no longer exists frees a prisoner (0.7.7). Neither forgives anything -- the charges",
                    "are released from the sentence and assessed again by a later arrest -- but without a",
                    "pause the guards on the doorstep would put the player straight back into the custody",
                    "the operator just ended. 0 leaves only the ordinary arrest recovery.")
                    .defineInRange("adminReleaseRecoveryTicks", 2400, 0, 72000);
            jailAssignedMaxDistance = b.comment(
                    "How far (blocks) an operator-assigned jail may be from an arrest and still be used.",
                    "0 means unlimited, which is the historical behaviour and means a single",
                    "/crime assignjail anywhere in a dimension captures every arrest in it and permanently",
                    "suppresses holding-cell construction. Beyond this distance the arrest builds or falls",
                    "back locally instead. /crime jail is never distance-limited.")
                    .defineInRange("jailAssignedMaxDistance", 256.0, 0.0, 10_000.0);
            jailFallbackEnabled = b.comment("If true, jail at jailFallbackPos when no anchor is assigned (instead of refusing).")
                    .define("jailFallbackEnabled", false);
            jailFallbackPos = b.comment("Fallback jail position [x, y, z], used only when jailFallbackEnabled.")
                    .defineList("jailFallbackPos", List.of(0, 64, 0), o -> o instanceof Integer);
            jailFallbackDim = b.comment("Dimension id for the fallback jail position.")
                    .define("jailFallbackDim", "minecraft:overworld");
            b.pop();

            b.push("fines");
            fineBase = b.comment("Flat cost of a fine in currency units, before the per-Heat term.")
                    .defineInRange("fineBase", 8, 0, 1_000_000);
            finePerHeat = b.comment("Extra currency units charged per point of Heat.")
                    .defineInRange("finePerHeat", 1, 0, 1_000_000);
            jailableHeatThreshold = b.comment("At/above this Heat a fine is refused — the offender must serve jail or surrender.")
                    .defineInRange("jailableHeatThreshold", 80, 1, 1_000_000);
            blueFineMultiplier = b.comment("Fine multiplier for Blue (lawful) offenders.")
                    .defineInRange("blueFineMultiplier", 0.5, 0.0, 10.0);
            redCanPayFine = b.comment("If false, Red (outlaw) players must /crime surrender before they can pay a fine.")
                    .define("redCanPayFine", false);
            maxCasesPerFinePayment = b.comment(
                    "How many separate cases one fine payment may settle when it is not paying everything",
                    "off at once. Kept small so a single payment cannot quietly clear a long history.")
                    .defineInRange("maxCasesPerFinePayment", 3, 1, 20);
            b.pop();

            b.push("surrender");
            surrenderNearRadius = b.comment("How close (blocks) a guard / jail / Blue player must be to surrender.")
                    .defineInRange("surrenderNearRadius", 8.0, 1.0, 64.0);
            surrenderHeatReduction = b.comment("Heat removed on surrender (also forced below the jailable threshold).")
                    .defineInRange("surrenderHeatReduction", 30, 0, 1_000_000);
            surrenderSentenceReductionPct = b.comment("Percent of a remaining jail sentence waived on surrender.")
                    .defineInRange("surrenderSentenceReductionPct", 25, 0, 100);
            b.pop();

            b.push("entities");
            protectedEntities = b.comment("Extra entity IDs (or #tags) treated as protected victims, beyond MCA villagers.")
                    .defineList("protectedEntities", List.of(), o -> o instanceof String);
            responderEntities = b.comment("Extra entity IDs (or #tags) treated as law responders, beyond MCA guards.")
                    .defineList("responderEntities", List.of(), o -> o instanceof String);
            b.pop();

            b.push("weaponTrigger");
            weaponTriggerEnabled = b.comment(
                    "Legacy toggle (deprecated in 0.8.1, default false): right-clicking an MCA villager",
                    "with a weapon no longer hijacks MCA's villager interaction screen. Open the Crime",
                    "menu from the 'Crime' button on MCA's interaction menu or via key.mcacrime.crime_menu.")
                    .define("enabled", false);
            weaponTriggerRequireSneak = b.comment("Require sneaking as well as a weapon before the menu opens.")
                    .define("requireSneak", false);
            weaponTriggerAllowOffHand = b.comment("Also open the menu for an off-hand weapon interaction.")
                    .define("allowOffHand", true);
            requireWeaponForCrimeMenu = b.comment(
                    "Require a drawn weapon for coercive entries in the Crime menu, however it was reached.",
                    "Peaceful options such as apologies remain reachable with empty hands. Turning this",
                    "off removes the menu weapon gate; individual action requirements still apply.")
                    .define("requireWeaponForCrimeMenu", true);
            b.pop();

            b.push("weapons");
            weaponWhitelist = b.comment(
                    "Items always treated as weapons. Entries are 'namespace:path' for an item or",
                    "'#namespace:path' for an item tag. No wildcards.",
                    "This list is COMMON config and is not synced: a client whose list differs from the",
                    "server's will mispredict the swing (the server still decides).")
                    .defineList("whitelist", List.of(), o -> o instanceof String);
            weaponBlacklist = b.comment(
                    "Items never treated as weapons, even if auto-detection or the whitelist would match.",
                    "Same 'namespace:path' / '#namespace:path' form; the blacklist always wins.")
                    .defineList("blacklist", List.of(), o -> o instanceof String);
            weaponAutoDetect = b.comment(
                    "Classify unlisted items automatically (swords, axes, tridents, bows, crossbows, guns).",
                    "Off means only the whitelist and the mcacrime:weapons tag count as weapons.")
                    .define("autoDetect", true);
            weaponAutoDetectMinAttackDamage = b.comment(
                    "Last-resort melee threshold: an unlisted item granting at least this much bonus attack",
                    "damage counts as a weapon. Vanilla's wooden sword grants 3.")
                    .defineInRange("autoDetectMinAttackDamage", 3.0, 0.0, 100.0);
            weaponGunKeywords = b.comment(
                    "Substrings in an item's registry path that mark it as a gun, for mods this list has",
                    "never heard of.")
                    .defineList("gunKeywords", List.of("gun", "rifle", "pistol", "revolver", "shotgun", "musket",
                            "blunderbuss", "smg", "carbine", "sniper", "launcher", "minigun"),
                            o -> o instanceof String);
            weaponMods = b.comment(
                    "Namespaces whose non-stackable, non-block items are assumed to be guns. These defaults",
                    "are editable guesses at the common gun mods, not a verified list.")
                    .defineList("weaponMods", List.of("tacz", "cgm", "pointblank", "scguns", "mwc"),
                            o -> o instanceof String);
            mugRequiresWeapon = b.comment("Mugging requires a weapon in one of your hands.")
                    .define("mugRequiresWeapon", true);
            b.pop();

            b.push("ransom");
            ransomCooldownPerVictimTicks = b.defineInRange("ransomCooldownPerVictimTicks", 24000, 0, 10_000_000);
            ransomCooldownPerVillageTicks = b.defineInRange("ransomCooldownPerVillageTicks", 12000, 0, 10_000_000);
            ransomCooldownPerFamilyTicks = b.defineInRange("ransomCooldownPerFamilyTicks", 24000, 0, 10_000_000);
            ransomBaseAmount = b.comment("Base ransom in currency units, before per-relationship multipliers.")
                    .defineInRange("ransomBaseAmount", 16, 0, 1_000_000);
            ransomSpouseMultiplier = b.comment("Per-payer-tier ransom multipliers (spouse pays most; see payer priority in spec §8.5).")
                    .defineInRange("ransomSpouseMultiplier", 2.0, 0.0, 100.0);
            ransomParentMultiplier = b.defineInRange("ransomParentMultiplier", 1.5, 0.0, 100.0);
            ransomChildMultiplier = b.defineInRange("ransomChildMultiplier", 1.5, 0.0, 100.0);
            ransomSiblingMultiplier = b.defineInRange("ransomSiblingMultiplier", 1.2, 0.0, 100.0);
            ransomRelativeMultiplier = b.defineInRange("ransomRelativeMultiplier", 1.0, 0.0, 100.0);
            ransomVillageMultiplier = b.comment("Multiplier for the village-authority fallback ransom (the lower-value downgrade).")
                    .defineInRange("ransomVillageMultiplier", 0.75, 0.0, 100.0);
            enableVillageRansomFallback = b.comment("If no family payer can be found, fall back to a lower-value village-authority ransom (spec §8.5).")
                    .define("enableVillageRansomFallback", true);
            enableCloseFriendTier = b.comment("MCA has no NPC-to-NPC friendship edge; this tier is off by default and degrades to the village fallback.")
                    .define("enableCloseFriendTier", false);
            ransomDemandTtlTicks = b.comment("How long an open ransom demand stands before it expires.")
                    .defineInRange("ransomDemandTtlTicks", 12000, 0, 10_000_000);
            villageTreasuryInitialBalance = b.comment("Finite initial balance, in currency units, for a newly observed village treasury.")
                    .defineInRange("villageTreasuryInitialBalance", 64, 0, 1_000_000);
            enableNpcKidnapRansom = b.comment(
                    "When an NPC kidnapper holds a player captive, whether the captor issues a ransom demand to eligible relatives.")
                    .define("enableNpcKidnapRansom", true);
            enableNpcFamilyAutoPay = b.comment(
                    "When an NPC kidnapper demands ransom for a player, whether an eligible funded loyal NPC relative can pay automatically after a short response window.")
                    .define("enableNpcFamilyAutoPay", true);
            npcFamilyRansomResponseTicks = b.comment(
                    "Game ticks an eligible NPC family payer takes to respond and decide whether to pay an NPC kidnapping ransom.")
                    .defineInRange("npcFamilyRansomResponseTicks", 200, 20, 24000);
            npcRansomLoyaltyThreshold = b.comment(
                    "Minimum loyalty/affinity score required for an eligible NPC relative to willingly pay an NPC kidnapping ransom.")
                    .defineInRange("npcRansomLoyaltyThreshold", 20, -500, 500);
            villagerHouseholdSavingsInitial = b.comment(
                    "Finite initial balance in currency units seeded for an MCA villager's household savings purse (real funded account used for family ransom).")
                    .defineInRange("villagerHouseholdSavingsInitial", 48, 0, 1_000_000);
            villagerHouseholdSavingsMax = b.comment(
                    "Maximum household savings balance in currency units for a villager's real funded purse.")
                    .defineInRange("villagerHouseholdSavingsMax", 160, 0, 1_000_000);
            villagerHouseholdSavingsDailyIncome = b.comment(
                    "Household savings accrued per Minecraft day toward a villager's real funded purse.")
                    .defineInRange("villagerHouseholdSavingsDailyIncome", 8, 0, 100_000);
            b.pop();

            b.push("loot");
            dropVillagerEquipment = b.comment("Drop actual equipped items on MCA villager death, preserving item data and respecting vanishing enchantments. MCA owns carried inventory drops.")
                    .define("dropEquipment", true);
            dropVillagerTradeStock = b.comment("Drop one purchase worth of output from each unlocked, non-exhausted trade on MCA villager death, including fence goods. Respects doMobLoot.")
                    .define("dropTradeStock", true);
            maxTradeDeathDropStacks = b.comment("Maximum item stacks from trade stock per death. Bounds unusually large modded offers; equipment is separate.")
                    .defineInRange("maxTradeDropStacks", 128, 1, 4096);
            b.pop();

            b.push("mugging");
            enableMugging = b.define("enableMugging", true);
            muggingBaseLoot = b.comment("Currency units a villager 'pays' on a successful mugging.")
                    .defineInRange("muggingBaseLoot", 4, 0, 1_000_000);
            enableProfessionDeathDrops = b.comment("Legacy small profession drops for player kills, only when loot.dropTradeStock is disabled. Actual equipment and trade stock use the loot section.")
                    .define("enableProfessionDeathDrops", false);
            muggingChannelTicks = b.comment("Overt threat channel duration before a mugging resolves.")
                    .defineInRange("muggingChannelTicks", 60, 1, 6000);
            muggingAttemptCooldownTicks = b.comment("Same actor/victim cooldown, stamped when the threat begins.")
                    .defineInRange("muggingAttemptCooldownTicks", 24000, 0, 10_000_000);
            muggingVictimRecoveryTicks = b.defineInRange("muggingVictimRecoveryTicks", 12000, 0, 10_000_000);
            muggingFearMemoryTicks = b.defineInRange("muggingFearMemoryTicks", 168000, 0, 100_000_000);
            muggingPanicTicks = b.comment("How long the direct victim actively flees; long-term fear remains memory/dialogue only.")
                    .defineInRange("muggingPanicTicks", 600, 0, 100_000);
            muggingActorSuccessCapPerDay = b.defineInRange("muggingActorSuccessCapPerDay", 4, 0, 10000);
            muggingActorValueCapPerDay = b.defineInRange("muggingActorValueCapPerDay", 12, 0, 1_000_000);
            muggingVillageValueCapPerDay = b.defineInRange("muggingVillageValueCapPerDay", 24, 0, 1_000_000);
            muggingPurseCapacity = b.defineInRange("muggingPurseCapacity", 5, 0, 1000);
            muggingPurseInitialMax = b.defineInRange("muggingPurseInitialMax", 3, 0, 1000);
            muggingPurseDailyIncome = b.defineInRange("muggingPurseDailyIncome", 1, 0, 1000);
            allowHostileActionsAgainstChildren = b.comment("Hostile person-to-person actions against children are hidden by default.")
                    .define("allowHostileActionsAgainstChildren", false);
            allowGameplayCommandFallback = b.comment("Keep /crime gameplay actions as accessibility fallbacks; they use the same action service.")
                    .define("allowGameplayCommandFallback", true);
            b.pop();

            b.comment(
                    "Items an operator has made illegal to carry, and how guards find them.",
                    "",
                    "Off with an empty list by default: what counts as contraband is a pack's decision and",
                    "not this mod's, and a list that shipped with guesses in it would confiscate somebody's",
                    "inventory on first launch. Entries are 'namespace:path' for an item or '#namespace:path'",
                    "for an item tag -- '#mcacrime:illicit_goods' is the tag this mod ships as an example.")
                    .push("contraband");
            enableContraband = b.define("enableContraband", false);
            illegalItems = b.comment(
                    "The list itself. A malformed entry is dropped and reported rather than taking the",
                    "rest of the list with it; a tag that does not exist is dropped once tags are bound.")
                    .defineList("illegalItems", List.of(), o -> o instanceof String);
            contrabandHeat = b.comment(
                    "Heat one contraband charge adds, or -1 to use the crime type's own value.")
                    .defineInRange("contrabandHeat", -1, -1, 100000);
            contrabandKarma = b.comment(
                    "Karma one contraband charge applies, or -1 to use the crime type's own value.",
                    "A positive number here is still applied as the crime type would apply it.")
                    .defineInRange("contrabandKarma", -1, -1, 100000);
            perItemStackHeat = b.comment(
                    "Charge once per distinct illegal item found rather than once for the whole search.")
                    .define("perItemStackHeat", false);
            contrabandDiscoveryMode = b.comment(
                    "When a search may happen: GUARD_PATROL, ARREST_ONLY, or BOTH.")
                    .define("discoveryMode", "BOTH");
            contrabandSearchRadius = b.comment("How close a guard must be to search a player.")
                    .defineInRange("searchRadius", 4.0D, 1.0D, 16.0D);
            contrabandSearchIntervalTicks = b.comment(
                    "Server ticks between patrol search passes. Never per tick per player.")
                    .defineInRange("searchIntervalTicks", 40, 10, 1200);
            contrabandSearchLosTicksRequired = b.comment(
                    "Consecutive search passes a guard must have had line of sight for before it looks.",
                    "Measured in ticks of the pass interval, not in raw ticks.")
                    .defineInRange("searchLosTicksRequired", 40, 0, 1200);
            contrabandSearchChance = b.comment("Chance a qualifying guard actually searches on a pass.")
                    .defineInRange("searchChance", 0.15D, 0.0D, 1.0D);
            contrabandSearchRequiresSuspicion = b.comment(
                    "Only search players the guards already have a reason to stop. Off searches anybody.")
                    .define("searchRequiresSuspicion", true);
            contrabandIncludeEquipped = b.comment("Worn armour is searched.")
                    .define("includeEquipped", true);
            contrabandIncludeOffhand = b.comment("The offhand slot is searched.")
                    .define("includeOffhand", true);
            contrabandSearchNestedContainers = b.comment(
                    "Shulker boxes and bundles are opened. One level deep, hard-capped in code.")
                    .define("searchNestedContainers", true);
            contrabandRechargeTicks = b.comment(
                    "How long before the same unchanged haul may be charged again. An in-game day by",
                    "default, so carrying the same illegal item past ten guards is one crime.")
                    .defineInRange("rechargeTicks", 24000, 0, 1_728_000);
            confiscateOnDiscovery = b.comment(
                    "A guard takes what it finds. DESTRUCTIVE: confiscated items are removed from the",
                    "world and there is no recovery ledger for them.")
                    .define("confiscateOnDiscovery", false);
            b.pop();

            b.push("relationship");
            directVictimHeartLoss = b.comment("Hearts the victim loses toward an offender who harms/mugs/kills them (§10.1).")
                    .defineInRange("directVictimHeartLoss", 2, 0, 1000);
            familyHeartLoss = b.defineInRange("familyHeartLoss", 1, 0, 1000);
            witnessTrustLoss = b.defineInRange("witnessTrustLoss", 1, 0, 1000);
            villageRepDrop = b.defineInRange("villageRepDrop", 2, 0, 1000);
            rescueHeartGain = b.comment("Hearts the rescued villager (and family) gain toward a rescuer (§10.1).")
                    .defineInRange("rescueHeartGain", 3, 0, 1000);
            familyHeartGain = b.defineInRange("familyHeartGain", 2, 0, 1000);
            villageRepRise = b.defineInRange("villageRepRise", 2, 0, 1000);
            restitutionHeartGain = b.defineInRange("restitutionHeartGain", 2, 0, 1000);
            restitutionFractionOfFine = b.comment("Fraction of a paid fine conceptually returned to the victim as relationship recovery (§11.3).")
                    .defineInRange("restitutionFractionOfFine", 0.5, 0.0, 1.0);
            murderHeartPenalty = b.comment(
                    "Whether killing a villager costs personal hearts at all: MCA's own penalty (20 hearts from",
                    "every villager within 32 blocks and from the victim's family) and MCA: Crime's family and",
                    "witness loss for killings. Off removes both. Community standing is a separate control",
                    "(villageRepDrop here, and MCA: Reputation's own killing settings) and is not affected.")
                    .define("murderHeartPenalty", true);
            murderHeartsRequireWitness = b.comment(
                    "Whether a mourner must actually have seen who did it before MCA's killing penalty applies.",
                    "On, a neighbour behind a wall, a relative across the map and anybody facing a masked",
                    "killer whose mask hides identity keep their hearts. Off restores MCA's native rule,",
                    "which charges everybody nearby and the whole family. Needs the native justice hooks;",
                    "/crime validate says whether they applied. Community standing is not affected.")
                    .define("murderHeartsRequireWitness", true);

            b.comment("Family who look the other way. A relative who declines to report is removed from the",
                            "witness set itself, so the crime is un-witnessed for Heat, community standing and",
                            "family heart loss alike; they still remember it and can talk about it.")
                    .push("familyLoyalty");
            enableFamilyLoyalty = b.define("enableFamilyLoyalty", true);
            familyLoyaltyScope = b.comment("Which relatives may decline to report: SPOUSE, PARENT, CHILD, SIBLING, EXTENDED, IN_LAW.")
                    .defineList("familyLoyaltyScope", List.of("SPOUSE", "PARENT", "CHILD", "SIBLING"),
                            o -> o instanceof String);
            familyLoyaltyGenerations = b.comment("How many generations out EXTENDED reaches.")
                    .defineInRange("familyLoyaltyGenerations", 1, 1, 3);
            loyaltyHeartsWeight = b.comment("Loyalty score added per MCA relationship heart with the offender.")
                    .defineInRange("loyaltyHeartsWeight", 1.0, 0.0, 10.0);
            loyaltyThreshold = b.comment("Score at or above which a relative stays quiet.")
                    .defineInRange("loyaltyThreshold", 50, 0, 1000);
            loyaltyTierBonusSpouse = b.defineInRange("loyaltyTierBonusSpouse", 25, -500, 500);
            loyaltyTierBonusImmediate = b.comment("Applied to a parent, child or sibling.")
                    .defineInRange("loyaltyTierBonusImmediate", 10, -500, 500);
            loyaltyTierBonusExtended = b.comment("Applied to an extended relative or an in-law.")
                    .defineInRange("loyaltyTierBonusExtended", 0, -500, 500);
            loyalPersonalities = b.comment("MCA personality names that add personalityLoyaltyBonus.")
                    .defineList("loyalPersonalities", List.of(), o -> o instanceof String);
            lawfulPersonalities = b.comment("MCA personality names that subtract personalityLoyaltyPenalty.")
                    .defineList("lawfulPersonalities", List.of(), o -> o instanceof String);
            personalityLoyaltyBonus = b.defineInRange("personalityLoyaltyBonus", 20, 0, 500);
            personalityLoyaltyPenalty = b.defineInRange("personalityLoyaltyPenalty", 20, 0, 500);
            loyaltyMaxCrimeHeat = b.comment("Family never cover for an offender whose Heat is above this.")
                    .defineInRange("loyaltyMaxCrimeHeat", 60, 0, 100_000);
            notifyOnLoyalWitness = b.comment("Tell the offender that a relative saw it and said nothing.")
                    .define("notifyOnLoyalWitness", true);
            b.pop();
            b.pop();

            b.push("messages");
            ambientMessagesEnabled = b.comment("Send the player on-screen messages on band change, witnessed crime, and guard pursuit (spec §10.3).")
                    .define("ambientMessagesEnabled", true);
            ambientMessageThrottleTicks = b.comment("Minimum ticks between repeated ambient messages of the same kind to one player.")
                    .defineInRange("ambientMessageThrottleTicks", 100, 0, 100_000);
            chatNameColorEnabled = b.comment("Color player names in chat by band, server-side (the authoritative switch; the client chatFormatToggle is a display hint).")
                    .define("chatNameColorEnabled", false);
            chatNameColorMode = b.comment("FULL recolors the chat name; PREFIX_ONLY adds a colored marker and leaves the name untouched.")
                    .defineEnum("chatNameColorMode", NameColorMode.FULL);
            b.pop();

            b.push("matching");
            professionMatchingMode = b.comment("How professions are matched: STRICT, NORMALIZED, or LOOSE.")
                    .defineEnum("professionMatchingMode", ProfessionMatchingMode.NORMALIZED);
            b.pop();

            b.push("debug");
            strictJsonValidation = b.comment("Fail the resource reload on invalid law JSON. Otherwise retain the last valid law and report errors.")
                    .define("strictJsonValidation", false);
            debugLogging = b.define("debugLogging", false);
            b.pop();

            b.comment("Optional companion mods. Every setting here is a no-op when that mod is absent.")
                    .push("integrations");
            currencyId = b.comment(
                    "Which registered currency fines, bail, ransom, theft and bounties are paid in.",
                    "Built in: 'mcacrime:emerald' (the default), 'mcacrime:item' (the item named by",
                    "currencyItem below, where one item is one unit), and 'mcacrime:numismatic' (the",
                    "Numismatic Overhaul purse, offered only when that mod is installed; its amounts",
                    "are in bronze). Economy mods register their own ids via McaCrimeApi.registerCurrency.",
                    "An id nothing has registered falls back to emeralds with one warning rather than",
                    "taking the economy offline.")
                    .define("currencyId", "mcacrime:emerald");
            currencyItem = b.comment(
                    "The item 'mcacrime:item' pays in, as a registry id. Only paid in when currencyId",
                    "is 'mcacrime:item'; validated regardless. Any registered item works, and one item",
                    "counts as one unit. An unknown or absent item falls back to emeralds with one",
                    "warning.")
                    .define("currencyItem", "minecraft:emerald");
            locksReforgedFenceTrades = b.comment(
                    "Let fences stock Locks Reforged locks, picks and keys when that mod is installed.",
                    "A no-op without it: nothing here names a Locks class, and the goods are looked up",
                    "by registry id.")
                    .define("locksReforgedFenceTrades", true);
            mcaQuestsBounties = b.comment(
                    "Publish open bounties as MCA: Quests contracts when that mod is installed. A bounty",
                    "is paid once whichever route claims it. Also enable prison work objectives at startup.")
                    .define("mcaQuestsBounties", true);
            enableReputation = b.comment(
                    "Record community standing through MCA: Reputation when it is installed, instead of the",
                    "built-in per-village store. With this off, MCA: Crime keeps its own standing and MCA:",
                    "Reputation keeps detecting villager assault and killing itself -- there is never a state",
                    "where both record the same deed, or neither does.")
                    .define("enableReputation", true);
            mirrorReputationFallback = b.comment(
                    "After MCA: Reputation commits a standing change, copy the resulting score into the",
                    "built-in store. Costs nothing and means uninstalling Reputation later does not reset",
                    "every player to a stranger.")
                    .define("mirrorReputationFallback", true);
            suppressLocalVillagePenalty = b.comment(
                    "Skip the built-in village standing penalty for crimes MCA: Reputation is recording",
                    "canonically. Turning this off applies both, which double-counts every witnessed crime.")
                    .define("suppressLocalVillagePenalty", true);
            replayPendingOperations = b.comment(
                    "Retry cross-mod writes that were queued but not delivered -- after a crash, or while a",
                    "companion mod was uninstalled. Turning this off strands pending work indefinitely.")
                    .define("replayPendingOperations", true);
            pumpIntervalTicks = b.comment("How often the delivery queue is checked, in ticks.")
                    .defineInRange("pumpIntervalTicks", 100, 20, 12000);
            pumpBudgetPerTick = b.comment("How many queued writes may be delivered in one pass.")
                    .defineInRange("pumpBudgetPerTick", 8, 1, 128);
            maxDeliveryAttempts = b.comment(
                    "How many times a write is retried before it is set aside as a dead letter for an",
                    "operator to inspect with /crime debug outbox.")
                    .defineInRange("maxDeliveryAttempts", 6, 1, 20);
            retryBaseDelayTicks = b.comment("First retry delay; doubles on each failure up to the maximum.")
                    .defineInRange("retryBaseDelayTicks", 200, 20, 24000);
            retryMaxDelayTicks = b.comment("Ceiling on the retry delay. Must be >= retryBaseDelayTicks.")
                    .defineInRange("retryMaxDelayTicks", 24000, 20, 1_728_000);
            dedupeRetentionTicks = b.comment(
                    "RESERVED, no effect in this release. Replays are recognised by transaction receipts and",
                    "record revisions, which do not expire; nothing writes to the table this would age out.")
                    .defineInRange("dedupeRetentionTicks", 168_000, 1200, 1_728_000);
            b.push("reputation");
            fineResolutionStatus = b.comment(
                    "How a paid fine reads to the village: 'atoned' (made good) or 'apologized' (said sorry).")
                    .define("fineResolutionStatus", "atoned");
            servedResolutionStatus = b.comment(
                    "How a served sentence reads to the village: 'atoned' or 'apologized'.")
                    .define("servedResolutionStatus", "atoned");
            reputationSupersedeWindowTicks = b.comment(
                    "How far back a killing may absorb the assault that preceded it, in ticks. One",
                    "encounter then reads to the village as one incident -- the killing -- exactly as MCA:",
                    "Reputation's own detector would have recorded it before MCA: Crime claimed the deed.",
                    "0 records the assault and the killing as two separate incidents, which charges the",
                    "player for both. Ignored when the installed MCA: Reputation does not advertise",
                    "supersession.")
                    .defineInRange("supersedeWindowTicks", 1200, 0, 24000);
            b.pop();
            b.pop();

            b.comment(
                    "Townstead, the settlement companion. Every setting here is a no-op when Townstead is",
                    "absent, and MCA: Crime behaves exactly as it does today. A setting that is on while the",
                    "capability behind it is missing is reported as degraded by /crime validate and",
                    "/crime debug townstead -- it is never silently ignored.")
                    .push("townstead");
            townsteadEnabled = b.comment(
                    "Master switch for the whole Townstead integration. Off means MCA: Crime never asks",
                    "Townstead anything, even when it is installed.")
                    .define("enabled", true);
            townsteadRespectIncapacity = b.comment(
                    "Treat a villager Townstead has collapsed, or whose life stage cannot move, as unable to",
                    "witness, report, flee or be escorted. Off means crime treats a floored villager as an",
                    "ordinary participant.")
                    .define("respectIncapacity", true);
            townsteadProtectWorkerAssignments = b.comment(
                    "Prefer villagers who are not on a Townstead work shift when MCA: Crime needs to draft",
                    "guards or responders. This can leave a village under its guard target while everyone is",
                    "at work, which is the intended trade: a settlement that empties its workshops the moment",
                    "a crime happens reads worse than one that is briefly short of guards.")
                    .define("protectWorkerAssignments", true);
            townsteadExcludeWorksitesFromTemporaryCells = b.comment(
                    "Refuse to build a temporary holding cell inside a registered Townstead building.")
                    .define("excludeWorksitesFromTemporaryCells", true);
            townsteadEquipmentProvenance = b.comment(
                    "Ask where a villager's held item came from before treating it as their own, so a",
                    "Townstead display tool is not dropped as extra loot or counted as an armed villager.",
                    "Townstead 0.8.0 and later mark their display props themselves, and a marked prop is",
                    "never turned into loot, evidence or a seized item whatever this says -- that is a",
                    "conservation rule, not an option. This switch governs the older work-tool record that",
                    "Townstead releases before 0.8.0 need (a hook into their work-tool ticker); where that",
                    "hook is not installed MCA: Crime falls back to its own equipment-only rule, which",
                    "never deletes inventory.")
                    .define("equipmentProvenance", true);
            townsteadPublicReactions = b.comment(
                    "Let Townstead play its own villager reactions when a crime, an arrest or a release",
                    "becomes public knowledge.")
                    .define("publicReactions", true);
            townsteadNeedResponseModifiers = b.comment(
                    "Let hunger, thirst and fatigue nudge how strongly a villager reacts to a crime. Off by",
                    "default: it changes detection and threat numbers a server owner has already tuned.")
                    .define("needResponseModifiers", false);
            townsteadPropertyLaw = b.comment(
                    "Treat marked containers and buildings as property, so taking from one can be a crime",
                    "with an owner, and keep settlement workers out of a container this mod is answerable",
                    "for. Ownership is never inferred: a container nothing claims is reported, never",
                    "charged to anybody. A taking is attributed only when a container lost exactly what one",
                    "actor gained in the same tick, in a plain vanilla chest, shulker box, hopper or",
                    "dispenser menu; anything else is reported as unattributed or unsupported. The storage",
                    "exclusion is provided by MCA: Crime's own hook into Townstead rather than by a",
                    "Townstead API. Off by default.")
                    .define("propertyLaw", false);
            townsteadAutoProtectGeneratedProperty = b.comment(
                    "Derive property policies instead of marking every container by hand. Bounded on",
                    "purpose: it covers assigned civic facilities whose role is evidence storage or a jail",
                    "cell, and the recognised building at those anchors -- it never walks the world looking",
                    "for chests, and never touches a policy an operator wrote. Only meaningful with",
                    "propertyLaw on.")
                    .define("autoProtectGeneratedProperty", false);
            townsteadServiceRestrictions = b.comment(
                    "Let a settlement refuse services to an outlaw -- trade, luxuries, the fence's back",
                    "room. Food, shelter and care are never refused, and neither are surrender,",
                    "restitution or settling a case, so a player always has a route back. A refusal is",
                    "either personal (this villager remembers being harmed by you, and it fades as the",
                    "memory does) or public (you are wanted here and this settlement knows of an open",
                    "case). Standing alone never refuses anything. Off by default.")
                    .define("serviceRestrictions", false);
            townsteadCommunityService = b.comment(
                    "Offer civic work as a way to settle an eligible case instead of paying its fine.",
                    "Offered only where a fine could have been paid, for one case at a time, and only for",
                    "cases the settlement actually knows about; completing the work settles that case and",
                    "nothing else, and failing it leaves the original fine exactly as it was.",
                    "Note on villagers: a villager working off a contract is stopped from STARTING a",
                    "settlement work shift, and is never interrupted mid-task -- a recipe already under",
                    "way is allowed to finish, because there is no safe way to unwind its staged",
                    "ingredients from outside. Off by default.")
                    .define("communityService", false);
            townsteadEconomyProfiles = b.comment(
                    "Let a village's Townstead character shape fence prices, fine scales and bounties. Off",
                    "by default: it makes the same crime cost different amounts in different villages.",
                    "Three fixed profiles, every multiplier between 0.5x and 2x, and a profile may only",
                    "select a SMALLER villager purse refill than the one configured -- never a larger one,",
                    "so no village can mint currency. A settlement whose character cannot be read is",
                    "priced as an ordinary town, and /crime validate reports that as degraded, not off.")
                    .define("economyProfiles", false);
            townsteadAutomaticShiftAssignment = b.comment(
                    "Let MCA: Crime assign guard shifts through Townstead's own scheduler. Needs an activity",
                    "coordination surface that does not exist yet; off by default.")
                    .define("automaticShiftAssignment", false);
            townsteadChronicleConsequences = b.comment(
                    "Record public legal consequences no other bridge publishes in Townstead's Chronicles",
                    "(0.8.0 or later): completed restitution, completed civic service, and a prisoner",
                    "taken into custody care. When MCA: Reputation is installed but MCA: Crime is not",
                    "delivering deeds to it, Townstead's own bridge publishes no player deeds at all, and",
                    "this also fills that gap -- for deeds the settlement publicly knows about, never for",
                    "a masked or unwitnessed one. Delivery is at most once: a crash can lose a story, never",
                    "duplicate a legal effect, and nothing legal ever depends on a story being written.",
                    "Off by default, because a written chronicle cannot be unwritten.")
                    .define("chronicleConsequences", false);
            townsteadPoliticalContext = b.comment(
                    "Read the faction that holds a settlement, its form, its head and how many offices",
                    "it fills from Townstead's political system (0.8.0 or later), for /crime debug",
                    "townstead village. Display only: a Townstead office never grants an MCA: Crime",
                    "permission by itself. Off by default.")
                    .define("politicalContext", false);
            townsteadSnapshotCacheTicks = b.comment(
                    "How long a Townstead villager snapshot is reused before it is read again. Snapshots are",
                    "never persisted; this only bounds how stale one may be within a tick loop.")
                    .defineInRange("snapshotCacheTicks", 20, 1, 200);
            townsteadActivityLeaseTicks = b.comment(
                    "How long MCA: Crime holds a villager for one enforcement action before the claim lapses.",
                    "Should be at least as long as snapshotCacheTicks, or a decision can outlive the reading",
                    "it was made from. The default is four guard scans.")
                    .defineInRange("activityLeaseTicks", 40, 10, 400);
            townsteadFacilitySearchRadius = b.comment(
                    "How far an automatic arrest may look for an assigned civic facility -- a jail cell, a",
                    "care room -- before falling back to the ordinary jail ladder. Bounded on purpose: an",
                    "operator running /crime jail means the jail they assigned wherever it is, but an arrest",
                    "that could reach any facility in the dimension would teleport prisoners across the map.")
                    .defineInRange("facilitySearchRadius", 96, 16, 512);
            b.pop();

            b.comment(
                    "MCA Capitals, the monarchy companion (0.7.8). Every setting here is a no-op when Capitals",
                    "is absent. MCA: Crime only reads Capitals -- who rules a village, what titles a player",
                    "holds there -- and, when chronicle is on, writes one line into a capital's chronicle. It",
                    "never writes Capitals' own justice, warrants, titles or succession.")
                    .push("capitals");
            capitalsEnabled = b.comment(
                    "Master switch for the whole Capitals integration. Off means MCA: Crime never asks",
                    "Capitals anything, even when it is installed, and no royal decree can be issued.")
                    .define("enabled", true);
            capitalsReadPlayerWarrants = b.comment(
                    "Mention in /crime status that Capitals itself holds a warrant against the player in the",
                    "capital they are standing in. Read only: such a warrant never makes MCA: Crime's guards",
                    "challenge anybody; Capitals enforces its own.")
                    .define("readPlayerWarrants", true);
            b.comment(
                    "Royal decrees: the player who rules a village through Capitals may declare a player of",
                    "less than Noble status in that same village wanted there. A decree is local and lawful,",
                    "not a crime record: it never changes Heat, Karma, the Outlaw band, the global Wanted",
                    "flag or any bounty. The village's guards challenge the target there; paying the fine or",
                    "serving the term ends it, and a refusal is resisting arrest exactly as with any charge.")
                    .push("decrees");
            decreesEnabled = b.comment(
                    "Whether a ruler may issue royal decrees at all.")
                    .define("enabled", true);
            externalWarrantsEnabled = b.comment(
                    "Whether a registered civil authority (MCA: Kingdoms' fiscal-enforcement contract) may ask the",
                    "guards to bring in a debtor (0.8.2). Independent of MCA Capitals and of royal decrees. Off: no",
                    "new external warrant is accepted and every existing one is kept but not enforced.")
                    .define("externalWarrants", true);
            decreesDurationTicks = b.comment(
                    "How long a decree stands, in overworld game ticks, counted whether or not the target is",
                    "online. 72000 is three in-game days. A decree bound to a running sentence does not",
                    "lapse while that sentence runs.")
                    .defineInRange("durationTicks", 72000, 1200, 2_400_000);
            decreesCooldownTicks = b.comment(
                    "How long after a decree against one player in one village ends (withdrawn, paid, served,",
                    "lapsed or voided) before another may be issued against them there. 0 allows it at once.")
                    .defineInRange("cooldownTicks", 24000, 0, 2_400_000);
            decreesMaxOpenPerCapital = b.comment(
                    "How many decrees one capital may hold open at the same time.")
                    .defineInRange("maxOpenPerCapital", 8, 1, 64);
            decreesSentenceTicks = b.comment(
                    "The custody term, in online ticks, an arrest on a decree carries at least. 6000 is the",
                    "five minutes Capitals itself sentences a player to. An arrest that also has charges",
                    "serves the longer of this and their sentence.")
                    .defineInRange("sentenceTicks", 6000, 20, 2_400_000);
            decreesFineAmount = b.comment(
                    "The fine, in the active currency's units, that settles a decree at the guard's challenge",
                    "or with /crime decree pay. 0 means a decree can only be served, never paid.")
                    .defineInRange("fineAmount", 32, 0, 1_000_000);
            decreesChronicle = b.comment(
                    "Write one line into the capital's chronicle when a decree is issued or withdrawn. The",
                    "line names the ruler, the target, the village and the reason, and nothing else.")
                    .define("chronicle", false);
            decreesChronicleHerald = b.comment(
                    "Let the capital's herald announce that chronicle line to players in the capital. Only",
                    "used while chronicle is on.")
                    .define("chronicleHerald", false);
            b.pop();
            b.pop();
            b.push("news");
            newsSuspectDisclosure = b.comment(
                    "When a publicly identified suspect may be named in village news correspondence.",
                    "Unidentified, lead-only, and internal-lead cases never disclose suspect identity in news.")
                    .defineEnum("suspectDisclosure", dev.otectus.mcacrime.config.SuspectDisclosurePolicy.PUBLICLY_IDENTIFIED);
            newsPublicNameAnonymization = b.comment(
                    "Whether publicly identified offender names are anonymized in village news and public case listings.",
                    "NONE shows identified names normally; PLAYERS redacts player names; ALL redacts players and NPCs.")
                    .defineEnum("publicNameAnonymization", dev.otectus.mcacrime.config.PublicNameAnonymization.NONE);
            newsVictimDisclosure = b.comment("Include the victim display name snapshot in village news notices when known.")
                    .define("victimDisclosure", true);
            newsShowJailLocation = b.comment("Include the publicly commissioned holding facility name once a prisoner reaches a jail.")
                    .define("showJailLocation", true);
            newsUrgentEscapeBypass = b.comment("Deliver prisoner escape alerts immediately instead of waiting for the next digest cycle.")
                    .define("urgentEscapeBypass", true);
            b.pop();
            b.push("cases");
            casesPublicRegistryAccess = b.comment(
                    "Who may browse village public case registries without an officer commission or operator privileges.")
                    .defineEnum("publicRegistryAccess", dev.otectus.mcacrime.config.PublicRegistryAccess.ALL);
            casesInvestigationExpiryDays = b.comment(
                    "In-game days before an unresolved, unidentified lead closes as an inactive investigation.")
                    .defineInRange("investigationExpiryDays", 7, 1, 365);
            casesArchiveAfterDays = b.comment(
                    "In-game days after closure before a terminal case is marked archived.")
                    .defineInRange("archiveAfterDays", 30, 1, 3650);
            casesReportRetentionDays = b.comment(
                    "Maximum in-game days filed reports linked to actionable cases are retained before cleanup.")
                    .defineInRange("reportRetentionDays", 30, 1, 365);
            casesAdminConfirmationSeconds = b.comment(
                    "Seconds a bulk or high-risk administrative case confirmation token remains valid.")
                    .defineInRange("adminConfirmationSeconds", 60, 10, 600);
            casesPostSceneNpcGuardArrests = b.comment(
                    "Allow loaded village guards to pursue and arrest publicly identified NPC suspects on reported cases even after the live crime scene expires.")
                    .define("postSceneNpcGuardArrests", true);
            b.pop();
        }
    }

    public static final class Client {
        public final ForgeConfigSpec.BooleanValue justiceConversations;
        public final ForgeConfigSpec.BooleanValue nameColorEnabled;
        public final ForgeConfigSpec.EnumValue<NameColorMode> nameColorMode;
        public final ForgeConfigSpec.BooleanValue showPlayerCardButton;
        public final ForgeConfigSpec.BooleanValue showButtonOnMcaScreen;
        public final ForgeConfigSpec.BooleanValue playerCardOpenByDefault;
        public final ForgeConfigSpec.BooleanValue captiveScreenToggle;
        public final ForgeConfigSpec.BooleanValue confirmHostileActions;
        public final ForgeConfigSpec.BooleanValue hudEnabled;
        public final ForgeConfigSpec.BooleanValue hudChannelBar;
        public final ForgeConfigSpec.BooleanValue hudStatusIndicator;
        public final ForgeConfigSpec.BooleanValue hudCustodyIndicator;
        public final ForgeConfigSpec.BooleanValue hudRestraintPanel;
        public final ForgeConfigSpec.BooleanValue renderRestraintPose;
        public final ForgeConfigSpec.BooleanValue renderWornRestraints;
        public final ForgeConfigSpec.BooleanValue renderTether;
        public final ForgeConfigSpec.BooleanValue showNpcMuggingHud;
        public final ForgeConfigSpec.EnumValue<CrimeButtonAnchor> crimeButtonAnchor;
        public final ForgeConfigSpec.EnumValue<dev.otectus.mcacrime.client.hud.HudAnchor> hudAnchor;
        public final ForgeConfigSpec.IntValue hudLayoutVersion;
        public final ForgeConfigSpec.IntValue hudOffsetX;
        public final ForgeConfigSpec.IntValue hudOffsetY;
        public final ForgeConfigSpec.BooleanValue maskHidesNameTag;
        public final ForgeConfigSpec.EnumValue<SandParticleMode> sandParticles;
        public final ForgeConfigSpec.EnumValue<PatrolWaypointStyle> patrolWaypointStyle;
        public final ForgeConfigSpec.EnumValue<GuiStyle> guiStyle;
        public final ForgeConfigSpec.DoubleValue guiBackgroundOpacity;
        public final ForgeConfigSpec.BooleanValue guiAnimations;
        public final ForgeConfigSpec.BooleanValue guiReducedMotion;
        public final ForgeConfigSpec.BooleanValue guiSounds;
        public final ForgeConfigSpec.DoubleValue guiSoundVolume;
        public final ForgeConfigSpec.DoubleValue hudScale;
        public final ForgeConfigSpec.DoubleValue hudOpacity;
        public final ForgeConfigSpec.BooleanValue notificationsEnabled;
        public final ForgeConfigSpec.DoubleValue notificationDurationSeconds;

        Client(ForgeConfigSpec.Builder b) {
            b.push("client");
            justiceConversations = b.comment("Show the village justice button in compatible MCA Conversations cinematic dialogues.",
                    "The native /crime justice interaction remains available independently.")
                    .define("justiceConversations", true);
            nameColorEnabled = b.comment("Color player names by band (Blue/Grey/Red) on their nameplates.")
                    .define("nameColorEnabled", true);
            nameColorMode = b.comment("FULL recolors the whole name (only where unstyled); PREFIX_ONLY adds a colored marker and leaves the name untouched.")
                    .defineEnum("nameColorMode", NameColorMode.FULL);
            showPlayerCardButton = b.comment("Show the reputation player-card button in the inventory screen.")
                    .define("showPlayerCardButton", true);
            playerCardOpenByDefault = b.comment("Open the player card automatically whenever the inventory opens.")
                    .define("playerCardOpenByDefault", false);
            showButtonOnMcaScreen = b.comment("Add the Crime button to MCA's own villager interaction screen.")
                    .define("showButtonOnMcaScreen", true);
            crimeButtonAnchor = b.comment(
                    "Where the Crime button sits on MCA's interaction screen. BOTTOM measures MCA's own",
                    "widgets and drops in underneath them; TOP_RIGHT is the corner placement used before",
                    "0.5.1, kept for MCA builds whose panel reaches the bottom of the screen.")
                    .defineEnum("crimeButtonAnchor", CrimeButtonAnchor.BOTTOM);
            captiveScreenToggle = b.comment("Show the captive panel when you are being held.")
                    .define("captiveScreenToggle", true);
            confirmHostileActions = b.comment("Ask for confirmation before a hostile action. "
                            + "Presentation only: the server validates every action either way.")
                    .define("confirmHostileActions", true);
            hudEnabled = b.comment("Master switch for the on-screen HUD. Off returns every message to chat.")
                    .define("hudEnabled", true);
            hudChannelBar = b.comment("Show the action channel bar, and why an action broke off.")
                    .define("hudChannelBar", true);
            hudStatusIndicator = b.comment("Show Heat and Wanted status. Hidden entirely when you have neither.")
                    .define("hudStatusIndicator", true);
            hudCustodyIndicator = b.comment("Show the remaining jail sentence or captivity time.")
                    .define("hudCustodyIndicator", true);
            hudRestraintPanel = b.comment(
                    "Show the restraint panel: what is physically worn, how far a struggle has got, and",
                    "which escape actions are available. Replaces the 0.7.4 renderCuffs, which drew the",
                    "worn cuffs and gated this panel from the same switch.")
                    .define("hudRestraintPanel", true);
            renderRestraintPose = b.comment(
                    "Pose a restrained player's arms behind their back. Presentation only -- turning it off",
                    "changes nothing the server knows or allows.")
                    .define("renderRestraintPose", true);
            renderWornRestraints = b.comment(
                    "Draw the worn restraint models -- cuffs, shackles, tape and hood -- on a restrained",
                    "body. Presentation only: a hidden restraint restricts exactly as much as a drawn one.",
                    "Replaces the 0.7.4 renderCuffs, which named one restraint when there is now a slot",
                    "for each of head, arms and legs.")
                    .define("renderWornRestraints", true);
            renderTether = b.comment(
                    "Draw the tether between whoever is holding somebody -- an escorting guard, a captor, a",
                    "chain anchor -- and the subject. Replaces the 0.7.4 renderEscortRope, which named only",
                    "the escort case of what is now one transport engine.")
                    .define("renderTether", true);
            showNpcMuggingHud = b.comment(
                    "Show the bar and the hint line while a thief is mugging you. Presentation only --",
                    "with it off the mugging still runs, and drawing a weapon still stops it.")
                    .define("showNpcMuggingHud", true);
            hudLayoutVersion = b.comment("HUD migration marker; managed automatically.")
                    .defineInRange("hudLayoutVersion", 0, 0, 1);
            hudAnchor = b.comment("Which screen corner or edge the combined Heat and Sentence panel sits against.",
                            "BOTTOM_LEFT fits below chat and to the left of the hotbar, scaling down if needed.",
                            "The panel hides while typing in chat. Other bottom anchors clear the health rows.",
                            "The channel bar always sits above the hotbar, where the eye already is.")
                    .defineEnum("hudAnchor", dev.otectus.mcacrime.client.hud.HudAnchor.BOTTOM_LEFT);
            hudOffsetX = b.comment("Horizontal nudge inward from the anchored edge, in pixels -- right from a",
                            "left anchor, left from a right one. Clamped on screen.")
                    .defineInRange("hudOffsetX", 4, -4096, 4096);
            hudOffsetY = b.comment("Vertical nudge inward from the anchored edge, in pixels -- down from a top",
                            "anchor, up from a bottom one. Clamped on screen.")
                    .defineInRange("hudOffsetY", 4, -4096, 4096);
            maskHidesNameTag = b.comment(
                    "Hide the nameplate of a player wearing a mask. Presentation only: the server still",
                    "knows who they are, and turning this off changes nothing but what you see.")
                    .define("maskHidesNameTag", true);
            sandParticles = b.comment(
                    "How much dust a sand burst throws up. Presentation only: REDUCED and OFF change",
                    "nothing the server decides, and a blinded NPC is exactly as blind either way.")
                    .defineEnum("sandParticles", SandParticleMode.NORMAL);
            patrolWaypointStyle = b.comment(
                    "How active guard patrol waypoints are displayed to the assigned officer (0.8.1).",
                    "FULL shows the HUD tracker, in-world beacon beam, ground markers, and ambient particles;",
                    "MINIMAL shows the HUD tracker and a compact ground marker; HUD_ONLY disables world markers;",
                    "OFF disables both patrol HUD and world markers.")
                    .defineEnum("patrolWaypointStyle", PatrolWaypointStyle.FULL);
            guiStyle = b.comment(
                    "Visual style for MCA: Crime screens and HUD panels.",
                    "CINEMATIC uses dark charcoal/bronze frames, warm parchment headers, and cyan selection;",
                    "VANILLA preserves the classic minimalist dark-grey interface.")
                    .defineEnum("guiStyle", GuiStyle.CINEMATIC);
            guiBackgroundOpacity = b.comment(
                    "Dimming opacity behind CINEMATIC screens so the living world remains visible behind them.")
                    .defineInRange("guiBackgroundOpacity", 0.45D, 0.0D, 0.9D);
            guiAnimations = b.comment(
                    "Enable smooth transitions and focus highlights in CINEMATIC interfaces and notifications.")
                    .define("guiAnimations", true);
            guiReducedMotion = b.comment(
                    "Snap transitions and hide sliding motion while keeping CINEMATIC visuals.")
                    .define("guiReducedMotion", false);
            guiSounds = b.comment(
                    "Play subtle UI interaction and legal notice audio cues in CINEMATIC screens.")
                    .define("guiSounds", true);
            guiSoundVolume = b.comment(
                    "Master volume multiplier for MCA: Crime UI and notification audio cues.")
                    .defineInRange("guiSoundVolume", 0.55D, 0.0D, 1.0D);
            hudScale = b.comment(
                    "Scale multiplier for MCA: Crime HUD status, channel, restraint, patrol, and toast panels.")
                    .defineInRange("hudScale", 1.0D, 0.5D, 1.75D);
            hudOpacity = b.comment(
                    "Opacity multiplier for MCA: Crime HUD plates and notification toasts.")
                    .defineInRange("hudOpacity", 0.90D, 0.25D, 1.0D);
            notificationsEnabled = b.comment(
                    "Show consolidated non-intrusive legal status and case notification toasts on the HUD.")
                    .define("notificationsEnabled", true);
            notificationDurationSeconds = b.comment(
                    "Seconds each consolidated notification toast remains visible on the HUD.")
                    .defineInRange("notificationDurationSeconds", 4.5D, 1.5D, 12.0D);
            b.pop();
        }
    }

    /**
     * The two tunings {@code restraints.preset} names (0.7.5 M7.2).
     *
     * <p>Two, not a scale: every intermediate setting is already reachable by editing the keys
     * themselves, and a preset that is applied once and then left alone is easier to reason about
     * than a slider whose position silently contradicts an edit somebody made afterwards. The key
     * tables live in {@code config/RestraintPresets}, which is where a preset can be asserted without
     * a running config.
     */
    public enum RestraintPreset {
        /** Upstream's feel: immediate, ungated, destructive picking. The shipped default. */
        CUFFED_PARITY,
        /** A village-legal feel: a channel, an opening, no player-on-player capture, no destruction. */
        BALANCED_VILLAGE
    }

    /** Profession matching strategy (spec §12). */
    public enum ProfessionMatchingMode {
        STRICT,
        NORMALIZED,
        LOOSE
    }

    /** Where the Crime button is anchored on MCA's interaction screen (0.5.1). */
    public enum CrimeButtonAnchor {
        BOTTOM,
        TOP_RIGHT
    }

    /** How much decorative dust a sand burst shows (0.7.2 §13.4). Presentation only. */
    public enum SandParticleMode {
        NORMAL,
        REDUCED,
        OFF
    }

    /** How band name coloring is applied (spec §10.3). */
    public enum NameColorMode {
        FULL,
        PREFIX_ONLY
    }

    /** How guard patrol waypoints are shown to the assigned officer (0.8.1). */
    public enum PatrolWaypointStyle {
        FULL,
        MINIMAL,
        HUD_ONLY,
        OFF
    }

    /** Visual presentation theme for MCA: Crime interfaces and HUD overlays. */
    public enum GuiStyle {
        CINEMATIC,
        VANILLA
    }
}
