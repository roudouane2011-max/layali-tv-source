package dev.layali.tv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sync merge brain (pure, JVM-tested) — same rules as Siro.
 * One record per profile: {profile_id, updated_at, device_id, payload}.
 * Payload (built by SbSync glue) carries profile meta + favourites and
 * the sources as an SbCrypto ciphertext blob — never readable codes.
 * Conflict: last-write-wins per record, ties break on device_id so
 * every device converges. Guest→account first sign-in is this same
 * merge: local guest profiles union with the account's, nothing lost
 * (sources additionally union-merge inside Store, per-source LWW).
 */
public final class SbMerge {
    public static final long DEBOUNCE_MS = 4_000L;
    public static final int MAX_PROFILES = 12;

    private SbMerge() {}

    public static final class Record {
        public String profileId = "";
        public long updatedAt = 0;
        public String deviceId = "";
        /** Raw JSON object text. */
        public String payload = "{}";

        public String toRowJson() {
            return "{\"profile_id\":\"" + SbJson.esc(profileId)
                + "\",\"updated_at\":" + updatedAt
                + ",\"device_id\":\"" + SbJson.esc(deviceId)
                + "\",\"payload\":" + payload + "}";
        }
    }

    public static boolean wins(Record a, Record b) {
        if (b == null) return true;
        if (a.updatedAt != b.updatedAt) return a.updatedAt > b.updatedAt;
        return a.deviceId.compareTo(b.deviceId) > 0;
    }

    public static List<Record> merge(List<Record> local,
                                     List<Record> remote,
                                     int[] dropped) {
        Map<String, Record> byId = new LinkedHashMap<>();
        for (Record r : local) {
            Record cur = byId.get(r.profileId);
            if (cur == null || wins(r, cur)) byId.put(r.profileId, r);
        }
        for (Record r : remote) {
            Record cur = byId.get(r.profileId);
            if (cur == null || wins(r, cur)) byId.put(r.profileId, r);
        }
        List<Record> out = new ArrayList<>(byId.values());
        out.sort((x, y) -> Long.compare(y.updatedAt, x.updatedAt));
        if (out.size() > MAX_PROFILES) {
            if (dropped != null && dropped.length > 0) {
                dropped[0] = out.size() - MAX_PROFILES;
            }
            out = new ArrayList<>(out.subList(0, MAX_PROFILES));
        } else if (dropped != null && dropped.length > 0) {
            dropped[0] = 0;
        }
        return out;
    }

    /** Merged records the server does not yet hold in this form. */
    public static List<Record> toPush(List<Record> merged,
                                      List<Record> remote) {
        Map<String, Record> remoteById = new LinkedHashMap<>();
        for (Record r : remote) remoteById.put(r.profileId, r);
        List<Record> out = new ArrayList<>();
        for (Record r : merged) {
            Record cur = remoteById.get(r.profileId);
            if (cur == null || wins(r, cur)) out.add(r);
        }
        return out;
    }

    /** Profile tombstone wins over a record edited at or before it;
     *  a strictly newer edit resurrects the profile. */
    public static boolean tombstoneWins(long tombAt, long recordUpdatedAt) {
        return tombAt > 0 && tombAt >= recordUpdatedAt;
    }

    /** Drop records killed by a profile tombstone (uuid -> deletedAt)
     *  so a deleted profile is never re-pushed by a stale device. */
    public static List<Record> filterTombstoned(List<Record> records,
                                                Map<String, Long> tombs) {
        List<Record> out = new ArrayList<>();
        if (records == null) return out;
        for (Record r : records) {
            long tomb = tombs == null ? 0L
                    : tombs.getOrDefault(r.profileId, 0L);
            if (!tombstoneWins(tomb, r.updatedAt)) out.add(r);
        }
        return out;
    }

    /** Field-level settings merge: remote field wins only when strictly
     *  newer than the local stamp (ties keep local, both converge on
     *  the next push of the newer side). */
    public static boolean fieldWins(long remoteAt, long localAt) {
        return remoteAt > localAt;
    }

    /** Union of tombstone maps, newest stamp per uuid. */
    public static Map<String, Long> unionTombs(Map<String, Long> a,
                                               Map<String, Long> b) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (a != null) out.putAll(a);
        if (b != null) for (Map.Entry<String, Long> e : b.entrySet())
            out.merge(e.getKey(), e.getValue(), Math::max);
        return out;
    }

    public static boolean shouldPush(long lastChangeMs, long lastPushMs,
                                     long nowMs) {
        if (lastChangeMs <= lastPushMs) return false;
        return nowMs - lastChangeMs >= DEBOUNCE_MS;
    }

    public static String rowsJson(List<Record> records) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < records.size(); i++) {
            if (i > 0) b.append(',');
            b.append(records.get(i).toRowJson());
        }
        return b.append(']').toString();
    }
}
