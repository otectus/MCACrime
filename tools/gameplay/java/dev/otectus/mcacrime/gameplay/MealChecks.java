package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.compat.OccupationCompat;
import dev.otectus.mcacrime.facility.JailerDuty;
import dev.otectus.mcacrime.facility.PrisonKeys;
import dev.otectus.mcacrime.lockpick.LockpickSession;
import dev.otectus.mcacrime.lockpick.LockpickService;
import dev.otectus.mcacrime.restraint.SessionRegistry;
import dev.otectus.mcacrime.locks.LockProtection;
import dev.otectus.mcacrime.locks.LockService;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.ReleaseReason;
import dev.otectus.mcacrime.job.CrimePoiTypes;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

import java.util.UUID;
import dev.otectus.mcacrime.facility.PrisonBail;
import dev.otectus.mcacrime.facility.PrisonRecords;
import dev.otectus.mcacrime.economy.Currencies;

final class MealChecks {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void checkFineHelp(ServerPlayer actor) {
        var level = actor.serverLevel();
        var data = CrimeWorldData.get(level.getServer());
        var friend = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.tryParse("mca:female_villager")).orElseThrow().create(level);
        friend.setAge(0);
        friend.setPos(actor.getX() + 0.6, actor.getY(), actor.getZ());
        check(level.addFreshEntity(friend), "spawn sponsor");
        try {
            dev.otectus.mcacrime.compat.mca.McaHandles.rewardHearts(friend, actor, 120);
            var savings = dev.otectus.mcacrime.memory.CrimeMemoryService.householdSavings(level.getServer(),
                    friend.getUUID(), level.getGameTime() / 24000L);
            int original = savings.balance();
            UUID id = UUID.randomUUID();
            data.addRecord(new dev.otectus.mcacrime.ledger.CrimeRecord(id, actor.getUUID(), null,
                    ResourceLocation.tryParse("mcacrime:theft"), java.util.OptionalInt.of(0), true,
                    level.getGameTime(), 10, 0, 5, 0, dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED));
            dev.otectus.mcacrime.engine.CrimeState.setHeat(actor, 10L);
            var sender = actor.createCommandSourceStack();
            var dispatcher = level.getServer().getCommands().getDispatcher();
            var quote = dev.otectus.mcacrime.economy.SettlementPolicy.quote(data, actor.getUUID(),
                    dev.otectus.mcacrime.engine.CrimeState.getHeat(actor), dev.otectus.mcacrime.engine.CrimeState.getBand(actor),
                    java.util.List.of(), false, level.getGameTime());
            check(dispatcher.execute("crime justice " + friend.getUUID(), sender) == 1, "justice dialogue");
            check(dispatcher.execute("crime justice " + UUID.randomUUID(), sender) == 0, "missing speaker");
            check(dispatcher.execute("crime helpfine family " + friend.getUUID(), sender) == 1, "family fine quote " + quote
                    + " balance=" + original + " hearts=" + dev.otectus.mcacrime.compat.mca.McaHandles.hearts(friend, actor)
                    + " eligible=" + dev.otectus.mcacrime.facility.PrisonVisits.canHelp(actor, friend)
                    + " sight=" + actor.hasLineOfSight(friend) + " captive=" + data.isCaptive(actor.getUUID())
                    + " heat=" + dev.otectus.mcacrime.engine.CrimeState.getHeat(actor));
            check(savings.balance() == original, "charged before consent");
            var offers = dev.otectus.mcacrime.economy.FineHelp.class.getDeclaredField("offers");
            offers.setAccessible(true);
            var offer = ((java.util.Map<?, ?>) offers.get(null)).get(actor);
            var accessor = offer.getClass().getDeclaredMethod("id");
            accessor.setAccessible(true);
            var pay = "crime helpfine pay " + accessor.invoke(offer);
            check(dispatcher.execute(pay, sender) == 1, "family settlement");
            check(data.news().envelopes.values().stream().filter(e -> e.recipient().equals(actor.getUUID())
                    && e.primaryKind().equals("helpfine")
                    && dev.otectus.mcacrime.news.CrimeNewsData.validLetter(e.letter())).count() == 1,
                    "one private fine receipt");
            check(dispatcher.execute(pay, sender) == 0, "family replay");
            check(savings.balance() == original - 5, "wrong family debit");
            check(data.recordById(id).orElseThrow().resolution() == dev.otectus.mcacrime.ledger.Resolution.FINED,
                    "unsettled sponsored case");
        } catch (ReflectiveOperationException | com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new AssertionError(ex);
        } finally {
            friend.discard();
        }
    }

    static void run(ServerPlayer actor, UUID prison, BlockPos desk) {
        var level = actor.serverLevel();
        var data = CrimeWorldData.get(level.getServer());
        var store = data.store(PermanentJailStore.class);
        var source = store.jail(prison);
        PrisonProfile.measure(level, store, source);
        var held = actor.getMainHandItem();
        var ring = new ItemStack(dev.otectus.mcacrime.item.CrimeItems.KEY_RING.get());
        var keyDoor = source.slot(0).door();
        var prior = actor.position();
        try {
            actor.setPos(desk.getX() + .5, desk.getY(), desk.getZ() + .5);
            actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ring);
            check(PrisonKeys.desk(actor, desk), "desk key route");
            var lock = LockProtection.lockAt(level, keyDoor).orElseThrow();
            actor.setPos(keyDoor.getX() + .5, keyDoor.getY(), keyDoor.getZ() + 2.5);
            check(!PrisonKeys.useDoor(actor, ring.copy(), keyDoor), "loan copied");
            check(PrisonKeys.useDoor(actor, ring, keyDoor.above()), "loan upper door");
            check(level.getBlockState(keyDoor).getValue(net.minecraft.world.level.block.DoorBlock.OPEN), "loan open");
            check(PrisonKeys.useDoor(actor, ring, keyDoor) && data.lock(lock.lockId()).locked(), "loan relock");
            LockService.rekey(data, lock.lockId()).orElseThrow();
            check(!PrisonKeys.useDoor(actor, ring, keyDoor), "loan survived rekey");
            actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                    new ItemStack(dev.otectus.mcacrime.item.CrimeItems.LOCKPICK.get()));
            check(LockpickService.beginCell(actor, keyDoor), "registered door session");
            var registry = SessionRegistry.server();
            var stale = (LockpickSession) registry.forActor(actor.getUUID()).orElseThrow();
            LockService.rekey(data, lock.lockId()).orElseThrow();
            check(LockpickService.validity(actor, stale) == LockpickService.Validity.TARGET, "stale session");
            LockpickService.cancel(actor, stale.id());
            check(LockpickService.beginCell(actor, keyDoor.above()), "registered upper door session");
            var session = (LockpickSession) registry.forActor(actor.getUUID()).orElseThrow();
            check(session.pick().progressIncrease() == 10, "prison pick profile");
            check(LockpickService.attempt(actor, session.id(), session.phase(), session.phaseTargetMilliDegrees())
                    == LockpickSession.AttemptResult.WIN, "registered door pick");
            var openState = level.getBlockState(keyDoor);
            check(openState.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)
                    && !data.lock(lock.lockId()).locked(), "physical pick result");
            ((net.minecraft.world.level.block.DoorBlock) openState.getBlock()).setOpen(actor, level, openState, keyDoor, false);
            LockService.setLocked(data, lock.lockId(), lock.locked()).orElseThrow();
        } finally {
            actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
            actor.setPos(prior.x, prior.y, prior.z);
        }
        var before = actor.position();
        // The construction actor can still be inside the wall placed by the selection fixture.
        var outside = source.entrance();
        actor.setPos(outside.getX() + 0.25, outside.getY(), outside.getZ() + 0.5);
        try {
            checkFineHelp(actor);
        } finally {
            actor.setPos(before.x, before.y, before.z);
        }
        var below = desk.below();
        var previous = level.getBlockState(below);
        level.setBlock(below, Blocks.BARREL.defaultBlockState(), 3);
        var food = (BarrelBlockEntity) level.getBlockEntity(below);
        food.setItem(0, new ItemStack(Items.BREAD, 2));
        var resident = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.tryParse("mca:male_villager")).orElseThrow().create(level);
        resident.setAge(0);
        var door = source.slot(0).door();
        resident.setPos(desk.getX() - 0.5, desk.getY(), desk.getZ() + 0.5);
        check(level.addFreshEntity(resident), "spawn jailer");
        check(OccupationCompat.applyProfessionVerified(resident, ResourceLocation.tryParse("minecraft:none")), "unemployed");
        check(OccupationCompat.takeExact(level, desk, CrimePoiTypes.WARDENS_DESK_KEY).isPresent(), "claim desk");
        resident.getBrain().setMemory(MemoryModuleType.POTENTIAL_JOB_SITE, GlobalPos.of(level.dimension(), desk));
        check(net.minecraft.world.entity.ai.behavior.AssignProfessionFromJobSite.create()
                .tryStart(level, resident, level.getGameTime()), "hire jailer");
        resident.setPos(door.getX() + 0.5, door.getY(), door.getZ() + 1.5);
        resident.getBrain().setActiveActivityIfPossible(Activity.WORK);
        resident.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        resident.tickCount = 100 - Math.floorMod(resident.getId(), 100);
        var sentence = UUID.randomUUID();
        var reserved = PermanentJails.reserveLoaded(level, actor.getUUID(), sentence, source.entrance()).orElseThrow();
        check(JailService.jail(actor, 1200, reserved.anchor(), sentence, false), "jail player");
        check(sentence.equals(data.getCustody(actor.getUUID()).getSentenceId()), "missing player custody identity");
        actor.getFoodData().setFoodLevel(12);
        JailerDuty.tick(resident);
        check(food.getItem(0).getCount() == 2, "took undesignated food");
        level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack().withLevel(level),
                "data merge block " + below.getX() + " " + below.getY() + " " + below.getZ()
                        + " {CustomName:'{\"text\":\"mcacrime:meals\"}'}");
        JailerDuty.tick(resident);
        check(actor.getFoodData().getFoodLevel() == 17 && food.getItem(0).getCount() == 1, "meal not served");
        JailerDuty.tick(resident);
        check(food.getItem(0).getCount() == 1, "double meal");
        var friend = (Villager) BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceLocation.tryParse("mca:female_villager")).orElseThrow().create(level);
        friend.setAge(0);
        friend.setPos(source.entrance().getX() + 0.5, source.entrance().getY(), source.entrance().getZ() + 0.5);
        check(level.addFreshEntity(friend), "spawn visiting friend");
        dev.otectus.mcacrime.compat.mca.McaHandles.rewardHearts(friend, actor, 120);
        check(dev.otectus.mcacrime.compat.mca.McaHandles.hearts(friend, actor) >= 100, "friendship");
        var commands = level.getServer().getCommands().getDispatcher();
        try {
            var sender = actor.createCommandSourceStack();
            var caseId = UUID.randomUUID();
            data.addRecord(new dev.otectus.mcacrime.ledger.CrimeRecord(caseId, actor.getUUID(), null,
                    ResourceLocation.tryParse("mcacrime:theft"), java.util.OptionalInt.of(0), true,
                    level.getGameTime(), 5, 0, 10, 1200, dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED)
                    .withSentence(sentence));
            check(commands.execute("crime petition appeal " + caseId + " Wrong person", sender) == 1, "appeal");
            check(commands.execute("crime petition", sender) == 1, "open petition menu");
            check(commands.execute("crime petition pardon " + caseId + " Duplicate", sender) == 0, "duplicate");
            var requests = new net.minecraft.nbt.CompoundTag();
            data.store(dev.otectus.mcacrime.ledger.CaseManagementStore.class).save(requests);
            var petition = requests.getList("casePetitions", 10).getCompound(0).getUUID("id");
            check(commands.execute("crime petition grant " + petition + " Self", sender) == 0, "self grant");
            check(commands.execute("crime petition withdraw " + petition + " Withdraw", sender) == 1, "withdraw");
            check(commands.execute("crime petition withdraw " + petition + " Repeat", sender) == 0, "withdraw twice");
            check(data.recordById(caseId).orElseThrow().actionable(), "withdrawal changed case");
            check(commands.execute("crime visit family", sender) == 1, "request family visit");
            var saved = new net.minecraft.nbt.CompoundTag();
            store.save(saved);
            var request = saved.getList("prisonVisits", 10).getCompound(0);
            check("REVIEW".equals(request.getString("stage")) && request.getUUID("guest").equals(friend.getUUID()),
                    "friend awaiting review");
            check(commands.execute("crime visit approve " + request.getUUID("id"), sender) == 0, "self approval");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new AssertionError(ex);
        }
        long clock = level.getDayTime();
        try {
            level.setDayTime(2000L);
            JailerDuty.tick(resident);
            var approved = new net.minecraft.nbt.CompoundTag();
            store.save(approved);
            var appointment = approved.getList("prisonVisits", 10).getCompound(0);
            check("APPROVED".equals(appointment.getString("stage")) && appointment.getUUID("reviewer").equals(resident.getUUID()),
                    "assigned jailer approval");
            PermanentJails.tick(level.getServer());
            store.save(approved);
            check("VISITING".equals(approved.getList("prisonVisits", 10).getCompound(0).getString("stage")), "visit at entrance");
            var sender = actor.createCommandSourceStack();
            var records = PrisonRecords.of(level.getServer());
            actor.getInventory().add(new ItemStack(Items.EMERALD, 32));
            var currency = Currencies.active();
            long balance = currency.balance(actor);
            check(commands.execute("crime bail request", sender) == 1, "request deposit bail");
            check(commands.execute("crime bail approve " + sentence, sender) == 0, "self approval of bail");
            resident.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            JailerDuty.tick(resident);
            var offer = records.bail(sentence);
            check(offer.stage() == PrisonBail.Stage.OFFERED && offer.deposit() > 0
                    && currency.balance(actor) == balance, "offer charged before consent or missing");
            var setRules = PrisonRecords.class.getDeclaredMethod("setRules", UUID.class, PrisonRecords.Rules.class);
            setRules.setAccessible(true);
            var previousRules = records.rules(prison);
            var suspended = new PrisonRecords.Rules(previousRules.visits(), previousRules.opens(), previousRules.closes(), false);
            check(Boolean.TRUE.equals(setRules.invoke(records, prison, suspended)), "suspend deposits");
            check(commands.execute("crime bail pay " + sentence, sender) == 0 && currency.balance(actor) == balance
                    && JailService.isJailed(actor), "stale deposit bypassed local rules");
            check(Boolean.TRUE.equals(setRules.invoke(records, prison, previousRules)), "restore deposits");
            check(commands.execute("crime bail pay " + sentence, sender) == 1, "pay deposit");
            check(commands.execute("crime bail pay " + sentence, sender) == 0, "deposit replay");
            check(!JailService.isJailed(actor) && currency.balance(actor) == balance - offer.deposit()
                    && data.recordById(offer.cases().get(0)).orElseThrow().actionable(), "deposit or charge lost");
            var entrance = source.entrance();
            actor.setPos(entrance.getX() + 0.5, entrance.getY(), entrance.getZ() + 0.5);
            check(commands.execute("crime bail appear", sender) == 1, "hearing");
            check(commands.execute("crime bail appear", sender) == 0, "hearing replay");
            check(records.bail(sentence).stage() == PrisonBail.Stage.REFUNDED && currency.balance(actor) == balance
                    && JailService.isJailed(actor) && sentence.equals(data.getCustody(actor.getUUID()).getSentenceId()),
                    "refund or sentence restoration failed");
            JailService.release(actor, ReleaseReason.ADMIN);
            check(data.news().envelopes.values().stream().anyMatch(e -> e.recipient().equals(actor.getUUID())
                    && e.primaryKind().equals("release")
                    && dev.otectus.mcacrime.news.CrimeNewsData.validLetter(e.letter())), "private release receipt");
            var breach = UUID.randomUUID();
            var cell = PermanentJails.reserveLoaded(level, actor.getUUID(), breach, entrance).orElseThrow();
            check(JailService.jail(actor, 1200, cell.anchor(), breach, false), "second custody");
            var charge = UUID.randomUUID();
            data.addRecord(new dev.otectus.mcacrime.ledger.CrimeRecord(charge, actor.getUUID(), null,
                    ResourceLocation.tryParse("mcacrime:theft"), java.util.OptionalInt.of(0), true,
                    level.getGameTime(), 5, 0, 10, 1200, dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED)
                    .withSentence(breach));
            check(commands.execute("crime bail request", sender) == 1, "second request");
            resident.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            JailerDuty.tick(resident);
            check(records.bail(breach).stage() == PrisonBail.Stage.OFFERED,
                    "jailer did not approve second request " + records.bail(breach));
            check(commands.execute("crime bail pay " + breach, sender) == 1,
                    "second payment " + records.bail(breach) + " balance " + currency.balance(actor));
            var outstanding = records.released(actor.getUUID());
            var tick = dev.otectus.mcacrime.facility.PrisonBailService.class.getDeclaredMethod(
                    "tick", net.minecraft.server.MinecraftServer.class, long.class);
            tick.setAccessible(true);
            tick.invoke(null, level.getServer(), outstanding.due() - 1);
            check(outstanding.equals(records.released(actor.getUUID())), "early forfeiture");
            tick.invoke(null, level.getServer(), outstanding.due());
            tick.invoke(null, level.getServer(), outstanding.due() + 1);
            check(records.bail(breach).stage() == PrisonBail.Stage.FORFEITED && records.released(actor.getUUID()) == null
                    && commands.execute("crime bail appear", sender) == 0 && data.recordById(charge).orElseThrow().actionable()
                    && currency.balance(actor) == balance - outstanding.deposit(), "breach, replay or refund error");
        } catch (ReflectiveOperationException | com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new AssertionError(ex);
        } finally {
            level.setDayTime(clock);
        }
        var released = new net.minecraft.nbt.CompoundTag();
        store.save(released);
        check(released.getList("prisonVisits", 10).isEmpty(), "visit survived release");
        var news = data.news();
        var letters = news.envelopes.values().stream().filter(e -> e.primaryKind().equals("visit")
                && e.recipient().equals(actor.getUUID())).toList();
        check(letters.size() == 1 && letters.get(0).letter().toString().contains("mcacrime.visit.ended")
                && !letters.get(0).letter().toString().contains("mcacrime.visit.authorized"), "stale invitation");
        var copy = dev.otectus.mcacrime.news.CrimeNewsData.load(news.save());
        check(copy.envelopes.containsKey(letters.get(0).id()), "lost visit notice");
        var recipient = UUID.randomUUID();
        long now = level.getGameTime();
        var operation = UUID.randomUUID();
        news.setCategory(recipient, dev.otectus.mcacrime.news.CrimeNewsData.CAT_OUTCOMES, false, now);
        dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(level.getServer(), recipient, operation, "deny", now + 100, false);
        check(news.envelopes.values().stream().noneMatch(e -> e.recipient().equals(recipient)), "mail opt-out");
        news.setCategory(recipient, dev.otectus.mcacrime.news.CrimeNewsData.CAT_OUTCOMES, true, now);
        for (int i = 0; i < 2; i++)
            dev.otectus.mcacrime.news.CrimeNewsService.justiceNotice(level.getServer(), recipient, operation, "deny", now + 100, false);
        check(news.envelopes.values().stream().filter(e -> e.recipient().equals(recipient)).count() == 1, "duplicate mail");
        try {
            var staffing = dev.otectus.mcacrime.facility.PrisonStaffing.class;
            var appoint = staffing.getDeclaredMethod("appoint", ServerPlayer.class, source.getClass(), Villager.class);
            var dismiss = staffing.getDeclaredMethod("dismiss", ServerPlayer.class, net.minecraft.server.level.ServerLevel.class, source.getClass(),
                    UUID.class, String.class);
            appoint.setAccessible(true);
            dismiss.setAccessible(true);
            var site = GlobalPos.of(level.dimension(), desk);
            var records = PrisonRecords.of(level.getServer());
            var result = appoint.invoke(null, actor, source, resident);
            check(result == null, "native appointment " + result);
            check(records.member(prison, resident.getUUID()).assignedDesk() == null, "claimed native desk");
            check(Boolean.TRUE.equals(dismiss.invoke(null, actor, level, source, resident.getUUID(), "staff_dismissed")),
                    "native dismissal");
            check(OccupationCompat.jobSite(resident).filter(site::equals).isPresent()
                    && OccupationCompat.freeTickets(level, desk) == 0
                    && dev.otectus.mcacrime.compat.McaCompat.getProfessionId(resident)
                    .filter(dev.otectus.mcacrime.job.CriminalProfessions.JAILER_ID::equals).isPresent(),
                    "dismissal stripped native employment");
            check(OccupationCompat.releaseTicket(level, desk), "release native ticket");
            OccupationCompat.forgetWorkSite(resident, site);
            check(OccupationCompat.applyProfessionVerified(resident, ResourceLocation.tryParse("minecraft:none")),
                    "reset native employment");
            check(appoint.invoke(null, actor, source, resident) == null, "managed appointment");
            check(desk.equals(records.member(prison, resident.getUUID()).assignedDesk()), "missing desk ownership");
            check(Boolean.TRUE.equals(dismiss.invoke(null, actor, level, source, resident.getUUID(), "staff_dismissed")),
                    "managed dismissal");
            check(OccupationCompat.jobSite(resident).isEmpty() && OccupationCompat.freeTickets(level, desk) == 1,
                    "managed ticket leaked");
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
        friend.discard();
        resident.discard();
        food.clearContent();
        level.setBlock(below, previous, 3);
        actor.teleportTo(before.x, before.y, before.z);
    }
}
