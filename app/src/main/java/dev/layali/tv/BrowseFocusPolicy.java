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
 *
 * Direction math itself lives in ONE place (FocusDirectionPolicy,
 * unified 2026-12-24): this class only adapts its result codes
 * (STAY / EXIT_UP) and owns the poster geometry below. The old
 * duplicate arithmetic is what let Browse clamp Down sideways
 * while every other screen refused the move.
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
        return FocusDirectionPolicy.horizontalDelta(rtl, dir == LEFT);
    }

    /**
     * Target adapter position for a grid key press, STAY at a row/list
     * edge, EXIT_UP from the first row. Down into a partial last row
     * REFUSES (STAY) when no poster sits in the same column below:
     * clamping to the row's last poster drifted focus sideways (in
     * RTL, to the far right) — owner field defect 2026-12-24. Same
     * refuse-at-edge contract as FocusDirectionPolicy/NavPolicy.
     */
    public static int gridTarget(int pos, int count, int span,
                                 boolean rtl, int dir) {
        if (count <= 0 || pos < 0 || pos >= count || span <= 0) return STAY;
        switch (dir) {
            case LEFT:
            case RIGHT: {
                int to = FocusDirectionPolicy.gridHorizontalTarget(
                        pos, count, span, 0, rtl, dir == LEFT);
                return to < 0 ? STAY : to;
            }
            case UP:
                if (FocusDirectionPolicy.isFirstGridRow(pos, span, 0))
                    return EXIT_UP;
                return FocusDirectionPolicy.gridVerticalTarget(
                        pos, count, span, 0, false);
            case DOWN: {
                // Refuse when no poster sits in the same column
                // below (partial last row): never clamp sideways.
                int to = FocusDirectionPolicy.gridVerticalTarget(
                        pos, count, span, 0, true);
                return to < 0 ? STAY : to;
            }
            default:
                return STAY;
        }
    }

    /**
     * Base position an arrow press steps FROM when focus itself
     * cannot be trusted (owner defect 2026-12-24: Down to the row
     * below, then Right jumped back to the row above). After a Down
     * the landing is often still pending: focus still sits on the
     * old poster, its holder was recycled (binding position -1), or
     * focus dropped entirely. The pending target is the viewer's
     * intent and wins; a valid focused position is next; the last
     * landed position is the final fallback. -1 only when the grid
     * is empty. The caller must CONSUME the press in every case:
     * returning it unconsumed let the platform's geometric search
     * decide from the stale upper-row geometry.
     */
    public static int gridBasePos(int pendingPos, int focusedPos,
                                  int lastPos, int count) {
        if (count <= 0) return -1;
        if (pendingPos >= 0 && pendingPos < count) return pendingPos;
        if (focusedPos >= 0 && focusedPos < count) return focusedPos;
        if (lastPos >= 0 && lastPos < count) return lastPos;
        return 0;
    }

    /**
     * May a deferred re-assert (data-arrival heal, notify-preserve,
     * restore timer) put focus back on {@code capturedPos}? Only
     * when it is still the latest generation, no newer landing is
     * pending, and focus is actually LOST. If focus sits on any
     * other position the viewer (or a newer landing) already moved
     * there: re-asserting the captured position is the theft that
     * pulled focus back to the row above after Down+Right.
     */
    public static boolean reassertAllowed(boolean genMatches,
                                          int pendingPos,
                                          int capturedPos,
                                          int currentFocusedPos,
                                          boolean focusLost) {
        if (!genMatches) return false;
        if (pendingPos >= 0) return false; // a landing owns focus
        if (!focusLost && currentFocusedPos != capturedPos)
            return false;
        return focusLost;
    }

    /** Target index in a horizontal strip (chips/pills), STAY at ends. */
    public static int stripTarget(int index, int count,
                                  boolean rtl, int dir) {
        if (dir != LEFT && dir != RIGHT) return STAY;
        int to = FocusDirectionPolicy.rowTarget(
                index, count, rtl, dir == LEFT);
        return to < 0 ? STAY : to;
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
