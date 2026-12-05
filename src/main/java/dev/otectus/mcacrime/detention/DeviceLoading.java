package dev.otectus.mcacrime.detention;

import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.restraint.RestraintService;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import dev.otectus.mcacrime.state.world.ServerMutationGate;
import dev.otectus.mcacrime.tether.TetherRecord;
import dev.otectus.mcacrime.tether.TetherService;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One server-authoritative operation that puts a chosen subject into a detention device (0.8.0 review C2).
 *
 * <h2>What it replaced</h2>
 * The boards used to take whoever stood nearest the standing spot by horizontal distance: a bystander a step
 * closer than the prisoner being led, somebody on a slab above, or a body behind solid boards with the right X
 * and Z. That is how a player meaning to pillory a cuffed villager could lock up a passing friend instead.
 *
 * <h2>The rule now</h2>
 * <ol>
 *   <li>The actor's led subject is preferred. One led subject is the target; several are offered as a short
 *       server-issued list of names to click, never chosen by map order.</li>
 *   <li>The target must be alive, loaded, in this dimension, restrainable, not already in a device, within
 *       {@code detention.loadRadiusBlocks} of the standing spot, on the same floor, and with a clear line
 *       to it. A villager then walks the rest of the way under its own navigation, with the chain suspended
 *       so one owner moves it; a player is brought to the spot by the person leading them. Only a short,
 *       collision-checked final alignment is ever applied, never a move through a wall or from another floor.</li>
 *   <li>With nobody led, exactly one eligible subject genuinely at the spot is taken. Two is ambiguous and
 *       refused. The actor themselves is taken only after a deliberate second use.</li>
 *   <li>Closing on somebody in nobody's custody is a capture, which the ordinary capture rules turn into a
 *       kidnapping unless the actor has lawful authority. The actor is told before, and must confirm.</li>
 *   <li>The exact subject and the device's generation are re-checked at the moment the boards close; the
 *       occupancy is claimed once. On any failure nothing is spent: no item, no chain, no custody.</li>
 * </ol>
 */
public final class DeviceLoading {

    /** Why a load did not happen (or is waiting on the actor). */
    public enum Refusal {
        NONE,
        NOBODY,
        AMBIGUOUS,
        TOO_FAR,
        OTHER_FLOOR,
        BLOCKED,
        NOT_ELIGIBLE,
        ALREADY_DETAINED,
        BUSY,
        CHOOSE,
        CONFIRM_SELF,
        CONFIRM_CAPTURE,
        WALKING,
        TIMEOUT,
        NO_PATH,
        DEVICE_CHANGED,
        READ_ONLY;

