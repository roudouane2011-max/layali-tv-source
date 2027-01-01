package dev.layali.tv;

import java.util.Locale;

/** One playable channel. Pure Java (unit-testable without Android). */
public final class Channel {
    public final String name, url, group, logo, lname;
    /** Per-channel HTTP headers from #EXTVLCOPT lines (empty when the playlist has none). */
    public final String ua, referrer, cookie;
    /** EPG channel id from tvg-id (Xtream: the numeric stream id), "" when absent. */
    public final String epgId;
    /** Display name of the source this record came from (unified alternatives), "" when unknown. */
    public final String sourceName;
    /** Provider rating (Xtream VOD/series), "" when unknown. */
    public final String rating;
    /** Thin-client work id (server /v1), "" for local records. */
    public final String thinId;

    /** Cached content classification (live/movie/series), -1 until first use. */
    private int kindCache = -1;
    /** Cached clean title (TmdbPolicy.cleanTitle), null until first
     *  use: poster binds asked for it repeatedly and each ask ran 8
     *  regexes on the UI thread (perf audit 2026-12-27). Lazy, so a
     *  resident catalogue that is never bound pays nothing. */
    private volatile String cleanTitleCache;
    /** Cached Arabic-normalized name (see {@link #nname()}), null until asked. */
    private volatile String normalizedNameCache;
    public static final int KIND_LIVE = 0;
    public static final int KIND_MOVIE = 1;
    public static final int KIND_SERIES = 2;

    public Channel(String name, String url, String group, String logo) {
        this(name, url, group, logo, "", "", "", "", "");
    }

    public Channel(String name, String url, String group, String logo,
                   String ua, String referrer, String cookie) {
        this(name, url, group, logo, ua, referrer, cookie, "", "");
    }

    public Channel(String name, String url, String group, String logo,
                   String ua, String referrer, String cookie, String epgId) {
        this(name, url, group, logo, ua, referrer, cookie, epgId, "");
    }

    public Channel(String name, String url, String group, String logo,
                   String ua, String referrer, String cookie, String epgId, String sourceName) {
        this(name, url, group, logo, ua, referrer, cookie, epgId, sourceName, "");
    }

    public Channel(String name, String url, String group, String logo,
                   String ua, String referrer, String cookie, String epgId, String sourceName,
                   String rating) {
        this(name, url, group, logo, ua, referrer, cookie, epgId, sourceName, rating, "");
    }

    public Channel(String name, String url, String group, String logo,
                   String ua, String referrer, String cookie, String epgId, String sourceName,
                   String rating, String thinId) {
        this.thinId = thinId == null ? "" : thinId;
        this.name = name == null ? "" : name;
        this.url = url;
        this.group = group == null ? "" : group;
        this.logo = logo == null ? "" : logo;
        this.lname = this.name.toLowerCase(Locale.ROOT);
        this.ua = ua == null ? "" : ua;
        this.referrer = referrer == null ? "" : referrer;
        this.cookie = cookie == null ? "" : cookie;
        this.epgId = epgId == null ? "" : epgId;
        this.sourceName = sourceName == null ? "" : sourceName;
        this.rating = rating == null ? "" : rating.trim();
    }

    /** Copy of this channel tagged with its origin source (for unified alternatives). */
    public Channel withSource(String source) {
        Channel copy = new Channel(name, url, group, logo, ua, referrer, cookie, epgId, source, rating, thinId);
        copy.kindCache = kindCache;
        copy.cleanTitleCache = cleanTitleCache; // same name, same clean title
        copy.normalizedNameCache = normalizedNameCache; // same name, same search form
        return copy;
    }

    /** Provider name with tails stripped, computed once per channel. */
    public String cleanTitle() {
        String t = cleanTitleCache;
        if (t == null) {
            t = TmdbPolicy.cleanTitle(name);
            cleanTitleCache = t;
        }
        return t;
    }

    /** Stable key used for favourites / last played. Never contains credentials. */
    public String key() {
        return name + "\u0001" + group;
    }

    /**
     * Search form of the name: lowercase + Arabic normalized (hamza/alef/ta
     * marbuta/tatweel/diacritics folded by {@link SearchPolicy#normalize}).
     * Lazy and cached like {@code cleanTitleCache} on purpose: eager
     * normalization of a 71k-channel catalogue at parse time added a second
     * full pass to the load that v1.137's work exists to shorten, and most
     * channels are never searched for.
     *
     * <p>This is what makes the live grid and the search page agree. They used
     * to disagree: {@code SearchActivity} normalized, {@code LiveActivity:855}
     * matched raw {@code lname}, so «اسد» found «أسود» on one page and not the
     * other.
     */
    public String nname() {
        String v = normalizedNameCache;
        if (v == null) {
            v = SearchPolicy.normalize(name);
            normalizedNameCache = v;
        }
        return v;
    }

    /** Thin records arrive classified by the server; never re-infer. */
    public void presetKind(int kind) { kindCache = kind; }

