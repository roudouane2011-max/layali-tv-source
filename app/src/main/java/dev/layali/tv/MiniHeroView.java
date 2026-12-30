package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Movies/Series Hero (owner order 2026-12-17): 100% full screen like
 * Home — fixed layer behind the transparent top bar, category chips
 * and poster grid below the fold scroll over it. Shows the featured title of
 * the current category and calmly follows the focused poster after a
 * short settle. No buttons and no focus stops — OK on a poster keeps
 * its existing meaning. No duplicate floating poster: a real TMDB
 * backdrop fills the scene; without one the provider poster is enlarged
 * as the honest fallback. Purple gradient only, never black.
 */
public final class MiniHeroView extends FrameLayout {
    private final ImageView backdrop;
    private final ImageView backdropFade;
    private final View shade;
    private final TextView title;
    private final TextView meta;
    private final TextView desc;
    private String shownUrl = "";
    private boolean backdropProven;
    private boolean provenAllowed; // caller proved a REAL backdrop
    private float desiredTextAlpha = 1f;
    private String shownKey = "";
    private int loadAttempts;
    private final android.os.Handler retryH =
            new android.os.Handler(android.os.Looper.getMainLooper());

    public MiniHeroView(Context context) {
        super(context);
        setFocusable(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{DesignTokens.COLOR_FF241241, DesignTokens.COLOR_FF22113E, DesignTokens.BG});
        setBackground(base);

        backdrop = new ImageView(context);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(backdrop, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        backdropFade = new ImageView(context);
        backdropFade.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropFade.setAlpha(0f);
        backdropFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(backdropFade, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        shade = new View(context);
        shade.setBackground(buildShade(context));
        addView(shade, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL); // info over the scene, Hero-style, not a bottom strip
        int pad = Theme.dp(context, 48);
        content.setPadding(pad, Theme.dp(context, 40), pad,
                Theme.dp(context, UiAdaptive.isTV(context) ? 300 : 14));
        // Text column is the reading-start half; the scene stays visible.
        // Width must be real in the LayoutParams: a MATCH_PARENT measure
        // squeezed by manual layout pushed RTL text off-screen.
        int cw = Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.52f);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                cw, LayoutParams.MATCH_PARENT, Gravity.CENTER_VERTICAL | Gravity.START);
        addView(content, clp);
        title = Theme.text(context, "", 34, Theme.TEXT, true);
        title.setIncludeFontPadding(true); // Cairo descenders (1.92x)
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setShadowLayer(Theme.dp(context, 8), 0, Theme.dp(context, 2), DesignTokens.COLOR_CC12071F);
        content.addView(title, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        meta = Theme.text(context, "", 13, DesignTokens.TEXT, true);
        meta.setMaxLines(1);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Theme.dp(context, 4);
        content.addView(meta, mlp);
        desc = Theme.text(context, "", 13, DesignTokens.TEXT, false);
        desc.setMaxLines(3);
        desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
        desc.setLineSpacing(0, 1.4f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Theme.dp(context, 5);
        content.addView(desc, dlp);
        // Constrain text width to the start half via right/left padding
        // applied in onLayout (direction-aware).
        this.content = content;
    }

    private final LinearLayout content;

    private LayerDrawable buildShade(Context c) {
        boolean rtl = UiAdaptive.isRtl(c);
        GradientDrawable side = new GradientDrawable(
                rtl ? GradientDrawable.Orientation.RIGHT_LEFT
                        : GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{DesignTokens.COLOR_CC2A154C, DesignTokens.COLOR_592A154C, DesignTokens.COLOR_002A154C, DesignTokens.COLOR_002A154C});
        GradientDrawable bottom = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{DesignTokens.COLOR_992A154C, DesignTokens.COLOR_1A2A154C, DesignTokens.COLOR_002A154C});
        GradientDrawable top = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{DesignTokens.COLOR_80F3EAFF, DesignTokens.COLOR_00F3EAFF});
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{side, bottom, top});
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int w = r - l, h = b - t;
        if (w <= 0 || h <= 0) return;
        backdrop.layout(0, 0, w, h);
        backdropFade.layout(0, 0, w, h);
        shade.layout(0, 0, w, h);
        // content positioned by its FrameLayout params (BOTTOM|START).
    }

    public String shownKey() { return shownKey; }

    /** Hero text fades out while chips/grid scroll over the scene. */
    public boolean isBackdropProven() { return backdropProven; }

    public void setTextAlpha(float alpha) {
        desiredTextAlpha = Math.max(0f, Math.min(1f, alpha));
        applyTextAlpha();
    }

    private void applyTextAlpha() {
        // Owner 2026-12-18: category/sort rows rode over the Hero
        // description because the fade was gated on a proven backdrop.
        // Scrolling means rows cover the text zone: fade always; the
        // backdrop/gradient scene itself stays (never black).
        content.setAlpha(desiredTextAlpha);
    }

    /** Unconditional resume reset (Never Black). */
    public void resetVisibility() {
        desiredTextAlpha = 1f;
        animate().cancel();
        content.animate().cancel();
        backdrop.animate().cancel();
        backdropFade.animate().cancel();
        setAlpha(1f);
        setVisibility(View.VISIBLE);
        content.setAlpha(1f);
        content.setVisibility(View.VISIBLE);
        backdrop.setVisibility(View.VISIBLE);
        backdrop.setAlpha(1f);
        shade.setVisibility(View.VISIBLE);
        invalidate();
    }

    /**
     * Bind a featured/focused title. Provider poster shows instantly as
     * the enlarged fallback; a confident TMDB match upgrades to the real
     * backdrop + overview in place (caller rebinds with meta).
     */
    /** Legacy bind: artwork may be a poster/logo fallback, so it is
     *  shown but NEVER proven — scene-only text fade stays blocked.
     *  Callers with a real TMDB backdrop use the gated overload. */
    public void bind(String key, String heading, String metaLine, String description,
                     String backdropUrl) {
        bind(key, heading, metaLine, description, backdropUrl, false);
    }

    public void bind(String key, String heading, String metaLine, String description,
                     String backdropUrl, boolean hasRealBackdrop) {
        provenAllowed = hasRealBackdrop;
        shownKey = key == null ? "" : key;
        title.setText(heading == null ? "" : heading);
        meta.setText(metaLine == null ? "" : metaLine);
        meta.setVisibility(metaLine == null || metaLine.isEmpty() ? View.GONE : View.VISIBLE);
        desc.setText(description == null ? "" : description);
        desc.setVisibility(description == null || description.isEmpty() ? View.GONE : View.VISIBLE);
        shade.setBackground(buildShade(getContext()));
        String url = backdropUrl == null ? "" : backdropUrl.trim();
        if (url.isEmpty()) {
            shownUrl = "";
            backdropProven = false;
            applyTextAlpha();
            backdrop.setTag(null);
            backdrop.setImageDrawable(null);
            backdropFade.setTag(null);
            backdropFade.setImageDrawable(null);
            backdropFade.setAlpha(0f);
            return;
        }
        if (url.equals(shownUrl) && backdrop.getDrawable() != null) {
            backdropProven = hasRealBackdrop; // gate may upgrade in place
            applyTextAlpha();
            return;
        }
        if (!url.equals(shownUrl)) { shownUrl = url; loadAttempts = 0; backdropProven = false; applyTextAlpha(); }
        loadScene(url, hasRealBackdrop);
    }

    /** Draw the scene, retrying transient failures with backoff. The old
     *  code marked the URL shown before loading and never retried, so one
     *  dropped/failed download left a purple empty band forever. */
    private void loadScene(final String url, final boolean realBackdrop) {
        loadAttempts++;
        // Retry count belongs in the breadcrumb trail: when a backdrop stays
        // empty on a TV the owner reports "image broken", and logcat is not
        // reachable there (guard check 14).
        dev.layali.tv.guard.Guard.crumb("mini loadScene attempt=" + loadAttempts);
        final boolean crossfade = backdrop.getDrawable() != null
                && !url.equals(backdrop.getTag());
        final ImageView target = crossfade ? backdropFade : backdrop;
        ImageLoader.loadBackdrop(target, url, 1280, 720, () -> {
            if (!url.equals(shownUrl)) return;
            loadAttempts = 0;
            // A loaded poster/logo is not a proven backdrop.
            backdropProven = realBackdrop && provenAllowed;
            applyTextAlpha();
            if (crossfade) {
                backdropFade.animate().alpha(1f).setDuration(300)
                        .withEndAction(() -> {
                            backdrop.setImageDrawable(backdropFade.getDrawable());
                            backdrop.setTag(backdropFade.getTag());
                            backdropFade.setImageDrawable(null);
                            backdropFade.setTag(null);
                            backdropFade.setAlpha(0f);
                        }).start();
            }
        }, () -> {
            if (!url.equals(shownUrl)) return;
            if (loadAttempts < 4) {
                retryH.postDelayed(() -> {
                    if (url.equals(shownUrl) && isAttachedToWindow())
                        loadScene(url, realBackdrop);
                }, loadAttempts * 2000L);
            } else {
                // Give up for now but un-mark the URL: the next bind
                // (enrichment/focus) retries instead of early-returning.
                shownUrl = "";
                backdropProven = false;
                applyTextAlpha();
                loadAttempts = 0;
            }
        });
    }

    @Override protected void onDetachedFromWindow() {
        retryH.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }
}
