package dev.otectus.mcacrime.gametest;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.SettlementRecord;
import net.minecraft.network.chat.Component;
import dev.otectus.mcacrime.facility.JailDeletion;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PearlfallsGameTests {
    private PearlfallsGameTests() {}

    private static int run(CommandSourceStack source, String suffix) {
        try {
            return source.getServer().getCommands().getDispatcher().execute("crime facility " + suffix, source);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(suffix, e);
        }
    }

    /** Install village zero for this synchronous command sequence only. */
    @SuppressWarnings("unchecked")
    private static Runnable nameVillage(net.minecraft.server.level.ServerLevel level) {
        try {
            String data = "net.conczin.mca.server.world.data.";
            Class<?> managerClass = Class.forName(data + "VillageManager");
            Object manager = managerClass.getMethod("get", net.minecraft.server.level.ServerLevel.class)
                    .invoke(null, level);
            var field = managerClass.getDeclaredField("villages");
            field.setAccessible(true);
            var villages = (java.util.Map<Integer, Object>) field.get(manager);
            var type = Class.forName(data + "Village");
            Object village = type.getConstructor(int.class, net.minecraft.server.level.ServerLevel.class)
                    .newInstance(0, level);
            type.getMethod("setName", String.class).invoke(village, "Pearlfalls");
            Object previous = villages.put(0, village);
            return () -> {
                if (previous == null) villages.remove(0);
                else villages.put(0, previous);
            };
        } catch (ReflectiveOperationException unavailable) {
            throw new AssertionError(unavailable);
        }
    }

    @GameTest(template = "platform", timeoutTicks = 100)
    public static void pearlfallsCommandResults(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        var store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        var source = server.createCommandSourceStack().withLevel(level);
        int current = run(source, "jails");
        int retired = run(source, "jails retired");
        var ids = new ArrayList<UUID>();
        var before = new net.minecraft.nbt.CompoundTag();
        store.save(before);
        var prisoner = UUID.fromString("e223e841-599c-4112-afa3-d21ff05d8913");
        var assignment = new dev.otectus.mcacrime.facility.FacilityAssignment(
                UUID.fromString("b7278321-0000-4000-8000-000000000009"),
                dev.otectus.mcacrime.facility.TownsteadBuildingRef.unbound(level.dimension().location()),
                dev.otectus.mcacrime.facility.FacilityRole.JAIL_CELL, new BlockPos(-346, 84, 1009),
                1, "Pearlfalls", level.getGameTime());
        var data = CrimeWorldData.get(server);
        helper.assertTrue(data.facility(assignment.id()) == null, "fixture assignment already present");
        Runnable cleanup = nameVillage(level);
        try {
            helper.assertTrue(dev.otectus.mcacrime.compat.mca.McaHandles.villageName(level, 0)
                    .filter("Pearlfalls"::equals).isPresent(), "village name was not read through the MCA bridge");
            helper.assertTrue(data.putFacility(assignment), "assignment registration");
            helper.assertTrue(run(source, "remove b7278321") == 1, "manual removal failed");
            for (int i = 0; i < 6; i++) {
                UUID id = i == 2 ? UUID.fromString("de606039-0000-4000-8000-000000000002")
                        : new UUID(0x1000000000000000L, i + 1);
                BlockPos entrance = switch (i) {
                    case 0 -> new BlockPos(-342, 84, 1008);
                    case 2 -> new BlockPos(-230, 63, 879);
                    default -> new BlockPos(100 * i, 64, 200);
                };
                helper.assertTrue(store.jail(id) == null, "Pearlfalls fixture ID already present");
                var jail = new PermanentJail(id, level.dimension().location(), i < 3 ? 0 : 2,
                        i < 2 ? PermanentJail.Origin.COMMISSIONED : PermanentJail.Origin.PLAYER_BUILT,
                        entrance.west(), entrance.east(4), entrance,
                        List.of(new PermanentJail.Slot(0, entrance.east(2), entrance.east(), true)),
                        0, PermanentJail.State.ACTIVE, "Cell" + i, 10, List.of());
                helper.assertTrue(store.put(jail), "fixture registration failed");
                ids.add(id);
            }
            helper.assertTrue(run(source, "jails") == current + 6, "six current jails");
            var messages = new ArrayList<Component>();
            var recorder = new net.minecraft.commands.CommandSource() {
                public void sendSystemMessage(Component message) { messages.add(message); }
                public boolean acceptsSuccess() { return true; }
                public boolean acceptsFailure() { return true; }
                public boolean shouldInformAdmins() { return false; }
            };
            var here = new BlockPos(-347, 84, 1011);
            var dim = level.dimension().location();
            helper.assertTrue(store.putSettlement(new SettlementRecord(SettlementRecord.mcaKey(dim, 0), dim,
                    null, null, "mca", "plains", SettlementRecord.ElevationMode.SURFACE, false, false, null,
                    here.offset(-12, -8, -12), here.offset(12, 8, 12), here, 0, "Pearlfalls",
                    SettlementRecord.Status.COMMISSIONED, "", 0, 0, 0, null, 1, 1)), "settlement registration");
            var console = new CommandSourceStack(recorder, net.minecraft.world.phys.Vec3.atCenterOf(here),
                    net.minecraft.world.phys.Vec2.ZERO, level, 4, "Console", Component.literal("Console"), server, null);
            helper.assertTrue(run(console, "list here") == 3, "Pearlfalls must include only village zero");
            messages.clear();
            helper.assertTrue(run(console, "remove de606039") == 0, "assignment removal must refuse");
            helper.assertTrue(messages.stream().flatMap(root -> java.util.stream.Stream.concat(
                    java.util.stream.Stream.of(root), root.getSiblings().stream())).anyMatch(message ->
                    message.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                    && text.getKey().equals("mcacrime.facility.wrong_remove")
                    && java.util.Arrays.toString(text.getArgs()).contains("Pearlfalls")
                    && java.util.Arrays.toString(text.getArgs()).contains("de606039")), "wrong removal advice " + messages);
            var publicSource = console.withPermission(0);
            var dispatcher = server.getCommands().getDispatcher();
            helper.assertTrue(dispatcher.parse("crime facility list all", publicSource).getReader().canRead(),
                    "unprivileged facility enumeration accepted");
            helper.assertTrue(dispatcher.parse("crime facility retire de606039", publicSource).getReader().canRead(),
                    "unprivileged retirement accepted");
            helper.assertTrue(run(source, "retire 10000000") == 0, "ambiguous ID accepted");
            long now = level.getGameTime();
            helper.assertTrue(store.claim(new CellOccupancy(ids.get(2), 0, prisoner, null, false, now, now + 100), now),
                    "could not reserve Cell2");
            helper.assertTrue(run(source, "retire de606039") == 0, "retired reserved jail");
            helper.assertTrue(run(source, "jails current") == current + 6, "refusal changed registry");
            store.release(prisoner);
            int retirement = run(source, "retire DE606039");
            if (retirement == 0 && JailDeletion.checking(server)) {
                helper.assertTrue(store.jail(ids.get(2)).active(), "mutated while offline evidence was pending");
                // The finally block removes the fixture before yielding to the next server tick.
                helper.runAfterDelay(2, () -> pearlfallsCommandResults(helper));
                return;
            }
            helper.assertTrue(retirement == 1, "retire failed");
            helper.assertTrue(run(source, "jails") == current + 5, "retired jail still visible");
            helper.assertTrue(run(source, "jails retired") == retired + 1, "missing history");
            var beforeReport = new net.minecraft.nbt.CompoundTag();
            store.save(beforeReport);
            helper.assertTrue(run(source, "migration") == current + retired + 6, "migration count");
            helper.assertTrue(run(source, "migration 999") == current + retired + 6, "paged migration");
            run(source, "route");
            var afterReport = new net.minecraft.nbt.CompoundTag();
            store.save(afterReport);
            helper.assertTrue(beforeReport.equals(afterReport), "migration report wrote to the store");
            helper.assertTrue(run(source, "jails all 999") == current + retired + 6, "wrong paged count");
            helper.assertTrue(run(source, "retire de606039") == 0, "duplicate retirement");
            helper.assertTrue(run(source, "restore de606039") == 0, "restored unverified site");
            var retiredSite = store.jail(ids.get(2));
            helper.assertTrue(run(source, "delete de606039") == 1, "preview refused");
            helper.assertTrue(run(source, "delete de606039 cancel") == 1, "could not cancel");
            helper.assertTrue(store.jail(ids.get(2)) != null, "cancel removed the jail");
            var preview = JailDeletion.preview(source, retiredSite).orElseThrow();
            String command = "delete " + retiredSite.id() + " confirm " + preview.token();
            helper.assertTrue(store.claim(new CellOccupancy(ids.get(2), 7, prisoner, null, false, now, now + 100), now),
                    "could not simulate orphan hold");
            helper.assertTrue(run(source, command) == 0, "deleted jail with a new hold");
            store.release(prisoner);
            helper.assertTrue(run(source, command) == 0, "stale confirmation reused");
            var fresh = JailDeletion.preview(source, retiredSite).orElseThrow();
            String commit = "delete " + retiredSite.id() + " confirm " + fresh.token();
            helper.assertTrue(run(source, commit) == 1, "confirmation rejected");
            helper.assertTrue(run(source, commit) == 0, "replayed confirmation");
            helper.assertTrue(run(source, "inspect de606039") == 0, "deleted site visible");
            helper.assertTrue(run(source, "jails all") == current + retired + 5, "bad registry count");
        } finally {
            if (store.forPrisoner(prisoner, level.getGameTime()).filter(r -> ids.contains(r.jailId())).isPresent())
                store.release(prisoner);
            store.load(before, (key, row) -> { throw new AssertionError(key); });
            data.removeFacility(assignment.id());
            cleanup.run();
        }
        helper.succeed();
    }

    @GameTest(template = "platform", timeoutTicks = 100)
    @SuppressWarnings("unchecked")
    public static void jailerEmployment(GameTestHelper helper) {
        var level = helper.getLevel();
        var relative = new BlockPos(4, 1, 4);
        var desk = helper.absolutePos(relative);
        var deskBlock = dev.otectus.mcacrime.block.CrimeBlocks.WARDENS_DESK.get();
        var facing = dev.otectus.mcacrime.block.WardensDeskBlock.FACING;
        var rotated = deskBlock.defaultBlockState().rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
        helper.assertTrue(rotated.getValue(facing) == net.minecraft.core.Direction.EAST, "desk rotation");
        for (var state : deskBlock.getStateDefinition().getPossibleStates()) {
            helper.assertTrue(net.minecraft.world.entity.ai.village.poi.PoiTypes.forState(state)
                    .filter(poi -> poi.is(dev.otectus.mcacrime.job.CrimePoiTypes.WARDENS_DESK_KEY)).isPresent(),
                    "desk facing has no job site " + state);
        }
        helper.setBlock(relative, rotated);
        var type = (net.minecraft.world.entity.EntityType<? extends net.minecraft.world.entity.Mob>)
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(
                        net.minecraft.resources.ResourceLocation.tryParse("mca:male_villager")).orElseThrow();
        var resident = (net.minecraft.world.entity.npc.Villager) helper.spawn(type, relative.west());
        resident.setAge(0);
        var site = net.minecraft.core.GlobalPos.of(level.dimension(), desk);
        var memory = net.minecraft.world.entity.ai.memory.MemoryModuleType.POTENTIAL_JOB_SITE;
        var profession = dev.otectus.mcacrime.job.CriminalProfessions.JAILER_ID;
        helper.assertTrue(dev.otectus.mcacrime.compat.McaCompat.isMcaVillager(resident), "Expected MCA resident");
        helper.assertTrue(dev.otectus.mcacrime.compat.OccupationCompat.applyProfessionVerified(resident,
                net.minecraft.resources.ResourceLocation.tryParse("minecraft:none")), "Expected unemployed villager");
        helper.assertTrue(dev.otectus.mcacrime.compat.OccupationCompat.takeExact(level, desk,
                dev.otectus.mcacrime.job.CrimePoiTypes.WARDENS_DESK_KEY).isPresent(), "Desk ticket unavailable");
        resident.getBrain().setMemory(memory, site);
        helper.assertTrue(net.minecraft.world.entity.ai.behavior.AssignProfessionFromJobSite.create()
                .tryStart(level, resident, level.getGameTime()), "Workstation assignment failed");
        helper.assertTrue(dev.otectus.mcacrime.compat.McaCompat.getProfessionId(resident)
                .filter(profession::equals).isPresent(), "MCA did not accept the jailer profession");
        var tag = resident.saveWithoutId(new net.minecraft.nbt.CompoundTag());
        resident.load(tag);
        helper.assertTrue(dev.otectus.mcacrime.compat.McaCompat.getProfessionId(resident)
                .filter(profession::equals).isPresent(), "Jailer profession lost after NBT reload");
        helper.assertTrue(dev.otectus.mcacrime.compat.OccupationCompat.jobSite(resident)
                .filter(site::equals).isPresent(), "Workstation lost after NBT reload");
        resident.discard();
        helper.setBlock(relative, net.minecraft.world.level.block.Blocks.AIR);
        helper.succeed();
    }

    @GameTest(template = "platform", timeoutTicks = 100)
    public static void onlyPrisonerBedsAreReserved(GameTestHelper helper) {
        var level = helper.getLevel();
        var foot = helper.absolutePos(new BlockPos(3, 1, 4));
        var staff = foot.east(3);
        var bed = net.minecraft.world.level.block.Blocks.RED_BED.defaultBlockState()
                .setValue(net.minecraft.world.level.block.BedBlock.FACING, net.minecraft.core.Direction.NORTH);
        for (var pos : List.of(foot, staff)) {
            level.setBlock(pos, bed, 2);
            level.setBlock(pos.north(), bed.setValue(net.minecraft.world.level.block.BedBlock.PART,
                    net.minecraft.world.level.block.state.properties.BedPart.HEAD), 2);
        }
        helper.runAfterDelay(3, () -> {
            var pois = level.getPoiManager();
            helper.assertTrue(pois.getType(foot.north()).isPresent() && pois.getType(staff.north()).isPresent(),
                    "Both beds should initially be homes");
            var slot = new PermanentJail.Slot(0, foot.west(), null, true, foot.west().north(), foot, foot);
            var jail = new PermanentJail(UUID.randomUUID(), level.dimension().location(), 0,
                    PermanentJail.Origin.PLAYER_BUILT, foot.west().north(), staff, foot.west(),
                    List.of(slot), 0, PermanentJail.State.ACTIVE, "Mixed use", 0, List.of());
            var saved = PermanentJail.load(jail.save());
            helper.assertTrue(saved != null && slot.equals(saved.slot(0)), "Bed identity lost on reload");
            dev.otectus.mcacrime.facility.PermanentJails.evictCivilianBedClaims(level, saved,
                    CrimeWorldData.get(level.getServer()));
            helper.assertTrue(pois.getType(foot.north()).isEmpty(), "Prisoner bed still available");
            helper.assertTrue(pois.getType(staff.north()).isPresent(), "Staff home removed");
            dev.otectus.mcacrime.facility.PermanentJails.restoreHomes(level, saved.withState(PermanentJail.State.RETIRED));
            helper.assertTrue(pois.getType(foot.north()).isPresent(), "Home missing after retirement");
            level.removeBlock(foot.north(), false);
            helper.assertTrue(!dev.otectus.mcacrime.facility.PermanentJails.bedReady(level, slot),
                    "A missing head must close this slot even with another bed nearby");
            helper.succeed();
        });
    }

    @GameTest(template = "platform", timeoutTicks = 100)
    public static void offlineBailRefundAndOverdueReviews(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        var data = CrimeWorldData.get(server);
        var store = data.store(PermanentJailStore.class);
        var records = dev.otectus.mcacrime.facility.PrisonRecords.of(server);
        var savedStore = new net.minecraft.nbt.CompoundTag();
        var savedRecords = new net.minecraft.nbt.CompoundTag();
        store.save(savedStore);
        records.save(savedRecords);
        long now = server.overworld().getGameTime();
        var jailId = UUID.randomUUID();
        var entrance = helper.absolutePos(new BlockPos(2, 1, 2));
        var jail = new PermanentJail(jailId, level.dimension().location(), 0,
                PermanentJail.Origin.PLAYER_BUILT, entrance.west(), entrance.east(4), entrance,
                List.of(new PermanentJail.Slot(0, entrance.east(2), entrance.east(), true)),
                0, PermanentJail.State.ACTIVE, "OfflineBailQA", now, List.of());
        var offlinePrisoner = UUID.randomUUID();
        var offlinePayer = UUID.randomUUID();
        var reqPrisoner = UUID.randomUUID();
        var reqSentence = UUID.randomUUID();
        var relSentence = UUID.randomUUID();
        var caseId = UUID.randomUUID();
        boolean prevBail = dev.otectus.mcacrime.McaCrimeConfig.COMMON.depositBail.get();
        boolean prevVisits = dev.otectus.mcacrime.McaCrimeConfig.COMMON.prisonVisits.get();
        try {
            dev.otectus.mcacrime.McaCrimeConfig.COMMON.depositBail.set(true);
            dev.otectus.mcacrime.McaCrimeConfig.COMMON.prisonVisits.set(true);
            helper.assertTrue(store.put(jail), "offline bail jail");
            helper.assertTrue(store.claim(new CellOccupancy(jailId, 0, reqPrisoner, reqSentence, true, now, now), now),
                    "offline request occupancy");
            data.addRecord(new dev.otectus.mcacrime.ledger.CrimeRecord(caseId, offlinePrisoner, null,
                    net.minecraft.resources.ResourceLocation.tryParse("mcacrime:theft"), java.util.OptionalInt.of(0), true,
                    now, 5, 0, 10, 1200, dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED).withSentence(relSentence));
            var changeBail = dev.otectus.mcacrime.facility.PrisonRecords.class.getDeclaredMethod("changeBail",
                    dev.otectus.mcacrime.facility.PrisonBail.class, dev.otectus.mcacrime.facility.PrisonBail.class);
            changeBail.setAccessible(true);
            var bailTick = dev.otectus.mcacrime.facility.PrisonBailService.class.getDeclaredMethod("tick",
                    net.minecraft.server.MinecraftServer.class, long.class);
            bailTick.setAccessible(true);
            var visitTick = dev.otectus.mcacrime.facility.PrisonVisits.class.getDeclaredMethod("tick",
                    net.minecraft.server.MinecraftServer.class, PermanentJailStore.class, long.class);
            visitTick.setAccessible(true);

            // 1) Overdue REQUESTED review while prisoner is offline -> lapses once with notice and history log.
            var req = new dev.otectus.mcacrime.facility.PrisonBail(reqSentence, reqPrisoner, "OfflineReq", jailId,
                    List.of(UUID.randomUUID()), 0, 1200, 16, null,
                    dev.otectus.mcacrime.economy.Currencies.active().id().toString(),
                    dev.otectus.mcacrime.facility.PrisonBail.Stage.REQUESTED, now, now + 100);
            helper.assertTrue((Boolean) changeBail.invoke(records, null, req), "seed requested bail");
            bailTick.invoke(null, server, now + 50);
            helper.assertTrue(records.bail(reqSentence).stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.REQUESTED,
                    "premature lapse");
            bailTick.invoke(null, server, now + 100);
            bailTick.invoke(null, server, now + 120);
            helper.assertTrue(records.bail(reqSentence).stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.LAPSED,
                    "overdue offline review did not lapse");
            long lapseNotices = data.news().envelopes.values().stream()
                    .filter(e -> e.recipient().equals(reqPrisoner) && e.primaryKind().equals("bail")).count();
            helper.assertTrue(lapseNotices == 1, "expected 1 lapse notice, got " + lapseNotices);
            helper.assertTrue(records.last(jailId, "bail_lapsed") != null, "missing bail_lapsed history");

            // 2) Overdue RELEASED hearing while prisoner is offline -> extends due instead of forfeiting.
            var relReq = new dev.otectus.mcacrime.facility.PrisonBail(relSentence, offlinePrisoner, "OfflineRel", jailId,
                    List.of(caseId), 10, 1200, 24, null,
                    dev.otectus.mcacrime.economy.Currencies.active().id().toString(),
                    dev.otectus.mcacrime.facility.PrisonBail.Stage.REQUESTED, now, now + 100);
            var relOffer = new dev.otectus.mcacrime.facility.PrisonBail(relSentence, offlinePrisoner, "OfflineRel", jailId,
                    List.of(caseId), 10, 1200, 24, null,
                    dev.otectus.mcacrime.economy.Currencies.active().id().toString(),
                    dev.otectus.mcacrime.facility.PrisonBail.Stage.OFFERED, now, now + 100);
            var relPaid = new dev.otectus.mcacrime.facility.PrisonBail(relSentence, offlinePrisoner, "OfflineRel", jailId,
                    List.of(caseId), 10, 1200, 24, offlinePayer,
                    dev.otectus.mcacrime.economy.Currencies.active().id().toString(),
                    dev.otectus.mcacrime.facility.PrisonBail.Stage.RELEASED, now, now + 500);
            helper.assertTrue((Boolean) changeBail.invoke(records, null, relReq), "seed rel req");
            helper.assertTrue((Boolean) changeBail.invoke(records, relReq, relOffer), "seed rel offer");
            helper.assertTrue((Boolean) changeBail.invoke(records, relOffer, relPaid), "seed rel paid");
            var depositId = dev.otectus.mcacrime.facility.PrisonBailService.depositId(relPaid);
            data.putTransaction(new dev.otectus.mcacrime.economy.account.TransactionReceipt(depositId,
                    dev.otectus.mcacrime.economy.account.TransactionReceipt.State.DELIVERED, relPaid.currency(), 24,
                    dev.otectus.mcacrime.economy.TransactionReason.BAIL, offlinePayer, null, 0, now));
            bailTick.invoke(null, server, now + 600);
            var extended = records.bail(relSentence);
            helper.assertTrue(extended.stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.RELEASED
                    && extended.due() > now + 600, "offline hearing forfeited instead of extending");

            // 3) Jail retires while both prisoner and third-party payer are offline -> REFUND_DUE survives reload.
            store.release(reqPrisoner);
            helper.assertTrue(store.retire(jail), "retire jail for offline refund");
            bailTick.invoke(null, server, now + 700);
            bailTick.invoke(null, server, now + 720);
            var refundDue = records.bail(relSentence);
            helper.assertTrue(refundDue.stage() == dev.otectus.mcacrime.facility.PrisonBail.Stage.REFUND_DUE
                    && offlinePayer.equals(refundDue.payer()), "expected REFUND_DUE for offline payer");
            data.pruneTransactions(now + 10_000_000L);
            helper.assertTrue(data.transaction(depositId) != null, "deposit receipt pruned while REFUND_DUE");
            var persisted = new net.minecraft.nbt.CompoundTag();
            records.save(persisted);
            var reloaded = new dev.otectus.mcacrime.facility.PrisonRecords(() -> true, () -> {});
            reloaded.load(persisted, (k, v) -> { throw new AssertionError(k); },
                    b -> b.closed() || b.payer() == null || b.deposit() == 0
                            || dev.otectus.mcacrime.facility.PrisonBailService.funded(b,
                                    data.transaction(dev.otectus.mcacrime.facility.PrisonBailService.depositId(b))));
            helper.assertTrue(refundDue.equals(reloaded.bail(relSentence)), "REFUND_DUE lost across reload");

            // 4) Overdue visit review while offline expires cleanly with 7-day notice retention.
            var visitJailId = UUID.randomUUID();
            var visitEntrance = entrance.south(12);
            var visitJail = new PermanentJail(visitJailId, level.dimension().location(), 0,
                    PermanentJail.Origin.PLAYER_BUILT, visitEntrance.west(), visitEntrance.east(4), visitEntrance,
                    List.of(new PermanentJail.Slot(0, visitEntrance.east(2), visitEntrance.east(), true)),
                    0, PermanentJail.State.ACTIVE, "OfflineVisitQA", now, List.of());
            helper.assertTrue(store.put(visitJail), "offline visit jail");
            helper.assertTrue(store.claim(new CellOccupancy(visitJailId, 0, reqPrisoner, reqSentence, true, now, now), now),
                    "offline visit occupancy");
            var visitClass = Class.forName("dev.otectus.mcacrime.facility.PrisonVisit");
            var kindEnum = Class.forName("dev.otectus.mcacrime.facility.PrisonVisit$Kind");
            var stageEnum = Class.forName("dev.otectus.mcacrime.facility.PrisonVisit$Stage");
            var visitCtor = visitClass.getDeclaredConstructors()[0];
            visitCtor.setAccessible(true);
            var guest = UUID.randomUUID();
            var visit = visitCtor.newInstance(UUID.randomUUID(), visitJailId, reqSentence, reqPrisoner, guest, guest,
                    Enum.valueOf((Class<Enum>) kindEnum, "RESIDENT"), Enum.valueOf((Class<Enum>) stageEnum, "REVIEW"),
                    now, now + 200, null);
            var changeVisit = PermanentJailStore.class.getDeclaredMethod("changeVisit", visitClass, visitClass);
            changeVisit.setAccessible(true);
            helper.assertTrue((Boolean) changeVisit.invoke(store, null, visit), "seed visit review");
            visitTick.invoke(null, server, store, now + 250);
            visitTick.invoke(null, server, store, now + 260);
            var afterVisit = new net.minecraft.nbt.CompoundTag();
            store.save(afterVisit);
            helper.assertTrue(afterVisit.getList("prisonVisits", 10).isEmpty(), "overdue visit survived tick");
            var visitNotices = data.news().envelopes.values().stream()
                    .filter(e -> e.recipient().equals(guest) && e.primaryKind().equals("visit")).toList();
            helper.assertTrue(visitNotices.size() == 1 && visitNotices.get(0).expires() > now + 24000,
                    "expected 1 visit expiry notice with multi-day retention, got " + visitNotices.size());
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        } finally {
            dev.otectus.mcacrime.McaCrimeConfig.COMMON.depositBail.set(prevBail);
            dev.otectus.mcacrime.McaCrimeConfig.COMMON.prisonVisits.set(prevVisits);
            data.news().envelopes.values().removeIf(e -> e.recipient().equals(reqPrisoner)
                    || e.recipient().equals(offlinePrisoner) || e.recipient().equals(offlinePayer));
            store.load(savedStore, (k, v) -> { throw new AssertionError(k); });
            records.load(savedRecords, (k, v) -> { throw new AssertionError(k); });
        }
        helper.succeed();
    }
}
