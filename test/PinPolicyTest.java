package dev.layali.tv;

/**
 * Kids-PIN attempt policy: the gate that stops the adult catalogue
 * from being opened by trying every 4-digit code.
 * Run by run_tests.ps1 / tools/run-tests.sh (suite list: test/suites.txt).
 */
public class PinPolicyTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] a) {
        final long now = 1_700_000_000_000L;

        // First MAX_ATTEMPTS wrong tries are free (typos happen).
        check("no lock under threshold", PinPolicy.lockRemainingMs(4, now - 1000, now) == 0L);
        check("lock starts at threshold", PinPolicy.lockRemainingMs(5, now, now) == 30_000L);
        check("locked flag", PinPolicy.locked(5, now, now));

        // Countdown, then release.
        check("30s left after 10s", PinPolicy.lockRemainingMs(5, now - 10_000, now) == 20_000L);
        check("released after lock", PinPolicy.lockRemainingMs(5, now - 30_000, now) == 0L);
        check("not locked flag", !PinPolicy.locked(5, now - 30_000, now));

        // Doubling, capped at 15 minutes.
        check("double on 6th", PinPolicy.lockFor(6) == 60_000L);
        check("quadruple on 7th", PinPolicy.lockFor(7) == 120_000L);
        check("capped", PinPolicy.lockFor(50) == PinPolicy.MAX_LOCK_MS);
        check("cap is 15 min", PinPolicy.MAX_LOCK_MS == 900_000L);

        // Failure bookkeeping.
        check("first failure", PinPolicy.afterFailure(0, 0, now) == 1);
        check("counts up", PinPolicy.afterFailure(3, now - 1000, now) == 4);
        check("stale streak forgotten", PinPolicy.afterFailure(9, now - 2 * PinPolicy.FORGET_AFTER_MS, now) == 1);
        check("expired lock restarts at threshold",
                PinPolicy.afterFailure(8, now - PinPolicy.MAX_LOCK_MS - 1, now) == PinPolicy.MAX_ATTEMPTS);

        // A clock that jumps backwards must not create a negative/forever lock.
        // A device clock that jumps backwards must never lock the pad
        // for longer than one window (the "forever lock" failure mode).
        check("backwards clock safe", PinPolicy.lockRemainingMs(5, now + 60_000, now) <= 30_000L);
        check("backwards clock bounded",
                PinPolicy.lockRemainingMs(5, now + 10 * 3_600_000L, now) <= PinPolicy.BASE_LOCK_MS);

        // Display helper: never shows "0 s".
        check("seconds rounds up", PinPolicy.secondsToWait(1L) == 1L);
        check("seconds 30s", PinPolicy.secondsToWait(30_000L) == 30L);
        check("seconds zero", PinPolicy.secondsToWait(0L) == 0L);

        System.out.println("RESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
