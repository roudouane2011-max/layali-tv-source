package dev.layali.tv;

/**
 * MemoryTrimPolicy: which caches to release for which platform trim level,
 * given that Android 14 stopped delivering the legacy RUNNING_* hints.
 *
 * Regression pin for the audit finding of 2026-12-28. The app compared
 * level >= TRIM_MEMORY_RUNNING_LOW (10), written when those hints actually
 * arrived. On API 34+ the platform sends only UI_HIDDEN (20) and BACKGROUND
 * (40), so the same expression silently became "throw the catalogue away the
 * moment the UI goes off-screen" — a navigation to the player became a full
 * cold re-scan, and real reclaim pressure was indistinguishable from it.
 */
public final class MemoryTrimTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        int NONE = MemoryTrimPolicy.RELEASE_NONE;
        int UI = MemoryTrimPolicy.RELEASE_UI_CACHES;
        int CONTENT = MemoryTrimPolicy.RELEASE_CONTENT_CACHES;
        int UI_HIDDEN = MemoryTrimPolicy.UI_HIDDEN;      // 20
        int BACKGROUND = MemoryTrimPolicy.BACKGROUND;    // 40

        // ---- the two levels API 34+ actually delivers ----
        ok(UI_HIDDEN == 20 && BACKGROUND == 40,
                "constants match ComponentCallbacks2");
        ok(MemoryTrimPolicy.actionFor(UI_HIDDEN) == UI,
                "UI hidden = rebuildable UI caches only");
        ok(MemoryTrimPolicy.actionFor(BACKGROUND) == CONTENT,
                "background = content caches too");
        ok(MemoryTrimPolicy.actionFor(80) == CONTENT,
                "legacy COMPLETE still releases the most");

        // ---- ordinary / no pressure ----
        ok(MemoryTrimPolicy.actionFor(0) == NONE, "level 0 releases nothing");
        ok(MemoryTrimPolicy.actionFor(-1) == NONE, "negative releases nothing");

        // ---- legacy hints must NOT escalate to a catalogue drop ----
        // An Android 7-13 box can still send these. Releasing bitmaps is
        // reasonable; dropping the resident catalogue on RUNNING_LOW would
        // re-trigger the 24-minute parse the v1.109 work removed.
        ok(MemoryTrimPolicy.actionFor(5) == NONE, "RUNNING_MODERATE (5): nothing");
        ok(MemoryTrimPolicy.actionFor(10) == NONE, "RUNNING_LOW (10): nothing");
        ok(MemoryTrimPolicy.actionFor(15) == NONE, "RUNNING_CRITICAL (15): nothing");
        ok(MemoryTrimPolicy.actionFor(19) == NONE, "just below UI_HIDDEN: nothing");
        ok(!MemoryTrimPolicy.trimContentCaches(15),
                "legacy critical never drops the catalogue");
        ok(MemoryTrimPolicy.trimUiCaches(20),
                "UI hidden does drop the bitmap cache");

        // ---- the tiers are monotone ----
        int[] levels = {0, 5, 10, 15, 19, 20, 21, 39, 40, 60, 80};
        int prev = NONE;
        boolean monotone = true;
        for (int i = 0; i < levels.length; i++) {
            int a = MemoryTrimPolicy.actionFor(levels[i]);
            if (a < prev) monotone = false;
            prev = a;
        }
        ok(monotone, "action never gets less aggressive as the level rises");

        // ---- helpers agree with actionFor ----
        boolean allAgree = true;
        for (int i = 0; i < 90; i++) {
            int a = MemoryTrimPolicy.actionFor(i);
            if (MemoryTrimPolicy.trimUiCaches(i) != (a >= UI)) allAgree = false;
            if (MemoryTrimPolicy.trimContentCaches(i) != (a >= CONTENT)) allAgree = false;
        }
        ok(allAgree, "trimUiCaches/trimContentCaches match actionFor for 0..89");

        // ---- the old bug, written out so it cannot return ----
        // Under ">= TRIM_MEMORY_RUNNING_LOW", a navigation to the player
        // (UI_HIDDEN) released the catalogue. It must not any more.
        ok(!MemoryTrimPolicy.trimContentCaches(UI_HIDDEN),
                "regression guard: hiding the UI keeps the catalogue warm");

        System.out.println("MemoryTrimTest: " + checks + " checks, "
                + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
