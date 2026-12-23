package dev.otectus.mcacrime.gametest;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.CaseManagementStore;
import dev.otectus.mcacrime.ledger.CaseRepairService;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.CrimeResolutionEntry;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.ledger.SentenceAssignmentService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.jail.JailState;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/** A villager's sentence under ordinary server ticking, beside old closed cases and somebody else's hold. */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SentenceClockGameTests {
    static final int VILLAGE = 1;
    static final int BACKLOG = 884;
    static final long TERM = 2300L;

    private SentenceClockGameTests() {}

    static CrimeRecord charge(UUID offender, ServerLevel level, int village, UUID sentence) {
        return charge(offender, level, village, sentence, "npc");
    }

    static CrimeRecord charge(UUID offender, ServerLevel level, int village, UUID sentence, String kind) {
        return new CrimeRecord(UUID.randomUUID(), offender, null, CrimeIds.KIDNAP, OptionalInt.of(village),
                new CrimeCommunityKey(level.dimension().location(), village), true, Set.of(UUID.randomUUID()),
                level.getGameTime(), 35L, -40L, 50L, TERM, Resolution.UNRESOLVED, 0L, List.of(), null, sentence,
                Map.of(CrimeContext.OFFENDER_KIND, kind), false);
    }

    /** A closed case exactly as 1.0.3 and earlier wrote it: served, and still carrying its sentence. */
    static CrimeRecord closedWithLink(ServerLevel level, int village) {
        UUID sentence = UUID.randomUUID();
        return charge(UUID.randomUUID(), level, village, sentence, sentence.hashCode() % 2 == 0 ? "npc" : "player")
                .withResolution(Resolution.SERVED,
                new CrimeResolutionEntry(1L, Resolution.SERVED, McaCrime.id("sentence"), "served:" + sentence,
                        level.getGameTime(), null, Map.of(CrimeContext.SENTENCE_ID, sentence.toString())));
    }

    static PermanentJail fourCells(GameTestHelper helper, String name) {
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        List<PermanentJail.Slot> slots = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            BlockPos stand = at.offset(i, 0, 1);
            slots.add(new PermanentJail.Slot(i, stand, null, true, stand, stand.above()));
        }
        return new PermanentJail(UUID.randomUUID(), helper.getLevel().dimension().location(), VILLAGE,
                PermanentJail.Origin.PLAYER_BUILT, at, at.offset(4, 3, 3), at, slots, 0,
                PermanentJail.State.ACTIVE, name, helper.getLevel().getGameTime(), List.of());
    }

    static Mob villager(ServerLevel level, BlockPos at) {
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse("mca:male_villager")).orElseThrow();
        Mob mob = (Mob) type.create(level);
        mob.setPos(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D);
        mob.setNoAi(true);
        mob.setInvulnerable(true);
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        return mob;
    }

    /** Lawful custody in a cell with a running term, the state an escort leaves behind on arrival. */
    static CustodyRecord hold(ServerLevel level, UUID who, UUID sentence, List<UUID> cases, BlockPos at, long ticks) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        var owner = CustodyOwner.jail(VILLAGE, at, level.dimension().location());
        if (!CustodyService.captureLawful(data, who, false, owner, 0L, at, level.dimension().location()).ok()
                || !SentenceAssignmentService.assignResult(data, who, sentence, cases, level.getGameTime()).successful()) {
            throw new AssertionError("fixture custody refused");
        }
        CustodyRecord record = data.getCustody(who);
        record.setRemainingJailTicks(ticks);
        return record;
    }

    static CaseAccessPolicy.DetailView docket(ServerLevel level, UUID caseId) {
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        return CaseAccessPolicy.projectDetail(level.getServer(), data, null,
                EnumSet.of(CaseAccessPolicy.ViewerRole.ADMIN), data.recordById(caseId).orElseThrow(),
                data.store(CaseManagementStore.class).metadata(caseId));
    }

    static int links(ServerLevel level) {
        return CaseRepairService.diagnose(level.getServer(), level.dimension().location() + "/" + VILLAGE)
                .counts().getOrDefault(CaseRepairService.Category.STALE_SENTENCE_LINK, 0);
    }

    @GameTest(template = "platform", timeoutTicks = 2700, batch = "sentence_clock")
    public static void aLiveSentenceRunsOutBesideABacklogAndAnIndependentHold(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        int before = links(level);
        for (int i = 0; i < BACKLOG; i++) data.addRecord(closedWithLink(level, VILLAGE));
        PermanentJail jail = fourCells(helper, "Sentence clock");
        helper.assertTrue(jails.put(jail), "four-cell jail");
        Mob suspect = villager(level, jail.slots().get(0).stand());
        UUID sentence = UUID.randomUUID();
        List<CrimeRecord> cases = List.of(charge(suspect.getUUID(), level, VILLAGE, null),
                charge(suspect.getUUID(), level, VILLAGE, null), charge(suspect.getUUID(), level, VILLAGE, null));
        cases.forEach(data::addRecord);
        UUID first = cases.get(0).id();
        hold(level, suspect.getUUID(), sentence, List.of(first), jail.slots().get(0).stand(), TERM);
        long now = level.getGameTime();
        helper.assertTrue(jails.claim(new CellOccupancy(jail.id(), 0, suspect.getUUID(), sentence, true, now, now), now),
                "suspect's own cell");
        // Somebody else, never loaded, in another cell for another crime.
        UUID other = UUID.randomUUID();
        UUID otherSentence = UUID.randomUUID();
        CrimeRecord otherCase = charge(other, level, VILLAGE, null);
        data.addRecord(otherCase);
        hold(level, other, otherSentence, List.of(otherCase.id()), jail.slots().get(1).stand(), 60_000L);
        helper.assertTrue(jails.claim(new CellOccupancy(jail.id(), 1, other, otherSentence, true, now, now), now), "other cell");

        int interval = McaCrimeConfig.COMMON.guardScanIntervalTicks.get();
        long[] start = {level.getGameTime()};
        long[] releasedAt = {-1L};
        helper.onEachTick(() -> {
            if (releasedAt[0] >= 0L) return;
            long elapsed = level.getGameTime() - start[0];
            CustodyRecord live = data.getCustody(suspect.getUUID());
            if (live != null) {
                if (elapsed % 230L != 0L) return;
                var view = docket(level, first);
                McaCrime.LOGGER.info("[sentence-clock] elapsed={} server={} docket={} status={} loaded={} recovery='{}' "
                                + "cell0={} sentence={}", elapsed, live.getRemainingJailTicks(), view.remainingJailTicks(),
                        view.custodyStatusKey(), level.getEntity(suspect.getUUID()) != null, live.getRecoveryReason(),
                        jails.at(jail.id(), 0, level.getGameTime()) != null, live.getSentenceId());
                helper.assertTrue(Math.abs(live.getRemainingJailTicks() - (TERM - elapsed)) <= interval,
                        "clock at " + elapsed + " reads " + live.getRemainingJailTicks());
                helper.assertTrue(view.remainingJailTicks() == live.getRemainingJailTicks(), "docket disagrees with server");
                return;
            }
            releasedAt[0] = elapsed;
            CrimeRecord served = data.recordById(first).orElseThrow();
            CustodyRecord held = data.getCustody(other);
            long otherLeft = held == null ? -1L : held.getRemainingJailTicks();
            boolean free = jails.at(jail.id(), 0, level.getGameTime()) == null;
            boolean otherCell = jails.at(jail.id(), 1, level.getGameTime()) != null;
            boolean distinct = cases.stream().skip(1).allMatch(c -> data.recordById(c.id()).orElseThrow().resolution()
                    == Resolution.UNRESOLVED);
            int fresh = links(level) - before - BACKLOG;
            McaCrime.LOGGER.info("[sentence-clock] released after {} ticks; case={} link={} other cases open={} "
                            + "cell free={} independent hold={} new links={}", elapsed, served.resolution(),
                    served.sentenceId(), distinct, free, otherLeft, fresh);
            suspect.discard();
            CustodyService.release(level.getServer(), other, CustodyReleaseReason.ADMIN);
            jails.release(other);
            helper.assertTrue(elapsed >= TERM - interval && elapsed <= TERM + 2L * interval, "release time " + elapsed);
            helper.assertTrue(served.resolution() == Resolution.SERVED && free, "served case and free cell");
            helper.assertTrue(distinct, "distinct crimes closed with the first");
            helper.assertTrue(otherCell && Math.abs(otherLeft - (60_000L - elapsed)) <= 2L * interval,
                    "independent hold disturbed: " + otherLeft);
            helper.assertTrue(served.sentenceId() == null && fresh == 0, "a served case still names its sentence");
            helper.succeed();
        });
    }

    /** Nothing in this world tracks needs, so nothing can ever end a recovery except custody itself. */
    @GameTest(template = "platform", timeoutTicks = 400, batch = "sentence_recovery")
    public static void anUnloadedRecoveryNobodyTracksResumes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        UUID who = UUID.randomUUID();
        CrimeRecord row = charge(who, level, VILLAGE, null);
        data.addRecord(row);
        CustodyRecord record = hold(level, who, UUID.randomUUID(), List.of(row.id()),
                helper.absolutePos(new BlockPos(2, 1, 2)), 5_000L);
        record.enterRecovery("prisoner is critically unfit and the cell holds nothing they can use", level.getGameTime());
        helper.runAfterDelay(300L, () -> {
            long left = record.getRemainingJailTicks();
            boolean paused = record.isInRecovery();
            McaCrime.LOGGER.info("[sentence-clock] untracked recovery after 300 ticks: remaining={} paused={}", left, paused);
            CustodyService.release(level.getServer(), who, CustodyReleaseReason.ADMIN);
            helper.assertTrue(!paused && left < 5_000L, "the sentence never resumed: " + left);
            helper.succeed();
        });
    }

    /** Three terms in a row for a villager nobody has loaded: each ends once, frees its cell and leaves no link. */
    @GameTest(template = "platform", timeoutTicks = 900, batch = "sentence_cycles")
    public static void repeatedUnloadedSentencesEndOnceAndLeaveNoLinks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        PermanentJail jail = fourCells(helper, "Sentence cycles");
        helper.assertTrue(jails.put(jail), "four-cell jail");
        int before = links(level);
        UUID who = UUID.randomUUID();
        List<UUID> served = new ArrayList<>();
        Runnable next = () -> {
            CrimeRecord row = charge(who, level, VILLAGE, null);
            data.addRecord(row);
            served.add(row.id());
            UUID sentence = UUID.randomUUID();
            hold(level, who, sentence, List.of(row.id()), jail.slots().get(0).stand(), 200L);
            long now = level.getGameTime();
            helper.assertTrue(jails.claim(new CellOccupancy(jail.id(), 0, who, sentence, true, now, now), now),
                    "the cell was not free for term " + served.size());
        };
        next.run();
        helper.onEachTick(() -> {
            if (data.getCustody(who) != null || served.size() > 3) return;
            for (UUID id : served) {
                CrimeRecord row = data.recordById(id).orElseThrow();
                helper.assertTrue(row.resolution() == Resolution.SERVED && row.resolutionHistory().size() == 1
                        && row.sentenceId() == null && row.settledSentence().isPresent(), "term " + row);
            }
            helper.assertTrue(jails.at(jail.id(), 0, level.getGameTime()) == null, "the cell was not freed");
            if (served.size() < 3) {
                next.run();
                return;
            }
            served.add(who);
            int fresh = links(level) - before;
            McaCrime.LOGGER.info("[sentence-clock] three unloaded terms served; new links={}", fresh);
            helper.assertTrue(fresh == 0, "stale links appeared: " + fresh);
            helper.succeed();
        });
    }

    /** A real pause stands still, says why, and carries on from the same tick when it ends. */
    @GameTest(template = "platform", timeoutTicks = 400, batch = "sentence_recovery")
    public static void aJustifiedPauseIsExplainedAndKeepsTheTimeEarned(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CustodyRecord record = new CustodyRecord();
        record.setRemainingJailTicks(2_300L);
        var starving = new dev.otectus.mcacrime.compat.TownsteadNeedsView(true, 2, 0f, 0f, 18, 0, 0f, 0, false, false);
        var hungry = new dev.otectus.mcacrime.compat.TownsteadNeedsView(true, 40, 0f, 0f, 18, 0, 0f, 0, false, false);
        var bread = List.of(new dev.otectus.mcacrime.facility.CustodyCarePolicy.Supply(0, true, false));
        var stop = dev.otectus.mcacrime.facility.CustodyCarePolicy.decide(starving, List.of(), true, null);
        helper.assertTrue(stop.critical() && "supplies".equals(
                dev.otectus.mcacrime.facility.CustodyCarePolicy.pauseKey(stop.reason())), "starving with nothing to eat");
        helper.assertTrue(!dev.otectus.mcacrime.facility.CustodyCarePolicy.decide(hungry, bread, false, null).critical(),
                "peckish beside food nobody can hand over is not a reason to stop a sentence");

        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        UUID who = UUID.randomUUID();
        CrimeRecord row = charge(who, level, VILLAGE, null);
        data.addRecord(row);
        CustodyRecord live = hold(level, who, UUID.randomUUID(), List.of(row.id()),
                helper.absolutePos(new BlockPos(2, 1, 2)), 2_300L);
        live.enterRecovery(stop.reason(), level.getGameTime());
        var view = docket(level, row.id());
        helper.assertTrue("imprisoned".equals(view.custodyStatusKey()) && "supplies".equals(view.pauseKey())
                && view.remainingJailTicks() == 2_300L, "the docket does not say why: " + view);
        live.exitRecovery();
        helper.assertTrue(docket(level, row.id()).pauseKey().isEmpty() && live.getRemainingJailTicks() == 2_300L,
                "ending the pause lost time or left the reason behind");
        CustodyService.release(level.getServer(), who, CustodyReleaseReason.ADMIN);
        helper.succeed();
    }

    /** Every cell a village can hold somebody in, not only the ones the settlement mod assigned. */
    @GameTest(template = "platform", timeoutTicks = 100, batch = "sentence_cells")
    public static void aPlayerBuiltJailCountsAsCells(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        PermanentJailStore jails = CrimeWorldData.get(level.getServer()).store(PermanentJailStore.class);
        var village = new CrimeCommunityKey(level.dimension().location(), 4711);
        PermanentJail jail = fourCells(helper, "Counted cells").withVillageId(4711);
        helper.assertTrue(dev.otectus.mcacrime.civic.VillageSecurityService.cells(level.getServer(), village) == 0, "none yet");
        helper.assertTrue(jails.put(jail), "four-cell jail");
        int all = dev.otectus.mcacrime.civic.VillageSecurityService.cells(level.getServer(), village);
        List<PermanentJail.Slot> slots = new ArrayList<>(jail.slots());
        slots.set(0, slots.get(0).withDisabled(true));
        slots.set(1, slots.get(1).invalid());
        jails.put(jail.withSlots(slots));
        int usable = dev.otectus.mcacrime.civic.VillageSecurityService.cells(level.getServer(), village);
        jails.remove(jail.id());
        McaCrime.LOGGER.info("[sentence-clock] cells counted: all={} with one disabled and one damaged={}", all, usable);
        helper.assertTrue(all == 4 && usable == 2, "cells " + all + " then " + usable);
        helper.succeed();
    }

    private record Told(net.minecraft.server.level.ServerLevel level, List<String> lines, int permission) {
        int run(String command) {
            lines.clear();
            var source = level.getServer().createCommandSourceStack().withPermission(permission)
                    .withSource(new net.minecraft.commands.CommandSource() {
                        @Override public void sendSystemMessage(net.minecraft.network.chat.Component text) { lines.add(text.getString()); }
                        @Override public boolean acceptsSuccess() { return true; }
                        @Override public boolean acceptsFailure() { return true; }
                        @Override public boolean shouldInformAdmins() { return false; }
                    });
            level.getServer().getCommands().performPrefixedCommand(source, command);
            return lines.size();
        }
        String all() { return String.join("\n", lines); }
    }

    private static int linked(CrimeWorldData data, int village) {
        return (int) data.allRecords().stream().filter(row -> row.sentenceId() != null && !row.actionable()
                && row.villageId().orElse(-1) == village).count();
    }

    /** The command itself, as an administrator types it: scoped, previewed, confirmed, and harmless to repeat. */
    @GameTest(template = "platform", timeoutTicks = 200, batch = "sentence_repair")
    public static void repairIsScopedPreviewedConfirmedAndRepeatable(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        String dim = level.dimension().location().toString();
        for (int i = 0; i < BACKLOG; i++) data.addRecord(closedWithLink(level, 41));
        for (int i = 0; i < 3; i++) data.addRecord(closedWithLink(level, 42));
        // Two charges under one live sentence, one already closed under an older version: that link is not provably old.
        UUID who = UUID.randomUUID();
        UUID sentence = UUID.randomUUID();
        CrimeRecord open = charge(who, level, 41, null);
        data.addRecord(open);
        hold(level, who, sentence, List.of(open.id()), helper.absolutePos(new BlockPos(2, 1, 2)), 60_000L);
        CrimeRecord closed = charge(who, level, 41, sentence).withResolution(Resolution.DISMISSED, new CrimeResolutionEntry(1L,
                Resolution.DISMISSED, McaCrime.id("case_dismiss"), "dismiss:old", level.getGameTime(), null, Map.of()));
        data.addRecord(closed);
        List<CrimeRecord> untouched = List.of(data.recordById(open.id()).orElseThrow(), closed);

        Told op = new Told(level, new ArrayList<>(), 4);
        op.run("crime cases repair diagnose " + '"' + dim + "/41" + '"');
        helper.assertTrue(op.all().contains("stale_sentence_link: " + BACKLOG + " (safe)")
                && op.all().contains("ambiguous_manual_review: 1 (manual)")
                && op.lines().stream().filter(l -> l.startsWith(" [")).findFirst().orElse("").contains("[MANUAL]"),
                "diagnose: " + op.all());
        op.run("crime cases repair apply stale_sentence_links");
        helper.assertTrue(op.all().contains("Unknown repair option") && linked(data, 41) == BACKLOG + 1, op.all());
        op.run("crime cases repair apply unbound_active_case");
        helper.assertTrue(op.all().contains("cannot be repaired automatically"), op.all());
        new Told(level, new ArrayList<>(), 2).run("crime cases repair apply stale_sentence_link");
        helper.assertTrue(linked(data, 41) == BACKLOG + 1, "permission level 2 repaired something");

        op.run("crime cases repair apply stale_sentence_link scope=" + dim + "/41");
        String preview = op.all();
        helper.assertTrue(preview.contains(BACKLOG + " safe repair(s) ready (scope=" + dim + "/41)")
                && linked(data, 41) == BACKLOG + 1, "preview: " + preview);
        String confirm = preview.substring(preview.indexOf("/crime cases repair apply") + 1).trim();
        helper.assertTrue(confirm.contains("stale_sentence_link") && confirm.contains("scope=" + dim + "/41"),
                "the printed confirmation is not the previewed command: " + confirm);
        // The same token cannot confirm anything wider than what was shown.
        op.run("crime cases repair apply --confirm " + confirm.substring(confirm.lastIndexOf(' ') + 1));
        helper.assertTrue(linked(data, 41) == BACKLOG + 1 && linked(data, 42) == 3, "a wider repair was accepted: " + op.all());
        long started = System.nanoTime();
        op.run(confirm);
        long micros = (System.nanoTime() - started) / 1_000L;
        McaCrime.LOGGER.info("[sentence-clock] repair of {} links in a ledger of {} took {} us: {}", BACKLOG,
                data.allRecords().size(), micros, op.all());
        helper.assertTrue(op.all().contains("Repaired " + BACKLOG + " item(s)"), op.all());
        helper.assertTrue(linked(data, 41) == 1 && linked(data, 42) == 3, "wrong rows repaired");
        for (CrimeRecord row : untouched) {
            helper.assertTrue(data.recordById(row.id()).orElseThrow().equals(row), "a live sentence's case changed");
        }
        helper.assertTrue(data.getCustody(who).getRemainingJailTicks() >= 59_900L, "a live hold was disturbed");
        op.run("crime cases repair apply stale_sentence_link scope=" + dim + "/41");
        helper.assertTrue(op.all().contains("No matching safe repairs needed"), "second pass: " + op.all());
        CustodyService.release(level.getServer(), who, CustodyReleaseReason.ADMIN);
        op.run("crime cases repair apply stale_sentence_link scope=" + dim + "/41");
        helper.assertTrue(op.all().contains("1 safe repair(s) ready"), "the doubt ended with the hold: " + op.all());
        helper.succeed();
    }

    @SuppressWarnings("unchecked")
    private static ServerPlayer player(GameTestHelper helper, BlockPos at, boolean online, ServerPlayer known) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = known;
        if (player == null) {
            GameProfile profile = new GameProfile(UUID.randomUUID(), "sentence-test");
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            new EmbeddedChannel(connection);
            player = new ServerPlayer(level.getServer(), level, profile, net.minecraft.server.level.ClientInformation.createDefault());
            player.connection = new ServerGamePacketListenerImpl(level.getServer(), connection, player,
                    net.minecraft.server.network.CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) {}
                @Override public void send(Packet<?> packet, PacketSendListener listener) {}
            };
            player.setGameMode(GameType.SURVIVAL);
            player.setPos(at.getX() + .5, at.getY(), at.getZ() + .5);
        }
        try {
            var list = PlayerList.class.getDeclaredField("players");
            var map = PlayerList.class.getDeclaredField("playersByUUID");
            list.setAccessible(true);
            map.setAccessible(true);
            var in = level.getServer().getPlayerList();
            ((List<ServerPlayer>) list.get(in)).remove(player);
            ((Map<UUID, ServerPlayer>) map.get(in)).remove(player.getUUID());
            if (online) {
                ((List<ServerPlayer>) list.get(in)).add(player);
                ((Map<UUID, ServerPlayer>) map.get(in)).put(player.getUUID(), player);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        return player;
    }

    private static void serve(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) dev.otectus.mcacrime.engine.CrimeDecayHandler.onPlayerTick(
                new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(player));
    }

    /** A player's term: online time, a damaged cell, being away, breaking out, recapture, and one release. */
    @GameTest(template = "platform", timeoutTicks = 200, batch = "sentence_player")
    public static void aPlayersSentencePausesForCauseAndEndsOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        PermanentJailStore jails = data.store(PermanentJailStore.class);
        PermanentJail jail = fourCells(helper, "Player sentence");
        helper.assertTrue(jails.put(jail), "four-cell jail");
        BlockPos stand = jail.slots().get(2).stand();
        ServerPlayer player = player(helper, stand, true, null);
        UUID who = player.getUUID();
        try {
            CrimeRecord row = charge(who, level, VILLAGE, null, "player");
            data.addRecord(row);
            UUID sentence = UUID.randomUUID();
            long now = level.getGameTime();
            helper.assertTrue(jails.claim(new CellOccupancy(jail.id(), 2, who, sentence, false, now, now + 600L), now), "cell");
            helper.assertTrue(JailService.jail(player, TERM, new JailAnchor(stand, level.dimension().location(), 4), sentence, false),
                    "intake refused: stand=" + dev.otectus.mcacrime.facility.PermanentJails.resolveSlotStand(level,
                            jail.slots().get(2), player) + " mutable=" + dev.otectus.mcacrime.state.world.ServerMutationGate.allows(
                            level.getServer()) + " custody=" + data.getCustody(who));
            helper.assertTrue(sentence.equals(data.recordById(row.id()).orElseThrow().sentenceId()), "case not bound");
            serve(player, 100);
            long left = JailService.remainingTicks(player);
            helper.assertTrue(left == TERM - 100L, "after 100 ticks: " + left);
            var view = docket(level, row.id());
            helper.assertTrue(view.remainingJailTicks() == left && view.pauseKey().isEmpty(), "docket " + view);

            jails.put(jail.withSlots(jail.slots().stream().map(PermanentJail.Slot::invalid).toList()));
            serve(player, 50);
            view = docket(level, row.id());
            helper.assertTrue(JailService.remainingTicks(player) == left && "cell".equals(view.pauseKey()), "damaged cell: " + view);
            jails.put(jail);
            serve(player, 50);
            helper.assertTrue(JailService.remainingTicks(player) == left - 50L, "did not resume where it stopped");
            left -= 50L;

            player(helper, stand, false, player);
            view = docket(level, row.id());
            helper.assertTrue("offline".equals(view.pauseKey()), "away: " + view);
            player(helper, stand, true, player);

            CrimeRecord bound = data.recordById(row.id()).orElseThrow();
            JailState term = dev.otectus.mcacrime.state.CrimeAttachments.get(player).getJail();
            player.setPos(stand.getX() + 60.5, stand.getY(), stand.getZ() + .5);
            serve(player, 100);
            helper.assertTrue(term.isEscaped() && JailService.sentencePaused(player), "walking out was not an escape");
            left = JailService.remainingTicks(player);
            serve(player, 100);
            helper.assertTrue(JailService.remainingTicks(player) == left, "an escapee served time");
            helper.assertTrue(JailService.recapture(player) && !term.isEscaped(), "recapture");
            helper.assertTrue(JailService.remainingTicks(player) == left
                    && sentence.equals(data.recordById(row.id()).orElseThrow().sentenceId()), "recapture reset the term");
            serve(player, (int) left - 1);
            helper.assertTrue(JailService.isJailed(player) && JailService.remainingTicks(player) == 1L, "early release");
            serve(player, 1);
            helper.assertTrue(!JailService.isJailed(player) && data.getCustody(who) == null, "not released on the last tick");
            CrimeRecord done = data.recordById(row.id()).orElseThrow();
            McaCrime.LOGGER.info("[sentence-clock] player term served: {} link={} settled={} steps={} (bound to {})", done.resolution(),
                    done.sentenceId(), done.settledSentence().orElse(null), done.resolutionHistory().size(), bound.sentenceId());
            helper.assertTrue(done.resolution() == Resolution.SERVED && done.sentenceId() == null
                    && done.settledSentence().orElseThrow().equals(sentence), "closing: " + done);
            helper.assertTrue(jails.occupancy().stream().noneMatch(c -> c.prisoner().equals(who)), "cell kept");
            serve(player, 200);
            JailService.release(player, dev.otectus.mcacrime.jail.ReleaseReason.SENTENCE_SERVED);
            helper.assertTrue(data.recordById(row.id()).orElseThrow().equals(done), "released twice");
        } finally {
            player(helper, stand, false, player);
            jails.remove(jail.id());
        }
        helper.succeed();
    }
}
