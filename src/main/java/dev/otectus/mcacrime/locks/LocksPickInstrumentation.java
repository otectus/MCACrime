package dev.otectus.mcacrime.locks;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Observes a Locks Reforged pick at Locks Reforged's own server-side unlock (0.8.0 review D4).
 *
 * <h2>Why a hook at all</h2>
 *
 * <p>Locks Reforged publishes no server event for a pick: no start, no attempt, no success. Its keys unlock in
 * a right-click handler and its picks in the lock-picking menu, and both end in the same
 * {@code LocksUtil.setLocked}. So "a lock became unlocked" cannot say who did it or how. The one place that does
 * say is the menu itself: the call to {@code setLocked} inside it runs on the server, only once every pin has
 * been set and the lock is still locked, for the player who set them. That call, and only that call, is a pick.
 * A key, an operator command or another mod never passes through it.
 *
 * <h2>Three layouts, two shapes</h2>
 *
 * <ul>
 *   <li><b>1.7.3</b> (the pinned compile baseline) commits in {@code removed(Player)}: the menu is closed once the
 *       last pin sets and the unlock runs there, still gated by {@code isOpen()} and the lock's own state. Pins
 *       are {@code tryPin(int)}.</li>
 *   <li><b>1.7.5 and 1.8.2</b> commit in {@code commitUnlock(Lockable)}, called from {@code tryPin(int,int,int)}
 *       when the last pin sets, on the canonical lockable the server resolved. What {@code setLocked} returns has
 *       changed between builds (nothing, an {@code int} on NeoForge 1.8.0, a result object on 1.8.1 and later), so
 *       it is not part of the verified shape.</li>
 * </ul>
 *
 * <p>Both are recognised structurally, from the raw bytes, before anything is changed: the menu's own fields
 * ({@code player}, {@code lockable}, {@code pos}, {@code currIndex}), exactly one {@code setLocked} call in the
 * method that commits, {@code isOpen()} guarding it, and a {@code removed} to end the session. A build that
 * matches neither is refused whole, reported by {@code /crime debug}, and never charged: picking its locks is then
 * an act this mod cannot see, which is the honest answer rather than a guess.
 *
 * <h2>What is inserted</h2>
 *
 * <p>Three static calls into {@code locks/ForeignPickHook}, each passing only vanilla or JDK types (the menu as
 * {@code AbstractContainerMenu}, its player, its lockable as {@code Object}, its position, its pin index), each
 * read by the menu from its own fields: after the commit's {@code setLocked}, before every return of each
 * {@code tryPin}, and before every return of {@code removed}. Nothing of Locks Reforged's control flow changes; the
 * hook never throws.
 *
 * <h2>Why the package root is dotted</h2>
 *
 * <p>The internal form ({@code melonslise/locks/...}) is a real class reference and is exactly what
 * {@code OptionalClassloadTest} forbids outside the Locks Reforged adapter. The slashes are put in at runtime.
 *
 * <h2>Why this is not in the mixin package</h2>
 *
 * <p>Everything under {@code mixin/locks} belongs to {@code mcacrime.locks.mixins.json}, and Mixin refuses to load any
 * class of a declared mixin package other than the config plugin itself ({@code IllegalClassLoadError}). The probe's
 * answer types and the instrumentation therefore live here, and {@code LocksPickMixinPlugin} only delegates.
 */
public final class LocksPickInstrumentation implements Opcodes {

    /** Locks Reforged's common package root, dotted; see the class comment. */
    public static final String LOCKS_COMMON = "melonslise.locks.common";
    /** The lock-picking menu, dotted, as the marker mixin names it. */
    public static final String CONTAINER = LOCKS_COMMON + ".container.LockPickingContainer";
    /** Present whenever Locks Reforged is installed at all. */
    public static final String MARKER = LOCKS_COMMON + ".util.LocksUtil";

    static final String HOOK = "dev/otectus/mcacrime/locks/ForeignPickHook";
    static final String MENU_TYPE = "net/minecraft/world/inventory/AbstractContainerMenu";
    static final String MENU = "L" + MENU_TYPE + ";";
    static final String PLAYER = "Lnet/minecraft/world/entity/player/Player;";
    static final String VEC3 = "Lnet/minecraft/world/phys/Vec3;";
    static final String OBJECT = "Ljava/lang/Object;";
    static final String SET_LOCKED_PREFIX_TAIL = "ZLnet/minecraft/world/entity/Entity;)";

