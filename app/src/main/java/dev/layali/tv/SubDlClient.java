package dev.layali.tv;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipEntry;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * SubDL (api.subdl.com) — second, independent subtitle source. BYO free API
 * key (subdl.com/panel/api), stored only on this device like OpenSubtitles.
 * Search is by parsed title/year/season/episode; results are downloaded
 * (zip packs are unpacked, episode files fetched raw with unpack=1) and
 * cached under the same cacheDir/subs naming OpenSubsClient uses, so either
 * provider can serve the other's cached entries on later plays.
 * The API key is sent as a query parameter and must never be logged.
 */
public final class SubDlClient {
    private static final String API = "https://api.subdl.com/api/v1";
    private static final String DL = "https://dl.subdl.com";
    private static final long BUDGET_MS = 9000;
    private static final int MAX_BYTES = 12_000_000;

    private SubDlClient() {}

    public static boolean configured() {
        String k = StoreSession.accountPref("subdl_key");
        return k != null && !k.trim().isEmpty();
    }

    private static String key() {
        String k = StoreSession.accountPref("subdl_key");
        return k == null ? "" : k.trim();
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    /** Live proof for Settings: account-status call; null on success, safe error otherwise. */
    public static String testConnection() {
        if (!configured()) return "not configured";
        return testConnection(key());
    }

    /** Safe-save proof with a CANDIDATE key (nothing is stored here; caller persists on success). */
    public static String testConnection(String candidateKey) {
        if (candidateKey == null || candidateKey.trim().isEmpty()) return "not configured";
        try {
            Resp r = httpGet(API + "/me?api_key=" + enc(candidateKey.trim()), MAX_BYTES / 6);
            if (r.code == 200) return null;
            return "SubDL HTTP " + r.code + errorSuffix(r.body);
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "subdl test connection failed: " + m);
            return m;
        }
    }

