package dev.layali.tv;

/**
 * «صحة البث» per-source verdict from MEASURED outcomes only — pure.
 * Works / slow / dead / unknown. Unknown stays unknown: we never
 * invent a measurement we did not take. No credentials or hosts are
 * ever inputs to display; the screen shows source name + numbers.
 */
public final class HealthPolicy {
    public enum Verdict { WORKS, SLOW, DEAD, UNKNOWN }

    private HealthPolicy() {}

    /**
     * @param disconnected last network outcome was disconnected/expired
     * @param successes    measured first-frame successes (this source)
     * @param failures     measured playback failures (this source)
     * @param stalls       measured stall events (this source)
     * @param ttffAvgMs    average time-to-first-frame, 0 = unmeasured
     * @param itemCount    catalogue items from last load, -1 = unknown
     */
    public static Verdict verdict(boolean disconnected, long successes,
                                  long failures, long stalls,
                                  long ttffAvgMs, int itemCount) {
        long total = successes + failures;
        // Catalogue presence alone is NOT proof a stream plays:
        // unmeasured stays UNKNOWN (no false "works").
        if (total == 0) return Verdict.UNKNOWN;
        // A failed catalogue refresh does not prove playback is dead
        // when measured playback mostly succeeds: SLOW, not DEAD.
        if (disconnected && successes > failures) return Verdict.SLOW;
        if (disconnected) return Verdict.DEAD;
        if (failures >= 4 && successes == 0) return Verdict.DEAD;
        double rate = (double) successes / total;
        if (rate < 0.5) return Verdict.DEAD;
        if (ttffAvgMs > 4_000) return Verdict.SLOW;
        if (successes > 0 && stalls >= successes * 2) return Verdict.SLOW;
        if (rate < 0.85) return Verdict.SLOW;
        return Verdict.WORKS;
    }

    public static String messageKey(Verdict v) {
        switch (v) {
            case WORKS: return "health_works";
            case SLOW: return "health_slow";
            case DEAD: return "health_dead";
            default: return "health_unknown";
        }
    }
}
