package dev.layali.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local persistence. The source (link / password) is AES-GCM encrypted with an Android Keystore key. */
public final class StoreHealth extends Store {
    StoreHealth() {}

    // ---- per-source connection status (persisted; shown in the Sources page) ----
    /** state: 0 unknown, 1 connected, 2 disconnected (proven),
     *  3 expired, 4 degraded/transient (channels stay visible). */
    public static final class SourceStatus {
        public int state;
        public int fails;
        public long lastOk, lastFail, expMs;
        public String error = "";
    }

    public static SourceStatus sourceStatus(String key) {
        synchronized (Store.class) {
            if (key == null) return null;
            try {
                String raw = sp.getString("src_status", null);
                if (raw == null) return null;
                JSONObject o = new JSONObject(raw).optJSONObject(key);
                if (o == null) return null;
                SourceStatus st = new SourceStatus();
                st.state = o.optInt("state");
                st.lastOk = o.optLong("lastOk");
                st.lastFail = o.optLong("lastFail");
                st.expMs = o.optLong("exp");
                st.error = o.optString("error", "");
                st.fails = o.optInt("fails");
                // Migration/truth: one transient failure stored as
                // "disconnected" by older builds reads as degraded.
                st.state = TrustPolicy.effectiveSourceState(st.state,
                        st.lastOk, st.lastFail, st.error,
                        System.currentTimeMillis());
                return st;
            } catch (Exception e) {
                return null;
            }
    
        }
    }

    /** Record a load outcome. Zero timestamps keep the previously stored value. */
    public static void recordSourceStatus(String key, int state, long lastOk, long lastFail, long expMs, String error) {
        synchronized (Store.class) {
            if (key == null) return;
            try {
                JSONObject all;
                try {
                    String raw = sp.getString("src_status", null);
                    all = raw == null ? new JSONObject() : new JSONObject(raw);
                } catch (Exception e) {
                    all = new JSONObject();
                }
                JSONObject o = all.optJSONObject(key);
                if (o == null) o = new JSONObject();
                int prevFails = o.optInt("fails");
                int fails = state == TrustPolicy.SRC_CONNECTED ? 0
                        : (state == TrustPolicy.SRC_DEGRADED
                                || state == TrustPolicy.SRC_DISCONNECTED
                                || state == TrustPolicy.SRC_EXPIRED)
                                ? prevFails + 1 : prevFails;
                // A caller asking for "disconnected" from a transient
                // error is downgraded unless failures repeat.
                int effective = state;
                if (state == TrustPolicy.SRC_DISCONNECTED) {
                    effective = TrustPolicy.sourceStateAfterFailure(
                            o.optInt("state"),
                            TrustPolicy.classifySourceFailure(error), fails);
                }
                o.put("state", effective);
                o.put("fails", fails);
                if (lastOk > 0) o.put("lastOk", lastOk);
                if (lastFail > 0) o.put("lastFail", lastFail);
                if (expMs > 0) o.put("exp", expMs);
                else if (effective == TrustPolicy.SRC_CONNECTED) o.remove("exp");
                o.put("error", error == null ? "" : error);
                all.put(key, o);
                sp.edit().putString("src_status", all.toString()).apply();
            } catch (Exception e) {
                Guard.log(Level.WARN, "store", "recordSourceStatus failed: " + e.getClass().getSimpleName());
            }
    
        }
    }

    // ---- fast-load freshness (6h window, conditional refresh validators) ----
    /** Stored HTTP validators for a source: {etag, lastModified}, either may be "". */
    public static String sourceFingerprint(String key) {
        return key == null ? "" : sp.getString("src_fp_" + key.hashCode(), "");
    }
    public static void recordSourceFingerprint(String key, String fp) {
        if (key != null) sp.edit().putString("src_fp_" + key.hashCode(), fp).apply();
    }