        public String messageKey() {
            return "mcacrime.device.load." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Where a device holds its occupant, and how it closes on them. */
    public interface Device {
        /** The position of the device's canonical block. */
        BlockPos pos();

        /** Where the occupant stands. */
        Vec3 standing();

        /** The device's generation now: any change since a load began voids it. */
        long generation(Level level);

        /** Whether the device is still there, open and unoccupied. */
        boolean ready(Level level);

        /** Closes on {@code subject}; returns whether the occupancy was claimed. */
        boolean close(Level level, LivingEntity subject, @Nullable ServerPlayer actor);

        /** The translation key of this device's name, for messages. */
        String nameKey();
    }

    /** How far below the standing spot's floor a subject's feet may be. */
    static final double BELOW = 0.05D;
    /** How far above it: a bottom slab is deliberately supported, a roof is not. */
    static final double ABOVE = 0.6D;
    /** How close (horizontal) a walking villager must get before the final alignment. */
    static final double ARRIVED = 0.45D;
    /** The largest final alignment applied to a player brought next to the spot. */
    static final double PLAYER_ALIGN = 1.0D;
    /** How long a confirmation or a choice stays open, in ticks. */
    static final long CONFIRM_TICKS = 60L;

    /** A villager walking onto a device's spot. */
    private record Walk(UUID actor, UUID subject, ResourceLocation dimension, Device device, long generation,
                        long deadline) {
    }

    /** A second use the actor has been asked for. */
    private record Pending(Refusal kind, ResourceLocation dimension, BlockPos device, UUID subject, long until) {
    }

    private static final Map<UUID, Walk> WALKS = new ConcurrentHashMap<>();
    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    private DeviceLoading() {
    }

    // --- geometry --------------------------------------------------------------------------------------

    /**
     * Whether {@code subject} stands at {@code standing}: within the horizontal tolerance, on the spot's floor
     * (a bottom slab allowed, a roof not), and with nothing solid between them and the spot. Shared by every
     * facing, because the standing position already is.
     */
    public static boolean atSpot(Level level, Vec3 standing, LivingEntity subject, double horizontal) {
        Vec3 at = subject.position();
        double dx = standing.x - at.x;
        double dz = standing.z - at.z;
        if (dx * dx + dz * dz > horizontal * horizontal) {
            return false;
        }
        return sameFloor(standing, at) && clear(level, standing, subject);
    }

    /** Whether feet at {@code at} are on the standing spot's floor. Pure. */
    public static boolean sameFloor(Vec3 standing, Vec3 at) {
        double dy = at.y - standing.y;
        return dy >= -BELOW && dy <= ABOVE;
    }

    /** Whether a straight line from the subject's middle to the spot's middle meets no solid block. */
    public static boolean clear(Level level, Vec3 standing, Entity subject) {
        Vec3 from = subject.position().add(0.0D, Math.min(1.0D, subject.getBbHeight() * 0.5D), 0.0D);
        Vec3 to = standing.add(0.0D, 0.5D, 0.0D);
        if (from.distanceToSqr(to) < 1.0E-6D) {
            return true;
        }
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, subject))
                .getType() == HitResult.Type.MISS;
    }

    // --- the request -----------------------------------------------------------------------------------

    /**
     * The actor used the empty boards. Returns the refusal (NONE when the device closed now, WALKING when a
     * villager is on its way). Every refusal has already been said to the actor.
     *
     * @param pinned a subject the actor chose from the offered list, or null
     */
    public static Refusal request(ServerLevel level, Device device, ServerPlayer actor, @Nullable UUID pinned) {
        LAST_SUBJECT.remove();
        Refusal refusal = decide(level, device, actor, pinned);
        if (refusal != Refusal.NONE && refusal != Refusal.WALKING && refusal != Refusal.CHOOSE) {
            DeviceFeedback.say(actor, device.pos(), message(refusal, device, LAST_SUBJECT.get()));
        }
        LAST_SUBJECT.remove();
        return refusal;
    }

    /** The subject the request was about, for its message; per thread, cleared around every request. */
    private static final ThreadLocal<Component> LAST_SUBJECT = new ThreadLocal<>();

    private static Refusal decide(ServerLevel level, Device device, ServerPlayer actor, @Nullable UUID pinned) {
        MinecraftServer server = level.getServer();
        if (!ServerMutationGate.allows(server)) {
            return Refusal.READ_ONLY;
        }
        if (!device.ready(level)) {
            return Refusal.BUSY;
        }
        if (walkingTo(level, device.pos())) {
            return Refusal.BUSY;
        }
        CrimeWorldData data = CrimeWorldData.get(server);
        long now = level.getGameTime();
        Pending pending = PENDING.remove(actor.getUUID());
        if (pending != null && (pending.until() < now || !pending.device().equals(device.pos())
                || !pending.dimension().equals(level.dimension().location()))) {
            pending = null;
        }

        List<LivingEntity> led = ledBy(level, data, actor);
        LivingEntity target = null;
        if (pinned != null) {
            target = led.stream().filter(e -> e.getUUID().equals(pinned)).findFirst().orElse(null);
            if (target == null) {
                return Refusal.NOT_ELIGIBLE; // the chosen subject is no longer led by this actor
            }
        } else if (led.size() > 1) {
            offerChoice(level, device, actor, led);
            return Refusal.CHOOSE;
        } else if (led.size() == 1) {
            target = led.get(0);
        }

        if (target != null) {
            return loadLed(level, data, device, actor, target, pending);
        }
        return loadStanding(level, data, device, actor, pending);
    }

