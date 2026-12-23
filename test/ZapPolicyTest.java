package dev.layali.tv;

/**
 * ZapPolicy: direct channel number entry (digits, pause commit, range check)
 * and horizontal swipe direction for live channel switching.
 */
public final class ZapPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        ok("1".equals(ZapPolicy.append(null, 1)), "append on null buffer");
        ok("1".equals(ZapPolicy.append("", 1)), "first digit");
        ok("12".equals(ZapPolicy.append("1", 2)), "second digit");
        ok("12".equals(ZapPolicy.append("12", 10)), "ignores value above 9");
        ok("12".equals(ZapPolicy.append("12", -1)), "ignores negative digit");
        ok("1234".equals(ZapPolicy.append("1234", 5)), "caps at four digits");
        ok("0".equals(ZapPolicy.append("", 0)), "zero digit kept in buffer");

        ok(ZapPolicy.indexFor("1", 5) == 0, "channel 1 = index 0");
        ok(ZapPolicy.indexFor("5", 5) == 4, "channel 5 = index 4");
        ok(ZapPolicy.indexFor("05", 5) == 4, "leading zero is not a channel 05 trap");
        ok(ZapPolicy.indexFor("6", 5) == -1, "above list size = no jump");
        ok(ZapPolicy.indexFor("0", 5) == -1, "channel 0 does not exist");
        ok(ZapPolicy.indexFor("", 5) == -1, "empty buffer = no jump");
        ok(ZapPolicy.indexFor("1", 0) == -1, "empty list = no jump");
        ok(ZapPolicy.indexFor("1a", 5) == -1, "non digit = no jump");
        ok(ZapPolicy.indexFor("9999", 10000) == 9998, "4 digit channel number");

        ok(!ZapPolicy.shouldCommit("", 0, 5000), "empty buffer never commits");
        ok(!ZapPolicy.shouldCommit("1", 1000, 1500), "pause not passed yet");
        ok(ZapPolicy.shouldCommit("1", 1000, 1000 + ZapPolicy.COMMIT_DELAY_MS), "pause passed commits");
        ok(ZapPolicy.shouldCommit("1234", 1000, 1001), "full buffer commits at once");

        ok(ZapPolicy.number(0) == 1 && ZapPolicy.number(41) == 42, "display number is 1-based");

        ok(ZapPolicy.swipe(-200, 10, 72) == 1, "swipe left = next");
        ok(ZapPolicy.swipe(200, 10, 72) == -1, "swipe right = previous");
        ok(ZapPolicy.swipe(-40, 0, 72) == 0, "short move is not a swipe");
        ok(ZapPolicy.swipe(-200, 150, 72) == 0, "mostly vertical move is not a channel swipe");
        ok(ZapPolicy.swipe(0, 0, 0) == 0, "no motion = no swipe");

        System.out.println("ZapPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
