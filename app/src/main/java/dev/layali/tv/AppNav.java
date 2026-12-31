package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import dev.layali.tv.guard.Guard;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Responsive navigation shell:
 *  - phone: floating bottom bar with the five model destinations
 *    (owner approved 2026-12-23: home, live, movies, series, account;
 *    account fifth behind the R circle with its source-status ring,
 *    Settings inside Account — see phone.PhonePolicy);
 *  - TV: floating transparent TOP BAR over the full-bleed scene
 *    (owner order 2026-12-31, v1.145: glass sidebar reverted) —
 *    crescent identity, TEXT sections (no section icons), search icon,
 *    R account icon with its source-status ring. No side rail, no
 *    glass panel. Gold marks the current section only (thin
 *    underline); the focused item is white. Left/Right move in the
 *    bar, Down enters content, Up stays. Sections switch on OK only,
 *    never on focus pass.
 */
public final class AppNav {
    public static final String TAB_HOME = "home";
    public static final String TAB_LIVE = "live";
    public static final String TAB_MOVIES = "movies";
    public static final String TAB_SERIES = "series";
    public static final String TAB_ACCOUNT = "account";
    public static final String TAB_FAV = "fav";
    public static final String TAB_GUIDE = "guide";

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final Map<View, NavState> STATES = new WeakHashMap<>();

    private AppNav() {}

    private static final class Item {
        String tab;          // destination tab, or "search"/"account" action
        View holder;
        ImageView icon;
        TextView label;
        View underline;
    }

    private static final class NavState {
        final List<Item> items = new ArrayList<>();
        boolean tv;
        boolean liveNoZoom; // Live screen: R focus is colour/border only
        String activeTab;
        String searchMode;
        // Weak refs ONLY: STATES is keyed by the root view in a
        // WeakHashMap, but a value strongly referencing the Activity
        // (or any view under the root) keeps the key — and the whole
        // dead screen — alive forever.
        java.lang.ref.WeakReference<Context> contextRef;
        java.lang.ref.WeakReference<View> hostRef;
        java.lang.ref.WeakReference<View> accountHubRef;
        java.lang.ref.WeakReference<View> scrimRef;
        // Focus memory is a stable KEY STRING (tag/desc/text hint +
        // structural path / adapter position, see focusKeyOf), never
        // a WeakReference<View>: a recycled or rebuilt view is a
        // different object bound to different content, so remembering
        // the object restored the wrong card — or nothing once it
        // was collected. The key re-resolves against the live tree.
        String lastContentFocusKey;
        java.lang.ref.WeakReference<android.view.Window> windowRef;
        boolean swallowOkUp;

        Context context() {
            return contextRef == null ? null : contextRef.get();
        }
        View host() { return hostRef == null ? null : hostRef.get(); }
        View accountHub() {
            return accountHubRef == null ? null : accountHubRef.get();
        }
        View scrim() { return scrimRef == null ? null : scrimRef.get(); }
        void clear() {
            items.clear();
            contextRef = null;
            hostRef = null;
            accountHubRef = null;
            scrimRef = null;
            lastContentFocusKey = null;
            windowRef = null;
        }
    }

    private static <T> java.lang.ref.WeakReference<T> weak(T v) {
        return v == null ? null : new java.lang.ref.WeakReference<>(v);
    }

    private static int dp(Context c, float v) { return Theme.dp(c, v); }

    /** Wrap a screen's content with the navigation chrome for this form factor. */
    public static View wrap(Activity a, View content, String active) {
        return wrap(a, content, active, false, null);
    }

