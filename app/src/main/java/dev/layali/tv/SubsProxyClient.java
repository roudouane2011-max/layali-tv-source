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

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * v1.152: subtitle proxy on the owner's server
 * (api.elgoleadevl.com/layali/subs). Provider keys live ONLY in the
 * server env — never in the APK. The proxy merges SubDL (when its
 * key is set on the server) with the keyless OpenSubtitles-v3
 * upstream, Arabic first, and streams file bytes back through its
 * own /file endpoint so no key ever reaches the device.
 *
 * Order is adjustable in Settings ("subsproxy"): 0 proxy first
 * (default), 1 my keys first, 2 proxy only, 3 proxy off.
 */
public final class SubsProxyClient {
    static final String BASE = "https://api.elgoleadevl.com/layali/subs";
    private static final long BUDGET_MS = 14000;
    private static final int MAX_FILES = 12;
    private static final int MAX_BYTES = 8_000_000;

    public static final int MODE_PROXY_FIRST = 0;
    public static final int MODE_KEYS_FIRST = 1;
    public static final int MODE_PROXY_ONLY = 2;
    public static final int MODE_PROXY_OFF = 3;

    private SubsProxyClient() {}

    public static int mode() {
        try {
            int m = StoreSettings.settingInt("subsproxy", MODE_PROXY_FIRST);
            return (m < 0 || m > 3) ? MODE_PROXY_FIRST : m;
        } catch (Exception e) {
            return MODE_PROXY_FIRST;
        }
    }

    public static boolean enabled() { return mode() != MODE_PROXY_OFF; }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    /**
     * v1.153: IMDb identity for a title via the owner's proxy (the
     * search response carries it). Lets Stremio addons be invoked by
     * work identity even when the title was opened from M3U/Xtream.
     * Returns "" when unresolved. Background thread only.
     */
    public static String imdbFor(String channelName, String group) {
        try {
            OpenSubsClient.Parsed p = OpenSubsClient.parse(channelName, group);
            if (p.title.isEmpty()) return "";
            String u = BASE + "/search?title=" + enc(p.title)
                    + "&langs=ar"
                    + (p.year > 0 ? "&year=" + p.year : "")
                    + (p.season > 0
                            ? "&season=" + p.season + "&episode=" + p.episode
                            : "");
            Resp r = httpGet(u, 2_000_000);
            if (r.code != 200) return "";
            String imdb = new JSONObject(r.body).optString("imdb", "");
            return imdb.matches("tt\\d+") ? imdb : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** Parsed season/episode suffix for a Stremio series id, "" for movies. */
    public static String episodeSuffix(String channelName, String group) {
        try {
            OpenSubsClient.Parsed p = OpenSubsClient.parse(channelName, group);
            return p.season > 0 ? ":" + p.season + ":" + p.episode : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** All proxy candidates for the preferred languages, downloaded
     *  to the shared subs cache, Arabic (viewer order) first. */
    public static List<SubtitleFetcher.Sub> fetchFor(Context ctx,
            String channelName, String group, String[] langs) {
        List<SubtitleFetcher.Sub> out = new ArrayList<>();
        if (!enabled() || langs == null || langs.length == 0) return out;
        try {
            OpenSubsClient.Parsed p = OpenSubsClient.parse(channelName, group);
            if (p.title.isEmpty()) return out;
            long deadline = System.currentTimeMillis() + BUDGET_MS;
            StringBuilder lb = new StringBuilder();
            for (String l : langs) {
                String n = SubtitleFetcher.normLang(l);
                if (n.isEmpty()) continue;
                if (lb.length() > 0) lb.append(',');
                lb.append(n);
            }
            if (lb.length() == 0) return out;
            String u = BASE + "/search?title=" + enc(p.title)
                    + "&langs=" + enc(lb.toString())
                    + (p.year > 0 ? "&year=" + p.year : "")
                    + (p.season > 0
                            ? "&season=" + p.season + "&episode=" + p.episode
                            : "");
            Resp r = httpGet(u, 2_000_000);
            if (r.code != 200) {
                Guard.count("subs.fail");
                Guard.log(Level.WARN, "subs", "proxy search HTTP " + r.code);
                return out;
            }
            JSONArray subs = new JSONObject(r.body).optJSONArray("subtitles");
            if (subs == null) return out;
            File dir = new File(ctx.getCacheDir(), "subs");
            dir.mkdirs();
            String keyBase = OpenSubsClient.sanitize(p.title) + "_" + p.year
                    + (p.season > 0 ? "_s" + p.season + "e" + p.episode : "");
            int idx = 0;
            for (int i = 0; i < subs.length() && out.size() < MAX_FILES; i++) {
                if (System.currentTimeMillis() > deadline) break;
                JSONObject it = subs.optJSONObject(i);
                if (it == null) continue;
                String lang = SubtitleFetcher.normLang(it.optString("lang", ""));
                String path = it.optString("url", "");
                // Only our own proxy file endpoint is ever fetched.
                if (lang.isEmpty() || !path.startsWith("/layali/subs/file?")) {
                    continue;
                }
                idx++;
                File f = new File(dir, keyBase + "." + lang + ".p" + idx + ".srt");
                if (f.exists() && f.length() > 0) {
                    out.add(new SubtitleFetcher.Sub(
                            Uri.fromFile(f).toString(), lang));
                    continue;
                }
                Resp fr = httpGet(BASE.replace("/layali/subs", "") + path,
                        MAX_BYTES);
                if (fr.code != 200 || fr.bytes.length == 0) continue;
                String text = SubtitleFetcher.decodeSubtitle(fr.bytes, lang);
                if (text.isEmpty()) continue;
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(text.getBytes(StandardCharsets.UTF_8));
                }
                Guard.count("subs.ok");
                out.add(new SubtitleFetcher.Sub(
                        Uri.fromFile(f).toString(), lang));
            }
            if (!out.isEmpty()) {
                Guard.log(Level.INFO, "subs",
                        "proxy downloaded " + out.size() + " subs");
            }
        } catch (Exception e) {
            Guard.count("subs.fail");
            Guard.log(Level.WARN, "subs", "proxy fetch failed: "
                    + e.getClass().getSimpleName());
        }
        return out;
    }

    private static final class Resp {
        int code; String body = ""; byte[] bytes = new byte[0];
    }

    private static Resp httpGet(String url, int maxBytes) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(10000);
        c.setRequestProperty("X-Layali-App", "layali-tv/1");
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code >= 200 && r.code < 300
                ? c.getInputStream() : c.getErrorStream();
        if (in != null) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > maxBytes) break;
            }
            in.close();
            r.bytes = bos.toByteArray();
            r.body = new String(r.bytes, StandardCharsets.UTF_8);
        }
        c.disconnect();
        return r;
    }

    static String modeName(int m, Locale loc) {
        boolean ar = loc != null && "ar".equals(loc.getLanguage());
        switch (m) {
            case MODE_KEYS_FIRST: return ar ? "مفاتيحي أولًا" : "My keys first";
            case MODE_PROXY_ONLY: return ar ? "البروكسي فقط" : "Proxy only";
            case MODE_PROXY_OFF: return ar ? "إيقاف البروكسي" : "Proxy off";
            default: return ar ? "البروكسي أولًا" : "Proxy first";
        }
    }
}
