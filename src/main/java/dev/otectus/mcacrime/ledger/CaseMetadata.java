package dev.otectus.mcacrime.ledger;

import net.minecraft.nbt.CompoundTag;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Persisted case-level metadata that sits beside {@link CrimeRecord} in {@link CaseManagementStore}
 * (0.9.7, world schema 20). Holds public attribution state separately from server-truth {@code offender},
 * per-jurisdiction sequential case numbering, captured display snapshots for offline/unloaded lookup,
 * archival state, and prior-served/paid credit for force-reopened cases.
 */
public record CaseMetadata(
        UUID caseId,
        int caseNumber,
        String scopeKey,
        Attribution attribution,
        long identifiedAtTick,
        String offenderNameSnapshot,
        String victimNameSnapshot,
        String landmarkHint,
        boolean investigationClosed,
        boolean archived,
        long archivedAtTick,
        long priorServedTicksCredit,
        long priorFinePaidCredit,
        boolean postClosureEvidenceFlag,
        int revision) {

    public static final String WILDERNESS_SCOPE = "wilderness";

    /** What the village watch or public may know about who committed the offense. */
    public enum Attribution {
        /** Incident occurred or was reported without identifying a suspect. */
        UNIDENTIFIED,
        /** Low-confidence lead exists; watch has not named a suspect publicly. */
        LEAD_ONLY,
        /** Officers have an internal lead below public-warrant/publication threshold. */
        IDENTIFIED_INTERNAL,
        /** Lawfully identified to the watch and eligible for public disclosure policies. */
        PUBLICLY_IDENTIFIED;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Attribution parse(@Nullable String raw) {
            if (raw != null) {
                for (Attribution value : values()) {
                    if (value.name().equalsIgnoreCase(raw)) {
                        return value;
                    }
                }
            }
            return UNIDENTIFIED;
        }
    }

    public CaseMetadata {
        Objects.requireNonNull(caseId, "caseId");
        caseNumber = Math.max(1, caseNumber);
        scopeKey = scopeKey == null || scopeKey.isBlank() ? WILDERNESS_SCOPE : clip(scopeKey, 128);
        attribution = attribution == null ? Attribution.UNIDENTIFIED : attribution;
        identifiedAtTick = Math.max(0L, identifiedAtTick);
        offenderNameSnapshot = clip(offenderNameSnapshot, 64);
        victimNameSnapshot = clip(victimNameSnapshot, 64);
        landmarkHint = clip(landmarkHint, 64);
        archivedAtTick = Math.max(0L, archivedAtTick);
        priorServedTicksCredit = Math.max(0L, priorServedTicksCredit);
        priorFinePaidCredit = Math.max(0L, priorFinePaidCredit);
        revision = Math.max(0, revision);
    }

    public boolean publiclyIdentified() {
        return attribution == Attribution.PUBLICLY_IDENTIFIED;
    }

    public boolean internalLeadKnown() {
        return attribution == Attribution.IDENTIFIED_INTERNAL || attribution == Attribution.PUBLICLY_IDENTIFIED;
    }

    public String shortRef() {
        return scopeKey + "#" + caseNumber;
    }

    public CaseMetadata withAttribution(Attribution nextAttribution, long tick, @Nullable String offenderName) {
        Attribution resolved = nextAttribution == null ? attribution : nextAttribution;
        long idTick = resolved.ordinal() >= Attribution.IDENTIFIED_INTERNAL.ordinal() && identifiedAtTick == 0L
                ? Math.max(0L, tick) : identifiedAtTick;
        String snapshot = offenderName != null && !offenderName.isBlank() ? offenderName : offenderNameSnapshot;
        return new CaseMetadata(caseId, caseNumber, scopeKey, resolved, idTick, snapshot,
                victimNameSnapshot, landmarkHint,
                resolved == Attribution.PUBLICLY_IDENTIFIED ? false : investigationClosed,
                archived, archivedAtTick, priorServedTicksCredit, priorFinePaidCredit,
                postClosureEvidenceFlag, revision + 1);
    }

    public CaseMetadata withSnapshots(@Nullable String offenderName, @Nullable String victimName,
                                      @Nullable String landmark) {
        String nextOffender = offenderName != null && !offenderName.isBlank() ? clip(offenderName, 64)
                : offenderNameSnapshot;
        String nextVictim = victimName != null && !victimName.isBlank() ? clip(victimName, 64) : victimNameSnapshot;
        String nextLandmark = landmark != null && !landmark.isBlank() ? clip(landmark, 64) : landmarkHint;
        if (nextOffender.equals(offenderNameSnapshot) && nextVictim.equals(victimNameSnapshot)
                && nextLandmark.equals(landmarkHint)) {
            return this;
        }
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, nextOffender,
                nextVictim, nextLandmark, investigationClosed, archived, archivedAtTick,
                priorServedTicksCredit, priorFinePaidCredit, postClosureEvidenceFlag, revision + 1);
    }

    public CaseMetadata withInvestigationClosed(boolean closed) {
        if (investigationClosed == closed) {
            return this;
        }
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, offenderNameSnapshot,
                victimNameSnapshot, landmarkHint, closed, archived, archivedAtTick,
                priorServedTicksCredit, priorFinePaidCredit, postClosureEvidenceFlag, revision + 1);
    }

    public CaseMetadata withArchived(boolean archivedNow, long atTick) {
        if (archived == archivedNow) {
            return this;
        }
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, offenderNameSnapshot,
                victimNameSnapshot, landmarkHint, investigationClosed, archivedNow, archivedNow ? Math.max(0L, atTick) : 0L,
                priorServedTicksCredit, priorFinePaidCredit, postClosureEvidenceFlag, revision + 1);
    }

    public CaseMetadata withAddedCredits(long servedTicksDelta, long finePaidDelta) {
        long served = Math.max(priorServedTicksCredit, addSat(priorServedTicksCredit, Math.max(0L, servedTicksDelta)));
        long fine = Math.max(priorFinePaidCredit, addSat(priorFinePaidCredit, Math.max(0L, finePaidDelta)));
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, offenderNameSnapshot,
                victimNameSnapshot, landmarkHint, false, false, 0L, served, fine,
                false, revision + 1);
    }

    public CaseMetadata withPostClosureEvidence(boolean flag) {
        if (postClosureEvidenceFlag == flag) {
            return this;
        }
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, offenderNameSnapshot,
                victimNameSnapshot, landmarkHint, investigationClosed, archived, archivedAtTick,
                priorServedTicksCredit, priorFinePaidCredit, flag, revision + 1);
    }

    public CaseMetadata bumpedRevision() {
        return new CaseMetadata(caseId, caseNumber, scopeKey, attribution, identifiedAtTick, offenderNameSnapshot,
                victimNameSnapshot, landmarkHint, investigationClosed, archived, archivedAtTick,
                priorServedTicksCredit, priorFinePaidCredit, postClosureEvidenceFlag, revision + 1);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("caseId", caseId);
        tag.putInt("caseNumber", caseNumber);
        tag.putString("scopeKey", scopeKey);
        tag.putString("attribution", attribution.id());
        if (identifiedAtTick > 0L) tag.putLong("identifiedAt", identifiedAtTick);
        if (!offenderNameSnapshot.isEmpty()) tag.putString("offenderName", offenderNameSnapshot);
        if (!victimNameSnapshot.isEmpty()) tag.putString("victimName", victimNameSnapshot);
        if (!landmarkHint.isEmpty()) tag.putString("landmark", landmarkHint);
        if (investigationClosed) tag.putBoolean("investigationClosed", true);
        if (archived) {
            tag.putBoolean("archived", true);
            tag.putLong("archivedAt", archivedAtTick);
        }
        if (priorServedTicksCredit > 0L) tag.putLong("servedCredit", priorServedTicksCredit);
        if (priorFinePaidCredit > 0L) tag.putLong("fineCredit", priorFinePaidCredit);
        if (postClosureEvidenceFlag) tag.putBoolean("postClosureEvidence", true);
        tag.putInt("revision", revision);
        return tag;
    }

    @Nullable
    public static CaseMetadata load(@Nullable CompoundTag tag) {
        if (tag == null || !tag.hasUUID("caseId") || tag.getInt("caseNumber") <= 0) {
            return null;
        }
        return new CaseMetadata(
                tag.getUUID("caseId"),
                tag.getInt("caseNumber"),
                tag.getString("scopeKey"),
                Attribution.parse(tag.getString("attribution")),
                tag.getLong("identifiedAt"),
                tag.getString("offenderName"),
                tag.getString("victimName"),
                tag.getString("landmark"),
                tag.getBoolean("investigationClosed"),
                tag.getBoolean("archived"),
                tag.getLong("archivedAt"),
                tag.getLong("servedCredit"),
                tag.getLong("fineCredit"),
                tag.getBoolean("postClosureEvidence"),
                tag.getInt("revision"));
    }

    private static long addSat(long a, long b) {
        long sum = a + b;
        return sum < a ? Long.MAX_VALUE : sum;
    }

    private static String clip(@Nullable String raw, int max) {
        if (raw == null) {
            return "";
        }
        String clean = raw.replaceAll("\\p{Cntrl}", " ").strip();
        return clean.length() <= max ? clean : clean.substring(0, max);
    }
}
