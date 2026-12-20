package dev.layali.tv;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Hero switching rules (pure, JVM-tested).
 *
 *  Perf (owner field report v1.86: main thread blocked 3.5s in
 *  fold/isShelfCategory/cleanGroup): every regex is precompiled once
 *  (String.replaceFirst/replaceAll recompiled the Pattern on every
 *  call), fold/cleanGroup/eligible results are kept in a bounded LRU
 *  cache keyed by the provider group/title, and fold() has an ASCII
 *  fast path that skips Normalizer entirely. Repeat calls for the
 *  same category — chips, card binds, hero meta, sort comparators —
 *  are map lookups. */
public final class HeroPolicy {
    public static final long AUTO_MS = 8_000L;

    private HeroPolicy() {}

    // ------------------------------------------------------------ cache
    private static final int CACHE_MAX = 2048;
    private static final int MAX_KEY = 256;

    private static final LinkedHashMap<String, Object> CACHE =
            new LinkedHashMap<String, Object>(128, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, Object> eldest) {
                    return size() > CACHE_MAX;
                }
            };

    private static Object cacheGet(String key) {
        if (key.length() > MAX_KEY) return null;
        synchronized (CACHE) { return CACHE.get(key); }
    }

    private static void cachePut(String key, Object value) {
        if (key.length() > MAX_KEY) return;
        synchronized (CACHE) { CACHE.put(key, value); }
    }

    static int cacheSizeForTest() {
        synchronized (CACHE) { return CACHE.size(); }
    }

    // ------------------------------------------------------ precompiled
    private static final Pattern P_WS = Pattern.compile("\\s+");
    private static final Pattern P_MN = Pattern.compile("\\p{Mn}+");
    private static final Pattern P_NON_ALNUM = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Wrap-around index; -1 when there is nothing to show. */
    public static int wrap(int index, int delta, int size) {
        if (size <= 0) return -1;
        return ((index + delta) % size + size) % size;
    }

    /**
     * D-pad delta for a Left/Right press. In RTL the reading-forward
     * direction is Left, so Left advances to the next featured item.
     * @return +1 next, -1 previous, 0 not a switch key
     */
    public static int deltaForKey(boolean left, boolean right, boolean rtl) {
        if (left) return rtl ? 1 : -1;
        if (right) return rtl ? -1 : 1;
        return 0;
    }

    private static final String[] BANNED_TITLES = {"mix", "collection", "live tv", "channel", "ifilm",
            "\u0642\u0646\u0627\u0629", "\u0628\u062b \u0645\u0628\u0627\u0634\u0631", "\u0645\u0628\u0627\u0634\u0631"};

    /**
     * Featured eligibility (gap report P0): the cinematic Hero rotates
     * movies/series with real artwork and a clean title only. Live
     * channels, channel logos, generic mix/collection labels and
     * title-less items never enter the rotation — an ineligible item is
     * excluded, never shown with a weak fallback.
     * @param kind Channel kind (0 live, 1 movie, 2 series)
     */
    public static boolean eligible(int kind, String cleanTitle, String artUrl) {
        if (kind != 1 && kind != 2) return false;
        if (artUrl == null || isBlank(artUrl)) return false;
        if (cleanTitle == null) return false;
        // Result depends only on kind + title once artwork is present,
        // so sort comparators re-asking about the same title are free.
        String key = "e\u0000" + kind + '\u0000' + cleanTitle;
        Object hit = cacheGet(key);
        if (hit != null) return (Boolean) hit;
        boolean ok = computeEligible(cleanTitle);
        cachePut(key, ok);
        return ok;
    }

    private static boolean computeEligible(String cleanTitle) {
        String t = cleanTitle.trim();
        if (t.length() < 2) return false;
        String low = t.toLowerCase(java.util.Locale.ROOT);
        for (String b : BANNED_TITLES) {
            if (low.equals(b) || low.startsWith(b + " ") || low.endsWith(" " + b))
                return false;
        }
        return true;
    }

    /** trim().isEmpty() without allocating the trimmed copy. */
    private static boolean isBlank(String s) {
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) > ' ') return false;
        return true;
    }

    /**
     * TV Home featured gate (owner field defect 2026-12-16 v1.47: a live
     * iFilm channel rotated as the cinematic scene). A featured item is
     * ONLY a movie/series whose TMDB enrichment produced a real backdrop.
     * Provider posters/logos, however eligible they look, never qualify:
     * no backdrop yet = honest purple fallback while enrichment populates,
     * never a washed enlarged poster and never a channel logo.
     */
    public static boolean featuredGate(int kind, String cleanTitle, String backdropUrl) {
        if (backdropUrl == null) return false;
        // Case-insensitive scheme/suffix check in place: the old code
        // trimmed + lowercased the whole URL on every comparator call.
        int lo = 0, hi = backdropUrl.length();
        while (lo < hi && backdropUrl.charAt(lo) <= ' ') lo++;
        while (hi > lo && backdropUrl.charAt(hi - 1) <= ' ') hi--;
        int len = hi - lo;
        boolean http = len >= 7 && backdropUrl.regionMatches(true, lo, "http://", 0, 7);
        boolean https = len >= 8 && backdropUrl.regionMatches(true, lo, "https://", 0, 8);
        if (!http && !https) return false;
        if (len >= 5 && backdropUrl.regionMatches(true, hi - 5, "/null", 0, 5))
            return false;
        return eligible(kind, cleanTitle, backdropUrl);
    }

    /** Floating poster deleted entirely (owner order 2026-12-16):
     *  Hero is scene only, never a poster element with a ring. */
    public static boolean posterVisible(boolean tv, boolean hasRealBackdrop,
                                        boolean hasPoster) {
        return false;
    }

    /** Truncate at a word boundary with an ellipsis; never mid-word. */
    public static String truncateWords(String text, int maxChars) {
        if (text == null) return "";
        String t = P_WS.matcher(text.trim()).replaceAll(" ");
        if (t.length() <= maxChars) return t;
        int cut = t.lastIndexOf(' ', maxChars);
        if (cut < maxChars / 2) cut = maxChars;
        return t.substring(0, cut).trim() + "\u2026";
    }

    /** Provider group for the meta line: strip |XX|/[XX] language pipes,
     *  a trailing year the meta line already shows, and suppress shelf
     *  categories ("|FR| R\u00C9CEMMENT AJOUT\u00C9S", "Recently Added")
     *  which describe the shelf, not the work. Typo aliases canonicalise
     *  ("Horor" -> "Horror") so CategoryLabels can translate them. */
    public static String cleanGroup(String group, String year) {
        if (group == null) return "";
        String key = "g" + group.length() + '\u0000' + group + '\u0000'
                + (year == null ? "" : year);
        Object hit = cacheGet(key);
        if (hit != null) return (String) hit;
        String cleaned = computeCleanGroup(group, year);
        cachePut(key, cleaned);
        return cleaned;
    }

    private static String computeCleanGroup(String group, String year) {
        String g = group.trim();
        // Leading language pipes/brackets, possibly repeated: |FR| [EN] FR |
        // Manual scans equivalent to the old anchored regexes
        // (^\\|[^|]{1,12}\\|\\s*, ^\\[[^\\]]{1,12}\\]\\s*,
        //  ^(EN|AR|...|VOSTFR|VF|VO)\\s*[|:\\-]\\s*) without
        // allocating a Matcher per pattern per distinct category.
        for (int i = 0; i < 3; i++) {
            String before = g;
            g = stripDelimitedHead(g, '|', '|');
            g = stripDelimitedHead(g, '[', ']');
            g = stripLangHead(g);
            g = g.trim();
            if (g.equals(before)) break;
        }
        g = stripPipeTail(g);
        if (year != null && !year.isEmpty() && g.endsWith(year)) {
            g = g.substring(0, g.length() - year.length()).trim();
        }
        while (!g.isEmpty() && "-|\u00B7:\u2013\u2014".indexOf(g.charAt(g.length() - 1)) >= 0)
            g = g.substring(0, g.length() - 1).trim();
        if (g.isEmpty() || isShelfCategory(g)) return "";
        return aliasGroup(g);
    }

    /** Strip "|XX| " / "[XX] " head: 1-12 non-delimiter chars between
     *  the delimiters, then whitespace. No match = input unchanged. */
    private static String stripDelimitedHead(String g, char open, char close) {
        if (g.isEmpty() || g.charAt(0) != open) return g;
        int end = -1;
        for (int i = 1; i < g.length() && i <= 13; i++) {
            char c = g.charAt(i);
            if (c == close) { end = i; break; }
            if (c == open && open == '|') return g; // [^|] cannot cross
        }
        if (end < 2) return g; // need 1-12 chars inside
        int i = end + 1;
        while (i < g.length() && isRegexSpace(g.charAt(i))) i++;
        return g.substring(i);
    }

    private static final String[] LANG_CODES = {"EN", "AR", "FR", "DE", "ES", "IT",
            "TR", "NL", "PT", "RU", "HI", "UR", "MULTI", "VOSTFR", "VF", "VO"};

    /** Strip "EN | " style head: language code, whitespace, one of
     *  | : -, whitespace. Case-insensitive, whole token only. */
    private static String stripLangHead(String g) {
        int i = 0;
        while (i < g.length()) {
            char c = g.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) i++;
            else break;
        }
        if (i == 0) return g;
        boolean known = false;
        for (String code : LANG_CODES) {
            if (code.length() == i && g.regionMatches(true, 0, code, 0, i)) {
                known = true; break;
            }
        }
        if (!known) return g;
        int j = i;
        while (j < g.length() && isRegexSpace(g.charAt(j))) j++;
        if (j >= g.length()) return g;
        char sep = g.charAt(j);
        if (sep != '|' && sep != ':' && sep != '-') return g;
        j++;
        while (j < g.length() && isRegexSpace(g.charAt(j))) j++;
        return g.substring(j);
    }

    /** Strip trailing " |XX|" (1-12 chars inside), as the old
     *  \\s*\\|[^|]{1,12}\\|\\s*$ on an already-trimmed string. */
    private static String stripPipeTail(String g) {
        int n = g.length();
        if (n < 4 || g.charAt(n - 1) != '|') return g;
        int open = g.lastIndexOf('|', n - 2);
        if (open < 0) return g;
        int inside = n - 2 - open;
        if (inside < 1 || inside > 12) return g;
        return g.substring(0, open).trim();
    }

    /** Java regex \\s: [ \\t\\n\\x0B\\f\\r]. */
    private static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
    }

    private static final String[] SHELF = {
            "recently added", "newly added", "just added", "new releases",
            "new release", "latest additions", "latest", "new arrivals",
            "recemment ajoutes", "derniers ajouts", "ajouts recents",
            "nouveautes", "ultimos anadidos", "recien anadidos",
            "novedades", "zuletzt hinzugefugt", "neuheiten",
            "\u0627\u0644\u0627\u062d\u062f\u062b", "\u0627\u062d\u062f\u062b",
            "\u0645\u0636\u0627\u0641 \u062d\u062f\u064a\u062b\u0627",
            "\u0627\u0636\u064a\u0641 \u062d\u062f\u064a\u062b\u0627",
            "\u062c\u062f\u064a\u062f", "\u0627\u0644\u062c\u062f\u064a\u062f"};

    /** Shelf labels in provider languages: they name the shelf, not the
     *  work, so the meta line drops them instead of showing raw pipes. */
    public static boolean isShelfCategory(String group) {
        String n = fold(group);
        for (String sh : SHELF) {
            if (n.equals(sh) || n.startsWith(sh + " ") || n.endsWith(" " + sh))
                return true;
        }
        return false;
    }

    /** Accent-folded lowercase form for shelf/alias matching. Cached:
     *  cleanGroup folds the same string for isShelfCategory and again
     *  for aliasGroup, and every chip/card bind re-asks. */
    private static String fold(String s) {
        if (s == null) return "";
        String key = "f\u0000" + s;
        Object hit = cacheGet(key);
        if (hit != null) return (String) hit;
        String folded = computeFold(s);
        cachePut(key, folded);
        return folded;
    }

    private static String computeFold(String s) {
        // ASCII fast path: NFD is identity on ASCII and there are no
        // combining marks, so fold is just lowercase + collapse runs of
        // non-alphanumerics to one space, trimmed. Most provider group
        // names are ASCII; this skips Normalizer + both regexes.
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 128) { ascii = false; break; }
        }
        if (ascii) {
            StringBuilder b = new StringBuilder(s.length());
            boolean pendingSpace = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
                if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                    if (pendingSpace && b.length() > 0) b.append(' ');
                    pendingSpace = false;
                    b.append(c);
                } else {
                    pendingSpace = true;
                }
            }
            return b.toString();
        }
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        n = P_MN.matcher(n).replaceAll("");
        return P_NON_ALNUM.matcher(n.toLowerCase(java.util.Locale.ROOT))
                .replaceAll(" ").trim();
    }

    /** Provider typo/foreign aliases -> canonical English category. */
    private static String aliasGroup(String g) {
        switch (fold(g)) {
            case "horor": case "horreur": case "terror": return "Horror";
            case "accion": return "Action";
            case "comedia": case "comedie": return "Comedy";
            case "animacion": return "Animation";
            case "crimen": return "Crime";
            case "misterio": return "Mystery";
            case "guerra": return "War";
            case "aventura": case "aventuras": case "aventure": return "Adventure";
            case "ciencia ficcion": return "Sci-Fi";
            default: return g;
        }
    }

    /** Rating for display: "0"/"0.0"/absent is no rating, never shown. */
    public static String cleanRating(String rating) {
        if (rating == null) return "";
        String r = rating.trim();
        if (r.isEmpty()) return "";
        try {
            double d = Double.parseDouble(r.replace(',', '.'));
            if (d <= 0) return "";
            return r;
        } catch (NumberFormatException e) {
            return r;
        }
    }

    // ---------------------------------------------------- hero action chain
    public static final int ACT_NONE = 0;
    public static final int ACT_FOCUS_WATCH = 1;
    public static final int ACT_FOCUS_FAV = 2;
    public static final int ACT_FOCUS_INFO = 3;
    public static final int ACT_SWITCH_NEXT = 4;
    public static final int ACT_SWITCH_PREV = 5;

    /**
     * D-pad chain across Watch -> favourite -> info (P0 v1.58: Left/Right
     * were consumed at Watch, so +/i were unreachable). Reading-forward
     * (Left in RTL, Right in LTR) walks the chain; only at the chain
     * edge does the key switch the featured item. Backward mirrors.
     * @param focused 0=Watch 1=fav 2=info
     * @param visibleActions how many of the three actions are visible (1..3)
     */
    public static int heroKeyAction(int focused, boolean left, boolean right,
                                    boolean rtl, int visibleActions) {
        if (!left && !right) return ACT_NONE;
        int n = Math.max(1, Math.min(3, visibleActions));
        int f = Math.max(0, Math.min(n - 1, focused));
        boolean forward = rtl ? left : right;
        if (forward) {
            if (f < n - 1) return ACT_FOCUS_WATCH + f + 1;
            return ACT_SWITCH_NEXT;
        }
        if (f > 0) return ACT_FOCUS_WATCH + f - 1;
        return ACT_SWITCH_PREV;
    }
}
