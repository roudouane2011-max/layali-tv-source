package dev.layali.tv;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure search matching/collection shared by every catalogue the search
 * screen reads (resident representatives, the full SQLite catalogue and
 * the Xtream VOD/series lists). Extracted from SearchActivity so the
 * gate can run a real search over a fixture instead of scanning source
 * text: the field defect "search does not search" lived in WHICH lists
 * were scanned, and only an executed query proves the fix.
 */
public final class SearchPolicy {
    private SearchPolicy() {}

    /** Receives verified DB matches; return false to stop scanning. */
    public interface Sink {
        boolean accept(Channel c);
    }

    /** Arabic-aware normalization: diacritics/tatweel removed, letter variants folded. */
    public static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u0640' || c == '\u0670' || (c >= '\u064B' && c <= '\u0652')) continue;
            switch (c) {
                case '\u0625': case '\u0623': case '\u0622': c = '\u0627'; break;
                case '\u0629': c = '\u0647'; break;
                case '\u0649': c = '\u064A'; break;
                case '\u0624': c = '\u0648'; break;
                case '\u0626': c = '\u064A'; break;
                default: break;
            }
            sb.append(c);
        }
        return sb.toString().toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    public static boolean hasArabic(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u0600' && c <= '\u06FF') return true;
        }
        return false;
    }

    /** One row against an already-normalized query. Null-safe. */
    public static boolean matches(String name, String group, String qn) {
        if (qn == null || qn.isEmpty()) return false;
        if (hasArabic(qn)) {
            return normalize(name).contains(qn) || normalize(group).contains(qn);
        }
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String g = group == null ? "" : group.toLowerCase(Locale.ROOT);
        return n.contains(qn) || g.contains(qn);
    }

    /** Resident-row fast path: Latin queries reuse the cached lowercase name. */
    public static boolean matches(Channel c, String qn) {
        if (c == null || qn == null || qn.isEmpty()) return false;
        if (hasArabic(qn)) {
            return normalize(c.name).contains(qn) || normalize(c.group).contains(qn);
        }
        return c.lname.contains(qn)
                || c.group.toLowerCase(Locale.ROOT).contains(qn);
    }

    /**
     * SQL LIKE prefilter pattern for a normalized query (ESCAPE '\').
     * The stored name is NOT normalized, so every Arabic letter that
     * normalization folds INTO (alef, heh, yeh, waw) becomes the '_'
     * single-char wildcard: it then also matches the unfolded variants
     * (hamza forms, teh marbuta, alef maksura...). Over-matches are
     * rejected by matches() in Java, so the pattern only has to be a
     * superset of the real matches. Known limit: a stored name with
     * diacritics/tatweel BETWEEN the query letters breaks contiguity
     * and is missed by the prefilter (resident rows still match it).
     */
    public static String likePattern(String qn) {
        StringBuilder sb = new StringBuilder("%");
        if (qn != null) {
            for (int i = 0; i < qn.length(); i++) {
                char c = qn.charAt(i);
                if (c == '\\' || c == '%' || c == '_') sb.append('\\').append(c);
                else if (c == '\u0627' || c == '\u0647'
                        || c == '\u064A' || c == '\u0648') sb.append('_');
                else sb.append(c);
            }
        }
        return sb.append('%').toString();
    }

    /**
     * Buckets + exact deduped counts for one query, fed from every
     * catalogue in turn. Dedupe is by kind + compact normalized name,
     * the same identity the representative publish merges on, so a
     * title present in the resident list, SQLite and Xtream counts once.
     */
    public static final class Result {
        public final List<Channel> movies = new ArrayList<>();
        public final List<Channel> series = new ArrayList<>();
        public final List<Channel> live = new ArrayList<>();
        /** Exact deduped match counts, indexed by Channel.KIND_*. */
        public final int[] counts = new int[3];
        private final Set<String> seen = new HashSet<>();

        public int total() {
            return counts[Channel.KIND_LIVE] + counts[Channel.KIND_MOVIE]
                    + counts[Channel.KIND_SERIES];
        }

        /**
         * Count one verified match. forcedKind >= 0 overrides the
         * inferred kind (Xtream series rows carry no /series/ URL and
         * their category may not say "series", so kind() would file
         * them as live). Returns true when the row was new and counted.
         */
        public boolean add(Channel c, int forcedKind, String scope, int cap) {
            if (c == null) return false;
            int kind = forcedKind >= 0 ? forcedKind : c.kind();
            if ("movies".equals(scope) && kind != Channel.KIND_MOVIE) return false;
            if ("series".equals(scope) && kind != Channel.KIND_SERIES) return false;
            String key = kind + ":" + normalize(c.name).replace(" ", "");
            if (key.length() <= 2) key = kind + ":u:" + (c.url == null ? "" : c.url);
            if (!seen.add(key)) return false;
            counts[kind]++;
            List<Channel> bucket = kind == Channel.KIND_MOVIE ? movies
                    : kind == Channel.KIND_SERIES ? series : live;
            if (bucket.size() < cap) bucket.add(c);
            return true;
        }
    }

    /** Run one query over a row list: the exact path the screen uses. */
    public static Result search(Iterable<Channel> rows, String query,
                                String scope, int cap) {
        Result res = new Result();
        String qn = normalize(query == null ? "" : query.trim());
        if (qn.isEmpty() || rows == null) return res;
        for (Channel c : rows) {
            if (matches(c, qn)) res.add(c, -1, scope, cap);
        }
        return res;
    }
}
