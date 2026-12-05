package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import org.jetbrains.annotations.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The optional-classloading seam for Townstead, built to the same discipline as
 * {@link ReputationBridge}: {@link ModList} decides, {@code Class.forName} loads, and no class in this
 * file names anything that would fail to resolve without the companion installed.
 *
 * <h2>Why the implementation is reflective all the way down</h2>
 *
 * <p>Townstead is compiled against MCA, so its own descriptors carry MCA types. Naming a Townstead
 * class here would put a <em>relocated MCA</em> type into MCA: Crime's constant pool and re-link this
 * mod to one MCA package layout — the failure {@code NoMcaStaticLinkTest} exists to prevent. So the
 * whole implementation lives under {@code compat.townstead}, matches Townstead members by name and
 * arity, and is reached only through the dotted string literal below. {@code NoTownsteadStaticLinkTest}
 * is what keeps it that way, with no exemption list.
 *
 * <h2>What this bridge promises gameplay code</h2>
 *
 * <p><b>It never throws.</b> Every query answers with a {@link TownsteadQueryResult}, and every empty
 * answer is a first-class value rather than a zeroed record — an absent Townstead must never look like
 * a village of starving villagers. Binding happens once at {@code ServerStartedEvent}, beside the
 * MCA: Reputation handshake, and is released on server stop.
 */
public final class TownsteadBridge {

    /** The Townstead mod id, as it appears in {@code ModList}. */
    public static final String MOD_ID = "townstead";

    /** How much of the declared read surface is live. */
    public enum State {
        /** Townstead is not installed. The normal, silent path — never a warning. */
        ABSENT,
        /** Installed, but the config switched the integration off. */
        OFF,
        /** Installed and enabled, but not one capability could be bound. */
        DISABLED,
        /** Some capabilities bound; the rest report unavailable and their features degrade. */
        PARTIAL,
        /** Every capability the manifest declares bound. */
        FULL
    }

    /**
     * What the reflective implementation provides. Declared here rather than in the guarded package so
     * this file can hold the reference without naming anything under {@code compat.townstead}.
     *
     * <p>Every method returns a value; none throws. The implementation catches {@link Throwable} at its
     * own boundary, and this bridge catches it again, because a compat layer that can take a tick
     * handler down is worse than one that reports nothing.
     */
    public interface Ops {

        State state();

        Set<TownsteadCapability> capabilities();

        String detectedVersion();

        /** The MCA package root Townstead was compiled against. Diagnostics only. */
        Optional<String> variant();

        /** Manifest members that did not bind, for diagnostics. */
        List<String> unresolvedMembers();

        TownsteadQueryResult<TownsteadVillagerView> villager(@Nullable Entity entity);

        TownsteadQueryResult<TownsteadNeedsView> needs(@Nullable Entity entity);

        TownsteadQueryResult<TownsteadScheduleView> schedule(@Nullable Entity entity);

        TownsteadQueryResult<TownsteadLifeStageView> lifeStage(@Nullable Entity entity);

        TownsteadQueryResult<TownsteadBuildingView> buildingAt(@Nullable ServerLevel level,
                                                               @Nullable BlockPos pos);

        TownsteadQueryResult<List<TownsteadBuildingView>> buildingsAt(@Nullable ServerLevel level,
                                                                      @Nullable BlockPos pos);

        TownsteadQueryResult<Integer> villageRevision(@Nullable ServerLevel level, int villageId);

        TownsteadQueryResult<Boolean> feedInCustody(@Nullable LivingEntity prisoner,
                                                    @Nullable ItemStack food,
                                                    @Nullable BlockPos source);

        TownsteadQueryResult<TownsteadCalendarView> calendar(@Nullable MinecraftServer server);

        TownsteadQueryResult<TownsteadSpiritView> spirit(@Nullable ServerLevel level, int villageId);

        TownsteadQueryResult<Integer> dispatchReaction(@Nullable ServerLevel level,
                                                       @Nullable LivingEntity villager,
                                                       @Nullable ResourceLocation taskId,
                                                       String phase);

