package dev.otectus.mcacrime.guard;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The persisted half of player guard service (0.8.0 review G, world schema 19): commissions, board tasks, reward
 * receipts and the handover memory anti-farming reads. Hosted by {@code CrimeWorldData}; bounded; read-only
 * whenever the world data is.
 */
public final class GuardStore {

    public static final int MAX_COMMISSIONS = 4096;
    public static final int MAX_TASKS = 4096;
    public static final int MAX_REWARDS = 8192;
    public static final int MAX_HANDOVERS = 4096;
    /** How long an ended commission is remembered, for history and to bar instant re-enrolment loops. */
    public static final long ENDED_RETENTION_TICKS = 24_000L * 30L;

    private final BooleanSupplier writable;
    private final Runnable dirty;
    private final Map<UUID, GuardCommission> commissions = new LinkedHashMap<>();
    private final Map<UUID, GuardTask> tasks = new LinkedHashMap<>();
    private final Map<UUID, GuardReward> rewards = new LinkedHashMap<>();
    /** "officer#subject" to the game time of the last rewarded handover of that subject by that officer. */
    private final Map<String, Long> handovers = new LinkedHashMap<>();
    /** Officer to the game time their last patrol was rewarded. */
    private final Map<UUID, Long> patrols = new LinkedHashMap<>();

    public GuardStore(BooleanSupplier writable, Runnable dirty) {
        this.writable = writable;
        this.dirty = dirty;
    }

    private boolean write() {
        if (!writable.getAsBoolean()) {
            return false;
        }
        dirty.run();
        return true;
    }

    // --- commissions -------------------------------------------------------------------------------------------

    @Nullable
    public GuardCommission commission(@Nullable UUID officer) {
        return officer == null ? null : commissions.get(officer);
    }

    public List<GuardCommission> commissions() {
        return new ArrayList<>(commissions.values());
    }

    public boolean put(GuardCommission commission) {
        if (commission == null || !commissions.containsKey(commission.officer()) && commissions.size() >= MAX_COMMISSIONS
                || !write()) {
            return false;
        }
        commissions.put(commission.officer(), commission);
        return true;
    }

    // --- tasks ----------------------------------------------------------------------------------------------------

    @Nullable
    public GuardTask task(@Nullable UUID id) {
        return id == null ? null : tasks.get(id);
    }

    public List<GuardTask> tasks() {
        return new ArrayList<>(tasks.values());
    }

    public boolean put(GuardTask task) {
        if (task == null || !tasks.containsKey(task.id()) && tasks.size() >= MAX_TASKS || !write()) {
            return false;
        }
        tasks.put(task.id(), task);
        return true;
    }

    public boolean removeTask(@Nullable UUID id) {
        if (id == null || !tasks.containsKey(id) || !write()) {
            return false;
        }
        return tasks.remove(id) != null;
    }

    /** Drops ended tasks older than a day, lapsed open ones, and settled rewards older than a day. */
    public void prune(long now) {
        List<UUID> stale = new ArrayList<>();
        for (GuardTask task : tasks.values()) {
            boolean ended = task.state() == GuardTask.State.DONE || task.state() == GuardTask.State.ENDED;
            if (ended && now - task.expiresAt() > 24_000L || !ended && now >= task.expiresAt() + 24_000L) {
                stale.add(task.id());
            }
        }
        if (!stale.isEmpty() && write()) {
            stale.forEach(tasks::remove);
        }
        List<UUID> settledRewards = new ArrayList<>();
        for (GuardReward reward : rewards.values()) {
            if (reward.settled() && now >= reward.at() && now - reward.at() > 24_000L) {
                settledRewards.add(reward.taskId());
            }
        }
        if (!settledRewards.isEmpty() && write()) {
            settledRewards.forEach(rewards::remove);
        }
    }

    // --- rewards ----------------------------------------------------------------------------------------------------

    @Nullable
    public GuardReward reward(@Nullable UUID taskId) {
        return taskId == null ? null : rewards.get(taskId);
    }

    public List<GuardReward> rewardsFor(UUID officer) {
        List<GuardReward> out = new ArrayList<>();
        for (GuardReward reward : rewards.values()) {
            if (reward.officer().equals(officer)) {
                out.add(reward);
            }
        }
        return out;
    }

