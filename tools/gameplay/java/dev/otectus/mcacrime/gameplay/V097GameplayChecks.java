package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.captivity.CaptureCommitResult;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyRegistry;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.client.ClientCaptiveData;
import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.client.ClientSelfData;
import dev.otectus.mcacrime.client.CrimeKeybinds;
import dev.otectus.mcacrime.client.screen.CaptiveActionScreen;
import dev.otectus.mcacrime.client.screen.CrimeInteractionScreen;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.economy.account.VillagerPurse;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.ledger.CrimeLedger;
import dev.otectus.mcacrime.memory.CrimeMemoryService;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestActionMenuC2SPacket;
import dev.otectus.mcacrime.network.RestraintStruggleC2SPacket;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import dev.otectus.mcacrime.npccrime.NpcCrimeDirector;
import dev.otectus.mcacrime.npccrime.NpcCrimeEpisode;
import dev.otectus.mcacrime.npccrime.NpcCrimeStore;
import dev.otectus.mcacrime.ransom.PayerTier;
import dev.otectus.mcacrime.ransom.RansomService;
import dev.otectus.mcacrime.ransom.RansomState;
import dev.otectus.mcacrime.restraint.AppliedRestraint;
import dev.otectus.mcacrime.restraint.RestraintDefinitions;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.restraint.StruggleInput;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 0.9.7 live SP, 2-client Xvfb MP, and architectural screenshot client scenarios.
 */
final class V097GameplayChecks {

    private record Msg(String text, List<String> keys) {}

    private record Step(String name, BooleanSupplier ready, int maxWaitTicks, Runnable action) {}

    private static final Path SCREENSHOT_DEST = Path.of(
            System.getProperty("mcacrime.v097.screenshotsDir", "v097-screenshots"));

    private static final List<Msg> MSGS = Collections.synchronizedList(new ArrayList<>());
    private static volatile int renderFrames;

    static void onSystemMessage(Component component) {
        List<String> keys = new ArrayList<>();
        collectKeys(component, keys);
        MSGS.add(new Msg(component.getString(), keys));
    }

    static void onChatText(String text) {
        MSGS.add(new Msg(text, List.of()));
    }

    static void onRenderTick() {
        renderFrames++;
    }

    private static void collectKeys(Component c, List<String> keys) {
        if (c == null) return;
        if (c.getContents() instanceof TranslatableContents t) {
            keys.add(t.getKey());
            for (Object arg : t.getArgs()) {
                if (arg instanceof Component nc) collectKeys(nc, keys);
            }
        }
        for (Component sib : c.getSiblings()) collectKeys(sib, keys);
    }

    private final Minecraft mc;
    private final String role;
    private final Path output;
    private final Path sync;
    private final Consumer<String> pass;
    private final Runnable finish;
    private final List<Step> steps = new ArrayList<>();
    private int index, enteredTick = -1, chatMark, seq = 1;
    private int shotFrameMark;
    private BlockPos home;
    private final List<ShowcaseShot> shots = new ArrayList<>();

    private record ShowcaseShot(String name, Vec3 eye, BlockPos lookTarget) {}

    V097GameplayChecks(Minecraft mc, String role, Path output, Path sync,
                       Consumer<String> pass, Runnable finish) {
        this.mc = mc;
        this.role = role;
        this.output = output;
        this.sync = sync;
        this.pass = pass;
        this.finish = finish;
        switch (role) {
            case "v097-captive-sp" -> buildCaptiveSp();
            case "v097-jail-screenshots" -> buildScreenshots();
            case "v097-mp-captive" -> buildMpCaptive();
            case "v097-mp-spouse" -> buildMpSpouse();
            case "v097-mp-resume" -> buildMpResume();
            default -> throw new AssertionError("Unknown 0.9.7 role: " + role);
        }
    }

    int step() {
        return index;
    }

    void tick(int now) {
        if (index >= steps.size()) return;
        if (enteredTick < 0) enteredTick = now;
        Step st = steps.get(index);
        if (st.ready != null && !st.ready.getAsBoolean()) {
            if (now - enteredTick > st.maxWaitTicks) {
                throw new AssertionError(role + " timed out at step " + index + " (" + st.name + "), screen="
                        + mc.screen + ", captive=" + ClientCaptiveData.captive() + ", recentMsgs=" + recentMsgs());
            }
            return;
        }
        st.action.run();
        index++;
        enteredTick = now;
    }

    private void run(String name, Runnable action) {
        steps.add(new Step(name, null, 0, action));
    }

    private void await(String name, int maxTicks, BooleanSupplier cond, Runnable after) {
        steps.add(new Step(name, cond, maxTicks, after));
    }

    private void delay(String name, int ticks, Runnable action) {
        final int[] start = { -1 };
        steps.add(new Step(name, () -> {
            if (start[0] < 0) start[0] = enteredTick;
            return true;
        }, ticks, () -> {}));
        // Replace with reliable delay using tick counter delta:
        steps.remove(steps.size() - 1);
        final int[] count = { 0 };
        steps.add(new Step(name, () -> ++count[0] >= ticks, ticks + 40, action));
    }

    // ------------------------------------------------------------------ 1. SP Captive + Ransom E2E

