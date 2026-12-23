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
public final class StoreProfiles extends Store {
    StoreProfiles() {}

    // ---- profiles (names/colors are not secret; stored plain, favourites stay per profile) ----
    public static final class ProfileInfo {
        public int id, color;
        public String name;
        /** Stable cross-device identity (sync merges by uuid, never by local int id). */
        public String uuid;
        public long updatedAt;
        /** Kids profile: adult filter forced on, no source exemptions. */
        public boolean kids;
        /** SHA-256 hash of the entry PIN ("" = no PIN). Never synced. */
        public String pinHash = "";
        ProfileInfo(int id, String name, int color) {
            this.id = id; this.name = name; this.color = color;
            this.uuid = UUID.randomUUID().toString();
            this.updatedAt = System.currentTimeMillis();
        }
    }

    static List<ProfileInfo> readProfiles() {
        List<ProfileInfo> out = new ArrayList<>();
        boolean dirty = false;
        try {
            String raw = sp.getString("profiles", null);
            if (raw != null) {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) {
                        ProfileInfo p = new ProfileInfo(o.optInt("id"), o.optString("name", ""), o.optInt("color"));
                        p.uuid = o.optString("uuid", "");
                        p.updatedAt = o.optLong("updatedAt");
                        p.kids = o.optBoolean("kids", false);
                        p.pinHash = o.optString("pinHash", "");
                        if (p.uuid.isEmpty()) { p.uuid = UUID.randomUUID().toString(); dirty = true; }
                        out.add(p);
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through to the default profile
        }
        if (out.isEmpty()) out.add(new ProfileInfo(0, "Profile 1", 0));
        if (dirty) writeProfiles(out);
        return out;
    }

    static void writeProfiles(List<ProfileInfo> list) {
        try {
            JSONArray a = new JSONArray();
            for (ProfileInfo p : list) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("color", p.color);
                o.put("uuid", p.uuid == null ? "" : p.uuid);
                o.put("updatedAt", p.updatedAt);
                o.put("kids", p.kids);
                o.put("pinHash", p.pinHash == null ? "" : p.pinHash);
                a.put(o);
            }
            sp.edit().putString("profiles", a.toString()).apply();
            StoreSync.markSyncDirty();
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveProfiles failed: " + e.getClass().getSimpleName());
        }
    }

    /** Remote profile merge by uuid: newer name/color wins, favourites union. Returns local id. */
    public static int applyRemoteProfile(String uuid, String name, int color, long updatedAt, Set<String> remoteFavs) {
        synchronized (Store.class) {
            return applyRemoteProfile(uuid, name, color, updatedAt, remoteFavs, null);
    
        }
    }

    /** Full remote profile merge: name/color/kids follow updatedAt; favourites merge separately. */
    public static int applyRemoteProfile(String uuid, String name, int color, long updatedAt,
                                                      Set<String> remoteFavs, Boolean remoteKids) {
        synchronized (Store.class) {
            List<ProfileInfo> list = readProfiles();
            healDuplicateProfiles(list);
            ProfileInfo found = null;
            for (ProfileInfo p : list) if (uuid.equals(p.uuid)) found = p;
            if (found == null) {
                // Same person arriving from the cloud: a legacy local copy may already carry
                // a different random uuid, so match on the normalised name and adopt the
                // cloud identity instead of adding a second identical profile.
                for (ProfileInfo p : list) {
                    if (normName(name).equals(normName(p.name)) && !name.isEmpty()) {
                        p.uuid = uuid;
                        found = p;
                        writeProfiles(list);
                        break;
                    }
                }
            }
            int localId;
            if (found == null) {
                localId = 0;
                for (ProfileInfo p : list) localId = Math.max(localId, p.id + 1);
                ProfileInfo np = new ProfileInfo(localId, name, color);
                np.uuid = uuid;
                np.updatedAt = updatedAt;
                if (remoteKids != null) np.kids = remoteKids;
                list.add(np);
                writeProfiles(list);
            } else {
                localId = found.id;
                if (updatedAt > found.updatedAt) {
                    found.name = name;
                    found.color = color;
                    if (remoteKids != null) found.kids = remoteKids;
                    found.updatedAt = updatedAt;
                    writeProfiles(list);
                }
            }
            if (remoteFavs != null && !remoteFavs.isEmpty()) {
                Set<String> cur = new HashSet<>();
                Set<String> stored = sp.getStringSet(Store.favKey(localId), null);
                if (stored != null) cur.addAll(stored);
                cur.addAll(remoteFavs);
                sp.edit().putStringSet(Store.favKey(localId), cur).apply();
                if (localId == currentProfile) StoreFavourites.loadFavsFor(localId);
            }
            return localId;
    
        }
    }

    /**
     * Self-heal for profiles duplicated by an older sync merge. Both copies may already
     * carry different random uuids (legacy readProfiles() materialised one), so identity
     * is compared by normalised name: keep the older profile, union favourites, remap
     * the current profile and drop the extra.
     */
    private static void healDuplicateProfiles(List<ProfileInfo> list) {
        for (int i = 0; i < list.size(); i++) {
            ProfileInfo a = list.get(i);
            String key = normName(a.name);
            if (key.isEmpty()) continue;
            for (int j = i + 1; j < list.size(); j++) {
                ProfileInfo b = list.get(j);
                if (!key.equals(normName(b.name))) continue;
                Set<String> fb = sp.getStringSet(Store.favKey(b.id), null);
                if (fb != null && !fb.isEmpty()) {
                    Set<String> fa = new HashSet<>();
                    Set<String> stored = sp.getStringSet(Store.favKey(a.id), null);
                    if (stored != null) fa.addAll(stored);
                    fa.addAll(fb);
                    sp.edit().putStringSet(Store.favKey(a.id), fa).apply();
                }
                if (currentProfile == b.id) {
                    currentProfile = a.id;
                    sp.edit().putInt("profile_current", a.id).apply();
                    StoreFavourites.loadFavsFor(a.id);
                }
                if (b.kids) a.kids = true;
                if ((a.pinHash == null || a.pinHash.isEmpty()) && b.pinHash != null) {
                    a.pinHash = b.pinHash;
                }
                list.remove(j);
                j--;
                writeProfiles(list);
                Guard.log(Level.INFO, "store", "merged duplicate profile");
            }
        }
    }

