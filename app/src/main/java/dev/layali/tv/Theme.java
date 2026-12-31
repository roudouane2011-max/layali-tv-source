package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

/** View factories over design.DesignTokens (the single design system).
 *  Token values live there only; constants below delegate so legacy
 *  callers keep compiling while every page reads one source.
 *  Design tokens + small view factories (cinematic black + gold). Everything is built in code: no layout XML. */
public final class Theme {
    /** The ONE unified solid page background color across the whole app. No gradients, no layers, no changes during navigation. */
    public static final int BG = DesignTokens.BG;
    /** Subtle gold-tinted surfaces over one solid black background,
     *  no coloured cards/discs — surfaces are a barely-there warm gold tint
     *  so glyphs and text float over the single background. */
    public static final int SURFACE = DesignTokens.SURFACE;
    /** Slightly stronger glass tint for rows/fields, still translucent. */
    public static final int SURFACE_HI = DesignTokens.SURFACE_HI;
    /** Glass focus highlight fill (focus only, disappears on blur). */
    public static final int GLASS_FOCUS = DesignTokens.GLASS_FOCUS;
    /** THE one premium golden yellow (owner rule 2026-12-15): every current/
     *  selected section, category, page title and focused player symbol uses
     *  exactly this hex on every screen. No second gold anywhere in UI code.
     *  Exceptions (not accent): sources-status ring around the profile,
     *  posters/logos, subtitles, status/warning colours, splash identity. */
    public static final int GOLD = DesignTokens.GOLD;
    /** Primary brand action colour = GOLD. */
    public static final int ACCENT = GOLD;
    /** Kept name for existing callers; SAME hex as GOLD (unified accent). */
    public static final int ACCENT_SOFT = GOLD;
    /** Smooth focus colour/scale transition duration (owner rule). */
    public static final int FOCUS_MS = DesignTokens.FOCUS_MS;
    /** Focused icon enlargement (icons only; posters never scale by this). */
    public static final float FOCUS_SCALE = DesignTokens.FOCUS_SCALE;
    /** Text on gold accent. */
    public static final int ON_ACCENT = DesignTokens.ON_GOLD;
    /** Main text colour (off-white). */
    public static final int TEXT = DesignTokens.TEXT;
    /** Muted secondary text. */
    public static final int MUTED = DesignTokens.MUTED;
    /** Danger / delete colour. */
    public static final int DANGER = DesignTokens.DANGER;
    public static final int LIVE = DesignTokens.LIVE;
    public static final int MUTED_ALERT = DesignTokens.MUTED_ALERT;
    public static final int ON_LIVE = DesignTokens.ON_LIVE;

    /** Corner radius tokens (dp). Pages must not type raw radii: the Live
     *  screen had dp(999) and dp(14) where RADIUS_PILL/RADIUS_M exist. */
    public static final int RADIUS_M = DesignTokens.RADIUS_M;
    public static final int RADIUS_PILL = DesignTokens.RADIUS_PILL;
    /** Elevated card surface (cinema hero panels). */
    public static final int BG_ELEVATED = DesignTokens.BG_ELEVATED;
    /** Cinematic gold accent. */
    public static final int NEON = DesignTokens.GOLD;
    /** Hairline divider. */
    public static final int DIVIDER = DesignTokens.DIVIDER;
    /** Semi-transparent dark overlay for glass panels. */
    public static final int GLASS = DesignTokens.GLASS;
    public static final int GLASS_FOCUS_CARD = DesignTokens.GLASS_FOCUS_CARD;
    /** Gold brand accents. */
    public static final int BRAND = DesignTokens.GOLD;
    public static final int BRAND_DEEP = DesignTokens.GOLD_DEEP;
    public static final int BRAND_SOFT = DesignTokens.GOLD_SOFT;

    private static Typeface fRegular, fBold, fAlmaraiBold;

    private Theme() {}

    public static Typeface regular(Context c) {
        if (fRegular == null) fRegular = load(c, "fonts/almarai_regular.ttf", Typeface.DEFAULT);
        return fRegular;
    }

    public static Typeface bold(Context c) {
        if (fBold == null) fBold = load(c, "fonts/almarai_bold.ttf", Typeface.DEFAULT_BOLD);
        return fBold;
    }

