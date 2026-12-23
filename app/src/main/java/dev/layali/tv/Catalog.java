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
public final class Catalog {
    public enum State { EMPTY, LOADING, READY, ERROR }

    public interface Listener {
        void onCatalog(State state, String message, int count);
    }

    /** Visible manual-refresh progress (focused fix: never a silent freeze). */
    public interface ProgressListener {
        void onProgress(int done, int total, int ok, int failed, boolean running, boolean cancelled);
    }
    private final java.util.concurrent.CopyOnWriteArrayList<ProgressListener> progressListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile boolean refreshRunning;
    static final long PARSE_CAP_MS = 120_000L;
    volatile boolean trimRequested;
    /** Parses currently running; trim is consumed/reset only when the
     *  last one finishes, so one parse ending cannot un-cancel others. */
    private final java.util.concurrent.atomic.AtomicInteger activeParses =
            new java.util.concurrent.atomic.AtomicInteger(0);
    public void onMemoryTrim() { trimRequested = true; }
    private volatile boolean cancelRequested;
    public void setProgressListener(ProgressListener l) {
        if (l != null && !progressListeners.contains(l)) progressListeners.add(l);
    }
    public void removeProgressListener(ProgressListener l) { progressListeners.remove(l); }
    public boolean isRefreshing() { return refreshRunning; }
    public void cancelRefresh() { cancelRequested = true; }
    private void postProgress(int done,int total,int ok,int failed,boolean running,boolean cancelled){
        for (ProgressListener l : progressListeners)
            main.post(() -> l.onProgress(done,total,ok,failed,running,cancelled));
    }

    private static final long MAX_BYTES = 200L * 1024 * 1024;
    private static final Catalog I = new Catalog();

    public static Catalog get() { return I; }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Guide per-visible-channel EPG fetches run 4-wide, not behind bulk IO. */
    private final ExecutorService epgIo = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile State state = State.EMPTY;
    private volatile String message = "";
    private volatile List<Channel> all = Collections.emptyList();
    private volatile boolean catalogueComplete;
    public boolean isCatalogueComplete() { return catalogueComplete; }
    /** Monotonic catalogue generation: bumped on every publish so
     *  browse screens can skip identical filter passes (v1.109). */
    private volatile long generation;
    public long generation() { return generation; }
    private volatile List<String> groups = Collections.emptyList();
    private volatile List<Channel> playlist = Collections.emptyList();
    /** Unified-key -> alternative records (one per originating source record), best first. */
    private volatile Map<String, List<Channel>> alternatives = Collections.emptyMap();
    private volatile CatalogDb db;

    private CatalogDb db() {
        if (db == null && appCtx != null) db = new CatalogDb(appCtx);
        return db;
    }
    /** Per-source content counts from its last successful load: key -> {channels, movies, series}. */
    private volatile Map<String, int[]> sourceStats = Collections.emptyMap();
    /** Snapshot of measured per-endpoint health for grey-out decisions (loaded off the bind path). */
    private volatile Map<String, long[]> healthSnapshot = Collections.emptyMap();

    public void refreshHealthSnapshot() {
        healthSnapshot = StoreHealth.healthAll();
    }

    /** While a video is playing, background catalogue work pauses: parsing/publishing
     *  hundreds of thousands of records competes for CPU/IO/heap and causes playback lag. */
    private volatile boolean playbackActive;

    public void setPlaybackActive(boolean active) {
        playbackActive = active;
        if (!active) Guard.log(Level.INFO, "catalog", "background load resumed");
    }

