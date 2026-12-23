package dev.otectus.mcacrime.network;

import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Objects;

/**
 * The one seam between the common registrar and the client (spec §9.4).
 *
 * <p>There is no client-only payload registration event in 1.21.1, so {@link CrimeNetwork} registers
 * the ten server→client payloads from common code — code a dedicated server runs. Naming
 * {@code CrimeClientHandlers} there would put a client class in the registrar's constant pool and
 * blow the server up at class-load time, which is exactly what {@code DedicatedServerIsolationTest}
 * checks for. So the registrar names this class instead, this class names nothing but payloads, and
 * the client entrypoint installs the implementation that does know about {@code Minecraft}.
 *
 * <p>The default handler does nothing, so a dedicated server that somehow receives one of these
 * drops it rather than failing.
 */
public final class CrimeClientPayloadRouter {

    /** Volatile: written once on the client thread that runs the mod constructor, read on the network side. */
    private static volatile Handler handler = Handler.NOOP;

    private CrimeClientPayloadRouter() {
    }

    /** Installed by the client entrypoint before any play payload can arrive. */
    public static void install(Handler clientHandler) {
        handler = Objects.requireNonNull(clientHandler, "clientHandler");
    }

    public static void handleSelfStatus(SelfStatusS2CPacket payload, IPayloadContext context) {
        handler.onSelfStatus(payload);
    }

    public static void handleBandSync(BandSyncS2CPacket payload, IPayloadContext context) {
        handler.onBandSync(payload);
    }

    public static void handleBandBulkSync(BandBulkSyncS2CPacket payload, IPayloadContext context) {
        handler.onBandBulkSync(payload);
    }

    public static void handleCaptiveStatus(CaptiveStatusS2CPacket payload, IPayloadContext context) {
        handler.onCaptiveStatus(payload);
    }

    public static void handleActionMenu(ActionMenuS2CPacket payload, IPayloadContext context) {
        handler.onActionMenu(payload);
    }

    public static void handleActionProgress(ActionProgressS2CPacket payload, IPayloadContext context) {
        handler.onActionProgress(payload);
    }

    public static void handleGuardChallenge(GuardChallengeS2CPacket payload, IPayloadContext context) {
        handler.onGuardChallenge(payload);
    }

    public static void handleCaseLedger(CaseLedgerS2CPacket payload, IPayloadContext context) {
        handler.onCaseLedger(payload);
    }



    public static void handleWeaponPolicy(WeaponPolicyS2CPacket payload, IPayloadContext context) {
        handler.onWeaponPolicy(payload);
    }

    public static void handleServerRules(ServerRulesS2CPacket payload, IPayloadContext context) {
        handler.onServerRules(payload);
    }

    public static void handleCriminalJob(CriminalJobSyncS2CPacket payload, IPayloadContext context) {
        handler.onCriminalJob(payload);
    }

    public static void handleBailQuote(BailQuoteS2CPacket payload, IPayloadContext context) {
        handler.onBailQuote(payload);
    }

    public static void handleMaskSelection(MaskSelectionS2CPacket payload, IPayloadContext context) {
        handler.onMaskSelection(payload);
    }

    public static void handleRestraintRig(RestraintRigSyncS2CPacket payload, IPayloadContext context) {
        handler.onRestraintRig(payload);
    }

    public static void handleVillageSecurity(VillageSecurityS2CPacket payload, IPayloadContext context) {
        handler.onVillageSecurity(payload);
    }

    public static void handlePhysicalState(PhysicalStateS2CPacket payload, IPayloadContext context) {
        handler.onPhysicalState(payload);
    }

    public static void handlePhysicalStateDelta(PhysicalStateDeltaS2CPacket payload, IPayloadContext context) {
        handler.onPhysicalStateDelta(payload);
    }

    public static void handlePhysicalStateRemove(PhysicalStateRemoveS2CPacket payload, IPayloadContext context) {
        handler.onPhysicalStateRemove(payload);
    }

    public static void handleLockpickBegin(LockpickBeginS2CPacket payload, IPayloadContext context) {
        handler.onLockpickBegin(payload);
    }

    public static void handleLockpickPhase(LockpickPhaseS2CPacket payload, IPayloadContext context) {
        handler.onLockpickPhase(payload);
    }

    public static void handleLockpickResult(LockpickResultS2CPacket payload, IPayloadContext context) {
        handler.onLockpickResult(payload);
    }

    public static void handleFriskSnapshot(FriskSnapshotS2CPacket payload, IPayloadContext context) {
        handler.onFriskSnapshot(payload);
    }