    /** Live vs movie vs series, inferred once from group/URL tokens (cheap for large catalogues). */
    public int kind() {
        if (kindCache >= 0) return kindCache;
        String g = group.toLowerCase(Locale.ROOT);
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (u.contains("/live/") || looksLive(name, group)) {
            kindCache = KIND_LIVE;
        } else if (g.contains("movie") || g.contains("film") || g.contains("vod") || g.contains("cinema")
                || g.contains("\u0623\u0641\u0644\u0627\u0645") || g.contains("\u0627\u0641\u0644\u0627\u0645")
                || g.contains("\u0641\u064a\u0644\u0645") || u.contains("/movie/")) {
            kindCache = KIND_MOVIE;
        } else if (g.contains("series") || g.contains("show")
                || g.contains("\u0645\u0633\u0644\u0633\u0644") || u.contains("/series/")) {
            kindCache = KIND_SERIES;
        } else {
            kindCache = KIND_LIVE;
        }
        return kindCache;
    }

    /** A live TV channel mislabelled inside a VOD list (provider pollution:
     *  "USA Network", "Amazon Prime Video 1", live categories). Pure. */
    private static final java.util.regex.Pattern LIVE_BRAND_NUM =
            java.util.regex.Pattern.compile(".*\\b(warner bros|hbo|showtime|starz|cinemax|paramount)\\s*\\d+.*");
    private static final java.util.regex.Pattern LIVE_STREAM_NUM =
            java.util.regex.Pattern.compile(".*\\b(prime video|netflix|hbo|disney\\+?|apple tv\\+?)\\s*\\d+.*");

    public static boolean looksLive(String name, String group) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).trim();
        String g = group == null ? "" : group.toLowerCase(Locale.ROOT);
        if (g.contains("live tv") || g.contains("live channel") || g.contains("tv channel")
                || g.contains("\u0628\u062b \u0645\u0628\u0627\u0634\u0631")
                || g.contains("\u0642\u0646\u0648\u0627\u062a")) return true;
        if (n.contains(" network") || n.endsWith(" channel") || n.endsWith(" tv")) return true;
        // Live channel brands that providers file inside film/movie groups
        // (owner field defect: iFilm Arabic rotated as Home featured).
        if (n.startsWith("ifilm") || n.contains(" ifilm") || n.startsWith("bein ")
                || n.startsWith("be in ") || n.contains("al jazeera")) return true;
        // Regex only when a brand token is present: this runs per
        // catalogue item (38k movies scan, heaviness 2026-12-24) and
        // two full regex matches per title dominated the scan.
        if ((n.contains("warner") || n.contains("hbo")
                || n.contains("showtime") || n.contains("starz")
                || n.contains("cinemax") || n.contains("paramount"))
                && LIVE_BRAND_NUM.matcher(n).matches()) return true;
        if ((n.contains("prime video") || n.contains("netflix")
                || n.contains("hbo") || n.contains("disney")
                || n.contains("apple tv"))
                && LIVE_STREAM_NUM.matcher(n).matches()) return true;
        // Live channel brands providers file inside series/movie groups
        // (v1.59 proof: REV'N Action + Rotana Drama in the Series rail).
        String[] brands = {"rotana", "rev'n", "revn", "mbc ", "osn", "zee aflam",
                "star movies", "fox movies", "al nahar", "ennahar", "echourouk",
                "samira tv", "el hayat", "cbc drama", "dmc drama", "on drama",
                "dzair", "canal algerie", "bein movies", "bein series"};
        for (String b : brands) if (n.contains(b)) return true;
        // Genre-suffix channel names with no year ("Rotana Drama",
        // "REV'N Action"): a real VOD title carries a year/quality tail.
        String[] genreSuffix = {" drama", " action", " comedy",
                " movies", " cinema", " series"};
        boolean suffix = false;
        for (String suf : genreSuffix)
            if (n.endsWith(suf)) { suffix = true; break; }
        if (suffix && yearOf(name).isEmpty()) {
            int words = 0;
            boolean inWord = false;
            for (int i = 0; i < n.length(); i++) {
                boolean ws = Character.isWhitespace(n.charAt(i));
                if (!ws && !inWord) words++;
                inWord = !ws;
            }
            if (words <= 3) return true;
        }
        return false;
    }

    private static final java.util.regex.Pattern YEAR =
            java.util.regex.Pattern.compile("\\b(19\\d\\d|20[0-3]\\d)\\b");

    /** First plausible year in the title, "" when absent. Pure.
     *  Pattern compiled ONCE: compiling per title (38k scan) was a
     *  measured heaviness contributor, 2026-12-24. */
    public static String yearOf(String name) {
        if (name == null) return "";
        java.util.regex.Matcher m = YEAR.matcher(name);
        return m.find() ? m.group(1) : "";
    }

    public static String initialsOf(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            int cp = w.codePointAt(0);
            if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(Character.toUpperCase(cp));
            if (sb.length() >= 2) break;
        }
        return sb.length() == 0 ? "TV" : sb.toString();
    }
}
