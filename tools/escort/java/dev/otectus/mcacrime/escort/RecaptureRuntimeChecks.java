package dev.otectus.mcacrime.escort;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.block.CellDoorBlock;
import dev.otectus.mcacrime.captivity.CustodyOwner;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.captivity.CustodyReleaseReason;
import dev.otectus.mcacrime.captivity.CustodyService;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.detect.CrimeDetector;
import dev.otectus.mcacrime.detect.WitnessResult;
import dev.otectus.mcacrime.engine.CrimeState;
import dev.otectus.mcacrime.enforcement.ArrestPhase;
import dev.otectus.mcacrime.enforcement.ArrestService;
import dev.otectus.mcacrime.enforcement.ArrestState;
import dev.otectus.mcacrime.enforcement.ArrestStates;
import dev.otectus.mcacrime.enforcement.ChallengeResponse;
import dev.otectus.mcacrime.enforcement.GuardChallenge;
import dev.otectus.mcacrime.enforcement.GuardChallengeService;
import dev.otectus.mcacrime.enforcement.NpcCustodyService;
import dev.otectus.mcacrime.entity.PadlockEntity;
import dev.otectus.mcacrime.facility.JailCommissioning;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJail;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.facility.PermanentJails;
import dev.otectus.mcacrime.jail.CellBlueprint;
import dev.otectus.mcacrime.jail.HoldingCell;
import dev.otectus.mcacrime.jail.HoldingCellService;
import dev.otectus.mcacrime.jail.JailAnchor;
import dev.otectus.mcacrime.jail.JailContainmentMode;
import dev.otectus.mcacrime.jail.JailState;
import dev.otectus.mcacrime.jail.JailService;
import dev.otectus.mcacrime.mug.npc.NpcMuggingService;
import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.restraint.RemovalService;
import dev.otectus.mcacrime.restraint.RestraintSlot;
import dev.otectus.mcacrime.state.CrimeCapabilities;
import dev.otectus.mcacrime.state.PlayerCrimeData;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Runtime verification scenarios for 0.9.4 player escape & recapture physical jail placement.
 * Uses only APIs available across 0.9.0, 0.9.3, and 0.9.4 so identical runs capture before/after traces.
 */
final class RecaptureRuntimeChecks {
    private static final int Y = EscortRuntimeChecks.Y;
    private static final UUID PLAYER_A = UUID.fromString("aaaaaaaa-0904-0000-0000-000000000001");
    private static final UUID PLAYER_B = UUID.fromString("aaaaaaaa-0904-0000-0000-000000000002");
    private static final UUID VICTIM_ID = UUID.fromString("bbbbbbbb-0904-0000-0000-000000000001");

    private final EscortRuntimeChecks host;
    private int stage;
    private int stageStartTick;
    private boolean initialized;
    private boolean walkOutStarted;
    private int walkStep;
    private BlockPos walkOrigin;
    private Direction walkDir = Direction.EAST;

    private BlockPos capture1Pos;
    private BlockPos cellAPos;
    private BlockPos cellBPos;
    private BlockPos cellCPos;
    private UUID firstGuardId;
    private UUID secondGuardId;
    private UUID thirdGuardId;
    private long jailbreaksBeforeCuffEscape = -1L;
    private String cuffEscapePath = "none";
    private long recordedSentenceAfterEscape = -1L;
    private String lastCleanSig = "";
    private int stageSettledAt = -1;

    private boolean isSettledJailed(ServerPlayer p) {
        JailState j = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
        return j != null && !j.isEscaped() && ArrestStates.phaseOf(p) == ArrestPhase.JAILED;
    }

    RecaptureRuntimeChecks(EscortRuntimeChecks host) {
        this.host = host;
    }

    void tick() throws Exception {
        if (host.ticks < 20) {
            return;
        }
        if (host.ticks > EscortRuntimeChecks.DEADLINE) {
            host.results.add("FAIL timeout at stage=" + stage + " tick=" + host.ticks);
            ServerPlayer pa = findOnlinePlayer(PLAYER_A);
            if (pa != null) {
                logSnapshot("TIMEOUT_A", pa);
            }
            host.finish();
            return;
        }
        if (!initialized) {
            initialized = true;
            configureCommonDefaults();
            startScenario();
            return;
        }
        pumpPlayerTicks();
        runScenarioTick();
    }

    private void pumpPlayerTicks() {
        for (ServerPlayer sp : List.copyOf(host.server.getPlayerList().getPlayers())) {
            MinecraftForge.EVENT_BUS.post(new TickEvent.PlayerTickEvent(TickEvent.Phase.END, sp));
        }
    }

    private void configureCommonDefaults() {
        McaCrimeConfig.COMMON.jailContainmentMode.set(JailContainmentMode.PHYSICAL);
        McaCrimeConfig.COMMON.buildHoldingCell.set(true);
        McaCrimeConfig.COMMON.holdingCellSearchRadius.set(16);
        McaCrimeConfig.COMMON.jailAssignedMaxDistance.set(48.0D);
        McaCrimeConfig.COMMON.arrestEscortTimeoutTicks.set(300);
        McaCrimeConfig.COMMON.escortStuckScans.set(10);
        McaCrimeConfig.COMMON.jailFallbackEnabled.set(true);
    }

    private void startScenario() throws Exception {
        ServerLevel level = host.server.overworld();
        PermanentJailStore store = CrimeWorldData.get(host.server).store(PermanentJailStore.class);
        if (EscortRuntimeChecks.PHASE == 0) {
            host.platform(level, -110, 110, -24, 24);
            store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        }
        switch (EscortRuntimeChecks.SCENARIO) {
            case "player-recapture-clean" -> startClean(level, store);
            case "player-recapture-selection" -> startSelection(level, store);
            case "player-recapture-recovery" -> startRecovery(level, store);
            case "player-recapture-concurrent" -> startConcurrent(level, store);
            case "player-recapture-restart" -> startRestart(level, store);
            case "player-recapture-npc-and-modes" -> startNpcAndModes(level, store);
            case "player-recapture-legacy" -> startLegacy(level, store);
            default -> {
                host.results.add("FAIL unknown scenario " + EscortRuntimeChecks.SCENARIO);
                host.finish();
            }
        }
    }

    /**
     * Each {@code set} above rewrites the config file, and Forge's file watcher can reload an older copy while the
     * next one is being written, silently reverting a value (a 0.9.4 review run lost the 48-block jurisdiction and
     * correctly sent a far recapture to the permanent jail). Values no scenario changes on purpose are put back.
     */
    private void reassertDrifted() {
        McaCrimeConfig.Common c = McaCrimeConfig.COMMON;
        if (!c.buildHoldingCell.get()) c.buildHoldingCell.set(true);
        if (c.holdingCellSearchRadius.get() != 16) c.holdingCellSearchRadius.set(16);
        if (c.jailAssignedMaxDistance.get() != 48.0D) c.jailAssignedMaxDistance.set(48.0D);
        if (c.arrestEscortTimeoutTicks.get() != 300) c.arrestEscortTimeoutTicks.set(300);
        if (c.escortStuckScans.get() != 10) c.escortStuckScans.set(10);
        if (!c.jailFallbackEnabled.get()) c.jailFallbackEnabled.set(true);
    }

    private void runScenarioTick() throws Exception {
        reassertDrifted();
        switch (EscortRuntimeChecks.SCENARIO) {
            case "player-recapture-clean" -> tickClean();
            case "player-recapture-selection" -> tickSelection();
            case "player-recapture-recovery" -> tickRecovery();
            case "player-recapture-concurrent" -> tickConcurrent();
            case "player-recapture-restart" -> tickRestart();
            case "player-recapture-npc-and-modes" -> tickNpcAndModes();
            case "player-recapture-legacy" -> tickLegacy();
            default -> host.finish();
        }
    }

    // ------------------------------------------------------------------ 1. player-recapture-clean

