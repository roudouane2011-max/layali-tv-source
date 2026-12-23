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
public final class Store {
    private static final String ALIAS = "itpv_key_v1";
    private static SharedPreferences sp;
    private static final Set<String> favs = new HashSet<>();
    private static int currentProfile;

    // AUDIT P0-1: a stored sources blob that cannot be decrypted/parsed is
    // NOT an empty list. While this flag is set, no save/export may
    // overwrite or publish the (presumed non-empty) stored blob.
    private static volatile boolean sourcesUnreadable;
    /** Rows in the last successfully parsed stored blob; -1 = unreadable. */
    private static volatile int sourcesStoredCount = -1;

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

    private static boolean storedSourcesBlobPresent() {
        if (sp == null) return false;
        String enc = sp.getString("srcs", null);
        if (enc != null && !enc.isEmpty()) return true;
        String legacy = sp.getString("src", null);
        return legacy != null && !legacy.isEmpty();
    }

    private Store() {}

    public static synchronized void init(Context c) {
        if (sp != null) return;
        sp = c.getApplicationContext().getSharedPreferences("itpv", Context.MODE_PRIVATE);
        purgeLegacyAccountKeys();
        currentProfile = sp.getInt("profile_current", 0);
        loadFavsFor(currentProfile);
    }

    /** Public accessor for cross-cutting UI state (e.g. forced display mode). */
    public static synchronized SharedPreferences sp() { return sp; }

    private static String favKey(int profileId) { return profileId == 0 ? "fav" : "fav_" + profileId; }

    // ---- sync dirty flag: any local mutation that has not been uploaded yet ----
    public static synchronized void markSyncDirty() {
        if (sp != null) sp.edit().putInt("sync_dirty", 1).apply();
    }

    public static synchronized boolean syncDirty() {
        return sp != null && sp.getInt("sync_dirty", 0) == 1;
    }

    public static synchronized void clearSyncDirty() {
        if (sp != null) sp.edit().putInt("sync_dirty", 0).apply();
    }

