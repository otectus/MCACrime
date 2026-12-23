package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.event.PlayerJailedEvent;
import dev.otectus.mcacrime.api.event.PlayerReleasedFromJailEvent;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.ledger.SentenceResolutionService;
import dev.otectus.mcacrime.ledger.SentenceAssignmentService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.util.TickFormat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The server-authoritative, idempotent jail state machine (spec §7). The only writer of {@code JailState}.
 * Every release routes through {@link #release}, which is guarded so a double-release is a harmless no-op
 * (no double event, no double teleport). The real-time captivity cap in {@link #advanceTick} is the
 * universal backstop that makes a softlock unreachable: it needs no anchor, dimension, or chunk, so an
 * online player is always freed within {@code maxCaptivityRealMinutes}, and admin {@link #release} always works.
 */
public final class JailService {

    /**
     * How often, in online ticks, a serving prisoner's remaining sentence is pushed to their client.
     *
     * <p>Deliberately a constant rather than a config key. The client runs its own local countdown
     * between resyncs (see {@code ClientSelfData.tick}), so this value decides only how quickly drift
     * is corrected — it is invisible in play, and a knob nobody can perceive the effect of is a knob
     * that only exists to be set wrong. Two seconds is short enough that a lagged or late-joining
     * client is never visibly out, and long enough that a full jail costs nothing measurable.
     */
    private static final int RESYNC_TICKS = 40;

    private JailService() {
    }

    // ------------------------------------------------------------------ queries

    public static boolean isJailed(ServerPlayer player) {
        return CrimeCapabilities.get(player).map(PlayerCrimeData::isJailed).orElse(false);
    }

    public static long remainingTicks(ServerPlayer player) {
        return CrimeCapabilities.get(player)
                .map(d -> d.getJail() == null ? 0L : d.getJail().getRemainingOnlineTicks())
                .orElse(0L);
    }

    /** Whether this player's sentence clock is stopped, which is exactly when they have escaped it. */
    public static boolean sentencePaused(ServerPlayer player) {
        return CrimeCapabilities.get(player)
                .map(d -> d.getJail() != null && d.getJail().isEscaped())
                .orElse(false);
    }

    /** Whether an online prisoner's clock is held because the cell they serve in is missing or damaged (1.0.4). */
    public static boolean sentenceStalled(ServerPlayer player) {
        JailState jail = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
        return jail != null && !jail.isEscaped() && cellMissing(player.getServer(), player, jail);
    }

    // ------------------------------------------------------------------ jail

    /**
     * Jails the player for {@code ticks} online ticks. Returns false (refused, never softlock) when no jail
     * anchor can be resolved (none assigned + no fallback) — the caller reports it. Re-jailing an
     * already-jailed player only extends the sentence (max) and fires no duplicate event.
     */
    public static boolean jail(ServerPlayer player, long ticks, @Nullable JailAnchor explicit) {
        return jail(player, ticks, explicit, null, false);
    }

    /**
     * Jails the player, optionally allowing an existing sentence to be <em>shortened</em>.
     *
     * <p>{@code allowReduce} exists for the one caller that legitimately produces a shorter number than
     * the sentence already running: a voluntary surrender, whose waiver is baked into the sentence by
     * {@code SentenceCalculator.afterSurrender}. Every other caller keeps the max-only behaviour, so
     * {@code /crime jail} and a completed escort cannot accidentally cut a term short.
     *
     * @param sentenceId the id minted at the start of the arrest, so the holding cell and the sentence
     *                   can be matched; null mints a fresh one
     */
    public static boolean jail(ServerPlayer player, long ticks, @Nullable JailAnchor explicit,
                               @Nullable UUID sentenceId, boolean allowReduce) {
        if (player == null || !ServerMutationGate.allows(player.getServer())) return false;
        Optional<PlayerCrimeData> opt = CrimeCapabilities.get(player);
        if (opt.isEmpty()) {
            return false;
        }
        PlayerCrimeData data = opt.get();
        long clamped = Math.max(1L, Math.min(ticks, McaCrimeConfig.COMMON.maxJailCommandTicks.get()));

        if (data.isJailed()) {
            JailState existing = data.getJail();
            MinecraftServer server = player.getServer();
            boolean sameCell = explicit != null
                    && Objects.equals(existing.getJailAnchor(), explicit.pos())
                    && Objects.equals(existing.getJailDim(), explicit.dim())
                    && existing.getJailRadius() == explicit.radius();
            // An operator's /crime jail on an escapee names no destination: it lengthens the paused term and leaves
            // the escape, and any recapture walk already under way, exactly as they were (as before 0.9.4).
            boolean pausedExtension = existing.isEscaped() && explicit == null;
            if (explicit != null && (existing.isEscaped() || !sameCell)) {
                // A recapture, or a move to another cell: the prisoner is put there first, because a refused
                // move must not have already lengthened the sentence.
                if (!reanchor(player, existing, explicit)) {
                    return false;
                }
            }
            if (server != null && !pausedExtension) {
                HoldingCell remaining = HoldingCellService.existingFor(server, player.getUUID());
                if (remaining != null && (!existing.isTemporaryCell()
                        || !remaining.matchesAnchor(existing.getJailAnchor(), existing.getJailDim()))) {
                    HoldingCellService.dismantle(server, player.getUUID());
                }
                if (dev.otectus.mcacrime.facility.PermanentJails.isPermanentAnchor(
                        server, existing.getJailDim(), existing.getJailAnchor())
                        && !dev.otectus.mcacrime.facility.PermanentJails.onArrived(
                                server, player.getUUID(), existing.getSentenceId())) {
                    return dev.otectus.mcacrime.facility.PermanentJails.recapture(player, existing);
                }
            }
            existing.setRemainingOnlineTicks(
                    mergeSentence(existing.getRemainingOnlineTicks(), clamped, allowReduce));
            // The extended term answers for everything standing when it was extended (0.7.7), exactly as
            // its charges join it: Heat that is part of the term is settled with it.
            existing.setSentenceHeat(dev.otectus.mcacrime.engine.CrimeState.getHeat(player));
            // An extension is time added for charges that were not part of the original term, so those
            // charges join it. Without this they would be served alongside it and settled by nothing.
            if (server != null && existing.getSentenceId() != null) {
                CrimeWorldData.get(server).bindSentence(player.getUUID(), existing.getSentenceId(),
                        server.overworld().getGameTime());
            }
            if (!pausedExtension) {
                if (server != null) {
                    dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                            dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1,
                                    existing.getJailAnchor(), existing.getJailDim()));
                }
                dev.otectus.mcacrime.enforcement.EscortService.forget(player.getUUID());
                dev.otectus.mcacrime.enforcement.ArrestStates.transition(
                        player, dev.otectus.mcacrime.enforcement.ArrestPhase.JAILED);
                if (server != null) {
                    dev.otectus.mcacrime.news.CrimeNewsService.onPrisonerImprisoned(
                            server, player.getUUID(), existing.getSentenceId(),
                            existing.getJailAnchor(), existing.getJailDim(),
                            existing.getRemainingOnlineTicks(), server.overworld().getGameTime());
                }
            }
            dev.otectus.mcacrime.engine.CrimeState.flushDeferredHeat(player);
            CrimeNetwork.sendSelfStatus(player);
            return true; // sentence update; no duplicate PlayerJailedEvent
        }

        var custody = CrimeWorldData.get(player.getServer()).getCustody(player.getUUID());
        UUID intakeId = SentenceAssignmentService.intakeId(sentenceId,
                custody == null ? null : custody.getSentenceId()).orElse(null);
        if (intakeId == null) return false;
        JailAnchor anchor = resolveAnchor(player, explicit, intakeId).orElse(null);
        if (anchor == null) {
            return false; // no jail assigned and no fallback -> refuse, don't create a stuck state (§7.4)
        }
        JailContainmentMode mode = McaCrimeConfig.COMMON.jailContainmentMode.get();
        JailState jail = new JailState(clamped, anchor.pos(), anchor.dim(), anchor.radius(), mode);
        jail.setSentenceId(intakeId);
        // What this sentence answers for (0.7.7): the Heat the prisoner carries in, after any surrender
        // reduction and before a mask's deferred Heat comes due below, which was never priced into it.
        jail.setSentenceHeat(dev.otectus.mcacrime.engine.CrimeState.getHeat(player));
        jail.setTemporaryCell(isTemporaryCellAnchor(player.getServer(), player.getUUID(), anchor));
        var arrestAtIntake = dev.otectus.mcacrime.enforcement.ArrestStates.of(player);
        if (arrestAtIntake != null) jail.setSurrenderCredited(arrestAtIntake.isSurrenderCredited());
        // The move happens before the sentence is written, and a refusal ends the whole thing. A
        // sentence persisted around a prisoner still standing where they were arrested is a player
        // marked as jailed and confined to a jail they are not in -- which is worse than not jailing
        // them, because every containment rule then fires on somebody standing in a field.
        if (!teleportToAnchor(player, jail)) {
            dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(player.getServer(), player.getUUID());
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(player.getServer(), player.getUUID());
            return false;
        }
        boolean permanentAnchor = dev.otectus.mcacrime.facility.PermanentJails.isPermanentAnchor(
                player.getServer(), anchor.dim(), anchor.pos());
        if (permanentAnchor && !dev.otectus.mcacrime.facility.PermanentJails.onArrived(
                player.getServer(), player.getUUID(), jail.getSentenceId())) {
            dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(player.getServer(), player.getUUID());
            return false;
        }
        if (explicit == null) {
            dev.otectus.mcacrime.facility.CrimeFacilityService.arrive(
                    resolveLevel(player.getServer(), anchor.dim()), player.getUUID());
        }
        data.setJail(jail);
        // Intake is where a mask stops being a disguise: the law is holding the person, not a figure in
        // a mask, so everything the mask was keeping off the record comes due whether or not anybody
        // ever saw it come off.
        dev.otectus.mcacrime.engine.CrimeState.flushDeferredHeat(player);
        // Arrest membership is already frozen. A direct administrative jailing assesses here once.
        bindSentence(player, jail.getSentenceId());
        if (ensureJailCustody(player, jail)) {
            // An administrative intake can create custody after its assessment. Link that exact term
            // without reassessing any charges or rewriting an existing custody identity.
            var world = CrimeWorldData.get(player.getServer());
            var booked = world.getCustody(player.getUUID());
            if (booked != null && booked.getSentenceId() == null && booked.isLawful()) {
                booked.setSentenceId(jail.getSentenceId());
                world.setDirty();
            }
        }
        jail.setLegacyBound(true); // an empty assessment is final too; never infer later crimes on login
        if (player.getServer() != null) {
            dev.otectus.mcacrime.news.CrimeNewsService.onPrisonerImprisoned(
                    player.getServer(), player.getUUID(), jail.getSentenceId(),
                    anchor.pos(), anchor.dim(), clamped, player.getServer().overworld().getGameTime());
        }
        // Also true for a sentence handed down by /crime jail with no arrest behind it: a prisoner is a
        // prisoner, and a guard has no business opening a confrontation screen through the bars.
        dev.otectus.mcacrime.enforcement.ArrestStates.transition(
                player, dev.otectus.mcacrime.enforcement.ArrestPhase.JAILED);
        dev.otectus.mcacrime.audio.CrimeSounds.jailed(player);
        MinecraftForge.EVENT_BUS.post(new PlayerJailedEvent(player, clamped, anchor.pos()));
        CrimeNetwork.sendSelfStatus(player);
        player.sendSystemMessage(Component.translatable("mcacrime.jail.jailed", TickFormat.compact(clamped)));
        // Where to read why, and how to get out (0.7.7): /crime status lists the charges, the time left,
        // any pause and the ways out.
        player.sendSystemMessage(Component.translatable("mcacrime.jail.status_hint"));
        return true;
    }

    /**
     * Whether {@code anchor} is the holding cell the mod built for this prisoner.
     *
     * <p>Recorded on the sentence because the cell does not outlive an escape: once it is gone, the
     * anchor is a coordinate and nothing else, and both the confinement tick and a recapture have to
     * know that rather than treat open ground as a jail.
     */
    static boolean isTemporaryCellAnchor(@Nullable MinecraftServer server, UUID prisoner, JailAnchor anchor) {
        HoldingCell cell = HoldingCellService.existingFor(server, prisoner);
        return cell != null && anchor != null && cell.toAnchor().equals(anchor);
    }

    /**
     * Moves an escaped prisoner's sentence to a new jail and puts them in it.
     *
     * <p>Teleported against a copy first, so a refusal -- no safe footing, a dimension that did not
     * resolve -- leaves the stored sentence exactly as it was, still escaped and still pointing at
     * wherever it pointed.
     */
    private static boolean reanchor(ServerPlayer player, JailState jail, JailAnchor anchor) {
        JailState moved = jail.copy();
        boolean temporary = isTemporaryCellAnchor(player.getServer(), player.getUUID(), anchor);
        moved.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), temporary);
        if (!teleportToAnchor(player, moved)) {
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), temporary);
        jail.setEscaped(false);
        return true;
    }

    /** Administrative jailing assesses once; an arrest has already frozen its own membership. */
    private static void bindSentence(ServerPlayer player, UUID sentenceId) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        CrimeWorldData world = CrimeWorldData.get(server);
        var custody = world.getCustody(player.getUUID());
        if (custody != null && custody.getSentenceId() != null) return;
        world.bindSentence(player.getUUID(), sentenceId, server.overworld().getGameTime());
    }

    private static Optional<JailAnchor> resolveAnchor(ServerPlayer player, @Nullable JailAnchor explicit,
                                                    @Nullable UUID sentenceId) {
        if (explicit != null) {
            return Optional.of(explicit);
        }
        if (player.level() instanceof ServerLevel level) {
            var perm = dev.otectus.mcacrime.facility.PermanentJails.reserveLoaded(
                    level, player.getUUID(), sentenceId, player.blockPosition());
            if (perm.isPresent()) {
                return Optional.of(perm.get().anchor());
            }
            var facility = dev.otectus.mcacrime.facility.CrimeFacilityService.selectDestination(
                    level, dev.otectus.mcacrime.facility.FacilityRole.JAIL_CELL, player.blockPosition());
            if (facility.isPresent()) {
                CrimeWorldData world = CrimeWorldData.get(level.getServer());
                var reserved = dev.otectus.mcacrime.facility.CrimeFacilityService.reserve(
                        world, facility.get(), player.getUUID(), level.getGameTime(), 200L);
                if (reserved.isPresent()) {
                    return Optional.of(new JailAnchor(facility.get().anchor(),
                            facility.get().ref().dimension(), McaCrimeConfig.COMMON.jailRadiusDefault.get()));
                }
            }
        }
        Optional<JailAnchor> nearest = JailRegistry.nearestTo(player);
        if (nearest.isPresent()) {
            return nearest;
        }
        return allowedFallback(player.getServer());
    }

    /** Check the current admission policy before using a configured coordinate for a new placement. */
    public static Optional<JailAnchor> allowedFallback(@Nullable MinecraftServer server) {
        if (server == null) return Optional.empty();
        return configFallbackAnchor().filter(anchor ->
                !dev.otectus.mcacrime.facility.PermanentJails.blocksFallback(server, anchor.dim(), anchor.pos()));
    }

    /**
     * How a proposed sentence combines with one already running.
     *
     * <p>Pure, because the asymmetry is the interesting part: a surrender may shorten but never
     * lengthen, and everything else may lengthen but never shorten. Either rule applied in both
     * directions produces a way to game a sentence.
     */
    public static long mergeSentence(long existing, long proposed, boolean allowReduce) {
        return allowReduce
                ? Math.max(1L, Math.min(existing, proposed))
                : Math.max(existing, proposed);
    }

    /**
     * The configured fallback destination, or empty when disabled or malformed.
     *
     * <p>Public because the arrest path needs it too. It used to be private, so
     * {@code ArrestService.resolveDestination} could not consult it: with {@code buildHoldingCell} off
     * and {@code jailFallbackEnabled} on, an arrest was refused for want of a cell while
     * {@code /crime jail} on the same player succeeded against the very anchor the arrest could not see.
     */
    public static Optional<JailAnchor> configFallbackAnchor() {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (!c.jailFallbackEnabled.get()) {
            return Optional.empty();
        }
        List<? extends Integer> xyz = c.jailFallbackPos.get();
        ResourceLocation dim = ResourceLocation.tryParse(c.jailFallbackDim.get());
        if (xyz.size() < 3 || dim == null) {
            return Optional.empty();
        }
        return Optional.of(new JailAnchor(new BlockPos(xyz.get(0), xyz.get(1), xyz.get(2)), dim, c.jailRadiusDefault.get()));
    }

    // ------------------------------------------------------------------ release (idempotent)

    public static void release(ServerPlayer player, ReleaseReason reason) {
        release(player, reason, null);
    }

    /**
     * The same release, telling the prisoner {@code messageKey} instead of the reason's own line (0.7.8).
     * A royal decree that is lifted while it is the only thing holding somebody ends their term through
     * the {@link ReleaseReason#ADMIN} disposition -- nothing forgiven, nothing served -- but "released by
     * an administrator" would not be true, so the decree supplies its own sentence.
     */
    public static void release(ServerPlayer player, ReleaseReason reason, @Nullable String messageKey) {
        Optional<PlayerCrimeData> opt = CrimeCapabilities.get(player);
        if (opt.isEmpty()) {
            return;
        }
        PlayerCrimeData data = opt.get();
        if (!data.isJailed()) {
            return; // the single guard that makes double-release a no-op
        }
        JailState finished = data.getJail();
        MinecraftServer server = player.getServer();
        UUID finishedSentenceId = finished == null ? null : finished.getSentenceId();
        dev.otectus.mcacrime.api.model.CrimeCommunityKey finishedCommunity = null;
        if (server != null && finishedSentenceId != null) {
            CrimeWorldData world = CrimeWorldData.get(server);
            finishedCommunity = world.casesForSentence(player.getUUID(), finishedSentenceId).stream()
                    .map(dev.otectus.mcacrime.ledger.CrimeRecord::communityKey)
                    .flatMap(Optional::stream)
                    .findFirst()
                    .orElseGet(() -> world.decreesOf(player.getUUID()).stream()
                            .filter(d -> finishedSentenceId.equals(d.sentenceId()))
                            .map(dev.otectus.mcacrime.decree.Decree::community)
                            .findFirst()
                            .orElseGet(() -> dev.otectus.mcacrime.integration.TownsteadReactions
                                    .communityFor(server, player.getUUID()).orElse(null)));
        }
        // Read before anything below resolves the cases it is partly computed from.
        long obligation = obligation(server, player, finished);
        data.setJail(null);
        // 0.7.7: ending a sentence is one disposition, applied here exactly once (the guard above), to
        // the cases and the Heat this sentence was for and to nothing else. See SentenceDisposition.
        switch (SentenceDisposition.effectOf(reason)) {
            case SERVE -> {
                // Serving the sentence is what closes the cases -- and the captivity cap counts as
                // serving it, or the same cases would put the same player straight back into it.
                if (server != null && finished != null) {
                    SentenceResolutionService.markServed(server, player.getUUID(), finished.getSentenceId(),
                            finished.getJailAnchor(), finished.getJailDim());
                }
                settleHeat(player, finished, obligation);
            }
            case SETTLE -> settleHeat(player, finished, obligation);
            case UNBIND -> {
                // Nothing is forgiven and nothing is served: the charges leave this sentence so a later,
                // valid arrest assesses them again, and they keep every bit of their Heat.
                if (server != null && finished != null) {
                    SentenceAssignmentService.cancel(CrimeWorldData.get(server), player.getUUID(),
                            finished.getSentenceId());
                }
            }
            case NONE -> { }
        }
        // A royal decree this sentence answered ends with it, or is released from it unanswered (0.7.8).
        // Called here rather than from the release event because the sentence id is gone by then, and
        // guarded on its own like every step below.
        if (server != null && finished != null) {
            try {
                dev.otectus.mcacrime.decree.DecreeService.sentenceEnded(server, player, finished.getSentenceId(), reason);
            } catch (RuntimeException failure) {
                McaCrime.LOGGER.error("Ending the royal decree(s) answered by {}'s sentence failed; the release "
                        + "itself continues", player.getGameProfile().getName(), failure);
            }
        }
        // The custody instance ends here, not in a listener (0.7.7): a listener that throws stops the event
        // for every listener after it, which used to be able to leave a prisoner in a standing cell with
        // an open custody record. Each step is guarded on its own.
        CellReleaseHandler.cleanUp(server, player, reason);
        if (server != null && finishedSentenceId != null) {
            dev.otectus.mcacrime.state.world.PropertyEscrow.releaseCustodyHold(
                    CrimeWorldData.get(server), player.getUUID(), finishedSentenceId);
            dev.otectus.mcacrime.state.world.PropertyEscrow.releaseAllCustodyHolds(
                    CrimeWorldData.get(server), player.getUUID());
            dev.otectus.mcacrime.engine.CrimeReconciler.deliverEscrow(player, server);
        } else if (server != null) {
            dev.otectus.mcacrime.state.world.PropertyEscrow.releaseAllCustodyHolds(
                    CrimeWorldData.get(server), player.getUUID());
            dev.otectus.mcacrime.engine.CrimeReconciler.deliverEscrow(player, server);
        }
        if (reason == ReleaseReason.SENTENCE_SERVED) {
            dev.otectus.mcacrime.integration.TownsteadReactions.onSentenceServed(
                    server, player, finishedSentenceId, finishedCommunity);
        }
        // Walking out of a cell into a mugging is the version of NPC crime that reads as the mod
        // punishing a player twice for the same sentence (0.7.0).
        dev.otectus.mcacrime.mug.npc.MugProtection.grant(player,
                McaCrimeConfig.COMMON.releaseMugProtectionTicks.get());
        dev.otectus.mcacrime.audio.CrimeSounds.released(player);
        try {
            MinecraftForge.EVENT_BUS.post(new PlayerReleasedFromJailEvent(player, reason));
        } catch (RuntimeException failure) {
            McaCrime.LOGGER.error("A listener failed on the release of {} ({}); the release itself is complete",
                    player.getGameProfile().getName(), reason, failure);
        }
        CrimeNetwork.sendSelfStatus(player);
        player.sendSystemMessage(Component.translatable(messageKey == null ? releaseKey(reason) : messageKey));
        if (server != null && finishedSentenceId != null && reason != ReleaseReason.EXECUTED) {
            dev.otectus.mcacrime.incident.IncidentNotifications.safely(() ->
                    dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(server, player.getUUID(),
                            finishedSentenceId, "release", "receipt", server.overworld().getGameTime() + 168000L,
                            true, Component.translatable(messageKey == null ? releaseKey(reason) : messageKey), finishedSentenceId.toString()));
        }
    }

    /**
     * The Heat a sentence answers for (0.7.7). A sentence that predates the recorded obligation answers
     * for the Heat its still-open cases generated, or for all of it when it binds no case.
     */
    static long obligation(@Nullable MinecraftServer server, ServerPlayer player, @Nullable JailState jail) {
        if (jail == null) {
            return 0L;
        }
        if (jail.getSentenceHeat() >= 0L) {
            return jail.getSentenceHeat();
        }
        List<Long> bound = server == null ? List.of()
                : CrimeWorldData.get(server).casesForSentence(player.getUUID(), jail.getSentenceId()).stream()
                        .map(dev.otectus.mcacrime.ledger.CrimeRecord::heatGenerated).toList();
        return SentenceDisposition.legacyObligation(dev.otectus.mcacrime.engine.CrimeState.getHeat(player), bound);
    }

    /** The Heat the running sentence answers for, as release would settle it now; 0 when not jailed. */
    public static long sentenceHeat(ServerPlayer player) {
        JailState jail = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
        return jail == null ? 0L : SentenceDisposition.settlement(obligation(player.getServer(), player, jail),
                dev.otectus.mcacrime.engine.CrimeState.getHeat(player));
    }

    /** Takes exactly the sentence's obligation off, recomputing Wanted (and with it the warrant). */
    private static void settleHeat(ServerPlayer player, @Nullable JailState finished, long obligation) {
        long settle = SentenceDisposition.settlement(obligation, dev.otectus.mcacrime.engine.CrimeState.getHeat(player));
        if (settle > 0L && finished != null) {
            dev.otectus.mcacrime.engine.CrimeState.addHeat(player, -settle, McaCrime.id("sentence"),
                    "sentence:" + finished.getSentenceId());
        }
    }

    /**
     * Whether every case this sentence was handed down for has been closed some other way -- a pardon,
     * or fines covering all of them -- and so the sentence has nothing left to hold the prisoner for
     * (0.7.7). A pardon used to close the cases and leave the prisoner serving them.
     */
    @Nullable
    static ReleaseReason resolvedElsewhere(@Nullable MinecraftServer server, ServerPlayer player, JailState jail) {
        if (server == null || jail == null || !jail.isLegacyBound()) {
            return null;
        }
        List<dev.otectus.mcacrime.ledger.Resolution> bound = new java.util.ArrayList<>();
        for (dev.otectus.mcacrime.ledger.CrimeRecord record : CrimeWorldData.get(server).recordsForOffender(player.getUUID())) {
            // A closed case keeps its sentence in its history rather than as a live link (1.0.4).
            if (jail.getSentenceId().equals(record.sentenceId() != null ? record.sentenceId()
                    : record.settledSentence().orElse(null))) {
                bound.add(record.resolution());
            }
        }
        return SentenceDisposition.resolvedBy(bound);
    }

    private static String releaseKey(ReleaseReason reason) {
        return switch (reason) {
            case SENTENCE_SERVED -> "mcacrime.jail.released.served";
            case CAPTIVITY_CAP -> "mcacrime.jail.released.cap";
            case ADMIN -> "mcacrime.jail.released.admin";
            case PARDON -> "mcacrime.jail.released.pardon";
            case BAILED -> "mcacrime.jail.released.bailed";
            case INVALID_JAIL -> "mcacrime.jail.released.invalid";
            case CELL_RECLAIMED -> "mcacrime.jail.released.cell_reclaimed";
            case BAIL_HEARING -> "mcacrime.jail.released.bail_hearing";
            // Said to nobody in practice -- a player who has just been executed is dead and this
            // message is sent to the living -- but enumerated rather than defaulted, so the coverage
            // test names it and a future path that does reach it says something true (§3.19).
            case EXECUTED -> "mcacrime.jail.released.executed";
        };
    }

    /** On login, free a player whose jail dimension vanished and has no fallback (avoids a softlock, §7.4). */
    public static void reconcileOnLogin(ServerPlayer player) {
        CrimeCapabilities.get(player).ifPresent(data -> {
            JailState jail = data.getJail();
            if (jail == null) {
                return;
            }
            if (!jail.isEscaped() && jail.hasValidAnchor()
                    && resolveLevel(player.getServer(), jail.getJailDim()) == null
                    && configFallbackAnchor().isEmpty()) {
                release(player, ReleaseReason.INVALID_JAIL);
                return;
            }
            inferLegacySentenceMembership(player, jail);
        });
    }

    /**
     * Adopts the charges of a sentence handed down before cases could name one.
     *
     * <p>{@code JailState} has never persisted a start tick, so there is nothing in a 0.5.1 save that
     * says which cases a running sentence was for. The choices were to settle nothing on release --
     * which turns every in-flight sentence into time served for no reason -- or to assume it covers
     * what is standing against the prisoner. This takes the second, once, at the first login after the
     * upgrade, and stamps {@link dev.otectus.mcacrime.ledger.CrimeContext#LEGACY_SENTENCE_INFERRED} on
     * every case it takes so the ledger never claims the binding was a fact.
     *
     * <p>A sentence that already binds cases is left alone, which is what makes this run once.
     */
    private static void inferLegacySentenceMembership(ServerPlayer player, JailState jail) {
        MinecraftServer server = player.getServer();
        if (server == null || jail.isLegacyBound()) {
            return;
        }
        dev.otectus.mcacrime.state.world.CrimeWorldData world =
                dev.otectus.mcacrime.state.world.CrimeWorldData.get(server);
        if (!world.casesForSentence(player.getUUID(), jail.getSentenceId()).isEmpty()) {
            jail.setLegacyBound(true);
            return;
        }
        long now = server.overworld().getGameTime();
        List<UUID> bound = world.bindLegacySentence(player.getUUID(), jail.getSentenceId(), now);
        // Stamped whether or not anything was bound. A legacy sentence with nothing left standing
        // against it looks identical to one that has never been inferred, and re-running the guess on
        // every login would keep adopting crimes committed since.
        jail.setLegacyBound(true);
        if (!bound.isEmpty()) {
            McaCrime.LOGGER.info("Bound {} pre-0.6.0 case(s) to the sentence {} is serving", bound.size(),
                    player.getGameProfile().getName());
        }
    }

    // ------------------------------------------------------------------ per-tick (from CrimeDecayHandler)

    /** Per-tick countdown + cap; releases when due. Called every tick while jailed. */
    public static void tick(ServerPlayer player, PlayerCrimeData data) {
        JailState jail = data.getJail();
        if (jail == null) {
            return;
        }
        if (JailConfine.mode(jail) == JailContainmentMode.PHYSICAL
                && !dev.otectus.mcacrime.enforcement.ArrestPhases.isRestrained(data.arrestPhase())
                && !dev.otectus.mcacrime.enforcement.CondemnedEscortService.escorting(player.getUUID())) {
            // Account for a breakout before decrementing, rather than waiting for the confine scan.
            // Yield while actively handcuffed/escorted so walking past an old anchor never fires a
            // false return or breakout against the stale jail coordinate.
            JailConfine.tick(player, data);
        }
        if (data.getOnlineTicksLived() % 20L == 0L) {
            ReleaseReason settled = resolvedElsewhere(player.getServer(), player, jail);
            if (settled != null) {
                release(player, settled);
                return;
            }
        }
        if (cellMissing(player.getServer(), player, jail)) {
            // The temporary cell this sentence is served in is gone while the prisoner is not escaped: the
            // clock stands still, and the sentence is rehomed or administratively released (0.8.0 review R07)
            // rather than counting down with nowhere to be served.
            if (data.getOnlineTicksLived() % 100L == 0L) {
                JailRecovery.repair(player, true);
            }
            return;
        }
        long capTicks = (long) McaCrimeConfig.COMMON.maxCaptivityRealMinutes.get() * 1200L;
        ReleaseReason due = advanceTick(jail, capTicks);
        if (due == null && jail.isEscaped() && jail.hasValidAnchor()
                && JailConfine.isInsideJail(player.getServer(), jail, player)) {
            if (jail.getRealOnlineTicksServed() < Long.MAX_VALUE) {
                jail.setRealOnlineTicksServed(jail.getRealOnlineTicksServed() + 1L);
            }
            if (capTicks > 0L && jail.getRealOnlineTicksServed() >= capTicks) {
                due = ReleaseReason.CAPTIVITY_CAP;
            }
        }
        if (due != null) {
            release(player, due);
            return;
        }
        // The client's sentence clock had exactly one writer -- the status packet -- and that packet is
        // only sent on discrete events, none of which happen while a sentence is simply running. The
        // HUD therefore froze on the value captured at jailing and stayed there for the whole term.
        // Pushing on a slow cadence and letting the client tick between pushes keeps the server the
        // authority without spending a packet per tick per prisoner.
        if (resyncDue(jail.isEscaped(), jail.getRemainingOnlineTicks(), RESYNC_TICKS)) {
            CrimeNetwork.sendSelfStatus(player);
        }
    }

    /**
     * Whether this tick is a resync tick. Pure, so the cadence is testable without a network stack.
     *
     * <p>An interval of zero or less disables resyncing rather than dividing by zero.
     */
    public static boolean shouldResync(long remainingTicks, int intervalTicks) {
        return intervalTicks > 0 && remainingTicks >= 0L && remainingTicks % intervalTicks == 0L;
    }

    /**
     * {@link #shouldResync}, except never while the prisoner has escaped.
     *
     * <p>An escaped sentence's clock is frozen, so the cadence test would answer the same way every tick:
     * never, or -- whenever the frozen value happened to be a multiple of the interval -- on every
     * single tick for as long as the escape lasted. The client already knows the clock is paused from
     * the status the escape itself sent, and is told again when it resumes.
     */
    public static boolean resyncDue(boolean escaped, long remainingTicks, int intervalTicks) {
        return !escaped && shouldResync(remainingTicks, intervalTicks);
    }

    /**
     * Pure one-tick advance: decrements the sentence, accumulates served time, and returns the release
     * reason if the sentence is finished or the real-time cap is hit — else null. No game/config deps, so
     * the online-tick accounting (incl. the cap backstop) is unit-testable.
     */
    public static ReleaseReason advanceTick(JailState jail, long capTicks) {
        if (jail.isEscaped()) return null;
        jail.setRemainingOnlineTicks(Math.max(0L, jail.getRemainingOnlineTicks() - 1L));
        if (jail.getRealOnlineTicksServed() < Long.MAX_VALUE)
            jail.setRealOnlineTicksServed(jail.getRealOnlineTicksServed() + 1L);
        if (jail.getRemainingOnlineTicks() <= 0L) {
            return ReleaseReason.SENTENCE_SERVED;
        }
        if (capTicks > 0L && jail.getRealOnlineTicksServed() >= capTicks) {
            return ReleaseReason.CAPTIVITY_CAP;
        }
        return null;
    }

    /**
     * Preserve the sentence while a successful cuff escape ends physical custody, filing the one jailbreak the
     * escape is worth.
     *
     * @return whether the jailbreak was filed, so the caller does not file a second one
     */
    public static boolean escapeCuffs(ServerPlayer player) {
        if (!ServerMutationGate.allows(player.getServer())) return false;
        var data = CrimeCapabilities.get(player).orElse(null);
        if (data == null) return false;
        var arrest = dev.otectus.mcacrime.enforcement.ArrestStates.of(player);
        JailState jail = data.getJail();
        // Only an arrest that is actually under way has a sentence to preserve: a RECOVERY record still carries
        // the anchor and term of the arrest that failed, and must not become a sentence nobody passed.
        if (jail == null && arrest != null && dev.otectus.mcacrime.enforcement.ArrestPhases.isRestrained(
                arrest.getPhase()) && arrest.anchor() != null && arrest.getSentenceTicks() > 0) {
            // Preserve an assessed escort sentence without teleporting the escaping player into jail.
            JailAnchor anchor = arrest.anchor();
            jail = new JailState(arrest.getSentenceTicks(), anchor.pos(), anchor.dim(), anchor.radius(),
                    McaCrimeConfig.COMMON.jailContainmentMode.get());
            jail.setSentenceId(arrest.getSentenceId());
            jail.setLegacyBound(true);
            jail.setSurrenderCredited(arrest.isSurrenderCredited());
            jail.setTemporaryCell(isTemporaryCellAnchor(player.getServer(), player.getUUID(), anchor));
            data.setJail(jail);
        }
        if (jail != null) {
            jail.escapeCuffs();
            SentenceResolutionService.markEscaped(player.getServer(), player.getUUID(), jail.getSentenceId(),
                    jail.getJailAnchor(), jail.getJailDim());
        }
        UUID guard = dev.otectus.mcacrime.enforcement.ArrestStates.owningGuard(player);
        dev.otectus.mcacrime.enforcement.EscortService.forget(player.getUUID());
        dev.otectus.mcacrime.jail.HoldingCellService.dismantle(player.getServer(), player.getUUID());
        dev.otectus.mcacrime.facility.PermanentJails.vacateOnEscape(player.getServer(), player.getUUID());
        dev.otectus.mcacrime.captivity.CustodyService.releaseLawfulEscape(player.getServer(), player.getUUID());
        dev.otectus.mcacrime.detention.BunkRespawnPolicy.releaseOnEscape(player);
        if (guard != null) dev.otectus.mcacrime.enforcement.LawHold.clear(guard);
        dev.otectus.mcacrime.enforcement.ArrestStates.clear(player);
        dev.otectus.mcacrime.detect.CrimeDetector.commitDirect(player,
                dev.otectus.mcacrime.crime.type.CrimeIds.JAILBREAK, null, player.serverLevel(),
                dev.otectus.mcacrime.detect.WitnessResult.official(), "cuff_escape");
        CrimeNetwork.sendSelfStatus(player);
        return true;
    }

    /** Whether a non-escaped sentence has lost its temporary or permanent cell (0.8.0 review R07; 0.9.7). */
    public static boolean cellMissing(@Nullable MinecraftServer server, ServerPlayer player, @Nullable JailState jail) {
        if (server == null || jail == null || jail.isEscaped()) {
            return false;
        }
        if (!jail.isTemporaryCell()) {
            return dev.otectus.mcacrime.facility.PermanentJails.isPlayerSlotDamaged(server, jail);
        }
        HoldingCell cell = HoldingCellService.existingFor(server, player.getUUID());
        return cell == null || !cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim());
    }

    /**
     * Gives a sentence that lost its temporary cell a new place to be served (0.8.0 review R07): a free
     * permanent cell in the jurisdiction first, then, where generated cells are allowed, a new temporary cell
     * near the old one. Returns whether the prisoner now stands in a valid destination. Never an escape.
     */
    public static boolean rehome(ServerPlayer player, JailState jail) {
        MinecraftServer server = player.getServer();
        if (server == null || !ServerMutationGate.allows(server)) {
            return false;
        }
        HoldingCell existing = HoldingCellService.existingFor(server, player.getUUID());
        if (existing != null) {
            JailAnchor existingAnchor = existing.toAnchor();
            JailState existingCopy = jail.copy();
            existingCopy.reanchor(existingAnchor.pos(), existingAnchor.dim(), existingAnchor.radius(), true);
            if (teleportToAnchor(player, existingCopy)) {
                jail.reanchor(existingAnchor.pos(), existingAnchor.dim(), existingAnchor.radius(), true);
                dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                        dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1,
                                jail.getJailAnchor(), jail.getJailDim()));
                CrimeNetwork.sendSelfStatus(player);
                player.sendSystemMessage(Component.translatable("mcacrime.jail.rehomed"));
                return true;
            }
            HoldingCellService.dismantle(server, player.getUUID());
        }
        if (dev.otectus.mcacrime.facility.PermanentJails.rehome(player, jail)) {
            return true;
        }
        if (!dev.otectus.mcacrime.facility.PermanentJails.temporaryCellsAllowed(server)) {
            return false;
        }
        ServerLevel here = player.serverLevel();
        ServerLevel resolved = resolveLevel(server, jail.getJailDim());
        BlockPos near = resolved == here && jail.getJailAnchor() != null
                ? jail.getJailAnchor() : player.blockPosition();
        CellBuilder.Outcome outcome = HoldingCellService.provisionChecked(here, near, player.getUUID(),
                jail.getSentenceId());
        HoldingCell cell = outcome.cell();
        if (cell == null && !near.equals(player.blockPosition())) {
            outcome = HoldingCellService.provisionChecked(here, player.blockPosition(), player.getUUID(),
                    jail.getSentenceId());
            cell = outcome.cell();
        }
        if (cell == null) {
            return false;
        }
        cell.setLegacyBound(true);
        JailAnchor anchor = cell.toAnchor();
        JailState moved = jail.copy();
        moved.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), true);
        if (!teleportToAnchor(player, moved)) {
            HoldingCellService.dismantle(server, player.getUUID());
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), true);
        dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1,
                        jail.getJailAnchor(), jail.getJailDim()));
        CrimeNetwork.sendSelfStatus(player);
        player.sendSystemMessage(Component.translatable("mcacrime.jail.rehomed"));
        return true;
    }

    /** Re-establishes the lawful row after escape, preserving an existing custody identity. */
    public static boolean ensureJailCustody(ServerPlayer player, JailState jail) {
        MinecraftServer server = player.getServer();
        if (server == null || !jail.hasValidAnchor()) return false;
        var owner = dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1,
                jail.getJailAnchor(), jail.getJailDim());
        var custody = CrimeWorldData.get(server).getCustody(player.getUUID());
        if (custody != null) {
            return dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(), owner);
        }
        return dev.otectus.mcacrime.captivity.CustodyService.captureLawful(server, player, owner,
                jail.getJailAnchor(), jail.getJailDim()).ok();
    }

    /** Recapture resumes the existing term without granting another surrender discount. */
    public static boolean recapture(ServerPlayer player) {
        if (!ServerMutationGate.allows(player.getServer())) return false;
        JailState jail = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
        if (jail == null) return false;
        MinecraftServer server = player.getServer();
        if (!jail.isEscaped()) {
            // Preserve returning non-escaped prisoners (e.g. condemned return-to-cell) when outside bounds.
            if (jail.hasValidAnchor() && !JailConfine.isInsideJail(server, jail, player)) {
                boolean permanentAnchor = dev.otectus.mcacrime.facility.PermanentJails.isPermanentAnchor(
                        server, jail.getJailDim(), jail.getJailAnchor());
                if (!teleportToAnchor(player, jail)) {
                    return false;
                }
                if (permanentAnchor && !dev.otectus.mcacrime.facility.PermanentJails.onArrived(
                        server, player.getUUID(), jail.getSentenceId())) {
                    return dev.otectus.mcacrime.facility.PermanentJails.recapture(player, jail);
                }
                dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                        dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1,
                                jail.getJailAnchor(), jail.getJailDim()));
                dev.otectus.mcacrime.enforcement.ArrestStates.transition(
                        player, dev.otectus.mcacrime.enforcement.ArrestPhase.JAILED);
                CrimeNetwork.sendSelfStatus(player);
            }
            return true;
        }
        if (jail.isTemporaryCell()) {
            HoldingCell cell = HoldingCellService.existingFor(server, player.getUUID());
            if (cell == null || !cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim())) {
                // Only reuse a temporary cell if it is the exact cell assigned to this jail record.
                return false;
            }
        }
        boolean ok;
        if (dev.otectus.mcacrime.facility.PermanentJails.isPermanentAnchor(server, jail.getJailDim(),
                jail.getJailAnchor())) {
            // The cell was given up with the escape (0.8.0 review E4): take a free one again, the same or another.
            ok = dev.otectus.mcacrime.facility.PermanentJails.recapture(player, jail);
        } else {
            ok = teleportToAnchor(player, jail) && ensureJailCustody(player, jail);
            if (ok) {
                jail.setEscaped(false);
            }
        }
        if (!ok) {
            return false;
        }
        dev.otectus.mcacrime.engine.CrimeState.flushDeferredHeat(player);
        jail.setSentenceHeat(Math.max(jail.getSentenceHeat(), dev.otectus.mcacrime.engine.CrimeState.getHeat(player)));
        if (server != null && jail.getSentenceId() != null) {
            CrimeWorldData.get(server).bindSentence(player.getUUID(), jail.getSentenceId(),
                    server.overworld().getGameTime());
        }
        dev.otectus.mcacrime.enforcement.ArrestStates.transition(
                player, dev.otectus.mcacrime.enforcement.ArrestPhase.JAILED);
        CrimeNetwork.sendSelfStatus(player);
        return true;
    }

    // ------------------------------------------------------------------ teleport / confinement helpers

    /** Resolves the jail's dimension to a live {@link ServerLevel}, or null if it no longer exists. */
    @Nullable
    public static ServerLevel resolveLevel(@Nullable MinecraftServer server, @Nullable ResourceLocation dim) {
        if (server == null || dim == null) {
            return null;
        }
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, dim));
    }

    /**
     * Teleports the player to a safe spot at the jail anchor. Best-effort: returns false (caller tolerates)
     * if the dimension is gone or no safe footing can be found in a loaded region. Never teleports into
     * suffocation; never force-loads for an offline player (only the online player triggers a load by moving).
     */
    public static boolean teleportToAnchor(ServerPlayer player, JailState jail) {
        if (!jail.hasValidAnchor()) {
            return false;
        }
        ServerLevel level = resolveLevel(player.getServer(), jail.getJailDim());
        if (level == null) {
            return false;
        }
        BlockPos target;
        if (jail.isTemporaryCell()) {
            HoldingCell cell = HoldingCellService.existingFor(player.getServer(), player.getUUID());
            if (cell == null || !cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim())) {
                return false;
            }
            target = SafeCustodyDestination.resolveHoldingCellInterior(level, cell, player).orElse(null);
        } else {
            var permSlot = dev.otectus.mcacrime.facility.PermanentJails.slotForAnchor(
                    player.getServer(), jail.getJailDim(), jail.getJailAnchor());
            if (permSlot.isPresent()) {
                target = dev.otectus.mcacrime.facility.PermanentJails
                        .resolveSlotStand(level, permSlot.get().slot(), player).orElse(null);
            } else {
                target = SafeCustodyDestination.resolveRegionDestination(level, jail.getJailAnchor(),
                        Math.max(0, jail.getJailRadius()), jail.getJailAnchor(), player).orElse(null);
            }
        }
        if (target == null) {
            return false;
        }
        // The seven-argument overload returns whether the move happened; the six-argument one is void
        // and cannot report a refusal, which is why a failed teleport used to look like a success.
        return player.teleportTo(level, target.getX() + 0.5, target.getY(), target.getZ() + 0.5,
                java.util.Set.of(), player.getYRot(), player.getXRot());
    }

    /**
     * Finds a 2-high air gap with footing within {@code range} vertical blocks of the anchor; null if none.
     *
     * <p>Public because release has to use it too. A mod-built holding cell is demolished when the
     * sentence ends, and demolition restores the floor and roof courses to whatever was there before —
     * which, for a prisoner still standing inside, means solid blocks appearing where their head is.
     * The release path finds a stand outside the cell with this and moves them there first.
     */
    @Nullable
    public static BlockPos findSafeStand(ServerLevel level, BlockPos anchor, int range) {
        return SafeCustodyDestination.validate(level, anchor, range).orElse(null);
    }

    /** Whether one position is safe to put somebody in. Delegates to the shared rules. */
    public static boolean isSafeStand(ServerLevel level, BlockPos feet) {
        return SafeCustodyDestination.isSafeStand(level, feet);
    }
}
