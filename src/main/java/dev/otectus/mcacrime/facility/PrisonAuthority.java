package dev.otectus.mcacrime.facility;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.KingdomsRealm;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import dev.otectus.mcacrime.guard.GuardService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.EnumSet;
import java.util.Set;

/**
 * Who may do what at a village's prisons. Asked again for every action, always from the server's own records. A title
 * in a name, a screen that is still open and standing nearby grant nothing.
 */
public final class PrisonAuthority {
    private PrisonAuthority() {}

    public enum Role {
        OPERATOR, RULER, MAYOR, GUARD, NONE
    }

    public enum Power {
        /** Cells, occupancy, staffing and history. */
        VIEW,
        /** Who is inside, and for how long. */
        PRISONERS,
        /** Priority, draining, cells, rescans, names, registration. */
        MANAGE,
        STAFF, RULES, TRANSFER, VISITS, BAIL, PETITIONS,
        /** Permanent deletion and every other village. */
        WORLD
    }

    private static final Set<Power> LOCAL = EnumSet.complementOf(EnumSet.of(Power.WORLD));
    private static final Set<Power> DUTY = EnumSet.of(Power.VIEW, Power.PRISONERS, Power.VISITS, Power.TRANSFER);

    static Set<Power> powers(Role role) {
        return switch (role) {
            case OPERATOR -> EnumSet.allOf(Power.class);
            case MAYOR -> LOCAL;
            case RULER -> EnumSet.of(Power.VIEW, Power.RULES, Power.PETITIONS);
            case GUARD -> DUTY;
            case NONE -> Set.of();
        };
    }

    /** Resolves MCA village ID at {@code player}'s position, including outer-ring linked permanent jails. */
    public static int localVillageId(ServerPlayer player) {
        var level = player.serverLevel();
        var pos = player.blockPosition();
        int direct = McaHandles.villageAt(level, pos).orElse(-1);
        if (direct >= 0) {
            return direct;
        }
        var store = PermanentJails.store(level.getServer());
        if (store != null) {
            var dim = level.dimension().location();
            int retiredMatch = -1;
            for (var jail : store.jailsIn(dim)) {
                if (jail.villageId() < 0
                        || !(jail.containsProtection(dim, pos) || jail.entrance().closerThan(pos, 16))) {
                    continue;
                }
                if (jail.active()) {
                    return jail.villageId();
                }
                if (jail.state() == PermanentJail.State.RETIRED && retiredMatch < 0) {
                    retiredMatch = jail.villageId();
                }
            }
            if (retiredMatch >= 0) {
                return retiredMatch;
            }
        }
        return -1;
    }

    /** The strongest role this player holds over one village right now. */
    public static Role role(ServerPlayer player, ResourceLocation dimension, int village) {
        if (player == null || !player.isAlive() || player.isSpectator()) return Role.NONE;
        if (player.hasPermissions(3)) return Role.OPERATOR;
        if (village < 0 || !player.level().dimension().location().equals(dimension)
                || CrimeWorldData.get(player.serverLevel().getServer()).isCaptive(player.getUUID())) return Role.NONE;
        if (McaCrimeConfig.COMMON.mayorPrisonManagement.get()) {
            if (localVillageId(player) == village && McaHandles.managesVillage(player, village)) return Role.MAYOR;
            if (KingdomsRealm.rules(player, village)) return Role.RULER;
        }
        var duty = GuardService.onDuty(player);
        return duty != null && duty.serving(dimension, village) ? Role.GUARD : Role.NONE;
    }

    public static boolean may(ServerPlayer player, PermanentJail jail, Power power) {
        return jail != null && may(player, jail.dimension(), jail.villageId(), power);
    }

    public static boolean may(ServerPlayer player, ResourceLocation dimension, int village, Power power) {
        return powers(role(player, dimension, village)).contains(power);
    }
}
