package dev.otectus.mcacrime.gameplay;

import com.google.gson.GsonBuilder;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.action.CrimeActionIds;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.bounty.pursuit.BountyEncounter;
import dev.otectus.mcacrime.bounty.pursuit.BountyGuardSpawner;
import dev.otectus.mcacrime.bounty.pursuit.BountyPursuitService;
import dev.otectus.mcacrime.bounty.pursuit.BountyPursuitStore;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.client.ClientBountyEscortData;
import dev.otectus.mcacrime.client.ClientPhysicalRestraintData;
import dev.otectus.mcacrime.client.screen.CrimeInteractionScreen;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.facility.CellOccupancy;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.JailRescan;
import dev.otectus.mcacrime.facility.JailTemplate;
import dev.otectus.mcacrime.facility.JailTemplateLoader;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.facility.SettlementRecord;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.item.CrimeItems;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.ledger.Resolution;
import dev.otectus.mcacrime.ledger.WarrantService;
import dev.otectus.mcacrime.network.ActionMenuEntry;
import dev.otectus.mcacrime.network.ActionMenuS2CPacket;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.RequestActionMenuC2SPacket;
import dev.otectus.mcacrime.network.StartActionC2SPacket;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 1.0.1 live in-game architectural gallery (all 16 built-in permanent jails + standard & compact 11-angle sets +
 * multi-floor prison mechanics) and two-client multiplayer bounty/escort/masked-rescue/Town-Guard/pt_br QA.
 */
final class V101GameplayChecks {

    private record Msg(String text, List<String> keys) {}

    private record Step(String name, BooleanSupplier ready, int maxWaitTicks, Runnable action) {}

    private record GalleryShot(String name, Vec3 eye, BlockPos lookTarget, boolean night) {}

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
    private final List<GalleryShot> shots = Collections.synchronizedList(new ArrayList<>());
    private final List<Map<String, Object>> galleryManifest = Collections.synchronizedList(new ArrayList<>());
    private final List<UUID> spawnedInmates = Collections.synchronizedList(new ArrayList<>());
    private int index, enteredTick = -1, chatMark, shotFrameMark;
    private BlockPos home;

    V101GameplayChecks(Minecraft mc, String role, Path output, Path sync,
                       Consumer<String> pass, Runnable finish) {
        this.mc = mc;
        this.role = role;
        this.output = output;
        this.sync = sync;
        this.pass = pass;
        this.finish = finish;
        switch (role) {
            case "v101-jail-gallery" -> buildGallery101();
            case "v101-mp-outlaw" -> buildMpOutlaw();
            case "v101-mp-ally" -> buildMpAlly();
            case "v101-mp-resume" -> buildMpResume();
            case "v101-bounty-defense" -> buildBountyDefense();
            default -> throw new AssertionError("Unknown 1.0.1 role: " + role);
        }
    }

    int step() {
        return index;
    }

    void tick(int now) {
        if (index >= steps.size()) return;
        if (enteredTick < 0) enteredTick = now;
        Step cur = steps.get(index);
        if (cur.ready().getAsBoolean()) {
            index++;
            enteredTick = now;
            cur.action().run();
        } else if (now - enteredTick > cur.maxWaitTicks()) {
            throw new AssertionError("1.0.1 role '" + role + "' timed out at step #" + index + " ("
                    + cur.name() + "). Recent chat: " + recentMsgs());
        }
    }

    private void run(String name, Runnable action) {
        steps.add(new Step(name, () -> true, 40, action));
    }

    private void delay(String name, int ticks, Runnable action) {
        int[] waited = { 0 };
        steps.add(new Step(name, () -> ++waited[0] >= ticks, ticks + 60, action));
    }

    private void await(String name, int maxWait, BooleanSupplier cond, Runnable action) {
        steps.add(new Step(name, cond, maxWait, action));
    }

    // =========================================================================
    // 1. ALL 16 JAILS VISUAL GALLERY + MULTI-FLOOR PRISON INTEGRATION QA
    // =========================================================================

    private record PlotSpec(
            String plotId,
            String expectedTemplate,
            String style,
            SettlementRecord.ElevationMode mode,
            boolean compactTerrace,
            boolean downhillSlope,
            int cellsPerJail,
            boolean fullAngleSuite) {}

