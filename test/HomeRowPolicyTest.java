package dev.layali.tv;

import java.util.Arrays;
import java.util.List;

/** Home Down ladder (owner 2026-12-31, v1.145): repeated presses
 *  must walk Hero -> Matches -> Trending -> Continue deterministically,
 *  whatever rows are present, and never freeze or skip. */
public final class HomeRowPolicyTest {
    private static int checks, fails;
    private static void ok(boolean c, String what) {
        checks++;
        if (!c) { fails++; System.out.println("FAIL " + what); }
    }

    /** Simulate: start at Hero (-1), press Down n times. */
    private static int walkDown(List<Integer> ladder, int presses) {
        int idx = -1;
        for (int i = 0; i < presses; i++) {
            if (idx < 0) idx = ladder.isEmpty() ? -1 : 0;
            else {
                int next = HomeRowPolicy.step(idx, ladder.size(), 1);
                if (next >= 0) idx = next; // last row: stay, never freeze/jump
            }
        }
        return idx < 0 ? -1 : ladder.get(idx);
    }

    public static void main(String[] a) {
        List<Integer> all = HomeRowPolicy.ladder(true, true, true);
        ok(all.equals(Arrays.asList(1, 2, 0)), "ladder order matches,trend,CW");
        // Recorded press sequence, all rows present.
        ok(walkDown(all, 1) == 1, "down1 matches");
        ok(walkDown(all, 2) == 2, "down2 trend");
        ok(walkDown(all, 3) == 0, "down3 continue");
        ok(walkDown(all, 4) == 0, "down4 stays continue");
        ok(walkDown(all, 9) == 0, "down9 stays continue no freeze");
        // CW absent (owner: sometimes no continue) -> matches first.
        List<Integer> noCw = HomeRowPolicy.ladder(false, true, true);
        ok(walkDown(noCw, 1) == 1, "noCW down1 matches");
        ok(walkDown(noCw, 2) == 2, "noCW down2 trend");
        ok(walkDown(noCw, 5) == 2, "noCW down5 stays");
        // Only trend / only matches / none.
        ok(walkDown(HomeRowPolicy.ladder(false, false, true), 3) == 2, "trend only");
        ok(walkDown(HomeRowPolicy.ladder(false, true, false), 3) == 1, "matches only");
        ok(walkDown(HomeRowPolicy.ladder(false, false, false), 3) == -1, "none stays hero");
        // Up walks back and leaves to Hero from first row.
        ok(HomeRowPolicy.step(2, 3, -1) == 1, "up continue->trend");
        ok(HomeRowPolicy.step(1, 3, -1) == 0, "up trend->matches");
        ok(HomeRowPolicy.step(0, 3, -1) == -1, "up matches->hero");
        System.out.println("HomeRowPolicyTest: " + checks + " checks, "
                + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
