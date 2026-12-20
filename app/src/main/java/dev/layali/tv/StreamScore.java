package dev.layali.tv;

/**
 * Endpoint quality score (0..100) from MEASURED playback outcomes only.
 * Unknown endpoints stay neutral (50) — we never invent measurements we did not take.
 * Pure Java so the ranking policy is unit-testable.
 */
public final class StreamScore {
    private StreamScore() {}

    /**
     * @param successes first-frame successes
     * @param failures  playback errors
     * @param stalls    stall events while playing this endpoint
     * @param ttffAvgMs average time-to-first-frame (0 = unmeasured)
     */
    /** 0 = unknown/healthy, 1 = suspect (repeated failures, no success yet), 2 = dead. */
    public static int state(int successes, int failures) {
        if (failures >= 4 && successes == 0) return 2;
        if (failures >= 2 && successes == 0) return 1;
        int total = successes + failures;
        if (total >= 4 && successes * 10 < total * 3) return 1;
        return 0;
    }

    public static double score(int successes, int failures, int stalls, long ttffAvgMs) {
        double s = 50;
        int total = successes + failures;
        if (total > 0) {
            double rate = (double) successes / total;
            s += (rate - 0.5) * 60; // 100% -> +30, 0% -> -30
        }
        if (ttffAvgMs > 0) {
            s -= Math.min(20, ttffAvgMs / 250.0); // 5s to first frame costs the full 20
        }
        s -= Math.min(20, stalls * 2);
        s -= Math.min(15, failures * 3);
        if (s < 0) return 0;
        if (s > 100) return 100;
        return s;
    }
}
