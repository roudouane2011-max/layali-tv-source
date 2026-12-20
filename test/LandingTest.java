package dev.layali.tv;

/** Focus landing state machine (v1.93, audit F1/F2/F3 core). */
public final class LandingTest {
    private static int checks, fails;
    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }
    public static void main(String[] args) {
        FocusLanding fl = new FocusLanding();
        // Fresh machine: nothing pending, no retry accepted.
        eq(fl.isPending(), false, "fresh not pending");
        eq(fl.pendingPos(), -1, "fresh pending pos -1");
        eq(fl.accepts(0, 0), false, "fresh rejects retry");

        // begin stores target and returns a fresh generation.
        int g1 = fl.begin(4);
        eq(g1, 1, "first begin gen 1");
        eq(fl.isPending(), true, "pending after begin");
        eq(fl.pendingPos(), 4, "pending pos 4");
        eq(fl.generation(), 1, "generation 1");
        eq(fl.accepts(g1, 4), true, "current landing accepted");
        eq(fl.accepts(g1, 5), false, "other target rejected");
        eq(fl.accepts(0, 4), false, "old generation rejected");
        eq(fl.accepts(g1 + 1, 4), false, "future generation rejected");

        // landed() clears only the same target.
        fl.landed(5);
        eq(fl.isPending(), true, "landed other keeps pending");
        eq(fl.pendingPos(), 4, "landed other keeps pos");
        fl.landed(4);
        eq(fl.isPending(), false, "landed same clears pending");
        eq(fl.accepts(g1, 4), false, "retry after landing rejected");

        // A newer landing supersedes the older one.
        int g2 = fl.begin(7);
        eq(g2, 2, "second begin gen 2");
        eq(fl.pendingPos(), 7, "second target pending");
        eq(fl.accepts(g1, 7), false, "old gen cannot drive new target");
        eq(fl.accepts(g2, 7), true, "new gen accepted");

        // cancel() clears and invalidates all queued retries.
        fl.cancel();
        eq(fl.isPending(), false, "cancel clears pending");
        eq(fl.generation(), 3, "cancel bumps generation");
        eq(fl.accepts(g2, 7), false, "retry after cancel rejected");
        fl.landed(7);
        eq(fl.isPending(), false, "late landed after cancel harmless");

        // Position 0 is a valid target (first row card).
        int g3 = fl.begin(0);
        eq(fl.isPending(), true, "target 0 pending");
        eq(fl.pendingPos(), 0, "target 0 pos");
        eq(fl.accepts(g3, 0), true, "target 0 accepted");

        // Retry timing and budget.
        eq(FocusLanding.delayMs(0), 50, "delay attempt 0");
        eq(FocusLanding.delayMs(3), 50, "delay attempt 3");
        eq(FocusLanding.delayMs(4), 150, "delay attempt 4");
        eq(FocusLanding.delayMs(FocusLanding.MAX_ATTEMPTS), 150,
           "delay last attempt");
        eq(FocusLanding.nextAttempt(0), 1, "next attempt 0");
        eq(FocusLanding.nextAttempt(FocusLanding.MAX_ATTEMPTS - 1),
           FocusLanding.MAX_ATTEMPTS, "next attempt max-1");
        eq(FocusLanding.nextAttempt(FocusLanding.MAX_ATTEMPTS), -1,
           "budget spent after max");

        // Simulated loop: first try + MAX_ATTEMPTS retries, then clear.
        int g4 = fl.begin(9);
        int attempt = 0, tries = 0;
        while (fl.accepts(g4, 9)) {
            tries++;
            int next = FocusLanding.nextAttempt(attempt);
            if (next < 0) { fl.landed(9); break; }
            attempt = next;
        }
        eq(tries, FocusLanding.MAX_ATTEMPTS + 1, "total tries");
        eq(fl.isPending(), false, "pending cleared after budget");

        System.out.println("LandingTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
