package dev.layali.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Visible-channel health probe (owner v1.145): a small Range GET per
 * visible live channel, verdicts by LiveProbePolicy, stored by
 * SHA-256 hash in its OWN prefs file (capped, no URL ever stored).
 *
 * Safety shape: 2 probe threads, at most 1 concurrent request per
 * host (connection slots are the scarce resource), active-source
 * channels last, stalker/stremio markers skipped, cancelled on
 * pause and stopped during playback (Catalog.setPlaybackActive).
 * A cancelled or disaster batch commits nothing.
 */
public final class ChannelHealthProbe {

    private ChannelHealthProbe() {}

    private static final String PREFS = "live_probe";
    private static final int TIMEOUT_MS = 4000;

    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(LiveProbePolicy.MAX_THREADS, r -> {
                Thread t = new Thread(r, "live-probe");
                t.setDaemon(true);
                return t;
            });
    private static final Map<String, Semaphore> HOST_GATES =
            new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Immutable verdict snapshot, refreshed on Live resume + commit. */
    private static volatile Map<String, LiveProbePolicy.Record> snapshot =
            Collections.emptyMap();
    private static volatile int generation;
    private static volatile boolean running;
    private static final List<Future<?>> FUTURES =
            Collections.synchronizedList(new ArrayList<Future<?>>());

