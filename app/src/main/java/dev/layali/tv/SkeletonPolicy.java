package dev.layali.tv;

/**
 * Loading-skeleton rules (U1, 2026-12-20).
 *
 * Browse showed a centred "Loading…" card while the provider answered
 * — up to ~30 s on this panel. When the grid finally arrived the whole
 * page re-laid out at once: the layout jumped, focus landed on a card
 * that had just moved, and the screen looked broken rather than busy.
 *
 * A skeleton is only correct when there is nothing to show yet, so the
 * first rule here is "never cover existing titles": a background refresh
 * keeps its grid, exactly like the state card does. The tile count is
 * clamped so one row on a phone does not become fourteen placeholders on
 * a TV.
 */
public final class SkeletonPolicy {

    /** Placeholder tiles: enough to read as a grid, few enough to be cheap. */
    public static final int MIN_TILES = 4;
    public static final int MAX_TILES = 8;

    /** ONE visible row (owner rule): placeholders never stack rows
     *  over the Hero. Column count comes from the real grid. */
    public static final int COLUMNS = 8;
    public static final int ROWS = 1;

    /** Pulse cycle (fade out and back) — slow enough not to strobe. */
    public static final long PULSE_MS = 900;

    public static final float ALPHA_MIN = 0.35f;
    public static final float ALPHA_MAX = 0.9f;

    /** Poster tile aspect (height / width), same 2:3 as the real cards. */
    public static final float POSTER_RATIO = 1.5f;

    private SkeletonPolicy() {}

    /** Number of placeholders for a columns x rows area, clamped. */
    public static int tiles(int columns, int rows) {
        if (columns <= 0 || rows <= 0) return MIN_TILES;
        long n = (long) columns * (long) rows;
        if (n < MIN_TILES) return MIN_TILES;
        if (n > MAX_TILES) return MAX_TILES;
        return (int) n;
    }

    /**
     * Show the skeleton only when the screen has nothing to show.
     * ERROR/EMPTY cards take over (terminal), so the skeleton must yield
     * to them instead of pulsing behind the message.
     */
    public static boolean show(boolean hasItems, boolean terminalState) {
        return !hasItems && !terminalState;
    }

    /** Tile width = real poster plate: TV cell 120dp (8 across 960)
     *  minus card margin+pad 28 = 92; phone cell ~110 minus 28 = 82. */
    public static int tileWidthDp(boolean tv) {
        return tv ? 92 : 82;
    }

    /** Tile height in dp, derived from the poster ratio. */
    public static int tileHeightDp(boolean tv) {
        return Math.round(tileWidthDp(tv) * POSTER_RATIO);
    }
}
