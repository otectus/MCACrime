package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.OccupationCompat;
import dev.otectus.mcacrime.compat.TownsteadBridge;
import dev.otectus.mcacrime.job.CrimePoiTypes;
import dev.otectus.mcacrime.job.CriminalProfessions;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.entity.schedule.Schedule;
import net.minecraft.world.entity.schedule.ScheduleBuilder;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Appointments. The record decides where somebody serves. A free Warden's Desk also gives them the profession through
 * MCA's own setter. Without a desk they keep their life as it is and only their duty changes.
 */
public final class PrisonStaffing {
    private PrisonStaffing() {}

    private static final Schedule NIGHTS = new ScheduleBuilder(new Schedule())
            .changeActivityAt(0, Activity.REST).changeActivityAt(8500, Activity.IDLE)
            .changeActivityAt(10500, Activity.MEET).changeActivityAt(12000, Activity.WORK)
            .changeActivityAt(23500, Activity.REST).build();

    /** Why this resident cannot serve here, as a message key suffix, or null. */
    @Nullable
    static String obstacle(ServerLevel level, PermanentJail jail, Villager resident) {
        var id = resident.getUUID();
        if (!dev.otectus.mcacrime.compat.MobCompatibilityBridge.availableResident(resident)
                || !McaCompat.isMcaVillager(resident) || !McaCompat.isAdultVillager(resident) || !resident.isAlive()
                || resident.isNoAi() || resident.isPassenger() || resident.isTrading()
                || McaCompat.getActiveAttackTarget(resident).isPresent()
                || !jail.active() || !level.dimension().location().equals(jail.dimension())) return "ineligible";
        if (CrimeWorldData.get(level.getServer()).isCaptive(id)) return "captive";
        var place = PrisonRecords.of(level.getServer()).workplace(id);
        if (place != null) return place.equals(jail.id()) ? "already" : "elsewhere";
        var profession = McaCompat.getProfessionId(resident).orElse(null);
        if (!CriminalProfessions.JAILER_ID.equals(profession)
                && (!ResourceLocation.fromNamespaceAndPath("minecraft", "none").equals(profession)
                || OccupationCompat.jobSite(resident).isPresent())) return "employed";
        if (OccupationCompat.potentialJobSite(resident).isPresent()) return "employed";
        var site = OccupationCompat.jobSite(resident).orElse(null);
        if (site != null && (!site.dimension().equals(level.dimension())
                || JailerDuty.deskDistance(jail, site.pos()) > 256 || !level.isLoaded(site.pos())
                || !OccupationCompat.poiExists(level, site.pos(), CrimePoiTypes.WARDENS_DESK_KEY))) return "elsewhere";
        return resident.blockPosition().closerThan(jail.entrance(), JailerDuty.REACH + 16) ? null : "away";
    }

    static List<Villager> candidates(ServerLevel level, PermanentJail jail, int limit) {
        if (!level.dimension().location().equals(jail.dimension()) || !level.isLoaded(jail.entrance())) return List.of();
        return level.getEntitiesOfClass(Villager.class, new AABB(jail.entrance()).inflate(JailerDuty.REACH + 16),
                        v -> obstacle(level, jail, v) == null).stream()
                .sorted(Comparator.comparingDouble((Villager v) -> v.blockPosition().distSqr(jail.entrance()))
                        .thenComparing(Villager::getUUID)).limit(limit).toList();
    }

