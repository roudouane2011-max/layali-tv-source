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

    private int pending = -1;
    private int gen;

    /** Start (or replace) a landing; returns its generation. */
    public int begin(int target) {
        pending = target;
        return ++gen;
    }

    /** Clear the pending target and invalidate all queued retries. */
    public void cancel() {
        pending = -1;
        gen++;
    }

    /** Clear the landing only when it still targets this position. */
    public void landed(int at) {
        if (pending == at) pending = -1;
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
