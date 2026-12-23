package dev.otectus.mcacrime.mixin.townstead;

import dev.otectus.mcacrime.compat.TownsteadMixinStatus;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;

/**
 * Decides whether any of the Townstead mixins is applied at all, and records the ones that were.
 *
 * <h2>Why a plugin rather than {@code "required": false} alone</h2>
 *
 * <p>{@code required: false} answers only the first of the two ways this layer can be wrong: the mod
 * is absent, which is the ordinary case for nearly every install. The second is a Townstead point
 * release that moved or renamed the class a mixin names as a string — and a mixin whose target class
 * cannot be found is a startup error unless somebody refused it first. Refusing it here turns "that
 * Townstead is newer than this integration" into one capability reporting as unavailable instead of a
 * crash log, which is the whole promise the optional-integration rule makes.
 *
 * <h2>Why nothing is loaded here</h2>
 *
 * <p>Both questions are answered with {@link ClassLoader#getResource(String)} on a
 * {@code .class} path, exactly as Townstead's own config plugin does. Loading a class at this point
 * would freeze it before its owner's transformers had run, and asking {@code ModList} would be worse
 * still: mixin configs are processed during mod <em>loading</em>, before the mod list exists, so the
 * question would throw rather than answer. {@code LoadingModList} would work but says less than the
 * resource probe does — it reports that a jar is present, not that the class this hook needs is in
 * it.
 *
 * <h2>Why the package root is a dotted constant</h2>
 *
 * <p>The internal ({@code com/aetherianartificer/townstead/...}) form of a Townstead name is exactly
 * what {@code NoTownsteadStaticLinkTest}'s first scan forbids anywhere in this mod's bytecode,
 * because that is the form a real class reference takes. So the root is written with dots and the
 * slashes are put in at runtime: the probe asks the same question, and the tripwire that keeps a
 * relocated MCA descriptor out of MCA: Crime stays absolute.
 */
public final class TownsteadMixinPlugin implements IMixinConfigPlugin {

    /**
     * Townstead's package root, dotted. See the class comment: the slash form is forbidden, so this
     * is never written as {@code com/aetherianartificer/townstead} and never as a class literal.
     */
    private static final String TOWNSTEAD_PACKAGE = "com.aetherianartificer.townstead";

    /** The class whose presence means "Townstead is installed", not merely "a jar claims to be". */
    private static final String TOWNSTEAD_MARKER = TOWNSTEAD_PACKAGE + ".api.TownsteadAPI";

    /**
     * Townstead 0.8.2+ display-prop helper (XM-016). Present when Townstead manages hand display
     * props natively via {@code HandProps}, making the legacy {@code WorkToolProvenanceMixin}
     * unnecessary and avoiding deleted pre-0.8.2 {@code WorkToolTicker} call-site mismatches.
     */
    public static final String TOWNSTEAD_HAND_PROPS = TOWNSTEAD_PACKAGE + ".villager.HandProps";

    /** Resolved once. A resource lookup is cheap, but this is asked once per mixin per target. */
    private Boolean townsteadPresent;

    @Override
    public void onLoad(String mixinPackage) {
        // Nothing to prepare. Every decision is made per mixin, in shouldApplyMixin.
    }

    /**
     * Null, and on this platform that is the only answer there is.
     *
     * <p>NeoForge 1.21.1 runs on Mojang names in production, so this mod builds with no Mixin
     * annotation processor and generates no refmap at all — neither this config nor
     * {@code mcacrime.mixins.json} declares one. Returning a name here would point Mixin at a file
     * that is never written.
     */
    @Override
    public String getRefMapperConfig() {
        return null;
    }

