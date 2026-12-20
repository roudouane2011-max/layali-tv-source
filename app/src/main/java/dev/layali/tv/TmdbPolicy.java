package dev.layali.tv;

import java.text.Normalizer;
import java.util.Locale;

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

    /** Strip provider tails: year brackets, quality/codec/language tags,
     *  episode markers, leading category prefixes like "EN - ". */
    public static String cleanTitle(String name) {
        if (name == null) return "";
        String t = name.trim();
        t = t.replaceAll("(?i)^\\s*(EN|AR|FR|DE|ES|IT|TR|NL|PT|RU|HI|UR|MULTI|VOSTFR|VF|VO)\\s*[-|:]\\s*", "");
        t = t.replaceAll("(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b.*$", "");
        t = t.replaceAll("\\s*\\(\\d{4}\\).*$", "");
        // Provider bracket tags anywhere: [Not 24/7] [Geo-blocked] [HD]...
        t = t.replaceAll("\\s*\\[[^\\]]*\\]", " ");
        t = t.replaceAll("(?i)\\b(undefined|geo[- ]?blocked|not 24/7)\\b", " ");
        t = t.replaceAll("(?i)\\s*[-|:]?\\s*(WEB-DL|WEBRip|BluRay|BRRip|HDRip|DVDRip|HDTV|CAM|TS|4K|2160p|1080p|720p|480p|x264|x265|HEVC|HDR|DUBBED|SUBBED|MULTI|PROPER|REPACK).*$", "");
        t = t.replaceAll("\\s+", " ").trim();
        // Dangling open bracket left by tail stripping ("Title ("): cut it.
        int open = Math.max(t.lastIndexOf('('), t.lastIndexOf('['));
        if (open >= 0 && t.indexOf(open == t.lastIndexOf('(') ? ')' : ']', open) < 0)
            t = t.substring(0, open).trim();
        t = t.replaceAll("[\\s\\-|:(\\[]+$", "").trim();
        return t.isEmpty() ? name.trim() : t;
    }

    /** Year from the raw provider name, "" when absent. */
    public static String yearOf(String name) {
        return Channel.yearOf(name);
    }

    /** Lowercase, accent-folded, punctuation-free form for comparison. */
    public static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{Mn}+", "");
        n = n.toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("[^\\p{L}\\p{N} ]+", " ")
                .replaceAll("\\s+", " ").trim();
        n = n.replaceFirst("^(the|a|an) ", "");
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
        java.util.Set<String> a = new java.util.HashSet<>(java.util.Arrays.asList(p.split(" ")));
        java.util.Set<String> b = new java.util.HashSet<>(java.util.Arrays.asList(c.split(" ")));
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
