package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.compat.townstead.TownsteadInternals;
import dev.otectus.mcacrime.compat.townstead.TownsteadV1Binding;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Resolves {@link TownsteadV1Binding#MANIFEST} and {@link TownsteadInternals} against real Townstead jars.
 *
 * <p>For a jar with the v1 entry point, every v1 member must bind by its exact descriptor, the jar's own
 * generation and revision constants must be the ones this adapter was written against (or an additive
 * later revision), and the overloads the manifest picks must be the right ones. For a jar without it,
 * resolution must report a clean absence — that is how every Townstead before 0.8.0 reads.
 *
 * <p>Runs only under {@code townsteadProbeTest}; skips on an assumption in the ordinary {@code test} run.
 */
class TownsteadV1BindingProbeTest {

    private static final String API_IMPL = "com/aetherianartificer/townstead/api/impl/v1/TownsteadApiV1Impl.class";

    @Test
    void theV1ManifestBindsByExactDescriptorAgainstEveryV1Jar() throws Exception {
        List<TownsteadProbeJars.Pair> supplied = TownsteadProbeJars.supplied();
        Assumptions.assumeFalse(supplied.isEmpty(), "No Townstead jar supplied.");
        for (TownsteadProbeJars.Pair pair : supplied) {
            try (URLClassLoader loader = pair.loader()) {
                TownsteadV1Binding.Resolution resolution = TownsteadV1Binding.resolveAgainst(loader);
                if (!hasV1(pair)) {
                    assertEquals(TownsteadV1Binding.Status.ABSENT, resolution.status(),
                            pair + " has no api.v1 entry point and must resolve as absent, not as malformed");
                    System.out.println("[probe-v1] " + pair + ": no v1 API (" + resolution.reason() + ")");
                    continue;
                }
                assertEquals(TownsteadV1Binding.Status.BOUND, resolution.status(),
                        pair + " has the v1 entry point but did not bind: " + resolution.reason());
                assertEquals(List.of(), resolution.unresolved(),
                        "The v1 manifest names member(s) " + pair + " does not have by that exact descriptor");
                assertEquals(TownsteadV1Binding.DECLARED_CAPABILITIES, resolution.capabilities());
                System.out.println("[probe-v1] " + pair + ": " + TownsteadV1Binding.MANIFEST.size()
                        + " members bound, capabilities = " + resolution.capabilities().size());
            }
        }
    }

    /**
     * The generation and revision constants, read out of the implementation's bytecode without running
     * it. Generation must be exactly the one this adapter speaks; revision may be higher (additive) but
     * not lower than the one the manifest was reviewed against without the probe saying so.
     */
    @Test
    void theJarsGenerationAndRevisionAreTheReviewedOnes() throws Exception {
        List<TownsteadProbeJars.Pair> supplied = TownsteadProbeJars.supplied();
        Assumptions.assumeFalse(supplied.isEmpty(), "No Townstead jar supplied.");
        for (TownsteadProbeJars.Pair pair : supplied) {
            if (!hasV1(pair)) {
                continue;
            }
            if (!pair.wholeTownstead()) {
                System.out.println("[probe-v1] " + pair + ": an API-only build; its generation and revision live "
                        + "in the implementation, which it does not carry");
                continue;
            }
            ClassNode impl = classNode(pair, API_IMPL);
            assertNotNull(impl, pair + " has the v1 interface but no implementation class");
            Integer version = constant(impl, "API_VERSION");
            Integer revision = constant(impl, "API_REVISION");
            assertEquals(TownsteadV1Binding.SUPPORTED_GENERATION, version,
                    pair + " declares API generation " + version);
            assertNotNull(revision, pair + " declares no API_REVISION constant");
            assertTrue(revision >= TownsteadV1Binding.REVIEWED_REVISION,
                    pair + " declares revision " + revision + ", older than the reviewed "
                            + TownsteadV1Binding.REVIEWED_REVISION + "; revision-gated members would unbind");
            System.out.println("[probe-v1] " + pair + ": API generation " + version + ", revision " + revision);
        }
    }

    /**
     * The overloads exact binding exists for. {@code VillagesApi.village} and {@code PoliticsApi.faction}
     * each have two two-argument overloads; name and arity alone would pick whichever the JVM lists first.
     */
    @Test
    void theOverloadsBoundAreTheIntendedOnes() throws Exception {
        List<TownsteadProbeJars.Pair> supplied = TownsteadProbeJars.supplied();
        Assumptions.assumeFalse(supplied.isEmpty(), "No Townstead jar supplied.");
        for (TownsteadProbeJars.Pair pair : supplied) {
            if (!hasV1(pair)) {
                continue;
            }
            try (URLClassLoader loader = pair.loader()) {
                Class<?> villages = Class.forName("com.aetherianartificer.townstead.api.v1.VillagesApi", false, loader);
                int villageOverloads = 0;
                for (Method method : villages.getMethods()) {
                    if (method.getName().equals("village") && method.getParameterCount() == 2) {
                        villageOverloads++;
                    }
                }
                assertEquals(2, villageOverloads, "VillagesApi.village no longer has the two overloads the manifest "
                        + "distinguishes in " + pair);
                Method bound = villages.getMethod("village", net.minecraft.server.level.ServerLevel.class, int.class);
                assertSame(java.util.Optional.class, bound.getReturnType());
                Class<?> politics = Class.forName("com.aetherianartificer.townstead.api.v1.PoliticsApi", false, loader);
                Class<?> villageId = Class.forName("com.aetherianartificer.townstead.api.v1.model.VillageId", false,
                        loader);
                assertNotNull(politics.getMethod("faction", net.minecraft.server.MinecraftServer.class, villageId));
                assertNotNull(politics.getMethod("faction", net.minecraft.server.MinecraftServer.class,
                        net.minecraft.resources.ResourceLocation.class));
            }
        }
    }

    /** The internals bind on 0.8.0 and are simply absent before it (props did not exist). */
    @Test
    void theInternalAdapterBindsWhereTheInternalsExist() throws Exception {
        List<TownsteadProbeJars.Pair> supplied = TownsteadProbeJars.supplied();
        Assumptions.assumeFalse(supplied.isEmpty(), "No Townstead jar supplied.");
        for (TownsteadProbeJars.Pair pair : supplied) {
            if (!pair.wholeTownstead()) {
                System.out.println("[probe-v1] " + pair + ": an API-only build carries no internals");
                continue;
            }
            try (URLClassLoader loader = pair.loader()) {
                TownsteadInternals.Resolution internals = TownsteadInternals.resolveAgainst(loader);
                if (hasV1(pair)) {
                    assertEquals(List.of(), internals.unresolved(), "internal member(s) moved in " + pair);
                    assertTrue(internals.has(TownsteadCapability.PROP_DETECTION), pair + ": HandProps.isProp");
                    assertTrue(internals.has(TownsteadCapability.CONSUMABLE_SELECTION),
                            pair + ": consumable and diet tables");
                } else {
                    assertFalse(internals.has(TownsteadCapability.PROP_DETECTION),
                            pair + " predates display props and must not report prop detection");
                }
                System.out.println("[probe-v1] " + pair + ": internals " + internals.capabilities());
            }
        }
    }

    @Test
    void resolutionWithoutTownsteadIsAbsentAndDoesNotThrow() throws Exception {
        try (URLClassLoader empty = new URLClassLoader(new URL[0], null)) {
            TownsteadV1Binding.Resolution resolution = TownsteadV1Binding.resolveAgainst(empty);
            assertEquals(TownsteadV1Binding.Status.ABSENT, resolution.status());
            assertTrue(resolution.capabilities().isEmpty());
            assertSame(resolution, resolution.negotiate(), "an absent API has nothing to negotiate");
            assertNotNull(resolution.handle(TownsteadV1Binding.VS_SNAPSHOT), "stubs stay usable");
            assertTrue(TownsteadInternals.resolveAgainst(empty).capabilities().isEmpty());
        }
    }

    static boolean hasV1(TownsteadProbeJars.Pair pair) throws Exception {
        try (ZipFile zip = new ZipFile(pair.townstead().toFile())) {
            return zip.getEntry("com/aetherianartificer/townstead/api/v1/TownsteadApiV1.class") != null;
        }
    }

    private static ClassNode classNode(TownsteadProbeJars.Pair pair, String entryName) throws Exception {
        try (ZipFile zip = new ZipFile(pair.townstead().toFile())) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                ClassNode node = new ClassNode();
                new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
                return node;
            }
        }
    }

    private static Integer constant(ClassNode node, String name) {
        for (FieldNode field : node.fields) {
            if (field.name.equals(name) && field.value instanceof Integer value) {
                return value;
            }
        }
        return null;
    }
}
