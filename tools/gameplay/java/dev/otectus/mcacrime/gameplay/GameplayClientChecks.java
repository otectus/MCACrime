package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.client.ClientSelfData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Real client commands and server packets; setup uses an operator in a disposable world. */
@Mod("crime_gameplay_checks")
public final class GameplayClientChecks {
    private final Minecraft mc = Minecraft.getInstance();
    private final Path output = Path.of(System.getProperty("crime.gameplay.output"));
    private final String server = System.getProperty("crime.gameplay.server", "");
    private final boolean law = Boolean.getBoolean("crime.gameplay.law");
    /** 0.9.3: blocks east of the player for the law flow's jail, so the guard has to walk the prisoner there. */
    private final int jailOffset = Integer.getInteger("crime.gameplay.jailOffset", 0);
    private final StringBuilder escortTrail = new StringBuilder();
    /** 0.9.3: build and register a one-cell permanent jail at the offset instead of assigning a jail anchor. */
    private final boolean permanentJail = Boolean.getBoolean("crime.gameplay.permanentJail");
    private final boolean resume = Boolean.getBoolean("crime.gameplay.resume");
    /** 0.7.7: a scripted part of the two-client scenarios, or empty for the original single-client run. */
    private final String role = System.getProperty("crime.gameplay.role", "");
    private final long deadlineMillis = 1000L * Long.getLong("crime.gameplay.deadline", 240L);
    private ScenarioChecks scenario;
    private ManualExitClientChecks manualExit;
    private final long started = System.currentTimeMillis();
    private final List<String> results = new ArrayList<>();
    private int ticks, entered, stage, before, after, deaths, sub;
    private boolean opening, finished;
    private float targetHealth;
    private boolean observedHit;
    private net.minecraft.core.BlockPos recapCellABlock, recapCellBBlock;

    public GameplayClientChecks() { MinecraftForge.EVENT_BUS.register(this); }

    /** Every system chat line, reduced to the translation keys it carries, for the scenario checks. */
    @SubscribeEvent
    public void chat(net.minecraftforge.client.event.ClientChatReceivedEvent.System event) {
        ScenarioChecks.received(event.getMessage(), ticks);
    }