        // --- 0.8.0: the versioned adapter -----------------------------------------------------------
        //
        // Defaults answer "unavailable", which is exactly what an installation without the v1 API reads.

        /** Which adapter(s) are live, in one line, e.g. {@code "v1 r2 + legacy internals"}. */
        default String adapter() {
            return "legacy";
        }

        /** {@code TownsteadApiV1.getApiVersion()}, or 0 when there is no negotiated v1 API. */
        default int apiGeneration() {
            return 0;
        }

        /** {@code TownsteadApiV1.getApiRevision()}, or 0 when there is no negotiated v1 API. */
        default int apiRevision() {
            return 0;
        }

        /** How the v1 surface stands, with the reason, for diagnostics. */
        default String apiStatus() {
            return "absent";
        }

        /** Where one capability is provided from. Exactly one source per capability. */
        default TownsteadCapabilitySource source(TownsteadCapability capability) {
            return capabilities().contains(capability) ? TownsteadCapabilitySource.LEGACY_API
                    : TownsteadCapabilitySource.NONE;
        }

        /** Why a capability is degraded or unavailable, where the adapter knows more than "not bound". */
        default Map<TownsteadCapability, String> notes() {
            return Map.of();
        }

        /** Opens event subscriptions once a server exists. Idempotent. */
        default void start(@Nullable MinecraftServer server) {
        }

        /** Closes everything {@link #start} opened. Idempotent. */
        default void stop() {
        }

        /** The event subscriptions currently open, for diagnostics. */
        default List<String> eventSubscriptions() {
            return List.of();
        }

        default TownsteadQueryResult<Boolean> isDisplayProp(@Nullable ItemStack stack) {
            return TownsteadQueryResult.missing(TownsteadCapability.PROP_DETECTION);
        }

        default TownsteadQueryResult<TownsteadConsumable> consumable(@Nullable LivingEntity consumer,
                                                                     @Nullable ItemStack stack) {
            return TownsteadQueryResult.missing(TownsteadCapability.CONSUMABLE_SELECTION);
        }

        default TownsteadQueryResult<Boolean> recoveryGate(@Nullable Entity entity) {
            return TownsteadQueryResult.missing(TownsteadCapability.NEEDS_RECOVERY_GATE);
        }

        default TownsteadQueryResult<TownsteadVillageView> village(@Nullable ServerLevel level, int villageId) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }

