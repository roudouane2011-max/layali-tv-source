package dev.layali.tv;

import java.util.Locale;

/** Pure trust rules (council 2026-12-17): never black, source truth,
 *  match-chip persistence, memory budget. No Android types. */
public final class TrustPolicy {
    private TrustPolicy() {}

    // ---- Never Black / surface owner ----
    /** Scene-only (Hero content faded) is allowed ONLY over a proven
     *  backdrop or the drawn match scene, and only while rows cover it. */
    public static boolean sceneOnlyAllowed(boolean backdropProven,
                                           boolean matchScene,
                                           boolean rowsCover) {
        return rowsCover && (backdropProven || matchScene);
    }

    /** A resumed screen whose surface is gone/invisible/transparent
     *  must be repaired unconditionally, whatever caused it. */
    public static boolean needsSurfaceRepair(boolean resumed, boolean visible,
                                             float alpha, int width, int height) {
        if (!resumed) return false;
        return !visible || alpha < 0.99f || width <= 0 || height <= 0;
    }

    /** Visible focus: a focused view counts only if actually drawn. */
    public static boolean focusVisible(boolean hasFocus, boolean visible,
                                       float alpha, int width, int height,
                                       boolean attached) {
        return hasFocus && visible && attached && alpha > 0.05f
                && width > 0 && height > 0;
    }

    // ---- Source truth ----
    public static final int SRC_UNKNOWN = 0, SRC_CONNECTED = 1,
            SRC_DISCONNECTED = 2, SRC_EXPIRED = 3, SRC_DEGRADED = 4;
    public static final int FAIL_TRANSIENT = 0, FAIL_LOCAL = 1,
            FAIL_AUTH = 2, FAIL_EXPIRED = 3, FAIL_LIMIT = 4;

    private static boolean transientError(String error) {
        String e = error == null ? "" : error.toLowerCase(Locale.ROOT);
        return e.contains("timeout") || e.contains("timed out")
                || e.contains("refresh-failed") || e.contains("empty-kept")
                || e.contains("persist-failed") || e.contains("unreachable")
                || e.contains("unknownhost") || e.contains("connect")
                || e.contains("socket") || e.contains("eof")
                || e.contains("http 408") || e.contains("http 429")
                || e.contains("http 5");
    }

    /** Migration + truth: a stored "disconnected" written by one
     *  transient/local failure is degraded, never proven disconnected. */
    public static int effectiveSourceState(int state, long lastOk,
                                           long lastFail, String error,
                                           long now) {
        if (state == SRC_DISCONNECTED && transientError(error))
            return SRC_DEGRADED;
        if (state == SRC_CONNECTED && lastOk <= 0) return SRC_DEGRADED;
        return state;
    }

    /** One transient failure degrades; only repeated failures across
     *  attempts, or a definitive auth/expiry answer, disconnect. */
    public static int sourceStateAfterFailure(int prevState, int failKind,
                                              int consecutiveFails) {
        if (failKind == FAIL_EXPIRED) return SRC_EXPIRED;
        if (failKind == FAIL_AUTH)
            return consecutiveFails >= 2 ? SRC_DISCONNECTED : SRC_DEGRADED;
        if (failKind == FAIL_LOCAL) return SRC_DEGRADED;
        if (failKind == FAIL_LIMIT) return SRC_DEGRADED;
        return consecutiveFails >= 3 ? SRC_DISCONNECTED : SRC_DEGRADED;
    }

    /** Only proven disconnected/expired sources hide their channels.
     *  Degraded (transient) channels stay visible and labelled. */
    public static boolean sourceHidesChannels(int effectiveState) {
        return effectiveState == SRC_DISCONNECTED
                || effectiveState == SRC_EXPIRED;
    }

