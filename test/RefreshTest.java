package dev.layali.tv;

/** Manual-refresh bounds fixtures (focused fix 2026-12-15). */
public class RefreshTest {
    private static int pass, fail;
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }
    public static void main(String[] args) {
        check("parallelism sequential", RefreshPolicy.PARALLELISM == 1);
        check("pool 26 -> 1", RefreshPolicy.poolSize(26) == 1);
        check("pool 1 -> 1", RefreshPolicy.poolSize(1) == 1);
        check("pool 0 -> 1", RefreshPolicy.poolSize(0) == 1);
        check("unchanged identical", RefreshPolicy.unchanged(100, 42, 100, 42));
        check("changed crc", !RefreshPolicy.unchanged(100, 42, 100, 43));
        check("changed len", !RefreshPolicy.unchanged(100, 42, 101, 42));
        check("no old file", !RefreshPolicy.unchanged(0, 0, 100, 42));
        check("fraction half", RefreshPolicy.fraction(13, 26) == 0.5);
        check("fraction clamp", RefreshPolicy.fraction(30, 26) == 1.0);
        check("fraction empty", RefreshPolicy.fraction(0, 0) == 1.0);
        check("outcome ok", RefreshPolicy.outcome(26, 0, false) == RefreshPolicy.Outcome.OK);
        check("outcome partial", RefreshPolicy.outcome(13, 13, false) == RefreshPolicy.Outcome.PARTIAL);
        check("outcome failed", RefreshPolicy.outcome(0, 26, false) == RefreshPolicy.Outcome.FAILED);
        check("outcome cancelled", RefreshPolicy.outcome(5, 0, true) == RefreshPolicy.Outcome.CANCELLED);
        check("stamp on ok", RefreshPolicy.stampUpdated(1));
        check("no stamp on none", !RefreshPolicy.stampUpdated(0));
        System.out.println("RefreshTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
