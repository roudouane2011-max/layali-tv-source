package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** In-memory channel catalogue. Playlist is cached on disk and parsed on a background thread. */
public final class CatalogHealth extends Catalog {
    CatalogHealth() {}

    static public void refreshHealthSnapshot() {
        healthSnapshot = StoreHealth.healthAll();
    }


    /** Measured StreamScore (0..100) for a stream URL; 50 when never measured. */
    static public double scoreForUrl(String url) {
        return scoreOf(healthSnapshot, url);
    }


    /** 0 healthy/unknown, 1 suspect, 2 dead — from measured playback outcomes only. */
    static public int healthStateFor(String url) {
        if (url == null) return 0;
        long[] h = healthSnapshot.get(url);
        if (h == null) return 0;
        return StreamScore.state((int) Math.min(Integer.MAX_VALUE, h[0]), (int) Math.min(Integer.MAX_VALUE, h[1]));
    }


    public static String sourceKey(Source s) {
        String id = s.type == Source.XTREAM || s.type == Source.STALKER ? s.host : s.url;
        return s.type + "|" + (id == null ? "" : id.trim()) + "|" + (s.user == null ? "" : s.user.trim());
    }


    /** {channels, movies, series} for a source from its last load, or null if not loaded yet. */
    static public int[] sourceStatsFor(Source s) {
        return s == null ? null : sourceStats.get(sourceKey(s));
    }

    /** Last successful network fetch for a source, from the recorded
     *  stamp only. The playlist cache mtime is NOT seeded in: it is
     *  uncorroborated (a shrunk/corrupt replacement, a copy or a touch
     *  all move it) and made a broken source look fresh, skipping the
     *  refresh that would have repaired it. Pre-stamp installs simply
     *  refresh once and record a real stamp. */
    static long lastSuccessMs(Source s) {
        try {
            StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
            if (ss != null) return ss.lastOk;
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return 0;
    }


    /** Last successful catalogue refresh time for the honest freshness line. */
    static public long lastUpdatedAt() {
        long at = StoreHealth.catalogUpdatedAt();
        if (at > 0) return at;
        for (Source s : CatalogSources.enabledSources()) at = Math.max(at, lastSuccessMs(s));
        return at;
    }


    /** Representative ranking score: measured health, minus a heavy penalty for marker
     *  URLs (stalker://stremio://) that need an extra resolve round-trip through their
     *  origin source (and may return no stream at all). A direct http(s) record ALWAYS
     *  outranks a marker here — markers only represent content with no direct URL.
     *  (Measured on-device: a demoted-but-working direct URL lost to an unknown marker
     *  under the old small penalty, then resolve failed with "no-stream".) */
    static double repScore(Map<String, long[]> health, Channel c) {
        double s = scoreOf(health, c.url);
        if (c.url != null && (c.url.startsWith("stalker://") || c.url.startsWith("stremio://"))) {
            s -= 60;
        }
        return s;
    }


    /** Origin source for a tagged record (by sourceName label), or null if unknown/deleted. */
    public static Source sourceByLabel(String label) {
        if (label == null || label.isEmpty()) return null;
        for (Source s : StoreSources.loadSources()) {
            if (label.equals(CatalogSources.sourceLabel(s))) return s;
        }
        return null;
    }


    static double scoreOf(Map<String, long[]> health, String url) {
        long[] h = health.get(url);
        if (h == null) return StreamScore.score(0, 0, 0, 0);
        return StreamScore.score((int) Math.min(Integer.MAX_VALUE, h[0]),
                (int) Math.min(Integer.MAX_VALUE, h[1]),
                (int) Math.min(Integer.MAX_VALUE, h[2]), h[3]);
    }


    /**
     * Source health classes {healthy,degraded,dead,unknown} for
     * diagnostics (v1.109): measured playback verdict per source
     * (same inputs as the stream-health screen) combined with the
     * catalogue connection state via PerfPolicy.classifySource.
     * Read-only and off the UI path; never blocks the interface.
     */
    static public int[] sourceHealthCounts() {
        int[] out = new int[4];
        try {
            Map<String, long[]> health = StoreHealth.healthAll();
            for (Source src : StoreSources.loadSources()) {
                if (!src.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(src));
                int st = ss == null ? 0 : ss.state;
                boolean dead = st == 2 || st == 3;
                long ok = 0, fail = 0, stalls = 0, ttffSum = 0, ttffN = 0;
                String label = CatalogSources.sourceLabel(src);
                // healthAll is keyed by stream URL; aggregate the
                // resident rows of this source only (bounded).
                for (Channel c : all) {
                    if (!label.equals(c.sourceName)) continue;
                    long[] h = health.get(c.url);
                    if (h == null || h.length < 4) continue;
                    ok += h[0]; fail += h[1]; stalls += h[2];
                    if (h[3] > 0) { ttffSum += h[3]; ttffN++; }
                }
                int[] stats = sourceStatsFor(src);
                int items = stats == null ? -1
                        : stats[0] + stats[1] + stats[2];
                HealthPolicy.Verdict v = HealthPolicy.verdict(dead,
                        ok, fail, stalls,
                        ttffN == 0 ? 0 : ttffSum / ttffN, items);
                out[PerfPolicy.classifySource(st, v)]++;
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }


    /** Resident counts {live,movies,series} from the published list. */
    static public int[] residentCounts() {
        int live = 0, movies = 0, series = 0;
        for (Channel c : all) {
            if (BrowseActivity.inMode("movies", c)) movies++;
            else if (BrowseActivity.inMode("series", c)) series++;
            else live++;
        }
        return new int[]{live, movies, series};
    }


    /** Source state counts {connected,degraded,disconnected,expired,unknown}. */
    static public int[] sourceStateCounts() {
        int[] out = new int[5];
        try {
            for (Source s : StoreSources.loadSources()) {
                if (!s.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
                int st = ss == null ? 0 : ss.state;
                if (st == 1 && ss != null && ss.fails >= 3) out[2]++;
                else if (st == 1) out[0]++;
                else if (st == TrustPolicy.SRC_DEGRADED) out[1]++;
                else if (st == 2) out[2]++;
                else if (st == 3) out[3]++;
                else out[4]++;
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }


    /** Labels of enabled sources proven disconnected/expired. */
    static public Map<String, Boolean> disconnectedLabels() {
        Map<String, Boolean> out = new HashMap<>();
        try {
            for (Source s : StoreSources.loadSources()) {
                if (!s.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
                if (ss != null && TrustPolicy.sourceHidesChannels(ss.state)) {
                    out.put(CatalogSources.sourceLabel(s), Boolean.TRUE);
                }
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }


    /** AUDIT P0-2: labels allowed to publish = enabled user sources plus
     *  the free catalogue when it is on. Deleted/disabled/renamed-source
     *  rows stay in the DB but never publish. */
    static java.util.Set<String> enabledSourceLabels() {
        java.util.Set<String> out = new HashSet<>();
        try {
            for (Source src : StoreSources.loadSources())
                if (src.enabled) out.add(CatalogSources.sourceLabel(src));
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        if (StoreSettings.freeCatalogOn()) {
            out.add(FreeCatalog.TV_LABEL);
            out.add(FreeCatalog.NATURE_LABEL);
            out.add(FreeCatalog.OUTDOOR_LABEL);
            out.add(FreeCatalog.RADIO_LABEL);
        }
        return out;
    }
}
