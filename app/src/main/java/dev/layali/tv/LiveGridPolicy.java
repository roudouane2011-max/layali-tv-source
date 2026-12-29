package dev.layali.tv;

/**
 * Live grid geometry (pure, JVM-testable, no Android).
 *
 * The live grid sizes its logo plate from the height it actually got
 * ({@code LiveActivity} adds a layout-change listener) and used to do it with
 * a magic ceiling and a 2dp re-feed threshold:
 *
 * <pre>
 * int plate = Math.min(96, FocusDirectionPolicy.livePlateHeightDp(availDp));   // :314
 * if (Math.abs(plate - adapter.plateDp) >= 2) { ...notifyDataSetChanged(); }   // :315
 * </pre>
 *
 * Two problems: the 96 cap was a fourth source of layout truth (not a
 * {@code DesignTokens.SPACE_*}, not in {@code FocusDirectionPolicy}), and a 2dp
 * threshold makes a full adapter re-feed fire on ordinary measurement jitter —
 * each re-feed is {@code notifyDataSetChanged()} over the visible window, i.e.
 * exactly the churn the coalesced-focus machinery exists to avoid.
 *
 * Column count comes from {@link GridColumnsPolicy} — the single rule every
 * grid in the app shares ({@code BrowseActivity:1077},
 * {@code HomeActivityLayer4:427}) — applied to the width this grid actually
 * gets. Defining a second table here is what created the bug.
 */
public final class LiveGridPolicy {

    /** Hard ceiling on the plate: the point where 6 rows stop fitting on a
     *  1080p TV. Kept from the old literal, now named and tested. */
    public static final int PLATE_CAP_DP = 96;
    /** Minimum plate so a logo is still recognisable at TV distance. */
    public static final int PLATE_MIN_DP = 56;

    /**
     * Re-feed the adapter only on a change the eye can see. 2dp fired on
     * sub-pixel rounding between passes; 4dp is below the perceptual step of a
     * poster grid at 1080p while still catching a real row-count change.
     */
    public static final int REPLATE_EPS_DP = 4;

    private LiveGridPolicy() {}

    /** Plate height in dp for {@code availDp} of measured grid height. */
    public static int plateDp(int availDp) {
        if (availDp <= 0) return PLATE_MIN_DP;
        int h = FocusDirectionPolicy.livePlateHeightDp(availDp);
        if (h > PLATE_CAP_DP) h = PLATE_CAP_DP;
        if (h < PLATE_MIN_DP) h = PLATE_MIN_DP;
        return h;
    }

    /** True when the plate changed enough to justify re-binding the grid. */
    public static boolean shouldReplate(int currentDp, int proposedDp) {
        return Math.abs(currentDp - proposedDp) >= REPLATE_EPS_DP;
    }

    /**
     * Row pitch: the plate plus the card's own chrome, read from the ONE place
     * that defines it ({@code FocusDirectionPolicy.LIVE_CARD_CHROME_DP},
     * 6+22+5+7). Repeating the number here would be a second source of truth —
     * the exact bug class this file removes.
     */
    public static int rowPitchDp(int plateDp) {
        return plateDp + FocusDirectionPolicy.LIVE_CARD_CHROME_DP;
    }

    /** Whole rows that fit in {@code availDp} at the given plate height. */
    public static int rowsVisible(int availDp, int plateDp) {
        if (availDp <= 0 || plateDp <= 0) return 0;
        return Math.max(1, availDp / rowPitchDp(plateDp));
    }

    /**
     * A single visible row is the degenerate case owners hit on small TV
     * windows: the strip must not eat it. True when the preview strip leaves at
     * least two rows of grid.
     */
    public static boolean stripLeavesTwoRows(int availDp, int stripDp) {
        if (availDp <= 0 || stripDp < 0) return false;
        return rowsVisible(availDp - stripDp, PLATE_MIN_DP) >= 2;
    }

    /** Sidebar: 230dp is the tuned value for the owner's 960dp reference TV and
     *  must stay exactly that there; a narrower TV window pays for the rail out
     *  of the grid instead of clipping category names (P2-3). Phones have no
     *  sidebar at all. */
    public static final int SIDEBAR_MAX_DP = 230;
    public static final int SIDEBAR_MIN_DP = 160;

    public static int sidebarDp(int screenWidthDp, boolean tv) {
        if (!tv) return 0;
        if (screenWidthDp <= 0) return SIDEBAR_MAX_DP;
        int share = screenWidthDp * 24 / 100;            // 24% of the viewport
        return Math.max(SIDEBAR_MIN_DP, Math.min(SIDEBAR_MAX_DP, share));
    }

    /**
     * Live grid columns: the app's ONE column rule
     * ({@link GridColumnsPolicy#columnsForWidth}, the same function
     * Home/Browse/Guide reach through {@code UiAdaptive.posterColumns} and
     * {@code PlatformCapabilities.posterColumns}) applied to the width the grid
     * actually gets, i.e. after the sidebar.
     *
     * <p>Live used to hardcode 6 on TV ({@code LiveActivity:297}) while every
     * other grid asked UiAdaptive — and that value was neither documented nor
     * re-evaluated when the owner moved the other grids down to ~25% smaller
     * posters on 2026-12-17. Deriving it lands on 6 for a 960dp TV with the
     * 230dp rail (no visual change on the reference set, which is deliberate:
     * the spacing work of v1.109-1.137 is owner-approved and must not move),
     * and 8 on a 1280dp window where 6 wasted a third of the screen.
     *
     * <p>It is NOT the whole viewport: every other page has no category rail,
     * so subtracting the rail first is what keeps the CARDS the same size
     * across pages, which is the property the owner approved on 2026-12-17.
     * On a 960dp TV the answer stays 6 — the fix removes the hardcode, it does
     * not change the reference layout.
     */
    public static int liveColumns(int screenWidthDp, boolean tv) {
        int gridWidth = Math.max(1, screenWidthDp - sidebarDp(screenWidthDp, tv));
        return GridColumnsPolicy.columnsForWidth(gridWidth, tv);
    }
}
