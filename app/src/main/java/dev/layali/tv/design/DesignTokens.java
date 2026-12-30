package dev.layali.tv.design;

/**
 * THE single design system of Layali (owner decision 2026-12-21:
 * "one CSS applied to all pages", living inside the app; the server
 * governs text/policy only). Every page consumes these tokens through
 * Theme (legacy view factories) or directly (Compose pages). No page
 * may declare its own colour, spacing, type size or shape value:
 * change a token here and every page changes together.
 *
 * Values are the approved purple VIP identity (owner decision 2026-12-30), unchanged.
 * Pure constants only: no Android imports, so the test gate can pin
 * the identity numerically (DesignTokensTest).
 */
public final class DesignTokens {
    private DesignTokens() {}

    // ---- colour ----
    public static final int BG = 0xFF12071F;          // cinematic purple VIP
    public static final int BG_ELEVATED = 0xFF1E0B36;
    public static final int GOLD = 0xFFF5B841;        // VIP gold focus ring, no glow
    public static final int GOLD_DEEP = 0xFF7800CE;
    public static final int GOLD_SOFT = 0xFFE9D5FF;
    public static final int ON_GOLD = 0xFF2A1E00;
    public static final int TEXT = 0xFFF7F2FF;
    public static final int MUTED = 0xFFC4B5D6;
    public static final int DANGER = 0xFFF87171;
    /** LIVE badge fill (owner-approved semantic red, 2026-12-28). Distinct from
     *  DANGER: "on air" is not "error", and reusing the error red made a live
     *  channel read as a failure. White text on it (LiveActivity). */
    public static final int LIVE = 0xFFE53935;
    /** Text color for a disconnected source row (was a raw literal in LiveActivity). */
    public static final int MUTED_ALERT = 0xFFFCA5A5;
    /** Text on the LIVE badge: pure white on DesignTokens.LIVE (value unchanged,
     *  named so the pair cannot drift apart from the badge it sits on). */
    public static final int ON_LIVE = 0xFFFFFFFF;
    public static final int DIVIDER = 0xFF3B215C;
    public static final int SURFACE = 0x127800CE;     // gold tint, no tiles
    public static final int SURFACE_HI = 0x1F7800CE;
    public static final int GLASS_FOCUS = 0x2EF5B841;
    public static final int GLASS = 0xF21E0B36;
    /** Focus tint for a raised card (the live grid). Kept one step above
     *  GLASS_FOCUS at its original 0x33 alpha, because that is what the owner
     *  tuned and signed off; collapsing it onto GLASS_FOCUS is a pixel call
     *  that needs a screen, not a source edit (docs/LIVE-UI-REPORT-AR.md P1-6). */
    public static final int GLASS_FOCUS_CARD = 0x33F5B841;

