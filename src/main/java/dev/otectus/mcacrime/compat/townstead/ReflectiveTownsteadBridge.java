package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.compat.TownsteadBuildingIndex;
import dev.otectus.mcacrime.compat.TownsteadBuildingView;
import dev.otectus.mcacrime.compat.TownsteadCalendarView;
import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadCapabilitySource;
import dev.otectus.mcacrime.compat.TownsteadConsumable;
import dev.otectus.mcacrime.compat.TownsteadLifeStageView;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.neoforged.fml.ModList;

import org.jetbrains.annotations.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The real {@link TownsteadBridge.Ops}: Townstead's versioned v1 API where it can answer, the legacy
 * facade where it cannot, and a few named internals for what neither expresses.
 *
 * <p>Instantiated by name from {@code TownsteadBridge} only after {@code ModList} has confirmed
 * Townstead is present and the master switch is on, which is why this class may reference the other
 * classes of this package — and why nothing outside it may reference <em>it</em>.
 *
 * <h2>One source per capability</h2>
 *
 * <p>Every capability is answered by exactly one adapter, chosen once at construction:
 *
 * <ul>
 *   <li>The v1 API ({@link TownsteadV1Binding}) wins wherever it bound and negotiated.</li>
 *   <li>The legacy facade ({@link TownsteadBinding}) answers what v1 cannot express — the stage behaviour
 *       flags, the fatigue recovery gate, custody consumption — and everything on a Townstead that
 *       predates v1.</li>
 *   <li>The legacy overlay enumeration and its revision are used <b>only</b> on a Townstead without the
 *       v1 entry point. Townstead 0.8.0 migrates every overlay back into MCA and clears the record, so on
 *       0.8.0 that enumeration is a migration remnant that would answer "no buildings" for every
 *       facility; selecting it there would turn every jail into a missing one.</li>
 *   <li>Display-prop and consumable judgements come from {@link TownsteadInternals}.</li>
 * </ul>
 *
 * <p>The same rule keeps the event subscriptions single: they are opened by this instance, closed by it,
 * and a reload replaces the instance only after closing the old one's.
 */
public final class ReflectiveTownsteadBridge implements TownsteadBridge.Ops {

    /** Capabilities the legacy manifest reaches through Townstead internals rather than its facade. */
    private static final Set<TownsteadCapability> LEGACY_INTERNAL = EnumSet.of(
            TownsteadCapability.READ_SPIRIT, TownsteadCapability.STAGE_CAPABILITIES,
            TownsteadCapability.DISPATCH_REACTION, TownsteadCapability.BUILDING_ENUMERATION,
            TownsteadCapability.BUILDING_FRESHNESS, TownsteadCapability.CONSUMPTION_IN_CUSTODY);

    /** Capabilities only the legacy layer (facade or internals) can provide even beside v1. */
    private static final Set<TownsteadCapability> LEGACY_ONLY = EnumSet.of(
            TownsteadCapability.STAGE_CAPABILITIES, TownsteadCapability.NEEDS_RECOVERY_GATE,
            TownsteadCapability.CONSUMPTION_IN_CUSTODY);

    /** Capabilities only the internal adapter provides. */
    private static final Set<TownsteadCapability> INTERNAL_ONLY = EnumSet.of(
            TownsteadCapability.PROP_DETECTION, TownsteadCapability.CONSUMABLE_SELECTION);

    /** Capabilities a mixin, MCA: Crime itself, the client, or an unshipped upstream contract provides. */
    private static final Set<TownsteadCapability> NOT_ADAPTER = EnumSet.of(
            TownsteadCapability.ACTIVITY_COORDINATION, TownsteadCapability.EQUIPMENT_PROVENANCE,
            TownsteadCapability.STORAGE_POLICY, TownsteadCapability.CLIENT_DIALOGUE_ENTRY,
            TownsteadCapability.WORK_SUSPENSION, TownsteadCapability.DIALOGUE_DETECTION,
            TownsteadCapability.CAPTURE_POLICY, TownsteadCapability.STORAGE_RECEIPTS,
            TownsteadCapability.RIG_ATTACHMENTS);