    private void awaitPlaybackIdle() {
        if (!playbackActive) return;
        while (playbackActive) {
            try { Thread.sleep(1000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    /** Measured StreamScore (0..100) for a stream URL; 50 when never measured. */
    public double scoreForUrl(String url) {
        return scoreOf(healthSnapshot, url);
    }

    /** 0 healthy/unknown, 1 suspect, 2 dead — from measured playback outcomes only. */
    public int healthStateFor(String url) {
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
    public int[] sourceStatsFor(Source s) {
        return s == null ? null : sourceStats.get(sourceKey(s));
    }
    /** Last successful network fetch for a source, from the recorded
     *  stamp only. The playlist cache mtime is NOT seeded in: it is
     *  uncorroborated (a shrunk/corrupt replacement, a copy or a touch
     *  all move it) and made a broken source look fresh, skipping the
     *  refresh that would have repaired it. Pre-stamp installs simply
     *  refresh once and record a real stamp. */
    private long lastSuccessMs(Source s) {
        try {
            StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
            if (ss != null) return ss.lastOk;
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return 0;
    }

    /** Last successful catalogue refresh time for the honest freshness line. */
    public long lastUpdatedAt() {
        long at = StoreHealth.catalogUpdatedAt();
        if (at > 0) return at;
        for (Source s : enabledSources()) at = Math.max(at, lastSuccessMs(s));
        return at;
    }

    private volatile Listener listener;

    // ---- EPG state ----
    private volatile Context appCtx;
    private volatile Map<String, List<EpgProgramme>> epgBulk = Collections.emptyMap();
    private final Map<String, List<EpgProgramme>> epgLazy = new HashMap<>();
    private final Map<String, Long> epgFetchedAt = new HashMap<>();
    private final Set<String> epgInFlight = new HashSet<>();
    private volatile boolean epgBulkLoading, epgBulkLoaded;
    /** Last bulk-EPG failure; loaded stays false on failure, retries are
     *  backed off so a Guide/Player rebind cannot loop the download. */
    private volatile long epgBulkFailAt;
    private volatile boolean epgBroken;
    private final List<Runnable> epgBulkCallbacks = new ArrayList<>();
    private volatile int epgModeCache = -1; // 0 none, 1 xtream per-channel, 2 bulk XMLTV

    private Catalog() {}

    public State state() { return state; }
    public List<Channel> all() { return all; }

    /** Memory-pressure trim (v1.98): halve the resident representatives;
     *  the DB still holds everything and the next publish re-reads. */
    public void trimResident() {
        List<Channel> cur = all;
        if (cur.size() > 20_000) {
            all = new ArrayList<>(cur.subList(0, cur.size() / 2));
            Guard.log(Level.WARN, "catalog", "trimResident " + cur.size()
                    + " -> " + all.size() + " (~"
                    + TrustPolicy.residentEstMb(all.size()) + "MB est)");
        }
    }
    public List<String> groups() { return groups; }
    public List<Channel> playlist() { return playlist; }
    public void setPlaylist(List<Channel> l) { playlist = l; }

    /** Main thread only. Delivers the current state immediately. */
    public void setListener(Listener l) {
        listener = l;
        if (l != null) l.onCatalog(state, message, all.size());
    }

    /** AUDIT P0-8 owner guard: clear only if {@code l} is still the
     *  registered listener, so a stopping screen cannot detach the
     *  screen that replaced it. Callers must use clearListener(this)
     *  instead of setListener(null). */
    public void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    private static File cacheFile(Context c) { return new File(c.getFilesDir(), "playlist.m3u"); }

    public void ensureLoaded(Context ctx) {
        if (state != State.EMPTY) return;
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) return;
        publish(State.LOADING, "");
        io.execute(() -> {
            // Instant start from the ready on-disk snapshot. Inside the 6h
            // freshness window that is ALL that happens: zero network, zero
            // playlist parse, zero merge, zero DB rewrite (fast-load policy).
            boolean hasSnapshot = false;
            try {
                CatalogDb d = db();
                if (d != null && d.count() > 0) {
                    // Representatives only: one record per unified key, capped. Loading every
                    // raw record (685k on the test device) OOMs a 384MB heap at startup.
                    // Paged representatives with an early partial publish:
                    // home content appears from the first pages while the
                    // rest of the catalogue loads in the background.
                    healthSnapshot = StoreHealth.healthAll();
                    List<Channel> reps = d.loadRepresentatives(residentCap(),
                            partial -> publishChannels(partial, "", false));
                    if (!reps.isEmpty()) {
                        hasSnapshot = true;
                        healthSnapshot = StoreHealth.healthAll();
                        alternatives = Collections.emptyMap(); // lazy via alternativesFor() DB fallback
                        Guard.log(Level.INFO, "catalog", "from db: " + reps.size() + " representatives (~" + TrustPolicy.residentEstMb(reps.size()) + "MB est, cap " + residentCap() + ", scanRows " + d.lastScanRows + ", scanMs " + d.lastScanMs + ", kindIndexed " + d.lastScanKindIndexed + ")");
                        publishChannels(reps, "");
                        // v1.109: classify legacy rows in the
                        // background (resumable batches) so the next
                        // cold open can page by kind through the
                        // index. Never blocks first content.
                        io.execute(() -> {
                            int n = d.backfillKind(200);
                            if (n > 0) Guard.log(Level.INFO, "catalog",
                                    "kind backfill classified " + n + " rows");
                        });
                    }
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "catalog db read failed: " + describe(t));
            }
            long now = System.currentTimeMillis();
            long[] lastOk = new long[enabled.size()];
            for (int i = 0; i < enabled.size(); i++) lastOk[i] = lastSuccessMs(enabled.get(i));
            List<Integer> plan = FreshnessPolicy.refreshPlan(lastOk, now, false, hasSnapshot,
                    SettingsPolicy.refreshWindowMs(StoreSettings.settingInt("autorefresh", 0)));
            if (plan.isEmpty()) {
                Guard.log(Level.INFO, "catalog", "freshness window: cold open served from snapshot, zero network/parse/merge");
                if (state != State.READY) publish(State.READY, "");
                return;
            }
            List<Source> stale = new ArrayList<>();
            java.util.Set<String> keepLabels = new HashSet<>();
            for (int i = 0; i < enabled.size(); i++) {
                if (plan.contains(i)) stale.add(enabled.get(i));
                else keepLabels.add(sourceLabel(enabled.get(i)));
            }
            loadAllEnabled(stale, false, keepLabels);
        });
    }

    private final java.util.Set<String> attemptedThisSession =
            Collections.synchronizedSet(new HashSet<>());

    /**
     * Non-forced refresh after a sync merge: only stale sources touch the
     * network (freshness window respected). Sync callbacks used refresh()
     * (manual force) and re-downloaded every 60MB playlist each launch.
     */
    public void refreshStale(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        if (state == State.EMPTY) { ensureLoaded(app); return; }
        if (refreshRunning) return;
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) return;
        io.execute(() -> {
            long now = System.currentTimeMillis();
            long[] lastOk = new long[enabled.size()];
            for (int i = 0; i < enabled.size(); i++) lastOk[i] = lastSuccessMs(enabled.get(i));
            boolean hasSnapshot = !all.isEmpty() || safeDbCount() > 0;
            List<Integer> plan = FreshnessPolicy.refreshPlan(lastOk, now, false, hasSnapshot,
                    SettingsPolicy.refreshWindowMs(StoreSettings.settingInt("autorefresh", 0)));
            if (plan.isEmpty()) {
                Guard.log(Level.INFO, "catalog", "sync refresh: all sources fresh, zero network");
                return;
            }
            List<Source> stale = new ArrayList<>();
            java.util.Set<String> keep = new HashSet<>();
            for (int i = 0; i < enabled.size(); i++) {
                if (plan.contains(i)) stale.add(enabled.get(i));
                else keep.add(sourceLabel(enabled.get(i)));
            }
            loadAllEnabled(stale, false, keep);
        });
    }

    public void refresh(final Context ctx, final String url) {
        if (refreshRunning) return; // one refresh at a time, never stacked pools
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        invalidateEpg();
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) {
            publish(State.EMPTY, "");
            return;
        }
        publish(State.LOADING, "");
        io.execute(() -> loadAllEnabled(enabled, true, Collections.<String>emptySet()));
    }

    static List<Source> enabledSources() {
        List<Source> out = new ArrayList<>();
        for (Source s : StoreSources.loadSources()) if (s.enabled) out.add(s);
        if (StoreSettings.freeCatalogOn()) {
            out.add(freeSource(FreeCatalog.TV_LABEL, FreeCatalog.TV_URL));
            out.add(freeSource(FreeCatalog.NATURE_LABEL, FreeCatalog.NATURE_URL));
            out.add(freeSource(FreeCatalog.OUTDOOR_LABEL, FreeCatalog.OUTDOOR_URL));
            out.add(freeSource(FreeCatalog.RADIO_LABEL, FreeCatalog.RADIO_MIRRORS[0]));
        }
        return out;
    }

    private static Source freeSource(String name, String url) {
        Source s = new Source();
        s.type = Source.FREE;
        s.name = name;
        s.url = url;
        s.showMovies = false;
        s.showSeries = false;
        return s;
    }

    /**
     * Toggle the built-in free catalogue (point 3). Turning it off deletes
     * its DB rows so representatives stop showing it immediately; turning
     * it on refreshes (freshness/ETag rules still apply to the download).
     */
    public void setFreeCatalog(Context ctx, boolean on) {
        StoreSettings.setFreeCatalogOn(on);
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        if (on) {
            refresh(app, "");
            return;
        }
        io.execute(() -> {
            try {
                CatalogDb d = db();
                if (d != null) {
                    d.deleteSource(FreeCatalog.TV_LABEL);
                    d.deleteSource(FreeCatalog.NATURE_LABEL);
                    d.deleteSource(FreeCatalog.OUTDOOR_LABEL);
                    d.deleteSource(FreeCatalog.RADIO_LABEL);
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "free catalogue purge failed: " + describe(t));
            }
            if (enabledSources().isEmpty()) {
                all = Collections.emptyList();
                publish(State.EMPTY, "");
            } else {
                reloadRepresentativesAndPublish();
            }
        });
    }

    /** Radio Browser fetch across mirrors; parsed by FreeCatalog (pure). */
    private List<Channel> loadFreeRadio() throws Exception {
        Exception last = null;
        for (String mirror : FreeCatalog.RADIO_MIRRORS) {
            try {
                File tmp = new File(appCtx.getFilesDir(), "radio.tmp");
                download(mirror + FreeCatalog.RADIO_PATH, tmp);
                String json = IoUtil.readString(tmp);
                tmp.delete();
                List<Channel> list = FreeCatalog.parseRadio(json);
                if (!list.isEmpty()) return list;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new java.io.IOException("radio empty");
    }

    /** Internal source tag used to link channels back to their origin. Never shown as-is. */
    /** Label of the active source (channel.sourceName match), "" when none. */
    public String activeSourceLabel() {
        Source s = StoreSources.loadSource();
        return s == null ? "" : sourceLabel(s);
    }

    private static String sourceLabel(Source s) {
        if (s.name != null && !s.name.trim().isEmpty()) return s.name.trim();
        if (s.type == Source.XTREAM || s.type == Source.STALKER) return s.host == null ? "" : s.host.trim();
        return s.url == null ? "" : s.url.trim();
    }

    /** Brand names stay Latin in both locales. */
    private static String typeLabel(int type) {
        switch (type) {
            case Source.XTREAM: return "Xtream";
            case Source.STALKER: return "Stalker";
            case Source.STREMIO: return "Stremio";
            case Source.FREE: return "Free";
            default: return "M3U";
        }
    }

    /** True when a text carries a URL or credential fragment that must never reach the UI. */
    private static boolean looksSensitive(String v) {
        if (v == null) return false;
        String l = v.trim().toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://")
                || l.contains("://") || l.contains("username=") || l.contains("password=")
                || l.contains("token=") || l.contains("&user=");
    }

    /** Host[:port] of an endpoint with userinfo, path and query stripped. */
    private static String hostOf(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty()) return "";
        try {
            java.net.URI u = new java.net.URI(v.contains("://") ? v : "http://" + v);
            String h = u.getHost();
            if (h == null || h.isEmpty()) return "";
            int port = u.getPort();
            return port > 0 && port != 80 && port != 443 ? h + ":" + port : h;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Display-safe label for a saved source: never a URL, username, password or token. */
    public static String safeSourceLabel(Source s) {
        if (s == null) return "";
        String name = s.name == null ? "" : s.name.trim();
        if (!name.isEmpty() && !looksSensitive(name)) return name;
        String endpoint = s.type == Source.XTREAM || s.type == Source.STALKER ? s.host : s.url;
        String host = hostOf(endpoint);
        String type = typeLabel(s.type);
        return host.isEmpty() ? type : type + " \u00B7 " + host;
    }

    /** Sanitise a stored channel tag before showing it (hero subtitle, details, logs). */
    public static String displayLabel(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty() || !looksSensitive(v)) return v;
        String host = hostOf(v);
        return host.isEmpty() ? typeLabel(Source.M3U) : host;
    }

    private File playlistCacheFor(Source s) {
        String h = Integer.toHexString(s.playlistUrl().hashCode());
        return new File(appCtx.getFilesDir(), "pl_" + h + ".m3u");
    }

    /**
     * Lazy incremental load (heaviness fix 2026-12-15): only the given
     * (stale or manually forced) sources touch the network. Each changed
     * source is deduped and persisted alone (CatalogDb.replaceSource);
     * fresh / 304 / dead sources keep their DB rows untouched — the whole
     * raw catalogue is never re-loaded or re-merged in memory. At the end,
     * representatives are re-read once (resident-capped) and published; if
     * nothing changed, the current snapshot simply stays and READY is
     * re-published. Known-dead sources are skipped at cold open inside
     * their backoff window (manual refresh retries everything).
     */
    private void loadAllEnabled(List<Source> sourcesIn, boolean forceDownload, java.util.Set<String> keepLabels) {
        final boolean hasSnapshot = !all.isEmpty()
                || (db() != null && safeDbCount() > 0);
        List<Source> sources = new ArrayList<>();
        List<Source> deferredDead = new ArrayList<>();
        for (Source s : sourcesIn) {
            if (!forceDownload && !attemptedThisSession.add(sourceKey(s))) {
                continue; // one non-manual attempt per source per session
            }
            if (!forceDownload && hasSnapshot) {
                StoreHealth.SourceStatus ss = null;
                try { ss = StoreHealth.sourceStatus(sourceKey(s)); } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
                if (ss != null && !LazyPolicy.attemptAtColdOpen(ss.state, ss.lastFail,
                        System.currentTimeMillis(), true)) {
                    deferredDead.add(s);
                    continue;
                }
            }
            sources.add(s);
        }
        if (!deferredDead.isEmpty()) {
            Guard.log(Level.INFO, "catalog", "cold open: skipped " + deferredDead.size()
                    + " known-dead source(s) inside backoff; health probe deferred");
            scheduleHealthProbe(deferredDead);
        }
        if (sources.isEmpty()) {
            if (!all.isEmpty() || hasSnapshot) publish(State.READY, "");
            else fail("source");
            return;
        }
        final boolean manual = forceDownload;
        if (manual) attemptedThisSession.clear();
        if (manual) { refreshRunning = true; cancelRequested = false;
            postProgress(0, sources.size(), 0, 0, true, false); }
        // Active source first, then smallest cached catalogue first.
        try {
            Source act = StoreSources.activeSourceOrNull();
            if (act != null && sources.size() > 1) {
                String ak = sourceKey(act);
                for (int i = 0; i < sources.size(); i++) {
                    if (ak.equals(sourceKey(sources.get(i)))) {
                        if (i > 0) sources.add(0, sources.remove(i));
                        break;
                    }
                }
            }
            if (sources.size() > 2) {
                List<Source> tail = new ArrayList<>(sources.subList(1, sources.size()));
                tail.sort((a, b) -> Long.compare(cacheSizeOf(a), cacheSizeOf(b)));
                for (int i = 1; i < sources.size(); i++) sources.set(i, tail.get(i - 1));
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        final long now = System.currentTimeMillis();
        final Map<String, int[]> stats = Collections.synchronizedMap(new HashMap<>(sourceStats));
        final java.util.concurrent.atomic.AtomicInteger ok = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final int perSourceCap = LazyPolicy.MAX_PER_SOURCE;
        ExecutorService pool = Executors.newFixedThreadPool(RefreshPolicy.poolSize(sources.size()));
        CompletionService<Source> completion = new ExecutorCompletionService<>(pool);
        for (final Source s : sources) {
            completion.submit(() -> {
                if (manual && cancelRequested) return s;
                awaitPlaybackIdle();
                if (manual && cancelRequested) return s;
                String key = sourceKey(s);
                String label = sourceLabel(s);
                long expMs = -1;
                boolean netValidated = false;
                Source eff = null;
                if (s.type == Source.XTREAM) eff = s;
                else if (s.type == Source.M3U) eff = s.derivedXtream();
                if (eff != null) {
                    try {
                        XtreamCatalog.UserInfoFull u = XtreamCatalog.userInfoFull(eff,
                                forceDownload ? 5000 : 3500, forceDownload ? 8000 : 5000);
                        expMs = u.expMs;
                        // v1.64: player_api rejection/expiry no longer cuts
                        // the playlist before trying it — panels that block
                        // player_api while get.php works were permanently
                        // "disconnected". Playlist result decides status.
                        if (u.auth == 0 || (expMs > 0 && expMs < now))
                            Guard.log(Level.WARN, "catalog", "player_api auth/expired - trying playlist anyway");
                        if (u.auth == 1) netValidated = true;
                    } catch (Exception e) {
                        if (!forceDownload && hasSnapshot) {
                            // Unreachable at cold open: do not stack a second
                            // long playlist timeout behind the failed probe.
                            // Snapshot rows stay; backoff starts now.
                            StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, describe(e));
                            Guard.log(Level.WARN, "catalog", "source degraded at open - skipped, snapshot kept");
                            return s;
                        }
                    }
                }
                try {
                    List<Channel> list;
                    if (s.type == Source.FREE && FreeCatalog.RADIO_LABEL.equals(s.name)) {
                        list = loadFreeRadio();
                    } else if (s.type == Source.FREE) {
                        list = loadPlaylistSource(s, forceDownload);
                        if (list == null) {
                            // 304/unchanged: same honest renewal path as M3U.
                            if (Boolean.TRUE.equals(playlistRenewedTl.get())
                                    && dbRowsFor(label) > 0) {
                                StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                                ok.incrementAndGet();
                            } else {
                                StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "refresh-failed");
                            }
                            return s;
                        }
                        if (Boolean.TRUE.equals(playlistFromNetworkTl.get())) netValidated = true;
                        list = (FreeCatalog.NATURE_LABEL.equals(s.name)
                                || FreeCatalog.OUTDOOR_LABEL.equals(s.name))
                                ? FreeCatalog.processNature(list)
                                : FreeCatalog.processTv(list);
                    } else if (s.type == Source.STALKER) {
                        list = StalkerClient.fetchChannels(s);
                    } else if (s.type == Source.STREMIO) {
                        list = StremioClient.fetchCatalogChannels(s);
                    } else if (s.type == Source.REMOVED_TYPE_3) {
                        Guard.log(Level.WARN, "catalog", "removed-type source skipped");
                        return s;
                    } else {
                        list = loadPlaylistSource(s, forceDownload);
                        if (list == null) {
                            // 304, or download failed with snapshot rows kept:
                            // zero parse, zero merge, zero DB rewrite.
                            if (Boolean.TRUE.equals(playlistRenewedTl.get())
                                    && dbRowsFor(label) > 0) {
                                netValidated = true;
                                StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                                StoreHealth.setCatalogUpdatedAt(now);
                                Guard.log(Level.INFO, "catalog", "304 not modified: stamp renewed, rows kept");
                            } else {
                                StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "refresh-failed");
                                Guard.log(Level.WARN, "catalog", "refresh failed: snapshot rows kept, no re-parse");
                                return s; // failed: not counted as ok (honest partial)
                            }
                            ok.incrementAndGet();
                            return s;
                        }
                        if (Boolean.TRUE.equals(playlistFromNetworkTl.get())) netValidated = true;
                    }
                    if (s.type == Source.STALKER || s.type == Source.STREMIO
                            || s.type == Source.FREE) netValidated = true;
                    if (list.isEmpty()) {
                        // Empty parse/fetch must never wipe snapshot rows nor
                        // claim connected (v1.61: Live collapsed to 1 channel).
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "empty-kept");
                        Guard.log(Level.WARN, "catalog", "empty list: snapshot rows kept, not connected");
                        return s;
                    }
                    // AUDIT P0-3: partial/truncated refresh (<30% of a
                    // >100-row snapshot) is rejected; snapshot kept, no
                    // validators/fingerprint committed for it.
                    int existingRows = dbRowsFor(label);
                    if (CatalogDb.shrinkRejected(existingRows, list.size())) {
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "shrink-kept");
                        Guard.log(Level.WARN, "catalog", "shrink guard: new=" + list.size()
                                + " existing=" + existingRows + " snapshot kept");
                        return s;
                    }
                    int movies = 0, series = 0;
                    for (Channel c : list) {
                        if (BrowseActivity.inMode("movies", c)) movies++;
                        else if (BrowseActivity.inMode("series", c)) series++;
                    }
                    int liveCount = Math.max(0, list.size() - movies - series);
                    stats.put(key, new int[]{liveCount, movies, series});
                    // Persist this source alone, streaming dedupe, no copies:
                    // tagged/byKey/rows copies OOMed the 192MB TV heap.
                    int persisted = persistSourceRows(label, list, perSourceCap);
                    list = null;
                    if (persisted <= 0) {
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "persist-failed");
                        Guard.log(Level.WARN, "catalog", "persist failed: source not counted connected");
                        return s;
                    }
                    // AUDIT P0-6: only now (parse + persist succeeded)
                    // may validators/fingerprint be saved.
                    commitPendingValidators(key);
                    changed.set(true);
                    if (netValidated) {
                        ok.incrementAndGet();
                        StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                    } else {
                        // Cached playlist served after network failure:
                        // rows are usable, source is degraded, freshness
                        // stamp must not advance (source truth).
                        StoreHealth.recordSourceStatus(key,
                                TrustPolicy.SRC_DEGRADED, 0, now, expMs,
                                "refresh-failed");
                        Guard.log(Level.WARN, "catalog",
                                "cached playlist served: source degraded");
                    }
                } catch (Throwable t) {
                    clearPendingValidators();
                    StoreHealth.recordSourceStatus(key, 2, 0, now, expMs, describe(t));
                    Guard.log(Level.WARN, "catalog", "source type=" + s.type + " failed: " + describe(t));
                }
                return s;
            });
        }
        int doneCount = 0;
        try {
            for (int i = 0; i < sources.size(); i++) {
                Future<Source> f = completion.take();
                f.get();
                doneCount++;
                if (manual) postProgress(doneCount, sources.size(), ok.get(),
                        Math.max(0, doneCount - ok.get()), true, cancelRequested);
                // Progressive publish, throttled (council P0): Live fills
                // during refresh (v1.61) but a full DB re-read + publish
                // scan after EVERY source (26x) was the Live-slow root.
                // First change publishes immediately, then at most every
                // 8s; the final publish below is unconditional.
                if (manual && changed.get() && doneCount < sources.size()) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastProgressivePublishMs >= 8000L) {
                        lastProgressivePublishMs = nowMs;
                        reloadRepresentativesAndPublish(false);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            pool.shutdownNow();
        }
        final boolean cancelled = manual && cancelRequested;
        if (manual) {
            refreshRunning = false;
            postProgress(doneCount, sources.size(), ok.get(),
                    Math.max(0, doneCount - ok.get()), false, cancelled);
            // AUDIT P0-7: cancel is consumed by this cycle; a stale flag
            // must not abort the next (possibly automatic) download.
            cancelRequested = false;
        }
        sourceStats = stats;
        if (ok.get() == 0 && !hasSnapshot) {
            fail("source");
            return;
        }
        if (manual && RefreshPolicy.stampUpdated(ok.get()))
            StoreHealth.setCatalogUpdatedAt(System.currentTimeMillis());
        if (!changed.get()) {
            Guard.log(Level.INFO, "catalog", "refresh cycle: no content change, snapshot kept as-is");
            publish(State.READY, "");
            return;
        }
        StoreHealth.setCatalogUpdatedAt(System.currentTimeMillis());
        reloadRepresentativesAndPublish();
    }

    private volatile long lastProgressivePublishMs;

    private int safeDbCount() {
        try {
            CatalogDb d = db();
            return d == null ? 0 : d.count();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Re-read resident-capped representatives once and publish. */
    private void reloadRepresentativesAndPublish() {
        reloadRepresentativesAndPublish(true);
    }

    private void reloadRepresentativesAndPublish(boolean complete) {
        try {
            CatalogDb d = db();
            if (d != null) {
                List<Channel> reps = d.loadRepresentatives(residentCap());
                if (!reps.isEmpty()) {
                    healthSnapshot = StoreHealth.healthAll();
                    alternatives = Collections.emptyMap();
                    Guard.log(Level.INFO, "catalog", "representatives resident: " + reps.size());
                    publishChannels(reps, "", complete);
                    return;
                }
            }
        } catch (Throwable t) {
            Guard.log(Level.WARN, "catalog", "representative reload failed: " + describe(t));
        }
        if (!all.isEmpty()) publish(State.READY, "");
        else fail("source");
    }

    /**
     * Dedupe one source's records (representative + up to 3 alternatives per
     * unified key, health-ranked) and persist only that source's rows.
     * Cross-source unification happens in the representatives query, so no
     * global in-memory merge is ever built.
     */
    private int persistSourceRows(String label, List<Channel> list, int cap) {
        try {
            CatalogDb d = db();
            if (d == null) return -1;
            int rows = d.replaceSourceStreaming(label, list, cap);
            Guard.log(Level.INFO, "catalog", "source persisted incrementally: " + rows + " rows");
            return rows;
        } catch (Throwable t) {
            Guard.log(Level.WARN, "catalog", "source persist failed: " + describe(t));
            return -1;
        }
    }

    private volatile boolean healthProbeScheduled;

    /**
     * Delayed background health probe for backoff-skipped dead sources:
     * sequential, short timeouts, user-info only — no playlist download,
     * no parse, no merge. A revived source is marked connected so the next
     * open refreshes it; a still-dead one renews its backoff stamp.
     */
    private void scheduleHealthProbe(final List<Source> dead) {
        if (healthProbeScheduled || dead.isEmpty()) return;
        healthProbeScheduled = true;
        main.postDelayed(() -> io.execute(() -> {
            try {
                for (Source s : dead) {
                    if (playbackActive) break;
                    Source eff = s.type == Source.XTREAM ? s
                            : s.type == Source.M3U ? s.derivedXtream() : null;
                    if (eff == null) continue;
                    String key = sourceKey(s);
                    long now = System.currentTimeMillis();
                    try {
                        XtreamCatalog.UserInfoFull u = XtreamCatalog.userInfoFull(eff, 3000, 4000);
                        if (u.auth == 1 && (u.expMs <= 0 || u.expMs >= now)) {
                            StoreHealth.recordSourceStatus(key, 1, 0, 0, u.expMs, "");
                            Guard.log(Level.INFO, "catalog", "health probe: source revived, refresh next open");
                        } else if (u.expMs > 0 && u.expMs < now) {
                            StoreHealth.recordSourceStatus(key, 3, 0, now, u.expMs, "expired");
                        } else {
                            StoreHealth.recordSourceStatus(key,
                                    TrustPolicy.SRC_DEGRADED, 0, 0, u.expMs, "auth");
                        }
                    } catch (Throwable t) {
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, 0, 0, describe(t));
                    }
                }
            } finally {
                healthProbeScheduled = false;
            }
        }), 90_000L);
    }

    private long cacheSizeOf(Source s) {
        try {
            File f = playlistCacheFor(s);
            return f != null && f.exists() ? f.length() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private final ThreadLocal<Boolean> playlistFromNetworkTl = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** True when loadPlaylistSource returned null because of a 304 renewal. */
    private final ThreadLocal<Boolean> playlistRenewedTl = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** AUDIT P0-6: validators/fingerprint of the just-downloaded playlist,
     *  recorded only after the caller parses AND persists it. */
    private final ThreadLocal<String[]> pendingValidatorsTl = new ThreadLocal<>();
    private final ThreadLocal<String> pendingFingerprintTl = new ThreadLocal<>();

    private void clearPendingValidators() {
        pendingValidatorsTl.remove();
        pendingFingerprintTl.remove();
    }

    /** fingerprint recorded only after successful parse+persist (AUDIT P0-6). */
    private void commitPendingValidators(String key) {
        String[] v = pendingValidatorsTl.get();
        if (v != null) {
            try { StoreHealth.recordSourceValidators(key, v[0], v[1]); }
            catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        }
        String fp = pendingFingerprintTl.get();
        if (fp != null) {
            try { StoreHealth.recordSourceFingerprint(key, fp); }
            catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        }
        clearPendingValidators();
    }

    /**
     * Returns the parsed playlist, or null when a conditional refresh answers
     * 304 Not Modified (caller keeps snapshot rows, renews the stamp).
     * Called only for stale/manual sources — fresh sources never reach here.
     *
     * AUDIT P0-4: a 304 / fingerprint match may renew ONLY when this source
     * actually has DB rows. With rows=0 the validators are not even sent,
     * the unchanged shortcut is disabled, and the playlist is downloaded
     * and parsed (or the on-disk cache re-parsed) instead of renewed.
     * AUDIT P0-6: validators/fingerprint stay pending until the caller
     * has parsed AND persisted (commitPendingValidators).
     */
    private List<Channel> loadPlaylistSource(Source s, boolean forceDownload) throws Exception {
        playlistFromNetworkTl.set(Boolean.FALSE);
        playlistRenewedTl.set(Boolean.FALSE);
        clearPendingValidators();
        File dst = playlistCacheFor(s);
        if (!dst.exists()) {
            File legacy = cacheFile(appCtx);
            if (legacy.exists()) {
                try { legacy.renameTo(dst); } catch (Exception ignored) { Guard.ignored("catalog", ignored); }
            }
        }
        String key = sourceKey(s);
        String label = sourceLabel(s);
        int dbRows = dbRowsFor(label);
        boolean canRenew = dst.exists() && dbRows > 0;
        String[] validators = canRenew ? StoreHealth.sourceValidators(key) : new String[]{"", ""};
        // Per-source tmp: parallel sources shared one playlist.tmp and
        // corrupted each other's downloads (re-parse/re-persist cycles).
        File tmp = new File(appCtx.getFilesDir(),
                "playlist_" + Integer.toHexString(key.hashCode()) + ".tmp");
        try {
            long t0 = System.nanoTime();
            int code = downloadConditional(s.playlistUrl(), tmp,
                    validators[0], validators[1], forceDownload);
            if (FreshnessPolicy.conditionalResult(code) == FreshnessPolicy.Conditional.RENEW_ONLY) {
                tmp.delete();
                clearPendingValidators();
                if (canRenew) {
                    playlistRenewedTl.set(Boolean.TRUE);
                    return null;
                }
                // 304 with no DB rows (validators were not sent, so this
                // is a misbehaving panel): force a reparse of the cache
                // instead of renewing an empty catalogue.
                if (dst.exists()) {
                    Guard.log(Level.WARN, "catalog", "304 with zero DB rows: re-parsing cache");
                    return readPlaylist(dst);
                }
                throw new IOException("304-no-rows");
            }
            long tmpCrc = crcOf(tmp);
            String fp = tmp.length() + ":" + tmpCrc;
            if (canRenew && (fp.equals(StoreHealth.sourceFingerprint(key))
                    || RefreshPolicy.unchanged(dst.length(), crcOf(dst),
                    tmp.length(), tmpCrc))) {
                // Panel sent byte-identical playlist (no ETag support):
                // zero parse, zero merge, zero DB rewrite.
                tmp.delete();
                clearPendingValidators();
                playlistRenewedTl.set(Boolean.TRUE);
                Guard.log(Level.INFO, "catalog", "playlist unchanged by CRC: parse skipped");
                return null;
            }
            playlistFromNetworkTl.set(Boolean.TRUE);
            Guard.log(Level.INFO, "catalog", "downloaded " + (tmp.length() / 1024) + " KB in "
                    + ((System.nanoTime() - t0) / 1_000_000L) + " ms");
            // Parse the download BEFORE replacing the good cache, so a
            // parse failure never destroys the last usable playlist.
            java.util.List<Channel> parsed = readPlaylist(tmp);
            // Empty/shrunk parse is rejected BEFORE it may replace dst:
            // the caller's snapshot guard kept the DB rows, but dst had
            // already been overwritten with the broken playlist, so the
            // next cache re-parse served the shrink. The parsed list is
            // still returned so the caller records empty/shrink-kept.
            if (parsed.isEmpty() || CatalogDb.shrinkRejected(dbRows, parsed.size())) {
                tmp.delete();
                clearPendingValidators();
                Guard.log(Level.WARN, "catalog", "playlist replace rejected: new="
                        + parsed.size() + " existing=" + dbRows + " cache kept");
                return parsed;
            }
            if (!renameOver(tmp, dst)) {
                tmp.delete();
                Guard.log(Level.WARN, "catalog", "playlist cache replace failed; parsed list kept");
            }
            // Pending only: committed by the caller after persist.
            pendingFingerprintTl.set(fp);
            return parsed;
        } catch (Throwable t) {
            tmp.delete();
            clearPendingValidators();
            // Network/parse failure: when this source already has snapshot
            // rows in the DB, keep them and skip the cached-playlist
            // re-parse entirely (that parse was a major cold-open cost).
            // Parse the cache only when the DB has nothing for this source.
            if (dst.exists()) {
                if (dbRowsFor(label) > 0) {
                    Guard.log(Level.WARN, "catalog", "refresh failed, snapshot rows kept: " + describe(t));
                    return null;
                }
                Guard.log(Level.WARN, "catalog", "refresh failed, serving cached playlist: " + describe(t));
                return readPlaylist(dst);
            }
            throw t instanceof Exception ? (Exception) t : new IOException(t);
        }
    }

    /** Conditional GET: sends stored ETag/Last-Modified, stashes new
     *  validators as pending on a complete 200 (AUDIT P0-6: recorded only
     *  after parse+persist), returns the final HTTP code (304 = unchanged). */
    private int downloadConditional(String url, File dst, String etag, String lastMod,
                                    boolean manual) throws IOException {
        long deadline = System.currentTimeMillis() + (manual ? 180_000L : 90_000L);
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            // Cold-open refresh uses short timeouts so a dead panel cannot
            // stack tens of seconds behind the snapshot; manual refresh
            // (user waiting on purpose) keeps the generous limits.
            c.setConnectTimeout(manual ? 12000 : 6000);
            c.setReadTimeout(manual ? 20000 : 10000);
            c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
            if (etag != null && !etag.isEmpty()) c.setRequestProperty("If-None-Match", etag);
            if (lastMod != null && !lastMod.isEmpty()) c.setRequestProperty("If-Modified-Since", lastMod);
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && code != 304) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new IOException("redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code == 304) return 304;
                if (code != 200) throw new IOException("HTTP " + code);
                String newEtag = c.getHeaderField("ETag");
                String newLastMod = c.getHeaderField("Last-Modified");
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    long total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelRequested) throw new IOException("cancelled");
                        if (System.currentTimeMillis() > deadline)
                            throw new IOException("timeout");
                        out.write(buf, 0, n);
                        total += n;
                        if (total > MAX_BYTES) throw new IOException("size");
                    }
                }
                // Body fully received: validators become pending, not saved.
                pendingValidatorsTl.set(new String[]{
                        newEtag == null ? "" : newEtag,
                        newLastMod == null ? "" : newLastMod});
                return 200;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("redirects");
    }

    private static long crcOf(File f) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) != -1) crc.update(buf, 0, n);
        } catch (Throwable t) { return -1; }
        return crc.getValue();
    }

    /** Rename tmp over dst (atomic where the FS allows — the old
     *  delete-then-rename left a window with NO cache file at all);
     *  delete-then-rename only as fallback when rename-over is refused. */
    private static boolean renameOver(File tmp, File dst) {
        if (tmp.renameTo(dst)) return true;
        if (dst.exists() && !dst.delete()) return false;
        return tmp.renameTo(dst);
    }

    private List<Channel> readPlaylist(File f) throws Exception {
        activeParses.incrementAndGet();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 65536)) {
            long t0 = System.nanoTime();
            List<Channel> list = M3uParser.parse(r, LazyPolicy.MAX_PER_SOURCE,
                    System.currentTimeMillis() + PARSE_CAP_MS, () -> trimRequested);
            Guard.log(Level.INFO, "catalog", "parsed " + list.size() + " channels in "
                    + ((System.nanoTime() - t0) / 1_000_000L) + " ms");
            return list;
        } finally {
            // AUDIT P0-7: trim is consumed by the parse(s) it cancelled;
            // reset once the last running parse completes so the next
            // refresh is not born cancelled.
            if (activeParses.decrementAndGet() <= 0) trimRequested = false;
        }
    }

    private void fail(String msg) {
        Guard.log(Level.ERROR, "catalog", "load failed: " + msg);
        if (!all.isEmpty()) publish(State.READY, msg);   // keep showing the old list
        else publish(State.ERROR, msg);
    }

    private static String describe(Throwable t) {
        if (t instanceof OutOfMemoryError) return "memory";
        if (t instanceof java.net.UnknownHostException) return "host";
        if (t instanceof java.net.SocketTimeoutException) return "timeout";
        String m = t.getMessage();
        if (m != null && m.startsWith("HTTP ")) return m;
        return t.getClass().getSimpleName();   // never include the URL (may hold credentials)
    }

    private void download(String url, File dst) throws IOException {
        download(url, dst, 0L);
    }

    /** deadlineMs > 0 caps total transfer time (bulk EPG: a trickling panel
     *  must not keep the guide on "Loading guide data…" for minutes). */
    private void download(String url, File dst, long deadlineMs) throws IOException {
        long started = System.currentTimeMillis();
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new IOException("redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    long total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        total += n;
                        if (total > MAX_BYTES) throw new IOException("size");
                        if (deadlineMs > 0 && System.currentTimeMillis() - started > deadlineMs) {
                            throw new IOException("epg-deadline");
                        }
                    }
                }
                return;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("redirects");
    }

    private int residentCap() {
        long ramMb = 0;
        boolean low = false;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi =
                    new android.app.ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); ramMb = mi.totalMem / (1024 * 1024); }
            low = appCtx != null && UiAdaptive.isLowEnd(appCtx);
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return TrustPolicy.residentBudget(low, ramMb,
                StoreSettings.settingInt("residentrollback", 0) == 1);
    }

    /** Representative ranking score: measured health, minus a heavy penalty for marker
     *  URLs (stalker://stremio://) that need an extra resolve round-trip through their
     *  origin source (and may return no stream at all). A direct http(s) record ALWAYS
     *  outranks a marker here — markers only represent content with no direct URL.
     *  (Measured on-device: a demoted-but-working direct URL lost to an unknown marker
     *  under the old small penalty, then resolve failed with "no-stream".) */
    private static double repScore(Map<String, long[]> health, Channel c) {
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
            if (label.equals(sourceLabel(s))) return s;
        }
        return null;
    }

    private static double scoreOf(Map<String, long[]> health, String url) {
        long[] h = health.get(url);
        if (h == null) return StreamScore.score(0, 0, 0, 0);
        return StreamScore.score((int) Math.min(Integer.MAX_VALUE, h[0]),
                (int) Math.min(Integer.MAX_VALUE, h[1]),
                (int) Math.min(Integer.MAX_VALUE, h[2]), h[3]);
    }

    /** Alternatives for a unified/representative channel (best first), empty when unique.
     *  Falls back to a small indexed DB query when the key is not in the in-memory map. */
    public List<Channel> alternativesFor(Channel c) {
        if (c == null) return Collections.emptyList();
        String k = unifiedKey(c);
        List<Channel> l = alternatives.get(k);
        if (l != null) return l;
        CatalogDb d = db();
        if (d != null) {
            try {
                List<Channel> rows = d.loadByKey(k);
                // AUDIT P0-2: alternatives from deleted/disabled/renamed
                // sources must not be offered for playback either.
                java.util.Set<String> enabledLabels = enabledSourceLabels();
                boolean unreadable = Store.sourcesUnreadable();
                rows.removeIf(r -> !CatalogDb.labelPublishable(
                        r.sourceName, enabledLabels, unreadable));
                if (rows.size() > 1) {
                    Map<String, long[]> health = healthSnapshot;
                    rows.sort((a, b) -> Double.compare(repScore(health, b), repScore(health, a)));
                    return Collections.unmodifiableList(rows.size() > 4 ? rows.subList(0, 4) : rows);
                }
            } catch (Throwable ignored) {
                // DB unavailable: unique as far as we know
            }
        }
        return Collections.emptyList();
    }

    static String unifiedKey(Channel c) {
        String n = normalizeName(c.name);
        // Compact (spacing-insensitive): "2 TV" and "2TV" are the same channel
        // across providers — measured split entries otherwise leave a broken
        // marker record as the representative of its own duplicate entry.
        if (!n.isEmpty()) return "n:" + n.replace(" ", "");
        return "u:" + (c.url == null ? "" : c.url);
    }

    /** Lowercase, alnum-only tokens, quality/codec tokens dropped. Never merges on name alone
     *  beyond this normalization in v1 — alternatives stay visible in the detail page.
     *  Hand-rolled tokenization (no String.split/Pattern): this runs per record over
     *  hundreds of thousands of records under heap pressure (see last-crash OOM log). */
    static String normalizeName(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder(name.length());
        StringBuilder tok = new StringBuilder();
        for (int i = 0; i <= name.length(); i++) {
            char ch = i < name.length() ? Character.toLowerCase(name.charAt(i)) : ' ';
            if (Character.isLetterOrDigit(ch)) {
                tok.append(ch);
            } else if (tok.length() > 0) {
                String t = tok.toString();
                if (!isQualityToken(t)) {
                    if (out.length() > 0) out.append(' ');
                    out.append(t);
                }
                tok.setLength(0);
            }
        }
        return out.toString();
    }

    private static boolean isQualityToken(String t) {
        switch (t) {
            case "fhd": case "uhd": case "hd": case "sd": case "4k":
            case "720p": case "1080p": case "2160p": case "480p": case "360p":
            case "hevc": case "h264": case "h265": case "x264": case "x265": case "avc":
                return true;
            default:
                return false;
        }
    }

    /** Source-labels whose adult content stays visible despite the global filter. */
    public java.util.Set<String> adultAllowedLabels() {
        java.util.Set<String> out = new HashSet<>();
        if (StorePins.isKidsProfile()) return out; // kids: no exemptions, ever
        if (StoreSettings.settingInt("hideadult", 0) != 1) return out; // filter off: nothing to exempt
        try {
            for (Source s : StoreSources.loadSources()) {
                if (s.allowAdult) out.add(sourceLabel(s));
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }

    /** True when the global adult filter is on, this channel is adult, and its source
     *  has no allow-adult exception. Channels without a source label (history entries)
     *  are treated as not exempt. */
    public boolean isAdultBlocked(Channel c) {
        return isAdultBlocked(c, adultAllowedLabels());
    }

    /** Adult filter enabled? Reads settings/profiles ONCE — callers filtering
     *  tens of thousands of items must hoist this (per-item readProfiles()
     *  made Movies/Series open take >25s, 2026-12-15). */
    public static boolean adultFilterEnabled() {
        return StoreSettings.settingInt("hideadult", 0) == 1 || StorePins.isKidsProfile();
    }

    public boolean isAdultBlocked(Channel c, java.util.Set<String> allowedLabels) {
        return isAdultBlocked(c, allowedLabels, adultFilterEnabled());
    }

    public boolean isAdultBlocked(Channel c, java.util.Set<String> allowedLabels, boolean enabled) {
        if (c == null || !enabled) return false;
        if (!ContentFilter.isAdult(c)) return false;
        return allowedLabels == null || !allowedLabels.contains(c.sourceName);
    }

    /** Drop adult-blocked channels (returns the input unchanged when the filter is off). */
    public List<Channel> filterAdultBlocked(List<Channel> list) {
        if (list == null || list.isEmpty()
                || (StoreSettings.settingInt("hideadult", 0) != 1 && !StorePins.isKidsProfile())) return list;
        java.util.Set<String> allowed = adultAllowedLabels();
        List<Channel> kept = new ArrayList<>(list.size());
        for (Channel c : list) {
            if (!isAdultBlocked(c, allowed)) kept.add(c);
        }
        return kept;
    }

    /** Drop records whose kind (live/movies/series) is disabled for their origin source.
     *  Display-time only: the DB keeps complete records, so re-enabling restores instantly. */
    public List<Channel> filterKindBlocked(List<Channel> list) {
        if (list == null || list.isEmpty()) return list;
        Map<String, Source> byLabel = new HashMap<>();
        try {
            for (Source s : StoreSources.loadSources()) byLabel.put(sourceLabel(s), s);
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
    public void republishFromDb() {
        io.execute(() -> {
            try {
                CatalogDb d = db();
                if (d == null || d.count() == 0) return;
                List<Channel> reps = d.loadRepresentatives(residentCap());
                if (!reps.isEmpty()) {
                    healthSnapshot = StoreHealth.healthAll();
                    Guard.log(Level.INFO, "catalog", "republished from db: " + reps.size() + " representatives");
                    publishChannels(reps, "");
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "republish from db failed: " + describe(t));
            }
        });
    }

    private int dbRowsFor(String label) {
        try {
            CatalogDb d = db();
            return d == null ? -1 : d.countBySource(label);
        } catch (Throwable t) { return -1; }
    }

    /** DB row total, -1 when unknown (never fake-empty). */
    public int dbRowCount() {
        try {
            CatalogDb d = db();
            return d == null ? -1 : d.count();
        } catch (Throwable t) { return -1; }
    }

    /** One paged read of representatives by kind from SQLite;
     *  empty until the kind backfill completes (caller falls back
     *  to the resident list). */
    public java.util.List<Channel> dbPageByKind(int kind, int limit) {
        try {
            CatalogDb d = db();
            if (d == null) return Collections.emptyList();
            return d.loadPageByKind(kind, 0, limit, null);
        } catch (Throwable t) {
            return Collections.emptyList();
        }
    }

    /** Catalogue DB scan/meta measurements for diagnostics. */
    public long[] dbScanStats() {
        try {
            CatalogDb d = db();
            if (d == null) return new long[]{-1, -1, 0, -1};
            return new long[]{d.lastScanRows, d.lastScanMs,
                    d.lastScanKindIndexed ? 1 : 0, d.sourceMetaCount()};
        } catch (Throwable t) {
            return new long[]{-1, -1, 0, -1};
        }
    }

    /**
     * Source health classes {healthy,degraded,dead,unknown} for
     * diagnostics (v1.109): measured playback verdict per source
     * (same inputs as the stream-health screen) combined with the
     * catalogue connection state via PerfPolicy.classifySource.
     * Read-only and off the UI path; never blocks the interface.
     */
    public int[] sourceHealthCounts() {
        int[] out = new int[4];
        try {
            Map<String, long[]> health = StoreHealth.healthAll();
            for (Source src : StoreSources.loadSources()) {
                if (!src.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(src));
                int st = ss == null ? 0 : ss.state;
                boolean dead = st == 2 || st == 3;
                long ok = 0, fail = 0, stalls = 0, ttffSum = 0, ttffN = 0;
                String label = sourceLabel(src);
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
    public int[] residentCounts() {
        int live = 0, movies = 0, series = 0;
        for (Channel c : all) {
            if (BrowseActivity.inMode("movies", c)) movies++;
            else if (BrowseActivity.inMode("series", c)) series++;
            else live++;
        }
        return new int[]{live, movies, series};
    }

    /** Source state counts {connected,degraded,disconnected,expired,unknown}. */
    public int[] sourceStateCounts() {
        int[] out = new int[5];
        try {
            for (Source s : StoreSources.loadSources()) {
                if (!s.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
                int st = ss == null ? 0 : ss.state;
                if (st == 1) out[0]++;
                else if (st == TrustPolicy.SRC_DEGRADED) out[1]++;
                else if (st == 2) out[2]++;
                else if (st == 3) out[3]++;
                else out[4]++;
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }

    /** Labels of enabled sources proven disconnected/expired. */
    public Map<String, Boolean> disconnectedLabels() {
        Map<String, Boolean> out = new HashMap<>();
        try {
            for (Source s : StoreSources.loadSources()) {
                if (!s.enabled) continue;
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(sourceKey(s));
                if (ss != null && TrustPolicy.sourceHidesChannels(ss.state)) {
                    out.put(sourceLabel(s), Boolean.TRUE);
                }
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }

    /** Drop records from disconnected/expired sources when unavailable items are hidden
     *  (the default). When shown, adapters label them via disconnectedLabels(). */
    public List<Channel> filterDisconnectedBlocked(List<Channel> list) {
        if (list == null || list.isEmpty() || !StoreSettings.hideUnavailable()) return list;
        Map<String, Boolean> bad = disconnectedLabels();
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

    /** AUDIT P0-2: labels allowed to publish = enabled user sources plus
     *  the free catalogue when it is on. Deleted/disabled/renamed-source
     *  rows stay in the DB but never publish. */
    private java.util.Set<String> enabledSourceLabels() {
        java.util.Set<String> out = new HashSet<>();
        try {
            for (Source src : StoreSources.loadSources())
                if (src.enabled) out.add(sourceLabel(src));
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        if (StoreSettings.freeCatalogOn()) {
            out.add(FreeCatalog.TV_LABEL);
            out.add(FreeCatalog.NATURE_LABEL);
            out.add(FreeCatalog.OUTDOOR_LABEL);
            out.add(FreeCatalog.RADIO_LABEL);
        }
        return out;
    }

    private synchronized void publishChannels(List<Channel> list, String okMsg) {
        publishChannels(list, okMsg, true);
    }

    private synchronized void publishChannels(List<Channel> list, String okMsg,
                                              boolean complete) {
        catalogueComplete = complete;
        // Display-time gates (DB always stores complete records), ONE pass:
        // per-source kind selection, disconnected sources, adult filter and
        // group counts together — three full scans of a 57k catalogue plus
        // repeated source-list parsing were measurable cold-open cost.
        Map<String, Source> byLabel = new HashMap<>();
        try {
            for (Source src : StoreSources.loadSources())
                if (src.enabled) byLabel.put(sourceLabel(src), src);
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
                ? disconnectedLabels() : Collections.emptyMap();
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
        boolean adultGate = StoreSettings.settingInt("hideadult", 0) == 1 || StorePins.isKidsProfile();
        java.util.Set<String> adultAllowed = adultGate
                ? adultAllowedLabels() : Collections.emptySet();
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
            if (adultGate && isAdultBlocked(c, adultAllowed)) continue;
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
            if (epgMode() == 2 && appCtx != null && !epgBulkLoaded && !epgBulkLoading) {
                // Defer bulk EPG well past first frame: content first, guide later.
                final Context app = appCtx;
                main.postDelayed(() -> startBulkEpg(app, null), 4000);
            }
        }
    }

    private void publish(final State s, final String msg) {
        state = s;
        message = msg == null ? "" : msg;
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onCatalog(state, message, all.size());
        });
    }

    // ------------------------------------------------------------------ EPG

    /** 0 = no EPG source, 1 = Xtream per-channel, 2 = bulk XMLTV. Cached; invalidated on refresh. */
    public synchronized int epgMode() {
        if (epgModeCache >= 0) return epgModeCache;
        Source s = StoreSources.loadSource();
        // An M3U link that is really an Xtream get.php URL also counts as Xtream for EPG.
        epgModeCache = s == null ? 0
                : (s.type == Source.XTREAM || s.derivedXtream() != null) ? 1
                : !s.epgUrlResolved().isEmpty() ? 2 : 0;
        return epgModeCache;
    }

    private void invalidateEpg() {
        epgModeCache = -1;
        epgBulk = Collections.emptyMap();
        epgBulkLoaded = false;
        epgBulkLoading = false;
        epgBulkFailAt = 0;
        epgBroken = false;
        synchronized (epgLazy) {
            epgLazy.clear();
            epgFetchedAt.clear();
            epgInFlight.clear();
        }
    }

    public List<EpgProgramme> epgFor(Channel c) {
        if (c == null) return Collections.emptyList();
        synchronized (epgLazy) {
            List<EpgProgramme> l = lookup(epgLazy, c);
            if (l != null) return l;
        }
        List<EpgProgramme> l = lookup(epgBulk, c);
        return l == null ? Collections.<EpgProgramme>emptyList() : l;
    }

    private static List<EpgProgramme> lookup(Map<String, List<EpgProgramme>> m, Channel c) {
        if (!c.epgId.isEmpty()) {
            List<EpgProgramme> l = m.get(c.epgId);
            if (l != null) return l;
        }
        return m.get(c.name);
    }

    /** True once a fetch for this channel has completed (even if it found nothing). */
    public boolean epgKnown(Channel c) {
        if (epgBulkLoaded) return true;
        synchronized (epgLazy) {
            return epgFetchedAt.containsKey(c.epgId) || epgFetchedAt.containsKey(c.name);
        }
    }

    public static EpgProgramme currentProgramme(List<EpgProgramme> l, long nowMs) {
        if (l == null) return null;
        for (EpgProgramme p : l) if (p.covers(nowMs)) return p;
        return null;
    }

    public static EpgProgramme nextProgramme(List<EpgProgramme> l, long nowMs) {
        if (l == null) return null;
        EpgProgramme best = null;
        for (EpgProgramme p : l) {
            if (p.startMs > nowMs && (best == null || p.startMs < best.startMs)) best = p;
        }
        return best;
    }

    /** Fetch EPG for a channel off-thread; {@code done} (if any) runs on the main thread afterwards. */
    public void ensureEpgFor(final Context ctx, final Channel c, final Runnable done) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        int mode = epgMode();
        if (c == null || mode == 0) { postDone(done); return; }
        if (mode == 2) {
            if (appCtx != null) startBulkEpg(appCtx, done);
            else postDone(done);
            return;
        }
        // Xtream per-channel
        if (c.epgId.isEmpty() || epgBroken) { postDone(done); return; }
        synchronized (epgLazy) {
            Long at = epgFetchedAt.get(c.epgId);
            if (at != null && System.currentTimeMillis() - at < 30L * 60 * 1000) { postDone(done); return; }
            if (!epgInFlight.add(c.epgId)) { postDone(done); return; }
        }
        Source s = StoreSources.loadSource();
        if (s != null && s.type == Source.M3U) {
            Source d = s.derivedXtream();
            if (d != null) s = d;
        }
        if (s == null || s.type != Source.XTREAM) {
            synchronized (epgLazy) { epgInFlight.remove(c.epgId); }
            postDone(done);
            return;
        }
        final Source xs = s;
        epgIo.execute(() -> {
            try {
                fetchXtreamEpg(xs, c);
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "epg fetch failed stream " + c.epgId + ": " + describe(t));
            } finally {
                synchronized (epgLazy) {
                    epgInFlight.remove(c.epgId);
                    epgFetchedAt.put(c.epgId, System.currentTimeMillis());
                }
                postDone(done);
            }
        });
    }

    private void postDone(Runnable done) {
        if (done != null) main.post(done);
    }

    public boolean isEpgBulkLoading() { return epgBulkLoading; }
    public boolean isEpgBulkLoaded() { return epgBulkLoaded; }

    /** Per-channel EPG came back empty (common when tvg-id is a slug, not the stream id): try bulk XMLTV once. */
    private void fallbackBulk() {
        Source s = StoreSources.loadSource();
        boolean explicit = s != null && s.epgUrl != null && !s.epgUrl.trim().isEmpty();
        if (explicit && !epgBulkLoaded && appCtx != null) {
            Guard.log(Level.INFO, "catalog", "epg falling back to bulk XMLTV");
            startBulkEpg(appCtx, null);
        }
    }

    /** Load the bulk XMLTV guide (once); {@code done} runs on the main thread when it finishes. */
    public void ensureBulkEpg(final Runnable done) {
        if (appCtx != null) startBulkEpg(appCtx, done);
        else postDone(done);
    }

    private void startBulkEpg(final Context app, final Runnable done) {
        synchronized (epgBulkCallbacks) {
            if (epgBulkLoaded) { postDone(done); return; }
            if (System.currentTimeMillis() - epgBulkFailAt < 5L * 60 * 1000) {
                postDone(done); // recent failure: retry later, not per rebind
                return;
            }
            if (done != null) epgBulkCallbacks.add(done);
            if (epgBulkLoading) return;
            epgBulkLoading = true;
        }
        io.execute(() -> {
            boolean ok = false;
            try {
                ok = loadBulkEpg(app);
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "epg bulk load failed: " + describe(t));
            } finally {
                epgBulkLoading = false;
                // Never mark loaded on failure: the old unconditional
                // true locked an empty guide (and epgKnown) for the
                // whole session after one transient error.
                epgBulkLoaded = ok;
                if (!ok) epgBulkFailAt = System.currentTimeMillis();
                flushBulkCallbacks();
            }
        });
    }

    /** @return true only when a non-empty guide is published (fresh cache
     *  or a validated download); false leaves loaded unset for a backed-
     *  off retry, with any stale guide still published meanwhile. */
    private boolean loadBulkEpg(Context app) throws Exception {
        Source s = StoreSources.loadSource();
        if (s == null) return false;
        if (s.type == Source.M3U) {
            Source d = s.derivedXtream();
            if (d != null) s = d;
        }
        String url = s.epgUrlResolved();
        if (url.isEmpty()) return false;
        File dst = new File(app.getFilesDir(), "epg.xml");
        boolean fresh = dst.exists() && dst.length() > 0
                && System.currentTimeMillis() - dst.lastModified() < 24L * 3600 * 1000;
        if (dst.exists() && dst.length() > 0) {
            // Cached guide first: blocks render now, refresh after if
            // stale. A corrupt/empty cache parses to 0 and falls through
            // to the download instead of counting as fresh.
            int cached = 0;
            try {
                cached = parseBulk(dst);
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "epg cache parse failed: " + describe(t));
            }
            if (cached > 0 && fresh) return true;
        }
        File tmp = new File(app.getFilesDir(),
                "epg_" + System.nanoTime() + ".tmp");
        try {
            download(url, tmp, 45_000L);
            // Parse the TMP first and rename only a non-empty guide:
            // the old order renamed over epg.xml before parsing, so an
            // empty/corrupt download destroyed the last good guide.
            int parsed = parseBulk(tmp);
            if (parsed <= 0) {
                Guard.log(Level.WARN, "catalog", "epg download empty: cache kept");
                return false;
            }
            if (!renameOver(tmp, dst)) {
                // Guide is already published in memory; only the disk
                // copy is stale, next session re-downloads.
                Guard.log(Level.WARN, "catalog", "epg cache replace failed; guide kept in memory");
            }
            return true;
        } catch (Throwable t) {
            Guard.log(Level.WARN, "catalog", "epg bulk download failed: " + describe(t));
            return false; // stale cache, if any, stays published
        } finally {
            tmp.delete();
        }
    }

    /** Parse + publish a bulk guide; an empty parse never overwrites a
     *  previously published guide. @return programme count. */
    private int parseBulk(File dst) throws Exception {
        // Wanted = active source's live channels only (guide rows); a
        // 20k-name wanted set + 48 h window made the TV parse for minutes.
        String active = activeSourceLabel();
        Set<String> wanted = new HashSet<>();
        for (Channel c : all) {
            if (c.kind() != Channel.KIND_LIVE) continue;
            if (!active.isEmpty() && !active.equals(c.sourceName)) continue;
            if (!c.epgId.isEmpty()) wanted.add(c.epgId);
            wanted.add(c.name);
        }
        long now = System.currentTimeMillis();
        Map<String, List<EpgProgramme>> parsed = XmltvParser.parse(dst, wanted,
                now - 6L * 3600 * 1000, now + 24L * 3600 * 1000, 120000, 25_000L);
        int n = 0;
        for (List<EpgProgramme> l : parsed.values()) n += l.size();
        Guard.log(Level.INFO, "catalog", "epg parsed " + n + " programmes for " + parsed.size() + " channels");
        if (n > 0) {
            epgBulk = parsed;
            flushBulkCallbacks(); // cached parse paints blocks before any refresh download
        }
        return n;
    }

    private void flushBulkCallbacks() {
        List<Runnable> cbs;
        synchronized (epgBulkCallbacks) {
            cbs = new ArrayList<>(epgBulkCallbacks);
            epgBulkCallbacks.clear();
        }
        for (Runnable r : cbs) postDone(r);
    }

    private void fetchXtreamEpg(Source s, Channel c) throws Exception {
        boolean hardFail = false;
        List<EpgProgramme> list;
        try {
            list = fetchEpgOnce(s, c, c.epgId);
        } catch (Exception e) {
            hardFail = true;
            Guard.log(Level.WARN, "catalog", "epg stream " + c.epgId + " failed: " + describe(e));
            list = Collections.emptyList();
        }
        if (list.isEmpty()) {
            String urlId = M3uParser.streamIdFromUrl(c.url);
            if (!urlId.isEmpty() && !urlId.equals(c.epgId)) {
                try {
                    list = fetchEpgOnce(s, c, urlId);
                } catch (Exception e) {
                    hardFail = true;
                    Guard.log(Level.WARN, "catalog", "epg retry stream " + urlId + " failed: " + describe(e));
                }
            }
        }
        synchronized (epgLazy) { epgLazy.put(c.epgId, Collections.unmodifiableList(list)); }
        if (list.isEmpty() && hardFail && !epgBroken) {
            // Endpoint itself is broken on this panel: stop retrying it for every channel.
            epgBroken = true;
            Guard.log(Level.WARN, "catalog", "epg endpoint unavailable on this panel - disabled for session");
        }
        if (list.isEmpty()) fallbackBulk();
    }

    private List<EpgProgramme> fetchEpgOnce(Source s, Channel c, String streamId) throws Exception {
        String url = s.xtreamBase() + "/player_api.php?username=" + URLEncoder.encode(s.user.trim(), "UTF-8")
                + "&password=" + URLEncoder.encode(s.pass, "UTF-8")
                + "&action=get_epg&stream_id=" + URLEncoder.encode(streamId, "UTF-8");
        File tmp = new File(appCtx.getFilesDir(), "epg-one-" + Integer.toHexString(streamId.hashCode()) + ".tmp"); // v1.93: id never a path
        String body;
        try {
            download(url, tmp);
            body = readText(tmp);
        } finally {
            tmp.delete();
        }
        JSONObject o = new JSONObject(body);
        JSONArray arr = o.optJSONArray("epg_listings");
        if (arr == null) {
            Guard.log(Level.WARN, "catalog", "epg stream " + streamId + ": no epg_listings");
            throw new IOException("no-listings");
        }
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        List<EpgProgramme> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            long st = parseXtreamTime(df, e.optString("start"));
            long en = parseXtreamTime(df, e.optString("end"));
            if (st < 0 || en <= st) continue;
            list.add(new EpgProgramme(c.epgId, st, en,
                    maybeB64(e.optString("title")), maybeB64(e.optString("description")), ""));
        }
        Collections.sort(list, new Comparator<EpgProgramme>() {
            @Override public int compare(EpgProgramme a, EpgProgramme b) { return Long.compare(a.startMs, b.startMs); }
        });
        Guard.log(Level.INFO, "catalog", "epg stream " + streamId + ": listings=" + arr.length() + " parsed=" + list.size());
        return list;
    }

    private static long parseXtreamTime(SimpleDateFormat df, String s) {
        try {
            Date d = df.parse(s == null ? "" : s.trim());
            return d == null ? -1 : d.getTime();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Many Xtream panels base64-encode EPG title/description; plain text usually fails the printable check. */
    private static String maybeB64(String s) {
        if (s == null || s.length() < 4 || s.length() % 4 != 0) return s == null ? "" : s;
        try {
            String u = new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
            if (u.isEmpty()) return s;
            for (int i = 0; i < u.length(); i++) {
                char ch = u.charAt(i);
                if (ch < 0x20 && ch != '\n' && ch != '\t') return s;
                if (ch == 0xFFFD) return s;
            }
            return u;
        } catch (Throwable t) {
            return s;
        }
    }

    private static String readText(File f) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) bo.write(buf, 0, n);
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }
}
