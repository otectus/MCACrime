package dev.otectus.mcacrime.compat.townstead;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;

/**
 * What Townstead itself does to and with MCA: Crime, detected rather than assumed.
 *
 * <p>Townstead 0.8.0 ships two integrations of its own that touch this mod. Neither is MCA: Crime's to
 * change, both have to be reported accurately, and routing decisions depend on them:
 *
 * <ul>
 *   <li><b>The Chronicles bridge</b> ({@code compat.otectus.OtectusBridge}) listens to MCA: Crime's
 *       public events by class name and records them as Chronicle taps; with MCA: Reputation installed it
 *       takes player deeds from Reputation's incident feed instead of {@code CrimeCommittedEvent}. MCA:
 *       Crime therefore must not publish those same consequences a second time.</li>
 *   <li><b>The capture amnesty</b> ({@code mixin.compat.mcacrime.CrimeGateCaptureAmnestyMixin}) is merged
 *       into {@code detect.CrimeGate} and erases the offender MCA: Crime resolved whenever the victim
 *       stands inside a reported Vampirism capture window. It tests neither the actor's participation nor
 *       the victim's faction. MCA: Crime cannot narrow an offender another mod has already erased by
 *       adding a listener of its own, so the most it does here is detect the merge and say so.</li>
 * </ul>
 */
final class TownsteadNativeIntegrations {

    private static final String PACKAGE = TownsteadV1Binding.PACKAGE;
    static final String CHRONICLE_BRIDGE = PACKAGE + "compat.otectus.OtectusBridge";
    static final String CAPTURE_AMNESTY_MIXIN = PACKAGE + "mixin.compat.mcacrime.CrimeGateCaptureAmnestyMixin";
    private static final String MIXIN_MERGED = "org.spongepowered.asm.mixin.transformer.meta.MixinMerged";
    private static final String CRIME_GATE = "dev.otectus.mcacrime.detect.CrimeGate";

    private TownsteadNativeIntegrations() {
    }

    /** Whether Townstead's own Chronicles bridge to MCA: Crime is in this jar. */
    static boolean chronicleBridgePresent(ClassLoader loader) {
        return TownsteadV1Binding.loadOrNull(loader, CHRONICLE_BRIDGE) != null;
    }

    /**
     * Whether Townstead's capture-amnesty mixin was actually merged into MCA: Crime's gate. Read off
     * Mixin's own merge mark on the gate's methods, by the mark's type name, so nothing here links
     * against Mixin's internals.
     */
    static boolean captureAmnestyMerged(ClassLoader loader) {
        Class<?> gate = TownsteadV1Binding.loadOrNull(loader, CRIME_GATE);
        if (gate == null) {
            return false;
        }
        try {
            for (Method method : gate.getDeclaredMethods()) {
                for (Annotation mark : method.getDeclaredAnnotations()) {
                    if (!mark.annotationType().getName().equals(MIXIN_MERGED)) {
                        continue;
                    }
                    try {
                        Object mixin = mark.annotationType().getMethod("mixin").invoke(mark);
                        if (CAPTURE_AMNESTY_MIXIN.equals(mixin)) {
                            return true;
                        }
                    } catch (ReflectiveOperationException ignored) {
                        // A mark without a mixin name says nothing about this one.
                    }
                }
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }
}
