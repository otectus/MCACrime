package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.activity.CrimeActivityRegistry;
import dev.otectus.mcacrime.ai.NpcAwareness;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.OccupationCompat;
import dev.otectus.mcacrime.job.CrimePoiTypes;
import dev.otectus.mcacrime.job.CriminalProfessions;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a resident does while on duty at a prison: rounds, receiving a prisoner, walking one out and securing a cell
 * after an escape. They serve where they were appointed, or else at the prison beside their saved job site. Nothing
 * here grants arrest powers, and no custody waits for them longer than the limits below.
 */
public final class JailerDuty {
    /** How far around its entrance a prison employs people. Wide enough for a wing behind a courtyard. */
    static final int REACH = 32;
    private static final int DESK_REACH = 16;
    private static final long HANDOVER = 200;
    private static final long WALK_OUT = 400;

    private JailerDuty() {}

    private enum Errand { INTAKE, RELEASE, ESCAPE }

    private record Task(Errand errand, UUID jail, int slot, UUID subject, long until, boolean met) {}

    private static final Map<UUID, Task> tasks = new ConcurrentHashMap<>();
    /** Prisoner to the moment their guard stops waiting. Kept a little longer, so one arrival waits once. */
    private static final Map<UUID, Long> waits = new ConcurrentHashMap<>();

    public static void clearAll() {
        tasks.clear();
        waits.clear();
    }

    private static boolean able(ServerLevel level, Villager resident) {
        return dev.otectus.mcacrime.compat.MobCompatibilityBridge.availableResident(resident)
                && resident.isAlive() && !resident.isBaby() && !resident.isNoAi() && !resident.isPassenger()
                && McaCompat.getActiveAttackTarget(resident).isEmpty() && !resident.isTrading() && McaCompat.isMcaVillager(resident)
                && NpcAwareness.canNavigate(resident) && !CrimeActivityRegistry.isClaimed(resident.getUUID())
                && !CrimeWorldData.get(level.getServer()).isCaptive(resident.getUUID());
    }

    /** Where this resident is on duty right now, or null. */
    @Nullable
    private static PermanentJail assignment(ServerLevel level, Villager resident) {
        var store = PermanentJails.store(level.getServer());
        if (store == null) return null;
        var records = PrisonRecords.of(level.getServer());
        var place = records.workplace(resident.getUUID());
        PermanentJail found = null;
        if (place != null) {
            var staff = records.member(place, resident.getUUID());
            var jail = store.jail(place);
            if (jail == null || !staff.shift().covers(level.getDayTime()) || !atWork(level, resident)
                    || !jail.dimension().equals(level.dimension().location())) return null;
            found = jail;
        } else {
            if (!resident.getBrain().isActive(Activity.WORK)
                    || McaCompat.getProfessionId(resident).filter(CriminalProfessions.JAILER_ID::equals).isEmpty()) return null;
            var site = OccupationCompat.jobSite(resident).orElse(null);
            if (site == null || !level.dimension().equals(site.dimension()) || !level.isLoaded(site.pos())
                    || !OccupationCompat.poiExists(level, site.pos(), CrimePoiTypes.WARDENS_DESK_KEY)) return null;
            double best = Double.MAX_VALUE;
            for (var jail : store.jailsIn(level.dimension().location())) {
                if (!jail.active()) continue;
                if (jail.slots().stream().anyMatch(s -> s.containsInterior(site.pos()))) return null;
                double distance = deskDistance(jail, site.pos());
                if (distance < best) {
                    best = distance;
                    found = jail;
                }
            }
            if (best > DESK_REACH * DESK_REACH) return null;
        }
        return found != null && found.active() && !found.intakeDeferred()
                && resident.blockPosition().closerThan(found.entrance(), REACH + DESK_REACH) && able(level, resident) ? found : null;
    }

    /** Somebody without a workstation never enters the work activity, so their own timetable is asked instead. */
    private static boolean atWork(ServerLevel level, Villager resident) {
        var brain = resident.getBrain();
        return brain.isActive(Activity.WORK) || (brain.isActive(Activity.IDLE) || brain.isActive(Activity.MEET))
                && brain.getSchedule().getActivityAt((int) Math.floorMod(level.getDayTime(), 24000L)) == Activity.WORK;
    }

    /** The entrance can be well outside a large building, so a desk also counts from the nearest cell door. */
    static double deskDistance(PermanentJail jail, BlockPos desk) {
        double best = jail.entrance().distSqr(desk);
        for (var slot : jail.slots()) if (slot.door() != null) best = Math.min(best, slot.door().distSqr(desk));
        return best;
    }

    static List<Villager> onDuty(ServerLevel level, PermanentJail jail) {
        if (!jail.active() || !McaCrimeConfig.COMMON.jailerRounds.get() || !level.isLoaded(jail.entrance())
                || !level.dimension().location().equals(jail.dimension())) return List.of();
        return level.getEntitiesOfClass(Villager.class, new AABB(jail.entrance()).inflate(REACH + DESK_REACH),
                v -> jail.equals(assignment(level, v)));
    }

