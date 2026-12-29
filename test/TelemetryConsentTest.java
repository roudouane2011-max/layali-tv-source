package dev.layali.tv;

/**
 * TelemetryConsentPolicy: an unanswered question is never consent, and
 * navigating to a page never answers it.
 *
 * Regression pin for the audit finding of 2026-12-28: DiagActivity wrote
 * telemetry=1 whenever the key was absent, so simply opening the
 * diagnostics page opted the user in — while docs/PRIVACY.md promised
 * "nothing is sent before explicit consent". Three other sites also read
 * the setting with a default of 1, so every diagnostics surface displayed
 * the stolen consent as ON.
 */
public final class TelemetryConsentTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        int U = TelemetryConsentPolicy.UNANSWERED;
        int NO = TelemetryConsentPolicy.DECLINED;
        int YES = TelemetryConsentPolicy.ALLOWED;

        // ---- an absent key is UNANSWERED, never ALLOWED ----
        ok(TelemetryConsentPolicy.resolve(false, 0) == U, "absent key = unanswered");
        ok(TelemetryConsentPolicy.resolve(false, 1) == U,
                "absent key ignores whatever default was passed");
        ok(TelemetryConsentPolicy.resolve(true, 1) == YES, "stored 1 = allowed");
        ok(TelemetryConsentPolicy.resolve(true, 0) == NO, "stored 0 = declined");
        ok(TelemetryConsentPolicy.resolve(true, 7) == NO, "any other value = declined");

        // ---- sending requires an explicit yes ----
        ok(!TelemetryConsentPolicy.sends(false, 1),
                "never asked = never sends (the audit bug)");
        ok(!TelemetryConsentPolicy.sends(true, 0), "declined = never sends");
        ok(TelemetryConsentPolicy.sends(true, 1), "allowed = sends");

        // ---- display must not imply consent ----
        ok(TelemetryConsentPolicy.displayValue(false, 1) == NO,
                "unanswered displays OFF, not ON");
        ok(TelemetryConsentPolicy.displayValue(false, 0) == NO, "absent displays OFF");
        ok(TelemetryConsentPolicy.displayValue(true, 1) == YES, "allowed displays ON");
        ok(TelemetryConsentPolicy.displayValue(true, 0) == NO, "declined displays OFF");

        // ---- navigation is not consent ----
        ok(TelemetryConsentPolicy.afterOpeningPage(U) == U,
                "opening the page leaves an unanswered question unanswered");
        ok(TelemetryConsentPolicy.afterOpeningPage(NO) == NO,
                "opening the page cannot flip a refusal into consent");
        ok(TelemetryConsentPolicy.afterOpeningPage(YES) == YES,
                "opening the page cannot revoke an answer either");
        // The old behaviour, written out so the difference is explicit.
        ok(TelemetryConsentPolicy.afterOpeningPage(U) != YES,
                "regression guard: page open must never yield ALLOWED");

        // ---- the toggle is the only way in ----
        ok(TelemetryConsentPolicy.toggled(U) == YES,
                "first press from unanswered turns sending on (explicit act)");
        ok(TelemetryConsentPolicy.toggled(NO) == YES, "press from declined turns on");
        ok(TelemetryConsentPolicy.toggled(YES) == NO, "press from allowed turns off");
        ok(TelemetryConsentPolicy.toggled(TelemetryConsentPolicy.toggled(U)) == NO,
                "two presses round-trip to off, never to a silent yes");

        // ---- ask once, and only while unanswered ----
        ok(TelemetryConsentPolicy.shouldAsk(false, U), "ask the first time");
        ok(!TelemetryConsentPolicy.shouldAsk(true, U), "asked already = ask never again");
        ok(!TelemetryConsentPolicy.shouldAsk(false, YES), "already allowed = no dialog");
        ok(!TelemetryConsentPolicy.shouldAsk(false, NO), "already declined = no dialog");

        // ---- the three sites that disagreed must now agree ----
        // Absent key: enabled() (was default 0), the row label (was default
        // 1) and the report line (was default 1) all resolve to OFF.
        boolean absent = false;
        int storedZeroDefault = 0, storedOneDefault = 1;
        ok(TelemetryConsentPolicy.sends(absent, storedZeroDefault)
                == TelemetryConsentPolicy.sends(absent, storedOneDefault),
                "enabled() and the display agree for an absent key");
        ok(TelemetryConsentPolicy.displayValue(absent, storedZeroDefault)
                == TelemetryConsentPolicy.displayValue(absent, storedOneDefault),
                "no site can display ON for an absent key");

        System.out.println("TelemetryConsentTest: " + checks + " checks, "
                + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
