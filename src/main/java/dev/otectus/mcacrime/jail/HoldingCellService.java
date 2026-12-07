package dev.otectus.mcacrime.jail;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The only writer of {@link HoldingCell}s: provisions one when an arrest has nowhere to go, and takes
 * it down again when the prisoner leaves.
 *
 * <p>Everything about a built cell is a liability until it is removed, so removal has more paths into
 * it than creation does. A cell comes down when the sentence ends, when the prisoner is released for
 * any other reason, when the record outlives its cap, and when a restart finds one whose prisoner is
 * no longer serving anything. The last two are the ones that matter: a player who is arrested and never
 * logs in again must not leave a cage standing in somebody's village for the rest of the save.
 */
public final class HoldingCellService {

    private static int occupancyCursor;

    private HoldingCellService() {
    }

    /** The cell currently standing for this prisoner, if any. */
    @Nullable
    /**
     * Whether a block at {@code pos} stands where this mod put one for a cell (0.7.7): a cell that is up
     * now, or what is left of one whose demolition is waiting for its chunk.
     *
     * <p>Such a block is never loot. The mod made it out of nothing for an arrest, so a prisoner digging
     * out of a {@code PHYSICAL} cell, or a rescuer digging in, must not walk away with reinforced stone
     * the server minted -- the same rule the cell's generated padlock has always followed.
     */
    public static boolean generatedBlockAt(@Nullable CrimeWorldData data, @Nullable ResourceLocation dim,
                                           @Nullable BlockPos pos) {
        if (data == null || dim == null || pos == null) {
            return false;
        }
        for (HoldingCell cell : data.holdingCells()) {
            if (dim.equals(cell.dim()) && cell.generated(pos)) {
                return true;
            }
        }
        for (HoldingCell remains : data.pendingCellRestorations()) {
            if (dim.equals(remains.dim()) && remains.generated(pos)) {
                return true;
            }
        }
        return false;
    }

    public static HoldingCell existingFor(MinecraftServer server, UUID prisoner) {
        return server == null ? null : CrimeWorldData.get(server).holdingCellFor(prisoner);
    }

    /**
     * Builds a cell for this prisoner near {@code near}, or null when the terrain, the config, or the
     * dimension says no. An existing cell is reused rather than duplicated.
     */
    @Nullable
    public static HoldingCell provision(ServerLevel level, BlockPos near, UUID prisoner, UUID sentenceId) {
        return provisionChecked(level, near, prisoner, sentenceId).cell();
    }

