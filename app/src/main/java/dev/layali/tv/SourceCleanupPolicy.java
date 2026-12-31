package dev.layali.tv;

/** Pure classification for bulk source cleanup (owner 2026-12-31):
 *  dead = disconnected, failed = 3+ consecutive failures, expired =
 *  expired state or a past expiry instant. Unknown/connected/disabled
 *  sources are never offered for bulk deletion. */
public final class SourceCleanupPolicy {
    private SourceCleanupPolicy() {}

    public static final int NONE = 0, DEAD = 1, FAILED = 2, EXPIRED = 3;
    public static final int FAIL_LIMIT = 3;

    public static int classify(boolean enabled, int state, int fails,
                               long expMs, long nowMs) {
        if (!enabled) return NONE;
        if (state == TrustPolicy.SRC_EXPIRED
                || (expMs > 0 && expMs < nowMs
                    && state != TrustPolicy.SRC_CONNECTED)) return EXPIRED;
        if (fails >= FAIL_LIMIT) return FAILED;
        if (state == TrustPolicy.SRC_DISCONNECTED) return DEAD;
        return NONE;
    }

    public static boolean needsAlert(int fails) {
        return fails >= FAIL_LIMIT;
    }
}
