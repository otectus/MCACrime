package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.detect.DamageIncidentService;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.PrisonTransfers;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;

import java.util.UUID;

/** Synchronous arrival fixture. Move the test entities between scans to isolate the custody transitions. */
final class TransferChecks {
    private static UUID deadInmate;

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    static void residentVisit(ServerPlayer actor, PermanentJail site) {
        var level = actor.serverLevel();
        var server = level.getServer();
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        var from = site.withVillageId(0);
        check(store.put(from), "visitor facility");
        var before = actor.position();
        var entrance = from.entrance();
        actor.setPos(entrance.getX() + .5, entrance.getY(), entrance.getZ() + .5);
        var prison = site.id();
        var mob = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.tryParse("mca:male_villager")).orElseThrow().create(level);
        var start = from.slot(0).stand();
        mob.setAge(0);
        mob.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        check(level.addFreshEntity(mob), "spawn inmate");
        UUID id = mob.getUUID();
        UUID sentence = UUID.randomUUID();
        long now = level.getGameTime();
        check(CustodyService.captureNpcLawful(server, mob, CustodyOwner.jail(0, start, from.dimension()),
                start, from.dimension()).ok(), "capture inmate");
        var record = data.getCustody(id);
        record.setSentenceId(sentence);
        record.setRemainingJailTicks(1234);
        check(store.claim(new CellOccupancy(prison, 0, id, sentence, true, now, now), now), "origin claim");
        check(PermanentJails.onArrived(server, id, sentence), "origin arrival");
        try {
            var dispatcher = server.getCommands().getDispatcher();
            var sender = actor.createCommandSourceStack();
            var command = "crime visit resident " + id;
            dev.otectus.mcacrime.compat.mca.McaHandles.rewardHearts(mob, actor, 120);
            check(dispatcher.execute(command, sender) == 1, "resident request");
            var saved = new net.minecraft.nbt.CompoundTag();
            store.save(saved);
            var appointment = saved.getList("prisonVisits", 10).getCompound(0);
            check(appointment.getString("kind").equals("RESIDENT")
                    && appointment.getString("stage").equals("REVIEW"), "resident review");
            var request = appointment.getUUID("id");
            check(dispatcher.execute("crime visit approve " + request, sender) == 0, "guest self approval");
            check(dispatcher.execute("crime visit cancel " + request, sender) == 1, "visitor cancellation");
            // Full resident visit lifecycle: request -> staff approval on rounds -> VISITING at entrance -> release clears it.
            var cooldowns = dev.otectus.mcacrime.facility.PrisonVisits.class.getDeclaredField("cooldowns");
            cooldowns.setAccessible(true);
            ((java.util.Map<?, ?>) cooldowns.get(null)).clear();
            long dayClock = level.getDayTime();
            var reviewer = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.tryParse("mca:female_villager")).orElseThrow().create(level);
            try {
                reviewer.setAge(0);
                reviewer.setPos(from.slot(0).door().getX() + 0.5, from.slot(0).door().getY(), from.slot(0).door().getZ() + 1.5);
                check(level.addFreshEntity(reviewer), "spawn visit reviewer");
                level.setDayTime(2000L);
                check(dispatcher.execute(command, sender) == 1, "second resident request");
                var reviewOnRounds = dev.otectus.mcacrime.facility.PrisonVisits.class.getDeclaredMethod(
                        "reviewOnRounds", net.minecraft.server.level.ServerLevel.class, Villager.class,
                        PermanentJail.class, PermanentJail.Slot.class);
                reviewOnRounds.setAccessible(true);
                reviewOnRounds.invoke(null, level, reviewer, from, from.slot(0));
                saved = new net.minecraft.nbt.CompoundTag();
                store.save(saved);
                check("APPROVED".equals(saved.getList("prisonVisits", 10).getCompound(0).getString("stage")),
                        "resident visit not approved on rounds");
                PermanentJails.tick(server);
                saved = new net.minecraft.nbt.CompoundTag();
                store.save(saved);
                check("VISITING".equals(saved.getList("prisonVisits", 10).getCompound(0).getString("stage")),
                        "resident visit did not enter VISITING at entrance");
            } finally {
                level.setDayTime(dayClock);
                reviewer.discard();
            }
        } catch (ReflectiveOperationException | com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(e);
        } finally {
            CustodyService.release(server, id, dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            mob.discard();
            actor.setPos(before.x, before.y, before.z);
            check(store.put(site), "restore visitor site");
        }
    }

    static void offlineBailRefund(ServerPlayer actor, PermanentJail site) {
        var server = actor.serverLevel().getServer();
        var data = CrimeWorldData.get(server);
        var records = dev.otectus.mcacrime.facility.PrisonRecords.of(server);
        var currency = dev.otectus.mcacrime.economy.Currencies.active();
        long now = server.overworld().getGameTime();
        long before = currency.balance(actor);
        var sentenceMine = UUID.randomUUID();
        var sentenceOther = UUID.randomUUID();
        var otherPayer = UUID.randomUUID();
        try {
            var changeBail = dev.otectus.mcacrime.facility.PrisonRecords.class.getDeclaredMethod("changeBail",
                    dev.otectus.mcacrime.facility.PrisonBail.class, dev.otectus.mcacrime.facility.PrisonBail.class);
            changeBail.setAccessible(true);
            for (var pair : java.util.List.of(
                    new Object[]{sentenceMine, actor.getUUID(), 12L},
                    new Object[]{sentenceOther, otherPayer, 15L})) {
                UUID s = (UUID) pair[0];
                UUID payer = (UUID) pair[1];
                long dep = (Long) pair[2];
                var caseId = UUID.randomUUID();
                var req = new dev.otectus.mcacrime.facility.PrisonBail(s, UUID.randomUUID(), "OfflinePayerQA", site.id(),
                        java.util.List.of(caseId), 0, 1200, dep, null, currency.id().toString(),
                        dev.otectus.mcacrime.facility.PrisonBail.Stage.REQUESTED, now, now + 100);
                var offer = new dev.otectus.mcacrime.facility.PrisonBail(s, req.prisoner(), "OfflinePayerQA", site.id(),
                        java.util.List.of(caseId), 0, 1200, dep, null, currency.id().toString(),
                        dev.otectus.mcacrime.facility.PrisonBail.Stage.OFFERED, now, now + 100);
                var paid = new dev.otectus.mcacrime.facility.PrisonBail(s, req.prisoner(), "OfflinePayerQA", site.id(),
                        java.util.List.of(caseId), 0, 1200, dep, payer, currency.id().toString(),
                        dev.otectus.mcacrime.facility.PrisonBail.Stage.RELEASED, now, now + 1000);
                var due = new dev.otectus.mcacrime.facility.PrisonBail(s, req.prisoner(), "OfflinePayerQA", site.id(),
                        java.util.List.of(caseId), 0, 1200, dep, payer, currency.id().toString(),
                        dev.otectus.mcacrime.facility.PrisonBail.Stage.REFUND_DUE, now, now + 1000);
                check((Boolean) changeBail.invoke(records, null, req), "seed offline refund req");
                check((Boolean) changeBail.invoke(records, req, offer), "seed offline refund offer");
                check((Boolean) changeBail.invoke(records, offer, paid), "seed offline refund paid");
                check((Boolean) changeBail.invoke(records, paid, due), "seed offline refund due");
                data.putTransaction(new dev.otectus.mcacrime.economy.account.TransactionReceipt(
                        dev.otectus.mcacrime.facility.PrisonBailService.depositId(due),
                        dev.otectus.mcacrime.economy.account.TransactionReceipt.State.DELIVERED,
                        currency.id().toString(), dep, dev.otectus.mcacrime.economy.TransactionReason.BAIL,
                        payer, null, 0, now));
            }
            // Simulate login + repeated logins + repeated ticks: actor gets exact 12 once, otherPayer stays REFUND_DUE.
            dev.otectus.mcacrime.facility.PrisonBailService.onLogin(actor);
            dev.otectus.mcacrime.facility.PrisonBailService.onLogin(actor);
            PermanentJails.tick(server);
            PermanentJails.tick(server);
            check(currency.balance(actor) == before + 12L,
                    "offline bail refund mismatch: before=" + before + " after=" + currency.balance(actor));
            check(records.bail(sentenceMine).stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.REFUNDED,
                    "actor bail not REFUNDED");
            check(records.bail(sentenceOther).stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.REFUND_DUE,
                    "other offline payer bail changed prematurely");
            System.out.println("PASS offline bail refund paid exact payer once and left offline payer pending");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    static void foreignDoor(ServerPlayer actor, PermanentJail jail) {
        if (!dev.otectus.mcacrime.compat.LocksReforgedBridge.installed()) return;
        var level = actor.serverLevel();
        var slot = jail.slot(0);
        var nativeLock = dev.otectus.mcacrime.locks.LockProtection.lockAt(level, slot.door()).orElseThrow();
        try {
            var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse("locks:iron_lock")).orElseThrow();
            Class.forName("melonslise.locks.common.service.LockMutationService")
                    .getMethod("ensure", net.minecraft.server.level.ServerLevel.class, BlockPos.class,
                            net.minecraft.world.item.Item.class, Boolean.class, net.minecraft.world.entity.Entity.class)
                    .invoke(null, level, slot.door(), item, true, null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        check(!PermanentJails.isSlotDoorHealthy(level, slot), "foreign lock accepted for admission");
        check(PermanentJails.freeCells(level.getServer(), jail) == 0, "foreign door counted as available");
        check(dev.otectus.mcacrime.locks.LockProtection.lockAt(level, slot.door()).orElseThrow().equals(nativeLock),
                "checking foreign door modified native lock");
        System.out.println("PASS Locks Reforged door prevents intake without changing native lock");
    }

    static void run(ServerPlayer actor, UUID prison) {
        var level = actor.serverLevel();
        var server = level.getServer();
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        var original = store.jail(prison);
        var policy = store.policy();
        var before = actor.position();
        var from = original.withVillageId(0);
        check(store.put(from), "link origin");
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        for (var pos : BlockPos.betweenClosed(from.min().offset(-1, -1, -1), from.max().offset(1, 0, 1)))
            level.setBlock(pos.east(12), level.getBlockState(pos), 2);
        var result = PermanentJails.register(level, from.min().east(12), from.max().east(12),
                "Transfer QA", PermanentJail.Origin.PLAYER_BUILT);
        check(result.jail() != null, "destination " + result.refusalKey());
        var to = result.jail().withVillageId(0);
        check(store.put(to), "link destination");
        var mob = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.tryParse("mca:male_villager")).orElseThrow().create(level);
        var start = from.slot(0).stand();
        var end = to.slot(0).stand();
        mob.setAge(0);
        mob.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        check(level.addFreshEntity(mob), "spawn inmate");
        UUID id = mob.getUUID();
        UUID sentence = UUID.randomUUID();
        long now = level.getGameTime();
        check(CustodyService.captureNpcLawful(server, mob, CustodyOwner.jail(0, start, from.dimension()),
                start, from.dimension()).ok(), "capture inmate");
        var record = data.getCustody(id);
        record.setSentenceId(sentence);
        record.setRemainingJailTicks(1234);
        check(store.claim(new CellOccupancy(prison, 0, id, sentence, true, now, now), now), "origin claim");
        check(PermanentJails.onArrived(server, id, sentence), "origin arrival");
        var door = from.slot(0).door();
        actor.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 1.5);
        check(PrisonTransfers.queue(actor, from, to, 0) == 1, "transfer refused");
        check(store.incoming(to.id(), 0) && !store.retire(to), "lease not protected");
        PermanentJails.tick(server);
        check(PrisonTransfers.walking(server, id), "escort not acquired");
        check(store.at(prison, 0, now) != null && store.at(to.id(), 0, now) == null, "dual booking");
        mob.setPos(end.getX() + 0.5, end.getY(), end.getZ() + 0.5);
        actor.setPos(door.getX() + 12.5, door.getY(), door.getZ() + 1.5);
        PermanentJails.tick(server);
        check(!PrisonTransfers.walking(server, id) && !store.incoming(to.id(), 0), "escort not cleared");
        check(store.at(prison, 0, now) == null && store.at(to.id(), 0, now) != null, "arrival not committed");
        check(end.equals(record.getHoldPos()) && sentence.equals(record.getSentenceId())
                && record.getRemainingJailTicks() == 1234, "sentence changed");
        check(PrisonTransfers.queue(actor, to, from, 0) == 1, "return transfer refused");
        PermanentJails.tick(server);
        check(PrisonTransfers.walking(server, id), "return escort");
        var cancelled = new net.minecraftforge.event.entity.living.LivingDeathEvent(mob, level.damageSources().genericKill());
        cancelled.setCanceled(true);
        DamageIncidentService.death(cancelled, level);
        DamageIncidentService.flush(server);
        check(PrisonTransfers.walking(server, id) && store.incoming(from.id(), 0), "cancelled death detached escort");
        mob.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_HELMET));
        mob.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
        check(mob.isDeadOrDying(), "death during transfer");
        DamageIncidentService.flush(server);
        check(!PrisonTransfers.walking(server, id) && !store.incoming(from.id(), 0)
                && store.at(to.id(), 0, now) == null && data.getCustody(id) == null, "dead inmate retained lease");
        deadInmate = id;
        actor.setPos(before.x, before.y, before.z);
        check(store.remove(to.id()) && store.put(original), "transfer cleanup");
        store.setPolicy(policy);
    }

    static void verifyCorpse(net.minecraft.server.level.ServerLevel level) {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("mcacorpses")) return;
        try {
            var meta = Class.forName("dev.otectus.mcacorpses.corpse.McaCorpseData");
            var binding = Class.forName("dev.otectus.mcacorpses.corpse.CorpseBinding");
            int corpses = 0, helmets = 0;
            for (var entity : level.getAllEntities()) {
                if (entity instanceof net.minecraft.world.entity.item.ItemEntity item)
                    check(!item.getItem().is(net.minecraft.world.item.Items.DIAMOND_HELMET), "loose corpse copy");
                var data = meta.getMethod("read", net.minecraft.world.entity.Entity.class).invoke(null, entity);
                if (data == null || !deadInmate.equals(meta.getMethod("villagerUuid").invoke(data))) continue;
                corpses++;
                var death = binding.getMethod("getDeath", net.minecraft.world.entity.Entity.class).invoke(null, entity);
                for (String group : java.util.List.of("armor", "main", "offhand", "additional")) {
                    var items = (Iterable<?>) binding.getMethod("deathList", Object.class, String.class)
                            .invoke(null, death, group);
                    for (var item : items)
                        if (item instanceof net.minecraft.world.item.ItemStack stack
                                && stack.is(net.minecraft.world.item.Items.DIAMOND_HELMET)) helmets += stack.getCount();
                }
            }
            check(corpses == 1 && helmets == 1, "inmate corpses " + corpses + " helmets " + helmets);
            System.out.println("PASS inmate corpse identity and single equipment drop");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
