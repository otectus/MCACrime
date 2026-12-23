package dev.otectus.mcacrime.runtime;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.activity.*;
import dev.otectus.mcacrime.compat.*;
import dev.otectus.mcacrime.property.*;
import dev.otectus.mcacrime.captivity.*;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.world.Container;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.schedule.Schedule;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import dev.otectus.mcacrime.ai.NpcAwareness;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Executed only in disposable production servers; never included in MCA: Crime's jar. */
@Mod("townstead_runtime_checks")
public final class TownsteadRuntimeChecks {
    private static final String ROOT = "com.aetherianartificer.townstead.";
    private final List<String> results = new ArrayList<>();
    private MinecraftServer server;
    private int ticks;

    public TownsteadRuntimeChecks() {
        MinecraftForge.EVENT_BUS.addListener(this::started);
        MinecraftForge.EVENT_BUS.addListener(this::tick);
    }

    private void started(ServerStartedEvent event) { server = event.getServer(); }

    private void tick(TickEvent.ServerTickEvent event) {
        if (server == null || event.phase != TickEvent.Phase.END || ++ticks != 5) return;
        try {
            runChecks();
        } catch (Throwable failure) {
            results.add("FAIL harness: " + failure);
            failure.printStackTrace();
        } finally {
            try { Files.write(Path.of("runtime-results.txt"), results); }
            catch (Exception e) { throw new RuntimeException(e); }
            results.forEach(System.out::println);
            server.halt(false);
        }
    }

