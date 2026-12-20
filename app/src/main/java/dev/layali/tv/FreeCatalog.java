package dev.layali.tv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in FREE catalogue (point 3, 2026-12-15), same legal approach as Siro:
 * free-to-air TV from iptv-org's country index + radio from the Radio Browser
 * community database. Pure Java; network/disk work lives in Catalog.
 * Counts shown to the user always come from the actually loaded lists.
 */
public final class FreeCatalog {
    private FreeCatalog() {}

    public static final String TV_URL = "https://iptv-org.github.io/iptv/index.country.m3u";
    public static final String[] RADIO_MIRRORS = {
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
    };
    public static final String RADIO_PATH =
        "/json/stations/search?order=clickcount&reverse=true&limit=2500&hidebroken=true";
    public static final String TV_LABEL = "Free catalogue";
    /** Nature/landscapes (owner 2026-12-16): iptv-org has NO nature
     *  category (categories/nature.m3u is 404 — root cause of the
     *  missing channels, verified 2026-12-17). Documentary (nature/
     *  wildlife brands) + Outdoor are the real legal playlists. */
    public static final String NATURE_URL =
        "https://iptv-org.github.io/iptv/categories/documentary.m3u";
    public static final String NATURE_LABEL = "Free nature";
    public static final String OUTDOOR_URL =
        "https://iptv-org.github.io/iptv/categories/outdoor.m3u";
    public static final String OUTDOOR_LABEL = "Free nature outdoor";
    public static final String NATURE_GROUP = "\u0627\u0644\u0637\u0628\u064a\u0639\u0629 \u0648\u0627\u0644\u0645\u0646\u0627\u0638\u0631";
    public static final String RADIO_LABEL = "Free radio";


    private static final Map<String, String> ARAB_BY_EN = new LinkedHashMap<>();
    private static final Map<String, String> ARAB_BY_CODE = new LinkedHashMap<>();
    static {
        add("DZ", "Algeria", "\u0627\u0644\u062c\u0632\u0627\u0626\u0631");
        add("EG", "Egypt", "\u0645\u0635\u0631");
        add("SA", "Saudi Arabia", "\u0627\u0644\u0633\u0639\u0648\u062f\u064a\u0629");
        add("AE", "United Arab Emirates", "\u0627\u0644\u0625\u0645\u0627\u0631\u0627\u062a");
        add("QA", "Qatar", "\u0642\u0637\u0631");
        add("KW", "Kuwait", "\u0627\u0644\u0643\u0648\u064a\u062a");
        add("MA", "Morocco", "\u0627\u0644\u0645\u063a\u0631\u0628");
        add("TN", "Tunisia", "\u062a\u0648\u0646\u0633");
        add("JO", "Jordan", "\u0627\u0644\u0623\u0631\u062f\u0646");
        add("LB", "Lebanon", "\u0644\u0628\u0646\u0627\u0646");
        add("IQ", "Iraq", "\u0627\u0644\u0639\u0631\u0627\u0642");
        add("PS", "Palestine", "\u0641\u0644\u0633\u0637\u064a\u0646");
        add("LY", "Libya", "\u0644\u064a\u0628\u064a\u0627");
        add("YE", "Yemen", "\u0627\u0644\u064a\u0645\u0646");
        add("OM", "Oman", "\u0639\u064f\u0645\u0627\u0646");
        add("BH", "Bahrain", "\u0627\u0644\u0628\u062d\u0631\u064a\u0646");
        add("SY", "Syria", "\u0633\u0648\u0631\u064a\u0627");
        add("SD", "Sudan", "\u0627\u0644\u0633\u0648\u062f\u0627\u0646");
        add("MR", "Mauritania", "\u0645\u0648\u0631\u064a\u062a\u0627\u0646\u064a\u0627");
        add("SO", "Somalia", "\u0627\u0644\u0635\u0648\u0645\u0627\u0644");
        add("DJ", "Djibouti", "\u062c\u064a\u0628\u0648\u062a\u064a");
        add("KM", "Comoros", "\u062c\u0632\u0631 \u0627\u0644\u0642\u0645\u0631");
    }
    private static void add(String code, String en, String ar) {
        ARAB_BY_EN.put(en, ar);
        ARAB_BY_CODE.put(code, ar);
    }

