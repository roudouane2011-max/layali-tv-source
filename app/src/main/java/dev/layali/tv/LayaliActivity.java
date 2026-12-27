package dev.layali.tv;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/** Base activity: explicit app language + Never Black surface owner.
 *  One owner for the window surface: every resume unconditionally
 *  restores decor/content visibility and alpha, keeps the TV awake
 *  while the app is in front (idle Live must not fall into the TV
 *  screensaver/black), verifies a visible focus, and records a
 *  diagnostics event whenever it had to repair anything. */
public class LayaliActivity extends Activity {
    private static final Set<LayaliActivity> LIVE =
        Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));
    private final Handler h = new Handler(Looper.getMainLooper());
    private int appliedLang = -2;
    private boolean resumed;
    private final FocusLanding landing = new FocusLanding();
    /** Stable key string of the last focused view (AppNav.focusKeyOf),
     *  never a View reference: ensureVisibleFocus re-resolves it
     *  against the live tree after recycle/rebuild. */
    private String rememberedFocusKey;
    /** Mode suffix for the focus slot (Browse: movies/series/fav). */
    protected String focusSlotSuffix() { return null; }

    private String focusSlot() {
        return FocusMemory.slot(getClass(), focusSlotSuffix());
    }

    /** Player keeps playing across a language change. */
    protected boolean recreateOnLanguageChange() { return true; }

    /** Subclasses may name their root; default is the content child. */
    protected View neverBlackRoot() {
        View content = findViewById(android.R.id.content);
        if (content instanceof ViewGroup
                && ((ViewGroup) content).getChildCount() > 0)
            return ((ViewGroup) content).getChildAt(0);
        return content;
    }

    /** First visible focusable fallback when focus is lost/invisible. */
    protected View focusFallback() { return null; }

    /** True while a card landing is pending (a press moved focus and
     *  the target holder is not attached yet). Surface repair and the
     *  resume timers must not steal focus during a landing, so the
     *  screens also report their pending row/grid targets here. */
    protected boolean navLandingPending() {
        // Explicit monotonic expiry at the use site: a landing whose
        // retries never ran must not stay pending forever.
        landing.expireIfStale(SystemClock.elapsedRealtime());
        return landing.isPending();
    }

    @Override protected void attachBaseContext(Context base) {
        appliedLang = AppLocale.storedIndex(base);
        super.attachBaseContext(AppLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LIVE.add(this);
        try {
            getWindow().setBackgroundDrawable(new ColorDrawable(Theme.BG));
            getWindow().getDecorView().setBackgroundColor(Theme.BG);
            // Pin visual order to the APP language (owner 2026-12-18):
            // FR/EN = LTR so Right=next, Left=previous; Arabic = RTL
            // so Left=next. Key policies read UiAdaptive.isRtl(); the
            // layout must never disagree with it.
            getWindow().getDecorView().setLayoutDirection(
                    UiAdaptive.isRtl(this) ? View.LAYOUT_DIRECTION_RTL
                            : View.LAYOUT_DIRECTION_LTR);
            if (UiAdaptive.isTV(this))
                getWindow().addFlags(
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        try {
            StoreSession.putAccountPref("sb_device_kind",
                    UiAdaptive.isTV(this) ? "tv" : "phone");
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    // v1.97 handler registry: every delayed callback an activity posts
    // through here is tracked and cancelled in onDestroy, so no timer
    // can fire into a dead screen. Subclasses must use these instead of
    // h.postDelayed / view.postDelayed.
    private final java.util.List<Object[]> pendingDelayed =
            new java.util.ArrayList<>();

    protected final void postDelayed(final Runnable r, long ms) {
        final Object[] slot = new Object[]{null, r, null};
        Runnable wrapper = new Runnable() {
            @Override public void run() { pendingDelayed.remove(slot); r.run(); }
        };
        slot[2] = wrapper;
        pendingDelayed.add(slot);
        h.postDelayed(wrapper, ms);
    }

    protected final void postDelayed(final View v, final Runnable r, long ms) {
        final Object[] slot = new Object[]{v, r, null};
        Runnable wrapper = new Runnable() {
            @Override public void run() { pendingDelayed.remove(slot); r.run(); }
        };
        slot[2] = wrapper;
        pendingDelayed.add(slot);
        v.postDelayed(wrapper, ms);
    }

    /** Cancel a callback scheduled through postDelayed above. The
     *  registry owns the wrapper actually queued on the Handler, so
     *  cancelling by the original Runnable must go through here —
     *  h.removeCallbacks(original) never matched the wrapper and
     *  timers fired anyway (QA 2026-12-20: zap retry, player tools,
     *  sleep timer). Returns how many were cancelled. */
    protected final int cancelDelayed(Runnable r) {
        int n = 0;
        java.util.Iterator<Object[]> it = pendingDelayed.iterator();
        while (it.hasNext()) {
            Object[] slot = it.next();
            if (slot[1] == r) {
                if (slot[0] instanceof View)
                    ((View) slot[0]).removeCallbacks((Runnable) slot[2]);
                else h.removeCallbacks((Runnable) slot[2]);
                it.remove(); n++;
            }
        }
        return n;
    }

    protected final int pendingDelayedCount() { return pendingDelayed.size(); }

    @Override protected void onDestroy() {
        LIVE.remove(this);
        if (isFinishing()) StoreFocus.clearFocusKey(focusSlot());
        for (Object[] slot : pendingDelayed) {
            if (slot[0] instanceof View)
                ((View) slot[0]).removeCallbacks((Runnable) slot[2]);
            else h.removeCallbacks((Runnable) slot[2]);
        }
        pendingDelayed.clear();
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** Unconditional surface reset. Returns number of repairs. */
    public final int resetSurface(String why) { return resetSurface(why, false); }

    public final int resetSurface(String why, boolean checkFocus) {
        int repairs = 0;
        try {
            View decor = getWindow().getDecorView();
            if (decor.getVisibility() != View.VISIBLE
                    || decor.getAlpha() < 0.99f) repairs++;
            decor.setVisibility(View.VISIBLE);
            decor.setAlpha(1f);
            if (decor.getBackground() == null)
                decor.setBackgroundColor(Theme.BG);
            View content = findViewById(android.R.id.content);
            if (content != null) {
                if (content.getVisibility() != View.VISIBLE
                        || content.getAlpha() < 0.99f) repairs++;
                content.setVisibility(View.VISIBLE);
                content.setAlpha(1f);
            }
            View root = neverBlackRoot();
            if (root != null && root != content) {
                if (root.getVisibility() != View.VISIBLE
                        || root.getAlpha() < 0.99f) repairs++;
                root.setVisibility(View.VISIBLE);
                root.setAlpha(1f);
                root.invalidate();
            }
            decor.invalidate();
            if (UiAdaptive.isTV(this)) {
                getWindow().addFlags(
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (checkFocus && !ensureVisibleFocus()) repairs++;
            }
        } catch (Throwable t) {
            Guard.count("ui.blackWindow");
            Guard.log(Level.ERROR, "ui", "surface reset failed "
                    + getClass().getSimpleName() + " "
                    + t.getClass().getSimpleName());
        }
        if (repairs > 0) {
            Guard.count("ui.blackWindow", repairs);
            Guard.count("ui.resumeReset");
            Guard.crumb("surface repair " + getClass().getSimpleName()
                    + " " + why + " x" + repairs);
            Guard.log(Level.WARN, "ui", "surface repaired "
                    + getClass().getSimpleName() + " why=" + why
                    + " repairs=" + repairs);
        }
        return repairs;
    }

    /** True when a visible focus exists (or one was restored). */
    public final boolean ensureVisibleFocus() {
        if (!UiAdaptive.isTV(this)) return true;
        // A pending landing will place focus itself: never restore an
        // older remembered card over it (F2: resume-settled kick-back).
        if (navLandingPending()) return true;
        try {
            View decor = getWindow().getDecorView();
            if (decor.isInTouchMode()) return true;
            View f = getCurrentFocus();
            if (f != null && TrustPolicy.focusVisible(true,
                    f.getVisibility() == View.VISIBLE, f.getAlpha(),
                    f.getWidth(), f.getHeight(),
                    f.isAttachedToWindow())
                    && effectivelyVisible(f)) return true;
            // A valid RecyclerView card whose rect is only
            // transiently clipped (one-row grid mid-scroll after
            // Down) is the viewer's real place: restoring the
            // remembered older card here kicked focus back a row.
            if (f != null && visibleChain(f) && f.getWidth() > 0
                    && f.getHeight() > 0) {
                View child = f;
                while (child != null
                        && !(child.getParent() instanceof RecyclerView))
                    child = child.getParent() instanceof View
                            ? (View) child.getParent() : null;
                if (child != null) {
                    RecyclerView rv = (RecyclerView) child.getParent();
                    RecyclerView.ViewHolder vh =
                            rv.getChildViewHolder(child);
                    if (vh != null
                            && vh.getBindingAdapterPosition() >= 0)
                        return true;
                }
            }
            // Remembered focus first: restoring first-in-tree threw
            // the user back to the top bar / first card after every
            // resume repair. Subclass fallback, then first-in-tree,
            // only when the remembered view no longer resolves.
            View decorRoot = decor;
            if (rememberedFocusKey != null
                    && AppNav.restoreFocusKey(decorRoot, rememberedFocusKey)) {
                Guard.count("ui.focusIssue");
                return true;
            }
            if (AppNav.restoreRememberedFocus(this)) {
                Guard.count("ui.focusIssue");
                return true;
            }
            // Cold start after the process was killed: the RAM memory is
            // gone, the persisted one is not (N1). Same key format, same
            // 24 h expiry, ignored when the tree no longer resolves it.
            String saved = StoreFocus.focusKey(focusSlot());
            if (saved != null && AppNav.restoreFocusKey(decorRoot, saved)) {
                Guard.count("ui.focusIssue");
                return true;
            }
            View fallback = focusFallback();
            if (fallback != null && fallback.isShown()
                    && fallback.requestFocus()) {
                Guard.count("ui.focusIssue");
                return true;
            }
            View first = firstFocusable(decor, new int[]{0});
            if (first != null && first.requestFocus()) {
                Guard.count("ui.focusIssue");
                return true;
            }
            return false;
        } catch (Throwable ignored) { return false; }
    }

    /**
     * A focus counts as visible only if the view AND every ancestor
     * are visible with real alpha, and some part of it is actually
     * on screen. The old check read only the view itself, so focus
     * inside a faded-out (sceneOnly) or scrolled-off container was
     * accepted as "visible" and the user navigated blind.
     */
    /** View and every ancestor VISIBLE with real alpha (on-screen
     *  position not required: a remembered grid card below the fold
     *  must still be restorable, focus scrolls it into view). */
    static boolean visibleChain(View v) {
        if (v == null || !v.isAttachedToWindow()) return false;
        float alpha = 1f;
        for (View cur = v; cur != null;
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null) {
            if (cur.getVisibility() != View.VISIBLE) return false;
            alpha *= cur.getAlpha();
            if (alpha <= 0.05f) return false;
        }
        return true;
    }

    static boolean effectivelyVisible(View v) {
        if (!visibleChain(v)) return false;
        android.graphics.Rect r = new android.graphics.Rect();
        return v.getGlobalVisibleRect(r) && r.width() > 0 && r.height() > 0;
    }

    /** Record where focus landed, as a stable key string. Called
     *  post-dispatch here and by AppNav's shell callback (which sees
     *  keys subclasses consume before they reach this dispatch). */
    void rememberFocus(View focused) {
        if (focused == null || !focused.isAttachedToWindow()) return;
        String key = AppNav.focusKeyOf(
                getWindow().getDecorView(), focused);
        if (key != null) rememberedFocusKey = key;
    }

    /** Persist the current content focus so it survives a process kill
     *  while the player is in front (N1). Written once per pause. */
    private void persistFocus() {
        if (isFinishing()) return;
        try {
            View f = getCurrentFocus();
            String key = rememberedFocusKey;
            if (f != null) {
                String live = AppNav.focusKeyOf(getWindow().getDecorView(), f);
                if (live != null) key = live;
            }
            if (FocusMemory.usable(key)) StoreFocus.putFocusKey(focusSlot(), key);
        } catch (Throwable ignored) {
            // best effort: focus memory must never break a pause
        }
    }

    private static View firstFocusable(View v, int[] budget) {
        if (v == null || budget[0]++ > 400) return null;
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0.05f)
            return null;
        if (v.isFocusable() && v.isShown()
                && v.getWidth() > 0 && v.getHeight() > 0
                && effectivelyVisible(v)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusable(g.getChildAt(i), budget);
                if (r != null) return r;
            }
        }
        return null;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        resetSurface("resume");
        AppNav.refreshChrome(this);
        String screen = getClass().getSimpleName();
        Guard.crumb("resume " + screen);
        // One settled check only, and only when no landing is pending:
        // the old 1500ms timer ran while the user was already navigating
        // and restored the card they had just left (F2).
        h.postDelayed(() -> {
            if (resumed && !isFinishing())
                resetSurface("resume-settled", !navLandingPending());
        }, 350L);
        if (!"HomeActivity".equals(screen) && !"PlayerActivity".equals(screen))
            Guard.auditViewTree(getWindow().getDecorView(), screen);
        if (UiAdaptive.isTV(this))
            Guard.auditFocus(getWindow().getDecorView(), screen);
        maybeRecreateForLanguage();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && resumed) resetSurface("window-focus");
    }

    /**
     * THE core dispatch routing (v1.90): every arrow press that
     * reaches the base activity is decided by the NavPolicy zone
     * table — there is no second, competing poster handler with its
     * own arithmetic. The old posterKey divided the RAW adapter
     * position by the span, so on Home's grid (position 0 = full-span
     * header) the last card of the first visual row wrapped to the
     * first card of the row below, Up from the first row targeted
     * the header itself, focus inside the header (hero/rows) could
     * be hijacked to adapter position 1, and Up/Down inside a poster
     * row moved sideways. NavPolicy.gridTarget carries the header
     * offset; header positions and vertical keys in poster rows are
     * ladder exits, never core moves.
     *
     * Screen dispatch overrides (Home/Browse/Live ladders) still run
     * before super.dispatchKeyEvent and AppNav's shell callback
     * before them; what reaches here is governed solely by the table.
     */
    private boolean routeNavKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        NavPolicy.Key key;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: key = NavPolicy.Key.LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: key = NavPolicy.Key.RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: key = NavPolicy.Key.UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: key = NavPolicy.Key.DOWN; break;
            default: return false;
        }
        // The player owns its keys; the core never moves its focus.
        if ("PlayerActivity".equals(getClass().getSimpleName()))
            return false;
        View focused = getCurrentFocus();
        // No current focus: the arrow must NEVER fall through to the
        // platform geometric search (it ignores NavPolicy and jumps
        // from stale geometry). A pending landing owns the next
        // position; otherwise consume AND restore a visible focus
        // (remembered/fallback/first) so the remote is never dead.
        // Phone keeps platform handling (touch-first).
        if (focused == null) {
            int lost = NavPolicy.lostFocusAction(
                    UiAdaptive.isTV(this), navLandingPending());
            if (lost == NavPolicy.LOST_FOCUS_PLATFORM) return false;
            if (lost == NavPolicy.LOST_FOCUS_CONSUME_RESTORE)
                ensureVisibleFocus();
            return true;
        }
        boolean rtl = UiAdaptive.isRtl(this);
        // Horizontal poster row (Home rails): core owns Left/Right
        // only; Up/Down are ladder exits for the screen/platform.
        View parent = focused.getParent() instanceof View
                ? (View) focused.getParent() : null;
        if (parent instanceof LinearLayout
                && parent.getParent() instanceof HorizontalScrollView
                && "posterRow".equals(parent.getTag())) {
            if (key == NavPolicy.Key.UP || key == NavPolicy.Key.DOWN)
                return false;
            LinearLayout row = (LinearLayout) parent;
            int target = NavPolicy.rowTarget(row.indexOfChild(focused),
                    row.getChildCount(), rtl, key == NavPolicy.Key.LEFT);
            int flags = target < 0 ? NavPolicy.F_EDGE : 0;
            NavPolicy.Result r = NavPolicy.transition(
                    NavPolicy.Zone.GRID, key, rtl, flags);
            if (r.action == NavPolicy.Action.MOVE_WITHIN && target >= 0) {
                // F5: a failed requestFocus must not swallow the key.
                View next = row.getChildAt(target);
                if (next == null || !next.requestFocus()) return false;
            }
            return r.consume; // row edge: stay, never wrap/jump
        }
        // RecyclerView card.
        View child = focused;
        while (child != null && !(child.getParent() instanceof RecyclerView))
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return false;
        RecyclerView rv = (RecyclerView) child.getParent();
        RecyclerView.ViewHolder vh = rv.getChildViewHolder(child);
        // Focus inside a RecyclerView whose holder was recycled /
        // invalidated by a data notify (binding position -1): the
        // press is consumed and focus stays. Returning false let
        // the platform search geometrically from the stale holder
        // and jump to the row above (2026-12-24).
        if (vh == null || rv.getAdapter() == null) return true;
        int pos = vh.getBindingAdapterPosition();
        int count = rv.getAdapter().getItemCount();
        if (pos < 0 || pos >= count) return true;
        if (rv.getLayoutManager() instanceof GridLayoutManager) {
            GridLayoutManager lm = (GridLayoutManager) rv.getLayoutManager();
            int span = Math.max(1, lm.getSpanCount());
            int header = headerCount(rv);
            // Focus inside a full-span header (hero/rows/chips) is
            // not a card: never hijack it into the grid.
            if (pos < header) return false;
            int target = NavPolicy.gridTarget(pos, count, span, header,
                    key, rtl);
            int flags = 0;
            if (NavPolicy.isFirstGridRow(pos, span, header))
                flags |= NavPolicy.F_FIRST_ROW;
            if (NavPolicy.isLastGridRow(pos, count, span))
                flags |= NavPolicy.F_LAST_ROW;
            // F_EDGE means "no card that way" for Left/Right; Up from
            // the first row is a ladder EXIT (chips/hero/top bar),
            // decided above this layer, so it is not an edge here.
            if (target < 0 && key != NavPolicy.Key.UP)
                flags |= NavPolicy.F_EDGE;
            NavPolicy.Result r = NavPolicy.transition(
                    NavPolicy.Zone.GRID, key, rtl, flags);
            if (r.action == NavPolicy.Action.MOVE_WITHIN && target >= 0)
                focusAdapterPosition(rv, target);
            return r.consume;
        }
        // Non-grid list (Sources): one step per press in reading
        // order, edges consumed (Up/Down at the ends no longer fall
        // through to a platform jump).
        int step = key == NavPolicy.Key.UP ? -1
                : key == NavPolicy.Key.DOWN ? 1
                : NavPolicy.horizontalDelta(rtl, key == NavPolicy.Key.LEFT);
        int target = pos + step;
        if (target < 0 || target >= count) return true;
        focusAdapterPosition(rv, target);
        return true;
    }

    /** Leading full-span adapter items (Home header = 1, else 0). */
    static int headerCount(RecyclerView rv) {
        if (!(rv.getLayoutManager() instanceof GridLayoutManager)
                || rv.getAdapter() == null)
            return 0;
        GridLayoutManager lm = (GridLayoutManager) rv.getLayoutManager();
        int span = lm.getSpanCount();
        if (span <= 1) return 0;
        int count = rv.getAdapter().getItemCount();
        // No 8-item cap (owner-approved fix 2026-12-27): a screen
        // with more full-span headers must not misread them as cards.
        return FocusDirectionPolicy.leadingFullSpanCount(
                lm.getSpanSizeLookup()::getSpanSize, count, span);
    }

    private void focusAdapterPosition(final RecyclerView rv, final int target) {
        if (rv == null || rv.getAdapter() == null
                || target < 0 || target >= rv.getAdapter().getItemCount())
            return;
        final int gen = landing.begin(target,
                SystemClock.elapsedRealtime());
        focusAdapterPosition(rv, target, 0, gen);
    }

    private void focusAdapterPosition(final RecyclerView rv, final int target,
            final int attempt, final int gen) {
        landing.expireIfStale(SystemClock.elapsedRealtime());
        if (!landing.accepts(gen, target)) return;
        RecyclerView.ViewHolder tvh =
                rv.findViewHolderForAdapterPosition(target);
        if (tvh != null && tvh.itemView.requestFocus()) {
            landing.landed(target);
            return;
        }
        if (attempt == 0) rv.scrollToPosition(target);
        final int next = FocusLanding.nextAttempt(attempt);
        if (next < 0) { landing.landed(target); return; }
        rv.postDelayed(() -> {
            if (landing.accepts(gen, target))
                focusAdapterPosition(rv, target, next, gen);
        }, FocusLanding.delayMs(attempt));
    }

    /** Back/OK are single actions: a long press must not fire them
     *  repeatedly (double exit, double launch). Arrows keep their
     *  repeat for scrolling. */
    static boolean isRepeatActionKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN
                || e.getRepeatCount() <= 0) return false;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                return true;
            default:
                return false;
        }
    }

    /** Single core dispatch place: repeat-action guard, NavPolicy
     *  routing, surface repair, platform dispatch, then focus
     *  memory records where focus landed. */
    /**
     * True when this screen handles remote media keys itself. The player
     * does (play/pause/stop belong to playback), every browsing screen
     * leaves it to the base rule in MediaKeysPolicy.
     */
    protected boolean handlesMediaKeys() { return true; }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (mediaKey(e)) return true;
        if (isRepeatActionKey(e)) return true;
        if (routeNavKey(e)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN)
                postRememberFocus();
            return true;
        }
        try {
            View decor = getWindow().getDecorView();
            if (resumed && (decor.getVisibility() != View.VISIBLE
                    || decor.getAlpha() < 0.99f))
                resetSurface("key");
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        boolean handled = super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && !isFinishing())
            postRememberFocus();
        return handled;
    }

    /**
     * N4: make the remote's Play button do something outside the player.
     * Only ACTION_DOWN is acted on, and an unconsumed key falls through
     * to the platform (returning true for a key that did nothing is how
     * remotes start feeling broken).
     */
    private boolean mediaKey(KeyEvent e) {
        if (!handlesMediaKeys() || e == null) return false;
        int code = e.getKeyCode();
        if (!MediaKeysPolicy.isMediaKey(code)) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) {
            // Swallow the matching UP only when the DOWN was acted on.
            boolean acted = lastMediaActed;
            lastMediaActed = false;
            return acted;
        }
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        // Repeat guard: holding Play must click ONCE, not machine-gun
        // performClick on whatever is focused (arena review blocker).
        if (e.getRepeatCount() > 0) return lastMediaActed;
        View focused = getCurrentFocus();
        boolean clickable = focused != null && focused.isClickable()
                && focused.isShown() && focused.isAttachedToWindow();
        int action = MediaKeysPolicy.action(code, false, clickable);
        if (!MediaKeysPolicy.consumeWhenHandled(action)) {
            lastMediaActed = false;
            return false;
        }
        lastMediaActed = true;
        try {
            Guard.count("ui.mediaKey");
            focused.performClick();
        } catch (Throwable ignored) {
            lastMediaActed = false;
            return false;
        }
        return true;
    }

    private boolean lastMediaActed;

    /** Record focus after the next layout pass: the view that lands is
     *  not always the one current right after dispatch (F3: focus moved
     *  through FocusFinder settles one frame later, so the old immediate
     *  record saved the card being left). */
    private void postRememberFocus() {
        final View decor = getWindow().getDecorView();
        decor.post(() -> {
            if (!isFinishing()) rememberFocus(getCurrentFocus());
        });
    }

    @Override protected void onPause() {
        resumed = false;
        persistFocus();
        landing.cancel();
        h.removeCallbacksAndMessages(null);
        super.onPause();
    }

    private void maybeRecreateForLanguage() {
        if (!recreateOnLanguageChange() || isFinishing()) return;
        int now = AppLocale.storedIndex(this);
        if (now >= 0 && appliedLang >= 0 && now != appliedLang) recreate();
        else if (now >= 0 && appliedLang < 0) recreate();
    }

    public static void recreateResumedForLanguage() {
        synchronized (LIVE) {
            for (LayaliActivity a : LIVE) {
                if (a.resumed) a.maybeRecreateForLanguage();
            }
        }
    }
}
