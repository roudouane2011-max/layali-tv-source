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
abstract class HomeActivityLayer1 extends LayaliActivity implements Catalog.Listener {
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;


    static final class ChipInfo {
        TextView tv;
        String group;
        boolean fav;
    }


    final Handler h = new Handler(Looper.getMainLooper());

    final ArrayList<ChipInfo> chips = new ArrayList<>();


    RecyclerView grid;

    GridLayoutManager lm;

    HomeChannelsAdapter adapter;

    EditText search;

    LinearLayout chipRow;

    TextView countText, stateText, stateBtn, freshText, cancelRefreshBtn;

    Catalog.ProgressListener progressListener;

    HeroCarousel heroCarousel;

    View heroSpacer; // transparent fold over the fixed Hero (TV Home)
    boolean fixedHero;

    View accountHub;

    TextView accountAvatar;

    GradientDrawable accountAvatarBg;

    GradientDrawable accountRingBg;

    java.util.Set<String> disconnectedLabels = java.util.Collections.emptySet();

    LinearLayout cwBox, cwRow, railsBox, discoveryBox, headerBox, freshRow;

    LinearLayout selDetail; TextView selDetailTitle, selDetailMeta;

    Runnable focusHeroRunnable; String focusHeroKey="";

    void clearFocusHero(){ if(focusHeroRunnable!=null)cancelDelayed(focusHeroRunnable); focusHeroRunnable=null; focusHeroKey=""; if(selDetail!=null)selDetail.setVisibility(View.GONE); if(heroCarousel!=null)heroCarousel.clearFocused(); }

    static int savedHeroIndex; // focus memory per section
    FavUndoBar favUndoBar;

    View stateBox, spinner;

    String curGroup = null;

    boolean favOnly = false;

    boolean focusedOnce = false;

    boolean userNavigated;

    boolean heroFocusSettled;

    boolean liveMode = false;

    List<Channel> shown = new ArrayList<>();

    List<Channel> heroItems = new ArrayList<>();

    int heroPipelineGen; // stale enrichment pipelines drop out
    // Instant-reopen snapshot state (v1.59)
    boolean snapshotShowing;

    List<String> snapshotKeys = new ArrayList<>();

    boolean snapshotCurrentGone;

    String pendingHeroKey;      // Watch pressed before resolve
    boolean pendingHeroDetails;

    View firstRowContainer;     // first content row (not its head)
    boolean sceneOnly;          // rows scrolled over the scene
    // Return-from-player state: scroll row + focus, saved before
    // launch / onPause and restored onResume (never a blind jump
    // back to position 0 losing the viewer's place).
    boolean hasReturnState;

    int returnScrollPos;

    int returnScrollOffset;

    int returnFocusAdapterPos = RecyclerView.NO_POSITION;

    int returnHeroAction = -1;

    int returnHeroChip = -1;

    int returnActiveRow;

    boolean returnSceneOnly;

    java.lang.ref.WeakReference<View> returnFocusView;

    int returnRowCardIdx = -1;  // card index inside the saved row
    int returnRowScrollX;       // saved row horizontal scroll
    // Rapid-input coalescing (Browse pendingGridPos model, generalised):
    // pending targets are the base for the next press, so repeats step
    // from the intended row/card, never the stale focused one. focusGen
    // invalidates every stale post/postDelayed focus request.
    int pendingRowIdx = -1;

    int pendingRowCardIdx = -1;

    int pendingGridPos = -1;

    int focusGen;

    int railBuildGen;

    String railsSignature = "";

    boolean railsBuiltOnce;

    AlertBar alerts;

    // Top-match Hero slide (v1.60)
    MatchPolicy.Fixture matchFixture;

    List<Channel> matchChannels = new ArrayList<>();

    String matchChannelsFixtureId = "";

    final java.util.concurrent.ExecutorService homeBg =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    volatile int homeFilterGen;

    volatile int matchGen;

    List<MatchPolicy.Fixture> upcomingFixtures = new ArrayList<>();

    LinearLayout matchRowBox, matchRow;

    LinearLayout newsBox, newsRow;

    boolean newsLoaded;

    final List<TextView> matchCountdownViews = new ArrayList<>();

    final List<MatchPolicy.Fixture> matchCountdownFixtures =
            new ArrayList<>();