    static int coverage(ServerLevel level, PermanentJail jail) {
        var staff = onDuty(level, jail);
        if (staff.isEmpty()) return 0;
        if (!McaCrimeConfig.COMMON.jailerMeals.get()) return 256;
        return 256 | (staff.stream().anyMatch(v -> PrisonRations.stocked(level, v)) ? 2048 : 4096);
    }

    // --- errands -----------------------------------------------------------------------------------------------------

    @Nullable
    private static Villager free(ServerLevel level, PermanentJail jail, BlockPos near) {
        return onDuty(level, jail).stream().filter(v -> !tasks.containsKey(v.getUUID()))
                .min(Comparator.comparingDouble(v -> v.blockPosition().distSqr(near))).orElse(null);
    }

    /**
     * Whether an escort at the cell should wait for the jailer to take over. Asked on every step. Answers no as soon
     * as the jailer is there, the wait is up or nobody is on duty, so a guard is never left standing with a prisoner.
     */
    public static boolean receiving(ServerLevel level, LivingEntity prisoner) {
        var server = level.getServer();
        long now = server.overworld().getGameTime();
        var until = waits.get(prisoner.getUUID());
        if (until == null) {
            var store = PermanentJails.store(server);
            var row = store == null ? null : store.forPrisoner(prisoner.getUUID(), now).orElse(null);
            var jail = row == null ? null : store.jail(row.jailId());
            var slot = jail == null ? null : jail.slot(row.slot());
            if (slot == null || slot.door() == null) return false;
            var jailer = free(level, jail, slot.door());
            if (jailer == null) return false;
            waits.put(prisoner.getUUID(), now + HANDOVER);
            tasks.put(jailer.getUUID(), new Task(Errand.INTAKE, jail.id(), slot.index(), prisoner.getUUID(), now + HANDOVER, false));
            tell(prisoner, "mcacrime.jailer.handover", jailer);
            return true;
        }
        return now < until && tasks.values().stream().anyMatch(t -> t.errand() == Errand.INTAKE
                && t.subject().equals(prisoner.getUUID()));
    }

    public static void died(UUID actor) {
        tasks.remove(actor);
        tasks.values().removeIf(task -> actor.equals(task.subject()));
    }

    /** A new occupant supersedes an old release walk, even if it is the same player returning on bail. */
    static void occupied(UUID jail, int slot, UUID prisoner) {
        tasks.values().removeIf(task -> task.errand() == Errand.RELEASE
                && (task.subject().equals(prisoner) || task.jail().equals(jail) && task.slot() == slot));
    }

    /** The sentence is over and the door is open. True when a jailer walks the player out, false to move them now. */
    static boolean walkOut(ServerLevel level, PermanentJail jail, PermanentJail.Slot slot, ServerPlayer prisoner) {
        if (slot.door() == null || !slot.containsPosition(prisoner.position())) return false;
        var jailer = free(level, jail, slot.door());
        if (jailer == null) return false;
        tasks.put(jailer.getUUID(), new Task(Errand.RELEASE, jail.id(), slot.index(), prisoner.getUUID(),
                level.getServer().overworld().getGameTime() + WALK_OUT, false));
        tell(prisoner, "mcacrime.jailer.release", jailer);
        return true;
    }

    static void escaped(MinecraftServer server, PermanentJail jail, PermanentJail.Slot slot, UUID prisoner) {
        var level = dev.otectus.mcacrime.jail.JailService.resolveLevel(server, jail.dimension());
        var jailer = level == null || slot.door() == null ? null : free(level, jail, slot.door());
        if (jailer == null) return;
        tasks.put(jailer.getUUID(), new Task(Errand.ESCAPE, jail.id(), slot.index(), prisoner,
                server.overworld().getGameTime() + HANDOVER, false));
        if (level.getEntity(prisoner) instanceof ServerPlayer player)
            dev.otectus.mcacrime.enforcement.GuardEnforcement.alert(player, "mcacrime.msg.guardaggro.escaped", 600);
    }

    /** Ends whatever nobody finished: the jailer died, fell asleep, was called away or could not get there. */
    static void expire(MinecraftServer server, long now) {
        waits.values().removeIf(until -> now >= until + HANDOVER);
        for (var entry : tasks.entrySet()) {
            var task = entry.getValue();
            if (now < task.until() && now >= task.until() - WALK_OUT) continue;
            tasks.remove(entry.getKey(), task);
            if (task.errand() == Errand.RELEASE) PermanentJails.moveOut(server, task.jail(), task.subject());
        }
    }

    private static void tell(LivingEntity who, String key, Villager jailer) {
        if (who instanceof ServerPlayer player) player.sendSystemMessage(Component.translatable(key, jailer.getDisplayName()));
    }

