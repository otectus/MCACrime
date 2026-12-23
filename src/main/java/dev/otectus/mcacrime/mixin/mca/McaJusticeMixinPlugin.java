package dev.otectus.mcacrime.mixin.mca;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import java.util.*;

/** Narrow native compatibility instrumentation; all MCA owners are taken from verified bytecode.
 * Vanilla descriptors remain mapped by the loader. No MCA class is resolved or linked here.
 */
public final class McaJusticeMixinPlugin implements IMixinConfigPlugin, Opcodes {
    private static final String CONTEXT = "dev/otectus/mcacrime/compat/mca/NativeCombatContext";
    private static final String MAIL = "dev/otectus/mcacrime/compat/McaMailBridge";
    private static final String SCOPE = "L" + CONTEXT + "$Scope;";
    private static final String BRAIN_SCOPE = "L" + CONTEXT + "$BrainRefreshScope;";
    private static final String SERVER_LEVEL = "Lnet/minecraft/server/level/ServerLevel;";
    private static final String DAMAGE = "Lnet/minecraft/world/damagesource/DamageSource;";
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("mcacrime-native-justice");
    public static final Set<String> DEGRADED = Collections.synchronizedSet(new HashSet<>());
    private static final String TAG = "Lnet/minecraft/nbt/CompoundTag;";
    /** The relationship's own villager, the mourner a killing penalty is charged to (0.7.7). */
    private static final String MOURNER_FIELD = "entity";
    private static final String MOB = "Lnet/minecraft/world/entity/Mob;";
    /**
     * MCA's friend test in its hurt handler (0.7.7). Optional: a build without exactly one such call keeps
     * every other hook and only loses the guard-alert suppression, which is reported as its own capability.
     */
    static final String FRIEND_TEST = "(Lnet/minecraft/world/entity/EntityType;)Z";
    /** Marker added to {@link #APPLIED} when the guard-alert hook was applied. */
    public static final String GUARD_ALERT = "VillagerEntityMCA#guard_alert";
    /** Marker added to {@link #APPLIED} when the bounty-guard refreshBrain guard was applied. */
    public static final String BOUNTY_BRAIN_GUARD = "VillagerEntityMCA#refreshBrain";
    /** Marker added to {@link #APPLIED} when the bounty-guard pardon suppression was applied. */
    public static final String BOUNTY_PARDON_GUARD = "VillagerEntityMCA#pardonPlayers";
    /** Marker added to {@link #APPLIED} when {@code Residency#setWorkplace} was wrapped against Mask Stations. */
    public static final String WORKPLACE_MASK_GUARD = "Residency#setWorkplace";
    private static final String OCCUPATION_POLICY = "dev/otectus/mcacrime/job/NativeOccupationPolicy";
    private static final String VILLAGER_PROFESSION = "net/minecraft/world/entity/npc/VillagerProfession";
    private static final String PREDICATE_DESC = "Ljava/util/function/Predicate;";
    private static final String SET_WORKPLACE_DESC = "(Lnet/minecraft/server/level/ServerPlayer;)V";
    public static final Set<String> APPLIED = Collections.synchronizedSet(new HashSet<>());
    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public List<String> getMixins() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public boolean shouldApplyMixin(String target, String mixin) {
        try (var stream = getClass().getClassLoader().getResourceAsStream(target.replace('.', '/') + ".class")) {
            if (stream == null) return false;
            ClassNode node = new ClassNode(); new ClassReader(stream).accept(node, 0);
            boolean supported = supported(node);
            if (!supported && DEGRADED.add(target)) LOGGER.warn("MCA native justice capability unavailable for {}; reputation safety/mail are degraded", target);
            return supported;
        } catch (Exception failure) { if (DEGRADED.add(target)) LOGGER.warn("MCA native justice probe failed for {}", target, failure); return false; }
    }
    private static final String BLUEPRINT = "dev/otectus/mcacrime/compat/mca/BlueprintChanges";
    private static final String POSITION = "Lnet/minecraft/core/BlockPos;";
    /** Methods of MCA's village manager that end in a building edit. Each release has a subset. */
    private static final Set<String> EDITS = Set.of("processBuilding", "commitBuilding", "processExternalBuilding",
            "finalizeVillageMutation", "cleanupOrFinalizeVillage", "refreshBuildings", "removeStructure", "merge");

