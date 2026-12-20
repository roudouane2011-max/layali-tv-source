package dev.layali.tv;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;

/**
 * Persistent catalogue cache (framework SQLite, no extra dependencies — works in both
 * the manual javac pipeline and Gradle). Stores every raw source record so the unified
 * catalogue (representatives + alternatives) can be rebuilt without network on launch.
 */
public final class CatalogDb extends SQLiteOpenHelper {
    private static final String DB = "layali.db";
    private static final int VERSION = 1;

    public CatalogDb(Context c) {
        super(c.getApplicationContext(), DB, null, VERSION);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE channels ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT, url TEXT, group_name TEXT, logo TEXT, epg_id TEXT,"
                + "source_name TEXT, ua TEXT, referrer TEXT, cookie TEXT, unified_key TEXT)");
        db.execSQL("CREATE INDEX idx_channels_key ON channels(unified_key)");
        db.execSQL("CREATE INDEX idx_channels_key_id ON channels(unified_key, id)");
        db.execSQL("CREATE INDEX idx_channels_source ON channels(source_name)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        db.execSQL("DROP TABLE IF EXISTS channels");
        onCreate(db);
    }

    private volatile boolean indexReady;

    // ---- AUDIT P0 pure data guards (JVM-testable, no Android calls) ----

    /** Partial-refresh shrink guard: a new list under 30% of a snapshot
     *  of more than 100 rows is a partial/truncated fetch, not a real
     *  catalogue. Reject it and keep the snapshot. */
    static boolean shrinkRejected(int existingRows, int incomingCount) {
        return existingRows > 100 && incomingCount * 10L < existingRows * 3L;
    }

    /** Publish gate for one representative: only labels of currently
     *  enabled sources (plus the free catalogue when on) may publish.
     *  Deleted/renamed/disabled-source orphans are hidden. When the
     *  stored sources are unreadable, labels are unknown rather than
     *  deleted, so the snapshot stays visible. */
    static boolean labelPublishable(String label, java.util.Set<String> enabledLabels,
                                    boolean sourcesUnreadable) {
        if (sourcesUnreadable) return true;
        return label != null && !label.isEmpty()
                && enabledLabels != null && enabledLabels.contains(label);
    }

