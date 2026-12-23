package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.WeakHashMap;

/** Selection is local to a player connection. Each click consumes the preceding state. */
public final class PrisonSelection {
    private PrisonSelection() {}

    private record Mark(String dimension, int village, BlockPos first, BlockPos second,
                        PermanentJail preview, PermanentJailStore.RemovedSite exclusion, boolean additional, long issued) {}
    private static final Map<ServerPlayer, Mark> marks = new WeakHashMap<>();

    public static void select(ServerPlayer player, BlockPos hit) {
        if (PrisonExitSelection.isActive(player)) {
            return;
        }
        var level = player.serverLevel();
        var server = level.getServer();
        var dim = level.dimension().location();
        var old = marks.remove(player);
        var now = server.overworld().getGameTime();
        int village = McaHandles.villageAt(level, player.blockPosition()).orElse(-1);
        boolean admin = player.hasPermissions(3);
        boolean mayor = PrisonAuthority.may(player, dim, village, PrisonAuthority.Power.MANAGE);
        if (!ServerMutationGate.allows(server) || !level.isLoaded(hit) || !player.blockPosition().closerThan(hit, 8)
                || !admin && (!mayor || McaHandles.villageAt(level, hit).orElse(-1) != village)) {
            player.sendSystemMessage(Component.translatable("gui.mcacrime.prison.denied"));
            return;
        }
        if (old == null || now >= old.issued() + 1200 || !old.dimension().equals(dim.toString())) {
            marks.put(player, new Mark(dim.toString(), village, hit.immutable(), null, null, null, false, now));
            mark(player, hit);
            player.sendSystemMessage(Component.translatable("mcacrime.facility.select.first", hit.toShortString()));
            return;
        }
        if (hit.equals(old.first()) || !admin && old.village() != village
                || old.preview() != null && (!hit.equals(old.second()) || now - old.issued() < 10)) {
            cancel(player);
            return;
        }
        var store = PermanentJails.store(server);
        var result = PermanentJails.previewRegistration(level, old.first(), hit,
                Component.translatable("mcacrime.facility.select.name").getString(),
                PermanentJail.Origin.PLAYER_BUILT, -1, -1);
        if (old.preview() == null) CellSurvey.report(player.createCommandSourceStack(), result.findings());
        var site = result.jail();
        if (site == null) {
            player.sendSystemMessage(Component.translatable(result.refusalKey()));
            return;
        }
        var exclusions = store.overlappingExclusions(dim, site.min(), site.max());
        var exclusion = exclusions.size() == 1 ? exclusions.get(0) : null;
        if (store.exclusionError() || exclusions.size() > 1
                || !admin && (site.villageId() != village
                || McaHandles.villageAt(level, old.first()).orElse(-1) != village)
                || CrimeFacilityService.list(server, FacilityRole.JAIL_CELL).stream()
                .anyMatch(a -> site.contains(a.ref().dimension(), a.anchor()))
                || dev.otectus.mcacrime.jail.JailRegistry.all(server).stream().anyMatch(a -> site.contains(a.dim(), a.pos()))) {
            player.sendSystemMessage(Component.translatable("mcacrime.facility.register.overlaps"));
            return;
        }
        boolean additional = site.villageId() >= 0 && store.jailsIn(dim).stream()
                .anyMatch(j -> j.villageId() == site.villageId() && store.admitting(j));
        if (old.preview() == null) {
            marks.put(player, new Mark(dim.toString(), village, old.first(), hit.immutable(), site, exclusion, additional, now));
            if (exclusion != null) player.sendSystemMessage(Component.translatable(
                    "mcacrime.facility.select.replace", exclusion.label()));
            mark(player, old.first());
            mark(player, hit);
            mark(player, site.entrance());
            for (var slot : site.slots()) mark(player, slot.stand());
            player.sendSystemMessage(Component.translatable("mcacrime.facility.select.preview", site.slots().size(),
                    site.entrance().toShortString(), Component.translatable("mcacrime.facility.select."
                            + (additional ? "paused" : "open"))));
            return;
        }
        var expected = old.preview();
        if (!java.util.Objects.equals(old.exclusion(), exclusion)
                || !expected.min().equals(site.min()) || !expected.max().equals(site.max())
                || !expected.slots().equals(site.slots()) || !expected.entrance().equals(site.entrance())
                || expected.villageId() != site.villageId() || old.additional() != additional) {
            cancel(player);
            return;
        }
        var committed = PermanentJails.commitRegistration(level, site, -1);
        if (committed.jail() == null) {
            player.sendSystemMessage(Component.translatable(committed.refusalKey()));
            return;
        }
        if (additional) store.setPriority(site, PermanentJailStore.Priority.INACTIVE);
        dev.otectus.mcacrime.compat.McaQuestsBridge.get().prisonWork(player, "prison_build");
        McaCrime.LOGGER.info("Custom jail registered actor={} village={} jail={} priority={}",
                player.getUUID(), site.villageId(), site.id(), store.priority(site.id()));
        player.sendSystemMessage(Component.translatable("mcacrime.facility.register.done",
                site.slots().size(), site.entrance().toShortString()));
    }

    private static void mark(ServerPlayer player, BlockPos pos) {
        player.serverLevel().sendParticles(player, ParticleTypes.END_ROD, false, pos.getX() + .5,
                pos.getY() + 1.1, pos.getZ() + .5, 10, .12, .3, .12, .01);
    }

    private static void cancel(ServerPlayer player) {
        player.sendSystemMessage(Component.translatable("mcacrime.facility.select.cancel"));
    }
}
