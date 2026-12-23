package dev.layali.tv;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Parses a picked or pasted .txt / .m3u list into sources. Pure Java, no
 * Android types, never logs or echoes credentials.
 *
 * Accepted shapes, mixed freely in one file:
 *  1. Credential blocks (one source per block, blank lines optional):
 *       host: http://example.com:80
 *       Username: 12345
 *       Password: secret
 *     Labels are case-insensitive and may be English, French or Arabic:
 *     host / server / url / panel / portal / domain / hostname / adresse /
 *     hote / سيرفر / هوست / دومين ... ; user / username / login / utilisateur /
 *     مستخدم / يوزر ... ; pass / password / passwd / pwd / mot de passe /
 *     كلمة السر / باسورد ... ; name / title / label / note (optional).
 *     A "MAC: 00:1A:79:.." line with a host makes a Stalker (portal) source.
 *  2. One-line credentials: "host user pass", "host,user,pass",
 *     "host|user|pass", "host;user;pass" (host looks like host[:port] or a URL).
 *  3. Xtream URLs (player_api.php?username=..&password=.. -> Xtream source,
 *     get.php?username=..&password=.. stays an M3U link whose derived Xtream
 *     credentials are used for EPG and probing).
 *  4. Plain M3U links: raw URL, "name|url", "name,url", #EXTINF entries,
 *     comments (#) and unknown lines are ignored.
 */
public final class SourceListParser {
    /** Upper bound per file, same as the import screen always had. */
    public static final int MAX_SOURCES = 500;

    private static final Set<String> HOST_KEYS = keySet(
            "host", "hostname", "server", "serveur", "url", "link", "panel", "portal",
            "domain", "address", "adresse", "server url", "hote",
            "\u0633\u064a\u0631\u0641\u0631", "\u0647\u0648\u0633\u062a",
            "\u062f\u0648\u0645\u064a\u0646", "\u0631\u0627\u0628\u0637", "\u0645\u0636\u064a\u0641");
    private static final Set<String> USER_KEYS = keySet(
            "user", "username", "user name", "login", "utilisateur",
            "nom d'utilisateur", "identifiant",
            "\u0645\u0633\u062a\u062e\u062f\u0645", "\u064a\u0648\u0632\u0631",
            "\u0627\u0633\u0645 \u0627\u0644\u0645\u0633\u062a\u062e\u062f\u0645",
            "\u0627\u0633\u0645 \u0627\u0644\u062f\u062e\u0648\u0644");
    private static final Set<String> PASS_KEYS = keySet(
            "pass", "password", "passwd", "pwd", "mot de passe", "mdp",
            "\u0643\u0644\u0645\u0629 \u0627\u0644\u0633\u0631",
            "\u0643\u0644\u0645\u0629 \u0627\u0644\u0645\u0631\u0648\u0631",
            "\u0628\u0627\u0633\u0648\u0631\u062f", "\u0628\u0627\u0633\u0648\u0648\u0631\u062f");
    private static final Set<String> NAME_KEYS = keySet(
            "name", "title", "label", "note", "nom",
            "\u0627\u0633\u0645", "\u0645\u0644\u0627\u062d\u0638\u0629", "\u0639\u0646\u0648\u0627\u0646");
    private static final Set<String> MAC_KEYS = keySet(
            "mac", "mac address", "mac-adresse", "adresse mac", "\u0645\u0627\u0643");
    /** Arabic article prefix (\u0627\u0644) stripped before matching a label. */
    private static final String AR_ARTICLE = "\u0627\u0644";

    private SourceListParser() {}

    private static Set<String> keySet(String... keys) {
        Set<String> s = new HashSet<>();
        for (String k : keys) s.add(k);
        return s;
    }

    /** Per-block accumulator for the "host / Username / Password" shape. */
    private static final class Block {
        String host = "", user = "", pass = "", mac = "", name = "";

        boolean complete() {
            boolean xt = !host.isEmpty() && !user.isEmpty() && !pass.isEmpty();
            boolean st = !host.isEmpty() && hostWantsStalker() && !mac.isEmpty();
            return xt || st;
        }

        boolean hostWantsStalker() {
            return user.isEmpty() && pass.isEmpty();
        }

        void reset() {
            host = ""; user = ""; pass = ""; mac = ""; name = "";
        }
    }

    public static List<Source> parse(String text) {
        ArrayList<Source> out = new ArrayList<>();
        if (text == null) return out;
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        Set<String> seen = new HashSet<>();
        Block block = new Block();
        String pendingName = "";

        for (String rawLine : text.split("\r?\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                flush(block, out, seen);
                continue;
            }
            if (line.startsWith("#")) {
                if (line.startsWith("#EXTINF")) {
                    int comma = line.indexOf(',');
                    pendingName = comma >= 0 ? line.substring(comma + 1).trim() : "";
                }
                continue;
            }

            String[] kv = keyValue(line);
            if (kv != null) {
                String key = normalizeKey(kv[0]);
                String value = cleanValue(kv[1]);
                if (!value.isEmpty()) {
                    if (matches(key, HOST_KEYS)) {
                        if (value.contains("?")) {
                            // A full URL pasted under a host label: parse as a link.
                            flush(block, out, seen);
                            addUrl(line, value, pendingName, out, seen);
                            pendingName = "";
                        } else {
                            if (block.complete()) flush(block, out, seen);
                            else if (!block.host.isEmpty() && !sameHost(block.host, value)) {
                                block.reset();
                            }
                            block.host = firstToken(value);
                        }
                        continue;
                    }
                    if (matches(key, USER_KEYS)) {
                        if (block.complete()) flush(block, out, seen);
                        block.user = firstToken(value);
                        continue;
                    }
                    if (matches(key, PASS_KEYS)) {
                        if (block.complete()) flush(block, out, seen);
                        block.pass = value;
                        continue;
                    }
                    if (matches(key, MAC_KEYS)) {
                        if (block.complete()) flush(block, out, seen);
                        block.mac = firstToken(value);
                        continue;
                    }
                    if (matches(key, NAME_KEYS)) {
                        block.name = value.length() > 60 ? value.substring(0, 60) : value;
                        continue;
                    }
                }
                // Unknown "key: value" line: fall through to link / one-line handling.
            }

            // One-line credentials first: "host user pass" would otherwise be cut
            // at the first whitespace and stored as a bare (wrong) M3U link.
            if (parseOneLine(line, block, out, seen)) {
                block.reset();
                pendingName = "";
                if (out.size() >= MAX_SOURCES) break;
                continue;
            }

            int proto = line.indexOf("http://");
            int protos = line.indexOf("https://");
            int at = proto >= 0 && protos >= 0 ? Math.min(proto, protos) : Math.max(proto, protos);
            if (at >= 0) {
                flush(block, out, seen);
                int end = at;
                while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
                addUrl(line.substring(0, at), line.substring(at, end), pendingName, out, seen);
                pendingName = "";
            }
            if (out.size() >= MAX_SOURCES) break;
        }
        flush(block, out, seen);
        if (out.size() > MAX_SOURCES) {
            out = new ArrayList<>(out.subList(0, MAX_SOURCES));
        }
        return out;
    }

    /** Returns {key, value} for "key: value" / "key = value" lines, else null. */
    private static String[] keyValue(String line) {
        int c = line.indexOf(':');
        int e = line.indexOf('=');
        int i;
        if (c < 0 && e < 0) return null;
        if (c < 0) i = e;
        else if (e < 0) i = c;
        else i = Math.min(c, e);
        if (i <= 0) return null;
        String k = line.substring(0, i).trim();
        if (k.isEmpty() || k.length() > 30) return null;
        // "http://..." starts with a scheme, never a label.
        if (line.startsWith("http://") || line.startsWith("https://")) return null;
        return new String[]{k, line.substring(i + 1)};
    }

    private static String normalizeKey(String raw) {
        String k = raw.toLowerCase(Locale.ROOT).replace('\u00A0', ' ').trim();
        StringBuilder sb = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < k.length(); i++) {
            char ch = k.charAt(i);
            if (ch == ' ' || ch == '\t' || ch == '_' || ch == '-') {
                space = sb.length() > 0;
            } else {
                if (space) { sb.append(' '); space = false; }
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /** Arabic labels are often written with or without the article AR_ARTICLE. */
    private static boolean matches(String key, Set<String> keys) {
        if (keys.contains(key)) return true;
        if (key.startsWith(AR_ARTICLE) && key.length() > AR_ARTICLE.length()
                && keys.contains(key.substring(AR_ARTICLE.length()))) return true;
        if (key.endsWith(":")) return keys.contains(key.substring(0, key.length() - 1));
        return false;
    }

    private static String cleanValue(String raw) {
        String v = raw.trim();
        if (v.length() >= 2) {
            char a = v.charAt(0), b = v.charAt(v.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'') || (a == '[' && b == ']')) {
                v = v.substring(1, v.length() - 1).trim();
            }
        }
        return v;
    }

    private static String firstToken(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) return value.substring(0, i);
        }
        return value;
    }

    private static boolean sameHost(String a, String b) {
        return hostKey(a).equals(hostKey(b));
    }

    // ------------------------------------------------------------------ links

    private static void addUrl(String prefix, String url, String pendingName,
                               List<Source> out, Set<String> seen) {
        if (out.size() >= MAX_SOURCES) return;
        String u = url.trim();
        while (u.endsWith("\"") || u.endsWith("'") || u.endsWith(")") || u.endsWith("]")) {
            u = u.substring(0, u.length() - 1);
        }
        if (u.isEmpty()) return;
        String name = pendingName == null ? "" : pendingName;
        if (name.isEmpty() && prefix != null) {
            String p = prefix.trim();
            int cut = p.length();
            while (cut > 0 && "|,;:>- ".indexOf(p.charAt(cut - 1)) >= 0) cut--;
            p = p.substring(0, cut).trim();
            if (!p.isEmpty() && p.length() <= 60
                    && p.toLowerCase(Locale.ROOT).indexOf("http") < 0
                    && !p.equalsIgnoreCase("m3u") && !p.equalsIgnoreCase("xtream")
                    && !p.equalsIgnoreCase("iptv") && !p.equalsIgnoreCase("url")
                    && !p.equalsIgnoreCase("link")) {
                name = p;
            }
        }
        Source s = sourceFromUrl(u, name);
        if (s == null || !s.valid()) return;
        if (!seen.add(dedupKey(s))) return;
        out.add(s);
    }

    private static Source sourceFromUrl(String url, String name) {
        try {
            URI uri = new URI(url);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (path.contains("player_api.php") || path.contains("get.php")) {
                String user = null, pass = null;
                String q = uri.getRawQuery();
                if (q != null) {
                    for (String pair : q.split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq < 0) continue;
                        String k = decode(pair.substring(0, eq));
                        String v = decode(pair.substring(eq + 1));
                        if (k.equals("username")) user = v;
                        else if (k.equals("password")) pass = v;
                    }
                }
                if (user == null || pass == null || user.isEmpty() || pass.isEmpty()) return null;
                if (path.contains("player_api.php")) {
                    Source s = new Source();
                    s.type = Source.XTREAM;
                    s.host = uri.getScheme() + "://" + uri.getAuthority();
                    s.user = user;
                    s.pass = pass;
                    s.name = name == null ? "" : name;
                    return s;
                }
            }
            Source s = new Source();
            s.type = Source.M3U;
            s.url = url;
            s.name = name == null ? "" : name;
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }

    // ------------------------------------------------------------------ one-line credentials

    private static boolean parseOneLine(String line, Block block, List<Source> out, Set<String> seen) {
        String[] parts = splitAny(line);
        if (parts.length < 3) return false;
        if (!looksLikeHost(parts[0])) return false;
        String host = parts[0];
        String user = parts[1];
        String pass = parts[2];
        if (host.isEmpty() || user.isEmpty() || pass.isEmpty()) return false;
        block.reset();
        block.host = host;
        block.user = user;
        block.pass = pass;
        if (parts.length >= 4 && !looksNumeric(parts[3])) block.name = parts[3];
        flush(block, out, seen);
        return true;
    }

    /** Whitespace first; otherwise comma, pipe, semicolon or tab. */
    private static String[] splitAny(String line) {
        String[] ws = line.trim().split("\\s+");
        if (ws.length >= 3) {
            // "host user pass" but not "name,url" (that has only 2 comma parts).
            if (looksLikeHost(ws[0])) return ws;
        }
        for (String sep : new String[]{",", "|", ";", "\t"}) {
            if (line.indexOf(sep) >= 0) {
                String[] p = line.split(java.util.regex.Pattern.quote(sep));
                String[] cleaned = new String[p.length];
                for (int i = 0; i < p.length; i++) cleaned[i] = cleanValue(p[i]);
                if (cleaned.length >= 3 && looksLikeHost(cleaned[0])) return cleaned;
            }
        }
        return new String[0];
    }

    private static boolean looksNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /**
     * True for host[:port] or a URL authority: at least one dot, only
     * letters/digits/dot/colon/hyphen, no spaces, last label at least 2 chars.
     */
    static boolean looksLikeHost(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.startsWith("\"") || s.startsWith("'")) s = s.substring(1);
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        if (s.isEmpty() || s.length() > 255) return false;
        if (s.indexOf('@') >= 0) return false;
        int colon = s.lastIndexOf(':');
        String host = s;
        if (colon >= 0) {
            String port = s.substring(colon + 1);
            if (port.isEmpty() || port.length() > 5 || !looksNumeric(port)) return false;
            host = s.substring(0, colon);
        }
        int dot = host.indexOf('.');
        if (dot <= 0 || dot >= host.length() - 1) return false;
        if (host.endsWith(".") || host.contains("..")) return false;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-';
            if (!ok) return false;
        }
        String[] labels = host.split("\\.");
        boolean allNumeric = labels.length == 4;
        for (int i = 0; i < labels.length; i++) {
            if (labels[i].isEmpty()) return false;
            if (!looksNumeric(labels[i])) allNumeric = false;
        }
        if (allNumeric) return true; // IPv4
        String tld = labels[labels.length - 1];
        if (tld.length() < 2) return false;
        boolean alpha = false;
        for (int i = 0; i < tld.length(); i++) {
            char c = tld.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) alpha = true;
        }
        return alpha;
    }

    // ------------------------------------------------------------------ flush + dedup

    private static void flush(Block block, List<Source> out, Set<String> seen) {
        if (block.host.isEmpty()) {
            block.reset();
            return;
        }
        Source s = null;
        if (!block.user.isEmpty() && !block.pass.isEmpty()) {
            s = new Source();
            s.type = Source.XTREAM;
            s.host = trimHost(block.host);
            s.user = block.user;
            s.pass = block.pass;
        } else if (!block.mac.isEmpty() && block.user.isEmpty() && block.pass.isEmpty()) {
            s = new Source();
            s.type = Source.STALKER;
            s.host = trimHost(block.host);
            s.user = block.mac;
        }
        if (s != null) {
            s.name = block.name == null ? "" : block.name;
            if (s.valid() && out.size() < MAX_SOURCES && seen.add(dedupKey(s))) out.add(s);
        }
        block.reset();
    }

    private static String trimHost(String h) {
        String v = h == null ? "" : h.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }

    private static String hostKey(String host) {
        String h = trimHost(host).toLowerCase(Locale.ROOT);
        if (h.startsWith("http://")) h = h.substring(7);
        else if (h.startsWith("https://")) h = h.substring(8);
        int slash = h.indexOf('/');
        if (slash >= 0) h = h.substring(0, slash);
        return h;
    }

    /** Same source seen twice (block + URL, or two blocks) is added once. */
    private static String dedupKey(Source s) {
        if (s.type == Source.XTREAM) {
            return "x|" + hostKey(s.host) + "|" + s.user + "|" + s.pass;
        }
        if (s.type == Source.STALKER) {
            return "s|" + hostKey(s.host) + "|" + s.user.toLowerCase(Locale.ROOT);
        }
        String u = s.url == null ? "" : s.url.trim();
        return "u|" + u;
    }
}
