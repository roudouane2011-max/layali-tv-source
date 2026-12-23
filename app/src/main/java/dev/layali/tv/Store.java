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
public class Store {
    static SharedPreferences sp;
    static final Set<String> favs = new HashSet<>();
    static int currentProfile;

    // AUDIT P0-1: a stored sources blob that cannot be decrypted/parsed is
    // NOT an empty list. While this flag is set, no save/export may
    // overwrite or publish the (presumed non-empty) stored blob.
    static volatile boolean sourcesUnreadable;
    /** Rows in the last successfully parsed stored blob; -1 = unreadable. */
    static volatile int sourcesStoredCount = -1;

    /** True when a stored sources blob exists but decrypt/JSON failed. */
    public static boolean sourcesUnreadable() { return sourcesUnreadable; }

    /** Pure guard: refuse to overwrite a non-empty stored blob from an
     *  empty/unreadable state. An intentional, tombstoned clear is the
     *  only empty write allowed over a readable stored list. */
    static boolean refuseSourcesOverwrite(boolean unreadable, boolean storedBlobPresent,
                                          int incomingCount, boolean intentionalClear) {
        if (!storedBlobPresent) return false;
        if (unreadable) return true;
        return incomingCount == 0 && !intentionalClear;
    }

    static boolean storedSourcesBlobPresent() {
        if (sp == null) return false;
        String enc = sp.getString("srcs", null);
        if (enc != null && !enc.isEmpty()) return true;
        String legacy = sp.getString("src", null);
        return legacy != null && !legacy.isEmpty();
    }

    Store() {}

    public static synchronized void init(Context c) {
        if (sp != null) return;
        sp = c.getApplicationContext().getSharedPreferences("itpv", Context.MODE_PRIVATE);
        StoreSession.purgeLegacyAccountKeys();
        currentProfile = sp.getInt("profile_current", 0);
        StoreFavourites.loadFavsFor(currentProfile);
    }

    /** Public accessor for cross-cutting UI state (e.g. forced display mode). */
    public static synchronized SharedPreferences sp() { return sp; }

    static String favKey(int profileId) { return profileId == 0 ? "fav" : "fav_" + profileId; }

    /** String->long map persisted as a JSON object (timestamps, tombstones). */
    static Map<String, Long> readLongMap(String pref) {
        Map<String, Long> out = new HashMap<>();
        try {
            String raw = sp.getString(pref, null);
            if (raw == null) return out;
            JSONObject o = new JSONObject(raw);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) { String k = it.next(); out.put(k, o.optLong(k)); }
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
        return out;
    }

    static void writeLongMap(String pref, Map<String, Long> m) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, Long> e : m.entrySet()) o.put(e.getKey(), e.getValue());
            sp.edit().putString(pref, o.toString()).apply();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    static Map<String, Map<String, Long>> readNestedLongMap(String pref) {
        Map<String, Map<String, Long>> out = new HashMap<>();
        try {
            String raw = sp.getString(pref, null);
            if (raw == null) return out;
            JSONObject o = new JSONObject(raw);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Map<String, Long> inner = new HashMap<>();
                JSONObject io = o.optJSONObject(k);
                if (io != null) {
                    java.util.Iterator<String> i2 = io.keys();
                    while (i2.hasNext()) { String k2 = i2.next(); inner.put(k2, io.optLong(k2)); }
                }
                out.put(k, inner);
            }
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
        return out;
    }

    static void writeNestedLongMap(String pref, Map<String, Map<String, Long>> m) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, Map<String, Long>> e : m.entrySet()) {
                JSONObject io = new JSONObject();
                for (Map.Entry<String, Long> e2 : e.getValue().entrySet()) io.put(e2.getKey(), e2.getValue());
                o.put(e.getKey(), io);
            }
            sp.edit().putString(pref, o.toString()).apply();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    static String uuidForProfileId(int id) {
        for (StoreProfiles.ProfileInfo p : StoreProfiles.readProfiles()) if (p.id == id) return p.uuid == null ? "" : p.uuid;
        return "";
    }

    static int idForUuid(String uuid) {
        if (uuid == null) return -1;
        for (StoreProfiles.ProfileInfo p : StoreProfiles.readProfiles()) if (uuid.equals(p.uuid)) return p.id;
        return -1;
    }
}
