package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.detect.CrimeDetector;
import dev.otectus.mcacrime.detect.WitnessResult;
import dev.otectus.mcacrime.ledger.SentenceResolutionService;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Soft-confinement and breakout handling (spec §7.3), called on the throttled (~1/s) tick while jailed.
 *
 * <ul>
 *   <li><b>CONTAINMENT / REINFORCED</b> — a prisoner who strays outside the region is teleported back
 *       (the default safety net that keeps a CONTAINMENT prisoner in even past ender pearls etc.).</li>
 *   <li><b>PHYSICAL</b> — leaving the region is a legitimate breakout: flag {@code escaped} (→ Legal Target)
 *       and commit a {@code jailbreak} crime (witnessed by the law). The player is NOT teleported back and
 *       sentence credit pauses until the prisoner returns or is recaptured.</li>
 *   <li><b>A breached cell door</b> — a generated holding cell has one intended way out: the padlock
 *       on its door. Once that lock has been picked, detached or turned, walking out is an escape in
 *       <em>every</em> mode, because the door was the containment and it has been defeated. The
 *       teleport-back of the containment modes is a guard against pearls and mined walls, not against
 *       a lock that is already open.</li>
 * </ul>
 *
 * <p>A built cell comes down the moment its prisoner escapes, exactly as it would on release, but with
 * none of what a release means: no event, no served sentence, no custody stand-down. The sentence is
 * kept, marked escaped, and only recapture or surrender resumes it -- never walking back onto the
 * patch of ground where the cell used to stand.
 *
 * All anchor/dimension resolution is fail-safe; a vanished dimension just disables confinement (the
 * captivity cap / login reconcile free the player), never a crash.
 *
 * <p>The mode is the live setting ({@link #mode}, 0.7.7), and the confinement never pulls back a prisoner
 * who has escaped, whatever the mode became afterwards; only a recapture or a surrender returns them.
 */
public final class JailConfine {

    private JailConfine() {
    }

    /**
     * Whether leaving the jail region is an escape rather than something to teleport back from.
     *
     * <p>Pure, and the whole of the rule: PHYSICAL mode always says yes, and a breached door says yes
     * whatever the mode. Shared with the villager side, so a thief and a player walking out of the
     * same open door are treated the same.
     */
    public static boolean exitIsEscape(@Nullable JailContainmentMode mode, boolean breached) {
        return mode == JailContainmentMode.PHYSICAL || breached;
    }

    /**
     * The containment mode in force for a sentence right now (0.7.7): the server's live
     * {@code jailContainmentMode}.
     *
     * <p>It used to be the mode snapshotted at intake, so an operator who switched a server to
     * {@code PHYSICAL} changed nothing for anybody already serving, while the villager side read the live
     * setting and the two disagreed about the same jail. One setting now decides for everybody, every
     * time it is asked. The snapshot is still written, and is read only when no config is loaded (a unit
     * test, a save opened by a tool). What the snapshot used to protect -- a prisoner surprised by a
     * mid-term change -- is kept where it matters: the confinement never pulls an escaped prisoner back,
     * whatever the mode became after they got out.
     */
    public static JailContainmentMode mode(@Nullable JailState jail) {
        try {
            return dev.otectus.mcacrime.McaCrimeConfig.COMMON.jailContainmentMode.get();
        } catch (IllegalStateException notLoaded) {
            return jail == null ? JailContainmentMode.CONTAINMENT : jail.getModeSnapshot();
        }
    }

    public static void tick(ServerPlayer player, PlayerCrimeData data) {
        JailState jail = data.getJail();
        if (jail == null || !jail.hasValidAnchor()) {
            return;
        }
        if (dev.otectus.mcacrime.facility.PrisonTransfers.walking(player.getServer(), player.getUUID())
                || dev.otectus.mcacrime.enforcement.ArrestPhases.isRestrained(data.arrestPhase())
                || dev.otectus.mcacrime.enforcement.CondemnedEscortService.escorting(player.getUUID())) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (jail.isCuffEscape()) {
            // Recapture or surrender resumes a cuff escape, never simply walking near the jail -- unless the
            // prisoner is back inside it and still in the law's lawful custody (0.7.7). A stale flag on
            // somebody physically serving their sentence used to pause it for good.
            if (backInLawfulCustody(server, player, jail)) {
                jail.setEscaped(false);
                CrimeNetwork.sendSelfStatus(player);
                player.sendSystemMessage(Component.translatable("mcacrime.jail.resumed"));
            }
            return;
        }
        ServerLevel level = JailService.resolveLevel(server, jail.getJailDim());
        if (level == null) {
            return; // dimension gone — cap/reconcile handles release
        }
        HoldingCell cell = HoldingCellService.existingFor(server, player.getUUID());
        if (jail.isTemporaryCell() && (cell == null || !cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim()))) {
            // The cell this sentence was being served in has come down or does not match this anchor.
            // What stands there now is ground, and standing on it is not serving; only a recapture
            // raises a new cell and resumes the term (JailService.recapture, ArrestService).
            return;
        }
        ResourceLocation posDim = player.level().dimension().location();
        boolean inRegion = isInsideJail(server, jail, player);
        if (inRegion) {
            if (jail.isEscaped()) {
                if (dev.otectus.mcacrime.facility.PermanentJails.isPermanentAnchor(
                        server, jail.getJailDim(), jail.getJailAnchor())) {
                    if (!dev.otectus.mcacrime.facility.PermanentJails.resumeOnReturn(player, jail)) return;
                } else if (!JailService.ensureJailCustody(player, jail)) {
                    return;
                }
                jail.setEscaped(false);
                dev.otectus.mcacrime.enforcement.ArrestStates.transition(
                        player, dev.otectus.mcacrime.enforcement.ArrestPhase.JAILED);
                CrimeNetwork.sendSelfStatus(player);
            }
            return;
        }
        // Player is OUTSIDE the jail region.
        boolean breached = server != null
                && ((cell != null && cell.breached(CrimeWorldData.get(server)))
                || dev.otectus.mcacrime.facility.PermanentJails.isPlayerSlotBreached(
                        server, player.level() instanceof ServerLevel sl ? sl : null, player.getUUID()));
        Outside found = outside(mode(jail), breached, jail.isEscaped());
        if (found == Outside.ESCAPE) {
            jail.setEscaped(true); // becomes a Legal Target (escaped prisoner)
            // The permanent cell they walked out of is free for the next prisoner (0.8.0 review E4) without teleporting them.
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(server, player.getUUID());
            dev.otectus.mcacrime.captivity.CustodyService.releaseLawfulEscape(server, player.getUUID());
            dev.otectus.mcacrime.detention.BunkRespawnPolicy.releaseOnEscape(player);
            if (player.level() instanceof ServerLevel here) {
                // Mark the cases this sentence was being served for as ESCAPED. That is a status,
                // not a resolution: an escaped case stays fully actionable and can still be fined
                // or served later. What it buys is that the ledger can now say why it is open.
                //
                // This runs BEFORE the jailbreak charge is filed, and the order is load-bearing:
                // the sweep takes every actionable case, so filing first would immediately mark
                // the brand-new jailbreak charge as escaped by its own escape.
                if (here.getServer() != null) {
                    SentenceResolutionService.markEscaped(here.getServer(), player.getUUID(),
                            jail.getSentenceId(), jail.getJailAnchor(), jail.getJailDim());
                }
                // Witnessed by the authority itself, with no villager named: nobody has to have
                // seen a prisoner leave for the jail to know they are gone.
                CrimeDetector.commitDirect(player, CrimeIds.JAILBREAK, null, here,
                        WitnessResult.official(), "jailbreak");
            }
            if (cell != null) {
                // The cell is over, the sentence is not. No teleport: the prisoner is already
                // outside, which is the one time restoring the cell around them is safe.
                HoldingCellService.dismantle(server, player.getUUID());
            }
            CrimeNetwork.sendSelfStatus(player);
            player.sendSystemMessage(Component.translatable("mcacrime.jail.escaped"));
            return; // legitimate escape; sentence credit pauses while outside
        }
        if (found == Outside.RETURN) {
            // CONTAINMENT / REINFORCED, and the door still holds: soft-confine back to the anchor.
            JailService.teleportToAnchor(player, jail);
        }
    }

    /** What a prisoner found outside their jail region is (0.7.7). */
    public enum Outside {
        /** Out now, and allowed to be: a new escape, charged once. */
        ESCAPE,
        /**
         * Already escaped. Through a PHYSICAL wall under a mode that has since changed, or a door that has
         * since been locked again: the escape happened and was charged, only a recapture or a surrender
         * resumes the term, and pulling them back now is the snap-back an escape is not.
         */
        ALREADY_OUT,
        /** Strayed past a containment that still holds -- an ender pearl, a shove: put back. */
        RETURN
    }

    /**
     * Pure: what to do about a prisoner found outside the region. An escape is never undone by a
     * teleport, whatever the mode is now; otherwise leaving is an escape exactly when
     * {@link #exitIsEscape} says so.
     */
    public static Outside outside(@Nullable JailContainmentMode mode, boolean breached, boolean alreadyEscaped) {
        if (alreadyEscaped) {
            return Outside.ALREADY_OUT;
        }
        return exitIsEscape(mode, breached) ? Outside.ESCAPE : Outside.RETURN;
    }

    /**
     * Single source of truth for whether a jailed player is inside their assigned cell or jail region.
     * Permanent cell slots use continuous {@code Slot.containsPosition} so prisoners can roam their
     * entire cell freely and lean against thin bars without triggering false confinement teleports.
     */
    public static boolean isInsideJail(@Nullable MinecraftServer server, @Nullable JailState jail,
                                       ServerPlayer player) {
        if (player == null) {
            return false;
        }
        return isInsideJail(server, jail, player.position(), player.level().dimension().location());
    }

    /** Continuous position containment check for a jailed player. */
    public static boolean isInsideJail(@Nullable MinecraftServer server, @Nullable JailState jail,
                                       @Nullable Vec3 pos, @Nullable ResourceLocation posDim) {
        if (jail == null || !jail.hasValidAnchor() || pos == null || posDim == null
                || !jail.getJailDim().equals(posDim)) {
            return false;
        }
        if (!jail.isTemporaryCell()) {
            var match = dev.otectus.mcacrime.facility.PermanentJails.slotForAnchor(
                    server, jail.getJailDim(), jail.getJailAnchor());
            if (match.isPresent()) {
                return match.get().slot().containsPosition(pos);
            }
        }
        return JailRegion.contains(jail.getJailAnchor(), jail.getJailRadius(), jail.getJailDim(),
                BlockPos.containing(pos), posDim);
    }

    /** Shell check (interior plus enclosing walls/floor/ceiling/door) for block-break containment. */
    public static boolean isInsideJailShell(@Nullable MinecraftServer server, @Nullable JailState jail,
                                            @Nullable BlockPos blockPos, @Nullable ResourceLocation posDim) {
        if (jail == null || !jail.hasValidAnchor() || blockPos == null || posDim == null
                || !jail.getJailDim().equals(posDim)) {
            return false;
        }
        if (!jail.isTemporaryCell()) {
            var match = dev.otectus.mcacrime.facility.PermanentJails.slotForAnchor(
                    server, jail.getJailDim(), jail.getJailAnchor());
            if (match.isPresent()) {
                return match.get().slot().containsShell(blockPos);
            }
        }
        return JailRegion.contains(jail.getJailAnchor(), jail.getJailRadius(), jail.getJailDim(),
                blockPos, posDim);
    }

    /**
     * Whether an escaped prisoner is in fact back where the sentence holds them (0.7.7): inside the jail
     * region, inside the built cell when the sentence has one, and held in lawful custody.
     */
    static boolean backInLawfulCustody(@Nullable MinecraftServer server, ServerPlayer player, JailState jail) {
        if (server == null || jail == null || !jail.hasValidAnchor()
                || JailService.resolveLevel(server, jail.getJailDim()) == null) {
            return false;
        }
        if (jail.isTemporaryCell()) {
            HoldingCell cell = HoldingCellService.existingFor(server, player.getUUID());
            if (cell == null || !cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim())) {
                return false;
            }
        }
        boolean inRegion = isInsideJail(server, jail, player);
        var custody = CrimeWorldData.get(server).getCustody(player.getUUID());
        return inRegion && custody != null && custody.isLawful();
    }
}
