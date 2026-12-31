package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed Home row ladder (owner 2026-12-31, v1.145): Down from the Hero
 * always lands on the first present row in the order Upcoming matches
 * -> Trending -> Continue Watching, then steps in that same order; Up
 * walks back and leaves to the Hero from the first row. Presence is
 * content-based (a row with cards), never visibility/tag timing, so
 * builders finishing in any order cannot change the ladder.
 */
public final class HomeRowPolicy {
    private HomeRowPolicy() {}

    public static final int ROW_CONTINUE = 0;
    public static final int ROW_MATCHES = 1;
    public static final int ROW_TREND = 2;

    /** Present row ids in fixed ladder order. */
    public static List<Integer> ladder(boolean hasContinue,
                                       boolean hasMatches,
                                       boolean hasTrend) {
        List<Integer> out = new ArrayList<>(3);
        if (hasMatches) out.add(ROW_MATCHES);
        if (hasTrend) out.add(ROW_TREND);
        if (hasContinue) out.add(ROW_CONTINUE);
        return out;
    }

    /** Index in ladder for a Down (+1) / Up (-1) press; -1 = leave
     *  the ladder (Up from first row -> Hero, Down at last -> stay). */
    public static int step(int ladderIndex, int ladderSize, int dir) {
        if (ladderSize <= 0 || ladderIndex < 0) return -1;
        int next = ladderIndex + (dir > 0 ? 1 : -1);
        return next < 0 || next >= ladderSize ? -1 : next;
    }
}