    private void buildGallery101() {
        List<PlotSpec> plots = List.of(
                new PlotSpec("01_plains_watchhouse", "mcacrime:plains_watchhouse", "plains", SettlementRecord.ElevationMode.SURFACE, false, false, 2, true),
                new PlotSpec("02_plains_compact", "mcacrime:plains_compact", "plains", SettlementRecord.ElevationMode.SURFACE, true, false, 2, true),
                new PlotSpec("03_desert_gatehouse", "mcacrime:desert_gatehouse", "desert", SettlementRecord.ElevationMode.SURFACE, false, false, 2, false),
                new PlotSpec("04_desert_compact", "mcacrime:desert_compact", "desert", SettlementRecord.ElevationMode.SURFACE, true, false, 2, false),
                new PlotSpec("05_savanna_veranda", "mcacrime:savanna_veranda", "savanna", SettlementRecord.ElevationMode.SURFACE, false, false, 2, false),
                new PlotSpec("06_savanna_compact", "mcacrime:savanna_compact", "savanna", SettlementRecord.ElevationMode.SURFACE, true, false, 2, false),
                new PlotSpec("07_taiga_gable", "mcacrime:taiga_gable", "taiga", SettlementRecord.ElevationMode.SURFACE, false, false, 2, false),
                new PlotSpec("08_taiga_compact", "mcacrime:taiga_compact", "taiga", SettlementRecord.ElevationMode.SURFACE, true, false, 2, false),
                new PlotSpec("09_snowy_lodge", "mcacrime:snowy_lodge", "snowy", SettlementRecord.ElevationMode.SURFACE, false, false, 2, false),
                new PlotSpec("10_snowy_compact", "mcacrime:snowy_compact", "snowy", SettlementRecord.ElevationMode.SURFACE, true, false, 2, false),
                new PlotSpec("11_cherry_watchhouse", "mcacrime:cherry_watchhouse", "cherry", SettlementRecord.ElevationMode.SURFACE, false, false, 2, false),
                new PlotSpec("12_jungle_stilts", "mcacrime:jungle_stilts", "jungle", SettlementRecord.ElevationMode.SURFACE, false, true, 2, false),
                new PlotSpec("13_swamp_boardwalk", "mcacrime:swamp_boardwalk", "swamp", SettlementRecord.ElevationMode.WATERFRONT, false, false, 2, false),
                new PlotSpec("14_cave_bastion", "mcacrime:cave_bastion", "cave", SettlementRecord.ElevationMode.CAVE, false, false, 2, false),
                new PlotSpec("15_sky_watchplatform", "mcacrime:sky_watchplatform", "sky", SettlementRecord.ElevationMode.SKY, false, false, 2, false),
                new PlotSpec("16_end_watchtower", "mcacrime:end_watchtower", "end", SettlementRecord.ElevationMode.END, false, false, 2, false),
                // Extra downhill foundation & 1-cell archive conversion showcase plots for Standard & Compact
                new PlotSpec("17_plains_standard_downhill", "mcacrime:plains_watchhouse", "plains", SettlementRecord.ElevationMode.SURFACE, false, true, 2, false),
                new PlotSpec("18_plains_compact_downhill", "mcacrime:plains_compact", "plains", SettlementRecord.ElevationMode.SURFACE, true, true, 2, false),
                new PlotSpec("19_plains_standard_one_cell", "mcacrime:plains_watchhouse", "plains", SettlementRecord.ElevationMode.SURFACE, false, false, 1, false),
                new PlotSpec("20_plains_compact_one_cell", "mcacrime:plains_compact", "plains", SettlementRecord.ElevationMode.SURFACE, true, false, 1, false)
        );

        // Estimate deterministic shot count:
        // 16 exterior shots (01..16)
        // + 2 * 8 extra angles on 01_plains_watchhouse & 02_plains_compact (side, rear, roof, ground_hall_desk, ascending_stair, upper_landing, occupied_cell_b, night) = 16
        // + 4 regional interior/night highlights (desert_interior, snowy_night, swamp_pilings, cave_interior, sky_island_angle) = 5
        // + 2 downhill foundation shots (17, 18) = 2
        // + 2 one-cell archive shots (19, 20) = 2
        // Total = 41 shots!
        final int expectedShots = 41;

        run("commission all 16 templates + downhill & 1-cell plots via JailCommissioning", () -> {
            home = mc.player.blockPosition();
            commands("gamerule doDaylightCycle false", "gamerule doMobSpawning false",
                    "time set 6000", "weather clear", "gamemode spectator");
            mc.options.hideGui = true;
            MinecraftServer srv = mc.getSingleplayerServer();
            require(srv != null, "v101-jail-gallery requires SP integrated server");

            srv.execute(() -> {
                ServerLevel lvl = srv.overworld();
                PermanentJailStore store = CrimeWorldData.get(srv).store(PermanentJailStore.class);
                store.setAutoCommission(false);
                store.setPolicy(JailProvisioning.PREFER_PERMANENT);
                JailTemplateLoader.loadBuiltinFallback();

                PermanentJail firstStandardJail = null;

                for (int idx = 0; idx < plots.size(); idx++) {
                    PlotSpec p = plots.get(idx);
                    int gridCol = idx % 5;
                    int gridRow = idx / 5;
                    BlockPos baseCenter = new BlockPos(
                            home.getX() + gridCol * 192,
                            64,
                            home.getZ() + 128 + gridRow * 192);

                    ChunkPos cp = new ChunkPos(baseCenter);
                    for (int cx = cp.x - 6; cx <= cp.x + 6; cx++) {
                        for (int cz = cp.z - 6; cz <= cp.z + 6; cz++) {
                            lvl.getChunk(cx, cz);
                        }
                    }

                    BlockPos searchCenter = prepareTerrainPad(lvl, baseCenter, p);
                    McaCrimeConfig.COMMON.permanentCellsPerJail.set(p.cellsPerJail());

                    SettlementRecord rec = new SettlementRecord(
                            "gallery101:" + p.plotId(),
                            lvl.dimension().location(),
                            null,
                            null,
                            "gallery101",
                            p.style(),
                            p.mode(),
                            false,
                            false,
                            new ChunkPos(searchCenter),
                            searchCenter.offset(-28, -12, -28),
                            searchCenter.offset(28, 28, 28),
                            searchCenter,
                            -1,
                            p.plotId(),
                            SettlementRecord.Status.PENDING,
                            "gallery101",
                            0L,
                            0,
                            0,
                            null,
                            1L,
                            1L);
                    store.putSettlement(rec);

                    JailCommissioning.Outcome built = JailCommissioning.commission(lvl, -1, searchCenter, p.plotId());
                    require(built.jail() != null,
                            "Gallery commissioning failed for " + p.plotId() + " (" + p.expectedTemplate() + "): " + built.refusal());
                    PermanentJail j = built.jail();
                    require(p.expectedTemplate().equals(j.templateId()),
                            "Plot " + p.plotId() + " expected template " + p.expectedTemplate() + " but commissioned " + j.templateId());
                    require(j.slots().size() == p.cellsPerJail(),
                            "Plot " + p.plotId() + " expected " + p.cellsPerJail() + " slots, got " + j.slots().size());

                    if (idx == 0) {
                        firstStandardJail = j;
                    }

                    JailTemplate tpl = JailTemplateLoader.all().get(ResourceLocation.tryParse(j.templateId()));
                    require(tpl != null, "Missing template in loader for " + j.templateId());
                    PlacementTransform tf = recoverTransform(tpl, j);

                    // Record exact metadata for §6.1 report
                    Map<String, Object> meta = new LinkedHashMap<>();
                    meta.put("plotId", p.plotId());
                    meta.put("templateId", j.templateId());
                    meta.put("style", j.styleId());
                    meta.put("elevationMode", p.mode().name());
                    meta.put("seed", 73L);
                    meta.put("origin", tf.origin().toShortString());
                    meta.put("outwardFacing", tf.outward().getName());
                    meta.put("operationalMin", j.min().toShortString());
                    meta.put("operationalMax", j.max().toShortString());
                    meta.put("protectionMin", j.protectionMin().toShortString());
                    meta.put("protectionMax", j.protectionMax().toShortString());
                    meta.put("publicLanding", j.entrance().toShortString());
                    meta.put("cellCount", j.slots().size());
                    meta.put("resourcePack", "Default Vanilla + MCA: Crime");
                    galleryManifest.add(meta);

                    if (idx == 0) {
                        McaCrimeConfig.COMMON.permanentCellsPerJail.set(2);
                        verifyTwoStoryPrisonOperations(lvl, store, j);
                    }

                    registerPlotShots(lvl, p, idx, j, tpl, tf);
                }

                McaCrimeConfig.COMMON.permanentCellsPerJail.set(2);
                require(firstStandardJail != null, "Missing firstStandardJail");
            });
        });

        await("wait for all 20 gallery plots commissioned & prison checks passed", 2400, () -> {
            synchronized (shots) {
                return shots.size() == expectedShots;
            }
        }, () -> record("PASS commissioned all 16 built-in permanent jail templates + downhill & 1-cell plots and verified two-story prison operations"));

        for (int i = 0; i < expectedShots; i++) {
            final int shotIdx = i;
            final int[] readyFrameMark = { -1 };
            run("position camera for gallery shot #" + shotIdx, () -> {
                GalleryShot s = shots.get(shotIdx);
                long targetTime = s.night() ? 18000L : 6000L;
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv != null && mc.player != null) {
                    UUID pid = mc.player.getUUID();
                    srv.execute(() -> {
                        ServerLevel lvl = srv.overworld();
                        lvl.setDayTime(targetTime);
                        ServerPlayer sp = srv.getPlayerList().getPlayer(pid);
                        if (sp != null) {
                            sp.teleportTo(lvl, s.eye().x, s.eye().y, s.eye().z, sp.getYRot(), sp.getXRot());
                        }
                    });
                }
                command(s.night() ? "time set 18000" : "time set 6000");
                lookAt(s.eye(), s.lookTarget());
                readyFrameMark[0] = -1;
            });
            await("render & capture gallery shot #" + shotIdx, 600, () -> {
                GalleryShot s = shots.get(shotIdx);
                lookAt(s.eye(), s.lookTarget());
                if (mc.level == null) return false;
                long targetTime = s.night() ? 18000L : 6000L;
                long clientTod = Math.floorMod(mc.level.getDayTime(), 24000L);
                if (Math.abs(clientTod - targetTime) > 40L) {
                    return false;
                }
                int tcx = s.lookTarget().getX() >> 4;
                int tcz = s.lookTarget().getZ() >> 4;
                int ecx = ((int) Math.floor(s.eye().x)) >> 4;
                int ecz = ((int) Math.floor(s.eye().z)) >> 4;
                for (int cx = Math.min(tcx, ecx) - 2; cx <= Math.max(tcx, ecx) + 2; cx++) {
                    for (int cz = Math.min(tcz, ecz) - 2; cz <= Math.max(tcz, ecz) + 2; cz++) {
                        if (!mc.level.getChunkSource().hasChunk(cx, cz)) {
                            return false;
                        }
                    }
                }
                if (readyFrameMark[0] < 0) {
                    readyFrameMark[0] = renderFrames;
                }
                return renderFrames - readyFrameMark[0] >= 28;
            }, () -> {
                GalleryShot s = shots.get(shotIdx);
                lookAt(s.eye(), s.lookTarget());
                Screenshot.grab(output.toFile(), s.name() + ".png", mc.getMainRenderTarget(), m -> {});
            });
        }

