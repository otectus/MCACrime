package dev.otectus.mcacrime.compat.exposure;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcacrime.compat.ExposureBridge;
import dev.otectus.mcacrime.evidence.EvidenceService;
import dev.otectus.mcacrime.ledger.CrimeContext;
import dev.otectus.mcacrime.ledger.CrimeRecord;
import dev.otectus.mcacrime.mask.Masks;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Turns a verified Exposure capture into case evidence (0.8.0 review I3). Reached only by name from
 * {@link ExposureBridge}; names no Exposure type, only its event's class name and public fields.
 *
 * <h2>What a photograph can establish</h2>
 *
 * <p>That at a server-recorded moment the photographer stood here, and a subject was in range, in line of sight and in
 * front of the camera. Nothing about the image: its pixels are the camera client's, and are never read. So a capture
 * supports a case only when it was taken during or shortly after an act the server itself recorded, of a subject the
 * server itself confirmed was in view, near where the act happened. A photograph taken later beside somebody innocent
 * proves nothing and is not attached. A masked subject stays unknown. An imported image ({@code Projected}) is a
 * picture, not a capture.
 *
 * <h2>Why every subject is re-checked</h2>
 *
 * <p>Exposure 1.7.7 builds {@code entitiesInFrame} from UUIDs the camera client sends, resolved on the server without
 * a distance or visibility check. A modified client could name anybody loaded. The server's own range, view-cone and
 * line-of-sight test is what admits a subject; the client's list only nominates candidates.
 */
public final class ExposureCaptureAdapter {

    static final String EVENT = "io.github.mortuusars.exposure.forge.api.event.ModifyFrameDataEvent";
    /** Farther than this, nobody is identifiable in a photograph. */
    static final double MAX_RANGE = 48.0D;
    /** The half-angle of the cone treated as "in front of the camera": wider than any lens Exposure ships. */
    static final double VIEW_COS = Math.cos(Math.toRadians(50.0D));
    /** How soon after the act a capture still documents it: one minute. */
    static final long ACT_WINDOW_TICKS = 1_200L;
    /** How near the act's recorded position the subject must still be. */
    static final double ACT_RADIUS = 48.0D;
    static final int MAX_SUBJECTS = 16;
    static final int MAX_CASES_PER_SUBJECT = 4;

    private static Field playerField;
    private static Field frameField;
    private static Field entitiesField;
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private ExposureCaptureAdapter() {
    }

    /** Binds to the event and subscribes; returns the status line. Called once, from {@link ExposureBridge}. */
    @SuppressWarnings("unchecked")
    public static String register() throws ReflectiveOperationException {
        Class<?> type = Class.forName(EVENT);
        if (!Event.class.isAssignableFrom(type)) {
            return "unsupported:ModifyFrameDataEvent is not a Forge event";
        }
        Field player = type.getField("player");
        Field frame = type.getField("frame");
        Field entities = type.getField("entitiesInFrame");
        if (!ServerPlayer.class.isAssignableFrom(player.getType()) || !CompoundTag.class.isAssignableFrom(frame.getType())
                || !List.class.isAssignableFrom(entities.getType())) {
            return "unsupported:ModifyFrameDataEvent no longer carries a server player, a frame and its entities";
        }
        playerField = player;
        frameField = frame;
        entitiesField = entities;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, (Class<Event>) type,
                ExposureCaptureAdapter::onEvent);
        return "ready (server-verified subjects only; image content never used)";
    }

    private static void onEvent(Event event) {
        try {
            Object player = playerField.get(event);
            Object frame = frameField.get(event);
            Object entities = entitiesField.get(event);
            if (player instanceof ServerPlayer photographer && frame instanceof CompoundTag tag
                    && entities instanceof List<?> claimed) {
                ExposureBridge.captured(onCapture(photographer, tag, claimed));
            }
        } catch (Throwable t) {
            if (WARNED.compareAndSet(false, true)) {
                McaCrime.LOGGER.warn("MCA: Crime - the Exposure capture adapter failed once and is now silent; "
                        + "Exposure itself is unaffected.", t);
            }
        }
    }

    /** Returns how many case attachments the capture produced. */
    static int onCapture(ServerPlayer photographer, CompoundTag frame, List<?> claimed) {
        if (claimed.isEmpty() || frame.getBoolean("Projected") || !EvidenceService.enabled()) {
            return 0;
        }
        String reference = EvidenceService.frameReference(frame);
        if (reference == null || !frame.hasUUID("PhotographerId")
                || !photographer.getUUID().equals(frame.getUUID("PhotographerId"))) {
            return 0; // the server stamps the photographer; a frame that disagrees is not this capture
        }
        ServerLevel level = photographer.serverLevel();
        long now = level.getGameTime();
        CrimeWorldData data = CrimeWorldData.get(level.getServer());
        int attached = 0;
        int seen = 0;
        for (Object each : claimed) {
            if (seen++ >= MAX_SUBJECTS) {
                break;
            }
            if (!(each instanceof LivingEntity subject) || subject == photographer || !subject.isAlive()
                    || subject.level() != level) {
                continue;
            }
            OptionalDouble distance = confirmed(photographer, subject);
            if (distance.isEmpty() || Masks.isMasked(subject)) {
                continue;
            }
            int cases = 0;
            for (CrimeRecord record : data.recordsForOffender(subject.getUUID())) {
                if (cases >= MAX_CASES_PER_SUBJECT) {
                    break;
                }
                long after = now - record.timeCommitted();
                if (after < 0L || after > ACT_WINDOW_TICKS || !nearAct(record, level, subject)) {
                    continue;
                }
                cases++;
                Map<String, String> facts = new LinkedHashMap<>();
                facts.put("photographer", photographer.getGameProfile().getName());
                facts.put("subject", subject.getDisplayName().getString());
                facts.put("distance", String.format(Locale.ROOT, "%.0f blocks", distance.getAsDouble()));
                facts.put("after_act", (after / 20L) + "s");
                facts.put("content", "not verified");
                if (EvidenceService.attachVerifiedCapture(level, record.id(), reference, photographer.getUUID(),
                        subject, subject.blockPosition(), facts).ok()) {
                    attached++;
                }
            }
        }
        return attached;
    }

    /** The server's own test that a subject was photographable: range, in front of the camera, line of sight. */
    static OptionalDouble confirmed(ServerPlayer photographer, LivingEntity subject) {
        Vec3 eye = photographer.getEyePosition();
        Vec3 target = subject.getBoundingBox().getCenter();
        double distance = eye.distanceTo(target);
        if (distance > MAX_RANGE || distance < 1.0E-3D) {
            return OptionalDouble.empty();
        }
        Vec3 look = photographer.getViewVector(1.0F).normalize();
        if (look.dot(target.subtract(eye).normalize()) < VIEW_COS || !photographer.hasLineOfSight(subject)) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(distance);
    }

    /** Whether the case's recorded act happened in this dimension near where the subject now is. */
    static boolean nearAct(CrimeRecord record, ServerLevel level, LivingEntity subject) {
        String dimension = record.context().get(CrimeContext.INCIDENT_DIMENSION);
        BlockPos at = EvidenceService.incidentPosition(record);
        return at != null && level.dimension().location().toString().equals(dimension)
                && at.getCenter().distanceTo(subject.position()) <= ACT_RADIUS;
    }

    /** For tests: whether a frame tag is a capture rather than an imported picture. */
    static boolean isCapture(@Nullable CompoundTag frame) {
        return frame != null && !frame.getBoolean("Projected") && EvidenceService.frameReference(frame) != null;
    }
}
