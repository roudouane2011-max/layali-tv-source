package org.json;

import java.util.ArrayList;
import java.util.List;

/**
 * TEST SUPPORT ONLY — minimal org.json.JSONArray (see JSONException).
 */
public class JSONArray {
    private final List<Object> list = new ArrayList<>();

    public JSONArray() { }

    public JSONArray(String source) throws JSONException {
        Object root = JsonParser.parse(source);
        if (!(root instanceof List)) {
            throw new JSONException("not an array: " + source);
        }
        @SuppressWarnings("unchecked")
        List<Object> asList = (List<Object>) root;
        list.addAll(asList);
    }

    JSONArray(List<Object> source) {
        list.addAll(source);
    }

    public int length() {
        return list.size();
    }

    public boolean isNull(int index) {
        return index < 0 || index >= list.size() || list.get(index) == null;
    }

    public JSONObject optJSONObject(int index) {
        if (index < 0 || index >= list.size()) return null;
        Object v = list.get(index);
        if (v instanceof JSONObject) return (JSONObject) v;
        if (v instanceof java.util.Map) {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> m = (java.util.Map<String, Object>) v;
            return new JSONObject(m);
        }
        return null;
    }

    public JSONArray optJSONArray(int index) {
        if (index < 0 || index >= list.size()) return null;
        Object v = list.get(index);
        if (v instanceof JSONArray) return (JSONArray) v;
        if (v instanceof java.util.List) {
            @SuppressWarnings("unchecked")
            java.util.List<Object> l = (java.util.List<Object>) v;
            return new JSONArray(l);
        }
        return null;
    }

    public String optString(int index) {
        return optString(index, "");
    }

    public String optString(int index, String fallback) {
        if (index < 0 || index >= list.size()) return fallback;
        Object v = list.get(index);
        if (v == null) return fallback;
        return String.valueOf(v);
    }

    public int optInt(int index) {
        return optInt(index, 0);
    }

    public int optInt(int index, int fallback) {
        if (index < 0 || index >= list.size()) return fallback;
        Object v = list.get(index);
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

    public Object opt(int index) {
        if (index < 0 || index >= list.size()) return null;
        return list.get(index);
    }

    public JSONArray put(Object value) {
        list.add(value);
        return this;
    }

    List<Object> raw() {
        return list;
    }

    @Override
    public String toString() {
        return JsonWriter.write(this);
    }
}
