package dev.layali.tv;

import java.util.Map;

/** Pure comprehensive-diagnostics rules (owner 2026-12-17): every app
 *  area gets an honest OK / WARN / ERROR verdict from recorded counters
 *  only. No names, hosts, titles or credentials ever enter a verdict. */
public final class DiagPolicy {
    public static final int OK = 0, WARN = 1, ERROR = 2;
    public static final String[] AREAS =
            {"code", "ui", "streaming", "subs", "audio", "app"};

    private DiagPolicy() {}

    static int get(Map<String, Integer> c, String k) {
        Integer v = c == null ? null : c.get(k);
        return v == null ? 0 : v;
    }

    /** Sum of counters whose key starts with prefix (e.g. player.error.). */
    static int sumPrefix(Map<String, Integer> c, String prefix) {
        int s = 0;
        if (c != null) for (Map.Entry<String, Integer> e : c.entrySet())
            if (e.getKey().startsWith(prefix)) s += e.getValue();
        return s;
    }

    /** Area verdict from session counters. Thresholds are deliberately
     *  plain: any recorded error is ERROR for its area, repeated stalls /
     *  layout issues / underruns are WARN, silence is OK (not proof). */
    public static int status(String area, Map<String, Integer> c) {
        switch (area) {
            case "code":
                if (get(c, "level.error") > 0 || get(c, "crash.main") > 0
                        || get(c, "exit.crash") > 0
                        || get(c, "exit.crash_native") > 0
                        || get(c, "exit.anr") > 0) return ERROR;
                if (get(c, "level.warn") > 0 || get(c, "app.heapHigh") > 0
                        || get(c, "crash.background") > 0
                        || get(c, "exit.low_memory") > 0
                        || get(c, "app.trimMemory") > 0) return WARN;
                return OK;
            case "ui":
                if (get(c, "ui.blackWindow") > 0
                        || get(c, "ui.anrSuspect") > 0
                        || get(c, "ui.layoutIssue") >= 5
                        || get(c, "ui.blocked") >= 10) return ERROR;
                if (get(c, "ui.layoutIssue") > 0 || get(c, "ui.jank") > 0
                        || get(c, "ui.blocked") > 0 || get(c, "tag.ui") > 0
                        || get(c, "ui.collision") > 0
                        || get(c, "ui.focusIssue") > 0
                        || get(c, "ui.emptyBackdrop") > 0
                        || get(c, "ui.sceneOnlyBlocked") > 0
                        || get(c, "ui.resumeReset") > 0) return WARN;
                return OK;
            case "streaming":
                if (get(c, "player.error") > 0 || get(c, "player.frozen") > 0
                        || get(c, "player.error.permanent") > 0) return ERROR;
                if (get(c, "player.stall") > 0 || get(c, "player.loadError") > 0
                        || get(c, "player.softwareDecoder") > 0
                        || get(c, "player.error.limit") > 0
                        || get(c, "app.streamHealthPartial") > 0) return WARN;
                return OK;
            case "subs":
                if (get(c, "subs.fail") >= 5 || get(c, "translate.fail") >= 5) return ERROR;
                if (get(c, "subs.fail") > 0 || get(c, "translate.fail") > 0
                        || get(c, "tag.subs") > 0
                        || get(c, "player.error.class.subtitle") > 0) return WARN;
                return OK;
            case "audio":
                if (get(c, "player.audioUnderrun") >= 10
                        || get(c, "player.error.class.audio") > 0) return ERROR;
                if (get(c, "player.audioUnderrun") > 0) return WARN;
                return OK;
            default: // app: honest partial, never all-OK over known gaps
                if (get(c, "tag.store") > 0 && get(c, "level.error") > 0) return ERROR;
                if (get(c, "img.fail") > 0 || get(c, "tag.catalog") > 0
                        || get(c, "tag.sb") > 0
                        || get(c, "app.sourceDegraded") > 0
                        || get(c, "app.sourceDisconnected") > 0
                        || get(c, "app.sourceExpired") > 0
                        || get(c, "app.sourceUnknown") > 0
                        || get(c, "app.catalogPartial") > 0
                        || get(c, "app.catalogUnknown") > 0
                        || get(c, "app.matchNoChannel") > 0) return WARN;
                return OK;
        }
    }

