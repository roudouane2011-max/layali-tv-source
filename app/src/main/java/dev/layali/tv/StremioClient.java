package dev.layali.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Stremio addon client: manifest -> catalogs -> metas -> streams (plain HTTP REST, no SDK).
 * Direct http(s) streams play as-is; torrent (infoHash) streams resolve
 * through TorrentEngine in the direct flavour only (owner 2027-01-01).
 */
public final class StremioClient {
    private StremioClient() {}

    private static String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android; Stremio)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                    if (sb.length() > 20_000_000) throw new IOException("size");
                }
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    /** URL-encoded path segment (package-private for the gate). */
    static String encPath(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20"); }
        catch (Exception e) { return ""; }
    }

    private static JSONObject fetchManifest(Source s) throws Exception {
        return new JSONObject(httpGet(s.stremioBase() + "/manifest.json"));
    }

    /** All catalog entries of the addon manifest as pseudo-channels (url = stremio://type/id). */
    public static List<Channel> fetchCatalogChannels(Source s) throws Exception {
        JSONObject man = fetchManifest(s);
        JSONArray catalogs = man.optJSONArray("catalogs");
        List<Channel> out = new ArrayList<>();
        if (catalogs == null) return out;
        Set<String> seen = new HashSet<>();
        int used = 0;
        for (int i = 0; i < catalogs.length() && used < 6; i++) {
            JSONObject cat = catalogs.optJSONObject(i);
            if (cat == null) continue;
            String type = cat.optString("type");
            String cid = cat.optString("id");
            String cname = cat.optString("name");
            if (type.isEmpty() || cid.isEmpty()) continue;
            used++;
            try {
                String url = s.stremioBase() + "/catalog/" + encPath(type) + "/" + encPath(cid) + ".json";
                JSONObject resp = new JSONObject(httpGet(url));
                JSONArray metas = resp.optJSONArray("metas");
                if (metas == null) continue;
                for (int j = 0; j < metas.length(); j++) {
                    JSONObject m = metas.optJSONObject(j);
                    if (m == null) continue;
                    String mid = m.optString("id");
                    String mname = m.optString("name");
                    if (mid.isEmpty() || mname.isEmpty()) continue;
                    String marker = "stremio://" + type + "/" + mid;
                    if (!seen.add(marker)) continue;
                    out.add(new Channel(mname, marker, cname, m.optString("poster"), "", "", "", mid));
                }
            } catch (Exception e) {
                Guard.log(Level.WARN, "stremio", "catalog " + cid + " failed: " + e.getClass().getSimpleName());
            }
        }
        Guard.log(Level.INFO, "stremio", "catalog items: " + out.size());
        return out;
    }

    private static final Map<String, List<String>> STREAM_CACHE = Collections.synchronizedMap(new HashMap<String, List<String>>());
    private static final Map<String, Integer> STREAM_INDEX = Collections.synchronizedMap(new HashMap<String, Integer>());
    private static final Map<String, List<SubtitleFetcher.Sub>> STREAM_SUBS = Collections.synchronizedMap(new HashMap<String, List<SubtitleFetcher.Sub>>());

    /** External subtitles the addon attached to a resolved stream URL (may be empty). */
    public static List<SubtitleFetcher.Sub> subsForStream(String streamUrl) {
        if (streamUrl == null) return new ArrayList<>();
        synchronized (STREAM_SUBS) {
            List<SubtitleFetcher.Sub> l = STREAM_SUBS.get(streamUrl);
            return l == null ? new ArrayList<>() : new ArrayList<>(l);
        }
    }

    /**
     * Resolve a stremio://type/id marker to a direct http stream, rotating through the
     * addon's stream list on every call (retries then try the next mirror instead of
     * hammering one dead/403 URL).
     */
    public static String resolveStreamUrl(Source s, String marker) throws Exception {
        List<String> urls;
        synchronized (STREAM_CACHE) { urls = STREAM_CACHE.get(marker); }
        if (urls == null) {
            String rest = marker.startsWith("stremio://") ? marker.substring("stremio://".length()) : marker;
            int slash = rest.indexOf('/');
            if (slash < 0) throw new IOException("bad-marker");
            String type = rest.substring(0, slash);
            String id = rest.substring(slash + 1);
            // Try the catalogued type first, then common alternates: live addons
            // sometimes catalogue under one type but serve streams under another
            // (measured "no-stream" failures otherwise leave playable channels dead).
            urls = new ArrayList<>();
            boolean torrentOnly = false;
            String torrentHash = null;
            int torrentFileIdx = -1;
            java.util.List<String> torrentTrackers = new java.util.ArrayList<>();
            java.util.LinkedHashSet<String> candTypes = new java.util.LinkedHashSet<>();
            candTypes.add(type);
            candTypes.add("tv");
            candTypes.add("movie");
            candTypes.add("series");
            candTypes.add("channel");
            for (String tp : candTypes) {
                try {
                    String url = s.stremioBase() + "/stream/" + encPath(tp) + "/" + encPath(id) + ".json";
                    JSONObject resp = new JSONObject(httpGet(url));
                    JSONArray streams = resp.optJSONArray("streams");
                    if (streams == null) continue;
                    List<String> found = new ArrayList<>();
                    for (int i = 0; i < streams.length(); i++) {
                        JSONObject st = streams.optJSONObject(i);
                        if (st == null) continue;
                        String u = st.optString("url");
                        if (u.startsWith("http://") || u.startsWith("https://")) {
                            found.add(u);
                            JSONArray subsArr = st.optJSONArray("subtitles");
                            if (subsArr != null) {
                                List<SubtitleFetcher.Sub> sl = new ArrayList<>();
                                for (int j = 0; j < subsArr.length(); j++) {
                                    JSONObject so = subsArr.optJSONObject(j);
                                    if (so == null) continue;
                                    String su = so.optString("url");
                                    if (su.startsWith("http://") || su.startsWith("https://")) {
                                        sl.add(new SubtitleFetcher.Sub(su,
                                                SubtitleFetcher.normLang(so.optString("lang", ""))));
                                    }
                                }
                                if (!sl.isEmpty()) {
                                    synchronized (STREAM_SUBS) { STREAM_SUBS.put(u, sl); }
                                }
                            }
                        } else if (st.has("infoHash")) {
                            torrentOnly = true;
                            if (torrentHash == null) {
                                torrentHash = st.optString("infoHash");
                                torrentFileIdx = st.optInt("fileIdx", -1);
                                JSONArray srcs = st.optJSONArray("sources");
                                if (srcs != null) for (int k = 0; k < srcs.length(); k++) {
                                    String sv = srcs.optString(k);
                                    if (sv.startsWith("tracker:")) torrentTrackers.add(sv.substring(8));
                                }
                            }
                        }
                    }
                    if (!found.isEmpty()) {
                        urls = found;
                        break;
                    }
                } catch (Exception ignored) {
                    // type not served by this addon: try the next candidate
                }
            }
            if (urls.isEmpty() && torrentHash != null && !torrentHash.isEmpty()) {
                // Direct flavour: local torrent engine serves the file over
                // 127.0.0.1 HTTP. Play stub throws torrent-only (honest).
                urls = new java.util.ArrayList<>();
                urls.add(TorrentEngine.resolve(torrentHash, torrentFileIdx, torrentTrackers));
            }
            if (urls.isEmpty()) throw new IOException(torrentOnly ? "torrent-only" : "no-stream");
            synchronized (STREAM_CACHE) { STREAM_CACHE.put(marker, urls); }
            Guard.log(Level.INFO, "stremio", "streams for " + id + ": " + urls.size() + " http");
        }
        int idx;
        synchronized (STREAM_INDEX) {
            Integer cur = STREAM_INDEX.get(marker);
            idx = cur == null ? 0 : cur;
            STREAM_INDEX.put(marker, idx + 1);
        }
        return urls.get(idx % urls.size());
    }

    public static final class MetaEpisode {
        public String id, title;
        public int season, episode;
    }

    /** Series meta -> episode list (videos[]), for the series detail page. */
    public static List<MetaEpisode> fetchMetaEpisodes(Source s, String seriesId) throws Exception {
        String url = s.stremioBase() + "/meta/series/" + encPath(seriesId) + ".json";
        JSONObject meta = new JSONObject(httpGet(url)).optJSONObject("meta");
        List<MetaEpisode> out = new ArrayList<>();
        if (meta == null) return out;
        JSONArray videos = meta.optJSONArray("videos");
        if (videos == null) return out;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject v = videos.optJSONObject(i);
            if (v == null) continue;
            MetaEpisode ep = new MetaEpisode();
            ep.id = v.optString("id");
            ep.title = v.optString("title");
            ep.season = v.optInt("season");
            ep.episode = v.optInt("episode");
            if (!ep.id.isEmpty()) out.add(ep);
        }
        return out;
    }
}