    /** The two verified shapes. */
    public enum Layout {
        /** 1.7.3: the unlock is committed in {@code removed(Player)}. */
        CLOSE_COMMIT("close-commit (1.7.3)"),
        /** 1.7.5 and 1.8.x: the unlock is committed in {@code commitUnlock(Lockable)}, from {@code tryPin}. */
        COMMIT_METHOD("commit-method (1.7.5+)");

        private final String label;

        Layout(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** A probe's answer: a layout, or null and why not. */
    public record Probe(@Nullable Layout layout, String reason) {
        static Probe refuse(String reason) {
            return new Probe(null, reason);
        }
    }

    private LocksPickInstrumentation() {
    }

    // --- probing -----------------------------------------------------------------------------------------------

    public static Probe probe(byte[] bytes) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return probe(node);
        } catch (Throwable t) {
            return Probe.refuse("the lock-picking menu could not be read: " + t.getClass().getSimpleName());
        }
    }

    public static Probe probe(ClassNode node) {
        String util = LOCKS_COMMON.replace('.', '/') + "/util/";
        String lockable = "L" + util + "Lockable;";
        if (!MENU_TYPE.equals(node.superName)) {
            return Probe.refuse("the lock-picking menu no longer extends AbstractContainerMenu");
        }
        for (String[] field : new String[][] {{"player", PLAYER}, {"lockable", lockable}, {"pos", VEC3},
                {"currIndex", "I"}}) {
            if (field(node, field[0], field[1]) == null) {
                return Probe.refuse("the lock-picking menu has no " + field[0] + " field of the verified type");
            }
        }
        MethodNode removed = removed(node);
        if (removed == null) {
            return Probe.refuse("the lock-picking menu has no removed(Player)");
        }
        List<MethodNode> pins = tryPins(node);
        if (pins.isEmpty()) {
            return Probe.refuse("the lock-picking menu has no tryPin");
        }
        MethodNode commit = commitUnlock(node, lockable);
        if (commit != null) {
            if (setLockedCalls(commit, util, lockable).size() != 1) {
                return Probe.refuse("commitUnlock does not make exactly one LocksUtil.setLocked call");
            }
            if (!setLockedCalls(removed, util, lockable).isEmpty()) {
                return Probe.refuse("both commitUnlock and removed unlock; neither can be told from the other");
            }
            long callers = pins.stream().mapToLong(m -> calls(m, node.name, "commitUnlock", commit.desc)).sum();
            boolean guarded = pins.stream().anyMatch(m -> calls(m, node.name, "isOpen", "()Z") > 0);
            if (callers != 1 || !guarded) {
                return Probe.refuse("tryPin does not reach commitUnlock exactly once behind isOpen()");
            }
            return new Probe(Layout.COMMIT_METHOD, "");
        }
        if (setLockedCalls(removed, util, lockable).size() != 1) {
            return Probe.refuse("no commitUnlock, and removed does not make exactly one LocksUtil.setLocked call");
        }
        if (calls(removed, node.name, "isOpen", "()Z") < 1) {
            return Probe.refuse("the unlock in removed is not guarded by isOpen()");
        }
        return new Probe(Layout.CLOSE_COMMIT, "");
    }

    @Nullable
    private static FieldNode field(ClassNode node, String name, String desc) {
        for (FieldNode field : node.fields) {
            if (field.name.equals(name) && field.desc.equals(desc) && (field.access & ACC_STATIC) == 0) {
                return field;
            }
        }
        return null;
    }

    @Nullable
    private static MethodNode removed(ClassNode node) {
        for (MethodNode method : node.methods) {
            if ((method.access & ACC_STATIC) == 0 && ("removed".equals(method.name) || "m_6877_".equals(method.name))
                    && ("(" + PLAYER + ")V").equals(method.desc)) {
                return method;
            }
        }
        return null;
    }

