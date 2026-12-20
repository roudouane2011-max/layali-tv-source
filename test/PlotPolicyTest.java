package dev.layali.tv;

/**
 * PlotPolicy (P1): the "should this plot be machine-translated?" decision,
 * extracted from PlotTranslator so it can be tested without ML Kit.
 *
 * The thresholds are asymmetric on purpose and the boundary cases are
 * asserted explicitly: a plot that is exactly 30% Arabic is still
 * translated on an Arabic screen, and exactly 10% Arabic is still
 * translated on an English screen. Changing a ">" to ">=" here changes
 * what a viewer sees, so it fails a test instead of shipping.
 */
public final class PlotPolicyTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void close(double got, double want, String what) {
        checks++;
        if (Math.abs(got - want) > 0.0001) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    public static void main(String[] args) {
        // ---- arabicRatio: only LETTERS count
        close(PlotPolicy.arabicRatio(null), 0d, "null ratio");
        close(PlotPolicy.arabicRatio(""), 0d, "empty ratio");
        close(PlotPolicy.arabicRatio("Hello world"), 0d, "latin only");
        close(PlotPolicy.arabicRatio("مرحبا بالعالم"), 1d, "arabic only");
        close(PlotPolicy.arabicRatio("مرحبا hello"), 0.5d, "half and half");
        close(PlotPolicy.arabicRatio("123 456 !!! ---"), 0d, "digits and punctuation only");
        close(PlotPolicy.arabicRatio("١٢٣ ٤٥٦"), 0d, "arabic-indic digits are not letters");
        // Harakat are combining marks: the plot is still fully Arabic.
        close(PlotPolicy.arabicRatio("مَرْحَبًا"), 1d, "harakat ignored");
        // Latin accents still count as letters (they are not Arabic).
        close(PlotPolicy.arabicRatio("Café été"), 0d, "accented latin");
        close(PlotPolicy.arabicRatio(""), 0d, "empty again");

        // ---- exact thresholds (3 of 10, 4 of 10, 1 of 10 Arabic letters)
        String r30 = "مرح" + "abcdefg";   // 10 letters, 3 Arabic -> 0.30
        String r40 = "مرحب" + "abcdef";   // 10 letters, 4 Arabic -> 0.40
        String r10 = "م" + "abcdefghi";   // 10 letters, 1 Arabic -> 0.10
        close(PlotPolicy.arabicRatio(r30), 0.3d, "ratio 0.30");
        close(PlotPolicy.arabicRatio(r40), 0.4d, "ratio 0.40");
        close(PlotPolicy.arabicRatio(r10), 0.1d, "ratio 0.10");

        // ---- target language
        eq(PlotPolicy.targetLanguage("ar"), "ar", "target ar");
        eq(PlotPolicy.targetLanguage("AR"), "ar", "target AR");
        eq(PlotPolicy.targetLanguage("ar-EG"), "ar", "target ar-EG strips region");
        eq(PlotPolicy.targetLanguage("AR_sa"), "ar", "target AR_sa strips region");
        eq(PlotPolicy.targetLanguage(" ar "), "ar", "target trimmed");
        eq(PlotPolicy.targetLanguage("en"), "en", "target en");
        eq(PlotPolicy.targetLanguage("fr"), "en", "target fr -> en");
        eq(PlotPolicy.targetLanguage(""), "en", "target empty -> en");
        eq(PlotPolicy.targetLanguage(null), "en", "target null -> en");

        // ---- Arabic screen
        eq(PlotPolicy.action("ar", "مرحبا بالعالم"), PlotPolicy.KEEP_ORIGINAL,
                "arabic screen, arabic plot");
        eq(PlotPolicy.action("ar", r40), PlotPolicy.KEEP_ORIGINAL,
                "arabic screen, 40% arabic kept");
        eq(PlotPolicy.action("ar", r30), PlotPolicy.TRANSLATE,
                "arabic screen, exactly 30% translated (strict >)");
        eq(PlotPolicy.action("ar", "Hello world"), PlotPolicy.TRANSLATE,
                "arabic screen, english plot translated");

        // ---- English screen
        eq(PlotPolicy.action("en", "Hello world"), PlotPolicy.KEEP_ORIGINAL,
                "english screen, english plot");
        eq(PlotPolicy.action("en", "مرحبا بالعالم"), PlotPolicy.TRANSLATE,
                "english screen, arabic plot translated");
        eq(PlotPolicy.action("en", r10), PlotPolicy.TRANSLATE,
                "english screen, exactly 10% translated (strict <)");
        eq(PlotPolicy.action("fr", "Hello world"), PlotPolicy.KEEP_ORIGINAL,
                "french screen reads english plot as written");

        // ---- blank / null plots never trigger a download
        eq(PlotPolicy.action("ar", null), PlotPolicy.KEEP_ORIGINAL, "null plot");
        eq(PlotPolicy.action("ar", ""), PlotPolicy.KEEP_ORIGINAL, "empty plot");
        eq(PlotPolicy.action("ar", "   "), PlotPolicy.KEEP_ORIGINAL, "blank plot");
        eq(PlotPolicy.alreadyInTarget("en", null), true, "null counts as already fine");

        // ---- source language: always the opposite, "" when nothing to do
        eq(PlotPolicy.translateFrom("ar", "Hello world"), "en", "ar screen reads english");
        eq(PlotPolicy.translateFrom("en", "مرحبا بالعالم"), "ar", "en screen reads arabic");
        eq(PlotPolicy.translateFrom("ar", "مرحبا"), "", "nothing to translate (ar)");
        eq(PlotPolicy.translateFrom("en", "Hello"), "", "nothing to translate (en)");
        eq(PlotPolicy.translateFrom("ar", null), "", "nothing to translate (null)");
        eq(PlotPolicy.translateFrom(null, "مرحبا بالعالم"), "ar", "null lang -> english screen");

        // ---- consistency: translateFrom is non-empty exactly when action says so
        String[] plots = {"Hello", "مرحبا", r30, r40, r10, "", "123"};
        String[] langs = {"ar", "en", "fr", null};
        boolean consistent = true;
        for (String lang : langs) {
            for (String plot : plots) {
                boolean translates = PlotPolicy.action(lang, plot) == PlotPolicy.TRANSLATE;
                boolean hasSource = !PlotPolicy.translateFrom(lang, plot).isEmpty();
                if (translates != hasSource) consistent = false;
            }
        }
        eq(consistent, true, "action and translateFrom always agree");

        System.out.println("PlotPolicyTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