    /** Which area an event tag belongs to, for grouped recent events. */
    public static String areaForTag(String tag) {
        if (tag == null) return "app";
        switch (tag) {
            case "player": case "net": return "streaming";
            case "subs": case "translate": return "subs";
            case "ui": case "guard": return "ui";
            case "crash": case "app": return "code";
            default: return "app";
        }
    }

    /** One-line numeric detail per area for the summary rows. */
    public static String detail(String area, Map<String, Integer> c) {
        switch (area) {
            case "code":
                return "errors " + get(c, "level.error")
                        + " | warnings " + get(c, "level.warn");
            case "ui":
                return "layout " + get(c, "ui.layoutIssue")
                        + " | collision " + get(c, "ui.collision")
                        + " | focus " + get(c, "ui.focusIssue")
                        + " | emptyBackdrop " + get(c, "ui.emptyBackdrop")
                        + " | jank " + get(c, "ui.jank")
                        + " | blocked " + get(c, "ui.blocked")
                        + " | anr " + get(c, "ui.anrSuspect")
                        + " | blackWindow " + get(c, "ui.blackWindow")
                        + " | resumeReset " + get(c, "ui.resumeReset")
                        + " | sceneOnlyBlocked " + get(c, "ui.sceneOnlyBlocked")
                        + " | uiEvents " + get(c, "tag.ui");
            case "streaming":
                return "stalls " + get(c, "player.stall")
                        + " | errors " + get(c, "player.error")
                        + " | frozen " + get(c, "player.frozen")
                        + " | permanent " + get(c, "player.error.permanent")
                        + " | limit " + get(c, "player.error.limit")
                        + " | droppedFrames " + get(c, "player.droppedFrames");
            case "subs":
                return "subtitleEvents " + get(c, "tag.subs")
                        + " | translateOk " + get(c, "translate.ok")
                        + " | translateFail " + get(c, "translate.fail");
            case "audio":
                return "underruns " + get(c, "player.audioUnderrun");
            default:
                return "catalogEvents " + get(c, "tag.catalog")
                        + " | imageFail " + get(c, "img.fail")
                        + " | storeEvents " + get(c, "tag.store")
                        + " | srcConnected " + get(c, "app.sourceConnected")
                        + " | srcDegraded " + get(c, "app.sourceDegraded")
                        + " | srcDisconnected " + get(c, "app.sourceDisconnected")
                        + " | srcExpired " + get(c, "app.sourceExpired")
                        + " | catalogPartial " + get(c, "app.catalogPartial")
                        + " | matchChips " + get(c, "app.matchChips");
        }
    }

    // ---- P0: stream/codec/audio/subtitle classification ----
    /** Classify a playback failure from error code name + cause class +
     *  HTTP status. Returns network/server/codec/container/audio/
     *  subtitle/drm/unknown. Pure, fault-injection tested. */
    public static String classifyStreamError(String codeName, String causeClass, int http) {
        return StreamErrors.diagClass(http, codeName, causeClass);
    }

    // ---- P0: process exit reasons (ApplicationExitInfo constants) ----
    public static String exitReasonName(int reason) {
        switch (reason) {
            case 0: return "unknown";
            case 1: return "exit_self";
            case 2: return "signal";
            case 3: return "low_memory";
            case 4: return "crash";
            case 5: return "crash_native";
            case 6: return "anr";
            case 7: return "initialization_failure";
            case 8: return "permission_change";
            case 9: return "excessive_resource_usage";
            case 10: return "user_requested";
            case 11: return "user_stopped";
            case 12: return "dependency_died";
            case 13: return "other";
            case 14: return "freezer";
            case 15: return "package_state_change";
            case 16: return "package_updated";
            default: return "reason_" + reason;
        }
    }

