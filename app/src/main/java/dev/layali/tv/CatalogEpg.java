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
public final class CatalogEpg extends Catalog {
    CatalogEpg() {}

    // ------------------------------------------------------------------ EPG

    /** 0 = no EPG source, 1 = Xtream per-channel, 2 = bulk XMLTV. Cached; invalidated on refresh. */
    static public int epgMode() {
        synchronized (Catalog.get()) {
            if (epgModeCache >= 0) return epgModeCache;
            Source s = StoreSources.loadSource();
            // An M3U link that is really an Xtream get.php URL also counts as Xtream for EPG.
            epgModeCache = s == null ? 0
                    : (s.type == Source.XTREAM || s.derivedXtream() != null) ? 1
                    : !s.epgUrlResolved().isEmpty() ? 2 : 0;
            return epgModeCache;
    
        }
    }


    static void invalidateEpg() {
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


    static public List<EpgProgramme> epgFor(Channel c) {
        if (c == null) return Collections.emptyList();
        synchronized (epgLazy) {
            List<EpgProgramme> l = lookup(epgLazy, c);
            if (l != null) return l;
        }
        List<EpgProgramme> l = lookup(epgBulk, c);
        return l == null ? Collections.<EpgProgramme>emptyList() : l;
    }


    static List<EpgProgramme> lookup(Map<String, List<EpgProgramme>> m, Channel c) {
        if (!c.epgId.isEmpty()) {
            List<EpgProgramme> l = m.get(c.epgId);
            if (l != null) return l;
        }
        return m.get(c.name);
    }


    /** True once a fetch for this channel has completed (even if it found nothing). */
    static public boolean epgKnown(Channel c) {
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
    static public void ensureEpgFor(final Context ctx, final Channel c, final Runnable done) {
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
                Guard.log(Level.WARN, "catalog", "epg fetch failed stream " + c.epgId + ": " + CatalogSources.describe(t));
            } finally {
                synchronized (epgLazy) {
                    epgInFlight.remove(c.epgId);
                    epgFetchedAt.put(c.epgId, System.currentTimeMillis());
                }
                postDone(done);
            }
        });
    }


    static void postDone(Runnable done) {
        if (done != null) main.post(done);
    }


    static public boolean isEpgBulkLoading() { return epgBulkLoading; }

    static public boolean isEpgBulkLoaded() { return epgBulkLoaded; }


    /** Per-channel EPG came back empty (common when tvg-id is a slug, not the stream id): try bulk XMLTV once. */
    static void fallbackBulk() {
        Source s = StoreSources.loadSource();
        boolean explicit = s != null && s.epgUrl != null && !s.epgUrl.trim().isEmpty();
        if (explicit && !epgBulkLoaded && appCtx != null) {
            Guard.log(Level.INFO, "catalog", "epg falling back to bulk XMLTV");
            startBulkEpg(appCtx, null);
        }
    }


    /** Load the bulk XMLTV guide (once); {@code done} runs on the main thread when it finishes. */
    static public void ensureBulkEpg(final Runnable done) {
        if (appCtx != null) startBulkEpg(appCtx, done);
        else postDone(done);
    }


    static void startBulkEpg(final Context app, final Runnable done) {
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
                Guard.log(Level.WARN, "catalog", "epg bulk load failed: " + CatalogSources.describe(t));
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
    static boolean loadBulkEpg(Context app) throws Exception {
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
        int cached = 0;
        if (dst.exists() && dst.length() > 0) {
            // Cached guide first: blocks render now, refresh after if
            // stale. A corrupt/empty cache parses to 0 and falls through
            // to the download instead of counting as fresh.
            try {
                cached = parseBulk(dst);
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "epg cache parse failed: " + CatalogSources.describe(t));
            }
            if (cached > 0 && fresh) return true;
        }
        File tmp = new File(app.getFilesDir(),
                "epg_" + System.nanoTime() + ".tmp");
        try {
            // Conditional refresh, same safety shape as the playlist
            // (AUDIT P0-4/P0-6): validators are sent ONLY when a
            // parsed, published cached guide exists to renew — a 304
            // must never bless a missing/corrupt cache as loaded —
            // and only for the exact URL they were issued for (hash
            // only; the URL itself may carry credentials and is never
            // stored). New validators stay pending until the download
            // parses non-empty AND replaces the cache file.
            android.content.SharedPreferences ep = app.getSharedPreferences(
                    "epg_validators", Context.MODE_PRIVATE);
            String urlHash = Integer.toHexString(url.hashCode())
                    + ":" + url.length();
            boolean canRenew = cached > 0
                    && urlHash.equals(ep.getString("urlhash", ""));
            CatalogSources.clearPendingValidators();
            int epgCode = CatalogSources.downloadConditional(url, tmp,
                    canRenew ? ep.getString("etag", "") : "",
                    canRenew ? ep.getString("lastmod", "") : "",
                    false, 45_000L);
            if (epgCode == 304) {
                CatalogSources.clearPendingValidators();
                if (cached <= 0) return false; // misbehaving panel: no guide to renew
                dst.setLastModified(System.currentTimeMillis());
                return true; // cached guide already parsed + published above
            }
            // Parse the TMP first and rename only a non-empty guide:
            // the old order renamed over epg.xml before parsing, so an
            // empty/corrupt download destroyed the last good guide.
            int parsed = parseBulk(tmp);
            if (parsed <= 0) {
                CatalogSources.clearPendingValidators();
                Guard.log(Level.WARN, "catalog", "epg download empty: cache kept");
                return false;
            }
            String[] pv = pendingValidatorsTl.get();
            CatalogSources.clearPendingValidators();
            if (!CatalogSources.renameOver(tmp, dst)) {
                // Guide is already published in memory; only the disk
                // copy is stale, next session re-downloads. Validators
                // are NOT stored: they describe the new body, not the
                // old file still on disk.
                Guard.log(Level.WARN, "catalog", "epg cache replace failed; guide kept in memory");
                return true;
            }
            if (pv != null) {
                ep.edit().putString("urlhash", urlHash)
                        .putString("etag", pv[0])
                        .putString("lastmod", pv[1]).apply();
            }
            return true;
        } catch (Throwable t) {
            CatalogSources.clearPendingValidators();
            Guard.log(Level.WARN, "catalog", "epg bulk download failed: " + CatalogSources.describe(t));
            return false; // stale cache, if any, stays published
        } finally {
            tmp.delete();
        }
    }


    /** Parse + publish a bulk guide; an empty parse never overwrites a
     *  previously published guide. @return programme count. */
    static int parseBulk(File dst) throws Exception {
        // Wanted = active source's live channels only (guide rows); a
        // 20k-name wanted set + 48 h window made the TV parse for minutes.
        String active = CatalogSources.activeSourceLabel();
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


    static void flushBulkCallbacks() {
        List<Runnable> cbs;
        synchronized (epgBulkCallbacks) {
            cbs = new ArrayList<>(epgBulkCallbacks);
            epgBulkCallbacks.clear();
        }
        for (Runnable r : cbs) postDone(r);
    }


    static void fetchXtreamEpg(Source s, Channel c) throws Exception {
        boolean hardFail = false;
        List<EpgProgramme> list;
        try {
            list = fetchEpgOnce(s, c, c.epgId);
        } catch (Exception e) {
            hardFail = true;
            Guard.log(Level.WARN, "catalog", "epg stream " + c.epgId + " failed: " + CatalogSources.describe(e));
            list = Collections.emptyList();
        }
        if (list.isEmpty()) {
            String urlId = M3uParser.streamIdFromUrl(c.url);
            if (!urlId.isEmpty() && !urlId.equals(c.epgId)) {
                try {
                    list = fetchEpgOnce(s, c, urlId);
                } catch (Exception e) {
                    hardFail = true;
                    Guard.log(Level.WARN, "catalog", "epg retry stream " + urlId + " failed: " + CatalogSources.describe(e));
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


    static List<EpgProgramme> fetchEpgOnce(Source s, Channel c, String streamId) throws Exception {
        String url = s.xtreamBase() + "/player_api.php?username=" + URLEncoder.encode(s.user.trim(), "UTF-8")
                + "&password=" + URLEncoder.encode(s.pass, "UTF-8")
                + "&action=get_epg&stream_id=" + URLEncoder.encode(streamId, "UTF-8");
        File tmp = new File(appCtx.getFilesDir(), "epg-one-" + Integer.toHexString(streamId.hashCode()) + ".tmp"); // v1.93: id never a path
        String body;
        try {
            CatalogSources.download(url, tmp);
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


    static long parseXtreamTime(SimpleDateFormat df, String s) {
        try {
            Date d = df.parse(s == null ? "" : s.trim());
            return d == null ? -1 : d.getTime();
        } catch (Exception e) {
            return -1;
        }
    }


    /** Many Xtream panels base64-encode EPG title/description; plain text usually fails the printable check. */
    static String maybeB64(String s) {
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


    static String readText(File f) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) bo.write(buf, 0, n);
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }
}
