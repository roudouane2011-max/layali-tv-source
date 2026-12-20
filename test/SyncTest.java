package dev.layali.tv;

/** Sync-report fixtures: honest counts only (v1.14). Pure Java. */
public class SyncTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] a) {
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