    /** String->long map persisted as a JSON object (timestamps, tombstones). */
    private static Map<String, Long> readLongMap(String pref) {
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

    private static void writeLongMap(String pref, Map<String, Long> m) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, Long> e : m.entrySet()) o.put(e.getKey(), e.getValue());
            sp.edit().putString(pref, o.toString()).apply();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    private static Map<String, Map<String, Long>> readNestedLongMap(String pref) {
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

    private static void writeNestedLongMap(String pref, Map<String, Map<String, Long>> m) {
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

    private static String uuidForProfileId(int id) {
        for (ProfileInfo p : readProfiles()) if (p.id == id) return p.uuid == null ? "" : p.uuid;
        return "";
    }

    private static int idForUuid(String uuid) {
        if (uuid == null) return -1;
        for (ProfileInfo p : readProfiles()) if (uuid.equals(p.uuid)) return p.id;
        return -1;
    }

    // ---- favourite add-stamps + removal tombstones (per profile uuid) ----
    private static String favStampKey(int profileId) { return favKey(profileId) + "_at"; }

    public static synchronized Map<String, Long> favoriteStampsForUuid(String uuid) {
        int id = idForUuid(uuid);
        if (id < 0) return new HashMap<>();
        return readLongMap(favStampKey(id));
    }

    public static synchronized Map<String, Long> favoriteTombsForUuid(String uuid) {
        Map<String, Map<String, Long>> all = readNestedLongMap("fav_tombs");
        Map<String, Long> m = all.get(uuid);
        return m == null ? new HashMap<>() : new HashMap<>(m);
    }

    public static synchronized void applyRemoteFavorites(String uuid,
            Map<String, Long> remoteStamps, Map<String, Long> remoteTombs) {
        int id = idForUuid(uuid);
        if (id < 0) return;
        Map<String, Long> stamps = readLongMap(favStampKey(id));
        Set<String> stored = sp.getStringSet(favKey(id), null);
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
        sp.edit().putStringSet(favKey(id), alive).apply();
        writeLongMap(favStampKey(id), newStamps);
        Map<String, Map<String, Long>> all = readNestedLongMap("fav_tombs");
        if (tombs.isEmpty()) all.remove(uuid); else all.put(uuid, tombs);
        writeNestedLongMap("fav_tombs", all);
        if (id == currentProfile) loadFavsFor(id);
    }

    private static void loadFavsFor(int profileId) {
        favs.clear();
        Set<String> f = sp.getStringSet(favKey(profileId), null);
        if (f != null) favs.addAll(f);
    }

    // ---- favourites / last played (per current profile) ----
    public static boolean isFav(Channel c) { return favs.contains(c.key()); }

    /** Copy of the current profile's favourite keys (channel list filter). */
    public static synchronized Set<String> favoriteKeys() { return new HashSet<>(favs); }

    /** Cheap favourites change stamp for browse filter keys
     *  (v1.109): size + key hash; any toggle changes it. */
    public static synchronized long favouritesStamp() {
        long h = favs.size();
        for (String k : favs) h = h * 31L + k.hashCode();
        return h;
    }

    public static boolean toggleFav(Channel c) {
        String k = c.key();
        boolean now;
        long ts = System.currentTimeMillis();
        if (favs.contains(k)) { favs.remove(k); now = false; } else { favs.add(k); now = true; }
        sp.edit().putStringSet(favKey(currentProfile), new HashSet<>(favs)).apply();
        String uuid = uuidForProfileId(currentProfile);
        Map<String, Long> stamps = readLongMap(favStampKey(currentProfile));
        Map<String, Map<String, Long>> allTombs = readNestedLongMap("fav_tombs");
        Map<String, Long> tombs = allTombs.getOrDefault(uuid, new HashMap<>());
        if (now) {
            stamps.put(k, ts);
            tombs.remove(k);
        } else {
            stamps.remove(k);
            tombs.put(k, ts);
        }
        writeLongMap(favStampKey(currentProfile), stamps);
        if (tombs.isEmpty()) allTombs.remove(uuid); else allTombs.put(uuid, tombs);
        writeNestedLongMap("fav_tombs", allTombs);
        markSyncDirty();
        return now;
    }

    // ---- built-in free catalogue toggle (point 3); default ON so a fresh
    // install has legal content before any subscription is added ----
    public static boolean freeCatalogOn() {
        return sp == null || sp.getBoolean("free_catalog_on", true);
    }

    public static void setFreeCatalogOn(boolean on) {
        if (sp != null) sp.edit().putBoolean("free_catalog_on", on).apply();
    }

    // ---- provider promo trailers (owner decision 2026-12-23): external
    // content from the provider panel, so OFF by default; the Settings
    // toggle ("providertrailers": 0=off, 1=on) is the only way in ----
    public static boolean providerTrailersOn() {
        return sp != null && sp.getInt("set_providertrailers", 0) == 1;
    }

    // ---- licence/trial (prepared; enforcement off until server live) ----
    public static boolean licenceEnforced() {
        return sp != null && sp.getBoolean("licence_enforced", false);
    }
    public static boolean licensed() {
        return sp != null && sp.getBoolean("licensed", false);
    }
    public static long trialStartMs() {
        return sp == null ? 0 : sp.getLong("trial_start_ms", 0);
    }
    public static LicencePolicy.State licenceState() {
        return LicencePolicy.state(licenceEnforced(), licensed(),
                trialStartMs(), System.currentTimeMillis());
    }

    public static void setLast(Channel c) { sp.edit().putString("last", c.key()).apply(); }

    public static String lastKey() { return sp.getString("last", ""); }

    public static void setLastKey(String key) {
        sp.edit().putString("last", key == null ? "" : key)
                .putLong("lastkey_at", System.currentTimeMillis()).apply();
        markSyncDirty();
    }

    public static void setLastKeyRemote(String key, long at) {
        sp.edit().putString("last", key == null ? "" : key).putLong("lastkey_at", at).apply();
    }

    public static long lastKeyAt() { return sp.getLong("lastkey_at", 0); }

    // ---- cross-process focus memory (N1) -------------------------------
    // The live focus key lives on the View tree; this survives the process
    // being killed while the player is in front (routine on a 1.6 GB TV).
    // FocusMemory owns packing, validation and the 24 h expiry.

    /**
     * Last saved focus key for a prefs SLOT (build it with
     * FocusMemory.slot(...)), or null when absent/stale. Takes the slot
     * itself so the caller and the store cannot disagree about the name.
     */
    public static String focusKey(String slot) {
        SharedPreferences p = sp();
        if (p == null || !validSlot(slot)) return null;
        return FocusMemory.unpack(p.getString(slot, null), System.currentTimeMillis());
    }

    /** Persist a slot's focus key (no-op for unusable keys). */
    public static void putFocusKey(String slot, String key) {
        SharedPreferences p = sp();
        String packed = FocusMemory.pack(System.currentTimeMillis(), key);
        if (p == null || !validSlot(slot) || packed == null) return;
        try {
            // commit(), not apply(): this runs in onPause, right before the
            // system may kill the process while the player is in front —
            // exactly the case this memory exists for.
            p.edit().putString(slot, packed).commit();
        } catch (Throwable ignored) {
            // a failed focus write must never break a pause
        }
    }

    /** Forget a slot's focus key (called when the screen finishes). */
    public static void clearFocusKey(String slot) {
        SharedPreferences p = sp();
        if (p == null || !validSlot(slot)) return;
        p.edit().remove(slot).apply();
    }

    private static boolean validSlot(String slot) {
        return slot != null && slot.startsWith("fk_") && slot.length() <= 64;
    }


    // ---- plain (non-sensitive) settings ----
    public static int settingInt(String key, int def) { return sp.getInt("set_" + key, def); }

    public static boolean hasSetting(String key) { return sp.contains("set_" + key); }

    /** Hide unavailable (dead-health or disconnected-source) channels. Default ON:
     *  untouched installs hide them; the Settings toggle can turn showing back on. */
    public static boolean hideUnavailable() {
        return sp.contains("set_hidebad") ? sp.getInt("set_hidebad", 1) == 1 : true;
    }

    public static void putSetting(String key, int value) {
        // v1.115: one edit, one apply. The old path applied twice
        // (value, then markSyncDirty) and every apply rewrites the
        // whole prefs file — which also holds encrypted sources and
        // history — so a settings tap queued two full-file writes
        // behind sync/catalog writes and could stall for seconds.
        sp.edit().putInt("set_" + key, value)
                .putLong("set_at_" + key, System.currentTimeMillis())
                .putInt("sync_dirty", 1).apply();
    }

    /** Remote apply: keep the sender's timestamp so last-write-wins compares fairly. */
    public static void putSettingRemote(String key, int value, long at) {
        sp.edit().putInt("set_" + key, value).putLong("set_at_" + key, at).apply();
    }

    public static long settingAt(String key) { return sp.getLong("set_at_" + key, 0); }

    // ---- per-channel track choice (descriptor survives playlist refreshes better than a track id) ----
    public static void saveTrackChoice(String channelKey, int type, String descriptor) {
        String prefKey = "trk" + type + "_" + channelKey;
        long ts = System.currentTimeMillis();
        Map<String, Long> at = readLongMap("trk_at");
        Map<String, Long> del = readLongMap("trk_del");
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
        writeLongMap("trk_at", at);
        writeLongMap("trk_del", del);
        markSyncDirty();
    }

    public static synchronized Map<String, Long> exportTrackAts() { return readLongMap("trk_at"); }

    public static synchronized Map<String, Long> exportTrackDels() { return readLongMap("trk_del"); }

    /** Per-key last-write-wins merge of track choices (values + add/delete timestamps). */
    public static synchronized void applyRemoteTrackChoices(Map<String, String> remoteVals,
            Map<String, Long> remoteAts, Map<String, Long> remoteDels) {
        Map<String, String> localVals = exportTrackChoices();
        Map<String, Long> localAts = readLongMap("trk_at");
        Map<String, Long> localDels = readLongMap("trk_del");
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
        writeLongMap("trk_at", localAts);
        writeLongMap("trk_del", localDels);
    }

    public static String trackChoice(String channelKey, int type) {
        return sp.getString("trk" + type + "_" + channelKey, "");
    }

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

    private static List<ProfileInfo> readProfiles() {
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

    private static void writeProfiles(List<ProfileInfo> list) {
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
            markSyncDirty();
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveProfiles failed: " + e.getClass().getSimpleName());
        }
    }

    /** Remote profile merge by uuid: newer name/color wins, favourites union. Returns local id. */
    public static synchronized int applyRemoteProfile(String uuid, String name, int color, long updatedAt, Set<String> remoteFavs) {
        return applyRemoteProfile(uuid, name, color, updatedAt, remoteFavs, null);
    }

    /** Full remote profile merge: name/color/kids follow updatedAt; favourites merge separately. */
    public static synchronized int applyRemoteProfile(String uuid, String name, int color, long updatedAt,
                                                      Set<String> remoteFavs, Boolean remoteKids) {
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
            Set<String> stored = sp.getStringSet(favKey(localId), null);
            if (stored != null) cur.addAll(stored);
            cur.addAll(remoteFavs);
            sp.edit().putStringSet(favKey(localId), cur).apply();
            if (localId == currentProfile) loadFavsFor(localId);
        }
        return localId;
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
                Set<String> fb = sp.getStringSet(favKey(b.id), null);
                if (fb != null && !fb.isEmpty()) {
                    Set<String> fa = new HashSet<>();
                    Set<String> stored = sp.getStringSet(favKey(a.id), null);
                    if (stored != null) fa.addAll(stored);
                    fa.addAll(fb);
                    sp.edit().putStringSet(favKey(a.id), fa).apply();
                }
                if (currentProfile == b.id) {
                    currentProfile = a.id;
                    sp.edit().putInt("profile_current", a.id).apply();
                    loadFavsFor(a.id);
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
    public static synchronized void healProfiles() {
        healDuplicateProfiles(readProfiles());
    }

    public static synchronized Set<String> favoritesForUuid(String uuid) {
        for (ProfileInfo p : readProfiles()) {
            if (uuid.equals(p.uuid)) {
                Set<String> s = p.id == currentProfile ? new HashSet<>(favs) : sp.getStringSet(favKey(p.id), null);
                return s == null ? Collections.<String>emptySet() : new HashSet<>(s);
            }
        }
        return Collections.emptySet();
    }

    // ---- watch history (recently watched + resume position for seekable items) ----
    public static final class HistoryEntry {
        public String key, name, group, logo, url;
        public long positionMs, durationMs, at;
    }

    private static String historyKeyFor(int profileId) { return "history_" + profileId; }

    /** One-time move of the legacy global history into the first (main) profile. */
    private static void migrateLegacyHistory() {
        String legacy = sp.getString("history", null);
        if (legacy == null) return;
        List<ProfileInfo> ps = readProfiles();
        int seedId = ps.isEmpty() ? 0 : ps.get(0).id;
        String seedKey = historyKeyFor(seedId);
        if (!sp.contains(seedKey)) sp.edit().putString(seedKey, legacy).apply();
        sp.edit().remove("history").apply();
    }

    public static synchronized List<HistoryEntry> historyList() {
        migrateLegacyHistory();
        return readHistoryFor(currentProfile);
    }

    private static List<HistoryEntry> readHistoryFor(int profileId) {
        List<HistoryEntry> out = new ArrayList<>();
        try {
            String raw = sp.getString(historyKeyFor(profileId), null);
            if (raw != null) {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    HistoryEntry e = new HistoryEntry();
                    e.key = o.optString("key");
                    e.name = o.optString("name");
                    e.group = o.optString("group");
                    e.logo = o.optString("logo");
                    e.url = o.optString("url");
                    e.positionMs = o.optLong("pos");
                    e.durationMs = o.optLong("dur");
                    e.at = o.optLong("at");
                    out.add(e);
                }
            }
        } catch (Exception ignored) {
            // corrupted history: start fresh
        }
        return out;
    }

    public static synchronized void replaceHistory(List<HistoryEntry> list) {
        writeHistoryFor(currentProfile, list, false);
    }

    /** History of a specific profile (for per-profile sync); empty when the uuid is unknown. */
    public static synchronized List<HistoryEntry> historyForUuid(String uuid) {
        int id = idForUuid(uuid);
        return id < 0 ? new ArrayList<>() : readHistoryFor(id);
    }

    public static synchronized void replaceHistoryForUuid(String uuid, List<HistoryEntry> list) {
        int id = idForUuid(uuid);
        if (id >= 0) writeHistoryFor(id, list, false);
    }

    // ---- history deletion tombstones (per profile id: key -> deletedAt) ----
    private static String histTombKey(int profileId) { return "hist_tombs_" + profileId; }

    public static synchronized Map<String, Long> historyTombsForUuid(String uuid) {
        int id = idForUuid(uuid);
        return id < 0 ? new HashMap<>() : readLongMap(histTombKey(id));
    }

    public static synchronized void applyHistoryTombsForUuid(String uuid, Map<String, Long> remote) {
        int id = idForUuid(uuid);
        if (id < 0 || remote == null || remote.isEmpty()) return;
        Map<String, Long> m = readLongMap(histTombKey(id));
        for (Map.Entry<String, Long> e : remote.entrySet())
            m.merge(e.getKey(), e.getValue(), (a, b) -> Math.max(a, b));
        writeLongMap(histTombKey(id), m);
    }

    /** Merge per-item watch progress and deletion tombstones without replacing newer local data. */
    public static synchronized boolean mergeHistoryForUuid(String uuid,
            List<HistoryEntry> remote, Map<String, Long> remoteTombs) {
        int id = idForUuid(uuid);
        if (id < 0) return false;
        List<HistoryEntry> local = readHistoryFor(id);
        Map<String, Long> localTombs = readLongMap(histTombKey(id));
        List<WatchHistoryMerge.Entry> left = new ArrayList<>();
        List<WatchHistoryMerge.Entry> right = new ArrayList<>();
        for (HistoryEntry e : local) left.add(toMergeEntry(e));
        if (remote != null) for (HistoryEntry e : remote) right.add(toMergeEntry(e));

        WatchHistoryMerge.Result result = WatchHistoryMerge.merge(
                left, right, localTombs, remoteTombs);
        List<HistoryEntry> merged = new ArrayList<>();
        for (WatchHistoryMerge.Entry e : result.entries) merged.add(fromMergeEntry(e));
        boolean changed = !sameHistory(local, merged)
                || !localTombs.equals(result.tombstones);
        if (!changed) return false;
        writeHistoryFor(id, merged, false);
        writeLongMap(histTombKey(id), result.tombstones);
        markSyncDirty();
        return true;
    }

    private static WatchHistoryMerge.Entry toMergeEntry(HistoryEntry e) {
        WatchHistoryMerge.Entry out = new WatchHistoryMerge.Entry();
        out.key = e.key; out.name = e.name; out.group = e.group;
        out.logo = e.logo; out.url = e.url;
        out.positionMs = e.positionMs; out.durationMs = e.durationMs; out.at = e.at;
        return out;
    }

    private static HistoryEntry fromMergeEntry(WatchHistoryMerge.Entry e) {
        HistoryEntry out = new HistoryEntry();
        out.key = e.key; out.name = e.name; out.group = e.group;
        out.logo = e.logo; out.url = e.url;
        out.positionMs = e.positionMs; out.durationMs = e.durationMs; out.at = e.at;
        return out;
    }

    private static boolean sameHistory(List<HistoryEntry> a, List<HistoryEntry> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            HistoryEntry x = a.get(i), z = b.get(i);
            if (!java.util.Objects.equals(x.key, z.key)
                    || !java.util.Objects.equals(x.name, z.name)
                    || !java.util.Objects.equals(x.group, z.group)
                    || !java.util.Objects.equals(x.logo, z.logo)
                    || !java.util.Objects.equals(x.url, z.url)
                    || x.positionMs != z.positionMs || x.durationMs != z.durationMs
                    || x.at != z.at) return false;
        }
        return true;
    }

    private static void writeHistoryFor(int profileId, List<HistoryEntry> list, boolean markDirty) {
        try {
            JSONArray a = new JSONArray();
            for (HistoryEntry e : list) {
                JSONObject o = new JSONObject();
                o.put("key", e.key == null ? "" : e.key);
                o.put("name", e.name == null ? "" : e.name);
                o.put("group", e.group == null ? "" : e.group);
                o.put("logo", e.logo == null ? "" : e.logo);
                o.put("url", e.url == null ? "" : e.url);
                o.put("pos", e.positionMs);
                o.put("dur", e.durationMs);
                o.put("at", e.at);
                a.put(o);
            }
            // commit(), not apply(): watch progress must survive
            // process death right after stopping a film (field
            // defect 2026-12-21). The payload is tiny (<=100 rows).
            sp.edit().putString(historyKeyFor(profileId), a.toString()).commit();
            if (markDirty) markSyncDirty();
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveHistory failed: " + e.getClass().getSimpleName());
        }
    }

    private static long lastHistorySyncNoticeMs;

    public static void saveHistory(HistoryEntry e) {
        saveHistory(e, false);
    }

    /** Persist progress locally; requestSync=true is used when playback leaves an item. */
    public static void saveHistory(HistoryEntry e, boolean requestSync) {
        boolean notifySync = false;
        synchronized (Store.class) {
            if (e == null || e.key == null || e.key.isEmpty()) return;
            List<HistoryEntry> l = historyList();
            for (int i = l.size() - 1; i >= 0; i--) {
                if (e.key.equals(l.get(i).key)) {
                    HistoryEntry stored = l.remove(i);
                    // Never let a zero/invalid write (stopped stream,
                    // error, not-yet-seekable, reset position) erase
                    // resumable progress (field defect 2026-12-21).
                    if (!PerfPolicy.historyWriteAllowed(stored.positionMs,
                            stored.durationMs, e.positionMs, e.durationMs)) {
                        e.positionMs = stored.positionMs;
                        e.durationMs = stored.durationMs;
                    }
                }
            }
            l.add(0, e);

            Map<String, Long> tombs = readLongMap(histTombKey(currentProfile));
            tombs.remove(e.key);
            while (l.size() > 100) {
                HistoryEntry dropped = l.remove(l.size() - 1);
                if (dropped.key != null && !dropped.key.isEmpty())
                    tombs.merge(dropped.key, dropped.at, (a, b) -> Math.max(a, b));
            }
            writeHistoryFor(currentProfile, l, true);
            writeLongMap(histTombKey(currentProfile), tombs);

            long now = System.currentTimeMillis();
            if (requestSync || now - lastHistorySyncNoticeMs >= 60_000L) {
                lastHistorySyncNoticeMs = now;
                notifySync = true;
            }
        }
        // Do not acquire SbSync's session lock while holding Store's monitor.
        if (notifySync) SbSync.noteLocalChange();
    }

    public static void removeHistory(String key) {
        if (key == null || key.isEmpty()) return;
        synchronized (Store.class) {
            List<HistoryEntry> l = historyList();
            for (int i = l.size() - 1; i >= 0; i--) if (key.equals(l.get(i).key)) l.remove(i);
            writeHistoryFor(currentProfile, l, true);
            Map<String, Long> tombs = readLongMap(histTombKey(currentProfile));
            tombs.put(key, System.currentTimeMillis());
            writeLongMap(histTombKey(currentProfile), tombs);
        }
        SbSync.noteLocalChange();
    }

    public static synchronized HistoryEntry historyFor(String key) {
        for (HistoryEntry e : historyList()) if (key.equals(e.key)) return e;
        return null;
    }

    // ---- per-source connection status (persisted; shown in the Sources page) ----
    /** state: 0 unknown, 1 connected, 2 disconnected (proven),
     *  3 expired, 4 degraded/transient (channels stay visible). */
    public static final class SourceStatus {
        public int state;
        public int fails;
        public long lastOk, lastFail, expMs;
        public String error = "";
    }

    public static synchronized SourceStatus sourceStatus(String key) {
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

    /** Record a load outcome. Zero timestamps keep the previously stored value. */
    public static synchronized void recordSourceStatus(String key, int state, long lastOk, long lastFail, long expMs, String error) {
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

    // ---- fast-load freshness (6h window, conditional refresh validators) ----
    /** Stored HTTP validators for a source: {etag, lastModified}, either may be "". */
    public static String sourceFingerprint(String key) {
        return key == null ? "" : sp.getString("src_fp_" + key.hashCode(), "");
    }
    public static void recordSourceFingerprint(String key, String fp) {
        if (key != null) sp.edit().putString("src_fp_" + key.hashCode(), fp).apply();
    }

    public static synchronized String[] sourceValidators(String key) {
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

    public static synchronized void recordSourceValidators(String key, String etag, String lastMod) {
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

    /** Last successful catalogue refresh (any source), for the honest freshness line. */
    public static synchronized long catalogUpdatedAt() {
        return sp.getLong("catalog_updated_at", 0);
    }

    public static synchronized void setCatalogUpdatedAt(long atMs) {
        if (atMs > 0) sp.edit().putLong("catalog_updated_at", atMs).apply();
    }

    // ---- per-endpoint playback health (measured outcomes only; keys are stream urls/markers) ----
    /** @return map url -> {successes, failures, stalls, ttffAvgMs}; parsed once per call site. */
    public static synchronized Map<String, long[]> healthAll() {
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

    private static JSONObject healthJson() {
        try {
            String raw = sp.getString("health", null);
            return raw == null ? new JSONObject() : new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Record one measured outcome. ttffMs<=0 means unmeasured (stall/failure events). */
    public static synchronized void recordHealth(String urlKey, boolean success, boolean failure, boolean stall, long ttffMs) {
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

    /**
     * One-time upgrade purge (v1.14): the removed secondary account path
     * left tokens, client config and sync gates in prefs. Delete exactly
     * those keys; local sources/profiles/settings are untouched.
     */
    private static void purgeLegacyAccountKeys() {
        try {
            java.util.Set<String> keys = sp.getAll().keySet();
            SharedPreferences.Editor ed = null;
            for (String k : keys) {
                if (k.startsWith("oauth") || k.equals("sync_wrap")
                        || k.equals("sync_last_at") || k.equals("sync_src_at")
                        || k.equals("sync_remote_ver")
                        || k.equals("sync_status_code")
                        || k.equals("sync_status_at")
                        || k.equals("account_email")
                        || k.equals("account_name")
                        || k.equals("account_sub")) {
                    if (ed == null) ed = sp.edit();
                    ed.remove(k);
                }
            }
            if (ed != null) ed.commit();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    // ---- Supabase session (encrypted with the device key; never synced) ----
    public static synchronized void saveSbSession(String json) {
        try {
            if (json == null) sp.edit().remove("sb_session").commit();
            else sp.edit().putString("sb_session", encrypt(json)).commit();
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveSbSession failed: " + e.getClass().getSimpleName());
        }
    }

    public static synchronized String loadSbSession() {
        try {
            String enc = sp.getString("sb_session", null);
            return enc == null ? null : decrypt(enc);
        } catch (Exception e) {
            return null;
        }
    }

    public static String accountPref(String key) { return sp.getString(key, ""); }

    public static void putAccountPref(String key, String value) { sp.edit().putString(key, value == null ? "" : value).apply(); }

    // ---- sync exports (track choices are only ever merged/exported, never logged) ----
    public static synchronized Map<String, String> exportTrackChoices() {
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getKey().startsWith("trk") && !e.getKey().equals("trk_at") && !e.getKey().equals("trk_del")
                    && e.getValue() instanceof String) out.put(e.getKey(), (String) e.getValue());
        }
        return out;
    }

    public static synchronized void importTrackChoices(Map<String, String> map) {
        if (map == null || map.isEmpty()) return;
        SharedPreferences.Editor ed = sp.edit();
        for (Map.Entry<String, String> e : map.entrySet()) ed.putString(e.getKey(), e.getValue());
        ed.apply();
    }

    public static synchronized String sourcesPlainJson() throws Exception {
        JSONObject w = new JSONObject();
        JSONArray a = new JSONArray();
        List<Source> list = loadSources();
        // AUDIT P0-1: backup/sync export must never publish an empty list
        // derived from an unreadable (or row-corrupt) stored blob.
        if (sourcesUnreadable || (list.isEmpty() && sourcesStoredCount > 0))
            throw new IllegalStateException("sources-unreadable");
        for (Source s : list) a.put(sourceToJson(s));
        w.put("active", activeSourceIndex());
        w.put("sources", a);
        long ts = sp.getLong("srcs_updated_at", 0);
        if (ts == 0 && !list.isEmpty()) {
            // One-time migration stamp for lists saved before per-source timestamps.
            long max = 0;
            for (Source s : list) max = Math.max(max, s.updatedAt);
            ts = max > 0 ? max : System.currentTimeMillis();
            sp.edit().putLong("srcs_updated_at", ts).apply();
        }
        w.put("updatedAt", ts);
        w.put("wipedAt", sp.getLong("srcs_wiped_at", 0));
        JSONArray tombs = new JSONArray();
        for (SrcTomb t : readSrcTombs()) {
            JSONObject o = new JSONObject();
            o.put("sid", t.sid); o.put("core", t.core); o.put("at", t.at);
            tombs.put(o);
        }
        w.put("tombstones", tombs);
        return w.toString();
    }

    private static List<Source> parseValidSources(JSONArray a) {
        return parseValidSourcesCounted(a, null);
    }

    /** As parseValidSources, but counts rows dropped as invalid into invalidOut[0]
     *  so a sync can report them instead of dropping them silently. */
    private static List<Source> parseValidSourcesCounted(JSONArray a, int[] invalidOut) {
        List<Source> list = new ArrayList<>();
        if (a == null) return list;
        boolean[] flags = new boolean[a.length()];
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) {
                Source s = sourceFromJson(o);
                flags[i] = s.valid();
                if (flags[i]) list.add(s);
            }
        }
        if (invalidOut != null && invalidOut.length > 0) invalidOut[0] = SyncReport.countInvalid(flags);
        return list;
    }

    /** Persist a merged/remote list preserving sender timestamps; never bumps per-source clocks. */
    private static boolean saveSourcesRemote(List<Source> list, int active, long globalTs,
                                             List<SrcTomb> tombs, long wipedAt) {
        // AUDIT P0-1: never overwrite a stored blob from an unreadable
        // local state, and never with an un-tombstoned empty list.
        loadSources(); // refresh unreadable/stored-count from the blob
        boolean intentionalClear = wipedAt > 0 || (tombs != null && !tombs.isEmpty());
        if (refuseSourcesOverwrite(sourcesUnreadable, storedSourcesBlobPresent(),
                list == null ? 0 : list.size(), intentionalClear)) {
            Guard.log(Level.ERROR, "store", "saveSourcesRemote refused: unreadable/empty overwrite");
            return false;
        }
        if (list == null) return false;
        try {
            JSONArray a = new JSONArray();
            for (Source s : list) {
                if (s.sid == null || s.sid.isEmpty()) s.sid = coreFingerprint(s);
                a.put(sourceToJson(s));
            }
            int act = list.isEmpty() ? 0 : Math.max(0, Math.min(active, list.size() - 1));
            long ts = Math.max(sp.getLong("srcs_updated_at", 0), globalTs);
            long wiped = list.isEmpty() ? Math.max(sp.getLong("srcs_wiped_at", 0), wipedAt) : 0;
            sp.edit().putString("srcs", encrypt(a.toString())).putInt("src_active", act)
                    .putLong("srcs_updated_at", ts).putLong("srcs_wiped_at", wiped).apply();
                invalidateSourcesCache();
            if (tombs != null) writeSrcTombs(tombs);
            markSyncDirty();
            return true;
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveSourcesRemote failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    public static synchronized boolean applySourcesJson(String plain) {
        try {
            JSONObject w = new JSONObject(plain);
            JSONArray a = w.optJSONArray("sources");
            if (a == null) return false;
            List<Source> list = parseValidSources(a);
            long wipedAt = w.optLong("wipedAt");
            List<SrcTomb> tombs = parseSrcTombs(w.optJSONArray("tombstones"));
            if (list.isEmpty()) {
                // An empty list only applies when it is an intentional, tombstoned clear.
                if (wipedAt <= 0 && tombs.isEmpty()) return false;
                return saveSourcesRemote(list, 0, w.optLong("updatedAt"), tombs, wipedAt);
            }
            for (Source s : list) if (s.updatedAt <= 0) s.updatedAt = w.optLong("updatedAt");
            return saveSourcesRemote(list, w.optInt("active", 0), w.optLong("updatedAt"), tombs, wipedAt);
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "applySources failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Union-merge a remote sources payload into the local list (per-source LWW + tombstones).
     * Concurrent offline additions on two devices both survive; a deletion wins only over
     * edits older than the tombstone; a newer edit resurrects. Returns the merged valid
     * count, or -1 when the payload must not touch local state (unreadable / un-tombstoned
     * empty list from a legacy peer).
     */
    public static synchronized int mergeRemoteSources(String plain) {
        return mergeRemoteSourcesDetailed(plain)[0];
    }

    /** mergeRemoteSources + honest counts: {mergedWinners|-1, invalidRemoteRows, remoteRows}. */
    public static synchronized int[] mergeRemoteSourcesDetailed(String plain) {
        int[] invalid = new int[1];
        int remoteRows = 0;
        try {
            JSONObject w = new JSONObject(plain);
            JSONArray ra = w.optJSONArray("sources");
            if (ra == null) return new int[]{-1, 0, 0};
            remoteRows = ra.length();
            long remoteTs = w.optLong("updatedAt");
            long remoteWiped = w.optLong("wipedAt");
            List<Source> remote = parseValidSourcesCounted(ra, invalid);
            List<SrcTomb> remoteTombs = parseSrcTombs(w.optJSONArray("tombstones"));
            List<Source> local = loadSources();
            if (sourcesUnreadable) {
                Guard.log(Level.ERROR, "store", "mergeSources refused: local sources unreadable");
                return new int[]{-1, invalid[0], remoteRows};
            }
            long localTs = sp.getLong("srcs_updated_at", 0);
            for (Source s : local) if (s.updatedAt <= 0) s.updatedAt = localTs;
            for (Source s : remote) if (s.updatedAt <= 0) s.updatedAt = remoteTs;
            List<SrcTomb> tombs = unionSrcTombs(readSrcTombs(), remoteTombs);

            // Pair remote<->local by sid, then by core fingerprint.
            java.util.Set<Source> usedLocal = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            Map<Source, Source> pairOfRemote = new java.util.IdentityHashMap<>();
            Map<Source, Source> pairOfLocal = new java.util.IdentityHashMap<>();
            for (Source r : remote) {
                Source match = null;
                for (Source l : local) {
                    if (usedLocal.contains(l)) continue;
                    if (r.sid != null && r.sid.equals(l.sid)) { match = l; break; }
                }
                if (match == null) {
                    String rc = coreFingerprint(r);
                    for (Source l : local) {
                        if (usedLocal.contains(l)) continue;
                        if (rc.equals(coreFingerprint(l))) { match = l; break; }
                    }
                }
                if (match != null) {
                    usedLocal.add(match);
                    pairOfRemote.put(r, match);
                    pairOfLocal.put(match, r);
                }
            }

            List<Source> winners = new ArrayList<>();
            Map<Source, Source> winnerForRemote = new java.util.IdentityHashMap<>();
            for (Source r : remote) {
                Source l = pairOfRemote.get(r);
                Source win;
                if (l != null) {
                    win = r.updatedAt >= l.updatedAt ? r : l;
                } else {
                    long tomb = tombAtFor(r, tombs);
                    if (tomb > 0 && tomb >= r.updatedAt) continue; // deleted elsewhere, not re-edited
                    win = r;
                }
                winners.add(win);
                winnerForRemote.put(r, win);
            }
            for (Source l : local) {
                if (pairOfLocal.containsKey(l)) continue;
                long tomb = tombAtFor(l, tombs);
                if (tomb > 0 && tomb >= l.updatedAt) continue;
                winners.add(l);
            }

            if (winners.isEmpty() && remote.isEmpty() && remoteWiped <= 0
                    && remoteTombs.isEmpty() && readSrcTombs().isEmpty()) {
                return new int[]{-1, invalid[0], remoteRows}; // legacy empty upload: never wipe local state for it
            }

            // Prune tombstones superseded by a surviving newer edit.
            List<SrcTomb> kept = new ArrayList<>();
            for (SrcTomb t : tombs) {
                boolean superseded = false;
                for (Source s : winners) {
                    boolean hit = (s.sid != null && s.sid.equals(t.sid)) || coreFingerprint(s).equals(t.core);
                    if (hit && s.updatedAt > t.at) { superseded = true; break; }
                }
                if (!superseded) kept.add(t);
            }

            // Active follows the newer payload, mapped by identity.
            int active = 0;
            if (remoteTs >= localTs && !remote.isEmpty()) {
                int raIdx = Math.max(0, Math.min(w.optInt("active", 0), remote.size() - 1));
                Source want = winnerForRemote.get(remote.get(raIdx));
                int ix = winners.indexOf(want);
                if (ix >= 0) active = ix;
            } else {
                int la = activeSourceIndex();
                if (la >= 0 && la < local.size()) {
                    int ix = winners.indexOf(local.get(la));
                    if (ix >= 0) active = ix;
                }
            }
            long globalTs = Math.max(localTs, remoteTs);
            if (!saveSourcesRemote(winners, active, globalTs, kept, remoteWiped))
                return new int[]{-1, invalid[0], remoteRows};
            Guard.log(Level.INFO, "store", "sources merged=" + winners.size()
                    + " remote=" + remote.size() + " local=" + local.size());
            return new int[]{winners.size(), invalid[0], remoteRows};
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "mergeSources failed: " + e.getClass().getSimpleName());
            return new int[]{-1, invalid[0], remoteRows};
        }
    }

    public static synchronized long sourcesUpdatedAt(String plain) {
        try { return new JSONObject(plain).optLong("updatedAt"); }
        catch (Exception e) { return 0; }
    }

    public static synchronized List<ProfileInfo> profiles() { return readProfiles(); }

    public static synchronized int currentProfileId() { return currentProfile; }

    public static synchronized String currentProfileName() {
        for (ProfileInfo p : readProfiles()) if (p.id == currentProfile) return p.name;
        return "";
    }

    public static synchronized void setCurrentProfile(int id) {
        currentProfile = id;
        sp.edit().putInt("profile_current", id).apply();
        loadFavsFor(id);
        Guard.log(Level.INFO, "store", "profile switched to " + id);
    }

    public static synchronized int addProfile(String name, int color) {
        List<ProfileInfo> list = readProfiles();
        int id = 0;
        for (ProfileInfo p : list) id = Math.max(id, p.id + 1);
        list.add(new ProfileInfo(id, name == null ? "" : name, color));
        writeProfiles(list);
        return id;
    }

    public static synchronized void renameProfile(int id, String name) {
        List<ProfileInfo> list = readProfiles();
        long now = System.currentTimeMillis();
        for (ProfileInfo p : list) if (p.id == id) {
            String nn = name == null ? "" : name;
            if (!nn.equals(p.name)) { p.name = nn; p.updatedAt = now; }
        }
        writeProfiles(list);
    }

    public static synchronized void setProfileColor(int id, int color) {
        List<ProfileInfo> list = readProfiles();
        long now = System.currentTimeMillis();
        for (ProfileInfo p : list) if (p.id == id) {
            if (p.color != color) { p.color = color; p.updatedAt = now; }
        }
        writeProfiles(list);
    }

    // ---- profile deletion tombstones (uuid -> deletedAt) so deletes propagate ----
    public static synchronized long profileTombAt(String uuid) {
        return readLongMap("prof_tombs").getOrDefault(uuid, 0L);
    }

    public static synchronized Map<String, Long> exportProfileTombs() {
        return readLongMap("prof_tombs");
    }

    private static void recordProfileTomb(String uuid, long at) {
        if (uuid == null || uuid.isEmpty()) return;
        Map<String, Long> m = readLongMap("prof_tombs");
        m.merge(uuid, at, (a, b) -> Math.max(a, b));
        if (m.size() > 200) {
            List<Map.Entry<String, Long>> es = new ArrayList<>(m.entrySet());
            es.sort((x, y) -> Long.compare(y.getValue(), x.getValue()));
            m.clear();
            for (int i = 0; i < 200 && i < es.size(); i++) m.put(es.get(i).getKey(), es.get(i).getValue());
        }
        writeLongMap("prof_tombs", m);
    }

    private static void dropProfileTomb(String uuid) {
        Map<String, Long> m = readLongMap("prof_tombs");
        if (m.remove(uuid) != null) writeLongMap("prof_tombs", m);
    }

    /** Remove a profile locally without recording a new tombstone. Caller handles tombstones. */
    private static void removeProfileById(int id) {
        List<ProfileInfo> list = readProfiles();
        if (list.size() <= 1) return;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id == id) list.remove(i);
        writeProfiles(list);
        sp.edit().remove(favKey(id)).remove(favStampKey(id))
                .remove(historyKeyFor(id)).remove("hist_tombs_" + id)
                .remove(lockKey(id, "ch")).remove(lockKey(id, "grp")).apply();
        if (currentProfile == id) setCurrentProfile(list.get(0).id);
    }

    /** Apply a remote profile deletion: wins only when at >= the profile's last edit. */
    public static synchronized void applyProfileTombstone(String uuid, long at) {
        int id = idForUuid(uuid);
        if (id < 0) { recordProfileTomb(uuid, at); return; }
        long updated = 0;
        for (ProfileInfo p : readProfiles()) if (p.id == id) updated = p.updatedAt;
        if (at < updated) { dropProfileTomb(uuid); return; }
        recordProfileTomb(uuid, at);
        removeProfileById(id);
    }

    public static synchronized void deleteProfile(int id) {
        String uuid = uuidForProfileId(id);
        recordProfileTomb(uuid, System.currentTimeMillis());
        removeProfileById(id);
    }

    // ---- kids mode + entry PIN (hash only, PIN never leaves this device) ----

    // P0 perf (council): isKidsProfile is called per catalogue item via
    // adult filtering; readProfiles() re-parsed the profiles JSON every
    // call. Cache keyed by (current profile, raw profiles string) — any
    // profile write changes the raw string and invalidates naturally.
    private static int kidsCacheProfile = Integer.MIN_VALUE;
    private static String kidsCacheRaw;
    private static boolean kidsCacheValue;

    public static synchronized boolean isKidsProfile() {
        String raw = sp == null ? null : sp.getString("profiles", null);
        if (currentProfile == kidsCacheProfile
                && (raw == null ? kidsCacheRaw == null : raw.equals(kidsCacheRaw)))
            return kidsCacheValue;
        boolean kids = false;
        for (ProfileInfo p : readProfiles()) if (p.id == currentProfile) { kids = p.kids; break; }
        kidsCacheProfile = currentProfile;
        kidsCacheRaw = raw;
        kidsCacheValue = kids;
        return kids;
    }

    public static synchronized boolean profileHasPin(int id) {
        for (ProfileInfo p : readProfiles()) {
            if (p.id == id) return p.pinHash != null && !p.pinHash.isEmpty();
        }
        return false;
    }

    // PIN hashing: PBKDF2-HMAC-SHA256, per-PIN random salt (phase 0; was unsalted SHA-256).
    // Stored format: pbkdf2$<iterations>$<salt b64>$<hash b64>. Legacy SHA-256 hashes
    // still verify once and are upgraded in place on success.
    private static final int PIN_ITERATIONS = 60000;

    public static String hashPin(String pin) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            byte[] dk = pbkdf2(pin == null ? "" : pin, salt, PIN_ITERATIONS);
            return "pbkdf2$" + PIN_ITERATIONS + "$"
                    + android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP) + "$"
                    + android.util.Base64.encodeToString(dk, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] pbkdf2(String pin, byte[] salt, int iterations) throws Exception {
        javax.crypto.spec.PBEKeySpec spec =
                new javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iterations, 256);
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
    }

    private static String legacyHashPin(String pin) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("layali-pin:" + (pin == null ? "" : pin))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean pinMatches(String stored, String pin) {
        if (stored == null || stored.isEmpty()) return false;
        try {
            if (stored.startsWith("pbkdf2$")) {
                String[] parts = stored.split("\\$");
                if (parts.length != 4) return false;
                int iters = Integer.parseInt(parts[1]);
                byte[] salt = android.util.Base64.decode(parts[2], android.util.Base64.NO_WRAP);
                byte[] want = android.util.Base64.decode(parts[3], android.util.Base64.NO_WRAP);
                byte[] got = pbkdf2(pin, salt, iters);
                return java.security.MessageDigest.isEqual(want, got);
            }
            return legacyHashPin(pin).equals(stored);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- PIN attempt lockout (PinPolicy) ----
    // Keys: "pin_fail_<profileId>" -> "<consecutiveFails>|<lastFailAtMs>".
    // Without this, the kids gate could be tried until it opened.

    /** {consecutiveFails, lastFailAtMs} — epoch ms needs a long. */
    private static long[] readPinFails(int id) {
        if (sp == null) return new long[]{0L, 0L};
        String raw = sp.getString("pin_fail_" + id, "");
        if (raw == null || raw.isEmpty()) return new long[]{0L, 0L};
        int bar = raw.indexOf('|');
        if (bar <= 0) return new long[]{0L, 0L};
        try {
            int fails = Integer.parseInt(raw.substring(0, bar).trim());
            long last = Long.parseLong(raw.substring(bar + 1).trim());
            return new long[]{Math.max(0L, fails), last};
        } catch (Exception e) {
            return new long[]{0L, 0L};
        }
    }

    private static void writePinFails(int id, int fails, long lastFailAt) {
        if (sp == null) return;
        if (fails <= 0) sp.edit().remove("pin_fail_" + id).apply();
        else sp.edit().putString("pin_fail_" + id, fails + "|" + lastFailAt).apply();
    }

    /** Alias kept for the PIN-set path: a new PIN forgets old failures. */

    /** Milliseconds the PIN pad stays locked (0 = usable). */
    public static synchronized long pinLockedMs(int id) {
        if (sp == null) return 0L;
        long[] s = readPinFails(id);
        return PinPolicy.lockRemainingMs((int) s[0], s[1], System.currentTimeMillis());
    }

    public static synchronized void clearPinFails(int id) {
        writePinFails(id, 0, 0L);
    }

    public static synchronized boolean verifyPin(int id, String pin) {
        String p = pin == null ? "" : pin.trim();
        long now = System.currentTimeMillis();
        long[] state = readPinFails(id);
        int fails = (int) state[0];
        long lastFailAt = state[1];
        // Locked pad: refuse even a CORRECT pin (the gate is the delay).
        if (PinPolicy.locked(fails, lastFailAt, now)) return false;
        List<ProfileInfo> list = readProfiles();
        for (ProfileInfo prof : list) {
            if (prof.id == id) {
                if (!pinMatches(prof.pinHash, p)) {
                    writePinFails(id, PinPolicy.afterFailure(fails, lastFailAt, now), now);
                    return false;
                }
                clearPinFails(id);
                if (prof.pinHash != null && !prof.pinHash.startsWith("pbkdf2$")) {
                    prof.pinHash = hashPin(p); // upgrade legacy hash in place
                    writeProfiles(list);
                }
                return true;
            }
        }
        return false;
    }

    public static synchronized void setProfileKids(int id, boolean kids) {
        List<ProfileInfo> list = readProfiles();
        long now = System.currentTimeMillis();
        for (ProfileInfo p : list) if (p.id == id) {
            if (p.kids != kids) { p.kids = kids; p.updatedAt = now; }
        }
        writeProfiles(list);
    }

    /** Empty pin clears the PIN. */
    public static synchronized void setProfilePin(int id, String pin) {
        String h = pin == null || pin.trim().isEmpty() ? "" : hashPin(pin.trim());
        List<ProfileInfo> list = readProfiles();
        for (ProfileInfo p : list) if (p.id == id) p.pinHash = h;
        writeProfiles(list);
        clearPinFails(id); // a new PIN (or a cleared one) forgets old failures
    }

    // ---- per-profile PIN lock lists (channels + categories, device-local) ----
    // A locked channel asks for the profile PIN before the player plays it.
    // Keys are per profile id, so switching profiles never shares locks.

    private static String lockKey(int id, String kind) { return "lock_" + kind + "_" + id; }

    public static synchronized Set<String> lockedChannels(int id) {
        Set<String> s = sp == null ? null : sp.getStringSet(lockKey(id, "ch"), null);
        return s == null ? new HashSet<String>() : new HashSet<>(s);
    }

    public static synchronized Set<String> lockedGroups(int id) {
        Set<String> s = sp == null ? null : sp.getStringSet(lockKey(id, "grp"), null);
        return s == null ? new HashSet<String>() : new HashSet<>(s);
    }

    public static synchronized void setLockedChannels(int id, Set<String> keys) {
        if (sp == null) return;
        if (keys == null || keys.isEmpty()) sp.edit().remove(lockKey(id, "ch")).apply();
        else sp.edit().putStringSet(lockKey(id, "ch"), new HashSet<>(keys)).apply();
    }

    public static synchronized void setLockedGroups(int id, Set<String> groups) {
        if (sp == null) return;
        if (groups == null || groups.isEmpty()) sp.edit().remove(lockKey(id, "grp")).apply();
        else sp.edit().putStringSet(lockKey(id, "grp"), new HashSet<>(groups)).apply();
    }

    /** True when the current profile locks this channel by key or by category. */
    public static synchronized boolean isChannelLocked(Channel c) {
        if (c == null || sp == null) return false;
        int pid = currentProfile;
        Set<String> ch = lockedChannels(pid);
        Set<String> gr = lockedGroups(pid);
        if (!ProfileLockPolicy.hasAny(ch, gr)) return false;
        return ProfileLockPolicy.locked(ch, gr, c.key(), c.group);
    }

    /** Flip the current profile's lock on this channel key. */
    public static synchronized void toggleChannelLock(Channel c) {
        if (c == null || sp == null) return;
        setLockedChannels(currentProfile,
                ProfileLockPolicy.toggle(lockedChannels(currentProfile), c.key()));
    }

    // ---- sources (encrypted list; legacy single "src" migrates on first read) ----
    private static String nz(String s) { return s == null ? "" : s; }

    /**
     * Deterministic legacy identity: same core endpoint+user on any device yields the
     * same id, so pre-upgrade lists merge instead of duplicating after migration.
     * Password/name edits keep the id; endpoint/user edits look like delete+add.
     */
    private static String coreFingerprint(Source s) {
        try {
            String core = s.type + "|" + nz(s.url).trim() + "|" + nz(s.host).trim() + "|" + nz(s.user).trim();
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(core.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("lg");
            for (int i = 0; i < 16; i++) sb.append(String.format(java.util.Locale.ROOT, "%02x", d[i] & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "lg" + nz(s.url).hashCode() + nz(s.host).hashCode();
        }
    }

    private static boolean sameSourceContent(Source a, Source b) {
        return a.type == b.type
                && nz(a.name).equals(nz(b.name)) && nz(a.url).equals(nz(b.url))
                && nz(a.host).equals(nz(b.host)) && nz(a.user).equals(nz(b.user))
                && nz(a.pass).equals(nz(b.pass)) && nz(a.epgUrl).equals(nz(b.epgUrl))
                && a.enabled == b.enabled && a.showLive == b.showLive
                && a.showMovies == b.showMovies && a.showSeries == b.showSeries
                && a.allowAdult == b.allowAdult;
    }

    /** One source-deletion tombstone: matches a source by sid OR by core fingerprint. */
    private static final class SrcTomb {
        String sid = "", core = "";
        long at;
    }

    private static List<SrcTomb> readSrcTombs() {
        List<SrcTomb> out = new ArrayList<>();
        try {
            String raw = sp.getString("src_tombs", null);
            if (raw == null) return out;
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                SrcTomb t = new SrcTomb();
                t.sid = o.optString("sid", "");
                t.core = o.optString("core", "");
                t.at = o.optLong("at");
                if (t.at > 0) out.add(t);
            }
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
        return out;
    }

    private static void writeSrcTombs(List<SrcTomb> tombs) {
        try {
            JSONArray a = new JSONArray();
            for (SrcTomb t : tombs) {
                JSONObject o = new JSONObject();
                o.put("sid", t.sid); o.put("core", t.core); o.put("at", t.at);
                a.put(o);
            }
            sp.edit().putString("src_tombs", a.toString()).apply();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    private static long tombAtFor(Source s, List<SrcTomb> tombs) {
        long best = 0;
        String core = coreFingerprint(s);
        for (SrcTomb t : tombs) {
            if ((s.sid != null && !s.sid.isEmpty() && s.sid.equals(t.sid)) || core.equals(t.core)) {
                best = Math.max(best, t.at);
            }
        }
        return best;
    }

    private static List<SrcTomb> parseSrcTombs(JSONArray a) {
        List<SrcTomb> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            SrcTomb t = new SrcTomb();
            t.sid = o.optString("sid", "");
            t.core = o.optString("core", "");
            t.at = o.optLong("at", o.optLong("deletedAt"));
            if (t.at > 0) out.add(t);
        }
        return out;
    }

    /** Union tombstones by (sid,core), keeping the newest deletion time; newest 200 kept. */
    private static List<SrcTomb> unionSrcTombs(List<SrcTomb> x, List<SrcTomb> y) {
        Map<String, SrcTomb> byKey = new HashMap<>();
        for (SrcTomb t : x) mergeTomb(byKey, t);
        for (SrcTomb t : y) mergeTomb(byKey, t);
        List<SrcTomb> out = new ArrayList<>(byKey.values());
        out.sort((a, b) -> Long.compare(b.at, a.at));
        while (out.size() > 200) out.remove(out.size() - 1);
        return out;
    }

    private static void mergeTomb(Map<String, SrcTomb> byKey, SrcTomb t) {
        String k = (t.sid == null ? "" : t.sid) + "|" + (t.core == null ? "" : t.core);
        SrcTomb cur = byKey.get(k);
        if (cur == null || t.at > cur.at) byKey.put(k, t);
    }

    public static synchronized long sourcesWipedAt() { return sp.getLong("srcs_wiped_at", 0); }

    public static synchronized long sourcesUpdatedAtStored() { return sp.getLong("srcs_updated_at", 0); }

    private static JSONObject sourceToJson(Source s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", s.type);
        o.put("name", s.name == null ? "" : s.name);
        o.put("url", s.url == null ? "" : s.url);
        o.put("host", s.host == null ? "" : s.host);
        o.put("user", s.user == null ? "" : s.user);
        o.put("pass", s.pass == null ? "" : s.pass);
        o.put("epg", s.epgUrl == null ? "" : s.epgUrl);
        o.put("enabled", s.enabled);
        o.put("showLive", s.showLive);
        o.put("showMovies", s.showMovies);
        o.put("showSeries", s.showSeries);
        o.put("allowAdult", s.allowAdult);
        o.put("sid", s.sid == null ? "" : s.sid);
        o.put("su", s.updatedAt);
        return o;
    }

    private static Source sourceFromJson(JSONObject o) {
        Source s = new Source();
        s.type = o.optInt("type", Source.M3U);
        s.name = o.optString("name", "");
        s.url = o.optString("url", "");
        s.host = o.optString("host", "");
        s.user = o.optString("user", "");
        s.pass = o.optString("pass", "");
        s.epgUrl = o.optString("epg", "");
        s.enabled = o.optBoolean("enabled", true);
        s.showLive = o.optBoolean("showLive", true);
        s.showMovies = o.optBoolean("showMovies", true);
        s.showSeries = o.optBoolean("showSeries", true);
        s.allowAdult = o.optBoolean("allowAdult", false);
        s.sid = o.optString("sid", "");
        s.updatedAt = o.optLong("su", 0);
        if (s.sid.isEmpty()) s.sid = coreFingerprint(s);
        return s;
    }

    private static Source loadLegacySource() {
        try {
            String enc = sp == null ? null : sp.getString("src", null);
            if (enc == null || enc.isEmpty()) {
                sourcesUnreadable = false;
                sourcesStoredCount = 0;
                return null;
            }
            Source s = sourceFromJson(new JSONObject(decrypt(enc)));
            if (!s.valid()) {
                sourcesUnreadable = true;
                sourcesStoredCount = -1;
                return null;
            }
            sourcesUnreadable = false;
            sourcesStoredCount = 1;
            return s;
        } catch (Exception e) {
            sourcesUnreadable = true;
            sourcesStoredCount = -1;
            Guard.log(Level.ERROR, "store", "loadSource failed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    // v1.97 sources cache (IPTVnator portal-store idea, adapted):
    // decrypt+JSON parse once per stored-blob fingerprint; every caller
    // still gets deep copies, so caller mutation can never poison it.
    private static String cachedSourcesKey;
    private static List<Source> cachedSources;
    private static boolean cachedSourcesUnreadable;
    private static int cachedSourcesStoredCount;
    static int sourcesDecryptCount;
    static int sourcesCacheHits;
    static long sourcesLastDecryptMs = -1;

    private static Source copySource(Source s) {
        Source c = new Source();
        c.type = s.type; c.name = s.name; c.url = s.url; c.host = s.host;
        c.user = s.user; c.pass = s.pass; c.epgUrl = s.epgUrl;
        c.enabled = s.enabled; c.showLive = s.showLive;
        c.showMovies = s.showMovies; c.showSeries = s.showSeries;
        c.allowAdult = s.allowAdult; c.sid = s.sid; c.updatedAt = s.updatedAt;
        return c;
    }

    private static List<Source> copySources(List<Source> in) {
        List<Source> out = new ArrayList<>(in.size());
        for (Source s : in) out.add(copySource(s));
        return out;
    }

    /** Drop the cache; the fingerprint key would catch the change anyway,
     *  this just frees the copies at the moment of the write. */
    static synchronized void invalidateSourcesCache() {
        cachedSourcesKey = null;
        cachedSources = null;
    }

    public static synchronized List<Source> loadSources() {
        String enc = sp == null ? null : sp.getString("srcs", null);
        String legacyEnc = sp == null ? null : sp.getString("src", null);
        String key = (enc == null ? "" : enc.hashCode() + ":" + enc.length())
                + "|" + (legacyEnc == null ? "" : legacyEnc.hashCode() + ":" + legacyEnc.length());
        if (cachedSources != null && key.equals(cachedSourcesKey)) {
            sourcesCacheHits++;
            sourcesUnreadable = cachedSourcesUnreadable;
            sourcesStoredCount = cachedSourcesStoredCount;
            return copySources(cachedSources);
        }
        long t0 = System.nanoTime();
        List<Source> out = loadSourcesUncached(enc);
        sourcesDecryptCount++;
        sourcesLastDecryptMs = (System.nanoTime() - t0) / 1000000L;
        cachedSourcesKey = key;
        cachedSources = copySources(out);
        cachedSourcesUnreadable = sourcesUnreadable;
        cachedSourcesStoredCount = sourcesStoredCount;
        Guard.log(Level.INFO, "store", "loadSources decrypt+parse "
                + sourcesLastDecryptMs + "ms n=" + out.size());
        return out;
    }

    private static List<Source> loadSourcesUncached(String enc) {
        List<Source> out = new ArrayList<>();
        if (enc != null && !enc.isEmpty()) {
            try {
                JSONArray a = new JSONArray(decrypt(enc));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) {
                        Source s = sourceFromJson(o);
                        if (s.valid()) out.add(s);
                    }
                }
                // AUDIT P0-1: rows present but none valid = corrupt blob,
                // not an intentionally empty list.
                sourcesUnreadable = a.length() > 0 && out.isEmpty();
                sourcesStoredCount = sourcesUnreadable ? -1 : a.length();
                if (sourcesUnreadable)
                    Guard.log(Level.ERROR, "store", "loadSources: stored rows all invalid");
                return out;
            } catch (Exception e) {
                // Decrypt/JSON failure != empty: flag it, keep the blob,
                // and do NOT fall back to the older legacy source.
                sourcesUnreadable = true;
                sourcesStoredCount = -1;
                Guard.log(Level.ERROR, "store", "loadSources failed: " + e.getClass().getSimpleName());
                return out;
            }
        }
        Source legacy = loadLegacySource();
        if (legacy != null) out.add(legacy);
        return out;
    }

    public static synchronized int activeSourceIndex() {
        List<Source> l = loadSources();
        if (l.isEmpty()) return -1;
        int a = sp.getInt("src_active", 0);
        return a < 0 || a >= l.size() ? 0 : a;
    }

    /**
     * Central local save. Reconciles against the previously persisted list: assigns stable
     * ids, stamps per-source mutation times for added/edited entries, records tombstones
     * for removed entries, and bumps the list clock only on a real change (add/edit/delete/
     * reorder/active) — never merely because a sync uploaded the list.
     */
    public static synchronized boolean saveSources(List<Source> list, int active) {
        try {
            List<Source> prev = loadSources();
            // AUDIT P0-1: every local edit starts from loadSources(); if
            // that read failed, prev/list are not the real state and any
            // save would destroy the stored blob. Refuse until recovered.
            // (A readable list may still be intentionally emptied:
            // delete-last-source keeps working and tombstones the wipe.)
            if (refuseSourcesOverwrite(sourcesUnreadable, storedSourcesBlobPresent(),
                    list == null ? 0 : list.size(), true)) {
                Guard.log(Level.ERROR, "store", "saveSources refused: stored sources unreadable");
                return false;
            }
            if (list == null) return false;
            long now = System.currentTimeMillis();
            java.util.Set<Source> used = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            boolean changed = false;
            List<String> newOrder = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                Source s = list.get(i);
                Source match = null;
                if (s.sid != null && !s.sid.isEmpty()) {
                    for (Source p : prev) {
                        if (!used.contains(p) && s.sid.equals(p.sid)) { match = p; break; }
                    }
                }
                if (match == null) {
                    String core = coreFingerprint(s);
                    for (Source p : prev) {
                        if (!used.contains(p) && core.equals(coreFingerprint(p))) { match = p; break; }
                    }
                }
                if (match == null && i < prev.size() && !used.contains(prev.get(i))
                        && (s.sid == null || s.sid.isEmpty())) {
                    match = prev.get(i); // editor rebuilt the object at the same slot
                }
                if (match == null) {
                    if (s.sid == null || s.sid.isEmpty()) s.sid = UUID.randomUUID().toString();
                    s.updatedAt = now;
                    changed = true;
                } else {
                    used.add(match);
                    if (s.sid == null || s.sid.isEmpty()) s.sid = match.sid;
                    if (!sameSourceContent(s, match)) {
                        s.updatedAt = now;
                        changed = true;
                    } else if (match.updatedAt > 0) {
                        s.updatedAt = match.updatedAt;
                    }
                }
                newOrder.add(s.sid);
            }
            List<SrcTomb> tombs = readSrcTombs();
            for (Source p : prev) {
                if (!used.contains(p)) {
                    SrcTomb t = new SrcTomb();
                    t.sid = p.sid == null ? "" : p.sid;
                    t.core = coreFingerprint(p);
                    t.at = now;
                    tombs.add(t);
                    changed = true;
                }
            }
            // Drop tombstones for sources that are alive again (re-added after deletion).
            tombs.removeIf(t -> {
                for (Source s : list) {
                    boolean hit = (t.sid != null && t.sid.equals(s.sid)) || t.core.equals(coreFingerprint(s));
                    if (hit && s.updatedAt >= t.at) return true;
                }
                return false;
            });
            tombs = unionSrcTombs(tombs, new ArrayList<SrcTomb>());
            List<String> prevOrder = new ArrayList<>();
            for (Source p : prev) prevOrder.add(p.sid);
            int act = list.isEmpty() ? 0 : Math.max(0, Math.min(active, list.size() - 1));
            boolean orderChanged = !newOrder.equals(prevOrder) || act != sp.getInt("src_active", 0);
            if (orderChanged) changed = true;
            if (changed) {
                long wiped = list.isEmpty() ? now : 0;
                JSONArray a = new JSONArray();
                for (Source s : list) a.put(sourceToJson(s));
                sp.edit().putString("srcs", encrypt(a.toString())).putInt("src_active", act)
                        .putLong("srcs_updated_at", now).putLong("srcs_wiped_at", wiped).apply();
                invalidateSourcesCache();
                writeSrcTombs(tombs);
                markSyncDirty();
            }
            return true;
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveSources failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Legacy single-source save: replaces the active source (or creates the first one). */
    public static synchronized boolean saveSource(Source s) {
        List<Source> l = loadSources();
        int a = activeSourceIndex();
        if (l.isEmpty()) { l.add(s); a = 0; }
        else l.set(a < 0 ? 0 : a, s);
        return saveSources(l, a < 0 ? 0 : a);
    }

    /** Save from the source editor: index>=0 replaces that entry, index<0 appends. */
    public static synchronized boolean saveSourceAt(Source s, int index, boolean makeActive) {
        List<Source> l = loadSources();
        int a;
        if (index >= 0 && index < l.size()) { l.set(index, s); a = index; }
        else { l.add(s); a = l.size() - 1; }
        int active = makeActive ? a : activeSourceIndex();
        return saveSources(l, active < 0 ? a : active);
    }

    public static synchronized void setActiveSource(int index) {
        saveSources(loadSources(), index);
    }

    public static synchronized void deleteSource(int index) {
        List<Source> l = loadSources();
        if (index < 0 || index >= l.size()) return;
        int a = activeSourceIndex();
        l.remove(index);
        if (a > index) a--;
        if (a >= l.size()) a = Math.max(0, l.size() - 1);
        saveSources(l, a);
    }

    public static synchronized Source activeSourceOrNull() {
        List<Source> l = loadSources();
        int a = activeSourceIndex();
        return (a >= 0 && a < l.size()) ? l.get(a) : null;
    }

    public static Source loadSource() {
        Source s = activeSourceOrNull();
        return s != null && s.valid() ? s : null;
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    private static String decrypt(String b64) throws Exception {
        byte[] all = Base64.decode(b64, Base64.NO_WRAP);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
        return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
    }
}
