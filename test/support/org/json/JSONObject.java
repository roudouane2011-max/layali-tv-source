package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TEST SUPPORT ONLY — minimal org.json.JSONObject (see JSONException).
 * Accessor semantics mirror the real class for the calls the app makes:
 * opt* never throw and never return null for scalar types.
 */
public class JSONObject {
    private final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() { }

    public JSONObject(String source) throws JSONException {
        Object root = JsonParser.parse(source);
        if (!(root instanceof Map)) {
            throw new JSONException("not an object: " + source);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> asMap = (Map<String, Object>) root;
        map.putAll(asMap);
    }

    // ---- accessors

    public boolean has(String key) {
        return map.containsKey(key);
    }

    public boolean isNull(String key) {
        return !map.containsKey(key) || map.get(key) == null;
    }

    public JSONObject optJSONObject(String key) {
        Object v = map.get(key);
        if (v instanceof JSONObject) return (JSONObject) v;
        if (v instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) v;
            return new JSONObject(m);
        }
        return null;
    }

    public JSONArray optJSONArray(String key) {
        Object v = map.get(key);
        if (v instanceof JSONArray) return (JSONArray) v;
        if (v instanceof java.util.List) {
            @SuppressWarnings("unchecked")
            java.util.List<Object> l = (java.util.List<Object>) v;
            return new JSONArray(l);
        }
        return null;
    }

    public String optString(String key) {
        return optString(key, "");
    }

    public String optString(String key, String fallback) {
        Object v = map.get(key);
        if (v == null) return fallback;
        if (v instanceof Double) {
            double d = (Double) v;
            if (d == Math.rint(d) && !Double.isInfinite(d)) {
                return String.valueOf((long) d);
            }
            return String.valueOf(d);
        }
        return String.valueOf(v);
    }

    public int optInt(String key) {
        return optInt(key, 0);
    }

    public int optInt(String key, int fallback) {
        Object v = map.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try {
                return (int) Double.parseDouble(((String) v).trim());
            } catch (Exception ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public long optLong(String key) {
        return optLong(key, 0L);
    }

    public long optLong(String key, long fallback) {
        Object v = map.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (Exception ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public boolean optBoolean(String key) {
        return optBoolean(key, false);
    }

    public boolean optBoolean(String key, boolean fallback) {
        Object v = map.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) {
            String s = ((String) v).trim();
            if ("true".equalsIgnoreCase(s)) return true;
            if ("false".equalsIgnoreCase(s)) return false;
        }
        return fallback;
    }

    public Object opt(String key) {
        return map.get(key);
    }

    // ---- mutators / views

    public JSONObject put(String key, Object value) {
        map.put(key, value);
        return this;
    }

    public JSONObject put(String key, String value) {
        map.put(key, value);
        return this;
    }

    public JSONObject put(String key, int value) {
        map.put(key, (long) value);
        return this;
    }

    public JSONObject put(String key, long value) {
        map.put(key, value);
        return this;
    }

    public JSONObject put(String key, boolean value) {
        map.put(key, value);
        return this;
    }

    public JSONObject remove(String key) {
        map.remove(key);
        return this;
    }

    public int length() {
        return map.size();
    }

    public Iterator<String> keys() {
        return map.keySet().iterator();
    }

    JSONObject(Map<String, Object> source) {
        map.putAll(source);
    }

    Map<String, Object> raw() {
        return map;
    }

    /** Compact, deterministic rendering (enough for request bodies). */
    @Override
    public String toString() {
        return JsonWriter.write(this);
    }
}
