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
public final class StoreTracks extends Store {
    StoreTracks() {}

    // ---- per-channel track choice (descriptor survives playlist refreshes better than a track id) ----
    public static void saveTrackChoice(String channelKey, int type, String descriptor) {
        String prefKey = "trk" + type + "_" + channelKey;
        long ts = System.currentTimeMillis();
        Map<String, Long> at = Store.readLongMap("trk_at");
        Map<String, Long> del = Store.readLongMap("trk_del");
        if (descriptor == null || descriptor.isEmpty()) {
            // Auto-clear: record a deletion tombstone so the clear propagates.
            sp.edit().remove(prefKey).apply();
            at.remove(prefKey);
            del.put(prefKey, ts);
        } else {
            sp.edit().putString(prefKey, descriptor).apply();
            at.put(prefKey, ts);
            del.remove(prefKey);
        }
        Store.writeLongMap("trk_at", at);
        Store.writeLongMap("trk_del", del);
        StoreSync.markSyncDirty();
    }

    public static Map<String, Long> exportTrackAts() {
        synchronized (Store.class) {     return Store.readLongMap("trk_at"); 
        }
    }

    public static Map<String, Long> exportTrackDels() {
        synchronized (Store.class) {     return Store.readLongMap("trk_del"); 
        }
    }

    /** Per-key last-write-wins merge of track choices (values + add/delete timestamps). */
    public static void applyRemoteTrackChoices(Map<String, String> remoteVals,
            Map<String, Long> remoteAts, Map<String, Long> remoteDels) {
        synchronized (Store.class) {
            Map<String, String> localVals = exportTrackChoices();
            Map<String, Long> localAts = Store.readLongMap("trk_at");
            Map<String, Long> localDels = Store.readLongMap("trk_del");
            Set<String> keys = new HashSet<>();
            if (remoteVals != null) keys.addAll(remoteVals.keySet());
            if (remoteAts != null) keys.addAll(remoteAts.keySet());
            if (remoteDels != null) keys.addAll(remoteDels.keySet());
            SharedPreferences.Editor ed = sp.edit();
            boolean dirty = false;
            for (String k : keys) {
                long rAdd = remoteAts == null ? 0 : remoteAts.getOrDefault(k, 0L);
                long rDel = remoteDels == null ? 0 : remoteDels.getOrDefault(k, 0L);
                long lAdd = localAts.getOrDefault(k, 0L);
                long lDel = localDels.getOrDefault(k, 0L);
                long rTs = Math.max(rAdd, rDel);
                long lTs = Math.max(lAdd, lDel);
                if (rTs == 0 && lTs == 0) {
                    // Legacy peer (no stamps): import only what we do not have yet.
                    if (!localVals.containsKey(k) && remoteVals != null && remoteVals.containsKey(k)) {
                        ed.putString(k, remoteVals.get(k)); dirty = true;
                    }
                    continue;
                }
                if (rTs < lTs) continue;
                if (rDel > 0 && rDel >= rAdd) {
                    ed.remove(k); dirty = true;
                    localDels.put(k, rDel); localAts.remove(k); localVals.remove(k);
                } else if (remoteVals != null && remoteVals.containsKey(k)) {
                    ed.putString(k, remoteVals.get(k)); dirty = true;
                    localVals.put(k, remoteVals.get(k)); localAts.put(k, rAdd); localDels.remove(k);
                }
            }
            if (dirty) ed.apply();
            Store.writeLongMap("trk_at", localAts);
            Store.writeLongMap("trk_del", localDels);
    
        }
    }

    public static String trackChoice(String channelKey, int type) {
        return sp.getString("trk" + type + "_" + channelKey, "");
    }

    // ---- sync exports (track choices are only ever merged/exported, never logged) ----
    public static Map<String, String> exportTrackChoices() {
        synchronized (Store.class) {
            Map<String, String> out = new HashMap<>();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                if (e.getKey().startsWith("trk") && !e.getKey().equals("trk_at") && !e.getKey().equals("trk_del")
                        && e.getValue() instanceof String) out.put(e.getKey(), (String) e.getValue());
            }
            return out;
    
        }
    }

    public static void importTrackChoices(Map<String, String> map) {
        synchronized (Store.class) {
            if (map == null || map.isEmpty()) return;
            SharedPreferences.Editor ed = sp.edit();
            for (Map.Entry<String, String> e : map.entrySet()) ed.putString(e.getKey(), e.getValue());
            ed.apply();
    
        }
    }
}
