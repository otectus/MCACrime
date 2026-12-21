package dev.otectus.mcacrime.compat;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.mca.McaHandles;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.phys.Vec3;

import org.jetbrains.annotations.Nullable;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The single point of contact with Minecraft Comes Alive: Reborn (spec §13). Every MCA symbol the mod
 * touches lives here, so MCA API drift is always a one-file fix and a wrong cast can never escape into
 * gameplay code (the bug that crashed legacy MCA, spec §0 rule 3).
 *
 * <p><b>No MCA type appears anywhere in this file.</b> Every MCA class and member is reached by name at
 * runtime through {@link McaHandles}, which probes MCA's package root rather than assuming one. That is
 * not gold-plating: MCA repackaged mid-version-line. Through 7.7.0-beta.2 its Forge classes live at
 * {@code forge.net.mca.*}; 7.7.1-alpha.1 renamed the base package and they became
 * {@code forge.net.conczin.mca.*}. This file previously opened with {@code instanceof VillagerEntityMCA}
 * and no {@code try}, so on the renamed build it threw
 * {@code NoClassDefFoundError: forge/net/mca/entity/VillagerEntityMCA} out of {@code CrimeGate} on
 * <em>every</em> {@code LivingHurtEvent} — a dedicated server died the instant anything took damage, and
 * no {@code catch} could have helped, because the JVM failed while resolving the type named in the
 * {@code instanceof} rather than while running the body.
 *
 * <p>"Karma/heat" are this mod's own concepts; MCA's per-player relationship value is "hearts", reached
 * through the villager's brain. Every method fails safe — on a non-MCA entity, absent MCA data, an
 * unbound member, or any throwable it returns a documented default and logs at DEBUG, never crashing the
 * server (spec §0 rule 4).
 */
public final class McaCompat {

    private McaCompat() {
    }

    /** True for an MCA human villager (adult or child; not the zombie variant). Never casts blindly. */
    public static boolean isMcaVillager(Entity entity) {
        return McaHandles.isVillager(entity);
    }

    /**
     * True for anything implementing MCA's {@code VillagerLike}: the human villager and the zombie
     * variant. Only for telling a player which kind of MCA entity they aimed at; every gameplay rule
     * asks {@link #isMcaVillager}.
     */
    public static boolean isMcaVillagerLike(Entity entity) {
        return McaHandles.isVillagerLike(entity);
    }

    /**
     * Whether MCA's villager identity bound at all (0.8.0). False means {@link #isMcaVillager} answers
     * no for everybody, which a command must report as "recognition unavailable" rather than as "no
     * villager here": the two have different fixes.
     */
    public static boolean villagerRecognitionAvailable() {
        return McaHandles.available();
    }

    public static UUID getVillagerUuid(Entity entity) {
        return entity.getUUID();
    }

    /** MCA overrides {@code getDisplayName} to return the villager's given name, so vanilla dispatch suffices. */
    public static Component getVillagerDisplayName(Entity entity) {
        return entity.getDisplayName();
    }

    /** Normalises the villager's profession to a {@link ResourceLocation} (spec §12). Safe default: empty. */
    public static Optional<ResourceLocation> getProfessionId(Entity entity) {
        try {
            return Optional.ofNullable(McaHandles.professionId(entity));
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA getProfessionId failed; defaulting empty", t);
            return Optional.empty();
        }
    }

    /**
     * True when the villager's profession is a guard, under the server's {@code professionMatchingMode}.
     * Safe default: {@code false}.
     *
     * <p>The comparison used to be a hard-coded path equality, which is what {@code NORMALIZED} still
     * does and remains the default. What changed is that a server running a build or a companion mod
     * whose guards are named differently can now widen or narrow the match without a code change.
     */
    /**
     * Strictly an adult MCA villager: an unreadable age excludes rather than admits.
     *
     * <p>Not a reuse of {@link #isAdult}, and the difference is the point. {@code isAdult} treats an
     * unknown age state as adult by design, so a missing age never wrongly excludes somebody from
     * paying a ransom. That default is exactly wrong for deciding who may be turned into a guard,
     * where an unreadable age must mean "leave them alone" rather than "go ahead".
     */
    public static boolean isAdultVillager(Entity entity) {
        if (!isMcaVillager(entity)) {
            return false;
        }
        String age = McaHandles.ageStateName(entity);
        return "adult".equals(age); // ageStateName is already lowercased
    }

