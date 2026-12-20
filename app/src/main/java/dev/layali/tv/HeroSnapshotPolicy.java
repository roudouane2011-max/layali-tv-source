package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pure Hero snapshot rules (v1.59 owner order: instant reopen).
 * The last proven featured set persists as metadata only — NEVER a
 * stream URL (credentials live in stream URLs; the snapshot resolves
 * back to a real catalogue channel by key before anything plays).
 * JSON encode/decode is hand-rolled pure Java so the roundtrip is
 * JVM-tested without Android.
 */
public final class HeroSnapshotPolicy {
    public static final int MAX_ITEMS = 6;

    public static final int SWAP_KEEP = 0;           // keep showing snapshot
    public static final int SWAP_RESOLVE_SILENT = 1; // same set: swap objects, no visual change
    public static final int SWAP_REPLACE = 2;        // proven set takes over
    public static final int SWAP_COLLAPSE = 3;       // nothing honest left to show

    private HeroSnapshotPolicy() {}

    public static final class Item {
        public String key = "", name = "", group = "", logo = "";
        public String title = "", overview = "", backdrop = "", poster = "";
        public String rating = "", year = "";
        public int kind = Channel.KIND_MOVIE;
    }

    public static final class Snapshot {
        public String lang = "";
        public int profileId;
        public long savedAt;
        public int index;
        public final List<Item> items = new ArrayList<>();
        public boolean isEmpty() { return items.isEmpty(); }
    }

    /** Snapshot is only honest for the same language + profile. */
    public static boolean contextValid(Snapshot s, String lang, int profileId) {
        return s != null && !s.items.isEmpty()
                && lang != null && lang.equals(s.lang)
                && profileId == s.profileId;
    }

    /**
     * Swap rules (honest, no flicker): the snapshot stays on screen
     * while the background pipeline proves the fresh set. Replace only
     * when >=3 proven, or the shown item is gone/blocked, or there was
     * no snapshot. Same set = silent resolve. Collapse only when the
     * shown item is gone/blocked, the pipeline finished and nothing
     * was proven.
     */
    public static int decide(List<String> snapshotKeys, List<String> provenKeys,
                             boolean currentGoneOrBlocked, boolean pipelineDone) {
        int proven = provenKeys == null ? 0 : provenKeys.size();
        int snap = snapshotKeys == null ? 0 : snapshotKeys.size();
        if (snap == 0) return proven > 0 ? SWAP_REPLACE : SWAP_KEEP;
        if (proven == 0)
            return (currentGoneOrBlocked && pipelineDone) ? SWAP_COLLAPSE : SWAP_KEEP;
        if (sameKeys(snapshotKeys, provenKeys)) return SWAP_RESOLVE_SILENT;
        if (currentGoneOrBlocked) return SWAP_REPLACE;
        if (proven >= 3) return SWAP_REPLACE;
        if (pipelineDone && proven >= 1 && snap == 0) return SWAP_REPLACE;
        return SWAP_KEEP;
    }

    private static boolean sameKeys(List<String> a, List<String> b) {
        if (a.size() != b.size()) return false;
        for (String k : a) if (!b.contains(k)) return false;
        return true;
    }

    // ------------------------------------------------------------ JSON out

