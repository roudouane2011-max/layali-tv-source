package dev.layali.tv;

/**
 * Live grid geometry + freshness (docs/LIVE-UI-REPORT-AR.md repairs, 2026-12-28).
 *
 * The grid had no policy: a hardcoded 6-column span, a magic 96dp plate cap, a
 * 2dp re-feed threshold that fired on measurement rounding, a fixed 230dp rail,
 * and no clock at all. Each number is now a named constant with a reason, and
 * this suite pins the reason, not just the value.
 *
 * Pure JVM: LiveGridPolicy calls only GridColumnsPolicy and
 * FocusDirectionPolicy, both compiled by the gate (UiAdaptive is not: it
 * imports Android, which is precisely why the live grid could keep its own
 * hardcoded column count without anything noticing).
 */
public final class LiveGridPolicyTest {
    private static int passed, failed;

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else { failed++; System.out.println("FAIL: " + name); }
    }

    public static void main(String[] args) {
        // ---------- plate ----------
        check("no measurement falls back to the minimum",
                LiveGridPolicy.plateDp(0) == LiveGridPolicy.PLATE_MIN_DP);
        check("negative height is not a negative plate",
                LiveGridPolicy.plateDp(-500) == LiveGridPolicy.PLATE_MIN_DP);
        check("plate never exceeds the cap",
                LiveGridPolicy.plateDp(4000) == LiveGridPolicy.PLATE_CAP_DP);
        check("plate never below the floor",
                LiveGridPolicy.plateDp(60) >= LiveGridPolicy.PLATE_MIN_DP);
        check("plate grows monotonically with the viewport",
                LiveGridPolicy.plateDp(400) <= LiveGridPolicy.plateDp(700));

        // ---------- re-feed threshold ----------
        check("1dp never re-feeds (the old 2dp threshold fired on rounding)",
                !LiveGridPolicy.shouldReplate(80, 81)
                        && !LiveGridPolicy.shouldReplate(80, 79));
        check("2dp no longer re-feeds", !LiveGridPolicy.shouldReplate(80, 82));
        check("the threshold itself re-feeds", LiveGridPolicy.shouldReplate(80, 84));
        check("a large change re-feeds", LiveGridPolicy.shouldReplate(56, 96));
        check("no change, no churn", !LiveGridPolicy.shouldReplate(90, 90));

        // ---------- rows ----------
        // Row pitch must be the card's real chrome, from the one place that owns
        // it — not a number this file repeats.
        check("row pitch is plate + the shared chrome constant",
                LiveGridPolicy.rowPitchDp(57) == 57 + FocusDirectionPolicy.LIVE_CARD_CHROME_DP);
        check("two rows fit in 214dp at a 57dp plate",
                LiveGridPolicy.rowsVisible(214, 57) == 2);
        check("zero height has no rows", LiveGridPolicy.rowsVisible(0, 80) == 0);
        check("a fitted viewport is never zero rows",
                LiveGridPolicy.rowsVisible(300, 96) >= 1);
        check("plate tracks the row target so rows fill the viewport",
                LiveGridPolicy.rowsVisible(700, LiveGridPolicy.plateDp(700)) >= 3);
        check("huge plate in a small viewport still shows one row",
                LiveGridPolicy.rowsVisible(100, 96) == 1);
        check("strip check rejects a viewport it would empty",
                !LiveGridPolicy.stripLeavesTwoRows(100, 96));
        check("strip check accepts a real TV viewport",
                LiveGridPolicy.stripLeavesTwoRows(900, 200));
        check("strip check is defensive on garbage",
                !LiveGridPolicy.stripLeavesTwoRows(-5, 200)
                        && !LiveGridPolicy.stripLeavesTwoRows(900, -1));

        // ---------- one column rule for every grid ----------
        check("phone columns follow the shared rule",
                LiveGridPolicy.liveColumns(400, false)
                        == GridColumnsPolicy.columnsForWidth(400, false));
        check("phone has no rail to subtract",
                LiveGridPolicy.sidebarDp(400, false) == 0);
        // The point of deriving it instead of hardcoding: today's 6 on the
        // owner's 960dp TV is KEPT (v1.109 spacing was approved and must not
        // move), and a bigger window gets the columns it can pay for.
        check("960dp TV keeps 6 columns", LiveGridPolicy.liveColumns(960, true) == 6);
        check("960dp TV keeps the 230dp rail",
                LiveGridPolicy.sidebarDp(960, true) == 230);
        check("a 1280dp TV window is not left with 6",
                LiveGridPolicy.liveColumns(1280, true) == 8);
        check("columns never below the shared TV floor",
                LiveGridPolicy.liveColumns(600, true) >= 6);
        check("columns never above the shared ceiling",
                LiveGridPolicy.liveColumns(4000, true) <= 10);
        check("rail shrinks before it clips on a narrow window",
                LiveGridPolicy.sidebarDp(700, true) < 230
                        && LiveGridPolicy.sidebarDp(700, true) >= LiveGridPolicy.SIDEBAR_MIN_DP);
        check("rail never starves the grid",
                LiveGridPolicy.sidebarDp(400, true) == LiveGridPolicy.SIDEBAR_MIN_DP);
        check("garbage width is not a zero-width rail",
                LiveGridPolicy.sidebarDp(0, true) == LiveGridPolicy.SIDEBAR_MAX_DP
                        && LiveGridPolicy.liveColumns(0, true) >= 1);
        check("columns are monotonic in width",
                LiveGridPolicy.liveColumns(960, true) <= LiveGridPolicy.liveColumns(1280, true)
                        && LiveGridPolicy.liveColumns(1280, true) <= LiveGridPolicy.liveColumns(1600, true));

        // ---------- EPG freshness tick (P1-8: the page had no clock) ----------
        long now = 1_000_000L;
        check("unknown programme refreshes at the minute",
                GuidePolicy.nextRefreshMs(now, 0L, 0L) == GuidePolicy.IDLE_REFRESH_MS);
        check("idle refresh is minute-level, matching the UI resolution",
                GuidePolicy.IDLE_REFRESH_MS == 60_000L);
        check("a programme that already ended is re-asked fast",
                GuidePolicy.nextRefreshMs(now, now - 500_000L, now - 1_000L)
                        == GuidePolicy.FAST_REFRESH_MS);
        check("an ending programme pins the tick just past its end",
                GuidePolicy.nextRefreshMs(now, now - 600_000L, now + 30_000L) == 32_000L);
        check("the tick never busier than the floor",
                GuidePolicy.nextRefreshMs(now, now - 600_000L, now + 500L)
                        == GuidePolicy.FAST_REFRESH_MS);
        check("a long programme falls back to the minute",
                GuidePolicy.nextRefreshMs(now, now - 600_000L, now + 3_600_000L)
                        == GuidePolicy.IDLE_REFRESH_MS);
        check("tick is always positive",
                GuidePolicy.nextRefreshMs(now, now - 10L, now + 1L) > 0);

        System.out.println("LiveGridPolicyTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
