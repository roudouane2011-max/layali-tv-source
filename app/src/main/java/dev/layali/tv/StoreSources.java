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
public final class StoreSources extends Store {
    StoreSources() {}
    private static final String ALIAS = "itpv_key_v1";

    public static String sourcesPlainJson() throws Exception {
        synchronized (Store.class) {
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
        if (Store.refuseSourcesOverwrite(sourcesUnreadable, Store.storedSourcesBlobPresent(),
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
            StoreSync.markSyncDirty();
            return true;
        } catch (Exception e) {
            Guard.log(Level.ERROR, "store", "saveSourcesRemote failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    public static boolean applySourcesJson(String plain) {
        synchronized (Store.class) {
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
    }

    /**
     * Union-merge a remote sources payload into the local list (per-source LWW + tombstones).
     * Concurrent offline additions on two devices both survive; a deletion wins only over
     * edits older than the tombstone; a newer edit resurrects. Returns the merged valid
     * count, or -1 when the payload must not touch local state (unreadable / un-tombstoned
     * empty list from a legacy peer).
     */
    public static int mergeRemoteSources(String plain) {
        synchronized (Store.class) {
            return mergeRemoteSourcesDetailed(plain)[0];
    
        }
    }

    /** mergeRemoteSources + honest counts: {mergedWinners|-1, invalidRemoteRows, remoteRows}. */
    public static int[] mergeRemoteSourcesDetailed(String plain) {
        synchronized (Store.class) {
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
    }

    public static long sourcesUpdatedAt(String plain) {
        synchronized (Store.class) {
            try { return new JSONObject(plain).optLong("updatedAt"); }
            catch (Exception e) { return 0; }
    
        }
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

    public static long sourcesWipedAt() {
        synchronized (Store.class) {     return sp.getLong("srcs_wiped_at", 0); 
        }
    }

    public static long sourcesUpdatedAtStored() {
        synchronized (Store.class) {     return sp.getLong("srcs_updated_at", 0); 
        }
    }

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
    static void invalidateSourcesCache() {
        synchronized (Store.class) {
            cachedSourcesKey = null;
            cachedSources = null;
    
        }
    }

    public static List<Source> loadSources() {
        synchronized (Store.class) {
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

    public static int activeSourceIndex() {
        synchronized (Store.class) {
            List<Source> l = loadSources();
            if (l.isEmpty()) return -1;
            int a = sp.getInt("src_active", 0);
            return a < 0 || a >= l.size() ? 0 : a;
    
        }
    }

    /**
     * Central local save. Reconciles against the previously persisted list: assigns stable
     * ids, stamps per-source mutation times for added/edited entries, records tombstones
     * for removed entries, and bumps the list clock only on a real change (add/edit/delete/
     * reorder/active) — never merely because a sync uploaded the list.
     */
    public static boolean saveSources(List<Source> list, int active) {
        synchronized (Store.class) {
            try {
                List<Source> prev = loadSources();
                // AUDIT P0-1: every local edit starts from loadSources(); if
                // that read failed, prev/list are not the real state and any
                // save would destroy the stored blob. Refuse until recovered.
                // (A readable list may still be intentionally emptied:
                // delete-last-source keeps working and tombstones the wipe.)
                if (Store.refuseSourcesOverwrite(sourcesUnreadable, Store.storedSourcesBlobPresent(),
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
                    StoreSync.markSyncDirty();
                }
                return true;
            } catch (Exception e) {
                Guard.log(Level.ERROR, "store", "saveSources failed: " + e.getClass().getSimpleName());
                return false;
            }
    
        }
    }

    /** Legacy single-source save: replaces the active source (or creates the first one). */
    public static boolean saveSource(Source s) {
        synchronized (Store.class) {
            List<Source> l = loadSources();
            int a = activeSourceIndex();
            if (l.isEmpty()) { l.add(s); a = 0; }
            else l.set(a < 0 ? 0 : a, s);
            return saveSources(l, a < 0 ? 0 : a);
    
        }
    }

    /** Save from the source editor: index>=0 replaces that entry, index<0 appends. */
    public static boolean saveSourceAt(Source s, int index, boolean makeActive) {
        synchronized (Store.class) {
            List<Source> l = loadSources();
            int a;
            if (index >= 0 && index < l.size()) { l.set(index, s); a = index; }
            else { l.add(s); a = l.size() - 1; }
            int active = makeActive ? a : activeSourceIndex();
            return saveSources(l, active < 0 ? a : active);
    
        }
    }

    public static void setActiveSource(int index) {
        synchronized (Store.class) {
            saveSources(loadSources(), index);
    
        }
    }

    public static void deleteSource(int index) {
        synchronized (Store.class) {
            List<Source> l = loadSources();
            if (index < 0 || index >= l.size()) return;
            int a = activeSourceIndex();
            l.remove(index);
            if (a > index) a--;
            if (a >= l.size()) a = Math.max(0, l.size() - 1);
            saveSources(l, a);
    
        }
    }

    public static Source activeSourceOrNull() {
        synchronized (Store.class) {
            List<Source> l = loadSources();
            int a = activeSourceIndex();
            return (a >= 0 && a < l.size()) ? l.get(a) : null;
    
        }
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

    static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    static String decrypt(String b64) throws Exception {
        byte[] all = Base64.decode(b64, Base64.NO_WRAP);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
        return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
    }
}
