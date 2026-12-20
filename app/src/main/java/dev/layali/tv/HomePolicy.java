package dev.layali.tv;

/**
 * Pure Home rules (v1.59): focus ladder, continue-watching honesty,
 * source-status ring state. JVM-tested; the Activity/AppNav only
 * execute what this policy decides.
 */
public final class HomePolicy {
    private HomePolicy() {}

    // ------------------------------------------------------------ focus ladder
    public enum Zone { TOPBAR, HERO, FIRST_ROW, DEEP }
    public enum Key { UP, DOWN, BACK, OTHER }
    public enum Action {
        TO_HERO, TO_TOPBAR, TO_FIRST_ROW, SCROLL_TOP_HERO, STAY, DEFAULT
    }

    /**
     * Owner ladder: Up from the first row lands on the Hero buttons
     * FIRST, Up again reaches the top bar. Down from the top bar
     * enters the Hero, Down from the Hero enters the first row.
     * Back from deep content scrolls to the top/Hero first; Back at
     * the content root (Hero or first row) goes to the top bar.
     */
    public static Action ladder(Zone zone, Key key) {
        switch (key) {
            case UP:
                if (zone == Zone.FIRST_ROW) return Action.TO_HERO;
                if (zone == Zone.HERO) return Action.TO_TOPBAR;
                if (zone == Zone.TOPBAR) return Action.STAY;
                return Action.DEFAULT;
            case DOWN:
                if (zone == Zone.TOPBAR) return Action.TO_HERO;
                if (zone == Zone.HERO) return Action.TO_FIRST_ROW;
                return Action.DEFAULT;
            case BACK:
                if (zone == Zone.DEEP) return Action.SCROLL_TOP_HERO;
                if (zone == Zone.FIRST_ROW || zone == Zone.HERO)
                    return Action.TO_TOPBAR;
                return Action.DEFAULT;
            default:
                return Action.DEFAULT;
        }
    }

    // ------------------------------------------------------------ continue watching
    public static final long CONTINUE_MIN_DURATION_MS = 20L * 60_000L;

    /**
     * Continue-watching honesty: live channels never belong here (a
     * live "remaining time" is fake), and neither do sub-20-minute
     * clips. Position must be a real resume point.
     */
    public static boolean continueEligible(int kind, boolean looksLive,
                                           long durationMs, long positionMs) {
        if (kind == Channel.KIND_LIVE || looksLive) return false;
        if (durationMs < CONTINUE_MIN_DURATION_MS) return false;
        if (positionMs <= 1000) return false;
        return positionMs < durationMs - 15_000L;
    }

    // ------------------------------------------------------------ source ring
    public static final int RING_GREY = 0;   // no enabled source
    public static final int RING_GREEN = 1;  // ALL enabled proven connected (state 1)
    public static final int RING_AMBER = 2;  // some enabled unchecked/degraded (transient)
    public static final int RING_RED = 3;    // some enabled bad/expired (state 2/3)

    /**
     * Ring state from enabled sources' states only (-1 = unchecked /
     * no status yet). Green requires EVERY enabled source at state 1;
     * one good + one unchecked is amber, never false green.
     */
    public static int sourceRingState(int[] enabledStates) {
        // Owner decision 2026-12-17: amber when SOME sources are down
        // but others work; red only when NO enabled source is usable.
        if (enabledStates == null || enabledStates.length == 0) return RING_GREY;
        boolean allGood = true, anyUsable = false;
        for (int st : enabledStates) {
            if (st == 1 || st == 4 || st == -1) anyUsable = true; // connected / degraded-kept
            if (st != 1) allGood = false;
        }
        if (allGood) return RING_GREEN;
        return anyUsable ? RING_AMBER : RING_RED;
    }
}
