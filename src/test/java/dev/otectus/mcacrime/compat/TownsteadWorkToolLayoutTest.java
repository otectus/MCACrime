package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.mixin.townstead.TownsteadMixinPlugin;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The structural check that keeps the copy-ordinal work-tool mixin on the verified legacy layout only:
 * exactly two {@code ItemStack.copy()} calls in {@code tick}, plus {@code restore} and {@code forget}.
 * Synthetic class bytes, so it runs everywhere; the real 0.7.6 and 0.8.0 jars are checked by the probe.
 */
class TownsteadWorkToolLayoutTest {

    private static byte[] ticker(int copies, boolean restore, boolean forget, String copyName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fake/WorkToolTicker", null, "java/lang/Object", null);
        MethodVisitor tick = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "tick",
                "(Ljava/lang/Object;)V", null, null);
        tick.visitCode();
        for (int i = 0; i < copies; i++) {
            tick.visitInsn(Opcodes.ACONST_NULL);
            tick.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/item/ItemStack", copyName,
                    "()Lnet/minecraft/world/item/ItemStack;", false);
            tick.visitInsn(Opcodes.POP);
        }
        tick.visitInsn(Opcodes.RETURN);
        tick.visitMaxs(0, 0);
        tick.visitEnd();
        for (String name : new String[] {restore ? "restore" : null, forget ? "forget" : null}) {
            if (name == null) {
                continue;
            }
            MethodVisitor method = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, name,
                    "(Ljava/lang/Object;)V", null, null);
            method.visitCode();
            method.visitInsn(Opcodes.RETURN);
            method.visitMaxs(0, 1);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void theVerifiedLegacyLayoutIsAccepted() {
        assertNull(TownsteadMixinPlugin.legacyWorkToolLayout(ticker(2, true, true, "copy")));
        assertNull(TownsteadMixinPlugin.legacyWorkToolLayout(ticker(2, true, true, "m_41777_")),
                "a production (SRG) jar spells copy() as m_41777_");
    }

    @Test
    void theZeroEightLayoutIsRefusedWithItsReason() {
        String refusal = TownsteadMixinPlugin.legacyWorkToolLayout(ticker(0, true, false, "copy"));
        assertNotNull(refusal, "0.8.0 shows HandProps props: no copies in tick, and no forget");
        assertTrue(refusal.contains("calls=0") && refusal.contains("forget=false"), refusal);
    }

    @Test
    void anyOtherCopyCountIsRefusedBecauseTheOrdinalsWouldShift() {
        assertNotNull(TownsteadMixinPlugin.legacyWorkToolLayout(ticker(3, true, true, "copy")));
        assertNotNull(TownsteadMixinPlugin.legacyWorkToolLayout(ticker(1, true, true, "copy")));
    }

    @Test
    void unreadableBytesAreRefusedNotApplied() {
        assertNotNull(TownsteadMixinPlugin.legacyWorkToolLayout(new byte[] {1, 2, 3}));
    }
}
