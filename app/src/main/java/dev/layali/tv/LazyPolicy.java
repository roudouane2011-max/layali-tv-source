package dev.layali.tv;

/**
 * Pure lazy-catalogue / memory policy (owner heaviness fix 2026-12-15).
 * Measured on his TV: 26 sources (14 disconnected), 57k+ items, "Loading"
 * over a minute per cold open, PSS 270MB on 1.7GB RAM, GC crash. Causes:
 * dead sources retried with 12/20s timeouts at every open (their lastOk
 * never advances), the whole raw catalogue re-loaded and re-merged in
 * memory, and no resident cap. This policy bounds all three.
 */
public final class LazyPolicy {
    private LazyPolicy() {}

    /** Known-dead source is not retried at cold open for this long after
     *  its last failure; a delayed background health probe may revive it,
     *  and manual refresh always retries everything. */
    public static final long DEAD_BACKOFF_MS = 24L * 3600 * 1000;

    /** Hard cap on representatives resident in memory (his catalogue is
     *  ~57k; the cap only bites pathological multi-panel setups). */
    public static final int MAX_RESIDENT = 90_000;

    /** Hard cap on rows persisted per single source. */
    public static final int MAX_PER_SOURCE = 86_000;

    /** Source states (StoreHealth.SourceStatus): 0 unknown, 1 connected,
     *  2 disconnected, 3 expired. */
    public static boolean isKnownDead(int state) {
        return state == 2 || state == 3;
    }

    /**
     * Cold-open attempt decision. With a usable snapshot on disk, a
     * known-dead source whose last failure is inside the backoff window
     * is skipped entirely at open (zero timeout stacking); without a
     * snapshot everything is attempted (first load must try), and a
     * source never attempted before is always tried.
     */
    public static boolean attemptAtColdOpen(int state, long lastFailMs,
                                            long nowMs, boolean hasSnapshot) {
        if (!hasSnapshot) return true;
        if (!isKnownDead(state)) return true;
        if (lastFailMs <= 0) return true;
        return nowMs - lastFailMs >= DEAD_BACKOFF_MS;
    }

    /** Hero placeholder honesty: "add a source" only at truly zero sources. */
    public enum HeroPlaceholder { ADD_SOURCE, LOADING }

    public static HeroPlaceholder heroPlaceholder(int sourceCount) {
        return sourceCount <= 0 ? HeroPlaceholder.ADD_SOURCE
                : HeroPlaceholder.LOADING;
    }

    /** Resident list size after applying the memory cap. */
    public static int residentCount(int available) {
        return Math.max(0, Math.min(available, MAX_RESIDENT));
    }
}