    /**
     * MCA's guard profession, resolved from the <em>vanilla</em> registry.
     *
     * <p>{@code VillagerProfession} is a Minecraft type and MCA registers its professions into the
     * vanilla registry, so the value can be fetched without naming a single MCA symbol -- which is what
     * keeps {@code NoMcaStaticLinkTest} green while still writing MCA state.
     *
     * <p>The id is tried first and a scan is the fallback, so the configured
     * {@code professionMatchingMode} governs writes as well as reads and an MCA that renames its own
     * profession still resolves. Population balancing produces guards; existing archers are also
     * recognized as law responders by {@code EntitySelectors.isResponder}.
     */
    public static Optional<VillagerProfession> guardProfession() {
        Optional<VillagerProfession> direct = BuiltInRegistries.VILLAGER_PROFESSION
                .getOptional(ResourceLocation.fromNamespaceAndPath("mca", "guard"));
        if (direct.isPresent()) {
            return direct;
        }
        for (ResourceLocation id : BuiltInRegistries.VILLAGER_PROFESSION.keySet()) {
            if (ProfessionMatcher.matches(id, "guard")) {
                return BuiltInRegistries.VILLAGER_PROFESSION.getOptional(id);
            }
        }
        return Optional.empty();
    }

    /** Marks a temporary MCA guard with a positive despawn delay so it claims no bed or village population slot. */
    public static boolean setDespawnDelay(@Nullable Entity villager, int ticks) {
        return villager != null && McaHandles.setDespawnDelay(villager, ticks);
    }

    /** Keeps MCA armor equipped across schedule transitions (prevents EquipmentTask stripping active guards). */
    public static boolean setArmorWear(@Nullable Entity villager, boolean wear) {
        return villager != null && McaHandles.setArmorWear(villager, wear);
    }

    /** True when MCA's {@code VillagerBrain} is currently panicking. */
    public static boolean isPanicking(@Nullable Entity villager) {
        return villager != null && McaHandles.isPanicking(villager);
    }

    /** Returns the villager's dominant weapon slot (respecting MCA left-handed traits). */
    public static net.minecraft.world.entity.EquipmentSlot dominantSlot(@Nullable Entity villager) {
        return villager == null
                ? net.minecraft.world.entity.EquipmentSlot.MAINHAND
                : McaHandles.dominantSlot(villager);
    }

    /** Turns an MCA villager into a guard through MCA's own setter. Best-effort; false on any failure. */
    public static boolean makeGuard(Entity villager) {
        VillagerProfession profession = guardProfession().orElse(null);
        if (profession == null || !isMcaVillager(villager)) {
            return false;
        }
        try {
            return McaHandles.setProfession(villager, profession);
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA makeGuard failed; ignoring", t);
            return false;
        }
    }

    public static boolean isGuard(Entity entity) {
        return getProfessionId(entity)
                .map(id -> dev.otectus.mcacrime.compat.ProfessionMatcher.matches(id, "guard"))
                .orElse(false);
    }

    /**
     * True when the villager's profession is MCA's Outlaw, under the server's
     * {@code professionMatchingMode} (0.7.7). Every supported MCA build registers {@code mca:outlaw},
     * and it is the profession MCA itself treats as hostile. Safe default: {@code false}.
     */
    public static boolean isOutlaw(Entity entity) {
        return getProfessionId(entity)
                .map(id -> dev.otectus.mcacrime.compat.ProfessionMatcher.matches(id, "outlaw"))
                .orElse(false);
    }

    /**
     * Sets a villager's <em>visible</em> profession by registry id, through MCA's own setter.
     *
     * <p>Used for criminal-job presentation (0.5.1): the id may be one of this mod's own professions
     * or the one a villager had before it became a fence. False when the id is not registered, when
     * the entity is not an MCA villager, or when MCA's setter is not bound -- and false means "the
     * villager still has whatever profession it had", never a half-applied state, because the crime
     * side reads {@code CrimeWorldData.criminalVillagers} and not this.
     */
    public static boolean setVillagerProfession(Entity villager, ResourceLocation professionId) {
        if (villager == null || professionId == null || !isMcaVillager(villager)) {
            return false;
        }
        VillagerProfession profession = BuiltInRegistries.VILLAGER_PROFESSION.getOptional(professionId).orElse(null);
        if (profession == null) {
            return false;
        }
        try {
            return McaHandles.setProfession(villager, profession);
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA setVillagerProfession failed; ignoring", t);
            return false;
        }
    }

    /**
     * True for MCA's archer profession.
     *
     * <p>Separate from {@link #isGuard} because MCA's two law roles are separate professions and only
     * one of them matches "guard". Both are law for the purpose of never being recruited as a
     * criminal, which is the question this exists to answer.
     */
    public static boolean isArcher(Entity entity) {
        return getProfessionId(entity)
                .map(id -> ProfessionMatcher.matches(id, "archer"))
                .orElse(false);
    }

