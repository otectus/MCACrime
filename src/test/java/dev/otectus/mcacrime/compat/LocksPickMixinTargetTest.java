package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.locks.LocksPickInstrumentation;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The Locks Reforged pick hook against Locks Reforged as it ships (0.8.0 review D4).
 *
 * <p>The pinned 1.7.3 jar always travels to this test ({@code locksProbe} in {@code build.gradle}); further builds
 * are added with {@code -PlocksProbeJars=<a.jar>,<b.jar>}. For each: the menu is found, its layout recognised from
 * the raw production bytes (SRG member names), instrumented exactly as the plugin does at load, and every changed
 * method put through ASM's verifier and written without recomputed frames, which is how Mixin writes it.
 */
class LocksPickMixinTargetTest {

    private static final String HOOK = "dev/otectus/mcacrime/locks/ForeignPickHook";

    private static List<Path> jars() {
        String paths = System.getProperty("mcacrime.locks.probe.jars", "");
        List<Path> out = new ArrayList<>();
        for (String path : paths.split(Pattern.quote(File.pathSeparator))) {
            if (!path.isBlank()) {
                out.add(Path.of(path));
            }
        }
        return out;
    }

    private static ClassNode menu(Path jar) throws Exception {
        try (JarFile zip = new JarFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(LocksPickInstrumentation.CONTAINER.replace('.', '/') + ".class");
            assertNotNull(entry, jar + " has no " + LocksPickInstrumentation.CONTAINER);
            try (InputStream in = zip.getInputStream(entry)) {
                ClassNode node = new ClassNode();
                new ClassReader(in).accept(node, 0);
                return node;
            }
        }
    }

    private static String version(Path jar) throws Exception {
        try (JarFile zip = new JarFile(jar.toFile())) {
            ZipEntry toml = zip.getEntry("META-INF/mods.toml");
            assertNotNull(toml, jar + " has no mods.toml");
            try (InputStream in = zip.getInputStream(toml)) {
                String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                var matcher = Pattern.compile("(?m)^version\\s*=\\s*\"([^\"]+)\"").matcher(text);
                return matcher.find() ? matcher.group(1) : "unknown";
            }
        }
    }

    @Test
    void thePinnedBaselineIsSuppliedAndRecognised() throws Exception {
        List<Path> jars = jars();
        assertFalse(jars.isEmpty(), "build.gradle must pass the pinned Locks Reforged jar to the test JVM");
        boolean baseline = false;
        for (Path jar : jars) {
            assertTrue(Files.isReadable(jar), "unreadable probe jar " + jar);
            String version = version(jar);
            LocksPickInstrumentation.Probe probe = LocksPickInstrumentation.probe(menu(jar));
            assertNotNull(probe.layout(), "Locks Reforged " + version + " (" + jar.getFileName() + ") refused: "
                    + probe.reason());
            System.out.println("Locks Reforged " + version + " (" + jar.getFileName() + "): " + probe.layout().label());
            if ("1.7.3".equals(version)) {
                baseline = true;
                assertEquals(LocksPickInstrumentation.Layout.CLOSE_COMMIT, probe.layout(),
                        "1.7.3 commits its pick unlock in removed(Player)");
            } else if (version.startsWith("1.7.") || version.startsWith("1.8.")) {
                assertEquals(LocksPickInstrumentation.Layout.COMMIT_METHOD, probe.layout(),
                        version + " commits its pick unlock in commitUnlock(Lockable)");
            }
        }
        assertTrue(baseline, "the pinned 1.7.3 compile baseline was not among the probe jars");
    }

    @Test
    void everySuppliedBuildInstrumentsToVerifiedBytecode() throws Exception {
        for (Path jar : jars()) {
            ClassNode node = menu(jar);
            LocksPickInstrumentation.Probe probe = LocksPickInstrumentation.probe(node);
            assertNotNull(probe.layout(), jar + ": " + probe.reason());
            LocksPickInstrumentation.transform(node, probe.layout());

            int committed = 0;
            int pins = 0;
            int closes = 0;
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof MethodInsnNode call && HOOK.equals(call.owner)) {
                        switch (call.name) {
                            case "committed" -> {
                                committed++;
                                assertCommitFollowsUnlock(jar, method, call);
                            }
                            case "pinTried" -> {
                                pins++;
                                assertEquals("tryPin", method.name, "pin hook outside tryPin");
                                assertEquals(Opcodes.RETURN, next(call).getOpcode(), "pin hook not before a return");
                            }
                            case "closed" -> {
                                closes++;
                                assertTrue("removed".equals(method.name) || "m_6877_".equals(method.name),
                                        "close hook outside removed");
                                assertEquals(Opcodes.RETURN, next(call).getOpcode(), "close hook not before a return");
                            }
                            default -> fail("unexpected hook call " + call.name);
                        }
                    }
                }
                if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                    continue;
                }
                try {
                    new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
                } catch (AnalyzerException failure) {
                    fail(jar.getFileName() + ": " + method.name + method.desc + " does not verify", failure);
                }
            }
            assertEquals(1, committed, jar + ": exactly one commit hook");
            assertTrue(pins >= 1, jar + ": no pin hook inserted");
            assertTrue(closes >= 1, jar + ": no close hook inserted");

            ClassWriter writer = new ClassWriter(0); // Mixin does not recompute frames for us
            node.accept(writer);
            assertTrue(writer.toByteArray().length > 0);
        }
    }

    /** The commit hook sits directly after the unlock and reads nothing the unlock has not already done. */
    private static void assertCommitFollowsUnlock(Path jar, MethodNode method, MethodInsnNode hook) {
        AbstractInsnNode before = hook;
        int steps = 0;
        while (before != null && steps < 12) {
            before = before.getPrevious();
            if (before instanceof MethodInsnNode call && "setLocked".equals(call.name)) {
                return;
            }
            steps++;
        }
        fail(jar.getFileName() + ": the commit hook in " + method.name + " is not right after LocksUtil.setLocked");
    }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        AbstractInsnNode next = insn.getNext();
        while (next != null && next.getOpcode() < 0) {
            next = next.getNext();
        }
        return next;
    }

    /** A build that lost a field, or gained a second unlock, is refused before anything is changed. */
    @Test
    void aChangedLayoutIsRefusedNotGuessed() throws Exception {
        for (Path jar : jars()) {
            ClassNode node = menu(jar);
            FieldNode pos = node.fields.stream().filter(f -> f.name.equals("pos")).findFirst().orElseThrow();
            node.fields.remove(pos);
            LocksPickInstrumentation.Probe noPos = LocksPickInstrumentation.probe(node);
            assertNull(noPos.layout(), jar + ": a menu without its position field must be refused");
            assertTrue(noPos.reason().contains("pos"), noPos.reason());
            node.fields.add(pos);

            MethodNode tryPin = node.methods.stream().filter(m -> m.name.equals("tryPin")).findFirst().orElseThrow();
            String original = tryPin.name;
            tryPin.name = "attemptPin";
            assertNull(LocksPickInstrumentation.probe(node).layout(), jar + ": a menu without tryPin must be refused");
            tryPin.name = original;
            assertNotNull(LocksPickInstrumentation.probe(node).layout(), jar + ": restoring the layout restores the probe");
        }
    }

    /** The plugin's own constant is dotted, so no Locks Reforged class reference reaches this mod's constant pool. */
    @Test
    void thePackageRootIsDotted() {
        assertFalse(LocksPickInstrumentation.LOCKS_COMMON.contains("/"));
        assertTrue(LocksPickInstrumentation.CONTAINER.startsWith(LocksPickInstrumentation.LOCKS_COMMON + "."));
    }
}
