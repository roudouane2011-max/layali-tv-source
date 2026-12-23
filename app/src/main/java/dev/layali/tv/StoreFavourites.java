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
public final class StoreFavourites extends Store {
    StoreFavourites() {}

    // ---- favourite add-stamps + removal tombstones (per profile uuid) ----
    static String favStampKey(int profileId) { return Store.favKey(profileId) + "_at"; }

    public static Map<String, Long> favoriteStampsForUuid(String uuid) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id < 0) return new HashMap<>();
            return Store.readLongMap(favStampKey(id));
    
        }
    }

    public static Map<String, Long> favoriteTombsForUuid(String uuid) {
        synchronized (Store.class) {
            Map<String, Map<String, Long>> all = Store.readNestedLongMap("fav_tombs");
            Map<String, Long> m = all.get(uuid);
            return m == null ? new HashMap<>() : new HashMap<>(m);
    
        }
    }

    public static void applyRemoteFavorites(String uuid,
            Map<String, Long> remoteStamps, Map<String, Long> remoteTombs) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id < 0) return;
            Map<String, Long> stamps = Store.readLongMap(favStampKey(id));
            Set<String> stored = sp.getStringSet(Store.favKey(id), null);
            Map<String, Long> tombs = favoriteTombsForUuid(uuid);
            if (remoteStamps != null) for (Map.Entry<String, Long> e : remoteStamps.entrySet())
                stamps.merge(e.getKey(), e.getValue(), (a, b) -> Math.max(a, b));
            if (remoteTombs != null) for (Map.Entry<String, Long> e : remoteTombs.entrySet())
                tombs.merge(e.getKey(), e.getValue(), (a, b) -> Math.max(a, b));
            Set<String> keys = new HashSet<>(stamps.keySet());
            if (stored != null) keys.addAll(stored);
            Set<String> alive = new HashSet<>();
            Map<String, Long> newStamps = new HashMap<>();
            for (String k : keys) {
                long addAt = stamps.getOrDefault(k, 0L);
                long tombAt = tombs.getOrDefault(k, 0L);
                boolean present = addAt > 0 || (stored != null && stored.contains(k));
                boolean keep = present && (addAt > tombAt || tombAt == 0L);
                if (keep) { alive.add(k); newStamps.put(k, addAt); }
            }
            // Prune tombstones superseded by a newer re-add.
            tombs.entrySet().removeIf(e -> newStamps.getOrDefault(e.getKey(), 0L) > e.getValue());
            sp.edit().putStringSet(Store.favKey(id), alive).apply();
            Store.writeLongMap(favStampKey(id), newStamps);
            Map<String, Map<String, Long>> all = Store.readNestedLongMap("fav_tombs");
            if (tombs.isEmpty()) all.remove(uuid); else all.put(uuid, tombs);
            Store.writeNestedLongMap("fav_tombs", all);
            if (id == currentProfile) loadFavsFor(id);
    
        }
    }

    static void loadFavsFor(int profileId) {
        favs.clear();
        Set<String> f = sp.getStringSet(Store.favKey(profileId), null);
        if (f != null) favs.addAll(f);
    }

    // ---- favourites / last played (per current profile) ----
    public static boolean isFav(Channel c) { return favs.contains(c.key()); }

    /** Copy of the current profile's favourite keys (channel list filter). */
    public static Set<String> favoriteKeys() {
        synchronized (Store.class) {     return new HashSet<>(favs); 
        }
    }

    /** Cheap favourites change stamp for browse filter keys
     *  (v1.109): size + key hash; any toggle changes it. */
    public static long favouritesStamp() {
        synchronized (Store.class) {
            long h = favs.size();
            for (String k : favs) h = h * 31L + k.hashCode();
            return h;
    
        }
    }

    public static boolean toggleFav(Channel c) {
        String k = c.key();
        boolean now;
        long ts = System.currentTimeMillis();
        if (favs.contains(k)) { favs.remove(k); now = false; } else { favs.add(k); now = true; }
        sp.edit().putStringSet(Store.favKey(currentProfile), new HashSet<>(favs)).apply();
        String uuid = Store.uuidForProfileId(currentProfile);
        Map<String, Long> stamps = Store.readLongMap(favStampKey(currentProfile));
        Map<String, Map<String, Long>> allTombs = Store.readNestedLongMap("fav_tombs");
        Map<String, Long> tombs = allTombs.getOrDefault(uuid, new HashMap<>());
        if (now) {
            stamps.put(k, ts);
            tombs.remove(k);
        } else {
            stamps.remove(k);
            tombs.put(k, ts);
        }
        Store.writeLongMap(favStampKey(currentProfile), stamps);
        if (tombs.isEmpty()) allTombs.remove(uuid); else allTombs.put(uuid, tombs);
        Store.writeNestedLongMap("fav_tombs", allTombs);
        StoreSync.markSyncDirty();
        return now;
    }

    public static void setLast(Channel c) { sp.edit().putString("last", c.key()).apply(); }

    public static String lastKey() { return sp.getString("last", ""); }

    public static void setLastKey(String key) {
        sp.edit().putString("last", key == null ? "" : key)
                .putLong("lastkey_at", System.currentTimeMillis()).apply();
        StoreSync.markSyncDirty();
    }

    public static void setLastKeyRemote(String key, long at) {
        sp.edit().putString("last", key == null ? "" : key).putLong("lastkey_at", at).apply();
    }

    public static long lastKeyAt() { return sp.getLong("lastkey_at", 0); }

    public static Set<String> favoritesForUuid(String uuid) {
        synchronized (Store.class) {
            for (StoreProfiles.ProfileInfo p : StoreProfiles.readProfiles()) {
                if (uuid.equals(p.uuid)) {
                    Set<String> s = p.id == currentProfile ? new HashSet<>(favs) : sp.getStringSet(Store.favKey(p.id), null);
                    return s == null ? Collections.<String>emptySet() : new HashSet<>(s);
                }
            }
            return Collections.emptySet();
    
        }
    }
}
