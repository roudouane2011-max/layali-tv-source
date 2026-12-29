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

    /** Latest-only cancellation probe, checked inside every scan loop
     *  (resident, SQLite paging, Xtream) so a stale query stops within
     *  one row instead of finishing a full catalogue scan. */
    public interface Cancelled {
        boolean cancelled();
    }

    /** Arabic-aware normalization: diacritics/tatweel removed, letter variants folded. */
    /** Whitespace run, hoisted: normalize runs per channel per keystroke, and
     *  compiling this inside the loop was the same bug LiveCardPolicy fixes
     *  for the grid (Channel.java:165 "Pattern compiled ONCE"). */
    private static final java.util.regex.Pattern WS =
            java.util.regex.Pattern.compile("\\s+");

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
        return WS.matcher(sb.toString().toLowerCase(Locale.ROOT).trim()).replaceAll(" ");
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
     * SQL LIKE pattern for the stored normalized columns
     * (name_norm/group_norm): the stored value already went through
     * normalize(), so the pattern is exact — no '_' fold wildcards,
     * no lower() per row, and far fewer false candidates for
     * matches() to reject. Only LIKE metacharacters are escaped.
     */
    public static String normPattern(String qn) {
        StringBuilder sb = new StringBuilder("%");
        if (qn != null) {
            for (int i = 0; i < qn.length(); i++) {
                char c = qn.charAt(i);
                if (c == '\\' || c == '%' || c == '_') sb.append('\\').append(c);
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
        /** Deduped match counts, indexed by Channel.KIND_*. Exact
         *  unless truncated (scan stopped early at the cap), when
         *  they are a lower bound and the UI shows them with '+'. */
        public final int[] counts = new int[3];
        /** True when a scan stopped early because every in-scope
         *  bucket reached the cap: more matches may exist. */
        public boolean truncated;
        private final Set<String> seen = new HashSet<>();

        public int total() {
            return counts[Channel.KIND_LIVE] + counts[Channel.KIND_MOVIE]
                    + counts[Channel.KIND_SERIES];
        }

        /** True when every bucket this scope displays already holds
         *  cap rows: further scanning cannot change what is shown,
         *  so every stage stops instead of counting the catalogue. */
        public boolean full(String scope, int cap) {
            if (cap <= 0) return true;
            if ("movies".equals(scope)) return movies.size() >= cap;
            if ("series".equals(scope)) return series.size() >= cap;
            return movies.size() >= cap && series.size() >= cap
                    && live.size() >= cap;
        }

        /** Immutable-enough copy for progressive rendering: the
         *  background scan keeps mutating this Result while the UI
         *  renders the snapshot of the stage that just finished. */
        public Result snapshot() {
            Result s = new Result();
            s.movies.addAll(movies);
            s.series.addAll(series);
            s.live.addAll(live);
            System.arraycopy(counts, 0, s.counts, 0, counts.length);
            s.truncated = truncated;
            s.seen.addAll(seen);
            return s;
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
        return search(rows, query, scope, cap, null);
    }

    /** Same scan with latest-only cancellation (checked per row) and
     *  early stop once every in-scope bucket reaches the cap. */
    public static Result search(Iterable<Channel> rows, String query,
                                String scope, int cap, Cancelled cancelled) {
        Result res = new Result();
        String qn = normalize(query == null ? "" : query.trim());
        if (qn.isEmpty() || rows == null) return res;
        java.util.Iterator<Channel> it = rows.iterator();
        while (it.hasNext()) {
            if (cancelled != null && cancelled.cancelled()) break;
            if (res.full(scope, cap)) {
                res.truncated = true;
                break;
            }
            Channel c = it.next();
            if (matches(c, qn)) res.add(c, -1, scope, cap);
        }
        return res;
    }
}
