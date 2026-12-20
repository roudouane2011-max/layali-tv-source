package dev.layali.tv;

import java.util.Locale;

/**
 * In-app update channel rules (pure, JVM-tested) — same contract as
 * Siro's UpdateChecker: throttled check, HTTPS only, manifest must
 * carry versionCode + apkUrl + sha256, and only a doubly-verified
 * APK (sha256 AND signing certificate) is ever offered. The channel
 * file layali-version.json is prepared locally; publishing it (and
 * the APK) to elgoleadevl.com/layali/ is the owner's separate step —
 * until then the check simply finds nothing and stays silent.
 */
public final class UpdatePolicy {
    public static final String BASE_URL = "https://elgoleadevl.com/layali/";
    public static final String MANIFEST_NAME = "layali-version.json";
    public static final long THROTTLE_MS = 24L * 3_600_000L;

    private UpdatePolicy() {}

    public static boolean shouldCheck(long lastCheckMs, long nowMs, boolean manual) {
        if (manual) return true;
        return lastCheckMs <= 0 || nowMs - lastCheckMs >= THROTTLE_MS;
    }

    public static boolean isNewer(int currentCode, int availableCode) {
        return availableCode > currentCode;
    }

    public static boolean isHttpsUrl(String url) {
        return url != null && url.trim().toLowerCase(Locale.US).startsWith("https://");
    }

    /** Parsed manifest; null fields when malformed/incomplete (fail closed). */
    public static final class Manifest {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String sha256 = "";
        public String notes = "";
    }

    public static Manifest parse(String json) {
        if (json == null || json.isEmpty()) return null;
        Manifest m = new Manifest();
        m.versionCode = (int) SbJson.num(json, "versionCode", -1);
        m.versionName = SbJson.str(json, "versionName");
        m.apkUrl = SbJson.str(json, "apkUrl");
        m.sha256 = SbJson.str(json, "sha256").toLowerCase(Locale.US);
        m.notes = SbJson.str(json, "notes");
        if (m.versionCode <= 0) return null;
        if (!isHttpsUrl(m.apkUrl)) return null;
        if (m.sha256.length() != 64) return null;
        for (int i = 0; i < m.sha256.length(); i++) {
            char c = m.sha256.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return null;
        }
        return m;
    }

    /** Constant-shape comparison of hex digests (case-insensitive). */
    public static boolean shaMatches(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return expected.trim().equalsIgnoreCase(actual.trim());
    }
}
