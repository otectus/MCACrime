package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.locks.LockInteractions;
import dev.otectus.mcacrime.locks.LockRecord;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTarget;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** A short desk loan belongs to one connection and one physical ring. Never mint a copyable binding. */
public final class PrisonKeys {
    private PrisonKeys() {}

    record Door(int slot, LockTarget target, long revision, UUID operation) {
        boolean matches(LockRecord lock) {
            return lock.owner() == null && target.equals(lock.target()) && revision == lock.bindingRevision();
        }
    }

    private record Loan(UUID jail, PrisonAuthority.Role role, int commission, long issued,
                        WeakReference<ItemStack> ring, Map<UUID, Door> doors) {}
    private static final Map<ServerPlayer, Loan> loans = new WeakHashMap<>();

    static void revoke(MinecraftServer server, UUID jail) {
        loans.entrySet().removeIf(e -> e.getKey() == null || e.getKey().serverLevel().getServer() == server
                && e.getValue().jail().equals(jail));
    }

    private static int commission(ServerPlayer actor) {
        var duty = GuardService.onDuty(actor);
        return duty == null ? -1 : duty.revision();
    }

    private static boolean eligible(ServerPlayer actor, PermanentJail jail, PrisonAuthority.Role role) {
        var server = actor.serverLevel().getServer();
        return jail != null && jail.active() && actor.level().dimension().location().equals(jail.dimension())
                && ServerMutationGate.allows(server) && !CrimeWorldData.get(server).isCaptive(actor.getUUID())
                && (role == PrisonAuthority.Role.OPERATOR || role == PrisonAuthority.Role.MAYOR
                || role == PrisonAuthority.Role.GUARD)
                && PrisonAuthority.role(actor, jail.dimension(), jail.villageId()) == role;
    }

    private static LockRecord door(ServerPlayer actor, PermanentJail jail, PermanentJail.Slot slot) {
        var level = actor.serverLevel();
        if (slot == null || !slot.valid() || slot.door() == null || !jail.contains(jail.dimension(), slot.door())
                || !PermanentJails.isSlotDoorHealthy(level, slot)) return null;
        var target = LockTargetNormalizer.forBlock(level, jail.dimension(), slot.door());
        var lock = LockService.at(CrimeWorldData.get(level.getServer()), target).orElse(null);
        if (lock == null || lock.owner() != null || !lock.target().equals(target)
                || lock.authorityVillage() != 0 && lock.authorityVillage() != jail.villageId()) return null;
        return lock;
    }

    public static boolean desk(ServerPlayer actor, BlockPos pos) {
        var ring = actor.getMainHandItem();
        if (!LockInteractions.isKeyRing(ring) || !McaCrimeConfig.COMMON.prisonKeys.get()) return false;
        loans.remove(actor);
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (store != null && actor.blockPosition().closerThan(pos, 8)
                && actor.level().getBlockState(pos).getBlock() instanceof dev.otectus.mcacrime.block.WardensDeskBlock) {
            var dim = actor.level().dimension().location();
            var sites = store.jailsIn(dim).stream()
                    .filter(j -> j.active()
                            && (j.contains(dim, pos) || JailerDuty.deskDistance(j, pos) <= 256.0D))
                    .limit(2).toList();
            if (sites.size() == 1) {
                var jail = sites.get(0);
                var role = PrisonAuthority.role(actor, jail.dimension(), jail.villageId());
                if (eligible(actor, jail, role)) {
                    Map<UUID, Door> doors = new HashMap<>();
                    for (var slot : jail.slots()) {
                        UUID job = role == PrisonAuthority.Role.GUARD
                                ? PrisonTransfers.doorOperation(actor, store, jail, slot.index()) : null;
                        if (role == PrisonAuthority.Role.GUARD && job == null) continue;
                        var lock = door(actor, jail, slot);
                        if (lock != null) doors.put(lock.lockId(), new Door(slot.index(), lock.target(),
                                lock.bindingRevision(), job));
                    }
                    if (!doors.isEmpty()) {
                        loans.put(actor, new Loan(jail.id(), role, commission(actor), server.overworld().getGameTime(),
                                new WeakReference<>(ring), doors));
                        actor.sendSystemMessage(Component.translatable("mcacrime.prison.keys", jail.name(), doors.size()));
                        return true;
                    }
                }
            }
        }
        actor.sendSystemMessage(Component.translatable("mcacrime.prison.keys.denied"));
        return true;
    }

    private static boolean current(ServerPlayer actor, Loan loan, PermanentJail jail, long now) {
        return now >= loan.issued() && now - loan.issued() < 1200 && McaCrimeConfig.COMMON.prisonKeys.get()
                && loan.ring().get() == actor.getMainHandItem() && LockInteractions.isKeyRing(actor.getMainHandItem())
                && eligible(actor, jail, loan.role())
                && (loan.role() != PrisonAuthority.Role.GUARD || loan.commission() == commission(actor));
    }

