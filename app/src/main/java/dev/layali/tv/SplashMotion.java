package dev.layali.tv;

/**
 * Pure motion math for the owner-approved splash (2026-12-15, literal port of
 * the supplied Flutter design): logo + wordmark fade in while scaling
 * 0.85 -> 1.0 with easeOutBack over 1400ms, indeterminate gold progress bar,
 * total 3000ms, then a 600ms fade to the next screen. The fast-load
 * freshness window keeps working behind it (catalogue loads during splash).
 */
public final class SplashMotion {
    /** Total splash duration before routing (owner-approved as-is). */
    public static final long DURATION_MS = 3000L;
    /** Fade+scale animation duration. */
    public static final long ANIM_MS = 1400L;
    /** Fade transition to the next screen. */
    public static final long FADE_OUT_MS = 600L;

    private SplashMotion() {}

    public static float clamp01(float t) {
        if (t < 0f) return 0f;
        if (t > 1f) return 1f;
        return t;
    }

    /** Animation progress in [0,1] for an elapsed time. */
    public static float animT(long elapsedMs) {
        return clamp01(elapsedMs / (float) ANIM_MS);
    }

    /** Fade-in alpha: easeIn over the animation (Flutter Curves.easeIn). */
    public static float fadeAlpha(long elapsedMs) {
        float t = animT(elapsedMs);
        return t * t;
    }

    /** easeOutBack (Flutter Curves.easeOutBack, c1=1.70158, c3=c1+1). */
    public static float easeOutBack(float t) {
        float c1 = 1.70158f, c3 = c1 + 1f;
        float u = clamp01(t) - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    /** Logo/wordmark scale: 0.85 -> 1.0 with easeOutBack (slight overshoot). */
    public static float logoScale(long elapsedMs) {
        return 0.85f + 0.15f * easeOutBack(animT(elapsedMs));
    }

    /** Indeterminate bar phase in [0,1): one sweep every 1400ms. */
    public static float barPhase(long elapsedMs) {
        return (elapsedMs % ANIM_MS) / (float) ANIM_MS;
    }

    /** True once the full approved duration has elapsed. */
    public static boolean finished(long elapsedMs) {
        return elapsedMs >= DURATION_MS;
    }
}
