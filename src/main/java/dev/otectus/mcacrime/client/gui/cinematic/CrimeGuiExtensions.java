package dev.otectus.mcacrime.client.gui.cinematic;

import dev.otectus.mcacrime.action.ActionMenuKind;
import dev.otectus.mcacrime.client.gui.cinematic.CrimeCinematicTextures.Icon;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lightweight client extension registry allowing optional modules to contribute supplemental header
 * badges or action icon overrides without hard coupling.
 */
public final class CrimeGuiExtensions {

    public record ContextBadge(Component label, @Nullable Icon icon, int argbColor) {
    }

    @FunctionalInterface
    public interface ContextContributor {
        void contribute(ActionMenuKind kind, @Nullable LivingEntity target, List<ContextBadge> out);
    }

    private static final List<ContextContributor> CONTRIBUTORS = new CopyOnWriteArrayList<>();
    private static final Map<String, Icon> ICON_OVERRIDES = new ConcurrentHashMap<>();

    private CrimeGuiExtensions() {
    }

    public static void registerContributor(ContextContributor contributor) {
        if (contributor != null) {
            CONTRIBUTORS.add(contributor);
        }
    }

    public static void registerIconOverride(String actionId, Icon icon) {
        if (actionId != null && icon != null) {
            ICON_OVERRIDES.put(actionId, icon);
        }
    }

    @Nullable
    public static Icon iconOverride(@Nullable String actionId) {
        return actionId == null ? null : ICON_OVERRIDES.get(actionId);
    }

    public static List<ContextBadge> collectContextBadges(ActionMenuKind kind, @Nullable LivingEntity target) {
        if (CONTRIBUTORS.isEmpty()) {
            return List.of();
        }
        List<ContextBadge> badges = new ArrayList<>();
        for (ContextContributor c : CONTRIBUTORS) {
            try {
                c.contribute(kind, target, badges);
            } catch (Throwable ignored) {
            }
        }
        return badges;
    }
}
