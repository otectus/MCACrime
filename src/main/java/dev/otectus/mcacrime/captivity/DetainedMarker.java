package dev.otectus.mcacrime.captivity;

import dev.otectus.mcacrime.restraint.PhysicalRestraintState;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Cross-mod persistent-data contract ({@code XM-007}): maintains the boolean tag
 * {@code mcacrime:detained} on NPCs that are currently captive, physically restrained, tethered,
 * or held in a detention device so companion mods (e.g. MCA: Quests, Townstead) can skip them
 * without static linkage.
 */
public final class DetainedMarker {

    public static final String PERSISTENT_DATA_KEY = "mcacrime:detained";

    private DetainedMarker() {
    }

    /** Whether {@code data} currently considers {@code subjectId} detained or physically restrained. */
    public static boolean isDetained(@Nullable CrimeWorldData data, @Nullable UUID subjectId) {
        if (data == null || subjectId == null) {
            return false;
        }
        if (data.isCaptive(subjectId)) {
            return true;
        }
        PhysicalRestraintState state = data.physicalRestraint(subjectId);
        return state != null && (state.restrained() || state.detentionId() != null || state.tetherId() != null);
    }

    /** Reconciles the {@code mcacrime:detained} flag on an NPC from {@code data}. */
    public static void sync(@Nullable LivingEntity entity, @Nullable CrimeWorldData data) {
        if (entity == null || entity instanceof Player || entity.level().isClientSide()) {
            return;
        }
        set(entity, isDetained(data, entity.getUUID()));
    }

    /** Explicitly sets or removes {@code mcacrime:detained} on an entity's persistent data. */
    public static void set(@Nullable Entity entity, boolean detained) {
        if (entity == null || entity instanceof Player) {
            return;
        }
        CompoundTag tag = entity.getPersistentData();
        if (detained) {
            tag.putBoolean(PERSISTENT_DATA_KEY, true);
        } else if (tag.contains(PERSISTENT_DATA_KEY)) {
            tag.remove(PERSISTENT_DATA_KEY);
        }
    }

    /** Unconditionally clears {@code mcacrime:detained} (e.g. on death, conversion, or cleanup). */
    public static void clear(@Nullable Entity entity) {
        if (entity == null) {
            return;
        }
        CompoundTag tag = entity.getPersistentData();
        if (tag.contains(PERSISTENT_DATA_KEY)) {
            tag.remove(PERSISTENT_DATA_KEY);
        }
    }

    /** True when {@code entity}'s persistent data currently carries {@code mcacrime:detained = true}. */
    public static boolean isMarked(@Nullable Entity entity) {
        return entity != null && entity.getPersistentData().getBoolean(PERSISTENT_DATA_KEY);
    }
}
