package dev.layali.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Live category row order (owner 2026-12-15): Quran first, then Nature/landscapes, then beIN
 *  Sports, then beIN Entertainment, then Arab/Algerian, then the rest.
 *  Robust to provider spelling variants; nothing is hidden. Pure Java.
 *
 *  Perf (owner field report v1.86: main thread blocked 4.6s in
 *  norm/rank comparator): normalization, rank and label key are computed
 *  once per distinct category and kept in a bounded LRU cache, so the
 *  per-comparison rank() calls from sort comparators (Home live rail,
 *  CatalogDb representative choice) are map lookups, and order()
 *  precomputes every sort key once (decorate-sort-undecorate) instead
 *  of re-normalizing both sides of every comparison. */
public final class CategoryOrderPolicy {
    public static final int RANK_QURAN = 0;
    public static final int RANK_NATURE = 5;
    public static final int RANK_BEIN_SPORTS = 10;
    public static final int RANK_BEIN_ENT = 20;
    public static final int RANK_BEIN_OTHER = 25;
    public static final int RANK_ARAB = 30;
    public static final int RANK_REST = 40;

    private CategoryOrderPolicy() {}

    // ------------------------------------------------------------ cache
    /** Bounded LRU: provider category sets are large but finite; the cap
     *  keeps a hostile/degenerate playlist from growing this forever.
     *  Keys longer than MAX_KEY are never retained. */
    private static final int CACHE_MAX = 2048;
    private static final int MAX_KEY = 256;

    private static final class CatInfo {
        final String norm;
        final int rank;
        volatile String labelKey;
        volatile boolean labelDone;
        CatInfo(String norm, int rank) { this.norm = norm; this.rank = rank; }
    }