    /**
     * The same, keeping the reason when nothing was built.
     *
     * <p>Split out because "there is nowhere to hold you" is an answer somebody has to be told. A
     * settlement-aware refusal in particular is not a terrain problem and cannot be fixed by walking
     * somewhere else: the operator has to assign a jail or turn the exclusion off, and a bare null
     * never said so (§8.5).
     */
    public static CellBuilder.Outcome provisionChecked(ServerLevel level, BlockPos near, UUID prisoner,
                                                       UUID sentenceId) {
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null) {
            return new CellBuilder.Outcome(null, CellBuilder.Refusal.NO_REQUEST);
        }
        if (!McaCrimeConfig.COMMON.buildHoldingCell.get()) {
            return new CellBuilder.Outcome(null, CellBuilder.Refusal.DISABLED);
        }
        HoldingCell existing = existingFor(server, prisoner);
        if (existing != null) {
            return new CellBuilder.Outcome(existing, CellBuilder.Refusal.NONE);
        }
        if (!ServerMutationGate.allows(server)) {
            // a read-only store cannot record a cell, so nothing may be built into one
            return new CellBuilder.Outcome(null, CellBuilder.Refusal.DISABLED);
        }
        CellBuilder.Outcome outcome = CellBuilder.buildChecked(level, near, prisoner, sentenceId);
        HoldingCell built = outcome.cell();
        if (built == null) {
            return outcome;
        }
        if (!CrimeWorldData.get(server).putHoldingCell(built).stored()) {
            // The roster is full. A cage nothing points at can never be taken down, so it comes back
            // out immediately rather than becoming somebody's permanent garden feature.
            CellBuilder.demolish(level, built);
            return new CellBuilder.Outcome(null, CellBuilder.Refusal.ROSTER_FULL);
        }
        return outcome;
    }

    /**
     * Removes this prisoner's cell, restoring the terrain, and forgets the record.
     *
     * <p>Idempotent and safe to call for a prisoner who never had a built cell — an operator-assigned
     * jail has no record here and is never touched. Deliberately: the mod may only demolish what it
     * built.
     */
    public static void dismantle(MinecraftServer server, UUID prisoner) {
        if (server == null) {
            return;
        }
        dismantle(CrimeWorldData.get(server), prisoner, demolisher(server));
    }

    /** The live demolisher: resolve the cell's dimension, put the blocks back, report what is left. */
    private static CellDemolisher demolisher(MinecraftServer server) {
        return cell -> {
            ServerLevel level = JailService.resolveLevel(server, cell.dim());
            if (level == null) {
                // The dimension is gone, so the blocks are unreachable and always will be. That counts
                // as resolved rather than pending: retrying it every sweep for the rest of the save
                // would put an entry in the journal that nothing could ever clear.
                McaCrime.LOGGER.debug("MCA: Crime dropped a holding-cell record in a missing dimension {}",
                        cell.dim());
                return Set.of();
            }
            return CellBuilder.demolish(level, cell);
        };
    }

    /**
     * What actually puts the blocks back. The server overload resolves the cell's dimension and calls
     * {@link CellBuilder#demolish}; a test records which cell it was handed, which is the only way to
     * assert that a record is never dropped without its blocks being dealt with first.
     */
    @FunctionalInterface
    public interface CellDemolisher {
        /** @return the positions that still hold this cell's blocks; empty when it all came back */
        Set<BlockPos> demolish(HoldingCell cell);
    }

    /**
     * Demolishes first, and forgets the cell only when there is nothing of it left standing.
     *
     * <p>This used to run the other way round: remove the roster entry, then demolish, on the reasoning
     * that a failed demolition must not leave a record pointing at a cell nobody would return to. It
     * traded one leak for a worse one. Demolition genuinely fails whenever part of the cell sits in an
     * unloaded chunk -- the common case, because a prisoner released on login is nowhere near the cage
     * -- and dropping the record then left iron bars standing in a village with nothing anywhere that
     * knew they were this mod's to remove.
     *
     * <p>So the leftovers are written down instead. The cell moves to
     * {@code pendingCellRestorations} narrowed to the positions still standing, and the sweep finishes
     * the job when those chunks come back. The roster entry still goes, because the sentence it belonged
     * to is over either way.
     */
    public static void dismantle(CrimeWorldData data, UUID prisoner, CellDemolisher demolisher) {
        if (data == null || prisoner == null || demolisher == null) {
            return;
        }
        HoldingCell cell = data.removeHoldingCell(prisoner);
        if (cell == null) {
            // Nothing on the roster, but there may still be an unfinished restoration to try again.
            retryPending(data, prisoner, demolisher);
            return;
        }
        Set<BlockPos> unresolved = demolisher.demolish(cell);
        if (unresolved == null || unresolved.isEmpty()) {
            data.removePendingCellRestoration(prisoner);
            return;
        }
        data.putPendingCellRestoration(cell.retaining(unresolved));
    }

    /**
     * One more attempt at a restoration that did not finish.
     *
     * <p>The entry only clears when the retry reaches every remaining position, so a cell half of which
     * is still unloaded shrinks rather than being declared done.
     *
     * @return true when the last of it came back
     */
    public static boolean retryPending(CrimeWorldData data, UUID prisoner, CellDemolisher demolisher) {
        if (data == null || prisoner == null || demolisher == null) {
            return false;
        }
        HoldingCell remains = data.pendingCellRestoration(prisoner);
        if (remains == null) {
            return false;
        }
        Set<BlockPos> unresolved = demolisher.demolish(remains);
        if (unresolved == null || unresolved.isEmpty()) {
            data.removePendingCellRestoration(prisoner);
            return true;
        }
        data.putPendingCellRestoration(remains.retaining(unresolved));
        return false;
    }

    /**
     * Moves a player clear of their cell before it is dismantled, then dismantles it.
     *
     * <p>The order is the entire point. {@code JailService.release} does not move anybody, so removing
     * a cell around a prisoner who is still standing in it restores the floor and roof courses into the
     * space they occupy — which is to say, it suffocates them with their own release. The player is put
     * on solid ground outside the structure first; if no safe stand can be found, the cell is left
     * standing rather than dropped on them, and the expiry sweep will clear it later.
     */
    public static void releaseAndDismantle(MinecraftServer server, ServerPlayer player) {
        if (player != null) {
            releaseAndDismantle(server, player.getUUID());
        }
    }

    /**
     * The same, for any prisoner — a player or an arrested villager (0.5.1).
     *
     * <p>An NPC prisoner is moved with {@code teleportTo} in its own level rather than the player
     * overload's cross-dimension form, because a villager in a cell is by construction in the cell's
     * dimension. A prisoner that is not loaded at all is not moved and the cell still comes down:
     * there is nobody standing in it to suffocate.
     */
    public static void releaseAndDismantle(MinecraftServer server, UUID prisoner) {
        if (server == null || prisoner == null) {
            return;
        }
        HoldingCell cell = CrimeWorldData.get(server).holdingCellFor(prisoner);
        if (cell == null) {
            return;
        }
        ServerLevel level = JailService.resolveLevel(server, cell.dim());
        if (level != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(prisoner);
            Entity npc = player == null ? level.getEntity(prisoner) : null;
            Entity inside = player != null ? player : npc;
            boolean occupant = inside != null && JailRegion.contains(cell.anchor(), cell.radius(), cell.dim(),
                    inside.blockPosition(), inside.level().dimension().location());
            // Outside the door, not an arbitrary side: a prisoner let out of a cell walks out of it. When
            // that spot is unusable the search widens (0.7.7) rather than giving up: a prisoner the law
            // has released must never be left standing in a cell that will not come down.
            Exit exit = occupant ? exitFor(server, level, cell, player != null) : null;
            if (occupant && exit == null) {
                // Nowhere safe anywhere -- not beside the cell, not at the world's spawn. The cell stays up
                // rather than burying them, the prisoner is told, and the sweep and /crime repair retry.
                McaCrime.LOGGER.error("MCA: Crime found nowhere safe to let {} out of the holding cell at {} in {}; "
                        + "the cell is left standing until a safe exit exists (/crime repair retries)",
                        prisoner, cell.anchor(), cell.dim());
                if (player != null) {
                    player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                            "mcacrime.jail.release_blocked"));
                }
                return;
            }
            if (exit != null) {
                for (net.minecraft.world.entity.LivingEntity bystander : level.getEntitiesOfClass(
                        net.minecraft.world.entity.LivingEntity.class, cell.outerBounds(),
                        e -> e != inside && e.isAlive() && !e.isSpectator()
                                && cell.outerBounds().intersects(e.getBoundingBox()))) {
                    if (bystander instanceof ServerPlayer bystanderPlayer) {
                        bystanderPlayer.teleportTo(exit.level(), exit.pos().getX() + 0.5, exit.pos().getY(),
                                exit.pos().getZ() + 0.5, bystanderPlayer.getYRot(), bystanderPlayer.getXRot());
                    } else if (exit.level() == level) {
                        bystander.teleportTo(exit.pos().getX() + 0.5, exit.pos().getY(), exit.pos().getZ() + 0.5);
                    }
                }
                if (player != null) {
                    player.teleportTo(exit.level(), exit.pos().getX() + 0.5, exit.pos().getY(), exit.pos().getZ() + 0.5,
                            player.getYRot(), player.getXRot());
                } else if (npc != null && exit.level() == level) {
                    npc.teleportTo(exit.pos().getX() + 0.5, exit.pos().getY(), exit.pos().getZ() + 0.5);
                }
            }
            // Nobody inside means nobody to move: the cell comes down where it stands.
        }
        dismantle(server, prisoner);
    }

    /** Where a released prisoner is put, in which level. */
    public record Exit(ServerLevel level, BlockPos pos) {
    }

    /** How far, in blocks, the search for a way out of a cell reaches around its door side. */
    static final int EXIT_RING_RADIUS = 6;

    /**
     * The way out of a cell, widest-last (0.7.7): the door-side stand; then a ring around the cell, so a
     * wall, a tree or a building against the door is walked around rather than given up on; then, for a
     * player, the overworld's spawn, which is always loaded and is where the game itself puts somebody it
     * has nowhere better for. Every candidate is loaded, inside the world and checked for footing and
     * headroom by the same rule as a cell's own anchor; an unloaded or unsafe place is never used.
     */
    @javax.annotation.Nullable
    public static Exit exitFor(MinecraftServer server, ServerLevel level, HoldingCell cell, boolean player) {
        BlockPos door = SafeCustodyDestination.validate(level, cell.outsideStand(), 8).orElse(null);
        if (door != null) {
            return new Exit(level, door);
        }
        BlockPos anchor = cell.anchor();
        int clear = cell.radius() + 2;
        for (int r = clear; r <= clear + EXIT_RING_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue; // only the ring at this distance: the cell's own footprint is never a way out
                    }
                    BlockPos found = SafeCustodyDestination.validate(level, anchor.offset(dx, 0, dz), 4).orElse(null);
                    if (found != null) {
                        return new Exit(level, found);
                    }
                }
            }
        }
        if (player) {
            ServerLevel overworld = server.overworld();
            BlockPos spawn = SafeCustodyDestination.validate(overworld, overworld.getSharedSpawnPos(), 16).orElse(null);
            if (spawn != null) {
                return new Exit(overworld, spawn);
            }
        }
        return null;
    }

    /**
     * Takes down cells nobody is serving in any more.
     *
     * <p>Two reasons a cell qualifies: it has outlived {@code holdingCellLifetimeTicks}, or its
     * prisoner is online, not jailed, and not in custody on the way there — which means the sentence
     * ended by a path that did not reach the release hook. The lifetime cap is the one that makes a
     * permanent logout safe: it fires whether or not the prisoner ever returns.
     *
     * <p>Called on the enforcement scan, which is already throttled; bounded to a few records per pass
     * so a server with a large roster never spends a tick on this.
     */
    public static void sweep(MinecraftServer server) {
        if (server == null || !ServerMutationGate.allows(server)) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        List<HoldingCell> cells = data.holdingCells();
        if (cells.isEmpty()) {
            retrySweep(server, data);
            return;
        }
        // Repair old cells too. A rotating budget ensures larger rosters do not starve later cells.
        for (int i = 0; i < Math.min(4, cells.size()); i++) {
            HoldingCell cell = cells.get(Math.floorMod(occupancyCursor++, cells.size()));
            ServerLevel level = JailService.resolveLevel(server, cell.dim());
            if (level != null && level.isLoaded(cell.anchor())) CellOccupants.freeBystanders(level, cell);
        }
        long now = server.overworld().getGameTime();
        long lifetime = McaCrimeConfig.COMMON.holdingCellLifetimeTicks.get();
        int budget = 4;
        for (HoldingCell cell : cells) {
            if (budget <= 0) {
                return;
            }
            if (cell.expired(now, lifetime)) {
                // The cap is the guard against the one leak this subsystem can have: a player arrested and
                // never seen again. It no longer fires regardless of who is where (0.8.0 review R07): a cell
                // serving a live sentence is never taken down by age, and an away prisoner's is kept for a
                // retention window, then resolved administratively before the blocks come down.
                CellExpiry.Decision decision = CellExpiry.decide(occupancy(server, data, cell),
                        now - cell.createdGameTime(), lifetime,
                        McaCrimeConfig.COMMON.holdingCellOfflineRetentionTicks.get());
                switch (decision) {
                    case KEEP, RETAIN_ACTIVE, RETAIN_AWAY -> {
                        continue;
                    }
                    case RECLAIM_AWAY -> {
                        reclaimAway(server, data, cell);
                        budget--;
                        continue;
                    }
                    case DISMANTLE -> {
                        // Occupancy, not presence, decides how it comes down. Dismantling an occupied cell
                        // restores the floor and roof courses into the space the prisoner is standing in,
                        // which is how a sweep came to suffocate the person it was tidying up after. The
                        // release path moves whoever is in there before a single block goes back.
                        if (occupied(server, cell)) {
                            releaseAndDismantle(server, cell.prisoner());
                        } else {
                            dismantle(server, cell.prisoner());
                        }
                        budget--;
                        continue;
                    }
                }
            }
            if (stillNeeded(server, data, cell)) {
                continue;
            }
            ServerPlayer prisoner = server.getPlayerList().getPlayer(cell.prisoner());
            if (prisoner != null) {
                releaseAndDismantle(server, prisoner);
                budget--;
            } else if (!dev.otectus.mcacrime.util.PlayerIdentity.isKnownPlayer(server, cell.prisoner())) {
                // A villager serving nothing (0.9.3): moved out if it is still standing in there, then the cage comes
                // down. Before, an NPC prisoner who died or was let out left its cage up for the 72-day lifetime.
                releaseAndDismantle(server, cell.prisoner());
                budget--;
            }
        }
        retrySweep(server, data);
    }

    /**
     * Finishes restorations that could not complete when the cell came down.
     *
     * <p>Only attempted where the anchor is already loaded, so the sweep never forces a chunk in to put
     * a block back. A cage nobody is standing near is nobody's problem this tick, and it will still be
     * there the next time somebody walks past it.
     */
    private static void retrySweep(MinecraftServer server, CrimeWorldData data) {
        List<HoldingCell> pending = data.pendingCellRestorations();
        if (pending.isEmpty()) {
            return;
        }
        int budget = 4;
        for (HoldingCell remains : pending) {
            if (budget <= 0) {
                return;
            }
            ServerLevel level = JailService.resolveLevel(server, remains.dim());
            if (level == null || !level.isLoaded(remains.anchor())) {
                continue;
            }
            retryPending(data, remains.prisoner(), demolisher(server));
            budget--;
        }
    }

    /**
     * Who an expired cell is serving (0.8.0 review R07): an online prisoner serving its sentence (not
     * escaped), a prisoner in lawful custody on the way to it, or a loaded villager held in it are ACTIVE;
     * an offline player, or an unloaded villager whose custody still stands, is AWAY; anybody else is NONE.
     */
    static CellExpiry.Occupancy occupancy(MinecraftServer server, CrimeWorldData data, HoldingCell cell) {
        ServerPlayer prisoner = server.getPlayerList().getPlayer(cell.prisoner());
        if (prisoner != null) {
            JailState jail = dev.otectus.mcacrime.state.CrimeCapabilities.get(prisoner)
                    .map(dev.otectus.mcacrime.state.PlayerCrimeData::getJail).orElse(null);
            if (jail != null) {
                return !jail.isEscaped() && matchesSentence(cell, prisoner) ? CellExpiry.Occupancy.ACTIVE
                        : CellExpiry.Occupancy.NONE;
            }
            CustodyRecord custody = data.getCustody(cell.prisoner());
            return custody != null && custody.isLawful() ? CellExpiry.Occupancy.ACTIVE : CellExpiry.Occupancy.NONE;
        }
        CustodyRecord custody = data.getCustody(cell.prisoner());
        ServerLevel level = JailService.resolveLevel(server, cell.dim());
        boolean loaded = level != null && level.getEntity(cell.prisoner()) != null;
        if (custody != null && custody.isLawful()) {
            return loaded ? CellExpiry.Occupancy.ACTIVE : CellExpiry.Occupancy.AWAY;
        }
        if (loaded) {
            return CellExpiry.Occupancy.NONE; // a loaded villager with no custody is serving nothing
        }
        // An offline player's sentence cannot be read from here; a cell that names one may still be live.
        return cell.sentenceId() != null && custody == null ? CellExpiry.Occupancy.AWAY : CellExpiry.Occupancy.NONE;
    }

    /**
     * Resolves an away prisoner's expired cell after its retention window (0.8.0 review R07).
     *
     * <p>A villager's custody is ended administratively: its cases are left open, it is not marked escaped,
     * and it is free when it next loads. A player's sentence cannot be touched while they are offline, so the
     * cell simply comes down; at their next login {@link JailRecovery} finds the sentence without its cell and
     * rehomes it or releases them with every case still open. Nobody is ever charged with an escape the
     * server caused.
     */
    private static void reclaimAway(MinecraftServer server, CrimeWorldData data, HoldingCell cell) {
        UUID prisoner = cell.prisoner();
        CustodyRecord custody = data.getCustody(prisoner);
        if (custody != null && custody.isLawful() && server.getPlayerList().getPlayer(prisoner) == null) {
            if (custody.getSentenceId() != null) {
                dev.otectus.mcacrime.ledger.SentenceAssignmentService.cancel(data, prisoner, custody.getSentenceId());
            }
            dev.otectus.mcacrime.captivity.CustodyService.release(server, prisoner,
                    dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            dev.otectus.mcacrime.captivity.CustodyCareService.forget(prisoner);
            dev.otectus.mcacrime.facility.CrimeFacilityService.releaseFor(server, prisoner);
        }
        McaCrime.LOGGER.info("MCA: Crime reclaimed the expired holding cell at {} in {} after its retention window; "
                + "{} was away, so the sentence is resolved administratively with its cases left open", cell.anchor(),
                cell.dim(), prisoner);
        dismantle(server, prisoner);
    }

    /** Whether somebody is actually serving this cell's sentence inside it. */
    private static boolean occupied(MinecraftServer server, HoldingCell cell) {
        ServerPlayer prisoner = server.getPlayerList().getPlayer(cell.prisoner());
        UUID serving = prisoner == null || !JailService.isJailed(prisoner) ? null
                : dev.otectus.mcacrime.state.CrimeCapabilities.get(prisoner)
                        .map(dev.otectus.mcacrime.state.PlayerCrimeData::getJail)
                        .map(JailState::getSentenceId)
                        .orElse(null);
        return occupied(CrimeWorldData.get(server), cell, serving);
    }

    /**
     * The occupancy rule itself, over nothing but the store and an id.
     *
     * <p>Split out from the sweep because this is the decision that matters and the sweep is only the
     * thing that acts on it: an occupied cell has to be released before it is taken apart, or the
     * restoration puts the floor and roof courses back through whoever is standing between them.
     *
     * @param activeSentenceId the sentence the prisoner is currently serving, or null for a prisoner
     *                         who is offline or not jailed at all
     */
    public static boolean occupied(CrimeWorldData data, HoldingCell cell,
                                   @Nullable UUID activeSentenceId) {
        if (cell == null) {
            return false;
        }
        if (activeSentenceId != null) {
            // A null id on the cell is a pre-0.4.0 record, which is given the benefit of the doubt:
            // being wrong here means an unnecessary release, and being wrong the other way suffocates
            // somebody.
            return cell.sentenceId() == null || cell.sentenceId().equals(activeSentenceId);
        }
        // An offline or NPC prisoner has no sentence to read. A live custody record against a cell that
        // names a sentence is what says somebody is still in there.
        return cell.sentenceId() != null && data != null && data.getCustody(cell.prisoner()) != null;
    }

    /**
     * Whether a cell still has a job.
     *
     * <p>Two states count, and missing the second one would be a visible bug: a prisoner actually
     * serving a sentence, and a prisoner in lawful custody who has not arrived yet. The cell is built
     * at the start of an arrest and the sentence only begins when the escort reaches it, so between
     * those two moments the prisoner is online and not jailed — which, without this, is exactly the
     * shape of a cell nobody needs, and the sweep would demolish the destination while the guard was
     * still walking towards it.
     *
     * <p>An offline prisoner is left alone entirely. Their sentence is paused with them, and the
     * lifetime cap above is what stops that from becoming permanent.
     */
    private static boolean stillNeeded(MinecraftServer server, CrimeWorldData data, HoldingCell cell) {
        ServerPlayer prisoner = server.getPlayerList().getPlayer(cell.prisoner());
        if (prisoner == null) {
            // A villager's sentence lives in its custody record; an offline player's cannot be read from here.
            CustodyRecord custody = data.getCustody(cell.prisoner());
            return custody != null && custody.isLawful()
                    || dev.otectus.mcacrime.util.PlayerIdentity.isKnownPlayer(server, cell.prisoner());
        }
        if (JailService.isJailed(prisoner)) {
            JailState jail = dev.otectus.mcacrime.state.CrimeCapabilities.get(prisoner)
                    .map(dev.otectus.mcacrime.state.PlayerCrimeData::getJail)
                    .orElse(null);
            if (jail != null && !jail.isEscaped()) {
                return matchesSentence(cell, prisoner)
                        && cell.matchesAnchor(jail.getJailAnchor(), jail.getJailDim());
            }
            var arrest = dev.otectus.mcacrime.enforcement.ArrestStates.of(prisoner);
            return arrest != null
                    && dev.otectus.mcacrime.enforcement.ArrestPhases.isRestrained(arrest.getPhase())
                    && cell.toAnchor().equals(arrest.anchor());
        }
        CustodyRecord custody = data.getCustody(cell.prisoner());
        return custody != null && custody.isLawful();
    }

    /** Whether this cell belongs to the sentence the prisoner is actually serving. */
    private static boolean matchesSentence(HoldingCell cell, ServerPlayer prisoner) {
        if (cell.sentenceId() == null) {
            return true;
        }
        JailState jail = dev.otectus.mcacrime.state.CrimeCapabilities.get(prisoner)
                .map(dev.otectus.mcacrime.state.PlayerCrimeData::getJail)
                .orElse(null);
        return jail == null || jail.getSentenceId() == null
                || cell.sentenceId().equals(jail.getSentenceId());
    }
}
