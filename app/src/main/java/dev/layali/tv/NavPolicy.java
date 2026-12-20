package dev.layali.tv;

/**
 * Pure-JVM core navigation policy (v1.90): the ONE zone transition
 * table every core dispatch layer routes through — LayaliActivity
 * (grid/row movement) and AppNav (top-bar ladder). No Android types,
 * so the table and the grid math are unit-testable on the JVM.
 *
 * Zones, in ladder order: TOP (floating top bar) -> HERO (full-screen
 * hero / generic content root) -> CHIPS (category/sort strip) or
 * SIDEBAR (vertical category rail) -> GRID (poster/channel cards,
 * including horizontal poster rows). PLAYER and DIALOG own their
 * keys: the core never moves focus inside them.
 *
 * Edge contract: a press that cannot move focus inside its zone is
 * CONSUMED and focus stays (never wraps to the next row, never jumps
 * sideways to the top bar / R hub), except the documented ladder
 * exits, which return consume=false so the screen's own ladder or
 * the platform focus search performs the move:
 *  - GRID Up from the first card row  -> EXIT to CHIPS (not consumed)
 *  - HERO Down                        -> EXIT to CHIPS (not consumed)
 *  - CHIPS Down                       -> EXIT to GRID  (not consumed)
 *  - SIDEBAR toward-grid key          -> EXIT to GRID  (not consumed)
 * Back from any content zone returns to TOP (consumed); Back in TOP,
 * PLAYER or DIALOG is the platform default (leave / dismiss).
 *
 * A screen may pre-empt an edge before the core sees it (e.g. Live
 * exits the grid's sidebar-side edge into SIDEBAR, Home/Browse run
 * their Hero ladders); the table governs whatever reaches the core.
 */
public final class NavPolicy {
    private NavPolicy() {}

    public enum Zone { TOP, HERO, SIDEBAR, GRID, CHIPS, PLAYER, DIALOG }

    public enum Key { UP, DOWN, LEFT, RIGHT, OK, BACK, OTHER }

    public enum Action {
        /** Move focus to a neighbour inside the same zone. */
        MOVE_WITHIN,
        /** Enter content from TOP (caller resolves the entry view:
         *  remembered focus first, else the HERO entry). */
        ENTER,
        /** Leave the zone for {@link Result#zone}. */
        EXIT,
        /** Edge: stay put. Always consumed. */
        STAY,
        /** OK on a focused control: let the click listener run. */
        ACTIVATE,
        /** Not core business: platform / screen handling. */
        DEFAULT
    }

    /** Immutable transition outcome: consume the key, land in zone. */
    public static final class Result {
        public final boolean consume;
        public final Zone zone;
        public final Action action;

        private Result(boolean consume, Zone zone, Action action) {
            this.consume = consume;
            this.zone = zone;
            this.action = action;
        }

        @Override public String toString() {
            return action + "->" + zone + (consume ? " (consume)" : "");
        }
    }

    private static Result of(boolean consume, Zone zone, Action action) {
        return new Result(consume, zone, action);
    }

    // Caller-computed context flags for transition().
    /** TOP item is the current section (OK enters instead of switching). */
    public static final int F_CURRENT_SECTION = 1;
    /** No neighbour in the pressed direction inside the zone
     *  (row/grid edge, or nothing above the focused view in content). */
    public static final int F_EDGE = 2;
    /** GRID: focused card is in the first visual card row. */
    public static final int F_FIRST_ROW = 4;
    /** GRID: no card row below the focused card. */
    public static final int F_LAST_ROW = 8;

