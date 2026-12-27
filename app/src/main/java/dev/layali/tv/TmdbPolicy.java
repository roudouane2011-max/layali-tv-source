package dev.layali.tv;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Pure TMDB matching rules (unit-testable, no Android, no network).
 *  Enrichment only ever ADDS artwork/overview/rating when a confident
 *  title+year match exists; otherwise the provider data stands. */
public final class TmdbPolicy {
    private TmdbPolicy() {}

    public static final String IMAGE_BASE = "https://image.tmdb.org/t/p/";
    /** Minimum score to accept a match. Exact title = 100. */
    public static final int ACCEPT_SCORE = 70;
    public static final long CACHE_TTL_MS = 30L * 24 * 3600 * 1000;
    public static final long NEGATIVE_TTL_MS = 7L * 24 * 3600 * 1000;
    /** Client-side rate limit: at most ~4 requests/second. */
    public static final long MIN_INTERVAL_MS = 250;

    // Patterns compiled ONCE (perf audit 2026-12-27): cleanTitle runs
    // per poster bind, and String.replaceAll recompiled 8 regexes on
    // every call (16 per bind with the second caller). Same regex
    // strings, same semantics, zero per-call compilation.
    private static final Pattern P_LANG_PREFIX = Pattern.compile(
            "(?i)^\\s*(EN|AR|FR|DE|ES|IT|TR|NL|PT|RU|HI|UR|MULTI|VOSTFR|VF|VO)\\s*[-|:]\\s*");
    private static final Pattern P_EPISODE = Pattern.compile(
            "(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b.*$");
    private static final Pattern P_YEAR_TAIL = Pattern.compile(
            "\\s*\\(\\d{4}\\).*$");
    private static final Pattern P_BRACKET_TAG = Pattern.compile(
            "\\s*\\[[^\\]]*\\]");
    private static final Pattern P_JUNK_WORD = Pattern.compile(
            "(?i)\\b(undefined|geo[- ]?blocked|not 24/7)\\b");
    private static final Pattern P_QUALITY_TAIL = Pattern.compile(
            "(?i)\\s*[-|:]?\\s*(WEB-DL|WEBRip|BluRay|BRRip|HDRip|DVDRip|HDTV|CAM|TS|4K|2160p|1080p|720p|480p|x264|x265|HEVC|HDR|DUBBED|SUBBED|MULTI|PROPER|REPACK).*$");
    private static final Pattern P_SPACES = Pattern.compile("\\s+");
    private static final Pattern P_DANGLING = Pattern.compile(
            "[\\s\\-|:(\\[]+$");
    private static final Pattern P_MARKS = Pattern.compile("\\p{Mn}+");
    private static final Pattern P_NON_WORD = Pattern.compile(
            "[^\\p{L}\\p{N} ]+");
    private static final Pattern P_ARTICLE = Pattern.compile(
            "^(the|a|an) ");