    private final TownsteadBinding.Resolution legacy;
    private final TownsteadV1Binding.Resolution v1Resolution;
    @Nullable
    private final TownsteadV1Handles v1;
    private final TownsteadInternals.Resolution internals;
    private final Map<TownsteadCapability, TownsteadCapabilitySource> sources;
    private final Map<TownsteadCapability, String> notes;
    private final Set<TownsteadCapability> capabilities;
    private final TownsteadBridge.State state;
    private final String version;
    private final Optional<String> variant;
    private final TownsteadV1Events events = new TownsteadV1Events();
    private final boolean nativeChronicleBridge;
    private final boolean nativeCaptureAmnesty;

    public ReflectiveTownsteadBridge() {
        ClassLoader loader = ReflectiveTownsteadBridge.class.getClassLoader();
        this.nativeChronicleBridge = safe(() -> TownsteadNativeIntegrations.chronicleBridgePresent(loader), false);
        this.nativeCaptureAmnesty = safe(() -> TownsteadNativeIntegrations.captureAmnestyMerged(loader), false);
        this.legacy = TownsteadHandles.resolution();
        this.v1Resolution = safe(() -> TownsteadV1Binding.resolveAgainst(loader).negotiate(),
                TownsteadV1Binding.absent("resolution threw"));
        this.v1 = v1Resolution.status() == TownsteadV1Binding.Status.NEGOTIATED
                ? new TownsteadV1Handles(v1Resolution) : null;
        this.internals = safe(() -> TownsteadInternals.resolveAgainst(loader), TownsteadInternals.absent());

        EnumMap<TownsteadCapability, TownsteadCapabilitySource> chosen = new EnumMap<>(TownsteadCapability.class);
        EnumMap<TownsteadCapability, String> why = new EnumMap<>(TownsteadCapability.class);
        select(chosen, why);
        this.sources = Collections.unmodifiableMap(chosen);
        this.notes = Collections.unmodifiableMap(why);
        EnumSet<TownsteadCapability> live = EnumSet.noneOf(TownsteadCapability.class);
        chosen.forEach((capability, source) -> {
            if (source != TownsteadCapabilitySource.NONE) {
                live.add(capability);
            }
        });
        this.capabilities = Collections.unmodifiableSet(live);
        Set<TownsteadCapability> expected = expected();
        if (live.isEmpty()) {
            this.state = TownsteadBridge.State.DISABLED;
        } else if (live.containsAll(expected)) {
            this.state = TownsteadBridge.State.FULL;
        } else {
            this.state = TownsteadBridge.State.PARTIAL;
        }
        this.variant = Optional.ofNullable(legacy.variant());
        this.version = ModList.get()
                .getModContainerById(TownsteadBridge.MOD_ID)
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("");
    }

