package dev.layali.tv;

/**
 * Rules for EPG programme reminders (pure, tested). A reminder fires
 * REMIND_BEFORE_MS before the programme starts, only for future
 * programmes; it is stored as one pipe-separated record:
 * channelKey|channelName|startMs|endMs|title.
 */
public final class ProgrammeReminderPolicy {

    public static final long REMIND_BEFORE_MS = 5 * 60_000L;

    private ProgrammeReminderPolicy() {}

    public static long fireAt(long startMs) {
        return startMs - REMIND_BEFORE_MS;
    }

    /** True when a reminder can still be set: the fire time is in the future. */
    public static boolean canSet(long startMs, long nowMs) {
        return startMs > 0 && fireAt(startMs) > nowMs;
    }

    /** True when a fired alarm should still notify (not started long ago, not ended). */
    public static boolean shouldFire(long startMs, long endMs, long nowMs) {
        return startMs > 0 && endMs > startMs && nowMs < endMs
                && fireAt(startMs) <= nowMs;
    }

    public static String id(String channelKey, long startMs) {
        return (channelKey == null ? "" : channelKey) + "|" + startMs;
    }

    public static String encode(String channelKey, String channelName,
                                long startMs, long endMs, String title) {
        return clean(channelKey) + "|" + clean(channelName) + "|" + startMs
                + "|" + endMs + "|" + clean(title);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("|", " ").replace("\n", " ").trim();
    }

    /** {channelKey, channelName, startMs, endMs, title} or null when malformed. */
    public static String[] decode(String raw) {
        if (raw == null) return null;
        String[] p = raw.split("\\|", -1);
        if (p.length < 5) return null;
        try {
            long st = Long.parseLong(p[2]);
            long en = Long.parseLong(p[3]);
            if (st <= 0 || en <= st) return null;
            return new String[]{p[0], p[1], String.valueOf(st), String.valueOf(en), p[4]};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
