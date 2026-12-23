package dev.layali.tv;

/**
 * ExpiryPolicy: warn before an Xtream subscription expires, never invent an
 * expiry for sources without a date, and notify at most once per day or when
 * the level rises.
 */
public final class ExpiryPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        long now = 1798000000000L;
        long day = ExpiryPolicy.DAY_MS;
        ok(ExpiryPolicy.level(-1, now) == ExpiryPolicy.NONE, "unknown expiry = none");
        ok(ExpiryPolicy.level(0, now) == ExpiryPolicy.NONE, "zero expiry = none");
        ok(ExpiryPolicy.level(now + 10 * day, now) == ExpiryPolicy.NONE, "far expiry = none");
        ok(ExpiryPolicy.level(now + 4 * day, now) == ExpiryPolicy.NONE, "4 days = none");
        ok(ExpiryPolicy.level(now + 3 * day, now) == ExpiryPolicy.SOON, "3 days = soon");
        ok(ExpiryPolicy.level(now + 1, now) == ExpiryPolicy.SOON, "one ms left = soon");
        ok(ExpiryPolicy.level(now, now) == ExpiryPolicy.EXPIRED, "at expiry = expired");
        ok(ExpiryPolicy.level(now - 1, now) == ExpiryPolicy.EXPIRED, "past expiry = expired");

        ok(!ExpiryPolicy.shouldNotify(ExpiryPolicy.NONE, -1, 0, now), "none never notifies");
        ok(ExpiryPolicy.shouldNotify(ExpiryPolicy.SOON, -1, 0, now), "first notice");
        ok(ExpiryPolicy.shouldNotify(ExpiryPolicy.SOON,
                ExpiryPolicy.dayStamp(now) - 1, 1, now), "next day notifies");
        ok(!ExpiryPolicy.shouldNotify(ExpiryPolicy.SOON,
                ExpiryPolicy.dayStamp(now), 1, now), "same day same level quiet");
        ok(ExpiryPolicy.shouldNotify(ExpiryPolicy.EXPIRED,
                ExpiryPolicy.dayStamp(now), 1, now), "level rise notifies");
        ok(ExpiryPolicy.dayStamp(now) == now / ExpiryPolicy.DAY_MS, "day stamp is utc day");
        ok(ExpiryPolicy.nextCheckAt(now) == now + ExpiryPolicy.DAY_MS, "next check is one day");

        System.out.println("ExpiryPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
