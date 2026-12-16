package dev.otectus.mcacrime.compat.reputation;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link CrimeReputationCompat.IntegrationProbe} checks MCA: Reputation integration
 * availability without calling {@code McaReputationApi.resolve(null, ...)}, supporting 0.7.1+,
 * 0.7.0 and older Reputation builds cleanly.
 */
class CrimeReputationWritesAcceptedTest {

    private static final ResourceLocation SOURCE = McaCrime.id("crime_bridge");

    private static boolean apiResult;
    private static boolean configResult;
    private static boolean throwOnReflect;
    private static final AtomicInteger API_CALLS = new AtomicInteger();
    private static final AtomicInteger CONFIG_CALLS = new AtomicInteger();
    private static final AtomicReference<ResourceLocation> LAST_SOURCE = new AtomicReference<>();

    public static boolean fakeIsIntegrationEnabled(ResourceLocation source) {
        API_CALLS.incrementAndGet();
        LAST_SOURCE.set(source);
        if (throwOnReflect) {
            throw new IllegalStateException("simulated error");
        }
        return apiResult;
    }

    public static boolean fakeCrimeIntegrationEnabled() {
        CONFIG_CALLS.incrementAndGet();
        if (throwOnReflect) {
            throw new IllegalStateException("simulated config error");
        }
        return configResult;
    }

    @BeforeEach
    void resetCounters() {
        apiResult = true;
        configResult = true;
        throwOnReflect = false;
        API_CALLS.set(0);
        CONFIG_CALLS.set(0);
        LAST_SOURCE.set(null);
    }

    @Test
    void primaryApiMethodIsPreferredOverConfigFallback() throws Exception {
        Method apiMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeIsIntegrationEnabled", ResourceLocation.class);
        Method configMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeCrimeIntegrationEnabled");

        apiResult = true;
        assertTrue(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, apiMethod, configMethod, SOURCE));
        assertEquals(1, API_CALLS.get());
        assertEquals(0, CONFIG_CALLS.get());
        assertEquals(SOURCE, LAST_SOURCE.get());

        apiResult = false;
        assertFalse(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, apiMethod, configMethod, SOURCE));
        assertEquals(2, API_CALLS.get());
        assertEquals(0, CONFIG_CALLS.get());
    }

    @Test
    void olderConfigFallbackIsUsedWhenPrimaryApiMethodIsAbsent() throws Exception {
        Method configMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeCrimeIntegrationEnabled");

        configResult = false;
        assertFalse(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, null, configMethod, SOURCE));
        assertEquals(1, CONFIG_CALLS.get());

        configResult = true;
        assertTrue(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, null, configMethod, SOURCE));
        assertEquals(2, CONFIG_CALLS.get());
    }

    @Test
    void ancientReputationWithoutEitherMethodTrustsIsEnabled() {
        assertTrue(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, null, null, SOURCE));
        assertNull(LAST_SOURCE.get());
    }

    @Test
    void disabledReputationShortCircuitsWithoutInvokingProbes() throws Exception {
        Method apiMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeIsIntegrationEnabled", ResourceLocation.class);
        Method configMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeCrimeIntegrationEnabled");

        assertFalse(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> false, apiMethod, configMethod, SOURCE));
        assertEquals(0, API_CALLS.get());
        assertEquals(0, CONFIG_CALLS.get());

        assertFalse(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> { throw new LinkageError("missing"); }, apiMethod, configMethod, SOURCE));
    }

    @Test
    void reflectiveFailureFallsBackSafelyToApiEnabled() throws Exception {
        Method apiMethod = CrimeReputationWritesAcceptedTest.class
                .getMethod("fakeIsIntegrationEnabled", ResourceLocation.class);
        throwOnReflect = true;

        assertTrue(CrimeReputationCompat.IntegrationProbe.checkIntegrationEnabled(
                () -> true, apiMethod, null, SOURCE));
    }
}