    /**
     * @param fullBleedTop TV only: content (Hero scene) runs behind the
     *                     transparent top bar with no top padding.
     * @param searchMode   scope for the top-bar search icon (movies/series/null)
     */
    public static View wrap(Activity a, View content, String active,
                            boolean fullBleedTop, String searchMode) {
        NavState st = new NavState();
        st.tv = UiAdaptive.isTV(a);
        st.liveNoZoom = TAB_LIVE.equals(active);
        st.contextRef = weak((Context) a);
        st.searchMode = searchMode;
        View root;
        if (st.tv) {
            FrameLayout frame = new FrameLayout(a);
            Theme.noClip(frame); // focused hub/bar items never clipped
            Theme.applyBackground(frame);
            content.setBackground(null); // shell owns the ONE background
            if (!fullBleedTop) {
                content.setPadding(content.getPaddingLeft(),
                        content.getPaddingTop() + dp(a, TopBarPolicy.TOPBAR_HEIGHT_DP),
                        content.getPaddingRight(), content.getPaddingBottom());
            }
            frame.addView(content, new FrameLayout.LayoutParams(MATCH, MATCH));
            // Purple gradient scrim behind the floating top bar only:
            // scrolled content passing under the transparent bar is
            // dimmed so section labels stay readable; no solid panel.
            View scrim = new View(a);
            GradientDrawable scrimBg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{DesignTokens.COLOR_B32A154C, DesignTokens.COLOR_592A154C, DesignTokens.COLOR_002A154C});
            scrim.setBackground(scrimBg);
            scrim.setFocusable(false);
            scrim.setClickable(false);
            // Scroll-driven alpha: at rest the scene/page shows through
            // untouched; the scrim only fades in as content scrolls
            // under the bar. No always-on double-dark band.
            scrim.setAlpha(0f);
            st.scrimRef = weak(scrim);
            attachScrimScroll(a, st, content);
            frame.addView(scrim, new FrameLayout.LayoutParams(MATCH,
                    dp(a, TopBarPolicy.TOPBAR_HEIGHT_DP + 28), Gravity.TOP));
            View bar = buildTopBar(a, st);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    MATCH, dp(a, TopBarPolicy.TOPBAR_HEIGHT_DP), Gravity.TOP);
            frame.addView(bar, blp);
            st.hostRef = weak(content);
            root = frame;
            installTopBarFocus(a, st);
        } else {
            final FrameLayout frame = new FrameLayout(a);
            Theme.applyBackground(frame);
            content.setBackground(null); // one background for bar + content
            frame.addView(content, new FrameLayout.LayoutParams(MATCH, MATCH));
            // Reserve room so the floating bar never covers the last row.
            content.setPadding(content.getPaddingLeft(), content.getPaddingTop(),
                    content.getPaddingRight(), content.getPaddingBottom() + dp(a, 100));
            final LinearLayout bar = buildBottomBar(a, st);
            final FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    MATCH, dp(a, dev.layali.tv.phone.PhonePolicy.BOTTOM_BAR_HEIGHT_DP),
                    Gravity.BOTTOM);
            blp.setMargins(dp(a, 6), 0, dp(a, 6), dp(a, 10));
            frame.addView(bar, blp);
            frame.setOnApplyWindowInsetsListener((v, insets) -> {
                int bottom = insets.getSystemWindowInsetBottom();
                blp.bottomMargin = dp(a, 10) + Math.max(0, bottom);
                bar.setLayoutParams(blp);
                return insets;
            });
            root = frame;
        }
        STATES.put(root, st);
        // Cleanup on detach: drop the state, unwrap the window
        // callback, and release every view reference so a finished
        // screen is collectable at once.
        root.addOnAttachStateChangeListener(
                new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {}
                    @Override public void onViewDetachedFromWindow(View v) {
                        v.removeOnAttachStateChangeListener(this);
                        STATES.remove(v);
                        android.view.Window w = st.windowRef == null
                                ? null : st.windowRef.get();
                        if (w != null
                                && w.getCallback() instanceof TopBarCallback
                                && ((TopBarCallback) w.getCallback()).state == st)
                            w.setCallback(
                                    ((TopBarCallback) w.getCallback()).original);
                        st.clear();
                    }
                });
        applyActive(st, active);
        return root;
    }

    /** Re-colour the active destination without rebuilding the screen. */
    public static void setActive(Activity a, String tab) {
        NavState st = stateOf(a);
        if (st != null) applyActive(st, tab);
    }

    /** Focus the current section in the top bar (full-screen Hero pages
     *  land on the Hero + bar first, like Home; Down enters content). */
    public static void focusTopBar(Activity a) {
        NavState st = stateOf(a);
        if (st != null) returnToTopBar(st);
    }

    /** Refresh the top-bar R source-status ring (call on resume). */
    public static void refreshChrome(Activity a) {
        NavState st = stateOf(a);
        if (st != null && st.accountHub() != null)
            refreshAccountHub(st.accountHub());
    }

    /** Scroll-driven top-bar scrim alpha (0 at rest, 1 scrolled). */
    public static void setScrimAlpha(Activity a, float alpha) {
        NavState st = stateOf(a);
        if (st != null && st.scrim() != null)
            st.scrim().setAlpha(Math.max(0f, Math.min(1f, alpha)));
    }

    private static void attachScrimScroll(final Activity a, final NavState st,
                                          View content) {
        View scroller = firstScroller(content);
        if (scroller instanceof androidx.recyclerview.widget.RecyclerView) {
            ((androidx.recyclerview.widget.RecyclerView) scroller)
                    .addOnScrollListener(
                    new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                        public void onScrolled(
                                androidx.recyclerview.widget.RecyclerView rv,
                                int dx, int dy) {
                            int off = rv.computeVerticalScrollOffset();
                            if (st.scrim() != null)
                                st.scrim().setAlpha(Math.max(0f, Math.min(1f,
                                        off / (float) dp(a, 120))));
                        }
                    });
        } else if (scroller instanceof android.widget.ScrollView) {
            scroller.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (st.scrim() != null)
                    st.scrim().setAlpha(Math.max(0f, Math.min(1f,
                            y / (float) dp(a, 120))));
            });
        }
    }

    private static View firstScroller(View v) {
        if (v instanceof androidx.recyclerview.widget.RecyclerView
                || v instanceof android.widget.ScrollView) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstScroller(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    private static NavState stateOf(Activity a) {
        View content = a.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup) || ((ViewGroup) content).getChildCount() == 0)
            return null;
        return STATES.get(((ViewGroup) content).getChildAt(0));
    }

    private static void applyActive(NavState st, String active) {
        final boolean changed = active != null && !active.equals(st.activeTab);
        st.activeTab = active;
        for (Item it : st.items) {
            boolean on = it.tab != null && it.tab.equals(active);
            if (it.icon != null && st.tv && !"account".equals(it.tab)) {
                int color = on ? Theme.ACCENT : Theme.MUTED;
                it.icon.setColorFilter(color);
                it.icon.setTag(color);
            } else if (it.icon != null && !st.tv) {
                int color = on ? Theme.ACCENT : Theme.MUTED; // current section: gold glyph
                it.icon.setColorFilter(color);
                it.icon.setTag(color);
            }
            if (it.label != null) {
                boolean focused = it.holder != null && it.holder.isFocused();
                // Gold = current section only; focused = white. Never two golds.
                it.label.setTextColor(on ? Theme.ACCENT
                        : focused ? Theme.TEXT : Theme.MUTED);
                Context ctx = st.context();
                if (ctx != null) it.label.setTypeface(on || focused
                        ? Theme.bold(ctx) : Theme.regular(ctx));
            }
            if (it.underline != null)
                it.underline.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            // Accessibility: the bar must SAY which section is current,
            // not only colour it gold (colour is invisible to TalkBack and
            // to colour-blind viewers). setSelected lets the platform
            // report "selected" alongside the label.
            if (it.holder != null && it.tab != null) {
                Context ctxA = st.context();
                String base = it.label != null ? it.label.getText().toString() : "";
                String desc = (on && ctxA != null && !base.isEmpty())
                        ? ctxA.getString(R.string.a11y_current, base) : base;
                A11y.describe(it.holder, desc);
                A11y.current(it.holder, on);
            }
        }
        // Announce a real section change once. applyActive also runs on
        // every resume and focus repaint, so announcing unconditionally
        // would talk over the viewer.
        if (changed) {
            Context ctxC = st.context();
            for (Item it : st.items) {
                if (it.tab != null && it.tab.equals(active)
                        && it.label != null && ctxC != null) {
                    A11y.announce(st.host(), ctxC.getString(
                            R.string.a11y_current, it.label.getText().toString()));
                    break;
                }
            }
        }
    }

    // ---------------------------------------------------------------- phone

    private static LinearLayout buildBottomBar(Context c, NavState st) {
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackground(Theme.glassCard(c, 24)); // Stitch glass bottom bar
        bar.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6));
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE); // ar RTL, en LTR

        // Five model destinations in PhonePolicy order; account fifth.
        for (String tab : dev.layali.tv.phone.PhonePolicy.DESTINATIONS) {
            switch (tab) {
                case TAB_HOME:
                    addPhoneItem(c, st, bar, R.drawable.ic_nav_home,
                            c.getString(R.string.phone_nav_home), TAB_HOME);
                    break;
                case TAB_LIVE:
                    addPhoneItem(c, st, bar, R.drawable.ic_nav_live,
                            c.getString(R.string.phone_nav_live), TAB_LIVE);
                    break;
                case TAB_MOVIES:
                    addPhoneItem(c, st, bar, R.drawable.ic_nav_movies,
                            c.getString(R.string.phone_nav_movies), TAB_MOVIES);
                    break;
                case TAB_SERIES:
                    addPhoneItem(c, st, bar, R.drawable.ic_nav_series,
                            c.getString(R.string.phone_nav_series), TAB_SERIES);
                    break;
                case TAB_ACCOUNT:
                    addPhoneAccountItem(c, st, bar);
                    break;
                default:
                    break;
            }
        }
        return bar;
    }

    private static void addPhoneItem(Context c, NavState st, LinearLayout bar,
                                     int iconRes, String label, final String tab) {
        final Item it = new Item();
        it.tab = tab;
        LinearLayout item = phoneItemShell(c, label);
        it.holder = item;

        it.icon = Theme.icon(c, iconRes, 24, Theme.MUTED);
        item.addView(it.icon, new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)));
        it.label = phoneItemLabel(c, label);
        item.addView(it.label, phoneLabelParams(c));

        // Focus: icon grows + darkens only. No box, no border, no background container.
        Theme.focusFxIcon(item, it.icon, it.label, () -> applyActive(st, st.activeTab));
        item.setOnClickListener(v -> go((Activity) c, tab));
        bar.addView(item, phoneItemParams(c));
        st.items.add(it);
    }

    /**
     * Fifth destination حسابي: the R circle itself (profile initial +
     * source-status ring green/red/amber — the ring is an alert and
     * is never removed), label under it, same floating look as tabs.
     * Settings, sources and sync live inside the Account page.
     */
    private static void addPhoneAccountItem(Context c, NavState st,
                                            LinearLayout bar) {
        final Item it = new Item();
        it.tab = TAB_ACCOUNT;
        String label = c.getString(R.string.phone_nav_account);
        LinearLayout item = phoneItemShell(c, label);
        it.holder = item;

        View hub = accountHub((Activity) c, true);
        // The hub is the glyph, not a second button: the whole item
        // is the touch target and opens Account exactly once.
        hub.setClickable(false);
        hub.setFocusable(false);
        // Compact hub ring is 32dp; scale it into the 24dp glyph
        // slot so the ring is never clipped by the item bounds.
        hub.setScaleX(0.75f);
        hub.setScaleY(0.75f);
        st.accountHubRef = weak(hub);
        item.addView(hub, new LinearLayout.LayoutParams(dp(c, 32), dp(c, 24)));
        it.label = phoneItemLabel(c, label);
        item.addView(it.label, phoneLabelParams(c));

        Theme.focusFxIcon(item, null, it.label,
                () -> applyActive(st, st.activeTab));
        item.setOnClickListener(v -> go((Activity) c, TAB_ACCOUNT));
        bar.addView(item, phoneItemParams(c));
        st.items.add(it);
    }

    private static LinearLayout phoneItemShell(Context c, String label) {
        LinearLayout item = new LinearLayout(c);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(c, 2), dp(c, 6), dp(c, 2), dp(c, 4));
        item.setMinimumHeight(dp(c, 56));
        item.setContentDescription(label);
        // No background container on the item itself — icons float on the solid page background.
        return item;
    }

    private static TextView phoneItemLabel(Context c, String label) {
        TextView tv = Theme.text(c, label,
                dev.layali.tv.phone.PhonePolicy.BOTTOM_BAR_LABEL_SP,
                Theme.MUTED, false);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // Measured fit: the longest model label (مسلسلات, Almarai
        // bold) is wider than a narrow phone's fifth of the bar at
        // 11sp; shrink the label to its measured slot instead of
        // ellipsizing the destination name (layout gate).
        tv.post(() -> {
            int avail = tv.getWidth();
            if (avail <= 0) return;
            android.graphics.Paint paint = tv.getPaint();
            float textW = paint.measureText(tv.getText().toString());
            // 0.94 headroom: the active label turns bold (Almarai
            // bold is ~5% wider) after this measurement.
            if (textW > avail * 0.94f) {
                float size = tv.getTextSize() * avail * 0.94f / textW;
                float min = 9f * c.getResources().getDisplayMetrics().scaledDensity;
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                        Math.max(min, size));
            }
        });
        return tv;
    }

    private static LinearLayout.LayoutParams phoneLabelParams(Context c) {
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(MATCH, WRAP);
        llp.topMargin = dp(c, 2);
        return llp;
    }

    private static LinearLayout.LayoutParams phoneItemParams(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, MATCH, 1f);
        lp.setMargins(dp(c, 2), 0, dp(c, 2), 0);
        return lp;
    }

    // ---------------------------------------------------------------- TV top bar

    private static LinearLayout buildTopBar(final Activity a, final NavState st) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // Reading direction mirrors the whole bar: Arabic sections start
        // from the right with search/R opposite; English the mirror.
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        bar.setBackground(null); // floating over the scene: no panel/frame/glass
        bar.setPadding(dp(a, 48), 0, dp(a, 48), 0);
        Theme.noClip(bar);

        // Crescent identity (click = Home; not a D-pad stop).
        ImageView crescent = new ImageView(a);
        crescent.setImageResource(R.drawable.layali_crescent);
        crescent.setBackground(null);
        crescent.setContentDescription("Layali");
        crescent.setFocusable(false);
        crescent.setClickable(true);
        crescent.setOnClickListener(v -> go(a, TAB_HOME));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(a, 34), dp(a, 34));
        clp.setMarginEnd(dp(a, 10));
        bar.addView(crescent, clp);

        // Text sections only (owner v1.145): no section icons.
        addSection(a, st, bar, R.string.nav_home, TAB_HOME);
        addSection(a, st, bar, R.string.nav_live, TAB_LIVE);
        addSection(a, st, bar, R.string.nav_movies, TAB_MOVIES);
        addSection(a, st, bar, R.string.nav_series, TAB_SERIES);
        addSection(a, st, bar, R.string.nav_fav, TAB_FAV);
        addSection(a, st, bar, R.string.nav_guide, TAB_GUIDE);

        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));

        // Search icon (scoped when the section declares a mode).
        final Item search = new Item();
        search.tab = "search";
        FrameLayout searchHolder = new FrameLayout(a);
        Theme.noClip(searchHolder);
        search.holder = searchHolder;
        search.icon = Theme.icon(a, R.drawable.ic_nav_search, 20, Theme.MUTED);
        searchHolder.addView(search.icon, new FrameLayout.LayoutParams(
                dp(a, 22), dp(a, 22), Gravity.CENTER));
        searchHolder.setContentDescription(a.getString(R.string.search_hint));
        barFocusFx(st, search);
        searchHolder.setOnClickListener(v -> {
            Intent i = new Intent(a, SearchActivity.class);
            if (st.searchMode != null) i.putExtra("mode", st.searchMode);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            a.startActivity(i);
        });
        bar.addView(searchHolder, new LinearLayout.LayoutParams(dp(a, 44), MATCH));
        st.items.add(search);

        // R account icon with the source-status ring (meaning preserved
        // exactly). Settings lives inside this page. In Live the R
        // focus is flat (owner v1.145: no zoom in Live) — colour plus
        // an internal gold border inset, no scale/translation/elevation.
        final Item account = new Item();
        account.tab = "account";
        View hub = accountHub(a, true);
        st.accountHubRef = weak(hub);
        account.holder = hub;
        hub.setOnFocusChangeListener((v, f) -> {
            if (st.liveNoZoom) {
                v.animate().cancel();
                v.setScaleX(1f); v.setScaleY(1f);
                v.setTranslationX(0f); v.setTranslationY(0f);
                v.setTranslationZ(0f); v.setElevation(0f);
                v.setBackground(f ? Theme.flatFocusBorder(a, 16) : null);
            } else {
                v.setBackground(null);
                v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f)
                        .setDuration(Theme.FOCUS_MS).start();
            }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        hlp.setMarginStart(dp(a, 6));
        bar.addView(hub, hlp);
        st.items.add(account);
        return bar;
    }

    private static void addSection(final Activity a, final NavState st,
                                   LinearLayout bar, int labelRes, final String tab) {
        final Item it = new Item();
        it.tab = tab;
        FrameLayout holder = new FrameLayout(a);
        Theme.noClip(holder);
        it.holder = holder;
        it.label = Theme.text(a, a.getString(labelRes), TopBarPolicy.LABEL_SP,
                Theme.MUTED, false);
        it.label.setGravity(Gravity.CENTER);
        it.label.setSingleLine(true);
        it.label.setIncludeFontPadding(false);
        it.label.setShadowLayer(dp(a, 6), 0, dp(a, 1), DesignTokens.COLOR_9912071F);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                WRAP, WRAP, Gravity.CENTER);
        llp.setMargins(dp(a, 13), 0, dp(a, 13), dp(a, 3));
        holder.addView(it.label, llp);
        // Thin gold underline: current section only.
        it.underline = new View(a);
        it.underline.setBackgroundColor(Theme.GOLD);
        FrameLayout.LayoutParams ulp = new FrameLayout.LayoutParams(
                dp(a, 26), Math.max(2, dp(a, 2)), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        ulp.bottomMargin = dp(a, 3);
        holder.addView(it.underline, ulp);
        holder.setContentDescription(a.getString(labelRes));
        barFocusFx(st, it);
        holder.setOnClickListener(v -> {
            if (tab.equals(st.activeTab)) enterContent(st);
            else go(a, tab); // switch on OK only, never on focus pass
        });
        bar.addView(holder, new LinearLayout.LayoutParams(WRAP, MATCH));
        st.items.add(it);
    }

    /** Focused bar item: white + scaled. No fill, frame or glow. */
    private static void barFocusFx(final NavState st, final Item it) {
        it.holder.setFocusable(true);
        it.holder.setClickable(true);
        it.holder.setOnFocusChangeListener((v, f) -> {
            v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f)
                    .setDuration(Theme.FOCUS_MS).start();
            if (it.icon != null) {
                boolean on = it.tab != null && it.tab.equals(st.activeTab);
                it.icon.setColorFilter(on ? Theme.ACCENT
                        : f ? Theme.TEXT : Theme.MUTED);
            }
            applyActive(st, st.activeTab);
        });
    }

    // ------------------------------------------------------------ top-bar focus

    private static boolean isDescendant(View v, View ancestor) {
        for (View cur = v; cur != null; cur = cur.getParent() instanceof View
                ? (View) cur.getParent() : null) {
            if (cur == ancestor) return true;
        }
        return false;
    }

    private static Item barItemOf(NavState st, View focused) {
        if (focused == null) return null;
        for (Item it : st.items) if (it.holder == focused) return it;
        return null;
    }

    private static View firstFocusable(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v.isFocusable()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstFocusable(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    private static void enterContent(NavState st) {
        // Remembered content focus first (stable key, re-resolved
        // against the live tree); first-in-tree only as last resort.
        if (restoreFocusKey(st.host(), st.lastContentFocusKey)) return;
        View target = firstFocusable(st.host());
        if (target != null) target.requestFocus();
    }

    /** Record the focused content view's stable key (post-dispatch,
     *  so it is where focus LANDED, not where it left from). */
    public static void rememberFocus(Activity a, View focused) {
        NavState st = stateOf(a);
        if (st == null || focused == null) return;
        if (barItemOf(st, focused) != null) return; // bar is not content
        if (!isDescendant(focused, st.host())) return;
        String key = focusKeyOf(st.host(), focused);
        if (key != null) st.lastContentFocusKey = key;
    }

    /** Restore the remembered content focus, if it still resolves. */
    public static boolean restoreRememberedFocus(Activity a) {
        NavState st = stateOf(a);
        return st != null && restoreFocusKey(st.host(), st.lastContentFocusKey);
    }

    // ------------------------------------------------ stable focus keys

    /**
     * Stable identity of a focusable view as a key string, derived
     * from its tag / content description / text when it carries one,
     * plus its structural address under {@code root}: child-index
     * path, with RecyclerView items addressed by ADAPTER POSITION
     * (child indices churn on scroll/recycle; positions do not).
     * The view's own tag is only READ, never overwritten — pills and
     * cards already keep drawables/state there, and there is no
     * R.id resource for a keyed tag in this code-built UI.
     * Returns null when the view is not under {@code root}.
     */
    static String focusKeyOf(View root, View v) {
        if (root == null || v == null) return null;
        String hint = focusHintOf(v);
        // Walk v -> root, collecting the address segment by segment.
        java.util.List<Integer> path = new java.util.ArrayList<>();
        View cur = v;
        String main = null;
        while (cur != null && cur != root) {
            View parent = cur.getParent() instanceof View
                    ? (View) cur.getParent() : null;
            if (parent == null) return hint == null ? null : "hint|" + hint;
            if (parent instanceof RecyclerView) {
                RecyclerView rv = (RecyclerView) parent;
                RecyclerView.ViewHolder vh = rv.getChildViewHolder(cur);
                int pos = vh == null ? RecyclerView.NO_POSITION
                        : vh.getBindingAdapterPosition();
                if (pos < 0) return hint == null ? null : "hint|" + hint;
                StringBuilder sb = new StringBuilder("rv:");
                sb.append(pathString(root, rv)).append('@').append(pos);
                // Sub-path inside the item, deepest last.
                for (int i = path.size() - 1; i >= 0; i--)
                    sb.append('/').append(path.get(i));
                main = sb.toString();
                break;
            }
            if (!(parent instanceof ViewGroup)) break;
            path.add(((ViewGroup) parent).indexOfChild(cur));
            cur = parent;
        }
        if (main == null) {
            if (cur != root) return hint == null ? null : "hint|" + hint;
            StringBuilder sb = new StringBuilder("path:");
            for (int i = path.size() - 1; i >= 0; i--) {
                if (i < path.size() - 1) sb.append('/');
                sb.append(path.get(i));
            }
            main = sb.toString();
        }
        return hint == null ? main : main + "|" + hint;
    }

    /** Child-index path root -> v ("" for root itself), or null. */
    private static String pathString(View root, View v) {
        java.util.List<Integer> path = new java.util.ArrayList<>();
        View cur = v;
        while (cur != null && cur != root) {
            View parent = cur.getParent() instanceof View
                    ? (View) cur.getParent() : null;
            if (!(parent instanceof ViewGroup)) return null;
            path.add(((ViewGroup) parent).indexOfChild(cur));
            cur = parent;
        }
        if (cur != root) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (i < path.size() - 1) sb.append('/');
            sb.append(path.get(i));
        }
        return sb.toString();
    }

    /** tag=/desc=/text= identity hint, or null. Generic structural
     *  tags (posterRow/homeRow) identify containers, not focus. */
    private static String focusHintOf(View v) {
        Object tag = v.getTag();
        if (tag instanceof String) {
            String t = ((String) tag).trim();
            if (!t.isEmpty() && !"posterRow".equals(t)
                    && !"homeRow".equals(t) && !"oneRowHidden".equals(t))
                return "tag=" + escapeHint(t);
        }
        CharSequence desc = v.getContentDescription();
        if (desc != null && desc.toString().trim().length() > 0)
            return "desc=" + escapeHint(desc.toString().trim());
        if (v instanceof TextView) {
            CharSequence text = ((TextView) v).getText();
            if (text != null && text.toString().trim().length() > 0)
                return "text=" + escapeHint(text.toString().trim());
        }
        return null;
    }

    private static String escapeHint(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    /**
     * Focus the view a key string addresses under {@code root}.
     * Structural address first; if the tree was rebuilt and the
     * address no longer resolves, fall back to searching by the
     * tag/desc/text hint. A RecyclerView position whose holder is
     * not laid out yet is scrolled to and focused once it exists.
     * True when focus was requested (or scheduled for a holder).
     */
    /** Latest deferred restore generation (main thread only). */
    private static int restoreGen;

    static boolean restoreFocusKey(View root, String key) {
        if (root == null || key == null) return false;
        String main = key;
        String hint = null;
        int bar = key.indexOf('|');
        if (bar >= 0) {
            main = key.substring(0, bar);
            hint = key.substring(bar + 1);
        }
        View target = resolveMain(root, main);
        if (target == null && main.startsWith("rv:")) {
            // Holder not laid out: scroll the position in, then focus.
            int at = main.indexOf('@');
            View rv = at > 3 ? walkPath(root, main.substring(3, at)) : null;
            int pos = -1;
            if (at >= 0) {
                String rest = main.substring(at + 1);
                int slash = rest.indexOf('/');
                try {
                    pos = Integer.parseInt(slash >= 0
                            ? rest.substring(0, slash) : rest);
                } catch (NumberFormatException ignored) { /* intentional: best-effort, failure keeps current state */ }
            }
            if (rv instanceof RecyclerView && pos >= 0
                    && ((RecyclerView) rv).getAdapter() != null
                    && pos < ((RecyclerView) rv).getAdapter().getItemCount()) {
                final RecyclerView grid = (RecyclerView) rv;
                final int targetPos = pos;
                // Generation + focus-capture guard (audit 2026-12-24):
                // this deferred restore used to fire unconditionally
                // 120ms later and steal focus from wherever the
                // viewer had already moved. It now runs only when it
                // is still the latest restore AND focus has not moved
                // since it was scheduled.
                final int gen = ++restoreGen;
                final View focusAtSchedule = root instanceof ViewGroup
                        ? ((ViewGroup) root).findFocus() : null;
                final View restoreRoot = root;
                grid.scrollToPosition(targetPos);
                grid.postDelayed(() -> {
                    if (gen != restoreGen) return;
                    // A screen landing in flight (e.g. Browse Down
                    // with focus momentarily dropped) owns focus:
                    // restoring the remembered older position here
                    // pulled focus back to the row above.
                    android.content.Context ctx = restoreRoot.getContext();
                    if (ctx instanceof LayaliActivity
                            && ((LayaliActivity) ctx).navLandingPending())
                        return;
                    View now = restoreRoot instanceof ViewGroup
                            ? ((ViewGroup) restoreRoot).findFocus() : null;
                    if (now != null && now != focusAtSchedule) return;
                    RecyclerView.ViewHolder h =
                            grid.findViewHolderForAdapterPosition(targetPos);
                    if (h != null && h.itemView.isFocusable()
                            && h.itemView.isShown())
                        h.itemView.requestFocus();
                }, 120);
                return true;
            }
        }
        if (target == null && hint != null)
            target = findByHint(root, hint, new int[]{0});
        if (target == null || !target.isFocusable() || !target.isShown()
                || !LayaliActivity.visibleChain(target))
            return false;
        return target.requestFocus();
    }

    private static View resolveMain(View root, String main) {
        if (main.startsWith("path:"))
            return walkPath(root, main.substring(5));
        if (main.startsWith("rv:")) {
            int at = main.indexOf('@');
            if (at < 0) return null;
            View rv = walkPath(root, main.substring(3, at));
            if (!(rv instanceof RecyclerView)) return null;
            String rest = main.substring(at + 1);
            int slash = rest.indexOf('/');
            int pos;
            try {
                pos = Integer.parseInt(slash >= 0
                        ? rest.substring(0, slash) : rest);
            } catch (NumberFormatException e) { return null; }
            RecyclerView.ViewHolder vh =
                    ((RecyclerView) rv).findViewHolderForAdapterPosition(pos);
            if (vh == null) return null;
            return slash >= 0 ? walkPath(vh.itemView, rest.substring(slash + 1))
                    : vh.itemView;
        }
        return null; // "hint" main: hint search only
    }

    /** Walk a child-index path ("0/2/1", "" = root itself). */
    private static View walkPath(View root, String path) {
        if (root == null) return null;
        if (path == null || path.isEmpty()) return root;
        View cur = root;
        for (String part : path.split("/")) {
            if (!(cur instanceof ViewGroup)) return null;
            int idx;
            try { idx = Integer.parseInt(part); }
            catch (NumberFormatException e) { return null; }
            ViewGroup g = (ViewGroup) cur;
            if (idx < 0 || idx >= g.getChildCount()) return null;
            cur = g.getChildAt(idx);
        }
        return cur;
    }

    private static View findByHint(View v, String hint, int[] budget) {
        if (v == null || budget[0]++ > 600
                || v.getVisibility() != View.VISIBLE) return null;
        if (v.isFocusable() && hint.equals(focusHintOf(v))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findByHint(g.getChildAt(i), hint, budget);
                if (r != null) return r;
            }
        }
        return null;
    }

    /**
     * Which NavPolicy zone the focused content view sits in.
     * Structural only: poster rows and grid cards are GRID, strips
     * inside a HorizontalScrollView are CHIPS, a narrow vertical
     * rail is SIDEBAR, the player owns its keys, and everything else
     * (hero buttons, generic content root) is HERO. The top bar
     * itself is recognised by the caller (barItemOf).
     */
    static NavPolicy.Zone zoneOf(Activity a, View focused, View host) {
        if (a != null && "PlayerActivity".equals(
                a.getClass().getSimpleName()))
            return NavPolicy.Zone.PLAYER;
        if (focused == null) return NavPolicy.Zone.HERO;
        View parent = focused.getParent() instanceof View
                ? (View) focused.getParent() : null;
        if (parent instanceof LinearLayout
                && ((LinearLayout) parent).getOrientation()
                        == LinearLayout.VERTICAL
                && ((LinearLayout) parent).getChildCount() >= 3
                && host != null && host.getWidth() > 0
                && parent.getWidth() > 0
                && parent.getWidth() < host.getWidth() * 0.45f)
            return NavPolicy.Zone.SIDEBAR;
        for (View cur = focused; cur != null;
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null) {
            if ("posterRow".equals(cur.getTag()))
                return NavPolicy.Zone.GRID;
            if (cur instanceof HorizontalScrollView)
                return NavPolicy.Zone.CHIPS;
            if (cur instanceof RecyclerView) {
                // Focus inside the full-span header (hero/rows/chips)
                // was already classified by the inner containers
                // above; a real card position is GRID.
                View child = focused;
                while (child != null && child.getParent() != cur)
                    child = child.getParent() instanceof View
                            ? (View) child.getParent() : null;
                if (child != null) {
                    RecyclerView rv = (RecyclerView) cur;
                    RecyclerView.ViewHolder vh = rv.getChildViewHolder(child);
                    int pos = vh == null ? -1
                            : vh.getBindingAdapterPosition();
                    if (pos >= LayaliActivity.headerCount(rv))
                        return NavPolicy.Zone.GRID;
                }
                return NavPolicy.Zone.HERO;
            }
            if (cur == host) break;
        }
        return NavPolicy.Zone.HERO;
    }

    /** True when {@code focused} is a top-bar item of this screen:
     *  the shell owns its arrows, content handlers must not consume
     *  them (Browse total-consume contract, 2026-12-24). */
    static boolean isTopBarFocus(Activity a, View focused) {
        if (a == null || focused == null) return false;
        NavState st = stateOf(a);
        return st != null && barItemOf(st, focused) != null;
    }

    /** Focus the current section in the bar (or search/R on utility pages). */
    private static void returnToTopBar(NavState st) {
        for (Item it : st.items) {
            if (it.tab != null && it.tab.equals(st.activeTab)) {
                it.holder.requestFocus();
                return;
            }
        }
        for (Item it : st.items) {
            if ("account".equals(it.tab)) { it.holder.requestFocus(); return; }
        }
        if (!st.items.isEmpty()) st.items.get(0).holder.requestFocus();
    }

    /** Marker wrapper so re-rendering a screen never nests callbacks. */
    private static final class TopBarCallback implements android.view.Window.Callback {
        final android.view.Window.Callback original;
        final java.lang.ref.WeakReference<Activity> activityRef;
        final NavState state;
        TopBarCallback(android.view.Window.Callback o, Activity a, NavState st) {
            original = o; activityRef = weak(a); state = st;
        }
        @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
            // Long-press Back/OK: one action only, repeats swallowed
            // here before they can re-enter content / re-exit.
            if (LayaliActivity.isRepeatActionKey(e)) return true;
            Activity activity = activityRef.get();
            if (activity == null) return original.dispatchKeyEvent(e);
            if (e.getAction() == android.view.KeyEvent.ACTION_UP && state.swallowOkUp
                    && (e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || e.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                state.swallowOkUp = false;
                return true;
            }
            boolean handled = e.getAction()
                            == android.view.KeyEvent.ACTION_DOWN
                    && handleTopBarKey(activity, state, e);
            if (!handled) handled = original.dispatchKeyEvent(e);
            // Focus memory records where focus LANDED after the whole
            // dispatch and the next layout pass (subclass + core), not
            // where it left from: the old pre-move WeakReference
            // restored one step behind, and an immediate read could
            // still see the card being left (F3).
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && !activity.isFinishing()) {
                final Activity a = activity;
                a.getWindow().getDecorView().post(() -> {
                    if (a.isFinishing()) return;
                    View landed = a.getCurrentFocus();
                    if (landed != null) {
                        if (a instanceof LayaliActivity)
                            ((LayaliActivity) a).rememberFocus(landed);
                        rememberFocus(a, landed);
                    }
                });
            }
            return handled;
        }
        @Override public boolean dispatchKeyShortcutEvent(android.view.KeyEvent e) {
            return original.dispatchKeyShortcutEvent(e);
        }
        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            return original.dispatchTouchEvent(e);
        }
        @Override public boolean dispatchTrackballEvent(android.view.MotionEvent e) {
            return original.dispatchTrackballEvent(e);
        }
        @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
            return original.dispatchGenericMotionEvent(e);
        }
        @Override public boolean dispatchPopulateAccessibilityEvent(
                android.view.accessibility.AccessibilityEvent e) {
            return original.dispatchPopulateAccessibilityEvent(e);
        }
        @Override public View onCreatePanelView(int f) { return original.onCreatePanelView(f); }
        @Override public boolean onCreatePanelMenu(int f, android.view.Menu m) {
            return original.onCreatePanelMenu(f, m);
        }
        @Override public boolean onPreparePanel(int f, View v, android.view.Menu m) {
            return original.onPreparePanel(f, v, m);
        }
        @Override public boolean onMenuOpened(int f, android.view.Menu m) {
            return original.onMenuOpened(f, m);
        }
        @Override public boolean onMenuItemSelected(int f, android.view.MenuItem i) {
            return original.onMenuItemSelected(f, i);
        }
        @Override public void onWindowAttributesChanged(
                android.view.WindowManager.LayoutParams p) {
            original.onWindowAttributesChanged(p);
        }
        @Override public void onContentChanged() { original.onContentChanged(); }
        @Override public void onWindowFocusChanged(boolean h) {
            original.onWindowFocusChanged(h);
        }
        @Override public void onAttachedToWindow() { original.onAttachedToWindow(); }
        @Override public void onDetachedFromWindow() { original.onDetachedFromWindow(); }
        @Override public void onPanelClosed(int f, android.view.Menu m) {
            original.onPanelClosed(f, m);
        }
        @Override public boolean onSearchRequested() { return original.onSearchRequested(); }
        @Override public boolean onSearchRequested(android.view.SearchEvent e) {
            return original.onSearchRequested(e);
        }
        @Override public android.view.ActionMode onWindowStartingActionMode(
                android.view.ActionMode.Callback c) {
            return original.onWindowStartingActionMode(c);
        }
        @Override public android.view.ActionMode onWindowStartingActionMode(
                android.view.ActionMode.Callback c, int t) {
            return original.onWindowStartingActionMode(c, t);
        }
        @Override public void onActionModeStarted(android.view.ActionMode m) {
            original.onActionModeStarted(m);
        }
        @Override public void onActionModeFinished(android.view.ActionMode m) {
            original.onActionModeFinished(m);
        }
    }

    private static void installTopBarFocus(final Activity a, final NavState st) {
        final android.view.Window window = a.getWindow();
        android.view.Window.Callback original = window.getCallback();
        if (original == null) return;
        if (original instanceof TopBarCallback)
            original = ((TopBarCallback) original).original; // unwrap, never nest
        st.windowRef = weak(window);
        window.setCallback(new TopBarCallback(original, a, st));
    }

    private static boolean handleTopBarKey(Activity a, NavState st, android.view.KeyEvent e) {
        View focused = a.getCurrentFocus();
        if (focused == null) return false;
        TopBarPolicy.Key key;
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP: key = TopBarPolicy.Key.UP; break;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: key = TopBarPolicy.Key.DOWN; break;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: key = TopBarPolicy.Key.LEFT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: key = TopBarPolicy.Key.RIGHT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_NUMPAD_ENTER:
                key = TopBarPolicy.Key.OK; break;
            case android.view.KeyEvent.KEYCODE_BACK: key = TopBarPolicy.Key.BACK; break;
            default: return false;
        }
        Item barItem = barItemOf(st, focused);
        boolean inContent = barItem == null && isDescendant(focused, st.host());
        if (barItem == null && !inContent) return false;
        // Home focus ladder (owner v1.59): Up rows->Hero buttons first,
        // Up again -> top bar; Down top bar -> Hero; Back deep ->
        // scroll top/Hero first, Back at root -> top bar.
        if (a instanceof HomeActivity) {
            HomeActivity home = (HomeActivity) a;
            if (inContent && key == TopBarPolicy.Key.UP
                    && home.tryReturnToHero()) return true;
            if (inContent && key == TopBarPolicy.Key.BACK
                    && home.tryBackScrollTop()) return true;
            if (barItem != null && key == TopBarPolicy.Key.DOWN
                    && home.tryEnterHero()) return true;
        }
        // Movies/Series full-screen Hero (owner 2026-12-17): Up from
        // chips/sort restores the Hero + top bar; Back from deep scroll
        // returns to the Hero first instead of leaving the section.
        if (a instanceof BrowseActivity && inContent) {
            BrowseActivity browse = (BrowseActivity) a;
            if (key == TopBarPolicy.Key.UP && browse.tryReturnToHero()) {
                returnToTopBar(st);
                return true;
            }
            if (key == TopBarPolicy.Key.BACK && browse.tryBackScrollTop()) {
                returnToTopBar(st);
                return true;
            }
        }

        // R page (owner 2026-12-18): Down to Settings then Up must
        // return to the same profile item. The geometric FocusFinder
        // gate below stole that Up to the top bar, so Account's own
        // explicit ladder runs first; its false case (profile row Up)
        // still falls through to the top-bar return.
        if (a instanceof AccountActivity && inContent
                && key == TopBarPolicy.Key.UP
                && ((AccountActivity) a).accountKey(e)) return true;
        // TV Compose settings bridge (focus audit 2026-12-24): the
        // shell sees one ComposeView, so the geometric gate below
        // found nothing above ANY cell and stole every UP to the bar,
        // and BACK went to the bar instead of exiting. The page's
        // own focus report decides: UP exits only from its first
        // row, other UPs move row-by-row inside Compose, BACK is
        // the natural exit (onBackPressed), never the bar.
        if (a instanceof SettingsActivity && inContent
                && ((SettingsActivity) a).composeTvActive()) {
            if (key == TopBarPolicy.Key.BACK) return false;
            if (key == TopBarPolicy.Key.UP
                    && !((SettingsActivity) a).composeUpExitsToBar())
                return false;
        }
        boolean hasAbove = false;
        if (inContent && key == TopBarPolicy.Key.UP && st.host() instanceof ViewGroup) {
            View next = android.view.FocusFinder.getInstance()
                    .findNextFocus((ViewGroup) st.host(), focused, View.FOCUS_UP);
            hasAbove = next != null && next != focused && isDescendant(next, st.host())
                    && next.getVisibility() == View.VISIBLE;
        }
        // One transition table (NavPolicy) for every zone. This shell
        // layer only EXECUTES top-bar moves and content->top-bar
        // exits; moves inside content zones are executed by the
        // screen / LayaliActivity core dispatch below it, so their
        // results fall through unconsumed here (precedence kept).
        NavPolicy.Key navKey;
        switch (key) {
            case UP: navKey = NavPolicy.Key.UP; break;
            case DOWN: navKey = NavPolicy.Key.DOWN; break;
            case LEFT: navKey = NavPolicy.Key.LEFT; break;
            case RIGHT: navKey = NavPolicy.Key.RIGHT; break;
            case OK: navKey = NavPolicy.Key.OK; break;
            case BACK: navKey = NavPolicy.Key.BACK; break;
            default: navKey = NavPolicy.Key.OTHER; break;
        }
        boolean rtl = UiAdaptive.isRtl(a);
        int flags = 0;
        if (barItem != null && barItem.tab != null
                && barItem.tab.equals(st.activeTab))
            flags |= NavPolicy.F_CURRENT_SECTION;
        if (inContent && key == TopBarPolicy.Key.UP && !hasAbove)
            flags |= NavPolicy.F_EDGE; // nothing above in content
        NavPolicy.Zone zone = barItem != null ? NavPolicy.Zone.TOP
                : zoneOf(a, focused, st.host());
        NavPolicy.Result result =
                NavPolicy.transition(zone, navKey, rtl, flags);
        if (barItem != null) {
            switch (result.action) {
                case MOVE_WITHIN: {
                    int idx = st.items.indexOf(barItem);
                    int to = NavPolicy.rowTarget(idx, st.items.size(),
                            rtl, key == TopBarPolicy.Key.LEFT);
                    if (to >= 0) st.items.get(to).holder.requestFocus();
                    return true; // focus pass never switches section
                }
                case ENTER:
                    if (key == TopBarPolicy.Key.OK) st.swallowOkUp = true;
                    enterContent(st);
                    return true;
                case STAY:
                    return true;
                default:
                    return false; // section switch via click, Back exits
            }
        }
        if (result.action == NavPolicy.Action.EXIT
                && result.zone == NavPolicy.Zone.TOP && result.consume) {
            returnToTopBar(st);
            return true;
        }
        return false; // content-internal move: screen/core dispatch
    }

    // ---------------------------------------------------------------- utilities sheet (phone)

    /** Secondary destinations for the phone: sources, settings, profiles, diagnostics. */
    public static void showMore(Activity a) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(a, 20), dp(a, 12), dp(a, 20), dp(a, 22));
        Theme.applyBackground(panel); // ONE background, floating glyphs (owner)

        View handle = new View(a);
        handle.setBackground(Theme.rounded(a, DesignTokens.COLOR_55FFFFFF, 3));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(a, 38), dp(a, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(handle, hlp);

        TextView title = Theme.text(a, a.getString(R.string.more_title), 20, Theme.TEXT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = dp(a, 14);
        tlp.bottomMargin = dp(a, 8);
        panel.addView(title, tlp);

        addSheetRow(a, panel, d, R.drawable.ic_nav_account,
                a.getString(R.string.acct_account), AccountActivity.class);
        addSheetRow(a, panel, d, R.drawable.ic_nav_sources,
                a.getString(R.string.nav_sources), SourcesActivity.class);
        addSheetRow(a, panel, d, R.drawable.ic_nav_settings,
                a.getString(R.string.btn_settings), SettingsActivity.class);
        addSheetRow(a, panel, d, R.drawable.ic_nav_profile,
                a.getString(R.string.profiles_title), ProfilesActivity.class);
        addSheetRow(a, panel, d, R.drawable.ic_nav_diag,
                a.getString(R.string.btn_diag), DiagActivity.class);

        d.setContentView(panel);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(DesignTokens.COLOR_9912071F));
            w.setLayout(MATCH, WRAP);
            w.setGravity(Gravity.BOTTOM);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.6f);
        }
        d.show();
    }

    private static void addSheetRow(final Activity a, LinearLayout panel, final Dialog d,
                                    int iconRes, String label, final Class<?> target) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        GradientDrawable bg = Theme.rounded(a, DesignTokens.COLOR_0012071F, 16);
        row.setBackground(bg);
        ImageView icon = Theme.icon(a, iconRes, 22, Theme.BRAND_SOFT);
        row.addView(icon);
        TextView tv = Theme.text(a, label, 16, Theme.TEXT, false);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        llp.setMarginStart(dp(a, 12));
        row.addView(tv, llp);
        TextView chevron = Theme.text(a, UiAdaptive.isRtl(a) ? "\u2039" : "\u203a", 22, Theme.MUTED, false);
        row.addView(chevron);
        Theme.focusFx(row, bg);
        row.setOnClickListener(v -> {
            d.dismiss();
            a.startActivity(new Intent(a, target));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(a, 2);
        panel.addView(row, lp);
    }

    // ---------------------------------------------------------------- account hub (all screens)

    /** Avatar hub shown on every main screen: account initial + source-health ring.
     *  Tap opens the More sheet. Tag holds {avatar TextView, avatarBg, ringBg}. */
    public static View accountHub(final Activity a) {
        return accountHub(a, false);
    }

    /** Compact R for the TV top bar (ring meaning unchanged). */
    public static View accountHub(final Activity a, boolean compact) {
        LinearLayout hub = new LinearLayout(a);
        hub.setOrientation(LinearLayout.HORIZONTAL);
        hub.setGravity(Gravity.CENTER_VERTICAL);
        hub.setPadding(dp(a, 3), dp(a, 3), dp(a, 3), dp(a, 3));
        GradientDrawable hubBg = Theme.rounded(a, DesignTokens.COLOR_0012071F, 21);
        Theme.focusFx(hub, hubBg); // floating glyph, glass only on focus

        FrameLayout ring = new FrameLayout(a);
        GradientDrawable ringBg = new GradientDrawable();
        ringBg.setShape(GradientDrawable.OVAL);
        ringBg.setColor(DesignTokens.COLOR_0012071F);
        ringBg.setStroke(dp(a, 2), DesignTokens.COLOR_FF160926);
        ring.setBackground(ringBg);

        TextView avatar = Theme.text(a, "+", 14, Theme.ACCENT_SOFT, true);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(DesignTokens.COLOR_0012071F);
        avatar.setBackground(avatarBg);
        int av = compact ? 26 : 34;
        ring.addView(avatar, new FrameLayout.LayoutParams(dp(a, av), dp(a, av), Gravity.CENTER));
        int rg = compact ? 32 : 40;
        hub.addView(ring, new LinearLayout.LayoutParams(dp(a, rg), dp(a, rg)));
        hub.setTag(new Object[]{avatar, avatarBg, ringBg});
        hub.setOnClickListener(v -> a.startActivity(new Intent(a, AccountActivity.class))); // unified Account via R only
        refreshAccountHub(hub);
        return hub;
    }

    /** Refresh avatar initial + health ring (call from onResume on every screen). */
    public static void refreshAccountHub(View hub) {
        if (hub == null || !(hub.getTag() instanceof Object[])) return;
        Object[] t = (Object[]) hub.getTag();
        if (t.length < 3 || !(t[0] instanceof TextView)) return;
        TextView avatar = (TextView) t[0];
        GradientDrawable avatarBg = (GradientDrawable) t[1];
        GradientDrawable ringBg = (GradientDrawable) t[2];
        Context c = hub.getContext();
        boolean in = SbSync.signedIn();
        String email = SbSync.accountEmail();
        String display = !in ? "" : email;
        if (display == null) display = "";
        if (in) {
            int at = display.indexOf('@');
            if (at > 0) display = display.substring(0, at);
        }
        // Owner decision: circle letter = first letter of the current
        // PROFILE (not the account email, not a fixed R).
        String profileName = "";
        try { profileName = StoreProfiles.currentProfileName(); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        if (profileName != null && !profileName.trim().isEmpty()) {
            String pn = profileName.trim();
            avatar.setText(pn.substring(0, pn.offsetByCodePoints(0, 1))
                    .toUpperCase(java.util.Locale.ROOT));
        } else {
            avatar.setText(in && !display.isEmpty()
                    ? display.substring(0, 1).toUpperCase(java.util.Locale.ROOT) : "+");
        }
        avatarBg.setColor(DesignTokens.COLOR_0012071F); // floating initial, no coloured disc
        // Sources-status alert ring around the profile (owner meaning, restored
        // 2026-12-15): green = all enabled sources connected, red = some
        // disconnected, amber = unchecked, grey = none enabled.
        ringBg.setStroke(dp(c, 2), sourceHealthColor());
    }

    /** Green = every enabled source connected, red = any down/expired,
     *  amber = enabled but unchecked, grey = no enabled source. */
    public static int sourceHealthColor() {
        // Green ONLY when every enabled source is proven connected
        // (state 1); any unchecked = amber, any bad/expired = red.
        java.util.List<Integer> states = new ArrayList<>();
        try {
            for (Source s : CatalogSources.enabledSources()) {
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
                states.add(ss == null ? -1 : ss.state);
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        int[] arr = new int[states.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = states.get(i);
        switch (HomePolicy.sourceRingState(arr)) {
            case HomePolicy.RING_GREEN: return DesignTokens.COLOR_FF22C55E;
            case HomePolicy.RING_RED: return DesignTokens.COLOR_FFEF4444;
            case HomePolicy.RING_AMBER: return DesignTokens.COLOR_FFF59E0B;
            default: return DesignTokens.COLOR_FF160926;
        }
    }

    // ---------------------------------------------------------------- brand + navigation

    /** Layali crescent icon only (transparent, no text/background). */
    public static LinearLayout brandLogo(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(null);
        ImageView crescent = new ImageView(c);
        crescent.setImageResource(R.drawable.layali_crescent);
        crescent.setBackground(null);
        crescent.setContentDescription("Layali");
        box.addView(crescent, new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
        return box;
    }

    /** Open the unified search screen (TV rail / phone entry). */
    public static void focusSearch(Activity a) {
        Intent i = new Intent(a, SearchActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(i);
    }

    public static volatile long lastPressMs;
    public static volatile String lastPressTab = "";

    /**
     * Open a tab from a screen that has no rail of its own — the Live page's
     * GUIDE/INFO keys (LiveActivity.handleLiveKey). Same path as a rail press,
     * including the double-press guard and the press stamp, so the two entry
     * points cannot diverge. focusSearch(Activity) is the existing precedent
     * for a public nav helper called from a page.
     */
    public static void openTab(Activity a, String tab) { go(a, tab); }

    private static void go(Activity a, String tab) {
        if (a.isFinishing()) return;
        lastPressMs = android.os.SystemClock.elapsedRealtime();
        lastPressTab = tab;
        // Breadcrumb, not Log.i: this project routes every diagnostic through
        // Guard so a release build carries it in report()/breadcrumbs() instead
        // of losing it to logcat (guard check 14). "press" is the timestamp the
        // slow-tab investigations read.
        Guard.crumb("nav press " + tab);
        Intent i;
        if (TAB_ACCOUNT.equals(tab)) {
            i = new Intent(a, AccountActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else if (TAB_GUIDE.equals(tab)) {
            i = new Intent(a, GuideActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else if (TAB_LIVE.equals(tab)) {
            i = new Intent(a, LiveActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else if (TAB_HOME.equals(tab)) {
            i = new Intent(a, HomeActivity.class);
            i.putExtra("tab", tab);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else {
            i = new Intent(a, BrowseActivity.class);
            i.putExtra("mode", tab);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        a.startActivity(i);
        // Cross-fade sections: no hard black cut between tabs.
        a.overridePendingTransition(android.R.anim.fade_in,
                android.R.anim.fade_out);
    }
}
