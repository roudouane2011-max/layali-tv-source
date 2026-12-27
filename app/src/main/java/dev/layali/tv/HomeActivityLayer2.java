package dev.layali.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Split layer of HomeActivity (generated from original methods). */
abstract class HomeActivityLayer2 extends HomeActivityLayer1 implements Catalog.Listener {

    @Override protected void onPause() {
        saveReturnState();
        focusGen++; // no delayed focus request may fire after leaving
        super.onPause();
        cancelDelayed(matchCountdownTick);
        unregisterNetRetry();
        if (heroCarousel != null) {
            savedHeroIndex = heroCarousel.currentIndex();
            heroCarousel.pauseAuto();
            // Persist last proven featured for instant reopen (TV).
            if (fixedHero && !snapshotShowing && !heroItems.isEmpty())
                HeroSnapshotStore.save(this, heroItems, savedHeroIndex);
        }
    }


    /** While visible, a returning connection retries a pending (dirty) sync promptly. */
    void registerNetRetry() {
        if (netCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    ((HomeActivity) HomeActivityLayer2.this).runOnUiThread(() -> {
                        if (StoreSync.syncDirty()) {
                            lastAutoSyncAttemptMs = 0;
                            maybeAutoSync();
                        }
                    });
                }
            };
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netCallback);
        } catch (Exception ignored) {
            netCallback = null;
        }
    }


    @Override protected void onDestroy() {
        // No leaked executor thread or pending handler work holding
        // this dead screen (filter/match pipelines, countdown, the
        // deferred sync/audit posts).
        h.removeCallbacksAndMessages(null);
        if (focusHeroRunnable != null) {
            cancelDelayed(focusHeroRunnable);
            focusHeroRunnable = null;
        }
        stopJank();
        homeBg.shutdownNow();
        super.onDestroy();
    }


    @Override protected void onStop() {
        super.onStop();
        Catalog.get().clearListener(this);
        Catalog.get().removeProgressListener(progressListener);
        Guard.setAlertListener(null);
        stopJank();
    }


    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        boolean targetLive = AppNav.TAB_LIVE.equals(intent.getStringExtra("tab"));
        if (targetLive != liveMode) { recreate(); return; }
        if (intent.getBooleanExtra("focusSearch", false)) focusSearchField();
    }


    void startJank() {
        if (jankOn) return;
        jankOn = true;
        lastFrameNs = 0;
        Choreographer.getInstance().postFrameCallback(jank);
    }


    void stopJank() {
        jankOn = false;
        Choreographer.getInstance().removeFrameCallback(jank);
    }


    /**
     * Rebuilding the discovery rows can drop focus onto the first rail card, scrolling
     * the hero off screen right after launch. While the viewer has not pressed a key,
     * put focus back on the hero's primary action.
     */
    void restoreHeroFocus() {
        if (!UiAdaptive.capabilities(this).tv || userNavigated || !focusedOnce
                || hasReturnState) return;
        if (heroCarousel == null || !heroHasContent()) return;
        if (HomeHelpers.isInside(heroCarousel, getCurrentFocus())) return;
        if (grid != null) grid.scrollToPosition(0);
        final int gen = focusGen;
        heroCarousel.post(new Runnable() {
            @Override public void run() {
                if (gen == focusGen && !userNavigated && !hasReturnState)
                    heroCarousel.requestInitialFocus();
            }
        });
    }


    /** First focusable card inside the first row (never the See-all head). */
    boolean focusFirstRowCard() {
        java.util.List<View> rows = homeRowBoxes();
        if (rows.isEmpty()) return false;
        cancelPendingFocus();
        activeRow = 0;
        applyOneRow();
        ensureRowVisible(rows.get(0));
        View target = rowCardAt(rows.get(0), 0);
        if (target == null) return false;
        boolean ok = target.requestFocus();
        if (!ok) {
            final View t = target;
            t.post(() -> { if (getCurrentFocus() == null) t.requestFocus(); });
            ok = true; // landing queued; never fall to geometric search
        }
        return ok;
    }



    /** Down from the top bar enters the Hero buttons (ladder). */
    public boolean tryEnterHero() {
        if (!fixedHero || heroCarousel == null || !heroHasContent()) return false;
        if (grid != null) grid.scrollToPosition(0);
        if (sceneOnly) { sceneOnly = false; heroCarousel.setSceneOnly(false); }
        cancelPendingFocus(); clearFocusHero();
        final int gen = focusGen;
        heroCarousel.post(() -> {
            if (gen == focusGen) heroCarousel.requestInitialFocus();
        });
        return true;
    }


    /**
     * Back from deep content scrolls to the top/Hero first; only at
     * the content root does Back fall through to the top bar.
     */
    public boolean tryBackScrollTop() {
        if (!fixedHero || grid == null || heroCarousel == null) return false;
        View focused = getCurrentFocus();
        if (focused != null && HomeHelpers.isInside(heroCarousel, focused)) return false;
        boolean deep = sceneOnly
                || grid.computeVerticalScrollOffset()
                        > HeroCarousel.preferredHeight(this, true) / 2
                || (focused != null && !isFirstRowFocus(focused)
                        && HomeHelpers.isInside(grid, focused)
                        && !HomeHelpers.isInside(headerBox, focused));
        if (!deep) return false;
        grid.scrollToPosition(0);
        if (sceneOnly) { sceneOnly = false; heroCarousel.setSceneOnly(false); }
        cancelPendingFocus(); clearFocusHero();
        final int gen = focusGen;
        heroCarousel.post(() -> {
            if (gen == focusGen) heroCarousel.requestInitialFocus();
        });
        return true;
    }


    /** UP from the first content row returns to the fixed Hero.
     *  Called by AppNav before its top-bar transition, which otherwise
     *  swallows UP (owner bug: rows never gave the Hero back). */
    public boolean tryReturnToHero() {
        if (!fixedHero || grid == null || heroCarousel == null) return false;
        View focused = getCurrentFocus();
        if (focused == null || HomeHelpers.isInside(heroCarousel, focused)) return false;
        boolean firstRow = HomeHelpers.isInside(headerBox, focused) && isFirstRowFocus(focused);
        if (!firstRow && HomeHelpers.isInside(grid, focused)) {
            View child = focused;
            while (child != null && child.getParent() != grid)
                child = child.getParent() instanceof View ? (View) child.getParent() : null;
            if (child != null) {
                RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
                int pos = vh == null ? RecyclerView.NO_POSITION
                        : vh.getBindingAdapterPosition();
                int span = lm == null ? 0 : lm.getSpanCount();
                firstRow = pos >= 1 && pos <= span;
            }
        }
        if (!firstRow) return false;
        grid.scrollToPosition(0);
        if (sceneOnly) { sceneOnly = false; heroCarousel.setSceneOnly(false); }
        cancelPendingFocus(); clearFocusHero();
        final int gen = focusGen;
        heroCarousel.post(() -> {
            if (gen == focusGen) heroCarousel.requestInitialFocus();
        });
        return true;
    }


    void applyOneRow() {
        java.util.List<View> rows = homeRowBoxes();
        if (rows.isEmpty()) return;
        // A pending switch (or the row actually holding focus) defines
        // the active row: a rebuild must never GONE the focused row
        // out from under the viewer (focus gap -> fallback jump).
        int focusedRow = focusedRowIdx(rows, getCurrentFocus());
        if (pendingRowIdx >= 0 && pendingRowIdx < rows.size())
            activeRow = pendingRowIdx;
        else if (focusedRow >= 0)
            activeRow = focusedRow;
        // Clamp only for display: rows may still be building, and
        // permanently clamping activeRow lost the saved row.
        int active = Math.max(0, Math.min(activeRow, rows.size() - 1));
        if (focusedRow >= 0 && focusedRow != active) {
            // Move focus into the active row BEFORE hiding the old one.
            View targetBox = rows.get(active);
            targetBox.setVisibility(View.VISIBLE);
            targetBox.setTag("homeRow");
            View card = rowCardAt(targetBox,
                    pendingRowIdx >= 0 && pendingRowCardIdx >= 0
                            ? pendingRowCardIdx
                            : HomeHelpers.focusedRowCardIdx(getCurrentFocus()));
            if (card == null || !card.requestFocus()) {
                pendingRowIdx = active;
                final int gen = ++focusGen;
                targetBox.post(() -> {
                    if (gen != focusGen || pendingRowIdx != active) return;
                    View c = rowCardAt(targetBox, pendingRowCardIdx);
                    if (c != null && c.requestFocus()) pendingRowIdx = -1;
                });
            } else if (pendingRowIdx == active) {
                pendingRowIdx = -1;
            }
        }
        for (int i = 0; i < rows.size(); i++) {
            View r = rows.get(i);
            if (i == active) { r.setVisibility(View.VISIBLE); r.setTag("homeRow"); }
            else { r.setVisibility(View.GONE); r.setTag("oneRowHidden"); }
        }
    }


    /** Scroll the header grid so the active row is fully on screen.
     *  Row heights differ (Continue posters vs match cards vs trend
     *  posters); without this the focused row sat below the fold and
     *  Down looked frozen on the Hero scene (owner 2026-12-26). */
    void ensureRowVisible(final View box) {
        if (box == null || grid == null) return;
        // Measure AFTER the GONE/VISIBLE relayout settles; an
        // immediate post read the pre-switch geometry and scrolled
        // nothing (matches row stayed below the fold, v1.120 proof).
        box.postDelayed(() -> {
            if (isFinishing() || box.getVisibility() != View.VISIBLE) return;
            int[] bl = new int[2]; box.getLocationOnScreen(bl);
            int[] gl = new int[2]; grid.getLocationOnScreen(gl);
            int gridBottom = gl[1] + grid.getHeight();
            int boxBottom = bl[1] + box.getHeight();
            if (boxBottom > gridBottom)
                grid.scrollBy(0, boxBottom - gridBottom + dp(24));
            else if (bl[1] < gl[1] + dp(56))
                grid.scrollBy(0, bl[1] - gl[1] - dp(56));
        }, 220L);
    }


    boolean switchRow(int dir) {
        recordFocusMemory();
        java.util.List<View> rows = homeRowBoxes();
        View focused = getCurrentFocus();
        int cur = focusedRowIdx(rows, focused);
        // Rapid repeats step from the pending row, not the stale focus
        // (which may already be gone while the landing post is queued).
        int base = pendingRowIdx >= 0 ? pendingRowIdx : cur;
        if (base < 0) return false;
        int next = HomeRowPolicy.step(base, rows.size(), dir);
        if (next < 0)
            return pendingRowIdx >= 0; // consume at the pending edge
        int cardIdx = pendingRowIdx >= 0 && pendingRowCardIdx >= 0
                ? pendingRowCardIdx : HomeHelpers.focusedRowCardIdx(focused);
        if (cardIdx < 0) cardIdx = 0;
        activeRow = next;
        pendingRowIdx = next;
        pendingRowCardIdx = cardIdx;
        pendingGridPos = -1;
        final int gen = ++focusGen;
        setRowsOverHero(true);
        View target = rows.get(next);
        // Request the new focus BEFORE the old row goes GONE: hiding
        // the focused row first dropped focus to null/fallback and
        // the next rapid press had no row to step from.
        target.setVisibility(View.VISIBLE);
        target.setTag("homeRow");
        View card = rowCardByKey(target, rowCardMemory.get(next), cardIdx);
        boolean landed = card != null && card.requestFocus();
        for (int i = 0; i < rows.size(); i++) {
            if (i == next) continue;
            rows.get(i).setVisibility(View.GONE);
            rows.get(i).setTag("oneRowHidden");
        }
        ensureRowVisible(target);
        if (landed) {
            if (pendingRowIdx == next) pendingRowIdx = -1;
        } else {
            target.post(() -> {
                if (gen != focusGen || pendingRowIdx != next) return;
                View c = rowCardAt(target, pendingRowCardIdx);
                if (c != null && c.requestFocus()) pendingRowIdx = -1;
            });
        }
        return true;
    }


    /**
     * notifyDataSetChanged without losing the viewer's place: capture
     * focused position + first-visible scroll anchor, then re-assert
     * the same position only if focus was dropped or recycled onto a
     * different card (never steal focus back from hero/chips/top bar).
     */
    void notifyGridPreservingFocus() {
        if (adapter == null || grid == null) return;
        final int focusPos = focusedGridPos();
        final int first = lm == null ? RecyclerView.NO_POSITION
                : lm.findFirstVisibleItemPosition();
        int off = 0;
        if (first >= 0) {
            for (int i = 0; i < grid.getChildCount(); i++) {
                View child = grid.getChildAt(i);
                if (grid.getChildAdapterPosition(child) == first) {
                    off = child.getTop() - grid.getPaddingTop();
                    break;
                }
            }
        }
        final int offset = off;
        adapter.notifyDataSetChanged();
        final int gen = focusGen;
        grid.post(() -> {
            if (gen != focusGen || isFinishing()) return;
            if (focusPos > 0 && focusPos < adapter.getItemCount()) {
                View now = getCurrentFocus();
                if (now == null || (HomeHelpers.isInside(grid, now)
                        && !HomeHelpers.isInside(headerBox, now)
                        && focusedGridPos() != focusPos)) {
                    RecyclerView.ViewHolder vh = grid
                            .findViewHolderForAdapterPosition(focusPos);
                    if (vh == null || !vh.itemView.requestFocus())
                        focusHomeGridPos(focusPos);
                    return;
                }
            }
            if (first > 0 && lm != null
                    && lm.findFirstVisibleItemPosition() != first)
                lm.scrollToPositionWithOffset(first, offset);
        });
    }


    /** Card by stable key inside a row box, else clamped index. */
    View rowCardByKey(View box, String key, int fallbackIdx) {
        LinearLayout row = HomeHelpers.posterRowIn(box);
        if (row != null && key != null)
            for (int i = 0; i < row.getChildCount(); i++)
                if (key.equals(row.getChildAt(i).getTag()))
                    return row.getChildAt(i);
        return rowCardAt(box, fallbackIdx);
    }


    boolean rowStep(View focused, boolean left) {
        View parent = focused.getParent() instanceof View
                ? (View) focused.getParent() : null;
        if (!(parent instanceof LinearLayout)
                || !"posterRow".equals(parent.getTag())) {
            if (left && leftEdgeGuard(focused)) return true;
            // Row head (See-all): platform search, as before.
            return super.dispatchKeyEvent(
                    new android.view.KeyEvent(
                            android.view.KeyEvent.ACTION_DOWN,
                            left ? android.view.KeyEvent.KEYCODE_DPAD_LEFT
                                 : android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
        }
        LinearLayout row = (LinearLayout) parent;
        int target = FocusDirectionPolicy.rowTarget(
                row.indexOfChild(focused), row.getChildCount(),
                UiAdaptive.isRtl(this), left);
        cancelPendingFocus();
        if (target >= 0) row.getChildAt(target).requestFocus();
        return true;
    }


    boolean chipStep(View focused, boolean left) {
        int target = FocusDirectionPolicy.rowTarget(
                chipRow.indexOfChild(focused), chipRow.getChildCount(),
                UiAdaptive.isRtl(this), left);
        cancelPendingFocus();
        if (target >= 0) chipRow.getChildAt(target).requestFocus();
        return true;
    }


    boolean gridStep(View focused, boolean left, boolean down) {
        int pos = gridPosOf(focused);
        if (pos == RecyclerView.NO_POSITION) return false;
        int span = lm == null ? 6 : lm.getSpanCount();
        int count = adapter == null ? 0 : adapter.getItemCount();
        // Rapid repeats step from the pending target, not stale focus.
        int base = pendingGridPos >= 0 ? pendingGridPos : pos;
        int target = down
                ? FocusDirectionPolicy.gridVerticalTarget(
                        base, count, span, 1, true)
                : FocusDirectionPolicy.gridHorizontalTarget(
                        base, count, span, 1, UiAdaptive.isRtl(this), left);
        if (target >= 0) focusHomeGridPos(target);
        else if (pendingGridPos >= 0) focusHomeGridPos(pendingGridPos);
        return true; // edge consumed, no wrap/jump
    }


    boolean gridUp(View focused) {
        if (grid == null || heroCarousel == null || liveMode) return false;
        int pos = gridPosOf(focused);
        int span = lm == null ? 0 : lm.getSpanCount();
        int base = pendingGridPos >= 0 ? pendingGridPos : pos;
        if (base >= 1 && base <= span && span > 0) {
            returnToHeroTop();
            return true;
        }
        if (base > span && span > 0) {
            // Deep grid Up: one row at a time from the pending target.
            focusHomeGridPos(base - span);
            return true;
        }
        return false;
    }


    void returnToHeroTop() {
        grid.scrollToPosition(0);
        if (sceneOnly) {
            sceneOnly = false;
            heroCarousel.setSceneOnly(false);
        }
        cancelPendingFocus(); clearFocusHero();
        final int gen = focusGen;
        heroCarousel.post(() -> {
            if (gen == focusGen) heroCarousel.requestInitialFocus();
        });
    }


    boolean pendingGridStep(FocusDirectionPolicy.Dir dir,
                                    boolean left) {
        if (adapter == null || lm == null) return false;
        int span = lm.getSpanCount();
        int count = adapter.getItemCount();
        int target;
        if (dir == FocusDirectionPolicy.Dir.DOWN)
            target = FocusDirectionPolicy.gridVerticalTarget(
                    pendingGridPos, count, span, 1, true);
        else if (dir == FocusDirectionPolicy.Dir.UP)
            target = FocusDirectionPolicy.gridVerticalTarget(
                    pendingGridPos, count, span, 1, false);
        else
            target = FocusDirectionPolicy.gridHorizontalTarget(
                    pendingGridPos, count, span, 1,
                    UiAdaptive.isRtl(this), left);
        // Edge: re-drive the pending landing; the press is consumed.
        focusHomeGridPos(target >= 0 ? target : pendingGridPos);
        return true;
    }


    boolean pendingRowStep(boolean left) {
        int delta = FocusDirectionPolicy.horizontalDelta(
                UiAdaptive.isRtl(this), left);
        pendingRowCardIdx = Math.max(0,
                (pendingRowCardIdx < 0 ? 0 : pendingRowCardIdx) + delta);
        focusGen++; // supersede the queued landing, re-drive below
        java.util.List<View> rows = homeRowBoxes();
        if (pendingRowIdx < rows.size()) {
            View box = rows.get(pendingRowIdx);
            View card = rowCardAt(box, pendingRowCardIdx);
            final int gen = focusGen;
            final int rowIdx = pendingRowIdx;
            box.post(() -> {
                if (gen != focusGen || pendingRowIdx != rowIdx) return;
                View c = rowCardAt(box, pendingRowCardIdx);
                if (c != null && c.requestFocus()) pendingRowIdx = -1;
            });
            if (card != null && card.requestFocus()) pendingRowIdx = -1;
        }
        return true;
    }


    boolean restoreFocusMemory() {
        java.util.List<View> rows = homeRowBoxes();
        if (focusMemRow < 0 || focusMemRow >= rows.size()) return false;
        activeRow = focusMemRow;
        pendingRowIdx = focusMemRow;
        View target = rows.get(focusMemRow);
        target.setVisibility(View.VISIBLE);
        target.setTag("homeRow");
        View card = rowCardByKey(target,
                rowCardMemory.get(focusMemRow), 0);
        boolean landed = card != null && card.requestFocus();
        for (int i = 0; i < rows.size(); i++) {
            if (i == focusMemRow) continue;
            rows.get(i).setVisibility(View.GONE);
            rows.get(i).setTag("oneRowHidden");
        }
        if (landed) pendingRowIdx = -1;
        return landed;
    }


    /**
     * The first focus request can be issued before the window owns input focus, which
     * silently fails and leaves focus on the decorative nav logo. Re-assert the hero
     * once per launch, as soon as the window is actually focused.
     */
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || heroFocusSettled || userNavigated
                || hasReturnState) return;
        if (!UiAdaptive.capabilities(this).tv || liveMode || !heroHasContent() || heroCarousel == null) return;
        if (HomeHelpers.isInside(heroCarousel, getCurrentFocus())) { heroFocusSettled = true; return; }
        final int gen = focusGen;
        heroCarousel.post(new Runnable() {
            @Override public void run() {
                if (gen != focusGen || userNavigated || hasReturnState) return;
                if (heroCarousel.requestInitialFocus()) heroFocusSettled = true;
            }
        });
    }


    void refreshSourceBanner() {
        refreshSourceHealthRing();
    }


    void applyFilter() {
        final String q = search.getText().toString().trim()
                .toLowerCase(Locale.ROOT);
        final boolean hideBad = StoreSettings.hideUnavailable();
        final boolean fav = favOnly;
        final String group = curGroup;
        final boolean live = liveMode;
        final List<Channel> all = Catalog.get().all();
        final int gen = ++homeFilterGen;
        if (homeBg.isShutdown()) return;
        homeBg.execute(() -> {
            java.util.Set<String> disc =
                    CatalogHealth.disconnectedLabels().keySet();
            ArrayList<Channel> out = new ArrayList<>();
            for (Channel c : all) {
                if (live && c.kind() != Channel.KIND_LIVE) continue;
                if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                if (fav && !StoreFavourites.isFav(c)) continue;
                if (group != null && !HomeHelpers.groupMatches(c.group, group)) continue;
                if (!q.isEmpty() && !c.lname.contains(q)) continue;
                out.add(c);
            }
            h.post(() -> {
                if (gen != homeFilterGen || isFinishing()) return;
                disconnectedLabels = disc;
                // Home composition (owner 2026-12-20): no channel grid
                // under the rows; only an explicit search lists results.
                boolean homeIdle = !live && q.isEmpty();
                shown = homeIdle ? new ArrayList<>() : out;
                notifyGridPreservingFocus();
                countText.setText(getString(R.string.count_channels, shown.size()));
                countText.setVisibility(homeIdle ? View.GONE : View.VISIBLE);
                if (chipRow != null && chipRow.getParent() instanceof View)
                    ((View) chipRow.getParent()).setVisibility(
                            homeIdle ? View.GONE : View.VISIBLE);
                if (!shown.isEmpty() || homeIdle) {
                    stateBox.setVisibility(View.GONE);
                } else if (Catalog.get().state() == Catalog.State.READY) {
                    showState(getString(R.string.state_no_results), false);
                }
            });
        });
    }



    // Trending bounds (perf audit 2026-12-27). The old seed built a
    // Channel for EVERY Xtream item (~47k) on every rebuild: its stop
    // conditions read movies/series lists that only the later filter
    // loop filled, so they never fired. Now the seed is staged and
    // bounded, each stage filtered before the next is even read, and
    // a full pool is computed once per Home instance.
    private static final int TREND_PER_KIND = 24;
    private static final int TREND_TARGET = 18;
    private static final int TREND_XTREAM_SEED_MAX = 480;
    private static final java.util.regex.Pattern TREND_NON_WORD =
            java.util.regex.Pattern.compile("[^a-z0-9 ]");
    private static final java.util.regex.Pattern TREND_EP =
            java.util.regex.Pattern.compile("(?i)^EP\\d+.*");
    private final Object trendPoolLock = new Object();
    private java.util.List<Channel> trendPoolCache; // guarded by trendPoolLock
    private volatile boolean trendPoolCacheAdultOn;

    /** Trend pool from the owner's own sources: resident candidates
     *  + SQLite VOD/series pages + Xtream VOD/series, interleaved,
     *  adult/watched/live excluded, deduped. Resident catalogue alone
     *  is live-heavy, so candidates alone left the row empty.
     *  Computed once while full (adult-filter toggle reopens it);
     *  an incomplete pool may retry when more data has landed. */
    java.util.List<Channel> trendPool(java.util.List<Channel> candidates) {
        boolean adultOn = CatalogAlternatives.adultFilterEnabled();
        synchronized (trendPoolLock) {
            if (trendPoolCache != null
                    && trendPoolCache.size() >= TREND_TARGET
                    && adultOn == trendPoolCacheAdultOn)
                return new ArrayList<>(trendPoolCache);
            java.util.List<Channel> pool =
                    computeTrendPool(candidates, adultOn);
            // Never shrink a proven pool on a thinner retry, and
            // never serve a pool filtered under the other adult rule.
            if (trendPoolCache == null
                    || adultOn != trendPoolCacheAdultOn
                    || pool.size() > trendPoolCache.size()) {
                trendPoolCache = pool;
                trendPoolCacheAdultOn = adultOn;
            }
            return new ArrayList<>(trendPoolCache);
        }
    }

    private java.util.List<Channel> computeTrendPool(
            java.util.List<Channel> candidates, boolean adultOn) {
        java.util.List<Channel> movies = new ArrayList<>();
        java.util.List<Channel> series = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.Set<String> adultAllowed =
                CatalogAlternatives.adultAllowedLabels();
        // Stage order is the old seed order (candidates, DB movies,
        // DB series, Xtream), but a stage is only read while its
        // kind still has room: a full kind costs no SQLite page and
        // no Xtream scan. Deep DB pages sit behind the junk head
        // (resident list is live-heavy; VOD lives in SQLite) and the
        // filters skip that head (v1.124-v1.128 proofs). Bounded:
        // copying the whole resident catalogue here OOM-exited the
        // app on the owner's TV (v1.130 proof).
        if (candidates != null)
            trendAdd(candidates, movies, series, seen, adultAllowed, adultOn);
        if (movies.size() < TREND_PER_KIND)
            trendAdd(CatalogPublish.dbPageByKind(Channel.KIND_MOVIE, 2000),
                    movies, series, seen, adultAllowed, adultOn);
        if (series.size() < TREND_PER_KIND)
            trendAdd(CatalogPublish.dbPageByKind(Channel.KIND_SERIES, 2000),
                    movies, series, seen, adultAllowed, adultOn);
        // Xtream covers only fill a remaining gap, capped per kind:
        // 480 constructed Channels worst case, never the whole
        // ~47k catalogue. Items are resident only if the viewer has
        // entered Movies/Series (no Home prefetch any more).
        try {
            Source xs = XtreamCatalog.resolveSource();
            String prefix = XtreamCatalog.moviePrefix(xs);
            if (movies.size() < TREND_PER_KIND) {
                int seeded = 0;
                for (XtreamCatalog.VodItem it : XtreamCatalog.vodItems()) {
                    if (seeded >= TREND_XTREAM_SEED_MAX
                            || movies.size() >= TREND_PER_KIND) break;
                    seeded++;
                    String url = prefix.isEmpty() ? ""
                            : prefix + it.id + "." + XtreamCatalog.extOrMp4(it.ext);
                    // Group token carries the kind: an empty group made
                    // kind() LIVE and candidateOk dropped every Xtream
                    // title, leaving trending empty (v1.125 proof).
                    trendAddOne(new Channel(it.name, url, "Movies",
                            it.icon == null ? "" : it.icon, "", "", "", it.id, "",
                            it.rating == null ? "" : it.rating),
                            movies, series, seen, adultAllowed, adultOn);
                }
            }
            if (series.size() < TREND_PER_KIND) {
                int seeded = 0;
                for (XtreamCatalog.SeriesItem it : XtreamCatalog.seriesItems()) {
                    if (seeded >= TREND_XTREAM_SEED_MAX
                            || series.size() >= TREND_PER_KIND) break;
                    seeded++;
                    trendAddOne(new Channel(it.name, "", "Series",
                            it.cover == null ? "" : it.cover, "", "", "", it.id, "",
                            it.rating == null ? "" : it.rating),
                            movies, series, seen, adultAllowed, adultOn);
                }
            }
        } catch (Throwable ignored) { /* Xtream optional */ }
        java.util.List<Channel> out = new ArrayList<>();
        for (int i = 0; out.size() < TREND_TARGET
                && (i < movies.size() || i < series.size()); i++) {
            if (i < movies.size()) out.add(movies.get(i));
            if (out.size() < TREND_TARGET && i < series.size())
                out.add(series.get(i));
        }
        return out;
    }

    private void trendAdd(java.util.List<Channel> seed,
            java.util.List<Channel> movies, java.util.List<Channel> series,
            java.util.Set<String> seen,
            java.util.Set<String> adultAllowed, boolean adultOn) {
        if (seed == null) return;
        for (Channel c : seed) {
            if (movies.size() >= TREND_PER_KIND
                    && series.size() >= TREND_PER_KIND) break;
            trendAddOne(c, movies, series, seen, adultAllowed, adultOn);
        }
    }

    private void trendAddOne(Channel c,
            java.util.List<Channel> movies, java.util.List<Channel> series,
            java.util.Set<String> seen,
            java.util.Set<String> adultAllowed, boolean adultOn) {
        if (c == null || !HomeHelpers.candidateOk(c)) return;
        if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) return;
        if (HeroCarousel.isWatched(c)) return;
        // 24/7 loop channels are live streams dressed as movies;
        // trending is real movies/series only (v1.121 proof).
        if (c.name != null && c.name.trim().startsWith("24/7")) return;
        // Episode/info junk never trends (v1.122 proof showed
        // EP05/PrimeVideo info cards). No-logo titles stay: M3U
        // VOD often has no tvg-logo and the card falls back to a
        // clean title poster (requiring logo emptied the row).
        String nm = c.name == null ? "" : c.name.trim();
        String low = TREND_NON_WORD.matcher(
                nm.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
        // Live channels misfiled as movies carry quality tokens.
        if (low.contains(" fhd") || low.contains(" hd ")
                || low.startsWith("n1 ") || low.contains(" play ")) return;
        if (TREND_EP.matcher(nm).matches() || low.contains("primevideo")
                || low.contains(" serie info") || low.endsWith(" info")
                || nm.contains("-=") || nm.contains("=-")
                || low.equals("alex") || low.contains("sky cinema")
                || low.endsWith(" movies") || low.endsWith(" series")) return;
        if (!seen.add(low)) return; // Alex xN dedupe by title
        if (c.kind() == Channel.KIND_MOVIE && movies.size() < TREND_PER_KIND)
            movies.add(c);
        else if (c.kind() == Channel.KIND_SERIES
                && series.size() < TREND_PER_KIND) series.add(c);
    }

    /** Rebuild trend row off the catalogue path while the pool is
     *  still incomplete (catalogue landing seconds after Home opens).
     *  A full row is final for this Home instance: no thread, no
     *  recompute, no view rebuild (perf audit 2026-12-27). */
    java.util.List<Channel> lastTrendPool = new ArrayList<>();

    void refreshTrendRow() {
        if (liveMode) return;
        if (lastTrendPool.size() >= TREND_TARGET
                && CatalogAlternatives.adultFilterEnabled()
                        == trendPoolCacheAdultOn) return;
        new Thread(() -> {
            // Merge with the last proven pool: a refresh whose Xtream
            // load has not landed must never erase a showing row
            // (that overwrite emptied trending, v1.124-v1.127 proofs).
            java.util.List<Channel> pool = trendPool(lastTrendPool);
            runOnUiThread(() -> { if (!isFinishing()) buildTrendRow(pool); });
        }).start();
    }

    /** Trending row (owner 2026-12-26): movies/series posters from
     *  the owner's own sources (the interleaved candidate pool:
     *  adult-blocked and watched titles already excluded). Clean
     *  posters like Continue Watching; focus drives the Hero scene,
     *  tap/OK opens details. Empty = hidden quietly. */
    void buildTrendRow(List<Channel> items) {
        if (trendBox == null || trendRow == null || liveMode) return;
        // Same pool objects already on screen: rebuilding 18 cards
        // (and rebinding their posters) on every refresh/republish
        // was pure churn. Identity, not title equality, so a source
        // refresh with new objects still rebuilds.
        boolean samePool = items != null
                && items.size() == lastTrendPool.size() && !items.isEmpty();
        if (samePool) for (int i = 0; i < items.size(); i++)
            if (items.get(i) != lastTrendPool.get(i)) { samePool = false; break; }
        if (items != null && !items.isEmpty()) lastTrendPool = new ArrayList<>(items);
        if (StoreSettings.settingInt("trendrow", 0) != 0) {
            trendBox.setVisibility(View.GONE);
            return;
        }
        java.util.List<Channel> shownItems = new ArrayList<>();
        if (items != null) for (Channel c : items) {
            if (c == null || c.kind() == Channel.KIND_LIVE) continue;
            shownItems.add(c);
            if (shownItems.size() >= TREND_TARGET) break;
        }
        if (shownItems.isEmpty()) {
            trendBox.setVisibility(View.GONE);
            if ("oneRowHidden".equals(trendBox.getTag())) trendBox.setTag(null);
            return;
        }
        if (samePool && trendBox.getVisibility() == View.VISIBLE
                && trendRow.getChildCount() == shownItems.size()) return;
        int focusIdx = getCurrentFocus() != null
                && HomeHelpers.isInside(trendRow, getCurrentFocus())
                ? HomeHelpers.focusedRowCardIdx(getCurrentFocus()) : -1;
        boolean hadFocus = focusIdx >= 0;
        trendRow.removeAllViews();
        final boolean tv = UiAdaptive.capabilities(this).tv;
        final int w = tv ? 120 : 104;
        final int pad = 7;
        for (int i = 0; i < shownItems.size(); i++) {
            final Channel c = shownItems.get(i);
            LinearLayout item = new LinearLayout(this);
            item.setTag(c.key()); // stable focus-memory identity
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(pad), dp(8), dp(pad), dp(6));
            item.setBackground(null);
            item.setForeground(null);
            item.setClipChildren(false);
            Theme.noClip(item);
            item.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(dp(pad), dp(8),
                            dp(pad) + dp(w), dp(8) + dp(w * 3 / 2),
                            dp(14));
                }
            });
            PosterPlate plate = new PosterPlate(this); // 2:3 poster
            plate.setClipChildren(true);
            plate.setClipToPadding(true);
            plate.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                }
            });
            plate.setClipToOutline(true);
            item.addView(plate, new LinearLayout.LayoutParams(dp(w), WRAP));
            ChannelArt art = new ChannelArt(this, 14, w, w * 3 / 2);
            art.setFillCrop(true);
            art.setHideInitials(true);
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
            art.bind(c);
            A11y.describe(item, c.cleanTitle());
            installCardFocus(item, null, null, 1.08f,
                    () -> showSelectedDetail(c, ""));
            item.setOnClickListener(v -> {
                if (c.kind() == Channel.KIND_SERIES
                        && (c.url == null || c.url.isEmpty())
                        && c.epgId != null && !c.epgId.isEmpty()) {
                    Intent si = new Intent(this, SeriesDetailActivity.class);
                    si.putExtra("seriesId", c.epgId);
                    si.putExtra("name", c.name);
                    si.putExtra("cover", c.logo);
                    startActivity(si);
                } else detailsHero(c);
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    dp(w + 2 * pad), WRAP);
            ilp.setMarginStart(i == 0 ? 0 : dp(2));
            trendRow.addView(item, ilp);
        }
        trendBox.setVisibility(View.VISIBLE);
        applyOneRow();
        if (hadFocus && getCurrentFocus() == null
                && trendRow.getChildCount() > 0)
            trendRow.getChildAt(Math.max(0, Math.min(focusIdx,
                    trendRow.getChildCount() - 1))).requestFocus();
    }


    void restoreContinueFocus(int idx) {
        if (idx < 0 || getCurrentFocus() != null) return;
        if (cwRow != null && cwRow.getChildCount() > 0 && cwBox != null
                && cwBox.getVisibility() == View.VISIBLE) {
            cwRow.getChildAt(Math.max(0, Math.min(idx,
                    cwRow.getChildCount() - 1))).requestFocus();
            return;
        }
        // Row emptied under the viewer: land on the first row / Hero,
        // never leave focus null for the fallback to guess.
        final int gen = focusGen;
        if (grid != null) grid.post(() -> {
            if (gen == focusGen && getCurrentFocus() == null
                    && !focusFirstRowCard() && heroCarousel != null
                    && !sceneOnly)
                heroCarousel.requestInitialFocus();
        });
    }


    /** Capture scroll row + focus before leaving Home (player,
     *  details, any screen). Called from openPlayer and onPause. */
    void saveReturnState() {
        if (grid == null || lm == null) return;
        // Only a viewer who actually went somewhere has a place to
        // restore; a fresh launch keeps the Hero-top landing.
        View focused = getCurrentFocus();
        boolean inContent = focused != null
                && (HomeHelpers.isInside(grid, focused) || HomeHelpers.isInside(headerBox, focused)
                    || (heroCarousel != null
                        && HomeHelpers.isInside(heroCarousel, focused)));
        if (!userNavigated && !sceneOnly && !inContent
                && pendingRowIdx < 0 && pendingGridPos < 0) return;
        returnScrollPos = Math.max(0, lm.findFirstVisibleItemPosition());
        returnScrollOffset = 0;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View child = grid.getChildAt(i);
            if (grid.getChildAdapterPosition(child) == returnScrollPos) {
                returnScrollOffset = child.getTop() - grid.getPaddingTop();
                break;
            }
        }
        returnFocusAdapterPos = RecyclerView.NO_POSITION;
        returnHeroAction = -1;
        returnHeroChip = -1;
        returnRowCardIdx = HomeHelpers.focusedRowCardIdx(focused);
        returnRowScrollX = 0;
        HorizontalScrollView rowScroll = focused == null ? null
                : HomeHelpers.rowScrollInAncestor(focused);
        if (rowScroll != null) returnRowScrollX = rowScroll.getScrollX();
        returnFocusView = focused == null ? null
                : new java.lang.ref.WeakReference<>(focused);
        if (heroCarousel != null && focused != null
                && HomeHelpers.isInside(heroCarousel, focused)) {
            returnHeroChip = heroCarousel.isChipFocused()
                    ? heroChipIndex() : -1;
            returnHeroAction = heroCarousel.focusedActionIndex();
        } else if (focused != null && HomeHelpers.isInside(grid, focused)
                && !HomeHelpers.isInside(headerBox, focused)) {
            returnFocusAdapterPos = focusedGridPos();
        }
        // Leaving mid-switch / mid-grid-step: the pending target is
        // the viewer's place, not the stale card still holding focus.
        if (pendingGridPos > 0) returnFocusAdapterPos = pendingGridPos;
        java.util.List<View> rows = homeRowBoxes();
        int focusedRow = focusedRowIdx(rows, focused);
        returnActiveRow = pendingRowIdx >= 0 ? pendingRowIdx
                : (focusedRow >= 0 ? focusedRow : activeRow);
        if (pendingRowIdx >= 0 && pendingRowCardIdx >= 0)
            returnRowCardIdx = pendingRowCardIdx;
        returnSceneOnly = sceneOnly;
        hasReturnState = true;
    }


    /** Restore the saved row + focus on return. The exact focused
     *  view wins when it survived; otherwise the adapter position,
     *  the Hero action/chip, or the saved card of the saved row.
     *  Scroll is the saved first-visible position + offset: never a
     *  blind scrollToPosition(0) when a return state exists. */
    void restoreReturnState() {
        if (grid == null || lm == null) return;
        final int gen = ++focusGen;
        activeRow = returnActiveRow;
        // Pending row = rapid Down/Up during restore steps from here.
        pendingRowIdx = returnFocusAdapterPos > 0
                || returnHeroAction >= 0 || returnHeroChip >= 0
                ? -1 : returnActiveRow;
        pendingRowCardIdx = returnRowCardIdx;
        pendingGridPos = returnFocusAdapterPos > 0
                ? returnFocusAdapterPos : -1;
        // Show exactly the saved row (applyOneRow would trust a stale
        // focused row over the saved one when returning to grid/Hero).
        java.util.List<View> rows = homeRowBoxes();
        int active = rows.isEmpty() ? -1 : Math.max(0,
                Math.min(returnActiveRow, rows.size() - 1));
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setVisibility(i == active
                    ? View.VISIBLE : View.GONE);
            rows.get(i).setTag(i == active ? "homeRow" : "oneRowHidden");
        }
        sceneOnly = returnSceneOnly;
        if (heroCarousel != null) heroCarousel.setSceneOnly(returnSceneOnly);
        int count = adapter == null ? 0 : adapter.getItemCount();
        int pos = Math.max(0, Math.min(returnScrollPos,
                Math.max(0, count - 1)));
        lm.scrollToPositionWithOffset(pos, returnScrollOffset);
        restoreReturnFocus(gen, 0);
    }


    void restoreReturnFocus(final int gen, final int attempt) {
        grid.post(() -> {
            if (gen != focusGen || isFinishing()) return;
            int count = adapter == null ? 0 : adapter.getItemCount();
            View exact = returnFocusView == null
                    ? null : returnFocusView.get();
            if (exact != null && exact.isAttachedToWindow()
                    && exact.isFocusable()
                    && LayaliActivity.effectivelyVisible(exact)
                    && exact.requestFocus()) {
                pendingRowIdx = -1;
                pendingGridPos = -1;
                return;
            }
            if (heroCarousel != null && returnHeroChip >= 0
                    && heroCarousel.focusChipIndex(returnHeroChip)) {
                pendingRowIdx = -1;
                return;
            }
            if (heroCarousel != null && returnHeroAction >= 0
                    && heroCarousel.focusActionIndex(returnHeroAction)) {
                pendingRowIdx = -1;
                return;
            }
            if (returnFocusAdapterPos > 0
                    && returnFocusAdapterPos < count) {
                RecyclerView.ViewHolder vh = grid
                        .findViewHolderForAdapterPosition(
                                returnFocusAdapterPos);
                if (vh != null && vh.itemView.requestFocus()) {
                    pendingGridPos = -1;
                    return;
                }
                // Holder not laid out yet: retry in place (scroll
                // anchor already restored) instead of scrollToPosition
                // jumping the viewport; only as a last resort align
                // the focus position itself.
                if (attempt < 10) {
                    postDelayed(grid, () -> {
                        if (gen == focusGen)
                            restoreReturnFocus(gen, attempt + 1);
                    }, 50);
                } else {
                    lm.scrollToPositionWithOffset(
                            returnFocusAdapterPos, 0);
                    postDelayed(grid, () -> {
                        if (gen != focusGen) return;
                        RecyclerView.ViewHolder h2 = grid
                                .findViewHolderForAdapterPosition(
                                        returnFocusAdapterPos);
                        if (h2 != null && h2.itemView.requestFocus())
                            pendingGridPos = -1;
                    }, 50);
                }
                return;
            }
            // Header row focus whose view was rebuilt (continue row
            // after playback): land on the saved card of the saved
            // row, with its horizontal scroll restored first.
            java.util.List<View> rows = homeRowBoxes();
            if (!rows.isEmpty()) {
                View row = rows.get(Math.max(0,
                        Math.min(returnActiveRow, rows.size() - 1)));
                HorizontalScrollView hsv = HomeHelpers.rowScrollIn(row);
                if (hsv != null && returnRowScrollX > 0)
                    hsv.scrollTo(returnRowScrollX, 0);
                View card = rowCardAt(row, returnRowCardIdx);
                if (card != null && card.requestFocus()) {
                    pendingRowIdx = -1;
                    return;
                }
                if (attempt < 10) {
                    postDelayed(grid, () -> {
                        if (gen == focusGen)
                            restoreReturnFocus(gen, attempt + 1);
                    }, 50);
                    return;
                }
            }
            pendingRowIdx = -1;
            pendingGridPos = -1;
            if (heroCarousel != null && !returnSceneOnly)
                heroCarousel.requestInitialFocus();
        });
    }


    void openPlayer(int pos) {
        if (pos < 0) return;
        saveReturnState(); // exact row/focus to come back to
        userNavigated = true;
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("pos", pos);
        startActivity(i);
    }
}