    /**
     * Reads the player's current relationship hearts with this villager. Server-authoritative; returns
     * 0 for non-MCA entities or on any error. (Hearts are MCA's relationship currency, distinct from
     * this mod's Karma.)
     */
    public static int getHearts(ServerPlayer player, Entity villager) {
        return McaHandles.hearts(villager, player);
    }

    /**
     * Adds relationship hearts via MCA's own reward path (the one MCA's gifting uses). <b>Server side
     * only.</b> No-op for non-MCA entities or a zero amount. Used by later phases for relationship
     * consequences (spec §10.1) — wired now, exercised then.
     */
    public static void addHearts(ServerPlayer player, Entity villager, int amount) {
        if (amount == 0) {
            return;
        }
        McaHandles.rewardHearts(villager, player, amount);
    }

    /**
     * The id of the villager's MCA home village, or empty when it has none / on any error. The id is
     * MCA's own {@code int} village id, used as the key for per-village reputation (spec §2.5).
     */
    public static OptionalInt getHomeVillageId(Entity villager) {
        return McaHandles.homeVillageId(villager);
    }

    /**
     * The nearest MCA village whose border, expanded by {@code radius} blocks, contains the position;
     * empty when none does or MCA's village manager is unavailable. The community a crime is charged
     * to when its victim has no home village (0.7.5; see {@code CrimeCommunityResolver}).
     */
    public static OptionalInt findNearestVillageId(ServerLevel level, net.minecraft.core.BlockPos pos, int radius) {
        return McaHandles.nearestVillageId(level, pos, radius);
    }

    /**
     * The name MCA gives a village, by its own village id, or empty.
     *
     * <p>This exists because a {@code CrimeCommunityKey} is {@code minecraft:overworld/0} — the right
     * thing to write into NBT and the wrong thing to put on a screen. MCA names its villages and lets
     * players rename them, so the name is the only jurisdiction label that means anything to somebody
     * being told which one is charging them. Empty when MCA is absent, the village has been dissolved,
     * or it has no name set; the caller must then say something readable rather than fall back to the key.
     */
    public static Optional<String> getVillageName(ServerLevel level, int villageId) {
        return McaHandles.villageName(level, villageId);
    }

    /**
     * The villager's current AI attack target, if any. Used to detect self-defense: if a villager is
     * already targeting the player, the player retaliating is lawful, not a crime (spec §5.2). An MCA
     * villager is a {@code Mob}, so {@code getTarget()} is valid; kept here so the cast never escapes.
     * Safe default: {@code empty}.
     */
    public static Optional<LivingEntity> getMcaTarget(Entity villager) {
        if (isMcaVillager(villager) && villager instanceof Mob mob) {
            try {
                return Optional.ofNullable(mob.getTarget());
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA getMcaTarget failed; defaulting empty", t);
            }
        }
        return Optional.empty();
    }

    /**
     * Reads a responder's live attack target across both {@link MemoryModuleType#ATTACK_TARGET}
     * (which MCA's guard brain reads) and {@link Mob#getTarget()} (used by vanilla/custom goal mobs).
     */
    public static Optional<LivingEntity> getActiveAttackTarget(@Nullable Entity entity) {
        if (!(entity instanceof Mob mob)) {
            return Optional.empty();
        }
        try {
            if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)) {
                Optional<LivingEntity> brainTarget = mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                        .filter(LivingEntity::isAlive);
                if (brainTarget.isPresent()) {
                    return brainTarget;
                }
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA getActiveAttackTarget brain read failed; falling back", t);
        }
        try {
            LivingEntity direct = mob.getTarget();
            if (direct != null && direct.isAlive()) {
                return Optional.of(direct);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA getActiveAttackTarget mob read failed; ignoring", t);
        }
        return Optional.empty();
    }

