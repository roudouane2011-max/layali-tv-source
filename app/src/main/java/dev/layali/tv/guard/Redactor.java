package dev.layali.tv.guard;

import java.util.regex.Pattern;

/** Removes credentials and hosts from any text before it is stored or shown. Pure Java. */
public final class Redactor {
    /**
     * scheme://user:pass@ — for ANY scheme, not just http(s). Measured
     * leak (2026-12-20): rtsp://user:pass@host came out as
     * "rtsp://<host>:pass@<host>" and mms://user:pass@host passed
     * through untouched, i.e. provider passwords survived into the
     * report the owner shares by hand.
     */
    private static final Pattern CREDS = Pattern.compile(
            "(?i)([a-z][a-z0-9+.\\-]*://)[^/\\s@]+@");
    private static final Pattern XTREAM = Pattern.compile(
            "(?i)/(live|movie|series|timeshift|streaming|hls|play)/[^/\\s?]+/[^/\\s?]+/");
    private static final Pattern KV = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|pass|token|username|user|secret|auth|apikey|api_key|key)=([^&\\s\"'<>]+)");
    /** Host stripping covers the schemes IPTV lines actually use,
     *  including the ones that carry credentials (rtsp/rtmp/udp/mms). */
    private static final Pattern HOST = Pattern.compile(
            "(?i)(https?|rtmps?|rtmpt?|rtsp|rtsps?|udp|rtp|mms|mmsh|ftp|ftps)"
                    + "://(?:\\[[^\\]]+\\]|[^/\\s?#:]+)(?::\\d+)?");
    private static final Pattern EMAIL = Pattern.compile(
            "(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern BARE_HOST = Pattern.compile(
            "\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b");
    private static final Pattern TITLE = Pattern.compile(
            "(?i)(start:|subs for|search HTTP \\d+ for)\\s+[^\\n\\[]+");
    private static final Pattern PROFILE = Pattern.compile(
            "(?i)(merged duplicate profile)\\s+'[^']*'");
    private static final int MAX = 400;

    private Redactor() {}

    public static String clean(String s) {
        if (s == null) return "";
        String o = CREDS.matcher(s).replaceAll("$1***@");
        o = XTREAM.matcher(o).replaceAll("/$1/***/***/");
        o = KV.matcher(o).replaceAll("$1=***");
        o = HOST.matcher(o).replaceAll("$1://<host>");
        o = EMAIL.matcher(o).replaceAll("<email>");
        o = BARE_HOST.matcher(o).replaceAll("<host>");
        o = TITLE.matcher(o).replaceAll("$1 <title>");
        o = PROFILE.matcher(o).replaceAll("$1 <profile>");
        o = o.replace('\n', ' ').replace('\r', ' ');
        return o.length() > MAX ? o.substring(0, MAX) + "\u2026" : o;
    }

    /** Multi-line variant for the full report: same scrubbing, no
     *  truncation, line breaks preserved. */
    public static String cleanReport(String s) {
        if (s == null) return "";
        String o = CREDS.matcher(s).replaceAll("$1***@");
        o = XTREAM.matcher(o).replaceAll("/$1/***/***/");
        o = KV.matcher(o).replaceAll("$1=***");
        o = HOST.matcher(o).replaceAll("$1://<host>");
        o = EMAIL.matcher(o).replaceAll("<email>");
        o = BARE_HOST.matcher(o).replaceAll("<host>");
        o = TITLE.matcher(o).replaceAll("$1 <title>");
        o = PROFILE.matcher(o).replaceAll("$1 <profile>");
        return o;
    }
}
