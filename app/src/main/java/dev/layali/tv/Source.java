package dev.layali.tv;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.Locale;

/** The user's playlist source (M3U, Xtream, Stremio addon, or Stalker portal). Pure Java. */
public final class Source {
    public static final int M3U = 0, XTREAM = 1, STREMIO = 2, STALKER = 4;
    /** Built-in free catalogue / radio (point 3); virtual, never stored or synced. */
    public static final int FREE = 5;
    /** Removed in phase 0 (2026-12-14): value kept so stored legacy rows never shift type meaning. */
    public static final int REMOVED_TYPE_3 = 3;

    public int type = M3U;
    public boolean enabled = true;
    /** Per-source content selection: which kinds this source may contribute to the unified catalogue. */
    public boolean showLive = true, showMovies = true, showSeries = true;
    /** When true, this source's adult (+18) items stay visible even if the global adult filter is on. */
    public boolean allowAdult = false;
    public String name = "", url = "", host = "", user = "", pass = "", epgUrl = "";
    /** Stable cross-device identity for sync merge (never shown; "" on legacy rows until migrated). */
    public String sid = "";
    /** Last content-mutation time (ms) of this source; decides per-source last-write-wins sync. */
    public long updatedAt = 0;

    private static boolean isHttp(String s) {
        if (s == null) return false;
        String u = s.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    public boolean valid() {
        if (type == M3U || type == STREMIO || type == FREE) {
            return isHttp(url);
        }
        if (type == STALKER) {
            // host = portal URL, user = MAC address (no password unless the panel sets one)
            return !host.trim().isEmpty() && !user.trim().isEmpty();
        }
        return !host.trim().isEmpty() && !user.trim().isEmpty() && !pass.isEmpty();
    }

    /** Xtream server base (scheme + host[:port]), "" for M3U sources. */
    public String xtreamBase() {
        if (type == M3U || type == STREMIO) return "";
        String h = host.trim();
        if (!h.toLowerCase(Locale.ROOT).startsWith("http")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** Stremio addon base URL (no trailing slash, no manifest.json suffix). */
    public String stremioBase() {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.toLowerCase(Locale.ROOT).endsWith("/manifest.json")) {
            u = u.substring(0, u.length() - "/manifest.json".length());
        }
        return u;
    }

    /** Stalker portal.php endpoint derived from the user-pasted portal URL. */
    public String stalkerPortal() {
        String h = host == null ? "" : host.trim();
        if (!h.toLowerCase(Locale.ROOT).startsWith("http")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        String low = h.toLowerCase(Locale.ROOT);
        if (low.endsWith("/stalker_portal/c/portal.php")) return h;
        if (low.endsWith("/stalker_portal/c")) return h + "/portal.php";
        if (low.endsWith("/stalker_portal")) return h + "/c/portal.php";
        if (low.endsWith("/c")) return h + "/portal.php";
        return h + "/stalker_portal/c/portal.php";
    }

    /**
     * If this M3U link is an Xtream get.php URL (the common way users paste a subscription),
     * derive the Xtream credentials it carries so EPG can use player_api.php on the same server.
     */
    public Source derivedXtream() {
        if (type != M3U) return null;
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) return null;
        try {
            URI uri = new URI(u);
            String path = uri.getPath();
            if (path == null || !path.contains("get.php")) return null;
            String q = uri.getRawQuery();
            if (q == null) return null;
            String user = null, pass = null;
            for (String pair : q.split("&")) {
                int eq = pair.indexOf('=');
                if (eq < 0) continue;
                String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                if (k.equals("username")) user = v;
                else if (k.equals("password")) pass = v;
            }
            if (user == null || pass == null || user.isEmpty() || pass.isEmpty()) return null;
            Source s = new Source();
            s.type = XTREAM;
            s.host = uri.getScheme() + "://" + uri.getAuthority();
            s.user = user;
            s.pass = pass;
            s.epgUrl = epgUrl == null ? "" : epgUrl;
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    /** EPG source URL: the user's explicit link, else the Xtream xmltv.php endpoint, else "" (no EPG). */
    public String epgUrlResolved() {
        String e = epgUrl == null ? "" : epgUrl.trim();
        if (!e.isEmpty()) return e;
        if (type == XTREAM) {
            try {
                return xtreamBase() + "/xmltv.php?username=" + URLEncoder.encode(user.trim(), "UTF-8")
                        + "&password=" + URLEncoder.encode(pass, "UTF-8");
            } catch (UnsupportedEncodingException ex) {
                return "";
            }
        }
        return "";
    }

    public String playlistUrl() {
        if (type == M3U || type == STREMIO || type == FREE) return url == null ? "" : url.trim();
        if (type == STALKER) return stalkerPortal();
        String h = xtreamBase();
        try {
            return h + "/get.php?username=" + URLEncoder.encode(user.trim(), "UTF-8")
                    + "&password=" + URLEncoder.encode(pass, "UTF-8")
                    + "&type=m3u_plus&output=ts";
        } catch (UnsupportedEncodingException e) {
            return h;
        }
    }
}
