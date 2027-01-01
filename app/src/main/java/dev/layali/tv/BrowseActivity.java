package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/** Poster browse page (movies / series / favourites), filtered from the live catalogue. */
public class BrowseActivity extends LayaliActivity implements Catalog.Listener {
    @Override protected String focusSlotSuffix() { return mode; }
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private String mode = "movies";
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable filterTask = new Runnable() {
        @Override public void run() { applyFilter(); }
    };

    private RecyclerView grid;
    private GridLayoutManager lm;
    private PosterAdapter adapter;
    private EditText search;
    private LinearLayout chipRow;
    private HorizontalScrollView chipScroll;
    private LinearLayout sortRowView;
    private int lastGridPos;
    private int gridEntryPos;
    private int pendingGridPos = -1;
    // Generation guard for every delayed focus request: a newer
    // intent (chip/sort/category/search/leave) makes stale posts
    // no-ops instead of focus theft.
    private int focusGen;
    @Override protected boolean navLandingPending() {
        return pendingGridPos >= 0 || pendingGridFocus
                || super.navLandingPending();
    }
    private TextView countText;
    private ScreenStateView stateView;
    private final ArrayList<TextView> chipViews = new ArrayList<>();
    private final ArrayList<String> chipGroups = new ArrayList<>();
    private String curGroup;
    private List<Channel> shown = new ArrayList<>();
    // v1.109 paged reading: the adapter binds only a window of the
    // filtered result (72, growing by 216 near the edge) instead of
    // all ~38k posters; the full list stays as plain references for
    // count/search/playlist, never as bound views.
    private int window;
    private String lastFilterKey;
    private boolean chipsBuiltForKey;
    private java.util.Set<String> disconnectedLabels = java.util.Collections.emptySet();
    /** Placeholder grid shown while the first page loads (U1). */
    private SkeletonGrid skeleton;
    private boolean xtreamMode;
    private int sortMode;
    private View accountHub;
    private android.app.AlertDialog licenseDialog;
    private TextView[] sortPills;
    private ChannelArt heroArt;
    private MiniHeroView miniHero;
    private ScrollView browseScroll;
    private boolean fullHero; // TV movies/series: Hero 100% like Home
    private final Runnable miniSettle = new Runnable() {
        @Override public void run() {
            if (pendingMiniChannel != null) bindMiniHero(pendingMiniChannel);
        }
    };
    private Channel pendingMiniChannel;
    private Channel heroChannel; // phone mini-hero current title
    // Focus memory per section (category/sort/card survive section switches).
    private static final java.util.Map<String, String> savedGroup = new java.util.HashMap<>();
    private static final java.util.Map<String, Integer> savedSort = new java.util.HashMap<>();
    private static final java.util.Map<String, Integer> savedPos = new java.util.HashMap<>();
    private int restorePos = -1;
    private List<Channel> xtBatch;
    private boolean focusedOnce;
    private boolean pendingGridFocus; // category chosen -> land in grid when results arrive
    private final java.util.concurrent.ExecutorService bg =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int filterGen;
    /** Bumped on every in-place Movies/Series switch: load callbacks
     *  and bg filter tasks from the leaving mode must not build (and
     *  poison xtBuilt for) the entering mode before its load lands. */
    private volatile int modeGen;
    private volatile boolean fullShown;
    private volatile boolean filterRunning;
    private volatile boolean instantShown;
    private volatile boolean xtBuilt;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        String m = getIntent().getStringExtra("mode");
        if (m != null) mode = m;
        if (("movies".equals(mode) || "series".equals(mode))
                && !Distribution.PLAY && !LicencePolicy.premiumAllowed(StoreLicence.licenceState())) {
            licenseDialog = new android.app.AlertDialog.Builder(this)
                    .setTitle(R.string.lic_title)
                    .setMessage(R.string.lic_expired)
                    .setPositiveButton(android.R.string.ok, (d, w) -> finish())
                    .setOnCancelListener(d -> finish())
                    .show();
            return;
        }
        curGroup = savedGroup.get(mode);
        Integer ss = savedSort.get(mode);
        if (ss != null) sortMode = ss;
        Integer sp = savedPos.get(mode);
        if (sp != null) restorePos = sp;
        lastGridPos = Math.max(0, restorePos);
        gridEntryPos = lastGridPos;
        setContentView(build());
        if (fullHero) getWindow().getDecorView().post(() -> AppNav.focusTopBar(this));
        long pressAge = AppNav.lastPressMs == 0 ? -1
                : android.os.SystemClock.elapsedRealtime() - AppNav.lastPressMs;
        perfLog( mode + " onCreate pressAgeMs=" + pressAge);
        showInstantFirstPage();
        String presetQuery = getIntent().getStringExtra("query");
        if (presetQuery != null && !presetQuery.isEmpty() && search != null) search.setText(presetQuery);
        if (ThinClient.active()) {
            // Thin: server pages, no Xtream catalogue download.
            ThinClient.fetchBrowse("movies".equals(mode) ? "movie" : "series",
                    curGroup, null, () -> h.post(() -> scheduleFilter(true)));
        } else if (("movies".equals(mode) || "series".equals(mode)) && XtreamCatalog.hasXtreamSource()) {
            xtreamMode = true;
            loadXtreamForMode();
        }
        // Instant loading state: VOD fetch can take ~30s on this provider;
        // never a silent empty page (movies study P0).
        if (shown.isEmpty()) showLoading(); // never a silent black page
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String m = intent.getStringExtra("mode");
        if (m == null || m.equals(mode)) return;
        setIntent(intent);
        // Movies <-> Series switch in place (perf audit 2026-12-27):
        // both modes share this screen's whole structure, so a full
        // recreate() (activity teardown, executor shutdown, view
        // tree + focus machinery rebuilt from zero) bought nothing.
        // Any other mode change keeps the old recreate path, as does
        // a licence that no longer allows VOD (onCreate's dialog).
        boolean vodSwitch = ("movies".equals(mode) || "series".equals(mode))
                && ("movies".equals(m) || "series".equals(m));
        if (vodSwitch && licenseDialog == null
                && (Distribution.PLAY
                        || LicencePolicy.premiumAllowed(
                                StoreLicence.licenceState())))
            switchVodMode(m, intent);
        else recreate();
    }

    /** In-place Movies <-> Series switch: reset every per-mode field
     *  to its onCreate value, rebuild the content view for the new
     *  mode, then run the same first-page + load sequence onCreate
     *  runs. Static section caches (xtCache/shownCache) and the bg
     *  executor survive, which is the point. */
    private void switchVodMode(String m, Intent intent) {
        // Leaving section's place (onPause saves group/sort the same
        // way; poster position is saved on focus).
        savedGroup.put(mode, curGroup);
        savedSort.put(mode, sortMode);
        // Invalidate in-flight work from the old mode: the bg filter
        // task is generation-guarded, and clearing filterRunning
        // lets the new mode schedule its own pass behind it on the
        // single-thread executor instead of being turned away.
        focusGen++;
        filterGen++;
        modeGen++;
        filterRunning = false;
        cancelDelayed(filterTask);
        cancelDelayed(miniSettle);
        cancelDelayed(scrollSnap);
        mode = m;
        curGroup = savedGroup.get(mode);
        Integer ss = savedSort.get(mode);
        sortMode = ss == null ? 0 : ss;
        Integer sp = savedPos.get(mode);
        restorePos = sp == null ? -1 : sp;
        lastGridPos = Math.max(0, restorePos);
        gridEntryPos = lastGridPos;
        shown = new ArrayList<>();
        window = 0;
        lastFilterKey = null;
        chipsBuiltForKey = false;
        chipViews.clear();
        chipGroups.clear();
        disconnectedLabels = Collections.emptySet();
        xtBatch = null;
        xtBuilt = false;
        fullShown = false;
        instantShown = false;
        focusedOnce = false;
        pendingGridFocus = false;
        pendingGridPos = -1;
        pendingMiniChannel = null;
        heroChannel = null;
        setContentView(build());
        resetSurface("browse-switch");
        if (fullHero) getWindow().getDecorView().post(() -> AppNav.focusTopBar(this));
        if (miniHero != null) miniHero.resetVisibility();
        AppNav.refreshAccountHub(accountHub);
        showInstantFirstPage();
        String presetQuery = intent.getStringExtra("query");
        if (presetQuery != null && !presetQuery.isEmpty() && search != null)
            search.setText(presetQuery);
        xtreamMode = XtreamCatalog.hasXtreamSource();
        if (xtreamMode) {
            loadXtreamForMode();
        } else {
            // No catalogue listener re-fires on an in-place switch
            // (onStart does not run again), so schedule the pass
            // onCatalog(READY) would have scheduled.
            scheduleFilter(true);
            focusFirstGrid();
        }
        if (shown.isEmpty()) showLoading(); // never a silent black page
    }

    /** Load this mode's Xtream catalogue; the completion is dropped
     *  if an in-place switch has since moved to the other mode. */
    private void loadXtreamForMode() {
        final int gen = modeGen;
        Runnable after = () -> {
            if (gen != modeGen) return;
            scheduleFilter(true);
            focusFirstGrid();
        };
        if ("movies".equals(mode)) XtreamCatalog.loadVod(this, after);
        else XtreamCatalog.loadSeries(this, after);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (lm != null) lm.setSpanCount(UiAdaptive.posterColumns(this));
        if (grid != null) grid.post(this::sizeOneRowGrid);
    }

    @Override protected void onStart() {
        super.onStart();
        Catalog.get().setListener(this);
    }

    @Override protected void onResume() {
        super.onResume();
        if (miniHero != null) miniHero.resetVisibility();
        resetSurface("browse-resume");
        AppNav.refreshAccountHub(accountHub);
    }

    @Override protected View focusFallback() {
        if (stateView != null && stateView.isRetryVisible())
            return stateView.retryView();
        return grid != null && grid.getChildCount() > 0
                ? grid.getChildAt(0) : null;
    }

    /** ERROR/EMPTY Retry: forced catalogue refresh; the LOADING
     *  card replaces the Retry until READY/ERROR/EMPTY returns. */
    private void retryCatalog() {
        showLoading();
        CatalogSources.refresh(this, "");
    }

    @Override protected void onPause() {
        super.onPause();
        focusGen++; // no delayed focus request may fire after leaving
        savedGroup.put(mode, curGroup);
        savedSort.put(mode, sortMode);
    }

    @Override protected void onStop() {
        super.onStop();
        Catalog.get().clearListener(this);
    }

    @Override protected void onDestroy() {
        focusGen++;
        if (licenseDialog != null) {
            try { licenseDialog.dismiss(); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            licenseDialog = null;
        }
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
        // Release section memory on leave: 71k series / 35k movies lists and
        // Xtream in-memory catalogues must not stay resident (RSS 215->339MB
        // cumulative in field test). Disk caches remain for fast reload.
        filterGen++;
        shown = new ArrayList<>();
        window = 0;
        lastFilterKey = null;
        chipsBuiltForKey = false;
        xtBatch = null;
        if (adapter != null) adapter.notifyDataSetChanged();
        // Xtream vod/series lists stay resident: clearing them forced a full
        // disk-JSON re-parse on EVERY Movies/Series open (>25s measured).
        // Released under memory pressure by clearListCaches(), called from
        // ItpvApp.onTrimMemory at the BACKGROUND tier (fixed 2026-12-28 —
        // previously onTrimMemory could not reach these private statics).
        bg.shutdownNow();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private int titleRes() {
        if ("series".equals(mode)) return R.string.mode_series;
        if ("fav".equals(mode)) return R.string.mode_fav;
        if ("live".equals(mode)) return R.string.nav_live;
        return R.string.mode_movies;
    }

    /** First-focus for TV: land on the first poster once content exists (never steal later). */
    private void cancelPendingFocus() {
        focusGen++;
        pendingGridPos = -1;
        pendingGridFocus = false;
    }

    /**
     * notifyDataSetChanged without losing the viewer's place: capture
     * the intended position + first-visible anchor, re-assert it
     * ONLY if focus was actually dropped (never steal it back from
     * chips/sort/top bar, and never from a newer grid position: the
     * old "focused elsewhere in grid -> re-assert captured" branch
     * is what pulled focus back to the row above when data arrived
     * between Down and Right, owner defect 2026-12-24).
     */
    private void notifyGridPreservingFocus() {
        if (adapter == null || grid == null) return;
        // A pending landing is the viewer's intent; the still-focused
        // old poster is stale geometry, not the place to preserve.
        final int focusPos = pendingGridPos >= 0
                ? pendingGridPos : focusedGridPos();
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
        if (focusPos >= 0) {
            window = PerfPolicy.windowCovering(window, shown.size(), focusPos);
        }
        adapter.notifyDataSetChanged();
        final int gen = focusGen;
        grid.post(() -> {
            if (isFinishing()) return;
            View now = getCurrentFocus();
            // Position guard, not just generation: re-assert only a
            // dropped focus with no landing in flight. Focus sitting
            // on another poster is the viewer having moved on.
            if (focusPos >= 0 && focusPos < adapter.getItemCount()
                    && BrowseFocusPolicy.reassertAllowed(
                            gen == focusGen, pendingGridPos, focusPos,
                            focusedGridPos(), now == null)) {
                RecyclerView.ViewHolder vh = grid
                        .findViewHolderForAdapterPosition(focusPos);
                if (vh == null || !vh.itemView.requestFocus())
                    focusGridPosition(focusPos);
                return;
            }
            // Anchor restore likewise never yanks the viewport away
            // from a landing or a position the viewer moved to.
            if (gen == focusGen && pendingGridPos < 0
                    && (now == null || focusedGridPos() == focusPos)
                    && first > 0 && lm != null
                    && lm.findFirstVisibleItemPosition() != first)
                lm.scrollToPositionWithOffset(first, offset);
        });
    }

    /** Grow the adapter window by one page (scroll/focus prefetch). */
    private void maybeGrowWindow(int lastVisiblePos) {
        if (!PerfPolicy.shouldGrow(lastVisiblePos, window, shown.size()))
            return;
        int old = window;
        window = PerfPolicy.nextWindow(window, shown.size());
        if (adapter != null && window > old)
            adapter.notifyItemRangeInserted(old, window - old);
    }

    /** Grow the window until it covers pos (focus restore/jump). */
    private void growWindowTo(int pos) {
        int need = PerfPolicy.windowCovering(window, shown.size(), pos);
        if (need <= window) return;
        int old = window;
        window = need;
        if (adapter != null)
            adapter.notifyItemRangeInserted(old, window - old);
    }

    private int focusedGridPos() {
        View f = getCurrentFocus();
        if (f == null || grid == null || !isDescendantOf(f, grid))
            return RecyclerView.NO_POSITION;
        View child = f;
        while (child != null && child.getParent() != grid)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return RecyclerView.NO_POSITION;
        RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
        return vh == null ? RecyclerView.NO_POSITION
                : vh.getBindingAdapterPosition();
    }

    private void focusFirstGrid() {
        // Full-screen Hero pages land on Hero + top bar first (like
        // Home); Down enters chips/grid. Never auto-scroll past Hero.
        if (fullHero) return;
        if (!UiAdaptive.capabilities(this).tv || focusedOnce || grid == null) return;
        if (shown.isEmpty()) { pendingGridFocus = true; return; } // slow VOD: land when results arrive
        final int gen = focusGen;
        grid.post(() -> {
            if (gen == focusGen) focusFirstGridAttempt(0, false);
        });
    }

    /** Explicit Down / category choice: ALWAYS enter the grid, even after the
     *  first-focus already happened (owner: movies unselectable after picking
     *  a category — the old focusedOnce gate killed every later attempt). */
    private void focusGridNow() {
        if (!UiAdaptive.capabilities(this).tv || grid == null) return;
        if (shown.isEmpty()) { pendingGridFocus = true; return; }
        final int gen = ++focusGen;
        grid.post(() -> {
            if (gen == focusGen) focusFirstGridAttempt(0, true);
        });
    }

    private void focusFirstGridAttempt(final int attempt, final boolean explicit) {
        if (isFinishing() || grid == null || shown.isEmpty()) return;
        if (!explicit && focusedOnce) return;
        if (!explicit && restorePos >= shown.size() && !fullShown) {
            // Deep place beyond the instant first page (72): do not
            // land on poster 0 (far right in RTL) and burn the
            // first-focus; wait for the full list, whose heal lands
            // on restorePos after growing the window to cover it
            // (audit 2026-12-24).
            pendingGridFocus = true;
            return;
        }
        int wanted = explicit ? gridEntryPos
                : (restorePos > 0 ? restorePos : 0);
        int target = Math.max(0, Math.min(wanted, shown.size() - 1));
        if (wanted > target && lm != null) {
            // Wanted place beyond the current list (instant page
            // only, or the list shrank): keep the viewer's column
            // in the last available row instead of clamping to its
            // last poster.
            int span = Math.max(1, lm.getSpanCount());
            int lastRowStart = ((shown.size() - 1) / span) * span;
            target = lastRowStart + (wanted % span);
            if (target >= shown.size()) target -= span;
            target = Math.max(0, target);
        }
        // Expand the adapter window to cover the target BEFORE
        // judging whether its holder exists.
        growWindowTo(target);
        focusGridPosition(target);
    }

    /**
     * Focus one poster, aligning its row as the single visible row on
     * TV Movies/Series: the row is scrolled to the grid top padding
     * (never a minimal reveal leaving two partial rows), then focus
     * lands once the holder exists. pendingGridPos makes rapid
     * Up/Down repeats step from the intended row, not the stale one.
     */
    private void focusGridPosition(final int target) {
        focusGridPosition(target, 0);
    }

    private void focusGridPosition(final int target, final int attempt) {
        if (isFinishing() || grid == null || target < 0
                || target >= shown.size()) return;
        growWindowTo(target);
        scrollContentIntoView();
        pendingGridPos = target;
        final int gen = ++focusGen;
        if (fullHero && lm != null) {
            int span = Math.max(1, lm.getSpanCount());
            lm.scrollToPositionWithOffset((target / span) * span, 0);
        } else if (attempt == 0) {
            grid.scrollToPosition(target);
        }
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(target);
        if (vh != null && vh.itemView.requestFocus()) {
            // v1.146 verified landing: requestFocus()==true only means
            // acceptance. Keep pending alive until after layout, then
            // verify focus really sits on target inside the frame;
            // a failed verification retries instead of clearing, so
            // the next press steps from the intended row (owner defect:
            // row shown below, selection stayed above).
            focusedOnce = true;
            pendingGridFocus = false;
            final View landed = vh.itemView;
            landed.post(() -> {
                if (gen != focusGen || pendingGridPos != target) return;
                android.graphics.Rect r = new android.graphics.Rect();
                boolean visible = landed.getGlobalVisibleRect(r)
                        && r.width() > 0 && r.height() > 0;
                if (landed.isFocused() && focusedGridPos() == target
                        && visible) {
                    pendingGridPos = -1;
                } else if (attempt < 30) {
                    focusGridPosition(target, attempt + 1);
                }
            });
        } else if (attempt < 30) {
            postDelayed(grid, () -> {
                if (gen == focusGen && pendingGridPos == target)
                    focusGridPosition(target, attempt + 1);
            }, attempt < 4 ? 50 : 200);
        } else {
            pendingGridPos = -1;
            if (!chipViews.isEmpty()) chipViews.get(0).requestFocus();
        }
    }

    private void focusSortPill() {
        scrollContentIntoView();
        cancelPendingFocus();
        if (sortPills != null && sortMode >= 0 && sortMode < sortPills.length
                && sortPills[sortMode] != null)
            sortPills[sortMode].requestFocus();
    }

    private void focusChip(int idx) {
        if (idx < 0 || idx >= chipViews.size()) return;
        scrollContentIntoView();
        cancelPendingFocus();
        final int gen = focusGen;
        final TextView chip = chipViews.get(idx);
        chip.requestFocus();
        if (chipScroll != null && chipRow != null) {
            chipScroll.post(() -> {
                if (gen != focusGen) return;
                chipScroll.requestChildRectangleOnScreen(
                    chipRow, new android.graphics.Rect(chip.getLeft(),
                            chip.getTop(), chip.getRight(), chip.getBottom()),
                    false);
            });
        }
    }

    private void focusSelectedChip() {
        int idx = 0;
        for (int i = 0; i < chipGroups.size(); i++) {
            String g = chipGroups.get(i);
            if (curGroup == null ? g == null : curGroup.equals(g)) {
                idx = i;
                break;
            }
        }
        focusChip(idx);
    }

    /**
     * Visual-direction D-pad matrix for this screen only (Home/Live
     * keep their own handling): Arabic Left = next poster/chip,
     * French/English Right = next; Up/Down move exactly one poster
     * row; ladder chips -> sort -> grid and back. Runs before the
     * base activity's generic poster handler, which must not also
     * move focus (that double handling reversed RTL switching).
     */
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                && UiAdaptive.capabilities(this).tv) {
            int dir;
            switch (e.getKeyCode()) {
                case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                    dir = BrowseFocusPolicy.LEFT; break;
                case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                    dir = BrowseFocusPolicy.RIGHT; break;
                case android.view.KeyEvent.KEYCODE_DPAD_UP:
                    dir = BrowseFocusPolicy.UP; break;
                case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                    dir = BrowseFocusPolicy.DOWN; break;
                default:
                    dir = -1;
            }
            if (dir >= 0 && handleBrowseKey(dir)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /**
     * TV arrows in Browse content NEVER fall through to the base
     * router or the platform's geometric search (owner defect
     * 2026-12-24: Down to the row below, then Right returned to the
     * row above). Every unconsumed return below was a geometric
     * decision from stale geometry: focus dropped after the Down
     * scroll recycled its holder, a recycled holder reporting
     * binding position -1, or focus outside grid/chips/sort. The
     * policies always refused the column edge; the press simply
     * never reached them. Only the top bar (AppNav shell, which
     * runs first) and a text field (cursor keys) are not ours.
     */
    private boolean handleBrowseKey(int dir) {
        View f = getCurrentFocus();
        boolean rtl = UiAdaptive.isRtl(this);
        if (f instanceof EditText) return false; // cursor keys
        if (AppNav.isTopBarFocus(this, f)) return false; // shell owns
        boolean inStrip = f != null && ((chipRow != null
                && isDescendantOf(f, chipRow)) || (sortRowView != null
                && isDescendantOf(f, sortRowView)));
        if (grid != null && !inStrip && (f == null
                || pendingGridPos >= 0 || isDescendantOf(f, grid))) {
            int base = BrowseFocusPolicy.gridBasePos(pendingGridPos,
                    focusedGridPos(), lastGridPos, shown.size());
            if (base < 0) {
                // Empty/loading grid: Up leaves to the sort strip,
                // every other arrow stays consumed until data lands
                // (pendingGridFocus/heal own the landing).
                if (dir == BrowseFocusPolicy.UP) focusSortPill();
                else pendingGridFocus = true;
                return true;
            }
            int span = lm != null ? Math.max(1, lm.getSpanCount()) : 1;
            int target = BrowseFocusPolicy.gridTarget(
                    base, shown.size(), span, rtl, dir);
            if (target == BrowseFocusPolicy.EXIT_UP) {
                pendingGridPos = -1;
                focusSortPill();
            } else if (target != BrowseFocusPolicy.STAY) {
                focusGridPosition(target);
            } else if (pendingGridPos >= 0 || f == null
                    || focusedGridPos() != base) {
                // Edge press (e.g. Right at the first RTL column)
                // while the Down landing is pending, focus dropped,
                // or the holder is recycled: stay in THIS row by
                // re-driving the landing on the base position.
                focusGridPosition(base);
            }
            return true; // row/list edges stay; never jump sideways out
        }
        if (chipRow != null && f != null && isDescendantOf(f, chipRow)) {
            pendingGridPos = -1;
            pendingGridFocus = false;
            int idx = chipViews.indexOf(f);
            if (idx < 0) {
                focusSelectedChip(); // rebuilt strip: restore, consume
                return true;
            }
            if (dir == BrowseFocusPolicy.LEFT
                    || dir == BrowseFocusPolicy.RIGHT) {
                int to = BrowseFocusPolicy.stripTarget(
                        idx, chipViews.size(), rtl, dir);
                if (to != BrowseFocusPolicy.STAY) focusChip(to);
                return true;
            }
            if (dir == BrowseFocusPolicy.DOWN) {
                focusSortPill();
                return true;
            }
            // Up: Hero/top-bar ladder, decided here deterministically
            // (AppNav normally consumes it first; never geometric).
            if (fullHero) tryReturnToHero();
            AppNav.focusTopBar(this);
            return true;
        }
        if (sortRowView != null && f != null
                && isDescendantOf(f, sortRowView)) {
            pendingGridPos = -1;
            if (dir != BrowseFocusPolicy.DOWN) pendingGridFocus = false;
            int idx = -1;
            if (sortPills != null)
                for (int i = 0; i < sortPills.length; i++)
                    if (sortPills[i] == f) idx = i;
            if (idx < 0) {
                focusSortPill();
                return true;
            }
            if (dir == BrowseFocusPolicy.LEFT
                    || dir == BrowseFocusPolicy.RIGHT) {
                int to = BrowseFocusPolicy.stripTarget(
                        idx, sortPills.length, rtl, dir);
                if (to != BrowseFocusPolicy.STAY) {
                    cancelPendingFocus();
                    sortPills[to].requestFocus();
                }
                return true;
            }
            if (dir == BrowseFocusPolicy.DOWN) {
                gridEntryPos = Math.max(0,
                        Math.min(lastGridPos, shown.size() - 1));
                focusGridNow();
                return true;
            }
            if (dir == BrowseFocusPolicy.UP) {
                focusSelectedChip();
                return true;
            }
            return true;
        }
        // Anywhere else in content (Hero fold, account hub, state
        // Retry): deterministic ladder, never geometric. Down enters
        // the category chips and scrolls the lists into view
        // (2026-12-21); Up returns to the top bar; Left/Right stay.
        if (dir == BrowseFocusPolicy.DOWN && !chipViews.isEmpty()) {
            focusSelectedChip();
            return true;
        }
        if (dir == BrowseFocusPolicy.UP) {
            if (fullHero) tryReturnToHero();
            AppNav.focusTopBar(this);
            return true;
        }
        return true; // Left/Right in content: stay, consumed
    }

    /** Size the TV Movies/Series grid to exactly one poster row. */
    private void sizeOneRowGrid() {
        if (!fullHero || grid == null || lm == null) return;
        int w = grid.getWidth();
        if (w <= 0) return;
        int span = Math.max(1, lm.getSpanCount());
        int cellW = (int) Math.ceil(
                (w - grid.getPaddingLeft() - grid.getPaddingRight())
                        / (float) span);
        int plateW = cellW - dp(2f * (BrowseFocusPolicy.CARD_MARGIN_H_DP
                + BrowseFocusPolicy.CARD_PAD_DP));
        int plateH = Math.round(plateW * BrowseFocusPolicy.POSTER_RATIO);
        int h = dp(BrowseFocusPolicy.GRID_PAD_TOP_DP)
                + dp(BrowseFocusPolicy.CARD_MARGIN_TOP_DP)
                + dp(BrowseFocusPolicy.CARD_PAD_DP)
                + plateH
                + dp(BrowseFocusPolicy.CARD_MARGIN_BOTTOM_DP)
                + dp(BrowseFocusPolicy.ONE_ROW_EXTRA_DP);
        ViewGroup.LayoutParams lp = grid.getLayoutParams();
        if (lp != null && lp.height != h) {
            lp.height = h;
            grid.setLayoutParams(lp);
        }
    }

    /** Instant first content (owner regression 2026-12-16): paint the
     *  first page from cache/raw items immediately; the full
     *  dedupe/count/chips pass runs async and replaces it. */
    private void showInstantFirstPage() {
        if (fullShown || instantShown || adapter == null) return;
        List<Channel> src = null;
        if ("movies".equals(mode) && shownCacheMovies != null) src = shownCacheMovies;
        else if ("series".equals(mode) && shownCacheSeries != null) src = shownCacheSeries;
        else if ("movies".equals(mode) && xtCacheMovies != null) src = xtCacheMovies;
        else if ("series".equals(mode) && xtCacheSeries != null) src = xtCacheSeries;
        if (src == null || src.isEmpty()) {
            // Raw Xtream items already parsed: build only the first page.
            try {
                if ("movies".equals(mode) && !XtreamCatalog.vodItems().isEmpty()) {
                    ArrayList<Channel> page = new ArrayList<>();
                    for (XtreamCatalog.VodItem it : XtreamCatalog.vodItems()) {
                        page.add(XtreamCatalog.channelFor(it));
                        if (page.size() >= 72) break;
                    }
                    src = page;
                } else if ("series".equals(mode) && !XtreamCatalog.seriesItems().isEmpty()) {
                    ArrayList<Channel> page = new ArrayList<>();
                    for (XtreamCatalog.SeriesItem it : XtreamCatalog.seriesItems()) {
                        page.add(XtreamCatalog.channelFor(it));
                        if (page.size() >= 72) break;
                    }
                    src = page;
                }
            } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        }
        if (src == null || src.isEmpty()) {
            // Playlist fallback (Xtream empty): first page only.
            // v1.109: one keyset page straight from SQLite when the
            // kind backfill is complete; otherwise the resident list.
            try {
                int kind = "series".equals(mode) ? Channel.KIND_SERIES
                        : Channel.KIND_MOVIE;
                java.util.List<Channel> dbPage =
                        CatalogPublish.dbPageByKind(kind, 72);
                if (!dbPage.isEmpty()) {
                    src = dbPage;
                } else {
                    ArrayList<Channel> page = new ArrayList<>();
                    for (Channel c : Catalog.get().all()) {
                        if (!inMode(mode, c)) continue;
                        page.add(c);
                        if (page.size() >= 72) break;
                    }
                    if (!page.isEmpty()) src = page;
                }
            } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        }
        if (src == null || src.isEmpty()) return;
        instantShown = true;
        shown = new ArrayList<>(src.subList(0, Math.min(72, src.size())));
        window = PerfPolicy.initialWindow(shown.size());
        notifyGridPreservingFocus();
        updateSectionHero(shown);
        hideLoading();
        long pressAge = AppNav.lastPressMs == 0 ? -1
                : android.os.SystemClock.elapsedRealtime() - AppNav.lastPressMs;
        perfLog( mode + " firstPage pressAgeMs=" + pressAge
                + " items=" + shown.size());
    }

    private void perfLog(String msg) {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "perf.txt");
            try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                w.write(msg + "\n");
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    private void showLoading() {
        // First page: placeholders in the grid's own geometry, so the
        // arriving titles do not re-lay-out the whole page (U1). A
        // refresh that already has titles keeps them, never a skeleton
        // over content.
        if (skeleton != null
                && SkeletonPolicy.show(shown.isEmpty(), false)) {
            if (stateView != null) stateView.hide();
            skeleton.show(SkeletonPolicy.tiles(UiAdaptive.posterColumns(this), SkeletonPolicy.ROWS));
            return;
        }
        if (skeleton != null) skeleton.hide();
        if (stateView != null) {
            stateView.showLoading(getString(R.string.state_loading));
        }
    }

    /** Hide spinner AND message/Retry card together. The old
     *  version hid only the spinner, so READY/ERROR could leave
     *  a stale loading text (or a spinning spinner over the
     *  error text) on screen. Callers that then show ERROR /
     *  EMPTY re-show the card via showError/showEmpty. */
    private void hideLoading() {
        if (skeleton != null) skeleton.hide();
        if (stateView != null) stateView.hide();
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        boolean tv = UiAdaptive.capabilities(this).tv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        boolean portrait = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        // TV: full-bleed mini Hero behind the top bar; rows below carry
        // their own safe padding. Phone unchanged.
        col.setPadding(tv ? 0 : dp(18), tv ? 0 : dp(14), tv ? 0 : dp(18), 0);
        col.setClipChildren(true); // grid cards must never draw over the header while scrolling
        boolean vodMode = "movies".equals(mode) || "series".equals(mode);
        fullHero = tv && vodMode;
        if (fullHero) {
            // Owner 2026-12-17: Movies/Series Hero 100% full screen like
            // Home — fixed layer, chips/grid below the fold scroll over
            // it, Up/Back restore it. No mini band, no purple below.
            miniHero = new MiniHeroView(this);
            root.addView(miniHero, new FrameLayout.LayoutParams(MATCH, MATCH));
            browseScroll = new ScrollView(this);
            browseScroll.setFocusable(false);
            browseScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            browseScroll.setVerticalScrollBarEnabled(false);
            // Coexisting listener: AppNav.attachScrimScroll replaces
            // setOnScrollChangeListener, which killed the Hero fade.
            browseScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
                if (miniHero != null && browseScroll != null)
                    // Focused-poster details live in a fixed zone above
                    // the grid and never fade (QA 2026-12-20).
                    miniHero.setTextAlpha(1f);
                scheduleScrollSnap();
            });
            // Owner 2026-12-26: posters float over the Hero scene —
            // no opaque black content zone. A bottom readability
            // gradient (transparent -> near-black) sits between the
            // Hero backdrop and the scrolling chips/sort/grid so
            // titles and chips stay legible over bright artwork.
            View floatScrim = new View(this);
            floatScrim.setFocusable(false);
            floatScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{DesignTokens.COLOR_0012071F, DesignTokens.COLOR_5912071F, DesignTokens.COLOR_CC12071F}));
            FrameLayout.LayoutParams fslp = new FrameLayout.LayoutParams(
                    MATCH, Math.round(getResources().getDisplayMetrics().heightPixels * 0.55f),
                    Gravity.BOTTOM);
            root.addView(floatScrim, fslp);
            root.addView(browseScroll, new FrameLayout.LayoutParams(MATCH, MATCH));
            browseScroll.addView(col, new ScrollView.LayoutParams(MATCH, WRAP));
            View heroSpacer = new View(this);
            heroSpacer.setFocusable(false);
            int screenH = getResources().getDisplayMetrics().heightPixels;
            col.addView(heroSpacer, new LinearLayout.LayoutParams(MATCH,
                    Math.round(screenH * TopBarPolicy.MINI_HERO_SHARE)));
        } else {
            root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));
        }

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        // Fixed height + padding so icons stay inside the bar and never ride up above search.
        bar.setMinimumHeight(dp(tv ? 56 : 56));
        bar.setPadding(dp(tv ? 14 : 10), dp(tv ? 10 : 8), dp(tv ? 14 : 10), dp(tv ? 10 : 8));
        bar.setClipChildren(true);
        bar.setClipToPadding(true);
        TextView title = Theme.text(this, getString(tv ? titleRes()
                : "series".equals(mode) ? R.string.phone_nav_series
                : "movies".equals(mode) ? R.string.phone_nav_movies
                : titleRes()), tv ? 30 : 22, Theme.ACCENT_SOFT, true); // page title gold
                int hintRes = "movies".equals(mode) ? R.string.search_movies
                : "series".equals(mode) ? R.string.search_series : R.string.search_hint;
        search = Theme.field(this, getString(hintRes), Theme.INPUT_TEXT);
        if (tv) {
            // On TV the inline field stole first focus and popped the IME: tap opens
            // the unified search screen instead (same pattern as Home).
            search.setFocusable(false);
            search.setCursorVisible(false);
            search.setOnClickListener(v -> { Intent si = new Intent(BrowseActivity.this, SearchActivity.class); si.putExtra("mode", mode); startActivity(si); }); // scoped: movies search from Movies
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(tv ? 300 : (portrait ? 150 : 240)), WRAP);
        slp.setMarginStart(dp(10));
        bar.addView(search, slp);
        // Profile icon: physical top-right beside search (RTL: added first),
        // TV and phone alike (owner order 2026-12-15).
        bar.removeView(search);
        accountHub = AppNav.accountHub(this);
        bar.addView(accountHub, new LinearLayout.LayoutParams(WRAP, WRAP));
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(tv ? dp(260) : 0, WRAP, tv ? 0f : 1f);
        slp2.setMarginStart(dp(10));
        bar.addView(search, slp2);
        title.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(16), 0, dp(16), 0);
        if (tv) bar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        else { title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); col.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP)); }
        if (!tv) col.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (!tv && vodMode) {
            // Phone Movies/Series Hero (field defect 2026-12-20: no
            // hero existed on phone at all, fullHero was TV-only).
            // In-flow above chips/grid so touch reaches it: tap opens
            // the title, horizontal swipe cycles featured titles,
            // vertical swipe scrolls the poster grid below.
            miniHero = new MiniHeroView(this);
            int heroH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.44f);
            LinearLayout.LayoutParams mhlp = new LinearLayout.LayoutParams(MATCH, heroH);
            mhlp.topMargin = dp(10);
            col.addView(miniHero, mhlp);
            final float[] down = new float[2];
            final long[] downMs = new long[1];
            miniHero.setOnTouchListener((v, ev) -> {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    down[0] = ev.getX(); down[1] = ev.getY();
                    downMs[0] = ev.getEventTime();
                    return true;
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    float dy = ev.getY() - down[1];
                    if (Math.abs(dy) > dp(24) && grid != null) {
                        grid.scrollBy(0, (int) -dy);
                        down[1] = ev.getY();
                    }
                    return true;
                }
                if (act == MotionEvent.ACTION_UP) {
                    float dx = ev.getX() - down[0], dy = ev.getY() - down[1];
                    if (Math.abs(dx) > dp(56) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        boolean forward = UiAdaptive.isRtl(this) ? dx > 0 : dx < 0;
                        cyclePhoneHero(forward ? 1 : -1);
                    } else if (Math.abs(dx) < dp(16) && Math.abs(dy) < dp(16)
                            && ev.getEventTime() - downMs[0] < 400) {
                        openPhoneHero();
                    }
                    return true;
                }
                return true;
            });
        }
        // TV: sections/search/R live in the top bar; no duplicate header.

        heroArt = null;

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                cancelPendingFocus();
                if (miniHero != null)
                    miniHero.setVisibility(ed.toString().trim().isEmpty()
                            ? View.VISIBLE : View.GONE);
                cancelDelayed(filterTask);
                postDelayed(filterTask, 220);
                if (ThinClient.active()) ThinClient.fetchSearch(ed.toString(),
                        () -> h.post(() -> scheduleFilter(false)));
            }
        });

        HorizontalScrollView hs = new HorizontalScrollView(this);
        chipScroll = hs;
        hs.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(hs);
        if (tv) hs.setPadding(dp(48), dp(8), dp(48), dp(6)); // bottom room for scaled chip
        if (fullHero) hs.setBackground(null); // chips float over Hero (owner 2026-12-26)
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(chipRow);
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hslp.topMargin = dp(6);
        col.addView(hs, hslp);

        // Sort pills: default catalogue order / name / quality.
        LinearLayout sortRow = new LinearLayout(this);
        sortRowView = sortRow;
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setGravity(Gravity.CENTER_VERTICAL);
        if (tv) sortRow.setPadding(dp(48), 0, dp(48), 0);
        if (fullHero) sortRow.setBackground(null); // sort floats over Hero
        TextView sortLabel = Theme.text(this, getString(R.string.sort_label) + ":", 12, Theme.MUTED, false);
        if (fullHero) sortLabel.setShadowLayer(dp(4), 0, dp(1), DesignTokens.COLOR_CC12071F); // legible over Hero
        sortRow.addView(sortLabel);
        sortPills = new TextView[3];
        int[] sortRes = {R.string.sort_default, R.string.sort_name, R.string.sort_quality};
        for (int i = 0; i < 3; i++) {
            final int m = i;
            TextView p = Theme.pill(this, getString(sortRes[i]), false);
            p.setTextSize(11);
            p.setPadding(dp(12), dp(5), dp(12), dp(5));
            p.setOnKeyListener((v, keyCode, e) -> {
                if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                        && keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    gridEntryPos = Math.max(0,
                            Math.min(lastGridPos, shown.size() - 1));
                    focusGridNow(); return true; // Down enters grid
                }
                return false;
            });
            p.setOnClickListener(v -> {
                cancelPendingFocus();
                sortMode = m;
                refreshSortPills();
                applyFilter();
            });
            sortPills[i] = p;
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(WRAP, WRAP);
            plp.setMarginStart(dp(8));
            sortRow.addView(p, plp);
        }
        refreshSortPills();
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        srlp.topMargin = dp(6);
        col.addView(sortRow, srlp);

        // Count lives at the end of the sort row: one less header row
        // above the single visible poster row on TV.
        countText = Theme.text(this, "", 12, Theme.MUTED, false);
        countText.setGravity(Gravity.END);
        if (fullHero) countText.setShadowLayer(dp(4), 0, dp(1), DesignTokens.COLOR_CC12071F);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        clp.setMarginStart(dp(12));
        sortRow.addView(countText, clp);

        grid = new RecyclerView(this);
        lm = new GridLayoutManager(this, UiAdaptive.posterColumns(this));
        grid.setLayoutManager(lm);
        adapter = new PosterAdapter();
        grid.setAdapter(adapter);
        grid.setItemAnimator(null);
        grid.setItemViewCacheSize(24);
        grid.setHasFixedSize(true);
        // TV Movies/Series: clip to the grid bounds so the next row
        // can never peek in; padding is the focused poster's
        // scale/shadow headroom. Other modes keep free overflow.
        grid.setClipChildren(fullHero); grid.setClipToPadding(false);
        if (fullHero) grid.setBackground(null); // posters float over Hero
        grid.setPadding(dp(tv ? 48 : 14), dp(14), dp(tv ? 48 : 14), dp(22));
        if (fullHero) {
            // Exactly ONE visible poster row (owner 2026-12-17):
            // initial height from the known screen width so even the
            // first frame shows one row; sizeOneRowGrid then derives
            // it from the real laid-out cell width.
            int initH = dp(BrowseFocusPolicy.oneRowGridHeightDp(
                    getResources().getConfiguration().screenWidthDp, 48,
                    Math.max(1, lm.getSpanCount())));
            col.addView(grid, new LinearLayout.LayoutParams(MATCH, initH));
            grid.addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or2, ob) -> {
                if (r - l != or2 - ol) grid.post(this::sizeOneRowGrid);
            });
            grid.post(this::sizeOneRowGrid);
        } else {
            col.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        }

        grid.getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            if (newF == null) return;
            View child = newF;
            while (child != null && child.getParent() != grid)
                child = child.getParent() instanceof View ? (View) child.getParent() : null;
            if (child == null) return;
            RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
            if (vh != null) onPosterFocused(vh.getBindingAdapterPosition());
        });
        stateView = new ScreenStateView(this);
        FrameLayout.LayoutParams stlp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER);
        stlp.topMargin = dp(70);
        stlp.setMarginStart(dp(32));
        stlp.setMarginEnd(dp(32));
        root.addView(stateView, stlp);
        skeleton = new SkeletonGrid(this);
        // One poster row where the grid row sits (bottom zone), aligned
        // with the grid padding — never over the Hero (owner one-row rule).
        FrameLayout.LayoutParams sklp =
                new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        sklp.bottomMargin = dp(22);
        sklp.setMarginStart(dp(tv ? 48 : 14));
        sklp.setMarginEnd(dp(tv ? 48 : 14));
        root.addView(skeleton, sklp);
        String active = "series".equals(mode) ? AppNav.TAB_SERIES
                : "movies".equals(mode) ? AppNav.TAB_MOVIES
                : "fav".equals(mode) ? AppNav.TAB_FAV : "";
        boolean vod = "movies".equals(mode) || "series".equals(mode);
        return AppNav.wrap(this, root, active, tv && vod, mode);
    }

    private static boolean isDescendantOf(View v, View ancestor) {
        for (View cur = v; cur != null;
             cur = cur.getParent() instanceof View ? (View) cur.getParent() : null)
            if (cur == ancestor) return true;
        return false;
    }

    /** True while focus sits in chips/sort/grid below the Hero fold. */
    private boolean focusInBrowseContent() {
        View f = getCurrentFocus();
        if (f == null) return false;
        return (grid != null && isDescendantOf(f, grid))
                || (chipRow != null && isDescendantOf(f, chipRow))
                || (sortRowView != null && isDescendantOf(f, sortRowView));
    }

    /** Scroll the content (bar/chips/sort/poster row) into view.
     *  Field defect 2026-12-21: focus entered the grid below the
     *  100%-hero fold while the ScrollView stayed at the Hero, so
     *  lists never appeared although switching changed the title. */
    private void scrollContentIntoView() {
        if (!fullHero || browseScroll == null) return;
        int contentTop = Math.round(getResources().getDisplayMetrics()
                .heightPixels * TopBarPolicy.MINI_HERO_SHARE);
        if (browseScroll.getScrollY() < contentTop - dp(40))
            browseScroll.smoothScrollTo(0, contentTop);
    }

    private final Runnable scrollSnap = () -> {
        if (!fullHero || browseScroll == null) return;
        int y = browseScroll.getScrollY();
        int contentTop = Math.round(getResources().getDisplayMetrics()
                .heightPixels * TopBarPolicy.MINI_HERO_SHARE);
        // Snap to Hero or to content: never rest mid-scroll with
        // sliced posters / second row peeking, and NEVER snap
        // focused content back under the Hero (2026-12-21).
        int target = PerfPolicy.snapTarget(y, contentTop, dp(40),
                focusInBrowseContent());
        if (target >= 0 && target != y)
            browseScroll.smoothScrollTo(0, target);
    };

    private void scheduleScrollSnap() {
        cancelDelayed(scrollSnap);
        postDelayed(scrollSnap, 220);
    }

    /** Up from chips/sort (above the grid) restores the full Hero. */
    public boolean tryReturnToHero() {
        if (!fullHero || browseScroll == null) return false;
        View f = getCurrentFocus();
        // Only the topmost content row (categories) returns to the
        // Hero; sort Up steps to categories, grid Up to sort.
        if (f == null || (grid != null && isDescendantOf(f, grid))
                || (sortRowView != null && isDescendantOf(f, sortRowView)))
            return false;
        if (browseScroll.getScrollY() <= 0) return false;
        browseScroll.smoothScrollTo(0, 0);
        return true;
    }

    /** Back from deep scroll returns to the Hero before leaving. */
    public boolean tryBackScrollTop() {
        if (!fullHero || browseScroll == null) return false;
        if (browseScroll.getScrollY() <= 0) return false;
        browseScroll.smoothScrollTo(0, 0);
        return true;
    }

    static boolean inMode(String mode, Channel c) {
        if ("fav".equals(mode)) return StoreFavourites.isFav(c);
        if ("movies".equals(mode)) return c.kind() == Channel.KIND_MOVIE;
        if ("series".equals(mode)) return c.kind() == Channel.KIND_SERIES;
        if ("live".equals(mode)) return c.kind() == Channel.KIND_LIVE;
        return true;
    }

    // Built Movies/Series channel lists cached across opens (rebuilding
    // 35k/71k Channel objects + classification on every open was seconds).
    private static List<Channel> xtCacheMovies, xtCacheSeries;
    private static List<Channel> shownCacheMovies, shownCacheSeries;
    private static Object shownCacheKeyMovies, shownCacheKeySeries;
    private static Map<String, Integer> countsCacheMovies, countsCacheSeries;
    private static Object xtCacheKeyMovies, xtCacheKeySeries;

    /**
     * Release the cross-open list caches (AUDIT-1, 2026-12-28).
     *
     * onDestroy used to say these lists are "released under memory pressure
     * in ItpvApp.onTrimMemory instead" — but they are private statics of
     * this class with no clearing path, and onTrimMemory only reassigned
     * XtreamCatalog.vod/series. The independently-built ArrayLists held
     * here (35k movies / 71k series Channel objects) survived anyway, which
     * is exactly the RSS climb the field test measured (215 -> 339 MB).
     *
     * Keys are cleared too so the next open rebuilds instead of trusting a
     * stale identity against a list object that may have been replaced.
     * Cheap to call; the cost of a miss is one rebuild, which is what the
     * user paid before this cache existed.
     */
    public static void clearListCaches() {
        xtCacheMovies = null; xtCacheSeries = null;
        shownCacheMovies = null; shownCacheSeries = null;
        countsCacheMovies = null; countsCacheSeries = null;
        xtCacheKeyMovies = null; xtCacheKeySeries = null;
        shownCacheKeyMovies = null; shownCacheKeySeries = null;
    }

    /** Live entry count held by the list caches, for diagnostics. */
    public static int listCacheSize() {
        int n = 0;
        if (xtCacheMovies != null) n += xtCacheMovies.size();
        if (xtCacheSeries != null) n += xtCacheSeries.size();
        if (shownCacheMovies != null) n += shownCacheMovies.size();
        if (shownCacheSeries != null) n += shownCacheSeries.size();
        return n;
    }

    private void buildXtreamChannels() {
        boolean movies = "movies".equals(mode);
        Object key = movies ? (Object) XtreamCatalog.vodItems() : (Object) XtreamCatalog.seriesItems();
        List<Channel> cached = movies ? xtCacheMovies : xtCacheSeries;
        Object cachedKey = movies ? xtCacheKeyMovies : xtCacheKeySeries;
        if (cached != null && cachedKey == key && !cached.isEmpty()) {
            xtBatch = cached;
            Guard.log(Level.INFO, "browse", "xtream " + mode + ": " + cached.size() + " items (cached)");
            return;
        }
        ArrayList<Channel> out = new ArrayList<>();
        // v1.154: merged from EVERY enabled Xtream source; each
        // item carries its own prefix/source label/category.
        boolean hideAdult = StoreSettings.settingInt("hideadult", Distribution.adultFilterDefault()) == 1;
        if ("movies".equals(mode)) {
            for (XtreamCatalog.VodItem it : XtreamCatalog.vodItems()) {
                Channel c = XtreamCatalog.channelFor(it);
                if (hideAdult && !it.allowAdult
                        && ContentFilter.isAdult(c)) continue;
                if (Channel.looksLive(it.name, c.group)) continue;
                out.add(c);
            }
        } else {
            for (XtreamCatalog.SeriesItem it : XtreamCatalog.seriesItems()) {
                Channel c = XtreamCatalog.channelFor(it);
                if (hideAdult && !it.allowAdult
                        && ContentFilter.isAdult(c)) continue;
                out.add(c);
            }
        }
        // v1.154: M3U/playlist movie+series rows from the catalogue
        // DB join the Xtream merge (previously excluded whenever an
        // Xtream batch existed, so those sources were never invoked
        // in browse). Enabled labels only; URL-deduped.
        try {
            int kind = "movies".equals(mode)
                    ? Channel.KIND_MOVIE : Channel.KIND_SERIES;
            java.util.Set<String> urls = new java.util.HashSet<>();
            for (Channel c : out)
                if (c.url != null && !c.url.isEmpty()) urls.add(c.url);
            java.util.Set<String> labels =
                    CatalogHealth.enabledSourceLabels();
            int addedDb = 0;
            for (Channel c : CatalogPublish.dbPageByKind(kind, 60000)) {
                if (out.size() >= 180000) break;
                if (c.url != null && !c.url.isEmpty()
                        && !urls.add(c.url)) continue;
                if (!CatalogDb.labelPublishable(c.sourceName, labels,
                        Store.sourcesUnreadable())) continue;
                if (hideAdult && ContentFilter.isAdult(c)) continue;
                out.add(c); addedDb++;
            }
            dev.layali.tv.guard.Guard.log(dev.layali.tv.guard.Level.INFO,
                    "browse", mode + " merged total=" + out.size()
                    + " dbRowsAdded=" + addedDb);
        } catch (Throwable ignored) { /* DB optional */ }
        xtBatch = out.isEmpty() ? null : out; // failed/expired VOD fetch falls back to playlist items
        if (xtBatch != null) {
            if (movies) { xtCacheMovies = xtBatch; xtCacheKeyMovies = key; }
            else { xtCacheSeries = xtBatch; xtCacheKeySeries = key; }
        }
        Guard.log(Level.INFO, "browse", "xtream " + mode + ": " + out.size() + " items");
    }

    private List<Channel> baseFiltered() {
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<Channel> out = new ArrayList<>();
        List<Channel> src = (xtreamMode && xtBatch != null) ? xtBatch : Catalog.get().all();
        String stremioPrefix = null;
        try {
            Source act = StoreSources.loadSource();
            if (act != null && act.type == Source.STREMIO) {
                stremioPrefix = "movies".equals(mode) ? "stremio://movie/" : "series".equals(mode) ? "stremio://series/" : null;
            }
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        for (Channel c : src) {
            if (xtreamMode && xtBatch != null) {
                if (!q.isEmpty() && !c.lname.contains(q)) continue;
                out.add(c);
                continue;
            }
            if (stremioPrefix != null) {
                if (c.url == null || !c.url.startsWith(stremioPrefix)) continue;
                if (!q.isEmpty() && !c.lname.contains(q)) continue;
                out.add(c);
                continue;
            }
            if (!inMode(mode, c)) continue;
            if (!q.isEmpty() && !c.lname.contains(q)) continue;
            out.add(c);
        }
        return out;
    }

    @Override public void onCatalog(Catalog.State s, String msg, int count) {
        if (s == Catalog.State.READY) {
            // hideLoading on READY (spinner + card), unless the
            // Xtream VOD/series load is still the thing being
            // waited on and nothing is shown yet.
            if (!shown.isEmpty() || !xtreamMode || xtBuilt) hideLoading();
            else showLoading();
            // Xtream mode: the loadVod/loadSeries callback runs the one scan;
            // scanning the whole playlist catalogue here first doubled the
            // Series open time (71k items, measured >12s).
            if (!xtreamMode || xtBuilt) buildChips();
            focusFirstGrid();
        } else if (s == Catalog.State.LOADING) {
            // Background reloads must not cover a grid that already has titles.
            if (shown.isEmpty()) showLoading();
        } else if (s == Catalog.State.ERROR) {
            if (!shown.isEmpty()) {
                hideLoading(); // grid keeps its titles, no card
            } else if (xtreamMode && !xtBuilt) {
                showLoading(); // catalogue error != VOD load failed yet
            } else {
                hideLoading(); // spinner stops before the error card
                stateView.showError(getString(R.string.state_error, msg),
                        this::retryCatalog, true);
            }
        } else if (s == Catalog.State.EMPTY) {
            if (!shown.isEmpty()) {
                hideLoading();
            } else if (xtreamMode && !xtBuilt) {
                showLoading();
            } else {
                hideLoading();
                stateView.showEmpty(getString(R.string.browse_empty),
                        this::retryCatalog, true);
            }
        }
    }

    private void buildChips() { scheduleFilter(true); }

    /** All heavy filtering/counting off the main thread (Series open frame
     *  was 1.1-1.7s on UI thread). Generation token drops stale results. */
    private void scheduleFilter(final boolean rebuildChips) {
        if (filterRunning && rebuildChips) return;
        // v1.109 repeated-rebuild guard: catalogue READY fires per
        // source publish, and each one used to rescan/rededupe/copy
        // the same ~38k movies (perf_2.txt fullContent at pressAge
        // 5s/19s/22s/24s in one session). Same change key + full
        // content already shown = identical output: skip the pass.
        // Chips are part of the key contract: a chips rebuild is
        // only skipped when chips were already built for this key.
        final String q0 = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        final List<Channel> srcPeek = (xtreamMode && xtBatch != null)
                ? xtBatch : Catalog.get().all();
        final String key0 = PerfPolicy.filterKey(mode, q0, curGroup,
                sortMode, StoreSettings.hideUnavailable(),
                CatalogAlternatives.adultFilterEnabled(),
                CatalogHealth.disconnectedLabels().keySet().hashCode(),
                Catalog.get().generation(),
                System.identityHashCode(srcPeek), srcPeek.size(),
                "fav".equals(mode) ? StoreFavourites.favouritesStamp() : 0L);
        if (PerfPolicy.sameFilter(lastFilterKey, key0, fullShown)
                && (!rebuildChips || chipsBuiltForKey)) {
            perfLog(mode + " fullContentSkipped items=" + shown.size()
                    + " window=" + window);
            return;
        }
        filterRunning = true;
        final int gen = ++filterGen;
        final int mGen = modeGen;
        final String q = q0;
        final String group = curGroup;
        final int sort = sortMode;
        final long scanStartMs = android.os.SystemClock.elapsedRealtime();
        bg.execute(() -> {
            // Leaving mode's task: its side effects (buildXtreamChannels
            // reading the new mode field, shownCache writes) must not
            // land in the entering mode. filterRunning is owned by
            // the entering mode's pass by now; do not clear it here.
            if (mGen != modeGen) return;
            if (xtreamMode && !xtBuilt) {
                buildXtreamChannels();
                if (mGen == modeGen) xtBuilt = true;
            }
            if (xtreamMode && xtBatch != null && !fullShown && !instantShown) {
                final java.util.List<Channel> page =
                        new ArrayList<>(xtBatch.subList(0, Math.min(72, xtBatch.size())));
                h.post(() -> {
                    if (mGen == modeGen && !fullShown && !isFinishing()) {
                        shown = page;
                        window = PerfPolicy.initialWindow(shown.size());
                        notifyGridPreservingFocus();
                        hideLoading();
                        long pressAge = AppNav.lastPressMs == 0 ? -1
                                : android.os.SystemClock.elapsedRealtime() - AppNav.lastPressMs;
                        perfLog(mode + " firstPageBg pressAgeMs=" + pressAge);
                    }
                });
            }
            boolean hideBad = StoreSettings.hideUnavailable();
            java.util.Set<String> disc = CatalogHealth.disconnectedLabels().keySet();
            java.util.Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            ArrayList<Channel> base = new ArrayList<>();
            List<Channel> src = (xtreamMode && xtBatch != null) ? xtBatch : Catalog.get().all();
            String stremioPrefix = null;
            try {
                Source act = StoreSources.loadSource();
                if (act != null && act.type == Source.STREMIO)
                    stremioPrefix = "movies".equals(mode) ? "stremio://movie/"
                            : "series".equals(mode) ? "stremio://series/" : null;
            } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
            boolean defaultViewPre = group == null && q.isEmpty() && sort == 0 && xtBatch != null;
            List<Channel> preCached = "movies".equals(mode) ? shownCacheMovies : shownCacheSeries;
            Object preKey = "movies".equals(mode) ? shownCacheKeyMovies : shownCacheKeySeries;
            Map<String, Integer> preCounts = "movies".equals(mode) ? countsCacheMovies : countsCacheSeries;
            Map<String, Integer> counts = new HashMap<>();
            ArrayList<Channel> preBase = null;
            if (defaultViewPre && preCached != null && preKey == xtBatch && preCounts != null) {
                // Whole default view cached: skip the 34k/71k scan entirely.
                counts = new HashMap<>(preCounts);
                preBase = new ArrayList<>(preCached);
            }
            for (Channel c : preBase != null ? Collections.<Channel>emptyList() : src) {
                if (xtreamMode && xtBatch != null) {
                    // already mode-filtered
                } else if (stremioPrefix != null) {
                    if (c.url == null || !c.url.startsWith(stremioPrefix)) continue;
                } else if (!inMode(mode, c)) continue;
                if (!c.group.isEmpty()) {
                    Integer n = counts.get(c.group);
                    counts.put(c.group, n == null ? 1 : n + 1);
                }
                if (!q.isEmpty() && !c.lname.contains(q)) continue;
                if (adultOn && CatalogAlternatives.isAdultBlocked(c, adultAllowed, true)) continue;
                if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                if (group != null && !group.equals(c.group)) continue;
                base.add(c);
            }
            if (preBase != null) base = preBase;
            boolean defaultView = group == null && q.isEmpty() && sort == 0 && xtBatch != null;
            Object shownKey = xtBatch;
            List<Channel> shownCached = "movies".equals(mode) ? shownCacheMovies : shownCacheSeries;
            Object shownCachedKey = "movies".equals(mode) ? shownCacheKeyMovies : shownCacheKeySeries;
            if (defaultView && shownCached != null && shownCachedKey == shownKey) {
                base = new ArrayList<>(shownCached);
            } else {
                base = dedupeByTitle(base);
                if (defaultView) {
                    if ("movies".equals(mode)) { shownCacheMovies = base; shownCacheKeyMovies = shownKey; countsCacheMovies = new HashMap<>(counts); }
                    else { shownCacheSeries = base; shownCacheKeySeries = shownKey; countsCacheSeries = new HashMap<>(counts); }
                    base = new ArrayList<>(base);
                }
            }
            if (sort == 1) Collections.sort(base, (a, b) -> a.name.compareToIgnoreCase(b.name));
            else if (sort == 2) Collections.sort(base, (a, b) -> {
                int d = qualityRank(b.name) - qualityRank(a.name);
                return d != 0 ? d : a.name.compareToIgnoreCase(b.name);
            });
            ArrayList<String> groups = new ArrayList<>(counts.keySet());
            final Map<String, Integer> countsFinal = counts;
            Collections.sort(groups, (a, b) -> {
                int d = countsFinal.get(b) - countsFinal.get(a);
                return d != 0 ? d : a.compareToIgnoreCase(b);
            });
            final ArrayList<Channel> out = base;
            h.post(() -> {
                filterRunning = false;
                if (gen != filterGen || isFinishing()) return;
                disconnectedLabels = disc;
                shown = out;
                fullShown = true;
                lastFilterKey = key0;
                if (rebuildChips) chipsBuiltForKey = true;
                // Paged window: keep the viewer's place when the
                // result set is the same size class, else first page.
                window = PerfPolicy.windowCovering(
                        Math.min(window, out.size()), out.size(),
                        Math.max(0, restorePos));
                if (window <= 0) window = PerfPolicy.initialWindow(out.size());
                notifyGridPreservingFocus();
                int countRes = "movies".equals(mode) ? R.string.count_movies
                        : "series".equals(mode) ? R.string.count_series : R.string.count_channels;
                countText.setText(getString(countRes, out.size()));
                long pressAge = AppNav.lastPressMs == 0 ? -1
                        : android.os.SystemClock.elapsedRealtime() - AppNav.lastPressMs;
                perfLog( mode + " fullContent pressAgeMs=" + pressAge
                        + " scanMs=" + (android.os.SystemClock.elapsedRealtime() - scanStartMs)
                        + " items=" + out.size() + " window=" + window);
                if (rebuildChips) {
                    // Preserve focused chip + strip scroll across the
                    // rebuild (unless a category choice is landing
                    // focus in the grid instead).
                    View focusedChip = getCurrentFocus();
                    String focusGroup = null;
                    boolean hadChipFocus = false;
                    if (!pendingGridFocus && focusedChip != null
                            && chipRow != null
                            && isDescendantOf(focusedChip, chipRow)) {
                        int at = chipViews.indexOf(focusedChip);
                        if (at >= 0 && at < chipGroups.size()) {
                            hadChipFocus = true;
                            focusGroup = chipGroups.get(at);
                        }
                    }
                    final String chipFocusGroup = focusGroup;
                    final boolean[] chipFocusPending = {hadChipFocus};
                    final int chipX = chipScroll == null
                            || chipViews.isEmpty() ? -1
                            : chipScroll.getScrollX();
                    chipRow.removeAllViews(); chipViews.clear(); chipGroups.clear();
                    addChip(getString(R.string.chip_all), null);
                    // Chunked: hundreds of category pills must not block
                    // the first grid frame (regression root cause).
                    // Generation-guarded: stale chunks must not append
                    // duplicate chips into a newer rebuild.
                    final int[] next = {0};
                    Runnable chunk = new Runnable() {
                        @Override public void run() {
                            if (gen != filterGen || isFinishing()) return;
                            int end = Math.min(groups.size(), next[0] + 24);
                            for (int i = next[0]; i < end; i++) addChip(CategoryLabels.display(BrowseActivity.this, groups.get(i)), groups.get(i));
                            next[0] = end;
                            refreshChips();
                            if (chipFocusPending[0]) {
                                View now = getCurrentFocus();
                                // Restore only a focus the rebuild
                                // actually dropped. Focus sitting in
                                // sort/grid/top bar is the viewer
                                // having moved during the chunked
                                // rebuild: never steal it back.
                                if (now == null) {
                                    for (int i = 0; i < chipGroups.size(); i++) {
                                        String g = chipGroups.get(i);
                                        boolean match = chipFocusGroup == null
                                                ? g == null
                                                : chipFocusGroup.equals(g);
                                        if (match && chipViews.get(i)
                                                .requestFocus()) {
                                            chipFocusPending[0] = false;
                                            break;
                                        }
                                    }
                                } else chipFocusPending[0] = false;
                            }
                            if (next[0] < groups.size()) postDelayed(this, 16);
                            else if (chipScroll != null && chipX >= 0
                                    && !chipFocusPending[0]) {
                                final int fGen = focusGen;
                                chipScroll.post(() -> {
                                    if (fGen == focusGen
                                            && gen == filterGen)
                                        chipScroll.scrollTo(chipX, 0);
                                });
                            }
                        }
                    };
                    chunk.run();
                }
                updateSectionHero(out);
                hideLoading();
                if (!out.isEmpty()) {
                    // Self-heal: if nothing holds focus (slow load / data reset),
                    // land in the grid so the remote always has a home.
                    if (pendingGridFocus || (!fullHero && (!focusedOnce || getCurrentFocus() == null))) {
                        final int fGen = focusGen;
                        final View focusAtSchedule = getCurrentFocus();
                        postDelayed(grid, () -> {
                            // Generation + position + focus-capture
                            // guards, no bypass (audit 2026-12-24):
                            // the old "gen match OR pendingGridFocus"
                            // heal stole focus after the viewer had
                            // moved inside the grid. A landing in
                            // flight owns focus; focus already on a
                            // poster needs no heal; focus that moved
                            // to a different view (e.g. Up to the top
                            // bar, which does not bump focusGen) is
                            // the viewer's newer intent.
                            if (fGen != focusGen) return;
                            if (pendingGridPos >= 0) return;
                            if (focusedGridPos() >= 0) {
                                pendingGridFocus = false;
                                return;
                            }
                            View now = getCurrentFocus();
                            if (now != null && now != focusAtSchedule)
                                return;
                            if (pendingGridFocus
                                    || now == null
                                    || !focusedOnce)
                                focusGridNow();
                        }, 140);
                    }
                } else if (Catalog.get().state() == Catalog.State.READY && !xtreamMode) {
                    // Empty result: Retry refreshes, but do not steal
                    // focus from chips/search unless nothing holds it.
                    stateView.showEmpty(getString(R.string.browse_empty),
                            this::retryCatalog, getCurrentFocus() == null);
                } else if (out.isEmpty() && xtreamMode && xtBuilt) {
                    stateView.showEmpty(getString(R.string.browse_empty),
                            this::retryCatalog, getCurrentFocus() == null);
                }
            });
        });
    }

    /** Same film in several qualities = one poster (best quality kept).
     *  Key: title stripped of quality/year tokens. Movies/series only. */
    private ArrayList<Channel> dedupeByTitle(ArrayList<Channel> in) {
        if (!"movies".equals(mode) && !"series".equals(mode)) return in;
        java.util.LinkedHashMap<String, Channel> best = new java.util.LinkedHashMap<>();
        for (Channel c : in) {
            String key = PerfPolicy.titleKey(c.name);
            if (key.isEmpty()) { best.put("x" + best.size(), c); continue; }
            Channel cur = best.get(key);
            if (cur == null || qualityRank(c.name) > qualityRank(cur.name)) best.put(key, c);
        }
        return new ArrayList<>(best.values());
    }

    private void addChip(String label, String group) {
        // v1.146: no silent empty category pills (owner photo).
        if (group != null && (label == null || label.trim().isEmpty())) return;
        TextView tv = Theme.pill(this, label, false);
        tv.setTextSize(13);
        final String g = group;
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancelPendingFocus(); curGroup = g; refreshChips(); gridEntryPos = 0; lastGridPos = 0; pendingGridFocus = true; applyFilter();
                if (ThinClient.active()) ThinClient.fetchBrowse(
                        "movies".equals(mode) ? "movie" : "series", g, null,
                        () -> h.post(() -> scheduleFilter(true))); }
        }); // choosing a category lands focus in the grid (owner complaint)
        tv.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                focusSortPill(); return true; // Down steps to sort, then grid
            }
            return false;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(8));
        chipRow.addView(tv, lp);
        chipViews.add(tv);
        chipGroups.add(g);
    }

    private void refreshChips() {
        for (int i = 0; i < chipViews.size(); i++) {
            String g = chipGroups.get(i);
            boolean sel = g == null ? curGroup == null : g.equals(curGroup);
            Theme.setPillActive(chipViews.get(i), sel);
        }
    }

    private void refreshSortPills() {
        if (sortPills == null) return;
        for (int i = 0; i < sortPills.length; i++) {
            if (sortPills[i] != null) Theme.setPillActive(sortPills[i], i == sortMode);
        }
    }

    private static int qualityRank(String name) {
        String q = Theme.qualityBadge(name);
        if (q.equals("4K")) return 4;
        if (q.equals("FHD")) return 3;
        if (q.equals("HD")) return 2;
        if (q.equals("SD")) return 1;
        return 0;
    }

    private void sortShown(List<Channel> list) {
        if (sortMode == 1) {
            Collections.sort(list, (a, b) -> a.name.compareToIgnoreCase(b.name));
        } else if (sortMode == 2) {
            Collections.sort(list, (a, b) -> {
                int d = qualityRank(b.name) - qualityRank(a.name);
                return d != 0 ? d : a.name.compareToIgnoreCase(b.name);
            });
        }
    }

    /** Mini Hero featured = first eligible title of the current category. */
    private void updateSectionHero(List<Channel> list) {
        if (miniHero == null) return;
        Channel pick = null;
        // Instant VOD items carry no group/url, so kind() reads LIVE;
        // this page's mode is the authority for eligibility here.
        int modeKind = "series".equals(mode) ? Channel.KIND_SERIES : Channel.KIND_MOVIE;
        boolean ar = UiAdaptive.isRtl(this);
        // Prefer a title whose real TMDB backdrop is already known, so
        // the mini scene is drawn immediately, not purple-then-maybe.
        if (list != null) {
            int scanned = 0;
            for (Channel c : list) {
                if (++scanned > 24) break;
                TmdbClient.Meta m = TmdbClient.cachedAs(c, modeKind, ar);
                if (HeroPolicy.featuredGate(modeKind, TmdbPolicy.cleanTitle(c.name),
                        m.found ? m.backdrop : "")) { pick = c; break; }
            }
        }
        if (pick == null && list != null) for (Channel c : list) {
            if (HeroPolicy.eligible(modeKind, TmdbPolicy.cleanTitle(c.name), c.logo)) {
                pick = c; break;
            }
        }
        if (pick == null && list != null) for (Channel c : list) {
            // Never an empty purple band: title/meta over the gradient
            // when no item carries artwork (series covers can be empty).
            if (TmdbPolicy.cleanTitle(c.name).length() >= 2) { pick = c; break; }
        }
        if (pick != null) bindMiniHero(pick);
        else miniHero.bind("", getString(titleRes()), "", "", "");
    }

    private void bindMiniHero(final Channel c) {
        if (miniHero == null || c == null) return;
        heroChannel = c;
        boolean ar = UiAdaptive.isRtl(this);
        // Page mode is the authoritative kind (instant items read LIVE).
        final int modeKind = "series".equals(mode)
                ? Channel.KIND_SERIES : Channel.KIND_MOVIE;
        TmdbClient.Meta meta = TmdbClient.cachedAs(c, modeKind, ar);
        StringBuilder ml = new StringBuilder();
        String rating = meta.found && !meta.rating.isEmpty() ? meta.rating : c.rating;
        if (rating != null && !rating.isEmpty() && !"0".equals(rating))
            ml.append("\u2605 ").append(rating);
        String year = meta.found && !meta.year.isEmpty() ? meta.year : Channel.yearOf(c.name);
        if (!year.isEmpty()) {
            if (ml.length() > 0) ml.append("  \u00B7  ");
            ml.append(year);
        }
        String qb = Theme.qualityBadge(c.name);
        if (!qb.isEmpty()) {
            if (ml.length() > 0) ml.append("  \u00B7  ");
            ml.append(qb);
        }
        if (meta.found && !meta.genres.isEmpty()) {
            if (ml.length() > 0) ml.append("  \u00B7  ");
            ml.append(meta.genres);
        }
        String group = HeroPolicy.cleanGroup(c.group, year);
        if (!group.isEmpty()) {
            if (ml.length() > 0) ml.append("  \u00B7  ");
            ml.append(CategoryLabels.display(this, group));
        }
        String heading = meta.found && !meta.title.isEmpty()
                ? meta.title : TmdbPolicy.cleanTitle(c.name);
        boolean realBackdrop = meta.found && !meta.backdrop.isEmpty();
        // Unvetted provider artwork never fills the Hero screen
        // (field defect: swimwear backdrop); TMDB-vetted art only.
        String art = realBackdrop ? meta.backdrop
                : meta.found && !meta.poster.isEmpty() ? meta.poster : "";
        miniHero.bind(c.key(), heading, ml.toString(),
                meta.found ? HeroPolicy.truncateWords(meta.overview, 150) : "", art,
                realBackdrop);
        TmdbClient.init(this);
        TmdbClient.enrichAs(c, modeKind, ar, TmdbClient.PRIORITY_HERO, tm -> {
            if (tm.found && c.key().equals(miniHero.shownKey()) && !isFinishing())
                bindMiniHero(c);
        });
    }

    /** Phone hero tap: same destination as tapping its poster. */
    private void openPhoneHero() {
        if (heroChannel == null) return;
        int p = -1;
        for (int i = 0; i < shown.size(); i++)
            if (shown.get(i).key().equals(heroChannel.key())) { p = i; break; }
        if (p < 0) return;
        Channel c = shown.get(p);
        if ("series".equals(mode) && (xtreamMode
                || (c.url != null && c.url.startsWith("stremio://series/")))) {
            Intent i = new Intent(this, SeriesDetailActivity.class);
            i.putExtra("seriesId", c.epgId);
            i.putExtra("name", c.name);
            i.putExtra("cover", c.logo);
            i.putExtra("stremio", c.url != null && c.url.startsWith("stremio://"));
            startActivity(i);
            return;
        }
        Catalog.get().setPlaylist(new ArrayList<>(shown));
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra("pos", p);
        startActivity(i);
    }

    /** Phone hero horizontal swipe: cycle featured titles in shown. */
    private void cyclePhoneHero(int delta) {
        if (shown.isEmpty()) return;
        int cur = 0;
        if (heroChannel != null)
            for (int i = 0; i < shown.size(); i++)
                if (shown.get(i).key().equals(heroChannel.key())) { cur = i; break; }
        int next = ((cur + delta) % shown.size() + shown.size()) % shown.size();
        bindMiniHero(shown.get(next));
    }

    /** Focused poster settles -> mini Hero follows calmly (no flicker). */
    private void onPosterFocused(int pos) {
        if (pos < 0 || pos >= shown.size()) return;
        savedPos.put(mode, pos);
        lastGridPos = pos;
        // Entry/heal target tracks the landed row: a stale
        // gridEntryPos re-asserted the row above after Down.
        gridEntryPos = pos;
        if (pendingGridPos == pos) pendingGridPos = -1;
        if (miniHero == null) return;
        pendingMiniChannel = shown.get(pos);
        cancelDelayed(miniSettle);
        postDelayed(miniSettle, 450);
    }

    private void applyFilter() { scheduleFilter(false); }

    private static final class VH extends RecyclerView.ViewHolder {
        final TextView badge;
        final ChannelArt art;
        VH(View v, ChannelArt art, TextView badge) {
            super(v); this.art = art; this.badge = badge;
        }
    }

    /**
     * Poster focus for Movies/Series only: 3D lift (scale + rise +
     * elevation shadow) with NO yellow border, ring or square
     * foreground. Home/Live keep Theme.focusFxRing untouched.
     */
    private void posterFocusFx(final View card) {
        card.setFocusable(true);
        card.setClickable(true);
        card.setForeground(null);
        card.setOnFocusChangeListener((v, has) -> {
            v.setForeground(null);
            // No bringToFront: it reorders the grid's children.
            // Elevation + translationZ (below) carry the 3D lift.
            v.setElevation(has ? dp(28) : 0f);
            v.animate().cancel();
            v.animate().scaleX(has ? 1.10f : 1f)
                    .scaleY(has ? 1.10f : 1f)
                    .translationY(has ? -dp(8) : 0f)
                    .translationZ(has ? dp(32) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(
                            new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
        });
    }

    private final class PosterAdapter extends RecyclerView.Adapter<VH> {
        private final boolean vodMode = "movies".equals(mode) || "series".equals(mode);

        @Override public int getItemCount() {
            return Math.min(window, shown.size());
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            LinearLayout card = new LinearLayout(BrowseActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClipChildren(false);
            Theme.noClip(card);
            // 9dp padding inside card bounds is the focused poster's
            // scale/shadow headroom; neighbours never move.
            card.setPadding(dp(9), dp(9), dp(9), 0);
            // No card background/foreground at all: no square outline,
            // no yellow edge (owner 2026-12-17). The shadow outline
            // follows the poster rect inside the padding.
            card.setBackground(null);
            card.setForeground(null);
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(dp(9), dp(9),
                            v.getWidth() - dp(9), v.getHeight(), dp(14));
                }
            });
            FrameLayout plate = new PosterPlate(BrowseActivity.this);
            // Natural rounded poster corners: artwork (and badge) are
            // clipped to the plate's rounded outline, never square.
            plate.setClipChildren(true);
            plate.setClipToPadding(true);
            plate.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                }
            });
            plate.setClipToOutline(true);

            ChannelArt art = new ChannelArt(BrowseActivity.this, 14, 83, 124); // ~25% smaller poster
            art.setFillCrop(true);
            art.setHideInitials(true); // poster or glyph placeholder, never letter tiles
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));

            TextView badge = Theme.text(BrowseActivity.this, "", 9, DesignTokens.ON_LIVE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setBackground(null); badge.setShadowLayer(dp(4), 0, dp(1), DesignTokens.COLOR_FF12071F); // floating badge, no fill
            badge.setVisibility(View.GONE);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(WRAP, WRAP,
                    Gravity.TOP | Gravity.END);
            blp.setMargins(dp(6), dp(6), dp(6), dp(6));
            plate.addView(badge, blp);

            card.addView(plate, new LinearLayout.LayoutParams(MATCH, WRAP));

            // No title under the poster (owner 2026-12-17).
            posterFocusFx(card);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(MATCH, WRAP);
            lp.setMargins(dp(5), dp(6), dp(5), dp(10));
            card.setLayoutParams(lp);
            return new VH(card, art, badge);
        }

        @Override public void onBindViewHolder(final VH holder, int pos) {
            // Paged reading: binding near the window edge grows it
            // by one page, off the bind path.
            if (PerfPolicy.shouldGrow(pos, window, shown.size()))
                grid.post(() -> maybeGrowWindow(pos));
            // Recycled holders must not keep a previous poster's lift.
            if (!holder.itemView.isFocused()) {
                holder.itemView.animate().cancel();
                holder.itemView.setScaleX(1f);
                holder.itemView.setScaleY(1f);
                holder.itemView.setTranslationY(0f);
                holder.itemView.setTranslationZ(0f);
                holder.itemView.setElevation(0f);
                holder.itemView.setForeground(null);
            }
            final Channel c = shown.get(pos);
            int hs = CatalogHealth.healthStateFor(c.url);
            String qb = Theme.qualityBadge(c.name);
            // What a screen reader needs is title + the facts a sighted
            // viewer reads off the card: quality badge, rating, category
            // and availability. A11yLabel drops duplicates ("Film HD" +
            // "HD") and bounds the length.
            A11y.describe(holder.itemView, A11yLabel.card(
                    TmdbPolicy.cleanTitle(c.name), qb, c.rating,
                    CategoryLabels.display(BrowseActivity.this, c.group),
                    hs >= 1 ? getString(R.string.channel_unavailable) : null));
            holder.badge.setText(qb);
            holder.badge.setVisibility(qb.isEmpty() ? View.GONE : View.VISIBLE);
            holder.art.bind(c);
            holder.art.setDimmed(hs >= 1);
            if (vodMode) {
                final String bindKey = c.key();
                holder.art.setTag(bindKey);
                boolean ar = UiAdaptive.isRtl(BrowseActivity.this);
                int gridKind = "series".equals(mode)
                        ? Channel.KIND_SERIES : Channel.KIND_MOVIE;
                TmdbClient.Meta cachedMeta = TmdbClient.cachedAs(c, gridKind, ar);
                if (cachedMeta.found && !cachedMeta.poster.isEmpty())
                    holder.art.bindUrl(cachedMeta.poster);
                TmdbClient.init(BrowseActivity.this);
                TmdbClient.enrichAs(c, gridKind, ar, TmdbClient.PRIORITY_GRID, tm -> {
                    if (tm.found && !tm.poster.isEmpty()
                            && bindKey.equals(holder.art.getTag()))
                        holder.art.bindUrl(tm.poster);
                });
            }
            holder.itemView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = holder.getBindingAdapterPosition();
                    if (p == RecyclerView.NO_POSITION) return;
                    if ("series".equals(mode) && (xtreamMode
                            || (shown.get(p).url != null && shown.get(p).url.startsWith("stremio://series/")))) {
                        Intent i = new Intent(BrowseActivity.this, SeriesDetailActivity.class);
                        i.putExtra("seriesId", shown.get(p).epgId);
                        i.putExtra("name", shown.get(p).name);
                        i.putExtra("cover", shown.get(p).logo);
                        i.putExtra("stremio", shown.get(p).url != null && shown.get(p).url.startsWith("stremio://"));
                        startActivity(i);
                        return;
                    }
                    Catalog.get().setPlaylist(new ArrayList<>(shown));
                    Intent i = new Intent(BrowseActivity.this, DetailActivity.class);
                    i.putExtra("pos", p);
                    startActivity(i);
                }
            });
            holder.itemView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    boolean now = StoreFavourites.toggleFav(c);
                    Toast.makeText(BrowseActivity.this, now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
                    int p = holder.getBindingAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) notifyItemChanged(p);
                    return true;
                }
            });
        }
    }
}
