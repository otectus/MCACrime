package dev.otectus.mcacrime.bounty.pursuit;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Persisted store for active bounty-guard pursuits, pre-intake rescue-window escorts, and per-target
 * pursuit/escape cooldowns (1.0.1 §§3-4). Hosted inside {@code CrimeWorldData.store(BountyPursuitStore.class)}.
 */
public final class BountyPursuitStore {

    private static final String NBT_KEY = "bountyPursuits";
    private static final int MAX_ENCOUNTERS = 64;
    private static final int MAX_COOLDOWNS = 1024;

    private final BooleanSupplier writable;
    private final Runnable markDirty;

    private final Map<UUID, BountyEncounter> encounters = new LinkedHashMap<>();
    private final Map<UUID, UUID> activeByTarget = new LinkedHashMap<>();
    private final Map<UUID, UUID> encounterByGuard = new LinkedHashMap<>();
    private final Map<UUID, Long> cooldownUntil = new LinkedHashMap<>();

    public BountyPursuitStore(BooleanSupplier writable, Runnable markDirty) {
        this.writable = writable;
        this.markDirty = markDirty;
    }

    public List<BountyEncounter> activeEncounters() {
        List<BountyEncounter> out = new ArrayList<>();
        for (BountyEncounter enc : encounters.values()) {
            if (enc.state().active()) {
                out.add(enc);
            }
        }
        return out;
    }

    public int activeCount() {
        int n = 0;
        for (BountyEncounter enc : encounters.values()) {
            if (enc.state().active()) {
                n++;
            }
        }
        return n;
    }

    @Nullable
    public BountyEncounter encounter(@Nullable UUID encounterId) {
        return encounterId == null ? null : encounters.get(encounterId);
    }

    @Nullable
    public BountyEncounter activeForTarget(@Nullable UUID targetPlayerId) {
        if (targetPlayerId == null) {
            return null;
        }
        UUID id = activeByTarget.get(targetPlayerId);
        BountyEncounter enc = id == null ? null : encounters.get(id);
        return enc != null && enc.state().active() ? enc : null;
    }

    @Nullable
    public BountyEncounter activeForGuard(@Nullable UUID guardEntityId) {
        if (guardEntityId == null) {
            return null;
        }
        UUID id = encounterByGuard.get(guardEntityId);
        BountyEncounter enc = id == null ? null : encounters.get(id);
        return enc != null && enc.state().active() ? enc : null;
    }

    public boolean put(BountyEncounter encounter) {
        if (encounter == null || !writable.getAsBoolean()) {
            return false;
        }
        if (!encounters.containsKey(encounter.encounterId())) {
            pruneClosed();
            if (encounters.size() >= MAX_ENCOUNTERS) {
                return false;
            }
        }
        BountyEncounter prev = encounters.put(encounter.encounterId(), encounter);
        if (prev != null) {
            for (UUID g : prev.guardIds()) {
                encounterByGuard.remove(g, prev.encounterId());
            }
            if (encounter.encounterId().equals(activeByTarget.get(prev.targetPlayerId()))
                    && !encounter.state().active()) {
                activeByTarget.remove(prev.targetPlayerId());
            }
        }
        if (encounter.state().active()) {
            activeByTarget.put(encounter.targetPlayerId(), encounter.encounterId());
            for (UUID g : encounter.guardIds()) {
                encounterByGuard.put(g, encounter.encounterId());
            }
        } else {
            activeByTarget.remove(encounter.targetPlayerId(), encounter.encounterId());
        }
        markDirty.run();
        return true;
    }

    public boolean close(@Nullable UUID encounterId) {
        if (encounterId == null || !writable.getAsBoolean()) {
            return false;
        }
        BountyEncounter existing = encounters.get(encounterId);
        if (existing == null) {
            return false;
        }
        for (UUID g : existing.guardIds()) {
            encounterByGuard.remove(g, encounterId);
        }
        activeByTarget.remove(existing.targetPlayerId(), encounterId);
        encounters.remove(encounterId);
        markDirty.run();
        return true;
    }

    public boolean onCooldown(@Nullable UUID targetPlayerId, long now) {
        if (targetPlayerId == null) {
            return false;
        }
        Long until = cooldownUntil.get(targetPlayerId);
        return until != null && now < until;
    }

    public long cooldownRemaining(@Nullable UUID targetPlayerId, long now) {
        if (targetPlayerId == null) {
            return 0L;
        }
        Long until = cooldownUntil.get(targetPlayerId);
        return until == null || now >= until ? 0L : until - now;
    }

    public void stampCooldown(@Nullable UUID targetPlayerId, long untilTick, long now) {
        if (targetPlayerId == null || !writable.getAsBoolean()) {
            return;
        }
        cooldownUntil.entrySet().removeIf(e -> e.getValue() <= now);
        if (!cooldownUntil.containsKey(targetPlayerId) && cooldownUntil.size() >= MAX_COOLDOWNS) {
            var it = cooldownUntil.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        Long prev = cooldownUntil.get(targetPlayerId);
        long merged = prev == null ? untilTick : Math.max(prev, untilTick);
        cooldownUntil.put(targetPlayerId, merged);
        markDirty.run();
    }

    public void clearCooldown(@Nullable UUID targetPlayerId) {
        if (targetPlayerId != null && writable.getAsBoolean() && cooldownUntil.remove(targetPlayerId) != null) {
            markDirty.run();
        }
    }

    private void pruneClosed() {
        encounters.values().removeIf(e -> !e.state().active());
    }

    public void save(CompoundTag root) {
        pruneClosed();
        if (encounters.isEmpty() && cooldownUntil.isEmpty()) {
            return;
        }
        CompoundTag box = new CompoundTag();
        ListTag encList = new ListTag();
        for (BountyEncounter enc : encounters.values()) {
            if (enc.state().active()) {
                encList.add(enc.save());
            }
        }
        box.put("encounters", encList);

        CompoundTag cds = new CompoundTag();
        cooldownUntil.forEach((id, until) -> cds.putLong(id.toString(), until));
        box.put("cooldowns", cds);
        root.put(NBT_KEY, box);
    }

    public void load(CompoundTag root, BiConsumer<String, CompoundTag> quarantine) {
        encounters.clear();
        activeByTarget.clear();
        encounterByGuard.clear();
        cooldownUntil.clear();
        if (root == null || !root.contains(NBT_KEY, Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag box = root.getCompound(NBT_KEY);
        ListTag list = box.getList("encounters", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && encounters.size() < MAX_ENCOUNTERS; i++) {
            CompoundTag row = list.getCompound(i);
            Optional<BountyEncounter> parsed = BountyEncounter.load(row);
            if (parsed.isEmpty()) {
                if (quarantine != null) {
                    quarantine.accept("bountyPursuits", row);
                }
                continue;
            }
            BountyEncounter enc = parsed.get();
            if (!enc.state().active()) {
                continue;
            }
            // Enforce one active encounter per target on load
            if (activeByTarget.containsKey(enc.targetPlayerId())) {
                continue;
            }
            encounters.put(enc.encounterId(), enc);
            activeByTarget.put(enc.targetPlayerId(), enc.encounterId());
            for (UUID g : enc.guardIds()) {
                encounterByGuard.put(g, enc.encounterId());
            }
        }
        CompoundTag cds = box.getCompound("cooldowns");
        for (String key : cds.getAllKeys()) {
            if (cooldownUntil.size() >= MAX_COOLDOWNS) {
                break;
            }
            try {
                cooldownUntil.put(UUID.fromString(key), cds.getLong(key));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }
}
