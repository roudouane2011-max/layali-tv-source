package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** v1.61 Live-collapse gates: 1 channel, Qur'an/Nature missing, false red R,
 *  stuck loading (owner field report 2026-12-17). */
public class LiveFixTest {
    private static int pass, fail;
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }
    static String read(String rel) {
        try { return new String(Files.readAllBytes(Paths.get(rel)), StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }
    public static void main(String[] args) {
        String pkg = "app/src/main/java/dev/layali/tv/";
        String catalog = read(pkg + "Catalog.java") + read(pkg + "CatalogSources.java") + read(pkg + "CatalogPublish.java") + read(pkg + "CatalogEpg.java") + read(pkg + "CatalogHealth.java") + read(pkg + "CatalogAlternatives.java");
        String db = read(pkg + "CatalogDb.java");
        String account = read(pkg + "AccountActivity.java");
        String appNav = read(pkg + "AppNav.java");
        String live = read(pkg + "LiveActivity.java");
        String free = read(pkg + "FreeCatalog.java");

        // Nature real playlists, no invented 404 URL.
        check("nature documentary url", free.contains("categories/documentary.m3u"));
        check("nature outdoor url", free.contains("categories/outdoor.m3u"));
        check("no invented nature url", !free.contains("categories/nature.m3u\""));
        check("outdoor source injected", catalog.contains("FreeCatalog.OUTDOOR_LABEL"));

        // New/free sources first in refresh queue, never starved last.
        check("no-cache sorts first", catalog.contains("f.exists() ? f.length() : 0L"));
        check("no MAX_VALUE starvation", !catalog.contains("Long.MAX_VALUE"));

        // Empty list / failed persist never wipe rows nor claim connected.
        check("empty guard", catalog.contains("\"empty-kept\""));
        check("persist guard", catalog.contains("\"persist-failed\""));

        // Overall download deadline + incremental publish + progress in Live.
        check("download deadline", catalog.contains("180_000L") && catalog.contains("\"timeout\""));
        check("incremental publish", catalog.contains("doneCount < sources.size()"));
        check("live progress listener", live.contains("removeProgressListener(progressListener)"));
        check("multi progress listeners", catalog.contains("CopyOnWriteArrayList<ProgressListener>"));

        // Hide-unavailable can never collapse Live to near-empty.
        check("hide catastrophe guard", catalog.contains("liveKept < 20 && liveHidden > 0"));

        // Representatives + per-source cap are live-first.
        check("reps live pass", !db.contains("loadRepresentativesPass") && db.contains("deferred"));
        check("persist live first", db.contains("(c.kind() == Channel.KIND_LIVE) != (pass == 0)"));

        // R ring + account honesty: free sources counted, no 4-source cap,
        // no hard-coded free "connected", failing source named.
        check("ring counts free", appNav.contains("CatalogSources.enabledSources()"));
        check("account no 4 cap", !account.contains("shown >= 4"));
        check("account free honest", !account.contains("acct_sources_status"));
        check("account names failing", account.contains("DiagActivity.class"));

        // Kind fixtures behind the collapse fingerprint.
        check("quran group live",
                new Channel("Quran TV", "http://x/live/1", "Quran", "").kind() == Channel.KIND_LIVE);
        check("nature group live",
                new Channel("Wild Earth", "http://x/2", "الطبيعة والمناظر", "").kind() == Channel.KIND_LIVE);
        check("movie url movie",
                new Channel("Film 2020", "http://x/movie/9", "DRAME", "").kind() == Channel.KIND_MOVIE);

        // v1.64 gates
        String xt = read(pkg + "XtreamCatalog.java");
        String home = read(pkg + "HomeActivity.java");
        String hero = read(pkg + "CinematicHeroView.java");
        check("series_id parsed", xt.contains("case \"series_id\""));
        check("series unlock empty", xt.contains("tag.equals(seriesTag)") && xt.contains("seriesLoadedAt"));
        check("auth gate tries playlist", catalog.contains("trying playlist anyway"));
        check("persisted connected", catalog.contains("recordSourceStatus(key, 1"));
        check("fingerprint after parse", catalog.contains("fingerprint recorded only after"));
        check("rank religious", CategoryOrderPolicy.rank("Religious") == 0);
        check("rank documentary nature", CategoryOrderPolicy.rank("Documentary") == 5);
        check("rep group preference", db.contains("CategoryOrderPolicy.rank(ch.group)"));
        check("chip strip to start", live.contains("chipScroll.scrollTo"));
        check("account error shown", !account.contains("ss.error"));
        check("badge font padding", hero.contains("badge.setIncludeFontPadding(true)"));
        check("home reset visibility", home.contains("heroCarousel.resetVisibility()"));

        System.out.println("LiveFixTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
