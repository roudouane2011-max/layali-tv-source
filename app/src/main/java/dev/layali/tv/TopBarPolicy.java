package dev.layali.tv;

/**
 * Pure TV top-bar policy (owner-approved model nmwdhj-lshryt-l-lwy-layali,
 * 2026-12-16): the side rail is deleted; a floating transparent top bar
 * carries every destination as text, search and the R account icon.
 * Settings has NO top-bar entry — it lives inside the R/account page.
 * Geometry budgets are fractions of screen height so the layout gate can
 * fail the build numerically on any TV size.
 */
public final class TopBarPolicy {
    /** Every TV destination, in reading order. No settings, no "More". */
    public static final String[] DESTINATIONS =
            {"home", "live", "movies", "series", "fav", "guide"};

    /** Top bar height budget: at most 8% of screen height. */
    public static final float TOPBAR_MAX_SHARE = 0.08f;
    /** Home cinematic Hero: owner order 2026-12-16 — ENTIRE screen 100%,
     *  content rows live below the fold and appear on scroll. */
    public static final float HOME_HERO_MIN = 0.99f;
    public static final float HOME_HERO_MAX = 1.0f;
    public static final float HOME_HERO_SHARE = 1.0f;
    /** Movies/Series Hero: owner order 2026-12-17 — ENTIRE screen 100%
     *  like Home (was a 34–40% mini band; he inspected and rejected it).
     *  Fixed full-screen layer, chips/grid below the fold on scroll. */
    public static final float MINI_HERO_MIN = 0.99f;
    public static final float MINI_HERO_MAX = 1.0f;
    public static final float MINI_HERO_SHARE = 1.0f;

    /** Top bar height in dp on TV (40dp of a 540dp-tall 1080p TV = 7.4%). */
    public static final int TOPBAR_HEIGHT_DP = 40;
    /** Section label size (sp) and Cairo line-height factor for fit checks. */
    public static final int LABEL_SP = 15;
    public static final float CAIRO_LINE_FACTOR = 1.92f;

    private TopBarPolicy() {}

    public static boolean isDestination(String tab) {
        if (tab == null) return false;
        for (String d : DESTINATIONS) if (d.equals(tab)) return true;
        return false;
    }

    /** Settings must never appear as a top-bar destination. */
    public static boolean settingsInTopBar() {
        return isDestination("settings");
    }

    public static float share(int partPx, int screenPx) {
        return screenPx <= 0 ? 0f : partPx / (float) screenPx;
    }

    public static boolean topBarFits(int barPx, int screenPx) {
        return barPx > 0 && share(barPx, screenPx) <= TOPBAR_MAX_SHARE;
    }

    public static boolean homeHeroFits(int heroPx, int screenPx) {
        float s = share(heroPx, screenPx);
        return heroPx > 0 && s >= HOME_HERO_MIN && s <= HOME_HERO_MAX;
    }

    public static boolean miniHeroFits(int heroPx, int screenPx) {
        float s = share(heroPx, screenPx);
        return heroPx > 0 && s >= MINI_HERO_MIN && s <= MINI_HERO_MAX;
    }

    /** Vertical text fit: rendered Cairo text height must fit the box. */
    public static boolean textFitsBox(int fontSp, int boxDp) {
        return fontSp * CAIRO_LINE_FACTOR <= boxDp;
    }

    /**
     * Focus movement inside the top bar. Items are stored in reading
     * order (start→end). In RTL start is the right edge, so the visual
     * Right key moves to the previous reading item and Left to the next;
     * LTR is the mirror. Returns the target index, or -1 to stay.
     */
    public static int neighborIndex(int index, int count, boolean visualRight, boolean rtl) {
        if (count <= 0 || index < 0 || index >= count) return -1;
        int delta = visualRight ? (rtl ? -1 : 1) : (rtl ? 1 : -1);
        int to = index + delta;
        return (to < 0 || to >= count) ? -1 : to;
    }

    public enum Zone { TOPBAR, CONTENT }
    public enum Key { UP, DOWN, LEFT, RIGHT, OK, BACK, OTHER }
    public enum Action {
        MOVE_IN_BAR, ENTER_CONTENT, SWITCH_SECTION,
        RETURN_TO_TOPBAR, STAY, DEFAULT
    }

    /**
     * Top-bar focus transitions:
     *  - Left/Right inside the bar moves between items, never switches
     *    section on focus pass (switching is OK only).
     *  - Down from the bar enters content; OK on the current section
     *    enters content, OK elsewhere switches section.
     *  - Back from content root jumps focus to the top bar; Back in the
     *    bar is the platform default (leave the section).
     *  - Up from content with no content neighbour above returns to the
     *    bar; otherwise the platform moves within content.
     */
    public static Action transition(Zone zone, Key key,
                                    boolean barItemIsCurrentSection,
                                    boolean hasContentNeighborAbove) {
        if (zone == Zone.TOPBAR) {
            switch (key) {
                case LEFT:
                case RIGHT: return Action.MOVE_IN_BAR;
                case DOWN: return Action.ENTER_CONTENT;
                case OK: return barItemIsCurrentSection
                        ? Action.ENTER_CONTENT : Action.SWITCH_SECTION;
                case UP: return Action.STAY;
                default: return Action.DEFAULT;
            }
        }
        switch (key) {
            case BACK: return Action.RETURN_TO_TOPBAR;
            case UP: return hasContentNeighborAbove
                    ? Action.DEFAULT : Action.RETURN_TO_TOPBAR;
            default: return Action.DEFAULT;
        }
    }
}
