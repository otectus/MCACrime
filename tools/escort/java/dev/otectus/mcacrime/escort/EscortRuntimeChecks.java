package dev.otectus.mcacrime.escort;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcacrime.captivity.CustodyOwnerType;
import dev.otectus.mcacrime.captivity.CustodyRecord;
import dev.otectus.mcacrime.facility.JailProvisioning;
import dev.otectus.mcacrime.facility.PermanentJailStore;
import dev.otectus.mcacrime.job.CriminalJob;
import dev.otectus.mcacrime.job.WorldCriminalJobService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Multi-tick NPC arrest observation on a production dedicated server (0.9.3 escort report).
 *
 * <p>Scenario and phase come from {@code -Descort.scenario} and {@code -Descort.phase}. Phase 0 builds the
 * fixture and starts a real NPC mugging next to a guard; everything after that is the mod's own detection,
 * pursuit, arrest, escort and confinement, observed every 20 ticks into {@code escort-trace.txt}. A later
 * phase reopens the same world and observes what an interrupted custody does after a restart.
 *
 * <p>Scenarios: {@code permanent} (a registered player-built jail 28 blocks away), {@code temporary} (no jail,
 * PREFER_PERMANENT with the emergency fallback), {@code legacy} (no jail, LEGACY_TEMPORARY), {@code blocked}
 * (a registered jail on an island nobody can walk to), {@code restart} (permanent, the server stops
 * mid-escort; phase 1 observes the reload), {@code nodoor} (permanent jail whose only way in is a closed cell
 * door).
 */
@Mod("crime_escort_checks")
public final class EscortRuntimeChecks {
    static final int Y = 100;
    static final String SCENARIO = System.getProperty("escort.scenario", "permanent");
    static final int PHASE = Integer.getInteger("escort.phase", 0);
    static final int DEADLINE = Integer.getInteger("escort.deadline", 2400);
    /** For {@code restart}: stop phase 0 this many ticks after the escort starts. */
    private static final int STOP_AFTER_ESCORT = Integer.getInteger("escort.stopAfter", 60);
    /** Day time to set before the mugging; -1 leaves the clock alone. 13000 is dusk, 18000 midnight. */
    private static final long TIME_OF_DAY = Long.getLong("escort.time", -1L);
    /** What happens to the prisoner 40 ticks after confinement: none, kill, or release (an operator's /crime release). */
    private static final String AFTER = System.getProperty("escort.after", "none");
    private int afterAt = -1;
    private net.minecraft.nbt.CompoundTag unloadedThief;

    MinecraftServer server;
    int ticks;
    boolean finished;
    final List<String> results = new ArrayList<>();
    final List<String> trace = new ArrayList<>();
    final Map<String, UUID> fixtures = new HashMap<>();
    final Map<UUID, List<String>> told = new HashMap<>();
    private final RecaptureRuntimeChecks recapture = new RecaptureRuntimeChecks(this);
    private final StressAndPolicyRuntimeChecks stressAndPolicy = new StressAndPolicyRuntimeChecks(this);
    private BlockPos stand;
    private int arrestedAt = -1;
    private int confinedAt = -1;
    private int escortStartTick = -1;
    private double thiefTravelled;
    private double lastThiefX = Double.NaN, lastThiefZ;
    private double distanceAtArrest = Double.NaN;
    private String lastOwner = "";

    public EscortRuntimeChecks() {
        MinecraftForge.EVENT_BUS.addListener(this::start);
        MinecraftForge.EVENT_BUS.addListener(this::tick);
    }

    private void start(ServerStartedEvent e) {
        server = e.getServer();
    }

