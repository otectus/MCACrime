package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.ActionMenuKind;
import dev.otectus.mcacrime.client.gui.cinematic.CinematicUiSounds;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeGuiTheme;
import dev.otectus.mcacrime.client.hud.CrimeNotificationFeed;
import dev.otectus.mcacrime.compat.TownsteadDialogueState;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import dev.otectus.mcacrime.network.BailQuoteS2CPacket;
import dev.otectus.mcacrime.network.BandBulkSyncS2CPacket;
import dev.otectus.mcacrime.network.BandSyncS2CPacket;
import dev.otectus.mcacrime.network.CaptiveStatusS2CPacket;
import dev.otectus.mcacrime.network.CaseLedgerS2CPacket;
import dev.otectus.mcacrime.network.GuardChallengeS2CPacket;
import dev.otectus.mcacrime.network.CriminalJobSyncS2CPacket;
import dev.otectus.mcacrime.network.SelfStatusS2CPacket;
import dev.otectus.mcacrime.network.WeaponPolicyS2CPacket;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.network.ActionProgressS2CPacket;
import dev.otectus.mcacrime.client.screen.CaptiveActionScreen;
import dev.otectus.mcacrime.client.screen.CrimeInteractionScreen;
import dev.otectus.mcacrime.client.screen.FamilyBailScreen;
import dev.otectus.mcacrime.client.screen.GuardChallengeScreen;
import net.minecraft.client.Minecraft;

/**
 * The single client-side landing point for the mod's S2C packets, reached only via
 * {@code DistExecutor.unsafeRunWhenOn(Dist.CLIENT, ...)} so a dedicated server never classloads any
 * client code. Each method just updates a client cache; rendering reads those caches.
 */
public final class CrimeClientHandlers {

    private CrimeClientHandlers() {
    }

    public static void onSelfStatus(SelfStatusS2CPacket msg) {
        boolean wasSynced = ClientSelfData.synced();
        boolean wasWanted = ClientSelfData.wanted();
        boolean wasLegalTarget = ClientSelfData.legalTarget();
        ClientSelfData.update(msg.karma(), msg.heat(), msg.band(), msg.wanted(),
                msg.jailRemainingTicks(), msg.jailPaused(), msg.legalTarget());
        if (!wasSynced || !CrimeGuiTheme.notificationsEnabled()) {
            return;
        }
        long now = Util.getMillis();
        long dur = CrimeGuiTheme.notificationDurationMs();
        if (!wasWanted && msg.wanted()) {
            CrimeNotificationFeed.push("wanted_state",
                    Component.translatable("gui.mcacrime.notify.wanted.title"),
                    Component.translatable("gui.mcacrime.notify.wanted.detail"),
                    CrimeNotificationFeed.Severity.DANGER, now, dur);
            CinematicUiSounds.playAlert();
        } else if (wasWanted && !msg.wanted()) {
            CrimeNotificationFeed.push("wanted_state",
                    Component.translatable("gui.mcacrime.notify.cleared.title"),
                    Component.translatable("gui.mcacrime.notify.cleared.detail"),
                    CrimeNotificationFeed.Severity.SUCCESS, now, dur);
            CinematicUiSounds.playNotice();
        } else if (!wasLegalTarget && msg.legalTarget()) {
            CrimeNotificationFeed.push("legal_target",
                    Component.translatable("gui.mcacrime.notify.legal_target.title"),
                    Component.translatable("gui.mcacrime.notify.legal_target.detail"),
                    CrimeNotificationFeed.Severity.WARNING, now, dur);
        }
    }

    public static void onBandSync(BandSyncS2CPacket msg) {
        ClientBandData.put(msg.player(), msg.band());
    }

    public static void onBandBulk(BandBulkSyncS2CPacket msg) {
        ClientBandData.putAll(msg.bands());
    }

