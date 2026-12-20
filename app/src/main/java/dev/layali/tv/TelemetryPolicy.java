package dev.layali.tv;

import java.util.Map;
import java.util.TreeMap;

/**
 * Daily aggregated diagnostics rules (pure, JVM-tested) — same
 * allowlist contract the owner approved for Siro: sanitised crash
 * classes, stall/error counts by source TYPE, app/Android versions,
 * anonymous install UUID. NEVER credentials, hosts, content names,
 * viewing history, profile names or email. Payload is built only
 * from the fields below, so nothing else can leak by construction.
 */
public final class TelemetryPolicy {
    public static final long INTERVAL_MS = 24L * 3_600_000L;
    public static final int MAX_PAYLOAD_BYTES = 64 * 1024;

    private TelemetryPolicy() {}

    /** Send when enabled and (manual, or >=24h since last success). */
    public static boolean shouldSend(boolean enabled, long lastSentMs,
                                     long nowMs, boolean manual) {
        if (!enabled) return false;
        if (manual) return true;
        return lastSentMs <= 0 || nowMs - lastSentMs >= INTERVAL_MS;
    }

    /**
     * Crash class only: keep the exception class name, drop the
     * message, file paths and anything after the first ':' or space.
     * "java.lang.NullPointerException: Attempt to invoke ... on
     * http://host/x" -> "java.lang.NullPointerException".
     */
    public static String sanitiseCrashClass(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ':' || c == ' ' || c == '\n' || c == '\r' || c == '\t') { cut = i; break; }
        }
        s = s.substring(0, cut);
        // Class names only: letters, digits, '.', '$', '_'.
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '$' || c == '_') b.append(c);
            else break;
        }
        String out = b.toString();
        return out.length() > 120 ? out.substring(0, 120) : out;
    }

    /** Source type label for aggregation — type only, never identity. */
    public static String typeLabel(int type) {
        switch (type) {
            case Source.XTREAM: return "xtream";
            case Source.STREMIO: return "stremio";
            case Source.STALKER: return "stalker";
            case Source.M3U: return "m3u";
            default: return "other";
        }
    }

    /**
     * Build the insert payload JSON from allowlisted values only.
     * countsByType: type label -> {sources, played, failed, stalls}.
     */
    public static String buildPayload(String installUuid, String appVersion,
                                      int versionCode, int androidSdk,
                                      String crashClass, long crashCount,
                                      Map<String, long[]> countsByType) {
        StringBuilder b = new StringBuilder();
        b.append("{\"install_uuid\":\"").append(SbJson.esc(installUuid)).append('"');
        b.append(",\"app_version\":\"").append(SbJson.esc(appVersion)).append('"');
        b.append(",\"version_code\":").append(versionCode);
        b.append(",\"android_sdk\":").append(androidSdk);
        b.append(",\"crash_class\":\"").append(SbJson.esc(sanitiseCrashClass(crashClass))).append('"');
        b.append(",\"crash_count\":").append(Math.max(0, crashCount));
        b.append(",\"by_type\":{");
        boolean first = true;
        if (countsByType != null) {
            for (Map.Entry<String, long[]> e : new TreeMap<>(countsByType).entrySet()) {
                long[] v = e.getValue();
                if (!first) b.append(',');
                first = false;
                b.append('"').append(SbJson.esc(e.getKey())).append("\":{");
                b.append("\"sources\":").append(v.length > 0 ? Math.max(0, v[0]) : 0);
                b.append(",\"played\":").append(v.length > 1 ? Math.max(0, v[1]) : 0);
                b.append(",\"failed\":").append(v.length > 2 ? Math.max(0, v[2]) : 0);
                b.append(",\"stalls\":").append(v.length > 3 ? Math.max(0, v[3]) : 0);
                b.append('}');
            }
        }
        b.append("}}");
        String out = b.toString();
        return out.length() <= MAX_PAYLOAD_BYTES ? out : out.substring(0, MAX_PAYLOAD_BYTES);
    }
}
