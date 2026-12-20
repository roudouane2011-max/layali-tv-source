package dev.layali.tv;

/** Owner-approved splash fixtures (2026-12-15 literal Flutter design port). */
public class SplashTest {
    private static int pass, fail;

    private static void check(String name, boolean ok) {
        if (ok) { pass++; } else { fail++; System.out.println("FAIL " + name); }
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < 0.001f; }

    public static void main(String[] args) {
        // Approved timings exactly: 3000 total, 1400 anim, 600 fade-out.
        check("duration 3000", SplashMotion.DURATION_MS == 3000L);
        check("anim 1400", SplashMotion.ANIM_MS == 1400L);
        check("fade out 600", SplashMotion.FADE_OUT_MS == 600L);
        check("not finished at 2999", !SplashMotion.finished(2999L));
        check("finished at 3000", SplashMotion.finished(3000L));

        // Fade easeIn: 0 -> 1 over anim, quadratic midpoint 0.25.
        check("fade starts 0", near(SplashMotion.fadeAlpha(0L), 0f));
        check("fade mid easeIn", near(SplashMotion.fadeAlpha(700L), 0.25f));
        check("fade full at anim end", near(SplashMotion.fadeAlpha(1400L), 1f));
        check("fade stays full", near(SplashMotion.fadeAlpha(3000L), 1f));

        // Scale 0.85 -> 1.0 easeOutBack with slight overshoot, settles at 1.
        check("scale starts 0.85", near(SplashMotion.logoScale(0L), 0.85f));
        check("scale overshoots", SplashMotion.logoScale(980L) > 1.0f);
        check("scale settles 1", near(SplashMotion.logoScale(1400L), 1f));
        check("scale stays 1", near(SplashMotion.logoScale(3000L), 1f));
        boolean scaleBounded = true;
        for (long ms = 0; ms <= 3000; ms += 50) {
            float sc = SplashMotion.logoScale(ms);
            if (sc < 0.84f || sc > 1.02f) scaleBounded = false;
            float a = SplashMotion.fadeAlpha(ms);
            if (a < 0f || a > 1f) scaleBounded = false;
        }
        check("scale/alpha bounded", scaleBounded);

        // Indeterminate bar phase cycles every anim period.
        check("bar phase 0", near(SplashMotion.barPhase(0L), 0f));
        check("bar phase half", near(SplashMotion.barPhase(700L), 0.5f));
        check("bar phase wraps", near(SplashMotion.barPhase(1400L), 0f));

        // Approved composition assets + branch (2026-12-15).
        try {
            String sv = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                "app/src/main/java/dev/layali/tv/SplashView.java")), java.nio.charset.StandardCharsets.UTF_8);
            check("tv splash composition", sv.contains("R.drawable.splash_tv") && sv.contains("drawCover"));
            check("phone full identity", sv.contains("R.drawable.splash_phone") && sv.contains("drawContain"));
            check("live bar over baked", sv.contains("drawLiveBar"));
            check("splash assets exist",
                java.nio.file.Files.exists(java.nio.file.Paths.get("app/src/main/res/drawable-nodpi/splash_tv.jpg"))
                && java.nio.file.Files.exists(java.nio.file.Paths.get("app/src/main/res/drawable-nodpi/splash_phone.jpg"))
                && java.nio.file.Files.exists(java.nio.file.Paths.get("app/src/main/res/drawable-nodpi/tv_banner.jpg")));
        } catch (Exception e) { check("splash composition readable", false); }

        System.out.println("SplashTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
