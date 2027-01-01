package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.JsonReader;
import android.util.JsonToken;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONObject;

/**
 * Xtream player_api.php catalogue (VOD movies + series/episodes), fetched lazily and
 * cached on disk for 24h. Playback URLs are built from the active source credentials
 * (also works when the source was pasted as an M3U get.php link, via derivedXtream()).
 */
public final class XtreamCatalog {
    public interface Callback { void onDone(boolean ok); }

    public static final class VodItem {
        public String id, name, icon, ext, categoryId, rating;
        // v1.154 multi-source merge: origin of THIS copy.
        public String sourceLabel = "", prefix = "", srcTag = "", categoryName = "";
        public boolean allowAdult;
    }

    public static final class SeriesItem {
        public String id, name, cover, categoryId, rating, releaseDate, plot;
        public String sourceLabel = "", srcTag = "", categoryName = "";
        public boolean allowAdult;
    }

    public static final class Category {
        public String id, name;
    }

    public static final class Episode {
        public String id, title, ext;
        public int season, episodeNum;
    }

    public static final class SeriesInfo {
        public String name, cover, plot, genre, releaseDate, rating, trailer;
        public String episodePrefix = "", sourceLabel = "";
        public final List<Episode> episodes = new ArrayList<>();
        public final List<Integer> seasons = new ArrayList<>();
    }

    /** Real VOD details from get_vod_info; every field stays "" when the panel sends nothing. */
    public static final class VodInfo {
        public String name, cover, backdrop, plot, cast, director, genre, releaseDate, rating, duration, trailer;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(3); // vod+series+info in parallel
    private static final long FRESH_MS = 24L * 3600 * 1000;

    private static volatile List<VodItem> vod = Collections.emptyList();
    private static volatile List<Category> vodCats = Collections.emptyList();
    private static volatile List<SeriesItem> series = Collections.emptyList();
    private static volatile List<Category> seriesCats = Collections.emptyList();
    private static volatile boolean vodLoaded, vodLoading, seriesLoaded, seriesLoading;
    // In-memory caches are tagged with the panel they came from (+ when):
    // a source switch / health fallback must reload, never serve the old
    // panel's stream ids under the new panel's prefix, and a TV left on
    // for days must not keep a catalogue older than the disk freshness.
    private static volatile String vodTag, seriesTag;
    private static volatile long vodLoadedAt, seriesLoadedAt;
    private static final List<Runnable> vodCallbacks = new ArrayList<>();
    private static final List<Runnable> seriesCallbacks = new ArrayList<>();

    /** One info-cache entry: panel tag + load time beside the value. */
    private static final class Cached<T> {
        final String tag; final long at; final T value;
        Cached(String tag, long at, T value) {
            this.tag = tag; this.at = at; this.value = value;
        }
    }

