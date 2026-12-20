package dev.layali.tv;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure news-row policy (owner 2026-12-20): general Arabic news,
 * Algerian + world, from free keyless RSS feeds verified live
 * 2026-12-20 (Ennahar, Echorouk, BBC Arabic, Sky News Arabia).
 * Parsing, dedupe, relative time and the disk-cache codec live here
 * so JVM tests cover them without Android or network.
 */
public final class NewsPolicy {
    private NewsPolicy() {}

    public static final class Feed {
        public final String source, url;
        Feed(String s, String u) { source = s; url = u; }
    }

    /** Algerian first, then world Arabic. Verified live 2026-12-20. */
    public static final Feed[] FEEDS = {
            new Feed("\u0627\u0644\u0646\u0647\u0627\u0631 \u0623\u0648\u0646\u0644\u0627\u064a\u0646", "https://www.ennaharonline.com/feed/"),
            new Feed("\u0627\u0644\u0634\u0631\u0648\u0642 \u0623\u0648\u0646\u0644\u0627\u064a\u0646", "https://www.echoroukonline.com/feed/"),
            new Feed("BBC \u0639\u0631\u0628\u064a", "https://feeds.bbci.co.uk/arabic/rss.xml"),
            new Feed("\u0633\u0643\u0627\u064a \u0646\u064a\u0648\u0632 \u0639\u0631\u0628\u064a\u0629", "https://www.skynewsarabia.com/rss"),
    };

    public static final int MAX_ITEMS = 18;
    public static final long CACHE_TTL_MS = 30L * 60 * 1000;

    public static final class Item {
        public final String title, summary, image, source, link;
        public final long pubMs;
        public Item(String t, String s, String i, String src, String l, long p) {
            title = t; summary = s; image = i; source = src; link = l; pubMs = p;
        }
        public String key() { return "news:" + (link.isEmpty() ? title : link); }
    }

