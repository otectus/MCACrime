package dev.otectus.mcacrime.mixin.locks;

import dev.otectus.mcacrime.compat.LocksPickHookStatus;
import dev.otectus.mcacrime.locks.LocksPickInstrumentation;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

/**
 * Gates and applies the Locks Reforged pick hook (0.8.0 review D4); see {@link LocksPickInstrumentation} for what is
 * observed, why it is a pick, and which layouts are verified.
 *
 * <p>Only the decision of whether to apply lives here. Everything else, including the probe's answer types, is in
 * {@code locks/LocksPickInstrumentation}: Mixin refuses to load any class of a declared mixin package other than the
 * config plugin, so a nested record or enum here would be an {@code IllegalClassLoadError} the first time Locks
 * Reforged was installed. The package root is read from the instrumentation's dotted constant; no Locks Reforged
 * class is ever loaded or named.
 */
public final class LocksPickMixinPlugin implements IMixinConfigPlugin {

    /** The lock-picking menu, dotted, as the marker mixin names it. */
    public static final String CONTAINER = LocksPickInstrumentation.CONTAINER;

    private Boolean locksPresent;

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!locksPresent()) {
            return false;
        }
        byte[] bytes = classBytes(targetClassName);
        if (bytes == null) {
            LocksPickHookStatus.refused("Locks Reforged is installed but has no " + CONTAINER);
            return false;
        }
        LocksPickInstrumentation.Probe probe = LocksPickInstrumentation.probe(bytes);
        if (probe.layout() == null) {
            LocksPickHookStatus.refused(probe.reason());
            return false;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    /** Re-probes the class actually being transformed, then instruments it. */
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        LocksPickInstrumentation.Probe probe = LocksPickInstrumentation.probe(targetClass);
        if (probe.layout() == null) {
            LocksPickHookStatus.refused("changed after the probe: " + probe.reason());
            return;
        }
        LocksPickInstrumentation.transform(targetClass, probe.layout());
        LocksPickHookStatus.applied(probe.layout().label());
    }

    private boolean locksPresent() {
        if (locksPresent == null) {
            locksPresent = classBytesExist(LocksPickInstrumentation.MARKER);
        }
        return locksPresent;
    }

    private static boolean classBytesExist(String dotted) {
        try {
            ClassLoader loader = LocksPickMixinPlugin.class.getClassLoader();
            return loader != null && loader.getResource(dotted.replace('.', '/') + ".class") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    @Nullable
    private static byte[] classBytes(String dotted) {
        try {
            ClassLoader loader = LocksPickMixinPlugin.class.getClassLoader();
            if (loader == null) {
                return null;
            }
            try (InputStream in = loader.getResourceAsStream(dotted.replace('.', '/') + ".class")) {
                return in == null ? null : in.readAllBytes();
            }
        } catch (Throwable t) {
            return null;
        }
    }
}
