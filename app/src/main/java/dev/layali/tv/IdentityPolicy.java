package dev.layali.tv;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * v1.153: work identity across sources. The old single unifiedKey
 * (normalized name) hid copies whose name differed by language,
 * country, year or tag order — owner: many connected sources never
 * invoked at playback, not even manually. This policy decides
 * "same work" with guards: same kind, core-token equality after
 * stripping language/country/quality tags, year must agree when
 * both carry one, season/episode must agree when both carry them.
 * Pure JVM, gate-tested.
 */
public final class IdentityPolicy {
    private IdentityPolicy() {}

    private static final Set<String> DROP = new HashSet<>();
    static {
        String[] d = {"hd","fhd","uhd","sd","4k","720p","1080p","2160p",
            "480p","360p","hevc","h264","h265","x264","x265","avc",
            "arabic","english","francais","french","vostfr","vf","vo",
            "ar","en","fr","tr","es","de","it","pt","ru","hi","ur",
            "ksa","uae","egypt","qatar","algeria","morocco","tunisia",
            "france","spain","italy","germany","turkey","india",
            "backup","vip","premium","live","channel","tv",
            "movie","movies","film","series","multi","dubbed","subbed",
            "web","webrip","bluray","brrip","hdrip","dvdrip","cam"};
        for (String s : d) DROP.add(s);
    }

    static Set<String> coreTokens(String name) {
        Set<String> out = new HashSet<>();
        if (name == null) return out;
        String n = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ");
        for (String t : n.split(" ")) {
            if (t.isEmpty() || DROP.contains(t)) continue;
            if (isYear(t)) continue;
            if (t.matches("s\\d{1,2}e\\d{1,3}")) continue;
            out.add(t);
        }
        return out;
    }

    static boolean isYear(String t) {
        if (t.length() != 4) return false;
        try {
            int y = Integer.parseInt(t);
            return y >= 1900 && y <= 2099;
        } catch (NumberFormatException e) { return false; }
    }

    static int yearOf(String name) {
        if (name == null) return 0;
        for (String t : name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ").split(" "))
            if (isYear(t)) return Integer.parseInt(t);
        return 0;
    }

    static String episodeOf(String name) {
        if (name == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)s(\\d{1,2})e(\\d{1,3})").matcher(name);
        return m.find() ? "s" + Integer.parseInt(m.group(1))
                + "e" + Integer.parseInt(m.group(2)) : "";
    }

    /** Longest core token, for the bounded DB candidate query. */
    public static String probeToken(String name) {
        String best = "";
        for (String t : coreTokens(name))
            if (t.length() > best.length()) best = t;
        return best;
    }

    public static boolean sameWork(Channel a, Channel b) {
        if (a == null || b == null) return false;
        if (a.kind() != b.kind()) return false;
        // tvg-id identity for live (non-numeric: Xtream stream ids are
        // per-panel numbers and must never merge channels).
        if (a.kind() == Channel.KIND_LIVE
                && a.epgId != null && !a.epgId.isEmpty()
                && a.epgId.equals(b.epgId)
                && !a.epgId.matches("\\d+")) return true;
        int ya = yearOf(a.name), yb = yearOf(b.name);
        if (ya > 0 && yb > 0 && ya != yb) return false;
        String ea = episodeOf(a.name), eb = episodeOf(b.name);
        if (!ea.isEmpty() && !eb.isEmpty() && !ea.equals(eb)) return false;
        Set<String> ca = coreTokens(a.name), cb = coreTokens(b.name);
        if (ca.isEmpty() || cb.isEmpty()) return false;
        return ca.equals(cb);
    }
}
