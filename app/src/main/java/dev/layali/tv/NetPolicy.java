package dev.layali.tv;

import java.net.URL;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Pure-JVM network safety policy (no Android imports, unit-testable):
 * per-call deadlines, Retry-After parsing, exponential backoff with
 * jitter, and same-origin checks for manual redirect handling.
 *
 * Callers own the sockets; this class only decides. Every value
 * coming from a server header is clamped here so a hostile or broken
 * peer cannot park a sync thread for hours or spin it in a hot loop.
 */
public final class NetPolicy {
    private NetPolicy() {}

    /** Retry-After is honoured up to this ceiling, never beyond. */
    public static final long MAX_RETRY_AFTER_MS = 300_000L; // 5 min
    /** Default backoff shape for background retries. */
    public static final long BACKOFF_BASE_MS = 15_000L;
    public static final long BACKOFF_CAP_MS = 300_000L; // 5 min

    // ---- deadline ----

    /** True when {@code nowMs} has reached/passed {@code deadlineMs}. */
    public static boolean deadlineExceeded(long deadlineMs, long nowMs) {
        return nowMs >= deadlineMs;
    }

    /** True when a call started at {@code startMs} has used its budget. */
    public static boolean deadlineExceeded(long startMs, long nowMs,
                                           long budgetMs) {
        if (budgetMs <= 0) return true;
        // Subtraction form: immune to start+budget overflow, and a
        // wall clock stepping backwards reads as "not yet exceeded"
        // rather than a spurious instant timeout.
        return nowMs - startMs >= budgetMs;
    }

    /** Milliseconds left until the deadline; 0 once exceeded. */
    public static long remainingMs(long deadlineMs, long nowMs) {
        return Math.max(0L, deadlineMs - nowMs);
    }

    // ---- Retry-After (RFC 9110: delay-seconds | HTTP-date) ----

    /**
     * Parse a Retry-After header to a wait in ms, clamped to
     * [0, {@link #MAX_RETRY_AFTER_MS}]. Returns -1 when the header is
     * absent or unparseable (caller falls back to its own backoff).
     * A date in the past clamps to 0 ("retry now"), never negative.
     */
    public static long parseRetryAfter(String header, long nowMs) {
        if (header == null) return -1L;
        String h = header.trim();
        if (h.isEmpty()) return -1L;
        // delay-seconds: digits only (a leading '-' or a decimal is
        // not a legal value; treat as unparseable, not as 0).
        boolean digits = true;
        for (int i = 0; i < h.length(); i++) {
            char ch = h.charAt(i);
            if (ch < '0' || ch > '9') { digits = false; break; }
        }
        if (digits) {
            try {
                long sec = Long.parseLong(h);
                if (sec >= MAX_RETRY_AFTER_MS / 1000L) {
                    return MAX_RETRY_AFTER_MS;
                }
                return Math.max(0L, sec * 1000L);
            } catch (NumberFormatException overflow) {
                return MAX_RETRY_AFTER_MS; // absurdly large: clamp
            }
        }
        Long at = parseHttpDate(h);
        if (at == null) return -1L;
        long wait = at - nowMs;
        if (wait <= 0) return 0L;
        return Math.min(wait, MAX_RETRY_AFTER_MS);
    }

    /** IMF-fixdate, RFC 850 and asctime forms, all GMT. Null if none. */
    private static Long parseHttpDate(String h) {
        String[] patterns = {
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",   // IMF-fixdate
            "EEEE, dd-MMM-yy HH:mm:ss 'GMT'",    // RFC 850 (obsolete)
            "EEE MMM d HH:mm:ss yyyy",           // asctime (obsolete)
        };
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("GMT"));
                f.setLenient(false);
                Date d = f.parse(h);
                if (d != null) return d.getTime();
            } catch (ParseException ignored) {
                // try the next legal form
            }
        }
        return null;
    }

    // ---- backoff ----

    /**
     * Exponential backoff: {@code baseMs * 2^attempt}, capped at
     * {@code capMs}, plus up to +25% jitter scaled by
     * {@code jitter01} in [0,1). Jitter only ever lengthens the wait
     * (never below the plain exponential), and the final result is
     * clamped to the cap. Deterministic for a given jitter, so JVM
     * tests can pin exact values; production uses the overload below.
     */
    public static long backoffMs(int attempt, long baseMs, long capMs,
                                 double jitter01) {
        if (capMs <= 0) return 0L;
        long base = Math.max(1L, baseMs);
        long delay = Math.min(base, capMs);
        int n = Math.max(0, attempt);
        for (int i = 0; i < n && delay < capMs; i++) {
            delay = delay > capMs / 2 ? capMs : delay * 2;
        }
        double j = jitter01;
        if (Double.isNaN(j) || j < 0) j = 0;
        if (j >= 1) j = 0.999999;
        long jittered = delay + (long) (delay * 0.25 * j);
        return Math.min(jittered, capMs);
    }

    /** Backoff with random jitter (production path). */
    public static long backoffMs(int attempt, long baseMs, long capMs) {
        return backoffMs(attempt, baseMs, capMs,
                ThreadLocalRandom.current().nextDouble());
    }

    /** Default-shape backoff: 15s doubling to a 5-minute cap. */
    public static long backoffMs(int attempt) {
        return backoffMs(attempt, BACKOFF_BASE_MS, BACKOFF_CAP_MS);
    }

    // ---- origin / redirects ----

    /**
     * True only when both URLs share scheme, host and effective port
     * (default ports normalised, so https://h and https://h:443 are
     * the same origin; https://h and http://h are NOT -- a downgrade
     * redirect must never receive credentials). Null, unparseable or
     * host-less input is never same-origin.
     */
    public static boolean sameOrigin(String a, String b) {
        try {
            return sameOrigin(new URL(a), new URL(b));
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean sameOrigin(URL a, URL b) {
        if (a == null || b == null) return false;
        String ha = a.getHost(), hb = b.getHost();
        if (ha == null || ha.isEmpty() || hb == null || hb.isEmpty()) {
            return false;
        }
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && ha.equalsIgnoreCase(hb)
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URL u) {
        int p = u.getPort();
        return p >= 0 ? p : u.getDefaultPort();
    }

    /**
     * Resolve a redirect Location (possibly relative) against the
     * current URL. Null when unparseable or not http(s) -- callers
     * must refuse such redirects rather than follow them blind.
     */
    public static URL resolveRedirect(URL current, String location) {
        if (current == null || location == null) return null;
        String loc = location.trim();
        if (loc.isEmpty()) return null;
        try {
            URL next = new URL(current, loc);
            String proto = next.getProtocol();
            if (!"http".equalsIgnoreCase(proto)
                    && !"https".equalsIgnoreCase(proto)) {
                return null;
            }
            return next;
        } catch (Exception e) {
            return null;
        }
    }

    /** 301/302/303/307/308 -- the statuses a GET client may follow. */
    public static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303
                || code == 307 || code == 308;
    }
}
