package org.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TEST SUPPORT ONLY — see JSONException for why this shim exists.
 * Package-private recursive-descent parser shared by JSONObject/JSONArray.
 *
 * Value mapping (matches what the app's code paths expect):
 *   object  -> LinkedHashMap<String,Object>
 *   array   -> ArrayList<Object>
 *   string  -> String
 *   number  -> Long when it fits, otherwise Double
 *   true/false -> Boolean
 *   null    -> null
 */
final class JsonParser {
    private final String src;
    private int pos;

    private JsonParser(String src) {
        this.src = src == null ? "" : src;
    }

    static Object parse(String src) throws JSONException {
        JsonParser p = new JsonParser(src);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (p.pos != p.src.length()) {
            throw new JSONException("trailing data at " + p.pos);
        }
        return v;
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
            else break;
        }
    }

    private Object value() throws JSONException {
        if (pos >= src.length()) throw new JSONException("unexpected end");
        char c = src.charAt(pos);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (src.startsWith("true", pos)) {
            pos += 4;
            return Boolean.TRUE;
        }
        if (src.startsWith("false", pos)) {
            pos += 5;
            return Boolean.FALSE;
        }
        if (src.startsWith("null", pos)) {
            pos += 4;
            return null;
        }
        return number();
    }

    private Map<String, Object> object() throws JSONException {
        Map<String, Object> map = new LinkedHashMap<>();
        expect('{');
        skipWs();
        if (peek() == '}') {
            pos++;
            return map;
        }
        while (true) {
            skipWs();
            String key = string();
            skipWs();
            expect(':');
            skipWs();
            map.put(key, value());
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            expect('}');
            return map;
        }
    }

    private List<Object> array() throws JSONException {
        List<Object> list = new ArrayList<>();
        expect('[');
        skipWs();
        if (peek() == ']') {
            pos++;
            return list;
        }
        while (true) {
            skipWs();
            list.add(value());
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            expect(']');
            return list;
        }
    }

    private String string() throws JSONException {
        expect('"');
        StringBuilder b = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') return b.toString();
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (pos >= src.length()) break;
            char e = src.charAt(pos++);
            switch (e) {
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'u':
                    if (pos + 4 > src.length()) throw new JSONException("bad \\u");
                    try {
                        b.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                    } catch (NumberFormatException ex) {
                        throw new JSONException("bad \\u", ex);
                    }
                    pos += 4;
                    break;
                default:
                    throw new JSONException("bad escape \\" + e);
            }
        }
        throw new JSONException("unterminated string");
    }

    private Object number() throws JSONException {
        int start = pos;
        if (peek() == '-' || peek() == '+') pos++;
        boolean frac = false;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c >= '0' && c <= '9') {
                pos++;
            } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                frac = true;
                pos++;
            } else {
                break;
            }
        }
        if (pos == start) throw new JSONException("not a value at " + start);
        String tok = src.substring(start, pos);
        try {
            if (!frac) {
                long l = Long.parseLong(tok);
                return l;
            }
        } catch (NumberFormatException ignored) {
            // fall through to double (out of long range)
        }
        try {
            return Double.valueOf(tok);
        } catch (NumberFormatException ex) {
            throw new JSONException("bad number " + tok, ex);
        }
    }

    private char peek() {
        return pos < src.length() ? src.charAt(pos) : '\0';
    }

    private void expect(char c) throws JSONException {
        if (pos >= src.length() || src.charAt(pos) != c) {
            throw new JSONException("expected '" + c + "' at " + pos);
        }
        pos++;
    }
}
