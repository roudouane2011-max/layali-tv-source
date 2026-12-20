package org.json;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * TEST SUPPORT ONLY — compact JSON rendering for the shim's toString().
 * Kept package-private: the app never serialises through the shim (it has
 * SbJson for request bodies), this only makes test failures readable.
 */
final class JsonWriter {
    private JsonWriter() { }

    static String write(Object value) {
        StringBuilder b = new StringBuilder();
        write(b, value);
        return b.toString();
    }

    private static void write(StringBuilder b, Object v) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof String) {
            quote(b, (String) v);
        } else if (v instanceof Boolean) {
            b.append(v.toString());
        } else if (v instanceof Number) {
            b.append(v.toString());
        } else if (v instanceof JSONObject) {
            writeMap(b, ((JSONObject) v).raw());
        } else if (v instanceof JSONArray) {
            writeList(b, ((JSONArray) v).raw());
        } else if (v instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) v;
            writeMap(b, m);
        } else if (v instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> l = (List<Object>) v;
            writeList(b, l);
        } else {
            quote(b, String.valueOf(v));
        }
    }

    private static void writeMap(StringBuilder b, Map<String, Object> m) {
        b.append('{');
        Iterator<Map.Entry<String, Object>> it = m.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Object> e = it.next();
            quote(b, e.getKey());
            b.append(':');
            write(b, e.getValue());
            if (it.hasNext()) b.append(',');
        }
        b.append('}');
    }

    private static void writeList(StringBuilder b, List<Object> l) {
        b.append('[');
        for (int i = 0; i < l.size(); i++) {
            write(b, l.get(i));
            if (i + 1 < l.size()) b.append(',');
        }
        b.append(']');
    }

    private static void quote(StringBuilder b, String s) {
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
    }
}
