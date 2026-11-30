package dev.otectus.mcacrime.compat.townstead;

import dev.otectus.mcacrime.compat.TownsteadCapability;
import dev.otectus.mcacrime.compat.TownsteadNeedReading;
import dev.otectus.mcacrime.compat.TownsteadNeeds;
import dev.otectus.mcacrime.compat.TownsteadNeedsView;
import net.minecraft.server.level.ServerLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The v1 adapter against a generated {@code api.v1} surface ({@link FakeTownsteadV1}): negotiation, the
 * revision gate, every failure path, exact overload selection, the event-subscription lifecycle and the
 * needs mapping. Runs in the ordinary {@code test} pass on both platforms, with no Townstead jar.
 */
class TownsteadV1AdapterTest {

    private static boolean gameAvailable;

    /**
     * v1 descriptors name vanilla {@code Entity} and {@code Level}, and a proxy of an interface initialises
     * its parameter types, so this runs in the bootstrapped JVM ({@code bootstrapTest}).
     */
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapGame() {
        try {
            net.minecraft.SharedConstants.tryDetectVersion();
            try {
                net.minecraft.server.Bootstrap.bootStrap();
            } catch (Throwable forgeNetworking) {
                // Vanilla registries are in place even when Forge's network hooks fail off the launcher.
            }
            Class.forName("net.minecraft.world.entity.Entity", true, TownsteadV1AdapterTest.class.getClassLoader());
            gameAvailable = true;
        } catch (Throwable unavailable) {
            gameAvailable = false;
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void requireGame() {
        org.junit.jupiter.api.Assumptions.assumeTrue(gameAvailable, "no bootstrapped Minecraft in this JVM");
    }

    @AfterEach
    void reset() {
        FakeTownsteadV1.api = null;
        FakeTownsteadV1.throwOnGet = false;
    }

    /** A live fake API at one generation and revision, with the given facades. */
    private static Object install(FakeTownsteadV1.Surface surface, int generation, int revision,
                                  Map<String, Object> facades) throws Exception {
        Map<String, Function<Object[], Object>> answers = new HashMap<>();
        answers.put("getApiVersion", args -> generation);
        answers.put("getApiRevision", args -> revision);
        answers.put("getModVersion", args -> "0.8.0-fake");
        for (String facade : List.of("villagers", "villages", "calendar", "social", "events", "chronicles", "work",
                "settings", "politics")) {
            String owner = Character.toUpperCase(facade.charAt(0)) + facade.substring(1) + "Api";
            Object instance = facades.containsKey(facade) ? facades.get(facade) : surface.proxy(owner, Map.of(), null);
            answers.put(facade, args -> instance);
        }
        Object api = surface.proxy("TownsteadApiV1", answers, null);
        FakeTownsteadV1.api = api;
        return api;
    }

    @Test
    void aCompleteSurfaceBindsAndNegotiatesEveryDeclaredCapability() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        TownsteadV1Binding.Resolution bound = TownsteadV1Binding.resolveAgainst(surface.loader);
        assertEquals(TownsteadV1Binding.Status.BOUND, bound.status(), bound.reason());
        assertEquals(List.of(), bound.unresolved());

        install(surface, 1, 2, Map.of());
        TownsteadV1Binding.Resolution live = bound.negotiate();
        assertEquals(TownsteadV1Binding.Status.NEGOTIATED, live.status(), live.reason());
        assertEquals(1, live.generation());
        assertEquals(2, live.revision());
        assertEquals("0.8.0-fake", live.modVersion());
        assertEquals(TownsteadV1Binding.DECLARED_CAPABILITIES, live.capabilities());
    }

    @Test
    void revisionOneLeavesEveryRevisionTwoMemberUnbound() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        install(surface, 1, 1, Map.of());
        TownsteadV1Binding.Resolution live = TownsteadV1Binding.resolveAgainst(surface.loader).negotiate();

        assertEquals(TownsteadV1Binding.Status.NEGOTIATED, live.status());
        assertFalse(live.has(TownsteadCapability.WORLD_SETTINGS), "settings arrived in revision 2");
        assertFalse(live.has(TownsteadCapability.POLITICAL_CONTEXT), "politics arrived in revision 2");
        assertFalse(live.has(TownsteadV1Binding.VG_WITHIN),
                "within is a default returning empty before revision 2; it must not be read as 'nowhere'");
        assertTrue(live.has(TownsteadCapability.VILLAGE_IDENTITY), "village identity does not need within");
        assertTrue(live.reason().contains("revision 1"), live.reason());
    }

