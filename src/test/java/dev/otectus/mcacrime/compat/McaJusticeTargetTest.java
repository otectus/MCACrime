package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.mixin.mca.McaJusticeMixinPlugin;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import java.io.File;
import java.util.*;
import java.util.jar.JarFile;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The native heart and mailbox hooks against every MCA build in {@code mca_probe_versions} (0.7.7 for the
 * heart targets, 0.7.9 for the mailbox, ported from the Forge test).
 *
 * <p>Each jar must carry exactly the three targets with exactly the probed shape, a changed shape must
 * degrade before injection, and the transformed classes must verify. The jars travel as paths in
 * {@code mcacrime.probe.jars}; nothing is loaded, so no MCA class links into the test JVM.
 */
class McaJusticeTargetTest {
    @Test void everyFleetJarHasExactHeartAndMailboxSitesAndValidTransformedStacks() throws Exception {
        String paths = System.getProperty("mcacrime.probe.jars", "");
        assertFalse(paths.isBlank(), "Required MCA target fleet was not supplied");
        int jars = 0, supplied = 0, workplaceGuardsVerified = 0;
        for (String path : paths.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (path.isBlank()) continue;
            supplied++;
            try (JarFile jar = new JarFile(path)) {
                int targets = 0;
                for (var entry : Collections.list(jar.entries())) {
                    String name = entry.getName();
                    if (name.startsWith("forge/") || name.startsWith("fabric/")
                            || !(name.endsWith("/entity/VillagerEntityMCA.class") || name.endsWith("/entity/ai/Relationship.class")
                            || name.endsWith("/server/world/data/PlayerSaveData.class")
                            || name.endsWith("/world/data/VillageManager.class") || name.endsWith("/world/data/Village.class")
                            || name.endsWith("/entity/ai/Residency.class"))) continue;
                    ClassNode node = new ClassNode(); new ClassReader(jar.getInputStream(entry)).accept(node, 0);
                    boolean residency = name.endsWith("/entity/ai/Residency.class");
                    boolean hasWorkplaceMaskSite = residency && McaJusticeMixinPlugin.workplaceMaskGuardSite(node);
                    if (!residency || hasWorkplaceMaskSite) {
                        assertTrue(McaJusticeMixinPlugin.supported(node), path + ": missing required hook in " + name);
                    }
                    if (name.endsWith("/Relationship.class")) {
                        MethodNode tragedy = node.methods.stream().filter(m -> m.name.equals("onTragedy") && Type.getArgumentTypes(m.desc).length == 4).findFirst().orElseThrow();
                        String original = tragedy.desc;
                        tragedy.desc = "(Ljava/lang/String;Lnet/minecraft/core/BlockPos;Ljava/lang/Object;Lnet/minecraft/world/entity/Entity;)V";
                        assertFalse(McaJusticeMixinPlugin.supported(node), "changed argument layout must degrade before injection");
                        tragedy.desc = original;
                        FieldNode mourner = node.fields.stream().filter(f -> f.name.equals("entity")
                                && f.desc.equals("Lnet/minecraft/world/entity/Mob;")).findFirst().orElseThrow(
                                () -> new AssertionError(path + ": Relationship has no Mob entity field"));
                        node.fields.remove(mourner);
                        assertFalse(McaJusticeMixinPlugin.supported(node), "a missing mourner field must degrade");
                        node.fields.add(mourner);
                    } else if (name.endsWith("/PlayerSaveData.class")) {
                        // 0.7.9: the receipt load must run on the same object MCA reads its tag into.
                        MethodNode load = node.methods.stream().filter(m -> m.name.equals("<init>")
                                && m.desc.endsWith("Lnet/minecraft/nbt/CompoundTag;)V")).findFirst().orElseThrow();
                        String original = load.desc;
                        load.desc = "(Lnet/minecraft/nbt/CompoundTag;)V";
                        assertFalse(McaJusticeMixinPlugin.supported(node), "missing exact same-object load path must degrade");
                        load.desc = original;
                    } else if (name.endsWith("/VillagerEntityMCA.class")) {
                        MethodNode hurt = node.methods.stream().filter(m -> m.name.equals("hurt")
                                && m.desc.equals("(Lnet/minecraft/world/damagesource/DamageSource;F)Z")).findFirst().orElseThrow();
                        String original = hurt.name;
                        hurt.name = "renamedHurt";
                        assertFalse(McaJusticeMixinPlugin.supported(node), "a moved hurt site must degrade before injection");
                        hurt.name = original;
                        assertTrue(McaJusticeMixinPlugin.guardAlertSite(node),
                                path + ": no single friend test in hurt for the guard-alert hook (0.7.7)");
                    }
                    var returns = new HashMap<MethodNode, Long>();
                    for (MethodNode method : node.methods) returns.put(method, Arrays.stream(method.instructions.toArray())
                            .filter(i -> i.getOpcode() >= Opcodes.IRETURN && i.getOpcode() <= Opcodes.RETURN).count());
                    McaJusticeMixinPlugin.transform(node);
                    if (name.contains("/world/data/Village")) assertEditsReported(path, node, returns);
                    for (MethodNode method : node.methods) {
                        if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
                        try { new Analyzer<>(new BasicVerifier()).analyze(node.name, method); }
                        catch (AnalyzerException failure) { fail(path + ": " + method.name + method.desc, failure); }
                    }
                    if (name.endsWith("/Relationship.class")) assertMournerPassed(path, node);
                    else if (name.endsWith("/PlayerSaveData.class")) assertMailboxHooked(path, node);
                    else if (name.endsWith("/VillagerEntityMCA.class")) {
                        assertRawAmountPassed(path, node);
                        assertGuardAlertHooked(path, node);
                        assertBountyGuardHooksApplied(path, node);
                    } else if (hasWorkplaceMaskSite) {
                        assertWorkplaceMaskGuardApplied(path, node);
                        workplaceGuardsVerified++;
                    }
                    ClassWriter writer = new ClassWriter(0); node.accept(writer);
                    assertTrue(writer.toByteArray().length > 0); targets++;
                }
                assertEquals(6, targets, path); jars++;
            }
        }
        assertEquals(supplied, jars, "every supplied fleet jar must be verified");
        assertTrue(jars >= 6, "all six mca_probe_versions builds must be verified, found " + jars);
        assertTrue(workplaceGuardsVerified >= 1, "At least one probed MCA build (7.8.5+) must verify Residency#setWorkplace Mask Station guard");
    }

