package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.guard.GuardService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Current maintenance requests. Reading the board grants no arrest, editing or reward authority. */
public final class PrisonBoard {
    private PrisonBoard() {}

    public record Bulletin(String identity, List<Component> pages) {}

    /** Recompute at delivery. Never persist private names, coordinates or a stale maintenance request. */
    public static Bulletin bulletin(ServerPlayer actor, long now) {
        var level = actor.serverLevel();
        var server = level.getServer();
        var dim = level.dimension().location();
        var store = PermanentJails.store(server);
        if (store == null) return new Bulletin("", List.of());
        var duty = GuardService.onDuty(actor);
        int village = duty != null && duty.serving(dim, duty.villageId()) ? duty.villageId()
                : dev.otectus.mcacrime.compat.mca.McaHandles.villageAt(level, actor.blockPosition()).orElse(-1);
        if (village < 0 || !PrisonAuthority.may(actor, dim, village, PrisonAuthority.Power.PRISONERS))
            return new Bulletin("", List.of());
        var pages = new ArrayList<Component>();
        var identity = new StringBuilder();
        var records = PrisonRecords.of(server);
        for (var jail : store.jailsIn(dim).stream().filter(j -> j.villageId() == village && j.active()
                && level.isLoaded(j.entrance())).sorted(Comparator.comparing(PermanentJail::id)).toList()) {
            int broken = 0, usable = 0, free = 0;
            for (var slot : jail.slots()) {
                if (slot.disabled()) continue;
                if (!slot.valid()) { broken++; continue; }
                usable++;
                if (!store.incoming(jail.id(), slot.index()) && store.at(jail.id(), slot.index(), now) == null) free++;
            }
            var page = Component.literal(jail.name());
            int flags = 0;
            if (broken > 0) {
                flags |= 1;
                page.append("\n").append(Component.translatable("mcacrime.staff.damage", broken));
            }
            if (store.admitting(jail) && usable > 0 && free == 0) {
                flags |= 2;
                page.append("\n").append(Component.translatable("mcacrime.staff.full"));
            }
            if (store.admitting(jail) && McaCrimeConfig.COMMON.jailerRounds.get()
                    && JailerDuty.coverage(level, jail) == 0) {
                flags |= 4;
                page.append("\n").append(Component.translatable("mcacrime.staff.shift"));
            }
            var failed = records.last(jail.id(), "transfer_cancelled");
            var arrived = records.last(jail.id(), "transfer_arrived");
            if (failed != null && failed.tick() <= now && now - failed.tick() < 24000
                    && (arrived == null || arrived.tick() < failed.tick())) {
                flags |= 8;
                page.append("\n").append(Component.translatable("mcacrime.staff.transfer"));
            }
            if (flags == 0) continue;
            identity.append(jail.id()).append('/').append(flags).append('/').append(broken).append('/')
                    .append((flags & 8) == 0 ? 0 : failed.tick()).append(';');
            pages.add(page);
            if (pages.size() == 4) break;
        }
        return new Bulletin(identity.toString(), List.copyOf(pages));
    }

    public static List<Component> requests(ServerPlayer officer) {
        var duty = GuardService.onDuty(officer);
        var level = officer.serverLevel();
        var dimension = level.dimension().location();
        if (duty == null || !duty.serving(dimension, duty.villageId())
                || !PrisonAuthority.may(officer, dimension, duty.villageId(), PrisonAuthority.Power.VIEW)) return List.of();
        var store = PermanentJails.store(level.getServer());
        if (store == null) return List.of();
        var near = PrisonDirectory.permanent(store, dimension, PermanentJailStore.View.CURRENT,
                j -> j.active() && j.villageId() == duty.villageId() && level.isLoaded(j.entrance())).stream()
                .sorted(Comparator.comparingDouble(j -> officer.blockPosition().distSqr(j.entrance()))).limit(4).toList();
        var lines = new ArrayList<Component>();
        for (var jail : near) {
            var damaged = jail.slots().stream().filter(slot -> !slot.disabled() && !slot.valid()).findFirst().orElse(null);
            if (damaged != null) {
                lines.add(Component.translatable("mcacrime.guard.board.prison_repair", jail.name(),
                        damaged.stand().toShortString()).withStyle(ChatFormatting.YELLOW));
            }
            if (!jail.intakeDeferred() && !store.draining(jail.id()) && McaCrimeConfig.COMMON.jailerRounds.get()) {
                int status = JailerDuty.coverage(level, jail);
                if (status == 0 || (status & 4096) != 0)
                    lines.add(Component.translatable(status == 0 ? "mcacrime.guard.board.prison_cover"
                            : "mcacrime.guard.board.prison_supplies", jail.name(), jail.entrance().toShortString())
                            .withStyle(ChatFormatting.AQUA));
            }
        }
        return List.copyOf(lines);
    }
}