    @Test
    void anUnknownGenerationDegradesTheWholeV1PathExplicitly() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        install(surface, 2, 0, Map.of());
        TownsteadV1Binding.Resolution live = TownsteadV1Binding.resolveAgainst(surface.loader).negotiate();

        assertEquals(TownsteadV1Binding.Status.UNSUPPORTED_GENERATION, live.status());
        assertTrue(live.capabilities().isEmpty());
        assertTrue(live.reason().contains("generation 2"), live.reason());
    }

    @Test
    void aMissingImplementationIsFailedRatherThanThrown() {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        FakeTownsteadV1.throwOnGet = true;
        TownsteadV1Binding.Resolution live = TownsteadV1Binding.resolveAgainst(surface.loader).negotiate();

        assertEquals(TownsteadV1Binding.Status.FAILED, live.status());
        assertTrue(live.capabilities().isEmpty());
    }

    @Test
    void aMissingCoreMemberIsMalformedNotPartial() {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of("TownsteadApiV1#events"));
        TownsteadV1Binding.Resolution bound = TownsteadV1Binding.resolveAgainst(surface.loader);

        assertEquals(TownsteadV1Binding.Status.MALFORMED, bound.status());
        assertTrue(bound.capabilities().isEmpty());
        assertTrue(bound.reason().contains("events"), bound.reason());
    }

    @Test
    void aMissingMemberDisablesExactlyItsCapability() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of("model.NeedLevel#enabled"));
        install(surface, 1, 2, Map.of());
        TownsteadV1Binding.Resolution live = TownsteadV1Binding.resolveAgainst(surface.loader).negotiate();

        assertFalse(live.has(TownsteadCapability.READ_NEEDS),
                "without the enabled flag a disabled need would read as a real one");
        assertTrue(live.has(TownsteadCapability.READ_VILLAGER));
        assertTrue(live.has(TownsteadCapability.BUILDING_ENUMERATION));
        assertTrue(live.unresolved().stream().anyMatch(member -> member.contains("enabled")), live.unresolved().toString());
    }

    /** The reason exact binding exists: two two-argument {@code village} overloads, and only one is right. */
    @Test
    void theIntendedOverloadIsTheOneInvoked() throws Throwable {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        List<Method> calls = new ArrayList<>();
        Object villages = surface.proxy("VillagesApi", Map.of(), calls);
        install(surface, 1, 2, Map.of("villages", villages));
        TownsteadV1Binding.Resolution live = TownsteadV1Binding.resolveAgainst(surface.loader).negotiate();

        live.handle(TownsteadV1Binding.VG_VILLAGE).invoke(villages, (ServerLevel) null, 7);

        assertEquals(1, calls.size());
        assertArrayEquals(new Class<?>[] {ServerLevel.class, int.class}, calls.get(0).getParameterTypes(),
                "VG_VILLAGE must bind village(ServerLevel, int), never village(MinecraftServer, VillageId)");
    }

    /**
     * Subscriptions open once a server exists, close on stop, and a reopen never duplicates them: Townstead's
     * registry is static and outlives a world, so a leaked or doubled subscription would deliver twice.
     */
    @Test
    void subscriptionsOpenOnceCloseOnStopAndNeverDuplicate() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        AtomicInteger active = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        List<Object> subscribedTypes = new ArrayList<>();
        Map<String, Function<Object[], Object>> eventAnswers = new HashMap<>();
        eventAnswers.put("subscribe", args -> {
            subscribedTypes.add(args[0]);
            active.incrementAndGet();
            boolean[] open = {true};
            try {
                return surface.proxy("event.Subscription", Map.of(
                        "close", ignored -> {
                            if (open[0]) {
                                open[0] = false;
                                active.decrementAndGet();
                                closed.incrementAndGet();
                            }
                            return null;
                        },
                        "isActive", ignored -> open[0]), null);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        });
        Object events = surface.proxy("EventsApi", eventAnswers, null);
        install(surface, 1, 2, Map.of("events", events));
        TownsteadV1Handles handles = new TownsteadV1Handles(TownsteadV1Binding.resolveAgainst(surface.loader).negotiate());
        TownsteadV1Events subscriptions = new TownsteadV1Events();

        subscriptions.open(handles);
        int expected = TownsteadV1Events.eventTypes().size(); // political ones included: revision 2 binds politics
        assertEquals(expected, active.get(), "one subscription per event type: " + subscriptions.unavailable());
        assertEquals(expected, subscriptions.openCount());

        subscriptions.open(handles); // a reload rebinds against the same adapter
        assertEquals(expected, active.get(), "a reopen must close the old subscriptions first");
        assertEquals(expected, closed.get());

        subscriptions.close();
        assertEquals(0, active.get(), "server stop leaves nothing subscribed");
        assertEquals(0, subscriptions.openCount());
        subscriptions.close(); // idempotent
        assertEquals(0, active.get());
    }

    @Test
    void politicalSubscriptionsWaitForThePoliticalCapability() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        AtomicInteger active = new AtomicInteger();
        Object events = surface.proxy("EventsApi", Map.of("subscribe", args -> {
            active.incrementAndGet();
            try {
                return surface.proxy("event.Subscription", Map.of(), null);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }), null);
        install(surface, 1, 1, Map.of("events", events)); // revision 1: no politics
        TownsteadV1Events subscriptions = new TownsteadV1Events();
        subscriptions.open(new TownsteadV1Handles(TownsteadV1Binding.resolveAgainst(surface.loader).negotiate()));

        long nonPolitical = TownsteadV1Events.eventTypes().values().stream().filter(political -> !political).count();
        assertEquals(nonPolitical, active.get());
        subscriptions.close();
    }

    /**
     * Needs as Townstead publishes them in v1: each on its own scale, energy higher-is-better, thirst
     * switched off yet reading a "crisis" number, temperature in a cold crisis.
     */
    @Test
    void needsAreMappedOnTheirOwnScalesWithDisabledNeedsInert() throws Exception {
        FakeTownsteadV1.Surface surface = FakeTownsteadV1.build(Set.of());
        install(surface, 1, 2, Map.of());
        TownsteadV1Handles handles = new TownsteadV1Handles(TownsteadV1Binding.resolveAgainst(surface.loader).negotiate());

        Map<String, Object> levels = new LinkedHashMap<>();
        levels.put(TownsteadNeedReading.HUNGER, level(surface, TownsteadNeedReading.HUNGER, 60, 0, 100, 80, "hungry", false, true));
        levels.put(TownsteadNeedReading.THIRST, level(surface, TownsteadNeedReading.THIRST, 2, 0, 20, 16, "dehydrated", true, false));
        levels.put(TownsteadNeedReading.ENERGY, level(surface, TownsteadNeedReading.ENERGY, 18, 0, 20, 17, "rested", false, true));
        levels.put(TownsteadNeedReading.TEMPERATURE, level(surface, TownsteadNeedReading.TEMPERATURE, 300, 0, 600, 370, "freezing", true, true));
        Map<String, Function<Object[], Object>> needs = new HashMap<>();
        needs.put("levels", args -> levels);
        needs.put("energy", args -> 18);
        needs.put("hunger", args -> 60);
        needs.put("thirst", args -> 2);
        needs.put("thirstSimulated", args -> false);
        needs.put("bodyTemperatureTenths", args -> 300);
        Object snapshot = surface.proxy("model.NeedsSnapshot", needs, null);

        TownsteadNeedsView view = handles.needsOf(snapshot);

        assertTrue(view.scaled());
        assertFalse(view.thirstApplicable(), "thirst is switched off");
        assertFalse(view.parched(), "a disabled need's crisis number must never read as a crisis");
        assertFalse(view.exhausted(), "energy 18 of 20 is rested, not exhausted -- it is not fatigue");
        assertEquals(2, view.fatigue(), "fatigue is derived once, from energy's own scale");
        assertTrue(view.thermalCrisis());
        assertTrue(view.dangerouslyCold());
        assertFalse(view.dangerouslyHot());
        assertFalse(view.restRequired(), "the recovery gate is not in the v1 record and is not guessed");
        assertEquals(0.9D, TownsteadNeeds.rest(view), 1e-9);
        assertEquals((0.6D + 0.9D) / 2D, TownsteadNeeds.wellbeing(view), 1e-9,
                "the mean covers only simulated needs, and never temperature");
    }

    private static Object level(FakeTownsteadV1.Surface surface, String id, int value, int min, int max, int neutral,
                                String band, boolean crisis, boolean enabled) throws Exception {
        Map<String, Function<Object[], Object>> answers = new HashMap<>();
        answers.put("needId", args -> id);
        answers.put("value", args -> value);
        answers.put("min", args -> min);
        answers.put("max", args -> max);
        answers.put("neutral", args -> neutral);
        answers.put("band", args -> band);
        answers.put("crisis", args -> crisis);
        answers.put("enabled", args -> enabled);
        Object proxy = surface.proxy("model.NeedLevel", answers, null);
        assertNotNull(proxy);
        return proxy;
    }
}
