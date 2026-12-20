package dev.layali.tv.guard;

import java.util.regex.Pattern;

/** Removes credentials and hosts from any text before it is stored or shown. Pure Java. */
public final class Redactor {
    private static final Pattern CREDS = Pattern.compile("(?i)(https?://)[^/\\s@]+:[^/\\s@]*@");
    private static final Pattern XTREAM = Pattern.compile(
            "(?i)/(live|movie|series|timeshift|streaming|hls|play)/[^/\\s?]+/[^/\\s?]+/");
    private static final Pattern KV = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|pass|token|username|user|secret|auth|apikey|api_key|key)=([^&\\s\"'<>]+)");
    private static final Pattern HOST = Pattern.compile(
            "(?i)(https?|rtmp|rtsp)://(?:\\[[^\\]]+\\]|[^/\\s?#:]+)(?::\\d+)?");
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
