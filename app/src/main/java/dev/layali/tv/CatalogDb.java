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
    // v1.109: version 2 is an ADDITIVE migration only (kind column,
    // per-source meta table, kind index). The old onUpgrade dropped
    // the channels table; that would have destroyed the whole local
    // catalogue (272,615 rows measured on the owner's TV) on update.
    private static final int VERSION = 2;

    public CatalogDb(Context c) {
        super(c.getApplicationContext(), DB, null, VERSION);
        // WAL: readers (paging, browse) no longer wait for sync/backfill writers.
        setWriteAheadLoggingEnabled(true);
    }

    /** Per-connection tuning, applied to every pooled connection
     *  (readers included), not just the writable migrate path:
     *  synchronous=NORMAL is the WAL-safe setting (a power cut may
     *  lose the last transaction, never corrupt; this DB is a
     *  rebuildable cache), busy_timeout lets paging/search wait out
     *  a sync writer instead of failing SQLITE_BUSY, and
     *  wal_autocheckpoint bounds WAL growth at ~1000 pages.
     *  Best-effort: a rejected pragma keeps the legacy behaviour. */
    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        pragma(db, "PRAGMA synchronous=NORMAL");
        pragma(db, "PRAGMA busy_timeout=5000");
        pragma(db, "PRAGMA wal_autocheckpoint=1000");
    }

    private static void pragma(SQLiteDatabase db, String sql) {
        try {
            Cursor c = db.rawQuery(sql, null);
            try { c.moveToFirst(); } finally { c.close(); }
        } catch (Throwable ignored) { /* intentional: legacy defaults serve */ }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE channels ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT, url TEXT, group_name TEXT, logo TEXT, epg_id TEXT,"
                + "source_name TEXT, ua TEXT, referrer TEXT, cookie TEXT, unified_key TEXT,"
                + " kind INTEGER DEFAULT -1, name_norm TEXT, group_norm TEXT)");
        db.execSQL("CREATE INDEX idx_channels_key ON channels(unified_key)");
        db.execSQL("CREATE INDEX idx_channels_key_id ON channels(unified_key, id)");
        db.execSQL("CREATE INDEX idx_channels_source ON channels(source_name)");
        db.execSQL("CREATE INDEX idx_channels_kind_id ON channels(kind, id)");
        db.execSQL("CREATE INDEX idx_channels_kind_group ON channels(kind, group_name)");
        db.execSQL("CREATE TABLE IF NOT EXISTS source_meta ("
                + "source_name TEXT PRIMARY KEY, rows INTEGER,"
                + " updated_at INTEGER)");
    }

    /** Additive-only upgrade: never drops or rewrites catalogue rows.
     *  Sources/favourites/history/settings live outside this DB and
     *  are untouched. If a step fails, SQLiteOpenHelper rolls the
     *  upgrade transaction back and the previous database stays
     *  intact; ensureSchema() below also retries best-effort on each
     *  open, and readers fall back to the legacy scan until the kind
     *  backfill completes, so a failed migration degrades to the old
     *  behaviour instead of losing data. Downgrade (rollback build)
     *  keeps the data: the old code simply ignores the new
     *  column/table. */
    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        migrateAdditive(db);
    }

    @Override public void onDowngrade(SQLiteDatabase db, int oldV, int newV) {
        // Rollback safety: keep every row; older builds ignore the
        // additive column/table instead of dropping the catalogue.
    }

    private volatile boolean schemaReady;
    private volatile boolean kindColumnReady;
    /** name_norm/group_norm exist (additive, no version bump): the
     *  search prefilter then matches SearchPolicy.normalize() output
     *  exactly instead of lower()+fold-wildcards over raw names.
     *  No index: LIKE '%q%' cannot use a B-tree, and an FTS/trigram
     *  table over 272k rows is a size/migration risk not taken here;
     *  the win is no per-row lower() and no wildcard over-matching. */
    private volatile boolean normColumnReady;

    private static boolean hasColumn(SQLiteDatabase db, String table,
                                     String column) {
        Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
        try {
            while (c.moveToNext()) {
                if (column.equals(c.getString(1))) return true;
            }
            return false;
        } finally {
            c.close();
        }
    }

    private static boolean hasTable(SQLiteDatabase db, String table) {
        Cursor c = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{table});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    private static boolean hasIndex(SQLiteDatabase db, String index) {
        Cursor c = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='index' AND name=?",
                new String[]{index});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    /** Runs the PerfPolicy migration plan; each step is idempotent. */
    private void migrateAdditive(SQLiteDatabase db) {
        int plan = PerfPolicy.migrationPlan(
                hasColumn(db, "channels", "kind"),
                hasTable(db, "source_meta"),
                hasIndex(db, "idx_channels_kind_id"));
        if ((plan & PerfPolicy.MIGRATE_ADD_KIND) != 0) {
            db.execSQL("ALTER TABLE channels ADD COLUMN kind INTEGER DEFAULT -1");
        }
        if ((plan & PerfPolicy.MIGRATE_ADD_META) != 0) {
            db.execSQL("CREATE TABLE IF NOT EXISTS source_meta ("
                    + "source_name TEXT PRIMARY KEY, rows INTEGER,"
                    + " updated_at INTEGER)");
        }
        if ((plan & PerfPolicy.MIGRATE_ADD_KIND_INDEX) != 0) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_kind_id"
                    + " ON channels(kind, id)");
        }
        kindColumnReady = hasColumn(db, "channels", "kind");
        // Normalized search columns: same additive pattern as kind.
        // No VERSION bump (ensureSchema retries on every writable
        // open), no row rewrite here — backfillKind fills them in
        // resumable batches and search falls back per-row while a
        // row is still NULL, so a failed ALTER only keeps the old
        // prefilter. Downgrade builds ignore the extra columns.
        if (!hasColumn(db, "channels", "name_norm")) {
            db.execSQL("ALTER TABLE channels ADD COLUMN name_norm TEXT");
        }
        if (!hasColumn(db, "channels", "group_norm")) {
            db.execSQL("ALTER TABLE channels ADD COLUMN group_norm TEXT");
        }
        normColumnReady = hasColumn(db, "channels", "name_norm")
                && hasColumn(db, "channels", "group_norm");
        // Category counters index (additive, idempotent, no VERSION
        // bump): groupCounters() GROUP BY kind, group_name then reads
        // the index instead of scanning/sorting the whole catalogue.
        // Created here (writable/background paths only) so a cold
        // deep-link read never pays the one-time build on 272k rows;
        // until it exists the counters query is still correct.
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_channels_kind_group"
                    + " ON channels(kind, group_name)");
        } catch (Throwable ignored) { /* counters fall back to a scan */ }
    }

    /** Unified counters from DB (single source of truth):
     *  kind -> group_name -> raw row count. Raw rows, i.e. every
     *  stored record including alternatives/duplicates of one
     *  unified key — NOT representative counts. Unclassified rows
     *  (kind NULL or -1, backfill pending) land under kind -1,
     *  never silently under live (0); a NULL group lands under "".
     *  Empty map on any failure; callers keep their resident counts. */
    public java.util.Map<Integer, java.util.Map<String, Long>> groupCounters() {
        java.util.Map<Integer, java.util.Map<String, Long>> out =
                new java.util.HashMap<>();
        try {
            Cursor c = getReadableDatabase().rawQuery(
                    "SELECT kind, group_name, COUNT(*) FROM channels"
                            + " GROUP BY kind, group_name", null);
            try {
                while (c.moveToNext()) {
                    int kind = c.isNull(0) ? -1 : c.getInt(0);
                    String group = c.getString(1) == null ? "" : c.getString(1);
                    java.util.Map<String, Long> byGroup = out.get(kind);
                    if (byGroup == null) {
                        byGroup = new java.util.HashMap<>();
                        out.put(kind, byGroup);
                    }
                    byGroup.put(group, c.getLong(2));
                }
            } finally { c.close(); }
        } catch (Throwable ignored) { /* intentional: empty = no counters */ }
        return out;
    }

    /** True when the normalized columns exist; checked (and cached
     *  once true) on the readable handle search runs on. */
    private boolean normReady(SQLiteDatabase db) {
        if (normColumnReady) return true;
        try {
            normColumnReady = hasColumn(db, "channels", "name_norm")
                    && hasColumn(db, "channels", "group_norm");
        } catch (Throwable ignored) {
            // intentional: legacy prefilter serves
        }
        return normColumnReady;
    }

    /** Best-effort schema ensure on a writable handle (same pattern
     *  as ensureIndex): a read-only open never attempts DDL, and a
     *  failure keeps the legacy read path alive. */
    private void ensureSchema(SQLiteDatabase db) {
        if (schemaReady || db.isReadOnly()) return;
        try {
            migrateAdditive(db);
            schemaReady = true;
        } catch (Throwable ignored) {
            // intentional: legacy scan remains available, data intact
        }
    }

    /** True when the kind column exists and every row is classified,
     *  so kind-filtered paging cannot hide unclassified rows.
     *
     *  AUDIT-2 (2026-12-28): this runs
     *  {@code SELECT COUNT(*) FROM channels WHERE kind IS NULL OR kind<0},
     *  i.e. an aggregate over the whole table (272k rows on the owner's TV),
     *  and it was re-evaluated on EVERY keyset page from loadPageByKind() —
     *  so scrolling Movies paid a full-table count per page. The answer is
     *  now computed once per data change: writes go through
     *  {@link #invalidateKindReady()} (deleteSource / replaceSource /
     *  replaceSourceStreaming) and {@link #backfillKind(int)} clears the
     *  cache when it classifies rows, so a memo can never outlive the fact
     *  it describes. A negative result is memoized with a short TTL only,
     *  so an interrupted backfill still re-checks. */
    public boolean kindReady() {
        if (kindReadyMemo) return true;
        long now = System.currentTimeMillis();
        if (now - kindReadyCheckedAt < KIND_READY_RETRY_MS) return false;
        try {
            SQLiteDatabase db = getReadableDatabase();
            if (!kindColumnReady && !hasColumn(db, "channels", "kind"))
                return false;
            kindColumnReady = true;
            Cursor c = db.rawQuery(
                    "SELECT COUNT(*) FROM channels WHERE kind IS NULL OR kind<0",
                    null);
            try {
                long unclassified = c.moveToFirst() ? c.getLong(0) : -1;
                kindReadyCheckedAt = now;
                kindReadyMemo = PerfPolicy.kindIndexUsable(unclassified);
                return kindReadyMemo;
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            kindReadyCheckedAt = now;
            return false;
        }
    }

    /** Cached "every row is classified" — monotone until a write. */
    private volatile boolean kindReadyMemo;
    /** Timestamp of the last negative check, for the retry TTL. */
    private volatile long kindReadyCheckedAt;
    private static final long KIND_READY_RETRY_MS = 3_000L;

    /** Drop the memo: called by every path that can add or remove rows
     *  with an unclassified (kind = -1) value. */
    public void invalidateKindReady() {
        kindReadyMemo = false;
        kindReadyCheckedAt = 0L;
    }

    /**
     * Resumable kind backfill in keyset batches (one transaction per
     * batch). Runs in the background after first publish, never on
     * the cold-open critical path; an interrupted run simply resumes
     * from the rows still marked -1. Returns rows classified.
     */
    public int backfillKind(int maxBatches) {
        int done = 0;
        try {
            SQLiteDatabase db = getWritableDatabase();
            ensureSchema(db);
            if (!kindColumnReady) return 0;
            // Same resumable batches also fill name_norm/group_norm
            // for rows written before those columns existed, so the
            // existing background trigger needs no new caller. Rows
            // still NULL keep matching through the legacy prefilter.
            boolean norm = normColumnReady;
            for (int batch = 0; batch < maxBatches; batch++) {
                java.util.List<long[]> ids = new ArrayList<>();
                java.util.List<Channel> rows = new ArrayList<>();
                Cursor c = db.rawQuery(
                        "SELECT id,name,url,group_name FROM channels"
                                + " WHERE kind IS NULL OR kind<0"
                                + (norm ? " OR name_norm IS NULL"
                                        + " OR group_norm IS NULL" : "")
                                + " ORDER BY id ASC LIMIT 4000", null);
                try {
                    while (c.moveToNext()) {
                        ids.add(new long[]{c.getLong(0)});
                        rows.add(new Channel(c.getString(1), c.getString(2),
                                c.getString(3), ""));
                    }
                } finally {
                    c.close();
                }
                if (rows.isEmpty()) break;
                db.beginTransaction();
                android.database.sqlite.SQLiteStatement upd = null;
                try {
                    upd = db.compileStatement(norm
                            ? "UPDATE channels SET kind=?,name_norm=?,"
                                    + "group_norm=? WHERE id=?"
                            : "UPDATE channels SET kind=? WHERE id=?");
                    for (int i = 0; i < rows.size(); i++) {
                        upd.bindLong(1, rows.get(i).kind());
                        if (norm) {
                            upd.bindString(2,
                                    SearchPolicy.normalize(rows.get(i).name));
                            upd.bindString(3,
                                    SearchPolicy.normalize(rows.get(i).group));
                            upd.bindLong(4, ids.get(i)[0]);
                        } else {
                            upd.bindLong(2, ids.get(i)[0]);
                        }
                        upd.executeUpdateDelete();
                        upd.clearBindings();
                    }
                    db.setTransactionSuccessful();
                    done += rows.size();
                } finally {
                    if (upd != null) upd.close();
                    db.endTransaction();
                }
            }
        } catch (Throwable ignored) {
            // intentional: backfill resumes next launch, legacy scan serves
        }
        // AUDIT-2: classification advanced (or finished), so the memo must
        // be recomputed on the next call instead of staying negative.
        if (done > 0) invalidateKindReady();
        return done;
    }

    /** Per-source meta stamp (rows + time) recorded on every
     *  incremental replace; diagnostics reads the count. */
    private void recordSourceMeta(SQLiteDatabase db, String sourceName,
                                  int rows) {
        try {
            ContentValues v = new ContentValues();
            v.put("source_name", sourceName == null ? "" : sourceName);
            v.put("rows", rows);
            v.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("source_meta", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Throwable ignored) {
            // intentional: meta is diagnostic, never blocks persistence
        }
    }

    public int sourceMetaCount() {
        try {
            // v1.154: meta rows were only written on incremental
            // replace, so half the owner's sources (rows already in
            // channels) had no meta and read as absent. Backfill
            // from the channels table itself, then count.
            try {
                SQLiteDatabase w = getWritableDatabase();
                ensureSchema(w);
                w.execSQL("INSERT OR REPLACE INTO source_meta(source_name,rows,updated_at)"
                        + " SELECT source_name, COUNT(*), ? FROM channels"
                        + " WHERE source_name IS NOT NULL AND source_name<>''"
                        + " GROUP BY source_name",
                        new Object[]{System.currentTimeMillis()});
            } catch (Throwable ignored) { /* diagnostic only */ }
            SQLiteDatabase db = getReadableDatabase();
            if (!hasTable(db, "source_meta")) return -1;
            Cursor c = db.rawQuery("SELECT COUNT(*) FROM source_meta", null);
            try {
                return c.moveToFirst() ? c.getInt(0) : 0;
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Last representative scan measurements for diagnostics. */
    public volatile long lastScanRows;
    public volatile long lastScanMs;
    public volatile boolean lastScanKindIndexed;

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
        // v1.109: when the kind backfill is complete, scan live rows
        // first through idx_channels_kind_id, then only as many
        // non-live rows as the resident cap still has room for —
        // instead of walking all ~272k rows and constructing a
        // Channel for every duplicate/alternative on every cold
        // open. Until backfill completes the legacy single scan
        // serves (same result, no row can be hidden), with the same
        // duplicate-skip optimisation. Scan rows/time are recorded
        // for diagnostics so the gain is measured, not claimed.
        long scanStart = System.currentTimeMillis();
        long scanned = 0;
        java.util.List<Channel> live = new ArrayList<>();
        java.util.List<Channel> deferred = new ArrayList<>();
        java.util.List<String> deferredKeys = new ArrayList<>();
        java.util.HashMap<String, Integer> seenLive = new java.util.HashMap<>();
        java.util.HashMap<String, Integer> seenDeferred = new java.util.HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        boolean kindIndexed = kindReady();
        lastScanKindIndexed = kindIndexed;
        boolean partialSent = false;
        // Pass 0 = live, pass 1 = non-live. Legacy mode runs one
        // combined pass (kindFilter = -2) with in-Java classification.
        for (int pass = 0; pass < (kindIndexed ? 2 : 1); pass++) {
            boolean livePass = pass == 0;
            if (livePass && live.size() >= limit) break;
            if (!livePass && live.size() >= limit) break;
            long lastId = 0;
            while (true) {
                String where;
                String[] args;
                if (!kindIndexed) {
                    where = "id>?";
                    args = new String[]{String.valueOf(lastId)};
                } else if (livePass) {
                    where = "kind=0 AND id>?";
                    args = new String[]{String.valueOf(lastId)};
                } else {
                    where = "kind>0 AND id>?";
                    args = new String[]{String.valueOf(lastId)};
                }
                Cursor c = db.rawQuery(
                        "SELECT id,unified_key,name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                                + " FROM channels WHERE " + where
                                + " ORDER BY id ASC LIMIT 4000", args);
                int rows = 0;
                try {
                    while (c.moveToNext()) {
                        rows++;
                        scanned++;
                        lastId = c.getLong(0);
                        String key = c.getString(1);
                        if (key == null) key = "";
                        String group = c.getString(4);
                        boolean isLive;
                        java.util.List<Channel> bucket;
                        java.util.HashMap<String, Integer> seen;
                        if (kindIndexed) {
                            isLive = livePass;
                        } else {
                            // Classify without constructing first:
                            // kind() needs name/url/group only.
                            isLive = new Channel(c.getString(2),
                                    c.getString(3), group, "")
                                    .kind() == Channel.KIND_LIVE;
                        }
                        bucket = isLive ? live : deferred;
                        seen = isLive ? seenLive : seenDeferred;
                        int room = isLive ? limit
                                : Math.max(0, limit - live.size());
                        Integer pos = seen.get(key);
                        if (pos != null) {
                            // Duplicate/alternative: construct only
                            // when its group outranks the current
                            // representative (Qur'an/nature/beIN win).
                            if (CategoryOrderPolicy.rank(group)
                                    >= CategoryOrderPolicy.rank(
                                            bucket.get(pos).group)) {
                                continue;
                            }
                            bucket.set(pos, rowChannel(c));
                        } else if (bucket.size() < room) {
                            seen.put(key, bucket.size());
                            bucket.add(rowChannel(c));
                            if (!isLive) deferredKeys.add(key);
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
                if (live.size() >= limit) break;
                // Non-live pass: stop as soon as the cap is full —
                // the remaining VOD rows stay in SQLite for paging.
                if (kindIndexed && !livePass
                        && live.size() + deferred.size() >= limit) break;
            }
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
        lastScanRows = scanned;
        lastScanMs = System.currentTimeMillis() - scanStart;
        return out;
    }

    private static Channel rowChannel(Cursor c) {
        return new Channel(c.getString(2), c.getString(3),
                intern(c.getString(4)), c.getString(5),
                intern(c.getString(8)), intern(c.getString(9)),
                intern(c.getString(10)), intern(c.getString(6)),
                intern(c.getString(7)));
    }

    /**
     * One keyset page of representatives of one kind straight from
     * SQLite (paged reading): rows after {@code afterId}, deduped by
     * unified key inside the page. Returns an empty list when the
     * kind backfill is incomplete — callers then use the resident
     * list, never a partial kind query that would hide rows.
     * {@code nextAfterId[0]} receives the last scanned row id.
     */
    public java.util.List<Channel> loadPageByKind(int kind, long afterId,
                                                  int limit,
                                                  long[] nextAfterId) {
        java.util.List<Channel> out = new ArrayList<>();
        if (nextAfterId != null && nextAfterId.length > 0)
            nextAfterId[0] = afterId;
        if (!kindReady()) return out;
        SQLiteDatabase db = getReadableDatabase();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        long lastId = afterId;
        while (out.size() < limit) {
            Cursor c = db.rawQuery(
                    "SELECT id,unified_key,name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                            + " FROM channels WHERE kind=? AND id>?"
                            + " ORDER BY id ASC LIMIT 4000",
                    new String[]{String.valueOf(kind),
                            String.valueOf(lastId)});
            int rows = 0;
            try {
                while (c.moveToNext()) {
                    rows++;
                    lastId = c.getLong(0);
                    String key = c.getString(1);
                    if (key == null) key = "";
                    if (!seen.add(key)) continue;
                    out.add(rowChannel(c));
                    if (out.size() >= limit) break;
                }
            } finally {
                c.close();
            }
            if (rows == 0) break;
        }
        if (nextAfterId != null && nextAfterId.length > 0)
            nextAfterId[0] = lastId;
        return out;
    }

    /**
     * Full-catalogue search over SQLite, not just the resident
     * representatives: the resident list is live-first and capped
     * (45k on the owner's TV), so VOD rows past the cap were invisible
     * to search while sitting in this table. SQL LIKE prefilters with
     * SearchPolicy.likePattern (a superset), matches() verifies each
     * candidate exactly, duplicates collapse on unified_key, and the
     * sink applies the display gates + collection. The sink returning
     * false (stale query) stops the scan. Returns verified matches
     * handed to the sink. Background thread only.
     */
    public int searchChannels(String qn, SearchPolicy.Sink sink) {
        return searchChannels(qn, sink, null);
    }

    /**
     * Keyset-paged search: every SQL statement carries LIMIT (bounded
     * CursorWindow, no unbounded 272k-row cursor), pages advance by
     * primary key, and cancellation is checked per row and between
     * pages so a stale query — or a sink whose buckets reached the
     * cap — stops the scan instead of walking the whole catalogue.
     * With name_norm/group_norm present the prefilter is the exact
     * normalized pattern; rows not backfilled yet (NULL) still match
     * through the legacy lower()+fold-wildcard branch, so no row is
     * hidden during migration. matches() verifies every candidate.
     */
    public int searchChannels(String qn, SearchPolicy.Sink sink,
                              SearchPolicy.Cancelled cancelled) {
        if (qn == null || qn.isEmpty() || sink == null) return 0;
        SQLiteDatabase db = getReadableDatabase();
        boolean norm = normReady(db);
        String pat = SearchPolicy.likePattern(qn);
        String npat = SearchPolicy.normPattern(qn);
        String where = norm
                ? "(name_norm LIKE ? ESCAPE '\\'"
                        + " OR group_norm LIKE ? ESCAPE '\\'"
                        + " OR ((name_norm IS NULL OR group_norm IS NULL)"
                        + " AND (lower(name) LIKE ? ESCAPE '\\'"
                        + " OR lower(group_name) LIKE ? ESCAPE '\\'"
                        + " OR name LIKE ? ESCAPE '\\'"
                        + " OR group_name LIKE ? ESCAPE '\\')))"
                : "(lower(name) LIKE ? ESCAPE '\\'"
                        + " OR lower(group_name) LIKE ? ESCAPE '\\'"
                        + " OR name LIKE ? ESCAPE '\\'"
                        + " OR group_name LIKE ? ESCAPE '\\')";
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        int matched = 0;
        long lastId = 0;
        boolean stop = false;
        while (!stop) {
            if (cancelled != null && cancelled.cancelled()) break;
            String[] args = norm
                    ? new String[]{String.valueOf(lastId),
                            npat, npat, pat, pat, pat, pat}
                    : new String[]{String.valueOf(lastId),
                            pat, pat, pat, pat};
            Cursor c = db.rawQuery(
                    "SELECT id,unified_key,name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                            + " FROM channels WHERE id>? AND " + where
                            + " ORDER BY id ASC LIMIT " + SEARCH_PAGE,
                    args);
            int rows = 0;
            try {
                while (c.moveToNext()) {
                    rows++;
                    lastId = c.getLong(0);
                    if (cancelled != null && cancelled.cancelled()) {
                        stop = true;
                        break;
                    }
                    if (!SearchPolicy.matches(c.getString(2),
                            c.getString(4), qn))
                        continue;
                    String key = c.getString(1);
                    if (key != null && !key.isEmpty() && !seen.add(key))
                        continue;
                    matched++;
                    if (!sink.accept(rowChannel(c))) {
                        stop = true;
                        break;
                    }
                }
            } finally {
                c.close();
            }
            if (rows < SEARCH_PAGE) break;
        }
        return matched;
    }

    /** Candidates per SQL page in searchChannels (LIMIT bound). */
    private static final int SEARCH_PAGE = 1500;

    /** All stored records for one unified key (alternatives, best first as inserted). */
    public java.util.List<Channel> loadByKey(String key) {
        java.util.List<Channel> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        // v1.154: ORDER BY id LIMIT 64 let the first sources fill
        // the list (owner: 2 servers of 32). One row per
        // (source,url) first, diversified across sources.
        Cursor c = db.rawQuery(
                "SELECT name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                        + " FROM channels WHERE unified_key=? AND id IN"
                        + " (SELECT MIN(id) FROM channels WHERE unified_key=?"
                        + " GROUP BY source_name,url)"
                        + " ORDER BY source_name,id ASC LIMIT 128",
                new String[]{key, key});
        try {
            while (c.moveToNext() && out.size() < 128) out.add(rowToChannel(c));
        } finally {
            c.close();
        }
        return out;
    }

    /** v1.153: all rows sharing a tvg-id (epg_id), any source. */
    public java.util.List<Channel> loadByEpgId(String epgId) {
        java.util.List<Channel> out = new ArrayList<>();
        if (epgId == null || epgId.isEmpty()) return out;
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                        + " FROM channels WHERE epg_id=? AND id IN"
                        + " (SELECT MIN(id) FROM channels WHERE epg_id=?"
                        + " GROUP BY source_name,url)"
                        + " ORDER BY source_name,id ASC LIMIT 128",
                new String[]{epgId, epgId});
        try {
            while (c.moveToNext() && out.size() < 128) out.add(rowToChannel(c));
        } finally { c.close(); }
        return out;
    }

    /** v1.153: bounded name-token candidates for loose identity match;
     *  caller verifies every row (year/episode/kind guards). */
    public java.util.List<Channel> loadByNameToken(String token) {
        java.util.List<Channel> out = new ArrayList<>();
        if (token == null || token.length() < 3) return out;
        SQLiteDatabase db = getReadableDatabase();
        String pat = "%" + token.replace("%", "").replace("_", "") + "%";
        // v1.154: LIMIT 300 ORDER BY id returned only the earliest
        // sources' rows; diversify one row per (source,url) and
        // prefer the normalized-name column when present.
        String col = normReady(db) ? "name_norm" : "lower(name)";
        String pat2 = normReady(db)
                ? "%" + SearchPolicy.normalize(token).replace("%", "").replace("_", "") + "%"
                : pat;
        Cursor c = db.rawQuery(
                "SELECT name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie"
                        + " FROM channels WHERE " + col + " LIKE ? AND id IN"
                        + " (SELECT MIN(id) FROM channels WHERE " + col + " LIKE ?"
                        + " GROUP BY source_name,url)"
                        + " ORDER BY source_name,id ASC LIMIT 1000",
                new String[]{pat2, pat2});
        try {
            while (c.moveToNext()) out.add(rowToChannel(c));
        } finally { c.close(); }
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
        ensureSchema(db);
        int n;
        try {
            db.delete("source_meta", "source_name=?",
                    new String[]{sourceName == null ? "" : sourceName});
        } catch (Throwable ignored) { /* intentional: meta is diagnostic */ }
        n = db.delete("channels", "source_name=?",
                new String[]{sourceName == null ? "" : sourceName});
        // AUDIT-2: row counts changed, so the classification memo is stale.
        invalidateKindReady();
        return n;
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
    /** Insert statement with normalized columns when they exist;
     *  legacy shape otherwise so a failed ALTER never breaks writes. */
    private String insertSql() {
        return normColumnReady
                ? "INSERT INTO channels(name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie,unified_key,kind,name_norm,group_norm)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)"
                : "INSERT INTO channels(name,url,group_name,logo,epg_id,source_name,ua,referrer,cookie,unified_key,kind)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?)";
    }

    private void bindNorm(android.database.sqlite.SQLiteStatement ins,
                          Channel c) {
        if (!normColumnReady) return;
        ins.bindString(12, SearchPolicy.normalize(c.name));
        ins.bindString(13, SearchPolicy.normalize(c.group));
    }

    public void replaceSource(String sourceName, java.util.List<Channel> rows) {
        // AUDIT P0-3: second line of defence at the DB boundary.
        if (rows == null || shrinkRejected(countBySource(sourceName), rows.size()))
            return;
        SQLiteDatabase db = getWritableDatabase();
        ensureIndex(db);
        ensureSchema(db);
        db.beginTransaction();
        android.database.sqlite.SQLiteStatement ins = null;
        try {
            db.delete("channels", "source_name=?",
                    new String[]{sourceName == null ? "" : sourceName});
            ins = db.compileStatement(insertSql());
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
                ins.bindString(10, CatalogAlternatives.unifiedKey(c));
                ins.bindLong(11, c.kind());
                bindNorm(ins, c);
                ins.executeInsert();
                ins.clearBindings();
            }
            db.setTransactionSuccessful();
        } finally {
            // AUDIT-002: release the native statement handle.
            if (ins != null) ins.close();
            db.endTransaction();
        }
        recordSourceMeta(db, sourceName, rows.size());
        invalidateKindReady(); // AUDIT-2: row set changed; re-check once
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
        ensureSchema(db);
        java.util.HashMap<String, Integer> counts = new java.util.HashMap<>();
        int rows = 0;
        db.beginTransaction();
        android.database.sqlite.SQLiteStatement ins = null;
        try {
            db.delete("channels", "source_name=?",
                    new String[]{sourceName == null ? "" : sourceName});
            ins = db.compileStatement(insertSql());
            for (int pass = 0; pass < 2; pass++) {
            for (Channel c : list) {
                if ((c.kind() == Channel.KIND_LIVE) != (pass == 0)) continue;
                if (rows >= cap) break;
                String k = CatalogAlternatives.unifiedKey(c);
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
                ins.bindLong(11, c.kind());
                bindNorm(ins, c);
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
        recordSourceMeta(db, sourceName, rows);
        invalidateKindReady(); // AUDIT-2: row set changed; re-check once
        return rows;
    }
}
