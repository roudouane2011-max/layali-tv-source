package dev.layali.tv;

/** Pure settings structure (owner redesign 2026-12-15): five floating
 *  categories, no Account/Profiles rows (behind the top R), one merged
 *  Diagnostics entry. Kept Android-free so JVM tests pin the grouping. */
public final class SettingsPolicy {
    public static final int CAT_PLAYBACK = 0;
    public static final int CAT_AUDIO_SUBS = 1;
    public static final int CAT_CONTENT = 2;
    public static final int CAT_SOURCES = 3;
    public static final int CAT_SYSTEM = 4;
    public static final int CATEGORY_COUNT = 5;

    /** Row keys per category, in display order. "nav:"/"act:" rows open or run. */
    public static final String[][] ROWS = {
        {"abr", "buffer", "screenmode"},
        {"audiolang", "nav:subsources", "sublang", "subfont", "subsize"},
        {"epgauto", "hidebad", "hideadult"},
        {"nav:sources", "nav:health"},
        {"displaymode", "applang", "nav:diag", "act:update", "act:about", "act:cache"},
    };

    // ---- engines for the six formerly stored-only settings (v1.44) ----
    /** Catalogue auto-refresh: 0=6h, 1=12h, 2=daily, 3=manual only (-1). */
    public static long refreshWindowMs(int idx) {
        switch (cycle(idx, 0, 4)) {
            case 1: return 12L * 3600 * 1000;
            case 2: return 24L * 3600 * 1000;
            case 3: return -1L;
            default: return 6L * 3600 * 1000;
        }
    }
    /** Default sleep timer minutes for the setting index (0 = off). */
    public static int sleepDefaultMin(int idx) {
        return SleepPolicy.OPTIONS_MIN[cycle(idx, 0, SleepPolicy.OPTIONS_MIN.length)];
    }
    /** Stream-health behaviour: 0 auto retry/failover, 1 alert only, 2 stop. */
    public static final int HEALTH_RETRY = 0, HEALTH_ALERT = 1, HEALTH_STOP = 2;
    public static int healthBehaviour(int idx) { return cycle(idx, 0, 3); }
    /** Resume mode: 0 where I stopped, 1 from start, 2 ask me. */
    public static final int RESUME_STOPPED = 0, RESUME_START = 1, RESUME_ASK = 2;
    public static int resumeMode(int idx) { return cycle(idx, 0, 3); }
    /** Volume normalisation stored as 0=off, 1=on (default on). */
    public static boolean volNormOn(int idx) { return idx == 1; }
    /** Radio on home stored as 0=on, 1=off (default on). */
    public static boolean radioHomeOn(int idx) { return idx == 0; }
    /** True for a free-radio channel (group prefix or source label). */
    public static boolean isRadioChannel(String group, String sourceName) {
        if (sourceName != null && sourceName.equals(FreeCatalog.RADIO_LABEL)) return true;
        return group != null && group.startsWith("\u0631\u0627\u062f\u064a\u0648");
    }

    private SettingsPolicy() {}

    public static int cycle(int cur, int delta, int count) {
        if (count <= 0) return 0;
        return ((cur + delta) % count + count) % count;
    }

    /** Subtitle size setting (0 small,1 medium=default,2 large,3 XL) to dp.
     *  Medium preserves the pre-existing fixed sizes (TV 22 / phone 17). */
    public static int subtitleDp(int idx, boolean tv) {
        int i = cycle(idx, 0, 4);
        if (tv) return new int[]{18, 22, 26, 30}[i];
        return new int[]{14, 17, 20, 23}[i];
    }

    /** App language setting: 0 Arabic, 1 English. */
    public static String langCode(int idx) { return idx == 1 ? "en" : "ar"; }
    public static int langIndexFor(String code) { return "en".equals(code) ? 1 : 0; }

    /** Cache file names that clear-cache may delete from filesDir. Sources,
     *  settings, favourites and the catalogue DB snapshot are never touched. */
    public static boolean isClearableCatalogueFile(String name) {
        if (name == null) return false;
        return name.equals("playlist.m3u") || name.equals("epg.xml")
                || (name.startsWith("pl_") && name.endsWith(".m3u"))
                || (name.startsWith("xt_") && (name.endsWith(".json") || name.endsWith(".bin")));
    }
}
