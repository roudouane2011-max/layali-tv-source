package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Placeholder grid shown while the first page of a catalogue loads (U1).
 *
 * Geometry comes from SkeletonPolicy so the placeholders match the real
 * poster cards (2:3), which is the point: the layout must not jump when
 * the titles arrive. One animator pulses the whole grid's alpha (per-tile
 * animators are what make cheap TV boxes miss frames).
 *
 * Accessibility: the tiles are decorative (NO for a11y); the caption is
 * the only spoken thing, and A11y.announce fires once on show.
 */
public final class SkeletonGrid extends LinearLayout {
    private final TextView caption;
    private final GridLayout grid;
    private ObjectAnimator pulse;

    public SkeletonGrid(Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        setGravity(Gravity.TOP);
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setVisibility(View.GONE);
        setClipChildren(false);
        setClipToPadding(false);

        caption = Theme.text(ctx, ctx.getString(R.string.state_loading),
                13, Theme.MUTED, false);
        caption.setIncludeFontPadding(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        clp.setMarginStart(Theme.dp(ctx, 6));
        clp.bottomMargin = Theme.dp(ctx, 10);
        addView(caption, clp);

        grid = new GridLayout(ctx);
        grid.setColumnCount(SkeletonPolicy.COLUMNS);
        grid.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        grid.setClipChildren(false);
        addView(grid, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    /** Rebuild and show {@code tiles} placeholders (clamped by the policy). */
    public void show(int tiles) {
        int n = Math.max(SkeletonPolicy.MIN_TILES,
                Math.min(SkeletonPolicy.MAX_TILES, tiles));
        grid.removeAllViews();
        grid.setColumnCount(n); // exactly one row
        boolean tv = UiAdaptive.isTV(getContext());
        int w = Theme.dp(getContext(), SkeletonPolicy.tileWidthDp(tv));
        int h = Theme.dp(getContext(), SkeletonPolicy.tileHeightDp(tv));
        int gap = Theme.dp(getContext(), tv ? 8 : 6);
        for (int i = 0; i < n; i++) {
            View tile = new View(getContext());
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(Theme.dp(getContext(), 10));
            // Neutral grey, not gold: a placeholder must read as "not
            // content yet". SURFACE_HI is 12% gold and all but vanishes
            // on #12071F.
            bg.setColor(DesignTokens.COLOR_FF12071F);
            tile.setBackground(bg);
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED, 1f),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = w;
            lp.height = h;
            lp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
            grid.addView(tile, lp);
        }
        setVisibility(View.VISIBLE);
        startPulse();
        A11y.announce(this, caption.getText());
    }

    public void hide() {
        stopPulse();
        grid.removeAllViews();
        setVisibility(View.GONE);
    }

    private void startPulse() {
        stopPulse();
        try {
            pulse = ObjectAnimator.ofFloat(grid, View.ALPHA,
                    SkeletonPolicy.ALPHA_MAX, SkeletonPolicy.ALPHA_MIN);
            pulse.setDuration(SkeletonPolicy.PULSE_MS);
            pulse.setRepeatMode(ObjectAnimator.REVERSE);
            pulse.setRepeatCount(ObjectAnimator.INFINITE);
            pulse.start();
        } catch (Throwable ignored) {
            // animation is cosmetic: a static skeleton is still correct
            grid.setAlpha(SkeletonPolicy.ALPHA_MAX);
        }
    }

    private void stopPulse() {
        try {
            if (pulse != null) {
                pulse.cancel();
                pulse = null;
            }
            grid.setAlpha(SkeletonPolicy.ALPHA_MAX);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopPulse();
        super.onDetachedFromWindow();
    }
}
