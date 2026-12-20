package dev.layali.tv;

/**
 * A11yLabel: the screen-reader label rules for cards and the nav bar.
 *
 * The bugs this guards against are the ones a sighted developer never
 * hears: doubled facts ("Film HD · HD"), dangling separators when a part
 * is missing ("Film ·  · Unavailable"), unbounded labels that make
 * TalkBack lag on a cheap box, and a label that hides the fact that a
 * channel is unavailable.
 */
public final class A11yLabelTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        // ---- joining
        eq(A11yLabel.card("Film", "2023", "HD"), "Film \u00B7 2023 \u00B7 HD", "three parts");
        eq(A11yLabel.card("Film"), "Film", "single part");
        eq(A11yLabel.card("Film", null, "", "  ", "HD"), "Film \u00B7 HD", "empty parts dropped");
        eq(A11yLabel.card(), "", "no parts");
        eq(A11yLabel.card((String[]) null), "", "null parts array");
        eq(A11yLabel.card(null, null), "", "all null");

        // ---- duplicate suppression (the doubled fact a user actually hears)
        eq(A11yLabel.card("Film HD", "HD"), "Film HD", "duplicate badge");
        eq(A11yLabel.card("Film 2023", "2023"), "Film 2023", "duplicate year");
        eq(A11yLabel.card("film hd", "HD"), "film hd", "duplicate case-insensitive");
        eq(A11yLabel.card("Film", "Series", "Film"), "Film \u00B7 Series", "duplicate later part");
        eq(A11yLabel.card("HD", "Film HD"), "HD \u00B7 Film HD", "first wins, rest kept");

        // ---- whitespace normalisation
        eq(A11yLabel.card("  Film   Two  ", " \t HD \n"), "Film Two \u00B7 HD", "collapsed spaces");
        eq(A11yLabel.normalize("a\u00A0b"), "a b", "nbsp becomes space");
        eq(A11yLabel.normalize(null), "", "normalize null");
        eq(A11yLabel.normalize("   "), "", "normalize blanks");

        // ---- suffixing
        eq(A11yLabel.withSuffix("Channel 1", "Unavailable"),
                "Channel 1 \u2014 Unavailable", "suffix");
        eq(A11yLabel.withSuffix("Channel 1", ""), "Channel 1", "empty suffix");
        eq(A11yLabel.withSuffix("", "Unavailable"), "Unavailable", "empty base");
        eq(A11yLabel.withSuffix("Channel Unavailable", "Unavailable"),
                "Channel Unavailable", "suffix not doubled");
        eq(A11yLabel.withSuffix(null, null), "", "both null");

        // ---- truncation: bounded, never mid-word, always marked
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 12; i++) big.append("Long Movie Title Part ").append(i).append(' ');
        String longTitle = big.toString().trim();   // ~264 chars, longer than MAX
        String cut = A11yLabel.card(longTitle);
        ok(cut.length() <= A11yLabel.MAX, "bounded to MAX");
        ok(cut.endsWith("\u2026"), "ellipsis marks truncation");
        ok(!cut.contains("  "), "no double space after cut");
        ok(longTitle.startsWith(cut.substring(0, cut.length() - 1).trim()),
                "cut keeps a prefix");
        String lastWord = cut.substring(cut.lastIndexOf(' ') + 1);
        ok(lastWord.length() > 1, "does not cut inside a word");

        // ---- truncate() edge cases
        eq(A11yLabel.truncate("short", 10), "short", "short untouched");
        eq(A11yLabel.truncate("abcdefghij", 10), "abcdefghij", "exact length untouched");
        eq(A11yLabel.truncate(null, 10), "", "truncate null");
        ok(A11yLabel.truncate("aaaa bbbb cccc", 9).length() <= 9, "hard limit respected");
        ok(A11yLabel.truncate("aaaaaaaaaaaaaaa", 5).endsWith("\u2026"),
                "single long word still marked");
        eq(A11yLabel.truncate("aaa bbb", 1), "aaa bbb", "max<=1 is a no-op");

        // ---- a real card, end to end (Browse shape)
        eq(A11yLabel.card("The Matrix", "HD", "8.7", "أفلام أجنبية", null),
                "The Matrix \u00B7 HD \u00B7 8.7 \u00B7 أفلام أجنبية", "real card label");
        eq(A11yLabel.card("The Matrix HD", "HD", "8.7", "", "غير متاح"),
                "The Matrix HD \u00B7 8.7 \u00B7 غير متاح", "real card with dup + state");

        System.out.println("A11yLabelTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
