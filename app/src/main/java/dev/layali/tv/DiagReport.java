package dev.layali.tv;

import android.content.Context;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.StatFs;
import android.util.DisplayMetrics;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.layali.tv.guard.Event;
import dev.layali.tv.guard.EventLog;
import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Redactor;

/** Comprehensive sanitised diagnostics (owner 2026-12-17): code errors,
 *  UI/UX layout, streaming, translation/subtitles, audio and the whole
 *  app in one report. Numbers, types, indices and booleans only — never
 *  source names, hosts, credentials, content titles, profile names or
 *  account identity. The final text still passes Redactor.cleanReport. */
public final class DiagReport {
    private DiagReport() {}

    public static final class Row {
        public final String area;
        public final int status;
        public final String detail;
        Row(String area, int status, String detail) {
            this.area = area; this.status = status; this.detail = detail;
        }
    }

    /** Session counters + live partial facts: diagnostics must
     *  never read all-OK over degraded sources / partial catalogue /
     *  missing match channels that are true right now. */
    static Map<String, Integer> mergedCounters() {
        Map<String, Integer> c = new java.util.HashMap<>(
                Guard.events().counters());
        try {
            int[] st = CatalogHealth.sourceStateCounts();
            c.put("app.sourceConnected", st[0]);
            c.put("app.sourceDegraded", st[1]);
            c.put("app.sourceDisconnected", st[2]);
            c.put("app.sourceExpired", st[3]);
            c.put("app.sourceUnknown", st[4]);
            int dbRows = CatalogPublish.dbRowCount();
            int[] res = CatalogHealth.residentCounts();
            int resident = res[0] + res[1] + res[2];
            if (dbRows < 0) c.put("app.catalogUnknown", 1);
            if ((dbRows > 0 && resident == 0)
                    || !Catalog.get().isCatalogueComplete())
                c.put("app.catalogPartial", 1);
            MatchPolicy.Fixture top = null;
            try { top = MatchClient.cachedTop(null); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            int chips = top == null ? 0 : MatchClient.cachedChips(top).size();
            c.put("app.matchChips", chips);
            if (top != null && chips == 0) c.put("app.matchNoChannel", 1);
            long ok = 0, fail = 0, stalls = 0;
            for (long[] h : StoreHealth.healthAll().values()) {
                if (h == null || h.length < 3) continue;
                ok += h[0]; fail += h[1]; stalls += h[2];
            }
            if (fail > 0 || stalls > 0)
                c.put("app.streamHealthPartial", 1);
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        return c;
    }

    public static List<Row> summary() {
        Map<String, Integer> c = mergedCounters();
        List<Row> out = new ArrayList<>();
        for (String area : DiagPolicy.AREAS)
            out.add(new Row(area, DiagPolicy.status(area, c),
                    DiagPolicy.detail(area, c)));
        return out;
    }

    private static String statusName(int s) {
        return s == DiagPolicy.ERROR ? "ERROR"
                : s == DiagPolicy.WARN ? "WARN" : "OK";
    }

    public static String build(Context ctx) { return build(ctx, true); }

    /** advanceDelta=false for share/save so the delta window only
     *  moves when the owner actually opens diagnostics. */
    public static String build(Context ctx, boolean advanceDelta) {
        StringBuilder sb = new StringBuilder();
        sb.append("Layali TV comprehensive diagnostic report\n");
        sb.append("== area summary ==\n");
        for (Row r : summary())
            sb.append(r.area).append(' ').append(statusName(r.status))
                    .append(" | ").append(r.detail).append('\n');
        int[] self = DiagPolicy.selfTest();
        sb.append("selfTest faultInjection passed ").append(self[0])
                .append(" failed ").append(self[1]).append('\n');
        sb.append("== delta since last diagnostics ==\n");
        Map<String, Integer> delta = DiagPolicy.delta(
                Guard.events().counters(), Guard.loadPreviousCounters());
        boolean anyDelta = false;
        for (Map.Entry<String, Integer> e : delta.entrySet()) {
            if (!DiagPolicy.isAllowedCounterKey(e.getKey())) continue;
            sb.append(e.getKey()).append(" +").append(e.getValue()).append('\n');
            anyDelta = true;
        }
        if (!anyDelta) sb.append("no change\n");
        if (advanceDelta) Guard.saveCountersSnapshot();
        sb.append("== live checks ==\n");
        liveChecks(ctx, sb);
        sb.append("== recent events by area ==\n");
        groupedEvents(sb);
        sb.append(Guard.report());
        return Redactor.cleanReport(sb.toString());
    }

    private static void liveChecks(Context ctx, StringBuilder sb) {
        try { Store.init(ctx); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        // Display / UI-UX layout environment
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            Configuration cfg = ctx.getResources().getConfiguration();
            int wDp = (int) (dm.widthPixels / dm.density);
            int hDp = (int) (dm.heightPixels / dm.density);
            sb.append("display ").append(dm.widthPixels).append('x')
                    .append(dm.heightPixels).append("px | ")
                    .append(wDp).append('x').append(hDp).append("dp")
                    .append(" | density ").append(dm.densityDpi)
                    .append(" | fontScale ").append(cfg.fontScale)
                    .append(" | orientation ")
                    .append(cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
                            ? "landscape" : "portrait")
                    .append(" | layoutDir ")
                    .append(cfg.getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL
                            ? "RTL" : "LTR")
                    .append(" | locale ").append(Locale.getDefault())
                    .append(" | tv ").append(UiAdaptive.isTV(ctx)).append('\n');
        } catch (Throwable ignored) { sb.append("display unknown\n"); }
        // Network (type + link estimate only)
        sb.append("network ").append(network(ctx)).append('\n');
        // Storage / memory pressure
        try {
            StatFs fs = new StatFs(ctx.getDataDir().getAbsolutePath());
            long freeMb = fs.getAvailableBytes() / (1024 * 1024);
            long cacheMb = dirSize(ctx.getCacheDir(), new int[]{0}) / (1024 * 1024);
            Runtime rt = Runtime.getRuntime();
            long heapUsed = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            sb.append("storageFree ").append(freeMb).append("MB")
                    .append(" | cache ").append(cacheMb).append("MB")
                    .append(" | heapUsed ").append(heapUsed).append("MB")
                    .append(" | heapMax ").append(rt.maxMemory() / (1024 * 1024))
                    .append("MB\n");
        } catch (Throwable ignored) { sb.append("storage unknown\n"); }
        // Sources + catalogue + measured stream health (aggregates only)
        try {
            List<Source> sources = StoreSources.loadSources();
            int enabled = 0, m3u = 0, xt = 0, st = 0, sr = 0, free = 0;
            long live = 0, movies = 0, series = 0;
            for (Source s : sources) {
                if (s.enabled) enabled++;
                switch (s.type) {
                    case Source.XTREAM: xt++; break;
                    case Source.STALKER: st++; break;
                    case Source.STREMIO: sr++; break;
                    case Source.FREE: free++; break;
                    default: m3u++;
                }
                int[] stats = CatalogHealth.sourceStatsFor(s);
                if (stats != null && stats.length >= 3) {
                    live += stats[0]; movies += stats[1]; series += stats[2];
                }
            }
            sb.append("sources total ").append(sources.size())
                    .append(" | enabled ").append(enabled)
                    .append(" | m3u ").append(m3u)
                    .append(" | xtream ").append(xt)
                    .append(" | stalker ").append(st)
                    .append(" | stremio ").append(sr)
                    .append(" | free ").append(free)
                    .append(" | disconnected ")
                    .append(CatalogHealth.disconnectedLabels().size())
                    .append(" | refreshing ").append(Catalog.get().isRefreshing())
                    .append('\n');
            int[] res = CatalogHealth.residentCounts();
            int[] stc = CatalogHealth.sourceStateCounts();
            sb.append("sourcesState connected ").append(stc[0])
                    .append(" | degraded ").append(stc[1])
                    .append(" | disconnected ").append(stc[2])
                    .append(" | expired ").append(stc[3])
                    .append(" | unknown ").append(stc[4]).append('\n');
            int[] hc = CatalogHealth.sourceHealthCounts();
            sb.append("sourceHealth healthy ").append(hc[0])
                    .append(" | degraded ").append(hc[1])
                    .append(" | dead ").append(hc[2])
                    .append(" | unknown ").append(hc[3])
                    .append(" | syncRoundsSession ")
                    .append(SbSync.sessionRounds())
                    .append(" | syncUnpushed ")
                    .append(SbSync.hasUnpushedChange())
                    .append('\n');
            long[] scan = CatalogPublish.dbScanStats();
            sb.append("catalogueScan rows ").append(scan[0])
                    .append(" | scanMs ").append(scan[1])
                    .append(" | kindIndexed ").append(scan[2] == 1)
                    .append(" | sourceMeta ").append(scan[3])
                    .append('\n');
            sb.append("catalogueDb rows ").append(CatalogPublish.dbRowCount())
                    .append(" | residentLive ").append(res[0])
                    .append(" | residentMovies ").append(res[1])
                    .append(" | residentSeries ").append(res[2])
                    .append(" | complete ")
                    .append(Catalog.get().isCatalogueComplete())
                    .append(" | sessionLive ").append(live)
                    .append(" | sessionMovies ").append(movies)
                    .append(" | sessionSeries ").append(series)
                    .append(" | lastUpdatedAgeMin ")
                    .append(ageMin(CatalogHealth.lastUpdatedAt())).append('\n');
            sb.append("imageCache bytes ").append(ImageLoader.cacheBytes())
                    .append(" | max ").append(ImageLoader.cacheMaxBytes())
                    .append('\n');
            long ok = 0, fail = 0, stalls = 0, ttffSum = 0, ttffN = 0;
            for (long[] h : StoreHealth.healthAll().values()) {
                if (h == null || h.length < 4) continue;
                ok += h[0]; fail += h[1]; stalls += h[2];
                if (h[3] > 0) { ttffSum += h[3]; ttffN++; }
            }
            sb.append("streamHealth played ").append(ok)
                    .append(" | failed ").append(fail)
                    .append(" | stalls ").append(stalls)
                    .append(" | ttffAvgMs ")
                    .append(ttffN == 0 ? -1 : ttffSum / ttffN).append('\n');
        } catch (Throwable t) {
            sb.append("sources check failed ")
                    .append(t.getClass().getSimpleName()).append('\n');
        }
        // Translation / subtitles / metadata providers (configured only)
        try {
            sb.append("subtitles openSubtitlesConfigured ")
                    .append(OpenSubsClient.configured())
                    .append(" | subdlConfigured ").append(SubDlClient.configured())
                    .append(" | subsProxyMode ").append(SubsProxyClient.mode())
                    .append(" | tmdbConfigured ").append(TmdbClient.configured())
                    .append(" | tmdbOwnKey ").append(TmdbClient.hasOwnKey())
                    .append('\n');
        } catch (Throwable ignored) { sb.append("subtitles unknown\n"); }
        // App state counts (no names / titles)
        try {
            sb.append("profiles ").append(StoreProfiles.profiles().size())
                    .append(" | history ").append(StoreHistory.historyList().size())
                    .append(" | telemetry ").append(TelemetryConsentPolicy.displayValue(
                            StoreSettings.hasSetting("telemetry"),
                            StoreSettings.settingInt("telemetry",
                                    TelemetryConsentPolicy.DECLINED)))
                    .append(" | telemetryLastAgeMin ")
                    .append(ageMin(Telemetry.lastSentMs())).append('\n');
        } catch (Throwable ignored) { sb.append("appState unknown\n"); }
        // Settings snapshot: indices only, exactly as stored
        String[] keys = {"quality", "screenmode", "resume", "nextep", "sleepdef",
                "healthbeh", "audiolang", "volnorm", "sublang", "subsize", "subbg",
                "catorder", "freecat", "radiohome", "hideadult", "epgauto",
                "autorefresh", "applang", "buffer", "abr", "subfont", "hidebad",
                "displaymode"};
        sb.append("settings");
        for (String k : keys)
            sb.append(' ').append(k).append('=')
                    .append(StoreSettings.settingInt(k, -1));
        sb.append('\n');
    }

    private static void groupedEvents(StringBuilder sb) {
        List<Event> all = Guard.events().snapshot();
        for (String area : DiagPolicy.AREAS) {
            List<String> lines = new ArrayList<>();
            for (Event e : all)
                if (area.equals(DiagPolicy.areaForTag(e.tag)))
                    lines.add(EventLog.line(e));
            sb.append("-- ").append(area).append(" (")
                    .append(lines.size()).append(") --\n");
            for (int i = Math.max(0, lines.size() - 12); i < lines.size(); i++)
                sb.append(lines.get(i)).append('\n');
        }
    }

    private static long ageMin(long atMs) {
        if (atMs <= 0) return -1;
        return Math.max(0, (System.currentTimeMillis() - atMs) / 60000L);
    }

    private static long dirSize(File f, int[] budget) {
        if (f == null || budget[0]++ > 2000) return 0;
        if (f.isFile()) return f.length();
        long s = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) s += dirSize(k, budget);
        return s;
    }

    private static String network(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            if (n == null) return "none";
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c == null) return "unknown";
            String t = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                    : c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet"
                    : c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                            ? "cellular" : "other";
            return t + " down~" + (c.getLinkDownstreamBandwidthKbps() / 1000)
                    + "Mbps (link estimate) validated "
                    + c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable t) {
            return "unknown";
        }
    }
}