    public static String encode(Snapshot s) {
        StringBuilder b = new StringBuilder();
        b.append("{\"v\":1");
        b.append(",\"lang\":").append(q(s.lang));
        b.append(",\"profile\":").append(s.profileId);
        b.append(",\"at\":").append(s.savedAt);
        b.append(",\"index\":").append(s.index);
        b.append(",\"items\":[");
        int n = Math.min(MAX_ITEMS, s.items.size());
        for (int i = 0; i < n; i++) {
            Item it = s.items.get(i);
            if (i > 0) b.append(',');
            b.append("{\"key\":").append(q(it.key));
            b.append(",\"name\":").append(q(it.name));
            b.append(",\"group\":").append(q(it.group));
            b.append(",\"kind\":").append(it.kind);
            b.append(",\"logo\":").append(q(it.logo));
            b.append(",\"title\":").append(q(it.title));
            b.append(",\"overview\":").append(q(it.overview));
            b.append(",\"backdrop\":").append(q(it.backdrop));
            b.append(",\"poster\":").append(q(it.poster));
            b.append(",\"rating\":").append(q(it.rating));
            b.append(",\"year\":").append(q(it.year));
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    private static String q(String s) {
        if (s == null) s = "";
        StringBuilder b = new StringBuilder(s.length() + 2);
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
        return b.toString();
    }

    // ------------------------------------------------------------ JSON in

    /** Parse a snapshot; null on any corruption (never crash reopen). */
    public static Snapshot decode(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            Object root = new Parser(json).parseValue();
            if (!(root instanceof Map)) return null;
            Map<?, ?> m = (Map<?, ?>) root;
            Snapshot s = new Snapshot();
            s.lang = str(m.get("lang"));
            s.profileId = num(m.get("profile"));
            s.savedAt = (long) dbl(m.get("at"));
            s.index = num(m.get("index"));
            Object items = m.get("items");
            if (items instanceof List) {
                for (Object o : (List<?>) items) {
                    if (s.items.size() >= MAX_ITEMS) break;
                    if (!(o instanceof Map)) continue;
                    Map<?, ?> im = (Map<?, ?>) o;
                    Item it = new Item();
                    it.key = str(im.get("key"));
                    it.name = str(im.get("name"));
                    it.group = str(im.get("group"));
                    it.kind = num(im.get("kind"));
                    it.logo = str(im.get("logo"));
                    it.title = str(im.get("title"));
                    it.overview = str(im.get("overview"));
                    it.backdrop = str(im.get("backdrop"));
                    it.poster = str(im.get("poster"));
                    it.rating = str(im.get("rating"));
                    it.year = str(im.get("year"));
                    // Only backdrop-proven VOD may persist as featured.
                    if (it.key.isEmpty() || it.backdrop.isEmpty()) continue;
                    if (it.kind != Channel.KIND_MOVIE && it.kind != Channel.KIND_SERIES)
                        continue;
                    s.items.add(it);
                }
            }
            if (s.items.isEmpty()) return null;
            if (s.index < 0 || s.index >= s.items.size()) s.index = 0;
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static int num(Object o) { return (int) dbl(o); }
    private static double dbl(Object o) {
        if (o instanceof Number) return ((Number) o).doubleValue();
        try { return Double.parseDouble(String.valueOf(o)); }
        catch (Exception e) { return 0; }
    }

    /** Minimal JSON parser: objects, arrays, strings, numbers, literals. */
    private static final class Parser {
        private final String s;
        private int i;
        Parser(String s) { this.s = s; }

        Object parseValue() {
            skip();
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            char c = s.charAt(i);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't') { expect("true"); return Boolean.TRUE; }
            if (c == 'f') { expect("false"); return Boolean.FALSE; }
            if (c == 'n') { expect("null"); return null; }
            return parseNumber();
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            i++; // {
            skip();
            if (peek('}')) { i++; return m; }
            while (true) {
                skip();
                String k = parseString();
                skip();
                if (!peek(':')) throw new IllegalArgumentException(":");
                i++;
                m.put(k, parseValue());
                skip();
                if (peek(',')) { i++; continue; }
                if (peek('}')) { i++; return m; }
                throw new IllegalArgumentException("}");
            }
        }

        private List<Object> parseArray() {
            List<Object> l = new ArrayList<>();
            i++; // [
            skip();
            if (peek(']')) { i++; return l; }
            while (true) {
                l.add(parseValue());
                skip();
                if (peek(',')) { i++; continue; }
                if (peek(']')) { i++; return l; }
                throw new IllegalArgumentException("]");
            }
        }

        private String parseString() {
            if (!peek('"')) throw new IllegalArgumentException("quote");
            i++;
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\' && i < s.length()) {
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            if (i + 4 <= s.length()) {
                                b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                                i += 4;
                            }
                            break;
                        default: b.append(e);
                    }
                } else b.append(c);
            }
            throw new IllegalArgumentException("unterminated");
        }

        private Double parseNumber() {
            int start = i;
            while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalArgumentException("number");
            return Double.parseDouble(s.substring(start, i));
        }

        private void expect(String lit) {
            if (!s.startsWith(lit, i)) throw new IllegalArgumentException(lit);
            i += lit.length();
        }
        private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }
        private void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
    }
}
