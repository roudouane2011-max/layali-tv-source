package dev.layali.tv;

/**
 * Pure TV rail focus policy (owner defect 2026-12-15: focus on the left rail
 * sometimes jumped into page content while moving Up/Down).
 * Standard TV pattern: Up/Down moves within the rail only; OK or Right
 * enters content; Left from content's first column returns to the rail;
 * Back from content returns to the rail before exiting.
 */
public final class RailFocusPolicy {
    public enum Zone { RAIL, CONTENT }
    public enum Key { UP, DOWN, LEFT, RIGHT, OK, BACK, OTHER }
    public enum Action {
        RAIL_PREV, RAIL_NEXT, ENTER_CONTENT, SWITCH_SECTION,
        RETURN_TO_RAIL, STAY, DEFAULT
    }

    private RailFocusPolicy() {}

    /**
     * @param hasLeftNeighbor content has another focusable to the left
     * @param railItemIsActiveSection rail focus is on the current section
     */
    public static Action transition(Zone zone, Key key, boolean hasLeftNeighbor,
                                    boolean railItemIsActiveSection) {
        if (zone == Zone.RAIL) {
            switch (key) {
                case UP: return Action.RAIL_PREV;
                case DOWN: return Action.RAIL_NEXT;
                case RIGHT: return Action.ENTER_CONTENT;
                case OK: return railItemIsActiveSection
                        ? Action.ENTER_CONTENT : Action.SWITCH_SECTION;
                case LEFT: return Action.STAY;
                default: return Action.DEFAULT;
            }
        }
        switch (key) {
            case LEFT: return hasLeftNeighbor ? Action.DEFAULT : Action.RETURN_TO_RAIL;
            case BACK: return Action.RETURN_TO_RAIL;
            default: return Action.DEFAULT;
        }
    }
}