    // ---- P0: delta counters since last diagnostics ----
    public static java.util.Map<String, Integer> delta(
            Map<String, Integer> current, Map<String, Integer> previous) {
        java.util.Map<String, Integer> out = new java.util.TreeMap<>();
        if (current == null) return out;
        for (Map.Entry<String, Integer> e : current.entrySet()) {
            int d = e.getValue() - get(previous, e.getKey());
            if (d != 0) out.put(e.getKey(), d);
        }
        return out;
    }

    // ---- P0: strict report allowlist ----
    /** Counter keys allowed in a shared report / telemetry. Anything
     *  outside the prefixes below is dropped from the delta section. */
    public static boolean isAllowedCounterKey(String key) {
        if (key == null) return false;
        String[] prefixes = {"level.", "tag.", "player.", "ui.", "app.",
                "img.", "subs.", "translate.", "exit.", "crash.", "net."};
        for (String p : prefixes) if (key.startsWith(p)) return true;
        return false;
    }

    /** Fault-injection self-test: synthetic faults only, no real crash,
     *  stall or network call. Returns {passed, failed}. */
    public static int[] selfTest() {
        int pass = 0, fail = 0;
        Map<String, Integer> c = new java.util.HashMap<>();
        c.put("player.error", 1); c.put("player.frozen", 1);
        if (status("streaming", c) == ERROR) pass++; else fail++;
        c.clear(); c.put("ui.layoutIssue", 9);
        if (status("ui", c) == ERROR) pass++; else fail++;
        c.clear(); c.put("player.audioUnderrun", 20);
        if (status("audio", c) == ERROR) pass++; else fail++;
        if ("codec".equals(classifyStreamError("ERROR_CODE_DECODER_INIT_FAILED", "", 0))) pass++; else fail++;
        if ("audio".equals(classifyStreamError("ERROR_CODE_AUDIO_TRACK_INIT_FAILED", "", 0))) pass++; else fail++;
        if ("subtitle".equals(classifyStreamError("ERROR_CODE_TEXT_TRACK_FAILED", "", 0))) pass++; else fail++;
        if ("container".equals(classifyStreamError("ERROR_CODE_PARSING_CONTAINER_MALFORMED", "", 0))) pass++; else fail++;
        if ("server".equals(classifyStreamError("ERROR_CODE_IO_BAD_HTTP_STATUS", "", 403))) pass++; else fail++;
        if ("network".equals(classifyStreamError("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", "", 0))) pass++; else fail++;
        if ("anr".equals(exitReasonName(6))) pass++; else fail++;
        if ("low_memory".equals(exitReasonName(3))) pass++; else fail++;
        Map<String, Integer> cur = new java.util.HashMap<>();
        cur.put("player.stall", 5);
        Map<String, Integer> prev = new java.util.HashMap<>();
        prev.put("player.stall", 2);
        if (delta(cur, prev).getOrDefault("player.stall", 0) == 3) pass++; else fail++;
        c.clear(); c.put("ui.blackWindow", 1);
        if (status("ui", c) == ERROR) pass++; else fail++;
        c.clear(); c.put("app.sourceDegraded", 4);
        if (status("app", c) == WARN) pass++; else fail++;
        c.clear(); c.put("app.catalogPartial", 1);
        if (status("app", c) == WARN) pass++; else fail++;
        if (isAllowedCounterKey("player.stall") && !isAllowedCounterKey("user.email")) pass++; else fail++;
        String scrubbed = dev.layali.tv.guard.Redactor.cleanReport(
                "start: Secret Title [movie] token=abc123 http://h.example/x");
        if (!scrubbed.contains("Secret") && !scrubbed.contains("abc123")
                && !scrubbed.contains("h.example")) pass++; else fail++;
        return new int[]{pass, fail};
    }
}
