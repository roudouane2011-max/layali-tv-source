package dev.layali.tv;

import java.util.Locale;

/**
 * Screen-reader label composition (accessibility pass, 2026-12-20).
 *
 * The bar and the cards already carried a contentDescription, but it was
 * the raw title — "Film 2023 HD" said nothing about quality, source or
 * availability, and a TalkBack user heard the same thing twice when the
 * quality badge repeated part of the name. This class holds the rules,
 * pure and testable:
 *
 *  - parts are trimmed and inner whitespace collapsed;
 *  - empty parts disappear (no lone separators, no "— —");
 *  - a part already contained in the accumulated label is dropped
 *    ("Film HD" + "HD" = "Film HD", not "Film HD · HD"), which is the
 *    duplicate a user actually hears;
 *  - the result is bounded (screen readers truncate badly mid-word, and
 *    an unbounded label slows the focus callback on cheap boxes), cut at
 *    a word boundary with an ellipsis.
 *
 * Localised words are NOT built here: callers pass resource strings.
 */
public final class A11yLabel {

    /** Longest label handed to TalkBack. */
    public static final int MAX = 160;

    /** Separator between parts (middle dot reads as a natural pause). */
    public static final String SEP = " \u00B7 ";

    /** Separator before a state suffix ("… — Unavailable"). */
    public static final String SUFFIX_SEP = " \u2014 ";

    private A11yLabel() {}

    /** Compose a card label from any number of optional parts. */
    public static String card(String... parts) {
        StringBuilder b = new StringBuilder();
        if (parts != null) {
            for (String raw : parts) {
                String p = normalize(raw);
                if (p.isEmpty()) continue;
                if (contains(b, p)) continue;
                if (b.length() > 0) b.append(SEP);
                b.append(p);
            }
        }
        return truncate(b.toString(), MAX);
    }

    /** {@code base} plus a localised state word, never doubled. */
    public static String withSuffix(String base, String suffix) {
        String b = normalize(base);
        String s = normalize(suffix);
        if (s.isEmpty()) return truncate(b, MAX);
        if (b.isEmpty()) return truncate(s, MAX);
        if (contains(new StringBuilder(b), s)) return truncate(b, MAX);
        return truncate(b + SUFFIX_SEP + s, MAX);
    }

    /** Trim + collapse runs of whitespace (including non-breaking spaces). */
    public static String normalize(String s) {
        if (s == null) return "";
        String t = s.replace('\u00A0', ' ').trim();
        if (t.isEmpty()) return "";
        StringBuilder b = new StringBuilder(t.length());
        boolean space = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            boolean ws = Character.isWhitespace(c);
            if (ws) {
                if (!space) b.append(' ');
                space = true;
            } else {
                b.append(c);
                space = false;
            }
        }
        return b.toString().trim();
    }

    /** Cut at the last space before {@code max}, never mid-word. */
    public static String truncate(String s, int max) {
        if (s == null) return "";
        if (max <= 1 || s.length() <= max) return s;
        int cut = s.lastIndexOf(' ', max - 2);
        if (cut <= 0) cut = max - 1;
        return s.substring(0, cut).trim() + "\u2026";
    }

    /** True when {@code part} is already present (case-insensitive). */
    private static boolean contains(StringBuilder have, String part) {
        if (have.length() == 0) return false;
        String hay = have.toString().toLowerCase(Locale.ROOT);
        return hay.contains(part.toLowerCase(Locale.ROOT));
    }
}
