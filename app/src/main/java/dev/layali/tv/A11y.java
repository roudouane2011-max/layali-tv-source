package dev.layali.tv;

import android.view.View;

/**
 * Thin accessibility helpers (accessibility pass, 2026-12-20).
 *
 * Kept separate from A11yLabel so the label RULES stay pure and testable
 * while the framework calls stay in one obvious place. Everything here is
 * defensive: a failed a11y call must never break focus or playback.
 */
public final class A11y {

    private A11y() {}

    /** Set (or clear) a view's spoken label. */
    public static void describe(View v, CharSequence desc) {
        if (v == null) return;
        try {
            String s = desc == null ? "" : desc.toString().trim();
            v.setContentDescription(s.isEmpty() ? null : s);
        } catch (Throwable ignored) {
            // a11y cosmetics must never break a bind
        }
    }

    /** Mark the current section so TalkBack reports "selected". */
    public static void current(View v, boolean on) {
        if (v == null) return;
        try {
            v.setSelected(on);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** Speak a change once (section switch, tab change). */
    public static void announce(View anchor, CharSequence text) {
        if (anchor == null || text == null) return;
        String s = text.toString().trim();
        if (s.isEmpty()) return;
        try {
            anchor.announceForAccessibility(s);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** Pure decoration (gradients, scrims): keep it out of the focus order. */
    public static void decorative(View v) {
        if (v == null) return;
        try {
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        } catch (Throwable ignored) {
            // ignore
        }
    }
}
