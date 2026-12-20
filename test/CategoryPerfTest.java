package dev.layali.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Category/Hero perf gates (owner field report v1.86: main thread
 *  blocked 3.5s in HeroPolicy.fold/isShelfCategory/cleanGroup +
 *  CategoryLabels.display and 4.6s in CategoryOrderPolicy.norm/rank
 *  comparator). Behaviour must stay identical; repeat work must be
 *  cached (bounded) and order() must precompute its sort keys. */
public class CategoryPerfTest {
    private static int pass, fail;
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }
    private static void eq(String n, Object want, Object got) {
        check(n + " want=[" + want + "] got=[" + got + "]",
                want == null ? got == null : want.equals(got));
    }

    public static void main(String[] args) throws Exception {
        // ---- cleanGroup: pipes, shelf suppression, aliases, year
        eq("clean pipe shelf", "", HeroPolicy.cleanGroup("|FR| RÉCEMMENT AJOUTÉS", ""));
        eq("clean shelf", "", HeroPolicy.cleanGroup("Recently Added", ""));
        eq("clean alias horor", "Horror", HeroPolicy.cleanGroup("Horor", ""));
        eq("clean lang head", "Drama", HeroPolicy.cleanGroup("EN | Drama", ""));
        eq("clean bracket head", "Comedy", HeroPolicy.cleanGroup("[EN] Comedy", ""));
        eq("clean tail pipe", "News", HeroPolicy.cleanGroup("News |HD|", ""));
        eq("clean year", "Action", HeroPolicy.cleanGroup("Action 2024", "2024"));
        eq("clean null", "", HeroPolicy.cleanGroup(null, ""));
        eq("clean repeat same", HeroPolicy.cleanGroup("|AR| Quran HD", ""),
                HeroPolicy.cleanGroup("|AR| Quran HD", ""));
        check("shelf arabic", HeroPolicy.isShelfCategory("الأحدث"));
        check("shelf no", !HeroPolicy.isShelfCategory("Horror"));

        // ---- rank: owner order preserved
        check("rank quran", CategoryOrderPolicy.rank("Quran") == 0);
        check("rank religious", CategoryOrderPolicy.rank("Religious") == 0);
        check("rank nature doc", CategoryOrderPolicy.rank("Documentary") == 5);
        check("rank bein sports", CategoryOrderPolicy.rank("beIN Sports") == 10);
        check("rank bein ent", CategoryOrderPolicy.rank("beIN Entertainment") == 20);
        check("rank bein other", CategoryOrderPolicy.rank("beIN") == 25);
        check("rank arab", CategoryOrderPolicy.rank("Arabic") == 30);
        check("rank rest", CategoryOrderPolicy.rank("Random XYZ") == 40);
        check("rank null rest", CategoryOrderPolicy.rank(null) == 40);
        // v1.97 whole-token matching: short keys must not fire inside words
        check("token bein arabic", CategoryOrderPolicy.rank("بين سبورت") == 10);
        check("token tabyin not bein", CategoryOrderPolicy.rank("تبين الحق") == 40);
        check("token bayni not bein", CategoryOrderPolicy.rank("بيني وبينك") == 40);
        check("token arab exact", CategoryOrderPolicy.rank("عرب") == 30);
        check("token alarab", CategoryOrderPolicy.rank("العرب") == 30);
        check("token arabi", CategoryOrderPolicy.rank("قنوات عربي") == 30);
        check("token taarib not arab", CategoryOrderPolicy.rank("تعريب البرامج") == 40);
        check("token oman exact", CategoryOrderPolicy.rank("عمان") == 30);
        check("token long oman not", CategoryOrderPolicy.rank("معماني") == 40);
        check("token algeria", CategoryOrderPolicy.rank("الجزائر") == 30);
        check("token sports ar", CategoryOrderPolicy.rank("الرياضة") == 40);
        check("token beinsports joined", CategoryOrderPolicy.rank("beINSPORTS") == 25);
        // v1.100 equivalence: snapshot encode/decode roundtrip = identity
        java.util.List<Channel> m1 = java.util.Arrays.asList(
            new Channel("Film \t A", "http://x/1", "Movies", "http://x/a.jpg"),
            new Channel("فيلم", "http://x/2", "أفلام", ""));
        java.util.List<java.util.List<Channel>> rt = HomeRowsSnapshotCodec.decode(
            HomeRowsSnapshotCodec.encode(m1, java.util.Collections.emptyList(), m1));
        check("snapshot roundtrip size", rt.get(0).size() == 2 && rt.get(1).isEmpty() && rt.get(2).size() == 2);
        check("snapshot roundtrip fields", rt.get(0).get(0).name.equals("Film \t A")
            && rt.get(0).get(1).group.equals("أفلام"));
        check("snapshot malformed skipped", HomeRowsSnapshotCodec.decode("junk\n\t\t").get(0).isEmpty());
        // budget rollback = exact old caps (equivalence), new budget tighter
        check("budget rollback old", TrustPolicy.residentBudget(true, 1000, true) == 60000
            && TrustPolicy.residentBudget(false, 4000, true) == 90000);
        check("budget new tighter", TrustPolicy.residentBudget(true, 1000, false) == 45000
            && TrustPolicy.residentBudget(false, 4000, false) == 75000);
        // capabilities equivalence with old isTV gates
        check("caps tv", PlatformCapabilities.of(true, false, 960).tv
            && PlatformCapabilities.of(true, false, 960).heroCollapsesOnProven);
        check("caps phone", !PlatformCapabilities.of(false, true, 400).tv
            && PlatformCapabilities.of(false, true, 400).posterWhileEnriching);
        // v1.100 news: RSS parse, merge, relative, cache codec
        String rss = "<rss><channel>"
            + "<item><title><![CDATA[خبر أول]]></title>"
            + "<description><![CDATA[<p>ملخص &amp; تفاصيل</p>]]></description>"
            + "<link>https://x/1</link>"
            + "<pubDate>Sun, 20 Dec 2026 10:00:00 GMT</pubDate>"
            + "<media:content url=\"https://x/a.jpg\"/></item>"
            + "<item><title>خبر ثان</title><link>https://x/2</link>"
            + "<pubDate>Sun, 20 Dec 2026 11:00:00 GMT</pubDate></item>"
            + "</channel></rss>";
        java.util.List<NewsPolicy.Item> parsed =
            NewsPolicy.parse(rss, "مصدر", 10);
        check("news parse count", parsed.size() == 2);
        check("news parse fields", parsed.get(0).title.equals("خبر أول")
            && parsed.get(0).summary.contains("ملخص & تفاصيل")
            && parsed.get(0).image.equals("https://x/a.jpg")
            && parsed.get(0).pubMs > 0);
        java.util.List<NewsPolicy.Item> merged = NewsPolicy.merge(
            java.util.Arrays.asList(parsed.get(0), parsed.get(1), parsed.get(0)));
        check("news merge dedupe newest", merged.size() == 2
            && merged.get(0).title.equals("خبر ثان"));
        check("news relative western digits",
            NewsPolicy.relative(1000000L, 1000000L + 5 * 60000L, true)
                .equals("قبل 5 د"));
        NewsPolicy.Cached nc = NewsPolicy.decode(
            NewsPolicy.encode(merged, 123456L));
        check("news cache roundtrip", nc.items.size() == 2
            && nc.fetchedAtMs == 123456L
            && nc.items.get(0).title.equals("خبر ثان"));
        check("news cache fresh", NewsPolicy.cacheFresh(nc, 123456L + 1000)
            && !NewsPolicy.cacheFresh(nc, 123456L + NewsPolicy.CACHE_TTL_MS + 1));
        check("news empty parse", NewsPolicy.parse("", "x", 10).isEmpty()
            && NewsPolicy.parse(null, "x", 10).isEmpty());
        // v1.100 hero genres from TMDB genre_ids
        check("genres ar", TmdbPolicy.genreNames(new int[]{28, 18, 99999},
                false, true).contains("أكشن"));
        check("genres en", TmdbPolicy.genreNames(new int[]{28, 18, 99999},
                false, false).equals("Action \u00B7 Drama"));
        check("rank repeat same", CategoryOrderPolicy.rank("beIN Sports")
                == CategoryOrderPolicy.rank("beIN Sports"));

        // ---- labelKey dictionary
        eq("label quran", "cat_quran", CategoryOrderPolicy.labelKey("Quran HD"));
        eq("label bein sports", "cat_bein_sports",
                CategoryOrderPolicy.labelKey("beIN Sports"));
        eq("label horror alias path", "cat_horror",
                CategoryOrderPolicy.labelKey(HeroPolicy.cleanGroup("Horor", "")));
        eq("label unknown null", null, CategoryOrderPolicy.labelKey("Random XYZ"));
        eq("label null", null, CategoryOrderPolicy.labelKey(null));

        // ---- eligible / featuredGate (comparator hot path)
        check("eligible movie", HeroPolicy.eligible(1, "Dune", "http://x/a.jpg"));
        check("eligible live no", !HeroPolicy.eligible(0, "Dune", "http://x/a.jpg"));
        check("eligible banned", !HeroPolicy.eligible(1, "Mix", "http://x/a.jpg"));
        check("eligible no art", !HeroPolicy.eligible(1, "Dune", "  "));
        check("gate backdrop", HeroPolicy.featuredGate(1, "Dune", "https://x/b.jpg"));
        check("gate null suffix", !HeroPolicy.featuredGate(1, "Dune", "https://x/null"));
        check("gate scheme case", HeroPolicy.featuredGate(2, "Dune", "HTTPS://X/B.JPG"));

        // ---- order: rank, then count desc, then name; stable for ties
        List<String> groups = new ArrayList<>(Arrays.asList(
                "Sports", "Quran", "beIN Sports", "Nature", "Arab",
                "beIN Entertainment", "Documentary", "Random", "ABC", "abc"));
        Map<String, Integer> counts = new HashMap<>();
        counts.put("Sports", 100);
        counts.put("Random", 5);
        List<String> ordered = CategoryOrderPolicy.order(groups, counts);
        eq("order first quran", "Quran", ordered.get(0));
        check("order ranks nondecreasing", ranksSorted(ordered));
        check("order keeps all", ordered.size() == groups.size()
                && ordered.containsAll(groups));
        check("order stable tie ABC before abc",
                ordered.indexOf("ABC") < ordered.indexOf("abc"));
        eq("order empty", 0, CategoryOrderPolicy.order(
                new ArrayList<String>(), null).size());
        check("order input untouched", groups.get(0).equals("Sports"));

        // ---- caches are bounded under a degenerate category flood
        for (int i = 0; i < 6000; i++) {
            CategoryOrderPolicy.rank("Flood Category " + i);
            HeroPolicy.cleanGroup("|FR| Flood Category " + i, "");
        }
        check("rank cache bounded", CategoryOrderPolicy.cacheSizeForTest() <= 2048);
        check("hero cache bounded", HeroPolicy.cacheSizeForTest() <= 2048);

        // ---- concurrent callers (main thread + catalogue background)
        final AtomicInteger errors = new AtomicInteger();
        Thread[] threads = new Thread[8];
        for (int t = 0; t < threads.length; t++) {
            final int seed = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 2000; i++) {
                        String c = "Category " + ((i + seed) % 64);
                        if (CategoryOrderPolicy.rank(c) < 0) errors.incrementAndGet();
                        if (HeroPolicy.cleanGroup(c, "") == null) errors.incrementAndGet();
                        CategoryOrderPolicy.order(
                                Arrays.asList("Quran", c, "beIN Sports"), null);
                    }
                } catch (Throwable e) {
                    errors.incrementAndGet();
                }
            });
        }
        for (Thread th : threads) th.start();
        for (Thread th : threads) th.join();
        check("concurrent no errors", errors.get() == 0);

        // ---- perf sanity: repeat work is cached, not recomputed.
        // Pre-fix this loop measured ~5.4s on the build VM (regex
        // recompilation + Normalizer per call); bound is deliberately
        // loose so only a real regression trips it.
        String[] cats = {"|FR| RÉCEMMENT AJOUTÉS", "Recently Added", "Horor",
                "|AR| Quran HD", "beIN Sports", "Documentary", "الطبيعة والمناظر",
                "Action Movies 2024", "|EN| Comedy", "News", "Kids Zone",
                "Religious", "bein entertainment", "Arab", "Algeria DZ",
                "Sports Football", "Series Drama", "Nature Wildlife",
                "Cooking Food", "Travel"};
        int sink = 0;
        for (int i = 0; i < 2000; i++) sink += work(cats[i % cats.length]);
        long t0 = System.nanoTime();
        for (int i = 0; i < 20000; i++) sink += work(cats[i % cats.length]);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("CategoryPerfTest repeat-work 20000x ms=" + ms + " sink=" + sink);
        check("repeat work cached (<3000ms)", ms < 3000);

        // order() over a large list precomputes keys once per element.
        List<String> big = new ArrayList<>();
        for (int i = 0; i < 2000; i++) big.add(cats[i % cats.length] + " " + (i % 50));
        t0 = System.nanoTime();
        List<String> bigOrdered = null;
        for (int r = 0; r < 5; r++) bigOrdered = CategoryOrderPolicy.order(big, counts);
        ms = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("CategoryPerfTest order 2000x5 ms=" + ms);
        check("order precomputed (<3000ms)", ms < 3000);
        check("big order ranks nondecreasing", ranksSorted(bigOrdered));

        System.out.println("CategoryPerfTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }

    private static int work(String c) {
        String cleaned = HeroPolicy.cleanGroup(c, "");
        String k = CategoryOrderPolicy.labelKey(cleaned);
        return cleaned.length() + CategoryOrderPolicy.rank(c) + (k == null ? 0 : k.length());
    }

    private static boolean ranksSorted(List<String> ordered) {
        int prev = -1;
        for (String g : ordered) {
            int r = CategoryOrderPolicy.rank(g);
            if (r < prev) return false;
            prev = r;
        }
        return true;
    }
}
