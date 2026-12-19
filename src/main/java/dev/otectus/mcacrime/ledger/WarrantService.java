package dev.otectus.mcacrime.ledger;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.event.CrimeCommittedEvent;
import dev.otectus.mcacrime.api.event.WantedStatusChangedEvent;
import dev.otectus.mcacrime.api.event.WarrantChangedEvent;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.util.CrimeDebug;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Keeps one {@link Warrant} per offender in step with their Wanted state (0.5.1).
 *
 * <p>A bounty needs an identity for "the outstanding wanted state somebody is being paid to end", and
 * until this release nothing in the mod had one. Heat is a number that moves every tick; a {@link
 * CrimeRecord} is one offence out of many. Neither can answer "have I already been paid for this",
 * which is the only question that stops a bounty from becoming a respawn farm.
 *
 * <p>So the warrant is that identity, and its life is deliberately boring:
 *
 * <ul>
 *   <li>becoming Wanted opens one at revision 1;</li>
 *   <li>a crime that generates Heat while it is open bumps the revision, which is what makes a later
 *       claim legitimately new rather than a repeat;</li>
 *   <li>ceasing to be Wanted closes it — kept, not deleted, so an old claim key still resolves and
 *       cannot be recycled.</li>
 * </ul>
 *
 * <p>Those three decisions are pure functions ({@link #applyWanted}, {@link #applyCrime}) so the state
 * machine can be tested without a server; the subscribers below are the wiring that reads the world,
 * persists the answer, and tells everybody.
 */
@Mod.EventBusSubscriber(modid = McaCrime.MOD_ID)
public final class WarrantService {

    private WarrantService() {
    }

    // ------------------------------------------------------------------ pure state machine

    /**
     * The warrant an offender should have after their Wanted state flipped to {@code wanted}, or empty
     * when nothing changes.
     *
     * <p>Idempotent in both directions: becoming Wanted while already carrying an open warrant is not a
     * second warrant (revision bumps come from crimes, not from Heat crossing the line twice), and
     * ceasing to be Wanted with nothing open is not a close.
     *
     * @param warrantId the id to mint an opening warrant with; ignored when nothing opens
     */
    public static Optional<Warrant> applyWanted(@Nullable Warrant current, UUID offender, boolean wanted,
                                                UUID warrantId, @Nullable ResourceLocation topOffense,
                                                @Nullable UUID recordId, long now) {
        if (wanted) {
            if (current != null && current.open()) {
                return Optional.empty();
            }
            return Optional.of(Warrant.open(warrantId, offender, topOffense, recordId, now));
        }
        if (current == null || !current.open()) {
            return Optional.empty();
        }
        return Optional.of(current.closed(now));
    }

    /**
     * The warrant after one more offence, or empty when this crime does not touch it.
     *
     * <p>Heat is the qualifier. A crime the law never noticed generated no Heat and did not make the
     * offender any more wanted than they already were, so charging a fresh bounty for it would be
     * charging for bookkeeping. A crime committed with no open warrant is likewise not a revision: it
     * either opened one through {@link #applyWanted}, or it never reached the threshold at all.
     */
    public static Optional<Warrant> applyCrime(@Nullable Warrant current, long heatApplied,
                                               @Nullable UUID recordId, @Nullable ResourceLocation offense,
                                               long now) {
        if (current == null || !current.open() || heatApplied <= 0L) {
            return Optional.empty();
        }
        if (recordId != null && current.recordIds().contains(recordId)) {
            return Optional.empty();
        }
        return Optional.of(current.revised(recordId, offense, now));
    }

    /**
     * The offence a warrant should be named after: the heaviest thing the offender still has open.
     *
     * <p>Heat generated rather than Karma cost, because a warrant is the law's document and Heat is
     * what the law reacted to. Ties keep the newer record (or lexicographically first type if tied on tick).
     */
    @Nullable
    public static ResourceLocation topOffense(List<CrimeRecord> unresolved, @Nullable ResourceLocation fallback) {
        ResourceLocation best = null;
        long bestHeat = -1L;
        long bestTime = Long.MIN_VALUE;
        for (CrimeRecord record : unresolved) {
            if (record == null) {
                continue;
            }
            long heat = record.heatGenerated();
            long time = record.timeCommitted();
            boolean better = heat > bestHeat
                    || (heat == bestHeat && (time > bestTime
                    || (time == bestTime && (best == null || record.type().toString().compareTo(best.toString()) < 0))));
            if (better) {
                bestHeat = heat;
                bestTime = time;
                best = record.type();
            }
        }
        return best != null ? best : fallback;
    }

    // ------------------------------------------------------------------ queries

    /** This offender's warrant if it is currently open; empty for a closed or absent one. */
    public static Optional<Warrant> open(MinecraftServer server, UUID offender) {
        if (server == null || offender == null) {
            return Optional.empty();
        }
        Warrant warrant = CrimeWorldData.get(server).warrant(offender);
        return warrant != null && warrant.open() ? Optional.of(warrant) : Optional.empty();
    }

    // ------------------------------------------------------------------ subscribers

    @SubscribeEvent
    public static void onWantedChanged(WantedStatusChangedEvent event) {
        ServerPlayer offender = event.getPlayer();
        MinecraftServer server = offender == null ? null : offender.getServer();
        if (server == null) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        UUID id = offender.getUUID();
        Warrant current = data.warrant(id);
        long now = server.overworld().getGameTime();
        List<CrimeRecord> open = data.actionableFor(id);
        List<CrimeRecord> actionable = open.stream()
                .filter(r -> dev.otectus.mcacrime.config.LawOverrides.flag(r.type(), "warrant", true)).toList();
        if (event.isWanted() && !open.isEmpty() && actionable.isEmpty()) return;
        UUID openingRecord = event.isWanted() && !actionable.isEmpty() ? actionable.get(0).id() : null;
        Optional<Warrant> next = applyWanted(current, id, event.isWanted(), UUID.randomUUID(),
                topOffense(actionable, current == null ? null : current.topOffense()), openingRecord, now);
        if (next.isEmpty()) {
            return;
        }
        Warrant warrant = next.get();
        data.putWarrant(warrant);
        if (!warrant.open()) {
            // The repeat-offender bonus is priced off how many times the law has had to do this before,
            // so the count moves exactly once per warrant, on the way out.
            CrimeCapabilities.get(offender).ifPresent(PlayerCrimeData::incrementPriorWarrants);
        }
        CrimeDebug.crime("warrant {} for {} rev {}", warrant.open() ? "opened" : "closed", id, warrant.revision());
        MinecraftForge.EVENT_BUS.post(new WarrantChangedEvent(id, warrant,
                warrant.open() ? WarrantChangedEvent.Change.OPENED : WarrantChangedEvent.Change.CLOSED));
        if (warrant.open()) {
            dev.otectus.mcacrime.news.CrimeNewsService.onWarrantIssued(server, warrant, now);
        }
    }

    @SubscribeEvent
    public static void onCrimeCommitted(CrimeCommittedEvent event) {
        ServerPlayer offender = event.getPlayer();
        MinecraftServer server = offender == null ? null : offender.getServer();
        if (server == null) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        UUID id = offender.getUUID();
        Warrant current = data.warrant(id);
        long now = server.overworld().getGameTime();
        if (!dev.otectus.mcacrime.config.LawOverrides.flag(event.getCrimeType(), "warrant", true)) return;
        Optional<Warrant> next = applyCrime(current, event.getHeatApplied(), event.getRecordId(),
                topOffense(data.actionableFor(id).stream()
                        .filter(r -> dev.otectus.mcacrime.config.LawOverrides.flag(r.type(), "warrant", true)).toList(), event.getCrimeType()), now);
        if (next.isEmpty()) {
            return;
        }
        Warrant warrant = next.get();
        data.putWarrant(warrant);
        CrimeDebug.crime("warrant revised for {} to rev {} ({})", id, warrant.revision(), warrant.topOffense());
        MinecraftForge.EVENT_BUS.post(new WarrantChangedEvent(id, warrant, WarrantChangedEvent.Change.REVISED));
    }

    /**
     * Administratively closes an offender's open warrant without incrementing {@code priorWarrants}.
     * Used when charges are dismissed rather than extinguished by payment or sentence service.
     */
    public static boolean closeAdministratively(@Nullable MinecraftServer server, @Nullable UUID offender, long now) {
        if (server == null || offender == null
                || !dev.otectus.mcacrime.state.world.ServerMutationGate.allows(server)) {
            return false;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        Warrant current = data.warrant(offender);
        if (current == null || !current.open()) {
            return false;
        }
        Warrant closed = current.closed(now);
        data.putWarrant(closed);
        CrimeDebug.crime("warrant administratively closed for {} rev {}", offender, closed.revision());
        MinecraftForge.EVENT_BUS.post(new WarrantChangedEvent(offender, closed, WarrantChangedEvent.Change.CLOSED));
        return true;
    }
}