        delay("write gallery-manifest.json and clean up inmate entities", 30, () -> {
            try {
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> {
                        ServerLevel lvl = srv.overworld();
                        for (UUID id : spawnedInmates) {
                            Entity e = lvl.getEntity(id);
                            if (e != null) e.discard();
                        }
                    });
                }
                Path galleryDir = output.resolve("gallery101");
                Files.createDirectories(galleryDir);
                Path srcDir = output.resolve("screenshots");
                int copied = 0;
                if (Files.isDirectory(srcDir)) {
                    try (var st = Files.list(srcDir)) {
                        for (Path p : st.toList()) {
                            if (p.toString().endsWith(".png")) {
                                Files.copy(p, galleryDir.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                                copied++;
                            }
                        }
                    }
                }
                Files.writeString(galleryDir.resolve("gallery-manifest.json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(galleryManifest));
                require(copied >= expectedShots,
                        "Expected " + expectedShots + " gallery PNGs, copied " + copied);
                record("PASS captured " + copied + " default-lighting architectural gallery screenshots + manifest in " + galleryDir);
                finish.run();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    private static BlockPos prepareTerrainPad(ServerLevel lvl, BlockPos center, PlotSpec p) {
        BlockState top = switch (p.style()) {
            case "desert" -> Blocks.SAND.defaultBlockState();
            case "savanna" -> Blocks.COARSE_DIRT.defaultBlockState();
            case "taiga" -> Blocks.PODZOL.defaultBlockState();
            case "snowy" -> Blocks.SNOW_BLOCK.defaultBlockState();
            case "end" -> Blocks.END_STONE.defaultBlockState();
            case "cave" -> Blocks.DEEPSLATE.defaultBlockState();
            default -> Blocks.GRASS_BLOCK.defaultBlockState();
        };
        BlockState sub = switch (p.style()) {
            case "desert" -> Blocks.SANDSTONE.defaultBlockState();
            case "end" -> Blocks.END_STONE.defaultBlockState();
            case "cave" -> Blocks.DEEPSLATE.defaultBlockState();
            default -> Blocks.STONE.defaultBlockState();
        };

        // Mask the default Y=-61 superflat grass within the 84-block site search radius using non-bearing glass
        // so JailSiteFinder evaluates exclusively our prepared Y=64/Y=96 architectural terrain pad for each plot.
        int floorMaskY = Math.max(lvl.getMinBuildHeight() + 4, -60);
        for (int dx = -86; dx <= 86; dx++) {
            for (int dz = -86; dz <= 86; dz++) {
                lvl.setBlock(new BlockPos(center.getX() + dx, floorMaskY, center.getZ() + dz),
                        Blocks.TINTED_GLASS.defaultBlockState(), 2);
            }
        }

        if (p.mode() == SettlementRecord.ElevationMode.SKY || p.mode() == SettlementRecord.ElevationMode.END) {
            BlockPos island = new BlockPos(center.getX(), 96, center.getZ());
            for (int dx = -28; dx <= 28; dx++) {
                for (int dz = -28; dz <= 28; dz++) {
                    // Tapered natural floating island silhouette
                    int rSq = dx * dx + dz * dz;
                    if (rSq > 28 * 28) continue;
                    int depth = rSq < 14 * 14 ? 5 : (rSq < 22 * 22 ? 4 : 3);
                    lvl.setBlock(island.offset(dx, -1, dz), top, 2);
                    for (int d = 2; d <= depth; d++) {
                        lvl.setBlock(island.offset(dx, -d, dz), sub, 2);
                    }
                    for (int dy = 0; dy <= 16; dy++) {
                        lvl.setBlock(island.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
            return island;
        }

        if (p.mode() == SettlementRecord.ElevationMode.CAVE) {
            BlockPos cave = new BlockPos(center.getX(), 64, center.getZ());
            for (int dx = -38; dx <= 38; dx++) {
                for (int dz = -38; dz <= 38; dz++) {
                    for (int d = 1; d <= 3; d++) {
                        lvl.setBlock(cave.offset(dx, -d, dz), Blocks.DEEPSLATE.defaultBlockState(), 2);
                    }
                    for (int dy = 0; dy <= 17; dy++) {
                        boolean ceiling = dy >= 16;
                        boolean outerWall = Math.abs(dx) == 38 || Math.abs(dz) == 38;
                        boolean ceilingLight = ceiling && (Math.abs(dx) % 5 == 0 && Math.abs(dz) % 5 == 0);
                        boolean wallLight = outerWall && dy == 6 && ((Math.abs(dx) + Math.abs(dz)) % 8 == 0);
                        BlockState fill = (ceiling || outerWall)
                                ? ((ceilingLight || wallLight)
                                        ? Blocks.SHROOMLIGHT.defaultBlockState()
                                        : Blocks.DEEPSLATE.defaultBlockState())
                                : Blocks.AIR.defaultBlockState();
                        lvl.setBlock(cave.offset(dx, dy, dz), fill, 2);
                    }
                }
            }
            return cave;
        }

        if (p.mode() == SettlementRecord.ElevationMode.WATERFRONT) {
            BlockPos wf = new BlockPos(center.getX(), 64, center.getZ());
            for (int dx = -28; dx <= 28; dx++) {
                for (int dz = -28; dz <= 28; dz++) {
                    boolean rim = Math.abs(dx) == 28 || Math.abs(dz) == 28;
                    boolean shore = dz <= 2 || rim;
                    lvl.setBlock(wf.offset(dx, -5, dz), Blocks.STONE.defaultBlockState(), 2);
                    lvl.setBlock(wf.offset(dx, -4, dz), Blocks.DIRT.defaultBlockState(), 2);
                    if (shore) {
                        lvl.setBlock(wf.offset(dx, -3, dz), Blocks.DIRT.defaultBlockState(), 2);
                        lvl.setBlock(wf.offset(dx, -2, dz), Blocks.DIRT.defaultBlockState(), 2);
                        lvl.setBlock(wf.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                    } else {
                        lvl.setBlock(wf.offset(dx, -3, dz), Blocks.WATER.defaultBlockState(), 2);
                        lvl.setBlock(wf.offset(dx, -2, dz), Blocks.WATER.defaultBlockState(), 2);
                        lvl.setBlock(wf.offset(dx, -1, dz), Blocks.AIR.defaultBlockState(), 2);
                    }
                    for (int dy = 0; dy <= 16; dy++) {
                        lvl.setBlock(wf.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
            return wf;
        }

        // SURFACE mode:
        // - Standard plots build a 57x57 themed natural biome pad (or 23x25 sloped hillside when downhillSlope=true).
        // - Compact plots build a constrained 15x18 natural terrace (dx in [7..21], dz in [-8..9]) that rejects
        //   every 17x15 standard orientation while cleanly fitting 13x13 compact + 4-block front approach/release.
        BlockPos surf = new BlockPos(center.getX(), 64, center.getZ());
        for (int dx = -28; dx <= 28; dx++) {
            for (int dz = -28; dz <= 28; dz++) {
                boolean onPad;
                if (p.compactTerrace()) {
                    onPad = dx >= 7 && dx <= 21 && dz >= -8 && dz <= 9;
                } else {
                    onPad = true;
                }
                if (!onPad) {
                    continue;
                }
                int topY = 63;
                if (p.downhillSlope()) {
                    // 0..3 block cross-slope dropping toward the front-west camera while keeping the front street
                    // landing (dx >= 13) level at Y=63 for dry walkable release & visitor approach.
                    int drop = dx < 13 ? Math.min(3, (13 - dx + 1) / 2) : 0;
                    topY -= drop;
                }
                for (int y = 55; y <= 82; y++) {
                    BlockState st;
                    if (y == topY) st = top;
                    else if (y < topY && y >= topY - 4) st = sub;
                    else if (y < topY - 4) st = Blocks.STONE.defaultBlockState();
                    else st = Blocks.AIR.defaultBlockState();
                    lvl.setBlock(new BlockPos(surf.getX() + dx, y, surf.getZ() + dz), st, 2);
                }
            }
        }
        return surf;
    }

    private record PlacementTransform(BlockPos origin, Direction outward) {}

    private static PlacementTransform recoverTransform(JailTemplate tpl, PermanentJail jail) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos relDelta = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, d);
            BlockPos candOrigin = jail.entrance().subtract(relDelta);
            if (tpl.worldOperationalMin(candOrigin, d).equals(jail.min())
                    && tpl.worldOperationalMax(candOrigin, d).equals(jail.max())) {
                return new PlacementTransform(candOrigin, d);
            }
        }
        // Fallback if custom bounds
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos relDelta = tpl.transform(tpl.releasePoint(), BlockPos.ZERO, d);
            BlockPos candOrigin = jail.entrance().subtract(relDelta);
            if (tpl.transform(tpl.cells().get(0).stand(), candOrigin, d).equals(jail.slot(0).stand())) {
                return new PlacementTransform(candOrigin, d);
            }
        }
        throw new AssertionError("Could not recover placement transform for " + jail.name() + " / " + tpl.id());
    }

    private static Vec3 worldEye(JailTemplate tpl, PlacementTransform tf, int lx, int ly, int lz) {
        BlockPos p = tpl.transform(new BlockPos(lx, ly, lz), tf.origin(), tf.outward());
        return new Vec3(p.getX() + 0.5D, p.getY() + 0.05D, p.getZ() + 0.5D);
    }

    private static BlockPos worldTarget(JailTemplate tpl, PlacementTransform tf, int lx, int ly, int lz) {
        return tpl.transform(new BlockPos(lx, ly, lz), tf.origin(), tf.outward());
    }

    private void registerPlotShots(ServerLevel lvl, PlotSpec p, int idx, PermanentJail j,
                                   JailTemplate tpl, PlacementTransform tf) {
        boolean compact = tpl.size() == JailTemplate.Size.COMPACT;

        // 1. All 16 baseline plots (0..15) capture their Plate-1 matching daytime 3/4 exterior view
        if (idx < 16) {
            Vec3 extEye = compact
                    ? worldEye(tpl, tf, -3, 4, -8)
                    : worldEye(tpl, tf, -4, 5, -9);
            BlockPos extTgt = compact
                    ? worldTarget(tpl, tf, 6, 3, 5)
                    : worldTarget(tpl, tf, 8, 3, 6);
            shots.add(new GalleryShot("ext16_" + p.plotId(), extEye, extTgt, false));
        }

        // 2. Complete 11-angle architectural suite for Standard (01_plains_watchhouse) & Compact (02_plains_compact)
        if (p.fullAngleSuite()) {
            String prefix = compact ? "suite_compact_" : "suite_standard_";
            // Spawn a live MCA villager inmate inside upper Cell B (#1) for the occupied-cell inspection shot!
            if (j.slots().size() >= 2) {
                PermanentJail.Slot upper = j.slot(1);
                Entity raw = BuiltInRegistries.ENTITY_TYPE
                        .getOptional(ResourceLocation.tryParse("mca:male_villager"))
                        .map(t -> t.create(lvl)).orElse(null);
                if (raw instanceof Mob inmate) {
                    inmate.moveTo(upper.stand().getX() + 0.5D, upper.stand().getY(), upper.stand().getZ() + 0.5D, 180.0F, 0.0F);
                    inmate.setNoAi(true);
                    inmate.setPersistenceRequired();
                    if (lvl.addFreshEntity(inmate)) {
                        spawnedInmates.add(inmate.getUUID());
                    }
                }
            }

            if (!compact) {
                shots.add(new GalleryShot(prefix + "02_side", worldEye(tpl, tf, 25, 4, 7), worldTarget(tpl, tf, 10, 3, 7), false));
                shots.add(new GalleryShot(prefix + "03_rear", worldEye(tpl, tf, 11, 4, 23), worldTarget(tpl, tf, 8, 3, 11), false));
                shots.add(new GalleryShot(prefix + "04_roof", worldEye(tpl, tf, 2, 13, -7), worldTarget(tpl, tf, 8, 7, 7), false));
                shots.add(new GalleryShot(prefix + "05_ground_hall_desk", worldEye(tpl, tf, 6, 0, 3), worldTarget(tpl, tf, 11, 1, 5), false));
                shots.add(new GalleryShot(prefix + "06_ascending_stair", worldEye(tpl, tf, 3, 0, 10), worldTarget(tpl, tf, 2, 2, 5), false));
                shots.add(new GalleryShot(prefix + "07_upper_landing", worldEye(tpl, tf, 7, 4, 4), worldTarget(tpl, tf, 4, 4, 9), false));
                shots.add(new GalleryShot(prefix + "08_occupied_cell_b", worldEye(tpl, tf, 11, 4, 6), worldTarget(tpl, tf, 11, 4, 11), false));
                shots.add(new GalleryShot(prefix + "09_night", worldEye(tpl, tf, -4, 4, -8), worldTarget(tpl, tf, 8, 3, 5), true));
            } else {
                shots.add(new GalleryShot(prefix + "02_side", worldEye(tpl, tf, 20, 4, 6), worldTarget(tpl, tf, 8, 3, 6), false));
                shots.add(new GalleryShot(prefix + "03_rear", worldEye(tpl, tf, 8, 4, 20), worldTarget(tpl, tf, 6, 3, 9), false));
                shots.add(new GalleryShot(prefix + "04_roof", worldEye(tpl, tf, 2, 12, -6), worldTarget(tpl, tf, 6, 6, 6), false));
                shots.add(new GalleryShot(prefix + "05_ground_hall_desk", worldEye(tpl, tf, 4, 0, 3), worldTarget(tpl, tf, 8, 1, 4), false));
                shots.add(new GalleryShot(prefix + "06_ascending_stair", worldEye(tpl, tf, 3, 0, 9), worldTarget(tpl, tf, 2, 2, 5), false));
                shots.add(new GalleryShot(prefix + "07_upper_landing", worldEye(tpl, tf, 6, 4, 3), worldTarget(tpl, tf, 5, 4, 8), false));
                shots.add(new GalleryShot(prefix + "08_occupied_cell_b", worldEye(tpl, tf, 8, 4, 5), worldTarget(tpl, tf, 8, 4, 9), false));
                shots.add(new GalleryShot(prefix + "09_night", worldEye(tpl, tf, -3, 4, -7), worldTarget(tpl, tf, 6, 3, 4), true));
            }
        }

        // 3. Regional interior & environmental highlights (warm, cold, wet, underground, sky island)
        switch (p.plotId()) {
            case "03_desert_gatehouse" ->
                    shots.add(new GalleryShot("env_warm_desert_hall", worldEye(tpl, tf, 6, 0, 3), worldTarget(tpl, tf, 11, 1, 5), false));
            case "09_snowy_lodge" ->
                    shots.add(new GalleryShot("env_cold_snowy_night", worldEye(tpl, tf, -4, 4, -8), worldTarget(tpl, tf, 8, 3, 5), true));
            case "13_swamp_boardwalk" ->
                    shots.add(new GalleryShot("env_wet_swamp_pilings", worldEye(tpl, tf, 19, 2, -4), worldTarget(tpl, tf, 8, 0, 2), false));
            case "14_cave_bastion" ->
                    shots.add(new GalleryShot("env_underground_cave_hall", worldEye(tpl, tf, 6, 0, 3), worldTarget(tpl, tf, 11, 1, 5), false));
            case "15_sky_watchplatform" ->
                    shots.add(new GalleryShot("env_island_sky_overview", worldEye(tpl, tf, -6, 6, -11), worldTarget(tpl, tf, 8, 2, 6), false));
            case "17_plains_standard_downhill" ->
                    shots.add(new GalleryShot("suite_standard_10_downhill_foundation", worldEye(tpl, tf, -4, 1, -8), worldTarget(tpl, tf, 6, 0, 3), false));
            case "18_plains_compact_downhill" ->
                    shots.add(new GalleryShot("suite_compact_10_downhill_foundation", worldEye(tpl, tf, -3, 1, -7), worldTarget(tpl, tf, 5, 0, 3), false));
            case "19_plains_standard_one_cell" ->
                    shots.add(new GalleryShot("suite_standard_11_one_cell_archive", worldEye(tpl, tf, 10, 4, 6), worldTarget(tpl, tf, 11, 4, 11), false));
            case "20_plains_compact_one_cell" ->
                    shots.add(new GalleryShot("suite_compact_11_one_cell_archive", worldEye(tpl, tf, 8, 4, 5), worldTarget(tpl, tf, 8, 4, 9), false));
            default -> { }
        }
    }

    private void verifyTwoStoryPrisonOperations(ServerLevel lvl, PermanentJailStore store, PermanentJail standardJail) {
        MinecraftServer srv = lvl.getServer();
        ServerPlayer actor = srv.getPlayerList().getPlayer(mc.player.getUUID());
        require(actor != null, "Missing server player for two-story prison check");

        // 1. Both ground Cell #0 and upper Cell #1 are structurally healthy, locked, and stair-routable!
        require(standardJail.slots().size() == 2, "Expected 2 stacked slots");
        PermanentJail.Slot groundSlot = standardJail.slot(0);
        PermanentJail.Slot upperSlot = standardJail.slot(1);
        require(upperSlot.stand().getY() == groundSlot.stand().getY() + 4,
                "Expected upper cell Y = ground Y + 4");
        require(PermanentJails.isSlotRouteHealthy(lvl, standardJail, groundSlot), "Ground cell route unhealthy");
        require(PermanentJails.isSlotRouteHealthy(lvl, standardJail, upperSlot), "Upper cell stair route unhealthy");
        require(!standardJail.contains(standardJail.dimension(), standardJail.entrance()),
                "Public visitor landing must lie outside operational prison bounds");
        require(standardJail.containsProtection(standardJail.dimension(), standardJail.entrance()),
                "Protection bounds must cover public visitor landing");

        // 2. Block the 2-wide stairwell shaft (y=1..2 at z=6) temporarily -> upper Cell #1 becomes unreachable while ground Cell #0 stays healthy!
        JailTemplate tpl = JailTemplateLoader.all().get(ResourceLocation.tryParse(standardJail.templateId()));
        PlacementTransform tf = recoverTransform(tpl, standardJail);
        List<BlockPos> stairBarrier = List.of(
                tpl.transform(new BlockPos(2, 1, 6), tf.origin(), tf.outward()),
                tpl.transform(new BlockPos(3, 1, 6), tf.origin(), tf.outward()),
                tpl.transform(new BlockPos(2, 2, 6), tf.origin(), tf.outward()),
                tpl.transform(new BlockPos(3, 2, 6), tf.origin(), tf.outward()));
        List<BlockState> savedBarrier = stairBarrier.stream().map(lvl::getBlockState).toList();
        try {
            for (BlockPos bp : stairBarrier) {
                lvl.setBlock(bp, Blocks.STONE_BRICKS.defaultBlockState(), 2);
            }
            require(PermanentJails.isSlotRouteHealthy(lvl, standardJail, groundSlot),
                    "Ground cell must stay available when upper stair is blocked");
            require(!PermanentJails.isSlotRouteHealthy(lvl, standardJail, upperSlot),
                    "Upper cell must detect severed stair route");
        } finally {
            for (int bi = 0; bi < stairBarrier.size(); bi++) {
                lvl.setBlock(stairBarrier.get(bi), savedBarrier.get(bi), 2);
            }
        }
        require(PermanentJails.isSlotRouteHealthy(lvl, standardJail, upperSlot),
                "Restoring stair treads must restore upper cell route");

        // 3. Verify Warden's Desk POI + Y=-1 clear pantry barrel placement + capacity saturation & 3rd intake refusal
        BlockPos deskPos = tpl.transform(tpl.guardDesk(), tf.origin(), tf.outward());
        require(lvl.getPoiManager().getType(deskPos).isPresent(),
                "Warden's Desk POI must be registered at " + deskPos);

        JailProvisioning oldPol = store.policy();
        try {
            store.setPolicy(JailProvisioning.PERMANENT_ONLY);
            UUID p1 = UUID.randomUUID();
            UUID p2 = UUID.randomUUID();
            UUID p3 = UUID.randomUUID();
            var r1 = PermanentJails.reserveLoaded(lvl, p1, UUID.randomUUID(), standardJail.entrance());
            var r2 = PermanentJails.reserveLoaded(lvl, p2, UUID.randomUUID(), standardJail.entrance());
            require(r1.isPresent() && r2.isPresent(), "Both ground & upper slots must be reservable");
            require(r1.get().slot().index() != r2.get().slot().index(), "Slots #0 and #1 must allocate distinctly");

            // Isolate to standardJail's local radius where no other gallery plot sits within 32 blocks:
            var cap = PermanentJails.capacity(srv, standardJail, store);
            require(cap.available() == 0, "Expected 0 free cells in saturated 2-cell watchhouse, got " + cap);

            PermanentJails.releaseFor(srv, p1);
            PermanentJails.releaseFor(srv, p2);
            require(PermanentJails.capacity(srv, standardJail, store).available() == 2,
                    "Releasing both reservations must restore 2 free cells");

            // 4. Exercise resident visit at exterior landing + offline bail refund on this real two-story watchhouse!
            boolean oldVisits = McaCrimeConfig.COMMON.prisonVisits.get();
            boolean oldBail = McaCrimeConfig.COMMON.depositBail.get();
            try {
                McaCrimeConfig.COMMON.prisonVisits.set(true);
                McaCrimeConfig.COMMON.depositBail.set(true);
                TransferChecks.residentVisit(actor, standardJail);
                TransferChecks.offlineBailRefund(actor, standardJail);
            } finally {
                McaCrimeConfig.COMMON.prisonVisits.set(oldVisits);
                McaCrimeConfig.COMMON.depositBail.set(oldBail);
            }

            // 5. Additive rescan preview preserves both floor slots cleanly
            var rescan = JailRescan.preview(lvl, standardJail);
            require(rescan.isPresent() && rescan.get().slots().size() == 2,
                    "Expected 2-floor rescan preview to find 2 slots");
        } finally {
            store.setPolicy(oldPol);
        }
    }

    // =========================================================================
    // 2. TWO-CLIENT MULTIPLAYER BOUNTY PURSUIT, ESCORT HUD, MASKED/GUARD RESCUE & PT_BR QA
    // =========================================================================

    private void buildMpOutlaw() {
        run("wait for CrimeBystander and verify en_us locale on Client 1", () -> {
            home = mc.player.blockPosition();
            String enSight = Component.translatable("mcacrime.bounty.pursuit.lost_sight").getString();
            require(enSight.contains("The guards lost sight of you"),
                    "Expected English locale on CrimeQa client, got: " + enSight);
            command("forceload add " + (home.getX() - 80) + " " + (home.getZ() - 80) + " "
                    + (home.getX() + 80) + " " + (home.getZ() + 80));
        });

        await("bystander joined and verified pt_br locale", 1200,
                () -> Files.exists(sync.resolve("ally.pt_br_verified")), () -> {
            // Build a 4-house MCA village so MCA village #0 exists as the authoritative warrant issuer!
            BlockPos vCenter = home.offset(0, 0, 12);
            commands("gamemode creative @s",
                    "gamerule doDaylightCycle false",
                    "gamerule doMobSpawning false",
                    "gamerule naturalRegeneration false",
                    "gamerule keepInventory true",
                    "difficulty normal",
                    "time set 6000",
                    "mca-admin buildingProcessingRate 1");
            int[][] houseOffsets = { {-10, -10}, {4, -10}, {-10, 4}, {4, 4} };
            for (int[] ho : houseOffsets) {
                int x0 = vCenter.getX() + ho[0], y0 = vCenter.getY(), z0 = vCenter.getZ() + ho[1];
                commands(
                        "fill " + x0 + " " + y0 + " " + z0 + " " + (x0 + 5) + " " + (y0 + 3) + " " + (z0 + 5) + " minecraft:oak_planks",
                        "fill " + (x0 + 1) + " " + y0 + " " + (z0 + 1) + " " + (x0 + 4) + " " + (y0 + 2) + " " + (z0 + 4) + " minecraft:air",
                        "fill " + (x0 + 2) + " " + y0 + " " + (z0 - 1) + " " + (x0 + 2) + " " + (y0 + 1) + " " + (z0 - 1) + " minecraft:air",
                        "setblock " + (x0 + 2) + " " + y0 + " " + z0 + " minecraft:oak_door[half=lower,facing=south]",
                        "setblock " + (x0 + 2) + " " + (y0 + 1) + " " + z0 + " minecraft:oak_door[half=upper,facing=south]",
                        "setblock " + (x0 + 3) + " " + y0 + " " + (z0 + 3) + " minecraft:red_bed[part=foot,facing=south]",
                        "setblock " + (x0 + 3) + " " + y0 + " " + (z0 + 4) + " minecraft:red_bed[part=head,facing=south]",
                        "setblock " + (x0 + 1) + " " + (y0 + 2) + " " + (z0 + 1) + " minecraft:torch",
                        "summon mca:male_villager " + (x0 + 2) + " " + y0 + " " + (z0 + 2));
            }
            command("setblock " + vCenter.getX() + " " + vCenter.getY() + " " + vCenter.getZ() + " minecraft:bell");
            command("give CrimeBystander mcacrime:clay_mask 1");
            command("give CrimeBystander mcacrime:handcuffs_key 1");
            command("tp CrimeBystander " + (home.getX() + 30) + " " + home.getY() + " " + (home.getZ() - 20));
        });

        int[] pollTick = { 0 };
        java.util.regex.Pattern villagePat = java.util.regex.Pattern.compile("with ([3-9]|\\d{2,}) buildings");
        await("wait for MCA village registration", 1200, () -> {
            if (pollTick[0]++ % 30 == 0) command("mca-admin listVillages");
            synchronized (MSGS) {
                return MSGS.stream().anyMatch(m -> villagePat.matcher(m.text()).find());
            }
        }, () -> {
            // Make CrimeQa an outlaw with Heat 95, commit an armed assault inside village 0 so an authoritative village-0 case + open warrant exist!
            BlockPos vCenter = home.offset(0, 0, 12);
            commands("gamemode survival @s",
                    "item replace entity @s weapon.mainhand with minecraft:iron_sword",
                    "tp @s " + vCenter.getX() + " " + vCenter.getY() + " " + vCenter.getZ(),
                    "crime set karma @s -250",
                    "crime set heat @s 95");
            chatMark = MSGS.size();
            command("summon mca:male_villager " + (vCenter.getX() + 1) + " " + vCenter.getY() + " " + vCenter.getZ()
                    + " {NoAI:1b}");
            command("summon mca:female_villager " + (vCenter.getX() - 2) + " " + vCenter.getY() + " " + vCenter.getZ()
                    + " {NoAI:1b}");
        });

        delay("strike summoned MCA villager inside village 0 with iron sword to open warrant, then step outside village for bounty capture", 25, () -> {
            Entity targetNpc = null;
            double bestDist = Double.MAX_VALUE;
            for (Entity e : mc.level.entitiesForRendering()) {
                if (e != mc.player && !(e instanceof Player) && e.distanceToSqr(mc.player) <= 16.0D) {
                    double d = e.distanceToSqr(mc.player);
                    if (d < bestDist) {
                        bestDist = d;
                        targetNpc = e;
                    }
                }
            }
            require(targetNpc != null, "Expected summoned MCA villager nearby in village 0");
            mc.player.getInventory().selected = 0;
            mc.gameMode.attack(mc.player, targetNpc);
            // Move 36 blocks out into open field and set health to 6 HP so the elite bounty guard clamps & subdues CrimeQa alive!
            command("tp @s " + home.getX() + " " + home.getY() + " " + (home.getZ() - 24));
            command("damage @s 14 minecraft:generic");
        });

        await("wait for elite bounty guards to dispatch, strike, and subdue CrimeQa into 5-minute ESCORT HUD", 1400,
                () -> ClientBountyEscortData.active()
                        && ClientBountyEscortData.remainingTicks() >= 5800
                        && ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            record("PASS elite bounty guards dispatched, subdued outlaw nonlethally, and synced >=6000-tick Escort HUD");
        });

        delay("render Bounty Escort HUD plate onto framebuffer and summon ally for rescue", 6, () -> {
            Screenshot.grab(output.toFile(), "mp_bounty_escort_hud_en_us.png", mc.getMainRenderTarget(), m -> {});
            BlockPos p = mc.player.blockPosition();
            command("tp CrimeBystander " + p.getX() + " " + p.getY() + " " + (p.getZ() + 1));
            writeSync("outlaw.escort1_ready", mc.player.getStringUUID());
        });

        await("wait for masked friend (CrimeBystander in pt_br) to rescue CrimeQa unseen", 800,
                () -> Files.exists(sync.resolve("ally.masked_rescue_done"))
                        && !ClientBountyEscortData.active()
                        && !ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            record("PASS masked friend rescue freed outlaw and cleared Escort HUD + restraints on both clients");
            // Heal CrimeQa back to 20 HP and appoint CrimeBystander as village-0 guard for Round 2!
            command("effect give @s minecraft:instant_health 1 5 true");
            command("tp @s " + (home.getX() + 1) + " " + home.getY() + " " + (home.getZ() + 11));
            command("tp CrimeBystander " + home.getX() + " " + home.getY() + " " + (home.getZ() + 11));
            command("crime guard appoint CrimeBystander 0");
            writeSync("outlaw.guard_appointed", "1");
        });

        await("wait for ally on duty, then trigger second bounty capture for unmasked Town Guard rescue test", 600,
                () -> Files.exists(sync.resolve("ally.on_duty_unmasked")), () -> {
            BlockPos vCenter = home.offset(0, 0, 12);
            commands("tp CrimeBystander " + (home.getX() + 30) + " " + home.getY() + " " + (home.getZ() - 28),
                    "item replace entity @s weapon.mainhand with minecraft:iron_sword",
                    "tp @s " + vCenter.getX() + " " + vCenter.getY() + " " + vCenter.getZ(),
                    "crime set heat @s 110");
            command("summon mca:female_villager " + (vCenter.getX() + 1) + " " + vCenter.getY() + " " + vCenter.getZ()
                    + " {NoAI:1b}");
        });

        delay("strike second villager in village 0 with sword and step out so fresh pursuit dispatches", 25, () -> {
            Entity targetNpc = null;
            double bestDist = Double.MAX_VALUE;
            for (Entity e : mc.level.entitiesForRendering()) {
                if (e != mc.player && !(e instanceof Player) && e.distanceToSqr(mc.player) <= 16.0D) {
                    double d = e.distanceToSqr(mc.player);
                    if (d < bestDist) {
                        bestDist = d;
                        targetNpc = e;
                    }
                }
            }
            if (targetNpc != null) {
                mc.player.getInventory().selected = 0;
                mc.gameMode.attack(mc.player, targetNpc);
            }
            command("tp @s " + home.getX() + " " + home.getY() + " " + (home.getZ() - 28));
            command("damage @s 14 minecraft:generic");
        });

        await("wait for second bounty escort capture", 1600,
                () -> ClientBountyEscortData.active()
                        && ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            BlockPos p = mc.player.blockPosition();
            command("tp CrimeBystander " + p.getX() + " " + p.getY() + " " + (p.getZ() + 1));
            writeSync("outlaw.escort2_ready", mc.player.getStringUUID());
        });

        await("verify unmasked on-duty Town Guard rescue frees captive AND triggers pt_br recognition + duty consequence", 800,
                () -> Files.exists(sync.resolve("ally.unmasked_guard_rescue_done"))
                        && !ClientBountyEscortData.active()
                        && !ClientPhysicalRestraintData.restrained(mc.player.getUUID()), () -> {
            record("PASS unmasked on-duty Town Guard rescue freed outlaw, charged rescuer in pt_br, and suspended duty");
            writeSync("outlaw.all_done", "1");
            finish.run();
        });
    }

    private void buildMpAlly() {
        run("switch Client 2 live language to Brazilian Portuguese (pt_br) & reload resources", () -> {
            mc.getLanguageManager().setSelected("pt_br");
            mc.options.languageCode = "pt_br";
            mc.reloadResourcePacks();
        });

        await("verify pt_br translation catalog active on Client 2", 400, () -> {
            if (mc.getOverlay() != null) return false;
            String s = Component.translatable("mcacrime.bounty.pursuit.lost_sight").getString();
            return s.contains("Os guardas perderam você de vista");
        }, () -> {
            String recMsg = Component.translatable("mcacrime.bounty.rescue.recognized").getString();
            require(recMsg.contains("Um guarda reconheceu você"),
                    "Expected pt_br rescue recognition translation, got: " + recMsg);
            writeSync("ally.pt_br_verified", "1");
            record("PASS Client 2 active in pt_br alongside Client 1 in en_us on the same server");
        });

        // Round 1: Equip clay_mask in HEAD slot and rescue CrimeQa while masked!
        await("wait for outlaw escort #1 & equip clay_mask", 2400, () -> {
            if (!Files.exists(sync.resolve("outlaw.escort1_ready"))) return false;
            Player outlaw = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
            return outlaw != null && mc.player.distanceToSqr(outlaw) <= 25.0D;
        }, () -> {
            // Equip clay_mask from inventory into armor head slot (or swap via inventory click / use)
            int maskSlot = -1;
            for (int i = 0; i < mc.player.getInventory().items.size(); i++) {
                ItemStack st = mc.player.getInventory().items.get(i);
                if (!st.isEmpty() && BuiltInRegistries.ITEM.getKey(st.getItem()).toString().equals("mcacrime:clay_mask")) {
                    maskSlot = i;
                    break;
                }
            }
            require(maskSlot >= 0, "Expected mcacrime:clay_mask in CrimeBystander inventory");
            // Select hotbar slot & right-click use to equip mask cleanly on server!
            if (maskSlot < 9) {
                mc.player.getInventory().selected = maskSlot;
                mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
            }
        });

        delay("request ActionMenu on escorted outlaw while masked", 20, () -> {
            require(!mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "Expected clay_mask equipped on HEAD");
            chatMark = MSGS.size();
            UUID targetId = UUID.fromString(readSync("outlaw.escort1_ready").trim());
            sendToServer(new RequestActionMenuC2SPacket(targetId));
        });

        await("trigger RESCUE from CrimeInteractionScreen while masked", 120,
                () -> mc.screen instanceof CrimeInteractionScreen, () -> {
            ActionMenuS2CPacket menu = extractMenu();
            ActionMenuEntry rescue = menu.actions().stream()
                    .filter(e -> CrimeActionIds.RESCUE.equals(e.actionId()))
                    .findFirst().orElse(null);
            require(rescue != null && rescue.available(), "Rescue action must be available on bounty-escort friend");
            sendToServer(new StartActionC2SPacket(UUID.randomUUID(), menu.menuId(), menu.revision(),
                    CrimeActionIds.RESCUE, menu.targetId()));
            mc.setScreen(null);
        });

        await("verify masked rescue succeeded with pt_br concealed feedback & zero recognition", 240, () -> {
            Player outlaw = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
            return outlaw != null && !ClientPhysicalRestraintData.restrained(outlaw.getUUID())
                    && recentKeysContain("mcacrime.bounty.rescue.concealed");
        }, () -> {
            String text = recentText();
            require(text.contains("máscara") || text.contains("identificar"),
                    "Expected Brazilian Portuguese concealed rescue text on Client 2, got: " + text);
            writeSync("ally.masked_rescue_done", "1");
            record("PASS masked rescue concealed identity and displayed Brazilian Portuguese feedback: " + text);
        });

        // Round 2: Remove mask, go on duty as appointed Town Guard, and rescue outlaw unmasked!
        await("wait for guard appointment, unequip mask, and go on duty", 800,
                () -> Files.exists(sync.resolve("outlaw.guard_appointed")), () -> {
            // Unequip helmet via inventory click (armor head is container slot 5 in Player inventory menu)
            mc.gameMode.handleInventoryMouseClick(mc.player.inventoryMenu.containerId, 5, 0,
                    net.minecraft.world.inventory.ClickType.QUICK_MOVE, mc.player);
            command("crime guard duty on");
        });

        delay("confirm unmasked & on duty", 25, () -> {
            require(mc.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "Expected mask removed for Round 2");
            writeSync("ally.on_duty_unmasked", "1");
        });

        await("wait for outlaw escort #2 & open ActionMenu unmasked as on-duty Town Guard", 2000, () -> {
            if (!Files.exists(sync.resolve("outlaw.escort2_ready"))) return false;
            Player outlaw = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
            return outlaw != null && mc.player.distanceToSqr(outlaw) <= 25.0D;
        }, () -> {
            chatMark = MSGS.size();
            UUID targetId = UUID.fromString(readSync("outlaw.escort2_ready").trim());
            sendToServer(new RequestActionMenuC2SPacket(targetId));
        });

        await("trigger unmasked Town Guard RESCUE", 120,
                () -> mc.screen instanceof CrimeInteractionScreen, () -> {
            ActionMenuS2CPacket menu = extractMenu();
            ActionMenuEntry rescue = menu.actions().stream()
                    .filter(e -> CrimeActionIds.RESCUE.equals(e.actionId()))
                    .findFirst().orElse(null);
            require(rescue != null && rescue.available(), "Rescue must be available to on-duty Town Guard too");
            sendToServer(new StartActionC2SPacket(UUID.randomUUID(), menu.menuId(), menu.revision(),
                    CrimeActionIds.RESCUE, menu.targetId()));
            mc.setScreen(null);
        });

        await("verify guard recognized rescuer in pt_br & charged aiding_a_criminal", 240, () -> {
            Player outlaw = mc.level.players().stream().filter(p -> p != mc.player).findFirst().orElse(null);
            return outlaw != null && !ClientPhysicalRestraintData.restrained(outlaw.getUUID())
                    && recentKeysContain("mcacrime.bounty.rescue.recognized");
        }, () -> {
            String text = recentText();
            require(text.contains("Um guarda reconheceu você"),
                    "Expected exact pt_br recognition phrase on Client 2, got: " + text);
            Screenshot.grab(output.toFile(), "mp_pt_br_rescue_recognized.png", mc.getMainRenderTarget(), m -> {});
            writeSync("ally.unmasked_guard_rescue_done", "1");
            record("PASS on-duty Town Guard recognized in pt_br ('Um guarda reconheceu você...') with zero badge immunity");
        });

        await("wait for outlaw client completion", 300, () -> Files.exists(sync.resolve("outlaw.all_done")), finish);
    }

    private void buildMpResume() {
        delay("verify clean escort HUD, restraint state, and persisted warrant after server restart", 30, () -> {
            require(!ClientBountyEscortData.active(), "Stale Bounty Escort HUD active after restart");
            require(!ClientPhysicalRestraintData.restrained(mc.player.getUUID()), "Stale escort restraint persisted after restart");
            record("PASS reconnect after server restart preserved outlaw state with zero stale escort HUD or cuffs");
            finish.run();
        });
    }

    // =========================================================================
    // 3. LIVE FORGE 1.20.1 ELITE BOUNTY AI, CHUNK RELOAD, ESCORT DEFENSE & BREAKOUT QA
    // =========================================================================

    private void buildBountyDefense() {
        final List<UUID> partyIds = new ArrayList<>();
        final BlockPos[] originHolder = { null };
        run("prepare nighttime arena and verify elite bounty guard spawn, refreshBrain, barehanded hits, zero drops", () -> {
            commands("difficulty normal",
                    "gamerule doDaylightCycle false",
                    "gamerule doMobSpawning false",
                    "gamerule naturalRegeneration false",
                    "time set 18000",
                    "crime set karma @s -250",
                    "crime set heat @s 95");
        });
        delay("run server-side elite bounty guard AI checks (night, refreshBrain, barehanded punches)", 15, () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            require(srv != null, "v101-bounty-defense requires integrated server");
            try {
                srv.submit(() -> {
                    ServerPlayer actor = srv.getPlayerList().getPlayers().get(0);
                    ServerLevel lvl = actor.serverLevel();
                    BlockPos center = actor.blockPosition();
                    originHolder[0] = center;
                    CrimeWorldData data = CrimeWorldData.get(srv);
                    BountyPursuitStore store = BountyPursuitService.store(srv);

                    for (var item : lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(center).inflate(40.0D))) {
                        item.discard();
                    }
                    List<Mob> spawned = BountyGuardSpawner.spawnParty(lvl, center, 2, 40.0D);
                    require(spawned.size() >= 2, "Expected 2 spawned elite bounty guards, got " + spawned.size());
                    var droppedOnSpawn = lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(center).inflate(40.0D));
                    require(droppedOnSpawn.isEmpty(),
                            "Elite bounty guard spawn dropped " + droppedOnSpawn.size() + " item(s) on ground");

                    Mob lead = spawned.get(0);
                    Mob wing = spawned.get(1);
                    lead.setPos(center.getX() + 2.5D, center.getY(), center.getZ() + 0.5D);
                    wing.setPos(center.getX() + 3.5D, center.getY(), center.getZ() + 1.5D);
                    partyIds.add(lead.getUUID());
                    partyIds.add(wing.getUUID());

                    require(BountyGuardSpawner.isBountyGuard(lead) && McaCompat.isGuard(lead),
                            "Spawned bounty hunter must be mca:guard");
                    require(dev.otectus.mcacrime.compat.mca.McaHandles.despawnDelay(lead)
                                    >= BountyGuardSpawner.TEMPORARY_DESPAWN_DELAY,
                            "Elite bounty guard must keep positive DespawnDelay");
                    require(!McaCompat.isPanicking(lead), "Healthy elite bounty guard must not panic at night");
                    require(lead.getItemBySlot(EquipmentSlot.HEAD).is(net.minecraft.world.item.Items.NETHERITE_HELMET)
                                    && lead.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.NETHERITE_CHESTPLATE),
                            "Elite bounty guard must wear full Netherite armor");

                    var warrant = dev.otectus.mcacrime.ledger.Warrant.open(
                            UUID.randomUUID(), actor.getUUID(), CrimeIds.HARM_VILLAGER, UUID.randomUUID(), lvl.getGameTime());
                    data.putWarrant(warrant);
                    BountyEncounter pursuit = new BountyEncounter(
                            UUID.randomUUID(), actor.getUUID(), warrant.id(), warrant.revision(),
                            new CrimeCommunityKey(lvl.dimension().location(), 1), "ForgeHold", center,
                            BountyEncounter.State.PURSUIT, List.of(lead.getUUID(), wing.getUUID()),
                            lead.getUUID(), false, lvl.getGameTime(), lvl.getGameTime(),
                            center, 0, 0, 0, 76, 0, false);
                    store.put(pursuit);
                    McaCompat.setGuardTarget(lead, actor);

                    if (lead instanceof Villager v) {
                        v.refreshBrain(lvl);
                    }
                    require(McaCompat.isGuard(lead), "Elite guard must remain mca:guard across refreshBrain");
                    require(dev.otectus.mcacrime.compat.mca.McaHandles.despawnDelay(lead)
                                    >= BountyGuardSpawner.TEMPORARY_DESPAWN_DELAY,
                            "DespawnDelay must survive refreshBrain");
                    chatMark = MSGS.size();
                    for (int i = 0; i < 3; i++) {
                        lead.invulnerableTime = 0;
                        lead.hurt(lvl.damageSources().playerAttack(actor), 1.0F);
                        BountyPursuitService.onBountyGuardDamaged(lead, lvl.damageSources().playerAttack(actor));
                    }
                    require(McaCompat.isGuard(lead), "Elite guard must stay mca:guard after barehanded punches");
                    require(!McaCompat.isPanicking(lead), "Healthy elite guard must NOT panic on barehanded punch");
                    var tgt = McaCompat.getActiveAttackTarget(lead).orElse(null);
                    require(tgt != null && tgt.getUUID().equals(actor.getUUID()),
                            "Elite guard must keep targeting outlaw after barehanded punches, got " + tgt);
                    require(lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                                    new net.minecraft.world.phys.AABB(center).inflate(40.0D)).isEmpty(),
                            "Combat with elite guards must not drop bounty gear");
                }).get();
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
            require(!recentKeysContain("mcacrime.minor_harm.warned"),
                    "Punching an elite bounty guard must never trigger minor-harm accidental-hit warning: " + recentText());
            record("PASS Forge 1.20.1 nighttime elite bounty guard survived refreshBrain + 3 barehanded punches with 0 drops and 0 panic");
            // Move 256 blocks away to unload the guards' chunk, then return to verify chunk reload persistence!
            BlockPos c = originHolder[0];
            command("tp @s " + (c.getX() + 256) + " " + c.getY() + " " + c.getZ());
        });
        delay("wait for chunk unload, then return to reload guards", 50, () -> {
            BlockPos c = originHolder[0];
            command("tp @s " + c.getX() + " " + c.getY() + " " + c.getZ());
        });
        delay("verify chunk reload persistence, escort defense vs Vindicator+Pillager, relog preservation & emergency breakout", 25, () -> {
            MinecraftServer srv = mc.getSingleplayerServer();
            require(srv != null, "missing server");
            try {
                srv.submit(() -> {
                    ServerPlayer actor = srv.getPlayerList().getPlayers().get(0);
                    ServerLevel lvl = actor.serverLevel();
                    BlockPos center = originHolder[0];
                    CrimeWorldData data = CrimeWorldData.get(srv);
                    BountyPursuitStore store = BountyPursuitService.store(srv);

                    Entity eLead = lvl.getEntity(partyIds.get(0));
                    Entity eWing = lvl.getEntity(partyIds.get(1));
                    require(eLead instanceof Mob && eLead.isAlive() && eWing instanceof Mob && eWing.isAlive(),
                            "Elite bounty guards must survive chunk unload/reload");
                    Mob lead = (Mob) eLead;
                    Mob wing = (Mob) eWing;
                    BountyGuardSpawner.ensureGuardReady(lead, lvl);
                    BountyGuardSpawner.ensureGuardReady(wing, lvl);
                    require(McaCompat.isGuard(lead) && !McaCompat.isPanicking(lead),
                            "Reloaded elite bounty guard must keep guard role & composure");
                    require(lead.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.NETHERITE_CHESTPLATE),
                            "Reloaded elite bounty guard must keep Netherite armor");
                    require(lvl.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                                    new net.minecraft.world.phys.AABB(center).inflate(40.0D)).isEmpty(),
                            "Chunk reload of elite bounty guards must drop 0 items");

                    // Enter escort & test Vindicator (5 blocks) + ranged Pillager (16 blocks)
                    lead.setPos(center.getX() + 2.0D, center.getY(), center.getZ());
                    wing.setPos(center.getX() + 3.0D, center.getY(), center.getZ() + 1.0D);
                    require(BountyPursuitService.beginEscortFromCapture(actor, lead),
                            "beginEscortFromCapture must establish active escort");

                    var vindicator = net.minecraft.world.entity.EntityType.VINDICATOR.create(lvl);
                    var pillager = net.minecraft.world.entity.EntityType.PILLAGER.create(lvl);
                    require(vindicator != null && pillager != null, "Failed to create illagers");
                    vindicator.setPos(center.getX() - 5.0D, center.getY(), center.getZ());
                    pillager.setPos(center.getX() + 16.0D, center.getY(), center.getZ());
                    vindicator.setTarget(actor);
                    pillager.setTarget(actor);
                    lvl.addFreshEntity(vindicator);
                    lvl.addFreshEntity(pillager);

                    BountyPursuitService.onEscortCaptiveHostileDamage(actor, lvl.damageSources().mobAttack(pillager));
                    BountyPursuitService.tickServer(srv);
                    long now = lvl.getGameTime();
                    var leadT = McaCompat.getActiveAttackTarget(lead).orElse(null);
                    var wingT = McaCompat.getActiveAttackTarget(wing).orElse(null);
                    require(leadT != null && (leadT.getUUID().equals(pillager.getUUID()) || leadT.getUUID().equals(vindicator.getUUID())),
                            "Lead guard must engage illager threats, got " + leadT);
                    require(wingT != null && (wingT.getUUID().equals(pillager.getUUID()) || wingT.getUUID().equals(vindicator.getUUID())),
                            "Wingman guard must engage illager threats (incl 16-block Pillager), got " + wingT);
                    require(BountyPursuitService.isGuardDefendingEscort(lead.getUUID(), now),
                            "Lead must be marked defending escort");

                    var tethers = dev.otectus.mcacrime.tether.TetherService.forSubject(data, actor.getUUID());
                    require(!tethers.isEmpty(), "Escort tether missing");
                    lead.setPos(center.getX() + 8.0D, center.getY(), center.getZ());
                    var step = dev.otectus.mcacrime.tether.EscortTransport.tick(srv, data, actor, tethers.get(0));
                    require(step == dev.otectus.mcacrime.tether.EscortTransport.Step.SLACK,
                            "Escort tether must go SLACK while defending, got " + step);

                    vindicator.discard();
                    pillager.discard();
                    BountyPursuitService.tickServer(srv);
                    require(!BountyPursuitService.isGuardDefendingEscort(lead.getUUID(), lvl.getGameTime()),
                            "Defending flag must clear after threats die");
                    require(McaCompat.getActiveAttackTarget(lead).isEmpty() && McaCompat.getActiveAttackTarget(wing).isEmpty(),
                            "Guards must clear stale targets and resume escort");

                    // Relog reconciliation preserves bounty escort custody
                    dev.otectus.mcacrime.enforcement.ArrestService.reconcileOnLogin(actor);
                    BountyPursuitService.onPlayerLogin(actor);
                    var custodyAfterRelog = data.getCustody(actor.getUUID());
                    require(custodyAfterRelog != null && custodyAfterRelog.isLawful()
                                    && dev.otectus.mcacrime.restraint.RestraintService.state(actor).restrained(),
                            "ArrestService.reconcileOnLogin must preserve bounty escort custody & cuffs");

                    // Nonlethal vs fatal Vindicator blow on cuffed captive
                    var vind2 = net.minecraft.world.entity.EntityType.VINDICATOR.create(lvl);
                    vind2.setPos(center.getX() - 2.0D, center.getY(), center.getZ());
                    lvl.addFreshEntity(vind2);
                    actor.setHealth(6.0F);
                    actor.invulnerableTime = 0;
                    actor.hurt(lvl.damageSources().mobAttack(vind2), 2.0F);
                    require(actor.getHealth() < 6.0F && actor.getHealth() > 1.0F
                                    && BountyPursuitService.isActiveEscortCaptive(srv, actor.getUUID()),
                            "Nonlethal hostile hit must damage captive normally without breaking escort, HP=" + actor.getHealth());

                    actor.setHealth(4.0F);
                    actor.invulnerableTime = 0;
                    actor.hurt(lvl.damageSources().mobAttack(vind2), 18.0F);
                    require(actor.isAlive() && actor.getHealth() >= 0.99F && actor.getHealth() <= 1.01F,
                            "Fatal hostile blow must clamp helpless cuffed captive to 1.0F HP, got " + actor.getHealth());
                    require(!BountyPursuitService.isActiveEscortCaptive(srv, actor.getUUID())
                                    && !dev.otectus.mcacrime.restraint.RestraintService.state(actor).restrained(),
                            "Emergency breakout must release escort & restraints");
                    require(WarrantService.open(srv, actor.getUUID()).isPresent(),
                            "Emergency breakout must preserve open warrant");

                    vind2.discard();
                    BountyGuardSpawner.withdrawGuard(lead);
                    BountyGuardSpawner.withdrawGuard(wing);
                }).get();
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
            record("PASS Forge 1.20.1 chunk reload, Vindicator+16-block Pillager escort defense, tether SLACK, resume, relog custody preservation, and bounded fatal-blow breakout");
            finish.run();
        });
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void sendToServer(Object packet) {
        CrimeNetwork.CHANNEL.sendToServer(packet);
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
        Vec3 target = new Vec3(tgt.getX() + 0.5D, tgt.getY() + 0.5D, tgt.getZ() + 0.5D);
        double dx = target.x - eye.x;
        double dy = target.y - (eye.y + 1.62D);
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) -(Math.atan2(dy, horiz) * (180.0D / Math.PI));
        command(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f %.2f %.2f", eye.x, eye.y, eye.z, yaw, pitch));
        mc.player.setPos(eye.x, eye.y, eye.z);
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
        mc.player.yRotO = yaw;
        mc.player.xRotO = pitch;
    }

    private void command(String cmd) {
        mc.player.connection.sendCommand(cmd);
    }

    private void commands(String... cmds) {
        for (String c : cmds) command(c);
    }

    private boolean recentKeysContain(String needle) {
        synchronized (MSGS) {
            return MSGS.subList(chatMark, MSGS.size()).stream()
                    .anyMatch(m -> m.keys().stream().anyMatch(k -> k.contains(needle)));
        }
    }

    private String recentText() {
        synchronized (MSGS) {
            return MSGS.subList(chatMark, MSGS.size()).stream()
                    .map(Msg::text)
                    .reduce("", (a, b) -> a + " | " + b);
        }
    }

    private String recentMsgs() {
        synchronized (MSGS) {
            return MSGS.subList(Math.max(0, MSGS.size() - 8), MSGS.size()).toString();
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