    /** Arabic display group for an iptv-org country group, else the group itself. */
    public static String tvGroup(String group) {
        if (group == null || group.trim().isEmpty()) return "\u0623\u062e\u0631\u0649";
        String ar = ARAB_BY_EN.get(group.trim());
        return ar != null ? ar : group.trim();
    }

    /** Rename groups to Arabic country names and dedupe by URL (first wins). */
    public static List<Channel> processTv(List<Channel> in) {
        List<Channel> out = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        if (in == null) return out;
        for (Channel c : in) {
            if (c == null || c.url == null || c.url.isEmpty() || seen.containsKey(c.url)) continue;
            seen.put(c.url, Boolean.TRUE);
            out.add(new Channel(c.name, c.url, tvGroup(c.group), c.logo,
                    c.ua, c.referrer, c.cookie, c.epgId, c.sourceName));
        }
        return out;
    }

    /** Nature channels all land in the one Nature/landscapes group. */
    public static List<Channel> processNature(List<Channel> in) {
        List<Channel> out = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        if (in == null) return out;
        for (Channel c : in) {
            if (c == null || c.url == null || c.url.isEmpty() || seen.containsKey(c.url)) continue;
            seen.put(c.url, Boolean.TRUE);
            out.add(new Channel(c.name, c.url, NATURE_GROUP, c.logo,
                    c.ua, c.referrer, c.cookie, c.epgId, c.sourceName));
        }
        return out;
    }

    public static String radioGroup(String countryCode, String country) {
        String cc = countryCode == null ? "" : countryCode.trim().toUpperCase(java.util.Locale.ROOT);
        String ar = ARAB_BY_CODE.get(cc);
        String name = ar != null ? ar
                : (country != null && !country.trim().isEmpty() ? country.trim()
                : (!cc.isEmpty() ? cc : "\u0623\u062e\u0631\u0649"));
        return "\u0631\u0627\u062f\u064a\u0648 \u00b7 " + name;
    }

    /**
     * Minimal pure parser for the Radio Browser JSON array (flat objects with
     * string fields we need). Keeps the JVM tests free of org.json.
     */
    public static List<Channel> parseRadio(String json) {
        List<Channel> out = new ArrayList<>();
        if (json == null) return out;
        Map<String, Boolean> seen = new LinkedHashMap<>();
        int i = 0;
        while (true) {
            int start = json.indexOf('{', i);
            if (start < 0) break;
            int end = objectEnd(json, start);
            if (end < 0) break;
            String obj = json.substring(start, end + 1);
            i = end + 1;
            String name = field(obj, "name");
            String url = field(obj, "url_resolved");
            if (url.isEmpty()) url = field(obj, "url");
            if (name.isEmpty() || url.isEmpty() || seen.containsKey(url)) continue;
            seen.put(url, Boolean.TRUE);
            out.add(new Channel(name, url,
                    radioGroup(field(obj, "countrycode"), field(obj, "country")),
                    field(obj, "favicon")));
        }
        return out;
    }

    private static int objectEnd(String s, int start) {
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
            } else if (c == '"') inStr = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        return -1;
    }

    /** JSON string field value, unescaped; "" when absent. */
    static String field(String obj, String key) {
        String pat = "\"" + key + "\"";
        int k = obj.indexOf(pat);
        if (k < 0) return "";
        int colon = obj.indexOf(':', k + pat.length());
        if (colon < 0) return "";
        int q = obj.indexOf('"', colon);
        if (q < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = q + 1; i < obj.length(); i++) {
            char c = obj.charAt(i);
            if (c == '\\' && i + 1 < obj.length()) {
                char n = obj.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'u':
                        if (i + 4 < obj.length()) {
                            try {
                                sb.append((char) Integer.parseInt(obj.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) { sb.append('u'); }
                        }
                        break;
                    default: sb.append(n);
                }
            } else if (c == '"') {
                return sb.toString().trim();
            } else {
                sb.append(c);
            }
        }
        return "";
    }
}