    private static final Pattern ITEM =
            Pattern.compile("<item[ >].*?</item>", Pattern.DOTALL);
    private static final Pattern IMG_SRC =
            Pattern.compile("<img[^>]+src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    /** Parse one RSS document into items tagged with the feed source. */
    public static List<Item> parse(String xml, String source, int limit) {
        List<Item> out = new ArrayList<>();
        if (xml == null) return out;
        Matcher m = ITEM.matcher(xml);
        while (m.find() && out.size() < limit) {
            String it = m.group();
            String title = clean(tag(it, "title"));
            if (title.isEmpty()) continue;
            String summary = clean(tag(it, "description"));
            if (summary.equals(title)) summary = "";
            String link = clean(tag(it, "link"));
            String image = imageOf(it);
            long pub = parseDate(tag(it, "pubDate"));
            out.add(new Item(title, summary, image, source, link, pub));
        }
        return out;
    }

    /** Merge feeds: newest first, deduped by link/title, capped. */
    public static List<Item> merge(List<Item> all) {
        Map<String, Item> byKey = new LinkedHashMap<>();
        for (Item i : all) if (!byKey.containsKey(i.key())) byKey.put(i.key(), i);
        List<Item> out = new ArrayList<>(byKey.values());
        Collections.sort(out, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                return Long.compare(b.pubMs, a.pubMs);
            }
        });
        return out.size() > MAX_ITEMS
                ? new ArrayList<>(out.subList(0, MAX_ITEMS)) : out;
    }

    /** Relative time, Western digits always (owner rule). */
    public static String relative(long pubMs, long nowMs, boolean arabic) {
        if (pubMs <= 0) return "";
        long diff = Math.max(0, nowMs - pubMs);
        long min = diff / 60000L;
        if (min < 1) return arabic ? "\u0627\u0644\u0622\u0646" : "now";
        if (min < 60) return arabic ? "\u0642\u0628\u0644 " + min + " \u062f" : min + "m ago";
        long h = min / 60;
        if (h < 24) return arabic ? "\u0642\u0628\u0644 " + h + " \u0633" : h + "h ago";
        long d = h / 24;
        return arabic ? "\u0642\u0628\u0644 " + d + " \u064a\u0648\u0645" : d + "d ago";
    }

    // ---- disk cache codec: one escaped line per item ----

    public static String encode(List<Item> items, long fetchedAtMs) {
        StringBuilder sb = new StringBuilder();
        sb.append(fetchedAtMs).append('\n');
        for (Item i : items) {
            sb.append(esc(i.title)).append('\t')
              .append(esc(i.summary)).append('\t')
              .append(esc(i.image)).append('\t')
              .append(esc(i.source)).append('\t')
              .append(esc(i.link)).append('\t')
              .append(i.pubMs).append('\n');
        }
        return sb.toString();
    }

    public static final class Cached {
        public final List<Item> items;
        public final long fetchedAtMs;
        Cached(List<Item> i, long f) { items = i; fetchedAtMs = f; }
    }

    public static Cached decode(String text) {
        List<Item> out = new ArrayList<>();
        long fetched = 0;
        if (text != null && !text.isEmpty()) {
            String[] lines = text.split("\n");
            try { fetched = Long.parseLong(lines[0].trim()); }
            catch (Exception ignored) { fetched = 0; }
            for (int i = 1; i < lines.length; i++) {
                String[] p = lines[i].split("\t", -1);
                if (p.length < 6) continue;
                long pub = 0;
                try { pub = Long.parseLong(p[5].trim()); }
                catch (Exception ignored) { pub = 0; }
                Item it = new Item(unesc(p[0]), unesc(p[1]), unesc(p[2]),
                        unesc(p[3]), unesc(p[4]), pub);
                if (!it.title.isEmpty()) out.add(it);
            }
        }
        return new Cached(out, fetched);
    }

    public static boolean cacheFresh(Cached c, long nowMs) {
        return c != null && !c.items.isEmpty()
                && nowMs - c.fetchedAtMs < CACHE_TTL_MS;
    }

    // ---- helpers ----

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<" + name + "(?:\\s[^>]*)?>(.*?)</" + name + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1) : "";
    }

    private static String imageOf(String itemXml) {
        String[] pats = {
                "media:content[^>]+url=[\"']([^\"']+)[\"']",
                "media:thumbnail[^>]+url=[\"']([^\"']+)[\"']",
                "enclosure[^>]+url=[\"']([^\"']+)[\"']",
        };
        for (String p : pats) {
            Matcher m = Pattern.compile(p, Pattern.CASE_INSENSITIVE).matcher(itemXml);
            if (m.find() && isImageUrl(m.group(1))) return m.group(1).trim();
        }
        Matcher m = IMG_SRC.matcher(itemXml);
        if (m.find() && isImageUrl(m.group(1))) return m.group(1).trim();
        return "";
    }

    private static boolean isImageUrl(String u) {
        if (u == null) return false;
        String s = u.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("http") && (s.contains(".jpg") || s.contains(".jpeg")
                || s.contains(".png") || s.contains(".webp") || s.contains("image"));
    }

    /** Strip CDATA/HTML/entities; collapse whitespace. */
    public static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?s)<!\\[CDATA\\[(.*?)\\]\\]>", "$1");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
             .replace("&nbsp;", " ");
        s = s.replaceAll("&#(\\d+);", " ");
        return s.replaceAll("\\s+", " ").trim();
    }

    static long parseDate(String raw) {
        if (raw == null) return 0;
        String s = clean(raw);
        String[] fmts = {
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss",
        };
        for (String f : fmts) {
            try {
                SimpleDateFormat df = new SimpleDateFormat(f, Locale.ENGLISH);
                df.setTimeZone(TimeZone.getTimeZone("GMT"));
                return df.parse(s).getTime();
            } catch (ParseException ignored) { /* try next format */ }
        }
        return 0;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\")
                .replace("\t", " ").replace("\n", " ").replace("\r", " ");
    }

    private static String unesc(String s) {
        return s == null ? "" : s.replace("\\\\", "\\");
    }
}
