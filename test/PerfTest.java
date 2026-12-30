package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** v1.110 performance phase fixtures: paged window, repeated
 *  full-content rebuild guard, sync calming, source health
 *  classification and the additive catalogue migration plan. */
public class PerfTest {
    private static int pass, fail;

    private static void check(String name, boolean ok) {
        if (ok) { pass++; } else { fail++; System.out.println("FAIL " + name); }
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(Paths.get(rel)),
                    StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    public static void main(String[] args) {
        // ---- paging window ----
        check("empty result window 0", PerfPolicy.initialWindow(0) == 0);
        check("small result window = total",
                PerfPolicy.initialWindow(31) == 31);
        check("38k movies first window is one page",
                PerfPolicy.initialWindow(37991) == PerfPolicy.PAGE_SIZE);
        check("grow adds one page step",
                PerfPolicy.nextWindow(72, 37991) == 72 + PerfPolicy.PAGE_GROW);
        check("grow clamps at total",
                PerfPolicy.nextWindow(37900, 37991) == 37991);
        check("grow at total stays", PerfPolicy.nextWindow(100, 100) == 100);
        check("no grow far from edge",
                !PerfPolicy.shouldGrow(0, 288, 37991));
        check("grow inside prefetch zone",
                PerfPolicy.shouldGrow(288 - PerfPolicy.PAGE_PREFETCH, 288, 37991));
        check("no grow when window covers all",
                !PerfPolicy.shouldGrow(99, 100, 100));
        check("window covering focus restore grows in pages",
                PerfPolicy.windowCovering(72, 37991, 500) > 500
                        && PerfPolicy.windowCovering(72, 37991, 500)
                                <= 72 + 3 * PerfPolicy.PAGE_GROW);
        check("window covering clamps at total",
                PerfPolicy.windowCovering(72, 100, 99) == 100);
        // Walking the whole 38k catalogue by pages reaches the end
        // in bounded steps and never exceeds it.
        int w = PerfPolicy.initialWindow(37991);
        int steps = 0;
        while (w < 37991 && steps < 1000) { w = PerfPolicy.nextWindow(w, 37991); steps++; }
        check("paging reaches full catalogue", w == 37991 && steps < 200);

        // ---- repeated rebuild guard ----
        String k1 = PerfPolicy.filterKey("movies", "", null, 0, true, false,
                7, 3L, 12345, 39969, 0L);
        String k2 = PerfPolicy.filterKey("movies", "", null, 0, true, false,
                7, 3L, 12345, 39969, 0L);
        check("identical pass is skipped",
                PerfPolicy.sameFilter(k1, k2, true));
        check("not skipped before first full pass",
                !PerfPolicy.sameFilter(k1, k2, false));
        check("catalogue generation change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "",
                        null, 0, true, false, 7, 4L, 12345, 39969, 0L), true));
        check("group change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "",
                        "Action", 0, true, false, 7, 3L, 12345, 39969, 0L), true));
        check("query change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "rambo",
                        null, 0, true, false, 7, 3L, 12345, 39969, 0L), true));
        check("sort change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "",
                        null, 1, true, false, 7, 3L, 12345, 39969, 0L), true));
        check("source identity change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "",
                        null, 0, true, false, 7, 3L, 999, 39969, 0L), true));
        check("favourites change re-runs",
                !PerfPolicy.sameFilter(k1, PerfPolicy.filterKey("movies", "",
                        null, 0, true, false, 7, 3L, 12345, 39969, 5L), true));

        // ---- title dedupe key (same rules as before the move) ----
        check("quality variants share a key",
                PerfPolicy.titleKey("Rambo 4K").equals(
                        PerfPolicy.titleKey("Rambo HD")));
        check("punctuation ignored",
                PerfPolicy.titleKey("Spider-Man: No Way Home").equals(
                        PerfPolicy.titleKey("Spider Man No Way Home")));
        check("different titles differ",
                !PerfPolicy.titleKey("Rambo").equals(
                        PerfPolicy.titleKey("Rocky")));
        check("null title key empty", PerfPolicy.titleKey(null).isEmpty());
        // Hand-rolled scan equivalence with the old regex form.
        check("titleKey exact form",
                PerfPolicy.titleKey("The.Movie_2024 [1080p] x264")
                        .equals("the movie 2024 x264"));
        check("titleKey attached quality kept",
                PerfPolicy.titleKey("Movie1080p").equals("movie1080p"));
        check("titleKey arabic kept",
                PerfPolicy.titleKey("فيلم الأسد HD").equals("فيلم الأسد"));
        check("looksLive brand number still live",
                Channel.looksLive("HBO 2", "Movies"));
        check("looksLive plain movie not live",
                !Channel.looksLive("The Silent Sea 2024", "Movies"));
        check("looksLive genre suffix channel",
                Channel.looksLive("Rotana Drama", "Series"));
        check("yearOf still finds year",
                Channel.yearOf("Film (2024) HD").equals("2024"));

        // ---- sync calming ----
        long t = 1_800_000_000_000L;
        check("nothing unpushed = no round",
                PerfPolicy.scheduledSyncDelayMs(t, t, 0, t) == -1L);
        check("debounce honoured",
                PerfPolicy.scheduledSyncDelayMs(t, 0, 0, t)
                        == PerfPolicy.SYNC_DEBOUNCE_MS);
        check("min gap honoured after a round",
                PerfPolicy.scheduledSyncDelayMs(t, 0, t, t)
                        == PerfPolicy.SYNC_MIN_GAP_MS);
        check("change inside gap fires at gap edge, never dropped",
                PerfPolicy.scheduledSyncDelayMs(t + 30_000L, 0, t, t + 30_000L)
                        == 30_000L);
        check("old change fires immediately",
                PerfPolicy.scheduledSyncDelayMs(t, 0, 0, t + 10 * 60_000L) == 0L);
        check("auto pull blocked inside 5min gap",
                !PerfPolicy.autoSyncAllowed(t, false, t + 60_000L));
        check("auto pull allowed after gap",
                PerfPolicy.autoSyncAllowed(t, false,
                        t + PerfPolicy.AUTO_SYNC_MIN_GAP_MS));
        check("local change always allowed",
                PerfPolicy.autoSyncAllowed(t, true, t + 1_000L));
        check("first auto pull allowed",
                PerfPolicy.autoSyncAllowed(0, false, t));

        // ---- source health classification ----
        check("connected + works = healthy",
                PerfPolicy.classifySource(1, HealthPolicy.Verdict.WORKS)
                        == PerfPolicy.HEALTHY);
        check("disconnected catalogue + works = degraded not dead",
                PerfPolicy.classifySource(2, HealthPolicy.Verdict.WORKS)
                        == PerfPolicy.DEGRADED);
        check("slow playback = degraded",
                PerfPolicy.classifySource(1, HealthPolicy.Verdict.SLOW)
                        == PerfPolicy.DEGRADED);
        check("dead playback = dead",
                PerfPolicy.classifySource(1, HealthPolicy.Verdict.DEAD)
                        == PerfPolicy.DEAD);
        check("unmeasured + unknown state = unknown",
                PerfPolicy.classifySource(0, HealthPolicy.Verdict.UNKNOWN)
                        == PerfPolicy.UNKNOWN);
        check("unmeasured + connected = healthy (catalogue state)",
                PerfPolicy.classifySource(1, HealthPolicy.Verdict.UNKNOWN)
                        == PerfPolicy.HEALTHY);
        check("unmeasured + degraded = degraded",
                PerfPolicy.classifySource(4, HealthPolicy.Verdict.UNKNOWN)
                        == PerfPolicy.DEGRADED);
        check("unmeasured + expired = dead",
                PerfPolicy.classifySource(3, HealthPolicy.Verdict.UNKNOWN)
                        == PerfPolicy.DEAD);

        // ---- additive migration plan ----
        check("fresh db needs all steps",
                PerfPolicy.migrationPlan(false, false, false)
                        == (PerfPolicy.MIGRATE_ADD_KIND
                                | PerfPolicy.MIGRATE_ADD_META
                                | PerfPolicy.MIGRATE_ADD_KIND_INDEX));
        check("migrated db needs nothing",
                PerfPolicy.migrationPlan(true, true, true) == 0);
        check("partial migration resumes remaining steps",
                PerfPolicy.migrationPlan(true, false, false)
                        == (PerfPolicy.MIGRATE_ADD_META
                                | PerfPolicy.MIGRATE_ADD_KIND_INDEX));
        check("kind index usable only when backfill complete",
                PerfPolicy.kindIndexUsable(0)
                        && !PerfPolicy.kindIndexUsable(1));

        // ---- field defect: browse lists invisible (2026-12-21) ----
        check("snap never hides focused content",
                PerfPolicy.snapTarget(300, 1080, 40, true) == 1080);
        check("snap leaves content rest position",
                PerfPolicy.snapTarget(1080, 1080, 40, true) == -1);
        check("snap returns hero when focus on top bar",
                PerfPolicy.snapTarget(300, 1080, 40, false) == 0);
        check("snap settles content past halfway",
                PerfPolicy.snapTarget(700, 1080, 40, false) == 1080);
        check("snap leaves hero rest position",
                PerfPolicy.snapTarget(0, 1080, 40, false) == -1);

        // ---- field defect: continue watching lost (2026-12-21) ----
        check("real progress recognised",
                PerfPolicy.hasProgress(30 * 60_000L, 90 * 60_000L));
        check("zero write cannot erase progress",
                !PerfPolicy.historyWriteAllowed(30 * 60_000L, 90 * 60_000L, 0, 0));
        check("reset-position write cannot erase progress",
                !PerfPolicy.historyWriteAllowed(30 * 60_000L, 90 * 60_000L, 0, 90 * 60_000L));
        check("newer progress replaces",
                PerfPolicy.historyWriteAllowed(30 * 60_000L, 90 * 60_000L,
                        45 * 60_000L, 90 * 60_000L));
        check("first write allowed",
                PerfPolicy.historyWriteAllowed(0, 0, 5 * 60_000L, 90 * 60_000L));
        // Merge: newer zero-progress entry must not kill progress.
        WatchHistoryMerge.Entry good = new WatchHistoryMerge.Entry();
        good.key = "k"; good.name = "Film"; good.url = "u";
        good.positionMs = 30 * 60_000L; good.durationMs = 90 * 60_000L;
        good.at = 1000L;
        WatchHistoryMerge.Entry poison = new WatchHistoryMerge.Entry();
        poison.key = "k"; poison.name = "Film"; poison.url = "u";
        poison.positionMs = 0; poison.durationMs = 0; poison.at = 2000L;
        WatchHistoryMerge.Result merged = WatchHistoryMerge.merge(
                java.util.Collections.singletonList(good),
                java.util.Collections.singletonList(poison), null, null);
        check("merge keeps progress over newer zero entry",
                merged.entries.size() == 1
                        && merged.entries.get(0).positionMs == 30 * 60_000L);
        WatchHistoryMerge.Entry newer = new WatchHistoryMerge.Entry();
        newer.key = "k"; newer.name = "Film"; newer.url = "u";
        newer.positionMs = 45 * 60_000L; newer.durationMs = 90 * 60_000L;
        newer.at = 3000L;
        merged = WatchHistoryMerge.merge(
                java.util.Collections.singletonList(good),
                java.util.Collections.singletonList(newer), null, null);
        check("merge takes newer real progress",
                merged.entries.size() == 1
                        && merged.entries.get(0).positionMs == 45 * 60_000L);

        // ---- light-build wiring (perf audit 2026-12-27) ----
        // Android-side rules the pure gate cannot execute are pinned
        // by source scan, the established pattern in this suite set.
        String pkg = "app/src/main/java/dev/layali/tv/";
        String home4 = read(pkg + "HomeActivityLayer4.java");
        String home2 = read(pkg + "HomeActivityLayer2.java");
        String ui = read(pkg + "UiAdaptive.java");
        String browse = read(pkg + "BrowseActivity.java");
        String tmdb = read(pkg + "TmdbPolicy.java");
        check("home does not prefetch VOD/series",
                !home4.contains("XtreamCatalog.loadVod")
                        && !home4.contains("XtreamCatalog.loadSeries"));
        check("section entry still loads its catalogue",
                browse.contains("XtreamCatalog.loadVod")
                        && browse.contains("XtreamCatalog.loadSeries"));
        check("trending seed bounded + pool computed once",
                home2.contains("TREND_XTREAM_SEED_MAX")
                        && home2.contains("trendPoolCache")
                        && !home2.contains("seed.add(new Channel"));
        check("low-end is RAM<=2GB or heap<=256MB",
                ui.contains("2048L * 1024 * 1024")
                        && ui.contains("256L * 1024 * 1024")
                        && ui.contains("maxMemory()")
                        && !ui.contains("1600L"));
        check("movies/series switch in place, mode-guarded",
                browse.contains("switchVodMode")
                        && browse.contains("modeGen")
                        && browse.contains("vodSwitch"));
        check("cleanTitle patterns compiled once + bounded memo",
                tmdb.contains("Pattern.compile")
                        && tmdb.contains("CLEAN_CACHE_MAX")
                        && !tmdb.contains(".replaceAll(\"(?i)"));

        // ---- DB/engine wiring: pragmas, kind/group index + counters,
        // ABR vs fixed quality, conditional bulk EPG ----
        String db = read(pkg + "CatalogDb.java");
        String epg = read(pkg + "CatalogEpg.java");
        String player1 = read(pkg + "PlayerActivityLayer1.java");
        check("db pragmas per-connection in onConfigure",
                db.contains("onConfigure(SQLiteDatabase db)")
                        && db.contains("PRAGMA synchronous=NORMAL")
                        && db.contains("PRAGMA busy_timeout=5000")
                        && db.contains("PRAGMA wal_autocheckpoint=1000"));
        check("kind/group index created fresh and migrated",
                db.contains("CREATE INDEX idx_channels_kind_group"
                                + " ON channels(kind, group_name)")
                        && db.contains("CREATE INDEX IF NOT EXISTS"
                                + " idx_channels_kind_group"));
        check("group counters group by kind and group",
                db.contains("groupCounters()")
                        && db.contains("GROUP BY kind, group_name"));
        check("group counters never count unclassified as live",
                db.contains("c.isNull(0) ? -1 : c.getInt(0)"));
        int abrAt = player1.indexOf("void applyAbrCap()");
        int fixedAt = player1.indexOf(
                "settingInt(\"quality\", 0) != 0", abrAt);
        int downgradeAt = player1.indexOf(
                "if (qualityDowngraded) return;", abrAt);
        int capAt = player1.indexOf("b.setMaxVideoBitrate(cap)", abrAt);
        check("ABR respects fixed quality and recovery cap",
                abrAt >= 0 && fixedAt > abrAt && downgradeAt > abrAt
                        && capAt > fixedAt && capAt > downgradeAt);
        check("epg validators sent only with a parsed cached guide",
                epg.contains("boolean canRenew = cached > 0")
                        && epg.contains("canRenew ? ep.getString(\"etag\""));
        check("epg validators bound to their URL by hash only",
                epg.contains("urlHash.equals(ep.getString(\"urlhash\"")
                        && epg.contains("putString(\"urlhash\", urlHash)"));
        check("epg 304 renews only an existing guide",
                epg.contains("if (cached <= 0) return false;")
                        && epg.contains("dst.setLastModified"));
        int renameAt = epg.indexOf("renameOver(tmp, dst)");
        int storeAt = epg.indexOf("putString(\"etag\", pv[0])");
        check("epg validators stored only after cache replace",
                renameAt >= 0 && storeAt > renameAt);
        check("epg pending validators never leak to playlist commit",
                epg.contains("CatalogSources.clearPendingValidators();"));

        System.out.println("PerfTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
