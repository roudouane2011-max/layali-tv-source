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
public final class StoreHistory extends Store {
    StoreHistory() {}

    // ---- watch history (recently watched + resume position for seekable items) ----
    public static final class HistoryEntry {
        public String key, name, group, logo, url;
        public long positionMs, durationMs, at;
    }

    static String historyKeyFor(int profileId) { return "history_" + profileId; }

    /** One-time move of the legacy global history into the first (main) profile. */
    private static void migrateLegacyHistory() {
        String legacy = sp.getString("history", null);
        if (legacy == null) return;
        List<StoreProfiles.ProfileInfo> ps = StoreProfiles.readProfiles();
        int seedId = ps.isEmpty() ? 0 : ps.get(0).id;
        String seedKey = historyKeyFor(seedId);
        if (!sp.contains(seedKey)) sp.edit().putString(seedKey, legacy).apply();
        sp.edit().remove("history").apply();
    }

    public static List<HistoryEntry> historyList() {
        synchronized (Store.class) {
            migrateLegacyHistory();
            return readHistoryFor(currentProfile);
    
        }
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

    public static void replaceHistory(List<HistoryEntry> list) {
        synchronized (Store.class) {
            writeHistoryFor(currentProfile, list, false);
    
        }
    }

    /** History of a specific profile (for per-profile sync); empty when the uuid is unknown. */
    public static List<HistoryEntry> historyForUuid(String uuid) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            return id < 0 ? new ArrayList<>() : readHistoryFor(id);
    
        }
    }

    public static void replaceHistoryForUuid(String uuid, List<HistoryEntry> list) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id >= 0) writeHistoryFor(id, list, false);
    
        }
    }

    // ---- history deletion tombstones (per profile id: key -> deletedAt) ----
    private static String histTombKey(int profileId) { return "hist_tombs_" + profileId; }

    public static Map<String, Long> historyTombsForUuid(String uuid) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            return id < 0 ? new HashMap<>() : Store.readLongMap(histTombKey(id));
    
        }
    }

    public static void applyHistoryTombsForUuid(String uuid, Map<String, Long> remote) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id < 0 || remote == null || remote.isEmpty()) return;
            Map<String, Long> m = Store.readLongMap(histTombKey(id));
            for (Map.Entry<String, Long> e : remote.entrySet())
                m.merge(e.getKey(), e.getValue(), (a, b) -> Math.max(a, b));
            Store.writeLongMap(histTombKey(id), m);
    
        }
    }

    /** Merge per-item watch progress and deletion tombstones without replacing newer local data. */
    public static boolean mergeHistoryForUuid(String uuid,
            List<HistoryEntry> remote, Map<String, Long> remoteTombs) {
        synchronized (Store.class) {
            int id = Store.idForUuid(uuid);
            if (id < 0) return false;
            List<HistoryEntry> local = readHistoryFor(id);
            Map<String, Long> localTombs = Store.readLongMap(histTombKey(id));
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
            Store.writeLongMap(histTombKey(id), result.tombstones);
            StoreSync.markSyncDirty();
            return true;
    
        }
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
            if (markDirty) StoreSync.markSyncDirty();
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveHistory failed: " + e.getClass().getSimpleName());
        }
    }

    private static long lastHistorySyncNoticeMs;

    public static void saveHistory(HistoryEntry e) {
        saveHistory(e, false);
    }

    /**
     * One shared worker for deferred progress writes (AUDIT-2, 2026-12-28).
     *
     * The channel-zap path used to do {@code new Thread(...).start()} per
     * save: rapid zapping spawned an OS thread per channel switch on
     * devices where thread creation is expensive, and the writes could land
     * out of order (a stale position written last wins, because the
     * zero-overwrite guard compares against whatever is already stored).
     *
     * A single FIFO worker fixes both: one thread for the whole app, and
     * saves apply in the order the playback produced them. Priority is
     * MIN_VALUE so a history write never competes with the player's decode
     * or network threads.
     *
     * Durability is unchanged: the method still ends in commit() (see
     * writeHistoryFor), and onStop()/onDestroy() keep calling the synchronous
     * saveHistory() directly so the final write of a session is never left
     * queued behind a process death.
     */
    private static final java.util.concurrent.ExecutorService DEFERRED =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        @Override public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "layali-history");
                            t.setPriority(Thread.MIN_PRIORITY);
                            return t;
                        }
                    });

    /** Queue a progress write off the calling (UI) thread. Never throws. */
    public static void saveDeferred(HistoryEntry e, boolean requestSync) {
        if (e == null || e.key == null || e.key.isEmpty()) return;
        final HistoryEntry copy = e;
        final boolean sync = requestSync;
        try {
            DEFERRED.execute(new Runnable() {
                @Override public void run() { saveHistory(copy, sync); }
            });
        } catch (Throwable t) {
            // Rejected/overflow: fall back to a synchronous write rather
            // than losing progress.
            Guard.log(Level.WARN, "store", "history deferred rejected: "
                    + t.getClass().getSimpleName());
            saveHistory(copy, sync);
        }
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

            Map<String, Long> tombs = Store.readLongMap(histTombKey(currentProfile));
            tombs.remove(e.key);
            while (l.size() > 100) {
                HistoryEntry dropped = l.remove(l.size() - 1);
                if (dropped.key != null && !dropped.key.isEmpty())
                    tombs.merge(dropped.key, dropped.at, (a, b) -> Math.max(a, b));
            }
            writeHistoryFor(currentProfile, l, true);
            Store.writeLongMap(histTombKey(currentProfile), tombs);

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
            Map<String, Long> tombs = Store.readLongMap(histTombKey(currentProfile));
            tombs.put(key, System.currentTimeMillis());
            Store.writeLongMap(histTombKey(currentProfile), tombs);
        }
        SbSync.noteLocalChange();
    }

    public static HistoryEntry historyFor(String key) {
        synchronized (Store.class) {
            for (HistoryEntry e : historyList()) if (key.equals(e.key)) return e;
            return null;
    
        }
    }
}