    /** @return null when done, otherwise a message key suffix */
    @Nullable
    static String appoint(ServerPlayer actor, PermanentJail jail, Villager resident) {
        var level = actor.serverLevel();
        var server = level.getServer();
        if (!ServerMutationGate.allows(server) || !PrisonAuthority.may(actor, jail, PrisonAuthority.Power.STAFF)) return "denied";
        if (resident == null || resident.level() != level) return "away";
        var problem = obstacle(level, jail, resident);
        if (problem != null) return problem;
        var records = PrisonRecords.of(server);
        long now = server.overworld().getGameTime();
        var member = new PrisonRecords.Staff(resident.getUUID(), resident.getName().getString(),
                PrisonRecords.Shift.ANY, actor.getUUID(), now, null);
        if (!records.appoint(jail.id(), member)) return "full";
        boolean nativeJailer = McaCompat.getProfessionId(resident).filter(CriminalProfessions.JAILER_ID::equals).isPresent();
        BlockPos claimed = nativeJailer ? null : employ(level, jail, resident);
        if (claimed != null) records.appoint(jail.id(), new PrisonRecords.Staff(member.resident(), member.name(),
                member.shift(), member.by(), now, claimed));
        boolean desk = nativeJailer || claimed != null;
        PrisonRecords.log(server, jail.id(), actor, "staff_appointed", resident.getName().getString());
        McaCrime.LOGGER.info("Jail staff appointed actor={} jail={} resident={} desk={}", actor.getUUID(), jail.id(),
                resident.getUUID(), desk);
        return null;
    }

    @Nullable
    private static BlockPos employ(ServerLevel level, PermanentJail jail, Villager resident) {
        var before = OccupationCompat.capture(resident).orElse(null);
        if (before == null) return null;
        BlockPos desk = level.getPoiManager().getInRange(OccupationCompat.isType(CrimePoiTypes.WARDENS_DESK_KEY),
                        jail.entrance(), 48, PoiManager.Occupancy.HAS_SPACE).map(PoiRecord::getPos)
                .filter(pos -> level.isLoaded(pos) && JailerDuty.deskDistance(jail, pos) <= 256
                        && jail.slots().stream().noneMatch(s -> s.containsInterior(pos)))
                .min(Comparator.comparingDouble(pos -> JailerDuty.deskDistance(jail, pos))).orElse(null);
        if (desk == null || OccupationCompat.takeExact(level, desk, CrimePoiTypes.WARDENS_DESK_KEY).isEmpty()) return null;
        OccupationCompat.setJobSite(resident, GlobalPos.of(level.dimension(), desk));
        if (OccupationCompat.applyProfessionVerified(resident, CriminalProfessions.JAILER_ID)) {
            OccupationCompat.syncFamilyProfession(resident, CriminalProfessions.JAILER_ID);
            OccupationCompat.refreshBrain(resident, level);
            if (OccupationCompat.jobSite(resident).filter(site -> site.pos().equals(desk)).isEmpty())
                OccupationCompat.setJobSite(resident, GlobalPos.of(level.dimension(), desk));
            return desk;
        }
        OccupationCompat.releaseTicket(level, desk);
        OccupationCompat.restore(resident, before, level);
        return null;
    }

    /** Leaves the family, home and belongings alone. Only an appointment made here can be ended here. */
    static boolean dismiss(@Nullable ServerPlayer actor, ServerLevel level, PermanentJail jail, UUID resident, String reason) {
        var server = level.getServer();
        var records = PrisonRecords.of(server);
        var member = records.member(jail.id(), resident);
        if (member == null || !ServerMutationGate.allows(server)
                || actor != null && !PrisonAuthority.may(actor, jail, PrisonAuthority.Power.STAFF)
                || !records.dismiss(jail.id(), resident)) return false;
        if (level.getEntity(resident) instanceof Villager villager && villager.isAlive()) {
            var site = OccupationCompat.jobSite(villager).orElse(null);
            // Old saves and ordinary MCA hires carry no proof that we own this workstation.
            if (member.assignedDesk() != null && site != null && site.dimension().equals(level.dimension())
                    && member.assignedDesk().equals(site.pos())
                    && McaCompat.getProfessionId(villager).filter(CriminalProfessions.JAILER_ID::equals).isPresent()) {
                if (OccupationCompat.applyProfessionVerified(villager, ResourceLocation.fromNamespaceAndPath("minecraft", "none"))) {
                    if (level.isLoaded(site.pos()) && OccupationCompat.poiExists(level, site.pos(), CrimePoiTypes.WARDENS_DESK_KEY))
                        OccupationCompat.releaseTicket(level, site.pos());
                    OccupationCompat.forgetWorkSite(villager, site);
                    OccupationCompat.syncFamilyProfession(villager, ResourceLocation.fromNamespaceAndPath("minecraft", "none"));
                }
            }
            OccupationCompat.refreshBrain(villager, level);
        }
        PrisonRecords.log(server, jail.id(), actor, reason, member.name());
        return true;
    }