    /** CR-001: Residency#setWorkplace wraps VillagerProfession.ALL_ACQUIRABLE_JOBS via excludingMaskStation. */
    private static void assertWorkplaceMaskGuardApplied(String path, ClassNode node) {
        int calls = 0;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call
                        && call.owner.equals("dev/otectus/mcacrime/job/NativeOccupationPolicy")
                        && call.name.equals("excludingMaskStation")) {
                    calls++;
                }
            }
        }
        assertTrue(calls >= 1, path + ": expected excludingMaskStation wrap in Residency#setWorkplace");
    }

    /** Every return of a Blueprint edit reports the village once, and nothing else in the class does. */
    private static void assertEditsReported(String path, ClassNode node, Map<MethodNode, Long> returns) {
        var edited = new TreeSet<String>();
        for (MethodNode method : node.methods) {
            long calls = Arrays.stream(method.instructions.toArray()).filter(i -> i instanceof MethodInsnNode call
                    && call.name.equals("touched")
                    && call.desc.equals("(Ljava/lang/Object;Ljava/lang/Object;)V")).count();
            if (calls == 0) continue;
            assertEquals(returns.get(method), calls, path + ": " + method.name + " has an unreported exit");
            edited.add(method.name);
        }
        // MCA 7.8 routes every building edit of a village through one publishing method.
        assertTrue(node.name.endsWith("/VillageManager") ? edited.contains("processBuilding")
                : edited.contains("removeBuilding") || edited.contains("publishBuildingMutation"),
                path + ": " + node.name + " reports only " + edited);
    }

    /**
     * The receipts ride on MCA's own mailbox object: saved by its {@code save}, loaded by the constructor
     * that reads its tag, and a collected letter marks it dirty (0.7.9).
     */
    private static void assertMailboxHooked(String path, ClassNode node) {
        int saves = 0, loads = 0, collections = 0;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals("dev/otectus/mcacrime/compat/McaMailBridge")) continue;
                switch (call.name) {
                    case "saveReceipts" -> {
                        assertEquals(0, method.access & Opcodes.ACC_STATIC, path + ": mail receipt owner must be the saved object");
                        assertEquals("save", method.name, path);
                        assertTrue(call.getPrevious() != null && call.getPrevious().getOpcode() == Opcodes.SWAP
                                && call.getPrevious().getPrevious() instanceof VarInsnNode self && self.var == 0,
                                path + ": the save hook must hand over this object and the returned tag");
                        saves++;
                    }
                    case "loadReceipts" -> {
                        assertEquals("<init>", method.name, path);
                        assertTrue(call.getPrevious() instanceof VarInsnNode tag && tag.var == 3,
                                path + ": the load hook must read the tag MCA was constructed from");
                        loads++;
                    }
                    case "collected" -> {
                        assertEquals("getMail", method.name, path);
                        collections++;
                    }
                    default -> fail(path + ": unexpected mailbox hook " + call.name);
                }
            }
        }
        assertEquals(1, saves, path + ": exactly one native save hook");
        assertTrue(loads >= 1, path + ": no receipt load in the mailbox constructor");
        assertTrue(collections >= 1, path + ": a collected letter does not mark the mailbox dirty");
    }

    /** The killing hook receives delta, source, deceased and this relationship's own villager. */
    private static void assertMournerPassed(String path, ClassNode node) {
        int hooks = 0;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && call.name.equals("tragedyDelta")) {
                    assertEquals("(ILnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/entity/Entity;Ljava/lang/Object;)I",
                            call.desc, path);
                    AbstractInsnNode previous = call.getPrevious();
                    assertTrue(previous instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                            && field.owner.equals(node.name) && field.name.equals("entity")
                            && field.desc.equals("Lnet/minecraft/world/entity/Mob;"), path + ": mourner not loaded from entity");
                    assertTrue(call.getNext() instanceof MethodInsnNode next && next.name.equals("modHearts"),
                            path + ": killing hook must sit directly before modHearts");
                    hooks++;
                }
            }
        }
        assertEquals(1, hooks, path + ": exactly one killing heart hook");
    }

    /** The friend test (hurt->isFriend in <=7.7, notifyNearbyGuards->isVillageFriendly in 7.8+) is passed through friendlyToMca once. */
    private static void assertGuardAlertHooked(String path, ClassNode node) {
        int hooks = 0;
        boolean sawNotifyCallInHurt = false;
        boolean sawModernHook = false;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && method.name.equals("mcacrime$native$hurt")
                        && call.name.equals("notifyNearbyGuards")
                        && call.desc.equals("(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/LivingEntity;)V")) {
                    sawNotifyCallInHurt = true;
                }
                if (insn instanceof MethodInsnNode call && call.name.equals("friendlyToMca")) {
                    assertEquals("(Z)Z", call.desc, path);
                    AbstractInsnNode prev = call.getPrevious();
                    assertTrue(prev instanceof MethodInsnNode friend && (
                            (friend.name.equals("isFriend") && friend.desc.equals("(Lnet/minecraft/world/entity/EntityType;)Z"))
                                    || (friend.name.equals("isVillageFriendly") && friend.desc.equals("(Lnet/minecraft/world/entity/Entity;)Z")
                                    && method.name.equals("notifyNearbyGuards"))),
                            path + ": the guard-alert hook must sit directly after MCA's friend test");
                    if (prev instanceof MethodInsnNode friend && friend.name.equals("isVillageFriendly")) {
                        sawModernHook = true;
                    }
                    hooks++;
                }
            }
        }
        assertEquals(1, hooks, path + ": exactly one guard-alert hook");
        if (sawModernHook) {
            assertTrue(sawNotifyCallInHurt, path + ": hurt must invoke notifyNearbyGuards when using 7.8.0+ hook");
        }
    }

    /** The native wrappers hand the raw damage to the scope, and a death hands none. */
    private static void assertRawAmountPassed(String path, ClassNode node) {
        int wrappers = 0, hurtHooks = 0;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && call.name.equals("damageDelta")) hurtHooks++;
                if (insn instanceof MethodInsnNode call && call.name.equals("enter")) {
                    assertTrue(call.desc.startsWith("(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;FZ)"),
                            path + ": " + call.desc);
                    AbstractInsnNode amount = call.getPrevious().getPrevious();
                    boolean death = method.desc.endsWith(")V");
                    assertTrue(death ? amount.getOpcode() == Opcodes.FCONST_0
                                    : amount instanceof VarInsnNode load && load.getOpcode() == Opcodes.FLOAD && load.var == 2,
                            path + ": " + method.name + " passes the wrong amount");
                    wrappers++;
                }
            }
        }
        assertEquals(2, wrappers, path + ": one hurt and one death wrapper");
        assertEquals(1, hurtHooks, path + ": exactly one hurt heart hook");
    }

    /** Temporary bounty guards keep guard brains across refreshBrain and resist MCA small-bounty pardons. */
    private static void assertBountyGuardHooksApplied(String path, ClassNode node) {
        int brainEnters = 0, brainExits = 0, pardonGuards = 0;
        for (MethodNode method : node.methods) {
            for (var insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call) {
                    if (call.name.equals("enterBrainRefresh")) brainEnters++;
                    if (call.name.equals("exitBrainRefresh")) brainExits++;
                    if (call.name.equals("suppressesMcaPardon")) pardonGuards++;
                }
            }
        }
        assertEquals(1, brainEnters, path + ": expected refreshBrain enter hook");
        assertEquals(2, brainExits, path + ": expected normal + exception refreshBrain exit hooks");
        assertEquals(2, pardonGuards, path + ": expected pardonPlayers(int) and pardonPlayers(Player) guards");
    }
}
