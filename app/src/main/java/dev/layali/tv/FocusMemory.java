package dev.layali.tv;

/**
 * Cross-process focus memory (N1, 2026-12-20).
 *
 * The existing focus memory (AppNav.NavState.lastContentFocusKey plus
 * LayaliActivity.rememberedFocusKey) lives in RAM and is keyed by the
 * live root view. That covers rotation, a language change and a normal
 * "player on top" return — but NOT the case that actually hurts on the
 * cheap boxes this app targets: with ExoPlayer, ML Kit and a 1.6 GB
 * heap, Android routinely kills the Home activity while the player is
 * in front. Home then comes back cold, focus lands on the first card,
 * and the viewer loses their place in a 2000-item catalogue.
 *
 * So the focus key is also packed with a timestamp and written to
 * SharedPreferences when the screen pauses, then re-resolved against
 * the live tree on the next resume/resume-repair. This class is the
 * pure part: packing, validation and expiry. No Android types, so the
 * rules are unit-testable.
 *
 * Rules encoded here:
 *  - a key must be non-empty, trimmed and bounded (a corrupt prefs value
 *    must never be handed to the tree walk);
 *  - a saved landing expires after TTL_MS, so a two-day-old position
 *    cannot hijack a fresh screen;
 *  - a timestamp in the future (wall clock moved backwards, common on
 *    TV boxes that boot before NTP) is treated as NOT fresh rather than
 *    as "fresh forever";
 *  - the packed form carries a version tag, so an older build's value is
 *    ignored instead of being misread.
 */
public final class FocusMemory {

    /** A saved landing older than this is ignored. */
    public static final long TTL_MS = 24L * 60 * 60 * 1000;

    /** Longest key accepted (structural keys with hints stay far below). */
    public static final int MAX_KEY_LEN = 300;

    private static final String TAG = "v1|";

    private FocusMemory() {}

    /** True when the key is worth persisting/resolving. */
    public static boolean usable(String key) {
        if (key == null) return false;
        String k = key.trim();
        return k.length() > 0 && k.length() <= MAX_KEY_LEN;
    }

    /** True when a landing saved at {@code savedAt} is still fresh at {@code now}. */
    public static boolean fresh(long savedAt, long now) {
        if (savedAt <= 0 || now <= 0) return false;
        if (now < savedAt) return false;          // clock moved backwards
        return now - savedAt <= TTL_MS;
    }

    /** "v1|<savedAt>|<key>", or null when the key is not usable. */
    public static String pack(long savedAt, String key) {
        if (!usable(key) || savedAt <= 0) return null;
        return TAG + savedAt + "|" + key.trim();
    }

    /** Key from a packed value, or null when unusable/stale/foreign. */
    public static String unpack(String packed, long now) {
        if (packed == null || !packed.startsWith(TAG)) return null;
        int bar = packed.indexOf('|', TAG.length());
        if (bar < 0) return null;
        long savedAt;
        try {
            savedAt = Long.parseLong(packed.substring(TAG.length(), bar).trim());
        } catch (NumberFormatException e) {
            return null;
        }
        String key = packed.substring(bar + 1);
        if (!usable(key)) return null;
        if (!fresh(savedAt, now)) return null;
        return key.trim();
    }

    /** Stable per-screen prefs slot name ("HomeActivity" -> "fk_homeactivity"). */
    public static String slot(Class<?> screen) {
        if (screen == null) return null;
        String n = screen.getSimpleName();
        if (n.isEmpty()) return null;
        return "fk_" + n.toLowerCase(java.util.Locale.ROOT);
    }

    /** Per-screen-and-mode slot: BrowseActivity serves movies AND series,
     *  one slot per class would overwrite each other's landing. */
    public static String slot(Class<?> screen, String suffix) {
        String base = slot(screen);
        if (base == null) return null;
        if (suffix == null || suffix.trim().isEmpty()) return base;
        return base + "_" + suffix.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** Same, from a screen name (used by tests and by callers holding a string). */
    public static String slot(String screenName) {
        if (screenName == null || screenName.trim().isEmpty()) return null;
        return "fk_" + screenName.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
