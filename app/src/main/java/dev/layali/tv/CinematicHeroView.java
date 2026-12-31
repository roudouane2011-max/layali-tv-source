package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Context;
import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Cinematic Home hero (owner-approved mockup nmwdhj-hero-lsynmy-y-layali,
 * «روعه طبقه» 2026-12-16). Full-bleed provider artwork over a black
 * shade, gold-outlined badge, big title, meta line, description, gold
 * Watch button + wide favourite/details actions, scene only
 * (floating poster deleted on owner order). No backdrop: poster enlarged
 * and blurred over the black field — never a broken screen.
 * Home only: other pages retain their own screen layouts.
 */
public final class CinematicHeroView extends FrameLayout {
    private final ImageView backdrop;
    private final ImageView backdropFade; // transition layer only (max 2 backdrops)
    private String backdropUrlShown = "";
    private int loadAttempts;
    private final android.os.Handler retryH =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final View shade;
    private final LinearLayout content;
    private final TextView badge;
    private final TextView title;
    private final TextView meta;
    private final TextView desc;
    private final TextView watchButton;
    private final TextView favButton;
    private final TextView infoButton;
    private final boolean tv;
    // Top-match slide (v1.60): drawn stadium scene + broadcaster chips.
    private final StadiumSceneView stadium;
    private final ImageView matchBackdrop;
    private final TextView chipsLabel;
    private final LinearLayout chipsRow;
    private final java.util.List<TextView> chipViews = new java.util.ArrayList<>();
    private boolean matchMode;
    private boolean backdropProven;
    private boolean desiredSceneOnly;
    private boolean focusMode;
    public void setFocusMode(boolean f){focusMode=f;}
    // Reference match artwork (v1.62): loaded crests over the stadium
    // scene, drawn initial shields underneath as the load fallback.
    private final ImageView crest1, crest2, leagueLogo;
    private final ColorDrawable baseBg;
    private LinearLayout.LayoutParams infoLp;
    private LinearLayout.LayoutParams titleLp, metaLp, chipsLabelLp, chipsLp, actionsLp;
    private int matchGen;

    private static final int BLACK = DesignTokens.BG;