    /** Writes a receipt once: a second receipt for the same task is refused, which is the no-double-pay rule. */
    public boolean record(GuardReward reward) {
        if (reward == null || rewards.containsKey(reward.taskId()) || rewards.size() >= MAX_REWARDS || !write()) {
            return false;
        }
        rewards.put(reward.taskId(), reward);
        return true;
    }

    public boolean update(GuardReward reward) {
        if (reward == null || !rewards.containsKey(reward.taskId()) || !write()) {
            return false;
        }
        rewards.put(reward.taskId(), reward);
        return true;
    }

    // --- anti-farming memory ------------------------------------------------------------------------------------------

    public long lastHandover(UUID officer, UUID subject) {
        Long at = handovers.get(officer + "#" + subject);
        return at == null ? Long.MIN_VALUE : at;
    }

    public void noteHandover(UUID officer, UUID subject, long now) {
        if (!write()) {
            return;
        }
        if (handovers.size() >= MAX_HANDOVERS) {
            handovers.remove(handovers.keySet().iterator().next());
        }
        handovers.put(officer + "#" + subject, now);
    }

    public long lastPatrol(UUID officer) {
        Long at = patrols.get(officer);
        return at == null ? Long.MIN_VALUE : at;
    }

    public void notePatrol(UUID officer, long now) {
        if (write()) {
            if (patrols.size() >= MAX_COMMISSIONS && !patrols.containsKey(officer)) {
                patrols.remove(patrols.keySet().iterator().next());
            }
            patrols.put(officer, now);
        }
    }

    // --- persistence -----------------------------------------------------------------------------------------------------

    public void save(CompoundTag root) {
        ListTag commissionList = new ListTag();
        commissions.values().forEach(c -> commissionList.add(c.save()));
        root.put("guardCommissions", commissionList);
        ListTag taskList = new ListTag();
        tasks.values().forEach(t -> taskList.add(t.save()));
        root.put("guardTasks", taskList);
        ListTag rewardList = new ListTag();
        rewards.values().forEach(r -> rewardList.add(r.save()));
        root.put("guardRewards", rewardList);
        CompoundTag handoverTag = new CompoundTag();
        handovers.forEach(handoverTag::putLong);
        root.put("guardHandovers", handoverTag);
        CompoundTag patrolTag = new CompoundTag();
        patrols.forEach((officer, at) -> patrolTag.putLong(officer.toString(), at));
        root.put("guardPatrols", patrolTag);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        commissions.clear();
        tasks.clear();
        rewards.clear();
        handovers.clear();
        patrols.clear();
        ListTag commissionList = root.getList("guardCommissions", Tag.TAG_COMPOUND);
        for (int i = 0; i < commissionList.size(); i++) {
            GuardCommission c = GuardCommission.load(commissionList.getCompound(i));
            if (c == null || commissions.size() >= MAX_COMMISSIONS) {
                quarantine.accept("guard commission", commissionList.getCompound(i));
            } else {
                commissions.put(c.officer(), c);
            }
        }
        ListTag taskList = root.getList("guardTasks", Tag.TAG_COMPOUND);
        for (int i = 0; i < taskList.size(); i++) {
            GuardTask t = GuardTask.load(taskList.getCompound(i));
            if (t == null || tasks.size() >= MAX_TASKS) {
                quarantine.accept("guard task", taskList.getCompound(i));
            } else {
                tasks.put(t.id(), t);
            }
        }
        ListTag rewardList = root.getList("guardRewards", Tag.TAG_COMPOUND);
        for (int i = 0; i < rewardList.size(); i++) {
            GuardReward r = GuardReward.load(rewardList.getCompound(i));
            if (r == null || rewards.size() >= MAX_REWARDS) {
                quarantine.accept("guard reward", rewardList.getCompound(i));
            } else {
                rewards.put(r.taskId(), r);
            }
        }
        CompoundTag handoverTag = root.getCompound("guardHandovers");
        for (String key : handoverTag.getAllKeys()) {
            if (handovers.size() < MAX_HANDOVERS) {
                handovers.put(key, handoverTag.getLong(key));
            }
        }
        CompoundTag patrolTag = root.getCompound("guardPatrols");
        for (String key : patrolTag.getAllKeys()) {
            try {
                patrols.put(UUID.fromString(key), patrolTag.getLong(key));
            } catch (IllegalArgumentException malformed) {
                // a key that is not a UUID is dropped: it is a cooldown, not a record anybody relies on
            }
        }
    }
}
