package dev.layali.tv;

/**
 * Pure rules for subscription-expiry reminders: warn a few days before an
 * Xtream expiry date, never invent an expiry for sources without one, and
 * notify at most once per day or when the level rises. No Android types.
 */
public final class ExpiryPolicy {
    public static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** Warn this many days before the expiry date. */
    public static final int WARN_DAYS = 3;

    public static final int NONE = 0, SOON = 1, EXPIRED = 2;

    private ExpiryPolicy() {}

    /** NONE = no date or far away, SOON = within WARN_DAYS, EXPIRED = past. */
    public static int level(long expMs, long nowMs) {
        if (expMs <= 0) return NONE;
        if (expMs <= nowMs) return EXPIRED;
        if (expMs - nowMs <= WARN_DAYS * DAY_MS) return SOON;
        return NONE;
    }

    /** UTC day number for once-per-day de-duplication. */
    public static long dayStamp(long nowMs) {
        return nowMs / DAY_MS;
    }

    /** Notify when there is something to say and it was not said today at the same level. */
    public static boolean shouldNotify(int level, long lastDay, int lastLevel, long nowMs) {
        if (level == NONE) return false;
        return dayStamp(nowMs) != lastDay || level != lastLevel;
    }

    /** Next daily check: one day after the last check time. */
    public static long nextCheckAt(long lastCheckMs) {
        return lastCheckMs + DAY_MS;
    }
}
