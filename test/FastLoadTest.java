package dev.layali.tv;

import java.util.List;

/** Fast-load freshness fixtures: cold open inside the 6h window does zero
 *  network/parse/merge/DB work; outside it conditional refresh renews on 304. */
public class FastLoadTest {
    private static int pass, fail;

    private static void check(String name, boolean ok) {
        if (ok) { pass++; } else { fail++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        long now = 1_800_000_000_000L;
        long hour = 3600_000L;

        check("window is 6h", FreshnessPolicy.WINDOW_MS == 6 * hour);
        check("fresh inside window", FreshnessPolicy.isFresh(now - hour, now));
        check("fresh at 5h59", FreshnessPolicy.isFresh(now - (6 * hour - 60_000L), now));
        check("stale at 6h", !FreshnessPolicy.isFresh(now - 6 * hour, now));
        check("never fetched is stale", !FreshnessPolicy.isFresh(0, now));
        check("future stamp not fresh", !FreshnessPolicy.isFresh(now + hour, now));

        // Cold open, all sources fresh + snapshot: plan empty = zero network
        // calls, zero parse, zero merge, zero DB rewrite.
        List<Integer> plan = FreshnessPolicy.refreshPlan(
                new long[]{now - hour, now - 2 * hour, now - 30 * 60_000L}, now, false, true);
        check("cold open inside window: zero refresh work", plan.isEmpty());

        // One stale source: only it refreshes, fresh ones keep snapshot rows.
        plan = FreshnessPolicy.refreshPlan(
                new long[]{now - hour, now - 7 * hour, now - hour}, now, false, true);
        check("partial stale refreshes only stale", plan.size() == 1 && plan.get(0) == 1);

        // No snapshot: everything loads even if stamps look fresh.
        plan = FreshnessPolicy.refreshPlan(
                new long[]{now - hour, now - hour}, now, false, false);
        check("no snapshot loads all", plan.size() == 2);

        // Manual refresh bypasses the window always.
        plan = FreshnessPolicy.refreshPlan(
                new long[]{now - 60_000L, now - 60_000L}, now, true, true);
        check("manual refresh bypasses window", plan.size() == 2);

        // Conditional outcomes.
        check("304 renews stamp only",
                FreshnessPolicy.conditionalResult(304) == FreshnessPolicy.Conditional.RENEW_ONLY);
        check("200 replaces content",
                FreshnessPolicy.conditionalResult(200) == FreshnessPolicy.Conditional.REPLACE);
        check("500 keeps cache",
                FreshnessPolicy.conditionalResult(500) == FreshnessPolicy.Conditional.KEEP_ON_FAILURE);
        check("404 keeps cache",
                FreshnessPolicy.conditionalResult(404) == FreshnessPolicy.Conditional.KEEP_ON_FAILURE);

        // Honest age line buckets.
        check("age unknown", FreshnessPolicy.ageBucket(0, now) == -1);
        check("age minutes", FreshnessPolicy.ageBucket(now - 30 * 60_000L, now) == 0
                && FreshnessPolicy.ageUnits(now - 30 * 60_000L, now) == 30);
        check("age hours", FreshnessPolicy.ageBucket(now - 3 * hour, now) == 1
                && FreshnessPolicy.ageUnits(now - 3 * hour, now) == 3);
        check("age days", FreshnessPolicy.ageBucket(now - 50 * hour, now) == 2
                && FreshnessPolicy.ageUnits(now - 50 * hour, now) == 2);
        check("age at least 1", FreshnessPolicy.ageUnits(now - 1000L, now) == 1);

        System.out.println("FastLoadTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
