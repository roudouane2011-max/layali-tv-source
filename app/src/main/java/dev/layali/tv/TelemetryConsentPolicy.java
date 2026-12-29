package dev.layali.tv;

/**
 * Telemetry consent state machine (pure, JVM-testable, no Android).
 *
 * Why: the app promised "nothing is sent before explicit consent"
 * (docs/PRIVACY.md) while four call sites disagreed about what an
 * unanswered question means:
 *
 *   Telemetry.enabled()          default 0        (correct)
 *   SettingsActivity (init)      initialises to 0 (correct)
 *   DiagActivity (onCreate)      WROTE 1 when the key was absent  (bug)
 *   DiagActivity (row render)    read with default 1              (bug)
 *   DiagReport (report line)     printed default 1                (bug)
 *
 * So simply opening the diagnostics page granted consent on the user's
 * behalf, and every diagnostics surface then displayed it as ON. Opening
 * a page is not a legal basis for sending data, and an unset answer is
 * not an affirmative one.
 *
 * (Locations are named by method, not by line number: the line numbers in
 * the old audit note had already drifted by the time this class landed.)
 *
 * Rules, pinned by test/TelemetryConsentTest.java:
 *  - an answer that was never written is UNANSWERED, never ALLOWED;
 *  - navigating to a page never changes the stored answer;
 *  - anything displayed or toggled treats UNANSWERED as OFF;
 *  - the question is asked once, and only while unanswered.
 */
public final class TelemetryConsentPolicy {

    public static final int UNANSWERED = -1;
    public static final int DECLINED = 0;
    public static final int ALLOWED = 1;

    private TelemetryConsentPolicy() {}

    /** Resolve what the user actually said. A key that was never written
     *  is UNANSWERED regardless of the value SharedPreferences would
     *  hand back for it. */
    public static int resolve(boolean hasSetting, int stored) {
        if (!hasSetting) return UNANSWERED;
        return stored == ALLOWED ? ALLOWED : DECLINED;
    }

    /** Value to read/display: "never asked" must look like OFF, so no
     *  screen can imply a consent that was never given. */
    public static int displayValue(boolean hasSetting, int stored) {
        return resolve(hasSetting, stored) == ALLOWED ? ALLOWED : DECLINED;
    }

    /** True when reports may be sent. Only an explicit ALLOWED counts. */
    public static boolean sends(boolean hasSetting, int stored) {
        return resolve(hasSetting, stored) == ALLOWED;
    }

    /** Opening the diagnostics page leaves the answer untouched —
     *  navigation is never consent. Kept as a function so the rule is
     *  testable and cannot regress into a silent write. */
    public static int afterOpeningPage(int answer) {
        if (answer == ALLOWED) return ALLOWED;
        if (answer == DECLINED) return DECLINED;
        return UNANSWERED;
    }

    /** Next value when the user presses the toggle. Anything that is not
     *  currently ALLOWED starts from OFF, so the first press is the only
     *  way to turn sending on. */
    public static int toggled(int answer) {
        return answer == ALLOWED ? DECLINED : ALLOWED;
    }

    /** Ask the consent question once: show it only while nobody has
     *  answered and it has not been shown before. */
    public static boolean shouldAsk(boolean noticeSeen, int answer) {
        return !noticeSeen && answer == UNANSWERED;
    }
}