    private static final int INFO_CACHE_MAX = 128;
    // Access-ordered LRU, bounded: the old plain HashMaps grew forever
    // (one entry per movie/series ever opened, episodes included).
    private static final Map<String, Cached<SeriesInfo>> infoCache =
            new java.util.LinkedHashMap<String, Cached<SeriesInfo>>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, Cached<SeriesInfo>> eldest) {
                    return size() > INFO_CACHE_MAX;
                }
            };
    private static final Map<String, Cached<VodInfo>> vodInfoCache =
            new java.util.LinkedHashMap<String, Cached<VodInfo>>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, Cached<VodInfo>> eldest) {
                    return size() > INFO_CACHE_MAX;
                }
            };

    /** Fresh in-memory entry for exactly this panel, or null (expired
     *  entries are dropped so the caller reloads). Keyed tag|id. */
    private static <T> T cachedInfo(Map<String, Cached<T>> cache,
                                    String tag, String id) {
        if (tag == null || id == null) return null;
        String key = tag + "|" + id;
        synchronized (cache) {
            Cached<T> e = cache.get(key);
            if (e == null) return null;
            if (!tag.equals(e.tag)
                    || System.currentTimeMillis() - e.at >= FRESH_MS) {
                cache.remove(key);
                return null;
            }
            return e.value;
        }
    }

    private static <T> void putInfo(Map<String, Cached<T>> cache,
                                    String tag, String id, T value) {
        if (tag == null || id == null || value == null) return;
        synchronized (cache) {
            cache.put(tag + "|" + id,
                    new Cached<T>(tag, System.currentTimeMillis(), value));
        }
    }

    private XtreamCatalog() {}

    /**
     * Effective Xtream source for VOD/series APIs: the active source when healthy,
     * otherwise the first other Xtream (or derived) source whose last network outcome
     * was not disconnected/expired. A dead active panel must not take the whole
     * movies/series catalogue down with it (measured HTTP 401/404 storm).
     */
    public static Source resolveSource() {
        List<Source> all = StoreSources.loadSources();
        if (all.isEmpty()) return null;
        List<Source> ordered = new ArrayList<>();
        Source active = StoreSources.loadSource();
        if (active != null) ordered.add(active);
        ordered.addAll(all);
        Source fallback = null;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Source raw : ordered) {
            Source eff = raw.type == Source.XTREAM ? raw : raw.derivedXtream();
            if (eff == null) continue;
            if (!seen.add(CatalogHealth.sourceKey(raw))) continue;
            if (fallback == null) fallback = eff;
            StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(raw));
            if (ss == null || ss.state == 0 || ss.state == 1) return eff;
        }
        return fallback;
    }

    /** Per-source cache tag so switching panels never mixes catalogues/stream ids. */
    private static String srcTag(Source s) {
        return Integer.toHexString((s.xtreamBase() + "|" + s.user).hashCode());
    }

    public static boolean hasXtreamSource() { return resolveSource() != null; }

    /** v1.154: EVERY enabled Xtream(-derived) source, active first,
     *  deduplicated by panel account (host+user) so copies of one
     *  subscription are not fetched/merged repeatedly. */
    public static java.util.List<Source> allXtreamSources(boolean movies) {
        java.util.List<Source> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.List<Source> ordered = new ArrayList<>();
        Source active = StoreSources.loadSource();
        if (active != null) ordered.add(active);
        ordered.addAll(StoreSources.loadSources());
        for (Source raw : ordered) {
            if (raw == null || !raw.enabled) continue;
            if (movies ? !raw.showMovies : !raw.showSeries) continue;
            Source eff = raw.type == Source.XTREAM ? raw : raw.derivedXtream();
            if (eff == null) continue;
            if (!seen.add(srcTag(eff))) continue;
            out.add(eff);
        }
        return out;
    }

    private static String sourcesTag(java.util.List<Source> srcs) {
        StringBuilder sb = new StringBuilder();
        for (Source s : srcs) sb.append(srcTag(s)).append(',');
        return sb.toString();
    }

    /** Resolve a tagged id "srcTag:realId" to its source (null-safe). */
    private static Source sourceForTaggedId(String taggedId) {
        if (taggedId != null) {
            int i = taggedId.indexOf(':');
            if (i > 0) {
                String tag = taggedId.substring(0, i);
                for (Source s : allXtreamSources(true))
                    if (tag.equals(srcTag(s))) return s;
                for (Source s : allXtreamSources(false))
                    if (tag.equals(srcTag(s))) return s;
            }
        }
        return resolveSource();
    }

    private static String untag(String taggedId) {
        if (taggedId == null) return "";
        int i = taggedId.indexOf(':');
        return i > 0 ? taggedId.substring(i + 1) : taggedId;
    }

    public static Channel channelFor(VodItem it) {
        String url = it.prefix == null || it.prefix.isEmpty() ? ""
                : it.prefix + it.id + "." + extOrMp4(it.ext);
        String g = it.categoryName == null || it.categoryName.isEmpty()
                ? "Movies" : it.categoryName;
        return new Channel(it.name, url, g,
                it.icon == null ? "" : it.icon, "", "", "",
                (it.srcTag == null || it.srcTag.isEmpty() ? it.id
                        : it.srcTag + ":" + it.id),
                it.sourceLabel == null ? "" : it.sourceLabel,
                it.rating == null ? "" : it.rating);
    }

    public static Channel channelFor(SeriesItem it) {
        String g = it.categoryName == null || it.categoryName.isEmpty()
                ? "Series" : it.categoryName;
        return new Channel(it.name, "", g,
                it.cover == null ? "" : it.cover, "", "", "",
                (it.srcTag == null || it.srcTag.isEmpty() ? it.id
                        : it.srcTag + ":" + it.id),
                it.sourceLabel == null ? "" : it.sourceLabel,
                it.rating == null ? "" : it.rating);
    }

    /** Copies of this work across ALL merged Xtream sources. */
    public static java.util.List<Channel> alternativesFor(Channel c) {
        java.util.List<Channel> out = new ArrayList<>();
        if (c == null) return out;
        if (c.kind() == Channel.KIND_MOVIE) {
            for (VodItem it : vod) {
                if (out.size() >= 24) break;
                Channel alt = channelFor(it);
                if (IdentityPolicy.sameWork(c, alt)) out.add(alt);
            }
        } else if (c.kind() == Channel.KIND_SERIES) {
            for (SeriesItem it : series) {
                if (out.size() >= 24) break;
                Channel alt = channelFor(it);
                if (IdentityPolicy.sameWork(c, alt)) out.add(alt);
            }
        }
        return out;
    }


    /** Free the big in-memory lists (disk cache files remain for fast reload). */
    public static void clearMemoryCaches() {
        vod = Collections.emptyList();
        vodCats = Collections.emptyList();
        series = Collections.emptyList();
        seriesCats = Collections.emptyList();
        vodLoaded = false;
        seriesLoaded = false;
        vodTag = null;
        seriesTag = null;
        vodLoadedAt = 0;
        seriesLoadedAt = 0;
        synchronized (infoCache) { infoCache.clear(); }
        synchronized (vodInfoCache) { vodInfoCache.clear(); }
    }

    public static List<VodItem> vodItems() { return vod; }
    public static List<Category> vodCategories() { return vodCats; }
    public static List<SeriesItem> seriesItems() { return series; }
    public static List<Category> seriesCategories() { return seriesCats; }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    private static String pathEnc(String s) {
        return enc(s).replace("+", "%20");
    }

    private static String apiUrl(Source s, String action, String extra) throws Exception {
        return s.xtreamBase() + "/player_api.php?username=" + enc(s.user.trim())
                + "&password=" + enc(s.pass)
                + (action == null || action.isEmpty() ? "" : "&action=" + action)
                + (extra == null ? "" : extra);
    }

    public static String moviePrefix(Source s) {
        if (s == null) return "";
        return s.xtreamBase() + "/movie/" + pathEnc(s.user.trim()) + "/" + pathEnc(s.pass) + "/";
    }

    public static String episodePrefix(Source s) {
        if (s == null) return "";
        return s.xtreamBase() + "/series/" + pathEnc(s.user.trim()) + "/" + pathEnc(s.pass) + "/";
    }

    public static String extOrMp4(String ext) {
        return ext == null || ext.trim().isEmpty() ? "mp4" : ext.trim();
    }

    public static String movieUrl(String streamId, String ext) {
        return movieUrl(resolveSource(), streamId, ext);
    }

    /** Bulk builders must resolve the source ONCE (resolving decrypts stored sources per call). */
    public static String movieUrl(Source s, String streamId, String ext) {
        if (s == null || streamId == null) return "";
        return moviePrefix(s) + streamId + "." + extOrMp4(ext);
    }

    public static String episodeUrl(String episodeId, String ext) {
        return episodeUrl(resolveSource(), episodeId, ext);
    }

    public static String episodeUrl(Source s, String episodeId, String ext) {
        if (s == null || episodeId == null) return "";
        return episodePrefix(s) + episodeId + "." + extOrMp4(ext);
    }

    /** @return {auth (1 ok / 0 rejected / -1 unknown), expMs (-1 unknown)} from get_user_info. */
    public static long[] userInfo(Source s) throws Exception {
        String body = httpGetText(apiUrl(s, "get_user_info", ""), 2_000_000);
        JSONObject ui = new JSONObject(body).optJSONObject("user_info");
        if (ui == null) return new long[]{-1, -1};
        long auth;
        try { auth = Long.parseLong(ui.optString("auth")); } catch (Exception e) { auth = -1; }
        long exp = ui.optLong("exp_date");
        if (exp > 0 && exp < 100_000_000_000L) exp *= 1000L;
        return new long[]{auth, exp};
    }

    /** Full subscription snapshot for bulk probing (auth/expiry/status/connection usage). */
    public static final class UserInfoFull {
        public int auth = -1;
        public long expMs = -1;
        public String status = "";
        public int activeCons = -1;
        public int maxCons = -1;
    }

    /**
     * Lightweight probe with caller-controlled timeouts (bulk import must not hang on
     * dead panels). HTTP 401/403 return auth=0 with status "HTTP <code>" instead of throwing.
     */
    public static UserInfoFull userInfoFull(Source s, int connectTimeoutMs, int readTimeoutMs) throws Exception {
        String url = apiUrl(s, "get_user_info", "");
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectTimeoutMs);
        c.setReadTimeout(readTimeoutMs);
        c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            UserInfoFull u = new UserInfoFull();
            if (code == 401 || code == 403) {
                u.auth = 0;
                u.status = "HTTP " + code;
                return u;
            }
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (sb.length() + n > 1_000_000) break;
                    sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
            }
            JSONObject ui = new JSONObject(sb.toString()).optJSONObject("user_info");
            if (ui == null) return u;
            u.auth = ui.optInt("auth", -1);
            long exp = ui.optLong("exp_date");
            if (exp > 0 && exp < 100_000_000_000L) exp *= 1000L;
            u.expMs = exp;
            u.status = ui.optString("status", "");
            u.activeCons = parseCons(ui.optString("active_cons", ""));
            u.maxCons = parseCons(ui.optString("max_connections", ""));
            return u;
        } finally {
            c.disconnect();
        }
    }

    private static int parseCons(String v) {
        try { return Integer.parseInt(v.trim()); } catch (Exception e) { return -1; }
    }

    private static String httpGetText(String url, int cap) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (sb.length() + n > cap) throw new IOException("size");
                    sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private static String flex(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.STRING) return r.nextString();
        if (t == JsonToken.NUMBER) {
            try { return r.nextString(); }
            catch (Exception e) { return String.valueOf(r.nextLong()); }
        }
        if (t == JsonToken.BOOLEAN) return String.valueOf(r.nextBoolean());
        if (t == JsonToken.NULL) { r.nextNull(); return ""; }
        r.skipValue();
        return "";
    }

    private static int flexInt(JsonReader r) throws IOException {
        String s = flex(r);
        try { return (int) Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    private static File cacheFile(Context ctx, String name) {
        return new File(ctx.getApplicationContext().getFilesDir(), name);
    }

    private static boolean fresh(File f) {
        if (!f.exists() || f.length() <= 2
                || System.currentTimeMillis() - f.lastModified() >= FRESH_MS) return false;
        // AUDIT P0-5: a legacy "[]"/"[ ]"/"{}" cache must not count as
        // fresh and lock the catalogue empty for 24h.
        try (java.io.InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            String head = new String(buf, 0, Math.max(0, n), StandardCharsets.UTF_8).trim();
            if (head.equals("[]") || head.equals("[ ]") || head.equals("{}")) return false;
        } catch (Exception e) {
            return false;
        }
        return true;
    }

    /** Full streaming validation: non-empty JSON array, well-formed to
     *  the last token. "[]", auth objects and truncated bodies fail. */
    private static boolean validNonEmptyJsonArray(String text) {
        if (!CatalogDb.isNonEmptyJsonArrayText(text)) return false;
        try (JsonReader r = new JsonReader(new StringReader(text))) {
            r.beginArray();
            int n = 0;
            while (r.hasNext()) { r.skipValue(); n++; }
            r.endArray();
            return n > 0 && r.peek() == JsonToken.END_DOCUMENT;
        } catch (Exception e) {
            return false;
        }
    }

    /** Full streaming validation: non-empty JSON object, well-formed. */
    private static boolean validNonEmptyJsonObject(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.length() < 3 || t.charAt(0) != '{' || t.charAt(t.length() - 1) != '}')
            return false;
        try (JsonReader r = new JsonReader(new StringReader(text))) {
            r.beginObject();
            int n = 0;
            while (r.hasNext()) { r.nextName(); r.skipValue(); n++; }
            r.endObject();
            return n > 0 && r.peek() == JsonToken.END_DOCUMENT;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * AUDIT P0-5: atomic cache replace. The body is validated BEFORE it
     * may replace anything, written to a unique tmp file in the same
     * directory, then renamed over the cache. An invalid/empty body
     * leaves the previous cache (and its mtime) untouched, so it can
     * neither destroy a good catalogue nor lock an empty one for 24h.
     * @return true when the cache now holds {@code text}.
     */
    private static boolean writeCache(File f, String text, boolean arrayBody) {
        boolean valid = arrayBody ? validNonEmptyJsonArray(text)
                : validNonEmptyJsonObject(text);
        if (!valid) {
            Guard.log(Level.WARN, "xtream", "cache body rejected (empty/corrupt); old cache kept");
            return false;
        }
        File tmp = new File(f.getParentFile(),
                f.getName() + ".tmp" + System.nanoTime());
        try {
            try (OutputStreamWriter w = new OutputStreamWriter(
                    new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                w.write(text);
                w.flush();
            }
            if (tmp.renameTo(f)) return true;
            // Some filesystems refuse rename-over: fall back, still only
            // after the tmp file is complete and validated.
            if (f.exists() && !f.delete()) return false;
            return tmp.renameTo(f);
        } catch (Exception e) {
            Guard.log(Level.WARN, "xtream", "cache write failed: " + e.getClass().getSimpleName());
            return false;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    /** Download into cache when stale (or forced). An invalid body keeps
     *  a previous cache; with no previous cache it fails loudly instead
     *  of caching an empty catalogue. */
    private static void refreshCache(File f, String url, int cap,
                                     boolean arrayBody, boolean force) throws Exception {
        if (!force && fresh(f)) return;
        String text = httpGetText(url, cap);
        if (!writeCache(f, text, arrayBody) && !f.exists())
            throw new IOException("invalid-xtream-body");
    }

    private interface CacheParser<T> {
        T parse(java.io.InputStream in) throws Exception;
    }

    /** Parse a cache file; a corrupt (legacy) cache forces one validated
     *  re-download and re-parse instead of failing until it ages out. */
    private static <T> T parseCache(File f, String url, int cap,
                                    CacheParser<T> parser) throws Exception {
        try (java.io.InputStream in = new FileInputStream(f)) {
            return parser.parse(in);
        } catch (Exception parseFail) {
            refreshCache(f, url, cap, true, true);
            try (java.io.InputStream in = new FileInputStream(f)) {
                return parser.parse(in);
            }
        }
    }

    private static void postDone(List<Runnable> cbs) {
        List<Runnable> copy;
        synchronized (cbs) { copy = new ArrayList<>(cbs); cbs.clear(); }
        for (Runnable r : copy) MAIN.post(r);
    }


    // ---- parsed binary cache: JSON re-parse of 35k/71k items took >12s on TV ----
    private static void writeBin(File f, List<String[]> rows) {
        // AUDIT P0-5: empty rows never replace a good bin cache; the
        // write itself is tmp+rename so a crash cannot truncate it.
        if (rows == null || rows.isEmpty()) return;
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp" + System.nanoTime());
        try {
            try (java.io.DataOutputStream o = new java.io.DataOutputStream(
                    new java.io.BufferedOutputStream(new FileOutputStream(tmp)))) {
                o.writeInt(rows.size());
                for (String[] r : rows) {
                    o.writeByte(r.length);
                    for (String v : r) o.writeUTF(v == null ? "" : v);
                }
            }
            if (!tmp.renameTo(f)) {
                if (f.exists() && !f.delete()) return;
                tmp.renameTo(f);
            }
        } catch (Exception ignored) {
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static List<String[]> readBin(File f) {
        if (!f.exists() || f.length() < 4) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(
                new java.io.BufferedInputStream(new FileInputStream(f)))) {
            int n = in.readInt();
            if (n < 0 || n > 500000) return null;
            List<String[]> rows = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int cols = in.readByte();
                String[] r = new String[cols];
                for (int j = 0; j < cols; j++) r[j] = in.readUTF();
                rows.add(r);
            }
            return rows;
        } catch (Exception e) { return null; }
    }

    private static boolean binUsable(File bin, File json) {
        return bin.exists() && bin.length() > 4 && json.exists()
                && bin.lastModified() >= json.lastModified()
                && System.currentTimeMillis() - bin.lastModified() < FRESH_MS;
    }

    // ------------------------------------------------------------------ VOD

    public static void loadVod(final Context ctx, final Runnable done) {
        final java.util.List<Source> srcs = allXtreamSources(true);
        final String tag = srcs.isEmpty() ? null : sourcesTag(srcs);
        synchronized (vodCallbacks) {
            if (vodLoaded && tag != null && tag.equals(vodTag)
                    && System.currentTimeMillis() - vodLoadedAt < FRESH_MS) {
                if (done != null) MAIN.post(done);
                return;
            }
            if (done != null) vodCallbacks.add(done);
            if (vodLoading) return;
            vodLoading = true;
        }
        IO.execute(() -> {
            boolean ok = false;
            try {
                if (srcs.isEmpty() || !tag.equals(vodTag)) {
                    vod = Collections.emptyList();
                    vodCats = Collections.emptyList();
                    vodLoaded = false;
                }
                java.util.List<VodItem> merged = new ArrayList<>();
                java.util.List<Category> mergedCats = new ArrayList<>();
                java.util.Map<String, String> catIdByName = new HashMap<>();
                int srcIndex = 0;
                for (Source s : srcs) {
                    if (merged.size() >= 150000) break;
                    srcIndex++;
                    try {
                    File fCats = cacheFile(ctx, "xt_vod_categories_" + srcTag(s) + ".json");
                    File fStreams = cacheFile(ctx, "xt_vod_streams_" + srcTag(s) + ".json");
                    refreshCache(fCats, apiUrl(s, "get_vod_categories", ""), 5_000_000, true, false);
                    refreshCache(fStreams, apiUrl(s, "get_vod_streams", ""), 64_000_000, true, false);
                    File fCatsBin = cacheFile(ctx, "xt_vod_categories_" + srcTag(s) + ".bin");
                    File fStreamsBin = cacheFile(ctx, "xt_vod_streams_" + srcTag(s) + ".bin");
                    List<String[]> catRows = binUsable(fCatsBin, fCats) ? readBin(fCatsBin) : null;
                    if (catRows != null && !catRows.isEmpty() && catRows.get(0).length >= 2) {
                        List<Category> cs = new ArrayList<>();
                        for (String[] r : catRows) { Category c = new Category(); c.id = r[0]; c.name = r[1]; cs.add(c); }
                        java.util.List<Category> cats = cs;
                    } else {
                        java.util.List<Category> cats = parseCache(fCats, apiUrl(s, "get_vod_categories", ""),
                                5_000_000, XtreamCatalog::parseCategories);
                        List<String[]> rows = new ArrayList<>();
                        for (Category c : cats) rows.add(new String[]{c.id, c.name});
                        writeBin(fCatsBin, rows);
                    }
                    List<String[]> vodRows = binUsable(fStreamsBin, fStreams) ? readBin(fStreamsBin) : null;
                    if (vodRows != null && !vodRows.isEmpty() && vodRows.get(0).length >= 6) {
                        List<VodItem> items0 = new ArrayList<>(vodRows.size());
                        for (String[] r : vodRows) { VodItem it = new VodItem(); it.id=r[0]; it.name=r[1]; it.icon=r[2]; it.ext=r[3]; it.categoryId=r[4]; it.rating=r[5]; items0.add(it); }
                        java.util.List<VodItem> items = items0;
                    } else {
                        java.util.List<VodItem> items = parseCache(fStreams, apiUrl(s, "get_vod_streams", ""),
                                64_000_000, XtreamCatalog::parseVod);
                        List<String[]> rows = new ArrayList<>(items.size());
                        for (VodItem it : items) rows.add(new String[]{it.id, it.name, it.icon, it.ext, it.categoryId, it.rating});
                        writeBin(fStreamsBin, rows);
                    }
                    if (items.isEmpty() && !cats.isEmpty()) {
                        refreshCache(fStreams, apiUrl(s, "get_vod_streams", ""), 64_000_000, true, true);
                        items = parseVod(new FileInputStream(fStreams));
                    }
                    java.util.Map<String, String> catName = new HashMap<>();
                    for (Category c : cats) {
                        catName.put(c.id, c.name);
                        String key = c.name == null ? "" : c.name.trim().toLowerCase(Locale.ROOT);
                        if (!catIdByName.containsKey(key)) {
                            catIdByName.put(key, c.id);
                            mergedCats.add(c);
                        }
                    }
                    String label = CatalogSources.sourceLabel(s);
                    String prefix = moviePrefix(s);
                    int added = 0;
                    for (VodItem it : items) {
                        if (merged.size() >= 150000) break;
                        it.sourceLabel = label;
                        it.allowAdult = s.allowAdult;
                        it.prefix = prefix;
                        it.srcTag = srcTag(s);
                        it.categoryName = catName.get(it.categoryId);
                        String key = it.categoryName == null ? ""
                                : it.categoryName.trim().toLowerCase(Locale.ROOT);
                        if (catIdByName.containsKey(key))
                            it.categoryId = catIdByName.get(key);
                        merged.add(it); added++;
                    }
                    Guard.log(Level.INFO, "xtream", "vod source " + srcIndex
                            + "/" + srcs.size() + ": " + added + " movies");
                    if (added > 0) ok = true;
                    } catch (Throwable perSource) {
                        Guard.log(Level.WARN, "xtream", "vod source " + srcIndex
                                + " failed: " + perSource.getClass().getSimpleName());
                    }
                }
                vod = merged;
                vodCats = mergedCats;
                Guard.log(Level.INFO, "xtream", "vod loaded: " + vod.size()
                        + " movies from " + srcs.size() + " sources, "
                        + vodCats.size() + " categories");
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "xtream", "vod load failed: " + t.getClass().getSimpleName());
            } finally {
                vodLoading = false;
                vodLoaded = ok && vod != null && !vod.isEmpty();
                if (vodLoaded) {
                    vodTag = tag;
                    vodLoadedAt = System.currentTimeMillis();
                }
                postDone(vodCallbacks);
            }
        });
    }

    public static void loadSeries(final Context ctx, final Runnable done) {
        final java.util.List<Source> srcs = allXtreamSources(false);
        final String tag = srcs.isEmpty() ? null : sourcesTag(srcs);
        synchronized (seriesCallbacks) {
            if (seriesLoaded && tag != null && tag.equals(seriesTag)
                    && System.currentTimeMillis() - seriesLoadedAt < FRESH_MS) {
                if (done != null) MAIN.post(done);
                return;
            }
            if (done != null) seriesCallbacks.add(done);
            if (seriesLoading) return;
            seriesLoading = true;
        }
        IO.execute(() -> {
            boolean ok = false;
            try {
                if (srcs.isEmpty() || !tag.equals(seriesTag)) {
                    series = Collections.emptyList();
                    seriesCats = Collections.emptyList();
                    seriesLoaded = false;
                }
                java.util.List<SeriesItem> merged = new ArrayList<>();
                java.util.List<Category> mergedCats = new ArrayList<>();
                java.util.Map<String, String> catIdByName = new HashMap<>();
                int srcIndex = 0;
                for (Source s : srcs) {
                    if (merged.size() >= 150000) break;
                    srcIndex++;
                    try {
                    File fCats = cacheFile(ctx, "xt_series_categories_" + srcTag(s) + ".json");
                    File fList = cacheFile(ctx, "xt_series_" + srcTag(s) + ".json");
                    refreshCache(fCats, apiUrl(s, "get_series_categories", ""), 5_000_000, true, false);
                    refreshCache(fList, apiUrl(s, "get_series", ""), 64_000_000, true, false);
                    File fCatsBin = cacheFile(ctx, "xt_series_categories_" + srcTag(s) + ".bin");
                    File fListBin = cacheFile(ctx, "xt_series_" + srcTag(s) + ".bin");
                    List<String[]> catRows = binUsable(fCatsBin, fCats) ? readBin(fCatsBin) : null;
                    if (catRows != null && !catRows.isEmpty() && catRows.get(0).length >= 2) {
                        List<Category> cs = new ArrayList<>();
                        for (String[] r : catRows) { Category c = new Category(); c.id = r[0]; c.name = r[1]; cs.add(c); }
                        java.util.List<Category> cats = cs;
                    } else {
                        java.util.List<Category> cats = parseCache(fCats, apiUrl(s, "get_series_categories", ""),
                                5_000_000, XtreamCatalog::parseCategories);
                        List<String[]> rows = new ArrayList<>();
                        for (Category c : cats) rows.add(new String[]{c.id, c.name});
                        writeBin(fCatsBin, rows);
                    }
                    List<String[]> serRows = binUsable(fListBin, fList) ? readBin(fListBin) : null;
                    if (serRows != null && !serRows.isEmpty() && serRows.get(0).length >= 7) {
                        List<SeriesItem> items0 = new ArrayList<>(serRows.size());
                        for (String[] r : serRows) { SeriesItem it = new SeriesItem(); it.id=r[0]; it.name=r[1]; it.cover=r[2]; it.categoryId=r[3]; it.rating=r[4]; it.releaseDate=r[5]; it.plot=r[6]; items0.add(it); }
                        java.util.List<SeriesItem> items = items0;
                    } else {
                        java.util.List<SeriesItem> items = parseCache(fList, apiUrl(s, "get_series", ""),
                                64_000_000, XtreamCatalog::parseSeries);
                        List<String[]> rows = new ArrayList<>(items.size());
                        for (SeriesItem it : items) rows.add(new String[]{it.id, it.name, it.cover, it.categoryId, it.rating, it.releaseDate, it.plot});
                        writeBin(fListBin, rows);
                    }
                    if (items.isEmpty() && !cats.isEmpty()) {
                        // Empty list cached from a transient/auth response
                        // while categories exist: bypass cache once.
                        refreshCache(fList, apiUrl(s, "get_series", ""), 64_000_000, true, true);
                        items = parseSeries(new FileInputStream(fList));
                        Guard.log(Level.INFO, "xtream", "series empty-cache retry: " + items.size());
                    }
                    java.util.Map<String, String> catName = new HashMap<>();
                    for (Category c : cats) {
                        catName.put(c.id, c.name);
                        String key = c.name == null ? "" : c.name.trim().toLowerCase(Locale.ROOT);
                        if (!catIdByName.containsKey(key)) {
                            catIdByName.put(key, c.id);
                            mergedCats.add(c);
                        }
                    }
                    String label = CatalogSources.sourceLabel(s);
                    int added = 0;
                    for (SeriesItem it : items) {
                        if (merged.size() >= 150000) break;
                        it.sourceLabel = label;
                        it.allowAdult = s.allowAdult;
                        it.srcTag = srcTag(s);
                        it.categoryName = catName.get(it.categoryId);
                        String key = it.categoryName == null ? ""
                                : it.categoryName.trim().toLowerCase(Locale.ROOT);
                        if (catIdByName.containsKey(key))
                            it.categoryId = catIdByName.get(key);
                        merged.add(it); added++;
                    }
                    Guard.log(Level.INFO, "xtream", "series source " + srcIndex
                            + "/" + srcs.size() + ": " + added + " shows");
                    if (added > 0) ok = true;
                    } catch (Throwable perSource) {
                        Guard.log(Level.WARN, "xtream", "series source " + srcIndex
                                + " failed: " + perSource.getClass().getSimpleName());
                    }
                }
                series = merged;
                seriesCats = mergedCats;
                Guard.log(Level.INFO, "xtream", "series loaded: " + series.size()
                        + " shows from " + srcs.size() + " sources, "
                        + seriesCats.size() + " categories");
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "xtream", "series load failed: " + t.getClass().getSimpleName());
            } finally {
                seriesLoading = false;
                // v1.64: never lock an empty/failed load for the process;
                // reopening Series retries (series_id parse bug locked 0).
                seriesLoaded = ok && series != null && !series.isEmpty();
                if (seriesLoaded) {
                    seriesTag = tag;
                    seriesLoadedAt = System.currentTimeMillis();
                }
                postDone(seriesCallbacks);
            }
        });
    }

    public static SeriesInfo seriesInfo(String id) {
        Source s = sourceForTaggedId(id);
        return s == null ? null : cachedInfo(infoCache, srcTag(s), id);
    }

    public static void loadSeriesInfo(final Context ctx, final String seriesId, final Callback cb) {
        final Source s = sourceForTaggedId(seriesId);
        final String realId = untag(seriesId);
        final String tag = s == null ? null : srcTag(s);
        if (cachedInfo(infoCache, tag, seriesId) != null) {
            if (cb != null) MAIN.post(() -> cb.onDone(true));
            return;
        }
        IO.execute(() -> {
            boolean ok = false;
            try {
                if (s != null && seriesId != null && !seriesId.isEmpty()) {
                    File f = cacheFile(ctx, "xt_series_" + srcTag(s) + "_" + Integer.toHexString(seriesId.hashCode()) + ".json");
                    String url = apiUrl(s, "get_series_info", "&series_id=" + enc(realId));
                    refreshCache(f, url, 10_000_000, false, false);
                    SeriesInfo info;
                    try (java.io.InputStream in = new FileInputStream(f)) {
                        info = parseSeriesInfo(in);
                    } catch (Exception parseFail) {
                        // Corrupt cached body: force one re-download
                        // instead of serving the failure for 24h.
                        refreshCache(f, url, 10_000_000, false, true);
                        try (java.io.InputStream in = new FileInputStream(f)) {
                            info = parseSeriesInfo(in);
                        }
                    }
                    info.episodePrefix = episodePrefix(s);
                    info.sourceLabel = CatalogSources.sourceLabel(s);
                    putInfo(infoCache, tag, seriesId, info);
                    ok = true;
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "xtream", "series info failed: " + t.getClass().getSimpleName());
            }
            final boolean fok = ok;
            if (cb != null) MAIN.post(() -> cb.onDone(fok));
        });
    }

    public static VodInfo vodInfo(String id) {
        Source s = sourceForTaggedId(id);
        return s == null ? null : cachedInfo(vodInfoCache, srcTag(s), id);
    }

    public static void loadVodInfo(final Context ctx, final String vodId, final Callback cb) {
        final Source s = sourceForTaggedId(vodId);
        final String realId = untag(vodId);
        final String tag = s == null ? null : srcTag(s);
        if (cachedInfo(vodInfoCache, tag, vodId) != null) {
            if (cb != null) MAIN.post(() -> cb.onDone(true));
            return;
        }
        IO.execute(() -> {
            boolean ok = false;
            try {
                if (s != null && vodId != null && !vodId.isEmpty()) {
                    File f = cacheFile(ctx, "xt_vodinfo_" + srcTag(s) + "_" + Integer.toHexString(vodId.hashCode()) + ".json");
                    String url = apiUrl(s, "get_vod_info", "&vod_id=" + enc(realId));
                    refreshCache(f, url, 10_000_000, false, false);
                    VodInfo info;
                    try (java.io.InputStream in = new FileInputStream(f)) {
                        info = parseVodInfo(in);
                    } catch (Exception parseFail) {
                        refreshCache(f, url, 10_000_000, false, true);
                        try (java.io.InputStream in = new FileInputStream(f)) {
                            info = parseVodInfo(in);
                        }
                    }
                    putInfo(vodInfoCache, tag, vodId, info);
                    ok = true;
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "xtream", "vod info failed: " + t.getClass().getSimpleName());
            }
            final boolean fok = ok;
            if (cb != null) MAIN.post(() -> cb.onDone(fok));
        });
    }

    // ------------------------------------------------------------------ parsers (streaming)

    private static List<Category> parseCategories(java.io.InputStream in) throws Exception {
        List<Category> out = new ArrayList<>();
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginArray();
            while (r.hasNext()) {
                Category c = new Category();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    if (k.equals("category_id")) c.id = flex(r);
                    else if (k.equals("category_name")) c.name = flex(r);
                    else r.skipValue();
                }
                r.endObject();
                if (c.id != null && c.name != null) out.add(c);
            }
            r.endArray();
        }
        return out;
    }

    private static List<VodItem> parseVod(java.io.InputStream in) throws Exception {
        List<VodItem> out = new ArrayList<>();
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginArray();
            while (r.hasNext()) {
                VodItem it = new VodItem();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    switch (k) {
                        case "stream_id": it.id = flex(r); break;
                        case "name": it.name = flex(r); break;
                        case "stream_icon": it.icon = flex(r); break;
                        case "container_extension": it.ext = flex(r); break;
                        case "category_id": it.categoryId = flex(r); break;
                        case "rating": it.rating = flex(r); break;
                        default: r.skipValue(); break;
                    }
                }
                r.endObject();
                if (it.id != null && !it.id.isEmpty() && it.name != null) out.add(it);
            }
            r.endArray();
        }
        return out;
    }

    private static List<SeriesItem> parseSeries(java.io.InputStream in) throws Exception {
        List<SeriesItem> out = new ArrayList<>();
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginArray();
            while (r.hasNext()) {
                SeriesItem it = new SeriesItem();
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    switch (k) {
                        case "id": case "series_id": it.id = flex(r); break;
                        case "name": it.name = flex(r); break;
                        case "cover": it.cover = flex(r); break;
                        case "category_id": it.categoryId = flex(r); break;
                        case "rating": it.rating = flex(r); break;
                        case "releaseDate": it.releaseDate = flex(r); break;
                        case "plot": it.plot = flex(r); break;
                        default: r.skipValue(); break;
                    }
                }
                r.endObject();
                if (it.id != null && !it.id.isEmpty() && it.name != null) out.add(it);
            }
            r.endArray();
        }
        return out;
    }

    private static SeriesInfo parseSeriesInfo(java.io.InputStream in) throws Exception {
        SeriesInfo info = new SeriesInfo();
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginObject();
            while (r.hasNext()) {
                String k = r.nextName();
                if (k.equals("info")) {
                    r.beginObject();
                    while (r.hasNext()) {
                        String ik = r.nextName();
                        switch (ik) {
                            case "name": info.name = flex(r); break;
                            case "cover": info.cover = flex(r); break;
                            case "plot": info.plot = flex(r); break;
                            case "genre": info.genre = flex(r); break;
                            case "releaseDate": info.releaseDate = flex(r); break;
                            case "rating": info.rating = flex(r); break;
                            case "trailer": info.trailer = keepTrailer(info.trailer, flex(r)); break;
                            case "youtube_trailer": info.trailer = keepTrailer(info.trailer, flex(r)); break;
                            default: r.skipValue(); break;
                        }
                    }
                    r.endObject();
                } else if (k.equals("episodes")) {
                    r.beginObject();
                    while (r.hasNext()) {
                        String seasonKey = r.nextName();
                        int season = 0;
                        try { season = Integer.parseInt(seasonKey.trim()); } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
                        if (!info.seasons.contains(season)) info.seasons.add(season);
                        r.beginArray();
                        while (r.hasNext()) {
                            Episode ep = new Episode();
                            ep.season = season;
                            r.beginObject();
                            while (r.hasNext()) {
                                String ek = r.nextName();
                                switch (ek) {
                                    case "id": ep.id = flex(r); break;
                                    case "episode_num": ep.episodeNum = flexInt(r); break;
                                    case "title": ep.title = flex(r); break;
                                    case "container_extension": ep.ext = flex(r); break;
                                    default: r.skipValue(); break;
                                }
                            }
                            r.endObject();
                            if (ep.id != null && !ep.id.isEmpty()) info.episodes.add(ep);
                        }
                        r.endArray();
                    }
                    r.endObject();
                } else {
                    r.skipValue();
                }
            }
            r.endObject();
        }
        Collections.sort(info.seasons);
        Collections.sort(info.episodes, (a, b) -> a.season != b.season
                ? Integer.compare(a.season, b.season) : Integer.compare(a.episodeNum, b.episodeNum));
        return info;
    }

    private static VodInfo parseVodInfo(java.io.InputStream in) throws Exception {
        VodInfo info = new VodInfo();
        try (JsonReader r = new JsonReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.beginObject();
            while (r.hasNext()) {
                String k = r.nextName();
                if (k.equals("info")) {
                    r.beginObject();
                    while (r.hasNext()) {
                        String ik = r.nextName();
                        if (ik.equals("movieData")) {
                            r.beginObject();
                            while (r.hasNext()) {
                                String mk = r.nextName();
                                switch (mk) {
                                    case "name": info.name = flex(r); break;
                                    case "cover": info.cover = flex(r); break;
                                    case "backdrop_path": info.backdrop = flex(r); break;
                                    case "plot": info.plot = flex(r); break;
                                    case "cast": info.cast = flex(r); break;
                                    case "director": info.director = flex(r); break;
                                    case "genre": info.genre = flex(r); break;
                                    case "releaseDate": info.releaseDate = flex(r); break;
                                    case "rating": info.rating = flex(r); break;
                                    case "duration": info.duration = flex(r); break;
                                    case "trailer": info.trailer = keepTrailer(info.trailer, flex(r)); break;
                                    case "youtube_trailer": info.trailer = keepTrailer(info.trailer, flex(r)); break;
                                    default: r.skipValue(); break;
                                }
                            }
                            r.endObject();
                        } else if (ik.equals("trailer") || ik.equals("youtube_trailer")) {
                            info.trailer = keepTrailer(info.trailer, flex(r));
                        } else {
                            r.skipValue();
                        }
                    }
                    r.endObject();
                } else {
                    r.skipValue();
                }
            }
            r.endObject();
        }
        return info;
    }

    /** Keep the first non-empty provider trailer value (trailer / youtube_trailer). */
    private static String keepTrailer(String cur, String next) {
        String n = next == null ? "" : next.trim();
        if (n.isEmpty()) return cur == null ? "" : cur;
        String c = cur == null ? "" : cur;
        return c.isEmpty() ? n : c;
    }
}
