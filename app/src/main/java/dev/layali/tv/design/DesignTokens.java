package dev.layali.tv.design;

/**
 * THE single design system of Layali (owner decision 2026-12-21:
 * "one CSS applied to all pages", living inside the app; the server
 * governs text/policy only). Every page consumes these tokens through
 * Theme (legacy view factories) or directly (Compose pages). No page
 * may declare its own colour, spacing, type size or shape value:
 * change a token here and every page changes together.
 *
 * Values are the approved black-and-gold identity, unchanged.
 * Pure constants only: no Android imports, so the test gate can pin
 * the identity numerically (DesignTokensTest).
 */
public final class DesignTokens {
    private DesignTokens() {}

    // ---- colour ----
    public static final int BG = 0xFF050505;          // cinematic black
    public static final int BG_ELEVATED = 0xFF111111;
    public static final int GOLD = 0xFFD6A52C;        // the one gold
    public static final int GOLD_DEEP = 0xFF8A6A1F;
    public static final int GOLD_SOFT = 0xFFD8CDB4;
    public static final int ON_GOLD = 0xFF2A1E00;
    public static final int TEXT = 0xFFF5F1E6;
    public static final int MUTED = 0xFFA8A29E;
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
    public static final int DIVIDER = 0xFF2A2519;
    public static final int SURFACE = 0x12D6A52C;     // gold tint, no tiles
    public static final int SURFACE_HI = 0x1FD6A52C;
    public static final int GLASS_FOCUS = 0x2ED6A52C;
    public static final int GLASS = 0xF2121110;
    /** Focus tint for a raised card (the live grid). Kept one step above
     *  GLASS_FOCUS at its original 0x33 alpha, because that is what the owner
     *  tuned and signed off; collapsing it onto GLASS_FOCUS is a pixel call
     *  that needs a screen, not a source edit (docs/LIVE-UI-REPORT-AR.md P1-6). */
    public static final int GLASS_FOCUS_CARD = 0x33D6A52C;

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
