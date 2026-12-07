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
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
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
            return McaCrimeConfig.COMMON.emergencyTemporaryFallback.get();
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

    /**
     * Reserves a free cell for {@code prisoner} in the jurisdiction of {@code from}, or empty. Never under the
     * legacy policy. Atomic: two simultaneous arrests cannot reserve one slot.
     */
    public static Optional<Reserved> reserve(ServerLevel level, UUID prisoner, @Nullable UUID sentenceId, BlockPos from) {
        MinecraftServer server = level.getServer();
        PermanentJailStore store = store(server);
        if (store == null || store.policy() == JailProvisioning.LEGACY_TEMPORARY || !ServerMutationGate.allows(server)) {
            return Optional.empty();
        }
        long now = level.getGameTime();
        store.prune(now);
        Optional<CellOccupancy> held = store.forPrisoner(prisoner, now);
        if (held.isPresent()) {
            PermanentJail jail = store.jail(held.get().jailId());
            PermanentJail.Slot slot = jail == null ? null : jail.slot(held.get().slot());
            if (jail != null && slot != null) {
                return Optional.of(new Reserved(jail, slot, anchorOf(jail, slot)));
            }
            store.release(prisoner);
        }
        for (Candidate candidate : candidates(level, store, from, now)) {
            CellOccupancy row = new CellOccupancy(candidate.jail().id(), candidate.slot().index(), prisoner, sentenceId,
                    false, now, now + lease());
            if (store.claim(row, now)) {
                return Optional.of(new Reserved(candidate.jail(), candidate.slot(), anchorOf(candidate.jail(),
                        candidate.slot())));
            }
        }
        return Optional.empty();
    }

    private record Candidate(PermanentJail jail, PermanentJail.Slot slot, double distance, boolean loaded) {
    }

    /** Free, valid slots of jails serving {@code from}'s jurisdiction, loaded first and nearest first. */
    static List<Candidate> candidates(ServerLevel level, PermanentJailStore store, BlockPos from, long now) {
        ResourceLocation dimension = level.dimension().location();
        OptionalInt village = McaHandles.villageAt(level, from);
        if (village.isEmpty()) {
            village = McaHandles.nearestVillageId(level, from, 64);
        }
        double ceiling = assignedMaxDistance();
        List<Candidate> out = new ArrayList<>();
        for (PermanentJail jail : store.jails()) {
            if (!jail.active() || !jail.dimension().equals(dimension)) {
                continue;
            }
            boolean jurisdiction = village.isPresent() ? jail.villageId() == village.getAsInt()
                    : ceiling <= 0.0D || jail.entrance().distSqr(from) <= ceiling * ceiling;
            if (!jurisdiction) {
                continue;
            }
            for (PermanentJail.Slot slot : jail.slots()) {
                if (!slot.valid() || store.at(jail.id(), slot.index(), now) != null) {
                    continue;
                }
                boolean loaded = level.isLoaded(slot.stand());
                if (loaded && SafeCustodyDestination.validate(level, slot.stand(), 1).isEmpty()) {
                    continue; // something is in the way right now; the validation pass decides if it is broken
                }
                out.add(new Candidate(jail, slot, slot.stand().distSqr(from), loaded));
            }
        }
        out.sort(Comparator.<Candidate, Boolean>comparing(c -> !c.loaded()).thenComparingDouble(Candidate::distance));
        return out;
    }

    static JailAnchor anchorOf(PermanentJail jail, PermanentJail.Slot slot) {
        return new JailAnchor(slot.stand(), jail.dimension(), 1);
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
        store.update(row.occupy(sentenceId));
        PermanentJail jail = store.jail(row.jailId());
        PermanentJail.Slot slot = jail == null ? null : jail.slot(row.slot());
        if (jail != null && slot != null) {
            setDoor(server, jail, slot, false, true);
        }
        return true;
    }

    /** Whether {@code prisoner} holds a permanent cell (reserved or occupied). */
    public static boolean holds(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        PermanentJailStore store = store(server);
        return store != null && prisoner != null
                && store.forPrisoner(prisoner, server.overworld().getGameTime()).isPresent();
    }

    /**
     * Frees whatever cell {@code prisoner} holds after an escape, a death or an abandoned booking, exactly like
     * {@link #releaseFor} but without moving anybody (0.9.4): the escapee is wherever they ran to, and walking them
     * to the entrance would be a free ride out of the building.
     */
    public static boolean vacateOnEscape(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        return release(server, prisoner, false);
    }

    /**
     * Releases whatever cell {@code prisoner} holds, exactly once: the door is unlocked and opened, and a prisoner
     * still inside is walked out to the entrance. Safe for somebody who holds nothing. The building stays.
     */
    public static boolean releaseFor(@Nullable MinecraftServer server, @Nullable UUID prisoner) {
        return release(server, prisoner, true);
    }

    private static boolean release(@Nullable MinecraftServer server, @Nullable UUID prisoner, boolean moveOccupant) {
        PermanentJailStore store = store(server);
        if (store == null || prisoner == null) {
            return false;
        }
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
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (!moveOccupant || level == null || !row.occupied()) {
            return true;
        }
        Entity inside = server.getPlayerList().getPlayer(prisoner);
        if (inside == null) {
            inside = level.getEntity(prisoner);
        }
        if (inside != null && inside.level() == level && jail.contains(jail.dimension(), inside.blockPosition())) {
            BlockPos exit = boundedExit(level, jail.entrance(), jail.min().getY() - 1, jail.max().getY(), inside);
            if (exit != null) {
                if (inside instanceof ServerPlayer player) {
                    player.teleportTo(level, exit.getX() + 0.5D, exit.getY(), exit.getZ() + 0.5D, player.getYRot(),
                            player.getXRot());
                } else {
                    inside.teleportTo(exit.getX() + 0.5D, exit.getY(), exit.getZ() + 0.5D);
                }
            }
            // No safe exit: the door is open, which is a way out the prisoner can walk themselves.
        }
        return true;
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
        Reserved reserved = reserve(searchIn, player.getUUID(), jail.getSentenceId(), from).orElse(null);
        if (reserved == null && searchIn != here) {
            reserved = reserve(here, player.getUUID(), jail.getSentenceId(), player.blockPosition()).orElse(null);
        }
        if (reserved == null) {
            return false;
        }
        JailAnchor anchor = reserved.anchor();
        JailState copy = jail.copy();
        copy.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        if (!JailService.teleportToAnchor(player, copy)) {
            vacateOnEscape(server, player.getUUID());
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        onArrived(server, player.getUUID(), jail.getSentenceId());
        dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1, jail.getJailAnchor(), jail.getJailDim()));
        CrimeNetwork.sendSelfStatus(player);
        player.sendSystemMessage(Component.translatable("mcacrime.jail.rehomed"));
        return true;
    }

    /** Returns the active permanent jail owning {@code anchor} in {@code dim}, if any. */
    public static Optional<PermanentJail> jailContainingSlot(@Nullable MinecraftServer server,
                                                             @Nullable ResourceLocation dim,
                                                             @Nullable BlockPos anchor) {
        PermanentJailStore store = store(server);
        if (store == null || dim == null || anchor == null) {
            return Optional.empty();
        }
        for (PermanentJail pj : store.jails()) {
            if (!pj.active() || !dim.equals(pj.dimension())) {
                continue;
            }
            for (PermanentJail.Slot slot : pj.slots()) {
                if (slot.valid() && slot.stand().equals(anchor)) {
                    return Optional.of(pj);
                }
            }
        }
        return Optional.empty();
    }

    /** Whether {@code pos} is the standing place of a permanent cell in {@code dimension}. */
    public static boolean isPermanentAnchor(@Nullable MinecraftServer server, @Nullable ResourceLocation dimension,
                                            @Nullable BlockPos pos) {
        PermanentJailStore store = store(server);
        if (store == null || dimension == null || pos == null) {
            return false;
        }
        for (PermanentJail jail : store.jails()) {
            if (jail.dimension().equals(dimension)) {
                for (PermanentJail.Slot slot : jail.slots()) {
                    if (slot.stand().equals(pos)) {
                        return true;
                    }
                }
            }
        }
        return false;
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
        for (PermanentJail jail : store.jails()) {
            if (!jail.dimension().equals(dimension)) {
                continue;
            }
            for (PermanentJail.Slot slot : jail.slots()) {
                if (slot.stand().equals(stand)) {
                    return Optional.ofNullable(slot.door());
                }
            }
        }
        return Optional.empty();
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
        Reserved reserved = reserve(here, player.getUUID(), jail.getSentenceId(), searchFrom).orElse(null);
        if (reserved == null) {
            return false;
        }
        JailAnchor anchor = reserved.anchor();
        JailState moved = jail.copy();
        moved.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        if (!JailService.teleportToAnchor(player, moved)) {
            vacateOnEscape(server, player.getUUID());
            return false;
        }
        jail.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        jail.setEscaped(false);
        onArrived(server, player.getUUID(), jail.getSentenceId());
        dev.otectus.mcacrime.captivity.CustodyService.transferLawfulCustody(server, player.getUUID(),
                dev.otectus.mcacrime.captivity.CustodyOwner.jail(-1, jail.getJailAnchor(), jail.getJailDim()));
        CrimeNetwork.sendSelfStatus(player);
        return true;
    }

    /** What the NPC confinement check found in a permanent cell. */
    public enum Confinement { NOT_HERE, HELD, RETURNED, ESCAPED }

    /**
     * The villager half of permanent-cell confinement: inside the cell is held; outside with the door open or gone
     * is an escape; outside with the door shut (somebody dug through, a shove) is a return to the cell.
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
        if (dev.otectus.mcacrime.jail.JailRegion.contains(slot.stand(), 1, jail.dimension(), held.blockPosition(),
                level.dimension().location())) {
            return Confinement.HELD;
        }
        boolean breached = slot.door() == null || !level.isLoaded(slot.door())
                || !(level.getBlockState(slot.door()).getBlock() instanceof CellDoorBlock)
                || level.getBlockState(slot.door()).getValue(DoorBlock.OPEN);
        if (breached) {
            return Confinement.ESCAPED;
        }
        BlockPos back = SafeCustodyDestination.validate(level, slot.stand(), 1).orElse(null);
        if (back != null) {
            dev.otectus.mcacrime.compat.McaCompat.stopModNavigation(held);
            held.teleportTo(back.getX() + 0.5D, back.getY(), back.getZ() + 0.5D);
        }
        return Confinement.RETURNED;
    }

    /** Shuts or opens a slot's door and locks or unlocks its lock, where the chunk is loaded. */
    static void setDoor(MinecraftServer server, PermanentJail jail, PermanentJail.Slot slot, boolean open,
                        boolean locked) {
        if (slot.door() == null) {
            return;
        }
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (level == null || !level.isLoaded(slot.door())) {
            return;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        LockTarget target = LockTargetNormalizer.forBlock(level, level.dimension().location(), slot.door());
        LockRecord lock = LockService.at(data, target).orElse(null);
        if (lock != null) {
            LockService.setLocked(data, lock.lockId(), locked);
        }
        BlockState state = level.getBlockState(slot.door());
        if (state.getBlock() instanceof DoorBlock door && state.hasProperty(DoorBlock.OPEN)) {
            door.setOpen(null, level, state, slot.door(), open);
        }
    }

    // --- registration -------------------------------------------------------------------------------------------

    /** Why a registration was refused, or null. */
    public record Registration(@Nullable PermanentJail jail, String refusalKey) {
    }

    /**
     * Registers a jail players built inside {@code from}..{@code to} (0.8.0 review E1): every bunk (or vanilla bed)
     * with one of this mod's cell doors within two blocks is a cell, and the prisoner stands beside it. Never
     * built on, never demolished.
     */
    public static Registration register(ServerLevel level, BlockPos from, BlockPos to, String name,
                                        PermanentJail.Origin origin) {
        BlockPos min = new BlockPos(Math.min(from.getX(), to.getX()), Math.min(from.getY(), to.getY()),
                Math.min(from.getZ(), to.getZ()));
        BlockPos max = new BlockPos(Math.max(from.getX(), to.getX()), Math.max(from.getY(), to.getY()),
                Math.max(from.getZ(), to.getZ()));
        if ((long) (max.getX() - min.getX() + 1) * (max.getY() - min.getY() + 1) * (max.getZ() - min.getZ() + 1)
                > 32L * 16L * 32L) {
            return new Registration(null, "mcacrime.facility.register.too_big");
        }
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (!level.isLoaded(pos)) {
                return new Registration(null, "mcacrime.facility.register.not_loaded");
            }
        }
        PermanentJailStore store = store(level.getServer());
        if (store == null || !ServerMutationGate.allows(level.getServer())) {
            return new Registration(null, "mcacrime.facility.read_only");
        }
        for (PermanentJail other : store.jails()) {
            if (other.dimension().equals(level.dimension().location()) && overlaps(other.min(), other.max(), min, max)) {
                return new Registration(null, "mcacrime.facility.register.overlaps");
            }
        }
        List<PermanentJail.Slot> slots = scanSlots(level, min, max);
        if (slots.isEmpty()) {
            return new Registration(null, "mcacrime.facility.register.no_cells");
        }
        BlockPos center = new BlockPos((min.getX() + max.getX()) / 2, min.getY(), (min.getZ() + max.getZ()) / 2);
        OptionalInt village = McaHandles.villageAt(level, center);
        if (village.isEmpty()) {
            village = McaHandles.nearestVillageId(level, center, 64);
        }
        BlockPos entrance = entranceFor(level, min, max).orElse(null);
        if (entrance == null) {
            return new Registration(null, "mcacrime.facility.register.no_exit");
        }
        PermanentJail jail = new PermanentJail(UUID.randomUUID(), level.dimension().location(), village.orElse(-1),
                origin, min, max, entrance, slots, 0, PermanentJail.State.ACTIVE, name, level.getGameTime(), List.of());
        if (!store.put(jail)) {
            return new Registration(null, "mcacrime.facility.full");
        }
        ensureLocks(level, jail);
        if (village.isPresent()) {
            store.markProvisioned(villageKey(jail.dimension(), village.getAsInt()));
        }
        return new Registration(jail, "");
    }

    static boolean overlaps(BlockPos aMin, BlockPos aMax, BlockPos bMin, BlockPos bMax) {
        return aMin.getX() <= bMax.getX() && aMax.getX() >= bMin.getX() && aMin.getY() <= bMax.getY()
                && aMax.getY() >= bMin.getY() && aMin.getZ() <= bMax.getZ() && aMax.getZ() >= bMin.getZ();
    }

    /** Cells inside the bounds: a bunk's foot (or a vanilla bed's foot) with a cell door within two blocks. */
    static List<PermanentJail.Slot> scanSlots(ServerLevel level, BlockPos min, BlockPos max) {
        List<PermanentJail.Slot> slots = new ArrayList<>();
        List<BlockPos> doors = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof CellDoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) {
                doors.add(pos.immutable());
            }
        }
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (slots.size() >= PermanentJail.MAX_SLOTS) {
                break;
            }
            BlockState state = level.getBlockState(pos);
            boolean foot = state.getBlock() instanceof BunkBlock && state.getValue(BunkBlock.PART) == BedPart.FOOT
                    || state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.FOOT;
            if (!foot) {
                continue;
            }
            BlockPos bed = pos.immutable();
            BlockPos door = doors.stream().filter(d -> d.distManhattan(bed) <= 3)
                    .min(Comparator.comparingInt(d -> d.distManhattan(bed))).orElse(null);
            if (door == null) {
                continue;
            }
            BlockPos stand = standBeside(level, min, max, bed, door);
            if (stand != null) {
                slots.add(new PermanentJail.Slot(slots.size(), stand, door, true));
            }
        }
        return slots;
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

    /** The nearest safe standing place just outside the bounds, for released prisoners. */
    static Optional<BlockPos> entranceFor(ServerLevel level, BlockPos min, BlockPos max) {
        BlockPos center = new BlockPos((min.getX() + max.getX()) / 2, min.getY(), (min.getZ() + max.getZ()) / 2);
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int x = min.getX() - 2; x <= max.getX() + 2; x++) {
            for (int z = min.getZ() - 2; z <= max.getZ() + 2; z++) {
                boolean outside = x < min.getX() || x > max.getX() || z < min.getZ() || z > max.getZ();
                if (!outside) {
                    continue;
                }
                BlockPos probe = new BlockPos(x, min.getY(), z);
                Optional<BlockPos> stand = SafeCustodyDestination.validate(level, probe, 3);
                if (stand.isPresent() && stand.get().distSqr(center) < bestDistance) {
                    bestDistance = stand.get().distSqr(center);
                    best = stand.get();
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** Gives every cell door a lock that belongs to nobody but the jail, if it has none. */
    static void ensureLocks(ServerLevel level, PermanentJail jail) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        for (PermanentJail.Slot slot : jail.slots()) {
            if (slot.door() == null || !level.isLoaded(slot.door())) {
                continue;
            }
            LockTarget target = LockTargetNormalizer.forBlock(level, level.dimension().location(), slot.door());
            if (LockService.at(data, target).isEmpty()) {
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
        List<PermanentJail> jails = store.jails();
        if (jails.isEmpty()) {
            return;
        }
        PermanentJail jail = jails.get(Math.floorMod(validationCursor++, jails.size()));
        ServerLevel level = JailService.resolveLevel(server, jail.dimension());
        if (level == null) {
            return; // unloaded dimension: unknown, not destroyed
        }
        if (jail.state() == PermanentJail.State.BUILDING) {
            JailCommissioning.recover(level, store, jail);
            return;
        }
        if (!jail.active()) {
            return;
        }
        List<PermanentJail.Slot> next = new ArrayList<>();
        boolean changed = false;
        for (PermanentJail.Slot slot : jail.slots()) {
            if (!level.isLoaded(slot.stand()) || slot.door() != null && !level.isLoaded(slot.door())) {
                next.add(slot);
                continue;
            }
            boolean doorOk = slot.door() == null || level.getBlockState(slot.door()).getBlock() instanceof CellDoorBlock;
            boolean standOk = SafeCustodyDestination.validate(level, slot.stand(), 0).isPresent()
                    || store.at(jail.id(), slot.index(), now) != null; // an occupant standing there blocks nothing
            boolean valid = doorOk && standOk;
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
        if (changed) {
            store.put(jail.withSlots(next));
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
        long now = server.overworld().getGameTime();
        int free = 0;
        for (PermanentJail.Slot slot : jail.slots()) {
            if (slot.valid() && store.at(jail.id(), slot.index(), now) == null) {
                free++;
            }
        }
        return free;
    }

}
