package dev.layali.tv;

import java.util.HashMap;
import java.util.Map;

/** Point-1 sell conditions: update policy + telemetry allowlist. */
public final class Point1Test {
    private static int passed, failed;

    private static void ok(boolean cond, String name) {
        if (cond) passed++; else { failed++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        long day = 24L * 3600_000L;
        // update throttle
        ok(UpdatePolicy.shouldCheck(0, 1000, false), "first check runs");
        ok(!UpdatePolicy.shouldCheck(1000, 1000 + day - 1, false), "throttled inside day");
        ok(UpdatePolicy.shouldCheck(1000, 1000 + day, false), "runs after day");
        ok(UpdatePolicy.shouldCheck(1000, 1000, true), "manual bypasses");
        ok(UpdatePolicy.isNewer(11, 12) && !UpdatePolicy.isNewer(11, 11), "isNewer");
        ok(UpdatePolicy.isHttpsUrl("https://elgoleadevl.com/layali/x.apk"), "https ok");
        ok(!UpdatePolicy.isHttpsUrl("http://elgoleadevl.com/x.apk"), "http rejected");

        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        UpdatePolicy.Manifest m = UpdatePolicy.parse(
                "{\"versionCode\":12,\"versionName\":\"1.11\","
                + "\"apkUrl\":\"https://elgoleadevl.com/layali/layali-tv-v1.11.apk\","
                + "\"sha256\":\"" + sha + "\",\"notes\":\"fix\"}");
        ok(m != null && m.versionCode == 12 && "1.11".equals(m.versionName), "manifest parses");
        ok(UpdatePolicy.parse("{\"versionCode\":12,\"apkUrl\":\"http://x/y.apk\",\"sha256\":\""
                + sha + "\"}") == null, "http apkUrl rejected");
        ok(UpdatePolicy.parse("{\"versionCode\":12,\"apkUrl\":\"https://x/y.apk\"}") == null,
                "missing sha rejected");
        ok(UpdatePolicy.parse("not json") == null, "garbage rejected");
        ok(UpdatePolicy.parse("{\"versionCode\":0,\"apkUrl\":\"https://x/y.apk\",\"sha256\":\""
                + sha + "\"}") == null, "zero code rejected");
        // v1.140 force-update floor
        String base = "\"apkUrl\":\"https://elgoleadevl.com/layali/x.apk\","
                + "\"sha256\":\"" + sha + "\"";
        UpdatePolicy.Manifest f = UpdatePolicy.parse(
                "{\"versionCode\":141,\"minVersionCode\":141,\"force\":true,"
                + base + "}");
        ok(f != null && f.force && f.minVersionCode == 141, "force manifest parses");
        ok(UpdatePolicy.action(140, f) == UpdatePolicy.Action.FORCED,
                "below floor forced");
        ok(UpdatePolicy.action(141, f) == UpdatePolicy.Action.NONE,
                "at floor free");
        UpdatePolicy.Manifest nf = UpdatePolicy.parse(
                "{\"versionCode\":141,\"minVersionCode\":141," + base + "}");
        ok(UpdatePolicy.action(140, nf) == UpdatePolicy.Action.OPTIONAL,
                "floor without force optional");
        UpdatePolicy.Manifest clamp = UpdatePolicy.parse(
                "{\"versionCode\":141,\"minVersionCode\":999,\"force\":true,"
                + base + "}");
        ok(clamp != null && clamp.minVersionCode == 141, "floor clamped to offered");
        ok(UpdatePolicy.action(140, m) == UpdatePolicy.Action.NONE,
                "old manifest no force");
        ok(UpdatePolicy.shaMatches(sha, sha.toUpperCase()), "sha case-insensitive");
        ok(!UpdatePolicy.shaMatches(sha, sha.replace('0', '1')), "sha mismatch");

        // telemetry gate
        ok(TelemetryPolicy.shouldSend(true, 0, 1000, false), "first send");
        ok(!TelemetryPolicy.shouldSend(true, 1000, 1000 + day - 1, false), "daily gate");
        ok(TelemetryPolicy.shouldSend(true, 1000, 1000 + day, false), "after day");
        ok(TelemetryPolicy.shouldSend(true, 1000, 1000, true), "manual send");
        ok(!TelemetryPolicy.shouldSend(false, 0, 1000, true), "off means off");

        // crash sanitising: class only, no message/host
        ok("java.lang.NullPointerException".equals(TelemetryPolicy.sanitiseCrashClass(
                "java.lang.NullPointerException: Attempt on http://host.example/x")),
                "crash class only");
        ok("".equals(TelemetryPolicy.sanitiseCrashClass(null)), "null crash");
        ok("java.lang.OutOfMemoryError".equals(
                TelemetryPolicy.sanitiseCrashClass("java.lang.OutOfMemoryError")), "oom class");

        ok("xtream".equals(TelemetryPolicy.typeLabel(Source.XTREAM)), "type xtream");
        ok("m3u".equals(TelemetryPolicy.typeLabel(Source.M3U)), "type m3u");
        ok("other".equals(TelemetryPolicy.typeLabel(99)), "type other");

        Map<String, long[]> byType = new HashMap<>();
        byType.put("xtream", new long[]{3, 10, 2, 5});
        byType.put("m3u", new long[]{1, 4, 0, 1});
        String payload = TelemetryPolicy.buildPayload("uuid-1", "1.10", 11, 34,
                "java.lang.NullPointerException: secret http://host/x", 1, byType);
        ok(payload.contains("\"install_uuid\":\"uuid-1\""), "payload uuid");
        ok(payload.contains("\"crash_class\":\"java.lang.NullPointerException\""),
                "payload crash sanitised");
        ok(!payload.contains("host") && !payload.contains("secret"), "no host/message leak");
        ok(payload.contains("\"xtream\":{\"sources\":3,\"played\":10,\"failed\":2,\"stalls\":5}"),
                "payload counts");
        ok(payload.length() <= TelemetryPolicy.MAX_PAYLOAD_BYTES, "payload capped");

        // hero switching
        ok(HeroPolicy.wrap(0, -1, 5) == 4, "hero wrap prev");
        ok(HeroPolicy.wrap(4, 1, 5) == 0, "hero wrap next");
        ok(HeroPolicy.wrap(0, 1, 0) == -1, "hero empty");
        ok(HeroPolicy.deltaForKey(true, false, true) == 1, "rtl left advances");
        ok(HeroPolicy.deltaForKey(false, true, true) == -1, "rtl right back");
        ok(HeroPolicy.deltaForKey(false, true, false) == 1, "ltr right advances");
        ok(HeroPolicy.deltaForKey(false, false, true) == 0, "other key ignored");
        ok(HeroPolicy.AUTO_MS == 8000L, "hero auto 8s");

        System.out.println("Point1Test " + passed + "/" + (passed + failed));
        if (failed > 0) System.exit(1);
    }
}