    static void tick(MinecraftServer server, PermanentJailStore store, long now) {
        loans.entrySet().removeIf(entry -> {
            var actor = entry.getKey();
            var loan = entry.getValue();
            return actor == null || actor.serverLevel().getServer() == server
                    && (actor.isRemoved() || !current(actor, loan, store.jail(loan.jail()), now));
        });
    }

    /** Pin the exact facility and slot so retirement, resurvey and re-registration cancel an attempt. */
    public record Cell(UUID jail, int index) {
        public boolean current(ServerPlayer actor, LockRecord lock) {
            var store = PermanentJails.store(actor.serverLevel().getServer());
            var site = store == null ? null : store.jail(jail);
            return site != null && site.active() && site.dimension().equals(actor.level().dimension().location())
                    && lock.equals(door(actor, site, site.slot(index)));
        }
    }

    public static Cell registeredDoor(ServerPlayer actor, LockRecord lock) {
        if (lock == null || lock.owner() != null || lock.target().pos() == null
                || !actor.level().dimension().location().equals(lock.target().dimension())) return null;
        var store = PermanentJails.store(actor.serverLevel().getServer());
        if (store == null) return null;
        Cell found = null;
        for (var site : store.jailsIn(lock.target().dimension())) {
            if (!site.active() || !site.contains(site.dimension(), lock.target().pos())) continue;
            for (var slot : site.slots()) {
                if (!lock.target().pos().equals(slot.door()) || !lock.equals(door(actor, site, slot))) continue;
                if (found != null) return null;
                found = new Cell(site.id(), slot.index());
            }
        }
        return found;
    }

    /** Handle both vanilla iron doors and Crime cell doors before their distinct item routing. */
    public static boolean useDoor(ServerPlayer actor, ItemStack ring, BlockPos pos) {
        if (!loans.containsKey(actor) || !LockInteractions.isKeyRing(ring)) return false;
        var level = actor.serverLevel();
        var lock = dev.otectus.mcacrime.locks.LockProtection.lockAt(level, pos).orElse(null);
        if (!permits(actor, ring, lock)) return false;
        var lower = lock.target().pos();
        var state = level.getBlockState(lower);
        if (!(state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door)) return false;
        boolean close = state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN);
        if (close && !level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new net.minecraft.world.phys.AABB(lower).expandTowards(0, 1, 0)).isEmpty()) {
            actor.displayClientMessage(Component.translatable("mcacrime.prison.keys.blocked"), true);
            return true;
        }
        if (LockService.setLocked(CrimeWorldData.get(level.getServer()), lock.lockId(), close).isPresent()) {
            door.setOpen(actor, level, state, lower, !close);
            actor.displayClientMessage(Component.translatable(close ? "mcacrime.lock.locked_now"
                    : "mcacrime.lock.unlocked_now", state.getBlock().getName()), true);
        }
        return true;
    }

    private static boolean permits(ServerPlayer actor, ItemStack ring, LockRecord lock) {
        var loan = loans.get(actor);
        if (loan == null || lock == null || ring != loan.ring().get()) return false;
        var door = loan.doors().get(lock.lockId());
        if (door == null) return false;
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        var jail = store == null ? null : store.jail(loan.jail());
        if (!current(actor, loan, jail, server.overworld().getGameTime())) {
            loans.remove(actor);
            return false;
        }
        if (!door.matches(lock) || !lock.equals(door(actor, jail, jail.slot(door.slot())))
                || door.operation() != null && !door.operation().equals(
                PrisonTransfers.doorOperation(actor, store, jail, door.slot()))) {
            loan.doors().remove(lock.lockId());
            return false;
        }
        return actor.blockPosition().closerThan(door.target().pos(), 8);
    }

    /** A patrol or investigation never authorizes all locks in a jail. */
    public static boolean escortDoor(ServerPlayer actor, ResourceLocation dimension, BlockPos pos) {
        var level = actor.serverLevel();
        if (!level.dimension().location().equals(dimension) || !level.isLoaded(pos)
                || !actor.blockPosition().closerThan(pos, 8) || GuardService.onDuty(actor) == null) return false;
        var store = PermanentJails.store(level.getServer());
        if (store == null) return false;
        var target = LockTargetNormalizer.forBlock(level, dimension, pos);
        for (var jail : store.jailsIn(dimension)) {
            if (!jail.contains(dimension, pos) || !eligible(actor, jail, PrisonAuthority.Role.GUARD)) continue;
            for (var slot : jail.slots()) {
                if (slot.door() == null || !slot.door().equals(target.pos())
                        || PrisonTransfers.doorOperation(actor, store, jail, slot.index()) == null) continue;
                var lock = door(actor, jail, slot);
                if (lock != null && lock.target().equals(target)) return true;
            }
        }
        return false;
    }
}
