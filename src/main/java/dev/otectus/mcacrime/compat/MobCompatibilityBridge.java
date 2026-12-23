package dev.otectus.mcacrime.compat;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.ModList;

/** Optional read-side contract. The native body remains the entity used for navigation and custody. */
public final class MobCompatibilityBridge {
    private static final String API = "dev.otectus.mcamobcompat.api.MobCompatibilityAPI";
    private static final String INFO = "dev.otectus.mcamobcompat.api.CharacterInfo";

    private record Binding(Method info, Method owner, Method actor, Method character,
                           Method standing, Method lifecycle, Method lawEnforcement) {}

    public record Character(UUID identity, UUID actor, String standing, String lifecycle, boolean lawEnforcement) {
        /** Only a settled or redeemed person is free to take a new resident job. */
        public boolean resident(UUID body) {
            return identity.equals(body) && "RESIDENT".equals(standing) && "RELEASED".equals(lifecycle);
        }

        public boolean officer(UUID body) {
            return actor.equals(body) && lawEnforcement && "SERVICE".equals(standing) && "ACTIVE".equals(lifecycle);
        }

        public boolean activeBody(Entity entity) {
            return actor.equals(entity.getUUID()) && "ACTIVE".equals(lifecycle);
        }

        public boolean protectedBody(Entity entity) {
            return activeBody(entity) && !"HOSTILE".equals(standing);
        }
    }

    private static final class Adapter {
        private static final Binding BINDING = bind();

        private static Binding bind() {
            try {
                Class<?> api = Class.forName(API);
                Class<?> info = Class.forName(INFO);
                return new Binding(api.getMethod("characterInfo", Entity.class), api.getMethod("getOwner", Entity.class),
                        info.getMethod("actor"), info.getMethod("character"), info.getMethod("standing"),
                        info.getMethod("lifecycle"), info.getMethod("lawEnforcement"));
            } catch (ReflectiveOperationException | LinkageError unsupported) {
                return null;
            }
        }
    }

    private MobCompatibilityBridge() {}

    private static Binding binding(Entity entity) {
        if (entity == null || entity.getServer() == null || entity.level().isClientSide()
                || !ModList.get().isLoaded("mcamobcompat")) return null;
        return Adapter.BINDING;
    }

    public static boolean isProxy(Entity entity) {
        return entity != null && entity.getTags().contains("mcamobcompat_proxy");
    }

    /** Canonical cross-mod character UUID for a bridged or native entity (XM-014). */
    public static UUID canonicalId(Entity entity) {
        return CanonicalActorIds.of(entity);
    }

    /** An MCA identity behind a native body must never receive a desk, shift or navigation order. */
    public static boolean availableResident(Entity entity) {
        if (isProxy(entity) || entity.getTags().contains("mcamobcompat_hostile")) return false;
        return character(entity).map(info -> info.resident(entity.getUUID())).orElse(true);
    }

    public static boolean activeOfficer(Entity entity) {
        return !isProxy(entity) && dev.otectus.mcacrime.McaCrimeConfig.COMMON.optionalAdaptersEnabled.get()
                && character(entity).filter(info -> info.officer(entity.getUUID())).isPresent()
                && dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(entity);
    }

    public static Optional<Character> character(Entity entity) {
        Binding methods = binding(entity);
        if (methods == null) return Optional.empty();
        try {
            Object info = ((Optional<?>) methods.info().invoke(null, entity)).orElse(null);
            if (info == null) return Optional.empty();
            return Optional.of(new Character((UUID) methods.character().invoke(info),
                    (UUID) methods.actor().invoke(info), ((Enum<?>) methods.standing().invoke(info)).name(),
                    ((Enum<?>) methods.lifecycle().invoke(info)).name(),
                    (Boolean) methods.lawEnforcement().invoke(info)));
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return Optional.empty();
        }
    }

    public static ServerPlayer animalOwner(Entity entity) {
        Binding methods = binding(entity);
        if (methods == null || character(entity).isPresent()) return null;
        try {
            return ((Optional<?>) methods.owner().invoke(null, entity)).filter(UUID.class::isInstance)
                    .map(UUID.class::cast).map(entity.getServer().getPlayerList()::getPlayer).orElse(null);
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return null;
        }
    }
}