        default TownsteadQueryResult<TownsteadVillageView> villageWithin(@Nullable ServerLevel level,
                                                                         @Nullable BlockPos pos) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }

        default TownsteadQueryResult<TownsteadVillageView> villageNearest(@Nullable ServerLevel level,
                                                                          @Nullable BlockPos pos) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }

        default TownsteadQueryResult<TownsteadVillageView> homeVillage(@Nullable Entity entity) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY);
        }

        default TownsteadQueryResult<List<TownsteadBuildingView>> buildingsOf(@Nullable ServerLevel level,
                                                                              int villageId) {
            return TownsteadQueryResult.missing(TownsteadCapability.BUILDING_ENUMERATION);
        }

        default TownsteadQueryResult<TownsteadResidentView> resident(@Nullable MinecraftServer server,
                                                                     @Nullable java.util.UUID id) {
            return TownsteadQueryResult.missing(TownsteadCapability.VILLAGER_RECORDS);
        }

        default TownsteadQueryResult<Boolean> reactionLocked(@Nullable LivingEntity villager) {
            return TownsteadQueryResult.missing(TownsteadCapability.DISPATCH_REACTION);
        }

        default TownsteadQueryResult<List<String>> systems() {
            return TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS);
        }

        default TownsteadQueryResult<Boolean> systemEnabled(@Nullable String system) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS);
        }

        default TownsteadQueryResult<OptionalLong> emitChronicle(@Nullable ServerLevel level,
                                                                 @Nullable LivingEntity actor,
                                                                 @Nullable LivingEntity other,
                                                                 @Nullable String triggerKey, float magnitude,
                                                                 @Nullable Map<String, String> params) {
            return TownsteadQueryResult.missing(TownsteadCapability.CHRONICLE_EMIT);
        }

        default TownsteadQueryResult<TownsteadPoliticalView> settlementPolitics(@Nullable ServerLevel level,
                                                                                int villageId) {
            return TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT);
        }

        default TownsteadQueryResult<Boolean> mayAct(@Nullable MinecraftServer server, @Nullable java.util.UUID person,
                                                     @Nullable ResourceLocation faction,
                                                     @Nullable ResourceLocation capability) {
            return TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT);
        }

        default TownsteadQueryResult<Set<String>> storageRolesAt(@Nullable ServerLevel level,
                                                                 @Nullable BlockPos pos) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS);
        }

        default TownsteadQueryResult<String> worksiteAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
            return TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS);
        }

        /** Whether Townstead's own Chronicles bridge to MCA: Crime's events is installed. */
        default boolean nativeChronicleBridge() {
            return false;
        }

        /** Whether Townstead's capture-amnesty mixin is merged into MCA: Crime's gate. */
        default boolean nativeCaptureAmnesty() {
            return false;
        }
    }

    private static volatile Ops ops;
    private static volatile boolean bound;
    private static volatile State state = State.ABSENT;
    private static volatile String status = "not initialised";

    private TownsteadBridge() {
    }

    /**
     * Binds the integration, once per server.
     *
     * <p>At {@code ServerStartedEvent} rather than at mod setup because that is when both the
     * datapack-backed content and the server itself exist, and because it puts the Townstead line next
     * to the MCA: Reputation handshake in the log, where an operator reads both at once. Repeated
     * calls are no-ops until {@link #release()}.
     */
    public static synchronized void bind() {
        bind(currentServer());
    }

    /**
     * Binds against {@code server}: resolves both adapters, negotiates the v1 API, and opens its event
     * subscriptions only once a server exists to receive them.
     */
    public static synchronized void bind(@Nullable MinecraftServer server) {
        if (bound) {
            return;
        }
        bound = true;

        if (!ModList.get().isLoaded(MOD_ID)) {
            state = State.ABSENT;
            status = "not installed";
            return;
        }
        if (!McaCrimeConfig.COMMON.townsteadEnabled.get()) {
            state = State.OFF;
            status = "disabled by config";
            McaCrime.LOGGER.info("MCA: Crime — Townstead is installed but the integration is switched off "
                    + "in the config; crime behaves exactly as it does without it.");
            return;
        }
        try {
            // Class.forName rather than a direct reference: naming the class here would put it in this
            // class's constant pool and defeat the whole seam.
            Object candidate = Class.forName("dev.otectus.mcacrime.compat.townstead.ReflectiveTownsteadBridge")
                    .getDeclaredConstructor().newInstance();
            if (!(candidate instanceof Ops implementation)) {
                state = State.DISABLED;
                status = "adapter did not install";
                McaCrime.LOGGER.error("MCA: Crime — the Townstead adapter loaded but did not implement the "
                        + "bridge; the integration is off and crime behaves as it does without Townstead.");
                return;
            }
            ops = implementation;
            state = implementation.state();
            status = describeBinding(implementation);
            logBinding(implementation);
            if (server != null) {
                implementation.start(server);
            }
        } catch (Throwable t) {
            ops = null;
            state = State.DISABLED;
            status = "failed: " + t.getClass().getSimpleName();
            McaCrime.LOGGER.error("MCA: Crime — Townstead is installed but the integration could not start; "
                    + "every Townstead-aware feature degrades and MCA: Crime remains fully playable.", t);
        }
    }

    private static String describeBinding(Ops implementation) {
        return implementation.state().name().toLowerCase(java.util.Locale.ROOT)
                + " (" + implementation.capabilities().size() + " capability/ies, " + implementation.adapter() + ")";
    }

    @Nullable
    private static MinecraftServer currentServer() {
        try {
            return net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void logBinding(Ops implementation) {
        switch (implementation.state()) {
            case FULL -> McaCrime.LOGGER.info("MCA: Crime — Townstead {} detected through the {} adapter; all {} "
                            + "capabilities it can provide bound (MCA root {}).", implementation.detectedVersion(),
                    implementation.adapter(), implementation.capabilities().size(),
                    implementation.variant().orElse("unknown"));
            case PARTIAL -> McaCrime.LOGGER.warn("MCA: Crime — Townstead {} detected through the {} adapter, but only "
                            + "{} capability/ies bound. The features behind the rest report as degraded rather "
                            + "than silently off; run /crime debug townstead. Unbound member(s): {}",
                    implementation.detectedVersion(), implementation.adapter(), implementation.capabilities().size(),
                    implementation.unresolvedMembers());
            default -> McaCrime.LOGGER.warn("MCA: Crime — Townstead {} is installed but nothing could be bound. "
                            + "The usual cause is a Townstead built against a different MCA build than the one "
                            + "installed; crime behaves as it does without Townstead. Unbound member(s): {}",
                    implementation.detectedVersion(), implementation.unresolvedMembers());
        }
    }

    /** Drops the binding at server stop, so a second world in one session re-negotiates cleanly. */
    public static synchronized void release() {
        Ops current = ops;
        if (current != null) {
            try {
                current.stop();
            } catch (Throwable ignored) {
                // Closing subscriptions is best effort; the adapter is being dropped either way.
            }
        }
        ops = null;
        bound = false;
        state = State.ABSENT;
        status = "not initialised";
        // Everything below describes the world and the adapter being dropped.
        TownsteadBuildingIndex.clearAll();
        TownsteadSettingsCache.clearAll();
        TownsteadInvalidation.clearAll();
    }

    /** Test hook: installs an implementation directly, as if it had bound. Never used by the game. */
    public static synchronized void installForTest(@Nullable Ops implementation) {
        release();
        ops = implementation;
        bound = implementation != null;
        state = implementation == null ? State.ABSENT : implementation.state();
        status = implementation == null ? "not initialised" : "installed by a test";
    }

    /** Re-negotiate on the server thread after a common-config reload, including off-to-on changes. */
    public static synchronized void reload() {
        TownsteadSnapshotCache.clearAll();
        release();
        bind();
    }

    /** Test hook; identical to {@link #release()} and named for what a test means by it. */
    public static synchronized void reset() {
        release();
    }

    /** Whether {@link #bind(MinecraftServer)} has run for the current server lifecycle. */
    public static boolean isBound() {
        return bound;
    }

    /** Whether Townstead is installed at all, regardless of what bound. */
    public static boolean installed() {
        try {
            return ModList.get().isLoaded(MOD_ID);
        } catch (Throwable t) {
            // ModList is unavailable outside a running game (unit tests); absent is the honest answer.
            return false;
        }
    }

    /** Whether any capability is live. */
    public static boolean isAvailable() {
        Ops current = ops;
        return integrationEnabled() && current != null && !current.capabilities().isEmpty();
    }

    public static State state() {
        return state;
    }

    /** A short human-readable state for {@code /crime debug integrations}. */
    public static String status() {
        return status;
    }

    /** The installed Townstead's version, or empty when it is not installed. */
    public static String detectedVersion() {
        Ops current = ops;
        return current == null ? "" : current.detectedVersion();
    }

    public static Optional<String> variant() {
        Ops current = ops;
        return current == null ? Optional.empty() : current.variant();
    }

    public static List<String> unresolvedMembers() {
        Ops current = ops;
        return current == null ? List.of() : current.unresolvedMembers();
    }

    public static Set<TownsteadCapability> capabilities() {
        Ops current = ops;
        return current == null ? Set.of() : current.capabilities();
    }

    /**
     * Whether one capability is live right now.
     *
     * <p>The question every Townstead-aware feature asks before doing anything, and the one the config
     * validator asks to decide whether a switch that is on is actually degraded.
     *
     * <p>Most capabilities are read capabilities and are answered by the reflective binding. Two are
     * not: {@link TownsteadCapability#ACTIVITY_COORDINATION} and
     * {@link TownsteadCapability#EQUIPMENT_PROVENANCE} exist only because mixins were merged into
     * Townstead's own classes, and the binding has nothing to say about either. So they are answered
     * from {@link TownsteadMixinStatus} instead — see {@link #activityCoordinationInstalled()} for why
     * "applied" rather than "has fired" is the honest criterion here.
     */
    public static boolean has(TownsteadCapability capability) {
        if (capability == null) {
            return false;
        }
        if (capability == TownsteadCapability.ACTIVITY_COORDINATION) {
            return activityCoordinationInstalled();
        }
        if (capability == TownsteadCapability.EQUIPMENT_PROVENANCE) {
            // Either provider tells a display tool apart from a villager's own equipment: the legacy
            // work-tool hook (Townstead before 0.8.0) or Townstead's own prop marks (0.8.0 and later).
            return equipmentProvenanceInstalled() || adapterHas(TownsteadCapability.PROP_DETECTION);
        }
        if (capability == TownsteadCapability.CLIENT_DIALOGUE_ENTRY) {
            return dialogueEntryInstalled();
        }
        if (capability == TownsteadCapability.STORAGE_POLICY) {
            return storagePolicyInstalled();
        }
        return adapterHas(capability);
    }

    private static boolean adapterHas(TownsteadCapability capability) {
        Ops current = ops;
        return current != null && current.capabilities().contains(capability);
    }

    /**
     * Whether both halves of the activity-coordination layer were merged into Townstead.
     *
     * <p>Both, not either: refusing a reaction lock without defending the walk order leaves the guard
     * standing still anyway, and defending the walk order without refusing the lock leaves a frozen
     * escort. Half of this capability is not a degraded version of it, it is a different bug.
     *
     * <p>The criterion is "applied", not "has fired", and that distinction is load-bearing here rather
     * than pedantic. {@code ConfigValidator} runs at setup and on every config reload — before any
     * villager has rested or reacted — so a check that waited for a handler to run would report every
     * boot as DEGRADED and never correct itself. "Applied" is what is knowable at that moment and is
     * what the operator needs: the hooks are installed. Whether they have been reached yet is a
     * separate line in {@code /crime debug townstead}, which is where a genuinely moved injection
     * point shows up.
     */
    public static boolean activityCoordinationInstalled() {
        return TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_REACTION_LOCK_GATE)
                && TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_GUARD_REST_YIELD);
    }

    /**
     * Whether the work-tool provenance mixin was merged into Townstead.
     *
     * <p>One mixin, so no "both halves" argument applies — but the same "applied, not fired" criterion
     * does, and for a sharper reason than the coordination pair. A villager only reaches the copy site
     * at the start of a work shift, so a world that has just loaded at night would report the
     * capability as missing for hours if firing were the test, and {@code ConfigValidator} would tell
     * the operator their switch was degraded when it was merely early. Whether the hook has actually
     * been reached is reported separately by {@code /crime debug townstead}.
     */
    public static boolean equipmentProvenanceInstalled() {
        return TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_WORK_TOOL_PROVENANCE);
    }

    /**
     * Whether the dialogue-entry mixin was merged into Townstead's own screen.
     *
     * <p>Client-only by construction, and that shows up here as an asymmetry worth stating rather than
     * hiding: on a dedicated server this is always false, because the mixin is in the config's
     * {@code client} list and is never applied there. That is the honest answer — the capability is a
     * button, and a dedicated server draws none — and no config switch depends on it, so nothing reports
     * as degraded because of it.
     */
    /**
     * Whether the storage-policy mixin was merged into Townstead's sourcing search.
     *
     * <p>One mixin, and the same "applied, not fired" criterion as the others, for the same reason:
     * {@code ConfigValidator} runs at setup and on every reload, long before any worker has looked for
     * anything, and a check that waited for the hook to fire would report every boot as degraded. What
     * "applied" buys is the fact that matters to a server owner turning property law on -- the hook is
     * installed, so a reserved container really will be skipped the first time a worker looks at it.
     */
    public static boolean storagePolicyInstalled() {
        return TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_STORAGE_POLICY);
    }

    public static boolean dialogueEntryInstalled() {
        return TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_DIALOGUE_ENTRY);
    }

    /**
     * Whether the operator has switched the Townstead integration on at all.
     *
     * <p>Separate from {@link #isAvailable()} because the mixin layer needs it and cannot use the
     * rest: those hooks run inside Townstead's own methods, on installs where the reflective binding
     * may have bound nothing, and the one thing they must still honour is the kill switch. Any throw
     * — no config loaded, a unit test, a hook that somehow ran before mod setup — reads as "off",
     * which is the answer that leaves Townstead's behaviour exactly as it would be without MCA: Crime.
     */
    public static boolean integrationEnabled() {
        try {
            return McaCrimeConfig.COMMON.townsteadEnabled.get();
        } catch (Throwable t) {
            return false;
        }
    }

    // --- queries ---------------------------------------------------------------------------------

    public static TownsteadQueryResult<TownsteadVillagerView> villager(@Nullable Entity entity) {
        return query(current -> current.villager(entity));
    }

    public static TownsteadQueryResult<TownsteadNeedsView> needs(@Nullable Entity entity) {
        return query(current -> current.needs(entity));
    }

    public static TownsteadQueryResult<TownsteadScheduleView> schedule(@Nullable Entity entity) {
        return query(current -> current.schedule(entity));
    }

    public static TownsteadQueryResult<TownsteadLifeStageView> lifeStage(@Nullable Entity entity) {
        return query(current -> current.lifeStage(entity));
    }

    public static TownsteadQueryResult<TownsteadBuildingView> buildingAt(@Nullable ServerLevel level,
                                                                         @Nullable BlockPos pos) {
        return query(current -> current.buildingAt(level, pos));
    }

    /**
     * Every recognised Townstead building overlapping this position, with bounds, kind and the village
     * revision they were read at.
     *
     * <p>Distinct from {@link #buildingAt} in what it is allowed to answer, not only in how much: the
     * facade lookup returns the first match in the nearest village and carries no revision, so it
     * cannot say whether a position sits in two villages' overlapping claims and cannot be used to
     * revalidate a stored reference. This can, and an empty list is a real answer — nothing recognised
     * here — rather than a failure.
     */
    public static TownsteadQueryResult<List<TownsteadBuildingView>> buildingsAt(@Nullable ServerLevel level,
                                                                                @Nullable BlockPos pos) {
        return query(current -> current.buildingsAt(level, pos));
    }

    /** The current revision of a village's building record, which a stored reference is checked against. */
    public static TownsteadQueryResult<Integer> villageRevision(@Nullable ServerLevel level, int villageId) {
        return query(current -> current.villageRevision(level, villageId));
    }

    /**
     * Feeds a villager MCA: Crime is holding, through Townstead's own consumption flow.
     *
     * <p>The value is whether the villager actually started eating. {@code AVAILABLE(false)} covers the
     * ordinary refusals — the item is not food, or they are already eating — and is not an error.
     */
    public static TownsteadQueryResult<Boolean> feedInCustody(@Nullable LivingEntity prisoner,
                                                              @Nullable ItemStack food,
                                                              @Nullable BlockPos source) {
        return query(current -> current.feedInCustody(prisoner, food, source));
    }

    public static TownsteadQueryResult<TownsteadCalendarView> calendar(@Nullable MinecraftServer server) {
        return query(current -> current.calendar(server));
    }

    public static TownsteadQueryResult<TownsteadSpiritView> spirit(@Nullable ServerLevel level, int villageId) {
        return query(current -> current.spirit(level, villageId));
    }

    /** Plays a Townstead reaction for a public consequence; the value is how many reactions played. */
    public static TownsteadQueryResult<Integer> dispatchReaction(@Nullable ServerLevel level,
                                                                 @Nullable LivingEntity villager,
                                                                 @Nullable ResourceLocation taskId,
                                                                 String phase) {
        return query(current -> current.dispatchReaction(level, villager, taskId, phase));
    }

    // --- 0.8.0 adapter queries ---------------------------------------------------------------------

    /** Which adapter(s) are live, in one line. Empty when nothing is bound. */
    public static String adapter() {
        Ops current = ops;
        return current == null ? "" : current.adapter();
    }

    public static int apiGeneration() {
        Ops current = ops;
        return current == null ? 0 : current.apiGeneration();
    }

    public static int apiRevision() {
        Ops current = ops;
        return current == null ? 0 : current.apiRevision();
    }

    public static String apiStatus() {
        Ops current = ops;
        return current == null ? "not bound" : current.apiStatus();
    }

    /**
     * Where one capability is provided from right now. The mixin-backed capabilities are MCA: Crime's
     * own hooks, the start-gate is MCA: Crime's own, and the rest come from the bound adapter.
     */
    public static TownsteadCapabilitySource source(TownsteadCapability capability) {
        if (capability == null) {
            return TownsteadCapabilitySource.NONE;
        }
        switch (capability) {
            case EQUIPMENT_PROVENANCE -> {
                return adapterHas(TownsteadCapability.PROP_DETECTION) ? TownsteadCapabilitySource.INTERNAL
                        : equipmentProvenanceInstalled() ? TownsteadCapabilitySource.MIXIN
                        : TownsteadCapabilitySource.NONE;
            }
            case ACTIVITY_COORDINATION, STORAGE_POLICY, CLIENT_DIALOGUE_ENTRY -> {
                return has(capability) ? TownsteadCapabilitySource.MIXIN : TownsteadCapabilitySource.NONE;
            }
            case WORK_SUSPENSION -> {
                return TownsteadCapabilitySource.CRIME;
            }
            default -> {
                Ops current = ops;
                return current == null || !integrationEnabled() ? TownsteadCapabilitySource.NONE
                        : current.source(capability);
            }
        }
    }

    public static Map<TownsteadCapability, String> notes() {
        Ops current = ops;
        return current == null ? Map.of() : current.notes();
    }

    public static List<String> eventSubscriptions() {
        Ops current = ops;
        return current == null ? List.of() : current.eventSubscriptions();
    }

    /**
     * Whether Townstead publishes MCA: Crime's public events into its Chronicles itself. True even when
     * the integration switch is off, because Townstead's bridge does not ask MCA: Crime's config.
     */
    public static boolean nativeChronicleBridge() {
        Ops current = ops;
        return current != null && current.nativeChronicleBridge();
    }

    /** Whether Townstead's capture amnesty is merged into MCA: Crime's offender resolution. */
    public static boolean nativeCaptureAmnesty() {
        Ops current = ops;
        return current != null && current.nativeCaptureAmnesty();
    }

    /** Townstead's own answer to "is this stack one of its display props". */
    public static TownsteadQueryResult<Boolean> isDisplayProp(@Nullable ItemStack stack) {
        return query(current -> current.isDisplayProp(stack));
    }

    /** Townstead's judgement of whether {@code consumer} may eat or drink {@code stack}, diets included. */
    public static TownsteadQueryResult<TownsteadConsumable> consumable(@Nullable LivingEntity consumer,
                                                                       @Nullable ItemStack stack) {
        return query(current -> current.consumable(consumer, stack));
    }

    public static TownsteadQueryResult<Boolean> recoveryGate(@Nullable Entity entity) {
        return query(current -> current.recoveryGate(entity));
    }

    public static TownsteadQueryResult<TownsteadVillageView> village(@Nullable ServerLevel level, int villageId) {
        return query(current -> current.village(level, villageId));
    }

    /** The settlement whose town range contains {@code pos}, with no nearest-village fallback. */
    public static TownsteadQueryResult<TownsteadVillageView> villageWithin(@Nullable ServerLevel level,
                                                                           @Nullable BlockPos pos) {
        return query(current -> current.villageWithin(level, pos));
    }

    /** The containing or nearest settlement. Proximity, which is never jurisdiction on its own. */
    public static TownsteadQueryResult<TownsteadVillageView> villageNearest(@Nullable ServerLevel level,
                                                                            @Nullable BlockPos pos) {
        return query(current -> current.villageNearest(level, pos));
    }

    public static TownsteadQueryResult<TownsteadVillageView> homeVillage(@Nullable Entity entity) {
        return query(current -> current.homeVillage(entity));
    }

    public static TownsteadQueryResult<List<TownsteadBuildingView>> buildingsOf(@Nullable ServerLevel level,
                                                                                int villageId) {
        return query(current -> current.buildingsOf(level, villageId));
    }

    /** The last state Townstead saw for a resident. Context only; never a witness. */
    public static TownsteadQueryResult<TownsteadResidentView> resident(@Nullable MinecraftServer server,
                                                                       @Nullable java.util.UUID id) {
        return query(current -> current.resident(server, id));
    }

    public static TownsteadQueryResult<Boolean> reactionLocked(@Nullable LivingEntity villager) {
        return query(current -> current.reactionLocked(villager));
    }

    public static TownsteadQueryResult<List<String>> systems() {
        return query(Ops::systems);
    }

    public static TownsteadQueryResult<Boolean> systemEnabled(@Nullable String system) {
        return query(current -> current.systemEnabled(system));
    }

    public static TownsteadQueryResult<OptionalLong> emitChronicle(@Nullable ServerLevel level,
                                                                   @Nullable LivingEntity actor,
                                                                   @Nullable LivingEntity other,
                                                                   @Nullable String triggerKey, float magnitude,
                                                                   @Nullable Map<String, String> params) {
        return query(current -> current.emitChronicle(level, actor, other, triggerKey, magnitude, params));
    }

    public static TownsteadQueryResult<TownsteadPoliticalView> settlementPolitics(@Nullable ServerLevel level,
                                                                                  int villageId) {
        return query(current -> current.settlementPolitics(level, villageId));
    }

    public static TownsteadQueryResult<Boolean> mayAct(@Nullable MinecraftServer server, @Nullable java.util.UUID person,
                                                       @Nullable ResourceLocation faction,
                                                       @Nullable ResourceLocation capability) {
        return query(current -> current.mayAct(server, person, faction, capability));
    }

    public static TownsteadQueryResult<Set<String>> storageRolesAt(@Nullable ServerLevel level,
                                                                   @Nullable BlockPos pos) {
        return query(current -> current.storageRolesAt(level, pos));
    }

    public static TownsteadQueryResult<String> worksiteAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return query(current -> current.worksiteAt(level, pos));
    }

    /**
     * The one place a Townstead call can fail. Nothing below this line escapes into gameplay code: an
     * unbound bridge is "unavailable", and a throwing one is "failed" with the exception's name, which
     * is what {@code /crime debug townstead} prints.
     */
    private static <T> TownsteadQueryResult<T> query(java.util.function.Function<Ops, TownsteadQueryResult<T>> call) {
        Ops current = ops;
        if (current == null) {
            return TownsteadQueryResult.unavailable(status);
        }
        try {
            if (!integrationEnabled()) {
                return TownsteadQueryResult.unavailable("disabled by config");
            }
            TownsteadQueryResult<T> result = call.apply(current);
            return result == null ? TownsteadQueryResult.unavailable("no answer") : result;
        } catch (Throwable t) {
            return TownsteadQueryResult.failed(t.getClass().getSimpleName());
        }
    }
}
