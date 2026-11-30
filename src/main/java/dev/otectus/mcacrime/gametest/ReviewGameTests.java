package dev.otectus.mcacrime.gametest;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.ExposureBridge;
import dev.otectus.mcacrime.compat.LocksPickHookStatus;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.evidence.EvidenceAttachment;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.evidence.EvidenceStore;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.guard.GuardCommission;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.guard.GuardStore;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.locks.LockTamperingService;
import dev.otectus.mcacrime.network.ServerRules;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The 0.8.0 comprehensive review on the NeoForge GameTest server, mirroring the Forge production-server checks in
 * {@code tools/usability/.../ReviewChecks}: the optional hooks as applied at load, the lock tampering law through the
 * real incident pipeline, guard misconduct through the real crime event, case evidence through the real store and
 * command, the world's jail policy and the guide's live rules.
 */
@GameTestHolder(McaCrime.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReviewGameTests {

    private static final ResourceLocation OVERWORLD = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    private ReviewGameTests() {
    }

    private static ServerPlayer player(GameTestHelper helper, String name, List<String> heard) {
        ServerLevel level = helper.getLevel();
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        player.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                player, CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSystemChatPacket chat) {
                    heard.add(keyOf(chat.content()));
                }
            }

            @Override
            public void send(Packet<?> packet, @org.jetbrains.annotations.Nullable net.minecraft.network.PacketSendListener listener) {
                send(packet);
            }
        };
        BlockPos at = helper.absolutePos(new BlockPos(1, 1, 1));
        player.moveTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
        return player;
    }

    private static String keyOf(Component component) {
        if (component.getContents() instanceof TranslatableContents translatable) {
            return translatable.getKey();
        }
        for (Component sibling : component.getSiblings()) {
            String key = keyOf(sibling);
            if (!key.isEmpty()) {
                return key;
            }
        }
        return "";
    }

    private static LockTamperingService.Act act(UUID operation, UUID owner, boolean known, BlockPos at) {
        return new LockTamperingService.Act(operation, "locks", null, 0L, OVERWORLD, at, owner, known,
                LockTamperingService.Stage.BYPASS, false, false);
    }

    private static long tamperingCases(CrimeWorldData data, UUID offender) {
        return data.recordsForOffender(offender).stream().filter(r -> CrimeIds.LOCK_TAMPERING.equals(r.type())).count();
    }

    /** The optional hooks report exactly what is installed: the pick hook applied with Locks Reforged, Exposure unverified. */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void theOptionalHooksReportWhatIsInstalled(GameTestHelper helper) {
        boolean locks = ModList.get().isLoaded("locks");
        if (locks) {
            try {
                // Loaded by Locks Reforged's own menu registration already; asking again is a no-op then, and
                // otherwise is what hands the class to the plugin.
                Class.forName("melonslise.locks.common.container.LockPickingContainer", false,
                        ReviewGameTests.class.getClassLoader());
            } catch (ClassNotFoundException missing) {
                helper.fail("Locks Reforged is loaded but its lock-picking menu is not: " + missing);
            }
        }
        String line = LocksPickHookStatus.describe(locks);
        helper.assertTrue(locks == LocksPickHookStatus.applied(), "locks installed=" + locks + ": " + line);
        boolean exposure = ModList.get().isLoaded(ExposureBridge.MOD_ID);
        String status = ExposureBridge.status();
        helper.assertTrue(exposure ? status.startsWith("unverified") : "absent".equals(status),
                "exposure installed=" + exposure + ": " + status);
        McaCrime.LOGGER.info("MCA: Crime review GameTest - {}; exposure: {}", line, status);
        helper.succeed();
    }

    /**
     * A world created by this build prefers permanent jails; an older one keeps temporary cells with no automatic
     * commissioning. The GameTest world is reused between runs, so the live store is only checked for having been
     * decided; the rule itself is checked on fresh stores at both ages.
     */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void aNewWorldPrefersPermanentJailsAndAnOldOneKeepsItsCells(GameTestHelper helper) {
        PermanentJailStore live = CrimeWorldData.get(helper.getLevel().getServer()).store(PermanentJailStore.class);
        helper.assertTrue(live.initialised(), "the live world's jail policy was never decided");
        McaCrime.LOGGER.info("MCA: Crime review GameTest - live jail policy {} (world age {})", live.policy(),
                helper.getLevel().getServer().overworld().getGameTime());
        PermanentJailStore fresh = new PermanentJailStore(() -> true, () -> { });
        fresh.initialiseFor(0L, CrimeWorldData.NEW_WORLD_TICKS);
        helper.assertTrue(fresh.policy() == JailProvisioning.PREFER_PERMANENT, "a new world: " + fresh.policy());
        PermanentJailStore old = new PermanentJailStore(() -> true, () -> { });
        old.initialiseFor(CrimeWorldData.NEW_WORLD_TICKS + 1L, CrimeWorldData.NEW_WORLD_TICKS);
        helper.assertTrue(old.policy() == JailProvisioning.LEGACY_TEMPORARY && !old.autoCommission(),
                "an old world: " + old.policy() + " autoCommission=" + old.autoCommission());
        helper.succeed();
    }

    /** One case per operation, placed at the lock; the owner and an unknown owner are never charged. */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void lockTamperingIsOneCasePerOperation(GameTestHelper helper) {
        CrimeWorldData data = CrimeWorldData.get(helper.getLevel().getServer());
        ServerPlayer owner = player(helper, "ReviewLockOwner", new ArrayList<>());
        ServerPlayer picker = player(helper, "ReviewPicker", new ArrayList<>());
        BlockPos lock = helper.absolutePos(new BlockPos(2, 1, 2));
        UUID operation = UUID.randomUUID();
        LockTamperingService.Authorization first = LockTamperingService.observe(picker,
                act(operation, owner.getUUID(), true, lock), null);
        helper.assertTrue(first == LockTamperingService.Authorization.UNAUTHORISED, "first=" + first);
        helper.assertTrue(tamperingCases(data, picker.getUUID()) == 1, "cases after one act");
        CrimeRecord record = data.recordsForOffender(picker.getUUID()).stream()
                .filter(r -> CrimeIds.LOCK_TAMPERING.equals(r.type())).findFirst().orElseThrow();
        helper.assertTrue(operation.toString().equals(record.context().get("lock_operation")), "provenance");
        helper.assertTrue((lock.getX() + "," + lock.getY() + "," + lock.getZ()).equals(record.context().get("incident_pos")),
                "the act is placed at the lock: " + record.context().get("incident_pos"));
        helper.assertTrue(LockTamperingService.observe(picker, act(operation, owner.getUUID(), true, lock), null)
                == LockTamperingService.Authorization.DISABLED, "the same operation was judged twice");
        helper.assertTrue(tamperingCases(data, picker.getUUID()) == 1, "one act charged twice");
        helper.assertTrue(LockTamperingService.observe(owner, act(UUID.randomUUID(), owner.getUUID(), true, lock), null)
                == LockTamperingService.Authorization.OWNER, "the owner");
        helper.assertTrue(LockTamperingService.observe(picker, act(UUID.randomUUID(), null, false, lock), null)
                == LockTamperingService.Authorization.OWNERSHIP_UNKNOWN, "an unknown owner");
        helper.assertTrue(tamperingCases(data, owner.getUUID()) == 0 && tamperingCases(data, picker.getUUID()) == 1,
                "the owner or an unknown owner's lock was charged");
        helper.succeed();
    }

    /** An appointed guard's own crime suspends the commission through the real crime event. */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void aGuardsOwnCrimeSuspendsTheCommission(GameTestHelper helper) {
        CrimeWorldData data = CrimeWorldData.get(helper.getLevel().getServer());
        ServerPlayer officer = player(helper, "ReviewOfficer", new ArrayList<>());
        GuardService.Result appointed = GuardService.appoint(officer, OVERWORLD, 90210);
        helper.assertTrue(appointed.ok(), "appoint: " + appointed.key());
        helper.assertTrue(GuardService.duty(officer, true).ok(), "duty refused");
        boolean badge = false;
        for (int i = 0; i < officer.getInventory().getContainerSize(); i++) {
            badge |= officer.getInventory().getItem(i).is(CrimeItems.GUARD_BADGE.get());
        }
        helper.assertTrue(badge, "no badge issued");
        LockTamperingService.observe(officer, act(UUID.randomUUID(), UUID.randomUUID(), true,
                helper.absolutePos(new BlockPos(3, 1, 3))), null);
        GuardCommission after = data.store(GuardStore.class).commission(officer.getUUID());
        helper.assertTrue(after != null && after.status() == GuardCommission.Status.SUSPENDED,
                "after the officer's crime: " + (after == null ? "no commission" : after.status()));
        helper.assertTrue(GuardService.onDuty(officer) == null, "still on duty");
        GuardService.Result duty = GuardService.duty(officer, true);
        helper.assertTrue(!duty.ok() && "mcacrime.guard.duty.suspended".equals(duty.key()), "duty while suspended");
        helper.succeed();
    }

    /** Notes and items are claims, copies are duplicates, the offender may not add, and nothing touches the case. */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void evidenceIsClaimsUntilTheServerKnowsBetter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        List<String> victimHeard = new ArrayList<>();
        List<String> offenderHeard = new ArrayList<>();
        ServerPlayer victim = player(helper, "ReviewVictim", victimHeard);
        ServerPlayer offender = player(helper, "ReviewOffender", offenderHeard);
        CrimeRecord record = new CrimeRecord(UUID.randomUUID(), offender.getUUID(), victim.getUUID(), CrimeIds.THEFT,
                OptionalInt.empty(), true, level.getGameTime(), 12L, -8L, 0L, 0L, Resolution.UNRESOLVED);
        data.addRecord(record);
        helper.assertTrue(EvidenceService.attachNote(victim, record, "He wore a red hood.") == EvidenceService.Outcome.ADDED,
                "note");
        helper.assertTrue(EvidenceService.attachNote(victim, record, "He wore a red hood.")
                == EvidenceService.Outcome.DUPLICATE, "duplicate note");
        helper.assertTrue(EvidenceService.attachNote(offender, record, "I was elsewhere.")
                == EvidenceService.Outcome.NOT_PERMITTED, "the offender added to their own case");
        ItemStack letter = new ItemStack(Items.PAPER, 4);
        letter.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Ransom letter"));
        victim.setItemInHand(InteractionHand.MAIN_HAND, letter);
        helper.assertTrue(EvidenceService.attachHeldItem(victim, record) == EvidenceService.Outcome.ADDED, "item");
        victim.setItemInHand(InteractionHand.MAIN_HAND, letter.copyWithCount(1));
        helper.assertTrue(EvidenceService.attachHeldItem(victim, record) == EvidenceService.Outcome.DUPLICATE,
                "a split stack is not a second piece of evidence");
        List<EvidenceAttachment> attached = data.store(EvidenceStore.class).forCase(record.id());
        helper.assertTrue(attached.size() == 2 && attached.stream().noneMatch(EvidenceAttachment::admissible),
                "attached " + attached);
        helper.assertTrue(data.recordById(record.id()).orElseThrow().equals(record), "attaching changed the case");
        CompoundTag saved = new CompoundTag();
        data.store(EvidenceStore.class).save(saved);
        EvidenceStore reread = new EvidenceStore(() -> true, () -> { });
        reread.load(saved, (what, tag) -> { });
        helper.assertTrue(reread.forCase(record.id()).equals(attached), "the attachments did not survive a save");
        String id = EvidenceService.shortId(record.id());
        level.getServer().getCommands().performPrefixedCommand(victim.createCommandSourceStack(), "crime evidence view " + id);
        helper.assertTrue(victimHeard.contains("mcacrime.evidence.case.header"), "the victim's view said " + victimHeard);
        level.getServer().getCommands().performPrefixedCommand(offender.createCommandSourceStack(), "crime evidence view " + id);
        helper.assertTrue(offenderHeard.contains("mcacrime.evidence.outcome.no_case"),
                "the offender's view said " + offenderHeard);
        helper.succeed();
    }

    /** The guide's live rules carry the review's switches, each within the packet bound. */
    @GameTest(template = "platform", timeoutTicks = 40, batch = "review")
    public static void theGuideQuotesTheReviewsRules(GameTestHelper helper) {
        Map<String, String> rules = ServerRules.build(helper.getLevel().getServer());
        for (String key : List.of("locks.tampering_law", "evidence.enabled", "compat.evidence", "compat.exposure",
                "jail.provisioning", "guard.enabled", "npc.serious", "detention.gallows")) {
            helper.assertTrue(rules.containsKey(key), "no " + key);
            helper.assertTrue(rules.get(key).length() <= ServerRules.MAX_LENGTH, key + " too long");
        }
        helper.succeed();
    }
}
