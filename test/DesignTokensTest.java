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
        // Live UI audit (2026-12-28): these values used to be raw literals
        // scattered across pages — the live grid and the Home hero badge each
        // had their own "live red". They are tokens now, and gate check 12
        // rejects any source that re-types them; these pins are what the gate
        // check measures the tokens against.
        n += eq(DesignTokens.LIVE, 0xFFE53935, "live badge red");
        n += eq(DesignTokens.ON_LIVE, 0xFFFFFFFF, "text on live badge");
        n += eq(DesignTokens.MUTED_ALERT, 0xFFFCA5A5, "disconnected source text");
        n += eq(DesignTokens.DIVIDER, 0xFF2A2519, "divider");
        n += eq(DesignTokens.GLASS_FOCUS_CARD, 0x33D6A52C, "raised-card focus tint");
        if (DesignTokens.RADIUS_PILL <= DesignTokens.RADIUS_M)
            throw new AssertionError("pill must out-round medium");
        n++;
        System.out.println("DesignTokensTest OK " + n);
    }
    private static int eq(int got, int want, String what) {
        if (got != want) throw new AssertionError(what + ": " + Integer.toHexString(got));
        return 1;
    }
}
