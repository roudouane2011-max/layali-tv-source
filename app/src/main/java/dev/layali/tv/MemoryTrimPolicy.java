package dev.layali.tv;

/**
 * Android 14+ memory-trim policy (pure, JVM-testable, no Android).
 *
 * Why: the app decided when to release caches with
 * {@code level >= TRIM_MEMORY_RUNNING_LOW} (10). That comparison was
 * written when the RUNNING_* hints actually arrived. Since Android 14
 * (API 34) the platform no longer delivers RUNNING_MODERATE / RUNNING_LOW
 * / RUNNING_CRITICAL / MODERATE / COMPLETE at all (Android 15 formally
 * deprecated them); an app now sees only TRIM_MEMORY_UI_HIDDEN (20) and
 * TRIM_MEMORY_BACKGROUND (40). Numerically ">= 10" still fires — but with
 * entirely different meaning: the resident catalogue got trimmed the
 * moment the UI went off-screen, i.e. on every navigation to the player,
 * forcing the full cold re-scan the v1.109 work exists to avoid, instead
 * of only when the system is genuinely reclaiming memory.
 *
 * The levels are also NOT a linear severity ladder (RUNNING_* are 5/10/15
 * while UI_HIDDEN is 20 and the background ones are 40/60/80), so a single
 * ">=" test across both families is meaningless. This class splits them.
 *
 * Tiers:
 *  - UI_HIDDEN  -> rebuildable UI-only caches (bitmaps, hero snapshot).
 *                  Content stays warm; returning must stay instant.
 *  - BACKGROUND -> also release the resident catalogue and the parsed
 *                  Xtream lists. Rebuilding them is slow but possible.
 *  - anything below UI_HIDDEN is ignored: the platform does not send it
 *                  any more, and treating it as pressure would trim on
 *                  ordinary backgrounding.
 */
public final class MemoryTrimPolicy {

    /** ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN. */
    public static final int UI_HIDDEN = 20;
    /** ComponentCallbacks2.TRIM_MEMORY_BACKGROUND. */
    public static final int BACKGROUND = 40;

    /** What to release, in increasing aggressiveness. */
    public static final int RELEASE_NONE = 0;
    public static final int RELEASE_UI_CACHES = 1;
    public static final int RELEASE_CONTENT_CACHES = 2;

    private MemoryTrimPolicy() {}

    /** Action for a platform trim level. Legacy RUNNING_* values (which
     *  API 34+ never delivers) deliberately do NOT escalate past the UI
     *  tier, so an older device that still sends them releases bitmaps but
     *  does not throw away the catalogue on every pause. */
    public static int actionFor(int level) {
        if (level >= BACKGROUND) return RELEASE_CONTENT_CACHES;
        if (level >= UI_HIDDEN) return RELEASE_UI_CACHES;
        return RELEASE_NONE;
    }

    /** Release the image cache and hero snapshot? */
    public static boolean trimUiCaches(int level) {
        return actionFor(level) >= RELEASE_UI_CACHES;
    }

    /** Release the resident catalogue and the parsed Xtream lists? */
    public static boolean trimContentCaches(int level) {
        return actionFor(level) >= RELEASE_CONTENT_CACHES;
    }
}
