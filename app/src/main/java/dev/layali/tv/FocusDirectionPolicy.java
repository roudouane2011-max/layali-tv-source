package dev.layali.tv;

/**
 * Pure D-pad direction matrix for Home/Live (owner defect 2026-12-17:
 * right-to-left switching broken). Visual direction is the contract:
 * the focus must move to the card the viewer sees in the pressed
 * direction, in Arabic RTL and in English/French LTR alike.
 *
 * Layout facts this encodes (Android, supportsRtl=true):
 *  - Horizontal LinearLayout / GridLayoutManager in RTL place item 0
 *    at the RIGHT edge; higher indices run visually LEFT.
 *  - In LTR item 0 is at the LEFT edge; higher indices run RIGHT.
 * Therefore:
 *  - RTL: Left key = next index (+1), Right key = previous (-1).
 *  - LTR: Right key = next index (+1), Left key = previous (-1).
 * Up/Down are direction-neutral: one visual row = one span step.
 *
 * All functions return the target index, or -1 when the press must be
 * consumed at the edge (stay put; never wrap to the next row and
 * never jump to the top bar / R hub).
 */
public final class FocusDirectionPolicy {
    private FocusDirectionPolicy() {}

    /** Index delta for a Left/Right press. */
    public static int horizontalDelta(boolean rtl, boolean leftKey) {
        boolean forward = rtl ? leftKey : !leftKey;
        return forward ? 1 : -1;
    }

    /**
     * Target inside a single horizontal row (Home rails, chips).
     * -1 = edge, consume the press.
     */
    public static int rowTarget(int index, int count, boolean rtl,
                                boolean leftKey) {
        if (index < 0 || count <= 0 || index >= count) return -1;
        int target = index + horizontalDelta(rtl, leftKey);
        return target < 0 || target >= count ? -1 : target;
    }

    /**
     * Leading full-span items before the first card, with NO cap:
     * the old scan stopped at 8, so a future screen with more than
     * 8 full-span headers would misread header items as cards and
     * the row math would jump. Stops at the first non-full-span
     * item; span <= 1 (single column) has no header concept.
     */
    public static int leadingFullSpanCount(
            java.util.function.IntUnaryOperator spanSizeAt,
            int count, int span) {
        if (spanSizeAt == null || span <= 1 || count <= 0) return 0;
        int header = 0;
        while (header < count && spanSizeAt.applyAsInt(header) >= span)
            header++;
        return header;
    }

    /**
     * Target inside a grid whose adapter has {@code headerCount}
     * full-span items before the first card (Home grid: 1 header;
     * Live grid: 0). The header offset is part of the row math: the
     * old shared handler divided the raw adapter position by the
     * span, so the last card of Home's first visual row wrapped to
     * the first card of the next row (a visual jump backwards).
     * -1 = edge / no card there, consume the press.
     */
    public static int gridHorizontalTarget(int pos, int count, int span,
                                           int headerCount, boolean rtl,
                                           boolean leftKey) {
        if (span <= 0 || pos < headerCount || pos >= count) return -1;
        int cell = pos - headerCount;
        int col = cell % span;
        int delta = horizontalDelta(rtl, leftKey);
        int targetCol = col + delta;
        if (targetCol < 0 || targetCol >= span) return -1;
        int target = pos + delta;
        return target < headerCount || target >= count ? -1 : target;
    }

    /**
     * Target one visual row up/down in the same column.
     * -1 = no row there (caller runs its ladder for Up from the
     * first row, consumes Down at the bottom).
     */
    public static int gridVerticalTarget(int pos, int count, int span,
                                         int headerCount, boolean down) {
        if (span <= 0 || pos < headerCount || pos >= count) return -1;
        int target = pos + (down ? span : -span);
        return target < headerCount || target >= count ? -1 : target;
    }

    /** True when {@code pos} sits in the first visual card row. */
    public static boolean isFirstGridRow(int pos, int span, int headerCount) {
        return span > 0 && pos >= headerCount && pos - headerCount < span;
    }

