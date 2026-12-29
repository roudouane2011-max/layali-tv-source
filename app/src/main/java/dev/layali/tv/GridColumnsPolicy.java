package dev.layali.tv;

/**
 * Grid column count: the app's ONE geometry rule (pure, JVM-testable).
 *
 * Extracted out of {@code UiAdaptive} on 2026-12-28 by the live UI repair
 * (docs/LIVE-UI-REPORT-AR.md P0-1). {@code UiAdaptive} imports Android
 * ({@code Context}, {@code PackageManager}, …) so it can never be compiled by
 * the pure gate — which is exactly why the live grid was able to carry its own
 * hardcoded {@code GridLayoutManager(this, 6)} for months while every other
 * page called the shared helper: the shared helper could not be tested, so
 * nothing stopped a page from not using it.
 *
 * <p>The rule itself is unchanged, and so is every page's column count;
 * {@code UiAdaptive.columnsForWidth} now delegates here.
 *
 * <p>Callers pass the width they actually have: Home/Browse/Guide pass the
 * viewport (they own no rail), the live grid subtracts its category sidebar
 * first ({@code LiveGridPolicy.liveColumns}).
 */
public final class GridColumnsPolicy {

    /** Owner decision 2026-12-15, then 2026-12-17 (posters ~25% smaller):
     *  a TV grid never drops below 6 columns and never exceeds 10. */
    public static final int TV_MIN = 6;
    public static final int TV_MAX = 10;
    /** Phone bounds: 2 columns is the useful minimum, 6 the maximum. */
    public static final int PHONE_MIN = 2;
    public static final int PHONE_MAX = 6;
    /** Phone column width target (dp). */
    public static final int PHONE_COL_DP = 110;
    /** Rail/reserved width removed before counting TV columns. */
    public static final int TV_RESERVE_DP = 190;
    /** TV column width target (dp). */
    public static final int TV_COL_DP = 96;

    private GridColumnsPolicy() {}

    /** Pure column rule, kept byte-for-byte from UiAdaptive.columnsForWidth. */
    public static int columnsForWidth(int widthDp, boolean tv) {
        if (widthDp <= 0) return tv ? TV_MIN : PHONE_MIN;
        if (!tv) return Math.max(PHONE_MIN, Math.min(PHONE_MAX, widthDp / PHONE_COL_DP));
        return Math.max(TV_MIN, Math.min(TV_MAX, (widthDp - TV_RESERVE_DP) / TV_COL_DP));
    }
}