    /**
     * The zone transition table. {@code rtl} is the app language
     * direction (Arabic RTL: Left = next; FR/EN LTR: Right = next);
     * it only matters for SIDEBAR's toward-grid key — LEFT/RIGHT
     * inside TOP/GRID/CHIPS move in reading order either way, with
     * the concrete neighbour computed by the caller (neighborIndex /
     * rowTarget / gridTarget below).
     */
    public static Result transition(Zone from, Key key, boolean rtl, int flags) {
        if (from == null || key == null || key == Key.OTHER)
            return of(false, from, Action.DEFAULT);
        boolean edge = (flags & F_EDGE) != 0;
        switch (from) {
            case TOP:
                switch (key) {
                    case LEFT:
                    case RIGHT:
                        // Focus pass never switches section; the bar
                        // edge stays (consumed even with no neighbour).
                        return of(true, Zone.TOP, Action.MOVE_WITHIN);
                    case DOWN:
                        return of(true, Zone.HERO, Action.ENTER);
                    case UP:
                        return of(true, Zone.TOP, Action.STAY);
                    case OK:
                        return (flags & F_CURRENT_SECTION) != 0
                                ? of(true, Zone.HERO, Action.ENTER)
                                : of(false, Zone.TOP, Action.DEFAULT);
                    default: // BACK leaves the section (platform)
                        return of(false, Zone.TOP, Action.DEFAULT);
                }
            case HERO:
                switch (key) {
                    case UP:
                        // Nothing above in content: back to the bar.
                        // Otherwise the screen ladder moves focus.
                        return edge ? of(true, Zone.TOP, Action.EXIT)
                                : of(false, Zone.HERO, Action.DEFAULT);
                    case DOWN:
                        return of(false, Zone.CHIPS, Action.EXIT);
                    case BACK:
                        return of(true, Zone.TOP, Action.EXIT);
                    case OK:
                        return of(false, Zone.HERO, Action.ACTIVATE);
                    default: // LEFT/RIGHT: hero slide/buttons own it
                        return of(false, Zone.HERO, Action.DEFAULT);
                }
            case CHIPS:
                switch (key) {
                    case LEFT:
                    case RIGHT:
                        return edge ? of(true, Zone.CHIPS, Action.STAY)
                                : of(false, Zone.CHIPS, Action.MOVE_WITHIN);
                    case DOWN:
                        return of(false, Zone.GRID, Action.EXIT);
                    case UP:
                        return edge ? of(true, Zone.TOP, Action.EXIT)
                                : of(false, Zone.HERO, Action.EXIT);
                    case BACK:
                        return of(true, Zone.TOP, Action.EXIT);
                    case OK:
                        return of(false, Zone.CHIPS, Action.ACTIVATE);
                    default:
                        return of(false, Zone.CHIPS, Action.DEFAULT);
                }
            case SIDEBAR:
                switch (key) {
                    case UP:
                        // Top of the rail with nothing above: the bar.
                        // Otherwise the rail moves within itself.
                        return edge ? of(true, Zone.TOP, Action.EXIT)
                                : of(false, Zone.SIDEBAR, Action.MOVE_WITHIN);
                    case DOWN:
                        return edge ? of(true, Zone.SIDEBAR, Action.STAY)
                                : of(false, Zone.SIDEBAR, Action.MOVE_WITHIN);
                    case LEFT:
                    case RIGHT: {
                        boolean towardGrid = rtl
                                ? key == Key.LEFT : key == Key.RIGHT;
                        return towardGrid
                                ? of(false, Zone.GRID, Action.EXIT)
                                : of(true, Zone.SIDEBAR, Action.STAY);
                    }
                    case BACK:
                        return of(true, Zone.TOP, Action.EXIT);
                    case OK:
                        return of(false, Zone.SIDEBAR, Action.ACTIVATE);
                    default:
                        return of(false, Zone.SIDEBAR, Action.DEFAULT);
                }
            case GRID:
                switch (key) {
                    case LEFT:
                    case RIGHT:
                        return edge ? of(true, Zone.GRID, Action.STAY)
                                : of(true, Zone.GRID, Action.MOVE_WITHIN);
                    case DOWN:
                        return (edge || (flags & F_LAST_ROW) != 0)
                                ? of(true, Zone.GRID, Action.STAY)
                                : of(true, Zone.GRID, Action.MOVE_WITHIN);
                    case UP:
                        if (edge) // nothing above at all: the bar
                            return of(true, Zone.TOP, Action.EXIT);
                        if ((flags & F_FIRST_ROW) != 0)
                            return of(false, Zone.CHIPS, Action.EXIT);
                        return of(true, Zone.GRID, Action.MOVE_WITHIN);
                    case BACK:
                        return of(true, Zone.TOP, Action.EXIT);
                    case OK:
                        return of(false, Zone.GRID, Action.ACTIVATE);
                    default:
                        return of(false, Zone.GRID, Action.DEFAULT);
                }
            case PLAYER:
                // The player owns every key (seek, controls, exit).
                return of(false, Zone.PLAYER,
                        key == Key.OK ? Action.ACTIVATE : Action.DEFAULT);
            case DIALOG:
            default:
                // Platform focus search inside the dialog; BACK dismisses.
                switch (key) {
                    case UP:
                    case DOWN:
                    case LEFT:
                    case RIGHT:
                        return of(false, Zone.DIALOG, Action.MOVE_WITHIN);
                    case OK:
                        return of(false, Zone.DIALOG, Action.ACTIVATE);
                    default:
                        return of(false, Zone.DIALOG, Action.DEFAULT);
                }
        }
    }