    private static List<MethodNode> tryPins(ClassNode node) {
        List<MethodNode> out = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if ((method.access & ACC_STATIC) == 0 && "tryPin".equals(method.name) && method.desc.matches("\\(I+\\)V")) {
                out.add(method);
            }
        }
        return out;
    }

    @Nullable
    private static MethodNode commitUnlock(ClassNode node, String lockable) {
        for (MethodNode method : node.methods) {
            if ((method.access & ACC_STATIC) == 0 && "commitUnlock".equals(method.name)
                    && ("(" + lockable + ")V").equals(method.desc)) {
                return method;
            }
        }
        return null;
    }

    private static List<MethodInsnNode> setLockedCalls(MethodNode method, String util, String lockable) {
        String prefix = "(Lnet/minecraft/world/level/Level;" + lockable + SET_LOCKED_PREFIX_TAIL;
        List<MethodInsnNode> out = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.getOpcode() == INVOKESTATIC
                    && (util + "LocksUtil").equals(call.owner) && "setLocked".equals(call.name)
                    && call.desc.startsWith(prefix)) {
                // Whatever it returns (nothing on 1.7.x, an int on NeoForge 1.8.0, a result object on 1.8.1+) is
                // left on the stack for Locks Reforged's own code: the hook reads the lock's state itself.
                out.add(call);
            }
        }
        return out;
    }

    private static long calls(MethodNode method, String owner, String name, String desc) {
        long count = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && owner.equals(call.owner) && name.equals(call.name)
                    && desc.equals(call.desc)) {
                count++;
            }
        }
        return count;
    }

    // --- instrumentation -----------------------------------------------------------------------------------------

    /** Inserts the three hook calls. Public so the probe test can run it on a real jar's class. */
    public static void transform(ClassNode node, Layout layout) {
        String util = LOCKS_COMMON.replace('.', '/') + "/util/";
        String lockable = "L" + util + "Lockable;";
        String owner = node.name;
        MethodNode removed = removed(node);
        MethodNode commit = layout == Layout.COMMIT_METHOD ? commitUnlock(node, lockable) : removed;
        if (removed == null || commit == null) {
            return;
        }

        MethodInsnNode unlock = setLockedCalls(commit, util, lockable).get(0);
        InsnList after = new InsnList();
        // The call's own result, if any, stays where it is, under the hook's arguments; the hook is passed null.
        after.add(new InsnNode(ACONST_NULL));
        after.add(new VarInsnNode(ALOAD, 0));
        after.add(self(owner, "player", PLAYER));
        if (layout == Layout.COMMIT_METHOD) {
            after.add(new VarInsnNode(ALOAD, 1)); // the canonical lockable the unlock was applied to
        } else {
            after.add(self(owner, "lockable", lockable));
        }
        after.add(self(owner, "pos", VEC3));
        after.add(new MethodInsnNode(INVOKESTATIC, HOOK, "committed",
                "(" + OBJECT + MENU + PLAYER + OBJECT + VEC3 + ")V", false));
        commit.instructions.insert(unlock, after);
        commit.maxStack += 6;

        for (MethodNode pin : tryPins(node)) {
            for (AbstractInsnNode insn : pin.instructions.toArray()) {
                if (insn.getOpcode() == RETURN) {
                    InsnList call = new InsnList();
                    call.add(new VarInsnNode(ALOAD, 0));
                    call.add(self(owner, "player", PLAYER));
                    call.add(self(owner, "currIndex", "I"));
                    call.add(new MethodInsnNode(INVOKESTATIC, HOOK, "pinTried", "(" + MENU + PLAYER + "I)V", false));
                    pin.instructions.insertBefore(insn, call);
                }
            }
            pin.maxStack += 4;
        }

        for (AbstractInsnNode insn : removed.instructions.toArray()) {
            if (insn.getOpcode() == RETURN) {
                InsnList call = new InsnList();
                call.add(new VarInsnNode(ALOAD, 0));
                call.add(self(owner, "player", PLAYER));
                call.add(self(owner, "lockable", lockable));
                call.add(self(owner, "pos", VEC3));
                call.add(new MethodInsnNode(INVOKESTATIC, HOOK, "closed", "(" + MENU + PLAYER + OBJECT + VEC3 + ")V", false));
                removed.instructions.insertBefore(insn, call);
            }
        }
        removed.maxStack += 5;
    }

    /** {@code this.<name>}, read by the menu from its own field. */
    private static InsnList self(String owner, String name, String desc) {
        InsnList list = new InsnList();
        list.add(new VarInsnNode(ALOAD, 0));
        list.add(new FieldInsnNode(GETFIELD, owner, name, desc));
        return list;
    }
}