    /** 1.0.1: the argument that says which village an edit touched, or -1. */
    private static int editHint(ClassNode node, MethodNode method) {
        if ((method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_SYNTHETIC)) != 0 || !EDITS.contains(method.name)) return -1;
        String village = node.name.substring(0, node.name.length() - "Manager".length());
        int local = 1;
        for (var type : org.objectweb.asm.Type.getArgumentTypes(method.desc)) {
            if (type.getDescriptor().equals(POSITION) || type.getDescriptor().equals("L" + village + ";")) return local;
            local += type.getSize();
        }
        return -1;
    }

    private static boolean villageEdit(MethodNode method) {
        return (method.access & (ACC_STATIC | ACC_ABSTRACT)) == 0 && (method.name.equals("removeBuilding") && method.desc.equals("(I)V")
                || method.name.equals("publishBuildingMutation") && method.desc.equals("(Ljava/lang/Runnable;)V")
                || method.name.equals("removeExternalBuilding") && method.desc.equals("(I)Z"));
    }

    private static void reportEdits(ClassNode node, MethodNode method) {
        boolean manager = node.name.endsWith("/VillageManager");
        int hint = manager ? editHint(node, method) : villageEdit(method) ? 0 : -1;
        if (hint < 0) return;
        for (var insn : method.instructions.toArray()) {
            if (insn.getOpcode() != RETURN && insn.getOpcode() != ARETURN && insn.getOpcode() != IRETURN) continue;
            InsnList code = new InsnList();
            code.add(new VarInsnNode(ALOAD, 0)); code.add(new VarInsnNode(ALOAD, hint));
            code.add(new MethodInsnNode(INVOKESTATIC, BLUEPRINT, "touched", "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
            method.instructions.insertBefore(insn, code);
        }
    }

    public static boolean supported(ClassNode node) {
        if (node.name.endsWith("/VillageManager")) return node.methods.stream().anyMatch(m ->
                m.name.equals("processBuilding") && m.desc.startsWith("(" + POSITION) && editHint(node, m) == 1);
        if (node.name.endsWith("/world/data/Village")) return node.methods.stream().anyMatch(McaJusticeMixinPlugin::villageEdit);
        if (node.name.endsWith("/VillagerEntityMCA")) {
            return node.methods.stream().anyMatch(m -> hurtSite(m))
                    && node.methods.stream().anyMatch(m -> deathSite(m));
        }
        if (node.name.endsWith("/Relationship")) return node.fields.stream().anyMatch(f -> f.name.equals(MOURNER_FIELD) && f.desc.equals(MOB))
                && node.methods.stream().anyMatch(m -> tragedy(node, m) && count(m, "modHearts", "(I)V") == 1);
        if (node.name.endsWith("/PlayerSaveData")) return node.fields.stream().anyMatch(f -> f.name.equals("inbox") && f.desc.equals("Ljava/util/List;"))
                && node.methods.stream().anyMatch(m -> mailConstructor(m))
                && node.methods.stream().anyMatch(m -> m.name.equals("sendMail") && m.desc.equals("(" + TAG + ")V"))
                && node.methods.stream().anyMatch(m -> m.name.equals("getMail") && m.desc.equals("()Lnet/minecraft/world/item/ItemStack;"))
                && node.methods.stream().anyMatch(m -> (m.access & ACC_STATIC) == 0 && m.desc.equals("(" + TAG + ")" + TAG) && (m.name.equals("save") || m.name.equals("m_7176_")));
        if (node.name.endsWith("/entity/ai/Residency")) {
            return node.methods.stream().anyMatch(McaJusticeMixinPlugin::workplaceSite);
        }
        return false;
    }
    private static boolean workplaceSite(MethodNode method) {
        return (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_SYNTHETIC)) == 0
                && method.name.equals("setWorkplace") && method.desc.equals(SET_WORKPLACE_DESC);
    }
    private static boolean isWorkplaceJobPredicateSource(AbstractInsnNode insn) {
        if (insn instanceof FieldInsnNode field && field.getOpcode() == GETSTATIC
                && VILLAGER_PROFESSION.equals(field.owner)
                && PREDICATE_DESC.equals(field.desc)
                && ("ALL_ACQUIRABLE_JOBS".equals(field.name) || "f_219627_".equals(field.name))) {
            return true;
        }
        return insn instanceof MethodInsnNode call && call.getOpcode() == INVOKEVIRTUAL
                && VILLAGER_PROFESSION.equals(call.owner)
                && ("()Ljava/util/function/Predicate;").equals(call.desc)
                && ("acquirableJobSite".equals(call.name) || "f_219629_".equals(call.name));
    }
    public static boolean workplaceMaskGuardSite(ClassNode node) {
        if (!node.name.endsWith("/entity/ai/Residency")) return false;
        for (MethodNode m : node.methods) {
            if (!workplaceSite(m)) continue;
            for (var insn : m.instructions.toArray()) {
                if (isWorkplaceJobPredicateSource(insn)) return true;
            }
        }
        return false;
    }
    private static boolean hurtSite(MethodNode method) {
        return (method.access & ACC_STATIC) == 0 && (method.name.equals("hurt") || method.name.equals("m_6469_"))
                && method.desc.equals("(" + DAMAGE + "F)Z") && count(method, "modHearts", "(I)V") == 1;
    }
    private static boolean deathSite(MethodNode method) {
        return (method.access & ACC_STATIC) == 0 && (method.name.equals("die") || method.name.equals("m_6667_"))
                && method.desc.equals("(" + DAMAGE + ")V") && count(method, "onDeath", "(" + DAMAGE + ")V") == 1
                && count(method, "pushHearts", "(Ljava/util/UUID;I)V") <= 1;
    }
    private static boolean refreshBrainSite(MethodNode method) {
        return (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_SYNTHETIC)) == 0
                && (method.name.equals("refreshBrain") || method.name.equals("m_35483_"))
                && method.desc.equals("(" + SERVER_LEVEL + ")V");
    }
    private static boolean pardonSite(MethodNode method) {
        return (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_SYNTHETIC)) == 0
                && method.name.equals("pardonPlayers")
                && (method.desc.equals("(I)V") || method.desc.equals("(Lnet/minecraft/world/entity/player/Player;)V"));
    }
    private static boolean tragedy(ClassNode owner, MethodNode method) {
        String root = owner.name.substring(0, owner.name.length() - "entity/ai/Relationship".length());
        return (method.access & ACC_STATIC) == 0 && method.name.equals("onTragedy")
                && method.desc.equals("(" + DAMAGE + "Lnet/minecraft/core/BlockPos;L" + root
                + "entity/ai/relationship/RelationshipType;Lnet/minecraft/world/entity/Entity;)V");
    }
    private static boolean mailConstructor(MethodNode method) {
        return method.name.equals("<init>") && method.desc.equals(
                "(Lnet/minecraft/server/level/ServerLevel;Ljava/util/UUID;" + TAG + ")V");
    }
    private static long count(MethodNode m, String name, String desc) {
        return Arrays.stream(m.instructions.toArray()).filter(i -> i instanceof MethodInsnNode call && call.name.equals(name) && call.desc.equals(desc)).count();
    }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
        if (!supported(node)) {
            if (DEGRADED.add(target)) LOGGER.warn("MCA native justice target changed after probe: {}; capability disabled", target);
            return;
        }
        boolean guardAlert = guardAlertSite(node);
        boolean brainGuard = node.name.endsWith("/VillagerEntityMCA")
                && node.methods.stream().anyMatch(McaJusticeMixinPlugin::refreshBrainSite);
        boolean pardonGuard = node.name.endsWith("/VillagerEntityMCA")
                && node.methods.stream().anyMatch(McaJusticeMixinPlugin::pardonSite);
        boolean workplaceGuard = workplaceMaskGuardSite(node);
        transform(node); APPLIED.add(target.substring(target.lastIndexOf('.') + 1));
        if (guardAlert) APPLIED.add(GUARD_ALERT);
        if (brainGuard) APPLIED.add(BOUNTY_BRAIN_GUARD);
        if (pardonGuard) APPLIED.add(BOUNTY_PARDON_GUARD);
        if (workplaceGuard) APPLIED.add(WORKPLACE_MASK_GUARD);
    }
    /** Whether this villager class has the one friend test the guard-alert hook needs (0.7.7). */
    public static boolean guardAlertSite(ClassNode node) {
        return node.name.endsWith("/VillagerEntityMCA")
                && node.methods.stream().anyMatch(m -> hurtSite(m) && count(m, "isFriend", FRIEND_TEST) == 1);
    }
    public static void transform(ClassNode node) {
        for (MethodNode method : List.copyOf(node.methods)) {
            method.maxStack += 3;
            if (node.name.endsWith("/VillageManager") || node.name.endsWith("/world/data/Village")) {
                reportEdits(node, method);
                continue;
            }
            if (node.name.endsWith("/VillagerEntityMCA")) {
                if (hurtSite(method)) {
                    for (var insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode call && call.name.equals("modHearts") && call.desc.equals("(I)V"))
                        method.instructions.insertBefore(insn, new MethodInsnNode(INVOKESTATIC, CONTEXT, "damageDelta", "(I)I", false));
                    // 0.7.7: an exempt blow is not an assault to MCA's guard alert either. The boolean the
                    // friend test leaves on the stack is passed through friendlyToMca, which only ever
                    // turns "not a friend" into "friend" for the actor the current scope exempts.
                    if (count(method, "isFriend", FRIEND_TEST) == 1)
                        for (var insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode call && call.name.equals("isFriend") && call.desc.equals(FRIEND_TEST))
                            method.instructions.insert(insn, new MethodInsnNode(INVOKESTATIC, CONTEXT, "friendlyToMca", "(Z)Z", false));
                    wrap(node, method, false);
                } else if (deathSite(method)) {
                    for (var insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode call && call.name.equals("pushHearts") && call.desc.equals("(Ljava/util/UUID;I)V")) {
                        int local = method.maxLocals++;
                        InsnList code = new InsnList(); code.add(new VarInsnNode(ISTORE, local)); code.add(new InsnNode(DUP));
                        code.add(new VarInsnNode(ILOAD, local));
                        code.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "standingDelta", "(Ljava/util/UUID;I)I", false));
                        method.instructions.insertBefore(insn, code);
                    }
                    wrap(node, method, true);
                } else if (refreshBrainSite(method)) {
                    wrapRefreshBrain(node, method);
                } else if (pardonSite(method)) {
                    wrapPardon(node, method);
                }
            } else if (node.name.endsWith("/Relationship") && tragedy(node, method)) {
                for (var insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode call && call.name.equals("modHearts") && call.desc.equals("(I)V")) {
                    // delta, source, deceased, and the mourner read from this relationship's own field.
                    InsnList code = new InsnList(); code.add(new VarInsnNode(ALOAD, 1)); code.add(new VarInsnNode(ALOAD, 4));
                    code.add(new VarInsnNode(ALOAD, 0)); code.add(new FieldInsnNode(GETFIELD, node.name, MOURNER_FIELD, MOB));
                    code.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "tragedyDelta",
                            "(I" + DAMAGE + "Lnet/minecraft/world/entity/Entity;Ljava/lang/Object;)I", false));
                    method.instructions.insertBefore(insn, code);
                }
            } else if (node.name.endsWith("/entity/ai/Residency") && workplaceSite(method)) {
                for (var insn : method.instructions.toArray()) {
                    if (isWorkplaceJobPredicateSource(insn)) {
                        method.instructions.insert(insn, new MethodInsnNode(INVOKESTATIC, OCCUPATION_POLICY,
                                "excludingMaskStation", "(" + PREDICATE_DESC + ")" + PREDICATE_DESC, false));
                    }
                }
            } else if (node.name.endsWith("/PlayerSaveData")) {
                if ((method.access & ACC_STATIC) == 0 && method.desc.equals("(" + TAG + ")" + TAG) && (method.name.equals("save") || method.name.equals("m_7176_"))) {
                    for (var insn : method.instructions.toArray()) if (insn.getOpcode() == ARETURN) {
                        InsnList code = new InsnList(); code.add(new VarInsnNode(ALOAD, 0)); code.add(new InsnNode(SWAP));
                        code.add(new MethodInsnNode(INVOKESTATIC, MAIL, "saveReceipts", "(Ljava/lang/Object;" + TAG + ")" + TAG, false));
                        method.instructions.insertBefore(insn, code);
                    }
                } else if (mailConstructor(method)) {
                    for (var insn : method.instructions.toArray()) if (insn.getOpcode() == RETURN) {
                        InsnList code = new InsnList(); code.add(new VarInsnNode(ALOAD, 0)); code.add(new VarInsnNode(ALOAD, 3));
                        code.add(new MethodInsnNode(INVOKESTATIC, MAIL, "loadReceipts", "(Ljava/lang/Object;" + TAG + ")V", false));
                        method.instructions.insertBefore(insn, code);
                    }
                } else if (method.name.equals("getMail") && method.desc.equals("()Lnet/minecraft/world/item/ItemStack;")) {
                    for (var insn : method.instructions.toArray()) if (insn.getOpcode() == ARETURN) {
                        InsnList code = new InsnList(); code.add(new InsnNode(DUP)); code.add(new VarInsnNode(ALOAD, 0));
                        code.add(new MethodInsnNode(INVOKESTATIC, MAIL, "collected", "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
                        method.instructions.insertBefore(insn, code);
                    }
                }
            }
        }
    }
    /** Keep the original body intact; a real catch-all finally handles nested and throwing callbacks. */
    private static void wrap(ClassNode node, MethodNode original, boolean death) {
        String name = original.name;
        MethodNode wrapper = new MethodNode(ASM9, original.access, name, original.desc, original.signature,
                original.exceptions.toArray(String[]::new));
        original.name = "mcacrime$native$" + name;
        original.access = (original.access & ~(ACC_PUBLIC | ACC_PROTECTED)) | ACC_PRIVATE;
        var c = wrapper.instructions;
        c.add(new VarInsnNode(ALOAD, 0)); c.add(new VarInsnNode(ALOAD, 1));
        // The raw damage MCA was handed, for the minor-harm hold-back; a death carries none (0.7.7).
        c.add(death ? new InsnNode(FCONST_0) : new VarInsnNode(FLOAD, 2));
        c.add(new InsnNode(death ? ICONST_1 : ICONST_0));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "enter", "(Lnet/minecraft/world/entity/LivingEntity;" + DAMAGE + "FZ)" + SCOPE, false));
        int scope = death ? 2 : 3;
        c.add(new VarInsnNode(ASTORE, scope));
        LabelNode start = new LabelNode(), end = new LabelNode(), handler = new LabelNode();
        c.add(start); c.add(new VarInsnNode(ALOAD, 0)); c.add(new VarInsnNode(ALOAD, 1));
        if (!death) c.add(new VarInsnNode(FLOAD, 2));
        c.add(new MethodInsnNode(INVOKESPECIAL, node.name, original.name, original.desc, false));
        c.add(end); c.add(new VarInsnNode(ALOAD, scope));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "exit", "(" + SCOPE + ")V", false));
        c.add(new InsnNode(death ? RETURN : IRETURN));
        c.add(handler);
        Object[] locals = death ? new Object[]{node.name, "net/minecraft/world/damagesource/DamageSource", CONTEXT + "$Scope"}
                : new Object[]{node.name, "net/minecraft/world/damagesource/DamageSource", FLOAT, CONTEXT + "$Scope"};
        c.add(new FrameNode(F_FULL, locals.length, locals, 1, new Object[]{"java/lang/Throwable"}));
        c.add(new VarInsnNode(ALOAD, scope)); c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "exit", "(" + SCOPE + ")V", false));
        c.add(new InsnNode(ATHROW));
        wrapper.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
        wrapper.maxLocals = scope + 1; wrapper.maxStack = 4;
        node.methods.add(wrapper);
    }
    /** Wraps {@code refreshBrain(ServerLevel)} with a catch-all finally so temporary bounty guards always rebuild as guards. */
    private static void wrapRefreshBrain(ClassNode node, MethodNode original) {
        String name = original.name;
        MethodNode wrapper = new MethodNode(ASM9, original.access, name, original.desc, original.signature,
                original.exceptions.toArray(String[]::new));
        original.name = "mcacrime$native$" + name;
        original.access = (original.access & ~(ACC_PUBLIC | ACC_PROTECTED)) | ACC_PRIVATE;
        var c = wrapper.instructions;
        c.add(new VarInsnNode(ALOAD, 0));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "enterBrainRefresh",
                "(Lnet/minecraft/world/entity/LivingEntity;)" + BRAIN_SCOPE, false));
        int scope = 2;
        c.add(new VarInsnNode(ASTORE, scope));
        LabelNode start = new LabelNode(), end = new LabelNode(), handler = new LabelNode();
        c.add(start);
        c.add(new VarInsnNode(ALOAD, 0));
        c.add(new VarInsnNode(ALOAD, 1));
        c.add(new MethodInsnNode(INVOKESPECIAL, node.name, original.name, original.desc, false));
        c.add(end);
        c.add(new VarInsnNode(ALOAD, scope));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "exitBrainRefresh", "(" + BRAIN_SCOPE + ")V", false));
        c.add(new InsnNode(RETURN));
        c.add(handler);
        Object[] locals = new Object[]{node.name, "net/minecraft/server/level/ServerLevel", CONTEXT + "$BrainRefreshScope"};
        c.add(new FrameNode(F_FULL, locals.length, locals, 1, new Object[]{"java/lang/Throwable"}));
        c.add(new VarInsnNode(ALOAD, scope));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "exitBrainRefresh", "(" + BRAIN_SCOPE + ")V", false));
        c.add(new InsnNode(ATHROW));
        wrapper.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
        wrapper.maxLocals = 3; wrapper.maxStack = 2;
        node.methods.add(wrapper);
    }
    /** Wraps {@code pardonPlayers(int|Player)} so MCA's small-bounty pardon cannot erase a temporary bounty guard's target. */
    private static void wrapPardon(ClassNode node, MethodNode original) {
        boolean intArg = original.desc.equals("(I)V");
        String name = original.name;
        MethodNode wrapper = new MethodNode(ASM9, original.access, name, original.desc, original.signature,
                original.exceptions.toArray(String[]::new));
        original.name = "mcacrime$native$" + name + (intArg ? "$int" : "$player");
        original.access = (original.access & ~(ACC_PUBLIC | ACC_PROTECTED)) | ACC_PRIVATE;
        var c = wrapper.instructions;
        LabelNode cont = new LabelNode();
        c.add(new VarInsnNode(ALOAD, 0));
        c.add(new MethodInsnNode(INVOKESTATIC, CONTEXT, "suppressesMcaPardon",
                "(Lnet/minecraft/world/entity/LivingEntity;)Z", false));
        c.add(new JumpInsnNode(IFEQ, cont));
        c.add(new InsnNode(RETURN));
        c.add(cont);
        c.add(new FrameNode(F_SAME, 0, null, 0, null));
        c.add(new VarInsnNode(ALOAD, 0));
        c.add(new VarInsnNode(intArg ? ILOAD : ALOAD, 1));
        c.add(new MethodInsnNode(INVOKESPECIAL, node.name, original.name, original.desc, false));
        c.add(new InsnNode(RETURN));
        wrapper.maxLocals = 2; wrapper.maxStack = 2;
        node.methods.add(wrapper);
    }
}
