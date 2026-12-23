package dev.layali.tv;

/**
 * Pure rules for live channel switching from the player: direct channel
 * number entry (digits, pause then jump) and horizontal swipe direction.
 * No Android types.
 */
public final class ZapPolicy {
    /** Typed numbers never grow past 4 digits. */
    public static final int MAX_DIGITS = 4;
    /** Wait this long after the last digit, then jump. */
    public static final long COMMIT_DELAY_MS = 1200L;

    private ZapPolicy() {}

    /** Append one digit (0-9) to the typed buffer; ignores other values and extra digits. */
    public static String append(String buffer, int digit) {
        String b = buffer == null ? "" : buffer;
        if (digit < 0 || digit > 9 || b.length() >= MAX_DIGITS) return b;
        return b + (char) ('0' + digit);
    }

    /** Channel index (0-based) for a typed 1-based number, or -1 when out of the list. */
    public static int indexFor(String buffer, int size) {
        if (buffer == null || buffer.isEmpty() || size <= 0) return -1;
        int n = 0;
        for (int i = 0; i < buffer.length(); i++) {
            char c = buffer.charAt(i);
            if (c < '0' || c > '9') return -1;
            n = n * 10 + (c - '0');
            if (n > 9999) return -1;
        }
        if (n < 1 || n > size) return -1;
        return n - 1;
    }

    /** True when the typed digits should commit now: buffer full or pause passed. */
    public static boolean shouldCommit(String buffer, long lastAtMs, long nowMs) {
        if (buffer == null || buffer.isEmpty()) return false;
        return buffer.length() >= MAX_DIGITS || nowMs - lastAtMs >= COMMIT_DELAY_MS;
    }

    /** 1-based channel number shown in the channel list. */
    public static int number(int index) {
        return index + 1;
    }

    /**
     * Channel swipe: -1 = previous, +1 = next, 0 = not a horizontal channel swipe.
     * Swiping left goes to the next channel in both left-to-right and right-to-left UI.
     */
    public static int swipe(int dx, int dy, int minDx) {
        if (Math.abs(dx) < Math.max(1, minDx)) return 0;
        if (Math.abs(dx) < Math.abs(dy) * 2) return 0;
        return dx < 0 ? 1 : -1;
    }
}
