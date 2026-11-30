package dev.otectus.mcacrime.compat;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The (Townstead jar, MCA build) pairs the {@code townsteadProbeTest} Gradle task hands the probe tests.
 *
 * <p>Indexed system properties, one block per pair: {@code mcacrime.townstead.probe.count}, then
 * {@code mcacrime.townstead.probe.<i>.label|jar|mcaVersion|mcaJars}. Every pair carries the MCA build
 * that jar was compiled against, because Townstead's own descriptors name MCA types: enumerating its
 * classes beside the wrong MCA reads every such member as unbound.
 */
final class TownsteadProbeJars {

    private static final String PREFIX = "mcacrime.townstead.probe.";

    /** One supplied pair. {@code mcaJars} is never empty for a pair returned by {@link #supplied()}. */
    record Pair(String label, Path townstead, String mcaVersion, List<Path> mcaJars) {

        /** Townstead first, then its MCA, as one class path. */
        List<Path> classpath() {
            List<Path> all = new ArrayList<>();
            all.add(townstead);
            all.addAll(mcaJars);
            return all;
        }

        /** A loader over {@link #classpath()}, parented on the test loader (which carries Minecraft). */
        URLClassLoader loader() throws Exception {
            List<URL> urls = new ArrayList<>();
            for (Path jar : classpath()) {
                urls.add(jar.toUri().toURL());
            }
            return new URLClassLoader(urls.toArray(URL[]::new), TownsteadProbeJars.class.getClassLoader());
        }

        /**
         * Whether this is a whole Townstead jar rather than an API-only build of {@code api.v1} (the only
         * 0.8.0 surface available for NeoForge, compiled from the reviewed source). The legacy facade,
         * the mixin targets and the internals exist only in a whole jar.
         */
        boolean wholeTownstead() {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(townstead.toFile())) {
                return zip.getEntry("com/aetherianartificer/townstead/api/TownsteadAPI.class") != null;
            } catch (java.io.IOException e) {
                return false;
            }
        }

        @Override
        public String toString() {
            return label + " (" + townstead.getFileName() + " + MCA " + mcaVersion + ")";
        }
    }

    private TownsteadProbeJars() {
    }

    /** Every pair the task supplied; empty in an ordinary {@code test} run. */
    static List<Pair> supplied() {
        int count;
        try {
            count = Integer.parseInt(System.getProperty(PREFIX + "count", "0").trim());
        } catch (NumberFormatException e) {
            count = 0;
        }
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String jar = System.getProperty(PREFIX + i + ".jar", "").trim();
            if (jar.isEmpty()) {
                continue;
            }
            Path townstead = Paths.get(jar);
            assertTrue(Files.isRegularFile(townstead), "probe pair " + i + " names a missing jar: " + jar);
            List<Path> mca = paths(System.getProperty(PREFIX + i + ".mcaJars", ""));
            String label = System.getProperty(PREFIX + i + ".label", "pair-" + i);
            assertFalse(mca.isEmpty(), "The " + label + " Townstead jar was supplied without the MCA build it "
                    + "was compiled against. Enumerating its classes would then throw NoClassDefFoundError, "
                    + "every MCA-typed member would read as unbound, and the probe would prove nothing.");
            pairs.add(new Pair(label, townstead, System.getProperty(PREFIX + i + ".mcaVersion", "?"), mca));
        }
        return pairs;
    }

    private static List<Path> paths(String joined) {
        List<Path> out = new ArrayList<>();
        for (String entry : joined.split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                Path path = Paths.get(entry.trim());
                if (Files.isRegularFile(path)) {
                    out.add(path);
                }
            }
        }
        return out;
    }
}