    private static void walk(Villager resident, BlockPos target) {
        resident.getBrain().setMemoryWithExpiry(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.6F, 1), 80L);
    }

    private static void run(ServerLevel level, Villager resident, PermanentJail jail, Task task) {
        var slot = jail.slot(task.slot());
        var subject = level.getEntity(task.subject());
        if (slot == null || slot.door() == null || !level.isLoaded(slot.door())) {
            tasks.remove(resident.getUUID(), task);
            return;
        }
        boolean there = resident.blockPosition().closerThan(slot.door(), 4)
                && Math.abs(resident.getBlockY() - slot.door().getY()) <= 1;
        if (!there && !task.met()) {
            walk(resident, slot.door());
            return;
        }
        switch (task.errand()) {
            case INTAKE -> {
                tasks.remove(resident.getUUID(), task);
                resident.swing(InteractionHand.MAIN_HAND);
                if (subject instanceof LivingEntity living) {
                    resident.getLookControl().setLookAt(living);
                    tell(living, "mcacrime.jailer.received", resident);
                }
                McaCrime.LOGGER.debug("Jailer {} received {} at {}/{}", resident.getUUID(), task.subject(), jail.id(), task.slot());
            }
            case ESCAPE -> {
                tasks.remove(resident.getUUID(), task);
                resident.swing(InteractionHand.MAIN_HAND);
                var store = PermanentJails.store(level.getServer());
                // Booked again in the meantime: the door belongs to the next prisoner's escort.
                if (store != null && store.at(jail.id(), slot.index(), level.getServer().overworld().getGameTime()) == null)
                    PermanentJails.setDoor(level.getServer(), jail, slot, false, false);
                PrisonRecords.log(level.getServer(), jail.id(), null, "escape_secured", resident.getName().getString());
            }
            case RELEASE -> {
                if (!(subject instanceof ServerPlayer player) || !jail.contains(jail.dimension(), player.blockPosition())
                        || CrimeWorldData.get(level.getServer()).isCaptive(task.subject())
                        || PermanentJails.holds(level.getServer(), task.subject())) {
                    tasks.remove(resident.getUUID(), task);
                    return;
                }
                if (!task.met()) {
                    tasks.put(resident.getUUID(), new Task(task.errand(), task.jail(), task.slot(), task.subject(), task.until(), true));
                    PermanentJails.setDoor(level.getServer(), jail, slot, true, false);
                    resident.getLookControl().setLookAt(player);
                    tell(player, "mcacrime.jailer.follow", resident);
                }
                walk(resident, jail.entrance());
            }
        }
    }

    // --- rounds ------------------------------------------------------------------------------------------------------

    public static void tick(Villager resident) {
        if ((resident.tickCount + resident.getId()) % 20 != 0 || !(resident.level() instanceof ServerLevel level)) return;
        var task = tasks.get(resident.getUUID());
        boolean rounds = (resident.tickCount + resident.getId()) % 100 == 0;
        if (task == null && !rounds || !McaCrimeConfig.COMMON.jailerRounds.get() || !ServerMutationGate.allows(level.getServer()))
            return;
        if (rounds) PrisonStaffing.keepHours(level, resident);
        var jail = assignment(level, resident);
        if (task != null) {
            if (jail != null && jail.id().equals(task.jail())) run(level, resident, jail, task);
            return;
        }
        if (jail == null || jail.slots().isEmpty() || !resident.getNavigation().isDone()
                || resident.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) return;
        var slot = jail.slots().get(Math.floorMod(resident.tickCount / 100, jail.slots().size()));
        BlockPos door = slot.door();
        if (door == null || !level.isLoaded(door) || !level.isLoaded(slot.stand())
                || !door.closerThan(resident.blockPosition(), REACH)) return;
        if (!door.closerThan(resident.blockPosition(), 3)
                || Math.abs(resident.getBlockY() - door.getY()) > 1) {
            resident.getBrain().setMemoryWithExpiry(MemoryModuleType.WALK_TARGET,
                    new WalkTarget(door, 0.5F, 2), 80L);
            return;
        }
        resident.getLookControl().setLookAt(door.getX() + .5, door.getY() + 1, door.getZ() + .5);
        if (!slot.valid()) return;
        if (PermanentJails.isSlotDoorHealthy(level, slot) && PermanentJails.isSlotStandHealthy(level, slot)
                && PermanentJails.bedReady(level, slot)) {
            PrisonRations.serve(level, resident, jail, slot);
            PrisonVisits.reviewOnRounds(level, resident, jail, slot);
            PrisonBailService.onRounds(level, resident, jail, slot);
            return;
        }
        var store = PermanentJails.store(level.getServer());
        if (store != null && jail.equals(store.jail(jail.id()))
                && store.put(jail.withSlots(jail.slots().stream().map(s -> s == slot ? s.invalid() : s).toList())))
            PrisonRecords.log(level.getServer(), jail.id(), null, "cell_damaged", Integer.toString(slot.index() + 1));
    }
}