    /** The subjects {@code actor} is actively leading in this level, alive and loaded, nearest first. */
    static List<LivingEntity> ledBy(ServerLevel level, CrimeWorldData data, ServerPlayer actor) {
        List<LivingEntity> out = new ArrayList<>();
        for (TetherRecord tether : TetherService.index(data).forHolder(actor.getUUID())) {
            if (tether.suspended()) {
                continue;
            }
            Entity entity = level.getEntity(tether.subject());
            if (entity instanceof LivingEntity living && living.isAlive() && !out.contains(living)) {
                out.add(living);
            }
        }
        out.sort(Comparator.<LivingEntity>comparingDouble(e -> e.distanceToSqr(actor)).thenComparing(Entity::getUUID));
        return out;
    }

    private static Refusal loadLed(ServerLevel level, CrimeWorldData data, Device device, ServerPlayer actor,
                                   LivingEntity subject, @Nullable Pending pending) {
        LAST_SUBJECT.set(subject.getDisplayName());
        Refusal eligible = eligibility(level, data, device, subject);
        if (eligible != Refusal.NONE) {
            return eligible;
        }
        Vec3 standing = device.standing();
        if (atSpot(level, standing, subject, ARRIVED)) {
            return close(level, data, device, actor, subject, pending);
        }
        if (subject instanceof ServerPlayer player) {
            // A player cannot be navigated. One brought right beside the spot is aligned onto it, if nothing
            // solid is in the way; anybody further is the leader's to bring.
            if (horizontal(standing, player.position()) <= PLAYER_ALIGN * PLAYER_ALIGN
                    && sameFloor(standing, player.position()) && clear(level, standing, player)
                    && level.noCollision(player, player.getBoundingBox().move(standing.subtract(player.position())))) {
                return close(level, data, device, actor, subject, pending);
            }
            return Refusal.TOO_FAR;
        }
        if (!(subject instanceof Mob mob)) {
            return Refusal.TOO_FAR;
        }
        // Confirmation first, so a villager is never walked onto a device the actor has not agreed to close.
        Refusal confirm = confirmation(level, data, device, actor, subject, pending);
        if (confirm != Refusal.NONE) {
            return confirm;
        }
        boolean started = mob.getNavigation().moveTo(standing.x, standing.y, standing.z, 0.7D);
        if (!started) {
            return Refusal.NO_PATH;
        }
        WALKS.put(subject.getUUID(), new Walk(actor.getUUID(), subject.getUUID(), level.dimension().location(),
                device, device.generation(level), level.getGameTime() + timeoutTicks()));
        DeviceFeedback.say(actor, device.pos(), message(Refusal.WALKING, device, subject.getDisplayName()));
        return Refusal.WALKING;
    }