    public CinematicHeroView(Context context, boolean isTv) {
        super(context);
        tv = isTv;
        setFocusable(false);
        // One solid black fallback; featured artwork is the only Hero backdrop.
        ColorDrawable base = new ColorDrawable(BLACK);
        // TV and phone Home both use a full-bleed cinematic scene.
        // Rounded cards belong to content tiles, never to the Hero backdrop.
        baseBg = base;
        setBackground(base);

        backdrop = new ImageView(context);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(1f); // no Ken Burns / static zoom (low-memory TV)
        // No RenderEffect blur: on the owner's IRIS TV GPU it rendered the
        // backdrop invisible (v1.44/v1.45 field proof — plain black hero).
        // The low-resolution decode upscaled by CENTER_CROP is naturally
        // soft, costs nothing per frame, and always shows the artwork.
        backdrop.setContentDescription(null);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(backdrop, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        backdropFade = new ImageView(context);
        backdropFade.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropFade.setAlpha(0f);
        backdropFade.setContentDescription(null);
        backdropFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(backdropFade, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        matchBackdrop = new ImageView(context);
        matchBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        matchBackdrop.setVisibility(View.GONE);
        matchBackdrop.setContentDescription(null);
        matchBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(matchBackdrop, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        shade = new View(context);
        shade.setBackground(buildShade(context));
        addView(shade, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Stadium scene sits over any movie backdrop, under the shade:
        // visible only on the match slide, where it IS the background.
        stadium = new StadiumSceneView(context);
        stadium.setVisibility(View.GONE);
        matchBackdrop.setVisibility(View.GONE);
        addView(stadium, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Owner order 2026-12-16: no floating poster element, scene only.
        crest1 = crestView(context);
        crest2 = crestView(context);
        leagueLogo = crestView(context);
        addView(crest1, new FrameLayout.LayoutParams(1, 1));
        addView(crest2, new FrameLayout.LayoutParams(1, 1));
        addView(leagueLogo, new FrameLayout.LayoutParams(1, 1));

        content = new LinearLayout(context);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(isTv ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL);
        int pad = Theme.dp(context, isTv ? 48 : 18);
        content.setPadding(pad, Theme.dp(context, isTv ? 44 : 14), pad,
                Theme.dp(context, isTv ? 84 : 34));
        addView(content, new FrameLayout.LayoutParams(1, LayoutParams.MATCH_PARENT));

        badge = Theme.text(context, "", 12, isTv ? Theme.TEXT : Theme.GOLD, true);
        if (isTv) {
            badge.setBackground(null); // no gold outline/red dot competing with Watch
            badge.setShadowLayer(Theme.dp(context, 6), 0, Theme.dp(context, 1), DesignTokens.COLOR_9912071F);
            badge.setPadding(0, Theme.dp(context, 4), 0, Theme.dp(context, 4));
        } else {
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(DesignTokens.COLOR_5912071F);
            badgeBg.setCornerRadius(Theme.dp(context, 999));
            badgeBg.setStroke(Math.max(1, Theme.dp(context, 1.5f)), Theme.GOLD);
            badge.setBackground(badgeBg);
            badge.setPadding(Theme.dp(context, 13), Theme.dp(context, 4),
                    Theme.dp(context, 13), Theme.dp(context, 4));
        }
        badge.setIncludeFontPadding(true); // Cairo descenders (v1.64 badge overlap/clip)
        content.addView(badge, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        title = Theme.text(context, "", isTv ? 42 : 26, Theme.TEXT, true);
        title.setIncludeFontPadding(true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setShadowLayer(Theme.dp(context, 10), 0, Theme.dp(context, 2), DesignTokens.COLOR_CC12071F);
        title.setLineSpacing(0, 1.15f);
        titleLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Theme.dp(context, 14);
        content.addView(title, titleLp);

        meta = Theme.text(context, "", isTv ? 13 : 13, Theme.TEXT, true);
        meta.setIncludeFontPadding(true);
        meta.setMaxLines(1);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        metaLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = Theme.dp(context, 6);
        content.addView(meta, metaLp);

        desc = Theme.text(context, "", 13, Theme.TEXT, false);
        desc.setIncludeFontPadding(true); // Cairo descenders never clipped
        desc.setMaxLines(tv ? 3 : 2);
        desc.setEllipsize(android.text.TextUtils.TruncateAt.END);
        desc.setLineSpacing(0, 1.25f);
        // v1.146: description stays inside the frame (owner photo:
        // first words cut at the start edge in RTL).
        desc.setGravity(Gravity.START);
        desc.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setGravity(Gravity.START);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        meta.setGravity(Gravity.START);
        meta.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        content.setClipChildren(true);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        descLp.topMargin = Theme.dp(context, 8);
        content.addView(desc, descLp);

        chipsLabel = Theme.text(context, "", 12, DesignTokens.TEXT, true);
        chipsLabel.setShadowLayer(Theme.dp(context, 6), 0, Theme.dp(context, 1), DesignTokens.COLOR_9912071F);
        chipsLabel.setVisibility(View.GONE);
        chipsLabelLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        chipsLabelLp.topMargin = Theme.dp(context, 14);
        content.addView(chipsLabel, chipsLabelLp);

        chipsRow = new LinearLayout(context);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        chipsRow.setClipChildren(false);
        chipsRow.setVisibility(View.GONE);
        chipsLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = Theme.dp(context, 8);
        content.addView(chipsRow, chipsLp);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actionsLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Theme.dp(context, 16);
        content.addView(actions, actionsLp);

        watchButton = Theme.text(context,
                "\u25B6  " + context.getString(R.string.hero_watch),
                isTv ? 15 : 14, DesignTokens.COLOR_FFF3EAFF, true);
        watchButton.setGravity(Gravity.CENTER);
        watchButton.setPadding(Theme.dp(context, 26), Theme.dp(context, 10),
                Theme.dp(context, 26), Theme.dp(context, 10));
        watchButton.setIncludeFontPadding(false);
        watchButton.setMinHeight(Theme.dp(context, 44));
        watchButton.setFocusable(true);
        watchButton.setBackground(watchBg(context, false));
        watchButton.setOnFocusChangeListener((v, f) -> {
            v.setBackground(watchBg(v.getContext(), f));
            v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f)
                    .setDuration(Theme.FOCUS_MS).start();
        });
        actions.addView(watchButton);

        favButton = wideActionButton(context, "+");
        infoButton = wideActionButton(context, "i");
        favButton.setMinWidth(Theme.dp(context, isTv ? 64 : 54));
        // No dead actions before the first bind (v1.101 phone freeze:
        // constructor state showed a Watch button with no listener).
        watchButton.setVisibility(View.GONE);
        favButton.setVisibility(View.GONE);
        infoButton.setVisibility(View.GONE);
        favButton.setPadding(Theme.dp(context, 18), 0, Theme.dp(context, 18), 0);
        LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, Theme.dp(context, 46));
        favLp.setMarginStart(Theme.dp(context, 12));
        actions.addView(favButton, favLp);
        infoLp = new LinearLayout.LayoutParams(
                Theme.dp(context, 46), Theme.dp(context, 46));
        infoLp.width = Theme.dp(context, 64);
        infoLp.setMarginStart(Theme.dp(context, 10));
        actions.addView(infoButton, infoLp);
    }

    private GradientDrawable badgePill(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(DesignTokens.COLOR_5912071F);
        g.setCornerRadius(Theme.dp(c, 999));
        g.setStroke(Math.max(1, Theme.dp(c, 1.5f)), Theme.GOLD);
        return g;
    }

    private ImageView crestView(Context c) {
        ImageView v = new ImageView(c);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setVisibility(View.GONE);
        v.setContentDescription(null);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private GradientDrawable watchBg(Context c, boolean focused) {
        // Owner order v1.59: gold fill only, NO white border/edge in any
        // state. Focus reads from the brighter gold shade + scale.
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                focused ? new int[]{Theme.GOLD, Theme.GOLD}
                        : new int[]{Theme.GOLD, Theme.GOLD});
        g.setCornerRadius(Theme.dp(c, 12));
        return g;
    }

    /** Wide floating action glyphs; focus uses a small 3D lift, not a ring. */
    private TextView wideActionButton(Context c, String glyph) {
        TextView t = Theme.text(c, glyph, 21, Theme.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setFocusable(true);
        t.setBackground(roundBg(c, false, false));
        t.setElevation(0f);
        t.setOnFocusChangeListener((v, focused) -> {
            v.setBackground(roundBg(v.getContext(), focused, Boolean.TRUE.equals(v.getTag())));
            ((TextView) v).setTextColor(focused ? Theme.ON_ACCENT : Theme.TEXT);
            v.setElevation(focused ? Theme.dp(v.getContext(), 18) : 0f);
            v.animate().cancel();
            v.animate().scaleX(focused ? 1.10f : 1f)
                    .scaleY(focused ? 1.10f : 1f)
                    .translationY(focused ? -Theme.dp(v.getContext(), 4) : 0f)
                    .translationZ(focused ? Theme.dp(v.getContext(), 20) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
        });
        return t;
    }

    private TextView roundButton(Context c, String glyph) {
        TextView t = Theme.text(c, glyph, 20, Theme.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setFocusable(true);
        t.setBackground(roundBg(c, false, false));
        t.setOnFocusChangeListener((v, f) -> {
            boolean added = Boolean.TRUE.equals(v.getTag());
            v.setBackground(roundBg(v.getContext(), f, added));
            ((TextView) v).setTextColor(f || added ? Theme.GOLD : Theme.TEXT);
            v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f)
                    .setDuration(Theme.FOCUS_MS).start();
        });
        return t;
    }

    private GradientDrawable roundBg(Context c, boolean focused, boolean added) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? Theme.GOLD : DesignTokens.COLOR_5912071F);
        g.setCornerRadius(Theme.dp(c, 16));
        g.setStroke(Theme.dp(c, focused || added ? 1 : 0),
                focused || added ? Theme.GOLD : DesignTokens.COLOR_0012071F);
        return g;
    }

    /** Black shade: strong at reading-start, bottom fade into the page. */
    private LayerDrawable buildShade(Context c) {
        boolean rtl = UiAdaptive.isRtl(c);
        if (matchMode) {
            // Model A «ليلة الملعب» shade, exact stops from the approved
            // mockup: top #A808090D -> clear at 24%H, bottom #EB08090D
            // -> clear at 52%H, reading-start #8008090D -> clear at 58%W.
            return new LayerDrawable(new android.graphics.drawable.Drawable[]{
                    new StopShade(StopShade.TOP, rtl),
                    new StopShade(StopShade.BOTTOM, rtl),
                    new StopShade(StopShade.SIDE, rtl)});
        }
        // Minimal readability shade only (owner v1.59: the scene is the
        // background, no artificial wash). No top layer: the top-bar
        // scrim is scroll-driven and owns that zone alone.
        GradientDrawable side = new GradientDrawable(
                rtl ? GradientDrawable.Orientation.RIGHT_LEFT
                        : GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{DesignTokens.COLOR_B82A154C, DesignTokens.COLOR_592A154C, DesignTokens.COLOR_142A154C, DesignTokens.COLOR_002A154C});
        side.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        GradientDrawable bottom = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{DesignTokens.COLOR_A62A154C, DesignTokens.COLOR_332A154C, DesignTokens.COLOR_002A154C});
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{side, bottom});
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (w <= 0 || h <= 0) { setMeasuredDimension(1, 1); return; }
        // Phone content nearly full width: at 0.60 the Watch+fav+info
        // row overflowed and fav/info were squeezed off-screen on the
        // owner's phone (hierarchy proof 2026-12-20).
        int contentW = Math.round(w * (matchMode ? (tv ? 0.80f : 0.92f) : (tv ? 0.52f : 0.92f)));
        int exactW = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int exactH = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        // Every full-size layer is measured explicitly (incl.
        // matchBackdrop): onMeasure used to measure only content, so
        // layers FrameLayout never sized stayed 0x0 and never drew.
        backdrop.measure(exactW, exactH);
        backdropFade.measure(exactW, exactH);
        matchBackdrop.measure(exactW, exactH);
        stadium.measure(exactW, exactH);
        shade.measure(exactW, exactH);
        content.measure(MeasureSpec.makeMeasureSpec(contentW, MeasureSpec.EXACTLY),
                exactH);
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        int w = right - left, h = bottom - top;
        if (w <= 0 || h <= 0) return;
        // Root cause of the plain-black hero (v1.44/v1.45): onMeasure only
        // measures content, so FrameLayout never sized backdrop/shade —
        // they stayed 0x0 and the artwork never drew. Lay them out here.
        backdrop.layout(0, 0, w, h);
        backdropFade.layout(0, 0, w, h);
        // Stadium photo: full-size under shade + drawn scene. This
        // layout was missing, so the photo loaded into a 0x0 view.
        matchBackdrop.layout(0, 0, w, h);
        stadium.layout(0, 0, w, h);
        shade.layout(0, 0, w, h);
        layoutCrests(w, h);
        boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int contentW = Math.round(w * (matchMode ? (tv ? 0.80f : 0.92f) : (tv ? 0.52f : 0.92f)));
        if (rtl) content.layout(w - contentW, 0, w, h);
        else content.layout(0, 0, contentW, h);
    }

    /** Big crests left/right + league logo above the trophy, exactly
     *  over the drawn fallback slots (team1 reading-start side). */
    private void layoutCrests(int w, int h) {
        if (!matchMode) {
            crest1.layout(0, 0, 0, 0);
            crest2.layout(0, 0, 0, 0);
            leagueLogo.layout(0, 0, 0, 0);
            return;
        }
        boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int size = Math.round(StadiumSceneView.crestSize(w, h));
        int cy = Math.round(h * StadiumSceneView.CREST_CY);
        int x1 = Math.round(w * (rtl ? 0.5f + StadiumSceneView.CREST_DX
                : 0.5f - StadiumSceneView.CREST_DX));
        int x2 = Math.round(w * (rtl ? 0.5f - StadiumSceneView.CREST_DX
                : 0.5f + StadiumSceneView.CREST_DX));
        crest1.layout(x1 - size / 2, cy - size / 2, x1 + size / 2, cy + size / 2);
        crest2.layout(x2 - size / 2, cy - size / 2, x2 + size / 2, cy + size / 2);
        int ls = Math.round(StadiumSceneView.leagueSize(w, h));
        int lcy = Math.round(h * StadiumSceneView.LEAGUE_CY);
        leagueLogo.layout(w / 2 - ls / 2, lcy - ls / 2, w / 2 + ls / 2, lcy + ls / 2);
    }

    public boolean isTv() { return tv; }

    public boolean isWatchFocused() { return watchButton.isFocused(); }

    /** 0=Watch 1=favourite 2=info, -1 none focused. */
    public int focusedAction() {
        if (watchButton.isFocused()) return 0;
        if (favButton.isFocused()) return 1;
        if (infoButton.isFocused()) return 2;
        return -1;
    }

    public int visibleActions() {
        int n = 0;
        if (watchButton.getVisibility() == View.VISIBLE) n++;
        if (favButton.getVisibility() == View.VISIBLE) n++;
        if (infoButton.getVisibility() == View.VISIBLE) n++;
        return Math.max(1, n);
    }

    public boolean focusAction(int idx) {
        View v = idx == 0 ? watchButton : idx == 1 ? favButton : infoButton;
        return v.getVisibility() == View.VISIBLE && v.requestFocus();
    }

    /**
     * Rows scrolled over the fixed scene: hero text/buttons/dots fade
     * out so only the backdrop remains as background (owner v1.59 B).
     * Buttons stay focusable; the focus ladder restores content first.
     */
    public boolean isBackdropProven() { return backdropProven || matchMode; }

    /**
     * Fixed zones (phase 2026-12-20): when rows cover the scene and
     * the focused card drives this Hero, the text block lifts above
     * the row zone and shrinks (title/desc one line), so the row
     * title can never overlap a Hero description line by construction.
     */
    private boolean rowsOverZone;
    public void setRowsOverZone(boolean over) {
        rowsOverZone = over;
        if (!tv) return;
        // Desc leaves the row zone entirely: title+meta only above it.
        // Focused-card Hero keeps its description above the row zone
        // (owner field defect: top vanished/clipped on CW focus).
        desc.setVisibility(over && !focusMode ? View.GONE : View.VISIBLE);
        title.setMaxLines(over && !focusMode ? 1 : 2);
        int pad = Theme.dp(getContext(), 48);
        content.setPadding(pad, Theme.dp(getContext(), 44), pad,
                Theme.dp(getContext(), over ? 262 : 84));
        requestLayout();
    }

    public void setSceneOnly(boolean sceneOnly) {
        desiredSceneOnly = sceneOnly;
        applySceneOnly();
    }

    private void applySceneOnly() {
        boolean allowed = TrustPolicy.sceneOnlyAllowed(
                backdropProven, matchMode, desiredSceneOnly);
        if (desiredSceneOnly && !allowed) {
            Guard.count("ui.sceneOnlyBlocked");
            Guard.log(Level.WARN, "ui", "sceneOnly blocked: backdrop not proven");
        }
        content.animate().cancel();
        // v1.93: rows covering the text zone must fade Hero text even
        // when backdrop is unproven; collision is worse than gradient.
        // v1.96 field defect: match artwork (stadium/crests/league)
        // stayed opaque over the channel grid; it is foreground too.
        float fg = desiredSceneOnly && !focusMode ? 0f : 1f;
        content.animate().alpha(fg).setDuration(220).start();
        stadium.animate().alpha(fg).setDuration(220).start();
        crest1.animate().alpha(fg).setDuration(220).start();
        crest2.animate().alpha(fg).setDuration(220).start();
        leagueLogo.animate().alpha(fg).setDuration(220).start();
        matchBackdrop.animate().alpha(desiredSceneOnly ? 0.12f : 1f)
                .setDuration(220).start();
        backdrop.animate().alpha(desiredSceneOnly ? 0.35f : 1f)
                .setDuration(220).start();
    }

    /** Hard visibility reset on return to Home (v1.64 black screen). */
    public void resetVisibility() {
        desiredSceneOnly = false;
        content.animate().cancel();
        animate().cancel();
        backdrop.animate().cancel();
        backdropFade.animate().cancel();
        content.setAlpha(1f);
        content.setVisibility(View.VISIBLE);
        backdrop.setVisibility(View.VISIBLE);
        backdrop.setAlpha(1f);
        stadium.setVisibility(matchMode ? View.VISIBLE : View.GONE);
        stadium.setAlpha(1f);
        crest1.setAlpha(1f); crest2.setAlpha(1f); leagueLogo.setAlpha(1f);
        matchBackdrop.setAlpha(1f);
        matchBackdrop.setVisibility(matchMode
                && matchBackdrop.getDrawable() != null
                ? View.VISIBLE : View.GONE);
        shade.setVisibility(View.VISIBLE);
        setAlpha(1f);
        setVisibility(View.VISIBLE);
        invalidate();
    }

    public boolean requestInitialFocus() {
        return watchButton.getVisibility() == View.VISIBLE && watchButton.requestFocus();
    }

    /** Legacy bind kept for placeholder/empty states. */
    public void bind(String label, String heading, String description, String imageUrl,
                     View.OnClickListener playAction, View.OnClickListener detailsAction) {
        bindRich(label, heading, "", description, imageUrl, false,
                playAction, null, detailsAction);
    }

    public void bindRich(String label, String heading, String metaLine, String description,
                         String imageUrl, boolean isFav,
                         View.OnClickListener playAction,
                         View.OnClickListener favAction,
                         View.OnClickListener detailsAction) {
        bindRich(label, heading, metaLine, description, imageUrl, imageUrl, false, isFav,
                playAction, favAction, detailsAction);
    }

    /** TMDB-enriched bind. Scene only: no floating poster element
     *  anywhere (owner order 2026-12-16). */
    public void bindRich(String label, String heading, String metaLine, String description,
                         String backdropUrl, String posterUrl, boolean hasRealBackdrop,
                         boolean isFav,
                         View.OnClickListener playAction,
                         View.OnClickListener favAction,
                         View.OnClickListener detailsAction) {
        matchMode = false;
        matchGen++;
        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(),
                content.getPaddingRight(), Theme.dp(getContext(), tv ? (focusMode || rowsOverZone ? 262 : 84) : 34));
        setBackground(baseBg);
        stadium.setVisibility(View.GONE);
        matchBackdrop.setVisibility(View.GONE);
        crest1.setVisibility(View.GONE);
        crest2.setVisibility(View.GONE);
        leagueLogo.setVisibility(View.GONE);
        title.setTextSize(tv ? 42 : 26);
        title.setMaxLines(2);
        titleLp.topMargin = Theme.dp(getContext(), 14);
        metaLp.topMargin = Theme.dp(getContext(), 6);
        actionsLp.topMargin = Theme.dp(getContext(), 16);
        badge.setBackground(tv ? null : badgePill(getContext()));
        infoButton.setText("i");
        infoButton.setTextSize(20);
        infoButton.setPadding(0, 0, 0, 0);
        infoLp.width = Theme.dp(getContext(), 46);
        infoButton.setLayoutParams(infoLp);
        chipsLabel.setVisibility(View.GONE);
        chipsRow.setVisibility(View.GONE);
        favButton.setTextSize(20);
        watchButton.setText("\u25B6  " + getContext().getString(R.string.hero_watch));
        String imageUrl = posterUrl;
        String badgeText = label == null || label.trim().isEmpty()
                ? getContext().getString(R.string.hero_featured_tonight) : label;
        if (tv) {
            badge.setText(badgeText);
            badge.setTextColor(Theme.TEXT);
        } else {
            SpannableString bs = new SpannableString("\u25CF  " + badgeText);
            bs.setSpan(new ForegroundColorSpan(DesignTokens.COLOR_FFFF4545), 0, 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            badge.setText(bs);
        }
        title.setText(heading == null ? "" : heading);
        meta.setText(metaLine == null ? "" : metaLine);
        meta.setVisibility(metaLine == null || metaLine.isEmpty() ? View.GONE : View.VISIBLE);
        desc.setText(description == null ? "" : description);
        desc.setVisibility(description == null || description.isEmpty() ? View.GONE : View.VISIBLE);

        watchButton.setContentDescription(getContext().getString(R.string.hero_watch));
        favButton.setContentDescription(getContext().getString(
                isFav ? R.string.hero_fav_remove : R.string.hero_fav_add));
        infoButton.setContentDescription(getContext().getString(R.string.home_details));
        watchButton.setOnClickListener(playAction);
        watchButton.setVisibility(playAction == null || focusMode ? View.GONE : View.VISIBLE);
        favButton.setOnClickListener(favAction);
        favButton.setVisibility(favAction == null || focusMode ? View.GONE : View.VISIBLE);
        favButton.setTag(isFav);
        favButton.setText(isFav ? "\u2713" : "+");
        favButton.setTextColor(isFav ? Theme.GOLD : Theme.TEXT);
        favButton.setBackground(roundBg(getContext(), favButton.isFocused(), isFav));
        infoButton.setOnClickListener(detailsAction);
        infoButton.setVisibility(detailsAction == null || focusMode ? View.GONE : View.VISIBLE);

        // hasRealBackdrop gate honoured: a poster/logo is NEVER
        // enlarged as the scene and never counts as a proven
        // backdrop (sceneOnly stays blocked). No real backdrop =
        // honest gradient + text until enrichment proves one.
        String bgUrl = hasRealBackdrop && backdropUrl != null
                && !backdropUrl.trim().isEmpty() ? backdropUrl.trim() : null;
        DiagLog.log(getContext(), "hero bind backdropEmpty="
                + (backdropUrl == null || backdropUrl.trim().isEmpty())
                + " bgHost=" + hostOf(bgUrl) + " shown=" + hostOf(backdropUrlShown)
                + " drawable=" + (backdrop.getDrawable() != null));
        if (bgUrl == null || bgUrl.trim().isEmpty()) {
            if (!backdropUrlShown.isEmpty() || backdrop.getDrawable() == null) {
                Guard.count("ui.emptyBackdrop");
                Guard.log(Level.WARN, "ui", "hero empty backdrop");
            }
            backdropUrlShown = "";
            backdropProven = false;
            loadAttempts = 0;
            backdrop.setTag(null);
            backdrop.setImageDrawable(null);
            backdropFade.setTag(null);
            backdropFade.setImageDrawable(null);
            backdropFade.setAlpha(0f);
            applySceneOnly(); // unproven: content must come back
        } else if (!bgUrl.equals(backdropUrlShown) || backdrop.getDrawable() == null) {
            if (!bgUrl.equals(backdropUrlShown)) { loadAttempts = 0; backdropProven = false; }
            backdropUrlShown = bgUrl;
            loadScene(bgUrl);
        }
        shade.setBackground(buildShade(getContext()));
    }

    // v1.93: dead network backdrop chain (Wikimedia/TheSportsDB)
    // removed; Premium A bundled asset is the only match backdrop.

    public boolean isMatchMode() { return matchMode; }

    /** True when (x,y) in this view's coords hits a visible action/chip. */
    public boolean isPointOnAction(float x, float y) {
        View[] acts = {watchButton, favButton, infoButton};
        int[] loc = new int[2]; getLocationOnScreen(loc);
        for (View a : acts) if (a.getVisibility() == VISIBLE) {
            int[] al = new int[2]; a.getLocationOnScreen(al);
            float ax = al[0] - loc[0], ay = al[1] - loc[1];
            if (x >= ax && x <= ax + a.getWidth() && y >= ay && y <= ay + a.getHeight()) return true;
        }
        for (View ch : chipViews) if (ch.getVisibility() == VISIBLE) {
            int[] al = new int[2]; ch.getLocationOnScreen(al);
            float ax = al[0] - loc[0], ay = al[1] - loc[1];
            if (x >= ax && x <= ax + ch.getWidth() && y >= ay && y <= ay + ch.getHeight()) return true;
        }
        return false;
    }

    public int focusedChip() {
        for (int i = 0; i < chipViews.size(); i++)
            if (chipViews.get(i).isFocused()) return i;
        return -1;
    }

    public int chipCount() { return chipViews.size(); }

    public boolean focusChip(int i) {
        if (i < 0 || i >= chipViews.size()) return false;
        return chipViews.get(i).requestFocus();
    }

    private GradientDrawable chipBg(Context c, boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(focused ? DesignTokens.COLOR_E612071F : DesignTokens.COLOR_9E12071F); // Model A ghost, no green
        g.setCornerRadius(Theme.dp(c, 999));
        // Golden ring on focus only; never a white border.
        g.setStroke(Theme.dp(c, focused ? 3 : 1.5f),
                focused ? Theme.GOLD : DesignTokens.COLOR_66EFC362);
        return g;
    }

    /** Live countdown line refresh without rebinding the whole slide. */
    public void updateMatchMeta(String metaLine) {
        if (!matchMode) return;
        meta.setText(metaLine == null ? "" : metaLine);
        meta.setVisibility(metaLine == null || metaLine.isEmpty()
                ? View.GONE : View.VISIBLE);
    }

    /**
     * Match slide bind: stadium scene background, badge, teams title,
     * countdown meta, broadcaster chips from the user's own sources
     * (playable, D-pad reachable), gold Watch (hidden when no matched
     * channel — honest), remind pill in the favourite slot.
     */
    public void bindMatch(String badgeText, String heading, String metaLine,
                          String channelsLabel,
                          java.util.List<Channel> channels,
                          String team1, String team2,
                          String display1, String display2,
                          String leagueCode, String leagueName,
                          boolean reminderSet, boolean live,
                          View.OnClickListener watchAction,
                          View.OnClickListener remindAction,
                          View.OnClickListener detailsAction,
                          java.util.function.Consumer<Channel> chipAction) {
        matchMode = true;
        backdropProven = false;
        final int gen = ++matchGen;
        // Compact match block: badge+title+meta+label+chips+actions
        // must end below the crest/team-name zone (names end ~46% of
        // height) instead of colliding with it, and clear the dots.
        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(),
                content.getPaddingRight(), Theme.dp(getContext(), tv ? 44 : 24));
        titleLp.topMargin = Theme.dp(getContext(), 6);
        metaLp.topMargin = Theme.dp(getContext(), 2);
        chipsLabelLp.topMargin = Theme.dp(getContext(), 8);
        chipsLp.topMargin = Theme.dp(getContext(), 6);
        actionsLp.topMargin = Theme.dp(getContext(), 10);
        // Model A «ليلة الملعب» (owner approved 2026-12-19): bundled
        // premium night-stadium photo is the background; black gradient
        // base is the honest fallback if the asset ever fails. No green,
        // no network backdrop (a fetched photo would break the model).
        setBackground(baseBg);
        backdropUrlShown = "";
        backdrop.setImageDrawable(null);
        backdropFade.setImageDrawable(null);
        backdropFade.setAlpha(0f);
        stadium.setMatch(team1, team2, display1, display2, leagueCode, leagueName);
        stadium.setCompositionOnly(true);
        stadium.setVisibility(View.VISIBLE);
        stadium.setAlpha(1f);
        if (matchBackdrop.getDrawable() == null)
            matchBackdrop.setImageResource(R.drawable.match_stadium_night);
        matchBackdrop.setVisibility(View.VISIBLE);
        // Big crests + league logo from our API; drawn initial shield /
        // league emblem stays until (unless) the artwork loads.
        loadCrest(crest1, MatchPolicy.teamCrestUrl(team1), 0, gen);
        loadCrest(crest2, MatchPolicy.teamCrestUrl(team2), 1, gen);
        loadCrest(leagueLogo, MatchPolicy.leagueCrestUrl(leagueCode), 2, gen);
        shade.setBackground(buildShade(getContext()));

        badge.setText(badgeText == null ? "" : badgeText);
        if (live) {
            // LIVE badge only inside the true live window.
            GradientDrawable liveBg = new GradientDrawable();
            liveBg.setColor(Theme.LIVE);
            liveBg.setCornerRadius(Theme.dp(getContext(), 999));
            badge.setBackground(liveBg);
            badge.setTextColor(DesignTokens.ON_LIVE);
            badge.setPadding(Theme.dp(getContext(), 14), Theme.dp(getContext(), 4),
                    Theme.dp(getContext(), 14), Theme.dp(getContext(), 4));
        } else {
            badge.setBackground(tv ? null : badgePill(getContext()));
            badge.setTextColor(Theme.GOLD);
            badge.setPadding(tv ? 0 : Theme.dp(getContext(), 13),
                    Theme.dp(getContext(), 4),
                    tv ? 0 : Theme.dp(getContext(), 13),
                    Theme.dp(getContext(), 4));
        }
        title.setTextSize(tv ? 26 : 22);
        title.setMaxLines(1);
        title.setText(heading == null ? "" : heading);
        updateMatchMeta(metaLine);
        desc.setText("");
        desc.setVisibility(View.GONE);

        chipsLabel.setText(channelsLabel == null ? "" : channelsLabel);
        chipsLabel.setVisibility(View.VISIBLE);
        chipsRow.removeAllViews();
        chipViews.clear();
        if (channels != null) {
            for (Channel ch : channels) {
                final Channel target = ch;
                String q = Theme.qualityBadge(ch.name);
                String label = (q.isEmpty() ? "" : q + "  ") + ch.name;
                TextView chip = Theme.text(getContext(), label, 13, Theme.TEXT, true);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                chip.setMaxWidth(Theme.dp(getContext(), 150));
                chip.setIncludeFontPadding(false);
                chip.setMinHeight(Theme.dp(getContext(), 40));
                chip.setPadding(Theme.dp(getContext(), 14), Theme.dp(getContext(), 8),
                        Theme.dp(getContext(), 14), Theme.dp(getContext(), 8));
                chip.setFocusable(true);
                chip.setBackground(chipBg(getContext(), false));
                chip.setOnFocusChangeListener((v, f) -> {
                    v.setBackground(chipBg(v.getContext(), f));
                    v.animate().scaleX(f ? 1.06f : 1f).scaleY(f ? 1.06f : 1f)
                            .setDuration(Theme.FOCUS_MS).start();
                });
                chip.setOnClickListener(v -> {
                    if (chipAction != null) chipAction.accept(target);
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
                if (!chipViews.isEmpty()) clp.setMarginStart(Theme.dp(getContext(), 10));
                chipsRow.addView(chip, clp);
                chipViews.add(chip);
            }
        }
        chipsRow.setVisibility(chipViews.isEmpty() ? View.GONE : View.VISIBLE);

        watchButton.setText("\u25B6  " + getContext().getString(R.string.hero_watch));
        watchButton.setContentDescription(getContext().getString(R.string.hero_watch));
        watchButton.setOnClickListener(watchAction);
        watchButton.setVisibility(watchAction == null ? View.GONE : View.VISIBLE);

        favButton.setTextSize(14);
        favButton.setText(reminderSet
                ? "\u2713  " + getContext().getString(R.string.match_remind_set)
                : "\uD83D\uDD14  " + getContext().getString(R.string.match_remind));
        favButton.setTag(reminderSet);
        favButton.setTextColor(reminderSet ? Theme.GOLD : Theme.TEXT);
        favButton.setBackground(roundBg(getContext(), favButton.isFocused(), reminderSet));
        favButton.setContentDescription(getContext().getString(R.string.match_remind));
        favButton.setOnClickListener(remindAction);
        favButton.setVisibility(remindAction == null ? View.GONE : View.VISIBLE);

        infoButton.setTextSize(14);
        infoButton.setText(getContext().getString(R.string.home_details));
        infoButton.setPadding(Theme.dp(getContext(), 18), 0,
                Theme.dp(getContext(), 18), 0);
        infoLp.width = LayoutParams.WRAP_CONTENT;
        infoButton.setLayoutParams(infoLp);
        infoButton.setTag(false);
        infoButton.setTextColor(Theme.TEXT);
        infoButton.setBackground(roundBg(getContext(), infoButton.isFocused(), false));
        infoButton.setContentDescription(
                getContext().getString(R.string.home_details));
        infoButton.setOnClickListener(detailsAction);
        infoButton.setVisibility(detailsAction == null || focusMode ? View.GONE : View.VISIBLE);
        requestLayout();
    }

    private void loadCrest(final ImageView view, String url,
                           final int slot, final int gen) { loadCrest(view,url,slot,gen,0); }
    private void loadCrest(final ImageView view, String url,
                           final int slot, final int gen, final int attempt) {
        view.setVisibility(View.GONE);
        view.setImageDrawable(null);
        if (url == null || url.isEmpty()) {
            stadium.setCrestLoaded(slot, false);
            return;
        }
        ImageLoader.loadPriority(view, url, 512, 512,
                () -> {
                    if (gen != matchGen || !matchMode) return;
                    stadium.setCrestLoaded(slot, true); // drawn shield off first
                    view.setAlpha(1f);
                    view.setVisibility(View.VISIBLE);
                },
                () -> {
                    if (gen != matchGen || !matchMode) return;
                    if (attempt >= 2) { stadium.setCrestLoaded(slot, false); return; }
                    view.postDelayed(() -> {
                        if (gen == matchGen && matchMode && attempt < 2) loadCrest(view, url, slot, gen, attempt + 1);
                    }, 1500L);
                });
    }

    /** Draw the scene at drawn size (backdrop <=1280x720), crossfading
     *  via the second layer, retrying transient failures with backoff
     *  instead of marking a failed URL as shown forever. */
    private static String hostOf(String u) {
        try { return u == null || u.isEmpty() ? "-" : new java.net.URL(u).getHost(); }
        catch (Exception e) { return "?"; }
    }

    private void loadScene(final String url) {
        loadAttempts++;
        DiagLog.log(getContext(), "hero loadScene attempt=" + loadAttempts
                + " host=" + hostOf(url));
        int reqW = tv ? 1280 : 900, reqH = tv ? 720 : 540;
        final boolean crossfade = backdrop.getDrawable() != null
                && !url.equals(backdrop.getTag());
        final ImageView target = crossfade ? backdropFade : backdrop;
        ImageLoader.loadBackdrop(target, url, reqW, reqH, () -> {
            DiagLog.log(getContext(), "hero scene loaded crossfade=" + crossfade);
            if (!url.equals(backdropUrlShown)) return;
            loadAttempts = 0;
            backdropProven = true;
            applySceneOnly();
            if (crossfade) {
                backdropFade.animate().alpha(1f).setDuration(320)
                        .withEndAction(() -> {
                            backdrop.setImageDrawable(backdropFade.getDrawable());
                            backdrop.setTag(backdropFade.getTag());
                            backdropFade.setImageDrawable(null);
                            backdropFade.setTag(null);
                            backdropFade.setAlpha(0f);
                        }).start();
            }
        }, () -> {
            if (!url.equals(backdropUrlShown)) return;
            if (loadAttempts < 4) {
                retryH.postDelayed(() -> {
                    if (url.equals(backdropUrlShown) && isAttachedToWindow())
                        loadScene(url);
                }, loadAttempts * 2000L);
            } else {
                Guard.count("ui.emptyBackdrop");
                Guard.log(Level.WARN, "ui", "hero backdrop load failed after retries");
                backdropUrlShown = "";
                backdropProven = false;
                applySceneOnly();
                loadAttempts = 0;
            }
        });
    }

    @Override protected void onDetachedFromWindow() {
        retryH.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    /** One exact-stop linear shade layer (Model A). Static: drawn once
     *  per invalidation, no per-frame cost. */
    private static final class StopShade extends android.graphics.drawable.Drawable {
        static final int TOP = 0, BOTTOM = 1, SIDE = 2;
        private final int kind; private final boolean rtl;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        StopShade(int kind, boolean rtl) { this.kind = kind; this.rtl = rtl; }
        @Override public void draw(android.graphics.Canvas cv) {
            android.graphics.Rect b = getBounds();
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            android.graphics.LinearGradient g;
            if (kind == TOP) {
                g = new android.graphics.LinearGradient(0, 0, 0, h,
                        new int[]{DesignTokens.COLOR_A82A154C, DesignTokens.COLOR_002A154C},
                        new float[]{0f, 0.24f},
                        android.graphics.Shader.TileMode.CLAMP);
            } else if (kind == BOTTOM) {
                g = new android.graphics.LinearGradient(0, h, 0, 0,
                        new int[]{DesignTokens.COLOR_EB2A154C, DesignTokens.COLOR_002A154C},
                        new float[]{0f, 0.52f},
                        android.graphics.Shader.TileMode.CLAMP);
            } else if (rtl) {
                g = new android.graphics.LinearGradient(w, 0, 0, 0,
                        new int[]{DesignTokens.COLOR_802A154C, DesignTokens.COLOR_002A154C},
                        new float[]{0f, 0.58f},
                        android.graphics.Shader.TileMode.CLAMP);
            } else {
                g = new android.graphics.LinearGradient(0, 0, w, 0,
                        new int[]{DesignTokens.COLOR_802A154C, DesignTokens.COLOR_002A154C},
                        new float[]{0f, 0.58f},
                        android.graphics.Shader.TileMode.CLAMP);
            }
            paint.setShader(g);
            cv.drawRect(b, paint);
            paint.setShader(null);
        }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) {
            paint.setColorFilter(cf);
        }
        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }
}
