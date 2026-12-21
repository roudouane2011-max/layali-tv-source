package dev.layali.tv;
import dev.layali.tv.design.DesignTokens;

/** Pins the approved black-and-gold identity numerically: a token
 *  drift (second gold, purple return, background change) fails the
 *  gate instead of reaching the owner's TV. */
public class DesignTokensTest {
    public static void main(String[] args) {
        int n = 0;
        n += eq(DesignTokens.BG, 0xFF050505, "cinematic black");
        n += eq(DesignTokens.GOLD, 0xFFD6A52C, "the one gold");
        n += eq(DesignTokens.TEXT, 0xFFF5F1E6, "text");
        n += eq(DesignTokens.BG_ELEVATED, 0xFF111111, "elevated");
        if (DesignTokens.SPACE_XS >= DesignTokens.SPACE_S
                || DesignTokens.SPACE_S >= DesignTokens.SPACE_M
                || DesignTokens.SPACE_M >= DesignTokens.SPACE_L
                || DesignTokens.SPACE_L >= DesignTokens.SPACE_XL)
            throw new AssertionError("spacing scale not increasing");
        n++;
        if (DesignTokens.SAFE_PAD_TV <= DesignTokens.SAFE_PAD_PHONE)
            throw new AssertionError("TV safe pad must exceed phone");
        n++;
        System.out.println("DesignTokensTest OK " + n);
    }
    private static int eq(int got, int want, String what) {
        if (got != want) throw new AssertionError(what + ": " + Integer.toHexString(got));
        return 1;
    }
}