    // ------------------------------------------------ Live grid geometry
    // Card chrome around the logo plate, dp: top pad 6 + name row 22
    // (incl. its top margin) + item margins 5+7. The plate takes the
    // rest of an exact row share so an integer number of rows fills
    // the grid height: no clipped second row, no empty bottom half.
    public static final int LIVE_CARD_CHROME_DP = 6 + 22 + 5 + 7;
    /** Preferred full row height (plate ~104dp) on a 540dp TV. */
    public static final int LIVE_ROW_TARGET_DP = 144;

    /** Whole rows that fit the available grid height (at least 1). */
    public static int liveRowsVisible(int availDp) {
        if (availDp <= 0) return 1;
        return Math.max(1, Math.round(availDp / (float) LIVE_ROW_TARGET_DP));
    }

    /** Logo plate height so rowsVisible rows exactly fill availDp. */
    public static int livePlateHeightDp(int availDp) {
        int rows = liveRowsVisible(availDp);
        int rowDp = availDp / rows;
        return Math.max(56, rowDp - LIVE_CARD_CHROME_DP);
    }

    // ------------------------------------------------ Direction table
    // One declared table decides every D-pad press on Home
    // (owner phase 2026-12-20, reference-study idea 1): the Activity
    // classifies the focused zone ONCE, looks the action up here, and
    // executes exactly that action. No per-screen intercept branches:
    // a press is handled in one place or falls to the platform.
    public enum Zone { HERO, FIRST_ROW, ROW, CHIPS, GRID, HEADER,
                       PENDING_GRID, PENDING_ROW, OTHER }
    public enum Dir { LEFT, RIGHT, UP, DOWN, OTHER }
    public enum Action { PLATFORM, ROW_STEP, CHIP_STEP, GRID_STEP,
                         GRID_UP, PENDING_GRID_STEP, PENDING_ROW_STEP,
                         SWITCH_ROW_DOWN, SWITCH_ROW_UP,
                         HERO_TO_ROW, HERO_ALIGN_TOP, LEFT_EDGE_GUARD }

    /** The table: (zone x direction) -> action. Pure and total. */
    public static Action decide(Zone zone, Dir dir) {
        if (zone == null || dir == null || dir == Dir.OTHER)
            return Action.PLATFORM;
        switch (zone) {
            case HERO:
                if (dir == Dir.DOWN) return Action.HERO_TO_ROW;
                if (dir == Dir.UP) return Action.HERO_ALIGN_TOP;
                return Action.PLATFORM; // carousel owns Left/Right slides
            case FIRST_ROW:
            case ROW:
                if (dir == Dir.LEFT || dir == Dir.RIGHT)
                    return Action.ROW_STEP;
                return dir == Dir.DOWN ? Action.SWITCH_ROW_DOWN
                                       : Action.SWITCH_ROW_UP;
            case CHIPS:
                if (dir == Dir.LEFT || dir == Dir.RIGHT)
                    return Action.CHIP_STEP;
                return Action.PLATFORM;
            case GRID:
                if (dir == Dir.UP) return Action.GRID_UP;
                return Action.GRID_STEP;
            case HEADER:
                return dir == Dir.LEFT ? Action.LEFT_EDGE_GUARD
                                       : Action.PLATFORM;
            case PENDING_GRID:
                return Action.PENDING_GRID_STEP;
            case PENDING_ROW:
                if (dir == Dir.LEFT || dir == Dir.RIGHT)
                    return Action.PENDING_ROW_STEP;
                return dir == Dir.DOWN ? Action.SWITCH_ROW_DOWN
                                       : Action.SWITCH_ROW_UP;
            default:
                return Action.PLATFORM;
        }
    }

    /** Stable focus-memory key: row identity + card identity. */
    public static String memoryKey(int rowIdx, String cardKey) {
        return rowIdx + "|" + (cardKey == null ? "" : cardKey);
    }
}
