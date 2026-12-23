package dev.layali.tv;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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
 * Universal subtitles via OpenSubtitles (REST v1): search by title (+year, and
 * season/episode for series), download the best file per preferred language and
 * cache it on disk. Works for movies/series from ANY source (Xtream, M3U,
 * Stremio) because it keys off the title, not the stream host.
 *
 * Requires the user's free OpenSubtitles API key + account (Settings fields).
 * Downloaded files are cached under cacheDir/subs keyed by title+year+lang, so
 * repeat plays of the same title are instant and work offline.
 */
public final class OpenSubsClient {
    // Current official API host (api.opensubtitles.com, Kong gateway returning JSON).
    // The legacy .org host 301-redirects to www, which sits behind an anti-bot
    // challenge (HTML 401) that rejects every programmatic login before credentials
    // are even checked — switching hosts removes that wall entirely.
    private static final String BASE = "https://api.opensubtitles.com/api/v1";
    private static final long BUDGET_MS = 9000;

    private OpenSubsClient() {}

    public static boolean configured() {
        String k = StoreSession.accountPref("os_api_key");
        String u = StoreSession.accountPref("os_user");
        String p = StoreSession.accountPref("os_pass");
        return k != null && !k.trim().isEmpty()
                && u != null && !u.trim().isEmpty()
                && p != null && !p.isEmpty();
    }

    static final class Parsed { // shared with SubDlClient (same title parsing)
        String title = "";
        int year = -1, season = -1, episode = -1;
    }

