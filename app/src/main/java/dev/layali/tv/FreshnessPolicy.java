package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure freshness policy for fast cold open (owner decision 2026-12-15,
 * «الكل دفعة واحدة»): inside a 6-hour window per source, opening the app
 * renders the on-disk catalogue snapshot with ZERO network, ZERO playlist
 * parse, ZERO merge and ZERO DB rewrite. Outside the window a conditional
 * background refresh runs (ETag / If-Modified-Since; 304 renews the stamp
 * only). Manual refresh always bypasses the window.
 */
public final class FreshnessPolicy {
    /** Freshness window per source: 6 hours (Siro-proven default). */
    public static final long WINDOW_MS = 6L * 3600 * 1000;

    private FreshnessPolicy() {}

    /** True when the last successful fetch is inside the window. */
    public static boolean isFresh(long lastSuccessMs, long nowMs) {
        return isFresh(lastSuccessMs, nowMs, WINDOW_MS);
    }

    /** Window-parameterised freshness (auto-refresh setting, v1.44).
     *  windowMs < 0 = manual only: a snapshot never auto-refreshes. */
    public static boolean isFresh(long lastSuccessMs, long nowMs, long windowMs) {
        if (windowMs < 0) return lastSuccessMs > 0;
        return lastSuccessMs > 0 && nowMs >= lastSuccessMs
                && nowMs - lastSuccessMs < windowMs;
    }

    /**
     * Cold-open plan: which sources must refresh. A source refreshes when
     * forced (manual), when there is no usable snapshot to render, or when
     * its last success is outside the window. Everything else is skipped —
     * and a skipped source costs no network/parse/merge/DB work at all.
     */
    public static List<Integer> refreshPlan(long[] lastSuccessMs, long nowMs,
                                            boolean force, boolean hasSnapshot) {
        return refreshPlan(lastSuccessMs, nowMs, force, hasSnapshot, WINDOW_MS);
    }

    public static List<Integer> refreshPlan(long[] lastSuccessMs, long nowMs,
                                            boolean force, boolean hasSnapshot,
                                            long windowMs) {
        List<Integer> out = new ArrayList<>();
        if (lastSuccessMs == null) return out;
        for (int i = 0; i < lastSuccessMs.length; i++) {
            if (force || !hasSnapshot
                    || !isFresh(lastSuccessMs[i], nowMs, windowMs)) out.add(i);
        }
        return out;
    }

    /** Conditional-refresh outcome for an HTTP status code. */
    public enum Conditional { REPLACE, RENEW_ONLY, KEEP_ON_FAILURE }

    public static Conditional conditionalResult(int httpCode) {
        if (httpCode == 304) return Conditional.RENEW_ONLY;
        if (httpCode >= 200 && httpCode < 300) return Conditional.REPLACE;
        return Conditional.KEEP_ON_FAILURE;
    }

    /** Age bucket for the honest «آخر تحديث» line: 0 minutes, 1 hours, 2 days. */
    public static int ageBucket(long updatedMs, long nowMs) {
        if (updatedMs <= 0) return -1;
        long age = Math.max(0, nowMs - updatedMs);
        if (age < 3600_000L) return 0;
        if (age < 24L * 3600_000L) return 1;
        return 2;
    }

    /** Whole units in the age bucket (minutes/hours/days), at least 1 when known. */
    public static long ageUnits(long updatedMs, long nowMs) {
        if (updatedMs <= 0) return 0;
        long age = Math.max(0, nowMs - updatedMs);
        switch (ageBucket(updatedMs, nowMs)) {
            case 0: return Math.max(1, age / 60_000L);
            case 1: return Math.max(1, age / 3600_000L);
            default: return Math.max(1, age / (24L * 3600_000L));
        }
    }
}
