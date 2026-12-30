package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Image slot for a channel: initials on a tinted tile, logo fades in when it loads. */
public final class ChannelArt extends FrameLayout {
    private final ImageView img;
    private final TextView initials;
    private final ImageView placeholder;
    private final TextView nameTile;
    private String fallbackName = "";
    private final int reqW, reqH;
    private final int basePad;
    private boolean fill;
    private boolean forceCrop;
    // Home/Live channel-logo mode (opt-in; Movies/Series untouched):
    // logo always FIT_CENTER inside the plate with small bounded
    // padding, full opacity, never crop-filled over the name.
    private boolean logoContain;
    private boolean hideInitials;
    public void setHideInitials(boolean h) { hideInitials = h; if (h) initials.setVisibility(View.GONE); }

    public ChannelArt(Context c, float radiusDp, int reqWdp, int reqHdp) {
        super(c);
        reqW = Theme.dp(c, reqWdp);
        reqH = Theme.dp(c, reqHdp);
        basePad = Theme.dp(c, 8);
        // No background color, no outline, no clipping: artwork floats on the solid background.
        setBackground(null);
        setOutlineProvider(null);
        setClipToOutline(false);

        initials = Theme.text(c, "", 22, Theme.ACCENT_SOFT, true);
        initials.setGravity(Gravity.CENTER);
        addView(initials, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Missing artwork: a drawn poster placeholder glyph, never letter
        // tiles (owner rule). Floats on the single background.
        placeholder = new ImageView(c);
        placeholder.setImageResource(R.drawable.ic_nav_movies);
        placeholder.setColorFilter(DesignTokens.COLOR_FFB87A12);
        placeholder.setAlpha(0.55f);
        placeholder.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pp = Theme.dp(c, 26);
        placeholder.setPadding(pp, pp, pp, pp);
        placeholder.setVisibility(View.GONE);
        addView(placeholder, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Typographic name tile (owner 2026-12-17): when the logo is
        // missing, failed or too small to read, the channel name itself
        // becomes the tile — full name, never initials, never a glyph.
        nameTile = Theme.text(c, "", 17, Theme.TEXT, true);
        nameTile.setGravity(Gravity.CENTER);
        nameTile.setMaxLines(3);
        nameTile.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameTile.setPadding(Theme.dp(c, 12), Theme.dp(c, 10),
                Theme.dp(c, 12), Theme.dp(c, 10));
        nameTile.setBackground(Theme.rounded(c, DesignTokens.COLOR_FF12071F, 14));
        nameTile.setVisibility(View.GONE);
        addView(nameTile, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setPadding(basePad, basePad, basePad, basePad);
        img.setContentDescription("Channel artwork");
        // No outline/clipping on the image: poster floats on the solid background.
        // Removed clipToOutline to avoid per-frame outline calculation on low-end TV boxes.
        addView(img, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /** Full-bleed mode for key-art tiles. Portrait posters crop to fill; logos stay contained. */
    public void setFill(boolean fill) {
        this.fill = fill;
        img.setScaleType(fill ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        int p = fill ? 0 : basePad;
        img.setPadding(p, p, p, p);
    }

    /** Home/Live logo mode: contained, bounded, full opacity. */
    public void setLogoContain(boolean contain) {
        logoContain = contain;
        if (contain) {
            forceCrop = false;
            fill = false;
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = Theme.dp(getContext(), 6);
            img.setPadding(pad, pad, pad, pad);
            img.setAlpha(1f);
            placeholder.setAlpha(1f);
            int pp = Theme.dp(getContext(), 14);
            placeholder.setPadding(pp, pp, pp, pp);
        }
    }

    /** Channels mode: always crop-fill edge to edge, never a contained logo-in-box. */
    public void setFillCrop(boolean crop) {
        forceCrop = crop;
        if (crop) {
            this.fill = true;
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setPadding(0, 0, 0, 0);
        }
    }

    public void setFallbackName(String name) {
        fallbackName = name == null ? "" : name.trim();
    }

    private void showNameTile() {
        if (fallbackName.isEmpty()) { placeholder.setVisibility(View.VISIBLE); return; }
        placeholder.setVisibility(View.GONE);
        img.setImageDrawable(null);
        nameTile.setText(fallbackName);
        nameTile.setTextSize(fallbackName.length() > 26 ? 13
                : fallbackName.length() > 16 ? 15 : 18);
        nameTile.setVisibility(View.VISIBLE);
    }

    /** After load: hide the initials and, in fill mode, contain logos instead of cropping them. */
    private void applyArtScale() {
        initials.setVisibility(View.GONE);
        placeholder.setVisibility(View.GONE);
        nameTile.setVisibility(View.GONE);
        android.graphics.drawable.Drawable d = img.getDrawable();
        if (d == null || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return;
        // Logos are never cropped (owner defect: icons clipped). Only a true
        // portrait poster in a portrait tile may crop-fill; everything else
        // is contained with padding, aspect preserved.
        if (d.getIntrinsicWidth() < 48 || d.getIntrinsicHeight() < 24) { // v1.93 gate also in contain mode
            showNameTile(); // unclear logo: name tile instead
            return;
        }
        boolean crop = !logoContain && (forceCrop || LogoFitPolicy.mayCrop(
                d.getIntrinsicWidth(), d.getIntrinsicHeight(), reqW, reqH));
        img.setScaleType(crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        // Contained logo: 6dp bound only, so the mark fills the plate
        // instead of shrinking to a faded small icon in an empty card.
        int p = crop ? 0 : Theme.dp(getContext(), logoContain ? 6 : 12);
        img.setPadding(p, p, p, p);
        // Contained logos sit on a dark rounded plate: white-backed provider
        // logos no longer read as bare white squares (approved 2026-12-30).
        if (crop) {
            img.setBackground(null);
        } else {
            android.graphics.drawable.GradientDrawable plate = new android.graphics.drawable.GradientDrawable();
            plate.setColor(Theme.BG_ELEVATED);
            plate.setCornerRadius(Theme.dp(getContext(), 12));
            img.setBackground(plate);
        }
    }

    /** Grey out a dead/unavailable channel (called after bind). */
    public void setDimmed(boolean dim) {
        img.setAlpha(dim ? 0.35f : 1f);
        initials.setAlpha(dim ? 0.4f : 1f);
        if (dim) {
            android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
            cm.setSaturation(0f);
            img.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
        } else {
            img.setColorFilter(null);
        }
    }

    /** Bind a direct artwork URL (TMDB poster upgrade); empty = placeholder. */
    public void bindUrl(String url) {
        initials.setVisibility(View.GONE);
        nameTile.setVisibility(View.GONE);
        if (url == null || url.isEmpty()) {
            img.setTag(null); img.setImageDrawable(null);
            showNameTile();
        } else {
            placeholder.setVisibility(View.GONE);
            ImageLoader.load(img, url, reqW, reqH, new Runnable() {
                @Override public void run() { applyArtScale(); }
            }, new Runnable() {
                @Override public void run() { showNameTile(); }
            });
        }
    }

    public void bind(Channel ch) {
        initials.setVisibility(View.GONE);
        nameTile.setVisibility(View.GONE);
        setFallbackName(TmdbPolicy.cleanTitle(ch.name));
        if (ch.logo.isEmpty()) {
            img.setTag(null);
            img.setImageDrawable(null);
            showNameTile();
        } else {
            placeholder.setVisibility(View.GONE);
            ImageLoader.load(img, ch.logo, reqW, reqH, new Runnable() {
                @Override public void run() { applyArtScale(); }
            }, new Runnable() {
                @Override public void run() { showNameTile(); }
            });
        }
    }

}
