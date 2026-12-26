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
public final class CatalogPublish extends Catalog {
    CatalogPublish() {}

    static int safeDbCount() {
        try {
            CatalogDb d = db();
            return d == null ? 0 : d.count();
        } catch (Throwable t) {
            return 0;
        }
    }


    /** Drop records whose kind (live/movies/series) is disabled for their origin source.
     *  Display-time only: the DB keeps complete records, so re-enabling restores instantly. */
    static public List<Channel> filterKindBlocked(List<Channel> list) {
        if (list == null || list.isEmpty()) return list;
        Map<String, Source> byLabel = new HashMap<>();
        try {
            for (Source s : StoreSources.loadSources()) byLabel.put(CatalogSources.sourceLabel(s), s);
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        if (byLabel.isEmpty()) return list;
        List<Channel> kept = new ArrayList<>(list.size());
        for (Channel c : list) {
            Source src = byLabel.get(c.sourceName);
            if (src != null) {
                boolean isMov = BrowseActivity.inMode("movies", c);
                boolean isSer = !isMov && BrowseActivity.inMode("series", c);
                if (isMov && !src.showMovies) continue;
                if (isSer && !src.showSeries) continue;
                if (!isMov && !isSer && !src.showLive) continue;
            }
            kept.add(c);
        }
        return kept;
    }


    /** Re-publish representatives from the (complete) DB so filter toggles apply
     *  immediately in both directions, without re-downloading sources. */
    static public void republishFromDb() {
        io.execute(() -> {
            try {
                CatalogDb d = db();
                if (d == null || d.count() == 0) return;
                List<Channel> reps = d.loadRepresentatives(CatalogSources.residentCap());
                if (!reps.isEmpty()) {
                    healthSnapshot = StoreHealth.healthAll();
                    Guard.log(Level.INFO, "catalog", "republished from db: " + reps.size() + " representatives");
                    publishChannels(reps, "");
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "republish from db failed: " + CatalogSources.describe(t));
            }
        });
    }


    static int dbRowsFor(String label) {
        try {
            CatalogDb d = db();
            return d == null ? -1 : d.countBySource(label);
        } catch (Throwable t) { return -1; }
    }


    /** DB row total, -1 when unknown (never fake-empty). */
    static public int dbRowCount() {
        try {
            CatalogDb d = db();
            return d == null ? -1 : d.count();
        } catch (Throwable t) { return -1; }
    }


    /** One paged read of representatives by kind from SQLite;
     *  empty until the kind backfill completes (caller falls back
     *  to the resident list). */
    static public java.util.List<Channel> dbPageByKind(int kind, int limit) {
        try {
            CatalogDb d = db();
            if (d == null) return Collections.emptyList();
            return d.loadPageByKind(kind, 0, limit, null);
        } catch (Throwable t) {
            return Collections.emptyList();
        }
    }


    /** Catalogue DB scan/meta measurements for diagnostics. */
    static public long[] dbScanStats() {
        try {
            CatalogDb d = db();
            if (d == null) return new long[]{-1, -1, 0, -1};
            return new long[]{d.lastScanRows, d.lastScanMs,
                    d.lastScanKindIndexed ? 1 : 0, d.sourceMetaCount()};
        } catch (Throwable t) {
            return new long[]{-1, -1, 0, -1};
        }
    }


    /** Drop records from disconnected/expired sources when unavailable items are hidden
     *  (the default). When shown, adapters label them via disconnectedLabels(). */
    static public List<Channel> filterDisconnectedBlocked(List<Channel> list) {
        if (list == null || list.isEmpty() || !StoreSettings.hideUnavailable()) return list;
        Map<String, Boolean> bad = CatalogHealth.disconnectedLabels();
        if (bad.isEmpty()) return list;
        List<Channel> kept = new ArrayList<>(list.size());
        int liveKept = 0, liveHidden = 0;
        for (Channel c : list) {
            if (!bad.containsKey(c.sourceName)) {
                kept.add(c);
                if (c.kind() == Channel.KIND_LIVE) liveKept++;
            } else if (c.kind() == Channel.KIND_LIVE) liveHidden++;
        }
        if (liveKept < 20 && liveHidden > 0) return list;
        return kept;
    }


    static void publishChannels(List<Channel> list, String okMsg) {
        synchronized (Catalog.get()) {
            publishChannels(list, okMsg, true);
    
        }
    }


    static void publishChannels(List<Channel> list, String okMsg,
                                              boolean complete) {
        synchronized (Catalog.get()) {
            catalogueComplete = complete;
            // Display-time gates (DB always stores complete records), ONE pass:
            // per-source kind selection, disconnected sources, adult filter and
            // group counts together — three full scans of a 57k catalogue plus
            // repeated source-list parsing were measurable cold-open cost.
            Map<String, Source> byLabel = new HashMap<>();
            try {
                for (Source src : StoreSources.loadSources())
                    if (src.enabled) byLabel.put(CatalogSources.sourceLabel(src), src);
            } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
            // AUDIT P0-2: orphan gate (deleted/disabled/renamed sources).
            // Derived from byLabel (already enabled-only) to avoid a second
            // decrypt of the sources blob on the publish path.
            java.util.Set<String> enabledLabels = new HashSet<>(byLabel.keySet());
            if (StoreSettings.freeCatalogOn()) {
                enabledLabels.add(FreeCatalog.TV_LABEL);
                enabledLabels.add(FreeCatalog.NATURE_LABEL);
                enabledLabels.add(FreeCatalog.OUTDOOR_LABEL);
                enabledLabels.add(FreeCatalog.RADIO_LABEL);
            }
            boolean sourcesUnreadable = Store.sourcesUnreadable();
            Map<String, Boolean> disconnected = StoreSettings.hideUnavailable()
                    ? CatalogHealth.disconnectedLabels() : Collections.emptyMap();
            if (!disconnected.isEmpty()) {
                int liveKept = 0, liveHidden = 0;
                for (Channel c : list) {
                    if (c.kind() != Channel.KIND_LIVE) continue;
                    if (!CatalogDb.labelPublishable(c.sourceName, enabledLabels, sourcesUnreadable))
                        continue;
                    if (disconnected.containsKey(c.sourceName)) liveHidden++; else liveKept++;
                }
                // Never hide Live into near-emptiness (v1.60: 1 channel left):
                // disconnected channels stay visible until sources recover.
                if (liveKept < 20 && liveHidden > 0) disconnected = Collections.emptyMap();
            }
            boolean adultGate = StoreSettings.settingInt("hideadult", Distribution.adultFilterDefault()) == 1 || StorePins.isKidsProfile();
            java.util.Set<String> adultAllowed = adultGate
                    ? CatalogAlternatives.adultAllowedLabels() : Collections.emptySet();
            ArrayList<Channel> kept = new ArrayList<>(list.size());
            Map<String, Integer> counts = new HashMap<>();
            for (Channel c : list) {
                if (!CatalogDb.labelPublishable(c.sourceName, enabledLabels, sourcesUnreadable))
                    continue;
                Source src = byLabel.get(c.sourceName);
                if (src != null) {
                    boolean isMov = BrowseActivity.inMode("movies", c);
                    boolean isSer = !isMov && BrowseActivity.inMode("series", c);
                    if (isMov && !src.showMovies) continue;
                    if (isSer && !src.showSeries) continue;
                    if (!isMov && !isSer && !src.showLive) continue;
                }
                if (disconnected.containsKey(c.sourceName)) continue;
                if (adultGate && CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultGate)) continue;
                kept.add(c);
                if (!c.group.isEmpty()) {
                    Integer n = counts.get(c.group);
                    counts.put(c.group, n == null ? 1 : n + 1);
                }
            }
            list = kept;
            final Map<String, Integer> cnt = counts;
            ArrayList<String> g = new ArrayList<>(counts.keySet());
            Collections.sort(g, (a, b) -> {
                int d = cnt.get(b) - cnt.get(a);
                return d != 0 ? d : a.compareToIgnoreCase(b);
            });
            all = list;
            groups = g;
            generation++;
            if (list.isEmpty()) publish(State.ERROR, "empty");
            else {
                publish(State.READY, okMsg);
                if (CatalogEpg.epgMode() == 2 && appCtx != null && !epgBulkLoaded && !epgBulkLoading) {
                    // Defer bulk EPG well past first frame: content first, guide later.
                    final Context app = appCtx;
                    main.postDelayed(() -> CatalogEpg.startBulkEpg(app, null), 4000);
                }
            }
    
        }
    }


    static void publish(final State s, final String msg) {
        state = s;
        message = msg == null ? "" : msg;
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onCatalog(state, message, all.size());
        });
    }
}
