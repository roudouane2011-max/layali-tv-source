package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TMDB metadata enrichment for Movies/Series/Hero: real backdrop,
 * poster, overview, rating and year matched by clean title + year.
 *
 * Honesty rules: no confident match = provider artwork stands;
 * nothing is invented. Default route is the Layali TMDB proxy on the
 * owner's server (api.elgoleadevl.com/layali/tmdb): the TMDB key
 * lives only in that server's env, never in this APK, so no user
 * ever enters a key. A personal key entered in Settings (masked,
 * private prefs) is an optional override sent only to
 * api.themoviedb.org; it is never logged, exported or shown. Proxy
 * or network failure = provider artwork stands (transient, retried). Results cache on disk
 * (30 days, negative 7 days); requests are single-threaded, deduped
 * and rate-limited. This product uses the TMDB API but is not
 * endorsed or certified by TMDB.
 */
public final class TmdbClient {
    private TmdbClient() {}

    public static final class Meta {
        public final String title, overview, backdrop, poster, rating, year, genres;
        public final boolean found;
        Meta(String t, String o, String b, String p, String r, String y, boolean f) {
            this(t, o, b, p, r, y, "", f);
        }
        Meta(String t, String o, String b, String p, String r, String y,
             String g, boolean f) {
            title = t; overview = o; backdrop = b; poster = p;
            rating = r; year = y; genres = g == null ? "" : g; found = f;
        }
        static final Meta NONE = new Meta("", "", "", "", "", "", false);
    }

    public interface Callback { void onMeta(Meta meta); }