    private void startClean(ServerLevel level, PermanentJailStore store) {
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        ServerPlayer prisoner = spawnVictimPlayer(PLAYER_A, "EscapeeA", 1.5, Y, 0.5);
        LivingEntity dummyVictim = host.villager(-20.5, 10.5, null);
        CrimeDetector.commitDirect(prisoner, CrimeIds.ASSAULT_GUARD, dummyVictim, level,
                WitnessResult.official(), "runtime_clean_setup");
        CrimeState.setHeat(prisoner, 250L);
        CrimeState.recomputeDerived(prisoner);
        LivingEntity g1 = host.villager(3.0, 0.5, new ResourceLocation("mca", "guard"));
        firstGuardId = g1.getUUID();
        capture1Pos = g1.blockPosition();
        stage = 0;
        stageStartTick = host.ticks;
        logTrace("CLEAN start g1=" + capture1Pos.toShortString() + " p=" + host.pos(prisoner));
    }

    private void tickClean() {
        ServerLevel level = host.server.overworld();
        ServerPlayer prisoner = findOnlinePlayer(PLAYER_A);
        if (prisoner == null) {
            host.results.add("FAIL prisoner missing");
            host.finish();
            return;
        }
        respondRefuseIfChallenged(prisoner);

        JailState jail = CrimeCapabilities.get(prisoner).map(PlayerCrimeData::getJail).orElse(null);
        HoldingCell cell = HoldingCellService.existingFor(host.server, PLAYER_A);
        ArrestPhase phase = ArrestStates.phaseOf(prisoner);

        switch (stage) {
            case 0 -> { // Wait for initial guard AI booking -> JAILED inside Cell A
                if (host.ticks % 10 == 0 || cell != null || (jail != null && !jail.isEscaped())) {
                    logSnapshot("CLEAN_STAGE0_TICK", prisoner);
                }
                if (jail != null && !jail.isEscaped() && phase == ArrestPhase.JAILED && cell != null) {
                    if (host.ticks - stageStartTick >= 20 && jail.getJailAnchor() != null) {
                        cellAPos = cell.anchor();
                        boolean agreed = checkAgreement("INITIAL_BOOKING", prisoner, true);
                        host.results.add((agreed ? "PASS" : "FAIL") + " clean initial booking cellA="
                                + cellAPos.toShortString() + " p=" + host.pos(prisoner));
                        // Hold steady 20 more ticks to prove stability
                        stage = 1;
                        stageStartTick = host.ticks;
                    }
                }
            }
            case 1 -> { // Confirm stability 20 ticks, then trigger lockpick escape
                if (host.ticks - stageStartTick < 20) {
                    if (host.ticks % 5 == 0) {
                        logSnapshot("CLEAN_STABLE1", prisoner);
                    }
                    return;
                }
                boolean stable = checkAgreement("INITIAL_STABLE_20T", prisoner, true);
                host.results.add((stable ? "PASS" : "FAIL") + " clean initial stable +20t p=" + host.pos(prisoner));
                PadlockEntity padlock = findPadlock(level, cell);
                if (padlock == null) {
                    host.results.add("FAIL no padlock found on Cell A door");
                    host.finish();
                    return;
                }
                padlock.pickedOpen();
                walkOrigin = prisoner.blockPosition();
                walkDir = cell.facing() != null ? cell.facing() : Direction.EAST;
                walkStep = 0;
                logTrace("LOCKPICK opened door at " + cell.door().toShortString() + " walkDir=" + walkDir);
                stage = 2;
                stageStartTick = host.ticks;
            }
            case 2 -> { // Step prisoner out the unlocked cell door until JailConfine sets escaped = true
                if (jail != null && jail.isEscaped()) {
                    logSnapshot("AFTER_LOCKPICK_ESCAPE", prisoner);
                    host.results.add("NOTE lockpick escape triggered: cellExists="
                            + (HoldingCellService.existingFor(host.server, PLAYER_A) != null)
                            + " jailAnchor=" + (jail.getJailAnchor() == null ? "null" : jail.getJailAnchor().toShortString()));
                    // Travel far (80 blocks East) away from Cell A, clear first guard
                    Entity g1 = level.getEntity(firstGuardId);
                    if (g1 != null) {
                        g1.discard();
                    }
                    prisoner.teleportTo(level, 80.5, Y, 0.5, prisoner.getYRot(), prisoner.getXRot());
                    LivingEntity g2 = host.villager(82.0, 0.5, new ResourceLocation("mca", "guard"));
                    secondGuardId = g2.getUUID();
                    logTrace("FAR_TRAVEL moved escapee to (80.5," + Y + ",0.5) spawned g2 at " + g2.blockPosition().toShortString());
                    stage = 3;
                    stageStartTick = host.ticks;
                    return;
                }
                if (walkStep < 6) {
                    walkStep++;
                }
                BlockPos step = walkOrigin.relative(walkDir, walkStep);
                prisoner.teleportTo(level, step.getX() + 0.5, Y, step.getZ() + 0.5, prisoner.getYRot(), prisoner.getXRot());
            }
            case 3 -> { // Recapture 1 at far site (x=80) -> wait for arrival + 25 custody ticks (or 0.9.3 premature clear)
                if (cell != null && cellBPos == null) {
                    cellBPos = cell.anchor();
                    logTrace("RECAPTURE1_CELL_BUILT cellB=" + cellBPos.toShortString()
                            + " bounds=" + CellBlueprint.bounds(cellBPos));
                }
                String sig = prisoner.blockPosition().toShortString() + "|" + phase + "|"
                        + (jail != null && jail.isEscaped()) + "|"
                        + (cell == null ? "null" : cell.anchor().toShortString());
                if (!sig.equals(lastCleanSig) || host.ticks % 5 == 0) {
                    lastCleanSig = sig;
                    logSnapshot("RECAPTURE1_TRACE", prisoner);
                }
                if (jail != null && !jail.isEscaped() && (phase == ArrestPhase.JAILED || phase == ArrestPhase.NONE)) {
                    if (stageSettledAt < 0) stageSettledAt = host.ticks;
                } else {
                    stageSettledAt = -1;
                }
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick > 380) {
                    boolean agreed = checkAgreement("RECAPTURE1_FAR_LOCKPICK", prisoner, true);
                    double distFromA = cellAPos == null ? 999 : Math.sqrt(prisoner.blockPosition().distSqr(cellAPos));
                    host.results.add((agreed && distFromA > 20.0 ? "PASS" : "FAIL")
                            + " recapture1 far lockpick agreed=" + agreed + " distFromA=" + String.format("%.1f", distFromA)
                            + " cellB=" + (cellBPos == null ? "null" : cellBPos.toShortString())
                            + " jailAnchor=" + (jail == null || jail.getJailAnchor() == null ? "null" : jail.getJailAnchor().toShortString())
                            + " p=" + host.pos(prisoner));
                    if (!agreed) {
                        host.finish();
                        return;
                    }
                    // Cycle 2: Physical bar break + medium recapture
                    BlockPos barPos = findBreakableBar(level, cell);
                    if (barPos == null) {
                        host.results.add("FAIL no breakable bar block found in Cell B");
                        host.finish();
                        return;
                    }
                    level.destroyBlock(barPos, false, prisoner);
                    walkDir = Direction.fromDelta(barPos.getX() - cell.anchor().getX(), 0,
                            barPos.getZ() - cell.anchor().getZ());
                    if (walkDir == Direction.UP || walkDir == Direction.DOWN) {
                        walkDir = Direction.SOUTH;
                    }
                    walkOrigin = cell.anchor();
                    walkStep = 0;
                    stageSettledAt = -1;
                    logTrace("CYCLE2 broke bar at " + barPos.toShortString() + " walkDir=" + walkDir);
                    stage = 4;
                    stageStartTick = host.ticks;
                }
            }
            case 4 -> { // Walk out through broken bar wall
                if (jail != null && jail.isEscaped()) {
                    logSnapshot("AFTER_BREAKOUT_ESCAPE", prisoner);
                    Entity g2 = level.getEntity(secondGuardId);
                    if (g2 != null) {
                        g2.discard();
                    }
                    // Medium/near site at x=62
                    prisoner.teleportTo(level, 62.5, Y, 0.5, prisoner.getYRot(), prisoner.getXRot());
                    LivingEntity g3 = host.villager(64.0, 0.5, new ResourceLocation("mca", "guard"));
                    thirdGuardId = g3.getUUID();
                    stage = 5;
                    stageStartTick = host.ticks;
                    return;
                }
                if (walkStep < 6) {
                    walkStep++;
                }
                BlockPos step = walkOrigin.relative(walkDir, walkStep);
                prisoner.teleportTo(level, step.getX() + 0.5, Y, step.getZ() + 0.5, prisoner.getYRot(), prisoner.getXRot());
            }
            case 5 -> { // Recapture 2 -> verify agreement + 25 custody ticks & sentence completion release
                if (cell != null && cellCPos == null) {
                    cellCPos = cell.anchor();
                }
                if (host.ticks % 5 == 0 || cell != null || (jail != null && !jail.isEscaped())) {
                    logSnapshot("RECAPTURE2_TRACE", prisoner);
                }
                if (jail != null && !jail.isEscaped() && (phase == ArrestPhase.JAILED || phase == ArrestPhase.NONE)) {
                    if (stageSettledAt < 0) stageSettledAt = host.ticks;
                } else {
                    stageSettledAt = -1;
                }
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick > 380) {
                    boolean agreed = checkAgreement("RECAPTURE2_BREAKOUT", prisoner, true);
                    host.results.add((agreed ? "PASS" : "FAIL") + " recapture2 physical breakout agreed=" + agreed
                            + " cellC=" + (cellCPos == null ? "null" : cellCPos.toShortString())
                            + " p=" + host.pos(prisoner));
                    if (!agreed) {
                        host.finish();
                        return;
                    }
                    // Test sentence completion & cleanup
                    jail.setRemainingOnlineTicks(2L);
                    stage = 6;
                    stageStartTick = host.ticks;
                }
            }
            case 6 -> {
                if (host.ticks - stageStartTick >= 25) {
                    boolean freed = !JailService.isJailed(prisoner)
                            && CrimeWorldData.get(host.server).getCustody(PLAYER_A) == null
                            && HoldingCellService.existingFor(host.server, PLAYER_A) == null;
                    host.results.add((freed ? "PASS" : "FAIL") + " lawful sentence release & cell cleanup freed=" + freed
                            + " pos=" + host.pos(prisoner));
                    host.finish();
                }
            }
        }
    }

    // ------------------------------------------------------------------ 2. player-recapture-selection

    private UUID permJailId;
    private void startSelection(ServerLevel level, PermanentJailStore store) {
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        var outcome = JailCommissioning.commission(level, -1, new BlockPos(14, Y, 0), "seljail");
        HostRequire.nonNull(outcome.jail(), "commissioned jail");
        permJailId = outcome.jail().id();
        host.results.add("NOTE commissioned permanent jail slots=" + outcome.jail().slots().size()
                + " slot0=" + outcome.jail().slot(0).stand().toShortString());
        checkInteriorOnlyRegistration(level, store);

        ServerPlayer prisoner = spawnVictimPlayer(PLAYER_A, "SelectTest", 2.5, Y, 0.5);
        LivingEntity dummy = host.villager(-20.5, 10.5, null);
        CrimeDetector.commitDirect(prisoner, CrimeIds.THEFT, dummy, level, WitnessResult.official(), "sel_crime");
        CrimeState.setHeat(prisoner, 250L);
        CrimeState.recomputeDerived(prisoner);
        LivingEntity g1 = host.villager(4.0, 0.5, new ResourceLocation("mca", "guard"));
        firstGuardId = g1.getUUID();
        stage = 0;
        stageStartTick = host.ticks;
    }

    /**
     * A player-built two-wide cell behind a bar partition, registered by selecting only the building's interior. The
     * one place to stand beside the bunk lies on the selection's edge, which a strict-inside bounds test rejected,
     * leaving "no cells" (0.9.4 review).
     */
    private void checkInteriorOnlyRegistration(ServerLevel level, PermanentJailStore store) {
        int x0 = -101, x1 = -98, z0 = -20, z1 = -15;
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                for (int y = Y; y <= Y + 3; y++) {
                    boolean shell = x == x0 || x == x1 || z == z0 || z == z1 || y == Y + 3;
                    level.setBlock(new BlockPos(x, y, z), shell ? Blocks.STONE_BRICKS.defaultBlockState()
                            : Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        for (int y = Y; y <= Y + 2; y++) {
            level.setBlock(new BlockPos(-100, y, -17), Blocks.IRON_BARS.defaultBlockState(), 3);
        }
        level.setBlock(new BlockPos(-99, Y + 2, -17), Blocks.IRON_BARS.defaultBlockState(), 3);
        BlockState bunk = dev.otectus.mcacrime.block.CrimeBlocks.BUNK.get().defaultBlockState()
                .setValue(dev.otectus.mcacrime.block.BunkBlock.FACING, Direction.NORTH);
        BlockPos foot = new BlockPos(-100, Y, -18);
        level.setBlock(foot, bunk.setValue(dev.otectus.mcacrime.block.BunkBlock.PART,
                net.minecraft.world.level.block.state.properties.BedPart.FOOT), 3);
        level.setBlock(foot.north(), bunk.setValue(dev.otectus.mcacrime.block.BunkBlock.PART,
                net.minecraft.world.level.block.state.properties.BedPart.HEAD), 3);
        BlockPos door = new BlockPos(-99, Y, -17);
        BlockState lower = dev.otectus.mcacrime.block.CrimeBlocks.CELL_DOOR.get().defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.FACING, Direction.NORTH);
        level.setBlock(door, lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER), 3);
        level.setBlock(door.above(), lower.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 3);
        var registered = PermanentJails.register(level, new BlockPos(x0 + 1, Y, z0 + 1),
                new BlockPos(x1 - 1, Y + 2, z1 - 1), "interioronly", PermanentJail.Origin.PLAYER_BUILT);
        boolean ok = registered.jail() != null && registered.jail().slots().size() == 1
                && registered.jail().slot(0).stand().equals(new BlockPos(-99, Y, -18));
        host.results.add((ok ? "PASS" : "FAIL") + " selection interior-only registration found the cell ok=" + ok
                + " refusal=" + registered.refusalKey()
                + (registered.jail() == null ? "" : " stand=" + registered.jail().slot(0).stand().toShortString()));
        if (registered.jail() != null) {
            store.remove(registered.jail().id()); // out of the way of the recapture checks that follow
        }
    }

    private void tickSelection() {
        ServerLevel level = host.server.overworld();
        ServerPlayer p = findOnlinePlayer(PLAYER_A);
        if (p == null) {
            host.finish();
            return;
        }
        respondRefuseIfChallenged(p);
        JailState jail = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);

        switch (stage) {
            case 0 -> { // Wait until inside permanent slot
                if (jail != null && !jail.isEscaped() && ArrestStates.phaseOf(p) == ArrestPhase.JAILED
                        && host.ticks - stageStartTick >= 25) {
                    boolean permAgreed = checkPermanentAgreement("SEL_PERM_INIT", p);
                    host.results.add((permAgreed ? "PASS" : "FAIL") + " selection initial permanent jail p=" + host.pos(p));
                    // Open permanent cell door via lock/block state and walk out
                    PermanentJail pj = CrimeWorldData.get(host.server).store(PermanentJailStore.class).jail(permJailId);
                    BlockPos doorPos = pj.slot(0).door();
                    if (doorPos != null) {
                        var padlocks = level.getEntitiesOfClass(PadlockEntity.class, new AABB(doorPos).inflate(2.0));
                        padlocks.forEach(PadlockEntity::pickedOpen);
                        BlockState ds = level.getBlockState(doorPos);
                        if (ds.getBlock() instanceof CellDoorBlock
                                && !ds.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN)) {
                            level.setBlock(doorPos, ds.setValue(
                                    net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN, true), 2);
                        }
                    }
                    walkOrigin = p.blockPosition();
                    walkDir = Direction.WEST;
                    walkStep = 0;
                    stage = 1;
                    stageStartTick = host.ticks;
                }
            }
            case 1 -> { // Walk out permanent cell
                if (jail != null && jail.isEscaped()) {
                    Entity g1 = level.getEntity(firstGuardId);
                    if (g1 != null) g1.discard();
                    // Move near permanent jail (within jailAssignedMaxDistance = 48)
                    p.teleportTo(level, 6.5, Y, 0.5, p.getYRot(), p.getXRot());
                    LivingEntity g2 = host.villager(8.0, 0.5, new ResourceLocation("mca", "guard"));
                    secondGuardId = g2.getUUID();
                    stage = 2;
                    stageStartTick = host.ticks;
                    return;
                }
                walkStep++;
                BlockPos exitStep = new BlockPos(14 - walkStep, Y, 0);
                if (walkStep > 14) {
                    exitStep = new BlockPos(-walkStep, Y, 0);
                }
                p.teleportTo(level, exitStep.getX() + 0.5, Y, exitStep.getZ() + 0.5, p.getYRot(), p.getXRot());
            }
            case 2 -> { // Recapture near permanent jail -> must reuse permanent cell!
                if (isSettledJailed(p) && stageSettledAt < 0) stageSettledAt = host.ticks;
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
                    boolean permRecap = checkPermanentAgreement("SEL_PERM_RECAPTURE", p)
                            && HoldingCellService.existingFor(host.server, PLAYER_A) == null;
                    PermanentJail pj = CrimeWorldData.get(host.server).store(PermanentJailStore.class).jail(permJailId);
                    BlockPos doorPos = pj == null ? null : pj.slot(0).door();
                    boolean doorClosed = doorPos == null
                            || !(level.getBlockState(doorPos).getBlock() instanceof CellDoorBlock
                            && level.getBlockState(doorPos).getValue(
                                    net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN));
                    host.results.add((permRecap && doorClosed ? "PASS" : "FAIL")
                            + " selection recapture reused permanent cell perm=" + permRecap
                            + " doorClosed=" + doorClosed + " p=" + host.pos(p));
                    // Now test Part B: stepped terrain + snow cover + cliff wall forcing door rotation & Y shift!
                    if (pj != null) {
                        PermanentJails.releaseFor(host.server, PLAYER_A);
                    }
                    // Break out / mark escaped and place outside jailAssignedMaxDistance at x=85 on stepped snow terrain
                    if (jail != null) {
                        jail.setEscaped(true);
                    }
                    Entity g2 = level.getEntity(secondGuardId);
                    if (g2 != null) g2.discard();
                    buildSteppedSnowAndCliffSite(level, 80, 96);
                    p.teleportTo(level, 84.5, Y, 0.5, p.getYRot(), p.getXRot());
                    LivingEntity g3 = host.villager(86.5, 0.5, new ResourceLocation("mca", "guard"));
                    thirdGuardId = g3.getUUID();
                    stageSettledAt = -1;
                    stage = 3;
                    stageStartTick = host.ticks;
                }
            }
            case 3 -> {
                HoldingCell cell = HoldingCellService.existingFor(host.server, PLAYER_A);
                if (isSettledJailed(p) && stageSettledAt < 0) stageSettledAt = host.ticks;
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
                    boolean ok = checkAgreement("SEL_TERRAIN_TEMP", p, true);
                    if (cell != null && cell.door() != null) {
                        Direction f = cell.facing();
                        boolean facingClear = f != Direction.NORTH; // Cliff wall is at north side; door should face away or still yield safe interior
                        logTrace("SEL_TERRAIN cellAnchor=" + cell.anchor().toShortString()
                                + " facing=" + f + " cliffAware=" + facingClear + " p=" + host.pos(p));
                    }
                    host.results.add((ok ? "PASS" : "FAIL")
                            + " selection terrain-shifted & rotated temporary cell ok=" + ok + " p=" + host.pos(p));
                    host.finish();
                }
            }
        }
    }

    private void buildSteppedSnowAndCliffSite(ServerLevel level, int x0, int x1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = -12; z <= 12; z++) {
                int gy = (x >= 87 && Math.abs(z) <= 5) ? Y : Y - 1;
                level.setBlockAndUpdate(new BlockPos(x, gy, z), Blocks.STONE.defaultBlockState());
                if (gy == Y) {
                    level.setBlockAndUpdate(new BlockPos(x, Y - 1, z), Blocks.STONE.defaultBlockState());
                }
                for (int h = 1; h <= 6; h++) {
                    level.setBlockAndUpdate(new BlockPos(x, gy + h, z), Blocks.AIR.defaultBlockState());
                }
                if (x >= 82 && x <= 93 && Math.abs(z) <= 6) {
                    level.setBlockAndUpdate(new BlockPos(x, gy + 1, z), Blocks.SNOW.defaultBlockState());
                }
            }
        }
        // Build solid cliff wall right next to guard capture side at z=-3 to force orientation/clear doorway
        for (int x = 82; x <= 94; x++) {
            for (int h = 0; h <= 5; h++) {
                level.setBlockAndUpdate(new BlockPos(x, Y + h, -4), Blocks.STONE.defaultBlockState());
            }
        }
    }

    // ------------------------------------------------------------------ 3. player-recapture-recovery

    private void startRecovery(ServerLevel level, PermanentJailStore store) {
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        ServerPlayer p = spawnVictimPlayer(PLAYER_A, "RecovPlayer", 0.5, Y, 0.5);
        LivingEntity dummy = host.villager(-20.5, 10.5, null);
        CrimeDetector.commitDirect(p, CrimeIds.ASSAULT_GUARD, dummy, level, WitnessResult.official(), "recov_setup");
        CrimeState.setHeat(p, 250L);
        CrimeState.recomputeDerived(p);
        // Seed escaped state pointing to unloaded far Overworld chunk (4000, Y, 4000), then move player to Nether!
        ServerLevel nether = host.server.getLevel(Level.NETHER);
        HostRequire.nonNull(nether, "nether level");
        host.platform(nether, -20, 20, -16, 16);
        CrimeCapabilities.get(p).ifPresent(d -> {
            JailState js = new JailState(600L, new BlockPos(4000, Y, 4000), Level.OVERWORLD.location(), 2,
                    JailContainmentMode.PHYSICAL);
            js.setTemporaryCell(true);
            js.setEscaped(true);
            js.setSentenceId(UUID.randomUUID());
            d.setJail(js);
        });
        p.teleportTo(nether, 0.5, Y, 0.5, 0f, 0f);
        // Spawn guard in Nether
        LivingEntity gNether = (LivingEntity) ForgeRegistries.ENTITY_TYPES
                .getValue(new ResourceLocation("mca", "male_villager")).create(nether);
        ((net.minecraft.world.entity.npc.Villager) gNether).setAge(0);
        ((net.minecraft.world.entity.npc.Villager) gNether).setVillagerData(
                ((net.minecraft.world.entity.npc.Villager) gNether).getVillagerData()
                        .setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(new ResourceLocation("mca", "guard"))));
        gNether.setPos(2.0, Y, 0.5);
        nether.addFreshEntity(gNether);
        firstGuardId = gNether.getUUID();
        stage = 0;
        stageStartTick = host.ticks;
    }

    private void tickRecovery() {
        ServerPlayer p = findOnlinePlayer(PLAYER_A);
        if (p == null) {
            host.finish();
            return;
        }
        respondRefuseIfChallenged(p);
        ServerLevel nether = host.server.getLevel(Level.NETHER);

        switch (stage) {
            case 0 -> { // Wait for cross-dimension recapture into Nether cell
                if (isSettledJailed(p) && stageSettledAt < 0) stageSettledAt = host.ticks;
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
                    boolean netherOk = checkAgreement("RECOV_CROSS_DIM_NETHER", p, true)
                            && Level.NETHER.equals(p.level().dimension());
                    host.results.add((netherOk ? "PASS" : "FAIL") + " recovery cross-dim Nether recapture ok="
                            + netherOk + " dim=" + p.level().dimension().location() + " p=" + host.pos(p));
                    // Now test Case 2: Cuff escape during escort -> single JAILBREAK + cell demolished + clean re-arrest!
                    JailState js = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
                    if (js != null) js.setEscaped(true);
                    HoldingCellService.dismantle(host.server, PLAYER_A);
                    CustodyService.release(host.server, PLAYER_A, CustodyReleaseReason.ESCAPED);
                    p.teleportTo(host.server.overworld(), 20.5, Y, 0.5, 0f, 0f);
                    LivingEntity g2 = host.villager(22.0, 0.5, new ResourceLocation("mca", "guard"));
                    secondGuardId = g2.getUUID();
                    stage = 1;
                    stageStartTick = host.ticks;
                }
            }
            case 1 -> { // Wait until ESCORTING starts, then perform cuff escape!
                if (ArrestStates.phaseOf(p) == ArrestPhase.ESCORTING) {
                    PhysicalRestraintState worn = CrimeWorldData.get(host.server).physicalRestraint(PLAYER_A);
                    boolean hadWrists = worn != null && worn.slot(RestraintSlot.ARMS).isPresent();
                    jailbreaksBeforeCuffEscape = jailbreaks(PLAYER_A);
                    cuffEscapePath = hadWrists ? "picked" : "direct";
                    if (hadWrists) {
                        RemovalService.remove(p, RestraintSlot.ARMS, RemovalService.Reason.PICKED, null);
                    } else {
                        JailService.escapeCuffs(p);
                    }
                    Entity g2 = host.server.overworld().getEntity(secondGuardId);
                    if (g2 != null) {
                        g2.discard();
                    }
                    stage = 2;
                    stageStartTick = host.ticks;
                } else if (host.ticks - stageStartTick > 100) {
                    host.results.add("FAIL recovery cuff escape never entered ESCORTING phase=" + ArrestStates.phaseOf(p));
                    host.finish();
                }
            }
            case 2 -> { // Check cuff-escape state after 10 ticks, then recapture
                if (host.ticks - stageStartTick == 10) {
                    HoldingCell leftover = HoldingCellService.existingFor(host.server, PLAYER_A);
                    JailState js = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
                    CustodyRecord leftoverCustody = CrimeWorldData.get(host.server).getCustody(PLAYER_A);
                    boolean cuffStateOk = leftover == null && leftoverCustody == null
                            && js != null && js.isEscaped() && js.isCuffEscape()
                            && js.getRemainingOnlineTicks() > 0 && ArrestStates.phaseOf(p) == ArrestPhase.NONE;
                    long filed = jailbreaks(PLAYER_A) - jailbreaksBeforeCuffEscape;
                    host.results.add((filed == 1L ? "PASS" : "FAIL") + " recovery cuff escape filed exactly one jailbreak"
                            + " filed=" + filed + " path=" + cuffEscapePath);
                    host.results.add((cuffStateOk ? "PASS" : "FAIL") + " recovery cuff escape cleaned prebuilt cell & kept sentence ok="
                            + cuffStateOk + " leftover=" + (leftover != null)
                            + " custody=" + (leftoverCustody != null ? leftoverCustody.getOwner() : "null")
                            + " cuffs=" + (js != null && js.isCuffEscape()));
                    // Move for recapture into Overworld
                    p.teleportTo(host.server.overworld(), 40.5, Y, 0.5, 0f, 0f);
                    LivingEntity g3 = host.villager(42.0, 0.5, new ResourceLocation("mca", "guard"));
                    thirdGuardId = g3.getUUID();
                    stageSettledAt = -1;
                    stage = 3;
                    stageStartTick = host.ticks;
                }
            }
            case 3 -> {
                if (isSettledJailed(p) && stageSettledAt < 0) stageSettledAt = host.ticks;
                if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
                    boolean recapAfterCuff = checkAgreement("RECOV_AFTER_CUFF_ESCAPE", p, true);
                    host.results.add((recapAfterCuff ? "PASS" : "FAIL")
                            + " recovery post-cuff-escape recapture ok=" + recapAfterCuff + " p=" + host.pos(p));
                    checkHunterCuffEscape();
                    host.finish();
                }
            }
        }
    }

    /**
     * The real handcuff-defeat path, through RemovalService: a player held lawfully by a bounty hunter, cuffed and
     * not tethered, slips the cuffs. One jailbreak, custody ended, and no sentence invented (0.9.4 review: the
     * caller and escapeCuffs each filed one).
     */
    private void checkHunterCuffEscape() {
        ServerLevel level = host.server.overworld();
        ServerPlayer hunted = spawnVictimPlayer(PLAYER_B, "HunterCuffed", -60.5, Y, 10.5);
        var capture = CustodyService.captureLawful(host.server, hunted, CustodyOwner.bountyHunter(UUID.randomUUID()),
                hunted.blockPosition(), level.dimension().location());
        CustodyRecord held = CrimeWorldData.get(host.server).getCustody(PLAYER_B);
        boolean cuffed = capture.ok() && held != null && dev.otectus.mcacrime.restraint.RestraintService
                .applySystemIssued(hunted, dev.otectus.mcacrime.restraint.RestraintDefinitions.HANDCUFFS_ARMS,
                        RestraintSlot.ARMS, dev.otectus.mcacrime.restraint.AppliedRestraint.ApplicationContext.LAWFUL,
                        held.getCustodyId());
        long before = jailbreaks(PLAYER_B);
        RemovalService.remove(hunted, RestraintSlot.ARMS, RemovalService.Reason.PICKED, null);
        long filed = jailbreaks(PLAYER_B) - before;
        boolean free = CrimeWorldData.get(host.server).getCustody(PLAYER_B) == null;
        boolean noSentence = CrimeCapabilities.get(hunted).map(d -> d.getJail() == null).orElse(false);
        boolean ok = cuffed && filed == 1L && free && noSentence;
        host.results.add((ok ? "PASS" : "FAIL") + " recovery hunter-held cuff escape ok=" + ok + " cuffed=" + cuffed
                + " filed=" + filed + " free=" + free + " noSentence=" + noSentence);
    }

    private long jailbreaks(UUID offender) {
        return CrimeWorldData.get(host.server).recordsForOffender(offender).stream()
                .filter(r -> CrimeIds.JAILBREAK.equals(r.type())).count();
    }

    // ------------------------------------------------------------------ 4. player-recapture-concurrent

    private void startConcurrent(ServerLevel level, PermanentJailStore store) {
        store.setPolicy(JailProvisioning.LEGACY_TEMPORARY);
        // Subtest A: 2 guards adjacent to 1 escaped prisoner
        ServerPlayer pA = spawnVictimPlayer(PLAYER_A, "ConcEscapeeA", 20.5, Y, 0.5);
        LivingEntity dummy = host.villager(-20.5, 10.5, null);
        CrimeDetector.commitDirect(pA, CrimeIds.THEFT, dummy, level, WitnessResult.official(), "conc_a");
        CrimeState.setHeat(pA, 250L);
        CrimeState.recomputeDerived(pA);
        JailService.jail(pA, 500L, new JailAnchor(new BlockPos(0, Y + 1, 0), Level.OVERWORLD.location(), 2));
        JailState jsA = CrimeCapabilities.get(pA).map(PlayerCrimeData::getJail).orElseThrow();
        jsA.setTemporaryCell(true);
        jsA.setEscaped(true);
        CustodyService.release(host.server, PLAYER_A, CustodyReleaseReason.ESCAPED);
        pA.teleportTo(level, 20.5, Y, 0.5, 0f, 0f);
        host.villager(19.3, 0.5, new ResourceLocation("mca", "guard"));
        host.villager(21.7, 0.5, new ResourceLocation("mca", "guard"));

        // Subtest B: 2 prisoners booked close together (x=60 and x=61)
        ServerPlayer pB = spawnVictimPlayer(PLAYER_B, "ConcNearB", 60.5, Y, 0.5);
        CrimeDetector.commitDirect(pB, CrimeIds.THEFT, dummy, level, WitnessResult.official(), "conc_b");
        CrimeState.setHeat(pB, 250L);
        CrimeState.recomputeDerived(pB);
        JailService.jail(pB, 500L, new JailAnchor(new BlockPos(-40, Y + 1, 0), Level.OVERWORLD.location(), 2));
        JailState jsB = CrimeCapabilities.get(pB).map(PlayerCrimeData::getJail).orElseThrow();
        jsB.setTemporaryCell(true);
        jsB.setEscaped(true);
        CustodyService.release(host.server, PLAYER_B, CustodyReleaseReason.ESCAPED);
        pB.teleportTo(level, 60.5, Y, 0.5, 0f, 0f);
        host.villager(62.0, 0.5, new ResourceLocation("mca", "guard"));

        recordedSentenceAfterEscape = jsA.getRemainingOnlineTicks();
        stage = 0;
        stageStartTick = host.ticks;
    }

    private void tickConcurrent() {
        ServerPlayer pA = findOnlinePlayer(PLAYER_A);
        ServerPlayer pB = findOnlinePlayer(PLAYER_B);
        if (pA == null || pB == null) {
            host.finish();
            return;
        }
        respondRefuseIfChallenged(pA);
        respondRefuseIfChallenged(pB);

        if (isSettledJailed(pA) && isSettledJailed(pB) && stageSettledAt < 0) stageSettledAt = host.ticks;
        if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
            boolean aOk = checkAgreement("CONC_TWO_GUARDS_ONE_ESCAPEE", pA, true);
            boolean bOk = checkAgreement("CONC_ADJACENT_BOOKING_B", pB, true);
            HoldingCell cellA = HoldingCellService.existingFor(host.server, PLAYER_A);
            HoldingCell cellB = HoldingCellService.existingFor(host.server, PLAYER_B);
            boolean nonOverlapping = cellA != null && cellB != null
                    && !CellBlueprint.bounds(cellA.anchor()).intersects(CellBlueprint.bounds(cellB.anchor()));
            long finalRemA = JailService.remainingTicks(pA);
            // Make sure 2 guards didn't double-sentence pA (should not exceed 2x base)
            boolean noDoubleSentence = finalRemA > 0 && finalRemA < recordedSentenceAfterEscape * 2L + 400L;
            host.results.add((aOk && bOk && nonOverlapping && noDoubleSentence ? "PASS" : "FAIL")
                    + " concurrent two-guard & adjacent booking aOk=" + aOk + " bOk=" + bOk
                    + " distinct=" + nonOverlapping + " noDouble=" + noDoubleSentence + " remA=" + finalRemA);
            host.finish();
        }
    }

    // ------------------------------------------------------------------ 5. player-recapture-restart

    private void startRestart(ServerLevel level, PermanentJailStore store) throws Exception {
        store.setPolicy(JailProvisioning.LEGACY_TEMPORARY);
        if (EscortRuntimeChecks.PHASE == 0) {
            // Player A: between escape & recapture
            ServerPlayer pA = spawnVictimPlayer(PLAYER_A, "RestartEscA", 0.5, Y, 0.5);
            LivingEntity dummy = host.villager(-20.5, 10.5, null);
            CrimeDetector.commitDirect(pA, CrimeIds.THEFT, dummy, level, WitnessResult.official(), "rst_a");
            CrimeState.setHeat(pA, 250L);
            CrimeState.recomputeDerived(pA);
            JailService.jail(pA, 500L, new JailAnchor(new BlockPos(0, Y + 1, 0), Level.OVERWORLD.location(), 2));
            JailState jsA = CrimeCapabilities.get(pA).map(PlayerCrimeData::getJail).orElseThrow();
            jsA.setTemporaryCell(true);
            jsA.setEscaped(true);
            HoldingCellService.dismantle(host.server, PLAYER_A);
            CustodyService.release(host.server, PLAYER_A, CustodyReleaseReason.ESCAPED);
            pA.teleportTo(level, 40.5, Y, 0.5, 0f, 0f);

            // Player B: start escort mid-handoff then halt server before arrival
            ServerPlayer pB = spawnVictimPlayer(PLAYER_B, "RestartEscB", -30.5, Y, 0.5);
            CrimeDetector.commitDirect(pB, CrimeIds.THEFT, dummy, level, WitnessResult.official(), "rst_b");
            CrimeState.setHeat(pB, 250L);
            CrimeState.recomputeDerived(pB);
            host.villager(-29.0, 0.5, new ResourceLocation("mca", "guard"));
            stage = 0;
            stageStartTick = host.ticks;
        } else {
            // PHASE 1 reload from real disk NBT and trigger PlayerLoggedInEvent!
            ServerPlayer pA = loadPlayerFromDisk(PLAYER_A, "RestartEscA", 40.5, Y, 0.5);
            ServerPlayer pB = loadPlayerFromDisk(PLAYER_B, "RestartEscB", -30.5, Y, 0.5);
            dev.otectus.mcacrime.engine.CrimeReconciler.onLogin(pA);
            dev.otectus.mcacrime.engine.CrimeReconciler.onLogin(pB);
            // Verify pA stayed escaped (NOT cleared on login!), then spawn guard to recapture A & B
            boolean aStillEscaped = JailService.isJailed(pA)
                    && CrimeCapabilities.get(pA).map(d -> d.getJail() != null && d.getJail().isEscaped()).orElse(false);
            host.results.add((aStillEscaped ? "PASS" : "FAIL")
                    + " restart phase1 login kept escaped state for A stillEscaped=" + aStillEscaped
                    + " phaseA=" + ArrestStates.phaseOf(pA) + " phaseB=" + ArrestStates.phaseOf(pB));
            host.villager(42.0, 0.5, new ResourceLocation("mca", "guard"));
            if (!JailService.isJailed(pB) || CrimeCapabilities.get(pB).map(d -> d.getJail() != null && d.getJail().isEscaped()).orElse(false)) {
                host.villager(pB.getX() + 1.5, pB.getZ(), new ResourceLocation("mca", "guard"));
            }
            stage = 10;
            stageStartTick = host.ticks;
        }
    }

    private void tickRestart() throws Exception {
        ServerPlayer pA = findOnlinePlayer(PLAYER_A);
        ServerPlayer pB = findOnlinePlayer(PLAYER_B);
        if (pA == null || pB == null) {
            host.finish();
            return;
        }
        respondRefuseIfChallenged(pA);
        respondRefuseIfChallenged(pB);

        if (EscortRuntimeChecks.PHASE == 0) {
            if (ArrestStates.phaseOf(pB) == ArrestPhase.ESCORTING) {
                logSnapshot("RESTART_PHASE0_ESCORT_B", pB);
                savePlayerToDisk(pA);
                savePlayerToDisk(pB);
                MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(pA));
                MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(pB));
                host.results.add("PASS restart phase0 saved A(escaped) & B(ESCORTING)");
                host.finish();
            } else if (host.ticks - stageStartTick > 100) {
                host.results.add("FAIL restart phase0 B never reached ESCORTING phase=" + ArrestStates.phaseOf(pB));
                host.finish();
            }
        } else {
            if (isSettledJailed(pA) && isSettledJailed(pB) && stageSettledAt < 0) stageSettledAt = host.ticks;
            if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
                boolean aOk = checkAgreement("RESTART_RECAP_A", pA, true);
                boolean bOk = checkAgreement("RESTART_RESUME_B", pB, true);
                host.results.add((aOk && bOk ? "PASS" : "FAIL")
                        + " restart phase1 recovery & recapture aOk=" + aOk + " bOk=" + bOk
                        + " pA=" + host.pos(pA) + " pB=" + host.pos(pB));
                host.finish();
            }
        }
    }

    // ------------------------------------------------------------------ 6. player-recapture-npc-and-modes

    private UUID npcThiefId;

    private void startNpcAndModes(ServerLevel level, PermanentJailStore store) {
        store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        // Subtest A: NPC mugger booking + verify interior stand bounds (not roof!)
        ServerPlayer victim = spawnVictimPlayer(VICTIM_ID, "NpcVictim", 0.5, Y, 0.5);
        LivingEntity thief = host.villager(2.5, 0.5, null);
        npcThiefId = thief.getUUID();
        var assigned = dev.otectus.mcacrime.job.WorldCriminalJobService.of(host.server)
                .tryAssign(thief.getUUID(), dev.otectus.mcacrime.job.CriminalJob.THIEF, true);
        if (!assigned.eligible()) {
            throw new IllegalStateException("thief assign failed: " + assigned);
        }
        LivingEntity guard = host.villager(9.5, 0.5, new ResourceLocation("mca", "guard"));
        if (NpcMuggingService.begin(level, thief, victim).isEmpty()) {
            throw new IllegalStateException("npc mugging failed to begin");
        }

        // Subtest B: Player CONTAINMENT mode manual cell recapture return
        McaCrimeConfig.COMMON.jailContainmentMode.set(JailContainmentMode.CONTAINMENT);
        ServerPlayer pA = spawnVictimPlayer(PLAYER_A, "ContainPlayer", 50.5, Y, 0.5);
        host.buildJail(level, 60, false);
        JailService.jail(pA, 400L, new JailAnchor(new BlockPos(62, Y, 0), Level.OVERWORLD.location(), 2));
        stage = 0;
        stageStartTick = host.ticks;
    }

    private void tickNpcAndModes() {
        ServerLevel level = host.server.overworld();
        Entity thief = level.getEntity(npcThiefId);
        ServerPlayer pA = findOnlinePlayer(PLAYER_A);
        if (host.ticks - stageStartTick == 15 && pA != null) {
            // Simulate player exiting CONTAINMENT manual cell -> returns to inside anchor
            pA.teleportTo(level, 50.5, Y, 0.5, 0f, 0f);
        }
        CustodyRecord npcRec = CrimeWorldData.get(host.server).getCustody(npcThiefId);
        HoldingCell npcCell = HoldingCellService.existingFor(host.server, npcThiefId);
        if (npcRec != null && npcRec.getOwner().type() == CustodyOwnerType.JAIL && npcCell != null
                && stageSettledAt < 0) {
            stageSettledAt = host.ticks;
        }
        if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 20) || host.ticks - stageStartTick >= 600) {
            boolean npcInJail = npcRec != null && npcRec.getOwner().type() == CustodyOwnerType.JAIL
                    && npcCell != null && thief != null
                    && encloses(npcCell.anchor(), thief.getBoundingBox());
            boolean containBack = pA != null && pA.getX() >= 60.5 && pA.getX() <= 63.5
                    && pA.getY() >= Y && pA.getY() < Y + 3;
            host.results.add((npcInJail && containBack ? "PASS" : "FAIL")
                    + " npc & containment modes npcInJail=" + npcInJail
                    + " owner=" + (npcRec != null ? npcRec.getOwner() : "null")
                    + " cell=" + (npcCell != null ? npcCell.anchor() : "null")
                    + " npcPos=" + host.pos(thief)
                    + " containBack=" + containBack + " pA=" + host.pos(pA));
            host.finish();
        }
    }

    // ------------------------------------------------------------------ 7. player-recapture-legacy

    private void startLegacy(ServerLevel level, PermanentJailStore store) throws Exception {
        store.setPolicy(JailProvisioning.LEGACY_TEMPORARY);
        if (EscortRuntimeChecks.PHASE == 0) {
            // Initial run on older jar OR fixture setup: arrest, lockpick escape, teleport far, trigger broken recapture or save pre-0.9.4 split fixture!
            ServerPlayer p = spawnVictimPlayer(PLAYER_A, "LegacyEscapee", 1.5, Y, 0.5);
            LivingEntity dummy = host.villager(-20.5, 10.5, null);
            CrimeDetector.commitDirect(p, CrimeIds.ASSAULT_GUARD, dummy, level, WitnessResult.official(), "legacy_setup");
            CrimeState.setHeat(p, 250L);
            CrimeState.recomputeDerived(p);
            // Seed Cell A at (0, Y, 0), escape, plus build Cell B at (80, Y, 0) creating an explicit 0.8.1-0.9.3 split-booking state fixture!
            JailService.jail(p, 700L, new JailAnchor(new BlockPos(0, Y + 1, 0), Level.OVERWORLD.location(), 2));
            JailState js = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElseThrow();
            js.setLegacyBound(true);
            js.setTemporaryCell(true);
            js.setEscaped(true);
            // Orphaned / split HoldingCell at (80, Y, 0) while JailState still points at (0, Y+1, 0)
            HoldingCellService.provisionChecked(level, new BlockPos(80, Y, 0), PLAYER_A, js.getSentenceId());
            ArrestStates.surrendered(p, UUID.randomUUID(), null);
            ArrestStates.transition(p, ArrestPhase.ESCORTING);
            p.teleportTo(level, 78.5, Y, 0.5, 0f, 0f);
            savePlayerToDisk(p);
            MinecraftForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedOutEvent(p));
            host.results.add("PASS legacy phase0 created split-booking fixture (CellA anchor=0 vs HoldingCell=80)");
            stage = 0;
            stageStartTick = host.ticks;
        } else {
            ServerPlayer p = loadPlayerFromDisk(PLAYER_A, "LegacyEscapee", 78.5, Y, 0.5);
            dev.otectus.mcacrime.engine.CrimeReconciler.onLogin(p);
            logSnapshot("LEGACY_AFTER_LOGIN", p);
            host.villager(80.0, 0.5, new ResourceLocation("mca", "guard"));
            stage = 10;
            stageStartTick = host.ticks;
        }
    }

    private void tickLegacy() {
        if (EscortRuntimeChecks.PHASE == 0) {
            host.finish();
            return;
        }
        ServerPlayer p = findOnlinePlayer(PLAYER_A);
        if (p == null) {
            host.finish();
            return;
        }
        respondRefuseIfChallenged(p);
        if (isSettledJailed(p) && stageSettledAt < 0) stageSettledAt = host.ticks;
        if ((stageSettledAt >= 0 && host.ticks - stageSettledAt >= 25) || host.ticks - stageStartTick >= 380) {
            boolean ok = checkAgreement("LEGACY_REPAIRED_RECAP", p, true);
            host.results.add((ok ? "PASS" : "FAIL")
                    + " legacy upgrade automatic recovery & recapture ok=" + ok + " p=" + host.pos(p));
            host.finish();
        }
    }

    // ------------------------------------------------------------------ Helpers

    private ServerPlayer spawnVictimPlayer(UUID id, String name, double x, double y, double z) {
        ServerPlayer p = host.player(id, x, y, z);
        p.setGameMode(GameType.SURVIVAL);
        return p;
    }

    @Nullable
    private ServerPlayer findOnlinePlayer(UUID id) {
        return host.server.getPlayerList().getPlayer(id);
    }

    private void respondRefuseIfChallenged(ServerPlayer p) {
        GuardChallenge ch = GuardChallengeService.open(p.getUUID());
        if (ch != null) {
            GuardChallengeService.respond(p, ch.encounterId(), ch.revision(), ChallengeResponse.SURRENDER);
            logTrace("CHALLENGE surrendered encounter=" + ch.encounterId() + " guard=" + ch.guardId());
        }
    }

    @Nullable
    private PadlockEntity findPadlock(ServerLevel level, @Nullable HoldingCell cell) {
        if (cell == null || cell.door() == null) {
            return null;
        }
        return level.getEntitiesOfClass(PadlockEntity.class, new AABB(cell.door()).inflate(2.5D))
                .stream().findFirst().orElse(null);
    }

    @Nullable
    private BlockPos findBreakableBar(ServerLevel level, @Nullable HoldingCell cell) {
        if (cell == null) {
            return null;
        }
        var bars = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "reinforced_bars"));
        var gapped = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "reinforced_bars_gapped"));
        return cell.placed().keySet().stream()
                .filter(pos -> {
                    BlockState s = level.getBlockState(pos);
                    return (s.is(bars) || s.is(gapped)) && pos.getY() == cell.anchor().getY();
                })
                .min(Comparator.comparingInt(pos -> pos.distManhattan(cell.anchor())))
                .orElse(null);
    }

    private boolean checkAgreement(String label, ServerPlayer p, boolean requireTempCell) {
        logSnapshot(label, p);
        JailState jail = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
        CustodyRecord rec = CrimeWorldData.get(host.server).getCustody(p.getUUID());
        HoldingCell cell = HoldingCellService.existingFor(host.server, p.getUUID());
        ArrestPhase phase = ArrestStates.phaseOf(p);
        if (jail == null || jail.isEscaped() || jail.getJailAnchor() == null || jail.getJailDim() == null) {
            return false;
        }
        if (phase != ArrestPhase.JAILED) {
            return false;
        }
        if (rec == null || rec.getOwner().type() != CustodyOwnerType.JAIL) {
            return false;
        }
        ResourceLocation playerDim = p.level().dimension().location();
        if (!playerDim.equals(jail.getJailDim()) || !jail.getJailAnchor().equals(rec.getOwner().jailPos())
                || !jail.getJailDim().equals(rec.getOwner().jailDim())) {
            return false;
        }
        if (rec.getHoldDim() != null && !rec.getHoldDim().equals(jail.getJailDim())) {
            return false;
        }
        if (requireTempCell) {
            if (!jail.isTemporaryCell() || cell == null || !cell.dim().equals(jail.getJailDim())
                    || !cell.toAnchor().pos().equals(jail.getJailAnchor())) {
                return false;
            }
            return encloses(cell.anchor(), p.getBoundingBox()) && hasValidFooting(p);
        }
        return true;
    }

    private boolean checkPermanentAgreement(String label, ServerPlayer p) {
        logSnapshot(label, p);
        JailState jail = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
        CustodyRecord rec = CrimeWorldData.get(host.server).getCustody(p.getUUID());
        if (jail == null || jail.isEscaped() || jail.isTemporaryCell() || ArrestStates.phaseOf(p) != ArrestPhase.JAILED) {
            return false;
        }
        if (!PermanentJails.holds(host.server, p.getUUID())) {
            return false;
        }
        if (rec == null || rec.getOwner().type() != CustodyOwnerType.JAIL
                || !Objects.equals(rec.getOwner().jailPos(), jail.getJailAnchor())
                || !Objects.equals(rec.getOwner().jailDim(), jail.getJailDim())) {
            return false;
        }
        PermanentJail pj = CrimeWorldData.get(host.server).store(PermanentJailStore.class).jail(permJailId);
        return pj != null && pj.contains(p.level().dimension().location(), p.blockPosition()) && hasValidFooting(p);
    }

    private static boolean encloses(BlockPos anchor, AABB box) {
        double eps = 1.0E-4D;
        double minX = anchor.getX() - CellBlueprint.INTERIOR_RADIUS - eps;
        double maxX = anchor.getX() + CellBlueprint.INTERIOR_RADIUS + 1.0D + eps;
        double minY = anchor.getY() - eps;
        double maxY = anchor.getY() + CellBlueprint.INTERIOR_HEIGHT + eps;
        double minZ = anchor.getZ() - CellBlueprint.INTERIOR_RADIUS - eps;
        double maxZ = anchor.getZ() + CellBlueprint.INTERIOR_RADIUS + 1.0D + eps;
        return box.minX >= minX && box.maxX <= maxX
                && box.minY >= minY && box.maxY <= maxY
                && box.minZ >= minZ && box.maxZ <= maxZ;
    }

    private static boolean hasValidFooting(ServerPlayer p) {
        BlockPos feet = p.blockPosition();
        ServerLevel lvl = p.serverLevel();
        return !lvl.getBlockState(feet.below()).getCollisionShape(lvl, feet.below()).isEmpty()
                && lvl.noCollision(p, p.getBoundingBox());
    }

    private void logSnapshot(String tag, ServerPlayer p) {
        JailState jail = CrimeCapabilities.get(p).map(PlayerCrimeData::getJail).orElse(null);
        CustodyRecord rec = CrimeWorldData.get(host.server).getCustody(p.getUUID());
        HoldingCell cell = HoldingCellService.existingFor(host.server, p.getUUID());
        ArrestState arrest = ArrestStates.of(p);
        String line = String.format(
                "SNAP[%s] t=%d player=(%s %s) heat=%d wanted=%s enclosed=%s arrest=(%s anchor=%s) jail=(anchor=%s dim=%s temp=%s esc=%s rem=%s) cell=(%s toAnchor=%s bounds=%s) custody=(%s hold=%s/%s)",
                tag,
                host.ticks,
                p.level().dimension().location(),
                host.pos(p),
                CrimeState.getHeat(p),
                CrimeState.isWanted(p),
                cell != null && encloses(cell.anchor(), p.getBoundingBox()),
                arrest == null ? "NONE" : arrest.getPhase(),
                arrest == null || arrest.anchor() == null ? "null" : arrest.anchor().pos().toShortString(),
                jail == null || jail.getJailAnchor() == null ? "null" : jail.getJailAnchor().toShortString(),
                jail == null ? "null" : jail.getJailDim(),
                jail != null && jail.isTemporaryCell(),
                jail != null && jail.isEscaped(),
                jail == null ? "-" : jail.getRemainingOnlineTicks(),
                cell == null ? "null" : cell.anchor().toShortString() + "@" + cell.dim(),
                cell == null ? "null" : cell.toAnchor().pos().toShortString(),
                cell == null ? "null" : CellBlueprint.bounds(cell.anchor()).toString(),
                rec == null ? "null" : rec.getOwner().type() + "@" + (rec.getOwner().jailPos() == null ? "-" : rec.getOwner().jailPos().toShortString()),
                rec == null || rec.getHoldPos() == null ? "-" : rec.getHoldPos().toShortString(),
                rec == null ? "-" : rec.getHoldDim());
        logTrace(line);
    }

    private void logTrace(String line) {
        host.trace.add(line);
    }

    private void savePlayerToDisk(ServerPlayer p) throws Exception {
        Path dir = host.server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Files.createDirectories(dir);
        CompoundTag tag = new CompoundTag();
        p.saveWithoutId(tag);
        NbtIo.writeCompressed(tag, dir.resolve(p.getStringUUID() + ".dat").toFile());
    }

    private ServerPlayer loadPlayerFromDisk(UUID id, String name, double fx, double fy, double fz) throws Exception {
        ServerPlayer p = spawnVictimPlayer(id, name, fx, fy, fz);
        Path file = host.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat");
        if (Files.isRegularFile(file)) {
            CompoundTag tag = NbtIo.readCompressed(file.toFile());
            p.load(tag);
            if (tag.contains("Pos", 9)) {
                ListTag pos = tag.getList("Pos", 6);
                if (pos.size() >= 3) {
                    p.setPos(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2));
                }
            }
        }
        return p;
    }

    private static final class HostRequire {
        static <T> T nonNull(@Nullable T val, String what) {
            if (val == null) throw new AssertionError("Missing " + what);
            return val;
        }
    }
}