    final Runnable matchCountdownTick = new Runnable() {
        @Override public void run() {
            if (matchCountdownViews.isEmpty()) return;
            long now = System.currentTimeMillis();
            for (int i = 0; i < matchCountdownViews.size(); i++) {
                MatchPolicy.Fixture f = matchCountdownFixtures.get(i);
                matchCountdownViews.get(i).setText(
                        MatchPolicy.isLive(f, now)
                                ? getString(R.string.match_live_now)
                                : MatchPolicy.countdownHms(f.kickoffMs - now));
            }
            postDelayed(this, 1000L);
        }
    };

    View matchRowScroll;

    long lastFrameNs;

    boolean jankOn;

    /** Signature of catalog content; used to avoid rebuilding UI when nothing changed. */
    String catalogDataSig = "";

    /** Signature of continue-watching history; avoids rebuilding CW row when unchanged. */
    String continueWatchSig = "";


    final Choreographer.FrameCallback jank = new Choreographer.FrameCallback() {
        @Override public void doFrame(long ns) {
            if (!jankOn) return;
            if (lastFrameNs != 0) {
                long ms = (ns - lastFrameNs) / 1_000_000L;
                if (ms >= 120 && ms < 3000) {
                    Guard.count("ui.jank");
                    Guard.log(Level.WARN, "ui", "jank: a frame took " + ms + " ms while scrolling Home");
                }
            }
            lastFrameNs = ns;
            Choreographer.getInstance().postFrameCallback(this);
        }
    };


    @Override protected View focusFallback() {
        if (heroCarousel != null && heroCarousel.requestInitialFocus())
            return getCurrentFocus();
        return grid != null && grid.getChildCount() > 0
                ? grid.getChildAt(0) : null;
    }


    @Override protected void onStart() {
        super.onStart();
        Catalog.get().setListener(this);
        progressListener = (done, total, ok, failed, running, cancelled) -> {
            if (freshText == null || isFinishing()) return;
            if (running) {
                freshText.setText(getString(R.string.catalog_progress, done, total, failed));
                if (cancelRefreshBtn != null) cancelRefreshBtn.setVisibility(View.VISIBLE);
            } else {
                if (cancelRefreshBtn != null) cancelRefreshBtn.setVisibility(View.GONE);
                if (cancelled) freshText.setText(R.string.catalog_cancelled);
                else if (failed > 0) freshText.setText(getString(R.string.catalog_partial, ok, total, failed));
                else refreshFreshnessLine();
            }
        };
        Catalog.get().setProgressListener(progressListener);
        Guard.setAlertListener(new Guard.AlertListener() {
            @Override public void onAlert(Level l, String text) { alerts.show(l, text); }
        });
        if (Guard.consumeCrashNotice()) Guard.alert(Level.ERROR, getString(R.string.alert_crash));
        // Point-1 sell conditions: first-launch diagnostics notice,
        // daily aggregated telemetry, throttled update check.
        // Deferred past first frame (v1.98): telemetry/update never
        // compete with first content paint.
        postDelayed(() -> {
            if (isFinishing()) return;
            Telemetry.maybeShowNotice(this);
            Telemetry.maybeSendOnStart(this);
            UpdateChecker.checkOnStart(this);
        }, 3000);
    }