    private static final String API = "https://api.themoviedb.org/3";
    /** Built-in proxy: key stays on the server, users need no key. */
    static final String PROXY = "https://api.elgoleadevl.com/layali/tmdb";
    // One worker, priority queue: Hero/mini-Hero enrichment (the scene the
    // owner is looking at) must never wait behind dozens of grid-poster
    // enrichments (v1.47 field defect: mini Hero stayed purple while the
    // grid flooded the single FIFO thread).
    public static final int PRIORITY_HERO = 0;
    public static final int PRIORITY_GRID = 10;
    private static final AtomicLong SEQ = new AtomicLong();
    private static final class Task implements Runnable, Comparable<Task> {
        final int priority; final long seq; final Runnable body;
        Task(int priority, Runnable body) {
            this.priority = priority; this.seq = SEQ.incrementAndGet(); this.body = body;
        }
        @Override public void run() { body.run(); }
        @Override public int compareTo(Task o) {
            int d = Integer.compare(priority, o.priority);
            return d != 0 ? d : Long.compare(seq, o.seq);
        }
    }
    private static final ThreadPoolExecutor EXEC = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<Runnable>(),
            r -> { Thread t = new Thread(r, "tmdb"); t.setDaemon(true); return t; });
    private static void execute(int priority, Runnable body) {
        EXEC.execute(new Task(priority, body));
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Meta> MEM = new LinkedHashMap<String, Meta>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Meta> e) {
            return size() > 300;
        }
    };
    private static final Map<String, List<Callback>> IN_FLIGHT = new LinkedHashMap<>();
    private static long lastRequestAt;
    private static Context appCtx;

    public static void init(Context c) {
        if (c != null) appCtx = c.getApplicationContext();
    }

    /** True when a personal TMDB key override is entered in Settings. */
    public static boolean hasOwnKey() {
        try {
            String k = Store.accountPref("tmdb_token");
            return k != null && !k.trim().isEmpty();
        } catch (Throwable t) { return false; }
    }

    /** Enrichment is always available: built-in proxy by default. */
    public static boolean configured() { return true; }

    private static String key() {
        try { return Store.accountPref("tmdb_token").trim(); }
        catch (Throwable t) { return ""; }
    }

    /**
     * Enrich one movie/series channel. Callback always fires on the
     * main thread with Meta.NONE when unconfigured/unmatched/failed.
     * Live channels are never enriched.
     */
    public static void enrich(final Channel ch, final boolean arabic, final Callback cb) {
        enrichAs(ch, ch == null ? Channel.KIND_LIVE : ch.kind(), arabic,
                PRIORITY_HERO, cb);
    }

    /**
     * Enrich with the caller's authoritative kind. Instant VOD/series
     * items carry no group/url, so Channel.kind() reads them as LIVE and
     * enrichment silently refused them (v1.47: Movies/Series mini Hero
     * never received a TMDB backdrop). The page mode is the truth here.
     */
    public static void enrichAs(final Channel ch, final int kind,
                                final boolean arabic, final int priority,
                                final Callback cb) {
        if (cb == null) return;
        if (ch == null || (kind != Channel.KIND_MOVIE && kind != Channel.KIND_SERIES)
                || Channel.looksLive(ch.name, ch.group)) {
            MAIN.post(() -> cb.onMeta(Meta.NONE));
            return;
        }
        final String ck = TmdbPolicy.cacheKey(kind, ch.name,
                TmdbPolicy.yearOf(ch.name), arabic);
        synchronized (MEM) {
            Meta hit = MEM.get(ck);
            if (hit != null) { MAIN.post(() -> cb.onMeta(hit)); return; }
            List<Callback> waiters = IN_FLIGHT.get(ck);
            if (waiters != null) { waiters.add(cb); return; }
            IN_FLIGHT.put(ck, new ArrayList<>());
        }
        execute(priority, () -> {
            Meta meta = null;
            try { meta = lookup(ch, kind, arabic, ck); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            // meta == null: transient failure (network/429/parse). It is
            // NOT a "no match": never negative-cache it for 7 days, and
            // never pin it in memory — the next bind retries honestly.
            final Meta out = meta == null ? Meta.NONE : meta;
            List<Callback> waiters;
            synchronized (MEM) {
                if (meta != null) MEM.put(ck, out);
                waiters = IN_FLIGHT.remove(ck);
            }
            MAIN.post(() -> {
                cb.onMeta(out);
                if (waiters != null) for (Callback w : waiters) w.onMeta(out);
            });
        });
    }

    /** Synchronous cache-only peek (grid binding must never block). */
    public static Meta cached(Channel ch, boolean arabic) {
        return cachedAs(ch, ch == null ? Channel.KIND_LIVE : ch.kind(), arabic);
    }

    public static Meta cachedAs(Channel ch, int kind, boolean arabic) {
        if (ch == null || (kind != Channel.KIND_MOVIE && kind != Channel.KIND_SERIES))
            return Meta.NONE;
        String ck = TmdbPolicy.cacheKey(kind, ch.name,
                TmdbPolicy.yearOf(ch.name), arabic);
        synchronized (MEM) {
            Meta m = MEM.get(ck);
            return m == null ? Meta.NONE : m;
        }
    }

    /**
     * Synchronous DISK-cache peek (background threads only): the Hero
     * pipeline's first pass orders candidates proven-first from disk,
     * so a reopen proves backdrops without any network wait.
     */
    public static Meta cachedDisk(Channel ch, boolean arabic) {
        if (ch == null) return Meta.NONE;
        int kind = ch.kind();
        if (kind != Channel.KIND_MOVIE && kind != Channel.KIND_SERIES)
            return Meta.NONE;
        String ck = TmdbPolicy.cacheKey(kind, ch.name,
                TmdbPolicy.yearOf(ch.name), arabic);
        synchronized (MEM) {
            Meta m = MEM.get(ck);
            if (m != null) return m;
        }
        try {
            Meta disk = readDisk(ck);
            if (disk != null) {
                synchronized (MEM) { MEM.put(ck, disk); }
                return disk;
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        return Meta.NONE;
    }

    private static Meta lookup(Channel ch, int kind, boolean arabic, String ck) throws Exception {
        Meta disk = readDisk(ck);
        if (disk != null) return disk;
        String title = TmdbPolicy.cleanTitle(ch.name);
        String year = TmdbPolicy.yearOf(ch.name);
        boolean series = kind == Channel.KIND_SERIES;
        JSONObject root;
        if (hasOwnKey()) {
            StringBuilder u = new StringBuilder(API)
                    .append(series ? "/search/tv" : "/search/movie")
                    .append("?query=").append(URLEncoder.encode(title, "UTF-8"))
                    .append("&include_adult=false")
                    .append("&language=").append(TmdbPolicy.languageTag(arabic));
            if (!year.isEmpty())
                u.append(series ? "&first_air_date_year=" : "&year=").append(year);
            root = getJson(u.toString(), true);
        } else {
            StringBuilder u = new StringBuilder(PROXY)
                    .append("/search?kind=").append(series ? "tv" : "movie")
                    .append("&query=").append(URLEncoder.encode(title, "UTF-8"))
                    .append("&language=").append(TmdbPolicy.languageTag(arabic));
            if (!year.isEmpty()) u.append("&year=").append(year);
            root = getJson(u.toString(), false);
        }
        if (root == null) return null; // transient: do not negative-cache
        Meta best = Meta.NONE;
        int bestScore = 0;
        JSONArray results = root == null ? null : root.optJSONArray("results");
        if (results != null) {
            for (int i = 0; i < Math.min(results.length(), 10); i++) {
                JSONObject r = results.optJSONObject(i);
                if (r == null || r.optBoolean("adult", false)) continue;
                String candTitle = series ? r.optString("name") : r.optString("title");
                String candOrig = series ? r.optString("original_name")
                        : r.optString("original_title");
                String date = series ? r.optString("first_air_date")
                        : r.optString("release_date");
                String candYear = date.length() >= 4 ? date.substring(0, 4) : "";
                int s = TmdbPolicy.score(ch.name, year, candTitle, candOrig, candYear);
                // Popularity breaks near-ties only, never rescues a mismatch.
                if (s > bestScore) {
                    bestScore = s;
                    best = new Meta(candTitle, r.optString("overview").trim(),
                            TmdbPolicy.backdropUrl(r.optString("backdrop_path")),
                            TmdbPolicy.posterUrl(r.optString("poster_path")),
                            TmdbPolicy.ratingText(r.optDouble("vote_average", 0)),
                            candYear,
                            TmdbPolicy.genreNames(genreIds(r),
                                    series, arabic),
                            true);
                }
            }
        }
        if (!TmdbPolicy.accept(bestScore)) best = Meta.NONE;
        writeDisk(ck, best);
        return best;
    }

    private static int[] genreIds(JSONObject r) {
        JSONArray a = r == null ? null : r.optJSONArray("genre_ids");
        if (a == null) return new int[0];
        int[] out = new int[a.length()];
        for (int i = 0; i < a.length(); i++) out[i] = a.optInt(i, -1);
        return out;
    }

    private static JSONObject getJson(String url, boolean ownKey) throws Exception {
        String k = ownKey ? key() : "";
        if (ownKey && k.isEmpty()) return null;
        // Rate limit: one request at a time, spaced.
        long wait = lastRequestAt + TmdbPolicy.MIN_INTERVAL_MS - System.currentTimeMillis();
        if (wait > 0) Thread.sleep(wait);
        lastRequestAt = System.currentTimeMillis();
        String full = !ownKey || TmdbPolicy.isBearerToken(k) ? url
                : url + "&api_key=" + URLEncoder.encode(k, "UTF-8");
        // Manual redirects, same-origin only: auto-follow would
        // forward the Authorization bearer (and, for a query-param
        // key, the api_key in the URL) to whatever host a redirect
        // names. A cross-origin redirect is a transient failure
        // (null), never followed with credentials attached.
        URL current = new URL(full);
        for (int hop = 0; ; hop++) {
            HttpURLConnection c =
                    (HttpURLConnection) current.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Accept", "application/json");
            if (!ownKey) c.setRequestProperty("X-Layali-App", "layali-tv/1");
            if (ownKey && TmdbPolicy.isBearerToken(k))
                c.setRequestProperty("Authorization", "Bearer " + k);
            try {
                int code = c.getResponseCode();
                if (NetPolicy.isRedirect(code)) {
                    if (hop >= 3) return null;
                    URL next = NetPolicy.resolveRedirect(current,
                            c.getHeaderField("Location"));
                    if (next == null
                            || !NetPolicy.sameOrigin(current, next)) {
                        return null;
                    }
                    current = next;
                    continue;
                }
                if (code == 429) { Thread.sleep(2000); return null; }
                if (code < 200 || code >= 300) return null;
                if (c.getContentLengthLong() > 512 * 1024) {
                    throw new IOException("too-large");
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                try (InputStream in = c.getInputStream()) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        // Refuse whole, never truncate: a cut-off
                        // body parsed as JSON could only fail or,
                        // worse, half-match. Throwing makes lookup()
                        // transient (retried, not negative-cached).
                        if (out.size() + n > 512 * 1024) {
                            throw new IOException("too-large");
                        }
                        out.write(buf, 0, n);
                    }
                }
                return new JSONObject(
                        new String(out.toByteArray(),
                                StandardCharsets.UTF_8));
            } finally { c.disconnect(); }
        }
    }

    // ---- disk cache (metadata only, never the key) ----
    private static File cacheFile(String ck) {
        if (appCtx == null) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(ck.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format("%02x", b));
            File dir = new File(appCtx.getCacheDir(), "tmdb");
            if (!dir.exists()) dir.mkdirs();
            return new File(dir, hex + ".json");
        } catch (Exception e) { return null; }
    }

    private static Meta readDisk(String ck) {
        File f = cacheFile(ck);
        if (f == null || !f.exists()) return null;
        try {
            JSONObject o = new JSONObject(new String(
                    Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            boolean found = o.optBoolean("found");
            if (!TmdbPolicy.cacheFresh(o.optLong("at"), System.currentTimeMillis(), !found))
                return null;
            if (!found) return Meta.NONE;
            return new Meta(o.optString("title"), o.optString("overview"),
                    TmdbPolicy.cleanImageUrl(o.optString("backdrop")),
                    TmdbPolicy.cleanImageUrl(o.optString("poster")),
                    o.optString("rating"), o.optString("year"),
                    o.optString("genres"), true);
        } catch (Exception e) { return null; }
    }

    private static void writeDisk(String ck, Meta m) {
        File f = cacheFile(ck);
        if (f == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("at", System.currentTimeMillis());
            o.put("found", m.found);
            o.put("title", m.title); o.put("overview", m.overview);
            o.put("backdrop", m.backdrop); o.put("poster", m.poster);
            o.put("rating", m.rating); o.put("year", m.year);
            o.put("genres", m.genres);
            Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Drop cached metadata (key changed/cleared in Settings). */
    public static void clearCache() {
        synchronized (MEM) { MEM.clear(); }
        execute(PRIORITY_GRID, () -> {
            if (appCtx == null) return;
            File dir = new File(appCtx.getCacheDir(), "tmdb");
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        });
    }
}