    /** Case/space-insensitive profile name used for duplicate detection. */
    private static String normName(String n) {
        if (n == null) return "";
        return n.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    /** Public entry point for the launch-time duplicate cleanup. */
    public static void healProfiles() {
        synchronized (Store.class) {
            healDuplicateProfiles(readProfiles());
    
        }
    }

    public static List<ProfileInfo> profiles() {
        synchronized (Store.class) {     return readProfiles(); 
        }
    }

    public static int currentProfileId() {
        synchronized (Store.class) {     return currentProfile; 
        }
    }

    public static String currentProfileName() {
        synchronized (Store.class) {
            for (ProfileInfo p : readProfiles()) if (p.id == currentProfile) return p.name;
            return "";
    
        }
    }

    public static void setCurrentProfile(int id) {
        synchronized (Store.class) {
            currentProfile = id;
            sp.edit().putInt("profile_current", id).apply();
            StoreFavourites.loadFavsFor(id);
            Guard.log(Level.INFO, "store", "profile switched to " + id);
    
        }
    }

    public static int addProfile(String name, int color) {
        synchronized (Store.class) {
            List<ProfileInfo> list = readProfiles();
            int id = 0;
            for (ProfileInfo p : list) id = Math.max(id, p.id + 1);
            list.add(new ProfileInfo(id, name == null ? "" : name, color));
            writeProfiles(list);
            return id;
    
        }
    }

    public static void renameProfile(int id, String name) {
        synchronized (Store.class) {
            List<ProfileInfo> list = readProfiles();
            long now = System.currentTimeMillis();
            for (ProfileInfo p : list) if (p.id == id) {
                String nn = name == null ? "" : name;
                if (!nn.equals(p.name)) { p.name = nn; p.updatedAt = now; }
            }
            writeProfiles(list);
    
        }
    }

    public static void setProfileColor(int id, int color) {
        synchronized (Store.class) {
            List<ProfileInfo> list = readProfiles();
            long now = System.currentTimeMillis();
            for (ProfileInfo p : list) if (p.id == id) {
                if (p.color != color) { p.color = color; p.updatedAt = now; }
            }
            writeProfiles(list);
    
        }
    }

    // ---- profile deletion tombstones (uuid -> deletedAt) so deletes propagate ----
    public static long profileTombAt(String uuid) {
        synchronized (Store.class) {
            return Store.readLongMap("prof_tombs").getOrDefault(uuid, 0L);
    
        }
    }

    public static Map<String, Long> exportProfileTombs() {
        synchronized (Store.class) {
            return Store.readLongMap("prof_tombs");
    
        }
    }

    private static void recordProfileTomb(String uuid, long at) {
        if (uuid == null || uuid.isEmpty()) return;
        Map<String, Long> m = Store.readLongMap("prof_tombs");
        m.merge(uuid, at, (a, b) -> Math.max(a, b));
        if (m.size() > 200) {
            List<Map.Entry<String, Long>> es = new ArrayList<>(m.entrySet());
            es.sort((x, y) -> Long.compare(y.getValue(), x.getValue()));
            m.clear();
            for (int i = 0; i < 200 && i < es.size(); i++) m.put(es.get(i).getKey(), es.get(i).getValue());
        }
        Store.writeLongMap("prof_tombs", m);
    }

    private static void dropProfileTomb(String uuid) {
        Map<String, Long> m = Store.readLongMap("prof_tombs");
        if (m.remove(uuid) != null) Store.writeLongMap("prof_tombs", m);
    }

    /** Remove a profile locally without recording a new tombstone. Caller handles tombstones. */
    private static void removeProfileById(int id) {
        List<ProfileInfo> list = readProfiles();
        if (list.size() <= 1) return;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id == id) list.remove(i);
        writeProfiles(list);
        sp.edit().remove(Store.favKey(id)).remove(StoreFavourites.favStampKey(id))
                .remove(StoreHistory.historyKeyFor(id)).remove("hist_tombs_" + id)
                .remove(StorePins.lockKey(id, "ch")).remove(StorePins.lockKey(id, "grp")).apply();
        if (currentProfile == id) setCurrentProfile(list.get(0).id);
    }

    /** Apply a remote profile deletion: wins only when at >= the profile's last edit. */
    public static void applyProfileTombstone(String uuid, long at) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id < 0) { recordProfileTomb(uuid, at); return; }
            long updated = 0;
            for (ProfileInfo p : readProfiles()) if (p.id == id) updated = p.updatedAt;
            if (at < updated) { dropProfileTomb(uuid); return; }
            recordProfileTomb(uuid, at);
            removeProfileById(id);
    
        }
    }

    public static void deleteProfile(int id) {
        synchronized (Store.class) {
            String uuid = Store.uuidForProfileId(id);
            recordProfileTomb(uuid, System.currentTimeMillis());
            removeProfileById(id);
    
        }
    }
}