    @SubscribeEvent
    public void anyChat(net.minecraftforge.client.event.ClientChatReceivedEvent event) {
        if (!event.isSystem()) {
            V097GameplayChecks.onChatText(event.getMessage().getString());
            V101GameplayChecks.onChatText(event.getMessage().getString());
        }
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            V097GameplayChecks.onRenderTick();
            V101GameplayChecks.onRenderTick();
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        ticks++;
        try {
            if (System.currentTimeMillis() - started > deadlineMillis) throw new AssertionError("Gameplay client timed out at stage " + stage
                    + (scenario == null ? "" : " (" + role + " step " + scenario.step() + ")"));
            if (!opening && (mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen)) {
                opening = true;
                mc.options.pauseOnLostFocus = false;
                mc.options.renderDistance().set(
                        (role.equals("v097-jail-screenshots") || role.equals("v101-jail-gallery")) ? 6 : 2);
                mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                if (!server.isEmpty()) {
                    ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(server),
                            new ServerData("Crime QA", server, false), false);
                } else {
                    mc.createWorldOpenFlows().createFreshLevel("gameplay-checks",
                            new LevelSettings("Crime gameplay checks", GameType.SURVIVAL, false,
                                    Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                            new WorldOptions(73L, false, false), registry -> registry.registryOrThrow(Registries.WORLD_PRESET)
                                    .getOrThrow(WorldPresets.FLAT).createWorldDimensions());
                }
                entered = ticks;
            }
            if (mc.player != null && mc.level != null && mc.screen != null && mc.screen.isPauseScreen()) {
                mc.setScreen(null);
            }
            if (mc.player == null || mc.level == null) return;
            // Sample damage before regeneration. Keep the normal wait for the authoritative state sync.
            if (role.isEmpty() && !law && (stage == 10 || stage == 12) && sub == 0) {
                var subject = target();
                observedHit |= subject.getHealth() < targetHealth || subject.hurtTime > 0;
            }
            if (ticks - entered < (role.equals("prison") && stage >= 2 ? 20 : 80)) return;
            if (resume) {
                require(ClientSelfData.karma() == -2345 && ClientSelfData.heat() > 0 && ClientSelfData.heat() <= 37,
                        "saved crime state was not synchronized on reconnect: " + ClientSelfData.karma() + "/" + ClientSelfData.heat());
                pass("persisted karma and heat restored on a new client connection after server restart");
                finish();
                return;
            }
            if (role.equals("prison")) { prisonChecks(); return; }
            if (role.equals("manual-exit")) {
                if (manualExit == null) manualExit = new ManualExitClientChecks(mc, output, this::pass, this::finishQuietly);
                manualExit.tick(ticks);
                return;
            }
            if (role.equals("orchard")) { orchardChecks(); return; }
            if (law) { lawChecks(); return; }
            if (role.equals("recapture")) { recaptureChecks(); return; }
            if (role.equals("recapture-resume")) { recaptureResumeChecks(); return; }
            if (!role.isEmpty()) {
                if (scenario == null) scenario = new ScenarioChecks(mc, role, output, this::pass, this::note, this::finishQuietly);
                scenario.tick(ticks);
                return;
            }
            switch (stage) {
                case 0 -> {
                    mc.setScreen(null);
                    command("gamerule doImmediateRespawn true");
                    command("gamerule keepInventory true");
                    command("clear @s");
                    command("give @s minecraft:emerald 256");
                    command("crime set karma @s -1234");
                    command("crime set heat @s 40");
                    next();
                }
                case 1 -> {
                    require(ClientSelfData.karma() == -1234 && ClientSelfData.heat() > 0 && ClientSelfData.heat() <= 40,
                            "operator changes failed to synchronize: " + ClientSelfData.karma() + "/" + ClientSelfData.heat());
                    before = emeralds();
                    require(before == 256, "inventory setup failed: " + before);
                    pass("command changes synchronized to the live client");
                    command("crime payfine");
                    next();
                }
                case 2 -> {
                    require(emeralds() == before && ClientSelfData.heat() > 0,
                            "outlaw fine refusal lost currency or cleared heat");
                    pass("outlaw fine refusal preserved currency and heat");
                    command("crime set karma @s -12");
                    command("crime payfine");
                    next();
                }
                case 3 -> {
                    after = emeralds();
                    require(ClientSelfData.heat() == 0 && after == before - 48,
                            "fine did not clear heat and debit inventory: " + ClientSelfData.heat() + "/" + after);
                    pass("fine cleared heat and synchronized currency debit");
                    command("crime payfine");
                    next();
                }
                case 4 -> {
                    require(emeralds() == after, "repeated fine charged twice");
                    pass("repeated fine did not debit settled debt");
                    command("crime set heat @s 73");
                    next();
                }
                case 5 -> { ClientSelfData.clear(); command("kill @s"); next(); }
                case 6 -> {
                    require(mc.player.isAlive() && ClientSelfData.karma() == -12
                            && ClientSelfData.heat() > 0 && ClientSelfData.heat() <= 73,
                            "death erased heat or respawn failed: " + ClientSelfData.heat());
                    require(emeralds() == after, "keepInventory lost currency across death");
                    if (++deaths < 3) {
                        ClientSelfData.clear();
                        command("kill @s");
                        entered = ticks;
                        return;
                    }
                    pass("three deaths and automatic respawns preserved and freshly synchronized karma, heat and currency");
                    command("crime assignjail ~ ~ ~ 6");
                    command("crime jail @s 1200");
                    next();
                }
                case 7 -> {
                    require(ClientSelfData.jailRemainingTicks() > 0, "jail sentence did not synchronize");
                    pass("jail command established a synchronized active sentence");
                    command("crime release @s");
                    next();
                }
                case 8 -> {
                    require(ClientSelfData.jailRemainingTicks() == 0, "release left stale client sentence");
                    pass("release cleared the client sentence");
                    command("crime set karma @s 0");
                    command("crime set heat @s 0");
                    command("summon mca:male_villager ~2 ~ ~ {NoAI:1b,PersistenceRequired:1b,VillagerData:{profession:\"minecraft:farmer\",level:1,type:\"minecraft:plains\"},CustomName:'{\"text\":\"Crime QA target\"}'}");
                    command("summon mca:female_villager ~ ~ ~2 {NoAI:1b,PersistenceRequired:1b}");
                    next();
                }
                case 9 -> {
                    var target = target();
                    observedHit = false;
                    targetHealth = target.getHealth();
                    mc.gameMode.attack(mc.player, target);
                    next();
                }
                case 10 -> {
                    // 0.7.7: the first light punch is minor friendly fire, forgiven with a warning; the
                    // second one inside the window is the witnessed assault this stage always checked.
                    if (ticks - entered < 15) return;
                    if (sub == 0) {
                        require(observedHit, "real client attack did not damage the villager");
                        require(ClientSelfData.karma() == 0 && ClientSelfData.heat() == 0,
                                "a single light punch was charged instead of forgiven");
                        targetHealth = target().getHealth();
                        mc.gameMode.attack(mc.player, target());
                        sub = 1;
                        entered = ticks;
                        return;
                    }
                    // No health comparison here: MCA villagers regenerate, and one point of damage can be
                    // healed back before the client reads it. The synchronized Karma and Heat are the charge.
                    require(ClientSelfData.karma() < 0 && ClientSelfData.heat() > 0,
                            "witnessed assault did not synchronize karma and heat");
                    pass("real client attack produced a witnessed assault and synchronized karma/heat");
                    sub = 0;
                    command("kill @e[type=mca:male_villager]");
                    command("crime set karma @s 0");
                    command("crime set heat @s 0");
                    command("item replace entity @s armor.head with mcacrime:leather_mask");
                    command("summon mca:male_villager ~2 ~ ~ {NoAI:1b,PersistenceRequired:1b,VillagerData:{profession:\"minecraft:farmer\",level:1,type:\"minecraft:plains\"},CustomName:'{\"text\":\"Crime QA target\"}'}");
                    next();
                }
                case 11 -> {
                    require(dev.otectus.mcacrime.mask.Masks.isMasked(mc.player), "equipped mask did not synchronize");
                    observedHit = false;
                    targetHealth = target().getHealth();
                    mc.gameMode.attack(mc.player, target());
                    next();
                }
                case 12 -> {
                    // The same 0.7.7 grace: the first masked punch on a fresh villager is forgiven too.
                    if (ticks - entered < 15) return;
                    if (sub == 0) {
                        require(observedHit, "masked attack did not damage the villager");
                        require(ClientSelfData.karma() == 0 && ClientSelfData.heat() == 0,
                                "a single light masked punch was charged instead of forgiven");
                        targetHealth = target().getHealth();
                        mc.gameMode.attack(mc.player, target());
                        sub = 1;
                        entered = ticks;
                        return;
                    }
                    // No health comparison here: MCA villagers regenerate, and one point of damage can be
                    // healed back before the client reads it. The synchronized Karma and Heat are the charge.
                    require(ClientSelfData.karma() < 0 && ClientSelfData.heat() == 0,
                            "mask did not defer heat while retaining karma: " + ClientSelfData.karma() + "/" + ClientSelfData.heat());
                    pass("masked real-client assault applied karma and deferred heat");
                    sub = 0;
                    command("item replace entity @s armor.head with minecraft:air");
                    next();
                }
                case 13 -> {
                    require(ClientSelfData.heat() > 0, "witnessed unmask did not restore deferred heat");
                    pass("witnessed unmask synchronized deferred heat");
                    command("crime jail @s 200");
                    next();
                }
                case 14 -> {
                    require(ClientSelfData.jailRemainingTicks() > 0, "short sentence did not begin");
                    next();
                }
                case 15 -> { next(); }
                case 16 -> {
                    require(ClientSelfData.jailRemainingTicks() == 0 && !ClientSelfData.jailPaused(),
                            "completed sentence did not release the prisoner");
                    pass("served sentence expired and synchronized automatic release");
                    command("crime set karma @s -2345");
                    command("crime set heat @s 37");
                    next();
                }
                case 17 -> {
                    require(ClientSelfData.karma() == -2345 && ClientSelfData.heat() > 0, "persistence checkpoint failed");
                    Screenshot.grab(output.toFile(), "gameplay.png", mc.getMainRenderTarget(), message -> {});
                    next();
                }
                case 18 -> {
                    if (server.isEmpty()) { finish(); return; }
                    command("deop CrimeQa");
                    next();
                }
                case 19 -> { command("crime set heat @s 0"); next(); }
                case 20 -> {
                    require(ClientSelfData.heat() > 0, "non-operator changed protected crime state");
                    pass("non-operator cannot use administrative heat command");
                    finish();
                }
                default -> throw new AssertionError("Unknown stage " + stage);
            }
        } catch (Throwable failure) {
            finished = true;
            System.err.println("Gameplay failure context: screen=" + (mc.screen == null ? "none" : mc.screen.getClass().getName())
                    + " paused=" + mc.isPaused() + " stage=" + stage);
            failure.printStackTrace();
            try { Files.writeString(output.resolve("FAIL.txt"), failure.toString()); } catch (Exception ignored) { }
            mc.stop();
        }
    }