    private static Refusal loadStanding(ServerLevel level, CrimeWorldData data, Device device, ServerPlayer actor,
                                        @Nullable Pending pending) {
        Vec3 standing = device.standing();
        AABB box = new AABB(standing.x - 1.0D, standing.y - 1.0D, standing.z - 1.0D,
                standing.x + 1.0D, standing.y + 2.0D, standing.z + 1.0D);
        List<LivingEntity> here = new ArrayList<>();
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, box, RestraintService::restrainable)) {
            if (candidate.isAlive() && !candidate.isSpectator()
                    && atSpot(level, standing, candidate, dev.otectus.mcacrime.block.PilloryBlock.STAND_TOLERANCE)) {
                here.add(candidate);
            }
        }
        if (here.isEmpty()) {
            return Refusal.NOBODY;
        }
        if (here.size() > 1) {
            return Refusal.AMBIGUOUS;
        }
        LivingEntity subject = here.get(0);
        LAST_SUBJECT.set(subject.getDisplayName());
        Refusal eligible = eligibility(level, data, device, subject);
        if (eligible != Refusal.NONE) {
            return eligible;
        }
        return close(level, data, device, actor, subject, pending);
    }

    private static Refusal eligibility(ServerLevel level, CrimeWorldData data, Device device, LivingEntity subject) {
        if (!subject.isAlive() || !RestraintService.restrainable(subject)
                || !RestraintService.hostileTargetPermitted(subject)) {
            return Refusal.NOT_ELIGIBLE;
        }
        if (subject.level() != level) {
            return Refusal.TOO_FAR;
        }
        if (DetentionService.forSubject(data, subject.getUUID()).isPresent()) {
            return Refusal.ALREADY_DETAINED;
        }
        Vec3 standing = device.standing();
        double radius = radius();
        if (horizontal(standing, subject.position()) > radius * radius) {
            return Refusal.TOO_FAR;
        }
        if (Math.abs(subject.getY() - standing.y) > 1.5D || !sameFloor(standing, groundUnder(level, subject))) {
            return Refusal.OTHER_FLOOR;
        }
        if (!clear(level, standing, subject)) {
            return Refusal.BLOCKED;
        }
        return Refusal.NONE;
    }

    /** The subject's feet, or the floor under them when they are in the air (a jump is not another floor). */
    private static Vec3 groundUnder(Level level, LivingEntity subject) {
        if (subject.onGround()) {
            return subject.position();
        }
        BlockPos below = subject.blockPosition();
        for (int i = 0; i < 3 && level.getBlockState(below.below()).getCollisionShape(level, below.below()).isEmpty(); i++) {
            below = below.below();
        }
        return new Vec3(subject.getX(), below.getY(), subject.getZ());
    }

    /**
     * The second-use gates: loading yourself, and capturing somebody nobody holds. Returns NONE when the act
     * may proceed now (confirmed, or not needing it).
     */
    private static Refusal confirmation(ServerLevel level, CrimeWorldData data, Device device, ServerPlayer actor,
                                        LivingEntity subject, @Nullable Pending pending) {
        Refusal needed;
        if (subject == actor) {
            needed = Refusal.CONFIRM_SELF;
        } else if (data.getCustody(subject.getUUID()) == null
                && !dev.otectus.mcacrime.guard.GuardAuthority.mayDetain(actor, subject)) {
            needed = Refusal.CONFIRM_CAPTURE;
        } else {
            return Refusal.NONE;
        }
        if (pending != null && pending.kind() == needed && pending.subject().equals(subject.getUUID())) {
            return Refusal.NONE; // the deliberate second use
        }
        PENDING.put(actor.getUUID(), new Pending(needed, level.dimension().location(), device.pos(), subject.getUUID(),
                level.getGameTime() + CONFIRM_TICKS));
        return needed;
    }

    private static Refusal close(ServerLevel level, CrimeWorldData data, Device device, ServerPlayer actor,
                                 LivingEntity subject, @Nullable Pending pending) {
        Refusal confirm = confirmation(level, data, device, actor, subject, pending);
        if (confirm != Refusal.NONE) {
            return confirm;
        }
        Vec3 standing = device.standing();
        if (subject.position().distanceToSqr(standing) > 1.0E-4D) {
            subject.teleportTo(standing.x, standing.y, standing.z); // the short, checked final alignment
        }
        return device.close(level, subject, actor) ? Refusal.NONE : Refusal.BUSY;
    }

    private static void offerChoice(ServerLevel level, Device device, ServerPlayer actor, List<LivingEntity> led) {
        MutableComponent line = Component.translatable(Refusal.CHOOSE.messageKey(),
                Component.translatable(device.nameKey())).withStyle(ChatFormatting.GOLD);
        BlockPos pos = device.pos();
        for (LivingEntity subject : led.subList(0, Math.min(6, led.size()))) {
            String command = "/crime device load " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " "
                    + subject.getUUID();
            line.append(Component.literal(" ")).append(Component.literal("[").append(subject.getDisplayName())
                    .append("]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    Component.translatable("mcacrime.device.load.choose.hover", subject.getDisplayName())))));
        }
        actor.sendSystemMessage(line);
    }

    /** Every load message takes the same three arguments: the device, the subject (or "them"), the radius. */
    static Component message(Refusal refusal, Device device, @Nullable Component subject) {
        return Component.translatable(refusal.messageKey(), Component.translatable(device.nameKey()),
                subject == null ? Component.translatable("mcacrime.device.load.them") : subject,
                String.format(java.util.Locale.ROOT, "%.0f", radius()));
    }

    // --- the walk ----------------------------------------------------------------------------------------

    /** Whether {@code subject} is walking onto a device right now: the arbiter suspends their chain meanwhile. */
    public static boolean inProgress(@Nullable UUID subject) {
        return subject != null && WALKS.containsKey(subject);
    }

    private static boolean walkingTo(Level level, BlockPos device) {
        ResourceLocation dimension = level.dimension().location();
        for (Walk walk : WALKS.values()) {
            if (walk.device().pos().equals(device) && walk.dimension().equals(dimension)) {
                return true;
            }
        }
        return false;
    }

    /** Advances every walk; closes on arrival, gives up with a reason on any change. */
    public static void tick(@Nullable MinecraftServer server) {
        if (server == null || WALKS.isEmpty()) {
            return;
        }
        Iterator<Walk> it = WALKS.values().iterator();
        while (it.hasNext()) {
            Walk walk = it.next();
            ServerLevel level = DetentionService.levelOf(server, walk.dimension());
            ServerPlayer actor = server.getPlayerList().getPlayer(walk.actor());
            Entity entity = level == null ? null : level.getEntity(walk.subject());
            Refusal outcome = step(level, actor, entity, walk);
            if (outcome == Refusal.WALKING) {
                continue;
            }
            it.remove();
            if (entity instanceof Mob mob) {
                mob.getNavigation().stop();
            }
            if (outcome != Refusal.NONE && actor != null) {
                DeviceFeedback.say(actor, walk.device().pos(), message(outcome, walk.device(),
                        entity == null ? null : entity.getDisplayName()));
            }
        }
    }

    private static Refusal step(@Nullable ServerLevel level, @Nullable ServerPlayer actor, @Nullable Entity entity,
                                Walk walk) {
        if (level == null || actor == null || !(entity instanceof Mob mob) || !mob.isAlive()) {
            return Refusal.NOT_ELIGIBLE;
        }
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        if (!ServerMutationGate.allows(level.getServer())) {
            return Refusal.READ_ONLY;
        }
        // Still led by the same actor, the device unchanged, nobody else in it.
        Optional<TetherRecord> held = TetherService.forSubject(data, walk.subject()).stream()
                .filter(t -> walk.actor().equals(t.holder())).findFirst();
        if (held.isEmpty()) {
            return Refusal.NOT_ELIGIBLE;
        }
        if (!walk.device().ready(level) || walk.device().generation(level) != walk.generation()) {
            return Refusal.DEVICE_CHANGED;
        }
        if (level.getGameTime() > walk.deadline()) {
            return Refusal.TIMEOUT;
        }
        Vec3 standing = walk.device().standing();
        if (atSpot(level, standing, mob, ARRIVED)) {
            mob.getNavigation().stop();
            Vec3 at = mob.position();
            if (at.distanceToSqr(standing) > 1.0E-4D
                    && level.noCollision(mob, mob.getBoundingBox().move(standing.subtract(at)))) {
                mob.teleportTo(standing.x, standing.y, standing.z);
            }
            return walk.device().close(level, mob, actor) ? Refusal.NONE : Refusal.BUSY;
        }
        if (mob.getNavigation().isDone()) {
            // Re-issue once in a while; a path that cannot be found at all ends the attempt.
            if (!mob.getNavigation().moveTo(standing.x, standing.y, standing.z, 0.7D)) {
                return Refusal.NO_PATH;
            }
        }
        return Refusal.WALKING;
    }

    /** Server stop or reload: nothing in flight survives. */
    public static void clear() {
        WALKS.clear();
        PENDING.clear();
    }

    // --- settings ----------------------------------------------------------------------------------------

    public static double radius() {
        try {
            return McaCrimeConfig.COMMON.deviceLoadRadiusBlocks.get();
        } catch (IllegalStateException notLoaded) {
            return 4.0D;
        }
    }

    static int timeoutTicks() {
        try {
            return McaCrimeConfig.COMMON.deviceLoadTimeoutTicks.get();
        } catch (IllegalStateException notLoaded) {
            return 100;
        }
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }
}