    private static String errorSuffix(String body) {
        if (body == null) return "";
        try {
            JSONObject o = new JSONObject(body);
            String e = o.optString("error", "");
            if (!e.isEmpty() && e.length() <= 80) return " " + e;
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        return "";
    }

    /** Fetch one subtitle per preferred language from SubDL (cache-first per language). */
    public static List<SubtitleFetcher.Sub> fetchFor(Context ctx, String channelName,
                                                     String group, String[] langs) {
        List<SubtitleFetcher.Sub> out = new ArrayList<>();
        if (!configured() || langs == null || langs.length == 0) return out;
        try {
            OpenSubsClient.Parsed p = OpenSubsClient.parse(channelName, group);
            if (p.title.isEmpty()) return out;
            long deadline = System.currentTimeMillis() + BUDGET_MS;
            File dir = new File(ctx.getCacheDir(), "subs");
            dir.mkdirs();
            String keyBase = OpenSubsClient.sanitize(p.title) + "_" + p.year
                    + (p.season > 0 ? "_s" + p.season + "e" + p.episode : "");
            StringBuilder u = new StringBuilder(API + "/subtitles?api_key=" + enc(key())
                    + "&film_name=" + enc(p.title)
                    + "&type=" + (p.season > 0 ? "tv" : "movie")
                    + "&languages=" + enc(joinUpper(langs))
                    + "&subs_per_page=30&unpack=1&client=other");
            if (p.year > 0) u.append("&year=").append(p.year);
            if (p.season > 0) {
                u.append("&season_number=").append(p.season)
                 .append("&episode_number=").append(p.episode);
            }
            Resp r = httpGet(u.toString(), 2_000_000);
            if (r.code != 200) {
                Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "subdl search HTTP " + r.code);
                return out;
            }
            JSONObject resp = new JSONObject(r.body);
            JSONArray subs = resp.optJSONArray("subtitles");
            if (subs == null) return out;
            for (int i = 0; i < subs.length() && out.size() < langs.length; i++) {
                if (System.currentTimeMillis() > deadline) break;
                JSONObject it = subs.optJSONObject(i);
                if (it == null) continue;
                String lang = SubtitleFetcher.normLang(
                        it.optString("lang", it.optString("language", "")));
                if (lang.isEmpty() && langs.length == 1) lang = langs[0];
                if (lang.isEmpty() || !wanted(langs, lang) || hasLang(out, lang)) continue;
                SubtitleFetcher.Sub sub = null;
                // Season packs: prefer the exact episode file (raw download).
                if (p.season > 0 && it.has("unpack_files")) {
                    JSONArray uf = it.optJSONArray("unpack_files");
                    if (uf != null) {
                        for (int j = 0; j < uf.length(); j++) {
                            JSONObject f = uf.optJSONObject(j);
                            if (f == null) continue;
                            if (f.optInt("season", -1) != p.season
                                    || f.optInt("episode", -1) != p.episode) continue;
                            String fl = SubtitleFetcher.normLang(
                                    f.optString("language", f.optString("lang", lang)));
                            if (!lang.equals(fl)) continue;
                            String furl = f.optString("url", "");
                            if (!safePath(furl)) continue;
                            String ext = extOf(f.optString("name", ""), f.optString("format", ""));
                            sub = downloadToCache(dir, keyBase, lang, ext,
                                    DL + furl + keySuffix(furl), deadline);
                            break;
                        }
                    }
                }
                if (sub == null) {
                    String durl = it.optString("url", "");
                    if (safePath(durl)) {
                        sub = downloadZip(dir, keyBase, lang, DL + durl + keySuffix(durl), deadline);
                    }
                }
                if (sub != null) out.add(sub);
            }
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "subdl fetch failed: " + e.getClass().getSimpleName()); // never log key-bearing URLs
        }
        return out;
    }

    private static String joinUpper(String[] langs) {
        StringBuilder b = new StringBuilder();
        for (String l : langs) {
            if (l == null || l.isEmpty()) continue;
            if (b.length() > 0) b.append(',');
            b.append(l.toUpperCase(Locale.ROOT));
        }
        return b.toString();
    }

    private static boolean wanted(String[] langs, String lang) {
        for (String l : langs) if (l != null && l.equalsIgnoreCase(lang)) return true;
        return false;
    }

    private static boolean hasLang(List<SubtitleFetcher.Sub> out, String lang) {
        for (SubtitleFetcher.Sub s : out) if (s.lang.equals(lang)) return true;
        return false;
    }

    /** v1.93: server-supplied path must stay on the download host.
     *  "@evil/x" or "//evil/x" would send the api_key off-host. */
    private static boolean safePath(String u) {
        return u != null && u.startsWith("/") && !u.startsWith("//")
                && !u.contains("@") && !u.contains("\\") && !u.contains("..");
    }

    private static String keySuffix(String url) {
        return url.contains("?") ? "&api_key=" + enc(key()) : "?api_key=" + enc(key());
    }

    private static String extOf(String name, String format) {
        String n = (name == null ? "" : name).toLowerCase(Locale.ROOT);
        if (n.endsWith(".vtt")) return "vtt";
        if (n.endsWith(".ass") || n.endsWith(".ssa")) return "ass";
        if (n.endsWith(".srt")) return "srt";
        String f = (format == null ? "" : format).toLowerCase(Locale.ROOT);
        if (f.contains("vtt")) return "vtt";
        if (f.contains("ass") || f.contains("ssa")) return "ass";
        return "srt";
    }

    /** Download a raw subtitle file (or a zip containing one) into the shared subs cache. */
    private static SubtitleFetcher.Sub downloadToCache(File dir, String keyBase, String lang,
                                                       String ext, String url, long deadline)
            throws Exception {
        byte[] data = httpGetBytes(url, deadline);
        if (data == null || data.length == 0) return null;
        if (isZip(data)) return unzipFirst(dir, keyBase, lang, data);
        return downloadToCacheBytes(dir, keyBase, lang, ext, data);
    }

    private static SubtitleFetcher.Sub downloadZip(File dir, String keyBase, String lang,
                                                   String url, long deadline) throws Exception {
        byte[] data = httpGetBytes(url, deadline);
        if (data == null || data.length == 0) return null;
        if (isZip(data)) return unzipFirst(dir, keyBase, lang, data);
        // Not a zip: a raw subtitle served directly.
        return downloadToCacheBytes(dir, keyBase, lang, "srt", data);
    }

    private static SubtitleFetcher.Sub downloadToCacheBytes(File dir, String keyBase, String lang,
                                                            String ext, byte[] data) throws Exception {
        File f = new File(dir, keyBase + "." + lang + "." + ext);
        // Normalise legacy encodings (windows-1256/1252) to UTF-8 cache,
        // same as OpenSubsClient; raw bytes mojibake in the player.
        byte[] out = SubtitleFetcher.decodeSubtitle(data, lang)
                .getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(out); }
        Guard.count("subs.ok"); Guard.log(Level.INFO, "subs", "downloaded " + lang + " subs (subdl)");
        return new SubtitleFetcher.Sub(Uri.fromFile(f).toString(), lang);
    }

    private static boolean isZip(byte[] d) {
        return d.length > 4 && d[0] == 'P' && d[1] == 'K' && d[2] == 3 && d[3] == 4;
    }

    /** Extract the first subtitle entry of a zip pack; entry names never reach the fs. */
    private static SubtitleFetcher.Sub unzipFirst(File dir, String keyBase, String lang, byte[] data)
            throws Exception {
        ByteArrayOutputStream best = null;
        String bestExt = "srt";
        int prio = 99;
        try (ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String ext = extOf(e.getName(), "");
                int pr = "srt".equals(ext) ? 0 : ("vtt".equals(ext) ? 1 : 2);
                if (pr >= prio) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int n;
                while ((n = zin.read(buf)) != -1) {
                    if (bo.size() + n > MAX_BYTES) break;
                    bo.write(buf, 0, n);
                }
                if (bo.size() > 0) { best = bo; bestExt = ext; prio = pr; }
            }
        }
        if (best == null) return null;
        return downloadToCacheBytes(dir, keyBase, lang, bestExt, best.toByteArray());
    }

    private static final class Resp {
        int code;
        String body = "";
    }

    private static Resp httpGet(String url, int cap) throws Exception {
        byte[] data = httpGetBytesCapped(url, cap);
        Resp r = new Resp();
        Integer code = lastCode.get();
        r.code = code == null ? -1 : code;
        r.body = data == null ? "" : new String(data, StandardCharsets.UTF_8);
        return r;
    }

    private static final ThreadLocal<Integer> lastCode = new ThreadLocal<>();

    private static byte[] httpGetBytes(String url, long deadline) throws Exception {
        if (System.currentTimeMillis() > deadline) return null;
        return httpGetBytesCapped(url, MAX_BYTES);
    }

    private static byte[] httpGetBytesCapped(String url, int cap) throws Exception {
        // NOTE: url may carry the api_key — it is never logged anywhere.
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV v1.0 (Android)");
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            lastCode.set(code);
            if (code != 200) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bo.size() + n > cap) break;
                    bo.write(buf, 0, n);
                }
            }
            return bo.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