    void unregisterNetRetry() {
        if (netCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(netCallback);
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        netCallback = null;
    }


    /** TV rail "search": open the unified search screen (the field is not focusable on TV). */
    public void focusSearchField() {
        if (UiAdaptive.capabilities(this).tv) {
            startActivity(new Intent(this, SearchActivity.class));
            return;
        }
        if (search == null) return;
        search.requestFocus();
    }


    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            Guard.count("app.trimMemory");
            Guard.log(Level.WARN, "app", "system asked to trim memory (level " + level + ")");
            Catalog.get().trimResident();
        }
    }


    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (lm != null) lm.setSpanCount(UiAdaptive.posterColumns(this));
    }


    long lastBackAt;


    // ------------------------------------------------------------------ UI

    int dp(float v) { return Theme.dp(this, v); }


    LinearLayout.LayoutParams lp(int w, int hh, int marginStart) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hh);
        p.setMarginStart(marginStart);
        return p;
    }


    /**
     * Account auto-sync (Supabase): background, after first frame, never
     * blocks browsing; re-checked on resume/reconnect with the
     * documented 5-minute minimum gap (PerfPolicy).
     * A failed attempt does not consume the trigger: the dirty flag
     * survives and the next resume retries.
     */
    void maybeAutoSync() {
        if (isFinishing() || !SbSync.signedIn()) return;
        long now = System.currentTimeMillis();
        // v1.109: documented 5-minute minimum gap for automatic
        // rounds (was 30s on every catalogue READY/resume); a
        // waiting local change still syncs immediately.
        if (now - lastAutoSyncAttemptMs < PerfPolicy.AUTO_SYNC_MIN_GAP_MS
                && !SbSync.hasUnpushedChange()) return;
        lastAutoSyncAttemptMs = now;
        SbSync.syncNow((ok, msg) -> {
            if (ok && SbSync.lastSyncChanged()) {
                CatalogSources.refreshStale(((HomeActivity) HomeActivityLayer1.this));
            }
        });
    }



    /**
     * Focus sits in the first content ROW under the Hero fold. Tracks
     * the row container itself — the old check tested the rail HEAD
     * (title/See-all), so Up from cards missed the Hero entirely and
     * jumped to the top bar (owner bug v1.58).
     */
    boolean isFirstRowFocus(View focused) {
        if (focused == null) return false;
        if (firstRowContainer != null && firstRowContainer.isAttachedToWindow())
            return HomeHelpers.isInside(firstRowContainer, focused);
        if (cwBox != null && cwBox.getVisibility() == View.VISIBLE)
            return HomeHelpers.isInside(cwBox, focused);
        return false;
    }


    /** One visible row (owner 2026-12-17): Home sections show one at a
     *  time, Down/Up replaces it, max 6, empty hidden, no indicator. */
    int activeRow = 0;

    java.util.List<View> homeRowBoxes() {
        java.util.List<View> rows = new ArrayList<>();
        if (!UiAdaptive.capabilities(this).tv) return rows;
        if (cwBox != null && (cwBox.getVisibility() == View.VISIBLE
                || "oneRowHidden".equals(cwBox.getTag()))) rows.add(cwBox);
        if (matchRowBox != null && (matchRowBox.getVisibility() == View.VISIBLE
                || "oneRowHidden".equals(matchRowBox.getTag()))) rows.add(matchRowBox);
        if (newsBox != null && (newsBox.getVisibility() == View.VISIBLE
                || "oneRowHidden".equals(newsBox.getTag()))) rows.add(newsBox);
        while (rows.size() > 6) rows.remove(rows.size() - 1);
        return rows;
    }

    /** Cancel every pending/delayed focus intent (new explicit target). */
    void cancelPendingFocus() {
        focusGen++;
        pendingRowIdx = -1;
        pendingRowCardIdx = -1;
        pendingGridPos = -1;
    }




    /** Card at a stable index inside a row box (clamped), never just first. */
    View rowCardAt(View box, int idx) {
        LinearLayout row = HomeHelpers.posterRowIn(box);
        if (row != null && row.getChildCount() > 0) {
            int at = Math.max(0, Math.min(idx < 0 ? 0 : idx,
                    row.getChildCount() - 1));
            return row.getChildAt(at);
        }
        return firstFocusableCard(box);
    }



    int focusedRowIdx(java.util.List<View> rows, View focused) {
        for (int i = 0; i < rows.size(); i++)
            if (focused != null && HomeHelpers.isInside(rows.get(i), focused)) return i;
        return -1;
    }


    /**
     * Focus one channel-grid card, coalescing rapid repeats through
     * pendingGridPos (Browse model): the next press steps from the
     * intended position even before its holder exists. Delayed
     * retries are generation-guarded, so a newer intent (or leaving
     * the grid) makes them no-ops instead of focus theft.
     */
    void focusHomeGridPos(int target) { focusHomeGridPos(target, 0); }


    void focusHomeGridPos(final int target, final int attempt) {
        if (grid == null || adapter == null || target < 1
                || target >= adapter.getItemCount()) return;
        pendingGridPos = target;
        pendingRowIdx = -1;
        final int gen = ++focusGen;
        RecyclerView.ViewHolder vh =
                grid.findViewHolderForAdapterPosition(target);
        if (vh != null && vh.itemView.requestFocus()) {
            if (pendingGridPos == target) pendingGridPos = -1;
            return;
        }
        if (vh == null && attempt == 0) grid.scrollToPosition(target);
        if (attempt >= 10) { pendingGridPos = -1; return; }
        postDelayed(grid, () -> {
            if (gen == focusGen && pendingGridPos == target)
                focusHomeGridPos(target, attempt + 1);
        }, 50);
    }


    /** Adapter position of the focused grid card, NO_POSITION elsewhere. */
    int focusedGridPos() {
        View f = getCurrentFocus();
        if (f == null || grid == null || !HomeHelpers.isInside(grid, f)
                || HomeHelpers.isInside(headerBox, f)) return RecyclerView.NO_POSITION;
        View child = f;
        while (child != null && child.getParent() != grid)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return RecyclerView.NO_POSITION;
        RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
        return vh == null ? RecyclerView.NO_POSITION
                : vh.getBindingAdapterPosition();
    }


    View firstFocusableCard(View v) {
        if (v instanceof HorizontalScrollView) {
            View row = ((HorizontalScrollView) v).getChildAt(0);
            if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0)
                return ((ViewGroup) row).getChildAt(0);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusableCard(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }


    /** Rows over the fixed Hero: foreground fades out immediately,
     *  so a row can never sit on the match title/chips/buttons. */
    void setRowsOverHero(boolean over) {
        if (!fixedHero || heroCarousel == null) return;
        if (over && heroCarousel.hasFocusOverride()) over = false;
        if (sceneOnly == over && over) { heroCarousel.setSceneOnly(true); return; }
        sceneOnly = over;
        heroCarousel.setSceneOnly(over);
    }


    /** 3D focus indicator: scale + rise + shadow, no yellow square/ring. */
    void installCardFocus(View card, Runnable onFocus) {
        installCardFocus(card, null, null, 1.10f, onFocus);
    }


    /**
     * Same 3D lift plus a gold title (and gold play badge) while
     * focused: identity gold #D6A52C on text only, never a yellow
     * frame/fill. Title/badge may be null (rails/grid unchanged).
     */
    void installCardFocus(View card, final TextView title,
            final TextView badge, final float focusScale, Runnable onFocus) {
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((v, has) -> {
            v.setForeground(null);
            // No bringToFront: it reorders the parent's children, so
            // indexOfChild (row stepping) changed under the viewer.
            // Elevation + translationZ (below) carry the 3D lift.
            v.setElevation(has ? dp(28) : 0f);
            if (title != null)
                Theme.animateTextColor(title, has ? Theme.GOLD : Theme.TEXT);
            if (badge != null)
                Theme.animateTextColor(badge, has ? Theme.GOLD : 0xFFFFFFFF);
            v.animate().cancel();
            v.animate().scaleX(has ? focusScale : 1f).scaleY(has ? focusScale : 1f)
                    .translationY(has ? -dp(8) : 0f)
                    .translationZ(has ? dp(32) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
            if (has && onFocus != null) onFocus.run();
        });
    }


    // ---- Direction table dispatch (phase 2026-12-20) -------------
    // One press, one place: classify the focused zone once, look the
    // action up in FocusDirectionPolicy.decide, execute exactly it.
    // Focus memory is keyed by stable card identity (channel key in
    // the card tag), so returning to a row lands on the same card
    // even after the row rebuilt. No bringToFront anywhere here.
    final java.util.Map<Integer, String> rowCardMemory =
            new java.util.HashMap<>();

    int focusMemRow = -1;

    String focusMemCardKey;


    void recordFocusMemory() {
        View focused = getCurrentFocus();
        if (focused == null) return;
        java.util.List<View> rows = homeRowBoxes();
        int r = focusedRowIdx(rows, focused);
        if (r < 0) return;
        focusMemRow = r;
        Object tag = focused.getTag();
        if (tag instanceof String
                && !"posterRow".equals(tag) && !"homeRow".equals(tag)
                && !"oneRowHidden".equals(tag)) {
            focusMemCardKey = (String) tag;
            rowCardMemory.put(r, focusMemCardKey);
        }
    }


    FocusDirectionPolicy.Zone classifyZone(View focused) {
        if (focused == null) {
            if (pendingGridPos >= 0)
                return FocusDirectionPolicy.Zone.PENDING_GRID;
            if (pendingRowIdx >= 0)
                return FocusDirectionPolicy.Zone.PENDING_ROW;
            return FocusDirectionPolicy.Zone.OTHER;
        }
        if (heroCarousel != null && HomeHelpers.isInside(heroCarousel, focused))
            return FocusDirectionPolicy.Zone.HERO;
        if (focused.getParent() == chipRow)
            return FocusDirectionPolicy.Zone.CHIPS;
        java.util.List<View> rows = homeRowBoxes();
        int r = focusedRowIdx(rows, focused);
        if (r >= 0)
            return r == 0 ? FocusDirectionPolicy.Zone.FIRST_ROW
                          : FocusDirectionPolicy.Zone.ROW;
        if (grid != null && HomeHelpers.isInside(grid, focused)
                && !HomeHelpers.isInside(headerBox, focused))
            return FocusDirectionPolicy.Zone.GRID;
        if (headerBox != null && HomeHelpers.isInside(headerBox, focused))
            return FocusDirectionPolicy.Zone.HEADER;
        return FocusDirectionPolicy.Zone.OTHER;
    }


    int gridPosOf(View focused) {
        View child = focused;
        while (child != null && child.getParent() != grid)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return RecyclerView.NO_POSITION;
        RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
        return vh == null ? RecyclerView.NO_POSITION
                : vh.getBindingAdapterPosition();
    }


    boolean leftEdgeGuard(View focused) {
        // Left from the leftmost content must NOT jump to the R hub.
        if (focused == null) return false;
        View next = android.view.FocusFinder.getInstance().findNextFocus(
                (ViewGroup) getWindow().getDecorView(), focused,
                View.FOCUS_LEFT);
        return next == null || (!HomeHelpers.isInside(grid, next)
                && !HomeHelpers.isInside(headerBox, next)
                && !HomeHelpers.isInside(heroCarousel, next));
    }


    boolean focusFirstChannel() {
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(1);
        if (vh != null) return vh.itemView.requestFocus();
        return false;
    }


    void showState(String text, boolean loading) {
        if (fixedHero && (snapshotShowing || !heroItems.isEmpty())) {
            if (stateBox != null) stateBox.setVisibility(View.GONE);
            return;
        }
        stateText.setText(text);
        spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (stateBtn != null) {
            stateBtn.setVisibility(loading ? View.GONE : View.VISIBLE);
            if (!loading) {
                stateBtn.setText(StoreSources.loadSources().isEmpty()
                        ? getString(R.string.set_sources) : getString(R.string.player_retry));
                if (UiAdaptive.capabilities(this).tv) {
                    final int gen = focusGen;
                    stateBtn.post(new Runnable() {
                        @Override public void run() {
                            if (gen == focusGen && getCurrentFocus() == null)
                                stateBtn.requestFocus();
                        }
                    });
                }
            }
        }
        stateBox.setVisibility(View.VISIBLE);
        if (cwBox != null) cwBox.setVisibility(View.GONE); // state overlay would overlap it
    }


    // ------------------------------------------------------------------ chips / filter

    java.util.List<String> orderedCategories(java.util.List<String> groups,
            java.util.Map<String, Integer> counts) {
        int mode = StoreSettings.settingInt("catorder", 0);
        if (mode == 1) return CategoryOrderPolicy.pinFirst(groups);
        if (mode == 2) {
            java.util.ArrayList<String> a = new java.util.ArrayList<>(groups);
            java.util.Collections.sort(a, String::compareToIgnoreCase);
            return CategoryOrderPolicy.pinFirst(a);
        }
        return CategoryOrderPolicy.order(groups, counts);
    }



    void refreshChips() {
        for (ChipInfo ci : chips) {
            boolean sel = ci.fav ? favOnly
                    : (!favOnly && (ci.group == null ? curGroup == null : ci.group.equals(curGroup)));
            Theme.setPillActive(ci.tv, sel);
        }
    }


    long lastAutoSyncAttemptMs;

    ConnectivityManager.NetworkCallback netCallback;

    int lastKnownSourceCount = -1;

    String lastRailSig = "\u0000";

    String lastChipSig = "\u0000";

    int chipBuildGen;


    /** Source health is signalled only by the avatar ring (green/red/amber). */
    void refreshFreshnessLine() {
        if (freshText == null) return;
        long at = CatalogHealth.lastUpdatedAt();
        long now = System.currentTimeMillis();
        int bucket = FreshnessPolicy.ageBucket(at, now);
        if (bucket < 0) {
            freshText.setText("");
            return;
        }
        long units = FreshnessPolicy.ageUnits(at, now);
        int res = bucket == 0 ? R.string.catalog_updated_min
                : bucket == 1 ? R.string.catalog_updated_hour : R.string.catalog_updated_day;
        freshText.setText(getString(res, units));
    }


    void refreshSourceHealthRing() {
        // TV: the in-page hub is never attached (top bar owns R) —
        // updating it was invisible work; refresh the real chrome.
        if (UiAdaptive.capabilities(this).tv) { AppNav.refreshChrome(this); return; }
        if (accountRingBg != null) accountRingBg.setStroke(dp(2), AppNav.sourceHealthColor());
    }


    boolean heroHasContent() {
        return !heroItems.isEmpty()
                || (heroCarousel != null && heroCarousel.hasMatchSlide());
    }


    /** Match Details: league, teams, Algeria date/time, countdown or
     *  live state, broadcasters from the user's own sources only. */
    void showMatchDetails(MatchPolicy.Fixture f,
                                  List<Channel> channels) {
        if (f == null) return;
        boolean ar = UiAdaptive.isRtl(this);
        long now = System.currentTimeMillis();
        StringBuilder body = new StringBuilder();
        body.append(MatchPolicy.leagueName(f.league, ar)).append("\n");
        body.append(MatchPolicy.teamName(f.team1, ar)).append("  VS  ")
                .append(MatchPolicy.teamName(f.team2, ar)).append("\n");
        body.append(MatchPolicy.algiersDate(f.kickoffMs));
        if (f.hasTime)
            body.append(" \u00B7 ").append(getString(
                    R.string.match_kickoff_algiers,
                    MatchPolicy.algiersClock(f.kickoffMs)));
        body.append("\n");
        body.append(MatchPolicy.isLive(f, now)
                ? getString(R.string.match_live_now)
                : getString(R.string.match_starts_in,
                        MatchPolicy.countdownHms(f.kickoffMs - now)));
        body.append("\n\n").append(channels == null || channels.isEmpty()
                ? getString(R.string.match_no_channel)
                : getString(R.string.match_channels_from_sources));
        if (channels != null)
            for (Channel c : channels) body.append("\n\u2022 ").append(c.name);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.match_top_badge)
                .setMessage(body.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }


    /** Small crest for upcoming cards: loaded artwork over a drawn
     *  initial-shield fallback (kept when the load fails). */
    FrameLayout matchCrestView(String team, int sizeDp) {
        FrameLayout box = new FrameLayout(this);
        TextView shield = Theme.text(this, MatchPolicy.initials(team),
                13, Theme.TEXT, true);
        shield.setGravity(Gravity.CENTER);
        shield.setIncludeFontPadding(false);
        GradientDrawable bg = Theme.rounded(this, 0xFF14532D, 12);
        bg.setStroke(dp(1.5f), Theme.GOLD);
        shield.setBackground(bg);
        box.addView(shield, new FrameLayout.LayoutParams(MATCH, MATCH));
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setVisibility(View.GONE);
        box.addView(img, new FrameLayout.LayoutParams(MATCH, MATCH));
        String url = MatchPolicy.teamCrestUrl(team);
        if (!url.isEmpty())
            ImageLoader.load(img, url, 256, 256,
                    () -> img.setVisibility(View.VISIBLE),
                    () -> img.setVisibility(View.GONE));
        box.setLayoutParams(new LinearLayout.LayoutParams(
                dp(sizeDp), dp(sizeDp)));
        return box;
    }


    void maybeRequestNotificationPermission() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(
                            android.Manifest.permission.POST_NOTIFICATIONS)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        android.Manifest.permission.POST_NOTIFICATIONS}, 61);
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }


    /** In-app reminder surface while the app is open (notification is
     *  the background path): once per fixture, inside the 10m window. */
    void checkMatchReminderAlert() {
        try {
            if (matchFixture == null || alerts == null) return;
            if (!MatchReminder.isSet(matchFixture)) return;
            long now = System.currentTimeMillis();
            if (now < matchFixture.kickoffMs - MatchPolicy.REMIND_BEFORE_MS
                    || now > matchFixture.kickoffMs + MatchPolicy.LIVE_WINDOW_MS)
                return;
            String flag = "match_alerted_" + matchFixture.id().hashCode();
            if (Store.sp() != null && Store.sp().getBoolean(flag, false)) return;
            if (Store.sp() != null)
                Store.sp().edit().putBoolean(flag, true).apply();
            boolean ar = UiAdaptive.isRtl(this);
            alerts.show(Level.WARN, getString(R.string.match_remind_soon,
                    MatchPolicy.teamName(matchFixture.team1, ar) + " \u00D7 "
                            + MatchPolicy.teamName(matchFixture.team2, ar)));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }


    /** Background pass over the unified catalogue: rails + hero candidates. */
    List<Channel> lastDiscoveryAll;



    void openSeeAll(String tab) {
        if (AppNav.TAB_LIVE.equals(tab)) {
            Intent i = new Intent(this, LiveActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            return;
        }
        if (tab == null || tab.isEmpty()) return;
        Intent i = new Intent(this, BrowseActivity.class);
        i.putExtra("mode", tab);
        startActivity(i);
    }


    Channel resolveByKey(String key) {
        for (Channel x : Catalog.get().all())
            if (x.key().equals(key) && x.url != null && !x.url.isEmpty()) return x;
        return null;
    }


    // ------------------------------------------------------------------ continue watching

    String shortDuration(long ms) {
        long totalMin = Math.max(1, ms / 60000L);
        long hours = totalMin / 60L;
        long minutes = totalMin % 60L;
        return hours > 0 ? getString(R.string.dur_hm, hours, minutes)
                : getString(R.string.dur_m, minutes);
    }


    /** News summary inside the app: image, title, text, source, time. */
    void showNewsSummary(NewsPolicy.Item n) {
        boolean ar = UiAdaptive.isRtl(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(16), dp(24), dp(8));
        if (n.image != null && !n.image.isEmpty()) {
            android.widget.ImageView img = new android.widget.ImageView(this);
            img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            box.addView(img, new LinearLayout.LayoutParams(MATCH, dp(220)));
            ImageLoader.load(img, n.image, dp(720), dp(405));
        }
        String rel = NewsPolicy.relative(n.pubMs,
                System.currentTimeMillis(), ar);
        TextView meta = Theme.text(this,
                n.source + (rel.isEmpty() ? "" : "  \u00B7  " + rel),
                12, Theme.GOLD, true);
        LinearLayout.LayoutParams mlp =
                new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp.topMargin = dp(12);
        box.addView(meta, mlp);
        if (n.summary != null && !n.summary.isEmpty()) {
            TextView body = Theme.text(this, n.summary, 15, Theme.TEXT, false);
            body.setLineSpacing(0, 1.3f);
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(MATCH, WRAP);
            blp.topMargin = dp(8);
            box.addView(body, blp);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new android.app.AlertDialog.Builder(this)
                .setTitle(n.title)
                .setView(sv)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }


    /** Sync the top-bar account hub with sign-in state (avatar initial). */
    void refreshAccountChip() {
        if (UiAdaptive.capabilities(this).tv) { AppNav.refreshChrome(this); return; }
        // Owner decision on phone too: circle letter = current
        // PROFILE initial (not the account email) + source ring.
        // AppNav owns both; the old copy here showed the email.
        if (accountHub != null) AppNav.refreshAccountHub(accountHub);
    }



    int heroChipIndex() {
        return heroCarousel == null ? -1 : heroCarousel.focusedChipIndex();
    }


    // ------------------------------------------------------------------ adapter

    static final class VH extends RecyclerView.ViewHolder {
        final TextView name, sub;
        final ChannelArt art;

        VH(View v, TextView name, TextView sub, ChannelArt art) {
            super(v);
            this.name = name;
            this.sub = sub;
            this.art = art;
        }
    }



    /** Cheap signature of catalog content: count + first few channel keys. */
    String computeCatalogSig() {
        List<Channel> all = Catalog.get().all();
        StringBuilder sb = new StringBuilder();
        sb.append(all.size()).append('|');
        int n = Math.min(5, all.size());
        for (int i = 0; i < n; i++) {
            Channel c = all.get(i);
            sb.append(c.key()).append('|').append(c.name).append('|').append(c.group).append('|');
        }
        return sb.toString();
    }


    /** Cheap signature of continue-watching history: entries count + url+position pairs. */
    String computeContinueWatchSig() {
        StringBuilder sb = new StringBuilder();
        sb.append(StoreHistory.historyList().size()).append('|');
        for (StoreHistory.HistoryEntry e : StoreHistory.historyList()) {
            sb.append(e.url).append(':').append(e.positionMs).append('|');
        }
        return sb.toString();
    }
}
