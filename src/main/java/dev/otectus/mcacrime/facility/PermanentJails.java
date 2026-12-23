package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.BunkBlock;
import dev.otectus.mcacrime.block.CellDoorBlock;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

/**
 * Permanent village jails (0.8.0 review E): where a sentence is served when a village has a jail of its own.
 *
 * <h2>Lifecycle</h2>
 * A jail is registered once (a player-built jail by an operator, an MCA prison building adopted, or one commissioned
 * by {@link JailCommissioning}) and stays. Each cell slot is reserved for one prisoner on the way, occupied on
 * arrival and released on release, escape, death or recovery; the building is untouched by all of it. A
 * reservation that is never consumed lapses with its lease.
 *
 * <h2>Choosing a cell</h2>
 * Only a jail serving the arrest's own village, in the same dimension, is a candidate; with no village there, a jail
 * within the configured assigned-jail distance. Among them a valid, loaded, free slot, nearest first. Never a
 * distant foreign village's jail because it happens to be the first row.
 *
 * <h2>Access</h2>
 * Each commissioned cell door carries a lock that belongs to the village, not to any player: closed and locked while
 * a prisoner is inside, unlocked and opened on release so the way out is real. Guards and on-duty officers working
 * a task reach it through their own authority checks; nobody is given a master key.
 */
public final class PermanentJails {

    /** How long an unconsumed reservation holds a slot: the escort timeout, at least. */
    static final long MIN_LEASE_TICKS = 6000L;

    private PermanentJails() {
    }

    /** The persisted half, or null without a server. */
    @Nullable
    static PermanentJailStore store(@Nullable MinecraftServer server) {
        return server == null ? null : CrimeWorldData.get(server).store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
    }

    /** The provisioning policy in force. */
    public static JailProvisioning policy(MinecraftServer server) {
        PermanentJailStore store = store(server);
        return store == null ? JailProvisioning.LEGACY_TEMPORARY : store.policy();
    }

    /** Whether arrest-time temporary cells may still be built under the policy in force. */
    public static boolean temporaryCellsAllowed(MinecraftServer server) {
        return switch (policy(server)) {
            case LEGACY_TEMPORARY -> true;
            case PREFER_PERMANENT -> emergencyFallback();
            case PERMANENT_ONLY -> false;
        };
    }