    public static int classifySourceFailure(String error) {
        String e = error == null ? "" : error.toLowerCase(Locale.ROOT);
        if (e.contains("expired") || e.contains("auth-expired"))
            return FAIL_EXPIRED;
        if (e.contains("empty-kept") || e.contains("persist-failed")
                || e.contains("local")) return FAIL_LOCAL;
        if (e.contains("http 401") || e.contains("http 403")
                || e.contains("auth")) return FAIL_AUTH;
        if (e.contains("http 429") || e.contains("http 456")
                || e.contains("http 458") || e.contains("http 509")
                || e.contains("limit") || e.contains("in_use"))
            return FAIL_LIMIT;
        return FAIL_TRANSIENT;
    }

    // ---- RTL poster stepping ----
    /** Step one poster slot in reading order. Lives here (not in a view)
     *  so the D-pad arithmetic is unit-testable; it is NOT part of the
     *  memory budget below — the old section header misplaced it. */
    public static int posterDelta(boolean rtl, boolean leftKey) {
        boolean forward = rtl ? leftKey : !leftKey;
        return forward ? 1 : -1;
    }

    // ---- Match chips ----
    public static final int MATCH_KEEP = 0, MATCH_REPLACE = 1,
            MATCH_CLEAR = 2;

    /** Partial catalogue publishes never shrink proven chips; a
     *  complete catalogue with zero matches clears honestly; a new
     *  fixture always clears the old league's chips immediately. */
    public static int matchMergeDecision(boolean sameFixture,
                                         boolean catalogueComplete,
                                         int chosenCount, int existingCount) {
        if (!sameFixture) return chosenCount > 0 ? MATCH_REPLACE : MATCH_CLEAR;
        if (chosenCount >= existingCount) return MATCH_REPLACE;
        if (catalogueComplete) return chosenCount == 0 ? MATCH_CLEAR : MATCH_REPLACE;
        return MATCH_KEEP;
    }

    /** Token-boundary contains: "bein sports 10" must not match
     *  pattern "bein sports 1". */
    public static boolean tokenContains(String identity, String pattern) {
        if (identity == null || pattern == null) return false;
        String id = " " + identity.trim() + " ";
        String pat = " " + pattern.trim() + " ";
        return id.contains(pat);
    }

    // ---- Memory budget ----
    /** Resident catalogue cap by device class: the owner's 1.6GB TV
     *  must not hold 90k records plus every retained screen. Live
     *  representatives load first, so the cap trims VOD tail first. */
    public static int residentCap(boolean lowEnd, long totalRamMb) {
        return residentBudget(lowEnd, totalRamMb, false);
    }

    /** Resident-catalogue memory budget (v1.98, IPVIO budget idea):
     *  tighter caps by device RAM; rollback=true restores the exact
     *  pre-v1.98 caps, so the old path is one setting away. */
    public static int residentBudget(boolean lowEnd, long totalRamMb,
                                     boolean rollback) {
        if (rollback) {
            if (lowEnd || totalRamMb <= 1700) return 60_000;
            if (totalRamMb <= 2600) return 75_000;
            return 90_000;
        }
        if (lowEnd || totalRamMb <= 1700) return 45_000;
        if (totalRamMb <= 2600) return 60_000;
        return 75_000;
    }

    /** Rough resident estimate: ~350 bytes per representative record. */
    public static long residentEstMb(int representatives) {
        return representatives * 350L / (1024L * 1024L);
    }

    /** Artwork memory cache ceiling: bounded share of heap. */
    public static int imageCacheBytes(long heapBytes, boolean lowEnd) {
        long cap = lowEnd ? 8L * 1024 * 1024 : 16L * 1024 * 1024;
        long share = heapBytes / (lowEnd ? 16 : 12);
        return (int) Math.max(4L * 1024 * 1024, Math.min(cap, share));
    }

    /** One backdrop layer decode cap (px area). */
    public static long backdropPixelCap(boolean lowEnd) {
        return lowEnd ? 1280L * 720L : 1600L * 900L;
    }
}