    /**
     * True only when Townstead is installed <em>and</em> the class this mixin names is really there.
     *
     * <p>The two questions are separate because their answers mean different things. No Townstead is
     * the silent, expected outcome. Townstead installed but a target class missing is the outcome
     * worth having a diagnostic for, and it is exactly the case a {@code required: true} config would
     * have turned into a crash.
     */
    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!townsteadPresent()) {
            return false;
        }
        if (!classExists(targetClassName)) {
            return false;
        }
        if (mixinClassName != null && mixinClassName.endsWith("." + TownsteadMixinStatus.MIXIN_WORK_TOOL_PROVENANCE)) {
            if (classExists(TOWNSTEAD_HAND_PROPS)) {
                TownsteadMixinStatus.refused(mixinClassName,
                        "Townstead 0.8.2+ HandProps manages display props natively via TownsteadProps");
                return false;
            }
            String layout = legacyWorkToolLayout(targetClassName);
            if (layout != null) {
                // The class is there and is not the class this mixin was written for. Recorded rather than
                // silently skipped: on Townstead 0.8.0 the display props mark themselves and the legacy
                // record has nothing to record.
                TownsteadMixinStatus.refused(mixinClassName, layout);
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the work-tool ticker still has the layout {@code WorkToolProvenanceMixin} was written for,
     * answered from its raw bytes without loading it. Null when it does; otherwise why not.
     *
     * <p>The mixin tells Townstead's two copies apart by ordinal: exactly two {@code ItemStack.copy()}
     * calls in {@code tick} (the stash copy, then the display copy), plus {@code restore} and
     * {@code forget} to clear the record. Townstead 0.8.0 replaced that model with display props and
     * inventory displacement -- {@code tick} makes no copy of its own and {@code forget} is gone -- so the
     * redirects would apply cleanly and match nothing, while the plugin reported the capability as
     * installed. Structural detection keeps the mixin for the verified legacy layout only.
     */
    @Nullable
    static String legacyWorkToolLayout(String targetClassName) {
        byte[] bytes = classBytes(targetClassName);
        if (bytes == null) {
            return "the work-tool ticker's bytes could not be read";
        }
        return legacyWorkToolLayout(bytes);
    }

    /** The same decision over raw class bytes; public so the probe can ask it of a real jar's class. */
    @Nullable
    public static String legacyWorkToolLayout(byte[] bytes) {
        try {
            ClassNode node = new ClassNode();
            new org.objectweb.asm.ClassReader(bytes).accept(node, org.objectweb.asm.ClassReader.SKIP_DEBUG);
            int copies = -1;
            boolean restore = false;
            boolean forget = false;
            for (org.objectweb.asm.tree.MethodNode method : node.methods) {
                switch (method.name) {
                    case "tick" -> {
                        int count = 0;
                        for (org.objectweb.asm.tree.AbstractInsnNode insn : method.instructions) {
                            if (insn instanceof org.objectweb.asm.tree.MethodInsnNode call
                                    && "net/minecraft/world/item/ItemStack".equals(call.owner)
                                    && "()Lnet/minecraft/world/item/ItemStack;".equals(call.desc)
                                    && ("copy".equals(call.name) || "m_41777_".equals(call.name))) {
                                count++;
                            }
                        }
                        copies = Math.max(copies, count);
                    }
                    case "restore" -> restore = true;
                    case "forget" -> forget = true;
                    default -> {
                    }
                }
            }
            if (copies == 2 && restore && forget) {
                return null;
            }
            return "not the legacy work-tool layout (tick ItemStack.copy calls=" + Math.max(copies, 0)
                    + ", restore=" + restore + ", forget=" + forget + "); Townstead 0.8.0+ marks its display "
                    + "props itself";
        } catch (Throwable t) {
            return "the work-tool ticker could not be inspected: " + t.getClass().getSimpleName();
        }
    }

    @Nullable
    private static byte[] classBytes(String dottedClassName) {
        try {
            ClassLoader loader = TownsteadMixinPlugin.class.getClassLoader();
            if (loader == null) {
                return null;
            }
            try (java.io.InputStream in = loader.getResourceAsStream(dottedClassName.replace('.', '/') + ".class")) {
                return in == null ? null : in.readAllBytes();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        // Not consulted. Each mixin declares its own target as a string.
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
        // Nothing to do beforehand. What is worth recording is that the apply succeeded.
    }

    /**
     * Records the successful apply.
     *
     * <p>This is the only positive evidence that exists at load time. Whether the injectors inside it
     * found anything is a separate fact, recorded by the handlers themselves the first time they run;
     * see {@link TownsteadMixinStatus}.
     */
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        TownsteadMixinStatus.applied(mixinClassName);
    }

    private boolean townsteadPresent() {
        if (townsteadPresent == null) {
            townsteadPresent = classExists(TOWNSTEAD_MARKER);
        }
        return townsteadPresent;
    }

    /** Whether a class resource exists, without loading it. Any throw reads as "no". */
    private static boolean classExists(String dottedClassName) {
        if (dottedClassName == null || dottedClassName.isBlank()) {
            return false;
        }
        try {
            ClassLoader loader = TownsteadMixinPlugin.class.getClassLoader();
            if (loader == null) {
                return false;
            }
            return loader.getResource(dottedClassName.replace('.', '/') + ".class") != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