    /** Bounded memo for cleanTitle: poster binds repeat the same
     *  provider names as the grid recycles, so a small LRU turns the
     *  repeat binds into a map hit for every existing caller without
     *  touching them. 512 entries cap the residency (keys are the
     *  catalogue's own name strings, already resident). Channel also
     *  caches its own clean title (Channel.cleanTitle). */
    private static final int CLEAN_CACHE_MAX = 512;
    private static final Map<String, String> CLEAN_CACHE =
            new LinkedHashMap<String, String>(128, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, String> eldest) {
                    return size() > CLEAN_CACHE_MAX;
                }
            };

    /** Strip provider tails: year brackets, quality/codec/language tags,
     *  episode markers, leading category prefixes like "EN - ". */
    public static String cleanTitle(String name) {
        if (name == null) return "";
        synchronized (CLEAN_CACHE) {
            String hit = CLEAN_CACHE.get(name);
            if (hit != null) return hit;
        }
        String cleaned = cleanTitleUncached(name);
        synchronized (CLEAN_CACHE) {
            CLEAN_CACHE.put(name, cleaned);
        }
        return cleaned;
    }

    private static String cleanTitleUncached(String name) {
        String t = name.trim();
        t = P_LANG_PREFIX.matcher(t).replaceAll("");
        t = P_EPISODE.matcher(t).replaceAll("");
        t = P_YEAR_TAIL.matcher(t).replaceAll("");
        // Provider bracket tags anywhere: [Not 24/7] [Geo-blocked] [HD]...
        t = P_BRACKET_TAG.matcher(t).replaceAll(" ");
        t = P_JUNK_WORD.matcher(t).replaceAll(" ");
        t = P_QUALITY_TAIL.matcher(t).replaceAll("");
        t = P_SPACES.matcher(t).replaceAll(" ").trim();
        // Dangling open bracket left by tail stripping ("Title ("): cut it.
        int open = Math.max(t.lastIndexOf('('), t.lastIndexOf('['));
        if (open >= 0 && t.indexOf(open == t.lastIndexOf('(') ? ')' : ']', open) < 0)
            t = t.substring(0, open).trim();
        t = P_DANGLING.matcher(t).replaceAll("").trim();
        return t.isEmpty() ? name.trim() : t;
    }

    /** Year from the raw provider name, "" when absent. */
    public static String yearOf(String name) {
        return Channel.yearOf(name);
    }

    /** Lowercase, accent-folded, punctuation-free form for comparison. */
    public static String normalize(String s) {
        if (s == null) return "";
        String n = P_MARKS.matcher(
                Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("");
        n = n.toLowerCase(Locale.ROOT).replace("&", " and ");
        n = P_NON_WORD.matcher(n).replaceAll(" ");
        n = P_SPACES.matcher(n).replaceAll(" ").trim();
        n = P_ARTICLE.matcher(n).replaceFirst("");
        return n;
    }

    /** Score a TMDB candidate against the provider title/year. Pure. */
    public static int score(String providerTitle, String providerYear,
                            String candidateTitle, String candidateOriginal,
                            String candidateYear) {
        String p = normalize(cleanTitle(providerTitle));
        if (p.isEmpty()) return 0;
        int best = titleScore(p, normalize(candidateTitle));
        best = Math.max(best, titleScore(p, normalize(candidateOriginal)));
        if (best == 0) return 0;
        if (providerYear != null && !providerYear.isEmpty()
                && candidateYear != null && !candidateYear.isEmpty()) {
            if (providerYear.equals(candidateYear)) best += 15;
            else {
                int d = Math.abs(parseYear(providerYear) - parseYear(candidateYear));
                if (d == 1) best += 4;
                else if (d > 2) best -= 35; // same name, different work
            }
        }
        return best;
    }

    private static int titleScore(String p, String c) {
        if (c.isEmpty()) return 0;
        if (p.equals(c)) return 100;
        if (c.startsWith(p + " ") || p.startsWith(c + " ")) return 82;
        if (c.contains(p) || p.contains(c)) return 68;
        // Token overlap (Jaccard) for word-order / extra-word variants.
        java.util.Set<String> a = new java.util.HashSet<>(java.util.Arrays.asList(P_SPACES.split(p)));
        java.util.Set<String> b = new java.util.HashSet<>(java.util.Arrays.asList(P_SPACES.split(c)));
        java.util.Set<String> inter = new java.util.HashSet<>(a);
        inter.retainAll(b);
        java.util.Set<String> union = new java.util.HashSet<>(a);
        union.addAll(b);
        if (union.isEmpty()) return 0;
        double j = (double) inter.size() / union.size();
        return j >= 0.75 ? 74 : j >= 0.6 ? 58 : 0;
    }

    private static int parseYear(String y) {
        try { return Integer.parseInt(y.trim()); } catch (Exception e) { return 0; }
    }

    public static boolean accept(int score) { return score >= ACCEPT_SCORE; }

    /** TMDB language tag for the interface language. */
    public static String languageTag(boolean arabic) {
        return arabic ? "ar-SA" : "en-US";
    }

    /**
     * Genre names from TMDB search genre_ids (real data in the search
     * response; duration/cast are not, so they are never invented).
     * Max 3, Arabic or English by UI language.
     */
    public static String genreNames(int[] ids, boolean series,
                                    boolean arabic) {
        if (ids == null) return "";
        StringBuilder sb = new StringBuilder();
        int added = 0;
        for (int i = 0; i < ids.length && added < 3; i++) {
            String name = genreName(ids[i], series, arabic);
            if (name.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(name);
            added++;
        }
        return sb.toString();
    }

    private static String genreName(int id, boolean series, boolean ar) {
        switch (id) {
            case 28: case 10759: return ar ? "\u0623\u0643\u0634\u0646" : "Action";
            case 12: return ar ? "\u0645\u063a\u0627\u0645\u0631\u0629" : "Adventure";
            case 16: return ar ? "\u0631\u0633\u0648\u0645 \u0645\u062a\u062d\u0631\u0643\u0629" : "Animation";
            case 35: return ar ? "\u0643\u0648\u0645\u064a\u062f\u064a" : "Comedy";
            case 80: return ar ? "\u062c\u0631\u064a\u0645\u0629" : "Crime";
            case 99: return ar ? "\u0648\u062b\u0627\u0626\u0642\u064a" : "Documentary";
            case 18: return ar ? "\u062f\u0631\u0627\u0645\u0627" : "Drama";
            case 10751: return ar ? "\u0639\u0627\u0626\u0644\u064a" : "Family";
            case 14: case 10765: return ar ? "\u062e\u064a\u0627\u0644" : "Fantasy/Sci-Fi";
            case 36: return ar ? "\u062a\u0627\u0631\u064a\u062e\u064a" : "History";
            case 27: return ar ? "\u0631\u0639\u0628" : "Horror";
            case 9648: return ar ? "\u063a\u0645\u0648\u0636" : "Mystery";
            case 10749: return ar ? "\u0631\u0648\u0645\u0627\u0646\u0633\u064a" : "Romance";
            case 878: return ar ? "\u062e\u064a\u0627\u0644 \u0639\u0644\u0645\u064a" : "Sci-Fi";
            case 53: return ar ? "\u0625\u062b\u0627\u0631\u0629" : "Thriller";
            case 10752: case 10768: return ar ? "\u062d\u0631\u0628" : "War";
            case 37: return ar ? "\u063a\u0631\u0628\u064a" : "Western";
            case 10762: return ar ? "\u0623\u0637\u0641\u0627\u0644" : "Kids";
            case 10763: return ar ? "\u0623\u062e\u0628\u0627\u0631" : "News";
            case 10764: return ar ? "\u0648\u0627\u0642\u0639" : "Reality";
            default: return "";
        }
    }

    /** Full image URL from a TMDB path ("/abc.jpg"), "" when absent. */
    public static String imageUrl(String path, String size) {
        if (path == null || path.trim().isEmpty()) return "";
        String p = path.trim();
        // JSONObject.optString turns a JSON null backdrop_path into the
        // literal text "null"; building .../w1280/null 404s at every size
        // and left the Home Hero purple (Bab Al-Hara, v1.54 field proof).
        if (p.equalsIgnoreCase("null") || p.equalsIgnoreCase("undefined")
                || p.endsWith("/null")) return "";
        if (!p.startsWith("/")) p = "/" + p;
        return IMAGE_BASE + size + p;
    }

    /** Stored image URL from an older cache: drop the poisoned /null form. */
    public static String cleanImageUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty() || u.equalsIgnoreCase("null") || u.endsWith("/null"))
            return "";
        return u;
    }

    public static String backdropUrl(String path) { return imageUrl(path, "w1280"); }
    public static String posterUrl(String path) { return imageUrl(path, "w500"); }

    /** Stable cache key: kind + normalized clean title + year + language. */
    public static String cacheKey(int kind, String providerTitle, String year, boolean arabic) {
        return (kind == Channel.KIND_SERIES ? "tv" : "movie") + "|"
                + normalize(cleanTitle(providerTitle)) + "|"
                + (year == null ? "" : year) + "|" + (arabic ? "ar" : "en");
    }

    /** A v4 read-access token is long / JWT-like; a v3 key is 32 hex chars. */
    public static boolean isBearerToken(String key) {
        if (key == null) return false;
        String k = key.trim();
        return k.length() > 40 || k.contains(".");
    }

    /** One-decimal rating, "" for zero/absent (never fake a rating). */
    public static String ratingText(double voteAverage) {
        if (voteAverage <= 0) return "";
        return String.format(Locale.ROOT, "%.1f", voteAverage);
    }

    public static boolean cacheFresh(long storedAt, long now, boolean negative) {
        if (storedAt <= 0) return false;
        return now - storedAt < (negative ? NEGATIVE_TTL_MS : CACHE_TTL_MS);
    }
}
