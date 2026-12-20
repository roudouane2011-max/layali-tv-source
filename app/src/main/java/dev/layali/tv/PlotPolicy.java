package dev.layali.tv;

import java.util.Locale;

/**
 * Plot-localisation decision (P1 coverage, 2026-12-20).
 *
 * PlotTranslator talked to ML Kit, so the whole class sat outside the
 * test gate — including the part that decides WHETHER to translate. That
 * decision is the one that can annoy a viewer: translating an English
 * plot on an English screen (or Arabic on Arabic) wastes a 30 MB model
 * download and can mangle names, while failing to translate leaves a
 * wall of the other language.
 *
 * The rule, extracted here and testable without ML Kit:
 *
 *  - the TARGET language is the app language: "ar" -> Arabic, anything
 *    else -> English (the app ships ar/en/fr; French viewers read the
 *    English plot, which is the better compromise than machine-French);
 *  - a plot that is already in the target language is kept as written;
 *  - "already there" is measured by the ratio of Arabic letters, with
 *    DIFFERENT thresholds per direction because the two mistakes are not
 *    symmetric: showing Arabic on an English screen looks broken
 *    (threshold 0.10), while showing English on an Arabic screen is
 *    tolerable (threshold 0.30, i.e. mixed plots with Arabic titles are
 *    still translated);
 *  - digits, punctuation, emoji and Latin-only words count as letters
 *    only when Character.isLetter says so, so a plot of numbers and
 *    separators never looks like a foreign language.
 */
public final class PlotPolicy {

    /** Arabic letters / letters above this on an Arabic screen: keep as is. */
    public static final double AR_TARGET_SKIP = 0.30;

    /** Arabic letters / letters below this on an English screen: keep as is. */
    public static final double EN_TARGET_SKIP = 0.10;

    public static final String AR = "ar";
    public static final String EN = "en";

    /** What the caller should do with the plot. */
    public static final int KEEP_ORIGINAL = 0;
    public static final int TRANSLATE = 1;

    private PlotPolicy() {}

    /** Share of Arabic letters among all letters (0..1, 0 when no letters). */
    public static double arabicRatio(String s) {
        if (s == null || s.isEmpty()) return 0d;
        int ar = 0;
        int letters = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            // Arabic and Arabic Supplement blocks.
            if (c >= '\u0600' && c <= '\u06FF') ar++;
        }
        return letters == 0 ? 0d : (double) ar / (double) letters;
    }

    /** ML Kit language code for the app language ("ar" or "en"). */
    public static String targetLanguage(String appLang) {
        return AR.equals(lang(appLang)) ? AR : EN;
    }

    /** True when the plot is already in the target language. */
    public static boolean alreadyInTarget(String appLang, String plot) {
        if (plot == null || plot.trim().isEmpty()) return true;
        double ratio = arabicRatio(plot);
        if (AR.equals(targetLanguage(appLang))) return ratio > AR_TARGET_SKIP;
        return ratio < EN_TARGET_SKIP;
    }

    /** KEEP_ORIGINAL or TRANSLATE. */
    public static int action(String appLang, String plot) {
        if (plot == null || plot.trim().isEmpty()) return KEEP_ORIGINAL;
        return alreadyInTarget(appLang, plot) ? KEEP_ORIGINAL : TRANSLATE;
    }

    /**
     * Source language to translate FROM, or "" when nothing should be
     * translated. The source is always the opposite of the target.
     */
    public static String translateFrom(String appLang, String plot) {
        if (action(appLang, plot) == KEEP_ORIGINAL) return "";
        return AR.equals(targetLanguage(appLang)) ? EN : AR;
    }

    private static String lang(String appLang) {
        if (appLang == null) return EN;
        String l = appLang.trim().toLowerCase(Locale.ROOT);
        int dash = l.indexOf('-');
        if (dash > 0) l = l.substring(0, dash);   // ar-EG, ar-SA -> ar
        int under = l.indexOf('_');
        if (under > 0) l = l.substring(0, under); // ar_EG (legacy locale form)
        return l;
    }
}