    private void tick(TickEvent.ServerTickEvent e) {
        if (server == null || finished || e.phase != TickEvent.Phase.END) return;
        ticks++;
        try {
            if (SCENARIO.startsWith("player-recapture")) {
                recapture.tick();
                return;
            }
            if (SCENARIO.equals("placement-stress") || SCENARIO.equals("custody-097")) {
                stressAndPolicy.tick();
                return;
            }
            if (ticks == 20) {
                if (PHASE == 0) setup(); else reload();
            } else if (ticks > 20) {
                observe();
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            results.add("FAIL " + failure);
            finish();
        }
    }

    // ------------------------------------------------------------------ fixture

    private void setup() throws Exception {
        ServerLevel level = server.overworld();
        // Shorter mugging window so the guard reaches the thief inside the attempt, not after it.
        platform(level, SCENARIO.startsWith("village") ? -44 : -12, 60, SCENARIO.startsWith("village") ? -44 : -14,
                SCENARIO.startsWith("village") ? 44 : 14);
        PermanentJailStore store = CrimeWorldData.get(server).store(PermanentJailStore.class);
        store.setAutoCommission(false);
        switch (SCENARIO) {
            case "legacy", "village-temp" -> store.setPolicy(JailProvisioning.LEGACY_TEMPORARY);
            default -> store.setPolicy(JailProvisioning.PREFER_PERMANENT);
        }
        if (List.of("permanent", "restart", "nodoor", "blocked").contains(SCENARIO)) {
            int x0 = SCENARIO.equals("blocked") ? 44 : 30;
            if (SCENARIO.equals("blocked")) {
                // An island: a two-block air moat all round, so no path reaches the jail.
                for (int x = x0 - 4; x <= x0 + 9; x++) for (int z = -8; z <= 8; z++) {
                    boolean moat = x <= x0 - 2 || x >= x0 + 7 || z <= -6 || z >= 6;
                    if (moat && (x <= x0 - 2 && x >= x0 - 4 || x >= x0 + 7 || z <= -6 || z >= 6)) {
                        for (int h = -1; h <= 4; h++) level.setBlockAndUpdate(new BlockPos(x, Y + h, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            buildJail(level, x0, !SCENARIO.equals("nodoor"));
            String command = "crime facility register " + x0 + " " + Y + " -2 " + (x0 + 4) + " " + (Y + 3) + " 2 escortjail";
            int code = server.getCommands().getDispatcher().execute(command, server.createCommandSourceStack());
            var jails = store.jails();
            require(code > 0 && jails.size() == 1, "jail registration via '" + command + "' returned " + code + ", jails=" + jails.size());
            stand = jails.get(0).slots().get(0).stand();
            results.add("NOTE jail registered: slots=" + jails.get(0).slots().size() + " stand=" + stand.toShortString()
                    + " entrance=" + jails.get(0).entrance().toShortString() + " door=" + jails.get(0).slots().get(0).door());
        }
        if (TIME_OF_DAY >= 0) level.setDayTime(TIME_OF_DAY);
        if (SCENARIO.equals("commissioned") || SCENARIO.equals("commissioned-far") || SCENARIO.equals("restart-commissioned")) {
            // The exact blueprint a new world's village gets: oak entrance, corridor, iron cell doors in bars.
            int cx = SCENARIO.equals("commissioned-far") ? 52 : 30;
            var outcome = dev.otectus.mcacrime.facility.JailCommissioning.commission(level, -1, new BlockPos(cx, Y, 0), "escortjail");
            require(outcome.jail() != null, "commissioning refused: " + outcome);
            var jail = outcome.jail();
            stand = jail.slots().get(0).stand();
            results.add("NOTE jail commissioned: slots=" + jail.slots().size() + " stand=" + stand.toShortString()
                    + " entrance=" + jail.entrance().toShortString() + " door=" + jail.slots().get(0).door()
                    + " bounds=" + jail.min().toShortString() + ".." + jail.max().toShortString());
        }
        if (SCENARIO.equals("kidnap-player")) {
            setupKidnap(level);
            return;
        }
        if (SCENARIO.startsWith("village")) {
            int villageId = buildVillage(level);
            if (SCENARIO.equals("village-crime")) {
                // Residents and two guards; nobody is told to do anything. The director does the rest.
                List<LivingEntity> people = new ArrayList<>();
                for (int i = 0; i < 8; i++) people.add(villager(-12.5 + (i % 4) * 8, -2.5 + (i / 4) * 5, null, i % 2 == 0));
                for (int i = 0; i < 2; i++) people.add(villager(-30.5 + i * 60, 0.5, new ResourceLocation("mca", "guard"), true));
                // An established village already has residents; MCA records them through Village.updateResident, which
                // its own residency tick calls for a villager living there. Called once here for the same effect.
                Object village = dev.otectus.mcacrime.compat.mca.McaHandles.village(level, villageId);
                java.lang.reflect.Method update = null;
                for (var m : village.getClass().getMethods()) if (m.getName().equals("updateResident") && m.getParameterCount() == 1) update = m;
                require(update != null, "MCA Village.updateResident not found");
                for (LivingEntity person : people) update.invoke(village, person);
                results.add("NOTE residents seeded: " + dev.otectus.mcacrime.compat.mca.McaHandles.villageResidents(village, level).size());
                ServerPlayer resident = player(UUID.randomUUID(), 0.5, Y, 6.5);
                fixtures.put("player", resident.getUUID());
                writeFixtures();
                results.add("NOTE village " + villageId + " built; serious crime switch="
                        + dev.otectus.mcacrime.config.CrimeWorldSettings.resolve(server).seriousNpcCrime());
                return;
            }
            if (SCENARIO.equals("village-escort")) {
                var outcome = dev.otectus.mcacrime.facility.JailCommissioning.commission(level, villageId, new BlockPos(0, Y, 0), "");
                require(outcome.jail() != null, "village commissioning refused: " + outcome);
                stand = outcome.jail().slots().get(0).stand();
                results.add("NOTE village jail commissioned: stand=" + stand.toShortString() + " entrance="
                        + outcome.jail().entrance().toShortString() + " bounds=" + outcome.jail().min().toShortString()
                        + ".." + outcome.jail().max().toShortString());
            }
        }
        ServerPlayer victim = player(UUID.randomUUID(), 0.5, Y, 0.5);
        LivingEntity thief = villager(2.5, 0.5, null);
        var assigned = WorldCriminalJobService.of(server).tryAssign(thief.getUUID(), CriminalJob.THIEF, true);
        require(assigned.eligible(), "thief assignment: " + assigned);
        LivingEntity guard = villager(9.5, 0.5, new ResourceLocation("mca", "guard"));
        require(dev.otectus.mcacrime.detect.EntitySelectors.isAvailableResponder(guard), "guard is an available responder");
        fixtures.put("victim", victim.getUUID());
        fixtures.put("thief", thief.getUUID());
        fixtures.put("guard", guard.getUUID());
        writeFixtures();
        var session = dev.otectus.mcacrime.mug.npc.NpcMuggingService.begin(level, thief, victim);
        require(session.isPresent(), "the NPC mugging began; victim told " + told.get(victim.getUUID()));
        results.add("NOTE mugging began; scenario=" + SCENARIO + " policy=" + store.policy());
    }

    private void reload() throws Exception {
        for (String line : Files.readAllLines(Path.of("escort-fixtures.txt"))) {
            String[] kv = line.split("=", 2);
            if (kv.length == 2 && !kv[0].equals("stand")) fixtures.put(kv[0], UUID.fromString(kv[1]));
            if (kv.length == 2 && kv[0].equals("stand") && !kv[1].isEmpty()) {
                String[] p = kv[1].split(",");
                stand = new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            }
        }
        CustodyRecord record = CrimeWorldData.get(server).getCustody(fixtures.get("thief"));
        results.add("NOTE phase " + PHASE + " reopened: custody=" + (record == null ? "none"
                : record.getOwner().type() + " lawful=" + record.isLawful() + " sentence=" + record.getSentenceId()
                + " remaining=" + record.getRemainingJailTicks()));
        arrestedAt = record == null ? -1 : 20;
        orphanCheck = record == null;
    }

    /** Phase 1 of a world whose prisoner is gone: does the reopened world give the cell back? */
    private boolean orphanCheck;

    private void reportOrphans(ServerLevel level, CrimeWorldData data) {
        var jails = data.store(PermanentJailStore.class);
        String door = "n/a";
        if (!jails.jails().isEmpty()) {
            for (var slot : jails.jails().get(0).slots()) {
                if (slot.door() != null && level.isLoaded(slot.door())) {
                    door = (door.equals("n/a") ? "" : door + ",") + slot.index() + ":open="
                            + level.getBlockState(slot.door()).getValue(BlockStateProperties.OPEN);
                }
            }
        }
        results.add("NOTE reopened world after " + (ticks - 20) + " ticks: occupancy=" + jails.occupancy().size()
                + " holdingCells=" + data.holdingCells().size() + " doors=" + door);
        results.add(jails.occupancy().isEmpty() && data.holdingCells().isEmpty()
                ? "PASS the reopened world freed the cell held for a prisoner no longer in custody"
                : "FAIL the reopened world still holds a cell for a prisoner no longer in custody");
        finish();
    }

    private void writeFixtures() throws Exception {
        List<String> lines = new ArrayList<>();
        fixtures.forEach((k, v) -> lines.add(k + "=" + v));
        lines.add("stand=" + (stand == null ? "" : stand.getX() + "," + stand.getY() + "," + stand.getZ()));
        Files.write(Path.of("escort-fixtures.txt"), lines);
    }

    // ------------------------------------------------------------------ observation

    private void observe() throws Exception {
        ServerLevel level = server.overworld();
        CrimeWorldData data = CrimeWorldData.get(server);
        if (SCENARIO.equals("village-crime")) {
            observeVillageCrime(level, data);
            return;
        }
        if (SCENARIO.equals("kidnap-player")) {
            observeKidnap(level, data);
            return;
        }
        if (orphanCheck) {
            if (ticks >= 140) reportOrphans(level, data);
            return;
        }
        // The slot the prisoner actually holds, not slot 0: a commissioned jail has two.
        data.store(PermanentJailStore.class).forPrisoner(fixtures.get("thief"), level.getGameTime()).ifPresent(row -> {
            var jail = data.store(PermanentJailStore.class).jail(row.jailId());
            if (jail != null && jail.slot(row.slot()) != null) stand = jail.slot(row.slot()).stand();
        });
        UUID thiefId = fixtures.get("thief");
        Entity thief = level.getEntity(thiefId);
        CustodyRecord custody = data.getCustody(thiefId);
        String owner = custody == null ? "none" : custody.getOwner().type().name();
        UUID ownerId = custody == null ? null : custody.getOwner().ownerUuid().orElse(null);
        if (thief != null) {
            if (!Double.isNaN(lastThiefX) && custody != null && custody.getOwner().type() == CustodyOwnerType.GUARD) {
                thiefTravelled += Math.sqrt(Math.pow(thief.getX() - lastThiefX, 2) + Math.pow(thief.getZ() - lastThiefZ, 2));
            }
            lastThiefX = thief.getX();
            lastThiefZ = thief.getZ();
        }
        if (custody != null && arrestedAt < 0) {
            arrestedAt = ticks;
            distanceAtArrest = stand == null || thief == null ? Double.NaN : Math.sqrt(thief.distanceToSqr(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5));
            results.add("NOTE arrest committed at tick " + ticks + " by " + ownerId + (ownerId != null && ownerId.equals(fixtures.get("guard")) ? " (fixture guard)" : ""));
        }
        if (custody != null && custody.getOwner().type() == CustodyOwnerType.GUARD && escortStartTick < 0) escortStartTick = ticks;
        if (!owner.equals(lastOwner)) {
            trace.add("t=" + ticks + " OWNER " + lastOwner + " -> " + owner + (ownerId == null ? "" : " " + ownerId));
            if (custody != null && custody.getOwner().type() == CustodyOwnerType.JAIL && confinedAt < 0) {
                confinedAt = ticks;
                double toStand = stand == null || thief == null ? Double.NaN : Math.sqrt(thief.distanceToSqr(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5));
                results.add("NOTE confined at tick " + ticks + " hold=" + (custody.getHoldPos() == null ? "null" : custody.getHoldPos().toShortString())
                        + " thiefAtStand=" + fmt(toStand) + " thiefWalkedWhileEscorted=" + fmt(thiefTravelled)
                        + " distanceFromStandAtArrest=" + fmt(distanceAtArrest)
                        + " escortTicks=" + (ticks - Math.max(escortStartTick, 0)));
            }
            lastOwner = owner;
        }
        if (ticks % 20 == 0) trace.add(snapshot(level, data, thief, custody));

        if (SCENARIO.startsWith("restart") && PHASE == 0 && escortStartTick > 0 && ticks - escortStartTick >= STOP_AFTER_ESCORT) {
            results.add("NOTE stopping mid-escort at tick " + ticks + " owner=" + owner + " thiefTravelled=" + fmt(thiefTravelled));
            writeFixtures();
            finish();
            return;
        }
        if (!AFTER.equals("none") && confinedAt > 0 && afterAt < 0 && ticks - confinedAt >= 40) {
            afterAt = ticks;
            if (AFTER.equals("kill") && thief instanceof LivingEntity living) {
                living.hurt(level.damageSources().genericKill(), Float.MAX_VALUE);
            } else if (AFTER.equals("unload-release") && thief != null) {
                // A chunk unload as the server sees it: the entity is saved and leaves the level, custody ends while it
                // is away, then the same NBT loads again (EntityJoinLevelEvent fires, as on a real chunk load).
                unloadedThief = thief.saveWithoutId(new net.minecraft.nbt.CompoundTag());
                unloadedThief.putString("id", "mca:male_villager");
                thief.discard();
                dev.otectus.mcacrime.captivity.CustodyService.release(server, thiefId,
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.SENTENCE_SERVED);
            } else if (AFTER.equals("release")) {
                dev.otectus.mcacrime.captivity.CustodyService.release(server, thiefId,
                        dev.otectus.mcacrime.captivity.CustodyReleaseReason.ADMIN);
            }
            results.add("NOTE after-confinement action '" + AFTER + "' at tick " + ticks + "; thief alive="
                    + (thief != null && thief.isAlive()) + " custody=" + (data.getCustody(thiefId) == null ? "none" : "held"));
        }
        if (unloadedThief != null && afterAt > 0 && ticks - afterAt == 20) {
            Entity back = net.minecraft.world.entity.EntityType.loadEntityRecursive(unloadedThief, level, e -> e);
            require(back != null && level.addFreshEntity(back), "the unloaded prisoner could not be loaded again");
            unloadedThief = null;
        }
        if (AFTER.equals("unload-release") && afterAt > 0 && ticks - afterAt == 60) {
            boolean badge = thief instanceof LivingEntity l && l.hasEffect(dev.otectus.mcacrime.effect.CrimeEffects.RESTRAINED.get());
            results.add("NOTE reloaded after release: alive=" + (thief != null && thief.isAlive()) + " restrainedBadge=" + badge
                    + " worldState=" + data.physicalRestraint(thiefId));
            results.add(thief != null && !badge ? "PASS a villager freed while unloaded loads without the Restrained badge"
                    : "FAIL a villager freed while unloaded still carries the Restrained badge");
            finish();
            return;
        }
        if (afterAt > 0 && ticks - afterAt == 60) {
            var jails = data.store(PermanentJailStore.class);
            String door = "n/a";
            if (!jails.jails().isEmpty()) {
                for (var slot : jails.jails().get(0).slots()) {
                    if (slot.door() != null && level.isLoaded(slot.door())) {
                        door = (door.equals("n/a") ? "" : door + ",") + slot.index() + ":open="
                                + level.getBlockState(slot.door()).getValue(BlockStateProperties.OPEN);
                    }
                }
            }
            results.add("NOTE 60 ticks after '" + AFTER + "': occupancy=" + jails.occupancy().size()
                    + " holdingCells=" + data.holdingCells().size() + " custody=" + (data.getCustody(thiefId) == null ? "none" : "held")
                    + " doors=" + door + " restrained=" + (thief instanceof LivingEntity l && l.isAlive()
                    && l.hasEffect(dev.otectus.mcacrime.effect.CrimeEffects.RESTRAINED.get())));
            results.add(jails.occupancy().isEmpty() && data.holdingCells().isEmpty()
                    ? "PASS the cell was freed after '" + AFTER + "'" : "FAIL the cell is still held after '" + AFTER + "'");
            summarise(level, data, thief, data.getCustody(thiefId));
            finish();
            return;
        }
        boolean settled = confinedAt > 0 && ticks - confinedAt >= 200 && (AFTER.equals("none") || afterAt > 0 && ticks - afterAt > 60);
        if (settled || ticks >= DEADLINE) {
            summarise(level, data, thief, custody);
            finish();
        }
    }

    private String snapshot(ServerLevel level, CrimeWorldData data, Entity thief, CustodyRecord custody) {
        Entity guard = level.getEntity(fixtures.get("guard"));
        StringBuilder out = new StringBuilder("t=").append(ticks);
        out.append(" thief=").append(pos(thief)).append(" guard=").append(pos(guard));
        if (thief != null && guard != null) out.append(" gap=").append(fmt(Math.sqrt(thief.distanceToSqr(guard))));
        if (stand != null && thief != null) out.append(" toStand=").append(fmt(Math.sqrt(thief.distanceToSqr(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5))));
        out.append(" owner=").append(custody == null ? "none" : custody.getOwner().type());
        if (custody != null) out.append(" held=").append(custody.getRealTicksHeld()).append(" remaining=").append(custody.getRemainingJailTicks());
        out.append(" tether=").append(thief == null ? "?" : dev.otectus.mcacrime.tether.TetherService.active(data, thief.getUUID()).map(t -> t.kind() + "<-" + t.holder()).orElse("none"));
        if (guard instanceof Mob mob) {
            var nav = mob.getNavigation();
            out.append(" guardNavDone=").append(nav.isDone());
            out.append(" guardPath=").append(nav.getPath() == null ? "null" : nav.getPath().getTarget().toShortString() + (nav.getPath().canReach() ? "" : "(partial)"));
            out.append(" guardWalk=").append(mob.getBrain().getMemory(MemoryModuleType.WALK_TARGET).map(w -> w.getTarget().currentBlockPosition().toShortString()).orElse("-"));
            out.append(" guardAttack=").append(mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).map(Entity::getStringUUID).orElse("-"));
            out.append(" guardActivity=").append(mob.getBrain().getActiveNonCoreActivity().map(Object::toString).orElse("-"));
        }
        if (thief instanceof Mob mob) {
            out.append(" thiefNavDone=").append(mob.getNavigation().isDone());
            out.append(" thiefSpeedAttr=").append(fmt(mob.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)));
            out.append(" thiefNoAi=").append(mob.isNoAi());
        }
        if (thief instanceof LivingEntity living) {
            out.append(" restrained=").append(living.hasEffect(dev.otectus.mcacrime.effect.CrimeEffects.RESTRAINED.get()));
        }
        if (guard != null) out.append(" lawHold=").append(dev.otectus.mcacrime.enforcement.LawHold.isHeld(guard.getUUID(), level.getGameTime()));
        out.append(" escorts=").append(dev.otectus.mcacrime.enforcement.NpcCustodyService.activeCount());
        out.append(" mugs=").append(dev.otectus.mcacrime.mug.npc.NpcMuggingService.activeCount());
        out.append(" incidents=").append(dev.otectus.mcacrime.enforcement.ActiveIncidentRegistry.all().size());
        return out.toString();
    }

    private void summarise(ServerLevel level, CrimeWorldData data, Entity thief, CustodyRecord custody) {
        PermanentJailStore store = data.store(PermanentJailStore.class);
        long now = level.getGameTime();
        int occupied = (int) store.occupancy().stream().filter(row -> row.occupied()).count();
        int reserved = (int) store.occupancy().stream().filter(row -> !row.occupied()).count();
        results.add("NOTE final tick=" + ticks + " owner=" + (custody == null ? "none" : custody.getOwner().type())
                + " arrestedAt=" + arrestedAt + " confinedAt=" + confinedAt
                + " occupancy(occupied=" + occupied + ",reserved=" + reserved + ")"
                + " holdingCells=" + data.holdingCells().size()
                + " tether=" + (thief == null ? "?" : dev.otectus.mcacrime.tether.TetherService.active(data, thief.getUUID()).map(t -> t.kind().name()).orElse("none"))
                + " thiefAlive=" + (thief != null && thief.isAlive()));
        Entity guard = level.getEntity(fixtures.get("guard"));
        if (guard != null) {
            results.add("NOTE guard after: lawHold=" + dev.otectus.mcacrime.enforcement.LawHold.isHeld(guard.getUUID(), now)
                    + " claim=" + dev.otectus.mcacrime.activity.CrimeActivityRegistry.activeFor(guard.getUUID(), now).map(v -> v.kind().name()).orElse("none")
                    + " available=" + dev.otectus.mcacrime.detect.EntitySelectors.isAvailableResponder(guard));
        }
        if (confinedAt > 0) results.add("PASS custody reached JAIL"); else results.add("FAIL custody never reached JAIL (owner=" + (custody == null ? "none" : custody.getOwner().type()) + ")");
    }

    void finish() {
        finished = true;
        results.add("COMPLETE " + results.size() + " lines");
        try {
            Files.write(Path.of("runtime-results.txt"), results);
            Files.write(Path.of("escort-trace-" + PHASE + ".txt"), trace);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
        results.forEach(System.out::println);
        server.halt(false);
    }

    // ------------------------------------------------------------------ NPC kidnapper vs a player

    private String lastKidnapStage = "";
    private boolean seized;

    /**
     * The downstream half of a player kidnapping: the episode row the director's own start writes, then nothing but the
     * director. Needs npccrime.enableNpcCrime and npccrime.kidnapPlayers (passed as the run's common config).
     */
    private void setupKidnap(ServerLevel level) throws Exception {
        ServerPlayer victim = player(UUID.randomUUID(), 0.5, Y, 0.5);
        ServerPlayer creative = player(UUID.randomUUID(), -4.5, Y, 0.5);
        creative.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
        LivingEntity kidnapper = villager(7.5, 0.5, null);
        fixtures.put("victim", victim.getUUID());
        fixtures.put("thief", kidnapper.getUUID());
        writeFixtures();
        var eligible = dev.otectus.mcacrime.npccrime.NpcCrimeDirector.class.getDeclaredMethod("eligibleVictim",
                MinecraftServer.class, LivingEntity.class, dev.otectus.mcacrime.npccrime.NpcCrimeEpisode.Kind.class);
        eligible.setAccessible(true);
        var kidnap = dev.otectus.mcacrime.npccrime.NpcCrimeEpisode.Kind.KIDNAP;
        boolean survival = (boolean) eligible.invoke(null, server, victim, kidnap);
        boolean creativeOk = (boolean) eligible.invoke(null, server, creative, kidnap);
        results.add("NOTE eligibility for a kidnapper: survival player=" + survival + " creative player=" + creativeOk
                + " (kidnapPlayers=" + dev.otectus.mcacrime.McaCrimeConfig.COMMON.npcKidnapPlayers.get() + ")");
        require(survival && !creativeOk, "eligibility: survival must be a candidate and creative must not");
        var store = CrimeWorldData.get(server).store(dev.otectus.mcacrime.npccrime.NpcCrimeStore.class);
        long now = level.getGameTime();
        var episode = new dev.otectus.mcacrime.npccrime.NpcCrimeEpisode(UUID.randomUUID(), kidnap, kidnapper.getUUID(),
                victim.getUUID(), true, level.dimension().location(), -1,
                dev.otectus.mcacrime.npccrime.NpcCrimeEpisode.Stage.RESERVED, now, now, null, false, 0, "");
        require(store.put(episode), "episode stored");
        results.add("NOTE kidnap episode reserved: " + episode.id());
    }

    private void observeKidnap(ServerLevel level, CrimeWorldData data) {
        UUID victimId = fixtures.get("victim");
        var store = data.store(dev.otectus.mcacrime.npccrime.NpcCrimeStore.class);
        var episode = store.episodes().stream().filter(e -> e.victim().equals(victimId)).findFirst().orElse(null);
        CustodyRecord custody = data.getCustody(victimId);
        var physical = data.physicalRestraint(victimId);
        String stage = episode == null ? "none" : episode.stage() + "/" + episode.outcome();
        if (!stage.equals(lastKidnapStage)) {
            trace.add("t=" + ticks + " KIDNAP " + lastKidnapStage + " -> " + stage + " custody="
                    + (custody == null ? "none" : custody.getOwner().type()) + " restrained="
                    + (physical != null && physical.restrained()));
            lastKidnapStage = stage;
        }
        if (custody != null && custody.getOwner().type() == CustodyOwnerType.NPC_CAPTOR && !seized) {
            seized = true;
            results.add("NOTE player seized at tick " + ticks + ": custody=NPC_CAPTOR restrained="
                    + (physical != null && physical.restrained()) + " tether="
                    + dev.otectus.mcacrime.tether.TetherService.active(data, victimId).map(t -> t.kind().name()).orElse("none"));
        }
        if (episode != null && episode.stage().ended()) {
            boolean restrained = physical != null && physical.restrained();
            boolean tether = dev.otectus.mcacrime.tether.TetherService.active(data, victimId).isPresent();
            results.add("NOTE episode ended at tick " + ticks + " as " + stage + "; custody=" + (custody == null ? "none" : "held")
                    + " restrained=" + restrained + " tether=" + tether + " told=" + told.get(victimId));
            results.add(seized && custody == null && !restrained && !tether
                    ? "PASS the kidnapped player was seized and then released with control restored"
                    : "FAIL kidnapped player: seized=" + seized + " custody=" + custody + " restrained=" + restrained + " tether=" + tether);
            finish();
        } else if (ticks >= DEADLINE) {
            results.add("FAIL the kidnap episode did not end by tick " + ticks + " (stage " + stage + ")");
            finish();
        }
    }

    private final Map<UUID, String> seenEpisodes = new HashMap<>();
    private int villageEpisodesStarted, villageEpisodesEnded;

    /** Every stage change of every serious NPC crime episode, and a periodic census of the village. */
    private void observeVillageCrime(ServerLevel level, CrimeWorldData data) {
        var store = data.store(dev.otectus.mcacrime.npccrime.NpcCrimeStore.class);
        for (var episode : store.episodes()) {
            String state = episode.stage() + "/" + episode.outcome();
            String before = seenEpisodes.put(episode.id(), state);
            if (!state.equals(before)) {
                if (before == null) villageEpisodesStarted++;
                if (episode.stage().ended() && (before == null || !before.startsWith(episode.stage().name()))) villageEpisodesEnded++;
                trace.add("t=" + ticks + " EPISODE " + episode.id().toString().substring(0, 8) + " " + episode.kind()
                        + " actor=" + episode.actor().toString().substring(0, 8) + " victim=" + episode.victim().toString().substring(0, 8)
                        + (episode.victimIsPlayer() ? "(player)" : "") + " " + (before == null ? "new" : before) + " -> " + state);
            }
        }
        if (ticks % 200 == 0) {
            try { Files.write(Path.of("escort-trace-" + PHASE + ".txt"), trace); } catch (Exception ignored) { }
            int villages = 0, real = 0, residents = 0;
            for (Object village : dev.otectus.mcacrime.compat.mca.McaHandles.villagesIn(level)) {
                villages++;
                if (dev.otectus.mcacrime.compat.mca.McaHandles.isRealVillage(village)) real++;
                residents += dev.otectus.mcacrime.compat.mca.McaHandles.villageResidents(village, level).size();
            }
            trace.add("t=" + ticks + " census villages=" + villages + " real=" + real + " residents=" + residents
                    + " profiles=" + store.profiles().stream().map(pr -> pr.archetype().name()).toList()
                    + " live=" + store.live().size() + " started=" + villageEpisodesStarted + " ended=" + villageEpisodesEnded);
        }
        if (ticks >= DEADLINE) {
            results.add("NOTE village crime window=" + (ticks - 20) + " ticks; episodes started=" + villageEpisodesStarted
                    + " ended=" + villageEpisodesEnded + " live=" + store.live().size()
                    + " profiles=" + store.profiles().size());
            for (var episode : store.episodes()) {
                results.add("NOTE episode " + episode.kind() + " stage=" + episode.stage() + " outcome=" + episode.outcome()
                        + " startedAt=" + episode.startedAt() + " victimIsPlayer=" + episode.victimIsPlayer());
            }
            results.add(villageEpisodesStarted > 0 ? "PASS the director started an episode naturally"
                    : "FAIL no serious NPC crime episode started in " + (ticks - 20) + " ticks");
            finish();
        }
    }

    /** Five houses with beds around the origin, each registered through MCA's own building scan. */
    private int buildVillage(ServerLevel level) throws Exception {
        int[][] at = {{-28, -26}, {-28, 14}, {16, -26}, {16, 14}, {-6, 26}};
        Class<?> managerClass = Class.forName(dev.otectus.mcacrime.compat.mca.McaHandles.resolution().root() + "server.world.data.VillageManager");
        Object manager = managerClass.getMethod("get", ServerLevel.class).invoke(null, level);
        var process = managerClass.getMethod("processBuilding", BlockPos.class, boolean.class, boolean.class);
        List<String> outcomes = new ArrayList<>();
        for (int[] house : at) {
            buildHouse(level, house[0], house[1]);
            outcomes.add(String.valueOf(process.invoke(manager, new BlockPos(house[0] + 2, Y, house[1] + 2), true, false)));
        }
        var id = dev.otectus.mcacrime.compat.mca.McaHandles.villageAt(level, new BlockPos(-26, Y, -24));
        results.add("NOTE houses registered: " + outcomes + " village=" + id);
        require(id.isPresent(), "MCA registered no village for the houses: " + outcomes);
        return id.getAsInt();
    }

    private void buildHouse(ServerLevel level, int x0, int z0) {
        BlockState wall = Blocks.OAK_PLANKS.defaultBlockState();
        for (int x = x0; x <= x0 + 5; x++) for (int z = z0; z <= z0 + 5; z++) for (int h = 0; h <= 3; h++) {
            boolean shell = x == x0 || x == x0 + 5 || z == z0 || z == z0 + 5 || h == 3;
            level.setBlockAndUpdate(new BlockPos(x, Y + h, z), shell ? wall : Blocks.AIR.defaultBlockState());
        }
        BlockPos door = new BlockPos(x0 + 2, Y, z0);
        BlockState base = Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        level.setBlock(door, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
        level.setBlock(door.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
        BlockPos foot = new BlockPos(x0 + 3, Y, z0 + 3);
        BlockState bed = Blocks.RED_BED.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        level.setBlock(foot, bed.setValue(BlockStateProperties.BED_PART, BedPart.FOOT), 2 | 16);
        level.setBlock(foot.south(), bed.setValue(BlockStateProperties.BED_PART, BedPart.HEAD), 2 | 16);
        level.setBlockAndUpdate(new BlockPos(x0 + 1, Y + 2, z0 + 1), Blocks.TORCH.defaultBlockState());
    }

    // ------------------------------------------------------------------ builders

    void platform(ServerLevel level, int x0, int x1, int z0, int z1) {
        BlockState floor = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            level.setBlockAndUpdate(new BlockPos(x, Y - 1, z), floor);
            boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
            for (int h = 0; h < 5; h++) level.setBlockAndUpdate(new BlockPos(x, Y + h, z), edge && h < 2 ? floor : air);
        }
    }

    /** A one-cell jail: reinforced walls, a roof, a bunk, and a cell door in the west wall. */
    void buildJail(ServerLevel level, int x0, boolean doorOpen) {
        Block wall = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "reinforced_stone"));
        Block bunk = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "bunk"));
        Block door = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("mcacrime", "cell_door"));
        for (int x = x0; x <= x0 + 4; x++) for (int z = -2; z <= 2; z++) for (int h = 0; h <= 3; h++) {
            boolean shell = x == x0 || x == x0 + 4 || z == -2 || z == 2 || h == 3;
            level.setBlockAndUpdate(new BlockPos(x, Y + h, z), shell ? wall.defaultBlockState() : Blocks.AIR.defaultBlockState());
        }
        BlockPos foot = new BlockPos(x0 + 2, Y, 0);
        level.setBlockAndUpdate(foot, bunk.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                .setValue(BlockStateProperties.BED_PART, BedPart.FOOT));
        level.setBlockAndUpdate(foot.south(), bunk.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                .setValue(BlockStateProperties.BED_PART, BedPart.HEAD));
        BlockPos lower = new BlockPos(x0, Y, 0);
        BlockState base = door.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
                .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT).setValue(BlockStateProperties.OPEN, doorOpen);
        level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 2 | 16);
        level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 2 | 16);
    }

    LivingEntity villager(double x, double z, ResourceLocation profession) {
        return villager(x, z, profession, true);
    }

    LivingEntity villager(double x, double z, ResourceLocation profession, boolean male) {
        ServerLevel level = server.overworld();
        LivingEntity v = (LivingEntity) ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation("mca", male ? "male_villager" : "female_villager")).create(level);
        ((Villager) v).setAge(0);
        if (profession != null) {
            ((Villager) v).setVillagerData(((Villager) v).getVillagerData().setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(profession)));
        }
        v.setPos(x, Y, z);
        level.addFreshEntity(v);
        return v;
    }

    private void heard(UUID id, Packet<?> packet) {
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket chat) {
            String said = chat.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents key
                    ? key.getKey() : chat.content().getString();
            told.computeIfAbsent(id, unused -> new ArrayList<>()).add(said);
        }
    }

    @SuppressWarnings("unchecked")
    ServerPlayer player(UUID id, double x, double y, double z) {
        ServerPlayer p = new ServerPlayer(server, server.overworld(), new GameProfile(id, "EscortVictim"));
        p.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { heard(id, packet); }
            @Override public void send(Packet<?> packet, net.minecraft.network.PacketSendListener listener) { heard(id, packet); }
        }, p);
        p.setPos(x, y, z);
        server.overworld().addNewPlayer(p);
        try {
            for (var field : net.minecraft.server.players.PlayerList.class.getDeclaredFields()) {
                if (field.getGenericType().getTypeName().equals("java.util.List<net.minecraft.server.level.ServerPlayer>")) {
                    field.setAccessible(true);
                    try { ((List<ServerPlayer>) field.get(server.getPlayerList())).add(p); } catch (UnsupportedOperationException immutable) { }
                }
                if (field.getGenericType().getTypeName().contains("java.util.UUID, net.minecraft.server.level.ServerPlayer")) {
                    field.setAccessible(true);
                    ((Map<UUID, ServerPlayer>) field.get(server.getPlayerList())).put(id, p);
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new RuntimeException(failure);
        }
        return p;
    }

    static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static String pos(Entity e) {
        return e == null ? "unloaded" : String.format("%.1f,%.1f,%.1f", e.getX(), e.getY(), e.getZ());
    }

    static String fmt(double d) {
        return Double.isNaN(d) ? "NaN" : String.format("%.2f", d);
    }
}
