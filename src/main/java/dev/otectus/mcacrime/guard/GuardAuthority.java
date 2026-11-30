package dev.otectus.mcacrime.guard;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;

/**
 * The one place a player officer's powers are decided (0.8.0 review G3).
 *
 * <p>Every answer is derived from the current server commission and the officer's current task, revalidated
 * at the moment of the act. Nothing a screen captured when it opened, and nothing a badge's NBT says, grants
 * anything here.
 */
public final class GuardAuthority {

    private GuardAuthority() {
    }

    /**
     * Whether {@code officer} may open or pick the lock at {@code pos} for their current task: only an
     * on-duty officer whose accepted task authorises access to that exact facility or container.
     */
    public static boolean mayAccessLock(@Nullable ServerPlayer officer, @Nullable ResourceLocation dimension,
                                        @Nullable BlockPos pos) {
        if (officer == null || dimension == null || pos == null) {
            return false;
        }
        return GuardService.taskAuthorisesAccess(officer, dimension, pos);
    }

    /**
     * Whether {@code officer} may lawfully detain {@code subject} right now: an on-duty commission whose
     * current task names this subject as its lawful target, revalidated against the case it was issued for.
     */
    public static boolean mayDetain(@Nullable ServerPlayer officer, @Nullable net.minecraft.world.entity.LivingEntity subject) {
        if (officer == null || subject == null || officer == subject) {
            return false;
        }
        return GuardService.taskAuthorisesDetention(officer, subject);
    }
}