    static boolean emergencyFallback() {
        try {
            return McaCrimeConfig.COMMON.emergencyTemporaryFallback.get()
                    && McaCrimeConfig.COMMON.buildHoldingCell.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    /** The village key permanent jails and provisioning markers use: dimension plus MCA village id. */
    public static String villageKey(ResourceLocation dimension, int villageId) {
        return dimension + "/" + villageId;
    }

    // --- choosing and reserving a cell ------------------------------------------------------------------------

    /** A reserved cell: the jail, its slot, and the anchor the escort walks to. */
    public record Reserved(PermanentJail jail, PermanentJail.Slot slot, JailAnchor anchor) {
    }

    private static final TagKey<Block> CELL_BEDS = TagKey.create(Registries.BLOCK, McaCrime.id("cell_beds"));
    private static final TagKey<Block> CELL_BUNKS = TagKey.create(Registries.BLOCK, McaCrime.id("cell_bunks"));
    private static final TagKey<Block> MCA_BARS = TagKey.create(Registries.BLOCK,
            java.util.Objects.requireNonNull(ResourceLocation.tryParse("mca:iron_bars")));

    static boolean sleepingBlock(BlockState state) {
        return state.getBlock() instanceof BedBlock || state.getBlock() instanceof BunkBlock
                || (state.is(CELL_BEDS) || state.is(CELL_BUNKS))
                && state.hasProperty(BunkBlock.PART) && state.hasProperty(BunkBlock.FACING);
    }

    public static final TagKey<Block> MCA_IRON_DOORS =
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("mca", "iron_doors"));

    public static boolean isPrisonDoor(@Nullable BlockState state) {
        if (state == null) {
            return false;
        }
        return state.getBlock() instanceof CellDoorBlock
                || (state.getBlock() instanceof DoorBlock && state.is(MCA_IRON_DOORS));
    }

    /**
     * Reserves a free cell for {@code prisoner} in the jurisdiction of {@code from}, or empty. Never under the
     * legacy policy. Atomic: two simultaneous arrests cannot reserve one slot.
     */
    public static Optional<Reserved> reserve(ServerLevel level, UUID prisoner, @Nullable UUID sentenceId, BlockPos from) {
        return reserve(level, prisoner, sentenceId, from, true);
    }

    /** Reserves only a cell whose chunk is currently loaded (never cycling through unloaded fallback loops). */
    public static Optional<Reserved> reserveLoaded(ServerLevel level, UUID prisoner, @Nullable UUID sentenceId,
                                                   BlockPos from) {
        return reserve(level, prisoner, sentenceId, from, false);
    }

    private static Optional<Reserved> reserve(ServerLevel level, UUID prisoner, @Nullable UUID sentenceId,
                                              BlockPos from, boolean allowUnloaded) {
        MinecraftServer server = level.getServer();
        PermanentJailStore store = store(server);
        if (store == null || store.policy() == JailProvisioning.LEGACY_TEMPORARY || !ServerMutationGate.allows(server)) {
            return Optional.empty();
        }
        long now = level.getGameTime();
        store.prune(now);
        Optional<CellOccupancy> held = store.forPrisoner(prisoner, now);
        if (held.isPresent()) {
            if (held.get().sentenceId() != null && sentenceId != null
                    && !held.get().sentenceId().equals(sentenceId)) return Optional.empty();
            PermanentJail jail = store.jail(held.get().jailId());
            PermanentJail.Slot slot = jail == null ? null : jail.slot(held.get().slot());
            boolean dimOk = jail != null && jail.dimension().equals(level.dimension().location());
            boolean activeOk = jail != null && jail.active() && !jail.intakeDeferred() && slot != null && slot.valid();
            boolean loadedOk = activeOk && dimOk && level.isLoaded(slot.stand())
                    && (slot.door() == null || level.isLoaded(slot.door()));
            boolean blockOk = !loadedOk || ((held.get().occupied() || bedReady(level, slot))
                    && isSlotDoorHealthy(level, slot)
                    && isSlotStandHealthy(level, slot)
                    && (held.get().occupied() || isSlotRouteHealthy(level, jail, slot)));
            if (activeOk && dimOk && (allowUnloaded || loadedOk) && blockOk) {
                return Optional.of(new Reserved(jail, slot, anchorOf(jail, slot)));
            }
            if (store.transfer(prisoner) != null) return Optional.empty();
            store.release(prisoner);
        }
        for (Candidate candidate : candidates(level, store, from, now, allowUnloaded)) {
            CellOccupancy row = new CellOccupancy(candidate.jail().id(), candidate.slot().index(), prisoner, sentenceId,
                    false, now, now + lease());
            if (store.claim(row, now)) {
                return Optional.of(new Reserved(candidate.jail(), candidate.slot(), anchorOf(candidate.jail(),
                        candidate.slot())));
            }
        }
        return Optional.empty();
    }

    /** An anchor in a registered site cannot create a second booking outside the slot ledger. */
    public static boolean blocksFallback(MinecraftServer server, ResourceLocation dim, BlockPos pos) {
        var store = store(server);
        if (store == null) return true;
        if (store.policy() == JailProvisioning.PERMANENT_ONLY || store.excluded(dim, pos, pos, false)) return true;
        for (var jail : store.jailsIn(dim)) {
            if (!jail.contains(dim, pos)) continue;
            if (!store.admitting(jail) || store.policy() != JailProvisioning.LEGACY_TEMPORARY
                    || store.referenced(jail.id())) return true;
        }
        return false;
    }

    public static boolean hasCustodyAt(MinecraftServer server, PermanentJail jail) {
        return PrisonRecords.of(server).bails().stream().anyMatch(b -> !b.closed()
                && b.stage() != PrisonBail.Stage.REFUND_DUE && b.jail().equals(jail.id()))
                || !JailDeletion.onlineClear(server, jail) || CrimeWorldData.get(server).custodyRecords().stream().anyMatch(record ->
                record.getHoldPos() != null && jail.contains(record.getHoldDim(), record.getHoldPos()))
                || !JailDeletion.offlineClear(server, jail);
    }

    /** Called only after the lifecycle transition commits. Do not load absent residents or release unrelated jobs. */
    public static void retired(MinecraftServer server, PermanentJail jail, PermanentJailStore.Retirement why) {
        PrisonKeys.revoke(server, jail.id());
        var level = JailService.resolveLevel(server, jail.dimension());
        var records = PrisonRecords.of(server);
        for (var staff : records.staff(jail.id())) {
            if (level != null) PrisonStaffing.dismiss(null, level, jail, staff.resident(), "staff_retired");
            else records.dismiss(jail.id(), staff.resident());
        }
        records.log(jail.id(), new PrisonRecords.Entry(why.tick(), why.actor(), why.actorName(), "retired", why.reason()));
        if (level != null) restoreHomes(level, jail);
        PrisonEvents.onJailChanged(server, jail.id());
    }

    /** Same ordering as a fresh reservation, without pruning or claiming a slot. Read-only: no mutation gate. */
    public static Optional<Reserved> preview(ServerLevel level, BlockPos from) {
        PermanentJailStore store = store(level.getServer());
        if (store == null || store.policy() == JailProvisioning.LEGACY_TEMPORARY) return Optional.empty();
        return candidates(level, store, from, level.getGameTime()).stream().findFirst()
                .map(c -> new Reserved(c.jail(), c.slot(), anchorOf(c.jail(), c.slot())));
    }

    record Candidate(PermanentJail jail, PermanentJail.Slot slot, double distance, boolean loaded) {
    }

    static List<Candidate> candidates(ServerLevel level, PermanentJailStore store, BlockPos from, long now) {
        return candidates(level, store, from, now, true);
    }

    /** Free, valid slots of jails serving {@code from}'s jurisdiction, loaded first and nearest first. */
    static List<Candidate> candidates(ServerLevel level, PermanentJailStore store, BlockPos from, long now,
                                      boolean allowUnloaded) {
        ResourceLocation dimension = level.dimension().location();
        SettlementRecord resolvedSettlement = SettlementIdentityResolver.resolveForPosition(level, store, from).orElse(null);
        OptionalInt village = McaHandles.villageAt(level, from);
        if (village.isEmpty()) {
            village = McaHandles.nearestVillageId(level, from, 64);
        }
        double ceiling = assignedMaxDistance();
        List<Candidate> out = new ArrayList<>();
        for (PermanentJail jail : PrisonDirectory.permanent(store, dimension,
                PermanentJailStore.View.CURRENT, store::admitting)) {
            boolean settlementMatch = resolvedSettlement != null && !jail.settlementId().isEmpty()
                    && resolvedSettlement.id().equals(jail.settlementId());
            boolean villageMatch = village.isPresent() && jail.villageId() >= 0 && jail.villageId() == village.getAsInt();
            boolean proximityMatch = (resolvedSettlement == null && village.isEmpty() || jail.villageId() < 0 && jail.settlementId().isEmpty())
                    && (ceiling <= 0.0D || jail.entrance().distSqr(from) <= ceiling * ceiling);
            if (!settlementMatch && !villageMatch && !proximityMatch) {
                continue;
            }
            for (PermanentJail.Slot slot : jail.slots()) {
                if (slot.disabled() || !slot.valid() || store.incoming(jail.id(), slot.index())
                        || store.at(jail.id(), slot.index(), now) != null) {
                    continue;
                }
                boolean loaded = level.isLoaded(slot.stand()) && (slot.door() == null || level.isLoaded(slot.door()));
                if (!allowUnloaded && !loaded) {
                    continue;
                }
                if (loaded) {
                    if (!bedReady(level, slot) || !isSlotDoorHealthy(level, slot)
                            || !isSlotStandHealthy(level, slot) || !isSlotRouteHealthy(level, jail, slot)) {
                        continue;
                    }
                }
                out.add(new Candidate(jail, slot, slot.stand().distSqr(from), loaded));
            }
        }
        out.sort(Comparator.comparing((Candidate c) -> store.priority(c.jail().id()))
                .thenComparing(c -> !c.loaded()).thenComparingDouble(Candidate::distance)
                .thenComparing(c -> c.jail().id()).thenComparingInt(c -> c.slot().index()));
        return out;
    }

    // A missing bed blocks a new booking without displacing the current inmate.
    public static boolean bedReady(ServerLevel level, PermanentJail.Slot slot) {
        return slot.bed() == null || bedHead(level, slot.bed()) != null;
    }

    @Nullable
    static BlockPos bedHead(ServerLevel level, BlockPos foot) {
        if (!level.isLoaded(foot)) return null;
        var state = level.getBlockState(foot);
        if (!sleepingBlock(state) || state.getValue(BunkBlock.PART) != BedPart.FOOT
                || state.getCollisionShape(level, foot).isEmpty()) return null;
        var facing = state.getValue(BunkBlock.FACING);
        var head = foot.relative(facing);
        if (!level.isLoaded(head)) return null;
        var other = level.getBlockState(head);
        return other.is(state.getBlock()) && !other.getCollisionShape(level, head).isEmpty()
                && other.getValue(BunkBlock.PART) == BedPart.HEAD
                && other.getValue(BunkBlock.FACING) == facing ? head : null;
    }

    public static boolean isSlotDoorHealthy(ServerLevel level, PermanentJail.Slot slot) {
        if (slot.door() == null) return true;
        if (!completeDoor(level, slot.door())) return false;
        var target = LockTargetNormalizer.forBlock(level, level.dimension().location(), slot.door());
        var lock = LockService.at(CrimeWorldData.get(level.getServer()), target).orElse(null);
        return (lock == null || lock.owner() == null) && unclaimedByCompanion(level, target);
    }

    private static boolean unclaimedByCompanion(ServerLevel level, LockTarget target) {
        return dev.otectus.mcacrime.compat.LocksReforgedBridge.ownership(level, target).state()
                == dev.otectus.mcacrime.compat.LocksReforgedBridge.ForeignOwnership.NOT_OWNED;
    }

    static boolean completeDoor(ServerLevel level, BlockPos lower) {
        if (!level.isLoaded(lower)) return false;
        var base = level.getBlockState(lower);
        if (!isPrisonDoor(base) || base.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) return false;
        var top = level.getBlockState(lower.above());
        return top.is(base.getBlock()) && top.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                && top.getValue(DoorBlock.FACING) == base.getValue(DoorBlock.FACING)
                && top.getValue(DoorBlock.HINGE) == base.getValue(DoorBlock.HINGE);
    }

    /**
     * Whether a permanent cell slot has structurally safe footing inside its interior, ignoring
     * whether the prisoner is currently standing inside it.
     */
    public static boolean isSlotStandHealthy(ServerLevel level, PermanentJail.Slot slot) {
        if (level == null || slot == null) {
            return false;
        }
        if (slot.hasBounds()) {
            return SafeCustodyDestination.hasStructurallySafeStandInBox(
                    level, slot.min(), slot.max(), slot.stand());
        }
        return SafeCustodyDestination.validateStructural(level, slot.stand(), 1).isPresent();
    }

    /**
     * Conservative operational-building membership check (§2.7). Excludes the public release landing on both new
     * commissioned jails (where {@code entrance} is already outside {@code min..max}) and legacy pre-1.0.1
     * commissioned saves whose {@code min..max} included the front exterior approach tile outside all cell shells.
     */
    public static boolean isInsideOperationalPrison(PermanentJail jail, BlockPos pos) {
        return jail != null && jail.isInsideOperationalPrison(pos);
    }

    /**
     * Verifies that a cell's door remains reachable via a walkable 3D corridor/staircase route from the prison's
     * public entrance when the building's chunks are loaded. Breaking an interior stair marks cut-off upper cells
     * damaged while keeping reachable lower cells operational (§2.8).
     */
    public static boolean isSlotRouteHealthy(ServerLevel level, PermanentJail jail, PermanentJail.Slot slot) {
        if (level == null || jail == null || slot == null || slot.door() == null) {
            return true;
        }
        if (!level.hasChunksAt(jail.min(), jail.max()) || !level.isLoaded(jail.entrance())) {
            return true; // Unloaded wing: unknown, never marked broken
        }
        PermanentJail.Slot checked = slot;
        if (!slot.hasBounds()) {
            checked = inferLegacySlotBounds(level, jail, slot).orElse(slot);
        }
        CellSurvey.Egress egress = CellSurvey.egress(level, jail.min(), jail.max(),
                List.of(checked), jail.entrance(), true);
        if (egress.reachable().contains(checked.index()) && egress.exit() != null) {
            return true;
        }
        // Fallback when jail.entrance() was obstructed by a bystander entity: check structural reachability to any exit
        CellSurvey.Egress anyExit = CellSurvey.egress(level, jail.min(), jail.max(),
                List.of(checked), null, true);
        return anyExit.reachable().contains(checked.index()) && anyExit.exit() != null;
    }

    /** Resolves a safe arrival/confinement spot strictly inside this permanent cell slot. */
    public static Optional<BlockPos> resolveSlotStand(ServerLevel level, PermanentJail.Slot slot,
                                                      @Nullable Entity arriving) {
        if (level == null || slot == null) {
            return Optional.empty();
        }
        if (slot.hasBounds()) {
            return SafeCustodyDestination.resolveBoxInterior(
                    level, slot.min(), slot.max(), slot.stand(), arriving);
        }
        return SafeCustodyDestination.resolveRegionDestination(
                level, slot.stand(), 1, slot.stand(), arriving);
    }

    /** An active permanent jail and slot matching {@code anchor}, if any. */
    public record SlotMatch(PermanentJail jail, PermanentJail.Slot slot) {
    }

    /** Returns the active permanent jail slot whose standing anchor matches {@code anchor}. */
    public static Optional<SlotMatch> slotForAnchor(@Nullable MinecraftServer server,
                                                    @Nullable ResourceLocation dim,
                                                    @Nullable BlockPos anchor) {
        PermanentJailStore store = store(server);
        if (store == null || dim == null || anchor == null) {
            return Optional.empty();
        }
        return store.atStand(dim, anchor).stream().filter(match -> match.jail().active()).findFirst();
    }

    static JailAnchor anchorOf(PermanentJail jail, PermanentJail.Slot slot) {
        return new JailAnchor(slot.stand(), jail.dimension(), slot.anchorRadius());
    }

    // --- intake and release ---------------------------------------------------------------------------------

    /**
     * The prisoner has been put in the cell they reserved: the reservation becomes an occupancy and the cell door
     * is shut and locked. Returns whether a permanent cell was involved at all.
     */
    public static boolean onArrived(MinecraftServer server, UUID prisoner, @Nullable UUID sentenceId) {
        PermanentJailStore store = store(server);
        if (store == null) {
            return false;
        }
        long now = server.overworld().getGameTime();
        CellOccupancy row = store.forPrisoner(prisoner, now).orElse(null);
        if (row == null) {
            return false;
        }
        PermanentJail jail = store.jail(row.jailId());
        PermanentJail.Slot slot = jail == null ? null : jail.slot(row.slot());
        if (slot == null || !jail.active() || !slot.valid() || slot.disabled()) return false;
        var level = JailService.resolveLevel(server, jail.dimension());
        if (level == null || !isSlotDoorHealthy(level, slot) || !store.update(row.occupy(sentenceId))) return false;
        if (slot.door() != null) store.cancelDoorOpen(jail.dimension(), slot.door());
        JailerDuty.occupied(jail.id(), slot.index(), prisoner);
        setDoor(server, jail, slot, false, true);
        return true;
    }

    /** Whether {@code prisoner} holds a permanent cell (reserved or occupied). */
    public static boolean holds(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        PermanentJailStore store = store(server);
        return store != null && prisoner != null
                && store.forPrisoner(prisoner, server.overworld().getGameTime()).isPresent();
    }

    /** Rejoins the recorded slot only when it still matches this player's exact sentence. */
    public static boolean resumeOnReturn(ServerPlayer player, JailState sentence) {
        MinecraftServer server = player.getServer();
        PermanentJailStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) return false;
        long now = server.overworld().getGameTime();
        CellOccupancy existing = store.forPrisoner(player.getUUID(), now).orElse(null);
        for (PermanentJail jail : store.jails()) {
            if (!jail.active() || !jail.dimension().equals(sentence.getJailDim())) continue;
            for (PermanentJail.Slot slot : jail.slots()) {
                if (!slot.valid() || !slot.stand().equals(sentence.getJailAnchor())) continue;
                if (existing != null) {
                    if (!existing.jailId().equals(jail.id()) || existing.slot() != slot.index()
                            || !java.util.Objects.equals(existing.sentenceId(), sentence.getSentenceId())) return false;
                } else if (!store.claim(new CellOccupancy(jail.id(), slot.index(), player.getUUID(),
                        sentence.getSentenceId(), true, now, now + lease()), now)) {
                    return false;
                }
                if (!JailService.ensureJailCustody(player, sentence)) {
                    if (existing == null) store.release(player.getUUID());
                    return false;
                }
                return onArrived(server, player.getUUID(), sentence.getSentenceId());
            }
        }
        return false;
    }

    /**
     * Frees whatever cell {@code prisoner} holds after an escape, a death or an abandoned booking, exactly like
     * {@link #releaseFor} but without moving anybody (0.9.4): the escapee is wherever they ran to, and walking them
     * to the entrance would be a free ride out of the building.
     */
    public static boolean vacateOnEscape(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        return release(server, prisoner, false, true);
    }

    /**
     * Releases whatever cell {@code prisoner} holds, exactly once: the door is unlocked and opened, and a prisoner
     * still inside is walked out to the entrance. Safe for somebody who holds nothing. The building stays.
     */
    public static boolean releaseFor(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        return release(server, prisoner, true, false);
    }