    /**
     * Makes a responder pursue a player (spec §4.4). <b>Server side only.</b>
     *
     * <h2>Why this writes a brain memory and not just {@code setTarget}</h2>
     *
     * <p>This method used to call {@code Mob.setTarget} alone and return {@code true} unconditionally,
     * which meant every caller announced an aggro that never happened — the visible symptom being a
     * guard who says a refusal puts them within their rights and then stands there. An MCA villager is
     * a {@code Villager}, and the whole {@code Villager} family is driven by a {@code Brain} rather
     * than by goal selectors, so nothing in its AI ever reads the field {@code setTarget} writes.
     *
     * <p>MCA's guard combat behaviours ({@code ExtendedMeleeAttackTask},
     * {@code SetWalkTargetFromAttackTargetIfTargetOutOfReach}, {@code StopAttackingIfTargetInvalid})
     * are registered under {@link net.minecraft.world.entity.schedule.Activity#CORE}, so they are
     * always running — there is no combat activity to switch into. MCA picks their victim from its own
     * {@code NEAREST_GUARD_ENEMY} memory <em>and falls back to vanilla
     * {@link MemoryModuleType#ATTACK_TARGET} when that memory is empty</em>, which is exactly the seam
     * this needs: {@code ATTACK_TARGET} is a vanilla module, it is present in MCA's registered memory
     * set (so {@code setMemory} is not silently dropped), and MCA's own "is this still a valid target"
     * predicate is satisfied by the same fallback that produced it. No MCA symbol is involved, which is
     * why this can live outside {@link McaHandles} without breaking the no-static-linkage rule.
     *
     * <p>Verified against MCA 7.7.36-beta.3 for 0.7.7: its guard package keeps a valid current
     * {@code ATTACK_TARGET} before it consults {@code NEAREST_GUARD_ENEMY}, so the memory written here is
     * kept; but MCA also pardons on a timer ({@code pardonPlayerTicks}, 1200 by default), erasing
     * {@code ATTACK_TARGET} whenever the guard's own small bounty is at most one -- which it always is for
     * a target this mod chose. That is why the enforcement scan re-applies a lawful target on every pass
     * rather than once.
     *
     * <p>{@code setTarget} is still written, because a responder added through the {@code responderEntities}
     * config may well be an ordinary goal-driven mob for which it is the only lever that works.
     *
     * <p>Deliberately <b>not</b> gated on {@link #isGuard}. Callers select responders through
     * {@code EntitySelectors.isResponder}, which is broader; re-narrowing here is what made a configured
     * non-MCA responder able to challenge but never to act. Who counts as law is that selector's
     * decision, not this shim's.
     *
     * @return true when a lever actually took effect, so a caller can tell aggro from silence
     */
    /**
     * The targets this mod gave each villager, and the only ones its own releases may clear (0.7.7).
     *
     * <p>{@link #releaseVillagerControl} runs on every reaction exit, every abandoned pursuit and every
     * sleep. It used to clear whatever the villager was attacking, which included targets MCA's own guard
     * brain had chosen -- a zombie at the gate, a raider -- so a guard who happened to witness a crime
     * mid-fight dropped the fight the moment the reaction ended. A release now clears a target only while
     * it is still the one this mod assigned; MCA's own combat is MCA's to end.
     */
    private static final java.util.Map<java.util.UUID, java.util.UUID> ASSIGNED_TARGETS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Forget every assignment. Server stop, beside the other enforcement caches. */
    public static void clearAssignedTargets() {
        ASSIGNED_TARGETS.clear();
    }

    /** The target this mod last gave {@code villager}, if it has not been cleared since. */
    public static Optional<java.util.UUID> assignedTarget(Entity villager) {
        return villager == null ? Optional.empty() : Optional.ofNullable(ASSIGNED_TARGETS.get(villager.getUUID()));
    }

