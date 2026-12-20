package dev.layali.tv;

/**
 * Pure manual-refresh policy (focused fix 2026-12-15). Field test v1.6:
 * pressing manual refresh on 26 sources burned CPU 219%, RSS peak 607MB
 * on a 1.6GB TV, froze the UI with no progress, then ANR + exit. Bounds:
 * at most 2 sources in flight, unchanged playlists are never re-parsed,
 * progress is always reportable, partial failure is stated honestly.
 */
public final class RefreshPolicy {
    private RefreshPolicy() {}

    /** Max sources downloaded/parsed concurrently during any refresh. */
    public static final int PARALLELISM = 1; // sequential: 2 parallel parses OOMed 192MB heap on TV (measured)

    public static int poolSize(int sources) {
        return Math.max(1, Math.min(PARALLELISM, sources));
    }

    /** Identical size + CRC means identical content: skip parse/merge/DB. */
    public static boolean unchanged(long oldLen, long oldCrc, long newLen, long newCrc) {
        return oldLen > 0 && oldLen == newLen && oldCrc == newCrc;
    }

    /** Progress fraction 0..1 for the visible bar/text. */
    public static double fraction(int done, int total) {
        if (total <= 0) return 1.0;
        return Math.max(0.0, Math.min(1.0, (double) done / total));
    }

    public enum Outcome { OK, PARTIAL, FAILED, CANCELLED }

    public static Outcome outcome(int ok, int failed, boolean cancelled) {
        if (cancelled) return Outcome.CANCELLED;
        if (ok > 0 && failed == 0) return Outcome.OK;
        if (ok > 0) return Outcome.PARTIAL;
        return Outcome.FAILED;
    }

    /** "Last updated" advances only when at least one source validated. */
    public static boolean stampUpdated(int ok) { return ok > 0; }
}
