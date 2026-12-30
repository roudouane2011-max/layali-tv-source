package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * Owner-approved splash, literal native port of the supplied Flutter design
 * (2026-12-15): deep crimson-purple gradient #0D0D0F -> #08090D, gold logo
 * 140dp fading in while scaling 0.85 -> 1.0 (easeOutBack, 1400ms), LAYALI
 * gold serif letter-spaced, IPTV PLAYER, ليالي IPTV, bottom gold linear
 * progress bar 160dp + «جاري التحميل... • Loading streams...», total 3000ms
 * then 600ms fade (EntryActivity). Canvas transforms/alpha only.
 */
public class SplashView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private Bitmap logo;
    private Bitmap splashTv;
    private Bitmap splashPhone;
    private final boolean tv;
    private LinearGradient gradient;
    private int gradientH = -1;
    private long startMs = SystemClock.uptimeMillis();
    private boolean running = true;

    public SplashView(Context c) {
        super(c);
        tv = UiAdaptive.isTV(c);
        try {
            logo = BitmapFactory.decodeResource(c.getResources(), R.drawable.layali_logo);
        } catch (Exception ignored) { logo = null; }
        // Owner-approved composition (2026-12-15): TV = recomposed landscape
        // identity (corner ornaments, crescent centre, name once); phone =
        // full original identity portrait. Crescent-only launcher icon/banner.
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            if (tv) splashTv = BitmapFactory.decodeResource(
                    c.getResources(), R.drawable.splash_tv, o);
            else splashPhone = BitmapFactory.decodeResource(
                    c.getResources(), R.drawable.splash_phone, o);
        } catch (Exception ignored) { splashTv = null; splashPhone = null; }
    }

    /** Draw bitmap cover (uniform scale, centre crop, never stretched). */
    private RectF drawCover(Canvas cv, Bitmap bmp, float w, float h, int alpha) {
        float scale = Math.max(w / bmp.getWidth(), h / bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        RectF dst = new RectF((w - dw) / 2f, (h - dh) / 2f,
                (w + dw) / 2f, (h + dh) / 2f);
        bitmapPaint.setAlpha(alpha);
        cv.drawBitmap(bmp, null, dst, bitmapPaint);
        return dst;
    }

    /** Draw bitmap contain (whole identity visible, gradient at the sides). */
    private RectF drawContain(Canvas cv, Bitmap bmp, float w, float h, int alpha) {
        float scale = Math.min(w / bmp.getWidth(), h / bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        RectF dst = new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
        bitmapPaint.setAlpha(alpha);
        cv.drawBitmap(bmp, null, dst, bitmapPaint);
        return dst;
    }

    /** Animated linear bar + label over the composition's baked bar zone. */
    private void drawLiveBar(Canvas cv, float cx, float barY, float barW, float d,
                             float alpha, long elapsed, int coverColor,
                             float coverTop, float coverBottom) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        // Baked bar/label erased from artwork assets: no cover rect
        // (solid patch showed as visible rectangle on TV, v1.24 proof).
        if (coverColor != 0) {
            paint.setColor(coverColor);
            paint.setAlpha((int) (255 * alpha));
            cv.drawRect(cx - barW * 0.62f, coverTop, cx + barW * 0.62f, coverBottom, paint);
        }
        float barH = Math.max(3f, barW * 0.028f);
        float barX = cx - barW / 2f;
        paint.setColor(DesignTokens.COLOR_FF12071F);
        paint.setAlpha((int) (255 * alpha));
        cv.drawRoundRect(new RectF(barX, barY, barX + barW, barY + barH), 4f * d, 4f * d, paint);
        float phase = SplashMotion.barPhase(elapsed);
        float segW = barW * 0.45f;
        float segX = barX - segW + phase * (barW + segW);
        cv.save();
        cv.clipRect(barX, barY, barX + barW, barY + barH);
        paint.setColor(Theme.GOLD);
        paint.setAlpha((int) (255 * alpha));
        cv.drawRoundRect(new RectF(segX, barY, segX + segW, barY + barH), 4f * d, 4f * d, paint);
        cv.restore();
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Theme.regular(getContext()));
        paint.setTextSize(11f * d);
        paint.setLetterSpacing(0.5f / 11f);
        paint.setColor(DesignTokens.ON_LIVE);
        paint.setAlpha((int) (255 * 0.65f * alpha));
        cv.drawText("Loading streams ... \u2022 \u062c\u0627\u0631\u064a \u0627\u0644\u062a\u062d\u0645\u064a\u0644..", cx,
                barY + barH + (14f + 11f) * d, paint);
        paint.setAlpha(255);
        paint.setLetterSpacing(0f);
    }

    /** Stop the frame loop (routing away or showing welcome). */
    public void stop() { running = false; }

    /** Restart the approved animation (e.g. sign-in pull on entry). */
    public void restart() {
        startMs = SystemClock.uptimeMillis();
        running = true;
        setVisibility(View.VISIBLE);
        invalidate();
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        long elapsed = SystemClock.uptimeMillis() - startMs;

        // Gradient background (cached shader, rebuilt only on height change).
        if (gradient == null || gradientH != (int) h) {
            gradient = new LinearGradient(0, 0, 0, h,
                    DesignTokens.COLOR_FF190B2D, DesignTokens.BG, Shader.TileMode.CLAMP);
            gradientH = (int) h;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(gradient);
        paint.setAlpha(255);
        cv.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        float alpha = SplashMotion.fadeAlpha(elapsed);
        float scale = SplashMotion.logoScale(elapsed);
        float cx = w / 2f;

        // Approved composition branch: name appears once (in the artwork),
        // corner ornaments on TV, full identity on phone, live linear bar.
        if (tv && splashTv != null) {
            RectF dst = drawCover(cv, splashTv, w, h, (int) (255 * alpha));
            // Live bar exactly where the approved model bakes it (erased
            // from the plate): y 81.3%, width 43.2% of the plate.
            drawLiveBar(cv, cx, dst.top + dst.height() * 0.813f,
                    dst.width() * 0.432f, d, alpha, elapsed,
                    0, dst.top + dst.height() * 0.79f,
                    dst.top + dst.height() * 0.90f);
            if (running && !SplashMotion.finished(elapsed)) postInvalidateOnAnimation();
            return;
        }
        if (!tv && splashPhone != null) {
            RectF dst = drawContain(cv, splashPhone, w, h, (int) (255 * alpha));
            float barY = dst.top + dst.height() * 0.66f;
            drawLiveBar(cv, cx, barY, dst.width() * 0.72f, d, alpha, elapsed,
                    0, dst.top + dst.height() * 0.64f,
                    dst.top + dst.height() * 0.74f);
            if (running && !SplashMotion.finished(elapsed)) postInvalidateOnAnimation();
            return;
        }

        // Column: logo 140 + 28 + LAYALI 34 + 6 + IPTV PLAYER 14 + 10 + ليالي 16.
        float colH = (140f + 28f + 40f + 6f + 18f + 10f + 22f) * d;
        float barZone = (40f + 16f + 14f + 4f) * d;
        float top = Math.max(0f, (h - barZone - colH) / 2f);

        cv.save();
        cv.translate(cx, top + colH / 2f);
        cv.scale(scale, scale);
        cv.translate(-cx, -(top + colH / 2f));

        float y = top;
        if (logo != null) {
            float s = 140f * d;
            bitmapPaint.setAlpha((int) (255 * alpha));
            cv.drawBitmap(logo, null,
                    new RectF(cx - s / 2f, y, cx + s / 2f, y + s), bitmapPaint);
        }
        y += (140f + 28f) * d;

        paint.setTextAlign(Paint.Align.CENTER);
        // LAYALI — gold serif, letterSpacing 6, 34sp bold.
        paint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        paint.setTextSize(34f * d);
        paint.setLetterSpacing(6f / 34f);
        paint.setColor(DesignTokens.COLOR_FFFFD97A);
        paint.setAlpha((int) (255 * alpha));
        y += 34f * d;
        cv.drawText("LAYALI", cx, y, paint);
        // IPTV PLAYER — white70, letterSpacing 4, 14sp semibold.
        paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        paint.setTextSize(14f * d);
        paint.setLetterSpacing(4f / 14f);
        paint.setColor(DesignTokens.ON_LIVE);
        paint.setAlpha((int) (255 * 0.70f * alpha));
        y += (6f + 14f) * d;
        cv.drawText("IPTV PLAYER", cx, y, paint);
        // ليالي IPTV — gold, 16sp.
        paint.setTypeface(Theme.bold(getContext()));
        paint.setTextSize(16f * d);
        paint.setLetterSpacing(0f);
        paint.setColor(DesignTokens.COLOR_FFF6CC6C);
        paint.setAlpha((int) (255 * alpha));
        y += (10f + 16f) * d;
        cv.drawText("ليالي IPTV", cx, y, paint);
        cv.restore();

        // Bottom linear progress bar: 160dp x 3.5dp, radius 4, track #262626,
        // gold indeterminate sweep (Flutter LinearProgressIndicator, no value).
        float barW = 160f * d, barH = Math.max(2f, 3.5f * d);
        float barX = cx - barW / 2f;
        float barY = h - (40f + 16f + 14f) * d - barH;
        paint.setColor(DesignTokens.COLOR_FF12071F);
        paint.setAlpha((int) (255 * alpha));
        cv.drawRoundRect(new RectF(barX, barY, barX + barW, barY + barH),
                4f * d, 4f * d, paint);
        float phase = SplashMotion.barPhase(elapsed);
        float segW = barW * 0.45f;
        float segX = barX - segW + phase * (barW + segW);
        cv.save();
        cv.clipRect(barX, barY, barX + barW, barY + barH);
        paint.setColor(DesignTokens.COLOR_FFFFD97A);
        paint.setAlpha((int) (255 * alpha));
        cv.drawRoundRect(new RectF(segX, barY, segX + segW, barY + barH),
                4f * d, 4f * d, paint);
        cv.restore();

        // Loading label: white 50%, 11sp.
        paint.setTypeface(Theme.regular(getContext()));
        paint.setTextSize(11f * d);
        paint.setLetterSpacing(0.5f / 11f);
        paint.setColor(DesignTokens.ON_LIVE);
        paint.setAlpha((int) (255 * 0.5f * alpha));
        cv.drawText("Loading streams ... \u2022 \u062c\u0627\u0631\u064a \u0627\u0644\u062a\u062d\u0645\u064a\u0644..", cx,
                barY + barH + (14f + 11f) * d, paint);
        paint.setAlpha(255);
        paint.setLetterSpacing(0f);

        if (running && !SplashMotion.finished(elapsed)) postInvalidateOnAnimation();
    }
}
