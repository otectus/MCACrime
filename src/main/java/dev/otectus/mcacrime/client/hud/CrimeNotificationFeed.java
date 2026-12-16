package dev.otectus.mcacrime.client.hud;

import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * Pure client-side notification queue that deduplicates and consolidates legal-status changes into
 * at most 3 non-intrusive HUD toasts.
 */
public final class CrimeNotificationFeed {

    public enum Severity {
        INFO,
        SUCCESS,
        WARNING,
        DANGER
    }

    public record Toast(String dedupeKey,
                        Component title,
                        Component detail,
                        Severity severity,
                        long createdAtMs,
                        long expiresAtMs,
                        int repeatCount) {
        public float remainingFraction(long nowMs) {
            long total = Math.max(1L, expiresAtMs - createdAtMs);
            long rem = Math.max(0L, expiresAtMs - nowMs);
            return Math.max(0.0F, Math.min(1.0F, (float) rem / (float) total));
        }

        public float ageMs(long nowMs) {
            return (float) Math.max(0L, nowMs - createdAtMs);
        }
    }

    public static final int MAX_ACTIVE = 3;
    private static final Deque<Toast> TOASTS = new ArrayDeque<>();

    private CrimeNotificationFeed() {
    }

    public static synchronized void push(String dedupeKey, Component title, Component detail,
                                         Severity severity, long nowMs, long durationMs) {
        if (title == null) {
            return;
        }
        String key = dedupeKey == null ? "" : dedupeKey;
        long clampedDuration = Math.max(1500L, Math.min(12000L, durationMs));
        pruneExpiredLocked(nowMs);

        if (!key.isEmpty()) {
            Iterator<Toast> it = TOASTS.iterator();
            List<Toast> rebuilt = new ArrayList<>(TOASTS.size());
            boolean merged = false;
            while (it.hasNext()) {
                Toast existing = it.next();
                if (!merged && key.equals(existing.dedupeKey())) {
                    rebuilt.add(new Toast(key, title, detail == null ? Component.empty() : detail,
                            severity == null ? Severity.INFO : severity,
                            existing.createdAtMs(), nowMs + clampedDuration, existing.repeatCount() + 1));
                    merged = true;
                } else {
                    rebuilt.add(existing);
                }
            }
            if (merged) {
                TOASTS.clear();
                TOASTS.addAll(rebuilt);
                return;
            }
        }

        while (TOASTS.size() >= MAX_ACTIVE) {
            TOASTS.pollFirst();
        }
        TOASTS.addLast(new Toast(key, title, detail == null ? Component.empty() : detail,
                severity == null ? Severity.INFO : severity,
                nowMs, nowMs + clampedDuration, 1));
    }

    public static synchronized List<Toast> active(long nowMs) {
        pruneExpiredLocked(nowMs);
        return List.copyOf(TOASTS);
    }

    public static synchronized void clear() {
        TOASTS.clear();
    }

    private static void pruneExpiredLocked(long nowMs) {
        TOASTS.removeIf(toast -> nowMs >= toast.expiresAtMs());
    }
}
