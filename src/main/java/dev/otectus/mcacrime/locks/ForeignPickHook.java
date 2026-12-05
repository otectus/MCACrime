package dev.otectus.mcacrime.locks;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.LocksPickHookStatus;
import dev.otectus.mcacrime.property.PropertyAccess;
import dev.otectus.mcacrime.property.PropertyOwnerKind;
import dev.otectus.mcacrime.property.PropertyPolicy;
import dev.otectus.mcacrime.property.PropertyRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Where an instrumented Locks Reforged lock-picking menu reports to (0.8.0 review D2/D4); see
 * {@code mixin/locks/LocksPickMixinPlugin} for where the three calls are inserted and why they are a pick.
 *
 * <h2>One menu, one operation</h2>
 *
 * <p>A menu instance is one session and one act. The act is judged once: as a {@link LockTamperingService.Stage#BYPASS}
 * when Locks Reforged's own unlock leaves the lock actually open, or, when the menu closes without that, as an
 * {@link LockTamperingService.Stage#ATTEMPT} if any pin was ever set. Opening the menu and closing it before a
 * single pin held is not an act.
 *
 * <h2>Who owns a Locks Reforged lock</h2>
 *
 * <p>Locks Reforged records no owner. So a Locks Reforged lock is not "unowned": its owner is unknown, and an unknown
 * owner is never a charge. Only this mod's own property law can answer, through a policy on a block the lock
 * protects. A policy that lets the actor take from it is an access grant, a personal owner is the owner, and a
 * settlement or facility owner is a communal one. Without a policy the act is reported as unattributable and charged
 * to nobody.
 *
 * <p>Every entry point is called from inside Locks Reforged's code, so none may throw; the menu's own types are read
 * reflectively, by their public members, and never named.
 */
public final class ForeignPickHook {

    /** Locks Reforged's mod id, the provider every act is recorded under. */
    public static final String PROVIDER = "locks";
    /** How many protected blocks are searched for a property policy. */
    static final int MAX_PROTECTED_BLOCKS = 64;

    private static final class Session {
        final UUID operation = UUID.randomUUID();
        int maxIndex;
        boolean committed;
    }

    private static final Map<AbstractContainerMenu, Session> SESSIONS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String, Optional<Field>> FIELDS = new ConcurrentHashMap<>();
    private static final Map<String, Optional<Method>> METHODS = new ConcurrentHashMap<>();
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private ForeignPickHook() {
    }

    /** After every {@code tryPin}: how far the pins have got. */
    public static void pinTried(AbstractContainerMenu menu, Player player, int index) {
        try {
            if (menu == null || !(player instanceof ServerPlayer)) {
                return;
            }
            LocksPickHookStatus.pin();
            Session session = SESSIONS.computeIfAbsent(menu, m -> new Session());
            session.maxIndex = Math.max(session.maxIndex, index);
        } catch (Throwable t) {
            warn(t);
        }
    }

    /** Right after Locks Reforged's pick unlock. Judged only if the lock really is open now. */
    public static void committed(@Nullable Object result, AbstractContainerMenu menu, Player player,
                                 @Nullable Object lockable, @Nullable Vec3 pos) {
        try {
            if (menu == null || lockable == null || !(player instanceof ServerPlayer actor)) {
                return;
            }
            if (locked(lockable) != Boolean.FALSE) {
                return; // the unlock did not take: nothing was opened
            }
            Session session = SESSIONS.computeIfAbsent(menu, m -> new Session());
            if (session.committed) {
                return;
            }
            session.committed = true;
            LocksPickHookStatus.commit();
            dev.otectus.mcacrime.stat.CrimeStats.award(actor,
                    dev.otectus.mcacrime.stat.CrimeStats.SUCCESSFUL_LOCKPICKS);
            judge(actor, menu, lockable, pos, session.operation, LockTamperingService.Stage.BYPASS);
        } catch (Throwable t) {
            warn(t);
        }
    }

    /** Before every return of the menu's {@code removed}: the session is over. */
    public static void closed(AbstractContainerMenu menu, Player player, @Nullable Object lockable,
                              @Nullable Vec3 pos) {
        try {
            if (menu == null || !(player instanceof ServerPlayer actor)) {
                return;
            }
            Session session = SESSIONS.remove(menu);
            if (session == null || session.committed || session.maxIndex <= 0 || lockable == null) {
                return;
            }
            LocksPickHookStatus.attempt();
            judge(actor, menu, lockable, pos, session.operation, LockTamperingService.Stage.ATTEMPT);
        } catch (Throwable t) {
            warn(t);
        }
    }

    private static void judge(ServerPlayer actor, AbstractContainerMenu menu, Object lockable, @Nullable Vec3 pos,
                              UUID operation, LockTamperingService.Stage stage) {
        ServerLevel level = actor.serverLevel();
        BlockPos at = pos != null ? BlockPos.containing(pos) : actor.blockPosition();
        int id = intValue(lockable, "id", -1);
        UUID lockId = id < 0 ? null : UUID.nameUUIDFromBytes(("locks:" + level.dimension().location() + ":" + id)
                .getBytes(StandardCharsets.UTF_8));
        long revision = Math.max(0, intValue(menu, "openedRevision", 0));
        Title title = title(level, actor, protectedBlocks(lockable, at), lockable);
        LockTamperingService.Act act = new LockTamperingService.Act(operation, PROVIDER, lockId, revision,
                level.dimension().location(), at, title.owner(), title.known(), stage, title.communal(),
                title.granted());
        LockTamperingService.Authorization answer = LockTamperingService.observe(actor, act, null);
        LocksPickHookStatus.judged(stage.id() + ":" + answer.name().toLowerCase(Locale.ROOT), answer.criminal(),
                answer == LockTamperingService.Authorization.OWNERSHIP_UNKNOWN);
    }

    /** What the property law says about the blocks a lock protects. */
    record Title(@Nullable UUID owner, boolean known, boolean communal, boolean granted) {
        static final Title UNKNOWN = new Title(null, false, false, false);
        static final Title KNOWN_UNOWNED = new Title(null, true, false, false);
    }

    static Title title(ServerLevel level, ServerPlayer actor, List<BlockPos> blocks) {
        return title(level, actor, blocks, null);
    }

    static Title title(ServerLevel level, ServerPlayer actor, List<BlockPos> blocks, @Nullable Object lockable) {
        for (BlockPos block : blocks) {
            Optional<PropertyPolicy> found = PropertyRegistry.policyAt(level, block);
            if (found.isPresent()) {
                return title(found.get(), PropertyAccess.decide(found.get(), PropertyRegistry.actorOf(actor),
                        PropertyAccess.Operation.TAKE));
            }
        }
        return isAutomaticOrigin(lockable) ? Title.KNOWN_UNOWNED : Title.UNKNOWN;
    }

    private static boolean isAutomaticOrigin(@Nullable Object lockable) {
        if (lockable == null) {
            return false;
        }
        try {
            Object origin = value(lockable, "origin");
            Method automatic = origin == null ? null : method(origin.getClass(), "isAutomatic");
            Object result = automatic == null ? null : automatic.invoke(origin);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** The pure half: one policy and the access table's answer for this actor. */
    static Title title(PropertyPolicy policy, PropertyAccess.Decision decision) {
        boolean personal = policy.ownerId() != null
                && (policy.ownerKind() == PropertyOwnerKind.PLAYER || policy.ownerKind() == PropertyOwnerKind.VILLAGER);
        if (decision.allowed()) {
            return new Title(personal ? policy.ownerId() : null, true, !personal, true);
        }
        if (decision.unknown()) {
            return Title.UNKNOWN;
        }
        return new Title(personal ? policy.ownerId() : null, true, !personal, false);
    }

    /** The blocks inside the lock's own box, bounded; the act position when the box cannot be read. */
    static List<BlockPos> protectedBlocks(Object lockable, BlockPos fallback) {
        List<BlockPos> out = new ArrayList<>();
        try {
            Object box = value(lockable, "bb");
            Method contained = box == null ? null : method(box.getClass(), "getContainedPos");
            Object iterable = contained == null ? null : contained.invoke(box);
            if (iterable instanceof Iterable<?> positions) {
                for (Object each : positions) {
                    if (each instanceof BlockPos pos) {
                        out.add(pos.immutable());
                        if (out.size() >= MAX_PROTECTED_BLOCKS) {
                            break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // fall through to the act position
        }
        if (out.isEmpty()) {
            out.add(fallback.immutable());
        }
        return out;
    }

    /** The lock's own state: true, false, or null when it cannot be read. */
    @Nullable
    static Boolean locked(Object lockable) {
        try {
            Object lock = value(lockable, "lock");
            Method isLocked = lock == null ? null : method(lock.getClass(), "isLocked");
            Object answer = isLocked == null ? null : isLocked.invoke(lock);
            return answer instanceof Boolean b ? b : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static Object value(Object owner, String name) throws IllegalAccessException {
        Field field = field(owner.getClass(), name);
        return field == null ? null : field.get(owner);
    }

    private static int intValue(Object owner, String name, int fallback) {
        try {
            Field field = field(owner.getClass(), name);
            return field == null || field.getType() != int.class ? fallback : field.getInt(owner);
        } catch (Throwable t) {
            return fallback;
        }
    }

    @Nullable
    private static Field field(Class<?> type, String name) {
        return FIELDS.computeIfAbsent(type.getName() + "#" + name, key -> {
            try {
                return Optional.of(type.getField(name)); // public members only: nothing here needs access
            } catch (Throwable t) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    @Nullable
    private static Method method(Class<?> type, String name) {
        return METHODS.computeIfAbsent(type.getName() + "#" + name, key -> {
            try {
                return Optional.of(type.getMethod(name));
            } catch (Throwable t) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    private static void warn(Throwable t) {
        if (WARNED.compareAndSet(false, true)) {
            McaCrime.LOGGER.warn("MCA: Crime - the Locks Reforged pick hook failed once and is now silent; "
                    + "Locks Reforged itself is unaffected.", t);
        }
    }

    /** Server stop: sessions belong to one server. */
    public static void clear() {
        SESSIONS.clear();
    }
}
