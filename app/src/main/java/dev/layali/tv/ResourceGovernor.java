package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resource Governor (owner v1.150, pure): one budget for the four
 * things that used to multiply errors — connection leases per
 * ACCOUNT (not per source name: 33 sources can share one panel
 * account, and a copy from that account cannot heal HTTP 456),
 * catalog single-flight fingerprints, image negative-cache TTLs,
 * and honest subtitle-provider state. No credential is ever stored:
 * account identity is host + a truncated hash of the username.
 */
public final class ResourceGovernor {
    private ResourceGovernor() {}

    // ---- 1) Connection lease / circuit breaker per account ----

    /** Account identity of a stream/source URL: host[:port]|hash(user).
     *  Username from ?username=/?user= or Xtream path /live/USER/PASS/…
     *  (also /movie/, /series/, bare /USER/PASS/ID). Password never read
     *  into the key. No username -> host only. */
    public static String accountKey(String url) {
        if (url == null || url.trim().isEmpty()) return "";
        String u = url.trim();
        try {
            java.net.URI uri = new java.net.URI(
                    u.contains("://") ? u : "http://" + u);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return "";
            host = host.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port > 0 && port != 80 && port != 443) host += ":" + port;
            String user = queryParam(uri.getRawQuery(), "username");
            if (user.isEmpty()) user = queryParam(uri.getRawQuery(), "user");
            if (user.isEmpty() && uri.getUserInfo() != null) {
                String ui = uri.getUserInfo();
                int c = ui.indexOf(':');
                user = c >= 0 ? ui.substring(0, c) : ui;
            }
            if (user.isEmpty()) {
                String path = uri.getPath() == null ? "" : uri.getPath();
                String[] seg = path.split("/");
                // seg[0] is "" (leading slash)
                for (int i = 1; i < seg.length; i++) {
                    String s = seg[i].toLowerCase(Locale.ROOT);
                    if ((s.equals("live") || s.equals("movie")
                            || s.equals("series")) && i + 2 < seg.length) {
                        user = seg[i + 1];
                        break;
                    }
                }
                if (user.isEmpty() && seg.length >= 4
                        && !seg[1].isEmpty() && !seg[2].isEmpty()
                        && seg[1].indexOf('.') < 0) {
                    // bare /USER/PASS/ID style
                    user = seg[1];
                }
            }
            if (user.isEmpty()) return host;
            return host + "|" + hash16(user);
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean sameAccount(String urlA, String urlB) {
        String a = accountKey(urlA), b = accountKey(urlB);
        return !a.isEmpty() && a.equals(b);
    }

    private static String queryParam(String q, String name) {
        if (q == null) return "";
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equalsIgnoreCase(name)) {
                try {
                    return java.net.URLDecoder.decode(
                            pair.substring(eq + 1), "UTF-8");
                } catch (Throwable t) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return "";
    }

    private static String hash16(String v) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(v.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format(
                    Locale.ROOT, "%02x", d[i] & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(v.hashCode());
        }
    }

    /** Circuit breaker: first 456 opens 60 s, a repeat inside the
     *  window opens 5 min. Success closes and resets strikes. */
    public static final class Breaker {
        public static final long FIRST_MS = 60_000L;
        public static final long REPEAT_MS = 300_000L;
        private final Map<String, long[]> state = new HashMap<>(); // key -> {until, strikes}

        public synchronized long recordLimit(String account, long nowMs) {
            if (account == null || account.isEmpty()) return 0;
            long[] s = state.get(account);
            int strikes = (s != null && nowMs < s[0] + REPEAT_MS)
                    ? (int) s[1] + 1 : 1;
            long until = nowMs + (strikes >= 2 ? REPEAT_MS : FIRST_MS);
            state.put(account, new long[]{until, strikes});
            return until;
        }

        public synchronized long remainingMs(String account, long nowMs) {
            long[] s = account == null ? null : state.get(account);
            return s == null ? 0 : Math.max(0, s[0] - nowMs);
        }

        public synchronized void recordSuccess(String account) {
            if (account != null) state.remove(account);
        }
    }

    /** Process-wide breaker shared by player and probes. */
    public static final Breaker BREAKER = new Breaker();

    // ---- 2) Catalog single-flight fingerprint ----

    /** Duplicate-source fingerprint: same account + same endpoint
     *  shape downloads once. Type is excluded on purpose: an M3U and
     *  its derived Xtream entry are the same catalogue. */
    public static String sourceFingerprint(String url, String host,
                                           String user) {
        String endpoint = url != null && !url.trim().isEmpty() ? url : host;
        String key = accountKey(endpoint);
        if (!key.isEmpty() && key.contains("|")) return key;
        if (user != null && !user.trim().isEmpty() && !key.isEmpty())
            return key + "|" + hash16(user.trim());
        // No account identity: exact normalized endpoint.
        String e = endpoint == null ? "" : endpoint.trim()
                .toLowerCase(Locale.ROOT);
        while (e.endsWith("/")) e = e.substring(0, e.length() - 1);
        return e;
    }

    // ---- 3) Image negative cache ----

    /** How long a failed image URL (or its host on 429) stays
     *  unrequested. 400/404/410: 7 days. 403: 1 day. 429: 1 hour
     *  host-wide. DNS/unknown host (code -2): 1 hour. Else 60 s. */
    public static long imageNegativeTtlMs(int httpCode) {
        switch (httpCode) {
            case 400: case 404: case 410:
                return 7L * 24 * 3600_000L;
            case 403:
                return 24L * 3600_000L;
            case 429: case -2:
                return 3600_000L;
            default:
                return 60_000L;
        }
    }

    public static boolean imageHostWide(int httpCode) {
        return httpCode == 429;
    }

    public static String imageHost(String url) {
        if (url == null) return "";
        try {
            String h = new java.net.URI(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Throwable t) {
            return "";
        }
    }

    // ---- 4) Subtitle broker state ----

    public enum SubState { NOT_CONFIGURED, NONE, NO_ARABIC, FOUND }

    public static SubState subtitleState(boolean configured,
                                         boolean foundAny,
                                         boolean foundArabic) {
        if (foundArabic) return SubState.FOUND;
        if (foundAny) return SubState.NO_ARABIC;
        return configured ? SubState.NONE : SubState.NOT_CONFIGURED;
    }
}
