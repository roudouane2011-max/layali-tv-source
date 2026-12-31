package dev.layali.tv;

/** Zone transition table + grid math (v1.93 navigation). */
public final class NavPolicyTest {
    private static int checks, fails;
    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }
    private static NavPolicy.Result t(NavPolicy.Zone z, NavPolicy.Key k,
                                      boolean rtl, int flags) {
        return NavPolicy.transition(z, k, rtl, flags);
    }
    public static void main(String[] args) {
        // TOP ladder (v1.145 text top bar, sidebar reverted)
        eq(t(NavPolicy.Zone.TOP, NavPolicy.Key.LEFT, true, 0).action,
           NavPolicy.Action.MOVE_WITHIN, "topbar left moves");
        eq(t(NavPolicy.Zone.TOP, NavPolicy.Key.RIGHT, true, 0).action,
           NavPolicy.Action.MOVE_WITHIN, "topbar right moves");
        eq(t(NavPolicy.Zone.TOP, NavPolicy.Key.DOWN, true, 0).action,
           NavPolicy.Action.ENTER, "topbar down enters");
        eq(t(NavPolicy.Zone.TOP, NavPolicy.Key.UP, true, 0).action,
           NavPolicy.Action.STAY, "topbar up stays");
        eq(t(NavPolicy.Zone.TOP, NavPolicy.Key.LEFT, true, 0).consume,
           true, "top left consumed (no section switch)");
        // GRID edges never wrap / never jump to top bar sideways
        eq(t(NavPolicy.Zone.GRID, NavPolicy.Key.LEFT, true,
             NavPolicy.F_EDGE).action, NavPolicy.Action.STAY, "grid edge stays");
        eq(t(NavPolicy.Zone.GRID, NavPolicy.Key.DOWN, true,
             NavPolicy.F_LAST_ROW).action, NavPolicy.Action.STAY, "grid last row stays");
        eq(t(NavPolicy.Zone.GRID, NavPolicy.Key.UP, true,
             NavPolicy.F_FIRST_ROW).zone, NavPolicy.Zone.CHIPS, "grid first row up exits to chips");
        eq(t(NavPolicy.Zone.GRID, NavPolicy.Key.UP, true, 0).action,
           NavPolicy.Action.MOVE_WITHIN, "grid up moves within");
        eq(t(NavPolicy.Zone.GRID, NavPolicy.Key.BACK, true, 0).zone,
           NavPolicy.Zone.TOP, "grid back to top");
        // SIDEBAR toward-grid mirrors with direction
        eq(t(NavPolicy.Zone.SIDEBAR, NavPolicy.Key.LEFT, true, 0).zone,
           NavPolicy.Zone.GRID, "rtl sidebar left to grid");
        eq(t(NavPolicy.Zone.SIDEBAR, NavPolicy.Key.RIGHT, true, 0).action,
           NavPolicy.Action.STAY, "rtl sidebar right stays");
        eq(t(NavPolicy.Zone.SIDEBAR, NavPolicy.Key.RIGHT, false, 0).zone,
           NavPolicy.Zone.GRID, "ltr sidebar right to grid");
        eq(t(NavPolicy.Zone.SIDEBAR, NavPolicy.Key.LEFT, false, 0).action,
           NavPolicy.Action.STAY, "ltr sidebar left stays");
        // PLAYER/DIALOG own keys
        eq(t(NavPolicy.Zone.PLAYER, NavPolicy.Key.LEFT, true, 0).consume,
           false, "player owns left");
        eq(t(NavPolicy.Zone.DIALOG, NavPolicy.Key.BACK, true, 0).consume,
           false, "dialog back dismisses");
        // Horizontal delta matrix
        eq(NavPolicy.horizontalDelta(true, true), 1, "rtl left next");
        eq(NavPolicy.horizontalDelta(true, false), -1, "rtl right prev");
        eq(NavPolicy.horizontalDelta(false, false), 1, "ltr right next");
        eq(NavPolicy.horizontalDelta(false, true), -1, "ltr left prev");
        // Row target edges
        eq(NavPolicy.rowTarget(0, 5, true, false), -1, "rtl first right edge");
        eq(NavPolicy.rowTarget(0, 5, true, true), 1, "rtl first left next");
        eq(NavPolicy.rowTarget(4, 5, false, false), -1, "ltr last right edge");
        // Grid math with header offset (Home: 1 header, span 6)
        eq(NavPolicy.gridTarget(1, 25, 6, 1, NavPolicy.Key.LEFT, true), 2,
           "home first card rtl left");
        eq(NavPolicy.gridTarget(6, 25, 6, 1, NavPolicy.Key.LEFT, true), -1,
           "home last col rtl left edge no wrap");
        eq(NavPolicy.gridTarget(1, 25, 6, 1, NavPolicy.Key.UP, true), -1,
           "home first row up no header target");
        eq(NavPolicy.gridTarget(7, 25, 6, 1, NavPolicy.Key.UP, true), 1,
           "home second row up");
        eq(NavPolicy.gridTarget(19, 25, 6, 1, NavPolicy.Key.DOWN, true), -1,
           "home down past end");
        eq(NavPolicy.isFirstGridRow(6, 6, 1), true, "first row incl header");
        eq(NavPolicy.isFirstGridRow(7, 6, 1), false, "second row");
        eq(NavPolicy.isLastGridRow(19, 25, 6), true, "last row");
        // Direction table (phase 2026-12-20): one press, one place.
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.HERO,
           FocusDirectionPolicy.Dir.DOWN),
           FocusDirectionPolicy.Action.HERO_TO_ROW, "table hero down");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.HERO,
           FocusDirectionPolicy.Dir.LEFT),
           FocusDirectionPolicy.Action.PLATFORM, "table hero left platform");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.FIRST_ROW,
           FocusDirectionPolicy.Dir.UP),
           FocusDirectionPolicy.Action.SWITCH_ROW_UP, "table first row up");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.ROW,
           FocusDirectionPolicy.Dir.RIGHT),
           FocusDirectionPolicy.Action.ROW_STEP, "table row right");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.CHIPS,
           FocusDirectionPolicy.Dir.DOWN),
           FocusDirectionPolicy.Action.PLATFORM, "table chips down platform");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.GRID,
           FocusDirectionPolicy.Dir.UP),
           FocusDirectionPolicy.Action.GRID_UP, "table grid up");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.HEADER,
           FocusDirectionPolicy.Dir.LEFT),
           FocusDirectionPolicy.Action.LEFT_EDGE_GUARD, "table header left guard");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.PENDING_ROW,
           FocusDirectionPolicy.Dir.LEFT),
           FocusDirectionPolicy.Action.PENDING_ROW_STEP, "table pending row left");
        eq(FocusDirectionPolicy.decide(FocusDirectionPolicy.Zone.PENDING_GRID,
           FocusDirectionPolicy.Dir.DOWN),
           FocusDirectionPolicy.Action.PENDING_GRID_STEP, "table pending grid down");
        eq(FocusDirectionPolicy.memoryKey(2, "k1"), "2|k1", "memory key stable");
        // Lost focus (2026-12-27): TV arrows never reach the platform
        // geometric search; landing owns it, else consume + restore.
        eq(NavPolicy.lostFocusAction(true, true),
           NavPolicy.LOST_FOCUS_CONSUME_LANDING, "tv lost+landing consume");
        eq(NavPolicy.lostFocusAction(true, false),
           NavPolicy.LOST_FOCUS_CONSUME_RESTORE, "tv lost consume+restore");
        eq(NavPolicy.lostFocusAction(false, true),
           NavPolicy.LOST_FOCUS_PLATFORM, "phone lost platform");
        eq(NavPolicy.lostFocusAction(false, false),
           NavPolicy.LOST_FOCUS_PLATFORM, "phone lost no landing platform");
        // Header count has no 8 cap: 12 full-span headers counted.
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               i -> i < 12 ? 6 : 1, 40, 6), 12, "12 headers counted");
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               i -> i < 1 ? 6 : 1, 25, 6), 1, "1 header counted");
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               i -> 1, 25, 6), 0, "no header counted");
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               i -> 6, 5, 6), 5, "all full-span counted");
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               i -> 6, 25, 1), 0, "span 1 no header concept");
        eq(FocusDirectionPolicy.leadingFullSpanCount(
               null, 25, 6), 0, "null lookup safe");
        // Grid math stays correct beyond the old cap (header 12).
        eq(NavPolicy.gridTarget(12, 40, 6, 12, NavPolicy.Key.LEFT, true),
           13, "12-header first card rtl left");
        eq(NavPolicy.gridTarget(17, 40, 6, 12, NavPolicy.Key.LEFT, true),
           -1, "12-header last col edge no wrap");
        eq(NavPolicy.gridTarget(12, 40, 6, 12, NavPolicy.Key.UP, true),
           -1, "12-header first row up no header target");
        eq(NavPolicy.gridTarget(18, 40, 6, 12, NavPolicy.Key.UP, true),
           12, "12-header second row up");
        System.out.println("NavPolicyTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
