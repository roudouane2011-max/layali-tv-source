package dev.layali.tv.phone;

/**
 * Pure-JVM phone presentation policy (owner-approved phone model,
 * 2026-12-23, v1.112). The ONE place that pins the phone layer's
 * shape so AppNav / Home / Live read it instead of re-deciding it:
 *
 *  - bottom navigation: exactly five destinations, in model order
 *    home, live, movies, series, account (حسابي fifth — Settings is
 *    NOT a bottom destination; it lives inside Account);
 *  - Home composition: compact Hero, then Continue Watching, then
 *    today's matches, then Arabic news — no channel/movie/series
 *    rows on Home;
 *  - Live: a tap on a different channel SELECTS it and switches the
 *    fixed now/next preview; a tap on the selected channel (or on
 *    the preview itself) plays it;
 *  - Account entries behind the R circle: sources, sync, settings;
 *  - device detection rule (mirrors UiAdaptive's hardware facts) and
 *    the compact-Hero share budget.
 *
 * No Android types: every rule is unit-testable on the JVM
 * (test/PhoneUiTest.java). TV presentation never reads this class
 * except through the shared detection rule, whose truth table is
 * unchanged from v1.111.
 */
public final class PhonePolicy {
    private PhonePolicy() {}

    // ------------------------------------------------ bottom navigation

    /** Bottom destinations in model order (start -> end, RTL-safe:
     *  the first item sits at the start edge). Account is fifth. */
    public static final String[] DESTINATIONS = {
            "home", "live", "movies", "series", "account"
    };

    /** Index of the account destination (the R-circle entry). */
    public static final int ACCOUNT_INDEX = 4;

    public static boolean isDestination(String tab) {
        if (tab == null) return false;
        for (String d : DESTINATIONS) if (d.equals(tab)) return true;
        return false;
    }

    // ------------------------------------------------ Home composition

    /** Home sections in model order, top -> bottom. */
    public static final String[] HOME_SECTIONS = {
            "hero", "continue", "matches", "news"
    };

    /** Compact phone Hero share of screen height (portrait budget:
     *  the Continue Watching title and poster tops must peek below
     *  the fold, so the Hero may not take the whole screen). */
    public static final float HERO_SHARE_PORTRAIT = 0.52f;
    public static final float HERO_SHARE_PORTRAIT_MIN = 0.46f;
    public static final float HERO_SHARE_PORTRAIT_MAX = 0.58f;
    /** Landscape phones are height-starved; the Hero keeps more. */
    public static final float HERO_SHARE_LANDSCAPE = 0.72f;

    public static float heroShare(boolean portrait) {
        return portrait ? HERO_SHARE_PORTRAIT : HERO_SHARE_LANDSCAPE;
    }

    /** Bottom-bar geometry budget (dp): icon 24 + gap 2 + one 11sp
     *  Almarai line (line height 1.116em = 12.3dp, font padding
     *  included ~16dp) + item padding 10 must fit the bar's inner
     *  height, or the label's descenders clip (measured gate). */
    public static final int BOTTOM_BAR_HEIGHT_DP = 70;
    public static final int BOTTOM_BAR_ICON_DP = 24;
    public static final int BOTTOM_BAR_LABEL_SP = 11;
    /** Almarai hhea line height / unitsPerEm, measured from the
     *  bundled font (ascent 905, descent -211, lineGap 0, upm 1000). */
    public static final float ALMARAI_LINE_HEIGHT = 1.116f;

    /** Vertical space the bottom-bar item content needs, in dp. */
    public static float bottomItemContentDp() {
        float label = BOTTOM_BAR_LABEL_SP * ALMARAI_LINE_HEIGHT + 4f;
        return 6f + BOTTOM_BAR_ICON_DP + 2f + label + 4f;
    }

    /** Inner height available to a bottom-bar item, in dp. */
    public static int bottomItemInnerDp() {
        return BOTTOM_BAR_HEIGHT_DP - 12; // bar vertical padding 6+6
    }

    // ------------------------------------------------ Live tap rule

    public enum LiveTap { SELECT, PLAY }

    /**
     * Phone Live tap: tapping a channel that is not the previewed
     * one switches the fixed preview to it (SELECT); tapping the
     * already-previewed channel plays it (PLAY). TV never calls
     * this: focus previews, OK plays, exactly as before.
     */
    public static LiveTap liveTap(String previewedKey, String tappedKey) {
        if (tappedKey != null && tappedKey.equals(previewedKey))
            return LiveTap.PLAY;
        return LiveTap.SELECT;
    }

    // ------------------------------------------------ Account entries

    /** Entries reachable from the phone Account page (behind R):
     *  sources, sync and settings must all be one tap away. */
    public static final String[] ACCOUNT_ENTRIES = {
            "sources", "sync", "settings"
    };

    // ------------------------------------------------ device detection

    /**
     * Hardware TV rule, truth table identical to v1.111
     * UiAdaptive.isTvByHardware: television UI mode OR Leanback OR
     * (no touchscreen AND landscape AND large). A touch phone can
     * never be classified TV by size alone.
     */
    public static boolean isTvHardware(boolean televisionUiMode,
                                       boolean leanback,
                                       boolean hasTouchscreen,
                                       boolean landscape,
                                       int smallestWidthDp,
                                       int screenWidthDp) {
        if (televisionUiMode) return true;
        if (leanback) return true;
        boolean large = smallestWidthDp >= 600 && screenWidthDp >= 960;
        return !hasTouchscreen && landscape && large;
    }

    /** Manual override wins over hardware (0 auto, 1 phone, 2 TV). */
    public static boolean isTv(int displayMode, boolean hardwareTv) {
        if (displayMode == 2) return true;
        if (displayMode == 1) return false;
        return hardwareTv;
    }
}
