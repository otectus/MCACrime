package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadInvalidation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import org.jetbrains.annotations.Nullable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * MCA: Crime's subscriptions to Townstead's v1 event feed, and nothing else.
 *
 * <h2>What the events are for</h2>
 *
 * <p>Invalidation only. Townstead posts them synchronously on the server thread after a change has
 * committed, and they cannot be cancelled; every listener here drops a cached reading so the next
 * question is asked fresh, scoped to the villager, village or building the event names. None of them
 * decides anything legal, and none of them is relied on alone: structural changes without a lifecycle
 * event are still caught by the bounded periodic reconciliation in {@code TownsteadBuildingIndex}.
 *
 * <h2>Lifecycle</h2>
 *
 * <p>Townstead keeps its listener registry in a static list that outlives a world, so a subscription
 * left open would deliver into the next world's session and a second one opened on reload would
 * deliver twice. {@link #open} therefore always closes whatever this instance opened before; the bridge
 * calls {@link #close} at server stop, on every reload and whenever the adapter is replaced. Subscribing
 * happens only once a server exists.
 */
final class TownsteadV1Events {

    /** One event class: its name relative to {@code api.v1}, what it invalidates, and whether it is political. */
    private record Spec(String relative, Consumer<Object> listener, boolean political) {
    }

    private final List<AutoCloseable> open = new ArrayList<>();
    private final List<String> subscribed = new ArrayList<>();
    private final List<String> unavailable = new ArrayList<>();
    private final Map<Class<?>, Map<String, Method>> accessors = new ConcurrentHashMap<>();

    @Nullable
    private TownsteadV1Handles v1;

    /** Opens every subscription this adapter wants, closing any it held first. Never throws. */
    synchronized void open(TownsteadV1Handles handles) {
        close();
        this.v1 = handles;
        if (!handles.has(TownsteadCapability.EVENT_SUBSCRIPTIONS)) {
            unavailable.add("event_subscriptions is not bound");
            return;
        }
        boolean political = handles.has(TownsteadCapability.POLITICAL_CONTEXT);
        for (Spec spec : specs()) {
            if (spec.political() && !political) {
                continue;
            }
            Consumer<Object> guarded = event -> {
                try {
                    spec.listener().accept(event);
                } catch (Throwable ignored) {
                    // A listener that throws is logged and skipped by Townstead; nothing here is worth that.
                }
            };
            AutoCloseable subscription = handles.subscribe(spec.relative(), guarded);
            if (subscription == null) {
                unavailable.add(spec.relative());
            } else {
                open.add(subscription);
                subscribed.add(spec.relative());
            }
        }
    }

    /** Closes every subscription this instance opened. Idempotent; Townstead's close is idempotent too. */
    synchronized void close() {
        for (AutoCloseable subscription : open) {
            try {
                subscription.close();
            } catch (Throwable ignored) {
                // Closing is best effort; a failed close leaves a listener that no-ops on a stale adapter.
            }
        }
        open.clear();
        subscribed.clear();
        unavailable.clear();
        accessors.clear();
        v1 = null;
    }

    /** Every event class this adapter subscribes to, relative to {@code api.v1}, with whether it is political. */
    static Map<String, Boolean> eventTypes() {
        Map<String, Boolean> out = new java.util.LinkedHashMap<>();
        for (Spec spec : new TownsteadV1Events().specs()) {
            out.put(spec.relative(), spec.political());
        }
        return out;
    }

    synchronized int openCount() {
        return open.size();
    }

    synchronized List<String> subscribed() {
        return List.copyOf(subscribed);
    }

    synchronized List<String> unavailable() {
        return List.copyOf(unavailable);
    }

    private List<Spec> specs() {
        return List.of(
                new Spec("event.BuildingEstablishedEvent", e -> building(e, "established"), false),
                new Spec("event.BuildingRemovedEvent", e -> building(e, "removed"), false),
                new Spec("event.BuildingUpgradedEvent", e -> building(e, "upgraded"), false),
                new Spec("event.VillagerVillageChangedEvent", e -> villager(e, "village"), false),
                new Spec("event.VillagerProfessionChangedEvent", e -> villager(e, "profession"), false),
                new Spec("event.VillagerTierChangedEvent", e -> villager(e, "tier"), false),
                new Spec("event.VillagerRootChangedEvent", e -> villager(e, "root"), false),
                new Spec("event.VillagerLifeStageChangedEvent", e -> villager(e, "life_stage"), false),
                new Spec("event.VillagerCollapsedEvent", e -> villager(e, "collapsed"), false),
                new Spec("event.VillagerRecoveredEvent", e -> villager(e, "recovered"), false),
                new Spec("event.VillagerCrisisEvent", e -> villager(e, "crisis"), false),
                new Spec("event.VillagerDiedEvent", e -> villager(e, "died"), false),
                new Spec("event.VillageSpiritChangedEvent", e -> village(e, "spirit"), false),
                new Spec("event.WorldSettingsChangedEvent", this::settings, false),
                new Spec("event.SettlementFactionChangedEvent", e -> political(e, "settlement_faction"), true),
                new Spec("event.FactionStatusChangedEvent", e -> political(e, "faction_status"), true),
                new Spec("event.FactionIdentityChangedEvent", e -> political(e, "faction_identity"), true),
                new Spec("event.BondChangedEvent", e -> political(e, "bond"), true),
                new Spec("event.LegitimacyChangedEvent", e -> political(e, "legitimacy"), true),
                new Spec("event.SeatDesignatedEvent", e -> political(e, "seat"), true),
                new Spec("event.SeatLostEvent", e -> political(e, "seat"), true),
                new Spec("event.SeatMovedEvent", e -> political(e, "seat"), true));
    }

    private void building(Object event, String kind) {
        Object level = read(event, "level");
        Object village = read(event, "village");
        Object building = read(event, "buildingId");
        ResourceLocation dimension = level instanceof ServerLevel l ? l.dimension().location() : dimensionOf(village);
        int villageId = villageIdOf(village);
        if (dimension != null && villageId >= 0 && building instanceof Integer id) {
            TownsteadInvalidation.buildingChanged(dimension, villageId, id, kind,
                    level instanceof ServerLevel l ? l.getGameTime() : -1L);
        }
    }

    private void villager(Object event, String kind) {
        if (read(event, "uuid") instanceof UUID uuid) {
            TownsteadInvalidation.villagerChanged(uuid, kind);
        }
    }

    private void village(Object event, String kind) {
        Object village = read(event, "village");
        ResourceLocation dimension = dimensionOf(village);
        int villageId = villageIdOf(village);
        if (dimension != null && villageId >= 0) {
            TownsteadInvalidation.villageChanged(dimension, villageId, kind);
        }
    }

    private void settings(Object event) {
        TownsteadInvalidation.settingsChanged(strings(read(event, "systemsOn")), strings(read(event, "systemsOff")));
    }

    private void political(Object event, String kind) {
        TownsteadInvalidation.politicsChanged(kind);
    }

    @Nullable
    private ResourceLocation dimensionOf(@Nullable Object villageId) {
        TownsteadV1Handles handles = v1;
        return handles != null && handles.read(TownsteadV1Binding.VI_DIMENSION, villageId) instanceof ResourceLocation d
                ? d : null;
    }

    private int villageIdOf(@Nullable Object villageId) {
        TownsteadV1Handles handles = v1;
        return handles != null && handles.read(TownsteadV1Binding.VI_ID, villageId) instanceof Integer id ? id : -1;
    }

    /**
     * One record component of an event, through its public accessor. Event records are v1 contract and
     * are read only through accessors; the accessor is looked up once per event class and name.
     */
    @Nullable
    private Object read(@Nullable Object event, String component) {
        if (event == null) {
            return null;
        }
        try {
            Map<String, Method> byName = accessors.computeIfAbsent(event.getClass(), ignored -> new ConcurrentHashMap<>());
            Method accessor = byName.get(component);
            if (accessor == null) {
                accessor = event.getClass().getMethod(component);
                byName.put(component, accessor);
            }
            return accessor.invoke(event);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Set<String> strings(@Nullable Object value) {
        if (!(value instanceof Set<?> set)) {
            return Set.of();
        }
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (Object element : set) {
            if (element instanceof String s) {
                out.add(s);
            }
        }
        return Set.copyOf(out);
    }
}
