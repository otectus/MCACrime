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

    private ClientCaseRegistryData() {
    }

    public static void acceptPage(CaseRegistryPageS2CPacket packet) {
        latestPage = packet;
        worldRevision = Math.max(worldRevision, packet.worldCaseRevision());
        invalidationPending = false;
        localSeq++;
    }

    public static void acceptDetail(CaseDetailS2CPacket packet) {
        latestDetail = packet;
        worldRevision = Math.max(worldRevision, packet.worldCaseRevision());
        detailSeq++;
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
        worldRevision = 0L;
        invalidationPending = false;
        localSeq++;
        detailSeq++;
    }
}