    /** Structural non-empty JSON array check (full parse still runs in
     *  the caller): "[]", "[ ]", truncated and non-array bodies fail. */
    static boolean isNonEmptyJsonArrayText(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.length() < 3 || t.charAt(0) != '[' || t.charAt(t.length() - 1) != ']')
            return false;
        for (int i = 1; i < t.length() - 1; i++) {
            char c = t.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') return true;
        }
        return false;
    }

    /** Composite index for representative/alternative lookups; created once,
     *  without a schema-version bump (upgrade would drop the catalogue). */
    private void ensureIndex(SQLiteDatabase db) {
        // AUDIT-003: DDL only on a writable handle. A read-only open
        // (full disk / recovery) must never attempt CREATE INDEX.
        if (indexReady || db.isReadOnly()) return;
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_key_id ON channels(unified_key, id)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_source ON channels(source_name)");
            indexReady = true;
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    public int count() {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT COUNT(*) FROM channels", null);
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    /** Progress callback: first partial representatives for instant home. */
    public interface RepProgress {
        void onPartial(java.util.List<Channel> repsSoFar);
    }

    public java.util.List<Channel> loadRepresentatives(int limit) {
        return loadRepresentatives(limit, null);
    }

    /**
     * Representatives (first record per unified key), resident-capped, via
     * KEYSET PAGING over the primary key with in-Java dedupe. Measured on
     * the owner's TV: a GROUP BY representatives query re-executed per
     * CursorWindow refill (~4s each, minutes total, 100% CPU) — the real
     * cold-open heaviness. Paged PK scans are sequential, each page query
     * is small, and a first partial page publishes home content early
     * while the rest loads in the background (lazy catalogue).
     */
    public java.util.List<Channel> loadRepresentatives(int limit, RepProgress progress) {
        // AUDIT-004: ONE sequential PK scan. Live representatives fill the
        // resident cap first (v1.61: a VOD-heavy source must not evict
        // Live); non-live representatives are deferred in the same scan
        // and appended only into the remaining room. Previously the whole
        // table was scanned twice (live pass, then VOD pass).
        java.util.List<Channel> live = new ArrayList<>();
        java.util.List<Channel> deferred = new ArrayList<>();
        java.util.List<String> deferredKeys = new ArrayList<>();
        java.util.HashMap<String, Integer> seenLive = new java.util.HashMap<>();
        java.util.HashMap<String, Integer> seenDeferred = new java.util.HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        long lastId = 0;
        boolean partialSent = false;
        while (true) {
            Cursor c = db.rawQuery(
                    "SELECT id,unified_key,name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                            + " FROM channels WHERE id>? ORDER BY id ASC LIMIT 4000",
                    new String[]{String.valueOf(lastId)});
            int rows = 0;
            try {
                while (c.moveToNext()) {
                    rows++;
                    lastId = c.getLong(0);
                    String key = c.getString(1);
                    if (key == null) key = "";
                    Channel ch = new Channel(c.getString(2), c.getString(3),
                            intern(c.getString(4)), c.getString(5),
                            intern(c.getString(8)), intern(c.getString(9)),
                            intern(c.getString(10)), intern(c.getString(6)),
                            intern(c.getString(7)));
                    boolean isLive = ch.kind() == Channel.KIND_LIVE;
                    java.util.List<Channel> bucket = isLive ? live : deferred;
                    java.util.HashMap<String, Integer> seen = isLive ? seenLive : seenDeferred;
                    // Deferred room shrinks as live grows; never retain
                    // more non-live reps than could still be appended.
                    int room = isLive ? limit : Math.max(0, limit - live.size());
                    Integer pos = seen.get(key);
                    if (pos == null) {
                        if (bucket.size() < room) {
                            seen.put(key, bucket.size());
                            bucket.add(ch);
                            if (!isLive) deferredKeys.add(key);
                        }
                    } else if (CategoryOrderPolicy.rank(ch.group)
                            < CategoryOrderPolicy.rank(bucket.get(pos).group)) {
                        // v1.64: Qur'an/nature/beIN group wins the
                        // representative over a free country group.
                        bucket.set(pos, ch);
                    }
                }
            } finally {
                c.close();
            }
            if (rows == 0) break;
            if (progress != null && !partialSent && live.size() >= 3000) {
                partialSent = true;
                progress.onPartial(new ArrayList<>(live));
            }
            // Live alone filled the cap: deferred can never be appended.
            if (live.size() >= limit) break;
        }
        java.util.List<Channel> out = live;
        if (out.size() < limit) {
            for (int i = 0; i < deferred.size(); i++) {
                if (out.size() >= limit) break;
                Channel ch = deferred.get(i);
                String key = deferredKeys.get(i);
                Integer pos = seenLive.get(key);
                if (pos == null) {
                    seenLive.put(key, out.size());
                    out.add(ch);
                } else if (CategoryOrderPolicy.rank(ch.group)
                        < CategoryOrderPolicy.rank(out.get(pos).group)) {
                    out.set(pos, ch);
                }
            }
        }
        return out;
    }

    /** All stored records for one unified key (alternatives, best first as inserted). */
    public java.util.List<Channel> loadByKey(String key) {
        java.util.List<Channel> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("channels",
                new String[]{"name", "url", "group_name", "logo", "epg_id", "source_name", "ua", "referrer", "cookie"},
                "unified_key=?", new String[]{key}, null, null, "id ASC");
        try {
            while (c.moveToNext() && out.size() < 8) out.add(rowToChannel(c));
        } finally {
            c.close();
        }
        return out;
    }

    /** Bounded interning for high-repetition fields (group/source/headers):
     *  57k resident records must not each own a copy of the same strings. */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> INTERN =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String intern(String v) {
        if (v == null || v.isEmpty()) return "";
        if (INTERN.size() > 8192) INTERN.clear();
        String prev = INTERN.putIfAbsent(v, v);
        return prev == null ? v : prev;
    }

    private static Channel rowToChannel(Cursor c) {
        return new Channel(c.getString(0), c.getString(1), intern(c.getString(2)), c.getString(3),
                intern(c.getString(6)), intern(c.getString(7)), intern(c.getString(8)),
                intern(c.getString(4)), intern(c.getString(5)));
    }

    /**
     * One row by unified key, read straight from the DB.
     *
     * Deep links (layali://watchnext/<key>) must resolve on a COLD
     * start, before the resident catalogue exists — the old code read
     * Catalog.get().all() synchronously and always missed. DB-first is
     * instant, needs no network, and works while the catalogue is
     * still loading.
     */
    public Channel findByKey(String unifiedKey) {
        if (unifiedKey == null || unifiedKey.isEmpty()) return null;
        SQLiteDatabase db = getReadableDatabase();
        ensureIndex(db);
        Cursor c = db.rawQuery(
                "SELECT name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                        + " FROM channels WHERE unified_key=? ORDER BY id ASC LIMIT 1",
                new String[]{unifiedKey});
        try {
            if (!c.moveToNext()) return null;
            return new Channel(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(6), c.getString(7), c.getString(8),
                    c.getString(4), c.getString(5));
        } finally {
            c.close();
        }
    }

    /** Delete one source's rows (free-catalogue toggle off). */
    public int deleteSource(String sourceName) {
        SQLiteDatabase db = getWritableDatabase();
        ensureIndex(db);
        return db.delete("channels", "source_name=?",
                new String[]{sourceName == null ? "" : sourceName});
    }

    public int countBySource(String sourceName) {
        SQLiteDatabase db = getReadableDatabase();
        ensureIndex(db);
        Cursor c = db.rawQuery("SELECT COUNT(*) FROM channels WHERE source_name=?",
                new String[]{sourceName == null ? "" : sourceName});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    /**
     * Incremental per-source persistence (lazy catalogue): replace only this
     * source's rows in one transaction. Other sources' rows — including
     * fresh, 304 and temporarily-dead ones — are never re-read, re-merged
     * or rewritten, so a partial refresh costs O(changed source), not
     * O(whole catalogue) in memory and IO.
     */
    public void replaceSource(String sourceName, java.util.List<Channel> rows) {
        // AUDIT P0-3: second line of defence at the DB boundary.
        if (rows == null || shrinkRejected(countBySource(sourceName), rows.size()))
            return;
        SQLiteDatabase db = getWritableDatabase();
        ensureIndex(db);
        db.beginTransaction();
        android.database.sqlite.SQLiteStatement ins = null;
        try {
            db.delete("channels", "source_name=?",
                    new String[]{sourceName == null ? "" : sourceName});
            ins = db.compileStatement(
                    "INSERT INTO channels(name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie,unified_key)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?)");
            for (Channel c : rows) {
                ins.bindString(1, c.name == null ? "" : c.name);
                ins.bindString(2, c.url == null ? "" : c.url);
                ins.bindString(3, c.group == null ? "" : c.group);
                ins.bindString(4, c.logo == null ? "" : c.logo);
                ins.bindString(5, c.epgId == null ? "" : c.epgId);
                ins.bindString(6, c.sourceName == null ? "" : c.sourceName);
                ins.bindString(7, c.ua == null ? "" : c.ua);
                ins.bindString(8, c.referrer == null ? "" : c.referrer);
                ins.bindString(9, c.cookie == null ? "" : c.cookie);
                ins.bindString(10, Catalog.unifiedKey(c));
                ins.executeInsert();
                ins.clearBindings();
            }
            db.setTransactionSuccessful();
        } finally {
            // AUDIT-002: release the native statement handle.
            if (ins != null) ins.close();
            db.endTransaction();
        }
    }

    /** Streaming per-source replace: dedupe by unified key (rep + up to 3
     *  alternatives) with only a counts map — no list copies. Measured:
     *  copies OOMed the 192MB heap during manual refresh on the TV. */
    public int replaceSourceStreaming(String sourceName, java.util.List<Channel> list, int cap) {
        // AUDIT P0-3: never replace a >100-row snapshot with a <30% list.
        if (list == null || shrinkRejected(countBySource(sourceName), list.size()))
            return -2;
        SQLiteDatabase db = getWritableDatabase();
        ensureIndex(db);
        java.util.HashMap<String, Integer> counts = new java.util.HashMap<>();
        int rows = 0;
        db.beginTransaction();
        android.database.sqlite.SQLiteStatement ins = null;
        try {
            db.delete("channels", "source_name=?",
                    new String[]{sourceName == null ? "" : sourceName});
            ins = db.compileStatement(
                    "INSERT INTO channels(name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie,unified_key)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?)");
            for (int pass = 0; pass < 2; pass++) {
            for (Channel c : list) {
                if ((c.kind() == Channel.KIND_LIVE) != (pass == 0)) continue;
                if (rows >= cap) break;
                String k = Catalog.unifiedKey(c);
                Integer n = counts.get(k);
                if (n != null && n >= 4) continue;
                counts.put(k, n == null ? 1 : n + 1);
                ins.bindString(1, c.name == null ? "" : c.name);
                ins.bindString(2, c.url == null ? "" : c.url);
                ins.bindString(3, c.group == null ? "" : c.group);
                ins.bindString(4, c.logo == null ? "" : c.logo);
                ins.bindString(5, c.epgId == null ? "" : c.epgId);
                ins.bindString(6, sourceName == null ? "" : sourceName);
                ins.bindString(7, c.ua == null ? "" : c.ua);
                ins.bindString(8, c.referrer == null ? "" : c.referrer);
                ins.bindString(9, c.cookie == null ? "" : c.cookie);
                ins.bindString(10, k);
                ins.executeInsert();
                ins.clearBindings();
                rows++;
            }
            }
            db.setTransactionSuccessful();
        } finally {
            // AUDIT-002: release the native statement handle.
            if (ins != null) ins.close();
            db.endTransaction();
        }
        return rows;
    }
}
