package dev.otectus.mcacrime.locks;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.api.model.CrimeCommunityKey;
import dev.otectus.mcacrime.crime.type.CrimeIds;
import dev.otectus.mcacrime.incident.IncidentContext;
import dev.otectus.mcacrime.incident.IncidentService;
import dev.otectus.mcacrime.lockpick.LockpickSession;
import dev.otectus.mcacrime.lockpick.LockpickTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The one boundary where tampering with a lock becomes law (0.8.0 review D2/D3).
 *
 * <p>Native lockpicking and any verified foreign-lock adapter report the same thing here: a stable operation
 * id, the actor, the lock and its binding revision, the precise position of the act, the lock's legal owner
 * where known, the stage reached, and the provider. Nothing a client sends is an input: the legal question is
 * answered from server state alone.
 *
 * <h2>One operation, one incident</h2>
 * A session is one operation. It is judged once, when it ends: a session that made real progress and then
 * failed or was abandoned is an {@link Stage#ATTEMPT}; one that opened the lock is a {@link Stage#BYPASS}, or a
 * {@link Stage#BREACH} when the destructive outcome broke the block. Every pin is not a charge, and success does
 * not file a second identical case: it is the stage of the same operation. Opening and cancelling the screen
 * before any progress is not an act at all. A later transfer of goods out of the opened container is a
 * different act (theft) and is linked through the {@code lock_operation} provenance key, not merged.
 *
 * <h2>Who is authorised</h2>
 * <ul>
 *   <li>The lock's owner, testing their own lock.</li>
 *   <li>For a foreign lock, an actor a property policy on the protected block lets take from it.</li>
 *   <li>Anybody carrying a key or ring the ordinary opening rules would accept for this lock and revision.</li>
 *   <li>An on-duty officer whose current task authorises this lock ({@code GuardAuthority}).</li>
 *   <li>A captive in unlawful custody escaping it.</li>
 *   <li>A prisoner defeating lawful confinement is not charged here: the jailbreak path charges the escape
 *       once, when confinement is actually defeated, and a second tampering case would double the penalty
 *       for one escape episode.</li>
 * </ul>
 * A lock with no legal owner and no jurisdiction (a wilderness or dungeon lock) is no village offence unless
 * {@code locks.wildernessTamperingIsCrime} says otherwise. A lock whose ownership could not be determined
 * invents neither an owner nor guilt: it is reported as unattributable and nothing is charged.
 */
public final class LockTamperingService {

    /** How far an act has gone. */
    public enum Stage {
        /** Real progress on a lock that held. */
        ATTEMPT,
        /** The lock was opened without damage. */
        BYPASS,
        /** The lock was defeated by breaking what it protected. */
        BREACH;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** The legal answer for one act. */
    public enum Authorization {
        OWNER,
        /** A property policy on what the lock protects lets this actor take from it (foreign locks). */
        ACCESS_GRANT,
        KEY_HOLDER,
        OFFICER_TASK,
        ESCAPING_CAPTIVE,
        LAWFUL_PRISONER,
        NO_LEGAL_OWNER,
        OWNERSHIP_UNKNOWN,
        DISABLED,
        UNAUTHORISED;

        /** Whether this answer files a tampering incident. */
        public boolean criminal() {
            return this == UNAUTHORISED;
        }
    }

    /**
     * One reported act.
     *
     * @param operationId    stable across every report of the same act
     * @param provider       {@code native}, or the foreign adapter's id
     * @param lockId         the lock's identity in its provider, or null when the provider has none
     * @param bindingRevision the lock's binding revision at the act
     * @param dimension      where the act happened
     * @param position       the lock's own position, which is where witnesses see and hear it
     * @param owner          the lock's legal owner, or null when it has none or it is unknown
     * @param ownershipKnown false when the provider could not answer who owns the lock
     * @param stage          how far the act went
     * @param communal       the owner is a settlement or a facility by explicit property policy, not a person
     * @param accessGranted  a property policy lets this actor take from what the lock protects
     */
    public record Act(UUID operationId, String provider, @Nullable UUID lockId, long bindingRevision,
                      ResourceLocation dimension, BlockPos position, @Nullable UUID owner,
                      boolean ownershipKnown, Stage stage, boolean communal, boolean accessGranted) {

        /** A native act: a native lock names its owner itself, and grants access only through keys. */
        public Act(UUID operationId, String provider, @Nullable UUID lockId, long bindingRevision,
                   ResourceLocation dimension, BlockPos position, @Nullable UUID owner, boolean ownershipKnown,
                   Stage stage) {
            this(operationId, provider, lockId, bindingRevision, dimension, position, owner, ownershipKnown, stage,
                    false, false);
        }
    }

    /** A ceiling on remembered operations. Sessions do not survive a restart, so this is per session. */
    private static final int MAX_REMEMBERED = 2048;
    private static final Set<UUID> JUDGED = new LinkedHashSet<>();

    private LockTamperingService() {
    }

    // --- native lockpicking -------------------------------------------------------------------------------

    /** The stable id of the act one native session performs. */
    public static UUID operationId(LockpickSession session) {
        LockpickTarget target = session.lockTarget();
        String key = "native-lockpick:" + session.id() + ":" + session.actor() + ":" + target.lockId();
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /** A native pick opened {@code before}; judged as a bypass, or a breach when the block was broken. */
    public static void onNativePickSucceeded(ServerPlayer actor, LockpickSession session, @Nullable LockRecord before,
                                             boolean breach) {
        if (before == null || session.lockTarget().kind() == LockpickTarget.Kind.RESTRAINT) {
            return; // a restraint is not a lock on property; picking one is governed by the custody rules
        }
        observeNative(actor, session, before, breach ? Stage.BREACH : Stage.BYPASS);
    }

    /** A native session that made real progress ended without opening the lock. */
    public static void onNativePickAbandoned(ServerPlayer actor, LockpickSession session, @Nullable LockRecord lock) {
        if (lock == null || !session.progressed() || session.lockTarget().kind() == LockpickTarget.Kind.RESTRAINT) {
            return;
        }
        observeNative(actor, session, lock, Stage.ATTEMPT);
    }

    private static void observeNative(ServerPlayer actor, LockpickSession session, LockRecord lock, Stage stage) {
        BlockPos pos = session.lockTarget().position().orElse(null);
        if (pos == null) {
            return;
        }
        observe(actor, new Act(operationId(session), "native", lock.lockId(), lock.bindingRevision(),
                session.dimension(), pos, lock.owner(), true, stage), lock);
    }

    // --- the boundary ---------------------------------------------------------------------------------------

    /**
     * Judges one act and, when it is criminal, commits one incident for it. Returns the answer, so an adapter
     * can report it in diagnostics.
     *
     * @param nativeLock the native lock record when the provider is this mod, for key authorisation; null for
     *                   a foreign lock, whose keys this mod cannot read
     */
    public static Authorization observe(ServerPlayer actor, Act act, @Nullable LockRecord nativeLock) {
        if (actor == null || act == null || !(actor.level() instanceof ServerLevel level)) {
            return Authorization.DISABLED;
        }
        synchronized (JUDGED) {
            if (!JUDGED.add(act.operationId())) {
                return Authorization.DISABLED; // already judged: one act, at most one incident
            }
            if (JUDGED.size() > MAX_REMEMBERED) {
                var oldest = JUDGED.iterator();
                oldest.next();
                oldest.remove();
            }
        }
        Optional<CrimeCommunityKey> jurisdiction = dev.otectus.mcacrime.detect.CrimeCommunityResolver.resolve(
                act.dimension(), dev.otectus.mcacrime.compat.mca.McaHandles.villageAt(level, act.position()));
        Authorization answer = authorise(actor, act, nativeLock, jurisdiction.isPresent());
        if (!answer.criminal()) {
            if (answer == Authorization.OWNERSHIP_UNKNOWN) {
                McaCrime.LOGGER.debug("MCA: Crime - lock tampering by {} at {} not attributed: {} could not say "
                        + "who owns the lock", actor.getGameProfile().getName(), act.position(), act.provider());
            }
            return answer;
        }
        Map<String, String> provenance = new LinkedHashMap<>();
        provenance.put("lock_stage", act.stage().id());
        provenance.put("lock_provider", act.provider());
        provenance.put("lock_operation", act.operationId().toString());
        if (act.lockId() != null) {
            provenance.put("lock_id", act.lockId().toString());
            provenance.put("lock_binding_revision", Long.toString(act.bindingRevision()));
        }
        if (act.owner() != null) {
            provenance.put("lock_owner", act.owner().toString());
        }
        IncidentContext context = IncidentContext.at(act.dimension(), act.position())
                .withProperty(jurisdiction.orElse(null), act.lockId(), (int) Math.min(Integer.MAX_VALUE,
                        Math.max(0L, act.bindingRevision())));
        IncidentService.commitPlayer(act.operationId(), actor, CrimeIds.LOCK_TAMPERING, null, level, null,
                "lock_tampering", provenance, null, null, null, context);
        return answer;
    }

    /** The authorisation table, in the order the class comment gives it. */
    static Authorization authorise(ServerPlayer actor, Act act, @Nullable LockRecord nativeLock,
                                   boolean inJurisdiction) {
        if (!lawEnabled()) {
            return Authorization.DISABLED;
        }
        UUID id = actor.getUUID();
        var custody = actor.getServer() == null ? Optional.<dev.otectus.mcacrime.captivity.CustodyRecord>empty()
                : dev.otectus.mcacrime.captivity.CustodyRegistry.get(actor.getServer(), id);
        Facts facts = new Facts(true, id,
                nativeLock != null && carriesKey(actor.getInventory(), nativeLock),
                nativeLock != null && nativeLock.owner() == null && nativeLock.lockId().equals(act.lockId())
                        && nativeLock.bindingRevision() == act.bindingRevision()
                        && dev.otectus.mcacrime.guard.GuardAuthority.mayAccessLock(actor, act.dimension(), act.position()),
                custody.isPresent() && !custody.get().isLawful(),
                dev.otectus.mcacrime.jail.JailService.isJailed(actor),
                inJurisdiction, wildernessIsCrime(), villageOwnsUnownedLocks());
        return decide(act, facts);
    }

    /**
     * What the table is read from, gathered from server state by {@link #authorise}; from here on the decision is
     * a pure function, testable row by row.
     *
     * @param keyHolder       the actor carries a key or ring entry the ordinary opening rules accept (native only)
     * @param officerTask     an on-duty officer whose current task authorises this lock
     * @param escapingCaptive the actor is held in unlawful custody
     * @param lawfulPrisoner  the actor is serving a lawful sentence (the jailbreak path charges the escape)
     * @param inJurisdiction  the act happened inside a village's jurisdiction
     */
    record Facts(boolean lawEnabled, UUID actor, boolean keyHolder, boolean officerTask, boolean escapingCaptive,
                 boolean lawfulPrisoner, boolean inJurisdiction, boolean wildernessIsCrime,
                 boolean villageOwnsUnownedLocks) {
    }

    /** The authorisation table, in the order the class comment gives it. */
    static Authorization decide(Act act, Facts facts) {
        if (!facts.lawEnabled()) {
            return Authorization.DISABLED;
        }
        if (act.owner() != null && act.owner().equals(facts.actor())) {
            return Authorization.OWNER;
        }
        if (act.accessGranted()) {
            return Authorization.ACCESS_GRANT;
        }
        if (facts.keyHolder()) {
            return Authorization.KEY_HOLDER;
        }
        if (facts.officerTask()) {
            return Authorization.OFFICER_TASK;
        }
        if (facts.escapingCaptive()) {
            return Authorization.ESCAPING_CAPTIVE;
        }
        if (facts.lawfulPrisoner()) {
            return Authorization.LAWFUL_PRISONER;
        }
        if (!act.ownershipKnown()) {
            return Authorization.OWNERSHIP_UNKNOWN;
        }
        if (act.owner() == null && act.communal()) {
            return Authorization.UNAUTHORISED; // a policy says the settlement or the law owns what it protects
        }
        if (act.owner() == null && !facts.inJurisdiction()) {
            // A wilderness or dungeon lock: no village offence unless the server made it one.
            return facts.wildernessIsCrime() ? Authorization.UNAUTHORISED : Authorization.NO_LEGAL_OWNER;
        }
        if (act.owner() == null) {
            // Inside a village with no recorded owner: the village's law protects it only when the server
            // says unowned locks in a settlement are the settlement's.
            return facts.villageOwnsUnownedLocks() ? Authorization.UNAUTHORISED : Authorization.NO_LEGAL_OWNER;
        }
        return Authorization.UNAUTHORISED;
    }

    /** Whether the inventory holds a key, or a ring entry, that the ordinary opening rules accept. */
    static boolean carriesKey(Inventory inventory, LockRecord lock) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty() || !stack.hasTag()) {
                continue;
            }
            Optional<KeyBinding> single = KeyBinding.read(stack.getTag());
            if (single.isPresent() && LockAccess.opens(lock, single.get())) {
                return true;
            }
            for (KeyBinding onRing : KeyRingBindings.read(stack.getTag())) {
                if (LockAccess.opens(lock, onRing)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean lawEnabled() {
        try {
            return McaCrimeConfig.COMMON.lockTamperingLaw.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    private static boolean wildernessIsCrime() {
        try {
            return McaCrimeConfig.COMMON.wildernessTamperingIsCrime.get();
        } catch (IllegalStateException notLoaded) {
            return false;
        }
    }

    private static boolean villageOwnsUnownedLocks() {
        try {
            return McaCrimeConfig.COMMON.villageOwnsUnownedLocks.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    /** Server stop: operation ids belong to one session. */
    public static void clear() {
        synchronized (JUDGED) {
            JUDGED.clear();
        }
    }
}
