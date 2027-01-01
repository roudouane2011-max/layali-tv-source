package dev.layali.tv;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thin-client contract /v1 (THIN-CLIENT-API.md, owner decision
 * 2027-01-01): the home server (layali-catalog, PostgreSQL) carries
 * the index and the decision; this app is UI + player only and the
 * video stays direct from the provider. Lists never carry provider
 * URLs: a thin Channel's url is "thin://<workId>" and only
 * /v1/play resolves it, inside the player, at play time.
 *
 * Bases: home LAN first (the TV is not on Tailscale), Tailscale
 * second. Auth is the existing Supabase session Bearer; per-account
 * isolation is the server's job. Any failure => caller falls back
 * to the local catalogue path unchanged.
 */
public final class ThinClient {
    private ThinClient() {}

    static final String[] BASES = {
            "http://192.168.100.46:3217",
            "http://100.105.80.75:3217",
    };
    private static volatile String base = "";
    private static volatile boolean active;
    private static volatile boolean decided;

    public static boolean active() { return active; }
    public static boolean decided() { return decided; }

    /** workId -> strict alternatives (thin Channels), prefetched async. */
    static final Map<String, List<Channel>> altCache = new ConcurrentHashMap<>();
    /** workId -> episodes JSON from last /v1/play (series). */
    static final Map<String, JSONArray> episodeCache = new ConcurrentHashMap<>();

    private static String token() {
        SbSession s = SbSync.freshSession(false);
        return s != null && s.valid() ? s.accessToken : "";
    }