    /** Only after death finality. Player sentences survive respawn. Never move a body or touch its inventory. */
    public static void confirmedDeath(MinecraftServer server, net.minecraft.world.entity.LivingEntity victim) {
        var store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) return;
        UUID dead = victim.getUUID();
        JailerDuty.died(dead);
        PrisonVisits.release(server, store, dead);
        for (var job : store.transfers()) {
            if (job.escort().equals(dead) || job.prisoner().equals(dead))
                PrisonTransfers.abort(server, store, job, !job.prisoner().equals(dead));
        }
        var row = store.forPrisoner(dead, server.overworld().getGameTime()).orElse(null);
        if (row != null && row.occupied() && victim instanceof ServerPlayer player && JailService.isJailed(player))
            return;
        if (row != null) vacateOnDeath(server, dead);
    }

    public static boolean vacateOnDeath(MinecraftServer server, UUID prisoner) {
        return release(server, prisoner, false, false);
    }

    private static boolean release(@Nullable MinecraftServer server, @Nullable UUID prisoner,
                                   boolean moveOccupant, boolean escaped) {
        PermanentJailStore store = store(server);
        if (store == null || prisoner == null) {
            return false;
        }
        PrisonVisits.release(server, store, prisoner);
        var transfer = store.transfer(prisoner);
        if (transfer != null) PrisonTransfers.abort(server, store, transfer, false);
        CellOccupancy row = store.release(prisoner).orElse(null);
        if (row == null) {
            return false;
        }
        PermanentJail jail = store.jail(row.jailId());
        PermanentJail.Slot slot = jail == null ? null : jail.slot(row.slot());
        if (jail == null || slot == null) {
            return true;
        }
        setDoor(server, jail, slot, true, false);
        if (escaped && row.occupied()) JailerDuty.escaped(server, jail, slot, prisoner);
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (!moveOccupant || level == null || !row.occupied()) {
            return true;
        }
        Entity inside = server.getPlayerList().getPlayer(prisoner);
        if (inside == null) {
            inside = level.getEntity(prisoner);
        }
        if (inside != null && inside.isAlive() && inside.level() == level
                && isInsidePrisonForRelease(jail, slot, inside) && jail.hasReleaseOverride()) {
            PrisonReleaseExit.ReleaseResolution resolution =
                    PrisonReleaseExit.resolveForRelease(level, store, jail, inside);
            if (resolution.usedOverride() && resolution.destination() != null) {
                teleportToReleasePos(level, inside, resolution.destination());
                return true;
            }
        }
        if (!(inside instanceof ServerPlayer player && player.level() == level
                && JailerDuty.walkOut(level, jail, slot, player))) moveOut(level, store, jail, slot, inside);
        return true;
    }

    /** The end of a walk nobody finished. Whoever has left, or is held again, stays where they are. */
    static void moveOut(MinecraftServer server, UUID jailId, UUID prisoner) {
        var store = store(server);
        var jail = store == null ? null : store.jail(jailId);
        var level = jail == null ? null : JailService.resolveLevel(server, jail.dimension());
        if (level != null && store.forPrisoner(prisoner, server.overworld().getGameTime()).isEmpty()) {
            Entity inside = server.getPlayerList().getPlayer(prisoner);
            if (inside == null) {
                inside = level.getEntity(prisoner);
            }
            moveOut(level, store, jail, null, inside);
        }
    }

    private static boolean isInsidePrisonForRelease(PermanentJail jail, @Nullable PermanentJail.Slot slot, Entity inside) {
        if (jail.contains(jail.dimension(), inside.blockPosition())) {
            return true;
        }
        return slot != null && slot.containsPosition(inside.position());
    }

    private static void teleportToReleasePos(ServerLevel level, Entity entity, BlockPos exit) {
        entity.fallDistance = 0.0F;
        if (entity instanceof ServerPlayer player) {
            player.teleportTo(level, exit.getX() + 0.5D, exit.getY(), exit.getZ() + 0.5D,
                    player.getYRot(), player.getXRot());
        } else {
            if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
                dev.otectus.mcacrime.compat.McaCompat.stopModNavigation(living);
            }
            entity.teleportTo(exit.getX() + 0.5D, exit.getY(), exit.getZ() + 0.5D);
        }
    }

    private static void moveOut(ServerLevel level, PermanentJailStore store, PermanentJail jail,
                                @Nullable PermanentJail.Slot slot, @Nullable Entity inside) {
        if (inside != null && inside.isAlive() && inside.level() == level
                && isInsidePrisonForRelease(jail, slot, inside)) {
            if (jail.hasReleaseOverride()) {
                PrisonReleaseExit.ReleaseResolution resolution =
                        PrisonReleaseExit.resolveForRelease(level, store, jail, inside);
                if (resolution.usedOverride() && resolution.destination() != null) {
                    teleportToReleasePos(level, inside, resolution.destination());
                    return;
                }
            }
            BlockPos exit = boundedExit(level, jail.entrance(), jail.min().getY() - 1, jail.max().getY(), inside);
            if (exit != null) {
                teleportToReleasePos(level, inside, exit);
            }
            // No safe exit: the door is open, which is a way out the prisoner can walk themselves.
        }
    }

    /**
     * Moves a sentence that lost its temporary cell into a free permanent cell (0.8.0 review R07). Never an escape.
     */
    public static boolean rehome(ServerPlayer player, JailState jail) {
        MinecraftServer server = player.getServer();
        if (server == null || !(player.level() instanceof ServerLevel here)) {
            return false;
        }
        ServerLevel level = JailService.resolveLevel(server, jail.getJailDim());
        ServerLevel searchIn = level == null ? here : level;
        BlockPos from = searchIn == level && jail.getJailAnchor() != null
                ? jail.getJailAnchor() : player.blockPosition();
        Reserved reserved = reserveLoaded(searchIn, player.getUUID(), jail.getSentenceId(), from).orElse(null);
        if (reserved == null && searchIn != here) {
            reserved = reserveLoaded(here, player.getUUID(), jail.getSentenceId(), player.blockPosition()).orElse(null);
        }
        if (reserved == null) {
            return false;
        }
        JailAnchor anchor = reserved.anchor();
        if (anchor.pos().equals(jail.getJailAnchor()) && anchor.dim().equals(jail.getJailDim())) {
            // Never re-anchor back onto the exact same cell slot (prevents infinite rehome loops/chat spam).
            if (isPlayerSlotDamaged(server, jail)) {
                vacateOnEscape(server, player.getUUID());
            }
            return false;
        }
        JailState copy = jail.copy();
        copy.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        if (!JailService.teleportToAnchor(player, copy)
                || !onArrived(server, player.getUUID(), jail.getSentenceId())) {
            vacateOnEscape(server, player.getUUID());
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1, jail.getJailAnchor(), jail.getJailDim()));
        CrimeNetwork.sendSelfStatus(player);
        player.sendSystemMessage(Component.translatable("mcacrime.jail.rehomed"));
        return true;
    }

    /** Whether a non-escaped permanent jail sentence's slot or door is missing/invalid. */
    public static boolean isPlayerSlotDamaged(@Nullable MinecraftServer server, @Nullable JailState jail) {
        if (server == null || jail == null || jail.isTemporaryCell() || jail.isEscaped() || !jail.hasValidAnchor()) {
            return false;
        }
        var store = store(server);
        if (store == null) return false;
        var matches = store.atStand(jail.getJailDim(), jail.getJailAnchor());
        for (var match : matches) {
            if (!match.jail().active() || !match.slot().valid()) continue;
            var level = JailService.resolveLevel(server, match.jail().dimension());
            var slot = match.slot();
            if (level == null || !level.isLoaded(slot.stand())
                    || slot.door() != null && !level.isLoaded(slot.door())) return false;
            return !isSlotDoorHealthy(level, slot) || !isSlotStandHealthy(level, slot);
        }
        return !matches.isEmpty();
    }

    /** Returns the active permanent jail owning {@code anchor} in {@code dim}, if any. */
    public static Optional<PermanentJail> jailContainingSlot(@Nullable MinecraftServer server,
                                                             @Nullable ResourceLocation dim,
                                                             @Nullable BlockPos anchor) {
        PermanentJailStore store = store(server);
        if (store == null || dim == null || anchor == null) {
            return Optional.empty();
        }
        return store.atStand(dim, anchor).stream().filter(match -> match.jail().active() && match.slot().valid())
                .map(SlotMatch::jail).findFirst();
    }

    /** Whether {@code pos} is the standing place of a permanent cell in {@code dimension}. */
    public static boolean isPermanentAnchor(@Nullable MinecraftServer server, @Nullable ResourceLocation dimension,
                                            @Nullable BlockPos pos) {
        PermanentJailStore store = store(server);
        if (store == null || dimension == null || pos == null) {
            return false;
        }
        return !store.atStand(dimension, pos).isEmpty();
    }

    /**
     * Frees every permanent cell held for a villager that is no longer in custody (0.9.3), and returns how many.
     *
     * <p>Before 0.9.3 only the sentence clock freed a villager's cell, so a prisoner who died inside it, was bailed out
     * by family, rescued, or released by an operator left the cell occupied and its door locked for the rest of the
     * save. Release now frees it; this repairs worlds that were saved with such a cell. A player's row is never
     * touched: a jailed player keeps a cell with no custody record, and only a villager's sentence lives in custody.
     */
    public static int releaseOrphaned(@Nullable MinecraftServer server) {
        PermanentJailStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return 0;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        int freed = 0;
        for (CellOccupancy row : store.occupancy()) {
            if (data.getCustody(row.prisoner()) != null
                    || dev.otectus.mcacrime.util.PlayerIdentity.isKnownPlayer(server, row.prisoner())) {
                continue;
            }
            if (releaseFor(server, row.prisoner())) {
                freed++;
            }
        }
        if (freed > 0) {
            McaCrime.LOGGER.info("MCA: Crime freed {} permanent jail cell(s) still held for villagers no longer in "
                    + "custody", freed);
        }
        return freed;
    }

    /**
     * The cell door of the permanent cell whose standing place is {@code stand}, or empty when {@code stand} is not
     * a permanent cell or its cell has no door (0.9.3). An escort uses it to deliver a prisoner from outside the
     * door rather than walking a guard into a cell it cannot open.
     */
    public static Optional<BlockPos> doorOf(@Nullable MinecraftServer server, @Nullable ResourceLocation dimension,
                                            @Nullable BlockPos stand) {
        PermanentJailStore store = store(server);
        if (store == null || dimension == null || stand == null) {
            return Optional.empty();
        }
        return store.atStand(dimension, stand).stream().findFirst().map(match -> match.slot().door());
    }

    /**
     * Recapture into a permanent jail: the slot given up with the escape, or another free one, is taken again and
     * the term resumes there. False when none is free, so the arrest looks for another destination.
     */
    public static boolean recapture(ServerPlayer player, JailState jail) {
        MinecraftServer server = player.getServer();
        ServerLevel here = player.level() instanceof ServerLevel s ? s : null;
        if (server == null || here == null) {
            return false;
        }
        ServerLevel recordedLevel = JailService.resolveLevel(server, jail.getJailDim());
        BlockPos searchFrom = recordedLevel == here && jail.getJailAnchor() != null
                ? jail.getJailAnchor() : player.blockPosition();
        Reserved reserved = reserveLoaded(here, player.getUUID(), jail.getSentenceId(), searchFrom).orElse(null);
        if (reserved == null) {
            return false;
        }
        JailAnchor anchor = reserved.anchor();
        JailState moved = jail.copy();
        moved.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        if (!JailService.teleportToAnchor(player, moved) || !JailService.ensureJailCustody(player, moved)
                || !onArrived(server, player.getUUID(), jail.getSentenceId())) {
            vacateOnEscape(server, player.getUUID());
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        jail.setEscaped(false);
        CrimeNetwork.sendSelfStatus(player);
        return true;
    }

    /** What the NPC confinement check found in a permanent cell. */
    public enum Confinement { NOT_HERE, HELD, RETURNED, ESCAPED }

    /**
     * Checks whether a permanent jail slot held by {@code prisoner} has been breached (door open, broken, or
     * unlocked) so players and NPCs share identical door/lock escape semantics. Unloaded doors never trigger a
     * spurious breach.
     */
    public static boolean isPlayerSlotBreached(@Nullable MinecraftServer server, @Nullable ServerLevel level,
                                               @Nullable UUID prisoner) {
        if (server == null || level == null || prisoner == null) {
            return false;
        }
        PermanentJailStore store = store(server);
        if (store == null) {
            return false;
        }
        CellOccupancy row = store.forPrisoner(prisoner, level.getGameTime()).orElse(null);
        PermanentJail jail = row == null ? null : store.jail(row.jailId());
        PermanentJail.Slot slot = jail == null ? null : jail.slot(row.slot());
        if (slot == null || !jail.dimension().equals(level.dimension().location())) {
            return false;
        }
        if (slot.door() == null) {
            return true;
        }
        if (!level.isLoaded(slot.door())) {
            return false;
        }
        BlockState doorState = level.getBlockState(slot.door());
        if (!isPrisonDoor(doorState) || doorState.getValue(DoorBlock.OPEN)) {
            return true;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        LockTarget target = LockTargetNormalizer.forBlock(level, jail.dimension(), slot.door());
        LockRecord lock = LockService.at(data, target).orElse(null);
        return lock != null && !lock.locked();
    }

    /**
     * The villager half of permanent-cell confinement: inside the cell is held; outside with the door open or gone
     * (or in PHYSICAL mode) is an escape; outside with the door shut in CONTAINMENT/REINFORCED returns to the cell.
     */
    public static Confinement confine(MinecraftServer server, ServerLevel level, UUID captive,
                                      net.minecraft.world.entity.LivingEntity held) {
        PermanentJailStore store = store(server);
        long now = level.getGameTime();
        CellOccupancy row = store == null ? null : store.forPrisoner(captive, now).orElse(null);
        PermanentJail jail = row == null ? null : store.jail(row.jailId());
        PermanentJail.Slot slot = jail == null ? null : jail.slot(row.slot());
        if (slot == null || !row.occupied() || !jail.dimension().equals(level.dimension().location())) {
            return Confinement.NOT_HERE;
        }
        if (slot.containsPosition(held.position()) && level.dimension().location().equals(jail.dimension())) {
            return Confinement.HELD;
        }
        if (McaCrimeConfig.COMMON.jailContainmentMode.get() == dev.otectus.mcacrime.jail.JailContainmentMode.PHYSICAL) {
            return Confinement.ESCAPED;
        }
        boolean doorUnloaded = slot.door() != null && !level.isLoaded(slot.door());
        boolean breached;
        if (doorUnloaded) {
            breached = false;
        } else if (slot.door() == null) {
            breached = true;
        } else {
            BlockState doorState = level.getBlockState(slot.door());
            breached = !isPrisonDoor(doorState) || doorState.getValue(DoorBlock.OPEN);
        }
        if (breached) {
            return Confinement.ESCAPED;
        }
        BlockPos back = resolveSlotStand(level, slot, held).orElse(null);
        if (back != null) {
            dev.otectus.mcacrime.compat.McaCompat.stopModNavigation(held);
            held.teleportTo(back.getX() + 0.5D, back.getY(), back.getZ() + 0.5D);
        }
        return Confinement.RETURNED;
    }

    /** Shuts or opens a slot's door and locks or unlocks its lock, queuing door open if unloaded. */
    static void setDoor(MinecraftServer server, PermanentJail jail, PermanentJail.Slot slot, boolean open,
                        boolean locked) {
        if (slot.door() == null) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (level == null || !level.isLoaded(slot.door())) {
            if (open && !locked) {
                PermanentJailStore store = store(server);
                if (store != null) {
                    store.queueDoorOpen(jail.dimension(), slot.door());
                }
            }
            return;
        }
        // Never mutate the native lock before both halves and external ownership can be checked.
        if (!isSlotDoorHealthy(level, slot)) return;
        var target = LockTargetNormalizer.forBlock(level, jail.dimension(), slot.door());
        var lock = LockService.at(data, target).orElse(null);
        if (lock != null && LockService.setLocked(data, lock.lockId(), locked).isEmpty()) return;
        BlockState state = level.getBlockState(slot.door());
        if (state.getBlock() instanceof DoorBlock door && state.hasProperty(DoorBlock.OPEN)) {
            door.setOpen(null, level, state, slot.door(), open);
        }
    }

    /** Flushes queued unloaded-release door opens when their chunk loads back in. */
    public static void flushPendingDoorOpens(ServerLevel level, ChunkPos chunkPos) {
        MinecraftServer server = level.getServer();
        PermanentJailStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return;
        }
        List<PermanentJailStore.PendingDoorOpen> pending = store.drainDoorOpensInChunk(level.dimension().location(), chunkPos);
        if (pending.isEmpty()) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        for (PermanentJailStore.PendingDoorOpen entry : pending) {
            BlockPos pos = entry.door();
            if (!level.isLoaded(pos)) {
                store.queueDoorOpen(entry.dimension(), pos);
                continue;
            }
            if (!store.releaseDoorStillFree(entry, server.overworld().getGameTime())
                    || !isPrisonDoor(level.getBlockState(pos))) continue;
            LockTarget target = LockTargetNormalizer.forBlock(level, entry.dimension(), pos);
            if (!completeDoor(level, pos) || !unclaimedByCompanion(level, target)) continue;
            var previous = LockService.at(data, target).orElse(null);
            if (previous != null && previous.owner() != null) continue;
            if (previous != null) LockService.setLocked(data, previous.lockId(), false);
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof DoorBlock door && state.hasProperty(DoorBlock.OPEN)) {
                door.setOpen(null, level, state, pos, true);
            }
        }
    }

    // --- registration -------------------------------------------------------------------------------------------

    /** Why a registration was refused, or the jail it would create and every bed that did not make a cell. */
    public record Registration(@Nullable PermanentJail jail, String refusalKey, List<CellSurvey.Finding> findings) {
        public Registration(@Nullable PermanentJail jail, String refusalKey) {
            this(jail, refusalKey, List.of());
        }

        static Registration refuse(String key, CellSurvey.Problem problem, @Nullable BlockPos at) {
            return new Registration(null, key, List.of(new CellSurvey.Finding(problem, at)));
        }
    }

    /**
     * Registers a jail players built inside {@code from}..{@code to} (0.8.0 review E1): every bunk (or vanilla bed)
     * with one of this mod's cell doors within two blocks is a cell, and the prisoner stands beside it. Never
     * built on, never demolished.
     */
    public static Registration register(ServerLevel level, BlockPos from, BlockPos to, String name,
                                        PermanentJail.Origin origin) {
        var result = previewRegistration(level, from, to, name, origin, -1, -1);
        if (result.jail() == null) return result;
        var committed = commitRegistration(level, result.jail(), -1);
        return new Registration(committed.jail(), committed.refusalKey(), result.findings());
    }

    /** Registers one facility's worth of MCA rooms. */
    static Registration adopt(ServerLevel level, int village, List<PrisonRooms.Room> rooms, String name) {
        var result = previewAdoption(level, village, rooms, name);
        return result.jail() == null ? result : commitAdoption(level, result.jail(), rooms);
    }

    static Registration previewRegistration(ServerLevel level, BlockPos from, BlockPos to, String name,
                                            PermanentJail.Origin origin, int owner, int buildingId) {
        return survey(level, List.of(new PrisonRooms.Room(Math.max(0, buildingId), PrisonRooms.lower(from, to),
                PrisonRooms.upper(from, to))), name, origin, owner, null);
    }

    /** Read-only. Reports every bed that cannot be a cell as well as the cells that can. */
    static Registration previewAdoption(ServerLevel level, int village, List<PrisonRooms.Room> rooms, String name) {
        return survey(level, rooms, name, PermanentJail.Origin.MCA_PRISON, village, null);
    }

    /** @param self a registration being re-measured, which cannot conflict with itself */
    static Registration survey(ServerLevel level, List<PrisonRooms.Room> rooms, String name,
                               PermanentJail.Origin origin, int owner, @Nullable PermanentJail self) {
        BlockPos min = PrisonRooms.min(rooms);
        BlockPos max = PrisonRooms.max(rooms);
        if (!JailBounds.bounded(min, max, 32L * 16L * 32L))
            return Registration.refuse("mcacrime.facility.register.too_big", CellSurvey.Problem.TOO_BIG, min);
        for (BlockPos pos : BlockPos.betweenClosed(min.offset(-1, 0, -1), max.offset(1, 1, 1))) {
            if (!level.isLoaded(pos))
                return Registration.refuse("mcacrime.facility.register.not_loaded", CellSurvey.Problem.NOT_LOADED, pos);
        }
        var dim = level.dimension().location();
        PermanentJailStore store = store(level.getServer());
        if (store == null || !ServerMutationGate.allows(level.getServer()))
            return Registration.refuse("mcacrime.facility.read_only", CellSurvey.Problem.READ_ONLY, null);
        if (self == null && !store.hasCapacityForNewJail())
            return Registration.refuse("mcacrime.facility.full", CellSurvey.Problem.FULL, null);
        if (self == null) {
            if (store.excluded(dim, min, max, origin == PermanentJail.Origin.PLAYER_BUILT))
                return Registration.refuse("mcacrime.facility.register.overlaps", CellSurvey.Problem.EXCLUDED, min);
        } else if (store.exclusionError()) {
            return Registration.refuse("mcacrime.facility.register.overlaps", CellSurvey.Problem.EXCLUDED, min);
        } else {
            // Rescanning an already-registered site must not self-conflict with an historical exclusion inside
            // its existing bounds; only newly expanded space outside self's current volume is restricted.
            boolean expanded = min.getX() < self.min().getX() || min.getY() < self.min().getY() || min.getZ() < self.min().getZ()
                    || max.getX() > self.max().getX() || max.getY() > self.max().getY() || max.getZ() > self.max().getZ();
            if (expanded) {
                var existing = new HashSet<>(store.overlappingExclusions(dim, self.min(), self.max()));
                boolean hitsNewExclusion = store.overlappingExclusions(dim, min, max).stream()
                        .anyMatch(site -> !existing.contains(site));
                if (hitsNewExclusion) {
                    return Registration.refuse("mcacrime.facility.register.overlaps", CellSurvey.Problem.EXCLUDED, min);
                }
            }
        }
        Set<BlockPos> taken = new HashSet<>();
        for (PermanentJail other : store.jailsIn(dim)) {
            if (self != null && other.id().equals(self.id())) continue;
            if (JailBounds.conflicts(other.min(), other.max(), min, max))
                return Registration.refuse("mcacrime.facility.register.overlaps", CellSurvey.Problem.OVERLAPS, other.entrance());
            if (!JailBounds.adjacent(other.min(), other.max(), min, max)) continue;
            for (var slot : other.slots()) {
                if (slot.door() != null) taken.add(slot.door());
                if (slot.bed() != null) taken.add(slot.bed());
            }
        }
        List<PrisonRooms.Room> neighbours = List.of();
        if (origin == PermanentJail.Origin.MCA_PRISON) {
            var buildings = McaHandles.villageBuildings(McaHandles.village(level, owner));
            if (!rooms.stream().allMatch(room -> buildings.stream().filter(b -> PrisonRooms.prison(b)
                    && room.matches(b)).count() == 1))
                return Registration.refuse("mcacrime.facility.restore.identity", CellSurvey.Problem.IDENTITY, min);
            final BlockPos low = min, high = max;
            neighbours = buildings.stream().filter(b -> rooms.stream().noneMatch(room -> room.matches(b)))
                    .filter(b -> JailBounds.overlaps(low, high, b.min(), b.max())).map(PrisonRooms.Room::of).toList();
        }
        var footprint = new ArrayList<BlockPos>();
        for (var pos : BlockPos.betweenClosed(min, new BlockPos(max.getX(), min.getY(), max.getZ())))
            footprint.add(pos.immutable());
        if (!dev.otectus.mcacrime.jail.JailConstructionPolicy.allows(level, footprint)
                || rooms.stream().anyMatch(room -> JailSiteValidator.townstead(level, room.min(), room.max(), true)
                != JailSiteValidator.RejectReason.NONE))
            return Registration.refuse("mcacrime.facility.restore.protected", CellSurvey.Problem.PROTECTED, min);
        Map<BlockPos, BlockPos> known = new java.util.HashMap<>();
        if (self != null) for (var slot : self.slots()) if (slot.bed() != null) known.put(slot.bed(), slot.stand());
        var result = CellSurvey.survey(level, rooms, neighbours, taken, known, origin == PermanentJail.Origin.MCA_PRISON);
        if (!result.usable()) return new Registration(null, result.slots().isEmpty()
                && result.findings().stream().noneMatch(f -> f.problem() == CellSurvey.Problem.NO_EXIT
                || f.problem() == CellSurvey.Problem.DOOR_BLOCKED)
                ? "mcacrime.facility.register.no_cells" : "mcacrime.facility.register.no_exit", result.findings());
        BlockPos center = new BlockPos((min.getX() + max.getX()) / 2, min.getY(), (min.getZ() + max.getZ()) / 2);
        OptionalInt village = owner >= 0 ? OptionalInt.of(owner) : McaHandles.villageAt(level, center);
        if (village.isEmpty()) village = McaHandles.nearestVillageId(level, center, 64);
        for (var slot : result.slots()) {
            min = PrisonRooms.lower(min, PrisonRooms.lower(slot.min(), slot.door()));
            max = PrisonRooms.upper(max, PrisonRooms.upper(slot.max(), slot.door().above()));
        }
        return new Registration(new PermanentJail(UUID.randomUUID(), dim, village.orElse(-1), origin, min, max,
                result.exit(), result.slots(), 0, PermanentJail.State.ACTIVE, name, level.getGameTime(), List.of()),
                "", result.findings());
    }

    static Registration commitAdoption(ServerLevel level, PermanentJail jail, List<PrisonRooms.Room> rooms) {
        return commit(level, jail, rooms);
    }

    static Registration commitRegistration(ServerLevel level, PermanentJail jail, int buildingId) {
        return commit(level, jail, buildingId < 0 ? List.of()
                : List.of(new PrisonRooms.Room(buildingId, jail.min(), jail.max())));
    }

    private static Registration commit(ServerLevel level, PermanentJail jail, List<PrisonRooms.Room> rooms) {
        var store = store(level.getServer());
        if (store == null || !level.getServer().isSameThread() || !ServerMutationGate.allows(level.getServer()))
            return new Registration(null, "mcacrime.facility.read_only");
        if (jail.origin() == PermanentJail.Origin.MCA_PRISON
                ? !store.registerRooms(jail, rooms, level.getGameTime()) : !store.registerSite(jail)) {
            return new Registration(null, "mcacrime.facility.full");
        }
        ensureLocks(level, jail);
        evictCivilianBedClaims(level, jail, CrimeWorldData.get(level.getServer()));
        if (jail.villageId() >= 0) {
            store.markProvisioned(villageKey(jail.dimension(), jail.villageId()));
        }
        return new Registration(jail, "");
    }

    /** Reopen only the original, fully loaded site. Never call register here or renumber a slot. */
    public static String restore(ServerLevel level, PermanentJail jail) {
        return restoreDetailed(level, jail, null, null).legacyRestoreKey();
    }

    /**
     * Server-authoritative restoration of a retired permanent jail. Preserves the original UUID,
     * registered slot indices, settlement metadata, release override, rules, and history while
     * conservatively pruning only expired reservations/transfers and reconciling repaired slot health
     * or legacy slot bounds/bed metadata.
     */
    public static FacilityActionResult restoreDetailed(ServerLevel level, PermanentJail jail,
                                                       @Nullable UUID actor, @Nullable String actorName) {
        if (level == null || jail == null) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        var server = level.getServer();
        var store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        if (store.removedSite(jail.id()).isPresent()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.DELETED,
                    FacilityActionResult.jailLabel(jail));
        }
        PermanentJail live = store.jail(jail.id());
        if (live == null || !live.equals(jail)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        if (live.state() != PermanentJail.State.RETIRED) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.NOT_RETIRED,
                    FacilityActionResult.jailLabel(live));
        }
        if (!live.dimension().equals(level.dimension().location())) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.WRONG_DIMENSION,
                    live.dimension().toString());
        }
        if (!live.journal().isEmpty()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.BUILDING_IN_PROGRESS,
                    FacilityActionResult.jailLabel(live));
        }
        if (live.slots().isEmpty()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.NO_SLOTS,
                    FacilityActionResult.jailLabel(live));
        }
        long now = server.overworld().getGameTime();
        reconcileExpiredReferences(server, store, live.id(), now);
        FacilityActionResult refBlocker = store.diagnoseReferences(live, now);
        if (refBlocker != null) {
            return refBlocker;
        }
        Map<BlockPos, PermanentJail> takenDoorOwners = new java.util.HashMap<>();
        Map<BlockPos, PermanentJail> takenBedOwners = new java.util.HashMap<>();
        Set<BlockPos> takenFixtures = new HashSet<>();
        for (var other : store.jailsIn(live.dimension())) {
            if (other.id().equals(live.id()) || other.state() == PermanentJail.State.RETIRED) continue;
            if (JailBounds.conflicts(other.min(), other.max(), live.min(), live.max())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.OVERLAPS_JAIL,
                        other.entrance(), -1,
                        FacilityActionResult.jailLabel(other), other.entrance().toShortString());
            }
            if (!JailBounds.adjacent(other.min(), other.max(), live.min(), live.max())) continue;
            for (var os : other.slots()) {
                if (os.door() != null) {
                    takenFixtures.add(os.door());
                    takenDoorOwners.putIfAbsent(os.door(), other);
                }
                if (os.bed() != null) {
                    takenFixtures.add(os.bed());
                    takenBedOwners.putIfAbsent(os.bed(), other);
                }
            }
        }
        for (var slot : live.slots()) {
            if (slot.door() != null && takenDoorOwners.containsKey(slot.door())) {
                var owner = takenDoorOwners.get(slot.door());
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.SHARED_CELL_FIXTURE,
                        slot.door(), slot.index(),
                        Integer.toString(slot.index()), slot.door().toShortString(),
                        FacilityActionResult.jailLabel(owner));
            }
            if (slot.bed() != null && takenBedOwners.containsKey(slot.bed())) {
                var owner = takenBedOwners.get(slot.bed());
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.SHARED_CELL_FIXTURE,
                        slot.bed(), slot.index(),
                        Integer.toString(slot.index()), slot.bed().toShortString(),
                        FacilityActionResult.jailLabel(owner));
            }
        }
        if (store.priority(live.id()) == PermanentJailStore.Priority.PRIMARY) {
            PermanentJail competingPrimary = store.conflictingPrimary(live);
            if (competingPrimary != null) {
                return FacilityActionResult.refuse(FacilityActionResult.Code.PRIMARY_CONFLICT,
                        FacilityActionResult.jailLabel(competingPrimary));
            }
        }
        var min = live.min();
        var max = live.max();
        if (!JailBounds.bounded(min, max, 32768)) {
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.TOO_BIG, min, -1);
        }
        // Check loadedness across the full survey shell, entrance, and every slot before inspecting blocks.
        for (var pos : BlockPos.betweenClosed(min.offset(-1, 0, -1), max.offset(1, 1, 1))) {
            if (!level.isLoaded(pos)) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.NOT_LOADED,
                        pos, -1, pos.toShortString());
            }
        }
        if (!level.isLoaded(live.entrance()) || !level.isLoaded(live.entrance().above())
                || !level.isLoaded(live.entrance().below())) {
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.EXIT_UNLOADED,
                    live.entrance(), -1, live.entrance().toShortString());
        }
        for (var slot : live.slots()) {
            if (!level.isLoaded(slot.stand()) || !level.isLoaded(slot.stand().above())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.NOT_LOADED,
                        slot.stand(), slot.index(), slot.stand().toShortString());
            }
            if (slot.door() != null && (!level.isLoaded(slot.door()) || !level.isLoaded(slot.door().above()))) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.NOT_LOADED,
                        slot.door(), slot.index(), slot.door().toShortString());
            }
            if (slot.bed() != null) {
                if (!level.isLoaded(slot.bed())) {
                    return FacilityActionResult.refuseAt(FacilityActionResult.Code.NOT_LOADED,
                            slot.bed(), slot.index(), slot.bed().toShortString());
                }
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos adj = slot.bed().relative(dir);
                    if (!level.isLoaded(adj)) {
                        return FacilityActionResult.refuseAt(FacilityActionResult.Code.NOT_LOADED,
                                adj, slot.index(), adj.toShortString());
                    }
                }
            }
        }
        List<BlockPos> footprint = new ArrayList<>();
        for (var pos : BlockPos.betweenClosed(min, new BlockPos(max.getX(), min.getY(), max.getZ()))) {
            footprint.add(pos.immutable());
        }
        var protection = dev.otectus.mcacrime.jail.JailConstructionPolicy.diagnose(level, footprint);
        if (!protection.allowed()) {
            return FacilityActionResult.fromProtection(protection);
        }
        List<PrisonRooms.Room> neighbours = List.of();
        if (live.origin() == PermanentJail.Origin.MCA_PRISON) {
            var village = McaHandles.village(level, live.villageId());
            if (village == null) {
                return FacilityActionResult.refuse(FacilityActionResult.Code.MCA_IDENTITY_MISSING,
                        FacilityActionResult.jailLabel(live));
            }
            var buildings = McaHandles.villageBuildings(village);
            if (!store.linkIntact(live, buildings)) {
                return FacilityActionResult.refuse(FacilityActionResult.Code.MCA_IDENTITY_MISSING,
                        FacilityActionResult.jailLabel(live));
            }
            var linkedRooms = store.rooms(live);
            neighbours = buildings.stream()
                    .filter(b -> linkedRooms.stream().noneMatch(room -> room.matches(b)))
                    .filter(b -> JailBounds.overlaps(min, max, b.min(), b.max()))
                    .map(PrisonRooms.Room::of)
                    .toList();
        }
        if (!SafeCustodyDestination.isStructurallySafeStand(level, live.entrance())) {
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.EXIT_BLOCKED,
                    live.entrance(), -1, live.entrance().toShortString());
        }

        // Direct live physical checks on every registered slot (never circularly blocked by stale slot.valid=false).
        Set<BlockPos> stands = new HashSet<>();
        for (var slot : live.slots()) {
            if (!stands.add(slot.stand())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_DUPLICATE_STAND,
                        slot.stand(), slot.index(),
                        Integer.toString(slot.index()), slot.stand().toShortString());
            }
            if (slot.door() == null) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_MISSING_DOOR,
                        slot.stand(), slot.index(),
                        Integer.toString(slot.index()), slot.stand().toShortString());
            }
            if (!completeDoor(level, slot.door())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_BROKEN_DOOR,
                        slot.door(), slot.index(),
                        Integer.toString(slot.index()), slot.door().toShortString());
            }
            if (!isSlotDoorHealthy(level, slot)) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_LOCKED_DOOR,
                        slot.door(), slot.index(),
                        Integer.toString(slot.index()), slot.door().toShortString());
            }
            if (slot.bed() != null && !bedReady(level, slot)) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_BROKEN_BED,
                        slot.bed(), slot.index(),
                        Integer.toString(slot.index()), slot.bed().toShortString());
            }
            if (!SafeCustodyDestination.isStructurallySafeStand(level, slot.stand())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_OBSTRUCTED_STAND,
                        slot.stand(), slot.index(),
                        Integer.toString(slot.index()), slot.stand().toShortString());
            }
        }

        List<PermanentJail.Slot> reconciledSlots = new ArrayList<>(live.slots().size());
        if (live.origin() == PermanentJail.Origin.COMMISSIONED) {
            for (var slot : live.slots()) {
                PermanentJail.Slot current = slot;
                if (!current.hasBounds() || current.bed() == null) {
                    current = inferLegacySlotBounds(level, live, current).orElse(current);
                }
                if (!isSlotStandHealthy(level, current)) {
                    return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_OBSTRUCTED_STAND,
                            current.stand(), current.index(),
                            Integer.toString(current.index()), current.stand().toShortString());
                }
                reconciledSlots.add(current.repaired());
            }
        } else {
            Map<BlockPos, BlockPos> known = new java.util.HashMap<>();
            for (var slot : live.slots()) {
                if (slot.bed() != null) {
                    known.put(slot.bed(), slot.stand());
                }
            }
            List<CellSurvey.Finding> findings = new ArrayList<>();
            List<PermanentJail.Slot> scanned = scanSlots(level, store.rooms(live), neighbours, takenFixtures, known, findings);
            Set<Integer> matchedScanned = new HashSet<>();
            for (var slot : live.slots()) {
                int matchIndex = -1;
                for (int i = 0; i < scanned.size(); i++) {
                    if (matchedScanned.contains(i)) continue;
                    PermanentJail.Slot cell = scanned.get(i);
                    if (!slot.door().equals(cell.door())) continue;
                    if (slot.bed() != null && !slot.bed().equals(cell.bed())) continue;
                    if (!cell.containsInterior(slot.stand())) continue;
                    matchIndex = i;
                    break;
                }
                if (matchIndex < 0) {
                    CellSurvey.Finding specific = closestFindingForSlot(findings, slot);
                    if (specific != null) {
                        FacilityActionResult.Code mapped = FacilityActionResult.fromSurveyProblem(specific.problem());
                        BlockPos where = specific.at() != null ? specific.at() : slot.stand();
                        if (mapped == FacilityActionResult.Code.CELL_OPEN_ROOM
                                || mapped == FacilityActionResult.Code.CELL_TOO_LARGE
                                || mapped == FacilityActionResult.Code.CELL_LOW_CEILING
                                || mapped == FacilityActionResult.Code.CELL_OTHER_ROOM
                                || mapped == FacilityActionResult.Code.CELL_DOOR_BLOCKED
                                || mapped == FacilityActionResult.Code.CELL_BROKEN_DOOR
                                || mapped == FacilityActionResult.Code.CELL_BROKEN_BED
                                || mapped == FacilityActionResult.Code.CELL_OBSTRUCTED_STAND
                                || mapped == FacilityActionResult.Code.CELL_LAYOUT_MISMATCH) {
                            return FacilityActionResult.refuseAt(mapped, where, slot.index(),
                                    Integer.toString(slot.index()), where.toShortString());
                        }
                    }
                    return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_LAYOUT_MISMATCH,
                            slot.stand(), slot.index(),
                            Integer.toString(slot.index()), slot.stand().toShortString());
                }
                matchedScanned.add(matchIndex);
                PermanentJail.Slot cell = scanned.get(matchIndex);
                reconciledSlots.add(new PermanentJail.Slot(
                        slot.index(),
                        slot.stand(),
                        slot.door(),
                        true,
                        cell.min(),
                        cell.max(),
                        slot.bed() != null ? slot.bed() : cell.bed(),
                        slot.disabled()));
            }
            // Reject broken dividing walls where two previously separate cells merged into overlapping rooms.
            for (int i = 0; i < live.slots().size(); i++) {
                PermanentJail.Slot oldA = live.slots().get(i);
                PermanentJail.Slot newA = reconciledSlots.get(i);
                if (!oldA.hasBounds() || !newA.hasBounds()) continue;
                for (int j = i + 1; j < live.slots().size(); j++) {
                    PermanentJail.Slot oldB = live.slots().get(j);
                    PermanentJail.Slot newB = reconciledSlots.get(j);
                    if (!oldB.hasBounds() || !newB.hasBounds()) continue;
                    boolean wereDisjoint = !JailBounds.overlaps(oldA.min(), oldA.max(), oldB.min(), oldB.max());
                    boolean nowOverlap = JailBounds.overlaps(newA.min(), newA.max(), newB.min(), newB.max());
                    if (wereDisjoint && nowOverlap) {
                        return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_WALL_BREACHED,
                                newA.stand(), newA.index(),
                                Integer.toString(newA.index()), Integer.toString(newB.index()));
                    }
                }
            }
        }

        // Verify walkable route from every reconciled cell to the recorded automatic release exit.
        CellSurvey.Egress egress = CellSurvey.egress(level, min, max, reconciledSlots, live.entrance(), true);
        for (var slot : reconciledSlots) {
            if (!egress.reachable().contains(slot.index())) {
                CellSurvey.Finding doorFinding = closestFindingForSlot(egress.findings(), slot);
                if (doorFinding != null && doorFinding.problem() == CellSurvey.Problem.DOOR_BLOCKED) {
                    BlockPos where = doorFinding.at() != null ? doorFinding.at() : slot.door();
                    return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_DOOR_BLOCKED,
                            where, slot.index(),
                            Integer.toString(slot.index()), where.toShortString());
                }
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CELL_NO_ROUTE,
                        slot.door(), slot.index(),
                        Integer.toString(slot.index()), slot.door().toShortString(),
                        live.entrance().toShortString());
            }
        }
        if (egress.exit() == null) {
            return FacilityActionResult.refuseAt(FacilityActionResult.Code.EXIT_BLOCKED,
                    live.entrance(), -1, live.entrance().toShortString());
        }

        for (var assignment : CrimeFacilityService.list(server, FacilityRole.JAIL_CELL)) {
            if (live.contains(assignment.ref().dimension(), assignment.anchor())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CONFLICTING_ASSIGNMENT,
                        assignment.anchor(), -1,
                        assignment.id().toString().substring(0, 8), assignment.anchor().toShortString());
            }
        }
        for (var anchor : dev.otectus.mcacrime.jail.JailRegistry.all(server)) {
            if (live.contains(anchor.dim(), anchor.pos())) {
                return FacilityActionResult.refuseAt(FacilityActionResult.Code.CONFLICTING_ANCHOR,
                        anchor.pos(), -1, anchor.pos().toShortString());
            }
        }

        if (!live.equals(store.jail(live.id()))) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        FacilityActionResult lateRef = store.diagnoseReferences(live, now);
        if (lateRef != null) {
            return lateRef;
        }
        PermanentJail restored = live.withStateAndSlots(PermanentJail.State.ACTIVE, reconciledSlots);
        if (!store.put(restored)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        if (restored.origin() == PermanentJail.Origin.MCA_PRISON && store.review(restored.id()) != null) {
            store.setReview(restored.id(), null);
        }
        PermanentJail committed = store.jail(restored.id());
        if (committed == null) {
            committed = restored;
        }
        ensureLocks(level, committed);
        evictCivilianBedClaims(level, committed, CrimeWorldData.get(server));
        PrisonRecords.of(server).log(committed.id(), new PrisonRecords.Entry(
                now, actor, actorName == null ? "" : actorName, "restored",
                live.state() + " → " + committed.state()));
        PrisonEvents.onJailChanged(server, committed.id());
        return FacilityActionResult.ok(FacilityActionResult.Code.RESTORED, committed,
                FacilityActionResult.jailLabel(committed));
    }

    /**
     * Server-authoritative retirement of an active permanent jail with conservative expiry cleanup and
     * structured refusal reporting.
     */
    public static FacilityActionResult retireDetailed(MinecraftServer server, PermanentJail jail,
                                                      @Nullable UUID actor, @Nullable String actorName, String reason) {
        if (server == null || jail == null) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        PermanentJailStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        PermanentJail live = store.jail(jail.id());
        if (live == null || !live.equals(jail)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.STALE);
        }
        if (live.state() == PermanentJail.State.RETIRED) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.ALREADY_RETIRED,
                    FacilityActionResult.jailLabel(live));
        }
        if (!live.active() || !live.journal().isEmpty()) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.BUILDING_IN_PROGRESS,
                    FacilityActionResult.jailLabel(live));
        }
        long now = server.overworld().getGameTime();
        reconcileExpiredReferences(server, store, live.id(), now);
        FacilityActionResult refBlocker = store.diagnoseReferences(live, now);
        if (refBlocker != null) {
            return refBlocker;
        }
        FacilityActionResult custodyBlocker = diagnoseCustodyAt(server, live);
        if (custodyBlocker != null) {
            return custodyBlocker;
        }
        var why = new PermanentJailStore.Retirement(now, actor, actorName == null ? "" : actorName, reason);
        if (!store.retire(live, why)) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.READ_ONLY);
        }
        PermanentJail retiredJail = store.jail(live.id());
        retired(server, live, why);
        return FacilityActionResult.ok(FacilityActionResult.Code.RETIRED,
                retiredJail != null ? retiredJail : live.withState(PermanentJail.State.RETIRED),
                FacilityActionResult.jailLabel(live));
    }

    /** Conservatively prunes expired reservations and already-timed-out transfers; never discards live holds. */
    static void reconcileExpiredReferences(MinecraftServer server, PermanentJailStore store, UUID jailId, long now) {
        if (!ServerMutationGate.allows(server)) {
            return;
        }
        store.prune(now);
        for (var job : store.transfers()) {
            if ((job.destination().equals(jailId) || job.origin().jailId().equals(jailId))
                    && (now < job.started() || now >= job.expires())) {
                PrisonTransfers.abort(server, store, job, true);
            }
        }
    }

    /** Explains why {@link #hasCustodyAt(MinecraftServer, PermanentJail)} would refuse retirement or deletion. */
    @Nullable
    static FacilityActionResult diagnoseCustodyAt(MinecraftServer server, PermanentJail jail) {
        if (PrisonRecords.of(server).bails().stream().anyMatch(b -> !b.closed()
                && b.stage() != PrisonBail.Stage.REFUND_DUE && b.jail().equals(jail.id()))) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.OPEN_BAIL,
                    FacilityActionResult.jailLabel(jail));
        }
        if (!JailDeletion.onlineClear(server, jail)
                || CrimeWorldData.get(server).custodyRecords().stream().anyMatch(record ->
                record.getHoldPos() != null && jail.contains(record.getHoldDim(), record.getHoldPos()))) {
            return FacilityActionResult.refuse(FacilityActionResult.Code.ONLINE_CUSTODY,
                    FacilityActionResult.jailLabel(jail));
        }
        if (!JailDeletion.offlineClear(server, jail)) {
            if (JailDeletion.checking(server)) {
                return FacilityActionResult.refuse(FacilityActionResult.Code.CHECKING_OFFLINE);
            }
            return FacilityActionResult.refuse(FacilityActionResult.Code.OFFLINE_CUSTODY,
                    FacilityActionResult.jailLabel(jail));
        }
        return null;
    }

    @Nullable
    private static CellSurvey.Finding closestFindingForSlot(List<CellSurvey.Finding> findings, PermanentJail.Slot slot) {
        if (findings.isEmpty()) {
            return null;
        }
        CellSurvey.Finding best = null;
        double bestDist = Double.MAX_VALUE;
        for (CellSurvey.Finding finding : findings) {
            BlockPos at = finding.at();
            if (at == null) {
                if (best == null) best = finding;
                continue;
            }
            double dist = at.distSqr(slot.stand());
            if (slot.bed() != null) dist = Math.min(dist, at.distSqr(slot.bed()));
            if (slot.door() != null) dist = Math.min(dist, at.distSqr(slot.door()));
            if (dist < bestDist) {
                bestDist = dist;
                best = finding;
            }
        }
        return best;
    }

    public static boolean overlaps(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        return JailBounds.overlaps(aMin, aMax, bMin, bMax);
    }

    /** Cells in these rooms, without the checks on the way out. See {@link CellSurvey}. */
    static List<PermanentJail.Slot> scanSlots(ServerLevel level, List<PrisonRooms.Room> rooms) {
        return scanSlots(level, rooms, List.of(), Set.of(), Map.of(), new ArrayList<>());
    }

    static List<PermanentJail.Slot> scanSlots(ServerLevel level, List<PrisonRooms.Room> rooms,
                                              List<PrisonRooms.Room> neighbours, Set<BlockPos> taken,
                                              Map<BlockPos, BlockPos> known, List<CellSurvey.Finding> findings) {
        List<PermanentJail.Slot> slots = new ArrayList<>();
        Set<BlockPos> beds = new HashSet<>();
        for (var room : rooms) CellSurvey.scan(level, room, neighbours, taken, known, beds, slots, findings);
        return slots;
    }

    /**
     * Infers explicit interior bounds for a pre-1.0.0 slot saved without {@code min}/{@code max},
     * staying strictly inside {@code jail.min()..jail.max()}, stopping at prison doors and walls, and
     * never overlapping tiles closer to another slot's anchor.
     */
    static Optional<PermanentJail.Slot> inferLegacySlotBounds(ServerLevel level, PermanentJail jail,
                                                              PermanentJail.Slot slot) {
        if (level == null || jail == null || slot == null || (slot.hasBounds() && slot.bed() != null)) {
            return Optional.empty();
        }
        BlockPos stand = slot.stand();
        int floorY = stand.getY();
        int minX = slot.hasBounds() ? slot.min().getX() : Math.max(jail.min().getX(), stand.getX() - 4);
        int maxX = slot.hasBounds() ? slot.max().getX() : Math.min(jail.max().getX(), stand.getX() + 4);
        int minZ = slot.hasBounds() ? slot.min().getZ() : Math.max(jail.min().getZ(), stand.getZ() - 4);
        int maxZ = slot.hasBounds() ? slot.max().getZ() : Math.min(jail.max().getZ(), stand.getZ() + 4);
        int maxY = jail.max().getY();
        if (floorY < jail.min().getY() || floorY > maxY || !level.isLoaded(stand)) {
            return Optional.empty();
        }
        Set<BlockPos> interior = new LinkedHashSet<>();
        Set<BlockPos> passableTiles = new LinkedHashSet<>();
        Queue<BlockPos> queue = new ArrayDeque<>();
        BlockPos discoveredBedFoot = slot.bed();
        interior.add(stand);
        if (SafeCustodyDestination.isStructurallySafeStand(level, stand)) {
            passableTiles.add(stand);
        }
        queue.add(stand);
        while (!queue.isEmpty() && interior.size() < 49) {
            BlockPos cur = queue.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = cur.relative(dir);
                if (next.getX() < minX || next.getX() > maxX || next.getZ() < minZ || next.getZ() > maxZ
                        || interior.contains(next) || !level.isLoaded(next)) {
                    continue;
                }
                if (slot.door() != null && next.equals(slot.door())) {
                    continue;
                }
                BlockState state = level.getBlockState(next);
                if (isPrisonDoor(state)) {
                    continue;
                }
                double myDist = next.distSqr(stand);
                boolean closerToOther = false;
                for (PermanentJail.Slot other : jail.slots()) {
                    // Only compare against sibling slots on the same vertical floor level
                    if (other.index() != slot.index()
                            && Math.abs(other.stand().getY() - floorY) <= 2
                            && other.stand().distSqr(next) < myDist) {
                        closerToOther = true;
                        break;
                    }
                }
                if (closerToOther) {
                    continue;
                }
                boolean isBed = sleepingBlock(state);
                if (isBed && discoveredBedFoot == null
                        && state.hasProperty(BunkBlock.PART)
                        && state.getValue(BunkBlock.PART) == BedPart.FOOT) {
                    discoveredBedFoot = next.immutable();
                }
                boolean passable = SafeCustodyDestination.isStructurallySafeStand(level, next);
                if (!passable && !isBed) {
                    continue;
                }
                interior.add(next);
                if (passable) {
                    passableTiles.add(next);
                }
                queue.add(next);
            }
        }
        if (passableTiles.isEmpty()) {
            return Optional.empty();
        }
        if (slot.hasBounds()) {
            return discoveredBedFoot != null && slot.bed() == null
                    ? Optional.of(slot.withBoundsAndBed(slot.min(), slot.max(), discoveredBedFoot))
                    : Optional.empty();
        }
        int cMinX = Integer.MAX_VALUE;
        int cMinZ = Integer.MAX_VALUE;
        int cMaxX = Integer.MIN_VALUE;
        int cMaxZ = Integer.MIN_VALUE;
        for (BlockPos p : interior) {
            cMinX = Math.min(cMinX, p.getX());
            cMinZ = Math.min(cMinZ, p.getZ());
            cMaxX = Math.max(cMaxX, p.getX());
            cMaxZ = Math.max(cMaxZ, p.getZ());
        }
        int cMaxY = Math.min(maxY, floorY + 1);
        if (floorY + 2 <= maxY && passableTiles.stream().anyMatch(
                p -> level.isLoaded(p.above(2))
                        && level.getBlockState(p.above(2)).getCollisionShape(level, p.above(2)).isEmpty())) {
            cMaxY = floorY + 2;
        }
        if (cMaxY < floorY + 1) {
            return Optional.empty();
        }
        return Optional.of(slot.withBoundsAndBed(
                new BlockPos(cMinX, floorY, cMinZ), new BlockPos(cMaxX, cMaxY, cMaxZ), discoveredBedFoot));
    }

    /** A two-high space beside the bed, on the door's side, where a prisoner can stand. */
    @Nullable
    static BlockPos standBeside(ServerLevel level, BlockPos bed, BlockPos door) {
        return standBeside(level, null, null, bed, door);
    }

    @Nullable
    static BlockPos standBeside(ServerLevel level, @Nullable BlockPos min, @Nullable BlockPos max,
                                BlockPos bed, BlockPos door) {
        BlockPos best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (BlockPos near : List.of(bed.north(), bed.south(), bed.east(), bed.west())) {
            // Inside the registered bounds (inclusive: a player may select just the interior), so a bed against
            // the wall never yields a standing place on the far side of it.
            if (min != null && max != null && (near.getX() < min.getX() || near.getX() > max.getX()
                    || near.getZ() < min.getZ() || near.getZ() > max.getZ())) {
                continue;
            }
            if (SafeCustodyDestination.validate(level, near, 0).isPresent()
                    && level.noCollision(null, SafeCustodyDestination.standingBox(near))) {
                int distance = near.distManhattan(door);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = near.immutable();
                }
            }
        }
        return best;
    }

    @Nullable
    private static BlockPos boundedExit(ServerLevel level, BlockPos entrance, int minY, int maxY, Entity inside) {
        for (int dy : new int[] { 0, -1, 1 }) {
            for (int ring = 0; ring <= 4; ring++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (ring > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                            continue;
                        }
                        BlockPos cand = entrance.offset(dx, dy, dz);
                        if (cand.getY() < minY || cand.getY() > maxY) {
                            continue;
                        }
                        if (SafeCustodyDestination.isSafeStand(level, cand)
                                && level.noCollision(inside, SafeCustodyDestination.standingBox(cand))) {
                            return cand.immutable();
                        }
                    }
                }
            }
        }
        return null;
    }

    /** A way out that every cell shares, or empty. {@code required} pins it to a recorded exit. */
    static Optional<BlockPos> entranceFor(ServerLevel level, BlockPos min, BlockPos max,
                                          List<PermanentJail.Slot> slots, @Nullable BlockPos required) {
        if (slots.isEmpty()) return Optional.empty();
        // When a specific recorded exit is required, allow full corridor/stair traversal without picking another tile.
        boolean outdoors = required != null;
        var egress = CellSurvey.egress(level, min, max, slots, required, outdoors);
        return slots.stream().allMatch(slot -> egress.reachable().contains(slot.index()))
                ? Optional.ofNullable(egress.exit()) : Optional.empty();
    }

    /** Advisory warnings for players who also want MCA's native Blueprint prison check to recognise this volume. */
    public static List<Component> mcaBlueprintWarnings(@Nullable ServerLevel level,
                                                     @Nullable BlockPos min, @Nullable BlockPos max) {
        if (level == null || min == null || max == null) {
            return List.of();
        }
        if (!JailBounds.bounded(min, max, 32768)) {
            return List.of();
        }
        int minX = Math.min(min.getX(), max.getX());
        int maxX = Math.max(min.getX(), max.getX());
        int minY = Math.min(min.getY(), max.getY());
        int maxY = Math.max(min.getY(), max.getY());
        int minZ = Math.min(min.getZ(), max.getZ());
        int maxZ = Math.max(min.getZ(), max.getZ());
        boolean hasBunk = false;
        boolean hasVanillaBed = false;
        boolean hasPerimeterBars = false;
        boolean hasInteriorBars = false;
        for (BlockPos pos : BlockPos.betweenClosed(minX, minY, minZ, maxX, maxY, maxZ)) {
            if (!level.isLoaded(pos)) {
                return List.of();
            }
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof BunkBlock) {
                hasBunk = true;
            }
            if (state.getBlock() instanceof BedBlock || state.is(net.minecraft.tags.BlockTags.BEDS)) {
                hasVanillaBed = true;
            }
            if (state.is(MCA_BARS) || state.is(net.minecraft.world.level.block.Blocks.IRON_BARS)) {
                boolean perimeter = pos.getX() == minX || pos.getX() == maxX
                        || pos.getZ() == minZ || pos.getZ() == maxZ;
                if (perimeter) {
                    hasPerimeterBars = true;
                } else {
                    hasInteriorBars = true;
                }
            }
        }
        List<Component> warnings = new ArrayList<>();
        if (hasBunk && !hasVanillaBed) {
            warnings.add(Component.translatable("mcacrime.facility.blueprint_advisory.bunk_only"));
        }
        if (hasPerimeterBars && !hasInteriorBars) {
            warnings.add(Component.translatable("mcacrime.facility.blueprint_advisory.perimeter_bars"));
        }
        return warnings;
    }

    /** Gives every cell door a lock that belongs to nobody but the jail, if it has none. */
    static void ensureLocks(ServerLevel level, PermanentJail jail) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        for (PermanentJail.Slot slot : jail.slots()) {
            if (slot.door() == null || !level.isLoaded(slot.door())) {
                continue;
            }
            LockTarget target = LockTargetNormalizer.forBlock(level, level.dimension().location(), slot.door());
            if (LockService.at(data, target).isEmpty() && unclaimedByCompanion(level, target)) {
                LockService.create(data, target, null).ifPresent(lock -> LockService.setLocked(data, lock.lockId(), false));
            }
        }
    }

    // --- the periodic pass ------------------------------------------------------------------------------------------

    private static int validationCursor;

    /**
     * One bounded pass: lapsed reservations pruned, interrupted constructions recovered, and one loaded jail's cells
     * re-checked. A cell whose door or bed is gone takes nobody new; whoever is already in it stays until their
     * sentence ends or they walk out through the hole.
     */
    public static void tick(MinecraftServer server) {
        PermanentJailStore store = store(server);
        if (store == null || !ServerMutationGate.allows(server)) {
            return;
        }
        long now = server.overworld().getGameTime();
        store.prune(now);
        PrisonTransfers.tick(server, store, now);
        PrisonKeys.tick(server, store, now);
        PrisonVisits.tick(server, store, now);
        PrisonBailService.tick(server, now);
        JailerDuty.expire(server, now);
        PrisonExitSelection.tick(server, now);
        // A recovery may replace its BUILDING row. Read the rotation after recovery to avoid stale geometry.
        for (PermanentJail building : store.interruptedBuilds()) {
            ServerLevel buildLevel = JailService.resolveLevel(server, building.dimension());
            if (buildLevel != null) {
                JailCommissioning.recover(buildLevel, store, building);
                if (store.jail(building.id()) == null) {
                    return;
                }
            }
        }
        var jails = store.validationOrder();
        if (jails.isEmpty()) return;
        PermanentJail jail = jails.get(Math.floorMod(validationCursor++, jails.size()));
        if (store.draining(jail.id()) && !store.referenced(jail.id()) && !hasCustodyAt(server, jail)) {
            var why = new PermanentJailStore.Retirement(now, null, "server", "drained");
            if (store.retire(jail, why)) retired(server, jail, why);
            return;
        }
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (level == null) {
            return; // unloaded dimension: unknown, not destroyed
        }
        if (!jail.active()) {
            if (jail.state() == PermanentJail.State.RETIRED) restoreHomes(level, jail);
            return;
        }
        List<PermanentJail.Slot> next = new ArrayList<>();
        boolean changed = false;
        for (PermanentJail.Slot slot : jail.slots()) {
            if (!level.isLoaded(slot.stand()) || slot.door() != null && !level.isLoaded(slot.door())) {
                next.add(slot);
                continue;
            }
            if (!slot.hasBounds() || slot.bed() == null) {
                Optional<PermanentJail.Slot> upgraded = inferLegacySlotBounds(level, jail, slot);
                if (upgraded.isPresent()) {
                    slot = upgraded.get();
                    changed = true;
                }
            }
            boolean doorOk = isSlotDoorHealthy(level, slot);
            boolean standOk = isSlotStandHealthy(level, slot);
            boolean routeOk = isSlotRouteHealthy(level, jail, slot);
            boolean valid = doorOk && standOk && routeOk;
            if (valid != slot.valid()) {
                changed = true;
                next.add(valid ? slot.repaired() : slot.invalid());
                if (!valid) {
                    McaCrime.LOGGER.info("MCA: Crime jail {} cell {} at {} is damaged; it takes nobody new until "
                            + "repaired", jail.name(), slot.index(), slot.stand());
                }
            } else {
                next.add(slot);
            }
        }
        evictCivilianBedClaims(level, jail, CrimeWorldData.get(server));
        if (changed) {
            store.put(jail.withSlots(next));
        }
    }

    /** Only a verified prisoner bed belongs to Crime. Other rooms can include legitimate homes. */
    public static void evictCivilianBedClaims(ServerLevel level, PermanentJail jail, CrimeWorldData data) {
        if (!jail.active()) return;
        Set<BlockPos> heads = new HashSet<>();
        for (var slot : jail.slots()) {
            if (slot.bed() == null || !jail.contains(jail.dimension(), slot.bed())) continue;
            var head = bedHead(level, slot.bed());
            if (head != null && jail.contains(jail.dimension(), head)
                    && level.getPoiManager().exists(head, holder -> holder.is(PoiTypes.HOME))) heads.add(head);
        }
        if (heads.isEmpty()) return;
        for (var head : heads) {
            for (Villager villager : level.getEntitiesOfClass(Villager.class, new AABB(head).inflate(16, 12, 16))) {
                if (data.getCustody(villager.getUUID()) != null) continue;
                var home = villager.getBrain().getMemory(MemoryModuleType.HOME).orElse(null);
                if (home != null && home.dimension().equals(level.dimension()) && head.equals(home.pos())) {
                    villager.getBrain().eraseMemory(MemoryModuleType.HOME);
                }
            }
            level.getPoiManager().remove(head);
        }
    }

    public static void restoreHomes(ServerLevel level, PermanentJail jail) {
        for (var slot : jail.slots()) {
            if (slot.bed() == null || !jail.contains(jail.dimension(), slot.bed())) continue;
            var head = bedHead(level, slot.bed());
            if (head == null || !jail.contains(jail.dimension(), head) || level.getPoiManager().getType(head).isPresent())
                continue;
            PoiTypes.forState(level.getBlockState(head)).filter(holder -> holder.is(PoiTypes.HOME))
                    .ifPresent(type -> level.getPoiManager().add(head, type));
        }
    }

    static long lease() {
        try {
            return Math.max(MIN_LEASE_TICKS, McaCrimeConfig.COMMON.arrestEscortTimeoutTicks.get());
        } catch (IllegalStateException notLoaded) {
            return MIN_LEASE_TICKS;
        }
    }

    static double assignedMaxDistance() {
        try {
            return McaCrimeConfig.COMMON.jailAssignedMaxDistance.get();
        } catch (IllegalStateException notLoaded) {
            return 256.0D;
        }
    }

    /** The jail's lock-owning village id for messages. */
    static String describe(PermanentJail jail) {
        return jail.name().isEmpty() ? jail.id().toString().substring(0, 8) : jail.name();
    }

    /** The cells free right now, for diagnostics. */
    public static int freeCells(MinecraftServer server, PermanentJail jail) {
        PermanentJailStore store = store(server);
        if (store == null) {
            return 0;
        }
        return store.admitting(jail) ? availableCells(server, jail, store) : 0;
    }

    static int availableCells(MinecraftServer server, PermanentJail jail, PermanentJailStore store) {
        return capacity(server, jail, store).available();
    }

    /**
     * Unified loaded-only cell health assessment shared by capacity summaries, Warden's Desk cell inspection,
     * and {@code /crime facility inspect}. Never force-loads chunks.
     */
    public enum SlotHealth {
        READY("safe", "OK"),
        UNLOADED("unknown", "UNLOADED"),
        BROKEN_DOOR("door_fault", "BROKEN_DOOR"),
        LOCKED_DOOR("door_locked", "LOCKED_DOOR"),
        BROKEN_BED("bed_fault", "CHECK_BED"),
        OBSTRUCTED_STAND("blocked_stand", "OBSTRUCTED_STAND"),
        BROKEN_ROUTE("broken_route", "BROKEN_ROUTE"),
        INVALID("invalid", "INVALID");

        private final String guiKey;
        private final String inspectTag;

        SlotHealth(String guiKey, String inspectTag) {
            this.guiKey = guiKey;
            this.inspectTag = inspectTag;
        }

        public String guiKey() {
            return guiKey;
        }

        public String inspectTag() {
            return inspectTag;
        }

        public boolean healthy() {
            return this == READY;
        }
    }

    /** Evaluates one cell slot's live physical health without mutating state or force-loading chunks. */
    public static SlotHealth diagnoseSlotHealth(@Nullable ServerLevel level, PermanentJail jail,
                                                PermanentJail.Slot slot) {
        if (level == null || !level.isLoaded(slot.stand())
                || (slot.door() != null && !level.isLoaded(slot.door()))
                || (slot.bed() != null && !level.isLoaded(slot.bed()))) {
            return SlotHealth.UNLOADED;
        }
        if (slot.door() != null && !completeDoor(level, slot.door())) {
            return SlotHealth.BROKEN_DOOR;
        }
        if (!isSlotDoorHealthy(level, slot)) {
            return SlotHealth.LOCKED_DOOR;
        }
        if (!bedReady(level, slot)) {
            return SlotHealth.BROKEN_BED;
        }
        if (!isSlotStandHealthy(level, slot)) {
            return SlotHealth.OBSTRUCTED_STAND;
        }
        if (!isSlotRouteHealthy(level, jail, slot)) {
            return SlotHealth.BROKEN_ROUTE;
        }
        // On retired jails periodic validation does not run, so live physical health governs readiness.
        if (jail.active() && !slot.valid()) {
            return SlotHealth.INVALID;
        }
        return SlotHealth.READY;
    }

    /** Admission, the management page and inspection share one loaded-only assessment. */
    public record Capacity(int available, int occupied, int reserved, int damaged, int unknown, int enabled, int disabled) {
        public Capacity(int available, int occupied, int reserved, int damaged, int unknown, int enabled) {
            this(available, occupied, reserved, damaged, unknown, enabled, 0);
        }

        public String condition(PermanentJailStore store, PermanentJail jail) {
            if (!jail.active()) return jail.state().name();
            if (store.review(jail.id()) != null || store.priority(jail.id()) == PermanentJailStore.Priority.PRIMARY && store.primaryConflict(jail)) return "REVIEW";
            if (store.draining(jail.id())) return "DRAINING";
            if (jail.intakeDeferred()) return "DEFERRED";
            if (damaged > 0) return "DAMAGED";
            if (unknown > 0) return "UNVERIFIED";
            if (enabled == 0) return "NO_CELLS";
            return available == 0 ? "FULL" : "ACTIVE";
        }
    }

    public static Capacity capacity(MinecraftServer server, PermanentJail jail, PermanentJailStore store) {
        long now = server.overworld().getGameTime();
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        int free = 0, occupied = 0, reserved = 0, damaged = 0, unknown = 0, enabled = 0, disabled = 0;
        for (var slot : jail.slots()) {
            var hold = store.at(jail.id(), slot.index(), now);
            boolean incoming = store.incoming(jail.id(), slot.index());
            if (hold != null && hold.occupied()) occupied++;
            else if (hold != null || incoming) reserved++;
            if (slot.disabled()) {
                disabled++;
                continue;
            }
            enabled++;
            SlotHealth health = diagnoseSlotHealth(level, jail, slot);
            if (health == SlotHealth.UNLOADED) {
                unknown++;
            } else if (!health.healthy()) {
                damaged++;
            } else if (hold == null && !incoming) {
                free++;
            }
        }
        return new Capacity(free, occupied, reserved, damaged, unknown, enabled, disabled);
    }

}
