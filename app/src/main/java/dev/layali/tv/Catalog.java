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
public class Catalog {
    public enum State { EMPTY, LOADING, READY, ERROR }

    public interface Listener {
        void onCatalog(State state, String message, int count);
    }

    /** Visible manual-refresh progress (focused fix: never a silent freeze). */
    public interface ProgressListener {
        void onProgress(int done, int total, int ok, int failed, boolean running, boolean cancelled);
    }
    static final java.util.concurrent.CopyOnWriteArrayList<ProgressListener> progressListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    static volatile boolean refreshRunning;
    static final long PARSE_CAP_MS = 120_000L;
    static volatile boolean trimRequested;
    /** Parses currently running; trim is consumed/reset only when the
     *  last one finishes, so one parse ending cannot un-cancel others. */
    static final java.util.concurrent.atomic.AtomicInteger activeParses =
            new java.util.concurrent.atomic.AtomicInteger(0);
    public static void onMemoryTrim() { trimRequested = true; }
    static volatile boolean cancelRequested;
    public static void setProgressListener(ProgressListener l) {
        if (l != null && !progressListeners.contains(l)) progressListeners.add(l);
    }
    public static void removeProgressListener(ProgressListener l) { progressListeners.remove(l); }
    public static boolean isRefreshing() { return refreshRunning; }
    public static void cancelRefresh() { cancelRequested = true; }
    static void postProgress(int done,int total,int ok,int failed,boolean running,boolean cancelled){
        for (ProgressListener l : progressListeners)
            main.post(() -> l.onProgress(done,total,ok,failed,running,cancelled));
    }

    static final long MAX_BYTES = 200L * 1024 * 1024;
    static final Catalog I = new Catalog();

    public static Catalog get() { return I; }

    static final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Guide per-visible-channel EPG fetches run 4-wide, not behind bulk IO. */
    static final ExecutorService epgIo = Executors.newFixedThreadPool(4);
    static final Handler main = new Handler(Looper.getMainLooper());
    static volatile State state = State.EMPTY;
    static volatile String message = "";
    static volatile List<Channel> all = Collections.emptyList();
    static volatile boolean catalogueComplete;
    public static boolean isCatalogueComplete() { return catalogueComplete; }
    /** Monotonic catalogue generation: bumped on every publish so
     *  browse screens can skip identical filter passes (v1.109). */
    static volatile long generation;
    public static long generation() { return generation; }
    static volatile List<String> groups = Collections.emptyList();
    static volatile List<Channel> playlist = Collections.emptyList();
    /** Unified-key -> alternative records (one per originating source record), best first. */
    static volatile Map<String, List<Channel>> alternatives = Collections.emptyMap();
    static volatile CatalogDb db;

    static CatalogDb db() {
        if (db == null && appCtx != null) db = new CatalogDb(appCtx);
        return db;
    }
    /** Per-source content counts from its last successful load: key -> {channels, movies, series}. */
    static volatile Map<String, int[]> sourceStats = Collections.emptyMap();
    /** Snapshot of measured per-endpoint health for grey-out decisions (loaded off the bind path). */
    static volatile Map<String, long[]> healthSnapshot = Collections.emptyMap();

    /** While a video is playing, background catalogue work pauses: parsing/publishing
     *  hundreds of thousands of records competes for CPU/IO/heap and causes playback lag. */
    static volatile boolean playbackActive;

    public static void setPlaybackActive(boolean active) {
        playbackActive = active;
        // Visible-channel probe stops during playback (v1.145): it
        // must never compete for connection slots with the stream.
        if (active) ChannelHealthProbe.cancelAll();
        if (!active) Guard.log(Level.INFO, "catalog", "background load resumed");
    }

    static void awaitPlaybackIdle() {
        if (!playbackActive) return;
        while (playbackActive) {
            try { Thread.sleep(1000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    static volatile Listener listener;

    // ---- EPG state ----
    static volatile Context appCtx;
    static volatile Map<String, List<EpgProgramme>> epgBulk = Collections.emptyMap();
    static final Map<String, List<EpgProgramme>> epgLazy = new HashMap<>();
    static final Map<String, Long> epgFetchedAt = new HashMap<>();
    static final Set<String> epgInFlight = new HashSet<>();
    static volatile boolean epgBulkLoading, epgBulkLoaded;
    /** Last bulk-EPG failure; loaded stays false on failure, retries are
     *  backed off so a Guide/Player rebind cannot loop the download. */
    static volatile long epgBulkFailAt;
    static volatile boolean epgBroken;
    static final List<Runnable> epgBulkCallbacks = new ArrayList<>();
    static volatile int epgModeCache = -1; // 0 none, 1 xtream per-channel, 2 bulk XMLTV

    Catalog() {}

    public static State state() { return state; }
    public static List<Channel> all() { return all; }

    /** Memory-pressure trim (v1.98): halve the resident representatives;
     *  the DB still holds everything and the next publish re-reads. */
    public static void trimResident() {
        List<Channel> cur = all;
        if (cur.size() > 20_000) {
            all = new ArrayList<>(cur.subList(0, cur.size() / 2));
            Guard.log(Level.WARN, "catalog", "trimResident " + cur.size()
                    + " -> " + all.size() + " (~"
                    + TrustPolicy.residentEstMb(all.size()) + "MB est)");
        }
    }
    public static List<String> groups() { return groups; }
    public static List<Channel> playlist() { return playlist; }
    public static void setPlaylist(List<Channel> l) { playlist = l; }

    /** Main thread only. Delivers the current state immediately. */
    public static void setListener(Listener l) {
        listener = l;
        if (l != null) l.onCatalog(state, message, all.size());
    }

    /** AUDIT P0-8 owner guard: clear only if {@code l} is still the
     *  registered listener, so a stopping screen cannot detach the
     *  screen that replaced it. Callers must use clearListener(this)
     *  instead of setListener(null). */
    public static void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    static File cacheFile(Context c) { return new File(c.getFilesDir(), "playlist.m3u"); }

    static final java.util.Set<String> attemptedThisSession =
            Collections.synchronizedSet(new HashSet<>());

    static volatile long lastProgressivePublishMs;

    static volatile boolean healthProbeScheduled;

    static final ThreadLocal<Boolean> playlistFromNetworkTl = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** True when loadPlaylistSource returned null because of a 304 renewal. */
    static final ThreadLocal<Boolean> playlistRenewedTl = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** AUDIT P0-6: validators/fingerprint of the just-downloaded playlist,
     *  recorded only after the caller parses AND persists it. */
    static final ThreadLocal<String[]> pendingValidatorsTl = new ThreadLocal<>();
    static final ThreadLocal<String> pendingFingerprintTl = new ThreadLocal<>();
}
