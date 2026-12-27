package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

/**
 * Search actually searches (field defect: "صفحة البحث لا تقوم بالبحث").
 * Executes real queries over a fixture catalogue through SearchPolicy —
 * the same matching/collection SearchActivity feeds from the resident
 * list, SQLite and Xtream — with expected Arabic/Latin/no-result
 * outcomes, plus wiring checks that the screen really reads all three
 * catalogues (resident-only + no Xtream series was the root cause).
 */
public class SearchTest {
    static int pass, fail;
    static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL: " + n); }
    }
    static String read(String rel) {
        try { return new String(Files.readAllBytes(Paths.get(rel)), StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }

    public static void main(String[] a) {
        // Fixture: live/movie/series, Arabic + Latin, one duplicate title.
        List<Channel> rows = Arrays.asList(
                new Channel("الجزيرة الإخبارية", "http://x/live/1.ts", "قنوات عربية", ""),
                new Channel("beIN Sports 1", "http://x/live/2.ts", "Sports", ""),
                new Channel("The Matrix (1999)", "http://x/movie/3.mp4", "Movies", ""),
                new Channel("The Matrix (1999)", "http://y/movie/3.mp4", "VOD", ""),
                new Channel("فيلم الرسالة (1976)", "http://x/movie/5.mp4", "أفلام عربية", ""),
                new Channel("Breaking Bad S01E01", "http://x/series/6.mp4", "Series", ""),
                new Channel("باب الحارة", "http://x/series/7.mp4", "مسلسلات عربية", ""),
                new Channel("Star Wars (1977)", "http://x/movie/8.mp4", "Movies", ""),
                new Channel("Star Trek (2009)", "http://x/movie/9.mp4", "Movies", ""));

        // Arabic query, teh-marbuta typed as heh: finds the live channel.
        SearchPolicy.Result r = SearchPolicy.search(rows, "الجزيره", "", 300);
        check("arabic live found", r.total() == 1
                && r.counts[Channel.KIND_LIVE] == 1
                && r.live.get(0).name.contains("الجزيرة"));
        // Arabic query without hamza against a hamza name.
        r = SearchPolicy.search(rows, "الاخبارية", "", 300);
        check("arabic hamza folded", r.total() == 1
                && r.counts[Channel.KIND_LIVE] == 1);
        // Arabic movie title.
        r = SearchPolicy.search(rows, "الرساله", "", 300);
        check("arabic movie found", r.total() == 1
                && r.counts[Channel.KIND_MOVIE] == 1
                && r.movies.get(0).name.contains("الرسالة"));
        // Arabic series title.
        r = SearchPolicy.search(rows, "باب الحاره", "", 300);
        check("arabic series found", r.total() == 1
                && r.counts[Channel.KIND_SERIES] == 1);

        // Latin query, case-insensitive, duplicate title counted once.
        r = SearchPolicy.search(rows, "MATRIX", "", 300);
        check("latin movie deduped", r.total() == 1
                && r.counts[Channel.KIND_MOVIE] == 1 && r.movies.size() == 1);
        // Latin group/name match on live.
        r = SearchPolicy.search(rows, "sports", "", 300);
        check("latin live found", r.total() == 1
                && r.counts[Channel.KIND_LIVE] == 1);
        // Scope filters by kind.
        r = SearchPolicy.search(rows, "breaking", "series", 300);
        check("series scope hit", r.total() == 1
                && r.counts[Channel.KIND_SERIES] == 1);
        r = SearchPolicy.search(rows, "breaking", "movies", 300);
        check("movies scope excludes series", r.total() == 0);
        r = SearchPolicy.search(rows, "matrix", "series", 300);
        check("series scope excludes movie", r.total() == 0);
        // Cap keeps the exact count while bounding the stored rail.
        r = SearchPolicy.search(rows, "star", "", 1);
        check("cap stores 1 counts 2", r.counts[Channel.KIND_MOVIE] == 2
                && r.movies.size() == 1);

        // No results: Latin and Arabic.
        r = SearchPolicy.search(rows, "zzzzqqq", "", 300);
        check("latin no results", r.total() == 0 && r.movies.isEmpty()
                && r.series.isEmpty() && r.live.isEmpty());
        r = SearchPolicy.search(rows, "بركان خامد", "", 300);
        check("arabic no results", r.total() == 0);
        // Empty/blank query never matches everything.
        check("empty query", SearchPolicy.search(rows, "  ", "", 300).total() == 0);
        check("null-safe match", !SearchPolicy.matches(null, null, "x")
                && !SearchPolicy.matches("x", "y", ""));

        // Xtream series row: no /series/ URL, category does not say
        // "series" — forced kind must file it as series, not live,
        // and a second catalogue copy must not double-count.
        Channel dark = new Channel("Dark (2017)", "", "Sci-Fi", "cover",
                "", "", "", "42", "src", "8.7");
        check("xtream series kind would read live",
                dark.kind() == Channel.KIND_LIVE);
        r = SearchPolicy.search(rows, "dark", "", 300);
        check("dark absent from fixture", r.total() == 0);
        check("xtream series added as series",
                r.add(dark, Channel.KIND_SERIES, "", 300)
                        && r.counts[Channel.KIND_SERIES] == 1
                        && r.counts[Channel.KIND_LIVE] == 0
                        && r.series.get(0) == dark);
        check("xtream series duplicate refused",
                !r.add(dark, Channel.KIND_SERIES, "", 300)
                        && r.counts[Channel.KIND_SERIES] == 1);
        check("xtream series refused in movies scope",
                !new SearchPolicy.Result().add(dark, Channel.KIND_SERIES, "movies", 300));
        // Xtream movie duplicate of a resident/DB title counts once.
        r = SearchPolicy.search(rows, "matrix", "", 300);
        check("xtream movie duplicate refused",
                !r.add(new Channel("The Matrix (1999)", "http://x/movie/9.mp4",
                        "Action", ""), Channel.KIND_MOVIE, "", 300)
                        && r.counts[Channel.KIND_MOVIE] == 1);

        // SQL prefilter pattern: Arabic fold targets become wildcards,
        // LIKE metacharacters are escaped, Latin stays literal.
        check("like pattern arabic",
                "%_لجز_ر_%".equals(SearchPolicy.likePattern(
                        SearchPolicy.normalize("الجزيرة"))));
        check("like pattern latin",
                "%matrix%".equals(SearchPolicy.likePattern("matrix")));
        check("like pattern escapes",
                "%a\\%b\\_c\\\\d%".equals(SearchPolicy.likePattern("a%b_c\\d")));

        // --- Audit 2026-12-27 fix 7: early stop, cancellation,
        // snapshot, normalized-column pattern. ---
        // Cap reached in the only in-scope bucket: scan stops early,
        // stored rail bounded, count is a lower bound (truncated).
        java.util.List<Channel> many = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++)
            many.add(new Channel("Star Film " + i,
                    "http://x/movie/" + i + ".mp4", "Movies", ""));
        r = SearchPolicy.search(many, "star", "movies", 3);
        check("early stop at cap", r.movies.size() == 3 && r.truncated
                && r.counts[Channel.KIND_MOVIE] == 3);
        check("full scope logic",
                r.full("movies", 3) && !r.full("", 3) && !r.full("series", 3));
        // Exact fit at end of rows is not truncated.
        r = SearchPolicy.search(many.subList(0, 3), "star", "movies", 3);
        check("exact cap not truncated", r.movies.size() == 3 && !r.truncated);
        // Cancellation reaches the loop: probe flips after 5 rows,
        // so only the first rows are ever examined.
        final int[] probes = {0};
        r = SearchPolicy.search(many, "star", "movies", 300,
                () -> ++probes[0] > 5);
        check("cancellation stops scan", r.movies.size() == 5
                && probes[0] == 6);
        // Snapshot is independent of later mutation (progressive UI).
        SearchPolicy.Result live = SearchPolicy.search(rows, "star", "", 300);
        SearchPolicy.Result snap = live.snapshot();
        live.add(new Channel("Star Extra", "http://x/movie/99.mp4",
                "Movies", ""), -1, "", 300);
        check("snapshot independent", snap.movies.size() == 2
                && live.movies.size() == 3
                && snap.counts[Channel.KIND_MOVIE] == 2);
        // Normalized-column pattern: exact Arabic (no fold wildcards),
        // LIKE metacharacters still escaped.
        check("norm pattern arabic exact",
                "%الجزيره%".equals(SearchPolicy.normPattern(
                        SearchPolicy.normalize("الجزيرة"))));
        check("norm pattern escapes",
                "%a\\%b\\_c\\\\d%".equals(SearchPolicy.normPattern("a%b_c\\d")));

        // Wiring: the screen must read SQLite + both Xtream lists and
        // trigger their loads; resident-only was the defect.
        String pkg = "app/src/main/java/dev/layali/tv/";
        String search = read(pkg + "SearchActivity.java");
        String db = read(pkg + "CatalogDb.java");
        check("search reads sqlite catalogue",
                search.contains("searchChannels") && db.contains("searchChannels"));
        check("search reads xtream series",
                search.contains("XtreamCatalog.seriesItems()"));
        check("search reads xtream vod",
                search.contains("XtreamCatalog.vodItems()"));
        check("search triggers xtream loads",
                search.contains("XtreamCatalog.loadVod")
                        && search.contains("XtreamCatalog.loadSeries"));
        check("search reruns on catalogue publish",
                search.contains("onCatalog") && search.contains("lastSearchGeneration"));
        // Fix 7 wiring: instant feedback, latest-only single thread,
        // staged publish, LIMIT-paged SQL over normalized columns.
        check("search instant feedback",
                search.contains("جارٍ البحث") && search.contains("showSearching()"));
        check("search latest-only executor",
                search.contains("newSingleThreadExecutor")
                        && !search.contains("new Thread("));
        check("search staged publish",
                search.contains("publishStage(token, res, xtSer, false)"));
        check("db search limit paged",
                db.contains("LIMIT \" + SEARCH_PAGE")
                        && db.contains("id>? AND "));
        check("db normalized columns",
                db.contains("name_norm") && db.contains("group_norm")
                        && db.contains("normPattern"));

        System.out.println("SearchTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
