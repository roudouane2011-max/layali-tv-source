package dev.layali.tv;

/** Smart recovery ladder: downgrade, reconnect, failover, stop; device side ignored. */
public final class RecoveryPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        RecoveryPolicy r = new RecoveryPolicy();
        ok(r.incidents() == 0, "starts clean");
        ok(r.onIncident(false) == RecoveryPolicy.Action.DOWNGRADE, "1st = downgrade quality");
        ok(r.onIncident(false) == RecoveryPolicy.Action.RECONNECT, "2nd = reconnect");
        ok(r.onIncident(false) == RecoveryPolicy.Action.FAILOVER, "3rd = failover source");
        ok(r.onIncident(false) == RecoveryPolicy.Action.STOP, "4th = stop with error");
        ok(r.onIncident(false) == RecoveryPolicy.Action.STOP, "stays stopped");
        ok(r.incidents() == 5, "incident count tracks");

        r.reset();
        ok(r.incidents() == 0, "reset clears incidents");
        ok(r.onIncident(true) == RecoveryPolicy.Action.NONE, "device side ignored");
        ok(r.incidents() == 0, "device side does not count");
        ok(r.onIncident(false) == RecoveryPolicy.Action.DOWNGRADE, "ladder starts again after reset");

        RecoveryPolicy other = new RecoveryPolicy();
        ok(other.onIncident(true) == RecoveryPolicy.Action.NONE, "device side never fails over");
        ok(RecoveryPolicy.MAX_STEPS == 4, "four steps");

        System.out.println("RecoveryPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