    // ---------------------------------------------------------- index math

    /** Reading-order delta for a Left/Right press. RTL (Arabic):
     *  Left = next (+1), Right = previous (-1); LTR is the mirror.
     *  Items are stored start->end; in RTL start is the right edge. */
    public static int horizontalDelta(boolean rtl, boolean leftKey) {
        boolean forward = rtl ? leftKey : !leftKey;
        return forward ? 1 : -1;
    }

    /** Neighbour index in a one-row strip (top bar, chips, poster
     *  row). -1 = edge, consume and stay. */
    public static int rowTarget(int index, int count, boolean rtl,
                                boolean leftKey) {
        if (index < 0 || count <= 0 || index >= count) return -1;
        int target = index + horizontalDelta(rtl, leftKey);
        return target < 0 || target >= count ? -1 : target;
    }

    /**
     * Target adapter position for an arrow press inside a grid whose
     * adapter has {@code headerCount} full-span items before the
     * first card (Home grid: 1 header; Live/Browse grids: 0).
     *
     * The header offset is part of the row math: dividing the raw
     * adapter position by the span (the old shared handler) put the
     * last card of Home's first visual row in the "next" row, so a
     * forward press wrapped it to the first card of the row below —
     * a visual jump backwards — and Up from the first row targeted
     * the header position itself.
     *
     * Returns -1 when there is no card in that direction (edge:
     * caller asks transition() whether to stay or exit), and -1 for
     * a press on a header position itself (not a card: the core must
     * not hijack hero/row focus inside the header).
     */
    public static int gridTarget(int pos, int count, int span,
                                 int headerCount, Key key, boolean rtl) {
        if (span <= 0 || count <= 0 || pos < headerCount || pos >= count)
            return -1;
        int cell = pos - headerCount;
        switch (key) {
            case LEFT:
            case RIGHT: {
                int col = cell % span;
                int delta = horizontalDelta(rtl, key == Key.LEFT);
                int targetCol = col + delta;
                if (targetCol < 0 || targetCol >= span) return -1;
                int target = pos + delta;
                return target < headerCount || target >= count ? -1 : target;
            }
            case UP:
                return cell < span ? -1 : pos - span;
            case DOWN: {
                int target = pos + span;
                return target >= count ? -1 : target;
            }
            default:
                return -1;
        }
    }

    /** True when {@code pos} sits in the first visual card row
     *  (header offset included). */
    public static boolean isFirstGridRow(int pos, int span, int headerCount) {
        return span > 0 && pos >= headerCount && pos - headerCount < span;
    }

    /** True when no card row exists below {@code pos}. */
    public static boolean isLastGridRow(int pos, int count, int span) {
        return span > 0 && pos >= 0 && pos + span >= count;
    }
}