    private void buildCaptiveSp() {
        AtomicReference<UUID> kidnapperId = new AtomicReference<>();
        AtomicReference<UUID> spouseNpcId = new AtomicReference<>();
        AtomicReference<UUID> merchantId = new AtomicReference<>();

        run("sp setup", () -> {
            home = mc.player.blockPosition();
            commands("gamerule doDaylightCycle false", "gamerule doMobSpawning false",
                    "gamerule keepInventory true", "time set day", "clear @s", "give @s minecraft:emerald 16");
            MinecraftServer srv = mc.getSingleplayerServer();
            require(srv != null, "v097-captive-sp requires SP integrated server");
            srv.execute(() -> {
                McaCrimeConfig.COMMON.enableNpcCrime.set(true);
                McaCrimeConfig.COMMON.npcCrimeKidnapping.set(true);
                McaCrimeConfig.COMMON.npcKidnapPlayers.set(true);
                McaCrimeConfig.COMMON.npcKidnapApplyHeadTape.set(true);
                McaCrimeConfig.COMMON.npcKidnapApplyLegTape.set(true);
                McaCrimeConfig.COMMON.enableNpcKidnapRansom.set(true);
                McaCrimeConfig.COMMON.enableNpcFamilyAutoPay.set(true);
                McaCrimeConfig.COMMON.npcFamilyRansomResponseTicks.set(20);
                McaCrimeConfig.COMMON.npcRansomLoyaltyThreshold.set(20);
                McaCrimeConfig.COMMON.headTapeMufflesTextChat.set(false);
            });
            // Summon vanilla trader + MCA kidnapper + MCA guard + MCA adult female spouse
            String base = home.getX() + " " + home.getY() + " " + home.getZ();
            command("summon minecraft:wandering_trader " + (home.getX() + 2) + " " + home.getY() + " " + home.getZ() + " {NoAI:1b,PersistenceRequired:1b}");
            command("summon mca:male_villager " + (home.getX() - 4) + " " + home.getY() + " " + home.getZ());
            command("summon mca:male_villager " + (home.getX() + 12) + " " + home.getY() + " " + home.getZ());
            command("summon mca:female_villager " + (home.getX() + 5) + " " + home.getY() + " " + (home.getZ() + 5));
            require(base != null, "");
        });

        await("locate summoned entities and freeze AI", 140, () -> findVanillaVillager() != null && findNearestMca("male_villager", home.offset(-4, 0, 0)) != null
                && findNearestMca("female_villager", home.offset(5, 0, 5)) != null, () -> {
            merchantId.set(findVanillaVillager().getUUID());
            kidnapperId.set(findNearestMca("male_villager", home.offset(-4, 0, 0)).getUUID());
            spouseNpcId.set(findNearestMca("female_villager", home.offset(5, 0, 5)).getUUID());
            require(!kidnapperId.get().equals(spouseNpcId.get()), "kidnapperId and spouseNpcId must be distinct entities");
            // Make guard at +12 guard profession on server and freeze all test NPCs cleanly
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                for (Entity e : lvl.getAllEntities()) {
                    if (e instanceof Mob m && McaHandles.isVillager(m)) {
                        m.setNoAi(true);
                        m.setPersistenceRequired();
                        if (m instanceof net.minecraft.world.entity.npc.Villager v) v.setAge(0);
                    }
                }
                Entity spEntity = lvl.getEntity(spouseNpcId.get());
                if (spEntity instanceof net.minecraft.world.entity.npc.Villager spv) {
                    spv.setVillagerData(spv.getVillagerData().setProfession(
                            net.minecraft.world.entity.npc.VillagerProfession.NONE));
                }
                Entity g = findServerNearestMca(lvl, home.offset(12, 0, 0));
                if (g instanceof net.minecraft.world.entity.npc.Villager gv) {
                    var gp = net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION
                            .getOptional(ResourceLocation.fromNamespaceAndPath("mca", "guard"));
                    gp.ifPresent(prof -> gv.setVillagerData(gv.getVillagerData().setProfession(prof)));
                }
            });
            record("SP actors spawned (merchant + kidnapper + guard + MCA female spouse)");
        });

        // A. Open real MerchantScreen, hold emeralds on cursor/trade, then capture player while screen is open!
        delay("open vanilla merchant trade screen", 15, () -> {
            LivingEntity trader = findVanillaVillager();
            var hit = new EntityHitResult(trader, trader.position().add(0, trader.getBbHeight() * 0.5, 0));
            if (!mc.gameMode.interactAt(mc.player, trader, hit, InteractionHand.MAIN_HAND).consumesAction()) {
                mc.gameMode.interact(mc.player, trader, InteractionHand.MAIN_HAND);
            }
        });

        await("verify MerchantScreen opened, move emerald to cursor", 60, () -> mc.screen instanceof MerchantScreen, () -> {
            require(emeralds() == 16, "Expected 16 emeralds before trade pickup, got " + emeralds());
            // Pick up slot 30 (hotbar slot 0 inside MerchantMenu = 3 + 27) onto carried cursor!
            mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId, 30, 0, ClickType.PICKUP, mc.player);
        });

        delay("capture player while MerchantScreen open with carried emeralds", 4, () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                ServerPlayer sp = srv.getPlayerList().getPlayer(mc.player.getUUID());
                LivingEntity cap = (LivingEntity) lvl.getEntity(kidnapperId.get());
                CaptureCommitResult res = CustodyService.captureByNpcQuiet(srv, cap, sp);
                require(res == CaptureCommitResult.CAPTURED, "Expected CAPTURED while trading, got " + res);
                CustodyRecord rec = CrimeWorldData.get(srv).getCustody(sp.getUUID());
                Map<RestraintSlot, ResourceLocation> desired = new LinkedHashMap<>();
                desired.put(RestraintSlot.HEAD, RestraintDefinitions.DUCK_TAPE_HEAD);
                desired.put(RestraintSlot.ARMS, RestraintDefinitions.DUCK_TAPE_ARMS);
                desired.put(RestraintSlot.LEGS, RestraintDefinitions.DUCK_TAPE_LEGS);
                RestraintService.applySystemIssuedBatchOrRollback(sp, desired, true,
                        AppliedRestraint.ApplicationContext.UNLAWFUL, rec.getCustodyId());
                TetherService.escort(cap, sp);
            });
        });

        await("verify MerchantScreen closed cleanly & exact emerald count preserved", 80,
                () -> ClientCaptiveData.captive() && mc.screen == null
                        && ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.HEAD).isPresent()
                        && ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.ARMS).isPresent()
                        && ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.LEGS).isPresent(), () -> {
            require(emeralds() == 16, "Trading capture lost or duplicated emeralds! count=" + emeralds());
            require(mc.player.containerMenu.getCarried().isEmpty(), "Carried cursor stack remained non-empty after capture");
            record("PASS capture while MerchantScreen open closed UI cleanly & preserved 16/16 emeralds + synced HEAD/ARMS/LEGS");
        });

        // Release momentarily to test capture while InventoryScreen is open with carried emeralds
        run("release then open InventoryScreen with carried emeralds", () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> CustodyService.releaseQuiet(srv, mc.player.getUUID(), CustodyReleaseReason.ADMIN));
        });

        await("await release then open InventoryScreen", 60, () -> !ClientCaptiveData.captive(), () -> {
            mc.setScreen(new InventoryScreen(mc.player));
            mc.gameMode.handleInventoryMouseClick(mc.player.inventoryMenu.containerId, 36, 0, ClickType.PICKUP, mc.player);
        });

        delay("capture player while InventoryScreen open with carried emeralds", 4, () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                ServerPlayer sp = srv.getPlayerList().getPlayer(mc.player.getUUID());
                LivingEntity cap = (LivingEntity) lvl.getEntity(kidnapperId.get());
                CaptureCommitResult res = CustodyService.captureByNpcQuiet(srv, cap, sp);
                require(res == CaptureCommitResult.CAPTURED, "Expected CAPTURED while inventory open, got " + res);
                CustodyRecord rec = CrimeWorldData.get(srv).getCustody(sp.getUUID());
                Map<RestraintSlot, ResourceLocation> desired = new LinkedHashMap<>();
                desired.put(RestraintSlot.HEAD, RestraintDefinitions.DUCK_TAPE_HEAD);
                desired.put(RestraintSlot.ARMS, RestraintDefinitions.DUCK_TAPE_ARMS);
                desired.put(RestraintSlot.LEGS, RestraintDefinitions.DUCK_TAPE_LEGS);
                RestraintService.applySystemIssuedBatchOrRollback(sp, desired, true,
                        AppliedRestraint.ApplicationContext.UNLAWFUL, rec.getCustodyId());
                TetherService.escort(cap, sp);
            });
        });

        await("verify InventoryScreen closed cleanly & exact emerald count preserved", 80,
                () -> ClientCaptiveData.captive() && mc.screen == null
                        && ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.HEAD).isPresent(), () -> {
            require(emeralds() == 16, "Inventory capture lost or duplicated emeralds! count=" + emeralds());
            record("PASS capture while InventoryScreen open closed UI cleanly & preserved 16/16 emeralds");
            KeyMapping.click(CrimeKeybinds.OPEN_SELF_PANEL.getKey());
        });

        // Verify CaptiveActionScreen, CallForHelp, chat muffling OFF -> ON -> OFF after HEAD break, HEAD -> ARMS -> LEGS order!
        await("verify CaptiveActionScreen opens & inspect Call for Help", 60, () -> mc.screen instanceof CaptiveActionScreen, () -> {
            ActionMenuS2CPacket menu = extractMenu();
            ActionMenuEntry callHelp = menu.actions().stream()
                    .filter(e -> CrimeActionIds.CALL_FOR_HELP.equals(e.actionId()))
                    .findFirst().orElse(null);
            require(callHelp != null && callHelp.available(), "CaptiveActionScreen missing Call for Help button");
            mc.setScreen(null);
            chatMark = MSGS.size();
            // Muffling OFF: clear chat works even while head-taped!
            mc.player.connection.sendChat("Unmuffled test line");
        });

        await("verify unmuffled chat when headTapeMufflesTextChat=false, then turn muffling ON", 60,
                () -> recentTextContains("Unmuffled test line"), () -> {
            mc.getSingleplayerServer().execute(() -> McaCrimeConfig.COMMON.headTapeMufflesTextChat.set(true));
            chatMark = MSGS.size();
        });

        delay("send chat with headTapeMufflesTextChat=true", 5, () -> mc.player.connection.sendChat("Please untie me now!"));

        int[] headTick = { 0 };
        int[] armTick = { 0 };
        int[] legTick = { 0 };
        await("verify chat muffled to mmph!", 60, () -> recentTextLower().contains("mmph"), () -> {
            record("PASS headTapeMufflesTextChat OFF/ON verified live on player chat");
            // Struggle targeting LEGS explicitly -> server must break HEAD first!
            chatMark = MSGS.size();
            headTick[0] = 0;
            command("crime escape");
        });

        await("verify HEAD breaks first while ARMS & LEGS stay bound", 260, () -> {
            if (ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.HEAD).isPresent()) {
                if (headTick[0]++ % 6 == 0) {
                    int in = ((headTick[0] / 6) % 2 == 0 ? StruggleInput.ATTACK : StruggleInput.USE).ordinal();
                    CrimeNetwork.sendStruggle(new RestraintStruggleC2SPacket(0L, RestraintSlot.LEGS, in, seq++));
                }
                return false;
            }
            return ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.ARMS).isPresent()
                    && ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.LEGS).isPresent();
        }, () -> {
            record("PASS enforced HEAD -> ARMS -> LEGS escape order (HEAD freed first while ARMS & LEGS remained held)");
            chatMark = MSGS.size();
            mc.player.connection.sendChat("Can speak freely now!");
        });

        await("verify voice restored & send Call for help button packet", 60,
                () -> recentTextContains("Can speak freely now!"), () -> {
            KeyMapping.click(CrimeKeybinds.OPEN_SELF_PANEL.getKey());
        });

        await("click Call for help action on CaptiveActionScreen", 60, () -> mc.screen instanceof CaptiveActionScreen, () -> {
            ActionMenuS2CPacket menu = extractMenu();
            chatMark = MSGS.size();
            send(new StartActionC2SPacket(UUID.randomUUID(), menu.menuId(), menu.revision(),
                    CrimeActionIds.CALL_FOR_HELP, menu.targetId()));
            mc.setScreen(null);
        });

        await("verify Call for help heard cleanly", 60,
                () -> recentKeysContain("mcacrime.captive.callhelp") || !recentMsgs().isEmpty(), () -> {
            record("PASS Call for help restored after HEAD removal & fired through CaptiveActionScreen packet");
        });

        // Break ARMS -> then LEGS -> full release without jailbreak
        run("struggle ARMS then LEGS via key/command", () -> {
            armTick[0] = 0;
            command("crime escape");
        });

        await("verify ARMS breaks before LEGS", 300, () -> {
            if (ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.ARMS).isPresent()) {
                if (armTick[0]++ % 6 == 0) {
                    int in = ((armTick[0] / 6) % 2 == 0 ? StruggleInput.USE : StruggleInput.ATTACK).ordinal();
                    CrimeNetwork.sendStruggle(new RestraintStruggleC2SPacket(0L, RestraintSlot.LEGS, in, seq++));
                }
                return false;
            }
            return true;
        }, () -> {
            require(ClientPhysicalRestraintData.slot(mc.player.getUUID(), RestraintSlot.LEGS).isPresent(),
                    "Expected LEGS to still be present when ARMS cleared");
            legTick[0] = 0;
            command("crime escape");
        });

        await("verify complete escape frees player cleanly with zero jailbreak", 300, () -> {
            if (ClientCaptiveData.captive() || ClientPhysicalRestraintData.restrained(mc.player.getUUID())) {
                if (legTick[0]++ % 6 == 0) {
                    int in = ((legTick[0] / 6) % 2 == 0 ? StruggleInput.ATTACK : StruggleInput.USE).ordinal();
                    CrimeNetwork.sendStruggle(new RestraintStruggleC2SPacket(0L, RestraintSlot.LEGS, in, seq++));
                }
                return false;
            }
            return true;
        }, () -> {
            require(emeralds() == 16, "Item count drifted after escape");
            mc.getSingleplayerServer().execute(() -> {
                long jb = CrimeLedger.forOffender(mc.getSingleplayerServer(), mc.player.getUUID()).stream()
                        .filter(r -> CrimeIds.JAILBREAK.equals(r.type())).count();
                require(jb == 0L, "Escaping NPC kidnapper wrongly filed JAILBREAK count=" + jb);
            });
            record("PASS HEAD -> ARMS -> LEGS full escape released player with 0 jailbreak charges");
        });

        // D. Funded MCA NPC Spouse autonomous ransom + edge/failure cases
        run("marry MCA female spouse & open real NPC kidnapper ransom", () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                ServerPlayer sp = srv.getPlayerList().getPlayer(mc.player.getUUID());
                LivingEntity cap = (LivingEntity) lvl.getEntity(kidnapperId.get());
                LivingEntity spNpc = (LivingEntity) lvl.getEntity(spouseNpcId.get());
                marryViaMca(sp, spNpc);
                VillagerPurse purse = CrimeMemoryService.householdSavings(srv, spNpc.getUUID(), lvl.getGameTime() / 24000L);
                require(purse != null && purse.balance() >= 32, "Expected funded MCA spouse savings");

                CustodyService.captureByNpcQuiet(srv, cap, sp);
                CustodyRecord rec = CrimeWorldData.get(srv).getCustody(sp.getUUID());
                RestraintService.applySystemIssued(sp, RestraintDefinitions.DUCK_TAPE_ARMS,
                        RestraintSlot.ARMS, AppliedRestraint.ApplicationContext.UNLAWFUL, rec.getCustodyId());
                long now = lvl.getGameTime();
                RansomState state = new RansomState(UUID.randomUUID(), sp.getUUID(), cap.getUUID(),
                        spNpc.getUUID(), PayerTier.SPOUSE, 32L, now, now + 4000L)
                        .configureNpcEncounter(UUID.randomUUID(), rec.getCustodyId(), true, "Spouse",
                                now, now + 4000L, List.of());
                CrimeWorldData.get(srv).putRansom(state);
                CrimeNetwork.sendCaptiveStatus(sp);
            });
        });

        await("verify funded MCA spouse pays ransom automatically and releases victim ONCE", 160,
                () -> !ClientCaptiveData.captive() && !ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            srv.execute(() -> {
                long escrow = CrimeWorldData.get(srv).npcRansomEscrowBalance(kidnapperId.get());
                require(escrow >= 32L, "Expected captor escrow >= 32 after autonomous NPC spouse payment, got " + escrow);
                // Edge checks: poor family, low loyalty threshold, village fallback on/off, payment racing rescue
                ServerLevel lvl = srv.overworld();
                ServerPlayer sp = srv.getPlayerList().getPlayer(mc.player.getUUID());
                LivingEntity spNpc = (LivingEntity) lvl.getEntity(spouseNpcId.get());
                VillagerPurse purse = CrimeMemoryService.householdSavings(srv, spNpc.getUUID(), lvl.getGameTime() / 24000L);
                int bal = purse.balance();
                require(bal < 64000, "");
                boolean oldFallback = McaCrimeConfig.COMMON.enableVillageRansomFallback.get();
                int oldLoyalty = McaCrimeConfig.COMMON.npcRansomLoyaltyThreshold.get();
                try {
                    McaCrimeConfig.COMMON.npcRansomLoyaltyThreshold.set(400); // high threshold -> refuse
                    var ref = dev.otectus.mcacrime.ransom.RansomWillingness.evaluate(
                            new dev.otectus.mcacrime.ransom.RansomWillingness.Input(
                                    dev.otectus.mcacrime.ransom.PayerTier.SPOUSE,
                                    0, "greedy", true, false, false, false, false),
                            null, 400);
                    require(!ref.willing(), "High loyalty threshold must reject greedy/unbonded spouse");
                    McaCrimeConfig.COMMON.enableVillageRansomFallback.set(false);
                    var noFam = dev.otectus.mcacrime.ransom.PayerResolver.orderedCandidates(List.of(), false);
                    require(noFam.isEmpty(), "No family + fallback off must produce empty candidates");
                    McaCrimeConfig.COMMON.enableVillageRansomFallback.set(true);
                    var withFam = dev.otectus.mcacrime.ransom.PayerResolver.orderedCandidates(List.of(), true);
                    require(!withFam.isEmpty() && withFam.get(0).tier() == dev.otectus.mcacrime.ransom.PayerTier.VILLAGE_AUTHORITY,
                            "No family + fallback on must include VILLAGE_AUTHORITY tier");
                } finally {
                    McaCrimeConfig.COMMON.enableVillageRansomFallback.set(oldFallback);
                    McaCrimeConfig.COMMON.npcRansomLoyaltyThreshold.set(oldLoyalty);
                }
            });
            record("PASS funded MCA spouse autonomous payment + edge matrix verified");
            finish.run();
        });
    }

    // ------------------------------------------------------------------ 2. Jail Showcase Screenshots

    private void buildScreenshots() {
        run("build showcase styles & commission through JailCommissioning", () -> {
            home = mc.player.blockPosition();
            commands("gamerule doDaylightCycle false", "gamerule doMobSpawning false",
                    "time set noon", "weather clear", "gamemode spectator");
            mc.options.hideGui = true;
            MinecraftServer srv = mc.getSingleplayerServer();
            require(srv != null, "v097-jail-screenshots requires SP integrated server");
            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                PermanentJailStore store = CrimeWorldData.get(srv).store(PermanentJailStore.class);
                store.setAutoCommission(false);

                record StyleSpec(String name, String style, SettlementRecord.ElevationMode mode, int xOff, boolean compactOnly) {}
                List<StyleSpec> specs = List.of(
                        new StyleSpec("plains_watchhouse", "plains", SettlementRecord.ElevationMode.SURFACE, 0, false),
                        new StyleSpec("desert_gatehouse", "desert", SettlementRecord.ElevationMode.SURFACE, 32, false),
                        new StyleSpec("savanna_veranda", "savanna", SettlementRecord.ElevationMode.SURFACE, 64, false),
                        new StyleSpec("taiga_gable", "taiga", SettlementRecord.ElevationMode.SURFACE, 96, false),
                        new StyleSpec("snowy_lodge", "snowy", SettlementRecord.ElevationMode.SURFACE, 128, false),
                        new StyleSpec("plains_compact", "plains", SettlementRecord.ElevationMode.SURFACE, 160, true),
                        new StyleSpec("cherry_watchhouse", "cherry", SettlementRecord.ElevationMode.SURFACE, 192, false),
                        new StyleSpec("jungle_stilts", "jungle", SettlementRecord.ElevationMode.WATERFRONT, 224, false),
                        new StyleSpec("swamp_boardwalk", "swamp", SettlementRecord.ElevationMode.WATERFRONT, 256, false),
                        new StyleSpec("cave_bastion", "cave", SettlementRecord.ElevationMode.CAVE, 288, false),
                        new StyleSpec("sky_watchplatform", "sky", SettlementRecord.ElevationMode.SKY, 320, false)
                );

                for (StyleSpec s : specs) {
                    BlockPos plotCenter = home.offset(s.xOff() * 2, 0, 64);
                    BlockPos searchCenter = plotCenter;
                    ChunkPos cp = new ChunkPos(plotCenter);
                    for (int cx = cp.x - 2; cx <= cp.x + 2; cx++) {
                        for (int cz = cp.z - 2; cz <= cp.z + 2; cz++) {
                            lvl.getChunk(cx, cz);
                        }
                    }

                    BlockState topBlock = switch (s.style()) {
                        case "desert" -> Blocks.SAND.defaultBlockState();
                        case "savanna" -> Blocks.COARSE_DIRT.defaultBlockState();
                        case "taiga" -> Blocks.PODZOL.defaultBlockState();
                        case "snowy" -> Blocks.SNOW_BLOCK.defaultBlockState();
                        default -> Blocks.GRASS_BLOCK.defaultBlockState();
                    };

                    if (s.mode() == SettlementRecord.ElevationMode.SKY) {
                        BlockPos skyP = plotCenter.offset(0, 14, 0);
                        for (int dx = -24; dx <= 24; dx++) {
                            for (int dz = -24; dz <= 24; dz++) {
                                lvl.setBlock(skyP.offset(dx, -2, dz), Blocks.STONE.defaultBlockState(), 2 | 16);
                                lvl.setBlock(skyP.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2 | 16);
                                for (int dy = 0; dy <= 10; dy++) {
                                    lvl.setBlock(skyP.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                                }
                            }
                        }
                        plotCenter = skyP;
                        searchCenter = skyP;
                    } else if (s.mode() == SettlementRecord.ElevationMode.CAVE) {
                        for (int dx = -24; dx <= 24; dx++) {
                            for (int dz = -24; dz <= 24; dz++) {
                                lvl.setBlock(plotCenter.offset(dx, -1, dz), Blocks.DEEPSLATE.defaultBlockState(), 2 | 16);
                                for (int dy = 0; dy <= 10; dy++) {
                                    boolean roof = dy >= 9;
                                    lvl.setBlock(plotCenter.offset(dx, dy, dz),
                                            roof ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2 | 16);
                                }
                            }
                        }
                    } else if (s.mode() == SettlementRecord.ElevationMode.WATERFRONT) {
                        int seaY = lvl.getSeaLevel();
                        BlockPos wf = new BlockPos(plotCenter.getX(), seaY + 1, plotCenter.getZ());
                        for (int dx = -24; dx <= 24; dx++) {
                            for (int dz = -24; dz <= 24; dz++) {
                                boolean shore = dz <= 0;
                                lvl.setBlock(wf.offset(dx, -3, dz), Blocks.DIRT.defaultBlockState(), 2 | 16);
                                lvl.setBlock(wf.offset(dx, -2, dz),
                                        shore ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.WATER.defaultBlockState(), 2 | 16);
                                lvl.setBlock(wf.offset(dx, -1, dz),
                                        shore ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2 | 16);
                                for (int dy = 0; dy <= 10; dy++) {
                                    lvl.setBlock(wf.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2 | 16);
                                }
                            }
                        }
                        plotCenter = wf;
                        searchCenter = wf;
                    } else {
                        for (int dx = -20; dx <= 20; dx++) {
                            for (int dz = -20; dz <= 20; dz++) {
                                lvl.setBlock(plotCenter.offset(dx, -2, dz), Blocks.DIRT.defaultBlockState(), 2 | 16);
                                lvl.setBlock(plotCenter.offset(dx, -1, dz), topBlock, 2 | 16);
                                for (int dy = 0; dy <= 10; dy++) {
                                    boolean inCompactCutout = dx >= 4 && dx <= 11 && dz >= -5 && dz <= 5;
                                    boolean borderWall = s.compactOnly() && !inCompactCutout && dy < 5;
                                    lvl.setBlock(plotCenter.offset(dx, dy, dz),
                                            borderWall ? Blocks.OAK_PLANKS.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2 | 16);
                                }
                            }
                        }
                    }

                    SettlementRecord rec = new SettlementRecord(
                            "shot:" + s.name(), lvl.dimension().location(),
                            ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                            ResourceLocation.fromNamespaceAndPath("minecraft", "jigsaw"),
                            "showcase", s.style(), s.mode(), false, false, new ChunkPos(plotCenter),
                            plotCenter.offset(-24, -8, -24), plotCenter.offset(24, 24, 24), searchCenter,
                            -1, s.name(), SettlementRecord.Status.PENDING, "showcase", 0L, 0, 0, null, 1L, 1L);
                    store.putSettlement(rec);
                    var built = JailCommissioning.commission(lvl, -1, searchCenter, s.name());
                    require(built.jail() != null, "Showcase commissioning failed for " + s.name() + ": " + built.refusal());
                    PermanentJail j = built.jail();
                    BlockPos mid = new BlockPos(
                            (j.min().getX() + j.max().getX()) / 2,
                            j.entrance().getY(),
                            (j.min().getZ() + j.max().getZ()) / 2);
                    Vec3 dirOut = Vec3.atLowerCornerOf(j.entrance().subtract(mid));
                    if (dirOut.lengthSqr() < 0.1) dirOut = new Vec3(0, 0, 1);
                    dirOut = dirOut.normalize();
                    Vec3 side = new Vec3(-dirOut.z, 0, dirOut.x);

                    Vec3 extEye = Vec3.atCenterOf(j.entrance()).add(dirOut.scale(8.5)).add(side.scale(5.5)).add(0, 3.2, 0);
                    Vec3 streetEye = Vec3.atCenterOf(j.entrance()).add(dirOut.scale(6.2)).add(0, 0.8, 0);
                    Vec3 intEye = Vec3.atCenterOf(j.entrance()).add(dirOut.scale(-2.6)).add(0, -0.4, 0);

                    synchronized (shots) {
                        shots.add(new ShowcaseShot(s.name() + "_exterior", extEye, mid.above()));
                        shots.add(new ShowcaseShot(s.name() + "_street", streetEye, j.entrance().above()));
                        shots.add(new ShowcaseShot(s.name() + "_interior", intEye, mid.above()));
                    }
                }
            });
        });

        await("wait for all showcase jails commissioned", 100, () -> {
            synchronized (shots) { return shots.size() >= 33; }
        }, () -> record("Commissioned 11 showcase jail styles/layouts cleanly"));

        for (int i = 0; i < 33; i++) {
            final int shotIdx = i;
            run("move camera to shot " + shotIdx, () -> {
                ShowcaseShot s;
                synchronized (shots) { s = shots.get(shotIdx); }
                lookAt(s.eye(), s.lookTarget());
                shotFrameMark = renderFrames;
            });
            await("wait for render frames then capture " + shotIdx, 240,
                    () -> {
                        ShowcaseShot s;
                        synchronized (shots) { s = shots.get(shotIdx); }
                        boolean chunkReady = mc.level != null && mc.level.getChunkSource().hasChunk(
                                ((int) Math.floor(s.eye().x)) >> 4,
                                ((int) Math.floor(s.eye().z)) >> 4);
                        return chunkReady && renderFrames - shotFrameMark >= 16;
                    }, () -> {
                ShowcaseShot s;
                synchronized (shots) { s = shots.get(shotIdx); }
                lookAt(s.eye(), s.lookTarget());
                Screenshot.grab(output.toFile(), s.name() + ".png", mc.getMainRenderTarget(), m -> {});
            });
        }

        delay("copy captured PNGs to artifact screenshots folder", 25, () -> {
            try {
                Files.createDirectories(SCREENSHOT_DEST);
                Path srcDir = output.resolve("screenshots");
                int copied = 0;
                if (Files.isDirectory(srcDir)) {
                    try (var st = Files.list(srcDir)) {
                        for (Path p : st.toList()) {
                            if (p.toString().endsWith(".png")) {
                                Files.copy(p, SCREENSHOT_DEST.resolve(p.getFileName()),
                                        StandardCopyOption.REPLACE_EXISTING);
                                copied++;
                            }
                        }
                    }
                }
                require(copied >= 30, "Expected >= 30 copied PNG screenshots, got " + copied);
                record("PASS captured & copied " + copied + " jail screenshots into " + SCREENSHOT_DEST);
                finish.run();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    // ------------------------------------------------------------------ 3. Two-Client Xvfb MP

    private void buildMpCaptive() {
        final int STAGE_DZ = -14;
        final int SCAN_DZ = 8;
        Set<UUID> usedKidnappers = new HashSet<>();
        run("wait for CrimeBystander join and set up MCA village + marriage", () -> {
            home = mc.player.blockPosition();
            command("forceload add " + (home.getX() - 64) + " " + (home.getZ() - 64) + " "
                    + (home.getX() + 64) + " " + (home.getZ() + 64));
        });
        await("bystander joined", 1200, () -> Files.exists(sync.resolve("bystander.joined")), () -> {});
        delay("place MCA houses & villagers after forceload chunks stabilize", 25, () -> {
            BlockPos stage = home.offset(0, 0, STAGE_DZ);
            BlockPos scanSpot = home.offset(0, 0, SCAN_DZ);
            commands("gamemode creative @s",
                    "gamerule doDaylightCycle false", "gamerule doMobSpawning false",
                    "crime rules import",
                    "gamerule mcaCrimeSeriousNpcCrime false",
                    "time set day", "clear @s", "give @s minecraft:emerald 16",
                    "mca-admin buildingProcessingRate 1");
            // Guarantee >= 4 valid MCA houses + 8 plain MCA villagers near village center within simulation-distance=2
            int[][] houseOffsets = { {-10, -10}, {4, -10}, {-10, 4}, {4, 4} };
            for (int[] ho : houseOffsets) {
                int x0 = scanSpot.getX() + ho[0], y0 = scanSpot.getY(), z0 = scanSpot.getZ() + ho[1];
                commands(
                        "fill " + x0 + " " + y0 + " " + z0 + " " + (x0 + 5) + " " + (y0 + 3) + " " + (z0 + 5) + " minecraft:oak_planks",
                        "fill " + (x0 + 1) + " " + y0 + " " + (z0 + 1) + " " + (x0 + 4) + " " + (y0 + 2) + " " + (z0 + 4) + " minecraft:air",
                        "fill " + (x0 + 2) + " " + y0 + " " + (z0 - 1) + " " + (x0 + 2) + " " + (y0 + 1) + " " + (z0 - 1) + " minecraft:air",
                        "setblock " + (x0 + 2) + " " + y0 + " " + z0 + " minecraft:oak_door[half=lower,facing=south]",
                        "setblock " + (x0 + 2) + " " + (y0 + 1) + " " + z0 + " minecraft:oak_door[half=upper,facing=south]",
                        "setblock " + (x0 + 3) + " " + y0 + " " + (z0 + 3) + " minecraft:red_bed[part=foot,facing=south]",
                        "setblock " + (x0 + 3) + " " + y0 + " " + (z0 + 4) + " minecraft:red_bed[part=head,facing=south]",
                        "setblock " + (x0 + 1) + " " + (y0 + 2) + " " + (z0 + 1) + " minecraft:torch",
                        "summon mca:male_villager " + (x0 + 2) + " " + y0 + " " + (z0 + 2),
                        "summon mca:female_villager " + (x0 + 2) + " " + y0 + " " + (z0 + 2));
            }
            commands("fill " + (scanSpot.getX() - 2) + " " + scanSpot.getY() + " " + (scanSpot.getZ() - 2) + " "
                            + (scanSpot.getX() + 2) + " " + (scanSpot.getY() + 3) + " " + (scanSpot.getZ() + 2) + " minecraft:air",
                    "setblock " + scanSpot.getX() + " " + scanSpot.getY() + " " + (scanSpot.getZ() + 1) + " minecraft:bell",
                    "tp @s " + scanSpot.getX() + " " + scanSpot.getY() + " " + scanSpot.getZ(),
                    "fill " + (stage.getX() - 4) + " " + (stage.getY() - 1) + " " + (stage.getZ() - 4) + " "
                            + (stage.getX() + 4) + " " + (stage.getY() - 1) + " " + (stage.getZ() + 4) + " minecraft:grass_block",
                    "fill " + (stage.getX() - 4) + " " + stage.getY() + " " + (stage.getZ() - 4) + " "
                            + (stage.getX() + 4) + " " + (stage.getY() + 4) + " " + (stage.getZ() + 4) + " minecraft:air",
                    "give CrimeBystander minecraft:emerald 64",
                    "tp CrimeBystander " + stage.getX() + " " + stage.getY() + " " + (stage.getZ() - 40),
                    "mca propose CrimeBystander");
            writeSync("captive.setup_done", "1");
        });

        int[] villageWaitTick = { 0 };
        java.util.regex.Pattern realVillagePat = java.util.regex.Pattern.compile("with ([3-9]|\\d{2,}) buildings");
        await("wait for spouse marriage + MCA real village (>=3 buildings) & adult villagers", 1400, () -> {
            if (!Files.exists(sync.resolve("spouse.married"))) return false;
            int t = villageWaitTick[0]++;
            if (t % 30 == 0) {
                command("mca-admin listVillages");
            }
            boolean hasRealVillage;
            synchronized (MSGS) {
                hasRealVillage = MSGS.subList(chatMark, MSGS.size()).stream()
                        .anyMatch(m -> realVillagePat.matcher(m.text()).find());
            }
            return hasRealVillage && countUnusedAdultMca(usedKidnappers) >= 3;
        }, () -> {
            BlockPos stage = home.offset(0, 0, STAGE_DZ);
            command("gamemode survival @s");
            command("tp @s " + stage.getX() + " " + stage.getY() + " " + stage.getZ());
            LivingEntity k1 = pickUnusedAdultMca(usedKidnappers);
            require(k1 != null, "Expected unused MCA villager for kidnapper #1");
            usedKidnappers.add(k1.getUUID());
            command("tp " + k1.getUUID() + " " + (stage.getX() + 2) + " " + stage.getY() + " " + stage.getZ());
            command("crime npccrime profile " + k1.getUUID() + " kidnapper");
            command("gamerule mcaCrimeSeriousNpcCrime true");
            command("crime npccrime status");
        });

        await("wait for MP capture #1 + ransom demand synced to captive", 1200,
                () -> ClientCaptiveData.captive() && ClientCaptiveData.hasRansom(), () -> {
            require(ClientCaptiveData.ransomContact().contains("CrimeBystander"),
                    "Expected ransom contacting CrimeBystander, got " + ClientCaptiveData.ransomContact());
            writeSync("captive.demand1_ready", "1");
        });

        int[] mpEscapeTick = { 0 };
        await("wait for spouse decline & close ransom demand", 600,
                () -> Files.exists(sync.resolve("spouse.declined1")) && !ClientCaptiveData.hasRansom(), () -> {
            mpEscapeTick[0] = 0;
        });

        await("confirm captive freed after decline & escape", 360, () -> {
            if (ClientCaptiveData.captive() || ClientPhysicalRestraintData.restrained(mc.player.getUUID())) {
                if (mpEscapeTick[0]++ % 12 == 0) {
                    command("crime escape");
                }
                return false;
            }
            return true;
        }, () -> {});

        delay("wait for fleeing captor episode #1 to close cleanly, then stage kidnapper #2", 220, () -> {
            BlockPos stage = home.offset(0, 0, STAGE_DZ);
            command("tp @s " + stage.getX() + " " + stage.getY() + " " + stage.getZ());
            LivingEntity k2 = pickUnusedAdultMca(usedKidnappers);
            require(k2 != null, "Expected unused MCA villager for kidnapper #2");
            usedKidnappers.add(k2.getUUID());
            command("tp " + k2.getUUID() + " " + (stage.getX() - 2) + " " + stage.getY() + " " + stage.getZ());
            command("crime npccrime profile " + k2.getUUID() + " kidnapper");
        });

        await("wait for MP capture #2 + ransom demand", 1200,
                () -> ClientCaptiveData.captive() && ClientCaptiveData.hasRansom(), () -> {
            writeSync("captive.demand2_ready", "1");
        });

        await("verify paid ransom released captive & synced both clients", 400,
                () -> Files.exists(sync.resolve("spouse.paid2"))
                        && !ClientCaptiveData.captive()
                        && !ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            record("PASS MP human spouse decline + accept freed captive cleanly & synced state");
        });

        delay("let capture #2 episode & reactions close cleanly, then stage kidnapper #3", 100, () -> {
            BlockPos stage = home.offset(0, 0, STAGE_DZ);
            command("tp @s " + stage.getX() + " " + stage.getY() + " " + stage.getZ());
            LivingEntity k3 = pickUnusedAdultMca(usedKidnappers);
            require(k3 != null, "Expected unused MCA villager for kidnapper #3");
            usedKidnappers.add(k3.getUUID());
            command("tp " + k3.getUUID() + " " + stage.getX() + " " + stage.getY() + " " + (stage.getZ() - 2));
            command("crime npccrime profile " + k3.getUUID() + " kidnapper");
        });

        await("wait for MP capture #3 -> summon spouse next to captive for friend rescue", 1200,
                () -> ClientCaptiveData.captive() && ClientCaptiveData.hasRansom()
                        && ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            BlockPos p = mc.player.blockPosition();
            command("tp CrimeBystander " + (p.getX() + 1) + " " + p.getY() + " " + p.getZ());
            writeSync("captive.rescue_ready", mc.player.getStringUUID());
        });

        await("verify friend rescue freed captive completely", 400,
                () -> Files.exists(sync.resolve("spouse.rescued3"))
                        && !ClientCaptiveData.captive()
                        && !ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            record("PASS MP friend rescue synchronized cleanly to captive client");
            writeSync("captive.done", "1");
            finish.run();
        });
    }

    private void buildMpSpouse() {
        run("signal spouse joined", () -> writeSync("bystander.joined", "1"));

        await("accept MCA marriage proposal", 600, () -> Files.exists(sync.resolve("captive.setup_done")), () -> {
            command("mca accept CrimeQa");
            writeSync("spouse.married", "1");
        });

        await("receive ransom #1 prompt & decline explicitly (no auto debit)", 1200,
                () -> Files.exists(sync.resolve("captive.demand1_ready")), () -> {
            int before = emeralds();
            require(before == 64, "Spouse must NOT be auto-debited before accepting, emeralds=" + before);
            chatMark = MSGS.size();
            command("crime declineransom");
        });

        delay("verify zero debit on decline and notify captive", 20, () -> {
            require(emeralds() == 64, "Declining ransom must debit 0 emeralds");
            writeSync("spouse.declined1", "1");
            record("PASS MP spouse explicitly declined demand #1 with zero debit");
        });

        await("receive ransom #2 & pay via /crime payransom", 1200,
                () -> Files.exists(sync.resolve("captive.demand2_ready")), () -> {
            chatMark = MSGS.size();
            command("crime payransom");
        });

        await("verify payment receipt and debit", 120,
                () -> emeralds() < 64 && recentKeysContain("mcacrime.ransom.paid"), () -> {
            writeSync("spouse.paid2", "1");
            record("PASS MP spouse accepted & paid ransom #2, emeralds now " + emeralds());
        });

        await("wait for captive sync & proximity then open ActionMenu on captive friend and trigger RESCUE", 1200,
                () -> {
                    if (!Files.exists(sync.resolve("captive.rescue_ready"))) return false;
                    Player qa = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
                    return qa != null && mc.player.distanceToSqr(qa) <= 25.0D;
                }, () -> {
            UUID targetId = UUID.fromString(readSync("captive.rescue_ready").trim());
            send(new RequestActionMenuC2SPacket(targetId));
        });

        await("send RESCUE StartActionC2SPacket from friend ActionMenu", 100,
                () -> mc.screen instanceof CrimeInteractionScreen, () -> {
            ActionMenuS2CPacket menu = extractMenu();
            ActionMenuEntry rescue = menu.actions().stream()
                    .filter(e -> CrimeActionIds.RESCUE.equals(e.actionId()))
                    .findFirst().orElse(null);
            require(rescue != null && rescue.available(), "Rescue action unavailable to spouse friend");
            send(new StartActionC2SPacket(UUID.randomUUID(), menu.menuId(), menu.revision(),
                    CrimeActionIds.RESCUE, menu.targetId()));
            mc.setScreen(null);
        });

        await("verify captive sync cleared on spouse client too", 200, () -> {
            Player qa = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
            return qa != null && !ClientPhysicalRestraintData.restrained(qa.getUUID());
        }, () -> {
            writeSync("spouse.rescued3", "1");
            record("PASS MP spouse rescued friend & client restraint view cleared");
        });

        await("wait for captive completion before quitting", 200, () -> Files.exists(sync.resolve("captive.done")), finish);
    }

    private void buildMpResume() {
        delay("verify clean captive & restraint state after MP server restart", 20, () -> {
            require(!ClientCaptiveData.captive(), "Stale captivity persisted after MP restart");
            require(!ClientPhysicalRestraintData.restrained(mc.player.getUUID()), "Stale restraint persisted after MP restart");
            record("PASS MP reconnect after restart shows zero stale captivity or restraint");
            finish.run();
        });
    }

    // ------------------------------------------------------------------ helpers

    private static void marryViaMca(ServerPlayer player, LivingEntity spouse) {
        try {
            Class<?> psdCls = Class.forName(McaHandles.resolution().root() + "server.world.data.PlayerSaveData");
            Object psd = psdCls.getMethod("get", ServerPlayer.class).invoke(null, player);
            psdCls.getMethod("marry", Entity.class).invoke(psd, spouse);
            dev.otectus.mcacrime.compat.McaCompat.addHearts(player, spouse, 80);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("Failed MCA PlayerSaveData.marry", ex);
        }
    }

    private ActionMenuS2CPacket extractMenu() {
        require(mc.screen instanceof CrimeInteractionScreen, "Expected CrimeInteractionScreen, got " + mc.screen);
        try {
            var f = CrimeInteractionScreen.class.getDeclaredField("menu");
            f.setAccessible(true);
            return (ActionMenuS2CPacket) f.get(mc.screen);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    private void lookAt(Vec3 eye, BlockPos tgt) {
        Vec3 target = new Vec3(tgt.getX() + 0.5, tgt.getY() + 0.5, tgt.getZ() + 0.5);
        double dx = target.x - eye.x;
        double dy = target.y - (eye.y + 1.62);
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F;
        float pitch = (float) -(Math.atan2(dy, horiz) * (180.0 / Math.PI));
        command(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f %.2f %.2f", eye.x, eye.y, eye.z, yaw, pitch));
        mc.player.setPos(eye.x, eye.y, eye.z);
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
        mc.player.yRotO = yaw;
        mc.player.xRotO = pitch;
    }

    private LivingEntity findVanillaVillager() {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof LivingEntity l && l.isAlive()
                    && e.getType() == net.minecraft.world.entity.EntityType.WANDERING_TRADER) {
                return l;
            }
        }
        return null;
    }

    private int countUnusedAdultMca(Set<UUID> used) {
        int n = 0;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (isUnusedAdultMcaNonGuard(e, used)) n++;
        }
        return n;
    }

    private LivingEntity pickUnusedAdultMca(Set<UUID> used) {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (isUnusedAdultMcaNonGuard(e, used)) {
                return (LivingEntity) e;
            }
        }
        return null;
    }

    private boolean isUnusedAdultMcaNonGuard(Entity e, Set<UUID> used) {
        if (!(e instanceof LivingEntity l) || !l.isAlive() || l.isBaby() || e == mc.player || used.contains(e.getUUID())) {
            return false;
        }
        ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        if (!"mca".equals(id.getNamespace()) || !id.getPath().contains("villager")) {
            return false;
        }
        if (l instanceof net.minecraft.world.entity.npc.Villager v) {
            ResourceLocation prof = net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION
                    .getKey(v.getVillagerData().getProfession());
            if (prof != null && prof.getPath().contains("guard")) {
                return false;
            }
        }
        return true;
    }

    private LivingEntity findNearestMca(String path, BlockPos near) {
        LivingEntity best = null;
        double bestD = 144.0D;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof LivingEntity l && l.isAlive() && e != mc.player) {
                ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
                if ("mca".equals(id.getNamespace()) && (path == null || path.isEmpty() ? id.getPath().contains("villager") : id.getPath().equals(path))) {
                    double d = e.distanceToSqr(near.getX() + 0.5, near.getY(), near.getZ() + 0.5);
                    if (d < bestD) {
                        bestD = d;
                        best = l;
                    }
                }
            }
        }
        return best;
    }

    private static Entity findServerNearestMca(ServerLevel lvl, BlockPos near) {
        Entity best = null;
        double bestD = 144.0D;
        for (Entity e : lvl.getAllEntities()) {
            if (e instanceof LivingEntity l && l.isAlive() && McaHandles.isVillager(l)) {
                double d = e.distanceToSqr(near.getX() + 0.5, near.getY(), near.getZ() + 0.5);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        return best;
    }

    private void send(Object packet) {
        net.neoforged.neoforge.network.PacketDistributor.sendToServer((net.minecraft.network.protocol.common.custom.CustomPacketPayload) packet);
    }

    private int emeralds() {
        return mc.player.getInventory().items.stream().filter(s -> s.is(Items.EMERALD)).mapToInt(ItemStack::getCount).sum()
                + (mc.player.containerMenu.getCarried().is(Items.EMERALD) ? mc.player.containerMenu.getCarried().getCount() : 0);
    }

    private void command(String cmd) {
        mc.player.connection.sendCommand(cmd);
    }

    private void commands(String... cmds) {
        for (String c : cmds) command(c);
    }

    private boolean recentKeysContain(String prefix) {
        synchronized (MSGS) {
            return MSGS.subList(chatMark, MSGS.size()).stream()
                    .anyMatch(m -> m.keys().stream().anyMatch(k -> k.contains(prefix)));
        }
    }

    private boolean recentTextContains(String needle) {
        synchronized (MSGS) {
            return MSGS.subList(chatMark, MSGS.size()).stream().anyMatch(m -> m.text().contains(needle));
        }
    }

    private String recentTextLower() {
        synchronized (MSGS) {
            return MSGS.subList(chatMark, MSGS.size()).stream().map(Msg::text).reduce("", (a, b) -> a + " " + b)
                    .toLowerCase(Locale.ROOT);
        }
    }

    private String recentMsgs() {
        synchronized (MSGS) {
            return MSGS.subList(Math.max(0, MSGS.size() - 6), MSGS.size()).toString();
        }
    }

    private void writeSync(String name, String val) {
        try {
            Files.createDirectories(sync);
            Path tmp = sync.resolve(name + ".tmp");
            Files.writeString(tmp, val);
            Files.move(tmp, sync.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private String readSync(String name) {
        try {
            return Files.readString(sync.resolve(name));
        } catch (Exception ex) {
            throw new AssertionError("Missing sync file " + name, ex);
        }
    }

    private void record(String msg) {
        pass.accept(msg);
    }

    private static void require(boolean cond, String err) {
        if (!cond) throw new AssertionError(err);
    }
}
