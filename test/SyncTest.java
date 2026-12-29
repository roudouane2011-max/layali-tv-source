package dev.layali.tv;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Sync-report fixtures: honest counts and watch-history merge semantics. Pure Java. */
public class SyncTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    private static WatchHistoryMerge.Entry history(String key, long at, long pos) {
        WatchHistoryMerge.Entry e = new WatchHistoryMerge.Entry();
        e.key = key; e.name = key; e.url = "https://stream/" + key;
        e.at = at; e.positionMs = pos; e.durationMs = 10_000;
        return e;
    }

    private static void watchHistoryTests() {
        WatchHistoryMerge.Result union = WatchHistoryMerge.merge(
            Arrays.asList(history("local", 100, 4_000), history("shared", 100, 2_000)),
            Arrays.asList(history("remote", 110, 5_000), history("shared", 120, 7_000)),
            Collections.emptyMap(), Collections.emptyMap());
        check("watch history union preserves both devices", union.entries.size() == 3);
        boolean newerWon = false;
        for (WatchHistoryMerge.Entry e : union.entries) {
            if ("shared".equals(e.key) && e.at == 120 && e.positionMs == 7_000) newerWon = true;
        }
        check("watch history newer progress wins", newerWon);

        Map<String, Long> deleted = new HashMap<>();
        deleted.put("shared", 130L);
        WatchHistoryMerge.Result tombWins = WatchHistoryMerge.merge(
            Arrays.asList(history("shared", 120, 7_000)), null,
            Collections.emptyMap(), deleted);
        check("watch history deletion beats older progress", tombWins.entries.isEmpty());

        WatchHistoryMerge.Result resurrected = WatchHistoryMerge.merge(
            Arrays.asList(history("shared", 140, 8_000)), null,
            Collections.emptyMap(), deleted);
        check("newer re-watch clears old deletion tombstone",
            resurrected.entries.size() == 1 && !resurrected.tombstones.containsKey("shared"));

        Map<String, Long> equalDelete = new HashMap<>();
        equalDelete.put("same", 200L);
        check("equal timestamp deletion wins",
            WatchHistoryMerge.merge(Arrays.asList(history("same", 200, 3_000)), null,
                Collections.emptyMap(), equalDelete).entries.isEmpty());

        List<WatchHistoryMerge.Entry> many = new java.util.ArrayList<>();
        for (int i = 0; i < 105; i++) many.add(history("k" + i, i + 1, i));
        WatchHistoryMerge.Result capped = WatchHistoryMerge.merge(many, null,
            Collections.emptyMap(), Collections.emptyMap());
        check("watch history keeps 100 most recent", capped.entries.size() == 100);
        check("retention pruning emits tombstones", capped.tombstones.size() == 5);
    }

    public static void main(String[] a) {
        watchHistoryTests();
        check("tv google row pairs, never browser",
            SbPairing.linkAction(true,false,false)==SbPairing.LinkAction.PAIR);
        check("tv sync row pairs when signed out",
            SbPairing.linkAction(true,false,true)==SbPairing.LinkAction.PAIR);
        check("phone signed out uses browser",
            SbPairing.linkAction(false,false,false)==SbPairing.LinkAction.BROWSER);
        check("signed in sync row syncs",
            SbPairing.linkAction(true,true,true)==SbPairing.LinkAction.SYNC);
        check("signed in google row already linked",
            SbPairing.linkAction(true,true,false)==SbPairing.LinkAction.ALREADY);
        // honest counts: zero applied stays zero and never reads as sources landed
        SyncReport zero = new SyncReport(0, 0, 3, 0);
        check("zero applied encodes counts", zero.encode().equals("done:0,0,3,0"));
        check("zero applied is not landed", !zero.sourcesLanded());
        SyncReport back = SyncReport.parse(zero.encode());
        check("report round-trips", back != null && back.applied == 0 && back.remote == 3 && back.local == 0);

        SyncReport some = new SyncReport(2, 1, 3, 2);
        check("applied landed", some.sourcesLanded());
        SyncReport someBack = SyncReport.parse(some.encode());
        check("invalid survives round-trip", someBack != null && someBack.invalid == 1 && someBack.applied == 2);

        // negative/garbage never fabricates a success report
        check("negatives clamped", new SyncReport(-1, -2, -3, -4).encode().equals("done:0,0,0,0"));
        check("garbage code not a report", SyncReport.parse("ok") == null);
        check("status code not a report", SyncReport.parse("sb_synced") == null);
        check("failure code not a report", SyncReport.parse("sb_sync_failed") == null);
        check("malformed done rejected", SyncReport.parse("done:1,2") == null);
        check("null code rejected", SyncReport.parse(null) == null);

        // invalid-source counting (merge drop accounting)
        check("invalid counted", SyncReport.countInvalid(new boolean[]{true, false, true, false, false}) == 3);
        check("all valid zero invalid", SyncReport.countInvalid(new boolean[]{true, true}) == 0);
        check("empty zero invalid", SyncReport.countInvalid(new boolean[0]) == 0);
        check("null zero invalid", SyncReport.countInvalid(null) == 0);

        System.out.println("SYNC RESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