    static boolean nextShift(ServerPlayer actor, PermanentJail jail, UUID resident) {
        var level = actor.serverLevel();
        var records = PrisonRecords.of(level.getServer());
        var member = records.member(jail.id(), resident);
        if (member == null || !ServerMutationGate.allows(level.getServer())
                || !PrisonAuthority.may(actor, jail, PrisonAuthority.Power.STAFF)
                || !records.appoint(jail.id(), member.on(member.shift().next()))) return false;
        if (level.getEntity(resident) instanceof Villager villager) {
            if (member.shift() == PrisonRecords.Shift.NIGHT) OccupationCompat.refreshBrain(villager, level);
            else keepHours(level, villager);
        }
        PrisonRecords.log(level.getServer(), jail.id(), actor, "staff_shift",
                member.name() + " " + member.shift().next().name().toLowerCase(java.util.Locale.ROOT));
        return true;
    }

    /**
     * A night shift needs a villager who sleeps by day. The timetable is not saved with the villager, so it is put
     * back after a reload. Townstead plans its residents' days itself and is left to it.
     */
    static void keepHours(ServerLevel level, Villager resident) {
        var records = PrisonRecords.of(level.getServer());
        var place = records.workplace(resident.getUUID());
        if (place == null) return;
        var member = records.member(place, resident.getUUID());
        var store = PermanentJails.store(level.getServer());
        var jail = store == null ? null : store.jail(place);
        if (member == null || jail == null || !level.dimension().location().equals(jail.dimension())) return;
        var desk = member.assignedDesk();
        var profession = McaCompat.getProfessionId(resident).orElse(null);
        if (profession == null) return;
        boolean jailer = CriminalProfessions.JAILER_ID.equals(profession);
        if (!jailer && !ResourceLocation.fromNamespaceAndPath("minecraft", "none").equals(profession)
                || desk != null && level.isLoaded(desk) && (!jailer
                || !OccupationCompat.poiExists(level, desk, CrimePoiTypes.WARDENS_DESK_KEY)
                || OccupationCompat.jobSite(resident).filter(GlobalPos.of(level.dimension(), desk)::equals).isEmpty())) {
            dismiss(null, level, jail, resident.getUUID(), "staff_reassigned");
            return;
        }
        if (TownsteadBridge.installed()) return;
        if (member.shift() == PrisonRecords.Shift.NIGHT
                && resident.getBrain().getSchedule() != NIGHTS) {
            resident.getBrain().setSchedule(NIGHTS);
            resident.getBrain().updateActivityFromSchedule(level.getDayTime(), level.getGameTime());
        }
    }

    public static void died(Villager resident) {
        if (!(resident.level() instanceof ServerLevel level)) return;
        var records = PrisonRecords.of(level.getServer());
        var place = records.workplace(resident.getUUID());
        var store = PermanentJails.store(level.getServer());
        var jail = place == null || store == null ? null : store.jail(place);
        if (jail != null) dismiss(null, level, jail, resident.getUUID(), "staff_died");
    }

    /** Halves of the day nobody is down for. A resident employed only by MCA keeps the day. */
    static Set<PrisonRecords.Shift> uncovered(List<PrisonRecords.Staff> staff, boolean someoneOnDuty, long dayTime) {
        var open = EnumSet.of(PrisonRecords.Shift.DAY, PrisonRecords.Shift.NIGHT);
        for (var member : staff) open.remove(member.shift() == PrisonRecords.Shift.ANY ? PrisonRecords.Shift.DAY : member.shift());
        if (someoneOnDuty) open.remove(PrisonRecords.Shift.DAY.covers(dayTime) ? PrisonRecords.Shift.DAY : PrisonRecords.Shift.NIGHT);
        return open;
    }
}
