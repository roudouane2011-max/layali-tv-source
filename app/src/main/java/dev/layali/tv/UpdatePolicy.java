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

    /** What a fetched manifest means for this install (v1.140 force). */
    public enum Action { NONE, OPTIONAL, FORCED }

    /**
     * FORCED only when the owner set both force=true and a
     * minVersionCode above this install: the app then blocks behind a
     * non-dismissable dialog until updated. A minVersionCode without
     * force, or a plain newer version, stays an optional offer.
     */
    public static Action action(int currentCode, Manifest m) {
        if (m == null) return Action.NONE;
        if (m.force && m.minVersionCode > currentCode) return Action.FORCED;
        if (isNewer(currentCode, m.versionCode)) return Action.OPTIONAL;
        return Action.NONE;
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
        /** Owner-set floor: installs below it must update (0 = none). */
        public int minVersionCode;
        /** With minVersionCode, blocks the app until updated. */
        public boolean force;
    }

    public static Manifest parse(String json) {
        if (json == null || json.isEmpty()) return null;
        Manifest m = new Manifest();
        m.versionCode = (int) SbJson.num(json, "versionCode", -1);
        m.versionName = SbJson.str(json, "versionName");
        m.apkUrl = SbJson.str(json, "apkUrl");
        m.sha256 = SbJson.str(json, "sha256").toLowerCase(Locale.US);
        m.notes = SbJson.str(json, "notes");
        m.minVersionCode = (int) SbJson.num(json, "minVersionCode", 0);
        m.force = java.util.regex.Pattern
                .compile("\"force\"\\s*:\\s*true").matcher(json).find();
        if (m.versionCode <= 0) return null;
        // A floor above the offered version would force users toward a
        // build that does not satisfy it; clamp to the offered version.
        if (m.minVersionCode > m.versionCode) m.minVersionCode = m.versionCode;
        if (m.minVersionCode < 0) m.minVersionCode = 0;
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