    /** Subtitle typeface per the "subfont" setting: 0=Cairo Bold, 1=Almarai Bold, 2=system. */
    public static Typeface subtitleTypeface(Context c) {
        int mode = StoreSettings.settingInt("subfont", 1);
        if (mode == 1) {
            if (fAlmaraiBold == null) fAlmaraiBold = load(c, "fonts/almarai_bold.ttf", bold(c));
            return fAlmaraiBold;
        }
        if (mode == 2) return Typeface.DEFAULT;
        return bold(c);
    }

    private static Typeface load(Context c, String path, Typeface fallback) {
        try {
            return Typeface.createFromAsset(c.getAssets(), path);
        } catch (Exception e) {
            return fallback;
        }
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------- Solid background (single colour)

    /** Solid cinematic black background. Artwork belongs to the Hero only. */
    public static android.graphics.drawable.Drawable unifiedBackground(Context c) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{DesignTokens.COLOR_FF2A154C, BG, DesignTokens.COLOR_FF160926});
        return g;
    }
    public static GradientDrawable glassCard(Context c, float radiusDp) {
        GradientDrawable g = rounded(c, DesignTokens.GLASS_CARD, radiusDp);
        g.setStroke(dp(c, 1), DesignTokens.GLOW_SOFT);
        return g;
    }
    public static GradientDrawable glassFocus(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{DesignTokens.BTN_PRIMARY_HI, DesignTokens.BTN_PRIMARY});
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(dp(c, 2), DesignTokens.GLOW);
        return g;
    }

    /** Apply the unified identity background to a screen root. */
    public static void applyBackground(View v) {
        if (v != null) v.setBackground(unifiedBackground(v.getContext()));
    }

    /** TV overscan-safe inset: ~48dp on TV, compact on phones. */
    public static int safePad(Context c) {
        return UiAdaptive.isTV(c) ? dp(c, 48) : dp(c, 18);
    }

    /** Let focused/scaled children draw outside their bounds (no clipped edges). */
    public static void noClip(ViewGroup v) {
        v.setClipChildren(false);
        v.setClipToPadding(false);
    }

    /**
     * Scroll container that clips children to its OWN bounds (padding still
     * usable as focus headroom). Without this, focused/scrolled posters draw
     * upward over the header/bar above the container (owner defect 2026-12-15).
     */
    public static void clipToBounds(ViewGroup v) {
        v.setClipChildren(true);
        v.setClipToPadding(false);
    }

    // ---------------------------------------------------------------- Colour helpers

    /** Darken a colour slightly for the focused state (no selection boxes, just a darker icon). */
    public static int darkenColor(int color, float factor) {
        int a = (color >> 24) & 0xFF;
        int r = (int) Math.min(255, ((color >> 16) & 0xFF) * factor);
        int g = (int) Math.min(255, ((color >> 8) & 0xFF) * factor);
        int b = (int) Math.min(255, (color & 0xFF) * factor);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    // ---------------------------------------------------------------- View factories

    public static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable outline(Context c, int fill, int stroke, float radiusDp, float strokeDp) {
        GradientDrawable g = rounded(c, fill, radiusDp);
        g.setStroke(dp(c, strokeDp), stroke);
        return g;
    }

    public static GradientDrawable gradient(Context c, float radiusDp, int... colors) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable brandGradient(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BRAND, BRAND_DEEP});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** Chip/button: floating symbol+text on the single black background.
     *  NO background fill, frame or glow anywhere (owner rule 2026-12-15):
     *  gold = current/primary, white bold + scale = focused. */
    public static TextView pill(Context c, String label, boolean primary) {
        TextView t = text(c, label, 14, primary ? ACCENT_SOFT : TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        if (!UiAdaptive.isTV(c)) t.setMinimumHeight(dp(c, 48));
        GradientDrawable bg = primary ? glassFocus(c, 22) : glassCard(c, 22);
        t.setBackground(bg);
        t.setTag(bg);
        focusFx(t, bg);
        return t;
    }

    public static void setPillActive(TextView t, boolean active) {
        t.setBackground(active ? glassFocus(t.getContext(), 22)
                : glassCard(t.getContext(), 22));
        cancelTextAnim(t);
        t.setTextColor(active ? GOLD : TEXT);
        t.setTypeface(active ? bold(t.getContext()) : regular(t.getContext()));
    }

    /** Primary call-to-action: gold floating text, no fill (owner rule). */
    public static TextView brandPill(Context c, String label, boolean filled) {
        TextView t = text(c, label, 14, filled ? ACCENT_SOFT : TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        GradientDrawable g = filled ? glassFocus(c, 22) : glassCard(c, 22);
        t.setBackground(g);
        t.setTag(g);
        focusFx(t, g);
        return t;
    }

    public static EditText field(Context c, String hint, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
        e.setTypeface(regular(c));
        e.setInputType(inputType);
        e.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        if (!UiAdaptive.isTV(c)) e.setMinimumHeight(dp(c, 52));
        final GradientDrawable bg = rounded(c, SURFACE_HI, 14);
        e.setBackground(bg);
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                bg.setColor(has ? GLASS_FOCUS : SURFACE_HI); bg.setStroke(0, DesignTokens.COLOR_0012071F);
            }
        });
        return e;
    }

    public static final int INPUT_TEXT = InputType.TYPE_CLASS_TEXT;
    public static final int INPUT_URL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
    public static final int INPUT_PASSWORD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;

    public static TextView text(Context c, String label, int size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(label == null ? "" : label);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.bold(c) : Theme.regular(c));
        return t;
    }

    public static ImageView icon(Context c, int res, int size, int color) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setColorFilter(color);
        iv.setTag(color);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        return iv;
    }

    // ---------------------------------------------------------------- Focus effects (premium, no boxes)

    /**
     * D-pad focus effect: scale the view slightly.
     * Stitch glass + purple glow focus (owner 2026-12-30).
     * Nothing is clipped and neighbouring elements never shift during zoom.
     * Callers who need a colour change should use focusFxIcon instead.
     */
    /** Focus fill for rows/pills: translucent glass, never a border. */
    public static GradientDrawable glassFill(Context c, float radiusDp) {
        return rounded(c, GLASS_FOCUS, radiusDp);
    }

    private static final java.util.WeakHashMap<View, android.animation.ValueAnimator> COLOR_ANIMS =
            new java.util.WeakHashMap<>();

    /** Smooth 150ms text-colour transition (golden rule). */
    public static void animateTextColor(final TextView tv, int to) {
        cancelTextAnim(tv);
        final int from = tv.getCurrentTextColor();
        if (from == to) { tv.setTextColor(to); return; }
        android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), from, to);
        a.setDuration(FOCUS_MS);
        a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                tv.setTextColor((Integer) an.getAnimatedValue());
            }
        });
        // Finished/cancelled animators leave the map at once instead
        // of lingering (holding the TextView) until the next colour
        // change on that same view.
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (COLOR_ANIMS.get(tv) == an) COLOR_ANIMS.remove(tv);
            }
            @Override public void onAnimationCancel(android.animation.Animator an) {
                if (COLOR_ANIMS.get(tv) == an) COLOR_ANIMS.remove(tv);
            }
        });
        COLOR_ANIMS.put(tv, a);
        a.start();
    }

    /** A direct colour set (selection) must win over any running transition. */
    public static void cancelTextAnim(View v) {
        android.animation.ValueAnimator a = COLOR_ANIMS.remove(v);
        if (a != null) a.cancel();
    }

    /**
     * Internal gold border for flat (no-zoom) focus, owner v1.145 Live:
     * the stroke sits INSIDE the view bounds (2dp inset foreground), so
     * no parent clip can cut it and neighbours never shift.
     */
    public static android.graphics.drawable.Drawable flatFocusBorder(
            Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(DesignTokens.COLOR_0012071F);
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(dp(c, 2), GOLD);
        int inset = dp(c, 2);
        return new android.graphics.drawable.InsetDrawable(
                g, inset, inset, inset, inset);
    }

    /** Reset every transform a zoom focus could have left behind. */
    public static void resetFlatTransform(View v) {
        v.animate().cancel();
        v.setScaleX(1f); v.setScaleY(1f);
        v.setTranslationX(0f); v.setTranslationY(0f);
        v.setTranslationZ(0f); v.setElevation(0f);
    }

    /**
     * Flat focus (Live v1.145): colour + internal gold border inset
     * ONLY — no scale, no translation, no elevation, ever. Selected
     * (gold) text stays gold; focused text turns white bold; blur
     * restores the colour captured on focus gain.
     */
    public static void focusFxFlat(final View v, final float radiusDp) {
        v.setFocusable(true);
        v.setClickable(true);
        final int[] origText = {0};
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                resetFlatTransform(view);
                view.setForeground(has
                        ? flatFocusBorder(view.getContext(), radiusDp) : null);
                if (view instanceof TextView) {
                    TextView tv = (TextView) view;
                    if (has) {
                        origText[0] = tv.getCurrentTextColor();
                        animateTextColor(tv, origText[0] == GOLD
                                ? GOLD : DesignTokens.ON_LIVE);
                        tv.setTypeface(bold(tv.getContext()));
                    } else if (tv.getCurrentTextColor() == GOLD) {
                        // Selected while focused: gold is persistent
                        // (same guard as focusFx).
                        origText[0] = GOLD;
                        cancelTextAnim(tv);
                        tv.setTextColor(GOLD);
                        tv.setTypeface(bold(tv.getContext()));
                    } else if (origText[0] != 0) {
                        animateTextColor(tv, origText[0]);
                    }
                }
            }
        });
    }

    public static void focusFx(final View v, final GradientDrawable bg) {
        v.setFocusable(true);
        v.setClickable(true);
        final int[] origFill = {0};
        try {
            if (bg != null && bg.getColor() != null)
                origFill[0] = bg.getColor().getDefaultColor();
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        // No permanent hardware layer: hundreds of cards each holding one
        // thrashes GPU memory on TV boxes (freeze audit 2026-12-15).
        final float[] scale = {1f};
        final int[] origText = {0};
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                // Stitch replica (owner 2026-12-30): purple glow focus.
                if (bg != null) {
                    if (has) {
                        bg.setColor(DesignTokens.GLOW_SOFT);
                        bg.setStroke(dp(view.getContext(), 2), DesignTokens.GLOW);
                        view.setElevation(dp(view.getContext(), 18));
                    } else {
                        bg.setColor(origFill[0]);
                        bg.setStroke(dp(view.getContext(), 1), DesignTokens.GLOW_SOFT);
                        view.setElevation(0f);
                    }
                    if (view.getBackground() == null) view.setBackground(bg);
                }
                if (view instanceof android.widget.TextView) {
                    android.widget.TextView tv = (android.widget.TextView) view;
                    if (has) {
                        origText[0] = tv.getCurrentTextColor();
                        // Selected word stays gold like the rail; focused non-selected white bold.
                        animateTextColor(tv, origText[0] == GOLD ? GOLD : DesignTokens.ON_LIVE);
                        tv.setTypeface(bold(tv.getContext()));
                    } else if (tv.getCurrentTextColor() == GOLD) {
                        // BUG FIX (owner 2026-12-15, horror category): the chip was
                        // SELECTED while focused (gold set by setPillActive), then
                        // focus moved to the grid ~2s later and blur restored the
                        // pre-selection white captured on focus gain. Selected gold
                        // is persistent until another item is chosen: never restore
                        // over it.
                        origText[0] = GOLD;
                        cancelTextAnim(tv);
                        tv.setTextColor(GOLD);
                        tv.setTypeface(bold(tv.getContext()));
                    } else if (origText[0] != 0) {
                        animateTextColor(tv, origText[0]);
                    }
                }
                scale[0] = has ? FOCUS_SCALE : 1f;
                view.animate().cancel();
                view.animate().scaleX(scale[0]).scaleY(scale[0])
                        .setDuration(FOCUS_MS)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                        .start();
            }
        });
    }

    /**
     * Icon-only focus (nav rail): the ICON itself smoothly grows and darkens.
     * No circles, squares, borders, frames, background containers, or selection highlights.
     * Neighbouring elements never shift during zoom because the scale is applied to the
     * icon view itself, not to its parent.
     * {@code restore} runs on focus loss so the caller can re-apply inactive colours.
     */

    /**
     * Card focus with animated golden ring around artwork + gold title
     * (owner final plan): ring is the ONLY selection indicator, title
     * turns gold, others keep original colour, no bg/border/container.
     */
    public static void focusFxRing(final View card, final GoldenRingView ring,
                                   final android.widget.TextView title) {
        focusFxRing(card, ring, title, null);
    }

    /** Owner 2026-12-17: 3D elevation instead of the yellow ring —
     *  focused card lifts (scale + rise + shadow), ring stays off.
     *  onFocus (nullable) feeds selected details into the Hero area. */
    public static void focusFxRing(final View card, final GoldenRingView ring,
                                   final android.widget.TextView title,
                                   final Runnable onFocus) {
        card.setFocusable(true);
        card.setClickable(true);
        if (ring != null) ring.setActive(false);
        final int[] origTitle = {0};
        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                if (ring != null) ring.setActive(false);
                if (title != null) {
                    if (has) {
                        origTitle[0] = title.getCurrentTextColor();
                        animateTextColor(title, GOLD);
                    } else if (origTitle[0] != 0) {
                        animateTextColor(title, origTitle[0]);
                    }
                }
                // 3D lift (owner 2026-12-17): scale + rise + elevation
                // shadow replace the ring. Card padding (9dp) + row
                // padding absorb the lift; neighbours never move
                // because scale/translation do not affect layout.
                view.animate().cancel();
                // NO bringToFront(): it reorders the parent's children,
                // so index-based row/grid navigation (NavPolicy) and
                // RecyclerView child order drift after every focus
                // gain. The 3D lift below (elevation + translationZ)
                // already draws the focused card above its neighbours
                // without touching child order.
                // Focus P1: thin gold edge with the 3D lift — elevation
                // shadow alone is not readable from 3m on a TV.
                if (has) {
                    GradientDrawable edge = new GradientDrawable();
                    edge.setColor(DesignTokens.COLOR_0012071F);
                    edge.setCornerRadius(dp(view.getContext(), 14));
                    edge.setStroke(dp(view.getContext(), 3), DesignTokens.GLOW);
                    view.setForeground(edge);
                } else {
                    view.setForeground(null);
                }
                view.setElevation(has ? dp(view.getContext(), 28) : 0f);
                view.animate().scaleX(has ? 1.10f : 1f)
                        .scaleY(has ? 1.10f : 1f)
                        .translationY(has ? -dp(view.getContext(), 8) : 0f)
                        .translationZ(has ? dp(view.getContext(), 32) : 0f)
                        .setDuration(FOCUS_MS)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                        .start();
                if (has && onFocus != null) onFocus.run();
            }
        });
    }

    public static void focusFxIcon(final View tile, final ImageView icon, final TextView label,
                                   final Runnable restore) {
        tile.setFocusable(true);
        tile.setClickable(true);
        // The tile itself is never scaled, elevated, bordered or given a background:
        // only the icon grows (and darkens slightly), so neighbours never move and
        // nothing is clipped by a container. Callers keep the icon's current colour
        // in its tag (see Theme.icon / AppNav.applyActive) so restore is exact.
        // Use hardware layer for smooth scaling on low-end TV boxes.

        final Integer[] origIcon = new Integer[1];
        final Integer[] origLabel = new Integer[1];
        if (icon != null) {
            Object tag = icon.getTag();
            origIcon[0] = tag instanceof Integer ? (Integer) tag : MUTED;
        }
        if (label != null) {
            origLabel[0] = label.getCurrentTextColor();
        }

        tile.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean has) {
                if (has) {
                    view.setBackground(glassFocus(view.getContext(), 16));
                    Object tag = icon != null ? icon.getTag() : null;
                    boolean current = tag instanceof Integer && (Integer) tag == ACCENT;
                    if (icon != null) {
                        icon.animate().cancel();
                        icon.setElevation(dp(icon.getContext(), 24));
                        icon.animate().scaleX(1.22f).scaleY(1.22f)
                                .translationY(-dp(icon.getContext(), 6))
                                .translationZ(dp(icon.getContext(), 28))
                                .setDuration(FOCUS_MS)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                                .start();
                        icon.setColorFilter(current ? ACCENT : TEXT);
                    }
                    if (label != null) {
                        label.animate().cancel();
                        label.animate().alpha(1f).setDuration(FOCUS_MS).start();
                        animateTextColor(label, current ? GOLD : TEXT);
                        label.setTypeface(bold(label.getContext()));
                    }
                } else {
                    view.setBackground(null);
                    if (icon != null) {
                        icon.animate().cancel();
                        icon.setElevation(0f);
                        icon.animate().scaleX(1f).scaleY(1f)
                                .translationY(0f).translationZ(0f)
                                .setDuration(FOCUS_MS)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                                .start();
                        Object tag = icon.getTag();
                        icon.setColorFilter(tag instanceof Integer ? (Integer) tag : origIcon[0]);
                    }
                    if (label != null) {
                        label.animate().cancel();
                        label.animate().alpha(0.7f).setDuration(FOCUS_MS).start();
                        cancelTextAnim(label);
                        label.setTextColor(origLabel[0]);
                        label.setTypeface(regular(label.getContext()));
                    }
                    if (restore != null) restore.run();
                }
            }
        });
    }

    /** "4K"/"FHD"/"HD"/"SD" quality token from a channel name, "" when none is advertised. */
    public static String qualityBadge(String name) {
        if (name == null) return "";
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        if (upper.contains("4K")) return "4K";
        if (upper.contains("FHD") || upper.contains("1080")) return "FHD";
        if (upper.contains("HD") || upper.contains("720")) return "HD";
        if (upper.contains("SD")) return "SD";
        return "";
    }
}