    private static final LinkedHashMap<String, CatInfo> CACHE =
            new LinkedHashMap<String, CatInfo>(128, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, CatInfo> eldest) {
                    return size() > CACHE_MAX;
                }
            };

    /** Cached info for a category, or null when it must not be retained
     *  (null / over-long key) and the caller computes it directly. */
    private static CatInfo info(String category) {
        if (category == null || category.length() > MAX_KEY) return null;
        synchronized (CACHE) {
            CatInfo hit = CACHE.get(category);
            if (hit != null) return hit;
        }
        // Compute outside the lock: a background catalogue load must not
        // stall a main-thread lookup behind normalization work. A racing
        // duplicate compute is benign (same deterministic result).
        String n = computeNorm(category);
        CatInfo fresh = new CatInfo(n, computeRank(n));
        synchronized (CACHE) { CACHE.put(category, fresh); }
        return fresh;
    }

    static int cacheSizeForTest() {
        synchronized (CACHE) { return CACHE.size(); }
    }

    static String norm(String s) {
        CatInfo i = info(s);
        return i != null ? i.norm : computeNorm(s);
    }

    private static String computeNorm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(t.length());
        boolean pendingSpace = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            switch (c) {
                case 'أ': case 'إ': case 'آ': c = 'ا'; break;
                case 'ة': c = 'ه'; break;
                case 'ى': case 'ئ': c = 'ي'; break;
                case 'ؤ': c = 'و'; break;
                default: break;
            }
            if (Character.isLetterOrDigit(c)) {
                if (pendingSpace && b.length() > 0) b.append(' ');
                pendingSpace = false;
                b.append(c);
            } else {
                pendingSpace = true;
            }
        }
        return " " + b.toString() + " ";
    }

    // Key groups are constants: the old varargs has() allocated a fresh
    // String[] for every group on every rank() call.
    private static final String[] KEYS_QURAN = {"quran", "qur an", "quraan", "koran", "religious", "islamic", "islam", "دين", "ديني", "اسلامي", "إسلامي", "القرآن", "قران", "قرآن", "القران", "تلاوه", "مصحف"};
    private static final String[] KEYS_NATURE = {"nature", "landscape", "wildlife", "documentar", "outdoor", "animal", "وثائقي", "طبيع", "مناظر", "حيوان", "بيئه", "بيئة"};
    private static final String[] KEYS_BEIN = {"bein", " be in ", "بين", "بي ان", "بيين"};
    private static final String[] KEYS_SPORTS = {"sport", "رياض", "سبورت", "اسبورت", "كره", "football", "soccer"};
    private static final String[] KEYS_ENT = {"entertain", "انترتين", "ترفيه", "منوع", "series",
            "مسلسل", "movie", "film", "افلام", "سينما", "drama", "دراما"};
    private static final String[] KEYS_ARAB = {"arab", "alger", "جزاير", "الجزاير", "جزائر", "عربي", "عرب",
            " dz ", "maghreb", "مغرب", "تونس", "tunis", "مصر", "egypt",
            "سعود", "saudi", "قطر", "qatar", "امارات", "emirates", "كويت", "kuwait",
            "لبنان", "lebanon", "اردن", "jordan", "عراق", "iraq", "سوريا", "syria",
            "ليبيا", "libya", "يمن", "yemen", "عمان", " oman ", "بحرين", "bahrain"};

    /** Whole-token matching (v1.97): the old substring contains() let
     *  short keys fire inside unrelated words («بين» in «تبين», «عرب» in
     *  «تعريب», «عمان» in a longer token). A key now matches a whole
     *  token, the token with the definite article (ال), or a token whose
     *  remainder is a plain inflection (ي/يه/ات/ون/ين/ه/s/es). Long
     *  Latin stems (documentar, entertain) keep prefix matching.
     *  Multi-word keys keep padded-phrase matching. */
    private static boolean has(String n, String[] keys) {
        String[] tokens = n.trim().split(" ");
        for (String k : keys) {
            String key = k.trim();
            if (key.contains(" ")) {
                if (n.contains(" " + key + " ")) return true;
                continue;
            }
            for (String t : tokens) if (tokenMatches(t, key)) return true;
        }
        return false;
    }

    private static boolean tokenMatches(String token, String key) {
        if (token.equals(key) || token.equals("ال" + key)) return true;
        // «بين» (beIN) and «عمان» (Oman) are exact-token only: their
        // inflected-looking forms are different words, not the brand/land.
        if (key.equals("بين") || key.equals("عمان")) return false;
        String stem = token.startsWith("ال") && token.length() > key.length() + 2
                ? token.substring(2) : token;
        if (!stem.startsWith(key)) return false;
        String rest = stem.substring(key.length());
        if (rest.isEmpty()) return true;
        if (key.length() >= 4 && isLatin(key)) return true; // arab-ic, documentar-y, bein-sports
        if (key.length() >= 6) return true; // انترتين-منت: long Arabic stems prefix-match
        return rest.equals("ي") || rest.equals("يه") || rest.equals("ية")
                || rest.equals("ات") || rest.equals("ون") || rest.equals("ين")
                || rest.equals("ه") || rest.equals("s") || rest.equals("es");
    }

    private static boolean isLatin(String s) {
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) > 127) return false;
        return true;
    }

    public static int rank(String category) {
        CatInfo i = info(category);
        return i != null ? i.rank : computeRank(computeNorm(category));
    }

    private static int computeRank(String n) {
        if (has(n, KEYS_QURAN))
            return RANK_QURAN;
        if (has(n, KEYS_NATURE))
            return RANK_NATURE;
        boolean bein = has(n, KEYS_BEIN);
        boolean sports = has(n, KEYS_SPORTS);
        boolean ent = has(n, KEYS_ENT);
        if (bein && sports) return RANK_BEIN_SPORTS;
        if (bein && ent) return RANK_BEIN_ENT;
        if (bein) return RANK_BEIN_OTHER;
        if (has(n, KEYS_ARAB)) return RANK_ARAB;
        return RANK_REST;
    }

    /** One decorated element: every sort key computed exactly once. */
    private static final class SortKey {
        final String name;
        final int rank;
        final int count;
        final int index;
        SortKey(String name, int rank, int count, int index) {
            this.name = name; this.rank = rank; this.count = count; this.index = index;
        }
    }

    /** Ordered copy: rank, then bigger groups first, then name. All kept.
     *  Keys are precomputed per element (never inside the comparator);
     *  the original index is the final tiebreak, preserving the stable
     *  order the previous comparator sort produced for equal names. */
    public static List<String> order(List<String> groups, final Map<String, Integer> counts) {
        ArrayList<SortKey> keys = new ArrayList<>(groups.size());
        // Per-call dedupe: even a category list larger than the shared
        // cache computes each distinct rank exactly once for this sort.
        java.util.HashMap<String, Integer> rankByName =
                new java.util.HashMap<>(Math.min(groups.size(), 1024));
        for (int i = 0; i < groups.size(); i++) {
            String g = groups.get(i);
            int count = 0;
            if (counts != null) {
                Integer c = counts.get(g);
                if (c != null) count = c;
            }
            Integer r = rankByName.get(g);
            if (r == null) {
                r = rank(g);
                rankByName.put(g, r);
            }
            keys.add(new SortKey(g, r, count, i));
        }
        Collections.sort(keys, new Comparator<SortKey>() {
            @Override public int compare(SortKey a, SortKey b) {
                if (a.rank != b.rank) return a.rank < b.rank ? -1 : 1;
                if (a.count != b.count) return a.count > b.count ? -1 : 1;
                int d = (a.name == null ? "" : a.name)
                        .compareToIgnoreCase(b.name == null ? "" : b.name);
                if (d != 0) return d;
                return a.index < b.index ? -1 : (a.index == b.index ? 0 : 1);
            }
        });
        ArrayList<String> out = new ArrayList<>(keys.size());
        for (SortKey k : keys) out.add(k.name);
        return out;
    }

    private static final Pattern NOISE = Pattern.compile(
            " (hd|fhd|uhd|4k|sd|tv|channels|channel|live|ar|dz|fr|en|vip|premium) ");
    private static final Pattern SPACES = Pattern.compile(" +");

    /** Dictionary key for a generic category, or null to keep the original name. Pure. */
    public static String labelKey(String category) {
        CatInfo i = info(category);
        if (i == null) return computeLabelKey(computeNorm(category));
        if (!i.labelDone) {
            i.labelKey = computeLabelKey(i.norm);
            i.labelDone = true;
        }
        return i.labelKey;
    }

    private static String computeLabelKey(String norm) {
        String n = norm.trim();
        // Strip separators/quality noise tokens providers glue on.
        n = SPACES.matcher(NOISE.matcher(" " + n + " ").replaceAll(" "))
                .replaceAll(" ").trim();
        switch (n) {
            case "quran": case "qur an": case "koran": case "القران": case "القران الكريم": case "قران": case "قرآن": case "مصحف": case "تلاوه": return "cat_quran";
            case "nature": case "landscapes": case "landscape": case "wildlife":
            case "الطبيعه والمناظر": case "طبيعة": case "طبيعه": case "مناظر طبيعية": case "مناظر":
                return "cat_nature";
            case "bein sports": case "bein sport": case "بين سبورت": case "بي ان سبورت":
            case "بين سبور": case "bein sports arabic":
                return "cat_bein_sports";
            case "bein entertainment": case "بين انترتينمنت": case "bein series":
            case "bein movies": case "bein drama":
                return "cat_bein_ent";
            case "arabic": case "arab": case "عربي": case "عربيه": case "قنوات عربيه":
                return "cat_arab";
            case "algeria": case "algerian": case "الجزاير": case "جزاير": case "قنوات الجزاير":
                return "cat_algeria";
            case "sports": case "sport": case "رياضه": case "football":
                return "cat_sports";
            case "movies": case "movie": case "films": case "film": case "cinema":
            case "افلام": case "سينما":
                return "cat_movies";
            case "series": case "مسلسلات": case "دراما ومسلسلات":
                return "cat_series";
            case "kids": case "children": case "اطفال": case "kids zone":
                return "cat_kids";
            case "news": case "اخبار": return "cat_news";
            case "music": case "موسيقي": case "اغاني": return "cat_music";
            case "documentary": case "documentaries": case "وثائقي": case "وثايقيات":
                return "cat_documentary";
            case "religion": case "religious": case "دين": case "دينيه": case "اسلاميه": case "اسلاميه2":
                return "cat_religion";
            case "comedy": case "comedia": case "comedie": case "كوميديا":
                return "cat_comedy";
            case "drama": case "دراما":
                return "cat_drama";
            case "action": case "accion": case "اكشن": return "cat_action";
            case "horror": case "horor": case "horreur": case "رعب":
                return "cat_horror";
            case "cooking": case "food": case "طبخ": case "مطبخ":
                return "cat_cooking";
            case "travel": case "سفر": case "سياحة":
                return "cat_travel";
            case "education": case "educational": case "تعليم": case "تعليميه":
                return "cat_education";
            case "general": case "عام": case "عامه": case "منوعات":
                return "cat_general";
            case "radio": case "راديو": case "اذاعه":
                return "cat_radio";
            default:
                return null;
        }
    }

    /** Owner standing order: Qur'an then Nature first in EVERY category
     *  mode (provider/alphabetical included); the rest keep the mode's
     *  own order. v1.89 field defect: sidebar opened on Sweden. */
    public static List<String> pinFirst(List<String> groups) {
        ArrayList<String> head = new ArrayList<>();
        ArrayList<String> rest = new ArrayList<>();
        for (String g : groups) {
            int r = rank(g);
            if (r == RANK_QURAN || r == RANK_NATURE) head.add(g);
            else rest.add(g);
        }
        Collections.sort(head, (a, b) -> Integer.compare(rank(a), rank(b)));
        head.addAll(rest);
        return head;
    }
}