    // ---- returned palette: every former hard-coded UI colour lives here ----
    public static final int COLOR_0012071F = 0x0012071F;
    public static final int COLOR_002A154C = 0x002A154C;
    public static final int COLOR_00F3EAFF = 0x00F3EAFF;
    public static final int COLOR_00FFD97A = 0x00FFD97A;
    public static final int COLOR_142A154C = 0x142A154C;
    public static final int COLOR_14FFFFFF = 0x14FFFFFF;
    public static final int COLOR_1A2A154C = 0x1A2A154C;
    public static final int COLOR_220A2E1E = 0x220A2E1E;
    public static final int COLOR_221B6B3A = 0x221B6B3A;
    public static final int COLOR_24FFFFFF = 0x24FFFFFF;
    public static final int COLOR_26FFD97A = 0x26FFD97A;
    public static final int COLOR_2EFFD97A = 0x2EFFD97A;
    public static final int COLOR_332A154C = 0x332A154C;
    public static final int COLOR_33FFFFFF = 0x33FFFFFF;
    public static final int COLOR_38FFD97A = 0x38FFD97A;
    public static final int COLOR_40FFFFFF = 0x40FFFFFF;
    public static final int COLOR_4D9DB8A6 = 0x4D9DB8A6;
    public static final int COLOR_4DFFFFFF = 0x4DFFFFFF;
    public static final int COLOR_55FFD97A = 0x55FFD97A;
    public static final int COLOR_55FFFFFF = 0x55FFFFFF;
    public static final int COLOR_5912071F = 0x5912071F;
    public static final int COLOR_592A154C = 0x592A154C;
    public static final int COLOR_6612071F = 0x6612071F;
    public static final int COLOR_662A154C = 0x662A154C;
    public static final int COLOR_66C0392B = 0x66C0392B;
    public static final int COLOR_66EFC362 = 0x66EFC362;
    public static final int COLOR_66FFD97A = 0x66FFD97A;
    public static final int COLOR_66FFFFFF = 0x66FFFFFF;
    public static final int COLOR_73C0851E = 0x73C0851E;
    public static final int COLOR_73FFFFFF = 0x73FFFFFF;
    public static final int COLOR_802A154C = 0x802A154C;
    public static final int COLOR_80BD811A = 0x80BD811A;
    public static final int COLOR_80F3EAFF = 0x80F3EAFF;
    public static final int COLOR_8C12071F = 0x8C12071F;
    public static final int COLOR_9912071F = 0x9912071F;
    public static final int COLOR_992A154C = 0x992A154C;
    public static final int COLOR_99EFC362 = 0x99EFC362;
    public static final int COLOR_99FFD97A = 0x99FFD97A;
    public static final int COLOR_9E12071F = 0x9E12071F;
    public static final int COLOR_A62A154C = 0xA62A154C;
    public static final int COLOR_A82A154C = 0xA82A154C;
    public static final int COLOR_B30A2E1E = 0xB30A2E1E;
    public static final int COLOR_B312071F = 0xB312071F;
    public static final int COLOR_B32A154C = 0xB32A154C;
    public static final int COLOR_B3EFC362 = 0xB3EFC362;
    public static final int COLOR_B82A154C = 0xB82A154C;
    public static final int COLOR_CC12071F = 0xCC12071F;
    public static final int COLOR_CC1A0C2E = 0xCC1A0C2E;
    public static final int COLOR_CC2A154C = 0xCC2A154C;
    public static final int COLOR_CCEFC362 = 0xCCEFC362;
    public static final int COLOR_CCFFD97A = 0xCCFFD97A;
    public static final int COLOR_D92A154C = 0xD92A154C;
    public static final int COLOR_DD12071F = 0xDD12071F;
    public static final int COLOR_E612071F = 0xE612071F;
    public static final int COLOR_E61A0C2E = 0xE61A0C2E;
    public static final int COLOR_E62A2110 = 0xE62A2110;
    public static final int COLOR_EB2A154C = 0xEB2A154C;
    public static final int COLOR_F01A0C2E = 0xF01A0C2E;
    public static final int COLOR_F0B45309 = 0xF0B45309;
    public static final int COLOR_F0B91C1C = 0xF0B91C1C;
    public static final int COLOR_F0D8C7F2 = 0xF0D8C7F2;
    public static final int COLOR_F2FFD97A = 0xF2FFD97A;
    public static final int COLOR_FF030507 = 0xFF030507;
    public static final int COLOR_FF0A2E1E = 0xFF0A2E1E;
    public static final int COLOR_FF0F3D22 = 0xFF0F3D22;
    public static final int COLOR_FF12071F = 0xFF12071F;
    public static final int COLOR_FF14532D = 0xFF14532D;
    public static final int COLOR_FF160926 = 0xFF160926;
    public static final int COLOR_FF170A29 = 0xFF170A29;
    public static final int COLOR_FF174A2A = 0xFF174A2A;
    public static final int COLOR_FF190B2D = 0xFF190B2D;
    public static final int COLOR_FF1B6B3A = 0xFF1B6B3A;
    public static final int COLOR_FF1C0D32 = 0xFF1C0D32;
    public static final int COLOR_FF1D0E34 = 0xFF1D0E34;
    public static final int COLOR_FF211C10 = 0xFF211C10;
    public static final int COLOR_FF22113E = 0xFF22113E;
    public static final int COLOR_FF22C55E = 0xFF22C55E;
    public static final int COLOR_FF241241 = 0xFF241241;
    public static final int COLOR_FF2563EB = 0xFF2563EB;
    public static final int COLOR_FF2A154C = 0xFF2A154C;
    public static final int COLOR_FF2A164D = 0xFF2A164D;
    public static final int COLOR_FF3A2E14 = 0xFF3A2E14;
    public static final int COLOR_FF4ADE80 = 0xFF4ADE80;
    public static final int COLOR_FF5E1414 = 0xFF5E1414;
    public static final int COLOR_FF6EE7B7 = 0xFF6EE7B7;
    public static final int COLOR_FF7F1D1D = 0xFF7F1D1D;
    public static final int COLOR_FF86EFAC = 0xFF86EFAC;
    public static final int COLOR_FF8E2323 = 0xFF8E2323;
    public static final int COLOR_FF93C5FD = 0xFF93C5FD;
    public static final int COLOR_FFA7F3D0 = 0xFFA7F3D0;
    public static final int COLOR_FFB87A12 = 0xFFB87A12;
    public static final int COLOR_FFBA7D15 = 0xFFBA7D15;
    public static final int COLOR_FFD8C7F2 = 0xFFD8C7F2;
    public static final int COLOR_FFDAA744 = 0xFFDAA744;
    public static final int COLOR_FFDB2777 = 0xFFDB2777;
    public static final int COLOR_FFDC2626 = 0xFFDC2626;
    public static final int COLOR_FFEA580C = 0xFFEA580C;
    public static final int COLOR_FFEF4444 = 0xFFEF4444;
    public static final int COLOR_FFEFC362 = 0xFFEFC362;
    public static final int COLOR_FFF3EAFF = 0xFFF3EAFF;
    public static final int COLOR_FFF6CC6C = 0xFFF6CC6C;
    public static final int COLOR_FFF7CE6E = 0xFFF7CE6E;
    public static final int COLOR_FFFDA4AF = 0xFFFDA4AF;
    public static final int COLOR_FFFF4545 = 0xFFFF4545;
    public static final int COLOR_FFFF5A5A = 0xFFFF5A5A;
    public static final int COLOR_FFF59E0B = 0xFFF59E0B;
    public static final int PURPLE = 0xFF7800CE;
    public static final int PURPLE_BRIGHT = 0xFF9D4EDD;
    public static final int FOCUS_RING = GOLD;
    // ---- Stitch VIP replica (owner order 2026-12-30: exact model) ----
    public static final int SIDEBAR_GLASS = 0xE61E0B36;
    public static final int GLASS_CARD = 0xB32A154C;
    public static final int GLASS_CARD_HI = 0xCC3B1A63;
    public static final int GLOW = 0xFF9D4EDD;
    public static final int GLOW_SOFT = 0x667800CE;
    public static final int BTN_PRIMARY = 0xFF7800CE;
    public static final int BTN_PRIMARY_HI = 0xFF9D4EDD;
    public static final int SIDEBAR_WIDTH_DP = 96;

    // ---- spacing (dp) ----
    public static final int SPACE_XS = 4;
    public static final int SPACE_S = 8;
    public static final int SPACE_M = 16;
    public static final int SPACE_L = 24;
    public static final int SPACE_XL = 40;
    public static final int SAFE_PAD_TV = 48;         // overscan-safe inset
    public static final int SAFE_PAD_PHONE = 18;

    // ---- type (sp) ----
    public static final int TYPE_CAPTION = 12;
    public static final int TYPE_BODY = 16;
    public static final int TYPE_TITLE = 22;
    public static final int TYPE_HERO = 40;

    // ---- shape (dp) ----
    public static final int RADIUS_S = 8;
    public static final int RADIUS_M = 14;
    public static final int RADIUS_PILL = 999;

    // ---- focus ----
    public static final int FOCUS_MS = 150;
    public static final float FOCUS_SCALE = 1.06f;    // icons only
}