    private void runChecks() throws Exception {
        ServerLevel level = server.overworld();
        LivingEntity villager = villager(level);
        boolean installed = TownsteadBridge.installed();
        boolean enabled = McaCrimeConfig.COMMON.townsteadEnabled.get();
        check("bridge state", () -> require(TownsteadBridge.state() == (!installed
                ? TownsteadBridge.State.ABSENT : enabled ? TownsteadBridge.State.FULL : TownsteadBridge.State.OFF),
                TownsteadBridge.status()));
        check("dedicated server excludes dialogue mixin", () -> require(
                !TownsteadMixinStatus.isApplied(TownsteadMixinStatus.MIXIN_DIALOGUE_ENTRY), "client mixin applied"));
        check("null queries fail safely", () -> {
            require(!TownsteadBridge.villager(null).isAvailable(), "null villager");
            require(!TownsteadBridge.needs(null).isAvailable(), "null needs");
            require(!TownsteadBridge.calendar(null).isAvailable(), "null calendar");
            require(!TownsteadBridge.buildingAt(null, null).isAvailable(), "null building");
            require(!TownsteadBridge.feedInCustody(null, null, null).isAvailable(), "null feeding");
        });
        if (!installed || !enabled) {
            check("disabled queries unavailable", () -> {
                require(!TownsteadBridge.villager(villager).isAvailable(), "villager read active");
                require(!TownsteadBridge.calendar(server).isAvailable(), "calendar read active");
                require(TownsteadSnapshotCache.snapshot(villager) == TownsteadSnapshotCache.UNKNOWN, "cache active");
            });
            return;
        }
        Object state = invoke("villager.TownsteadVillagers", "get", villager);
        Object life = call(state, "life");
        call(life, "setRoot", "townstead_roots:overworlder");
        call(life, "setCurrentStageId", "adult");
        boolean v1 = TownsteadBridge.apiGeneration() >= 1;
        check("all declared capabilities bound", () -> require(TownsteadBridge.state() == TownsteadBridge.State.FULL
                && TownsteadBridge.unresolvedMembers().isEmpty(), TownsteadBridge.status() + " "
                + TownsteadBridge.unresolvedMembers()));
        results.add("OBSERVED adapter: " + TownsteadBridge.adapter() + "; api " + TownsteadBridge.apiStatus()
                + "; capabilities " + TownsteadBridge.capabilities().size());
        if (v1) {
            v1Checks(level, villager, state);
        }
        check("live villager identity", () -> require(TownsteadBridge.villager(villager).orElse(null).uuid()
                .equals(villager.getUUID()), "wrong UUID"));
        check("live needs and schedule", () -> {
            require(TownsteadBridge.needs(villager).isAvailable(), TownsteadBridge.needs(villager).describe());
            require(TownsteadBridge.schedule(villager).isAvailable(), TownsteadBridge.schedule(villager).describe());
        });
        check("live life stage", () -> require(TownsteadBridge.lifeStage(villager).isAvailable(),
                TownsteadBridge.lifeStage(villager).describe()));
        check("live calendar", () -> require(TownsteadBridge.calendar(server).isAvailable(),
                TownsteadBridge.calendar(server).describe()));
        check("empty building enumeration", () -> require(TownsteadBridge.buildingsAt(level,
                new BlockPos(10000, 80, 10000)).orElse(null).isEmpty(), "unexpected building"));
        check("missing village revision and spirit", () -> {
            require(!TownsteadBridge.villageRevision(level, Integer.MAX_VALUE).isAvailable(), "invented revision");
            require(!TownsteadBridge.spirit(level, Integer.MAX_VALUE).isAvailable(), "invented spirit");
        });
        check("snapshot cache invalidation", () -> {
            var first = TownsteadSnapshotCache.snapshot(villager);
            require(first != TownsteadSnapshotCache.UNKNOWN, "cache read failed");
            require(first == TownsteadSnapshotCache.snapshot(villager), "cache not reused");
            TownsteadSnapshotCache.clearAll();
            require(first != TownsteadSnapshotCache.snapshot(villager), "cache not cleared");
        });
        check("collapse blocks witnesses and guards, recovery restores them", () -> {
            Object needs = call(state, "needs");
            call(needs, "setCollapsed", true);
            TownsteadSnapshotCache.clearAll();
            require(!NpcAwareness.canObserveAct(villager), "collapsed witness active");
            require(!NpcAwareness.canRespondAsGuard(villager), "collapsed guard active");
            call(needs, "setCollapsed", false);
            TownsteadSnapshotCache.clearAll();
            require(NpcAwareness.canObserveAct(villager), "recovered witness inactive");
        });
        check("guard rest yields to its actual argument", () -> {
            Villager guard = (Villager) villager(level);
            var profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(new ResourceLocation("mca", "guard"));
            require(profession != null, "guard profession absent");
            guard.setVillagerData(guard.getVillagerData().setProfession(profession));
            guard.getBrain().setSchedule(Schedule.VILLAGER_DEFAULT);
            guard.getBrain().eraseMemory(MemoryModuleType.HOME);
            level.setDayTime(14000);
            WalkTarget walk = new WalkTarget(new BlockPos(10, 80, 10), 0.6F, 1);
            // Townstead 0.8.0 leaves a guard alone while MCA's own REST package is active (it walks homeless
            // villagers to a shelter bed), so the erasure path is reached only with REST inactive -- which is
            // what an escort at night looks like, since the escort, not the REST package, drives the walk.
            boolean restActive = guard.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.REST);
            if (restActive) {
                guard.getBrain().setActiveActivityIfPossible(net.minecraft.world.entity.schedule.Activity.IDLE);
            }
            results.add("OBSERVED guard fixture: REST active before=" + restActive + ", after="
                    + guard.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.REST) + ", scheduled="
                    + guard.getBrain().getSchedule().getActivityAt(14000));
            guard.getBrain().setMemory(MemoryModuleType.WALK_TARGET, walk);
            TownsteadTickContext.observe(guard);
            invoke("tick.GuardRestEnforcerTicker", "tick", guard);
            require(guard.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isEmpty(), "fixture never reached rest erasure");
            guard.getBrain().setMemory(MemoryModuleType.WALK_TARGET, walk);
            claim(guard, level.getGameTime());
            TownsteadTickContext.observe(villager);
            invoke("tick.GuardRestEnforcerTicker", "tick", guard);
            require(guard.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == walk, "escort walk erased");
        });
        check("reaction locks respect escort and release", () -> {
            long now = level.getGameTime();
            claim(villager, now);
            invoke("reaction.ReactionLockTracker", "lock", villager, now, 40, new ResourceLocation("mcacrime", "test"));
            require(!(boolean) invoke("reaction.ReactionLockTracker", "isLocked", villager, now), "escort locked");
            CrimeActivityRegistry.forget(villager.getUUID());
            invoke("reaction.ReactionLockTracker", "lock", villager, now, 40, new ResourceLocation("mcacrime", "test"));
            require((boolean) invoke("reaction.ReactionLockTracker", "isLocked", villager, now), "free villager not locked");
        });
        check("existing reaction yields when escort takes control", () -> {
            Villager actor = (Villager) villager(level);
            long now = level.getGameTime();
            WalkTarget oldWalk = new WalkTarget(new BlockPos(1, 80, 1), 0.6F, 1);
            WalkTarget escortWalk = new WalkTarget(new BlockPos(12, 80, 12), 0.6F, 1);
            actor.getBrain().setMemory(MemoryModuleType.WALK_TARGET, oldWalk);
            invoke("reaction.ReactionLockTracker", "lock", actor, now, 40, new ResourceLocation("mcacrime", "test"));
            claim(actor, now);
            actor.getBrain().setMemory(MemoryModuleType.WALK_TARGET, escortWalk);
            invoke("reaction.ReactionLockTracker", "tickFreeze", actor, now + 1);
            require(actor.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) == escortWalk,
                    "existing reaction erased escort walk");
            actor.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            invoke("reaction.ReactionLockTracker", "tickFreeze", actor, now + 41);
            require(actor.getBrain().getMemory(MemoryModuleType.WALK_TARGET).isEmpty(), "stale pre-escort walk restored");
        });
        if (v1) {
            propChecks(level);
        } else check("work tool display and stash restore", () -> {
            LivingEntity worker = worker(level);
            ItemStack original = worker.getMainHandItem();
            TownsteadTickContext.observe(worker);
            invoke("tick.WorkToolTicker", "tick", worker);
            require(TownsteadEquipmentProvenance.classify(worker, EquipmentSlot.MAINHAND, worker.getMainHandItem())
                    == TownsteadEquipmentProvenance.Origin.TEMPORARY_DISPLAY, "display untracked");
            require(ItemStack.matches(original, TownsteadEquipmentProvenance.stashedOriginal(worker.getUUID())), "stash lost");
            ((Villager) worker).setVillagerData(((Villager) worker).getVillagerData().setProfession(VillagerProfession.NONE));
            invoke("tick.WorkToolTicker", "tick", worker);
            require(ItemStack.matches(original, worker.getMainHandItem()), "hand not restored");
            require(!TownsteadEquipmentProvenance.tracked(worker.getUUID()), "provenance not cleared");
        });
        if (!v1) check("work tool copies use argument without tick context", () -> {
            LivingEntity worker = worker(level);
            TownsteadTickContext.clear();
            invoke("tick.WorkToolTicker", "tick", worker);
            require(TownsteadEquipmentProvenance.classify(worker, EquipmentSlot.MAINHAND, worker.getMainHandItem())
                    == TownsteadEquipmentProvenance.Origin.TEMPORARY_DISPLAY, "display untracked outside tick");
        });
        if (!v1) check("work tool forget uses argument, not previous tick", () -> {
            LivingEntity target = worker(level);
            LivingEntity previous = worker(level);
            TownsteadEquipmentProvenance.displayTool(target.getUUID(), new ItemStack(Items.IRON_HOE));
            TownsteadEquipmentProvenance.displayTool(previous.getUUID(), new ItemStack(Items.IRON_HOE));
            TownsteadTickContext.observe(previous);
            invoke("tick.WorkToolTicker", "forget", target);
            require(!TownsteadEquipmentProvenance.tracked(target.getUUID()), "target record remains");
            require(TownsteadEquipmentProvenance.tracked(previous.getUUID()), "unrelated record deleted");
        });
        check("protected storage outside entity tick", () -> storage(level, null));
        check("storage uses its own dimension", () -> storage(server.getLevel(Level.NETHER), villager));
        check("property switch off restores sourcing", () -> {
            McaCrimeConfig.COMMON.townsteadPropertyLaw.set(false);
            TownsteadTickContext.observe(villager);
            require(!protectedStorage(level, new BlockPos(32, 80, 32)), "protection stayed active");
        });
        check("non-food cannot start custody consumption", () -> require(
                !TownsteadBridge.feedInCustody(villager, new ItemStack(Items.STONE), null).orElse(true), "stone accepted"));
        check("custody feeding consumes one supply and does not double-feed", () -> {
            BlockPos hold = new BlockPos(0, 80, 0);
            level.getChunkAt(hold);
            level.setBlockAndUpdate(hold, Blocks.CHEST.defaultBlockState());
            Container chest = (Container) level.getBlockEntity(hold);
            chest.setItem(0, new ItemStack(Items.BREAD, 2));
            Object needs = call(state, "needs");
            call(needs, "setHunger", 0);
            call(needs, "setThirst", 20);
            CustodyRecord record = new CustodyRecord(villager.getUUID(), false, true,
                    CustodyOwner.guard(UUID.randomUUID()), 0, hold, level.dimension().location());
            record.setRemainingJailTicks(1200);
            CustodyCareService.clearAll();
            var data = CrimeWorldData.get(server);
            require(CustodyCareService.tick(level, data, record, villager) == CustodyCareService.Result.FED,
                    "hungry prisoner was not fed");
            require(chest.getItem(0).getCount() == 1, "meal did not consume exactly one bread");
            require(CustodyCareService.tick(level, data, record, villager) == CustodyCareService.Result.SKIPPED,
                    "care interval ignored");
            require(chest.getItem(0).getCount() == 1, "repeat care consumed another bread");
            require(record.getRemainingJailTicks() == 1200, "feeding altered sentence");
            level.removeBlock(hold, false);
        });
        check("custody recovery preserves sentence through save and load", () -> {
            BlockPos hold = new BlockPos(100, 80, 100);
            level.getChunkAt(hold);
            CustodyRecord record = new CustodyRecord(villager.getUUID(), false, true,
                    CustodyOwner.guard(UUID.randomUUID()), 0, hold, level.dimension().location());
            record.setRemainingJailTicks(1200);
            CustodyCareService.clearAll();
            require(CustodyCareService.tick(level, CrimeWorldData.get(server), record, villager)
                    == CustodyCareService.Result.RECOVERING, "starving prisoner remained confined");
            record = CustodyRecord.load(record.save());
            require(record.getRemainingJailTicks() == 1200, "recovery erased sentence");
            require("supplies".equals(dev.otectus.mcacrime.facility.CustodyCarePolicy.pauseKey(record.getRecoveryReason())),
                    "pause is explained as " + record.getRecoveryReason());
            // Still hungry, no longer in danger: enough for the sentence to run again.
            call(call(state, "needs"), "setHunger", 40);
            CustodyCareService.clearAll();
            require(CustodyCareService.tick(level, CrimeWorldData.get(server), record, villager)
                    == CustodyCareService.Result.RECOVERED, "recovered prisoner did not resume custody");
            require(record.getRemainingJailTicks() == 1200, "recovery completion erased sentence");
        });
        check("global switch disables live queries and can rebind", () -> {
            try {
                McaCrimeConfig.COMMON.townsteadEnabled.set(false);
                require(!TownsteadBridge.villager(villager).isAvailable(), "query ignored kill switch");
                require(!TownsteadBridge.isAvailable(), "bridge still effective");
                require(TownsteadSnapshotCache.snapshot(villager) == TownsteadSnapshotCache.UNKNOWN, "stale cache active");
                TownsteadBridge.reload();
                require(TownsteadBridge.state() == TownsteadBridge.State.OFF, "reload did not turn off");
                McaCrimeConfig.COMMON.townsteadEnabled.set(true);
                TownsteadBridge.reload();
                require(TownsteadBridge.villager(villager).isAvailable(), "reload did not re-enable");
            } finally {
                McaCrimeConfig.COMMON.townsteadEnabled.set(true);
                TownsteadBridge.reload();
            }
        });
        if (!v1) check("cleanup while disabled cannot resurrect a stash", () -> {
            try {
                TownsteadEquipmentProvenance.stashedOriginal(villager.getUUID(), new ItemStack(Items.DIAMOND));
                McaCrimeConfig.COMMON.townsteadEquipmentProvenance.set(false);
                invoke("tick.WorkToolTicker", "forget", villager);
                McaCrimeConfig.COMMON.townsteadEquipmentProvenance.set(true);
                require(!TownsteadEquipmentProvenance.tracked(villager.getUUID()), "obsolete stash survived cleanup");
            } finally { McaCrimeConfig.COMMON.townsteadEquipmentProvenance.set(true); }
        });
        check("all common mixins applied", () -> {
            Class.forName(ROOT + "tick.GuardRestEnforcerTicker");
            for (String name : v1 ? List.of("GuardRestYieldMixin", "ReactionLockGateMixin", "StoragePolicyMixin")
                    : List.of("GuardRestYieldMixin", "ReactionLockGateMixin", "WorkToolProvenanceMixin", "StoragePolicyMixin"))
                require(TownsteadMixinStatus.isApplied(name), name + " did not apply");
            if (v1) {
                require(!TownsteadMixinStatus.isApplied("WorkToolProvenanceMixin"), "legacy work-tool mixin applied to 0.8.0");
                require(TownsteadMixinStatus.refusal("WorkToolProvenanceMixin").isPresent(),
                        "legacy work-tool mixin not refused by structure");
            }
        });
    }

    /** Townstead with the v1 API (0.8.0+): negotiation, sources, subscriptions, settings and care. */
    private void v1Checks(ServerLevel level, LivingEntity villager, Object state) throws Exception {
        check("v1 negotiated at generation 1, revision 2 or later", () -> require(TownsteadBridge.apiGeneration() == 1
                && TownsteadBridge.apiRevision() >= 2, TownsteadBridge.apiStatus()));
        check("one source per capability: v1 where it can answer", () -> {
            for (TownsteadCapability capability : List.of(TownsteadCapability.READ_VILLAGER, TownsteadCapability.READ_NEEDS,
                    TownsteadCapability.READ_SCHEDULE, TownsteadCapability.READ_CALENDAR, TownsteadCapability.READ_BUILDING,
                    TownsteadCapability.BUILDING_ENUMERATION, TownsteadCapability.DISPATCH_REACTION,
                    TownsteadCapability.VILLAGE_IDENTITY, TownsteadCapability.EVENT_SUBSCRIPTIONS,
                    TownsteadCapability.WORLD_SETTINGS, TownsteadCapability.CHRONICLE_EMIT))
                require(TownsteadBridge.source(capability) == TownsteadCapabilitySource.V1_API,
                        capability.id() + " from " + TownsteadBridge.source(capability));
            require(TownsteadBridge.source(TownsteadCapability.STAGE_CAPABILITIES) == TownsteadCapabilitySource.INTERNAL,
                    "stage flags must stay on the validated legacy read");
            require(TownsteadBridge.source(TownsteadCapability.NEEDS_RECOVERY_GATE) == TownsteadCapabilitySource.LEGACY_API,
                    "recovery gate source " + TownsteadBridge.source(TownsteadCapability.NEEDS_RECOVERY_GATE));
            require(TownsteadBridge.source(TownsteadCapability.PROP_DETECTION) == TownsteadCapabilitySource.INTERNAL,
                    "prop detection source");
        });
        check("legacy overlay revision is never used beside v1", () -> {
            require(TownsteadBridge.source(TownsteadCapability.BUILDING_FRESHNESS) == TownsteadCapabilitySource.NONE,
                    "freshness source " + TownsteadBridge.source(TownsteadCapability.BUILDING_FRESHNESS));
            require(!TownsteadBridge.villageRevision(level, 0).isAvailable(), "a revision was produced beside v1");
        });
        check("event subscriptions open once and survive a reload without duplication", () -> {
            List<String> before = TownsteadBridge.eventSubscriptions();
            require(before.stream().anyMatch(name -> name.endsWith("BuildingRemovedEvent")), "no building events: " + before);
            require(before.stream().noneMatch(name -> name.startsWith("unavailable:")), "unavailable events: " + before);
            TownsteadBridge.reload();
            List<String> after = TownsteadBridge.eventSubscriptions();
            require(after.equals(before), "subscriptions changed across reload: " + before + " -> " + after);
        });
        check("world systems are read from Townstead's settings", () -> {
            var systems = TownsteadSettingsCache.systems(server);
            require(systems.containsKey("chronicles") && systems.containsKey("work"), "systems " + systems);
            results.add("OBSERVED systems " + systems);
        });
        check("v1 needs carry their own scales", () -> {
            TownsteadNeedsView needs = TownsteadBridge.needs(villager).orElse(null);
            require(needs != null && needs.scaled(), "needs not scaled: " + TownsteadBridge.needs(villager).describe());
            require(needs.level(TownsteadNeedReading.ENERGY).isPresent(), "no energy reading");
            results.add("OBSERVED " + needs.describe());
        });
        check("a disabled need never puts a prisoner into recovery", () -> {
            Object needs = call(state, "needs");
            call(needs, "setHunger", 100);
            call(needs, "setThirst", 0);
            TownsteadNeedsView view = TownsteadBridge.needs(villager).orThrow();
            boolean thirstOn = view.thirstApplicable();
            CustodyRecord record = new CustodyRecord(villager.getUUID(), false, true,
                    CustodyOwner.guard(UUID.randomUUID()), 0, new BlockPos(200, 80, 200), level.dimension().location());
            record.setRemainingJailTicks(600);
            CustodyCareService.clearAll();
            CustodyCareService.Result result = CustodyCareService.tick(level, CrimeWorldData.get(server), record, villager);
            results.add("OBSERVED thirst simulated=" + thirstOn + " -> " + result);
            require(thirstOn ? result == CustodyCareService.Result.RECOVERING : result == CustodyCareService.Result.WELL,
                    "thirst " + (thirstOn ? "on" : "off") + " gave " + result);
            call(needs, "setThirst", 20);
        });
        check("town range and nearest settlement answer without inventing one", () -> {
            BlockPos far = new BlockPos(9000, 80, 9000);
            require(!TownsteadBridge.villageWithin(level, far).isAvailable(), "invented a containing village");
            require(!TownsteadBridge.villageNearest(level, far).isFailed(), "nearest failed");
        });
        check("reaction lock is readable through v1", () -> require(TownsteadBridge.reactionLocked(villager).isAvailable(),
                TownsteadBridge.reactionLocked(villager).describe()));
        check("Townstead's own Crime bridge is detected", () -> require(TownsteadBridge.nativeChronicleBridge(),
                "OtectusBridge not detected"));
        results.add("OBSERVED capture amnesty merged=" + TownsteadBridge.nativeCaptureAmnesty());
        results.add("OBSERVED chronicle routing " + TownsteadChronicleRouting.describe(TownsteadDiagnostics.chronicleFacts(server)));
        check("a chronicle consequence is emitted once, only after its claim is saved", () -> chronicleCheck(level));
        if (net.minecraftforge.fml.ModList.get().isLoaded("mcareputation") && !McaCrimeConfig.COMMON.enableReputation.get()) {
            check("with MCA: Reputation not receiving deeds, MCA: Crime fills the deed gap only when switched on",
                    () -> deedGapCheck(level));
        }
    }

    /**
     * MCA: Reputation installed but not receiving MCA: Crime's deeds: Townstead's own bridge then reads no
     * CrimeCommittedEvent, so a public deed reaches Chronicles only if MCA: Crime queues it, and only with
     * {@code chronicleConsequences} on. The offender is never online here, so the entry is queued, not emitted.
     */
    private void deedGapCheck(ServerLevel level) throws Exception {
        boolean configured = McaCrimeConfig.COMMON.townsteadChronicleConsequences.get();
        var family = TownsteadChronicleRouting.Family.PLAYER_DEED;
        CrimeWorldData data = CrimeWorldData.get(server);
        try {
            McaCrimeConfig.COMMON.townsteadChronicleConsequences.set(false);
            require(!dev.otectus.mcacrime.integration.TownsteadChronicles.publishes(server, family),
                    "MCA: Crime publishes deeds with chronicleConsequences off");
            McaCrimeConfig.COMMON.townsteadChronicleConsequences.set(true);
            require(dev.otectus.mcacrime.integration.TownsteadChronicles.publishes(server, family),
                    "routing " + TownsteadChronicleRouting.describe(TownsteadDiagnostics.chronicleFacts(server)));
            var open = publicTheft(level, java.util.Map.of("detection", "command"));
            var masked = publicTheft(level, java.util.Map.of("detection", "command",
                    dev.otectus.mcacrime.ledger.CrimeContext.MASKED, "true"));
            dev.otectus.mcacrime.integration.CrimeIntegrationHooks.onCommitted(server, open);
            dev.otectus.mcacrime.integration.CrimeIntegrationHooks.onCommitted(server, masked);
            UUID openId = dev.otectus.mcacrime.integration.TownsteadChronicles.operationIdFor(family, open.id());
            UUID maskedId = dev.otectus.mcacrime.integration.TownsteadChronicles.operationIdFor(family, masked.id());
            var queued = data.pendingOperations(dev.otectus.mcacrime.integration.IntegrationTargets.TOWNSTEAD_CHRONICLE);
            var deed = queued.stream().filter(operation -> operation.operationId().equals(openId)).findFirst();
            require(deed.isPresent(), "the public, witnessed, unmasked deed was not queued");
            require(dev.otectus.mcacrime.integration.TownsteadChronicles.KEY_DEED.equals(
                    deed.get().payload().getString("trigger")), "trigger " + deed.get().payload());
            require(queued.stream().noneMatch(operation -> operation.operationId().equals(maskedId)),
                    "a masked deed was queued");
            require(data.pendingOperations(dev.otectus.mcacrime.integration.IntegrationTargets.REPUTATION_RECORD_INCIDENT)
                    .stream().noneMatch(operation -> open.id().equals(operation.crimeRecordId())),
                    "an MCA: Reputation incident was queued with delivery off");
            results.add("OBSERVED deed routing " + TownsteadChronicleRouting.route(family,
                    TownsteadDiagnostics.chronicleFacts(server)));
            data.discardOperation(openId);
        } finally {
            McaCrimeConfig.COMMON.townsteadChronicleConsequences.set(configured);
        }
    }

    /** A theft by a player, public (command-detected), witnessed, in this level's village 0. */
    private static dev.otectus.mcacrime.api.model.CrimeRecordView publicTheft(ServerLevel level,
                                                                              java.util.Map<String, String> context) {
        return new dev.otectus.mcacrime.api.model.CrimeRecordView(UUID.randomUUID(), UUID.randomUUID(),
                java.util.Optional.empty(), dev.otectus.mcacrime.crime.type.CrimeIds.THEFT,
                java.util.Optional.of(new dev.otectus.mcacrime.api.model.CrimeCommunityKey(level.dimension().location(), 0)),
                java.util.Set.of(UUID.randomUUID()), true, level.getGameTime(), 0L, 0L, 0L, 0L,
                dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED, 0L, java.util.Optional.empty(), context);
    }

    /**
     * MCA: Crime's own Chronicle entry, live: queued, claimed, made durable by a real save, emitted into
     * Townstead once, and never queued again. Delivery passes are driven directly because the whole harness
     * runs inside one server tick, and the pump would wait twenty ticks between passes.
     */
    private void chronicleCheck(ServerLevel level) throws Exception {
        boolean configured = McaCrimeConfig.COMMON.townsteadChronicleConsequences.get();
        LivingEntity actor = villager(level);
        BlockPos spawn = level.getSharedSpawnPos();
        actor.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0.0F, 0.0F);
        require(level.addFreshEntity(actor), "could not spawn the chronicle actor");
        McaCrimeConfig.COMMON.townsteadChronicleConsequences.set(true);
        try {
            var family = TownsteadChronicleRouting.Family.FACILITY_RECOVERY;
            require(dev.otectus.mcacrime.integration.TownsteadChronicles.publishes(server, family),
                    "routing " + TownsteadChronicleRouting.describe(TownsteadDiagnostics.chronicleFacts(server)));
            String key = dev.otectus.mcacrime.integration.TownsteadChronicles.KEY_CUSTODY_CARE;
            String reason = "runtime check " + level.getGameTime();
            String subject = "runtime-check:" + actor.getUUID();
            java.util.Map<String, String> params = java.util.Map.of("reason", reason);
            require(dev.otectus.mcacrime.integration.TownsteadChronicles.enqueue(server, family, actor.getUUID(), null,
                    key, 1.0F, params, subject, null), "not queued");
            UUID id = dev.otectus.mcacrime.integration.TownsteadChronicles.operationIdFor(family, subject);
            CrimeWorldData data = CrimeWorldData.get(server);
            int before = chronicleCounter(actor.getUUID(), key);
            require(deliverOnce(data, id).equals("AWAITING_LINK"), "the first pass did not claim");
            require(deliverOnce(data, id).equals("AWAITING_LINK"), "emitted before the claim was saved");
            require(chronicleCounter(actor.getUUID(), key) == before, "Townstead was called before the save");
            require(pendingChronicle(data, id).payload().getBoolean("claimed"), "the claim is not in the saved data");
            level.getDataStorage().save();
            require(deliverOnce(data, id).equals("SUCCESS"), "no emit after the save");
            require(data.hasOneShotReceipt(id), "no receipt");
            int after = chronicleCounter(actor.getUUID(), key);
            require(after == before + 1, "Townstead's counter went " + before + " -> " + after);
            Object entry = recentChronicle(key, reason);
            require(entry != null, "no " + key + " entry among Townstead's recent chronicle events");
            require(!dev.otectus.mcacrime.integration.TownsteadChronicles.enqueue(server, family, actor.getUUID(), null,
                    key, 1.0F, params, subject, null), "queued again after its receipt");
            results.add("OBSERVED chronicle entry " + call(entry, "eventId") + " (" + key + "), counter " + before
                    + " -> " + after);
        } finally {
            McaCrimeConfig.COMMON.townsteadChronicleConsequences.set(configured);
            actor.discard();
        }
    }

    private static dev.otectus.mcacrime.integration.CrimeIntegrationOperation pendingChronicle(CrimeWorldData data,
                                                                                               UUID id) {
        return data.pendingOperations(dev.otectus.mcacrime.integration.IntegrationTargets.TOWNSTEAD_CHRONICLE).stream()
                .filter(operation -> operation.operationId().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("the chronicle operation left the outbox early"));
    }

    /** One pump pass over one operation, through the pump's own deliver-then-record pair; the outcome's name. */
    private String deliverOnce(CrimeWorldData data, UUID id) throws Exception {
        var operation = pendingChronicle(data, id);
        Class<?> chronicles = dev.otectus.mcacrime.integration.TownsteadChronicles.class;
        Method deliver = chronicles.getDeclaredMethod("deliver", MinecraftServer.class, CrimeWorldData.class,
                dev.otectus.mcacrime.integration.CrimeIntegrationOperation.class);
        deliver.setAccessible(true);
        Object outcome = deliver.invoke(null, server, data, operation);
        Method record = chronicles.getDeclaredMethod("record", CrimeWorldData.class,
                dev.otectus.mcacrime.integration.CrimeIntegrationOperation.class,
                dev.otectus.mcacrime.integration.DeliveryOutcome.class, long.class);
        record.setAccessible(true);
        record.invoke(null, data, operation, outcome, server.overworld().getGameTime());
        return outcome.toString();
    }

    private Object chronicles() throws Exception {
        Object api = Class.forName(ROOT + "api.v1.TownsteadApiV1").getMethod("get").invoke(null);
        return Class.forName(ROOT + "api.v1.TownsteadApiV1").getMethod("chronicles").invoke(api);
    }

    private int chronicleCounter(UUID subject, String key) throws Exception {
        return (int) Class.forName(ROOT + "api.v1.ChroniclesApi")
                .getMethod("counter", MinecraftServer.class, UUID.class, String.class)
                .invoke(chronicles(), server, subject, key);
    }

    private Object recentChronicle(String templateId, String reason) throws Exception {
        java.util.function.Predicate<Object> match = view -> {
            try {
                return templateId.equals(call(view, "templateId"))
                        && reason.equals(((java.util.Map<?, ?>) call(view, "params")).get("reason"));
            } catch (Exception e) {
                return false;
            }
        };
        List<?> found = (List<?>) Class.forName(ROOT + "api.v1.ChroniclesApi")
                .getMethod("recent", java.util.function.Predicate.class, int.class).invoke(chronicles(), match, 64);
        return found.isEmpty() ? null : found.get(0);
    }

    /** Townstead 0.8.0's display props: shown by the work-tool ticker, never an item of their own. */
    private void propChecks(ServerLevel level) throws Exception {
        check("work tool prop is recognised and the real items exist once", () -> {
            LivingEntity worker = worker(level);
            worker.setId((int) ((20 - level.getGameTime() % 20) % 20)); // 0.8.0 checks every 20 ticks
            invoke("tick.WorkToolTicker", "tick", worker);
            ItemStack held = worker.getMainHandItem();
            require(held.is(Items.IRON_HOE), "ticker did not show the hoe: " + held);
            require(TownsteadProps.isDisplayProp(held), "shown hoe is not a prop");
            require(TownsteadEquipmentProvenance.classify(worker, EquipmentSlot.MAINHAND, held)
                    == TownsteadEquipmentProvenance.Origin.TEMPORARY_DISPLAY, "prop classified as owned gear");
            var inventory = ((AbstractVillager) worker).getInventory();
            int swords = 0;
            int hoes = 0;
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                if (inventory.getItem(i).is(Items.DIAMOND_SWORD)) swords += inventory.getItem(i).getCount();
                if (inventory.getItem(i).is(Items.IRON_HOE)) hoes += inventory.getItem(i).getCount();
            }
            require(swords == 1, "displaced sword count " + swords);
            require(hoes == 1, "real hoe count " + hoes);
            require(TownsteadEquipmentProvenance.unclaimedStash(worker).isEmpty(), "legacy stash replayed on 0.8.0");
            require(new dev.otectus.mcacrime.frisk.EquipmentInventoryProvider().peek(worker,
                    new dev.otectus.mcacrime.frisk.FriskSlotRef("equipment", dev.otectus.mcacrime.frisk.FriskSlotKind.HOTBAR,
                            EquipmentSlot.MAINHAND.ordinal())).isEmpty(), "a search could seize the prop");
            require(!dev.otectus.mcacrime.item.weapon.WeaponDetector.drawnWeapon(worker, true).isPresent()
                    || !TownsteadProps.isDisplayProp(worker.getMainHandItem()), "a prop counted as a drawn weapon");
        });
    }

    private void storage(ServerLevel level, LivingEntity previous) throws Exception {
        McaCrimeConfig.COMMON.townsteadPropertyLaw.set(true);
        BlockPos pos = new BlockPos(level == server.overworld() ? 32 : 64, 80, 32);
        var policy = PropertyPolicy.container(level.dimension().location(), pos, null, PropertyOwnerKind.FACILITY,
                null, PropertyAccessRule.FORBIDDEN, true, PropertySource.MANUAL, "runtime-check", level.getGameTime());
        require(PropertyRegistry.put(server, policy), "could not register policy");
        if (previous == null) TownsteadTickContext.clear(); else TownsteadTickContext.observe(previous);
        require(protectedStorage(level, pos), "reserved storage can be sourced");
        require(!protectedStorage(level, new BlockPos(33, 80, 32)), "unclaimed storage protected");
    }

    private boolean protectedStorage(ServerLevel level, BlockPos pos) throws Exception {
        Object context = Class.forName(ROOT + "storage.StorageSearchContext").getConstructor(ServerLevel.class).newInstance(level);
        return (boolean) context.getClass().getMethod("isProtectedStorage", BlockPos.class,
                net.minecraft.world.level.block.state.BlockState.class).invoke(context, pos, Blocks.CHEST.defaultBlockState());
    }

    private LivingEntity worker(ServerLevel level) {
        LivingEntity worker = villager(level);
        level.setDayTime(6000);
        worker.setId((int) ((10 - level.getGameTime() % 10) % 10));
        Villager v = (Villager) worker;
        v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.FARMER));
        v.getBrain().setSchedule(Schedule.VILLAGER_DEFAULT);
        ((AbstractVillager) worker).getInventory().setItem(0, new ItemStack(Items.IRON_HOE));
        worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
        return worker;
    }

    private LivingEntity villager(ServerLevel level) {
        var type = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation("mca", "male_villager"));
        if (type == null || !ForgeRegistries.ENTITY_TYPES.getKey(type).toString().equals("mca:male_villager")) throw new AssertionError("MCA male entity type missing");
        return (LivingEntity) type.create(level);
    }

    private void claim(LivingEntity entity, long now) {
        require(CrimeActivityRegistry.claim(entity.getUUID(), entity.level().dimension().location(),
                CrimeActivityView.Kind.ESCORT, "runtime-check", now) != 0, "claim refused");
    }

    private static Object invoke(String type, String name, Object... args) throws Exception {
        for (Method method : Class.forName(ROOT + type).getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                method.setAccessible(true);
                return method.invoke(null, args);
            }
        }
        throw new NoSuchMethodException(type + "." + name);
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == args.length)
                return method.invoke(target, args);
        }
        throw new NoSuchMethodException(name);
    }

    private void check(String name, Checked body) {
        try { body.run(); results.add("PASS " + name); }
        catch (Throwable failure) { results.add("FAIL " + name + ": " + failure); failure.printStackTrace(); }
        finally { TownsteadTickContext.clear(); CrimeActivityRegistry.clearAll(); }
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
}