    private String blockId(net.minecraft.core.BlockPos pos) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(mc.level.getBlockState(pos).getBlock()).toString();
    }

    private boolean isCellRoof(net.minecraft.core.BlockPos pos) {
        String id = blockId(pos);
        return "mcacrime:reinforced_stone".equals(id) || "mcacrime:reinforced_lamp".equals(id);
    }

    private void recaptureChecks() throws Exception {
        switch (stage) {
            case 0 -> {
                if (ticks - entered < 20) return;
                command("gamerule doImmediateRespawn true");
                command("time set day");
                command("crime facility policy LEGACY_TEMPORARY");
                command("crime set karma @s -1200");
                command("crime set heat @s 120");
                command("summon mca:male_villager ~4 ~ ~ {PersistenceRequired:1b,VillagerData:{profession:\"mca:guard\",level:1,type:\"minecraft:plains\"}}");
                next();
            }
            case 1 -> {
                if (!dev.otectus.mcacrime.client.ClientChallengeData.active()) {
                    require(ticks - entered < 400, "guard did not challenge wanted player for initial cell");
                    return;
                }
                dev.otectus.mcacrime.client.ClientChallengeData.menuDisplayed();
                answer(dev.otectus.mcacrime.enforcement.ChallengeResponse.SURRENDER, false);
                next();
            }
            case 2 -> {
                if (ClientSelfData.jailRemainingTicks() == 0 || ClientSelfData.jailPaused()) {
                    sub = 0;
                    require(ticks - entered < 600, "initial surrender did not place player into Cell A");
                    return;
                }
                if (recapCellABlock == null) recapCellABlock = mc.player.blockPosition();
                require("mcacrime:reinforced_stone".equals(blockId(mc.player.blockPosition().below())),
                        "player not on Cell A reinforced floor: " + blockId(mc.player.blockPosition().below()));
                require(isCellRoof(mc.player.blockPosition().above(3)),
                        "Cell A missing reinforced roof above player: " + blockId(mc.player.blockPosition().above(3)));
                require(mc.level.noCollision(mc.player, mc.player.getBoundingBox()),
                        "player collision box clipped in Cell A");
                if (++sub < 20) return;
                pass("client initial temporary Cell A settled at " + recapCellABlock.toShortString());
                command("kill @e[type=mca:male_villager]");
                command("setblock ~ ~ ~2 minecraft:air");
                command("setblock ~ ~1 ~2 minecraft:air");
                command("tp @s ~ ~ ~6");
                sub = 0;
                next();
            }
            case 3 -> {
                if (!ClientSelfData.jailPaused() || isCellRoof(recapCellABlock.above(3))) {
                    require(ticks - entered < 240, "physical breakout did not pause sentence and dismantle Cell A");
                    return;
                }
                pass("client physical breakout dismantled Cell A and paused sentence");
                command("kill @e[type=mca:male_villager]");
                command("tp @s ~80 ~ ~");
                command("summon mca:male_villager ~2 ~ ~ {PersistenceRequired:1b,VillagerData:{profession:\"mca:guard\",level:1,type:\"minecraft:plains\"}}");
                sub = 0;
                next();
            }
            case 4 -> {
                if (sub == 0 && dev.otectus.mcacrime.client.ClientChallengeData.active()) {
                    dev.otectus.mcacrime.client.ClientChallengeData.menuDisplayed();
                    answer(dev.otectus.mcacrime.enforcement.ChallengeResponse.REFUSE, false);
                    sub = 1;
                }
                if (ClientSelfData.jailPaused() || ClientSelfData.jailRemainingTicks() == 0) {
                    require(ticks - entered < 800, "second guard did not recapture and jail player in Cell B");
                    return;
                }
                recapCellBBlock = mc.player.blockPosition();
                sub = 0;
                next();
            }
            case 5 -> {
                require(!ClientSelfData.jailPaused() && ClientSelfData.jailRemainingTicks() > 0,
                        "recaptured player lost sentence or became escaped during custody settle");
                double distFromA = Math.sqrt(mc.player.blockPosition().distSqr(recapCellABlock));
                require(distFromA > 50.0, "recapture landed near old Cell A instead of Cell B: distFromA=" + distFromA);
                require("mcacrime:reinforced_stone".equals(blockId(mc.player.blockPosition().below())),
                        "recaptured player missing Cell B floor: " + mc.player.blockPosition());
                require(isCellRoof(mc.player.blockPosition().above(3)),
                        "recaptured player missing Cell B roof: " + blockId(mc.player.blockPosition().above(3)));
                require(mc.level.noCollision(mc.player, mc.player.getBoundingBox()),
                        "recaptured player collision box clipped inside Cell B");
                if (++sub < 45) return;
                Screenshot.grab(output.toFile(), "recapture.png", mc.getMainRenderTarget(), message -> {});
                pass(String.format(java.util.Locale.ROOT,
                        "client far recapture settled inside Cell B at %s (distFromA=%.1f)",
                        mc.player.blockPosition().toShortString(), distFromA));
                if (!server.isEmpty()) {
                    finish();
                    return;
                }
                command("crime release @s");
                next();
            }
            case 6 -> {
                if (ClientSelfData.jailRemainingTicks() > 0
                        || isCellRoof(recapCellBBlock.above(3))) {
                    require(ticks - entered < 200, "lawful release did not free player and demolish Cell B");
                    return;
                }
                pass("client lawful release demolished Cell B cleanly");
                finish();
            }
            default -> throw new AssertionError("Unknown recapture stage " + stage);
        }
    }

    private void recaptureResumeChecks() throws Exception {
        switch (stage) {
            case 0 -> {
                if (ticks - entered < 20) return;
                recapCellBBlock = mc.player.blockPosition();
                require(ClientSelfData.jailRemainingTicks() > 0 && !ClientSelfData.jailPaused(),
                        "reconnect did not preserve Cell B sentence: rem=" + ClientSelfData.jailRemainingTicks()
                                + " paused=" + ClientSelfData.jailPaused());
                require("mcacrime:reinforced_stone".equals(blockId(recapCellBBlock.below()))
                                && isCellRoof(recapCellBBlock.above(3)),
                        "reconnect player not enclosed in Cell B at " + recapCellBBlock.toShortString());
                require(mc.level.noCollision(mc.player, mc.player.getBoundingBox()),
                        "reconnect player collision box clipped");
                pass("multiplayer restart preserved Cell B containment at " + recapCellBBlock.toShortString());
                command("crime release @s");
                next();
            }
            case 1 -> {
                if (ClientSelfData.jailRemainingTicks() > 0
                        || isCellRoof(recapCellBBlock.above(3))) {
                    require(ticks - entered < 200, "post-restart release did not free player and demolish Cell B");
                    return;
                }
                pass("multiplayer post-restart release demolished Cell B cleanly");
                finish();
            }
            default -> throw new AssertionError("Unknown recapture-resume stage " + stage);
        }
    }

    /** Install the actual distribution pack into a disposable integrated world and exercise server events. */
    private net.minecraft.core.BlockPos deskPosition;
    private java.util.UUID prisonId;
    private net.minecraft.core.BlockPos secondCorner;

    private static void markPrison(net.minecraft.server.level.ServerPlayer player, net.minecraft.core.BlockPos pos) {
        var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        var saved = player.getItemInHand(hand);
        boolean wasSneaking = player.isShiftKeyDown();
        try {
            var desk = new net.minecraft.world.item.ItemStack(dev.otectus.mcacrime.item.CrimeItems.WARDENS_DESK.get());
            player.setItemInHand(hand, desk);
            player.setShiftKeyDown(true);
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos),
                    net.minecraft.core.Direction.UP, pos, false);
            desk.getItem().useOn(new net.minecraft.world.item.context.UseOnContext(player, hand, hit));
            require(desk.getCount() == 1, "selection consumed the desk");
        } finally {
            player.setShiftKeyDown(wasSneaking);
            player.setItemInHand(hand, saved);
        }
    }

    private void checkDeskService(net.minecraft.server.level.ServerPlayer player) {
        var server = player.serverLevel().getServer();
        var data = dev.otectus.mcacrime.state.world.CrimeWorldData.get(server);
        var store = data.store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
        var original = store.jail(prisonId);
        var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        var previous = player.getItemInHand(hand);
        try {
            require(store.put(original.withVillageId(0)), "could not attach test village");
            var id = java.util.UUID.randomUUID();
            var community = new dev.otectus.mcacrime.api.model.CrimeCommunityKey(original.dimension(), 0);
            data.addRecord(new dev.otectus.mcacrime.ledger.CrimeRecord(id, player.getUUID(), null,
                    dev.otectus.mcacrime.McaCrime.id("theft"), java.util.OptionalInt.of(0), community, true,
                    java.util.Set.of(java.util.UUID.randomUUID()), player.serverLevel().getGameTime(), 10L,
                    0L, 5L, 0L, dev.otectus.mcacrime.ledger.Resolution.UNRESOLVED, 0L, java.util.List.of(),
                    null, java.util.Map.of()));
            dev.otectus.mcacrime.engine.CrimeState.setHeat(player, 10L);
            player.setItemInHand(hand, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.PAPER));
            dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(player, deskPosition);
            var offer = data.openServiceContractFor(player.getUUID());
            require(offer != null && !offer.active(), "desk did not offer service");
            dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(player, deskPosition);
            require(data.openServiceContractFor(player.getUUID()).active(), "service not accepted");
            var bars = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_BARS, 7);
            player.setItemInHand(hand, bars);
            dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(player, deskPosition);
            require(bars.getCount() == 7 && data.recordById(id).orElseThrow().actionable(), "short delivery accepted");
            bars.grow(9);
            dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(player, deskPosition);
            require(bars.getCount() == 8 && !data.recordById(id).orElseThrow().actionable(), "service settlement failed");
            dev.otectus.mcacrime.civic.PrisonServiceDesk.interact(player, deskPosition);
            require(bars.getCount() == 8 && data.openServiceContractFor(player.getUUID()) == null, "duplicate hand-in");
        } finally {
            player.setItemInHand(hand, previous);
            store.put(original);
        }
    }

    private void prisonChecks() throws Exception {
        var integrated = mc.getSingleplayerServer();
        require(integrated != null, "prison scenario requires an integrated server");
        if (stage == 0) {
            if (net.minecraftforge.fml.ModList.get().isLoaded("mcaquests")) {
                require(dev.otectus.mcacrime.compat.McaQuestsBridge.get().available(), "MCA: Quests adapter missing");
                var resolve = Class.forName("dev.otectus.mcaquests.quest.situation.QuestDefinitions")
                        .getMethod("resolve", net.minecraft.resources.ResourceLocation.class);
                for (String name : java.util.List.of("build", "repair", "escort", "recover", "service")) {
                    var id = dev.otectus.mcacrime.McaCrime.id("prison_" + name);
                    require(((java.util.Optional<?>) resolve.invoke(null, id)).isPresent(), "missing quest " + id);
                }
            }
            if (dev.otectus.mcacrime.client.compat.ConversationsClientBridge.isConversationsLoaded()) {
                String api = "dev.otectus.mcaconversations.api.v1.";
                Class<?> registry = Class.forName(api + "spi.SocialExtensionRegistry");
                var extensions = (java.util.Collection<?>) registry.getMethod("cinematicGuiExtensions")
                        .invoke(registry.getMethod("instance").invoke(null));
                var spi = Class.forName(api + "spi.CinematicGuiExtensionSpi");
                var context = Class.forName(api + "model.CinematicExtensionContext");
                var constructor = context.getConstructor(java.util.UUID.class, net.minecraft.network.chat.Component.class,
                        String.class, String.class, java.util.Set.class, boolean.class, boolean.class);
                var key = dev.otectus.mcacrime.McaCrime.id("justice");
                boolean found = false;
                for (Object ext : extensions) {
                    if (!key.equals(spi.getMethod("id").invoke(ext))) continue;
                    found = true;
                    for (boolean group : new boolean[]{false, true}) {
                        var session = constructor.newInstance(java.util.UUID.randomUUID(), net.minecraft.network.chat.Component.empty(),
                                "default", "", java.util.Set.of(), true, group);
                        var buttons = (java.util.List<?>) spi.getMethod("headerActions", context).invoke(ext, session);
                        require(buttons.size() == (group ? 0 : 1), "unexpected Conversations header actions");
                        if (!group) require(key.equals(buttons.get(0).getClass().getMethod("id").invoke(buttons.get(0))),
                                "wrong justice action ID");
                    }
                }
                require(found, "missing Conversations extension");
            }
            var pos = mc.player.blockPosition().east().north(3);
            deskPosition = mc.player.blockPosition().south(2);
            integrated.submit(() -> {
                var level = integrated.overworld();
                var stone = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                for (int x = -2; x <= 8; x++) for (int z = -2; z <= 8; z++) {
                    level.setBlock(pos.offset(x, -1, z), stone, 2);
                    if (x < 0 || z < 0 || x > 6 || z > 6) continue;
                    for (int y = 0; y < 4; y++) {
                        if (y == 3 || x == 0 || x == 6 || z == 0 || z == 6)
                            level.setBlock(pos.offset(x, y, z), stone, 2);
                    }
                }
                var door = net.minecraft.world.level.block.Blocks.IRON_DOOR.defaultBlockState();
                level.setBlock(pos.offset(3, 0, 6), door, 2);
                level.setBlock(pos.offset(3, 1, 6), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                        net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 2);
                var bed = net.minecraft.world.level.block.Blocks.RED_BED.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.BedBlock.FACING, net.minecraft.core.Direction.SOUTH);
                level.setBlock(pos.offset(4, 0, 2), bed, 2);
                level.setBlock(pos.offset(4, 0, 3), bed.setValue(net.minecraft.world.level.block.BedBlock.PART,
                        net.minecraft.world.level.block.state.properties.BedPart.HEAD), 2);
                var player = integrated.getPlayerList().getPlayers().get(0);
                var store = dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                        .store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
                secondCorner = pos.offset(6, 0, 6);
                markPrison(player, pos.above(3));
                markPrison(player, secondCorner);
                require(store.jails().isEmpty(), "selection registered before confirmation");
                level.setBlock(deskPosition, dev.otectus.mcacrime.block.CrimeBlocks.WARDENS_DESK.get().defaultBlockState(), 3);
            }).get();
        } else if (stage == 1) {
            if (prisonId == null) {
                integrated.submit(() -> {
                    var player = integrated.getPlayerList().getPlayers().get(0);
                    boolean quests = dev.otectus.mcacrime.compat.McaQuestsBridge.get().available();
                    var build = quests ? PrisonQuestChecks.seed(player, "build") : null;
                    var service = quests ? PrisonQuestChecks.seed(player, "service") : null;
                    markPrison(player, secondCorner);
                    if (quests) require(build.getAsInt() == 1 && service.getAsInt() == 0, "wrong construction credit");
                    var store = dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                            .store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
                    require(store.jails().size() == 1, "confirmed selection did not register one prison");
                    prisonId = store.jails().get(0).id();
                    checkDeskService(player);
                    TransferChecks.run(player, prisonId);
                    MealChecks.run(player, prisonId, deskPosition);
                    if (quests) require(service.getAsInt() == 1 && build.getAsInt() == 1, "wrong delivery credit");
                }).get();
                require(integrated.submit(() -> integrated.overworld().getPoiManager().getType(deskPosition)
                        .map(type -> type.unwrapKey().orElseThrow().location().toString().equals("mcacrime:wardens_desk"))
                        .orElse(false)).get(), "desk POI missing");
                // Let the client acknowledge the release teleport before sending a block-use packet.
                entered = ticks;
                return;
            }
            mc.gameMode.useItemOn(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND,
                    new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(deskPosition),
                            net.minecraft.core.Direction.UP, deskPosition, false));
        } else if (stage <= 31) {
            if (stage == 5) integrated.submit(() -> TransferChecks.verifyCorpse(integrated.overworld())).get();
            if (stage == 5 || stage == 7) {
                boolean disabled = integrated.submit(() -> dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                        .store(dev.otectus.mcacrime.facility.PermanentJailStore.class).jail(prisonId).slot(0).disabled()).get();
                require(disabled == (stage == 5), "cell admission change failed");
            }
            if (stage == 14 || stage == 16) {
                boolean visits = integrated.submit(() -> dev.otectus.mcacrime.facility.PrisonRecords.of(integrated)
                        .rules(prisonId).visits()).get();
                require(visits == (stage == 16), "local visit toggle failed");
            }
            String[] buttons = {"cells", "disable", "confirm", "enable", "confirm", "overview",
                    "staff", "prisoners", "history", "rules", "visits", "confirm", "visits", "confirm", "overview",
                    "retire", "confirm", "retired", "restore", "confirm", "current", "rescan",
                    "confirm", "retire", "confirm", "retired", "delete", "cancel", "delete", "confirm"};
            prisonButton(buttons[stage - 2]);
        } else {
            require(integrated.submit(() -> dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                    .store(dev.otectus.mcacrime.facility.PermanentJailStore.class)
                    .jail(prisonId) == null && integrated.overworld().getBlockState(deskPosition)
                    .is(dev.otectus.mcacrime.block.CrimeBlocks.WARDENS_DESK.get())).get(), "deletion failed");
            integrated.submit(() -> {
                var player = integrated.getPlayerList().getPlayers().get(0);
                var store = dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                        .store(dev.otectus.mcacrime.facility.PermanentJailStore.class);
                if (stage == 32) {
                    require(store.removedSite(prisonId).orElseThrow().excluded(), "missing exclusion");
                    markPrison(player, secondCorner.offset(-6, 3, -6));
                    markPrison(player, secondCorner);
                    require(store.removedSite(prisonId).orElseThrow().excluded()
                            && store.jails().isEmpty(), "preview changed exclusion");
                } else {
                    markPrison(player, secondCorner);
                    require(!store.removedSite(prisonId).orElseThrow().excluded()
                            && store.jails().size() == 1 && store.jail(prisonId) == null,
                            "explicit re-registration did not replace excluded identity");
                    TransferChecks.residentVisit(player, store.jails().get(0));
                    TransferChecks.offlineBailRefund(player, store.jails().get(0));
                    TransferChecks.foreignDoor(player, store.jails().get(0));
                }
            }).get();
            if (stage == 32) { next(); return; }
            pass("desk re-registration preserved the exclusion through preview and committed a fresh ID");
            pass("two-corner desk selection, service delivery and replay, NPC transfer commit, jailed player meal, desk POI, right click, cell disable and enable, staff, prisoners, history, visit rules, retirement, restoration, rescan, delete cancellation and confirmation");
            finish();
            return;
        }
        next();
    }

    private void prisonButton(String action) {
        require(mc.screen instanceof dev.otectus.mcacrime.client.screen.PrisonScreen, "lost prison screen");
        var label = dev.otectus.mcacrime.client.screen.PrisonScreen.label(action);
        var button = mc.screen.children().stream().filter(net.minecraft.client.gui.components.AbstractButton.class::isInstance)
                .map(net.minecraft.client.gui.components.AbstractButton.class::cast)
                .filter(b -> b.active && b.getMessage().equals(label)).findFirst().orElseThrow(
                        () -> new AssertionError("missing enabled action " + action));
        net.minecraft.client.Screenshot.grab(output.toFile(), "prison-" + stage + ".png", mc.getMainRenderTarget(), m -> {});
        button.onPress();
    }

    private void orchardChecks() throws Exception {
        var integrated = mc.getSingleplayerServer();
        var playerId = mc.player.getUUID();
        if (stage == 0) {
            var dest = integrated.getWorldPath(net.minecraft.world.level.storage.LevelResource.DATAPACK_DIR)
                    .resolve("orchard-vandalism");
            Path source = output.resolve("orchard-pack");
            try (var files = Files.walk(source)) {
                for (var path : files.toList()) Files.copy(path, dest.resolve(source.relativize(path)));
            }
            integrated.submit(() -> { integrated.getPackRepository().reload(); }).get();
            command("datapack enable \"file/orchard-vandalism\"");
            next();
            return;
        }
        if (stage == 1) {
            if (!dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.rules().contains("example:orchard_vandalism")) {
                require(ticks - entered < 500, "orchard pack failed to load");
                return;
            }
            command("setblock ~-2 ~ ~ minecraft:red_bed[part=head]");
            command("summon mca:male_villager ~ ~ ~3 {NoAI:1b,PersistenceRequired:1b}");
            next();
            return;
        }
        if (stage == 2) {
            integrated.submit(() -> {
                var actor = integrated.getPlayerList().getPlayer(playerId);
                var level = actor.serverLevel();
                var bed = actor.blockPosition().west(2);
                var home = level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.POINT_OF_INTEREST_TYPE)
                        .getHolderOrThrow(net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME);
                var poi = level.getPoiManager();
                if (poi.getType(bed).isEmpty()) poi.add(bed, home);
                poi.take(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME),
                        (type, pos) -> pos.equals(bed), bed, 2);
            }).get();
            next();
            return;
        }
        if (stage == 3) {
            integrated.submit(() -> {
                var actor = integrated.getPlayerList().getPlayer(playerId);
                var level = actor.serverLevel();
                var pos = actor.blockPosition().east(2);
                require(level.isVillage(pos), "missing occupied village POI");
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState());
                require(actor.gameMode.destroyBlock(pos), "server rejected leaf break");
                require(level.isEmptyBlock(pos), "leaf remained after break");
                actor.gameMode.destroyBlock(pos); // Vanilla may return true for air. Assert ledger counts below.
                var event = net.minecraft.resources.ResourceLocation.tryParse("example:orchard_festival");
                var id = java.util.UUID.randomUUID();
                require(dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.submit(actor, event.toString(), id),
                        "external trigger rejected");
                require(!dev.otectus.mcacrime.crime.type.CrimeTypeRegistry.submit(actor, event.toString(), id),
                        "external trigger replayed");
            }).get();
            next();
            return;
        }
        if (stage == 4) {
            integrated.submit(() -> {
                var actor = integrated.getPlayerList().getPlayer(playerId);
                var level = actor.serverLevel();
                var pos = actor.blockPosition().east(2);
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
                require(actor.gameMode.destroyBlock(pos), "stone negative control failed");
            }).get();
            next();
            return;
        }
        var rows = integrated.submit(() -> dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated)
                .actionableFor(playerId)).get();
        var orchard = rows.stream().filter(r -> r.type().toString().equals("example:orchard_vandalism")).toList();
        require(orchard.size() == 1 && rows.size() == 2, "expected one orchard and one festival case, got " + rows);
        var row = orchard.get(0);
        require(row.witnessed() && row.karmaDelta() == -12 && row.heatGenerated() == 18,
                "unexpected orchard evidence or costs " + row);
        integrated.submit(() -> {
            var rules = integrated.getGameRules();
            var active = rules.getRule(dev.otectus.mcacrime.config.CrimeGameRules.USE_WORLD_RULES);
            var heat = rules.getRule(dev.otectus.mcacrime.config.CrimeGameRules.CAPITAL_HEAT);
            var data = dev.otectus.mcacrime.state.world.CrimeWorldData.get(integrated);
            var band = dev.otectus.mcacrime.crime.Band.GREY;
            var settings = dev.otectus.mcacrime.economy.SettlementPolicy.Settings.fromConfig();
            var now = integrated.overworld().getGameTime();
            var ids = java.util.List.of(row.id());
            boolean previous = active.get();
            int oldHeat = heat.get();
            try {
                active.set(true, integrated);
                heat.set(1, integrated);
                require(dev.otectus.mcacrime.economy.SettlementPolicy.quoteExact(data, playerId, 18L, band,
                        ids, now, settings).reject().isEmpty(), "inactive Heat threshold blocked orchard fine");
                heat.set(0, integrated);
                var policy = dev.otectus.mcacrime.ledger.CapitalPolicy.current();
                require(policy.valid() && policy.settings().heat() && policy.settings().threshold() == 18,
                        "unexpected effective COMMON law " + policy);
                var mandatory = dev.otectus.mcacrime.economy.SettlementQuote.RejectReason.MANDATORY_CUSTODY;
                require(dev.otectus.mcacrime.economy.SettlementPolicy.quoteExact(data, playerId, 18L, band,
                        ids, now, settings).reject().orElse(null) == mandatory, "exact Heat fine bypass");
                require(dev.otectus.mcacrime.economy.SettlementPolicy.quote(data, playerId, 18L, band,
                        java.util.List.of(), true, now, settings).reject().orElse(null) == mandatory, "whole Heat fine bypass");
            } finally {
                heat.set(oldHeat, integrated);
                active.set(previous, integrated);
            }
        }).get();
        pass("Heat activation protected exact and whole-record settlement at threshold");
        pass("real witnessed orchard break produced one case, -12 Karma and +18 Heat");
        pass("stone and repeated external UUID produced no additional cases");
        finish();
    }

    private void lawChecks() throws Exception {
        switch (stage) {
            case 0 -> {
                escortTrail.append(String.format(java.util.Locale.ROOT, "start %.1f", mc.player.getX()));
                command("time set day");
                if (permanentJail) {
                    int x = jailOffset, x4 = jailOffset + 4, x2 = jailOffset + 2;
                    command("fill ~" + x + " ~-1 ~-2 ~" + x4 + " ~3 ~2 mcacrime:reinforced_stone hollow");
                    command("setblock ~" + x2 + " ~ ~ mcacrime:bunk[facing=south,part=foot]");
                    command("setblock ~" + x2 + " ~ ~1 mcacrime:bunk[facing=south,part=head]");
                    command("setblock ~" + x + " ~ ~ mcacrime:cell_door[facing=east,half=lower,hinge=left,open=true]");
                    command("setblock ~" + x + " ~1 ~ mcacrime:cell_door[facing=east,half=upper,hinge=left,open=true]");
                    command("crime facility register ~" + x + " ~ ~-2 ~" + x4 + " ~3 ~2 qajail");
                } else {
                    command("crime assignjail ~" + jailOffset + " ~ ~ 6");
                }
                command("crime set karma @s -1234");
                command("crime set heat @s 100");
                command("summon mca:male_villager ~12 ~ ~ {PersistenceRequired:1b,VillagerData:{profession:\"mca:guard\",level:1,type:\"minecraft:plains\"}}");
                next();
            }
            case 1 -> {
                if (!dev.otectus.mcacrime.client.ClientChallengeData.active()) {
                    require(ticks - entered < 400, "guard did not walk over and confront the wanted player");
                    return;
                }
                pass("live guard walked from twelve blocks away and opened a synchronized confrontation");
                dev.otectus.mcacrime.client.ClientChallengeData.menuDisplayed();
                answer(dev.otectus.mcacrime.enforcement.ChallengeResponse.ASK_CHARGES, false);
                next();
            }
            case 2 -> {
                require(dev.otectus.mcacrime.client.ClientChallengeData.active(), "asking for charges closed the confrontation");
                pass("asking for charges retained the live confrontation");
                answer(dev.otectus.mcacrime.enforcement.ChallengeResponse.SURRENDER, true);
                next();
            }
            case 3 -> {
                require(dev.otectus.mcacrime.client.ClientChallengeData.active() && ClientSelfData.jailRemainingTicks() == 0,
                        "forged encounter identity affected custody");
                pass("forged surrender packet could not change the active encounter");
                answer(dev.otectus.mcacrime.enforcement.ChallengeResponse.SURRENDER, false);
                next();
            }
            case 4 -> {
                if ((ticks - entered) % 20 == 0) {
                    escortTrail.append(String.format(java.util.Locale.ROOT, " | t%d %.1f", ticks - entered, mc.player.getX()));
                }
                if (ClientSelfData.jailRemainingTicks() == 0) {
                    require(ticks - entered < 400 + 40 * jailOffset, "valid surrender did not lead to imprisonment");
                    return;
                }
                pass("valid client surrender produced guard custody and a synchronized sentence"
                        + (jailOffset > 0 ? " after a " + jailOffset + "-block escort (" + (ticks - entered) + " client ticks, "
                        + String.format(java.util.Locale.ROOT, "%.1f", mc.player.getX()) + " x; " + escortTrail + ")" : "")
                        + (permanentJail ? " into a registered permanent cell" : ""));
                Screenshot.grab(output.toFile(), "guard-custody.png", mc.getMainRenderTarget(), message -> {});
                command("crime release @s");
                command("kill @e[type=mca:male_villager]");
                command("crime set karma @s 0");
                command("crime set heat @s 0");
                // NBT on summon skips MCA age initialization; freeze it after a normal spawn.
                command("summon mca:male_villager ~2 ~ ~");
                command("data merge entity @e[type=mca:male_villager,sort=nearest,limit=1] {NoAI:1b,PersistenceRequired:1b,CustomName:'{\"text\":\"Crime QA target\"}'}");
                next();
            }
            case 5 -> { command("crime job assign thief"); next(); }
            case 6 -> {
                require(dev.otectus.mcacrime.compat.McaCompat.getProfessionId(target()).map(Object::toString)
                        .orElse("").equals("mcacrime:thief"), "thief command did not synchronize its native profession");
                pass("operator thief recruitment synchronized the native MCA profession");
                command("crime job clear");
                next();
            }
            case 7 -> {
                require(!dev.otectus.mcacrime.compat.McaCompat.getProfessionId(target()).map(Object::toString)
                        .orElse("").equals("mcacrime:thief"), "retired thief kept its native profession");
                pass("thief retirement cleared the native MCA profession");
                command("crime set karma @s -2345");
                command("crime set heat @s 37");
                next();
            }
            case 8 -> { finish(); }
            default -> throw new AssertionError("Unknown law stage " + stage);
        }
    }

    private void answer(dev.otectus.mcacrime.enforcement.ChallengeResponse response, boolean forged) {
        var current = dev.otectus.mcacrime.client.ClientChallengeData.current();
        require(current != null, "no challenge to answer");
        var packet = new dev.otectus.mcacrime.network.GuardChallengeResponseC2SPacket(
                forged ? java.util.UUID.randomUUID() : current.encounterId(), response, current.revision());
        dev.otectus.mcacrime.network.CrimeNetwork.CHANNEL.sendToServer(packet);
    }

    private net.minecraft.world.entity.LivingEntity target() {
        for (var entity : mc.level.entitiesForRendering()) {
            if (entity instanceof net.minecraft.world.entity.LivingEntity living && living.isAlive()
                    && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())
                            .toString().equals("mca:male_villager") && entity.distanceToSqr(mc.player) < 16) return living;
        }
        throw new AssertionError("summoned target is missing from the client world");
    }

    private void command(String command) {
        mc.player.connection.sendCommand(command);
        freezeFixture(command);
    }

    // Townstead can clear NoAI while coordinating a villager. Pin fixture movement through a
    // vanilla server attribute too; active guards are deliberately never frozen.
    private void freezeFixture(String command) {
        if (!command.contains("NoAI:1b")) return;
        String type = command.contains("mca:female_villager") ? "mca:female_villager" : "mca:male_villager";
        mc.player.connection.sendCommand("attribute @e[type=" + type + ",sort=nearest,limit=1] minecraft:generic.movement_speed base set 0");
        mc.player.connection.sendCommand("attribute @e[type=" + type + ",sort=nearest,limit=1] minecraft:generic.knockback_resistance base set 1");
    }
    private int emeralds() {
        return mc.player.getInventory().items.stream().filter(s -> s.is(Items.EMERALD)).mapToInt(s -> s.getCount()).sum();
    }
    private void pass(String result) { results.add("PASS " + result); }
    /** An observation that is neither a pass nor a failure of this mod, recorded as such. */
    private void note(String result) { results.add("NOTE " + result); }
    private void next() { stage++; entered = ticks; }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    /** For the scenario checks, which finish from inside a lambda that cannot throw. */
    private void finishQuietly() {
        try { finish(); } catch (Exception failure) { throw new RuntimeException(failure); }
    }
    private void finish() throws Exception {
        Files.writeString(output.resolve("PASS.txt"), String.join("\n", results) + "\n");
        finished = true;
        mc.stop();
    }
}