    /** Reload the verdict snapshot from the probe prefs. */
    public static synchronized void refreshSnapshot(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            Map<String, LiveProbePolicy.Record> out = new HashMap<>();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                if (!(e.getValue() instanceof String)) continue;
                LiveProbePolicy.Record r =
                        LiveProbePolicy.Record.decode((String) e.getValue());
                if (r != null) out.put(e.getKey(), r);
            }
            snapshot = Collections.unmodifiableMap(out);
        } catch (Throwable t) {
            Guard.ignored("live-probe", t);
        }
    }

    /** Probe verdict: this URL is proven dead (2 definitive/3 timeouts). */
    public static boolean isDead(String url) {
        if (snapshot.isEmpty() || !LiveProbePolicy.eligible(url))
            return false;
        LiveProbePolicy.Record r =
                snapshot.get(LiveProbePolicy.hashKey(url));
        return r != null && r.dead();
    }

    /**
     * Probe the visible channels as one batch. {@code onNewDead}
     * runs on the main thread only when the committed batch newly
     * proved at least one channel dead (the grid then re-filters).
     * Returns false when a batch is already running, playback is
     * active, or nothing is due for probing.
     */
    public static synchronized boolean start(Context ctx,
                                             List<Channel> visible,
                                             String activeSourceLabel,
                                             Runnable onNewDead) {
        if (ctx == null || running || Catalog.playbackActive) return false;
        final Context app = ctx.getApplicationContext();
        final List<Channel> batch = LiveProbePolicy.plan(visible,
                activeSourceLabel, snapshot, System.currentTimeMillis(),
                LiveProbePolicy.BATCH_MAX);
        if (batch.isEmpty()) return false;
        running = true;
        final int gen = generation;
        final Map<String, LiveProbePolicy.Record> results =
                new ConcurrentHashMap<>();
        final AtomicInteger remaining = new AtomicInteger(batch.size());
        final AtomicInteger newlyDead = new AtomicInteger();
        for (final Channel c : batch) {
            Future<?> f = POOL.submit(() -> {
                try {
                    if (gen != generation || Catalog.playbackActive) return;
                    LiveProbePolicy.Outcome outcome = probeOne(c, gen);
                    if (gen != generation) return;
                    String hash = LiveProbePolicy.hashKey(c.url);
                    LiveProbePolicy.Record prev = snapshot.get(hash);
                    LiveProbePolicy.Record next = LiveProbePolicy.apply(
                            prev, outcome, System.currentTimeMillis());
                    results.put(hash, next);
                    if (next.dead() && (prev == null || !prev.dead()))
                        newlyDead.incrementAndGet();
                } finally {
                    if (remaining.decrementAndGet() == 0)
                        finishBatch(app, gen, batch.size(), results,
                                newlyDead.get(), onNewDead);
                }
            });
            FUTURES.add(f);
        }
        return true;
    }

    /** Cancel any running batch (pause / playback start). Nothing commits. */
    public static void cancelAll() {
        generation++;
        running = false;
        synchronized (FUTURES) {
            for (Future<?> f : FUTURES) f.cancel(true);
            FUTURES.clear();
        }
    }

    private static void finishBatch(Context app, int gen, int batchSize,
                                    Map<String, LiveProbePolicy.Record> results,
                                    int newlyDead, Runnable onNewDead) {
        synchronized (ChannelHealthProbe.class) {
            if (gen != generation) return; // cancelled/superseded batch
            running = false;
            FUTURES.clear();
            if (results.isEmpty()) return;
            int dead = 0;
            for (LiveProbePolicy.Record r : results.values())
                if (r.dead()) dead++;
            // Disaster guard: >50% of the completed batch dead hides
            // NONE of it — the batch commits nothing at all.
            if (LiveProbePolicy.disaster(results.size(), dead)) {
                Guard.log(Level.WARN, "live-probe",
                        "disaster guard: batch discarded dead=" + dead
                                + "/" + results.size());
                return;
            }
            commit(app, results);
        }
        if (newlyDead > 0 && onNewDead != null) MAIN.post(onNewDead);
    }

    /** Persist batch records by hash, capped (oldest evicted). */
    private static void commit(Context app,
                               Map<String, LiveProbePolicy.Record> results) {
        try {
            Map<String, LiveProbePolicy.Record> all =
                    new HashMap<>(snapshot);
            all.putAll(results);
            SharedPreferences sp =
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();
            for (Map.Entry<String, LiveProbePolicy.Record> e
                    : results.entrySet())
                ed.putString(e.getKey(), e.getValue().encode());
            while (all.size() > LiveProbePolicy.MAX_RECORDS) {
                String oldest = null;
                long oldestMs = Long.MAX_VALUE;
                for (Map.Entry<String, LiveProbePolicy.Record> e
                        : all.entrySet()) {
                    if (e.getValue().lastProbeMs < oldestMs) {
                        oldestMs = e.getValue().lastProbeMs;
                        oldest = e.getKey();
                    }
                }
                if (oldest == null) break;
                all.remove(oldest);
                ed.remove(oldest);
            }
            ed.apply();
            snapshot = Collections.unmodifiableMap(all);
        } catch (Throwable t) {
            Guard.ignored("live-probe", t);
        }
    }

    /** One small Range GET. Never logs the URL/host/headers. */
    private static LiveProbePolicy.Outcome probeOne(Channel c, int gen) {
        String host = LiveProbePolicy.hostKey(c.url);
        Semaphore gate = HOST_GATES.get(host);
        if (gate == null) {
            Semaphore fresh = new Semaphore(LiveProbePolicy.PER_HOST);
            Semaphore prev = HOST_GATES.putIfAbsent(host, fresh);
            gate = prev != null ? prev : fresh;
        }
        boolean acquired = false;
        HttpURLConnection conn = null;
        try {
            while (!gate.tryAcquire()) {
                if (gen != generation || Catalog.playbackActive)
                    return LiveProbePolicy.Outcome.UNKNOWN;
                Thread.sleep(50L);
            }
            acquired = true;
            if (gen != generation || Catalog.playbackActive)
                return LiveProbePolicy.Outcome.UNKNOWN;
            conn = (HttpURLConnection) new URL(c.url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Range",
                    "bytes=0-" + (LiveProbePolicy.RANGE_BYTES - 1));
            conn.setRequestProperty("User-Agent", c.ua.isEmpty()
                    ? PlayerActivityLayer1.UA_DEFAULT : c.ua);
            if (!c.referrer.isEmpty())
                conn.setRequestProperty("Referer", c.referrer);
            if (!c.cookie.isEmpty())
                conn.setRequestProperty("Cookie", c.cookie);
            int status = conn.getResponseCode();
            if (status >= 200 && status < 300) {
                // Read only the small range, then hang up: a live TS
                // stream would otherwise hold the slot open.
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[LiveProbePolicy.RANGE_BYTES];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
                in.close();
            }
            return LiveProbePolicy.classifyHttp(status);
        } catch (SocketTimeoutException e) {
            return LiveProbePolicy.classifyFailure(
                    LiveProbePolicy.Failure.TIMEOUT);
        } catch (ConnectException | UnknownHostException e) {
            return LiveProbePolicy.classifyFailure(
                    LiveProbePolicy.Failure.CONNECT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return LiveProbePolicy.Outcome.UNKNOWN;
        } catch (Exception e) {
            // TLS/other transport trouble is not a death verdict.
            return LiveProbePolicy.classifyFailure(
                    LiveProbePolicy.Failure.OTHER);
        } finally {
            if (conn != null) conn.disconnect();
            if (acquired) gate.release();
        }
    }
}
