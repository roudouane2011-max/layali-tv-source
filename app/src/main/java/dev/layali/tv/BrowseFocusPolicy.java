package dev.layali.tv;

/**
 * Pure D-pad focus policy for the Movies/Series poster grid, its
 * category/sort strips and the series episode picker.
 *
 * Direction is VISUAL, never logical-order guesswork:
 *  - Arabic (RTL): posters are laid out right-to-left, so the LEFT key
 *    moves to the next poster (visually left) and RIGHT to the previous.
 *  - French/English (LTR): RIGHT moves to the next poster, LEFT back.
 * The same rule drives category chips, sort pills and season chips, so
 * switching language never reverses the remote.
 *
 * Vertical grid moves are exactly one row; the TV grid viewport is
 * sized for exactly one visible poster row (see oneRowGridHeightDp).
 */
public final class BrowseFocusPolicy {
    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int UP = 2;
    public static final int DOWN = 3;

    /** gridTarget result: stay where focus is (edge of row/list). */
    public static final int STAY = -1;
    /** gridTarget result: leave the grid upward (to the sort strip). */
    public static final int EXIT_UP = -2;

    // Poster card geometry (dp), shared by BrowseActivity layout and
    // the one-row viewport calculation below. Keep in sync with the
    // card built in BrowseActivity.PosterAdapter.
    public static final float GRID_PAD_TOP_DP = 14f;
    public static final float CARD_MARGIN_H_DP = 5f;
    public static final float CARD_MARGIN_TOP_DP = 6f;
    public static final float CARD_MARGIN_BOTTOM_DP = 10f;
    public static final float CARD_PAD_DP = 9f;
    /** Extra room below the single row for the focused poster's
     *  scale/shadow. Must stay below CARD_MARGIN_TOP+CARD_PAD (15dp)
     *  or the next row's poster top would peek into the viewport. */
    public static final float ONE_ROW_EXTRA_DP = 4f; // was 12: 2nd row peeked (owner 2026-12-18)
    public static final float POSTER_RATIO = 1.5f; // height / width (2:3)

    private BrowseFocusPolicy() {}

    /** Logical step for a visual horizontal key. */
    public static int horizontalDelta(boolean rtl, int dir) {
        if (dir != LEFT && dir != RIGHT) return 0;
        boolean forward = rtl ? dir == LEFT : dir == RIGHT;
        return forward ? 1 : -1;
    }

    /**
     * Target adapter position for a grid key press, STAY at a row/list
     * edge, EXIT_UP from the first row. Down into a partial last row
     * clamps to that row's last poster instead of refusing to move.
     */
    public static int gridTarget(int pos, int count, int span,
                                 boolean rtl, int dir) {
        if (count <= 0 || pos < 0 || pos >= count || span <= 0) return STAY;
        int row = pos / span;
        int rows = (count + span - 1) / span;
        switch (dir) {
            case LEFT:
            case RIGHT: {
                int to = pos + horizontalDelta(rtl, dir);
                if (to < 0 || to >= count || to / span != row) return STAY;
                return to;
            }
            case UP:
                return row == 0 ? EXIT_UP : pos - span;
            case DOWN: {
                if (row >= rows - 1) return STAY;
                return Math.min(pos + span, count - 1);
            }
            default:
                return STAY;
        }
    }

    /** Target index in a horizontal strip (chips/pills), STAY at ends. */
    public static int stripTarget(int index, int count,
                                  boolean rtl, int dir) {
        if (count <= 0 || index < 0 || index >= count) return STAY;
        int to = index + horizontalDelta(rtl, dir);
        return (to < 0 || to >= count) ? STAY : to;
    }

    /** Target episode row for Up/Down, STAY at either end. */
    public static int episodeTarget(int index, int count, int dir) {
        if (count <= 0 || index < 0 || index >= count) return STAY;
        int to = index + (dir == DOWN ? 1 : dir == UP ? -1 : 0);
        return (to < 0 || to >= count) ? STAY : to;
    }

    /** Poster plate width (dp) for one grid cell. */
    public static float plateWidthDp(float gridWidthDp, float gridPadHDp,
                                     int span) {
        if (span <= 0) return 0f;
        float cell = (gridWidthDp - 2f * gridPadHDp) / span;
        return cell - 2f * CARD_MARGIN_H_DP - 2f * CARD_PAD_DP;
    }

    /** Decorated height (dp) of one poster row incl. card margins. */
    public static float rowHeightDp(float plateWidthDp) {
        return CARD_MARGIN_TOP_DP + CARD_PAD_DP
                + plateWidthDp * POSTER_RATIO + CARD_MARGIN_BOTTOM_DP;
    }

    /**
     * TV grid viewport height (dp) showing exactly ONE poster row:
     * top padding + one decorated row + shadow room that still ends
     * above the next row's poster top, so no second row ever peeks.
     */
    public static float oneRowGridHeightDp(float gridWidthDp,
                                           float gridPadHDp, int span) {
        return GRID_PAD_TOP_DP
                + rowHeightDp(plateWidthDp(gridWidthDp, gridPadHDp, span))
                + ONE_ROW_EXTRA_DP;
    }

    /** How many poster rows have any poster pixels inside a viewport
     *  of the given height (dp), first row aligned to the top pad. */
    public static int visiblePosterRows(float gridHeightDp,
                                        float plateWidthDp) {
        float posterH = plateWidthDp * POSTER_RATIO;
        float firstTop = GRID_PAD_TOP_DP + CARD_MARGIN_TOP_DP + CARD_PAD_DP;
        float rowStep = rowHeightDp(plateWidthDp);
        int rows = 0;
        for (float top = firstTop; top < gridHeightDp; top += rowStep) {
            if (top + posterH > 0f) rows++;
            if (rows > 64) break;
        }
        return rows;
    }
}