    public static String[] sourceValidators(String key) {
        synchronized (Store.class) {
            String[] out = {"", ""};
            if (key == null) return out;
            try {
                String raw = sp.getString("src_status", null);
                if (raw == null) return out;
                JSONObject o = new JSONObject(raw).optJSONObject(key);
                if (o != null) {
                    out[0] = o.optString("etag", "");
                    out[1] = o.optString("lastMod", "");
                }
            } catch (Exception ignored) { Guard.ignored("store", ignored); }
            return out;
    
        }
    }

    public static void recordSourceValidators(String key, String etag, String lastMod) {
        synchronized (Store.class) {
            if (key == null) return;
            try {
                JSONObject all;
                try {
                    String raw = sp.getString("src_status", null);
                    all = raw == null ? new JSONObject() : new JSONObject(raw);
                } catch (Exception e) {
                    all = new JSONObject();
                }
                JSONObject o = all.optJSONObject(key);
                if (o == null) o = new JSONObject();
                if (etag != null && !etag.isEmpty()) o.put("etag", etag);
                if (lastMod != null && !lastMod.isEmpty()) o.put("lastMod", lastMod);
                all.put(key, o);
                sp.edit().putString("src_status", all.toString()).apply();
            } catch (Exception ignored) { Guard.ignored("store", ignored); }
    
        }
    }

    /** Last successful catalogue refresh (any source), for the honest freshness line. */
    public static long catalogUpdatedAt() {
        synchronized (Store.class) {
            return sp.getLong("catalog_updated_at", 0);
    
        }
    }

    public static void setCatalogUpdatedAt(long atMs) {
        synchronized (Store.class) {
            if (atMs > 0) sp.edit().putLong("catalog_updated_at", atMs).apply();
    
        }
    }

    // ---- per-endpoint playback health (measured outcomes only; keys are stream urls/markers) ----
    /** @return map url -> {successes, failures, stalls, ttffAvgMs}; parsed once per call site. */
    public static Map<String, long[]> healthAll() {
        synchronized (Store.class) {
            Map<String, long[]> out = new HashMap<>();
            try {
                String raw = sp.getString("health", null);
                if (raw != null) {
                    JSONObject o = new JSONObject(raw);
                    java.util.Iterator<String> it = o.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        JSONObject v = o.optJSONObject(k);
                        if (v == null) continue;
                        long ttSum = v.optLong("tts");
                        long ttn = v.optLong("ttn");
                        out.put(k, new long[]{v.optLong("s"), v.optLong("f"), v.optLong("st"),
                                ttn > 0 ? ttSum / ttn : 0});
                    }
                }
            } catch (Exception ignored) {
                // corrupted health: start fresh
            }
            return out;
    
        }
    }

    private static JSONObject healthJson() {
        try {
            String raw = sp.getString("health", null);
            return raw == null ? new JSONObject() : new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Record one measured outcome. ttffMs<=0 means unmeasured (stall/failure events). */
    public static void recordHealth(String urlKey, boolean success, boolean failure, boolean stall, long ttffMs) {
        synchronized (Store.class) {
            if (urlKey == null || urlKey.isEmpty()) return;
            try {
                JSONObject all = healthJson();
                JSONObject h = all.optJSONObject(urlKey);
                if (h == null) h = new JSONObject();
                if (success) h.put("s", h.optLong("s") + 1);
                if (failure) h.put("f", h.optLong("f") + 1);
                if (stall) h.put("st", h.optLong("st") + 1);
                if (ttffMs > 0) {
                    h.put("tts", h.optLong("tts") + ttffMs);
                    h.put("ttn", h.optLong("ttn") + 1);
                }
                all.put(urlKey, h);
                if (all.length() > 600) {
                    java.util.Iterator<String> it = all.keys();
                    int drop = all.length() - 500;
                    while (it.hasNext() && drop > 0) { it.next(); it.remove(); drop--; }
                }
                sp.edit().putString("health", all.toString()).apply();
            } catch (Exception e) {
                Guard.log(Level.WARN, "store", "recordHealth failed: " + e.getClass().getSimpleName());
            }
    
        }
    }
}
