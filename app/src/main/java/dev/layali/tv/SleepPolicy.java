package dev.layali.tv;

/** Sleep timer choices for the player (point 3). Pure Java. */
public final class SleepPolicy {
    private SleepPolicy() {}

    /** Minutes; 0 = off. */
    public static final int[] OPTIONS_MIN = {0, 15, 30, 45, 60, 90};

    public static int next(int currentMin) {
        for (int i = 0; i < OPTIONS_MIN.length; i++) {
            if (OPTIONS_MIN[i] == currentMin) return OPTIONS_MIN[(i + 1) % OPTIONS_MIN.length];
        }
        return OPTIONS_MIN[1];
    }

    public static long deadlineMs(int minutes, long nowMs) {
        return minutes <= 0 ? 0 : nowMs + minutes * 60_000L;
    }

    public static boolean expired(long deadlineMs, long nowMs) {
        return deadlineMs > 0 && nowMs >= deadlineMs;
    }

    /** Whole minutes left, rounded up; 0 when off/expired. */
    public static int remainingMin(long deadlineMs, long nowMs) {
        if (deadlineMs <= nowMs) return 0;
        return (int) ((deadlineMs - nowMs + 59_999L) / 60_000L);
    }
}