    private static JSONObject api(String path, String postBody, int timeoutMs) throws Exception {
        String tok = token();
        if (tok.isEmpty()) throw new java.io.IOException("no-session");
        Exception last = null;
        String[] tries = base.isEmpty() ? BASES : new String[]{base};
        for (String b : tries) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(b + path).openConnection();
                c.setConnectTimeout(timeoutMs);
                c.setReadTimeout(timeoutMs);
                c.setRequestProperty("Authorization", "Bearer " + tok);
                c.setRequestProperty("Accept", "application/json");
                if (postBody != null) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.getOutputStream().write(postBody.getBytes(StandardCharsets.UTF_8));
                }
                int code = c.getResponseCode();
                InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                String body = "";
                if (in != null) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    body = new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
                JSONObject j = body.isEmpty() ? new JSONObject() : new JSONObject(body);
                j.put("_http", code);
                if (code == 401) throw new java.io.IOException("thin-401");
                base = b;
                return j;
            } catch (Exception e) {
                last = e;
                if ("thin-401".equals(e.getMessage())) throw e;
            }
        }
        throw last != null ? last : new java.io.IOException("thin-unreachable");
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    static int kindOf(String kind) {
        if ("movie".equals(kind)) return Channel.KIND_MOVIE;
        if ("series".equals(kind)) return Channel.KIND_SERIES;
        return Channel.KIND_LIVE;
    }

    static Channel channelOf(JSONObject it) {
        String id = it.optString("id", "");
        if (id.isEmpty()) return null;
        String name = it.optString("name", "");
        String group = it.optString("group", "");
        String logo = it.optString("logo", "");
        if (logo.isEmpty()) logo = it.optString("backdrop", "");
        Channel c = new Channel(name, "thin://" + id, group, logo,
                "", "", "", "", it.optString("source", ""), "", id);
        c.presetKind(kindOf(it.optString("kind", "live")));
        return c;
    }

    private static void collect(JSONArray arr, Map<String, Channel> into) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            Channel c = channelOf(it);
            if (c != null) into.put(c.thinId, c);
        }
    }

    /**
     * Boot probe + first resident set. Returns the thin resident
     * channels (package hero/rows + first browse page per kind), or
     * null when thin is unavailable (caller runs the local path).
     * Synchronous: call off the UI thread.
     */
    public static List<Channel> bootResident() {
        decided = true;
        try {
            if (!SbSync.signedIn()) {
                Guard.log(Level.INFO, "catalog", "thin: no session, local mode");
                return null;
            }
            JSONObject cap = api("/v1/capabilities", null, 4000);
            if (!cap.optBoolean("thin", false) || cap.optInt("api", 1) != 1) {
                Guard.log(Level.INFO, "catalog", "thin: capabilities not thin, local mode");
                return null;
            }
            Map<String, Channel> into = new LinkedHashMap<>();
            JSONObject pkg = api("/v1/package?device=tv", null, 15000);
            collect(pkg.optJSONArray("hero"), into);
            JSONArray rows = pkg.optJSONArray("rows");
            if (rows != null) for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null) collect(row.optJSONArray("items"), into);
            }
            for (String kind : new String[]{"live", "movie", "series"}) {
                JSONObject b = api("/v1/browse?kind=" + kind + "&limit=120", null, 15000);
                collect(b.optJSONArray("items"), into);
            }
            if (into.isEmpty()) return null;
            active = true;
            Guard.log(Level.INFO, "catalog", "thin ACTIVE base=" + base
                    + " resident=" + into.size() + " rev=" + pkg.optLong("rev", 0));
            return new ArrayList<>(into.values());
        } catch (Exception e) {
            active = false;
            Guard.log(Level.WARN, "catalog", "thin unavailable, local mode: " + e.getMessage());
            return null;
        }
    }

    /** Fetch a browse/search page and union it into the resident set.
     *  Async; onDone runs on the calling thread pool thread. */
    public static void fetchInto(String path, Runnable onDone) {
        if (!active) return;
        new Thread(() -> {
            try {
                JSONObject d = api(path, null, 15000);
                Map<String, Channel> into = new LinkedHashMap<>();
                collect(d.optJSONArray("items"), into);
                if (!into.isEmpty()) unionResident(into.values());
            } catch (Exception e) {
                Guard.log(Level.WARN, "catalog", "thin fetch failed: " + e.getMessage());
            }
            if (onDone != null) onDone.run();
        }).start();
    }

    public static void fetchBrowse(String kind, String cat, String shelf, Runnable onDone) {
        StringBuilder p = new StringBuilder("/v1/browse?kind=").append(kind).append("&limit=120");
        if (cat != null && !cat.isEmpty()) p.append("&cat=").append(enc(cat));
        if (shelf != null && !shelf.isEmpty()) p.append("&shelf=").append(enc(shelf));
        fetchInto(p.toString(), onDone);
    }

    public static void fetchSearch(String q, Runnable onDone) {
        if (q == null || q.trim().length() < 2) return;
        fetchInto("/v1/search?q=" + enc(q.trim()) + "&limit=120", onDone);
    }

    /** Merge thin channels into Catalog.all by thinId (existing wins
     *  for identity, new page items appended), then republish. */
    static synchronized void unionResident(java.util.Collection<Channel> add) {
        List<Channel> cur = Catalog.all();
        Map<String, Channel> byId = new LinkedHashMap<>();
        List<Channel> out = new ArrayList<>(cur.size() + add.size());
        for (Channel c : cur) {
            out.add(c);
            if (!c.thinId.isEmpty()) byId.put(c.thinId, c);
        }
        int added = 0;
        for (Channel c : add) {
            if (!byId.containsKey(c.thinId)) { out.add(c); byId.put(c.thinId, c); added++; }
        }
        if (added > 0) {
            Guard.log(Level.INFO, "catalog", "thin union +" + added + " resident=" + out.size());
            CatalogPublish.publishChannels(out, "");
        }
    }

    /** Strict alternatives for a thin work (cached; empty until prefetched). */
    public static List<Channel> alternatives(Channel c) {
        if (c == null || c.thinId.isEmpty()) return Collections.emptyList();
        List<Channel> l = altCache.get(c.thinId);
        return l != null ? l : Collections.emptyList();
    }

    public static void prefetchAlternatives(Channel c) {
        if (!active || c == null || c.thinId.isEmpty() || altCache.containsKey(c.thinId)) return;
        final String id = c.thinId;
        final int kind = c.kind();
        final String name = c.name, group = c.group, logo = c.logo;
        new Thread(() -> {
            try {
                JSONObject d = api("/v1/item/" + enc(id), null, 15000);
                JSONArray alts = d.optJSONArray("alternatives");
                List<Channel> out = new ArrayList<>();
                if (alts != null) for (int i = 0; i < alts.length(); i++) {
                    JSONObject a = alts.optJSONObject(i);
                    if (a == null) continue;
                    String altId = a.optString("id", "");
                    if (altId.isEmpty()) continue;
                    Channel ch = new Channel(name, "thin://" + id + "?alt=" + altId,
                            a.optString("group", group), logo, "", "", "", "",
                            a.optString("source", ""), "", id);
                    ch.presetKind(kind);
                    out.add(ch);
                }
                altCache.put(id, out);
                Guard.log(Level.INFO, "catalog", "thin alternatives=" + out.size());
            } catch (Exception e) {
                Guard.log(Level.WARN, "catalog", "thin item failed: " + e.getMessage());
            }
        }).start();
    }

    /**
     * Resolve thin://<id>[?alt=<altId>] to the provider URL via
     * /v1/play. Synchronous: player resolve thread only. Throws with
     * the server's Arabic message on 409 cooldown / refusal.
     */
    public static String resolvePlay(String marker) throws Exception {
        String rest = marker.substring("thin://".length());
        String id = rest, alt = "";
        int q = rest.indexOf("?alt=");
        if (q >= 0) { id = rest.substring(0, q); alt = rest.substring(q + 5); }
        StringBuilder p = new StringBuilder("/v1/play?id=").append(enc(id));
        if (!alt.isEmpty()) p.append("&altId=").append(enc(alt));
        JSONObject d = api(p.toString(), null, 30000);
        if (!d.optBoolean("ok", false) || d.optString("url", "").isEmpty()) {
            String msg = d.optString("message", "");
            throw new java.io.IOException(msg.isEmpty()
                    ? "السيرفر لم يرجع رابط تشغيل" : msg);
        }
        JSONArray eps = d.optJSONArray("episodes");
        if (eps != null && eps.length() > 0) episodeCache.put(id, eps);
        // Alternatives ride the play response too: cache them so the
        // player's server list is strict and same-work only.
        JSONArray alts = d.optJSONArray("alternatives");
        if (alts != null && alts.length() > 0 && !altCache.containsKey(id)) {
            List<Channel> out = new ArrayList<>();
            for (int i = 0; i < alts.length(); i++) {
                JSONObject a = alts.optJSONObject(i);
                if (a == null) continue;
                String altId = a.optString("id", "");
                if (altId.isEmpty()) continue;
                Channel ch = new Channel(a.optString("label", d.optString("source", "")),
                        "thin://" + id + "?alt=" + altId, "", "", "", "", "", "",
                        a.optString("label", ""), "", id);
                out.add(ch);
            }
            if (!out.isEmpty()) altCache.put(id, out);
        }
        Guard.log(Level.INFO, "player", "thin play resolved kind="
                + d.optString("kind", "") + " source=" + d.optString("source", ""));
        return d.optString("url", "");
    }

    /** Report a provider refusal (456 etc.) so the cooldown is
     *  central across TV/phone/PC. Fire and forget. */
    public static void reportRefusal(String marker, int http) {
        if (!active || marker == null || !marker.startsWith("thin://")) return;
        String rest = marker.substring("thin://".length());
        String id = rest, alt = "";
        int q = rest.indexOf("?alt=");
        if (q >= 0) { id = rest.substring(0, q); alt = rest.substring(q + 5); }
        final String body = "{\"id\":\"" + id + "\",\"altId\":\"" + alt
                + "\",\"http\":" + http + "}";
        new Thread(() -> {
            try {
                JSONObject d = api("/v1/play/report", body, 10000);
                Guard.log(Level.WARN, "player", "thin report http=" + http
                        + " cooldownUntil=" + d.optLong("cooldownUntil", 0));
            } catch (Exception e) {
                Guard.log(Level.WARN, "player", "thin report failed: " + e.getMessage());
            }
        }).start();
    }
}
