package dev.otectus.mcacrime.client;

import dev.otectus.mcacrime.network.CaseDetailS2CPacket;
import dev.otectus.mcacrime.network.CaseRegistryPageS2CPacket;
import dev.otectus.mcacrime.news.CrimeNewsData;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Display-only client cache for the server-filtered Case Registry & Detail views (0.9.7).
 */
public final class ClientCaseRegistryData {

    private static volatile CaseRegistryPageS2CPacket latestPage;
    private static volatile CaseDetailS2CPacket latestDetail;
    private static volatile long worldRevision;
    private static volatile int localSeq;
    private static volatile int detailSeq;
    private static volatile boolean invalidationPending;
    @Nullable
    private static volatile UUID selectedCaseId;
    /** Client ticks since the shown detail arrived: how far its sentence has run since the server read it out. */
    private static volatile int detailAge;
    /** The last detail showed a different custody or disposition than the one before, so the list is behind it. */
    private static volatile boolean listStale;

    private ClientCaseRegistryData() {
    }

    public static void acceptPage(CaseRegistryPageS2CPacket packet) {
        latestPage = packet;
        worldRevision = Math.max(worldRevision, packet.worldCaseRevision());
        invalidationPending = false;
        localSeq++;
    }

    public static void acceptDetail(CaseDetailS2CPacket packet) {
        CaseDetailS2CPacket before = latestDetail;
        listStale |= before != null && before.caseId().equals(packet.caseId()) && !status(before).equals(status(packet));
        latestDetail = packet;
        detailAge = 0;
        worldRevision = Math.max(worldRevision, packet.worldCaseRevision());
        detailSeq++;
    }

    private static String status(CaseDetailS2CPacket packet) {
        var d = packet.detail();
        return d == null ? "" : d.resolution() + "/" + d.custodyStatusKey() + "/" + d.facilityName();
    }

    /** One client tick, not counted while the game is paused. */
    public static void tick() {
        if (latestDetail != null && detailAge < Integer.MAX_VALUE) {
            detailAge++;
        }
    }

    /**
     * What is left of the shown sentence now (1.0.4).
     *
     * <p>The server reads the clock out when asked; this carries it on between readings, whether or not the screen is
     * open, and the next reading replaces it. A paused sentence stands still, because it is standing still.
     */
    public static long sentenceTicksLeft() {
        var d = latestDetail == null ? null : latestDetail.detail();
        if (d == null) {
            return 0L;
        }
        return d.pauseKey().isEmpty() ? Math.max(0L, d.remainingJailTicks() - detailAge) : d.remainingJailTicks();
    }

    /** How old a reading may get while somebody is looking at it. */
    static final int REFRESH_TICKS = 100;
    /** The same once the shown sentence has run out and only the server can say what happened next. */
    static final int REFRESH_EXPIRED_TICKS = 20;

    /**
     * Whether the selected case should be asked about again, {@code sinceAsked} ticks after the last time.
     * A closed case is settled and is never polled.
     */
    public static boolean detailDue(int sinceAsked) {
        var d = latestDetail == null ? null : latestDetail.detail();
        if (selectedCaseId == null || d == null || !selectedCaseId.equals(d.caseId())
                || "settled".equals(d.custodyStatusKey())) {
            return false;
        }
        boolean ranOut = d.remainingJailTicks() > 0L && sentenceTicksLeft() == 0L;
        return sinceAsked >= (ranOut ? REFRESH_EXPIRED_TICKS : REFRESH_TICKS);
    }

    /** True once after a detail arrives that the list no longer agrees with. */
    public static boolean takeListStale() {
        boolean stale = listStale;
        listStale = false;
        return stale;
    }

    public static void invalidate(long newRevision) {
        if (newRevision > worldRevision) {
            worldRevision = newRevision;
        }
        invalidationPending = true;
        localSeq++;
    }

    public static void selectCase(@Nullable UUID caseId) {
        selectedCaseId = caseId;
    }

    @Nullable
    public static UUID selectedCaseId() {
        return selectedCaseId;
    }

    @Nullable
    public static CaseRegistryPageS2CPacket page() {
        return latestPage;
    }

    @Nullable
    public static CaseDetailS2CPacket detail() {
        return latestDetail;
    }

    public static long worldRevision() {
        return worldRevision;
    }

    public static int seq() {
        return localSeq;
    }

    public static int detailSeq() {
        return detailSeq;
    }

    public static boolean invalidationPending() {
        return invalidationPending;
    }

    public static void clearInvalidation() {
        invalidationPending = false;
    }

    public static int newsCategoryMask() {
        CaseRegistryPageS2CPacket p = latestPage;
        return p == null ? CrimeNewsData.CAT_ALL : p.newsCategoryMask();
    }

    public static boolean newsEnabled() {
        CaseRegistryPageS2CPacket p = latestPage;
        return p == null || p.newsEnabled();
    }

    public static void clear() {
        latestPage = null;
        latestDetail = null;
        selectedCaseId = null;
        detailAge = 0;
        listStale = false;
        worldRevision = 0L;
        invalidationPending = false;
        localSeq++;
        detailSeq++;
    }
}