    public static boolean setGuardTarget(Entity guard, LivingEntity target) {
        if (!(guard instanceof Mob mob) || target == null || !dev.otectus.mcacrime.ai.NpcAwareness.canRespondAsGuard(guard)) {
            return false;
        }
        boolean applied = false;
        dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(guard.getUUID(),
                guard.level().getGameTime());
        try {
            if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)) {
                mob.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
                applied = true;
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA setGuardTarget brain write failed; falling back", t);
        }
        try {
            mob.setTarget(target);
            applied = true;
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA setGuardTarget failed; ignoring", t);
        }
        if (applied) {
            ASSIGNED_TARGETS.put(guard.getUUID(), target.getUUID());
        }
        return applied;
    }

    /**
     * The player-typed overload the enforcement layer has always called. Kept so widening the target
     * type to {@link LivingEntity} (NPC offenders exist as of 0.5.1) is not a call-site migration.
     */
    public static boolean setGuardTarget(Entity guard, ServerPlayer target) {
        return setGuardTarget(guard, (LivingEntity) target);
    }

    /** Clears a responder's target if it has one. Best-effort, server side only. */
    public static void clearGuardTarget(Entity guard) {
        clearGuardTarget(guard, null);
    }

    /**
     * Clears a responder's target, preserving unrelated combat.
     *
     * <p>With {@code formerTarget} non-null only a target aimed at that player is dropped, so a guard
     * fighting a zombie is not disarmed by a pardon issued to somebody else. Both levers are cleared
     * together: leaving the brain memory set while nulling the field would leave the guard swinging.
     */
    public static void clearGuardTarget(Entity guard, @Nullable LivingEntity formerTarget) {
        if (!(guard instanceof Mob mob)) {
            return;
        }
        if (formerTarget == null) {
            ASSIGNED_TARGETS.remove(guard.getUUID());
        } else {
            ASSIGNED_TARGETS.remove(guard.getUUID(), formerTarget.getUUID());
        }
        try {
            if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)
                    && mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                            .filter(held -> formerTarget == null || held == formerTarget).isPresent()) {
                mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA clearGuardTarget brain erase failed; ignoring", t);
        }
        try {
            if (mob.getTarget() != null && (formerTarget == null || mob.getTarget() == formerTarget)) {
                mob.setTarget(null);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA clearGuardTarget failed; ignoring", t);
        }
    }

    /** The player-typed overload, for the same reason {@link #setGuardTarget(Entity, ServerPlayer)} is. */
    public static void clearGuardTarget(Entity guard, @Nullable ServerPlayer formerTarget) {
        clearGuardTarget(guard, (LivingEntity) formerTarget);
    }

    /**
     * Best-effort "flee" for an MCA villager away from a (Red) player (spec §4.1): paths the villager away
     * using vanilla navigation, so it works without depending on MCA-internal AI. Fail-safe no-op on any
     * error. <b>Server side only.</b>
     */
    public static boolean makeVillagerFlee(Entity villager, ServerPlayer from) {
        if (!isMcaVillager(villager) || !(villager instanceof LivingEntity living)
                || !(villager.level() instanceof ServerLevel level)
                || dev.otectus.mcacrime.detect.EntitySelectors.isResponder(living)) {
            return false;
        }
        // A second navigator used to override compliance, captivity and the bounded flee route.
        if (dev.otectus.mcacrime.ai.CrimeReactionService.stateOf(villager.getUUID())
                != dev.otectus.mcacrime.ai.VictimReactionState.CALM) return false;
        return dev.otectus.mcacrime.ai.CrimeReactionService.trigger(level, living, from.getUUID(),
                dev.otectus.mcacrime.ai.VictimReactionState.FLEEING, null) != null;
    }

    // ------------------------------------------------------------------ reaction navigation (§11.3)
    // These are the "least invasive verified hook" the plan asks for: vanilla PathfinderMob navigation,
    // driven only while a reaction controller is active and cleared the moment it ends. MCA's villagers
    // run their own brain, so anything issued here has to be issued sparingly (the controller reissues
    // on a bounded interval, never per tick) and withdrawn cleanly, or the two systems fight and the
    // villager visibly stutters between them.

    /**
     * Paths an MCA villager toward a point. Returns false when the entity cannot navigate or no path
     * exists, which the controller treats as a path failure rather than as arrival.
     */
    public static boolean moveVillagerTo(Entity villager, double x, double y, double z, double speed) {
        if (!(villager instanceof Mob mob) || !dev.otectus.mcacrime.ai.NpcAwareness.canNavigate(villager)) {
            return false;
        }
        try {
            net.minecraft.core.BlockPos destination = net.minecraft.core.BlockPos.containing(x, y, z);
            return dev.otectus.mcacrime.ai.CrimeNavigation.start(mob,
                    mob.getNavigation().createPath(destination, 1), destination, speed, isMcaVillager(villager));
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA moveVillagerTo failed; ignoring", t);
            return false;
        }
    }

    /**
     * Stops navigation this mod issued and clears the attack target this mod assigned, handing the
     * villager back to MCA. Called on every controller exit — a reaction that ends without this leaves
     * the villager frozen on a stale path with nothing left to update it. A target MCA chose itself, a
     * guard's own fight with a monster, is left alone (0.7.7).
     */
    public static void releaseVillagerControl(Entity villager) {
        stopModNavigation(villager);
        // Only the target this mod gave them (0.7.7); see ASSIGNED_TARGETS.
        java.util.UUID ours = villager == null ? null : ASSIGNED_TARGETS.remove(villager.getUUID());
        if (ours != null && villager instanceof Mob mob) {
            clearTargetIf(mob, ours);
        }
    }

    /**
     * Stops navigation this mod issued and drops every combat order, whoever gave it (0.7.7).
     *
     * <p>For a villager who must not fight at all right now -- asleep in bed -- rather than one this mod
     * has merely finished directing. There the origin of a target does not matter: an order MCA gave
     * before the villager lay down, or one saved by an older version, would otherwise be acted on from
     * the bed.
     */
    public static void releaseAllControl(Entity villager) {
        stopModNavigation(villager);
        if (villager == null) {
            return;
        }
        ASSIGNED_TARGETS.remove(villager.getUUID());
        if (!(villager instanceof Mob mob)) {
            return;
        }
        try {
            if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)) {
                mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA release brain erase failed; ignoring", t);
        }
        try {
            mob.setTarget(null);
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA release target clear failed; ignoring", t);
        }
    }

    /** Clears both levers of a mob's target, but only while they still name {@code target}. */
    private static void clearTargetIf(Mob mob, java.util.UUID target) {
        try {
            if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)
                    && mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                            .filter(held -> target.equals(held.getUUID())).isPresent()) {
                mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA release brain erase failed; ignoring", t);
        }
        try {
            if (mob.getTarget() != null && target.equals(mob.getTarget().getUUID())) {
                mob.setTarget(null);
            }
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA release target clear failed; ignoring", t);
        }
    }

    /**
     * Stops only the navigation this mod issued, leaving any attack target alone.
     *
     * <p>This half exists because the two used to be inseparable, and that was a race the law lost.
     * A guard is an MCA villager, so a guard who witnesses a crime gets a reaction controller; that
     * controller ticks on {@code reactionTickIntervalTicks} (5) against the enforcement scan's
     * {@code guardScanIntervalTicks} (10), and every controller exit called
     * {@link #releaseVillagerControl}. The enforcement layer would set a guard on a criminal and the
     * reaction layer would clear it within five ticks — twice as often as it could be re-applied.
     * A reaction ending is a reason to stop walking somewhere, not a reason to stop an arrest.
     */
    public static void stopModNavigation(Entity villager) {
        clearWalkTargets(villager);
    }

    /**
     * Stops a mob walking and erases the brain memories that would start it walking again.
     *
     * <p>{@code getNavigation().stop()} alone is not enough for an MCA villager. They are vanilla
     * {@link net.minecraft.world.entity.npc.Villager}s underneath, so they are brain-driven: the path
     * belongs to {@code MoveToTargetSink}, which re-issues {@code moveTo} from
     * {@link MemoryModuleType#WALK_TARGET} on the very next tick. Stopping the navigator without
     * erasing the memory means the villager keeps walking away between reassertions, one step at a
     * time — which is exactly what let a mugging victim wander out of the mugging.
     *
     * <p>{@code LOOK_TARGET} is deliberately left alone: where a villager is looking is not what moves
     * them, and callers that want a specific gaze use {@link #faceEntity}.
     */
    private static void clearWalkTargets(Entity villager) {
        if (!(villager instanceof Mob mob)) {
            return;
        }
        try {
            var brain = mob.getBrain();
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            brain.eraseMemory(MemoryModuleType.PATH);
            brain.eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        } catch (Throwable t) {
            // A mob whose brain has no such memory, or no brain worth the name, is not an error.
            McaCrime.LOGGER.debug("MCA clearWalkTargets brain erase failed; ignoring", t);
        }
        try {
            mob.getNavigation().stop();
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA stopModNavigation failed; ignoring", t);
        }
    }

    /**
     * Pins a villager where it stands: walk memories erased, navigation stopped and horizontal momentum
     * cancelled, with the vertical component left alone so gravity still applies and a villager frozen
     * mid-air still falls.
     *
     * <p>Deliberately not done with a movement-speed modifier. A zero-speed attribute would also stop
     * knockback, water flow and every other thing that moves an entity for reasons that have nothing to
     * do with this mod, and it would leave a very visible mess behind if it were ever orphaned. Zeroing
     * the delta each think is reversible by simply not doing it again.
     */
    public static void holdPosition(Entity villager) {
        if (villager == null) {
            return;
        }
        stopModNavigation(villager);
        try {
            dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(villager.getUUID(),
                    villager.level().getGameTime());
            Vec3 motion = villager.getDeltaMovement();
            villager.setDeltaMovement(0.0D, motion.y, 0.0D);
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA holdPosition failed; ignoring", t);
        }
    }

    /**
     * Makes a villager fight back. Unlike {@link #setGuardTarget}, this works for any MCA villager,
     * because §11.2's {@code RESISTING} state is explicitly not guards-only — a bold farmer shoving
     * back at a mugger is the behaviour, and refusing it for non-guards would mean every civilian
     * always runs.
     */
    public static boolean makeVillagerResist(Entity villager, LivingEntity offender) {
        if (!isMcaVillager(villager) || !(villager instanceof Mob mob) || !dev.otectus.mcacrime.ai.NpcAwareness.canNavigate(villager)) {
            return false;
        }
        try {
            dev.otectus.mcacrime.activity.CrimeActivityRegistry.touch(villager.getUUID(),
                    villager.level().getGameTime());
            mob.setTarget(offender);
            if (offender != null) {
                ASSIGNED_TARGETS.put(villager.getUUID(), offender.getUUID());
            }
            return true;
        } catch (Throwable t) {
            McaCrime.LOGGER.debug("MCA makeVillagerResist failed; ignoring", t);
            return false;
        }
    }

    /**
     * The villager's remembered home, when the brain exposes one. Used as a flee destination, which is
     * why an absent answer is fine: the destination selector simply scores one fewer candidate.
     */
    public static Optional<net.minecraft.core.BlockPos> homePosition(Entity villager) {
        if (villager instanceof net.minecraft.world.entity.LivingEntity living) {
            try {
                return living.getBrain()
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.HOME)
                        .map(net.minecraft.core.GlobalPos::pos);
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA homePosition failed; defaulting empty", t);
            }
        }
        return Optional.empty();
    }

    /** Turns a villager to face an entity. Cosmetic, and safe to fail. */
    public static void faceEntity(Entity villager, Entity target) {
        if (villager instanceof Mob mob && target != null && dev.otectus.mcacrime.ai.NpcAwareness.canNavigate(villager)) {
            try {
                mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA faceEntity failed; ignoring", t);
            }
        }
    }

    /** Whether the villager's current path has finished or was never started. */
    public static boolean navigationDone(Entity villager) {
        if (villager instanceof PathfinderMob mob) {
            try {
                return mob.getNavigation().isDone();
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA navigationDone failed; defaulting true", t);
            }
        }
        return true;
    }

    /**
     * Drops any vanilla leash still on an NPC, best-effort and never deleting the entity.
     *
     * <p>Cleanup only, as of 0.7.5: nothing in this mod leashes anybody any more. The physical hold is
     * a {@code tether/TetherRecord} owned by MCA: Crime's own transport engine, which can hold a player
     * (a vanilla leash cannot) and which no other mod's AI will quietly drop. What is left here is the
     * release path for a captive who was leashed by 0.7.4 or earlier, or by something else entirely --
     * an escort that ends must not leave a villager tied to a fence post nobody can see.
     */
    public static void clearLeash(Entity captive) {
        if (captive instanceof Mob mob) {
            try {
                if (mob.isLeashed()) {
                    mob.dropLeash(true, false);
                }
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA clearLeash failed; ignoring", t);
            }
        }
    }

    /**
     * Whether an NPC can fight back — so capture is never instant against it (spec §8.2). Conservative
     * default: a guard. (Broader MCA combat-archetype detection — Outlaws/Cultists — is a Phase 6 ⚠
     * verification target; until then guards are the combat NPCs that demand the full vulnerability+channel.)
     */
    public static boolean isCombatCapable(Entity entity) {
        return isGuard(entity);
    }

    /**
     * Whether an MCA villager is currently sleeping — a capture vulnerability (spec §8.2). Reads the vanilla
     * {@code LivingEntity} sleep state (MCA villagers sleep at night via the vanilla pose). Safe default:
     * {@code false}. (Player sleep is read directly off the player, not here.) ⚠ verified in-world.
     */
    public static boolean isVillagerSleeping(Entity entity) {
        if (isMcaVillager(entity) && entity instanceof LivingEntity living) {
            try {
                return living.isSleeping();
            } catch (Throwable t) {
                McaCrime.LOGGER.debug("MCA isVillagerSleeping failed; defaulting false", t);
            }
        }
        return false;
    }

    /**
     * What an MCA villager is carrying, for a search to look through (0.7.5 M5.2, spec §11.1).
     *
     * <p>Read through vanilla's {@code InventoryCarrier}, which an MCA villager has because it
     * extends {@code net.minecraft.world.entity.npc.Villager}. That is the same technique the rest of
     * this facade uses for everything MCA <em>inherits</em> rather than declares, and it is the only
     * one available here: the inventory accessor is a Minecraft method, and binding a vanilla method
     * by name through {@code McaBinding} would say nothing about MCA at all. No MCA type is named on
     * either side of the call.
     *
     * <p>Degrades exactly as a missing binding member would. MCA absent, a villager that is not an
     * MCA villager, or a future MCA that stops carrying an inventory at all all answer
     * {@link Optional#empty()}, and the search then finds nothing there rather than failing to open.
     */
    public static Optional<net.minecraft.world.Container> villagerInventory(Entity entity) {
        if (!isMcaVillager(entity)) {
            return Optional.empty();
        }
        try {
            if (entity instanceof net.minecraft.world.entity.npc.InventoryCarrier carrier) {
                net.minecraft.world.SimpleContainer inventory = carrier.getInventory();
                return inventory == null ? Optional.empty() : Optional.of(inventory);
            }
        } catch (Throwable absent) {
            McaCrime.LOGGER.debug("MCA villagerInventory failed; treating the villager as unsearchable",
                    absent);
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ relationship / family graph (§8.5)
    // Signatures verified byte-identical on 7.6.20+1.20.1, 7.7.0-beta.2+1.20.1 and 7.7.1-alpha.2+1.20.1;
    // McaBindingProbeTest re-checks all three on every build. Runtime behavior is an in-world ⚠
    // verification target. Every method fails safe so a differing MCA version degrades ransom to the
    // village-authority fallback rather than crashing.

    /**
     * Whether MCA's relationship API resolved. When false, {@code RansomService} skips the family payer
     * tiers and uses the village-authority fallback only (spec §8.5). Answered from the binding, so it
     * reflects the MCA that is actually installed rather than the one this mod was built against — the
     * old {@code Class.forName("forge.net.mca...")} probe could only ever confirm one package root, and
     * named classes this mod does not otherwise use.
     */
    public static boolean isRelationshipApiAvailable() {
        return McaHandles.relationshipApiAvailable();
    }

    /** The villager/player's spouse UUID (MCA partner), or empty. Safe default: empty. */
    public static Optional<UUID> getSpouseUuid(Entity entity) {
        return McaHandles.partnerUuid(entity);
    }

    public static List<UUID> getParentUuids(Entity entity) {
        return McaHandles.parentUuids(entity);
    }

    public static List<UUID> getChildUuids(Entity entity) {
        return McaHandles.childUuids(entity);
    }

    public static List<UUID> getSiblingUuids(Entity entity) {
        return McaHandles.siblingUuids(entity);
    }

    /** UUIDs of relatives up to {@code generations} away (grandparents/grandchildren/etc.). Safe default: empty. */
    public static List<UUID> getCloseRelativeUuids(Entity entity, int generations) {
        return McaHandles.closeRelativeUuids(entity, generations);
    }

    /**
     * The villager's MCA personality name (upper-case enum name), or null when it cannot be read.
     * Used by the family-loyalty score, which treats a null as "no personality adjustment" rather than
     * as a reason to refuse the decision.
     */
    public static String getPersonalityName(Entity entity) {
        return McaHandles.personalityName(entity);
    }

    /**
     * Whether the entity is an adult (so adult-child ransom gating is correct, spec §8.5). Players/unknown
     * are treated as adults so a missing age never wrongly excludes a valid payer. Safe default: {@code true}
     * — which is also what a null age name means, covering both "not an MCA villager" and "unreadable".
     */
    public static boolean isAdult(Entity entity) {
        String age = McaHandles.ageStateName(entity);
        return age == null || "adult".equals(age);
    }

    public static boolean isMarried(Entity entity) {
        return entity != null && McaHandles.available() && McaHandles.isMarried(entity);
    }

    public static Optional<String> getRelationshipState(Entity entity) {
        return entity != null && McaHandles.available() ? McaHandles.relationshipState(entity) : Optional.empty();
    }

    public static boolean isDeceasedInFamilyTree(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available() && McaHandles.isDeceasedInFamilyTree(level, uuid);
    }

    public static boolean isPlayerInFamilyTree(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available() && McaHandles.isPlayerInFamilyTree(level, uuid);
    }

    public static Optional<String> getFamilyTreeName(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available() ? McaHandles.familyTreeName(level, uuid) : Optional.empty();
    }

    public static Optional<UUID> getFamilyTreePartner(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available()
                ? McaHandles.familyTreePartner(level, uuid) : Optional.empty();
    }

    public static List<UUID> getFamilyTreeParentUuids(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available()
                ? McaHandles.familyTreeParents(level, uuid) : List.of();
    }

    public static List<UUID> getFamilyTreeChildUuids(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available()
                ? McaHandles.familyTreeChildren(level, uuid) : List.of();
    }

    public static List<UUID> getFamilyTreeSiblingUuids(ServerLevel level, UUID uuid) {
        return level != null && uuid != null && McaHandles.available()
                ? McaHandles.familyTreeSiblings(level, uuid) : List.of();
    }

    public static List<UUID> getFamilyTreeRelativeUuids(ServerLevel level, UUID uuid, int generations) {
        return level != null && uuid != null && McaHandles.available()
                ? McaHandles.familyTreeRelatives(level, uuid, generations) : List.of();
    }
}
