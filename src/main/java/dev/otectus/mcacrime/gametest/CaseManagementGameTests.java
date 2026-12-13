package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.ledger.CaseAccessPolicy;
import dev.otectus.mcacrime.ledger.CaseAttributionService;
import dev.otectus.mcacrime.ledger.CaseLifecycleService;
import dev.otectus.mcacrime.ledger.CaseManagementStore;
import dev.otectus.mcacrime.ledger.CaseMetadata;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.memory.CrimeReport;
import dev.otectus.mcacrime.news.CrimeNewsData;
import dev.otectus.mcacrime.news.CrimeNewsService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Runtime NeoForge server GameTests verifying 0.9.7 case access redaction, multi-village
 * dismissal isolation, and v2 village news queue superseding inside a booted server world.
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CaseManagementGameTests {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    private static final ResourceLocation THEFT = ResourceLocation.fromNamespaceAndPath("mcacrime", "theft");

    private CaseManagementGameTests() {
    }

    @GameTest(template = "platform", batch = "case_management")
    public static void multiVillageDismissKeepsSecondCaseActionableAcrossRestart(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        UUID suspect = UUID.randomUUID();
        UUID sentenceId = UUID.randomUUID();
        UUID caseA = UUID.randomUUID();
        UUID caseB = UUID.randomUUID();
        long now = helper.getLevel().getGameTime();

        CrimeCommunityKey v1 = new CrimeCommunityKey(OVERWORLD, 101);
        CrimeCommunityKey v2 = new CrimeCommunityKey(OVERWORLD, 102);

        CrimeRecord recA = new CrimeRecord(caseA, suspect, null, THEFT, OptionalInt.of(101), v1,
                true, Set.of(), now, 20L, -10L, 30L, 600L, Resolution.UNRESOLVED,
                0L, List.of(), null, sentenceId, Map.of(), false);
        CrimeRecord recB = new CrimeRecord(caseB, suspect, null, THEFT, OptionalInt.of(102), v2,
                true, Set.of(), now + 1, 20L, -10L, 30L, 600L, Resolution.UNRESOLVED,
                0L, List.of(), null, sentenceId, Map.of(), false);

        data.addRecord(recA);
        data.addRecord(recB);
        CaseAttributionService.ensureOnCommit(server, recA, null, null, "Mill", CaseMetadata.Attribution.PUBLICLY_IDENTIFIED);
        CaseAttributionService.ensureOnCommit(server, recB, null, null, "Bakery", CaseMetadata.Attribution.PUBLICLY_IDENTIFIED);

        CaseLifecycleService.Outcome outcome = CaseLifecycleService.dismiss(
                server, caseA, "gametest:op", "GameTestOp", "error", false);
        helper.assertTrue(outcome.ok() && outcome.affected() == 1, "dismiss A must affect exactly 1 case");

        // Serialize and reload SavedData to confirm persistence through restart
        CompoundTag saved = data.save(new CompoundTag(), server.registryAccess());
        CrimeWorldData reloaded = CrimeWorldData.load(saved, server.registryAccess());
        helper.assertTrue(reloaded.recordById(caseA).orElseThrow().resolution() == Resolution.DISMISSED,
                "Case A must persist as DISMISSED");
        helper.assertTrue(reloaded.recordById(caseB).orElseThrow().resolution() == Resolution.UNRESOLVED,
                "Case B must stay UNRESOLVED after restart");
        helper.succeed();
    }

    @GameTest(template = "platform", batch = "case_management")
    public static void reporterQueryRedactsHiddenSuspectThenUpdatesOnPublicIdentification(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        ServerPlayer reporter = mockPlayer(helper, "gm-reporter");
        try {
            UUID caseId = UUID.randomUUID();
            UUID suspect = UUID.randomUUID();
            CrimeCommunityKey v = new CrimeCommunityKey(OVERWORLD, 201);
            long now = level.getGameTime();

            CrimeRecord rec = new CrimeRecord(caseId, suspect, reporter.getUUID(), THEFT, OptionalInt.of(201), v,
                    false, Set.of(), now, 20L, -10L, 25L, 600L, Resolution.UNRESOLVED,
                    0L, List.of(), null, null, Map.of(), false);
            data.addRecord(rec);
            CaseAttributionService.ensureOnCommit(server, rec, null, null, "Granary", CaseMetadata.Attribution.UNIDENTIFIED);
            data.addReport(new CrimeReport(UUID.randomUUID(), caseId, UUID.randomUUID(), reporter.getUUID(),
                    null, THEFT, v, now, now + 24_000L, 0.0F, false));

            CaseAccessPolicy.DetailResult hiddenDetail = CaseAccessPolicy.queryDetail(reporter, caseId);
            helper.assertTrue(hiddenDetail.available() && hiddenDetail.detail() != null,
                    "reporter must be allowed to open their own incident");
            helper.assertTrue(hiddenDetail.detail().suspectDisplay().isEmpty(),
                    "unidentified culprit must never be shown to non-op reporter");

            CaseAttributionService.promote(server, caseId, CaseMetadata.Attribution.PUBLICLY_IDENTIFIED,
                    "Rowan Vale", now + 20);
            CaseAccessPolicy.DetailResult revealed = CaseAccessPolicy.queryDetail(reporter, caseId);
            helper.assertTrue(revealed.available() && revealed.detail() != null
                            && "Rowan Vale".equals(revealed.detail().suspectDisplay()),
                    "publicly identified suspect must appear on refreshed query");
        } finally {
            reporter.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "platform", batch = "case_management")
    public static void newsEscapeSupersedesQueuedCustodyWithoutRegressingStory(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CrimeWorldData data = CrimeWorldData.get(server);
        UUID recipient = UUID.randomUUID();
        UUID suspect = UUID.randomUUID();
        UUID caseId = UUID.randomUUID();
        long now = helper.getLevel().getGameTime();

        CrimeRecord rec = new CrimeRecord(caseId, suspect, null, THEFT, OptionalInt.of(301),
                new CrimeCommunityKey(OVERWORLD, 301), true, Set.of(), now, 20L, -10L, 20L, 600L,
                Resolution.UNRESOLVED, 0L, List.of(), null, null, Map.of(), false);
        data.addRecord(rec);
        CaseAttributionService.ensureOnCommit(server, rec, null, null, "Mill", CaseMetadata.Attribution.PUBLICLY_IDENTIFIED);

        CrimeNewsData.Fact impFact = new CrimeNewsData.Fact(caseId, suspect, null, "minecraft:overworld/301",
                "imprisoned", now, 1L, 1, THEFT.toString(), "Oakbridge Gaol", "Mill", now, 600L, "", false);
        CompoundTag letter = CrimeNewsService.compose(server, List.of(impFact), now);
        UUID envId = UUID.randomUUID();
        data.news().envelopes.put(envId, new CrimeNewsData.Envelope(
                envId, recipient, letter, now, now + 24_000L, List.of(caseId), "imprisoned", false));

        CrimeNewsService.onPrisonerEscaped(server, List.of(caseId), null, OVERWORLD, now + 10);
        helper.assertTrue(!data.news().envelopes.containsKey(envId),
                "escape must supersede queued custody envelope for the same case");
        helper.succeed();
    }

    private static ServerPlayer mockPlayer(GameTestHelper helper, String name) {
        ServerLevel level = helper.getLevel();
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) { }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { }
        };
        return player;
    }
}
