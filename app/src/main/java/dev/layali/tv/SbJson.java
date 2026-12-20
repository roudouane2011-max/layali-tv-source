package dev.layali.tv;

/**
 * Minimal pure JSON helpers for the Supabase client: string escaping
 * and field extraction from flat/nested response bodies. Full payload
 * parsing (sync records) uses org.json in the Android glue; these
 * helpers keep the auth/pairing paths JVM-testable.
 */
public final class SbJson {
    private SbJson() {}

    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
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
        return b.toString();
    }

    /** Value of "key":"..." (unescaped), "" when absent. */
    public static String str(String json, String key) {
        int i = valueStart(json, key);
        if (i < 0 || i >= json.length() || json.charAt(i) != '"') return "";
        StringBuilder b = new StringBuilder();
        for (int j = i + 1; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '\\' && j + 1 < json.length()) {
                char n = json.charAt(++j);
                switch (n) {
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (j + 4 < json.length()) {
                            try {
                                b.append((char) Integer.parseInt(
                                    json.substring(j + 1, j + 5), 16));
                                j += 4;
                            } catch (Exception e) { /* skip */ }
                        }
                        break;
                    default: b.append(n);
                }
            } else if (c == '"') {
                return b.toString();
            } else {
                b.append(c);
            }
        }
        return "";
    }

    /** Value of "key":123, def when absent/unparseable. */
    public static long num(String json, String key, long def) {
        int i = valueStart(json, key);
        if (i < 0) return def;
        int j = i;
        if (j < json.length() && json.charAt(j) == '-') j++;
        while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
        if (j == i) return def;
        try { return Long.parseLong(json.substring(i, j)); }
        catch (Exception e) { return def; }
    }

    /** Raw "{...}" of "key":{...}, "" when absent. */
    public static String obj(String json, String key) {
        int i = valueStart(json, key);
        if (i < 0 || i >= json.length() || json.charAt(i) != '{') return "";
        int depth = 0;
        boolean inStr = false;
        for (int j = i; j < json.length(); j++) {
            char c = json.charAt(j);
            if (inStr) {
                if (c == '\\') j++;
                else if (c == '"') inStr = false;
            } else if (c == '"') inStr = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return json.substring(i, j + 1);
        }
        return "";
    }

    private static int valueStart(String json, String key) {
        if (json == null) return -1;
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return -1;
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) return -1;
        int j = colon + 1;
        while (j < json.length() && Character.isWhitespace(json.charAt(j))) j++;
        return j;
    }
}
