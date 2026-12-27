package dev.layali.tv;

/**
 * Pending focus-landing state machine (v1.93, audit F1/F2).
 *
 * One landing at a time: begin(target) stores the intended adapter
 * position and returns a generation number. A queued retry runs only
 * while its generation is still current AND the pending target is
 * still the same, so a newer press, a cleared landing or a pause can
 * never be overridden by an old retry (focus theft). Pure Java: the
 * JVM tests cover it without Android.
 */
public final class FocusLanding {
    /** Maximum number of retries after the first attempt. */
    public static final int MAX_ATTEMPTS = 12;

    /**
     * Monotonic deadline for a landing. The retry budget itself is
     * ~1.4 s of delays (4x50 ms + 8x150 ms); 3 s leaves room for a
     * slow scroll/layout on a weak TV while guaranteeing a landing
     * whose retries never ran cannot stay pending forever.
     */
    public static final long TIMEOUT_MS = 3000L;

    private int pending = -1;
    private int gen;
    /** Monotonic begin time (elapsedRealtime), -1 = untimed. */
    private long beginMs = -1L;

    /** Start (or replace) an untimed landing; returns its generation. */
    public int begin(int target) {
        return begin(target, -1L);
    }

    /**
     * Start (or replace) a landing at monotonic time {@code nowMs}
     * (SystemClock.elapsedRealtime on Android; injected so the JVM
     * tests drive the clock). Wall-clock time is never used: TV
     * clocks jump on boot/NTP sync.
     */
    public int begin(int target, long nowMs) {
        pending = target;
        beginMs = nowMs;
        return ++gen;
    }

    /**
     * Explicitly cancel the landing when its monotonic deadline has
     * passed. Called by the owner at each use site; isPending()
     * itself stays a pure query with no side effect. Returns true
     * when a stale landing was cancelled.
     */
    public boolean expireIfStale(long nowMs) {
        if (pending < 0 || beginMs < 0L) return false;
        if (nowMs - beginMs <= TIMEOUT_MS) return false;
        cancel();
        return true;
    }

    /** Clear the pending target and invalidate all queued retries. */
    public void cancel() {
        pending = -1;
        beginMs = -1L;
        gen++;
    }

    /** Clear the landing only when it still targets this position. */
    public void landed(int at) {
        if (pending == at) { pending = -1; beginMs = -1L; }
    }

    public boolean isPending() { return pending >= 0; }

    public int pendingPos() { return pending; }

    public int generation() { return gen; }

    /** True when a retry still belongs to the current landing. */
    public boolean accepts(int generation, int target) {
        return pending >= 0 && generation == gen && pending == target;
    }

    /** Delay before the retry that follows {@code attempt}. */
    public static int delayMs(int attempt) {
        return attempt < 4 ? 50 : 150;
    }

    /** Next retry index, or -1 when the retry budget is spent. */
    public static int nextAttempt(int attempt) {
        return attempt < MAX_ATTEMPTS ? attempt + 1 : -1;
    }
}
