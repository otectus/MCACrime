package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.ai.CrimeNavigation;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.jail.JailConstructionPolicy;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.SafeCustodyDestination;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.locks.LockTargetNormalizer;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** A player with authority at both prisons walks one prisoner at a time. Queued prisoners remain in normal confinement. */
public final class PrisonTransfers {
    private PrisonTransfers() {}

    private static void updatePlayer(ServerPlayer player, JailState sentence, dev.otectus.mcacrime.jail.JailAnchor anchor) {
        sentence.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        var arrest = dev.otectus.mcacrime.enforcement.ArrestStates.of(player);
        if (arrest != null && sentence.getSentenceId().equals(arrest.getSentenceId())) arrest.setAnchor(anchor);
    }

    /** Recover a split player/world save only when custody and the occupied row agree on the same term. */
    public static void reconcileOnLogin(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) return;
        var id = player.getUUID();
        var row = store.forPrisoner(id, server.overworld().getGameTime()).orElse(null);
        if (row == null || !row.occupied() || store.transfer(id) != null) return;
        var record = CrimeWorldData.get(server).getCustody(id);
        JailState sentence = CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null);
        if (sentence == null || sentence.isEscaped() || sentence.isTemporaryCell() || !lawful(record, row)
                || !row.sentenceId().equals(sentence.getSentenceId())) return;
        var jail = store.jail(row.jailId());
        var cell = jail == null ? null : jail.slot(row.slot());
        if (cell == null || !jail.active() || !cell.valid() || !jail.dimension().equals(record.getHoldDim())
                || !cell.stand().equals(record.getHoldPos()) || !jail.dimension().equals(sentence.getJailDim())
                || cell.stand().equals(sentence.getJailAnchor())) return;
        var anchor = PermanentJails.anchorOf(jail, cell);
        var copy = sentence.copy();
        copy.reanchor(anchor.pos(), anchor.dim(), anchor.radius(), false);
        if (JailService.teleportToAnchor(player, copy)) {
            updatePlayer(player, sentence, anchor);
            CrimeNetwork.sendSelfStatus(player);
        }
    }

    /** Somebody who answers for both ends. A title is asked for again on every step of the walk. */
    static boolean escort(ServerPlayer actor, PermanentJail from, PermanentJail to) {
        return actor.hasPermissions(3) && actor.isAlive() && !actor.isSpectator()
                || PrisonAuthority.may(actor, from, PrisonAuthority.Power.TRANSFER)
                && PrisonAuthority.may(actor, to, PrisonAuthority.Power.TRANSFER);
    }

    private static boolean lawful(CustodyRecord record, CellOccupancy row) {
        return record != null && record.isLawful() && !record.isInRecovery()
                && record.getOwner().type() == CustodyOwnerType.JAIL && row.sentenceId() != null
                && row.sentenceId().equals(record.getSentenceId());
    }

    private static boolean ready(ServerLevel level, PermanentJail.Slot slot) {
        if (slot == null || !slot.valid() || slot.disabled() || slot.door() == null || !slot.hasBounds()
                || !level.isLoaded(slot.stand()) || !level.isLoaded(slot.door())
                || !level.hasChunksAt(slot.min(), slot.max()) || !PermanentJails.isSlotDoorHealthy(level, slot)
                || !PermanentJails.isSlotStandHealthy(level, slot) || !PermanentJails.bedReady(level, slot)) return false;
        var target = LockTargetNormalizer.forBlock(level, level.dimension().location(), slot.door());
        return LockService.at(CrimeWorldData.get(level.getServer()), target)
                .filter(lock -> lock.owner() == null && !lock.keyInitialized()).isPresent();
    }

    public static int queue(ServerPlayer actor, PermanentJail from, PermanentJail to, int selected) {
        var level = actor.serverLevel();
        var server = level.getServer();
        var store = PermanentJails.store(server);
        if (store == null || !escort(actor, from, to) || !ServerMutationGate.allows(server)
                || !from.active() || !from.equals(store.jail(from.id())) || !store.admitting(to)
                || !from.dimension().equals(level.dimension().location()) || !from.dimension().equals(to.dimension())
                || !actor.blockPosition().closerThan(from.entrance(), 32)) return 0;
        long now = server.overworld().getGameTime();
        var data = CrimeWorldData.get(server);
        int count = 0;
        store.prune(now);
        var free = to.slots().stream().filter(slot -> !store.incoming(to.id(), slot.index())
                && store.at(to.id(), slot.index(), now) == null && ready(level, slot)).limit(16).toList();
        for (var cell : from.slots()) {
            if (count >= free.size()) break;
            if (selected >= 0 && selected != cell.index()) continue;
            var row = store.at(from.id(), cell.index(), now);
            if (row == null || !row.occupied() || store.transfer(row.prisoner()) != null || !ready(level, cell)) continue;
            var record = data.getCustody(row.prisoner());
            var dest = free.get(count);
            if (!lawful(record, row) || !JailConstructionPolicy.allows(level,
                    List.of(cell.door(), cell.stand(), dest.door(), dest.stand()))) continue;
            var job = store.schedule(actor.getUUID(), record.getCustodyId(), record.getGeneration(), row, to, dest.index(), now);
            if (job != null) {
                count++;
                notify(server, job, "queued");
            }
        }
        return count;
    }

    private static void notify(MinecraftServer server, PrisonTransfer job, String outcome) {
        var actor = server.getPlayerList().getPlayer(job.escort());
        var entry = new PrisonRecords.Entry(server.overworld().getGameTime(), job.escort(),
                actor == null ? "" : actor.getGameProfile().getName(), "transfer_" + outcome,
                job.operation() + " · " + job.origin().key() + " → " + job.target());
        var records = PrisonRecords.of(server);
        records.log(job.origin().jailId(), entry);
        records.log(job.destination(), entry);
        if (actor != null) actor.sendSystemMessage(Component.translatable(
                "mcacrime.transfer." + outcome, job.operation().toString(), job.origin().slot(), job.slot()));
        McaCrime.LOGGER.info("Prison transfer {} operation={} actor={} origin={} destination={}",
                outcome, job.operation(), job.escort(), job.origin().key(), job.target());
    }

    /** Only the two doors of a live, physically linked escort. A queue entry grants no access. */
    static UUID doorOperation(ServerPlayer actor, PermanentJailStore store, PermanentJail jail, int slot) {
        var server = actor.serverLevel().getServer();
        long now = server.overworld().getGameTime();
        if (store.policy() == JailProvisioning.LEGACY_TEMPORARY) return null;
        for (var job : store.transfers()) {
            if (!job.escort().equals(actor.getUUID()) || job.tether() == null
                    || now < job.started() || now >= job.expires()) continue;
            var origin = job.origin();
            if (!(origin.jailId().equals(jail.id()) && origin.slot() == slot)
                    && !(job.destination().equals(jail.id()) && job.slot() == slot)) continue;
            var from = store.jail(origin.jailId());
            var to = store.jail(job.destination());
            var record = CrimeWorldData.get(server).getCustody(job.prisoner());
            if (from != null && from.active() && to != null && store.admitting(to)
                    && origin.equals(store.at(origin.jailId(), origin.slot(), now))
                    && lawful(record, origin) && job.custody().equals(record.getCustodyId())
                    && job.generation() == record.getGeneration() && escort(actor, from, to)
                    && linked(server, job)) return job.operation();
        }
        return null;
    }

    private static boolean linked(MinecraftServer server, PrisonTransfer job) {
        return job.tether() != null && TetherService.active(CrimeWorldData.get(server), job.prisoner())
                .filter(lead -> job.tether().equals(lead.id()) && job.escort().equals(lead.holder())).isPresent();
    }

    public static boolean walking(MinecraftServer server, UUID prisoner) {
        var store = PermanentJails.store(server);
        var job = store == null ? null : store.transfer(prisoner);
        return job != null && job.tether() != null && server.overworld().getGameTime() < job.expires()
                && linked(server, job);
    }

    public static boolean cancel(ServerPlayer actor, UUID operation) {
        var server = actor.serverLevel().getServer();
        var store = PermanentJails.store(server);
        if (store == null || !ServerMutationGate.allows(server)) return false;
        for (var job : store.transfers()) {
            if (job.operation().equals(operation)) {
                if (!escort(actor, store.jail(job.origin().jailId()), store.jail(job.destination()))) return false;
                abort(server, store, job, true);
                return store.transfer(job.prisoner()) == null;
            }
        }
        return false;
    }

    static void abort(MinecraftServer server, PermanentJailStore store, PrisonTransfer job, boolean rollback) {
        if (!store.cancel(job)) return;
        if (job.tether() != null) {
            var jail = store.jail(job.origin().jailId());
            var level = jail == null ? null : JailService.resolveLevel(server, jail.dimension());
            var cell = jail == null ? null : jail.slot(job.origin().slot());
            var record = CrimeWorldData.get(server).getCustody(job.prisoner());
            if (rollback && level != null && ready(level, cell) && lawful(record, job.origin())
                    && job.custody().equals(record.getCustodyId()) && job.generation() == record.getGeneration()
                    && level.getEntity(job.prisoner()) instanceof LivingEntity held && held.isAlive()
                    && !cell.containsPosition(held.position())) {
                PermanentJails.resolveSlotStand(level, cell, held).ifPresent(pos ->
                        held.teleportTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D));
            }
            finish(server, store, job, false);
        }
        notify(server, job, "cancelled");
    }

    private static void finish(MinecraftServer server, PermanentJailStore store, PrisonTransfer job, boolean arrived) {
        if (linked(server, job)) TetherService.endEscort(server, job.prisoner(), TetherService.DetachReason.ADMINISTRATIVE);
        var from = store.jail(job.origin().jailId());
        var to = store.jail(job.destination());
        if (from != null && from.slot(job.origin().slot()) != null)
            PermanentJails.setDoor(server, from, from.slot(job.origin().slot()), false, !arrived);
        if (to != null && to.slot(job.slot()) != null)
            PermanentJails.setDoor(server, to, to.slot(job.slot()), false, arrived);
    }

    static void tick(MinecraftServer server, PermanentJailStore store, long now) {
        var busy = new HashSet<UUID>();
        var jobs = store.transfers();
        for (var job : jobs) if (job.tether() != null) busy.add(job.escort());
        for (var job : jobs) {
            if (!job.equals(store.transfer(job.prisoner()))) continue;
            if (now < job.started() || now >= job.expires()) {
                abort(server, store, job, true);
                continue;
            }
            if (job.tether() == null && !busy.add(job.escort())) continue;
            advance(server, store, job, now);
        }
    }

    private static void advance(MinecraftServer server, PermanentJailStore store, PrisonTransfer job, long now) {
        var from = store.jail(job.origin().jailId());
        var to = store.jail(job.destination());
        var actor = server.getPlayerList().getPlayer(job.escort());
        var record = CrimeWorldData.get(server).getCustody(job.prisoner());
        if (from == null || to == null || !from.active() || !store.admitting(to)
                || store.policy() == JailProvisioning.LEGACY_TEMPORARY || !lawful(record, job.origin())
                || !job.custody().equals(record.getCustodyId()) || record.getGeneration() != job.generation()
                || actor != null && !escort(actor, from, to)) {
            abort(server, store, job, true);
            return;
        }
        var level = JailService.resolveLevel(server, from.dimension());
        var origin = from.slot(job.origin().slot());
        var target = to.slot(job.slot());
        if (level == null || actor == null || actor.level() != level
                || !(level.getEntity(job.prisoner()) instanceof LivingEntity held) || !held.isAlive()
                || !ready(level, origin) || !ready(level, target) || actor.distanceToSqr(held) > 100) {
            if (job.tether() != null) abort(server, store, job, true);
            return;
        }
        JailState sentence = held instanceof ServerPlayer player
                ? CrimeCapabilities.get(player).map(PlayerCrimeData::getJail).orElse(null) : null;
        if (held instanceof ServerPlayer && (sentence == null || sentence.isEscaped()
                || !job.origin().sentenceId().equals(sentence.getSentenceId()) || !from.dimension().equals(sentence.getJailDim())
                || !origin.containsInterior(sentence.getJailAnchor())) || !origin.containsInterior(record.getHoldPos())) {
            abort(server, store, job, false);
            return;
        }
        if (job.tether() == null) {
            if (!origin.containsPosition(held.position())
                    || actor.distanceToSqr(held) > 36
                    || Math.abs(actor.getBlockY() - held.getBlockY()) > 2
                    || !JailConstructionPolicy.allows(level, List.of(origin.door(), target.door()))) return;
            if (TetherService.active(CrimeWorldData.get(server), job.prisoner()).isPresent()) return;
            var lead = TetherService.escort(actor, held).orElse(null);
            if (lead == null) return;
            if (!store.start(job, lead.id(), now)) {
                TetherService.endEscort(server, job.prisoner(), TetherService.DetachReason.ADMINISTRATIVE);
                return;
            }
            PermanentJails.setDoor(server, from, origin, true, false);
            notify(server, job, "walking");
            return;
        }
        if (!linked(server, job)) {
            abort(server, store, job, true);
            return;
        }
        boolean near = held.blockPosition().closerThan(target.door(), 6)
                && Math.abs(held.getBlockY() - target.door().getY()) <= 2;
        if (!held.blockPosition().closerThan(origin.door(), 3)
                || Math.abs(held.getBlockY() - origin.door().getY()) > 2)
            PermanentJails.setDoor(server, from, origin, false, true);
        if (near) PermanentJails.setDoor(server, to, target, true, false);
        if (!target.containsInterior(held.blockPosition())) {
            if (held instanceof Mob mob) {
                var next = near ? target.stand() : actor.blockPosition();
                var path = mob.getNavigation().createPath(next, near ? 0 : 1);
                if (path != null) CrimeNavigation.start(mob, path, next, 1.0D, McaCompat.isMcaVillager(mob));
            }
            return;
        }
        if (target.containsInterior(actor.blockPosition()) || !SafeCustodyDestination.isStructurallySafeStand(level, held.blockPosition())
                || !JailConstructionPolicy.allows(level, List.of(origin.door(), target.door(), target.stand()))) return;
        var anchor = PermanentJails.anchorOf(to, target);
        if (!store.arrive(job, now, () -> {
            if (!CustodyService.transferLawfulCustody(server, job.prisoner(),
                    CustodyOwner.jail(to.villageId(), anchor.pos(), anchor.dim()))) return false;
            if (sentence != null) updatePlayer((ServerPlayer) held, sentence, anchor);
            return true;
        })) {
            abort(server, store, job, true);
            return;
        }
        finish(server, store, job, true);
        if (held instanceof ServerPlayer player) CrimeNetwork.sendSelfStatus(player);
        notify(server, job, "arrived");
    }
}
