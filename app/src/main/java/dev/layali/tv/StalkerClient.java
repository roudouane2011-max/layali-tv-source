package dev.layali.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Infomir Stalker/MAG portal client: MAC handshake -> bearer token -> channel list.
 * Stream URLs are resolved lazily per channel (get_link), never for the whole list.
 */
public final class StalkerClient {
    private static final String UA = "Mozilla/5.0 (Linux; Android 4.4.2; MAG200 Build) AppleWebKit/537.36";
    private static String token;
    private static String tokenForBase;
    private static final Map<String, String> linkCache = Collections.synchronizedMap(new HashMap<String, String>());

    private StalkerClient() {}

    /** Channel lists are the biggest legitimate body; past this the
     *  portal is broken/hostile and the body is refused whole. */
    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;
    /** Whole-call deadline across redirects (slow portals get room,
     *  a trickling one cannot hold the fetch thread forever). */
    private static final long CALL_DEADLINE_MS = 60_000L;

    private static String httpGet(String url, String mac) throws Exception {
        URL current = new URL(url);
        // Credentials (mac cookie + bearer) travel only while every
        // hop stays on the portal's origin. HttpURLConnection's
        // auto-redirect would forward them to any host the portal
        // (or a MITM on an http portal) names, so redirects are
        // followed manually and a cross-origin hop strips them.
        boolean sendCreds = true;
        long deadline = System.currentTimeMillis() + CALL_DEADLINE_MS;
        for (int hop = 0; ; hop++) {
            if (NetPolicy.deadlineExceeded(deadline,
                    System.currentTimeMillis())) {
                throw new IOException("deadline");
            }
            HttpURLConnection c =
                    (HttpURLConnection) current.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout((int) Math.max(1L, Math.min(15_000L,
                    NetPolicy.remainingMs(deadline,
                            System.currentTimeMillis()))));
            c.setReadTimeout(30_000);
            c.setRequestProperty("User-Agent", UA);
            if (sendCreds) {
                c.setRequestProperty("Cookie", "mac=" + mac);
                if (token != null) {
                    c.setRequestProperty("Authorization",
                            "Bearer " + token);
                }
            }
            try {
                int code = c.getResponseCode();
                if (NetPolicy.isRedirect(code)) {
                    if (hop >= MAX_REDIRECTS) {
                        throw new IOException("redirect-loop");
                    }
                    URL next = NetPolicy.resolveRedirect(current,
                            c.getHeaderField("Location"));
                    if (next == null) {
                        throw new IOException("bad-redirect");
                    }
                    if (!NetPolicy.sameOrigin(current, next)) {
                        sendCreds = false; // stripped from here on
                    }
                    current = next;
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                return readBodyCapped(c, deadline);
            } finally {
                c.disconnect();
            }
        }
    }

    /** Whole body or throw: never a truncated channel list. */
    private static String readBodyCapped(HttpURLConnection c,
                                         long deadline) throws Exception {
        if (c.getContentLengthLong() > MAX_BODY_BYTES) {
            throw new IOException("too-large");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (InputStream in = c.getInputStream()) {
            while (true) {
                long left = NetPolicy.remainingMs(deadline,
                        System.currentTimeMillis());
                if (left <= 0) throw new IOException("deadline");
                c.setReadTimeout((int) Math.max(1L,
                        Math.min(30_000L, left)));
                int n = in.read(buf);
                if (n == -1) break;
                if (out.size() + n > MAX_BODY_BYTES) {
                    throw new IOException("too-large");
                }
                out.write(buf, 0, n);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Reachability probe used by the source editor's Test button. */
    public static void ping(Source s) throws Exception {
        handshake(s);
    }

    private static synchronized void handshake(Source s) throws Exception {
        String portal = s.stalkerPortal() + "|" + Integer.toHexString(s.user.trim().hashCode()); // v1.93 per-account
        if (token != null && portal.equals(tokenForBase)) return;
        token = null;
        String mac = s.user.trim();
        String body = httpGet(s.stalkerPortal() + "?type=stb&action=handshake&JsHttpRequest=1-xmlhttprequest", mac);
        JSONObject js = new JSONObject(body).optJSONObject("js");
        String tok = js == null ? "" : js.optString("token");
        if (tok.isEmpty()) throw new java.io.IOException("handshake");
        token = tok;
        tokenForBase = portal;
        Guard.log(Level.INFO, "stalker", "handshake ok");
    }

    private static JSONObject apiObject(Source s, String query) throws Exception {
        handshake(s);
        String body = httpGet(s.stalkerPortal() + "?" + query, s.user.trim());
        return new JSONObject(body);
    }

    public static List<Channel> fetchChannels(Source s) throws Exception {
        try {
            List<Channel> out = fetchChannelsOnce(s);
            if (!out.isEmpty()) return out;
        } catch (Exception first) {
            // fall through to one re-handshake retry below
        }
        // v1.64: stale token never died — force a fresh handshake once.
        synchronized (StalkerClient.class) { token = null; tokenForBase = null; }
        return fetchChannelsOnce(s);
    }

    private static List<Channel> fetchChannelsOnce(Source s) throws Exception {
        handshake(s);
        Map<String, String> genres = new HashMap<>();
        try {
            JSONObject g = apiObject(s, "type=itv&action=get_genres&JsHttpRequest=1-xmlhttprequest");
            JSONArray ga = g.optJSONArray("js");
            if (ga != null) {
                for (int i = 0; i < ga.length(); i++) {
                    JSONObject o = ga.optJSONObject(i);
                    if (o != null) genres.put(o.optString("id"), o.optString("name"));
                }
            }
        } catch (Exception ignored) {
            // genre names are cosmetic; channel list is the priority
        }
        JSONObject root = apiObject(s, "type=itv&action=get_all_channels&JsHttpRequest=1-xmlhttprequest");
        JSONArray arr = root.optJSONArray("js");
        List<Channel> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            String name = o.optString("name");
            if (id.isEmpty() || name.isEmpty()) continue;
            String gid = o.optString("tv_genre_id");
            if (gid.isEmpty()) gid = o.optString("genre_id");
            if (gid.isEmpty()) gid = o.optString("category_id");
            String group = genres.get(gid);
            if (group == null) group = "";
            out.add(new Channel(name, "stalker://" + id, group, o.optString("logo"), "", "", "", id));
        }
        Guard.log(Level.INFO, "stalker", "channels: " + out.size());
        return out;
    }

    /** Resolve one channel id to a playable http(s) URL (cached per session). */
    public static String resolveStream(Source s, String channelId) throws Exception {
        String cacheKey = s.stalkerPortal() + "|" + Integer.toHexString(s.user.trim().hashCode()) + "|" + channelId;
        String cached = linkCache.get(cacheKey);
        if (cached != null) return cached;
        handshake(s);
        String mac = s.user.trim();
        String[] queries = {
                "type=itv&action=get_link&cmd=" + channelId + "&JsHttpRequest=1-xmlhttprequest",
                "type=itv&action=create_link&cmd=" + channelId + "&JsHttpRequest=1-xmlhttprequest",
        };
        for (String q : queries) {
            try {
                JSONObject root = new JSONObject(httpGet(s.stalkerPortal() + "?" + q, mac));
                JSONObject js = root.optJSONObject("js");
                if (js == null) continue;
                String url = extractHttpUrl(js.optString("cmd"));
                if (url.isEmpty()) url = extractHttpUrl(js.optString("link"));
                if (url.isEmpty()) url = extractHttpUrl(js.optString("url"));
                if (!url.isEmpty()) {
                    linkCache.put(cacheKey, url);
                    return url;
                }
            } catch (Exception ignored) {
                // try the next action variant
            }
        }
        throw new java.io.IOException("no-link-" + channelId);
    }

    /** MAG cmd fields look like "ffmpeg http://host/stream.ts ..." — take the first http token. */
    /** First http(s) token of a Stalker cmd (package-private for the gate). */
    static String extractHttpUrl(String cmd) {
        if (cmd == null) return "";
        for (String tok : cmd.trim().split("\\s+")) {
            if (tok.startsWith("http://") || tok.startsWith("https://")) return tok;
        }
        return "";
    }
}