    private static <T> T safe(Supplier<T> resolve, T fallback) {
        try {
            T value = resolve.get();
            return value == null ? fallback : value;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private boolean v1EntryPointPresent() {
        return v1Resolution.status() != TownsteadV1Binding.Status.ABSENT;
    }

    private void select(Map<TownsteadCapability, TownsteadCapabilitySource> chosen,
                        Map<TownsteadCapability, String> why) {
        boolean v1Live = v1 != null;
        if (v1EntryPointPresent() && !v1Live) {
            why.put(TownsteadCapability.READ_VILLAGER, "the v1 API is present but unusable ("
                    + v1Resolution.status().name().toLowerCase(Locale.ROOT) + ": " + v1Resolution.reason()
                    + "); the legacy facade answers what it can");
        }
        for (TownsteadCapability capability : TownsteadCapability.values()) {
            if (NOT_ADAPTER.contains(capability)) {
                continue;
            }
            TownsteadCapabilitySource source = TownsteadCapabilitySource.NONE;
            if (INTERNAL_ONLY.contains(capability)) {
                if (internals.has(capability)) {
                    source = TownsteadCapabilitySource.INTERNAL;
                } else {
                    why.put(capability, capability == TownsteadCapability.PROP_DETECTION
                            ? "this Townstead has no HandProps (display props arrived in 0.8.0)"
                            : "this Townstead's consumable and diet tables did not bind");
                }
            } else if (capability == TownsteadCapability.BUILDING_ENUMERATION) {
                if (v1Live && v1.has(capability)) {
                    source = TownsteadCapabilitySource.V1_API;
                } else if (!v1EntryPointPresent() && legacy.has(capability)) {
                    source = TownsteadCapabilitySource.INTERNAL;
                } else if (v1EntryPointPresent()) {
                    why.put(capability, "the v1 building enumeration is not usable here, and the legacy overlay "
                            + "record is not consulted beside the v1 API: Townstead 0.8.0 migrated its overlays "
                            + "back into MCA, so that record answers 'no buildings' for every facility");
                }
            } else if (capability == TownsteadCapability.BUILDING_FRESHNESS) {
                if (!v1EntryPointPresent() && legacy.has(capability)
                        && legacy.has(TownsteadCapability.BUILDING_ENUMERATION)) {
                    source = TownsteadCapabilitySource.INTERNAL;
                } else {
                    why.put(capability, v1EntryPointPresent()
                            ? "Townstead's v1 building record carries no revision or generation; stored facilities "
                            + "are re-checked by a limited geometry signature, never by a fabricated revision"
                            : "the overlay revision did not bind");
                }
            } else if (LEGACY_ONLY.contains(capability)) {
                if (legacy.has(capability)) {
                    source = legacyLabel(capability);
                } else {
                    why.put(capability, "the legacy read it needs did not bind, and the v1 API has no equivalent");
                }
            } else if (v1Live && v1.has(capability)) {
                source = TownsteadCapabilitySource.V1_API;
            } else if (legacy.has(capability)) {
                source = legacyLabel(capability);
            } else if (v1Live && TownsteadV1Binding.DECLARED_CAPABILITIES.contains(capability)) {
                why.put(capability, "needs a v1 member this Townstead's API revision (" + v1Resolution.revision()
                        + ") does not have, or one that did not bind");
            }
            chosen.put(capability, source);
        }
    }

    private static TownsteadCapabilitySource legacyLabel(TownsteadCapability capability) {
        return LEGACY_INTERNAL.contains(capability) ? TownsteadCapabilitySource.INTERNAL
                : TownsteadCapabilitySource.LEGACY_API;
    }

    /** What a Townstead of this generation can be expected to provide, for FULL versus PARTIAL. */
    private Set<TownsteadCapability> expected() {
        if (v1 == null) {
            return TownsteadBinding.DECLARED_CAPABILITIES;
        }
        EnumSet<TownsteadCapability> out = EnumSet.copyOf(TownsteadV1Binding.DECLARED_CAPABILITIES);
        for (TownsteadV1Binding.Member member : TownsteadV1Binding.MANIFEST) {
            if (member.capability() != null && !member.isOptional() && member.since() > v1Resolution.revision()) {
                out.remove(member.capability());
            }
        }
        out.addAll(LEGACY_ONLY);
        out.addAll(INTERNAL_ONLY);
        return out;
    }

    private TownsteadCapabilitySource sourceOf(TownsteadCapability capability) {
        return sources.getOrDefault(capability, TownsteadCapabilitySource.NONE);
    }

    private boolean fromV1(TownsteadCapability capability) {
        return v1 != null && sourceOf(capability) == TownsteadCapabilitySource.V1_API;
    }

    // --- identity and diagnostics ----------------------------------------------------------------

    @Override
    public TownsteadBridge.State state() {
        return state;
    }

    @Override
    public Set<TownsteadCapability> capabilities() {
        return capabilities;
    }

    @Override
    public String detectedVersion() {
        return version;
    }

    @Override
    public Optional<String> variant() {
        return variant;
    }

    @Override
    public List<String> unresolvedMembers() {
        List<String> out = new ArrayList<>();
        // Legacy misses only matter for a capability this adapter would actually take from legacy.
        if (v1 == null) {
            legacy.unresolved().forEach(member -> out.add("legacy:" + member));
        } else {
            for (String member : legacy.unresolved()) {
                out.add("legacy:" + member);
            }
            v1Resolution.unresolved().forEach(member -> out.add("v1:" + member));
        }
        internals.unresolved().forEach(member -> out.add("internal:" + member));
        return List.copyOf(out);
    }

    @Override
    public String adapter() {
        StringBuilder out = new StringBuilder();
        if (v1 != null) {
            out.append("v1 r").append(v1Resolution.revision());
        }
        boolean legacyUsed = false;
        boolean internalUsed = false;
        for (TownsteadCapabilitySource source : sources.values()) {
            legacyUsed |= source == TownsteadCapabilitySource.LEGACY_API;
            internalUsed |= source == TownsteadCapabilitySource.INTERNAL;
        }
        if (legacyUsed) {
            out.append(out.length() == 0 ? "" : " + ").append("legacy facade");
        }
        if (internalUsed) {
            out.append(out.length() == 0 ? "" : " + ").append("internals");
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    @Override
    public int apiGeneration() {
        return v1Resolution.generation();
    }

    @Override
    public int apiRevision() {
        return v1Resolution.revision();
    }

    @Override
    public String apiStatus() {
        String status = v1Resolution.status().name().toLowerCase(Locale.ROOT);
        String reason = v1Resolution.reason();
        String next = v1Resolution.nextGenerationPresent() ? "; a later API generation (v2) is also present" : "";
        return status + (reason.isEmpty() ? "" : " — " + reason) + next;
    }

    @Override
    public TownsteadCapabilitySource source(TownsteadCapability capability) {
        return sourceOf(capability);
    }

    @Override
    public Map<TownsteadCapability, String> notes() {
        return notes;
    }

    @Override
    public void start(@Nullable MinecraftServer server) {
        if (server != null && v1 != null) {
            events.open(v1);
        }
    }

    @Override
    public void stop() {
        events.close();
    }

    @Override
    public boolean nativeChronicleBridge() {
        return nativeChronicleBridge;
    }

    @Override
    public boolean nativeCaptureAmnesty() {
        return nativeCaptureAmnesty;
    }

    @Override
    public List<String> eventSubscriptions() {
        List<String> out = new ArrayList<>(events.subscribed());
        events.unavailable().forEach(missing -> out.add("unavailable: " + missing));
        return out;
    }

    // --- villagers -------------------------------------------------------------------------------

    @Override
    public TownsteadQueryResult<TownsteadVillagerView> villager(@Nullable Entity entity) {
        if (!fromV1(TownsteadCapability.READ_VILLAGER)) {
            return TownsteadHandles.villager(entity);
        }
        return v1.villager(entity).map(view -> view.withNeeds(mergeNeeds(view.needs(), view, entity)));
    }

    @Override
    public TownsteadQueryResult<TownsteadNeedsView> needs(@Nullable Entity entity) {
        if (!fromV1(TownsteadCapability.READ_NEEDS)) {
            return TownsteadHandles.needs(entity);
        }
        // The full snapshot rather than v1's cheaper needs read: the stage's own "needs" flag is decided by
        // the stage id, which only the snapshot carries, and the snapshot cache in front of this bounds
        // how often it is asked.
        return villager(entity).map(TownsteadVillagerView::needs);
    }

    /**
     * Completes a v1 needs reading with the two things v1 does not carry: whether this life stage has
     * needs at all (the legacy stage flag; an egg's pinned numbers are not a reading), and the fatigue
     * recovery gate. Neither is ever inferred: unread is reported as unread.
     */
    private TownsteadNeedsView mergeNeeds(TownsteadNeedsView needs, TownsteadVillagerView view, @Nullable Entity entity) {
        if (!needs.tracked()) {
            return needs;
        }
        if (legacy.has(TownsteadCapability.STAGE_CAPABILITIES)) {
            TownsteadHandles.StageFlagsView flags = TownsteadHandles.stageFlagsFor(view.rootId(), view.lifeStageId());
            if (flags.known() && !flags.needs()) {
                return TownsteadNeedsView.untracked();
            }
        }
        if (legacy.has(TownsteadCapability.NEEDS_RECOVERY_GATE)) {
            TownsteadQueryResult<Boolean> gate = TownsteadHandles.recoveryGate(entity);
            if (gate.isAvailable()) {
                return needs.withRecoveryGate(gate.orThrow(), true);
            }
        }
        return needs;
    }

    @Override
    public TownsteadQueryResult<TownsteadScheduleView> schedule(@Nullable Entity entity) {
        return fromV1(TownsteadCapability.READ_SCHEDULE) ? v1.schedule(entity) : TownsteadHandles.schedule(entity);
    }

    @Override
    public TownsteadQueryResult<TownsteadLifeStageView> lifeStage(@Nullable Entity entity) {
        if (!fromV1(TownsteadCapability.READ_ROOT)) {
            return TownsteadHandles.lifeStage(entity);
        }
        TownsteadQueryResult<TownsteadVillagerView> snapshot = v1.villager(entity);
        TownsteadVillagerView view = snapshot.orElse(null);
        if (view == null) {
            return snapshot.isFailed() ? TownsteadQueryResult.failed(snapshot.describe())
                    : TownsteadQueryResult.unavailable(snapshot.describe());
        }
        if (view.rootId().isEmpty() || view.lifeStageId().isEmpty()) {
            return TownsteadQueryResult.unavailable("this entity has no Townstead life stage");
        }
        TownsteadV1Handles.StageShape shape = v1.stage(view.rootId(), view.lifeStageId());
        if (shape == null) {
            return TownsteadQueryResult.unavailable("no life stage '" + view.lifeStageId() + "' in root '"
                    + view.rootId() + "'");
        }
        TownsteadHandles.StageFlagsView flags = legacy.has(TownsteadCapability.STAGE_CAPABILITIES)
                ? TownsteadHandles.stageFlagsFor(view.rootId(), view.lifeStageId())
                : new TownsteadHandles.StageFlagsView(false, true, true, true, "");
        return TownsteadQueryResult.available(new TownsteadLifeStageView(shape.id(), shape.label(), shape.days(),
                shape.scale(), shape.presentsAs(), shape.narrativeStart(), shape.narrativeEnd(),
                flags.known(), flags.mobile(), flags.needs(), flags.talkable(), flags.rig()));
    }

    @Override
    public TownsteadQueryResult<Boolean> recoveryGate(@Nullable Entity entity) {
        return TownsteadHandles.recoveryGate(entity);
    }

    @Override
    public TownsteadQueryResult<TownsteadResidentView> resident(@Nullable MinecraftServer server, @Nullable UUID id) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.VILLAGER_RECORDS) : v1.resident(server, id);
    }

    // --- buildings and villages -------------------------------------------------------------------

    @Override
    public TownsteadQueryResult<TownsteadBuildingView> buildingAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return fromV1(TownsteadCapability.READ_BUILDING) ? v1.buildingAt(level, pos)
                : TownsteadHandles.buildingAt(level, pos);
    }

    @Override
    public TownsteadQueryResult<List<TownsteadBuildingView>> buildingsAt(@Nullable ServerLevel level,
                                                                         @Nullable BlockPos pos) {
        TownsteadCapabilitySource source = sourceOf(TownsteadCapability.BUILDING_ENUMERATION);
        if (source == TownsteadCapabilitySource.V1_API && v1 != null) {
            return TownsteadBuildingIndex.buildingsAt(level, pos, new TownsteadBuildingIndex.Source() {
                @Override
                public TownsteadQueryResult<List<TownsteadVillageView>> villages(ServerLevel in) {
                    return v1.villagesIn(in);
                }

                @Override
                public TownsteadQueryResult<List<TownsteadBuildingView>> buildings(ServerLevel in, int villageId) {
                    return v1.buildingsOf(in, villageId);
                }
            });
        }
        if (source == TownsteadCapabilitySource.INTERNAL) {
            return TownsteadHandles.buildingsAt(level, pos);
        }
        String note = notes.get(TownsteadCapability.BUILDING_ENUMERATION);
        return note == null ? TownsteadQueryResult.missing(TownsteadCapability.BUILDING_ENUMERATION)
                : TownsteadQueryResult.unavailable(note);
    }

    @Override
    public TownsteadQueryResult<List<TownsteadBuildingView>> buildingsOf(@Nullable ServerLevel level, int villageId) {
        if (!fromV1(TownsteadCapability.BUILDING_ENUMERATION) || level == null) {
            return TownsteadQueryResult.missing(TownsteadCapability.BUILDING_ENUMERATION);
        }
        return TownsteadBuildingIndex.buildings(level, villageId, new TownsteadBuildingIndex.Source() {
            @Override
            public TownsteadQueryResult<List<TownsteadVillageView>> villages(ServerLevel in) {
                return v1.villagesIn(in);
            }

            @Override
            public TownsteadQueryResult<List<TownsteadBuildingView>> buildings(ServerLevel in, int id) {
                return v1.buildingsOf(in, id);
            }
        });
    }

    @Override
    public TownsteadQueryResult<Integer> villageRevision(@Nullable ServerLevel level, int villageId) {
        if (sourceOf(TownsteadCapability.BUILDING_FRESHNESS) != TownsteadCapabilitySource.INTERNAL) {
            String note = notes.get(TownsteadCapability.BUILDING_FRESHNESS);
            return note == null ? TownsteadQueryResult.missing(TownsteadCapability.BUILDING_FRESHNESS)
                    : TownsteadQueryResult.unavailable(note);
        }
        return TownsteadHandles.villageRevision(level, villageId);
    }

    @Override
    public TownsteadQueryResult<TownsteadVillageView> village(@Nullable ServerLevel level, int villageId) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY) : v1.village(level, villageId);
    }

    @Override
    public TownsteadQueryResult<TownsteadVillageView> villageWithin(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY) : v1.within(level, pos);
    }

    @Override
    public TownsteadQueryResult<TownsteadVillageView> villageNearest(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY) : v1.nearest(level, pos);
    }

    @Override
    public TownsteadQueryResult<TownsteadVillageView> homeVillage(@Nullable Entity entity) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.VILLAGE_IDENTITY) : v1.home(entity);
    }

    // --- custody ---------------------------------------------------------------------------------

    @Override
    public TownsteadQueryResult<Boolean> feedInCustody(@Nullable LivingEntity prisoner, @Nullable ItemStack food,
                                                       @Nullable BlockPos source) {
        return TownsteadHandles.feedInCustody(prisoner, food, source);
    }

    @Override
    public TownsteadQueryResult<TownsteadConsumable> consumable(@Nullable LivingEntity consumer,
                                                                @Nullable ItemStack stack) {
        if (!internals.has(TownsteadCapability.CONSUMABLE_SELECTION)) {
            return TownsteadQueryResult.missing(TownsteadCapability.CONSUMABLE_SELECTION);
        }
        if (consumer == null || stack == null || stack.isEmpty()) {
            return TownsteadQueryResult.unavailable("nothing to judge");
        }
        try {
            boolean permitted = (boolean) internals.permitsConsumer.invoke(consumer, stack);
            boolean refusesNative = (boolean) internals.refusesNativeFood.invoke(consumer, stack);
            Object nourishment = internals.nourishment.invoke(consumer, stack);
            boolean datapack = (boolean) internals.hasEffects.invoke(stack);
            boolean hydrates = (boolean) internals.suppliesHydration.invoke(stack);
            int servings = (int) internals.servings.invoke(stack);
            boolean vanillaFood = stack.getFoodProperties(null) != null;
            boolean drink = stack.getUseAnimation() == UseAnim.DRINK || hydrates;
            boolean food = nourishment != null || (vanillaFood && !refusesNative) || (datapack && !drink);
            String reason = "";
            if (!permitted) {
                reason = "a serving condition does not admit this consumer";
            } else if (vanillaFood && refusesNative && nourishment == null && !drink) {
                permitted = false;
                reason = "this consumer's diet refuses ordinary food";
            } else if (servings > 1) {
                reason = "a multi-serving item, which custody cannot divide";
            }
            return TownsteadQueryResult.available(new TownsteadConsumable(food, drink, permitted, servings, reason));
        } catch (Throwable t) {
            return TownsteadQueryResult.failed("consumable judgement threw " + t.getClass().getSimpleName());
        }
    }

    @Override
    public TownsteadQueryResult<Boolean> isDisplayProp(@Nullable ItemStack stack) {
        if (!internals.has(TownsteadCapability.PROP_DETECTION)) {
            return TownsteadQueryResult.missing(TownsteadCapability.PROP_DETECTION);
        }
        if (stack == null || stack.isEmpty()) {
            return TownsteadQueryResult.available(Boolean.FALSE);
        }
        try {
            return TownsteadQueryResult.available((boolean) internals.isProp.invoke(stack));
        } catch (Throwable t) {
            return TownsteadQueryResult.failed("prop check threw " + t.getClass().getSimpleName());
        }
    }

    // --- calendar, spirit, reactions ----------------------------------------------------------------

    @Override
    public TownsteadQueryResult<TownsteadCalendarView> calendar(@Nullable MinecraftServer server) {
        return fromV1(TownsteadCapability.READ_CALENDAR) ? v1.calendar(server) : TownsteadHandles.calendar(server);
    }

    @Override
    public TownsteadQueryResult<TownsteadSpiritView> spirit(@Nullable ServerLevel level, int villageId) {
        return fromV1(TownsteadCapability.READ_SPIRIT) ? v1.spirit(level, villageId)
                : TownsteadHandles.spirit(level, villageId);
    }

    @Override
    public TownsteadQueryResult<Integer> dispatchReaction(@Nullable ServerLevel level, @Nullable LivingEntity villager,
                                                          @Nullable ResourceLocation taskId, String phase) {
        return fromV1(TownsteadCapability.DISPATCH_REACTION) ? v1.dispatchReaction(level, villager, taskId, phase)
                : TownsteadHandles.dispatchReaction(level, villager, taskId, phase);
    }

    @Override
    public TownsteadQueryResult<Boolean> reactionLocked(@Nullable LivingEntity villager) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.DISPATCH_REACTION)
                : v1.reactionLocked(villager);
    }

    // --- settings, chronicles, politics, work ------------------------------------------------------

    @Override
    public TownsteadQueryResult<List<String>> systems() {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS) : v1.systems();
    }

    @Override
    public TownsteadQueryResult<Boolean> systemEnabled(@Nullable String system) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.WORLD_SETTINGS) : v1.systemEnabled(system);
    }

    @Override
    public TownsteadQueryResult<OptionalLong> emitChronicle(@Nullable ServerLevel level, @Nullable LivingEntity actor,
                                                            @Nullable LivingEntity other, @Nullable String triggerKey,
                                                            float magnitude, @Nullable Map<String, String> params) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.CHRONICLE_EMIT)
                : v1.emitChronicle(level, actor, other, triggerKey, magnitude, params);
    }

    @Override
    public TownsteadQueryResult<TownsteadPoliticalView> settlementPolitics(@Nullable ServerLevel level, int villageId) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT)
                : v1.settlementPolitics(level, villageId);
    }

    @Override
    public TownsteadQueryResult<Boolean> mayAct(@Nullable MinecraftServer server, @Nullable UUID person,
                                                @Nullable ResourceLocation faction,
                                                @Nullable ResourceLocation capability) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.POLITICAL_CONTEXT)
                : v1.mayAct(server, person, faction, capability);
    }

    @Override
    public TownsteadQueryResult<Set<String>> storageRolesAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS) : v1.storageRolesAt(level, pos);
    }

    @Override
    public TownsteadQueryResult<String> worksiteAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        return v1 == null ? TownsteadQueryResult.missing(TownsteadCapability.WORKSITE_READS) : v1.worksiteAt(level, pos);
    }
}
