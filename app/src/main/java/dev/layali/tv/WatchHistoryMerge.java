package dev.layali.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pure per-item LWW merge for Continue Watching, independent of Android storage. */
public final class WatchHistoryMerge {
    public static final int MAX_ENTRIES = 100;

    public static final class Entry {
        public String key, name, group, logo, url;
        public long positionMs, durationMs, at;

        Entry copy() {
            Entry e = new Entry();
            e.key = key; e.name = name; e.group = group; e.logo = logo; e.url = url;
            e.positionMs = positionMs; e.durationMs = durationMs; e.at = at;
            return e;
        }
    }

    public static final class Result {
        public final List<Entry> entries;
        public final Map<String, Long> tombstones;
        Result(List<Entry> entries, Map<String, Long> tombstones) {
            this.entries = entries;
            this.tombstones = tombstones;
        }
    }

    private WatchHistoryMerge() {}

    public static Result merge(List<Entry> local, List<Entry> remote,
                               Map<String, Long> localTombs,
                               Map<String, Long> remoteTombs) {
        Map<String, Long> tombs = new HashMap<>();
        if (localTombs != null) tombs.putAll(localTombs);
        if (remoteTombs != null) {
            for (Map.Entry<String, Long> e : remoteTombs.entrySet()) {
                if (e.getKey() != null && e.getValue() != null)
                    tombs.merge(e.getKey(), e.getValue(), Math::max);
            }
        }

        Map<String, Entry> byKey = new HashMap<>();
        addEntries(byKey, local);
        addEntries(byKey, remote);

        List<Entry> merged = new ArrayList<>();
        for (Entry e : byKey.values()) {
            long deletedAt = tombs.getOrDefault(e.key, 0L);
            if (deletedAt >= e.at && deletedAt > 0L) continue;
            if (deletedAt > 0L) tombs.remove(e.key);
            merged.add(e.copy());
        }
        Collections.sort(merged, Comparator
                .comparingLong((Entry e) -> e.at).reversed()
                .thenComparing(e -> e.key));

        while (merged.size() > MAX_ENTRIES) {
            Entry dropped = merged.remove(merged.size() - 1);
            tombs.merge(dropped.key, dropped.at, Math::max);
        }
        return new Result(merged, tombs);
    }

    private static void addEntries(Map<String, Entry> target, List<Entry> rows) {
        if (rows == null) return;
        for (Entry candidate : rows) {
            if (candidate == null || candidate.key == null || candidate.key.isEmpty()) continue;
            Entry current = target.get(candidate.key);
            if (current == null) {
                target.put(candidate.key, candidate.copy());
                continue;
            }
            Entry winner = prefer(candidate, current);
            Entry other = winner == candidate ? current : candidate;
            Entry combined = winner.copy();
            if (empty(combined.name)) combined.name = other.name;
            if (empty(combined.group)) combined.group = other.group;
            if (empty(combined.logo)) combined.logo = other.logo;
            if (empty(combined.url)) combined.url = other.url;
            if (!PerfPolicy.hasProgress(combined.positionMs, combined.durationMs)
                    && PerfPolicy.hasProgress(other.positionMs, other.durationMs)) {
                combined.positionMs = other.positionMs;
                combined.durationMs = other.durationMs;
            }
            target.put(candidate.key, combined);
        }
    }

    private static Entry prefer(Entry a, Entry b) {
        // Field defect 2026-12-21: a newer zero-progress entry
        // (stream stopped / not seekable / position reset) must not
        // erase resumable progress on this or any synced device.
        boolean aProg = PerfPolicy.hasProgress(a.positionMs, a.durationMs);
        boolean bProg = PerfPolicy.hasProgress(b.positionMs, b.durationMs);
        if (aProg != bProg) return aProg ? a : b;
        if (a.at != b.at) return a.at > b.at ? a : b;
        if (a.positionMs != b.positionMs) return a.positionMs > b.positionMs ? a : b;
        if (a.durationMs != b.durationMs) return a.durationMs > b.durationMs ? a : b;
        return a.key.compareTo(b.key) <= 0 ? a : b;
    }

    private static boolean empty(String s) { return s == null || s.isEmpty(); }
}
