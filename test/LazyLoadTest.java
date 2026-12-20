package dev.layali.tv;

/** Lazy-catalogue / memory fixtures (heaviness fix 2026-12-15): dead
 *  sources skipped at cold open inside backoff, resident cap bounded,
 *  hero placeholder honest. */
public class LazyLoadTest {
    private static int pass, fail;

    private static void check(String name, boolean ok) {
        if (ok) { pass++; } else { fail++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        long now = 1_800_000_000_000L;
        long hour = 3600_000L;

        check("backoff is 24h", LazyPolicy.DEAD_BACKOFF_MS == 24 * hour);
        check("dead states", LazyPolicy.isKnownDead(2) && LazyPolicy.isKnownDead(3)
                && !LazyPolicy.isKnownDead(0) && !LazyPolicy.isKnownDead(1));

        // Cold open with snapshot: recently-dead skipped (no timeout stacking).
        check("dead 1h ago skipped at open",
                !LazyPolicy.attemptAtColdOpen(2, now - hour, now, true));
        check("expired 23h ago skipped at open",
                !LazyPolicy.attemptAtColdOpen(3, now - 23 * hour, now, true));
        check("dead 24h ago retried",
                LazyPolicy.attemptAtColdOpen(2, now - 24 * hour, now, true));
        check("dead 48h ago retried",
                LazyPolicy.attemptAtColdOpen(2, now - 48 * hour, now, true));

        // Connected / unknown always attempted when stale.
        check("connected attempted",
                LazyPolicy.attemptAtColdOpen(1, now - hour, now, true));
        check("unknown attempted",
                LazyPolicy.attemptAtColdOpen(0, now - hour, now, true));
        check("dead never attempted before tried",
                LazyPolicy.attemptAtColdOpen(2, 0, now, true));

        // No snapshot: first load tries everything, even known-dead.
        check("no snapshot tries dead",
                LazyPolicy.attemptAtColdOpen(2, now - hour, now, false));
        check("no snapshot tries expired",
                LazyPolicy.attemptAtColdOpen(3, now - hour, now, false));

        // Memory caps.
        check("resident cap 90k", LazyPolicy.MAX_RESIDENT == 90_000);
        check("resident under cap unchanged", LazyPolicy.residentCount(57_000) == 57_000);
        check("resident over cap clamped", LazyPolicy.residentCount(150_000) == 90_000);
        check("resident zero", LazyPolicy.residentCount(0) == 0);
        check("resident negative safe", LazyPolicy.residentCount(-5) == 0);
        check("per-source cap bounded", LazyPolicy.MAX_PER_SOURCE > 0
                && LazyPolicy.MAX_PER_SOURCE <= 90_000);

        // Honest hero placeholder.
        check("zero sources: add source",
                LazyPolicy.heroPlaceholder(0) == LazyPolicy.HeroPlaceholder.ADD_SOURCE);
        check("sources exist: loading, never add-source",
                LazyPolicy.heroPlaceholder(26) == LazyPolicy.HeroPlaceholder.LOADING);
        check("one source: loading",
                LazyPolicy.heroPlaceholder(1) == LazyPolicy.HeroPlaceholder.LOADING);

        System.out.println("LazyLoadTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