    /** Parse search title/year/season/episode from a channel name (+ series group). */
    static Parsed parse(String name, String group) {
        Parsed p = new Parsed();
        String n = name == null ? "" : name;
        // Season/episode: S<season>E<episode> anywhere in the name.
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c != 'S' && c != 's') continue;
            int j = i + 1, s = 0, sd = 0;
            while (j < n.length() && Character.isDigit(n.charAt(j)) && sd < 2) { s = s * 10 + (n.charAt(j) - '0'); j++; sd++; }
            if (sd == 0 || j >= n.length() || (n.charAt(j) != 'E' && n.charAt(j) != 'e')) continue;
            j++;
            int e = 0, ed = 0;
            while (j < n.length() && Character.isDigit(n.charAt(j)) && ed < 3) { e = e * 10 + (n.charAt(j) - '0'); j++; ed++; }
            if (ed > 0) { p.season = s; p.episode = e; break; }
        }
        // Year: first plausible 4-digit run.
        for (int i = 0; i + 4 <= n.length(); i++) {
            if (!Character.isDigit(n.charAt(i))) continue;
            int y = 0;
            boolean four = true;
            for (int k = 0; k < 4; k++) {
                char c = n.charAt(i + k);
                if (!Character.isDigit(c)) { four = false; break; }
                y = y * 10 + (c - '0');
            }
            if (four && y >= 1900 && y <= 2099) { p.year = y; break; }
        }
        String base = (p.season > 0 && group != null && !group.trim().isEmpty()) ? group : n;
        p.title = cleanTitle(base);
        return p;
    }

    private static String cleanTitle(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        // Drop bracketed segments, turn separators into spaces.
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[' || c == '(' || c == '{') { depth++; continue; }
            if (c == ']' || c == ')' || c == '}') { if (depth > 0) depth--; continue; }
            if (depth > 0) continue;
            if (Character.isLetterOrDigit(c)) b.append(c);
            else b.append(' ');
        }
        StringBuilder out = new StringBuilder();
        for (String t : b.toString().trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            String lt = t.toLowerCase(Locale.ROOT);
            if (isJunkToken(lt)) continue;
            if (out.length() > 0) out.append(' ');
            out.append(t);
        }
        return out.toString().trim();
    }

    private static boolean isJunkToken(String lt) {
        switch (lt) {
            case "1080p": case "2160p": case "720p": case "480p": case "360p":
            case "4k": case "fhd": case "uhd": case "hd": case "sd":
            case "webrip": case "bluray": case "web-dl": case "webdl": case "hdtv":
            case "x264": case "x265": case "hevc": case "avc": case "aac": case "dts":
            case "remux": case "proper": case "dl": case "multi": case "vostfr":
                return true;
            default:
                return false;
        }
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    private static final class Resp {
        int code;
        String body = "";
        byte[] bytes = new byte[0];
    }

    private static int effectivePort(URL u) {
        return u.getPort() >= 0 ? u.getPort() : u.getDefaultPort();
    }

    private static boolean sameOrigin(URL a, URL b) {
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    private static Resp http(String method, String url, String token, String jsonBody) throws Exception {
        return http(method, url, token, jsonBody, StoreSession.accountPref("os_api_key"));
    }

    private static Resp http(String method, String url, String token, String jsonBody, String apiKey) throws Exception {
        String m = method;
        String u = url;
        String body = jsonBody;
        String curApiKey = apiKey;
        String curToken = token;
        // Manual redirect handling: automatic following would turn a redirected
        // POST (login/download) into a body-less GET. Re-issue the same request
        // instead (303 alone switches to GET, per HTTP semantics).
        // Credentials (Api-Key, Bearer, and a body that may carry the
        // account password) must NEVER follow a redirect to a different
        // origin, and https must never downgrade to http.
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(m);
            if (curApiKey != null && !curApiKey.isEmpty()) {
                c.setRequestProperty("Api-Key", curApiKey);
            }
            c.setRequestProperty("User-Agent", "LayaliTV v1.0");
            c.setRequestProperty("Accept", "application/json");
            if (curToken != null && !curToken.isEmpty()) {
                c.setRequestProperty("Authorization", "Bearer " + curToken);
            }
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            Resp r = new Resp();
            r.code = c.getResponseCode();
            if ((r.code == 301 || r.code == 302 || r.code == 303 || r.code == 307 || r.code == 308) && hop < 5) {
                String loc = c.getHeaderField("Location");
                InputStream err = c.getErrorStream();
                if (err != null) err.close();
                c.disconnect();
                if (loc != null && !loc.isEmpty()) {
                    URL from = new URL(u);
                    URL next = new URL(from, loc);
                    if ("https".equalsIgnoreCase(from.getProtocol())
                            && !"https".equalsIgnoreCase(next.getProtocol())) {
                        throw new java.io.IOException(
                                "redirect https downgrade blocked");
                    }
                    if (!sameOrigin(from, next)) {
                        // Different host/port/scheme: strip credentials.
                        // A request body (login password, file_id) is
                        // never re-sent cross-origin at all.
                        if (body != null && r.code != 303) {
                            throw new java.io.IOException(
                                    "cross-host redirect with body blocked");
                        }
                        curApiKey = "";
                        curToken = null;
                    }
                    u = next.toString();
                    if (r.code == 303) { m = "GET"; body = null; }
                    continue;
                }
            }
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bo.size() + n > 6_000_000) break;
                    bo.write(buf, 0, n);
                }
                r.bytes = bo.toByteArray();
                r.body = new String(r.bytes, StandardCharsets.UTF_8);
            }
            c.disconnect();
            return r;
        }
        throw new java.io.IOException("too many redirects");
    }

    /** Login with explicit credentials (no pref writes); returns the fresh token. */
    private static String loginWith(String apiKey, String user, String pass) throws Exception {
        JSONObject body = new JSONObject()
                .put("username", user)
                .put("password", pass);
        Resp r = http("POST", BASE + "/login", null, body.toString(), apiKey);
        if (r.code != 200) {
            // Distinguish a real credential rejection (JSON) from an anti-bot HTML
            // challenge page, so the user gets an actionable error instead of "401".
            String low = r.body == null ? "" : r.body.toLowerCase(Locale.ROOT);
            boolean bot = low.contains("<!doctype") || low.contains("<html")
                    || low.contains("anubis") || low.contains("making sure you");
            throw new java.io.IOException("OS-login HTTP " + r.code + (bot ? " bot-check" : ""));
        }
        String tok = new JSONObject(r.body).optString("token", "");
        if (tok.isEmpty()) throw new java.io.IOException("OS-login empty token");
        return tok;
    }

    private static String login() throws Exception {
        String cached = StoreSession.accountPref("os_token");
        if (cached != null && !cached.isEmpty()) return cached;
        String tok = loginWith(StoreSession.accountPref("os_api_key"),
                StoreSession.accountPref("os_user"), StoreSession.accountPref("os_pass"));
        StoreSession.putAccountPref("os_token", tok);
        return tok;
    }

    /** Live connection proof for Settings: fresh login; null on success, safe error text (HTTP code only) otherwise. */
    public static String testConnection() {
        if (!configured()) return "not configured";
        StoreSession.putAccountPref("os_token", "");
        return testConnection(StoreSession.accountPref("os_api_key"),
                StoreSession.accountPref("os_user"), StoreSession.accountPref("os_pass"));
    }

    /**
     * Safe-save proof: log in with CANDIDATE credentials without touching the stored
     * ones. On success only the token is stored (caller then persists the credentials
     * it just proved); on failure the previously working credentials stay intact.
     */
    public static String testConnection(String apiKey, String user, String pass) {
        if (apiKey == null || apiKey.trim().isEmpty()
                || user == null || user.trim().isEmpty()
                || pass == null || pass.isEmpty()) {
            return "not configured";
        }
        try {
            String tok = loginWith(apiKey.trim(), user.trim(), pass);
            StoreSession.putAccountPref("os_token", tok);
            return null;
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "test connection failed: " + m);
            return m;
        }
    }

    /** Fetch (or load from disk cache) one subtitle per preferred language for a title. */
    public static List<SubtitleFetcher.Sub> fetchFor(Context ctx, String channelName,
                                                     String group, String[] langs) {
        List<SubtitleFetcher.Sub> out = new ArrayList<>();
        try {
            Parsed p = parse(channelName, group);
            if (p.title.isEmpty()) return out;
            long deadline = System.currentTimeMillis() + BUDGET_MS;
            File dir = new File(ctx.getCacheDir(), "subs");
            dir.mkdirs();
            String keyBase = sanitize(p.title) + "_" + p.year
                    + (p.season > 0 ? "_s" + p.season + "e" + p.episode : "");
            boolean conf = configured();
            String token = null;
            boolean triedRelogin = false;
            for (String rawLang : langs) {
                if (out.size() >= 3 || System.currentTimeMillis() > deadline) break;
                if (rawLang == null || rawLang.isEmpty()) continue;
                // Normalized code is the cache-key language component,
                // so "Arabic" and "ar" share one entry and ar/en/fr
                // can never collide.
                String lang = SubtitleFetcher.normLang(rawLang);
                if (lang.isEmpty()) continue;
                File cached = findCached(dir, keyBase, lang);
                if (cached != null) {
                    out.add(new SubtitleFetcher.Sub(Uri.fromFile(cached).toString(), lang));
                    continue;
                }
                if (!conf) continue;
                try {
                    if (token == null) token = login();
                    SubtitleFetcher.Sub sub = downloadOne(dir, keyBase, p, lang, token, deadline);
                    if (sub != null) out.add(sub);
                } catch (Exception e) {
                    String m = e.getMessage() == null ? "" : e.getMessage();
                    Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "fetch " + lang + " failed: " + m);
                    if (m.contains("401") && !triedRelogin) {
                        triedRelogin = true;
                        StoreSession.putAccountPref("os_token", "");
                        try {
                            token = login();
                            SubtitleFetcher.Sub sub = downloadOne(dir, keyBase, p, lang, token, deadline);
                            if (sub != null) out.add(sub);
                        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
                    }
                }
            }
        } catch (Exception e) {
            Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "opensubtitles fetch failed: " + e.getClass().getSimpleName());
        }
        return out;
    }

    private static File findCached(File dir, String keyBase, String lang) {
        // Language is part of the cache key. The old unlabeled
        // "<key>.srt" fallback served whatever language happened to
        // be cached first for EVERY requested language, mislabeled.
        for (String ext : new String[]{".srt", ".vtt", ".ass"}) {
            File f = new File(dir, keyBase + "." + lang + ext);
            if (f.exists() && f.length() > 0) return f;
        }
        return null;
    }

    private static SubtitleFetcher.Sub downloadOne(File dir, String keyBase, Parsed p,
                                                   String lang, String token,
                                                   long deadline) throws Exception {
        StringBuilder u = new StringBuilder(BASE + "/subtitles?languages=" + enc(lang)
                + "&query=" + enc(p.title) + "&order_by=download_count&order_direction=desc");
        if (p.year > 0) u.append("&year=").append(p.year);
        if (p.season > 0) u.append("&season_number=").append(p.season).append("&episode_number=").append(p.episode);
        Resp sr = http("GET", u.toString(), token, null);
        if (sr.code == 401) throw new java.io.IOException("HTTP 401");
        if (sr.code != 200) {
            Guard.count("subs.fail"); Guard.log(Level.WARN, "subs", "search HTTP " + sr.code);
            return null;
        }
        JSONArray data = new JSONObject(sr.body).optJSONArray("data");
        if (data == null || data.length() == 0) return null;
        long fileId = -1;
        for (int i = 0; i < data.length() && fileId < 0; i++) {
            JSONObject attrs = data.optJSONObject(i) == null ? null : data.optJSONObject(i).optJSONObject("attributes");
            if (attrs == null) continue;
            JSONArray files = attrs.optJSONArray("files");
            if (files != null && files.length() > 0) {
                fileId = files.optJSONObject(0).optLong("file_id", -1);
            }
        }
        if (fileId < 0 || System.currentTimeMillis() > deadline) return null;
        JSONObject dlBody = new JSONObject().put("file_id", fileId);
        Resp dr = http("POST", BASE + "/download", token, dlBody.toString());
        if (dr.code == 401) throw new java.io.IOException("HTTP 401");
        if (dr.code != 200) return null;
        JSONObject dl = new JSONObject(dr.body);
        String link = dl.optString("link", "");
        String fname = dl.optString("file_name", "sub.srt");
        if (link.isEmpty()) return null;
        // The download link is a different host: send NO Api-Key and
        // NO Bearer token with it (empty key = header omitted).
        Resp fr = http("GET", link, null, null, "");
        if (fr.code != 200 || fr.bytes.length == 0) return null;
        // Decode BOM/UTF-8 vs windows-1256/1252 correctly, then store
        // as UTF-8, which is what the player's subtitle parser reads.
        String subText = SubtitleFetcher.decodeSubtitle(fr.bytes, lang);
        if (subText.isEmpty()) return null;
        String ext = ".srt";
        String low = fname.toLowerCase(Locale.ROOT);
        if (low.endsWith(".ass")) ext = ".ass";
        else if (low.endsWith(".vtt")) ext = ".vtt";
        File f = new File(dir, keyBase + "." + lang + ext);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(subText.getBytes(StandardCharsets.UTF_8));
        }
        Guard.count("subs.ok"); Guard.log(Level.INFO, "subs", "downloaded " + lang + " subs");
        return new SubtitleFetcher.Sub(Uri.fromFile(f).toString(), lang);
    }

    static String sanitize(String s) { // shared with SubDlClient (same cache naming)
        String t = s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\u0600-\\u06FF]+", "_");
        while (t.startsWith("_")) t = t.substring(1);
        while (t.endsWith("_")) t = t.substring(0, t.length() - 1);
        return t.isEmpty() ? "title" : t;
    }
}
