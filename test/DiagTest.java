package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import dev.layali.tv.guard.Redactor;

/** Comprehensive diagnostics gate (owner 2026-12-17). */
public class DiagTest {
    static int pass, fail;
    static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL: " + n); }
    }
    static String read(String rel) {
        try { return new String(Files.readAllBytes(Paths.get(rel)), StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }

    public static void main(String[] a) {
        Map<String, Integer> empty = new HashMap<>();
        for (String area : DiagPolicy.AREAS)
            check("empty " + area + " OK", DiagPolicy.status(area, empty) == DiagPolicy.OK);
        check("6 areas", DiagPolicy.AREAS.length == 6);
        Map<String, Integer> c = new HashMap<>();
        c.put("level.error", 1);
        check("code ERROR", DiagPolicy.status("code", c) == DiagPolicy.ERROR);
        c.clear(); c.put("ui.layoutIssue", 2);
        check("ui WARN", DiagPolicy.status("ui", c) == DiagPolicy.WARN);
        c.put("ui.layoutIssue", 9);
        check("ui ERROR", DiagPolicy.status("ui", c) == DiagPolicy.ERROR);
        c.clear(); c.put("player.stall", 3);
        check("streaming WARN", DiagPolicy.status("streaming", c) == DiagPolicy.WARN);
        c.put("player.frozen", 1);
        check("streaming ERROR", DiagPolicy.status("streaming", c) == DiagPolicy.ERROR);
        c.clear(); c.put("translate.fail", 1);
        check("subs WARN", DiagPolicy.status("subs", c) == DiagPolicy.WARN);
        c.clear(); c.put("player.audioUnderrun", 2);
        check("audio WARN", DiagPolicy.status("audio", c) == DiagPolicy.WARN);
        c.put("player.audioUnderrun", 20);
        check("audio ERROR", DiagPolicy.status("audio", c) == DiagPolicy.ERROR);
        check("tag player streaming", "streaming".equals(DiagPolicy.areaForTag("player")));
        check("tag subs", "subs".equals(DiagPolicy.areaForTag("subs")));
        check("tag guard ui", "ui".equals(DiagPolicy.areaForTag("guard")));
        check("tag catalog app", "app".equals(DiagPolicy.areaForTag("catalog")));

        String scrubbed = Redactor.cleanReport(
                "player start: Secret Movie Title [movie]\n"
                + "downloaded ar subs for Secret Movie Title\n"
                + "search HTTP 404 for Secret Movie Title\n"
                + "merged duplicate profile 'Owner Name'\n"
                + "http://host.example/live/user/pass/1.ts token=abc123 a@b.com 10.0.0.5");
        check("title scrubbed", !scrubbed.contains("Secret Movie"));
        check("profile name scrubbed", !scrubbed.contains("Owner Name"));
        check("host scrubbed", !scrubbed.contains("host.example"));
        check("token scrubbed", !scrubbed.contains("abc123"));
        check("email scrubbed", !scrubbed.contains("a@b.com"));
        check("ip scrubbed", !scrubbed.contains("10.0.0.5"));

        String pkg = "app/src/main/java/dev/layali/tv/";
        String act = read(pkg + "DiagActivity.java");
        String rep = read(pkg + "DiagReport.java");
        String set = read(pkg + "SettingsActivity.java");
        String base = read(pkg + "LayaliActivity.java");
        check("diag entry pinned first in settings",
                set.indexOf("R.string.set_diag,") > 0
                && set.indexOf("R.string.set_diag,") < set.indexOf("R.string.m_quality,"));
        check("diag screen uses comprehensive report",
                act.contains("DiagReport.build") && act.contains("DiagReport.summary"));
        check("report covers all areas",
                rep.contains("liveChecks") && rep.contains("streamHealth")
                && rep.contains("subtitles") && rep.contains("display ")
                && rep.contains("settings"));
        check("report sanitised", rep.contains("Redactor.cleanReport"));
        check("layout audit every screen", base.contains("auditViewTree"));
        check("no title logging subs",
                !read(pkg + "OpenSubsClient.java").contains("subs for \" + p.title"));

        // P0 fault injection + classification + delta + allowlist
        int[] self = DiagPolicy.selfTest();
        check("fault injection self-test", self[1] == 0 && self[0] >= 14);
        check("classify codec", "codec".equals(DiagPolicy.classifyStreamError("ERROR_CODE_DECODING_FAILED", "", 0)));
        check("classify container", "container".equals(DiagPolicy.classifyStreamError("ERROR_CODE_PARSING_MANIFEST_MALFORMED", "", 0)));
        check("classify drm", "drm".equals(DiagPolicy.classifyStreamError("ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED", "", 0)));
        check("exit anr", "anr".equals(DiagPolicy.exitReasonName(6)));
        check("exit crash native", "crash_native".equals(DiagPolicy.exitReasonName(5)));
        dev.layali.tv.guard.Breadcrumbs bc = new dev.layali.tv.guard.Breadcrumbs(3);
        bc.add(1000, "screen HomeActivity");
        bc.add(2000, "screen HomeActivity");
        bc.add(3000, "player error codec http://h.example/x token=abc");
        check("breadcrumbs dedupe+scrub", bc.snapshot().size() == 2
                && !bc.render().contains("h.example") && !bc.render().contains("abc"));
        String guard = read(pkg + "guard/Guard.java");
        String inst = read(pkg + "guard/GuardInstaller.java");
        check("exit reasons read", guard.contains("getHistoricalProcessExitReasons"));
        check("anr watchdog", inst.contains("ui.anrSuspect") && inst.contains("dev.layali"));
        check("uncaught breadcrumbs", inst.contains("crash.main") || inst.contains("crash."));
        check("memory pss", guard.contains("getTotalPss"));
        check("delta counters", guard.contains("counters.prev")
                && read(pkg + "DiagReport.java").contains("delta since last"));
        check("focus audit", guard.contains("auditFocus")
                && read(pkg + "LayaliActivity.java").contains("auditFocus"));
        check("empty backdrop counted",
                read(pkg + "CinematicHeroView.java").contains("ui.emptyBackdrop"));
        check("stream classification counted",
                read(pkg + "guard/PlayerGuard.java").contains("player.error.class."));
        System.out.println("DiagTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
