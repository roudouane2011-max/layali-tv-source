package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Drawn stadium scene for the top-match Hero slide: our own artwork
 * (no licensed photo, no trademark logos). Deep-green pitch in
 * perspective, floodlight glow, stands with crowd specks and gold
 * confetti — the scene IS the background (owner: no black, no purple).
 * Static draw, zero per-frame cost on low-end TV boxes.
 */
public final class StadiumSceneView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String initials1 = "", initials2 = "";
    private String name1 = "", name2 = "";
    private String leagueMono = "", leagueLabel = "";
    // Reference composition geometry (fractions of w/h), shared with
    // CinematicHeroView so loaded crest ImageViews sit exactly where
    // the drawn fallback shields would be.
    public static final float CREST_CY = 0.27f;
    public static final float CREST_DX = 0.215f;   // from centre
    public static final float LEAGUE_CY = 0.135f;
    public static float crestSize(int w, int h) {
        return Math.min(w * 0.19f, h * 0.31f);
    }
    public static float leagueSize(int w, int h) {
        return Math.min(w * 0.08f, h * 0.13f);
    }
    private boolean crest1Loaded, crest2Loaded, leagueLoaded;
    // Model A «ليلة الملعب» (owner approved 2026-12-19): the premium
    // night-stadium photo is the background; this view draws ONLY the
    // foreground composition (crests/trophy/VS/names) over it.
    private boolean compositionOnly;
    public void setCompositionOnly(boolean v) { compositionOnly = v; invalidate(); }
    private boolean rtl;

    /** Loaded artwork replaces the drawn fallback for that slot. */
    public void setCrestLoaded(int slot, boolean loaded) {
        if (slot == 0) crest1Loaded = loaded;
        else if (slot == 1) crest2Loaded = loaded;
        else leagueLoaded = loaded;
        invalidate();
    }

    public StadiumSceneView(Context c) {
        super(c);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setTeams(String team1, String team2) {
        setMatch(team1, team2, team1, team2, "", "");
    }

    /** Center match-poster composition: shield x shield with team
     *  names, league emblem between/above them. All drawn — initials
     *  shields and a monogram emblem, no trademark logo files. */
    public void setMatch(String team1, String team2,
                         String display1, String display2,
                         String leagueCode, String leagueName) {
        initials1 = MatchPolicy.initials(team1);
        initials2 = MatchPolicy.initials(team2);
        name1 = display1 == null ? "" : display1;
        name2 = display2 == null ? "" : display2;
        leagueLabel = leagueName == null ? "" : leagueName;
        crest1Loaded = crest2Loaded = leagueLoaded = false;
        rtl = UiAdaptive.isRtl(getContext());
        switch (leagueCode == null ? "" : leagueCode) {
            case "en.1": leagueMono = "PL"; break;
            case "es.1": leagueMono = "LL"; break;
            case "de.1": leagueMono = "BL"; break;
            case "it.1": leagueMono = "SA"; break;
            case "fr.1": leagueMono = "L1"; break;
            default: leagueMono = ""; break;
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float horizon = h * 0.60f;
        if (!compositionOnly) {

        // Cinematic night stadium (owner 2026-12-17: previous drawn
        // background was poor). Black-gold identity: near-black sky,
        // tiered bowl arcs, gold LED ring, floodlight beams, reflective
        // pitch, vignette. Static draw, zero per-frame cost.
        p.setShader(new LinearGradient(0, 0, 0, horizon,
                new int[]{DesignTokens.COLOR_FF030507, DesignTokens.BG, DesignTokens.COLOR_FF1D0E34},
                null, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, horizon, p);
        p.setShader(null);
        // star/particle field
        long seed = 424242L;
        for (int i = 0; i < 180; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float x = ((seed >>> 16) % 10000) / 10000f * w;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float y = ((seed >>> 16) % 10000) / 10000f * horizon * 0.55f;
            p.setColor(i % 4 == 0 ? DesignTokens.COLOR_99FFD97A : DesignTokens.COLOR_55FFFFFF);
            cv.drawCircle(x, y, Math.max(1f, w * 0.0008f), p);
        }
        // Tiered stands: three curved bands (arcs) with crowd specks,
        // darker with depth, gold trim on the roof rim.
        float bowlCx = w * 0.5f, bowlCy = horizon * 1.55f;
        int[] tierCol = {DesignTokens.COLOR_FF2A154C, DesignTokens.COLOR_FF2A164D, DesignTokens.COLOR_FF2A164D};
        for (int t = 0; t < 3; t++) {
            float rx = w * (0.72f - t * 0.055f);
            float ry = horizon * (1.28f - t * 0.14f);
            p.setColor(tierCol[t]);
            cv.drawOval(bowlCx - rx, bowlCy - ry, bowlCx + rx, bowlCy + ry, p);
        }
        seed = 1234567L;
        for (int i = 0; i < 1600; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float ang = 3.35f + ((seed >>> 16) % 10000) / 10000f * 2.72f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float rr = 0.80f + ((seed >>> 16) % 10000) / 10000f * 0.20f;
            float x = bowlCx + (float) Math.cos(ang) * w * 0.72f * rr;
            float y = bowlCy + (float) Math.sin(ang) * horizon * 1.28f * rr;
            if (y > horizon) continue;
            int pick = (int) ((seed >>> 8) % 6);
            p.setColor(pick == 0 ? DesignTokens.COLOR_B3EFC362 : pick == 1 ? DesignTokens.COLOR_80BD811A
                    : pick == 2 ? DesignTokens.COLOR_66C0392B : DesignTokens.COLOR_4D9DB8A6);
            cv.drawCircle(x, y, Math.max(1.1f, w * 0.001f), p);
        }
        // Roof rim + gold LED ring along the bowl lip.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(3f, h * 0.006f));
        p.setColor(DesignTokens.GOLD);
        cv.drawArc(new android.graphics.RectF(bowlCx - w * 0.72f,
                bowlCy - horizon * 1.28f, bowlCx + w * 0.72f,
                bowlCy + horizon * 1.28f), 195f, 150f, false, p);
        p.setStrokeWidth(Math.max(1.5f, h * 0.003f));
        p.setColor(DesignTokens.COLOR_66FFD97A);
        cv.drawArc(new android.graphics.RectF(bowlCx - w * 0.665f,
                bowlCy - horizon * 1.14f, bowlCx + w * 0.665f,
                bowlCy + horizon * 1.14f), 198f, 144f, false, p);
        p.setStyle(Paint.Style.FILL);
        // LED advertising band at the pitch edge.
        p.setShader(new LinearGradient(0, horizon * 0.94f, 0, horizon,
                new int[]{DesignTokens.COLOR_FF241241, DesignTokens.COLOR_FF190B2D}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, horizon * 0.94f, w, horizon, p);
        p.setShader(null);
        p.setColor(DesignTokens.GOLD);
        cv.drawRect(0, horizon * 0.94f, w, horizon * 0.94f + Math.max(2f, h * 0.003f), p);

        // Floodlights: two corner towers + beams (cinematic, not flat).
        float[] fx = {0.06f, 0.94f};
        for (float f : fx) {
            float cx = w * f, cy = horizon * 0.16f;
            float r = w * 0.20f;
            p.setShader(new RadialGradient(cx, cy, r,
                    new int[]{DesignTokens.COLOR_F2FFD97A, DesignTokens.COLOR_55FFD97A, DesignTokens.COLOR_00FFD97A},
                    null, Shader.TileMode.CLAMP));
            cv.drawCircle(cx, cy, r, p);
            p.setShader(null);
            // lamp cluster
            for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                p.setColor(DesignTokens.COLOR_FFF59E0B);
                cv.drawCircle(cx + a * w * 0.012f, cy + b * h * 0.016f,
                        Math.max(2.5f, w * 0.004f), p);
            }
            Path cone = new Path();
            cone.moveTo(cx, cy);
            cone.lineTo(w * (f < 0.5f ? 0.18f : 0.82f), h);
            cone.lineTo(w * (f < 0.5f ? 0.62f : 0.38f), h);
            cone.close();
            p.setShader(new LinearGradient(cx, cy, w * 0.5f, h,
                    new int[]{DesignTokens.COLOR_2EFFD97A, DesignTokens.COLOR_00FFD97A}, null, Shader.TileMode.CLAMP));
            cv.drawPath(cone, p);
            p.setShader(null);
        }

        // Reflective pitch: deep green gradient + perspective stripes.
        p.setShader(new LinearGradient(0, horizon, 0, h,
                new int[]{DesignTokens.COLOR_FF174A2A, DesignTokens.COLOR_FF0F3D22, DesignTokens.COLOR_FFD8C7F2},
                null, Shader.TileMode.CLAMP));
        cv.drawRect(0, horizon, w, h, p);
        p.setShader(null);
        int stripes = 12;
        for (int i = 0; i < stripes; i++) {
            float t0 = i / (float) stripes, t1 = (i + 1) / (float) stripes;
            float topX0 = w * (0.5f + (t0 - 0.5f) * 0.66f);
            float topX1 = w * (0.5f + (t1 - 0.5f) * 0.66f);
            Path stripe = new Path();
            stripe.moveTo(topX0, horizon);
            stripe.lineTo(topX1, horizon);
            stripe.lineTo(w * t1, h);
            stripe.lineTo(w * t0, h);
            stripe.close();
            p.setColor(i % 2 == 0 ? DesignTokens.COLOR_221B6B3A : DesignTokens.COLOR_220A2E1E);
            cv.drawPath(stripe, p);
        }
        // Centre sheen + vignette for cinema depth.
        p.setShader(new RadialGradient(w * 0.5f, h * 0.78f, w * 0.55f,
                new int[]{DesignTokens.COLOR_26FFD97A, DesignTokens.COLOR_0012071F}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, horizon, w, h, p);
        p.setShader(new RadialGradient(w * 0.5f, h * 0.5f, w * 0.72f,
                new int[]{DesignTokens.COLOR_0012071F, DesignTokens.COLOR_8C12071F}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, p);
        p.setShader(null);

        // Pitch lines, subtle so text/crests stay readable.
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, h * 0.004f));
        p.setColor(DesignTokens.COLOR_4DFFFFFF);
        cv.drawLine(w * 0.5f, horizon, w * 0.5f, h, p);
        float cyC = horizon + (h - horizon) * 0.46f;
        cv.drawOval(w * 0.5f - w * 0.115f, cyC - h * 0.08f,
                w * 0.5f + w * 0.115f, cyC + h * 0.08f, p);
        p.setStyle(Paint.Style.FILL);
        cv.drawCircle(w * 0.5f, cyC, Math.max(3f, h * 0.006f), p);
        p.setStyle(Paint.Style.STROKE);
        drawBox(cv, w, h, horizon, true);
        drawBox(cv, w, h, horizon, false);
        p.setStyle(Paint.Style.FILL);

        // Sparse gold confetti, restrained.
        seed = 987654321L;
        for (int i = 0; i < 70; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float x = ((seed >>> 16) % 10000) / 10000f * w;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            float y = ((seed >>> 16) % 10000) / 10000f * h * 0.6f;
            p.setColor(i % 3 == 0 ? DesignTokens.COLOR_CCEFC362 : DesignTokens.COLOR_99FFD97A);
            float s = Math.max(2f, w * 0.0018f);
            cv.save();
            cv.rotate((seed >>> 8) % 70 - 35, x, y);
            cv.drawRect(x - s, y - s * 0.4f, x + s, y + s * 0.4f, p);
            cv.restore();
        }

        }
        // Reference match composition (v1.62): big crests left/right
        // (team1 on the reading-start side: right in RTL Arabic),
        // drawn golden trophy centre, league logo above the trophy,
        // gold VS under it, team names under the crests. Loaded crest
        // artwork (ImageLoader, our API) replaces the drawn initial
        // shield per slot; a failed load keeps the shield.
        if (!initials1.isEmpty() && !initials2.isEmpty()) {
            float cy = h * CREST_CY;
            float size = crestSize(w, h);
            float x1 = w * (rtl ? 0.5f + CREST_DX : 0.5f - CREST_DX);
            float x2 = w * (rtl ? 0.5f - CREST_DX : 0.5f + CREST_DX);
            // soft glow behind the composition
            p.setShader(new RadialGradient(w * 0.5f, cy, w * 0.36f,
                    new int[]{DesignTokens.COLOR_38FFD97A, DesignTokens.COLOR_00FFD97A}, null,
                    Shader.TileMode.CLAMP));
            cv.drawCircle(w * 0.5f, cy, w * 0.36f, p);
            p.setShader(null);
            if (!crest1Loaded)
                drawShield(cv, x1, cy, size, size * 1.12f,
                        initials1, DesignTokens.COLOR_FF8E2323, DesignTokens.COLOR_FF5E1414);
            if (!crest2Loaded)
                drawShield(cv, x2, cy, size, size * 1.12f,
                        initials2, DesignTokens.COLOR_FFD8C7F2, DesignTokens.COLOR_FFD8C7F2);
            float nameY = cy + size * 0.56f + h * 0.038f;
            drawTeamName(cv, x1, nameY, w * 0.30f, name1);
            drawTeamName(cv, x2, nameY, w * 0.30f, name2);
            // league logo above the centre (drawn emblem = fallback)
            if (!leagueLoaded)
                drawLeagueEmblem(cv, w * 0.5f, h * LEAGUE_CY,
                        leagueSize(w, h) / 2f);
            // Owner 2026-12-19: the drawn trophy is removed (it looked
            // cartoonish over the stadium photo). League emblem and the
            // gold VS stay as the centre composition.
            // gold VS aligned with the team names
            p.setStyle(Paint.Style.FILL);
            p.setColor(DesignTokens.GOLD);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Theme.bold(getContext()));
            p.setTextSize(h * 0.045f);
            p.setShadowLayer(h * 0.008f, 0, h * 0.003f, DesignTokens.COLOR_CC12071F);
            cv.drawText("VS", w * 0.5f, nameY, p);
            p.clearShadowLayer();
        }
    }

    private void drawBox(Canvas cv, int w, int h, float horizon, boolean left) {
        float dir = left ? 1f : -1f;
        float edgeX = left ? 0f : w;
        float innerTop = edgeX + dir * w * 0.16f;
        float innerBot = edgeX + dir * w * 0.24f;
        float yTop = horizon + (h - horizon) * 0.10f;
        float yBot = horizon + (h - horizon) * 0.78f;
        Path box = new Path();
        box.moveTo(edgeX, yTop);
        box.lineTo(innerTop, yTop + (h - horizon) * 0.04f);
        box.lineTo(innerBot, yBot);
        box.lineTo(edgeX, yBot + (h - horizon) * 0.10f);
        cv.drawPath(box, p);
    }

    private void drawShield(Canvas cv, float cx, float cy, float sw, float sh,
                            String initials, int fillTop, int fillBottom) {
        Path shield = new Path();
        float l = cx - sw / 2f, r = cx + sw / 2f;
        float t = cy - sh / 2f, b = cy + sh / 2f;
        shield.moveTo(l, t + sh * 0.06f);
        shield.quadTo(cx, t - sh * 0.05f, r, t + sh * 0.06f);
        shield.lineTo(r, cy + sh * 0.08f);
        shield.quadTo(r, b - sh * 0.16f, cx, b);
        shield.quadTo(l, b - sh * 0.16f, l, cy + sh * 0.08f);
        shield.close();
        // shadow + gradient fill + gold rim
        cv.save();
        cv.translate(0, sh * 0.035f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(DesignTokens.COLOR_6612071F);
        cv.drawPath(shield, p);
        cv.restore();
        p.setShader(new LinearGradient(0, t, 0, b,
                new int[]{fillTop, fillBottom}, null, Shader.TileMode.CLAMP));
        cv.drawPath(shield, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(3f, sw * 0.035f));
        p.setColor(DesignTokens.GOLD);
        cv.drawPath(shield, p);
        // inner rim
        cv.save();
        cv.scale(0.86f, 0.88f, cx, cy);
        p.setStrokeWidth(Math.max(1.5f, sw * 0.016f));
        p.setColor(DesignTokens.COLOR_99FFD97A);
        cv.drawPath(shield, p);
        cv.restore();
        p.setStyle(Paint.Style.FILL);
        // star + initials
        p.setColor(DesignTokens.GOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Theme.bold(getContext()));
        p.setTextSize(sh * 0.16f);
        cv.drawText("\u2605", cx, t + sh * 0.24f, p);
        p.setColor(DesignTokens.ON_LIVE);
        p.setTextSize(sh * 0.34f);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(initials, cx,
                cy + sh * 0.10f - (fm.ascent + fm.descent) / 2f, p);
    }

    private void drawTeamName(Canvas cv, float cx, float y, float maxW,
                              String name) {
        if (name == null || name.isEmpty()) return;
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Theme.bold(getContext()));
        p.setTextAlign(Paint.Align.CENTER);
        float size = getHeight() * 0.036f;
        p.setTextSize(size);
        while (p.measureText(name) > maxW && size > 10f) {
            size *= 0.92f;
            p.setTextSize(size);
        }
        p.setColor(DesignTokens.ON_LIVE);
        p.setShadowLayer(getHeight() * 0.007f, 0,
                getHeight() * 0.003f, DesignTokens.COLOR_DD12071F);
        cv.drawText(name, cx, y, p);
        p.clearShadowLayer();
    }

    /** Drawn league emblem: gold double ring + monogram + name pill,
     *  centered between/above the two shields. No trademark files. */
    private void drawLeagueEmblem(Canvas cv, float cx, float cy, float r) {
        if (leagueMono.isEmpty() && leagueLabel.isEmpty()) return;
        p.setStyle(Paint.Style.FILL);
        p.setColor(DesignTokens.COLOR_5912071F);
        cv.drawCircle(cx, cy + r * 0.10f, r, p);
        p.setShader(new RadialGradient(cx, cy - r * 0.3f, r * 1.3f,
                new int[]{DesignTokens.COLOR_FF1B6B3A, DesignTokens.COLOR_FF0A2E1E}, null, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(3f, r * 0.09f));
        p.setColor(DesignTokens.GOLD);
        cv.drawCircle(cx, cy, r, p);
        p.setStrokeWidth(Math.max(1.5f, r * 0.04f));
        p.setColor(DesignTokens.COLOR_CCFFD97A);
        cv.drawCircle(cx, cy, r * 0.82f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(DesignTokens.GOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Theme.bold(getContext()));
        p.setTextSize(r * 0.62f);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(leagueMono, cx, cy - (fm.ascent + fm.descent) / 2f, p);
        // small crown star above the ring
        p.setTextSize(r * 0.42f);
        cv.drawText("\u2605", cx, cy - r * 1.12f, p);
        if (!leagueLabel.isEmpty()) {
            float size = r * 0.44f;
            p.setTextSize(size);
            float tw = p.measureText(leagueLabel);
            float padX = r * 0.42f, pillH = size * 1.9f;
            float pillY = cy + r * 1.18f;
            p.setColor(DesignTokens.COLOR_B30A2E1E);
            android.graphics.RectF pill = new android.graphics.RectF(
                    cx - tw / 2f - padX, pillY,
                    cx + tw / 2f + padX, pillY + pillH);
            cv.drawRoundRect(pill, pillH / 2f, pillH / 2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, r * 0.035f));
            p.setColor(DesignTokens.COLOR_99EFC362);
            cv.drawRoundRect(pill, pillH / 2f, pillH / 2f, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(DesignTokens.COLOR_FFF59E0B);
            Paint.FontMetrics fm2 = p.getFontMetrics();
            cv.drawText(leagueLabel, cx,
                    pillY + pillH / 2f - (fm2.ascent + fm2.descent) / 2f, p);
        }
    }

    private void drawCrest(Canvas cv, float cx, float cy, float r,
                           String initials, int fill) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(DesignTokens.COLOR_5912071F);
        cv.drawCircle(cx, cy + r * 0.08f, r, p);
        p.setColor(fill);
        cv.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, r * 0.07f));
        p.setColor(DesignTokens.GOLD);
        cv.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(DesignTokens.ON_LIVE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Theme.bold(getContext()));
        p.setTextSize(r * 0.78f);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(initials, cx, cy - (fm.ascent + fm.descent) / 2f, p);
    }
}
