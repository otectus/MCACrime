package dev.otectus.mcacrime.command;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Actor-, operation-, scope-, and selection-fingerprint-bound single-use confirmation tokens
 * for bulk or high-risk administrative case operations (0.9.7).
 */
public final class AdminConfirmationService {

    public enum Status {
        VALID,
        MISSING_TOKEN,
        EXPIRED,
        MISMATCH_OPERATION,
        MISMATCH_SCOPE,
        SELECTION_CHANGED,
        WRONG_TOKEN
    }

    public record PendingToken(
            String token,
            String actorKey,
            String operation,
            String scope,
            String selectionFingerprint,
            List<UUID> caseIds,
            long createdAtMs,
            long expiresAtMs) {
    }

    public record CheckResult(Status status, @Nullable PendingToken pending) {
        public boolean ok() {
            return status == Status.VALID;
        }
    }

    private static final SecureRandom RNG = new SecureRandom();
    private static final Map<String, PendingToken> TOKENS = new ConcurrentHashMap<>();

    private AdminConfirmationService() {
    }

    public static PendingToken issue(String actorKey, String operation, String scope,
                                     List<UUID> caseIds, int ttlSeconds) {
        long now = System.currentTimeMillis();
        long ttl = Math.max(10L, ttlSeconds) * 1000L;
        String token = generateToken();
        String fp = fingerprint(caseIds);
        PendingToken pending = new PendingToken(token, actorKey, operation, scope, fp,
                List.copyOf(caseIds), now, now + ttl);
        TOKENS.put(actorKey, pending);
        return pending;
    }

    public static CheckResult consume(String actorKey, @Nullable String providedToken,
                                      String operation, String scope, List<UUID> currentCaseIds) {
        if (providedToken == null || providedToken.isBlank()) {
            return new CheckResult(Status.MISSING_TOKEN, null);
        }
        PendingToken pending = TOKENS.get(actorKey);
        if (pending == null) {
            return new CheckResult(Status.MISSING_TOKEN, null);
        }
        long now = System.currentTimeMillis();
        if (now > pending.expiresAtMs()) {
            TOKENS.remove(actorKey, pending);
            return new CheckResult(Status.EXPIRED, pending);
        }
        if (!pending.token().equalsIgnoreCase(providedToken.trim())) {
            return new CheckResult(Status.WRONG_TOKEN, pending);
        }
        if (!pending.operation().equals(operation)) {
            return new CheckResult(Status.MISMATCH_OPERATION, pending);
        }
        if (!pending.scope().equals(scope)) {
            return new CheckResult(Status.MISMATCH_SCOPE, pending);
        }
        String currentFp = fingerprint(currentCaseIds);
        if (!pending.selectionFingerprint().equals(currentFp)) {
            TOKENS.remove(actorKey, pending);
            return new CheckResult(Status.SELECTION_CHANGED, pending);
        }
        TOKENS.remove(actorKey, pending);
        return new CheckResult(Status.VALID, pending);
    }

    public static void clearAll() {
        TOKENS.clear();
    }

    public static String fingerprint(List<UUID> caseIds) {
        List<String> sorted = new ArrayList<>(caseIds.size());
        for (UUID id : caseIds) {
            if (id != null) {
                sorted.add(id.toString());
            }
        }
        Collections.sort(sorted);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String s : sorted) {
                md.update(s.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            return Integer.toHexString(sorted.hashCode());
        }
    }

    private static String generateToken() {
        byte[] bytes = new byte[4];
        RNG.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