    public static void onCaptiveStatus(CaptiveStatusS2CPacket msg) {
        boolean wasCaptive = ClientCaptiveData.captive();
        ClientCaptiveData.update(msg.captive(), msg.lawful(), msg.captor(), msg.capRemainingTicks(),
                msg.ransomAmount(), msg.ransomCurrencyText(), msg.ransomContact(),
                msg.ransomExpiresRemainingTicks(), msg.ransomStatus());
        if (!wasCaptive && msg.captive()) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
                minecraft.setScreen(null);
            }
            if (CrimeGuiTheme.notificationsEnabled()) {
                CrimeNotificationFeed.push("custody_state",
                        Component.translatable(msg.lawful()
                                ? "gui.mcacrime.notify.arrested.title"
                                : "gui.mcacrime.notify.captured.title"),
                        Component.translatable(msg.lawful()
                                ? "gui.mcacrime.notify.arrested.detail"
                                : "gui.mcacrime.notify.captured.detail"),
                        msg.lawful() ? CrimeNotificationFeed.Severity.WARNING : CrimeNotificationFeed.Severity.DANGER,
                        Util.getMillis(), CrimeGuiTheme.notificationDurationMs());
            }
        } else if (wasCaptive && !msg.captive() && CrimeGuiTheme.notificationsEnabled()) {
            CrimeNotificationFeed.push("custody_state",
                    Component.translatable("gui.mcacrime.notify.released.title"),
                    Component.translatable("gui.mcacrime.notify.released.detail"),
                    CrimeNotificationFeed.Severity.SUCCESS,
                    Util.getMillis(), CrimeGuiTheme.notificationDurationMs());
        }
    }

    /**
     * Opens the panel the server asked for. The kind decides the screen: a captive gets the panel with
     * the countdown and the captor's name, everybody else gets the plain action list.
     *
     * <p>{@code captiveScreenToggle} is honoured here rather than server-side, because it is a
     * presentation preference — a player who turns it off still has every captive action available
     * through the ordinary panel and through commands.
     */
    public static void onActionMenu(ActionMenuS2CPacket msg) {
        Minecraft minecraft = Minecraft.getInstance();
        net.minecraft.client.gui.screens.Screen current = minecraft.screen;
        if (current != null
                && !(current instanceof CrimeInteractionScreen)
                && !dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge
                        .isInteractScreen(current.getClass().getName())
                && !dev.otectus.mcacrime.client.compat.ConversationsClientBridge.isConversationsScreen(current)
                && !current.getClass().getName().endsWith(".RpgDialogueScreen")) {
            return;
        }
        boolean captivePanel = msg.kind() == ActionMenuKind.CAPTIVE
                && McaCrimeConfig.CLIENT.captiveScreenToggle.get();
        boolean rpgDialogue = current != null && current.getClass().getName().endsWith(".RpgDialogueScreen");
        // The screen being replaced may be a settlement mod's dialogue, which does not treat removal as
        // an ending: it queues itself to reopen over whatever took its place and only restores the
        // camera and the HUD on an explicit close. Saying so here is what makes this an explicit close.
        TownsteadDialogueState.markExternalClose(current);
        releaseCombatUseState(minecraft);
        net.minecraft.client.gui.screens.Screen parent = rpgDialogue ? null : current;
        minecraft.setScreen(captivePanel
                ? new CaptiveActionScreen(msg, parent)
                : new CrimeInteractionScreen(msg, parent));
    }

    /** A bail price the player asked for: shown on its own screen, never applied by the client. */
    public static void onBailQuote(BailQuoteS2CPacket msg) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new FamilyBailScreen(minecraft.screen, msg));
    }

    public static void onActionProgress(ActionProgressS2CPacket msg) {
        ClientActionData.apply(msg);
    }

    /**
     * A guard challenge opening or closing.
     *
     * <p>Opening replaces whatever screen is up. That is deliberate and it is the one place this mod
     * takes the screen away from the player: a challenge is a timed demand from something standing in
     * front of them, and delivering it into a chat line they might be scrolled away from is how the
     * window quietly expires without them ever seeing it.
     */
    /** The royal decree screen (0.7.8), opened over whatever the ruler was looking at. */
    public static void onDecreeMenu(dev.otectus.mcacrime.network.DecreeMenuS2CPacket msg) {
        Minecraft minecraft = Minecraft.getInstance();
        TownsteadDialogueState.markExternalClose(minecraft.screen);
        minecraft.setScreen(new dev.otectus.mcacrime.client.screen.RoyalDecreeScreen(msg, minecraft.screen));
    }

    public static void onGuardChallenge(GuardChallengeS2CPacket msg) {
        GuardChallengeS2CPacket previous = ClientChallengeData.current();
        ClientChallengeData.update(msg);
        Minecraft minecraft = Minecraft.getInstance();
        if (msg.open()) {
            // Refresh the existing screen's controls for requotes and payment acknowledgments.
            boolean sameEncounter = previous != null && previous.open()
                    && previous.encounterId().equals(msg.encounterId());
            if (!sameEncounter || !(minecraft.screen instanceof GuardChallengeScreen)) {
                if (CrimeGuiTheme.notificationsEnabled()) {
                    CrimeNotificationFeed.push("guard_challenge",
                            Component.translatable("gui.mcacrime.notify.challenge.title"),
                            msg.guardName(),
                            CrimeNotificationFeed.Severity.WARNING,
                            Util.getMillis(), CrimeGuiTheme.notificationDurationMs());
                }
                // A timed demand from somebody standing in front of the player. Whatever it takes the
                // screen away from has to be told that it was taken, or a dialogue queues itself back on
                // top of the challenge and the player answers a guard they can no longer see.
                net.minecraft.client.gui.screens.Screen oldScreen = minecraft.screen;
                TownsteadDialogueState.markExternalClose(oldScreen);
                if (oldScreen != null && dev.otectus.mcacrime.compat.mca.client.McaInteractionScreenBridge
                        .isInteractScreen(oldScreen.getClass().getName())) {
                    try {
                        oldScreen.onClose();
                    } catch (RuntimeException ignored) {
                    }
                }
                releaseCombatUseState(minecraft);
                minecraft.setScreen(new GuardChallengeScreen());
            } else if (minecraft.screen instanceof GuardChallengeScreen screen) {
                screen.refreshOffer();
            }
        } else if (minecraft.screen instanceof GuardChallengeScreen) {
            minecraft.setScreen(null);
        }
    }

    public static void onCaseLedger(CaseLedgerS2CPacket msg) {
        ClientCaseData.update(msg);
    }

    public static void onReportMenu(dev.otectus.mcacrime.network.ReportMenuS2CPacket msg) {
        Minecraft minecraft = Minecraft.getInstance();
        TownsteadDialogueState.markExternalClose(minecraft.screen);
        minecraft.setScreen(new dev.otectus.mcacrime.client.screen.PlayerReportScreen(msg, minecraft.screen));
    }

    public static void onPlayerReports(dev.otectus.mcacrime.network.PlayerReportsS2CPacket msg) {
        Minecraft.getInstance().setScreen(new dev.otectus.mcacrime.client.screen.PlayerReportsScreen(msg));
    }

    /**
     * The body a restrained subject is drawn on, as the server sees it.
     *
     * <p>Stored rather than acted on: the wrist layer asks for it on the next frame it draws them.
     */
    public static void onRestraintRig(dev.otectus.mcacrime.network.RestraintRigSyncS2CPacket msg) {
        ClientRestraintRig.accept(msg.subject(), msg.humanoid(), msg.rig());
    }

    /** The public safety summary for the settlement the player asked about. */
    public static void onVillageSecurity(dev.otectus.mcacrime.network.VillageSecurityS2CPacket msg) {
        ClientVillageSecurityData.update(msg);
    }

    /**
     * One batch of this client's scoped physical-restraint picture: login, respawn, dimension change.
     *
     * <p>The first batch resets rather than merges, because a client that has just connected may hold
     * anything at all; later batches of the same snapshot merge (0.8.0 review A3).
     */
    public static void onPhysicalState(dev.otectus.mcacrime.network.PhysicalStateS2CPacket msg) {
        ClientPhysicalRestraintData.acceptSnapshotBatch(msg.snapshotId(), msg.batchIndex(), msg.last(),
                msg.subjects());
    }

    /** One subject's physical state changed. Dropped when something newer is already stored. */
    public static void onPhysicalStateDelta(dev.otectus.mcacrime.network.PhysicalStateDeltaS2CPacket msg) {
        ClientPhysicalRestraintData.accept(msg.subject());
    }

    /** One subject's physical state is gone. Not the same message as "they wear nothing". */
    public static void onPhysicalStateRemoved(dev.otectus.mcacrime.network.PhysicalStateRemoveS2CPacket msg) {
        ClientPhysicalRestraintData.remove(msg.subject(), msg.generation(), msg.revision());
    }

    /** The server's weapon lists, so the Crime button greys itself out for the server's reasons. */
    public static void onWeaponPolicy(WeaponPolicyS2CPacket msg) {
        ClientWeaponPolicy.set(msg.policy());
    }

    public static void onServerRules(dev.otectus.mcacrime.network.ServerRulesS2CPacket msg) {
        dev.otectus.mcacrime.network.ServerRulesView.set(msg);
        if (Minecraft.getInstance().screen instanceof dev.otectus.mcacrime.client.screen.FieldGuideScreen guide) {
            guide.refreshRules();
        }
    }

    /** Opens the field guide (0.8.0 review B1) at the chapter the server named, or where the reader left it. */
    public static void onOpenGuide(dev.otectus.mcacrime.network.OpenGuideS2CPacket msg) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new dev.otectus.mcacrime.client.screen.FieldGuideScreen(
                dev.otectus.mcacrime.help.GuideChapter.byName(msg.chapter()).orElse(null), minecraft.screen));
    }

    public static void onGuardStatus(dev.otectus.mcacrime.network.GuardStatusS2CPacket msg) {
        ClientGuardData.update(msg);
    }

    public static void onCriminalJob(CriminalJobSyncS2CPacket msg) {
        ClientCriminalJobData.put(msg.villager(), msg.job());
    }

    /**
     * The server's word on which mask style this viewer's station has selected (0.7.2 §8.1).
     *
     * <p>Applied only to the menu the payload names, and only if that is still the open one: a payload
     * that arrives after the player walked away, or that names a container id this client is no longer
     * in, is dropped rather than written into whatever screen happens to be up.
     */
    public static void onMaskSelection(dev.otectus.mcacrime.network.MaskSelectionS2CPacket msg) {
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (player == null
                || !(player.containerMenu instanceof dev.otectus.mcacrime.menu.MaskStationMenu menu)
                || menu.containerId != msg.containerId()) {
            return;
        }
        menu.acceptServerSelection(msg.recipeId(), msg.generation());
    }

    // --- lockpicking (0.7.5 M3.3) -----------------------------------------------------------------

    public static void onLockpickBegin(dev.otectus.mcacrime.network.LockpickBeginS2CPacket msg) {
        Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        releaseCombatUseState(mc);
        mc.setScreen(new dev.otectus.mcacrime.client.screen.LockpickScreen(msg));
    }

    private static void releaseCombatUseState(Minecraft mc) {
        if (mc != null && mc.player != null && mc.player.isUsingItem() && mc.gameMode != null) {
            mc.gameMode.releaseUsingItem(mc.player);
        }
        net.minecraft.client.KeyMapping.releaseAll();
    }

    /** A new phase, or a corrected meter. Ignored unless that exact session's dial is open. */
    public static void onLockpickPhase(dev.otectus.mcacrime.network.LockpickPhaseS2CPacket msg) {
        if (net.minecraft.client.Minecraft.getInstance().screen
                instanceof dev.otectus.mcacrime.client.screen.LockpickScreen screen) {
            screen.acceptPhase(msg);
        }
    }

    /** The session ended. The outcome already happened on the server; this only closes the screen. */
    public static void onLockpickResult(dev.otectus.mcacrime.network.LockpickResultS2CPacket msg) {
        if (net.minecraft.client.Minecraft.getInstance().screen
                instanceof dev.otectus.mcacrime.client.screen.LockpickScreen screen) {
            screen.acceptResult(msg);
        }
    }

    public static void onCaseRegistryPage(dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket msg) {
        ClientCaseRegistryData.acceptPage(msg);
        if (msg.openScreen()) {
            Minecraft mc = Minecraft.getInstance();
            dev.otectus.mcacrime.compat.TownsteadDialogueState.markExternalClose(mc.screen);
            mc.setScreen(new dev.otectus.mcacrime.client.screen.CaseRegistryScreen(
                    mc.screen, msg.tab(), msg.scopeKey()));
        }
    }

    public static void onCaseDetail(dev.otectus.mcacrime.network.CaseDetailS2CPacket msg) {
        ClientCaseRegistryData.acceptDetail(msg);
    }

    public static void onCaseViewInvalidated(dev.otectus.mcacrime.network.CaseViewInvalidatedS2CPacket msg) {
        ClientCaseRegistryData.invalidate(msg.worldCaseRevision());
        if (!msg.quiet() && CrimeGuiTheme.notificationsEnabled() && ClientSelfData.synced()) {
            CrimeNotificationFeed.push("case_update",
                    Component.translatable("gui.mcacrime.notify.case_updated.title"),
                    Component.translatable("gui.mcacrime.notify.case_updated.detail"),
                    CrimeNotificationFeed.Severity.INFO,
                    Util.getMillis(), CrimeGuiTheme.notificationDurationMs());
        }
    }

    public static void onBountyEscortStatus(dev.otectus.mcacrime.network.BountyEscortStatusS2CPacket msg) {
        ClientBountyEscortData.update(msg.active(), msg.destinationName(), msg.remainingTicks(),
                msg.totalTicks(), msg.struggleProgress(), msg.struggleRequired(), msg.distracted());
    }
}
