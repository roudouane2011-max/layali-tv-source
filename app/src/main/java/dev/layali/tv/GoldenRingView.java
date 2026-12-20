package dev.layali.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * Animated golden rotating ring around the FOCUSED poster/logo only
 * (owner final plan 2026-12-15): the sole selection indicator on
 * Live/Movies/Series cards — no background highlight, border container
 * or fill. The ring sits in padding OUTSIDE the artwork (overlay extends
 * beyond the plate), never clips or overlaps it. Lightweight: one arc
 * redraw per frame, only while focused.
 */
public class GoldenRingView extends View {
    private final Paint faint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bright = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float stroke;
    private final float radius;
    private boolean active;
    private long activeSinceMs;

    public GoldenRingView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        stroke = 3.5f * d;
        radius = 18f * d;
        faint.setStyle(Paint.Style.STROKE);
        faint.setStrokeWidth(stroke);
        faint.setColor(Theme.GOLD);
        faint.setAlpha(120);
        bright.setStyle(Paint.Style.STROKE);
        bright.setStrokeWidth(stroke);
        bright.setStrokeCap(Paint.Cap.ROUND);
        bright.setColor(Theme.GOLD);
        setVisibility(INVISIBLE);
        setClickable(false);
        setFocusable(false);
    }

    public void setActive(boolean on) {
        if (on && !active) activeSinceMs = SystemClock.uptimeMillis();
        active = on;
        setVisibility(on ? VISIBLE : INVISIBLE);
        if (on) postInvalidateOnAnimation();
    }

    @Override protected void onDetachedFromWindow() {
        active = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        if (!active) return;
        float inset = stroke / 2f + 1f;
        RectF r = new RectF(inset, inset, getWidth() - inset, getHeight() - inset);
        if (r.width() <= 0 || r.height() <= 0) return;
        cv.drawRoundRect(r, radius, radius, faint);
        // Rotating bright arc segment travelling around the rounded rect.
        Path path = new Path();
        path.addRoundRect(r, radius, radius, Path.Direction.CW);
        PathMeasure pm = new PathMeasure(path, false);
        float len = pm.getLength();
        float seg = len * 0.28f;
        float start = (SystemClock.uptimeMillis() % 2400L) / 2400f * len;
        Path arc = new Path();
        if (start + seg <= len) {
            pm.getSegment(start, start + seg, arc, true);
        } else {
            pm.getSegment(start, len, arc, true);
            Path rest = new Path();
            pm.getSegment(0, start + seg - len, rest, true);
            arc.addPath(rest);
        }
        cv.drawPath(arc, bright);
        // Memory/CPU budget: animate one sweep, then stay as a static
        // visible gold ring. Perpetual invalidate kept the GPU/main
        // thread busy forever on an idle Live screen.
        if (SystemClock.uptimeMillis() - activeSinceMs < 2400L)
            postInvalidateOnAnimation();
    }
}