    public static void handleDecreeMenu(DecreeMenuS2CPacket payload, IPayloadContext context) {
        handler.onDecreeMenu(payload);
    }

    public static void handleReportMenu(ReportMenuS2CPacket payload, IPayloadContext context) {
        handler.onReportMenu(payload);
    }

    public static void handlePlayerReports(PlayerReportsS2CPacket payload, IPayloadContext context) {
        handler.onPlayerReports(payload);
    }

    public static void handleOpenGuide(OpenGuideS2CPacket payload, IPayloadContext context) {
        handler.onOpenGuide(payload);
    }

    public static void handleGuardStatus(GuardStatusS2CPacket payload, IPayloadContext context) {
        handler.onGuardStatus(payload);
    }

    public static void handlePrisonPage(PrisonPageS2CPacket payload, IPayloadContext context) {
        handler.onPrisonPage(payload);
    }

    public static void handleCaseRegistryPage(CaseRegistryPageS2CPacket payload, IPayloadContext context) {
        handler.onCaseRegistryPage(payload);
    }

    public static void handleCaseDetail(CaseDetailS2CPacket payload, IPayloadContext context) {
        handler.onCaseDetail(payload);
    }

    public static void handleCaseViewInvalidated(CaseViewInvalidatedS2CPacket payload, IPayloadContext context) {
        handler.onCaseViewInvalidated(payload);
    }

    public static void handleBountyEscortStatus(BountyEscortStatusS2CPacket payload, IPayloadContext context) {
        handler.onBountyEscortStatus(payload);
    }

    public static void handlePrisonExitSelect(PrisonExitSelectS2CPacket payload, IPayloadContext context) {
        handler.onPrisonExitSelect(payload);
    }

    /** What the client side supplies. Every method defaults to doing nothing, which is what a server does. */
    public interface Handler {

        Handler NOOP = new Handler() {
        };

        default void onSelfStatus(SelfStatusS2CPacket payload) {
        }

        default void onBandSync(BandSyncS2CPacket payload) {
        }

        default void onBandBulkSync(BandBulkSyncS2CPacket payload) {
        }

        default void onCaptiveStatus(CaptiveStatusS2CPacket payload) {
        }

        default void onActionMenu(ActionMenuS2CPacket payload) {
        }

        default void onActionProgress(ActionProgressS2CPacket payload) {
        }

        default void onGuardChallenge(GuardChallengeS2CPacket payload) {
        }

        default void onCaseLedger(CaseLedgerS2CPacket payload) {
        }



        default void onWeaponPolicy(WeaponPolicyS2CPacket payload) {
        }

        default void onServerRules(ServerRulesS2CPacket payload) {
        }

        default void onCriminalJob(CriminalJobSyncS2CPacket payload) {
        }

        default void onBailQuote(BailQuoteS2CPacket payload) {
        }

        default void onMaskSelection(MaskSelectionS2CPacket payload) {
        }

        default void onRestraintRig(RestraintRigSyncS2CPacket payload) {
        }

        default void onVillageSecurity(VillageSecurityS2CPacket payload) {
        }

        default void onPhysicalState(PhysicalStateS2CPacket payload) {
        }

        default void onPhysicalStateDelta(PhysicalStateDeltaS2CPacket payload) {
        }

        default void onPhysicalStateRemove(PhysicalStateRemoveS2CPacket payload) {
        }

        default void onLockpickBegin(LockpickBeginS2CPacket payload) {
        }

        default void onLockpickPhase(LockpickPhaseS2CPacket payload) {
        }

        default void onLockpickResult(LockpickResultS2CPacket payload) {
        }

        default void onFriskSnapshot(FriskSnapshotS2CPacket payload) {
        }

        default void onDecreeMenu(DecreeMenuS2CPacket payload) {
        }

        default void onReportMenu(ReportMenuS2CPacket payload) {
        }

        default void onOpenGuide(OpenGuideS2CPacket payload) {
        }

        default void onPlayerReports(PlayerReportsS2CPacket payload) {
        }

        default void onGuardStatus(GuardStatusS2CPacket payload) {
        }

        default void onPrisonPage(PrisonPageS2CPacket payload) {}

        default void onCaseRegistryPage(CaseRegistryPageS2CPacket payload) {
        }

        default void onCaseDetail(CaseDetailS2CPacket payload) {
        }

        default void onCaseViewInvalidated(CaseViewInvalidatedS2CPacket payload) {
        }

        default void onBountyEscortStatus(BountyEscortStatusS2CPacket payload) {
        }

        default void onPrisonExitSelect(PrisonExitSelectS2CPacket payload) {
        }
    }
}
