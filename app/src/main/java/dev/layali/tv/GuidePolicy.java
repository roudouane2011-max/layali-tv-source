package dev.layali.tv;

/**
 * EPG guide-grid geometry (point 3). Time flows right-to-left (RTL, as
 * approved in Siro): the window start sits at the right edge and later
 * programmes extend leftwards. Pure Java.
 */
public final class GuidePolicy {
    private GuidePolicy() {}

    /** Visible window: 30 min of past + 2.5 h ahead. */
    public static final long PAST_MS = 30L * 60_000L;
    public static final long WINDOW_MS = 3L * 3600_000L;

    public static long windowStart(long nowMs) { return nowMs - PAST_MS; }

    /**
     * X of a moment inside the grid area [0,width], RTL: window start at
     * x=width (right), window end at x=0 (left). Clamped to the area.
     */
    public static float xFor(long tMs, long winStartMs, float width) {
        double frac = (double) (tMs - winStartMs) / (double) WINDOW_MS;
        if (frac < 0) frac = 0;
        if (frac > 1) frac = 1;
        return (float) (width * (1.0 - frac));
    }

    /** Programme block [left,right] in RTL coordinates; null when outside. */
    public static float[] block(long startMs, long endMs, long winStartMs, float width) {
        long winEnd = winStartMs + WINDOW_MS;
        if (endMs <= winStartMs || startMs >= winEnd || endMs <= startMs) return null;
        float right = xFor(Math.max(startMs, winStartMs), winStartMs, width);
        float left = xFor(Math.min(endMs, winEnd), winStartMs, width);
        if (right - left < 2f) right = left + 2f;
        return new float[]{left, right};
    }

    /**
     * Row range [from,to) whose EPG should be fetched for a selection:
     * the visible page plus a small buffer, clamped to the row count.
     * Guide fix 2026-12-15: per-visible-channel fetch replaces the bulk
     * XMLTV download that left blocks on "Loading guide data…" for >60 s.
     */
    public static int[] fetchRange(int sel, int visible, int size) {
        if (size <= 0) return new int[]{0, 0};
        int v = Math.max(1, visible);
        int from = Math.max(0, Math.min(sel - v / 2, Math.max(0, size - v)));
        int to = Math.min(size, from + v + 4);
        return new int[]{from, to};
    }

    /** Xtream stream ids are numeric; tvg-id slugs are not panel EPG keys. */
    public static boolean numericId(String epgId) {
        if (epgId == null || epgId.isEmpty()) return false;
        for (int i = 0; i < epgId.length(); i++) {
            if (!Character.isDigit(epgId.charAt(i))) return false;
        }
        return true;
    }

    /**
     * When to re-evaluate "now"/"next" for a programme (live preview strip and
     * the guide both had NO timer: the strip was rebuilt only on focus change,
     * so a viewer reading "next 21:00" 40 minutes later was shown stale data
     * that looked live — docs/LIVE-UI-REPORT-AR.md P1-8).
     *
     * Idle refresh is minute-level: an EPG minute is the finest resolution the
     * UI displays, so faster adds no truth and costs a rebind. When the current
     * programme ends soon, the next tick is pinned just past its end so the
     * boundary flips by itself without waiting up to a minute.
     *
     * @param nowMs      wall clock
     * @param curStartMs start of the programme being displayed (0 when none)
     * @param curEndMs   end of it (0 or <= start when there is nothing to show)
     */
    public static long nextRefreshMs(long nowMs, long curStartMs, long curEndMs) {
        if (curEndMs <= 0L) return IDLE_REFRESH_MS;   // no EPG data: nothing to pin
        long span = curEndMs - curStartMs;
        if (curEndMs <= nowMs) return FAST_REFRESH_MS;      // already over: re-ask now
        if (span > 0 && curEndMs - nowMs <= SKEW_MS) {
            // land just after the end, but never busier than FAST_REFRESH_MS
            long wait = (curEndMs - nowMs) + TAIL_MS;
            return wait < FAST_REFRESH_MS ? FAST_REFRESH_MS : Math.min(wait, IDLE_REFRESH_MS);
        }
        return IDLE_REFRESH_MS;
    }

    /** Routine refresh: matches the minute resolution of the UI. */
    public static final long IDLE_REFRESH_MS = 60_000L;
    /** Never poll faster than this, however close a boundary is. */
    public static final long FAST_REFRESH_MS = 5_000L;
    /** "Ending soon" window. */
    public static final long SKEW_MS = 90_000L;
    /** Small overshoot so the programme is definitely past its end. */
    public static final long TAIL_MS = 2_000L;

    /** Half-hour tick moments inside the window, ascending. */
    public static long[] ticks(long winStartMs) {
        long first = (winStartMs / 1_800_000L + 1) * 1_800_000L;
        int n = 0;
        for (long t = first; t < winStartMs + WINDOW_MS; t += 1_800_000L) n++;
        long[] out = new long[n];
        int i = 0;
        for (long t = first; t < winStartMs + WINDOW_MS; t += 1_800_000L) out[i++] = t;
        return out;
    }
}
