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

public class HomeActivity extends LayaliActivity implements Catalog.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final class ChipInfo {
        TextView tv;
        String group;
        boolean fav;
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable filterTask = new Runnable() {
        @Override public void run() { applyFilter(); }
    };
    private final ArrayList<ChipInfo> chips = new ArrayList<>();

    private RecyclerView grid;
    private GridLayoutManager lm;
    private ChannelAdapter adapter;
    private EditText search;
    private LinearLayout chipRow;
    private TextView countText, stateText, stateBtn, freshText, cancelRefreshBtn;
    private Catalog.ProgressListener progressListener;
    private HeroCarousel heroCarousel;
    private View heroSpacer; // transparent fold over the fixed Hero (TV Home)
    private boolean fixedHero;
    private View accountHub;
    private TextView accountAvatar;
    private GradientDrawable accountAvatarBg;
    private GradientDrawable accountRingBg;
    private java.util.Set<String> disconnectedLabels = java.util.Collections.emptySet();
    private LinearLayout cwBox, cwRow, railsBox, discoveryBox, headerBox, freshRow;
    private LinearLayout selDetail; private TextView selDetailTitle, selDetailMeta;
    private Runnable focusHeroRunnable; private String focusHeroKey="";
    private void clearFocusHero(){ if(focusHeroRunnable!=null)cancelDelayed(focusHeroRunnable); focusHeroRunnable=null; focusHeroKey=""; if(selDetail!=null)selDetail.setVisibility(View.GONE); if(heroCarousel!=null)heroCarousel.clearFocused(); }
    private static int savedHeroIndex; // focus memory per section
    private FavUndoBar favUndoBar;
    private View stateBox, spinner;
    private String curGroup = null;
    private boolean favOnly = false;
    private boolean focusedOnce = false;
    private boolean userNavigated;
    private boolean heroFocusSettled;
    private boolean liveMode = false;
    private List<Channel> shown = new ArrayList<>();
    private List<Channel> heroItems = new ArrayList<>();
    private int heroPipelineGen; // stale enrichment pipelines drop out
    // Instant-reopen snapshot state (v1.59)
    private boolean snapshotShowing;
    private List<String> snapshotKeys = new ArrayList<>();
    private boolean snapshotCurrentGone;
    private String pendingHeroKey;      // Watch pressed before resolve
    private boolean pendingHeroDetails;
    private View firstRowContainer;     // first content row (not its head)
    private boolean sceneOnly;          // rows scrolled over the scene
    // Return-from-player state: scroll row + focus, saved before
    // launch / onPause and restored onResume (never a blind jump
    // back to position 0 losing the viewer's place).
    private boolean hasReturnState;
    private int returnScrollPos;
    private int returnScrollOffset;
    private int returnFocusAdapterPos = RecyclerView.NO_POSITION;
    private int returnHeroAction = -1;
    private int returnHeroChip = -1;
    private int returnActiveRow;
    private boolean returnSceneOnly;
    private java.lang.ref.WeakReference<View> returnFocusView;
    private int returnRowCardIdx = -1;  // card index inside the saved row
    private int returnRowScrollX;       // saved row horizontal scroll
    // Rapid-input coalescing (Browse pendingGridPos model, generalised):
    // pending targets are the base for the next press, so repeats step
    // from the intended row/card, never the stale focused one. focusGen
    // invalidates every stale post/postDelayed focus request.
    private int pendingRowIdx = -1;
    private int pendingRowCardIdx = -1;
    private int pendingGridPos = -1;
    private int focusGen;
    private int railBuildGen;
    private String railsSignature = "";
    private boolean railsBuiltOnce;
    private AlertBar alerts;
    // Top-match Hero slide (v1.60)
    private MatchPolicy.Fixture matchFixture;
    private List<Channel> matchChannels = new ArrayList<>();
    private String matchChannelsFixtureId = "";
    private final java.util.concurrent.ExecutorService homeBg =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int homeFilterGen;
    private volatile int matchGen;
    private List<MatchPolicy.Fixture> upcomingFixtures = new ArrayList<>();
    private LinearLayout matchRowBox, matchRow;
    private LinearLayout newsBox, newsRow;
    private boolean newsLoaded;
    private final List<TextView> matchCountdownViews = new ArrayList<>();
    private final List<MatchPolicy.Fixture> matchCountdownFixtures =
            new ArrayList<>();
    private final Runnable matchCountdownTick = new Runnable() {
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
    private View matchRowScroll;
    private long lastFrameNs;
    private boolean jankOn;
    /** Signature of catalog content; used to avoid rebuilding UI when nothing changed. */
    private String catalogDataSig = "";
    /** Signature of continue-watching history; avoids rebuilding CW row when unchanged. */
    private String continueWatchSig = "";
    /** Settings/profile signature used to refresh Home after returning from R pages. */
    private String homeContextSig = "";
    /** Smaller signature for changes that can invalidate the current Hero. */
    private String homeHeroContextSig = "";
    /** Favourite-set signature; favourites affect Hero candidate ordering. */
    private String homeFavoriteSig = "";
    /** Catalog display-policy signature; avoids needless DB republish for News/category changes. */
    private String homeCatalogPolicySig = "";
    /** Device form factor used to detect a display-mode change on resume. */
    private boolean homeWasTv;
    /** Invalidates discovery callbacks that outlive a profile/filter change. */
    private volatile int discoveryGen;
    /** Coalesces delayed news refreshes after the Home policy changes. */
    private int newsFetchGen;

    private final Choreographer.FrameCallback jank = new Choreographer.FrameCallback() {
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

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        liveMode = requestedLiveMode(); // simple/cafe mode: big live grid only
        setContentView(build());
        homeWasTv = UiAdaptive.capabilities(this).tv;
        homeHeroContextSig = computeHomeHeroContextSig();
        homeContextSig = computeHomeContextSig();
        homeFavoriteSig = computeHomeFavoriteSig();
        homeCatalogPolicySig = computeHomeCatalogPolicySig();
        // Reminder notification tap: play the matched channel once the
        // catalogue resolves it (same honest queue as snapshot Watch).
        String matchKey = getIntent() == null ? null
                : getIntent().getStringExtra("match_channel_key");
        if (matchKey != null && !matchKey.isEmpty()) {
            pendingHeroKey = matchKey;
            pendingHeroDetails = false;
        }
        if (!liveMode) {
            // Deferred startup (v1.98): reminder reschedule + fixture
            // refresh run after the first frame, never before it.
            postDelayed(() -> {
                if (isFinishing()) return;
                MatchReminder.rescheduleAll(this);
                refreshMatch();
            }, 1500);
            // News row: cache paints first, fetch deferred past first
            // frame (owner 2026-12-20). Setting off = row never builds.
            if (Store.settingInt("newsrow", 0) == 0) {
                buildNewsRow(NewsClient.cached(this));
                scheduleNewsFetch(2500L);
            }
        }
        final long createAt = System.nanoTime();
        getWindow().getDecorView().post(() -> Guard.log(Level.INFO, "startup",
                "home first frame " + (System.nanoTime() - createAt) / 1000000L + "ms"));
        if (snapshotShowing || (heroCarousel != null && heroCarousel.hasMatchSlide())) {
            // Snapshot scene is already the first frame: claim focus now,
            // no waiting on catalogue/TMDB (0-delay reopen).
            focusedOnce = true;
            postInitialFocus();
        }
        if (Store.loadSource() == null) startActivity(new Intent(this, SourceActivity.class));
        else {
            Catalog.get().ensureLoaded(this);
            catalogDataSig = computeCatalogSig();
            // Prefetch Movies/Series catalogues in background so first open
            // is warm (disk-cache parse off the section-open path).
            postDelayed(() -> {
                if (isFinishing()) return;
                if (XtreamCatalog.hasXtreamSource()) {
                    XtreamCatalog.loadVod(this, null);
                    XtreamCatalog.loadSeries(this, null);
                }
            }, 4000); // VOD prefetch deferred past first frame (v1.98)
        }
    }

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

    @Override protected void onResume() {
        super.onResume();
        // Settings, profiles and the display-mode selector live outside Home.
        // Reconcile them before drawing the old screen again; otherwise a
        // profile switch leaves the previous profile's Continue row and Hero
        // visible until a full process restart.
        if (requestedLiveMode() != liveMode
                || UiAdaptive.capabilities(this).tv != homeWasTv) {
            recreate();
            return;
        }
        String resumedHeroContext = computeHomeHeroContextSig();
        String resumedContext = computeHomeContextSig();
        String resumedFavoriteSig = computeHomeFavoriteSig();
        String resumedCatalogPolicySig = computeHomeCatalogPolicySig();
        boolean favoritesChanged = !resumedFavoriteSig.equals(homeFavoriteSig);
        homeFavoriteSig = resumedFavoriteSig;
        boolean contextChanged = !resumedContext.equals(homeContextSig);
        if (contextChanged) {
            boolean heroChanged = !resumedHeroContext.equals(homeHeroContextSig);
            boolean catalogPolicyChanged = !resumedCatalogPolicySig.equals(homeCatalogPolicySig);
            homeHeroContextSig = resumedHeroContext;
            homeContextSig = resumedContext;
            homeCatalogPolicySig = resumedCatalogPolicySig;
            refreshHomeContext(heroChanged, catalogPolicyChanged);
        }
        if (favoritesChanged && !contextChanged) {
            // A favourite toggled in Player/Details or merged from the
            // account changes Hero priority even when Catalog.all() is
            // byte-for-byte identical.
            lastDiscoveryAll = null;
            rebuildDiscovery();
            if (favOnly) applyFilter();
        }
        Catalog.get().refreshHealthSnapshot();
        // Sources may have arrived while this screen was paused (account sync from
        // the Account page): reload then, so pulled channels actually appear.
        int sourcesNow = countSources();
        if (sourcesNow >= 0 && lastKnownSourceCount >= 0 && sourcesNow != lastKnownSourceCount) {
            lastKnownSourceCount = sourcesNow;
            Catalog.get().refreshStale(this);
        }
        // Only rebuild UI if catalog content actually changed — avoids re-downloading
        // and re-decoding all poster images every time the user returns to Home.
        String newSig = computeCatalogSig();
        boolean dataChanged = !newSig.equals(catalogDataSig);
        refreshAccountChip();
        refreshSourceBanner();
        refreshFreshnessLine();
        String previousContinueSig = continueWatchSig;
        if (dataChanged) {
            rebuildDiscovery();
            notifyGridPreservingFocus();
            catalogDataSig = newSig;
        } else {
            refreshContinue();
            // Hero candidacy excludes watched titles and the local
            // "because you watched" row depends on history too. A player
            // return can change history without changing Catalog.all().
            if (!previousContinueSig.equals(continueWatchSig)) {
                lastDiscoveryAll = null;
                rebuildDiscovery();
            }
        }
        registerNetRetry();
        if (!liveMode && matchFixture != null) resolveMatchChannels();
        checkMatchReminderAlert();
        if (heroCarousel != null) heroCarousel.resumeAuto();
        if (!matchCountdownViews.isEmpty()) {
            cancelDelayed(matchCountdownTick);
            postDelayed(matchCountdownTick, 1000L);
        }
        if (heroCarousel != null) {
            // Unconditional (council): every resume restores Hero
            // scene + content visibility, fixed or not, proven
            // backdrop or not — but NOT the scroll position: a
            // viewer returning from the player keeps their row and
            // focus instead of being thrown back to the top.
            heroCarousel.resetVisibility();
            if (hasReturnState) {
                // Stable row + focus + scroll offset, never scrollToPosition(0).
                restoreReturnState();
            } else {
                sceneOnly = false;
                if (grid != null) grid.scrollToPosition(0);
            }
        } else if (hasReturnState) {
            restoreReturnState();
        }
        if (fixedHero && !userNavigated && !hasReturnState && grid != null) {
            // Relaunch must land on the Hero top, never a blank
            // continue row (audit v1.58).
            grid.scrollToPosition(0);
            if (sceneOnly && heroCarousel != null) {
                sceneOnly = false;
                heroCarousel.setSceneOnly(false);
            }
            if (heroHasContent() && heroCarousel != null) {
                final int gen = focusGen;
                heroCarousel.post(() -> {
                    if (gen == focusGen && !userNavigated && !hasReturnState)
                        heroCarousel.requestInitialFocus();
                });
            }
        }
        // Defer non-critical work past first frame (fast-load): auto-sync and
        // the Guard view-tree audit never compete with first content paint.
        postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing()) return;
                maybeAutoSync();
                Guard.auditViewTree(getWindow().getDecorView(), "home");
            }
        }, 2500);
    }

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
    private void registerNetRetry() {
        if (netCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    HomeActivity.this.runOnUiThread(() -> {
                        if (Store.syncDirty()) {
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

    private void unregisterNetRetry() {
        if (netCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(netCallback);
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        netCallback = null;
    }

    @Override protected void onDestroy() {
        // Invalidate every worker callback before the view tree disappears;
        // configuration recreation is not always reported as finishing.
        ++heroPipelineGen;
        ++discoveryGen;
        ++newsFetchGen;
        ++homeFilterGen;
        ++matchGen;
        ++focusGen;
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
        boolean targetLive = requestedLiveMode();
        if (targetLive != liveMode) { recreate(); return; }
        if (intent.getBooleanExtra("focusSearch", false)) focusSearchField();
    }

    /** Whether this instance should render the live/simple Home shell. */
    private boolean requestedLiveMode() {
        return AppNav.TAB_LIVE.equals(getIntent().getStringExtra("tab"))
                || Store.settingInt("simplemode", 0) == 1;
    }

    /**
     * Presentation inputs that can change while Home is stopped. Keeping
     * this separate from the catalogue signature is important: profile
     * history/favourites and display filters can change without changing a
     * single Channel row.
     */
    private String computeHomeHeroContextSig() {
        StringBuilder b = new StringBuilder(80);
        b.append(Store.currentProfileId()).append('|')
                .append(Store.isKidsProfile() ? 1 : 0).append('|')
                .append(Store.settingInt("hideadult", 0)).append('|')
                .append(Store.hideUnavailable() ? 1 : 0).append('|')
                .append(Store.freeCatalogOn() ? 1 : 0).append('|')
                .append(Store.settingInt("radiohome", 0)).append('|')
                .append(UiAdaptive.isRtl(this) ? "rtl" : "ltr").append('|')
                .append(Locale.getDefault().getLanguage());
        return b.toString();
    }

    private String computeHomeContextSig() {
        return computeHomeHeroContextSig() + '|'
                + Store.settingInt("catorder", 0) + '|'
                + Store.settingInt("newsrow", 0);
    }

    private String computeHomeCatalogPolicySig() {
        return Store.currentProfileId() + '|'
                + (Store.isKidsProfile() ? 1 : 0) + '|'
                + Store.settingInt("hideadult", 0) + '|'
                + (Store.hideUnavailable() ? 1 : 0) + '|'
                + (Store.freeCatalogOn() ? 1 : 0);
    }

    /** Stable, small signature for the active profile's favourites. */
    private String computeHomeFavoriteSig() {
        try {
            String uuid = "";
            for (Store.ProfileInfo p : Store.profiles()) {
                if (p.id == Store.currentProfileId()) {
                    uuid = p.uuid == null ? "" : p.uuid;
                    break;
                }
            }
            java.util.Set<String> keys = Store.favoritesForUuid(uuid);
            return keys.size() + ":" + keys.hashCode();
        } catch (Throwable ignored) {
            return "?";
        }
    }

    /**
     * Reconcile all Home-owned rows after leaving Settings/Account/Profile.
     * The DB is republished so adult/kids and unavailable-source gates apply
     * in both directions; generation guards prevent the old Hero pipeline
     * from painting stale content over the new profile.
     */
    private void refreshHomeContext(boolean heroChanged, boolean catalogPolicyChanged) {
        ++heroPipelineGen;
        ++discoveryGen;
        ++newsFetchGen;
        ++focusGen;
        pendingRowIdx = -1;
        pendingRowCardIdx = -1;
        pendingGridPos = -1;
        lastDiscoveryAll = null;
        lastChipSig = "\u0000";
        railsSignature = "";
        catalogDataSig = "";
        continueWatchSig = "";
        if (heroChanged) {
            // A profile/filter transition must not leave the previous
            // profile's snapshot scene visible while the new policy is
            // resolving. The placeholder remains interactive-safe; the
            // next proven set replaces it through the normal Hero policy.
            hasReturnState = false;
            returnFocusView = null;
            returnFocusAdapterPos = RecyclerView.NO_POSITION;
            returnHeroAction = -1;
            returnHeroChip = -1;
            snapshotShowing = false;
            snapshotKeys.clear();
            snapshotCurrentGone = false;
            heroItems = new ArrayList<>();
            clearFocusHero();
            if (heroCarousel != null) {
                heroCarousel.clearMetaOverrides();
                heroCarousel.setItems(new ArrayList<>(), heroActions);
                heroCarousel.setVisibility(View.VISIBLE);
                if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
            }
        }
        buildChips();
        refreshContinue();
        if (!liveMode) {
            if (Store.settingInt("newsrow", 0) == 0) {
                buildNewsRow(NewsClient.cached(this));
                scheduleNewsFetch(250L);
            } else {
                buildNewsRow(new ArrayList<>());
            }
        }
        applyFilter();
        rebuildDiscovery();
        // Catalog stores complete records in SQLite and applies these gates
        // at publish time; no source re-download is needed for a profile or
        // display-filter change. Category/news changes only rebuild Home;
        // they must not force a full DB read.
        if (catalogPolicyChanged) Catalog.get().republishFromDb();
    }

    /** Coalesce delayed news requests when Home settings change repeatedly. */
    private void scheduleNewsFetch(long delayMs) {
        final int gen = ++newsFetchGen;
        postDelayed(() -> {
            if (gen != newsFetchGen || isFinishing() || liveMode
                    || Store.settingInt("newsrow", 0) != 0) return;
            NewsClient.fetch(this, items -> {
                if (gen == newsFetchGen && !isFinishing() && !liveMode
                        && Store.settingInt("newsrow", 0) == 0)
                    buildNewsRow(items);
            });
        }, Math.max(0L, delayMs));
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

    private void startJank() {
        if (jankOn) return;
        jankOn = true;
        lastFrameNs = 0;
        Choreographer.getInstance().postFrameCallback(jank);
    }

    private void stopJank() {
        jankOn = false;
        Choreographer.getInstance().removeFrameCallback(jank);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (lm != null) lm.setSpanCount(UiAdaptive.posterColumns(this));
    }

    private long lastBackAt;

    @Override public void onBackPressed() {
        if (search.getText().length() > 0 || curGroup != null || favOnly) {
            search.setText("");
            curGroup = null;
            favOnly = false;
            refreshChips();
            applyFilter();
            return;
        }
        if (UiAdaptive.capabilities(this).tv && !liveMode) {
            long now = System.currentTimeMillis();
            if (now - lastBackAt > 2000) {
                lastBackAt = now;
                Toast.makeText(this, R.string.press_again_exit,
                        Toast.LENGTH_SHORT).show();
                return;
            }
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------ UI

    private int dp(float v) { return Theme.dp(this, v); }

    private LinearLayout.LayoutParams lp(int w, int hh, int marginStart) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hh);
        p.setMarginStart(marginStart);
        return p;
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        favUndoBar = FavUndoBar.attach(this, root);

        final boolean tv = UiAdaptive.capabilities(this).tv;
        final boolean portrait = UiAdaptive.isPortrait(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        // TV overscan-safe margins on large screens; tighter on phones.
        // TV: full-bleed scene — Hero runs edge to edge behind the top
        // bar; rows below carry their own safe padding. Phone unchanged.
        col.setPadding(tv ? 0 : dp(18), tv ? 0 : dp(14), tv ? 0 : dp(18), 0);
        col.setClipChildren(true);

        // ---- top bar: brand + search + account hub (phone), search only on TV
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE); // ar RTL, en/fr LTR
        // Fixed height with padding so focus rings never get cut AND icons stay
        // bounded inside the bar — they cannot "ride up" above the search field.
        bar.setMinimumHeight(dp(tv ? 72 : 56));
        bar.setPadding(dp(tv ? 14 : 10), dp(tv ? 10 : 8), dp(tv ? 14 : 10), dp(tv ? 10 : 8));
        bar.setClipChildren(true);
        bar.setClipToPadding(true);
        if (!tv) bar.addView(AppNav.brandLogo(this));

        search = Theme.field(this, getString(R.string.search_hint), Theme.INPUT_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setSingleLine(true);
        // Tapping opens the unified search screen (grouped movies/series/live).
        search.setFocusable(false);
        search.setCursorVisible(false);
        // Search icon in the muted gold family, lighter shade
        // (muted gold BRAND_SOFT; contrast checked against cinematic black).
        android.graphics.drawable.Drawable searchIcon =
                getDrawable(R.drawable.ic_nav_search).mutate();
        searchIcon.setTint(Theme.BRAND_SOFT);
        int iconPx = dp(20);
        searchIcon.setBounds(0, 0, iconPx, iconPx);
        search.setCompoundDrawablesRelative(searchIcon, null, null, null);
        search.setCompoundDrawablePadding(dp(8));
        search.setOnClickListener(v ->
                startActivity(new Intent(HomeActivity.this, SearchActivity.class)));
        if (tv) {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(320), WRAP);
            slp.setMargins(0, dp(6), 0, dp(6));
            bar.addView(search, slp);
        } else {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            slp.setMargins(dp(10), dp(8), dp(10), dp(8));
            bar.addView(search, slp);
        }

        {
            // Profile icon physical top-right beside search, TV + phone.
            bar.removeView(search);
            View hub = AppNav.accountHub(this);
            Object[] tag = (Object[]) hub.getTag();
            accountAvatar = (TextView) tag[0];
            accountAvatarBg = (GradientDrawable) tag[1];
            accountRingBg = (GradientDrawable) tag[2];
            accountHub = hub;
            bar.addView(hub, new LinearLayout.LayoutParams(WRAP, WRAP));
            LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                    tv ? dp(320) : 0, WRAP, tv ? 0f : 1f);
            slp2.setMargins(dp(10), dp(6), dp(10), dp(6));
            bar.addView(search, slp2);
            // Manual refresh icon at the top beside search (owner 2026-12-15);
            // profile stays at the far-right edge, then search, then refresh.
            android.widget.ImageView refreshIcon =
                    Theme.icon(this, R.drawable.ic_refresh, 24, Theme.BRAND_SOFT);
            refreshIcon.setContentDescription(getString(R.string.catalog_refresh));
            refreshIcon.setFocusable(true);
            refreshIcon.setClickable(true);
            refreshIcon.setPadding(dp(8), dp(8), dp(8), dp(8));
            Theme.focusFxIcon(refreshIcon, refreshIcon, null, null);
            refreshIcon.setOnClickListener(v -> {
                Catalog.get().refresh(HomeActivity.this, "");
                Toast.makeText(HomeActivity.this, R.string.catalog_refreshing, Toast.LENGTH_SHORT).show();
            });
            bar.addView(refreshIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));
            if (tv) bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
        if (!tv) col.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        // TV: search + R live in the top bar; no duplicate header row.

        // Honest freshness line + manual refresh (fast-load): data age is
        // shown, never hidden; the button bypasses the 6h window.
        freshRow = new LinearLayout(this);
        freshRow.setOrientation(LinearLayout.HORIZONTAL);
        freshRow.setGravity(Gravity.CENTER_VERTICAL);
        freshRow.setPadding(dp(tv ? 48 : 14), dp(2), dp(tv ? 48 : 14), dp(2));
        freshText = Theme.text(this, "", 12, Theme.MUTED, false);
        freshRow.addView(freshText, new LinearLayout.LayoutParams(0, WRAP, 1f));
        cancelRefreshBtn = Theme.pill(this, getString(R.string.catalog_cancel), false);
        cancelRefreshBtn.setTextSize(12);
        cancelRefreshBtn.setVisibility(View.GONE);
        cancelRefreshBtn.setOnClickListener(v -> Catalog.get().cancelRefresh());
        freshRow.addView(cancelRefreshBtn, new LinearLayout.LayoutParams(WRAP, WRAP));
        if (tv) {
            // Manual refresh stays reachable below the Hero on TV.
            android.widget.ImageView refreshIcon =
                    Theme.icon(this, R.drawable.ic_refresh, 20, Theme.BRAND_SOFT);
            refreshIcon.setContentDescription(getString(R.string.catalog_refresh));
            refreshIcon.setFocusable(true);
            refreshIcon.setClickable(true);
            refreshIcon.setPadding(dp(8), dp(6), dp(8), dp(6));
            Theme.focusFxIcon(refreshIcon, refreshIcon, null, null);
            refreshIcon.setOnClickListener(v -> {
                Catalog.get().refresh(HomeActivity.this, "");
                Toast.makeText(HomeActivity.this, R.string.catalog_refreshing, Toast.LENGTH_SHORT).show();
            });
            freshRow.addView(refreshIcon, new LinearLayout.LayoutParams(dp(40), dp(36)));
        } else {
            col.addView(freshRow, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                cancelPendingFocus();
                cancelDelayed(filterTask);
                postDelayed(filterTask, 220);
            }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent ev) {
                InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                grid.requestFocus();
                return true;
            }
        });

        // ---- one scroll container: discovery + chips + channel grid
        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);

        discoveryBox = new LinearLayout(this);
        discoveryBox.setOrientation(LinearLayout.VERTICAL);
        discoveryBox.setVisibility(liveMode ? View.GONE : View.VISIBLE);

        heroCarousel = new HeroCarousel(this, tv);
        fixedHero = tv && !liveMode; // fixed layer is TV-only: on phone it sat behind the full-screen grid+spacer, which swallowed every touch over the Hero (field defect 2026-12-20); phone Hero lives inside the scroll header
        // Instant match slide from prefs (0 delay on reopen); channels
        // resolve when the catalogue lands, fixtures refresh behind it.
        if (!liveMode) {
            matchFixture = MatchClient.cachedTop(this);
            if (matchFixture != null) {
                matchChannels = MatchClient.cachedChips(matchFixture);
                matchChannelsFixtureId = matchFixture.id();
                heroCarousel.setMatchSlide(matchFixture, matchChannels, matchActions);
            }
        }
        // Instant reopen: last proven featured set renders on the first
        // frame from disk; catalogue/TMDB refresh behind it.
        HeroSnapshotPolicy.Snapshot snap = !liveMode
                ? HeroSnapshotStore.load(this) : null;
        if (snap != null && heroCarousel.setSnapshotItems(snap, heroActions)) {
            // Only a bound snapshot counts as showing (v1.101 phone
            // freeze: an all-watched snapshot bound nothing, yet this
            // flag kept the dead Hero and blocked the poster fallback).
            snapshotShowing = true;
            snapshotKeys = new ArrayList<>();
            for (HeroSnapshotPolicy.Item it : snap.items) snapshotKeys.add(it.key);
            heroItems = HeroSnapshotStore.channelsOf(snap);
        } else {
            heroCarousel.setItems(new ArrayList<>(), heroActions);
        }
        if (fixedHero) {
            // Owner model: Hero is a FIXED full-screen background layer.
            // Rows scroll OVER it (opaque sections below), and scrolling
            // back up restores it — it never scrolls away or disappears.
            root.addView(heroCarousel, 0,
                    new FrameLayout.LayoutParams(MATCH, MATCH));
            heroSpacer = new View(this);
            heroSpacer.setFocusable(false);
            discoveryBox.addView(heroSpacer, new LinearLayout.LayoutParams(MATCH,
                    HeroCarousel.preferredHeight(this, tv)));
        } else {
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH,
                    HeroCarousel.preferredHeight(this, tv));
            hlp.topMargin = tv ? 0 : dp(14);
            discoveryBox.addView(heroCarousel, hlp);
        }

        // ---- continue watching (2:3 poster cards with remaining time)
        cwBox = new LinearLayout(this);
        cwBox.setOrientation(LinearLayout.VERTICAL);
        cwBox.setGravity(Gravity.START); // WRAP title hugs the start edge (RTL-safe)
        cwBox.setPadding(dp(tv ? 48 : 14), 0, dp(tv ? 48 : 14), 0);
        if (fixedHero) cwBox.setBackground(null); // rows float over the scene, no panel
        cwBox.setVisibility(View.GONE);
        TextView cwTitle = Theme.text(this, getString(R.string.home_continue), 18, Theme.TEXT, true);
        // Start padding = card side padding (7dp): title text aligns
        // exactly with the first poster's edge.
        cwTitle.setPaddingRelative(dp(7), dp(6), dp(28), dp(2));
        if (tv) cwTitle.setShadowLayer(dp(6), 0, dp(1), 0xCC000000);
        // Scrim, not a tile: the row title floats over the fixed Hero
        // backdrop, so a black (#08090D) gradient fading toward the
        // end edge keeps it off the hero faces without a panel/frame.
        GradientDrawable cwScrim = new GradientDrawable(
                UiAdaptive.isRtl(this)
                        ? GradientDrawable.Orientation.RIGHT_LEFT
                        : GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xD908090D, 0x9908090D, 0x0008090D});
        cwScrim.setCornerRadius(dp(14));
        cwTitle.setBackground(cwScrim);
        LinearLayout.LayoutParams cwtlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        cwtlp.topMargin = dp(16);
        cwBox.addView(cwTitle, cwtlp);
        HorizontalScrollView cwSv = new HorizontalScrollView(this);
        cwSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(cwSv);
        // Top padding is focused-card scale/rise headroom (clipToBounds
        // clips at the scroll view edge); bottom only needs the
        // scale overflow minus the rise.
        cwSv.setPadding(0, dp(12), 0, dp(6));
        cwRow = new LinearLayout(this);
        cwRow.setOrientation(LinearLayout.HORIZONTAL);
        cwRow.setClipChildren(false); cwRow.setTag("posterRow");
        cwSv.addView(cwRow);
        // No extra top margin: title -> poster gap is title bottom
        // padding (2) + scroll headroom (12) + card top padding (8).
        cwBox.addView(cwSv, new LinearLayout.LayoutParams(MATCH, WRAP));
        discoveryBox.addView(cwBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        // ---- upcoming matches row (model: below the Hero slide)
        matchRowBox = new LinearLayout(this);
        matchRowBox.setOrientation(LinearLayout.VERTICAL);
        if (tv) matchRowBox.setPadding(dp(48), 0, dp(48), 0);
        if (fixedHero) matchRowBox.setBackground(null);
        matchRowBox.setVisibility(View.GONE);
        TextView matchTitle = Theme.text(this, getString(R.string.match_upcoming),
                18, Theme.TEXT, true);
        matchTitle.setPadding(dp(9), 0, dp(9), 0);
        if (tv) matchTitle.setShadowLayer(dp(6), 0, dp(1), 0xCC000000);
        LinearLayout.LayoutParams mtlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mtlp.topMargin = dp(20);
        matchRowBox.addView(matchTitle, mtlp);
        HorizontalScrollView matchSv = new HorizontalScrollView(this);
        matchSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(matchSv);
        matchSv.setPadding(0, dp(10), 0, dp(10));
        matchRowScroll = matchSv;
        matchRow = new LinearLayout(this);
        matchRow.setOrientation(LinearLayout.HORIZONTAL);
        matchRow.setClipChildren(false); matchRow.setTag("posterRow");
        matchSv.addView(matchRow);
        LinearLayout.LayoutParams mslp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mslp.topMargin = dp(10);
        matchRowBox.addView(matchSv, mslp);
        discoveryBox.addView(matchRowBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        // ---- important news row (owner 2026-12-20): general Arabic
        // news, Algerian + world. Home is Hero -> Continue -> Matches
        // -> News; channels/movies/series rows left Home for good.
        newsBox = new LinearLayout(this);
        newsBox.setOrientation(LinearLayout.VERTICAL);
        newsBox.setGravity(Gravity.START);
        newsBox.setPadding(dp(tv ? 48 : 14), 0, dp(tv ? 48 : 14), 0);
        if (fixedHero) newsBox.setBackground(null);
        newsBox.setVisibility(View.GONE);
        TextView newsTitle = Theme.text(this, getString(R.string.home_news),
                18, Theme.TEXT, true);
        newsTitle.setPaddingRelative(dp(7), dp(6), dp(28), dp(2));
        if (tv) newsTitle.setShadowLayer(dp(6), 0, dp(1), 0xCC000000);
        LinearLayout.LayoutParams ntlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        ntlp.topMargin = dp(16);
        newsBox.addView(newsTitle, ntlp);
        HorizontalScrollView newsSv = new HorizontalScrollView(this);
        newsSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(newsSv);
        newsSv.setPadding(0, dp(12), 0, dp(6));
        newsRow = new LinearLayout(this);
        newsRow.setOrientation(LinearLayout.HORIZONTAL);
        newsRow.setClipChildren(false); newsRow.setTag("posterRow");
        newsSv.addView(newsRow);
        newsBox.addView(newsSv, new LinearLayout.LayoutParams(MATCH, WRAP));
        discoveryBox.addView(newsBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        // ---- content rails removed from Home (owner 2026-12-20);
        // railsBox stays empty/gone, sections keep their own pages.
        railsBox = new LinearLayout(this);
        railsBox.setOrientation(LinearLayout.VERTICAL);
        if (tv) railsBox.setPadding(dp(48), 0, dp(48), 0);
        if (fixedHero) railsBox.setBackground(null);
        railsBox.setVisibility(View.GONE);
        discoveryBox.addView(railsBox, new LinearLayout.LayoutParams(MATCH, WRAP));
        // v1.99: old rails snapshot must never repaint deleted rows.
        HomeRowsSnapshot.clear(this);
        headerBox.addView(discoveryBox, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (tv && freshRow != null) {
            if (fixedHero) freshRow.setBackground(null);
            headerBox.addView(freshRow, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        // ---- group chips live below the rails, directly above the full grid
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(hs);
        hs.setPadding(dp(tv ? 48 : 4), dp(16), dp(tv ? 48 : 4), dp(4));
        if (fixedHero) hs.setBackground(null);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setClipChildren(true);
        hs.addView(chipRow, new FrameLayout.LayoutParams(WRAP, WRAP));
        headerBox.addView(hs, new LinearLayout.LayoutParams(MATCH, WRAP));

        countText = Theme.text(this, "", 12, Theme.MUTED, false);
        if (tv) countText.setPadding(dp(48), 0, dp(48), 0);
        if (fixedHero) countText.setBackground(null);
        LinearLayout.LayoutParams cntlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        cntlp.topMargin = dp(2);
        headerBox.addView(countText, cntlp);

        // ---- grid
        grid = new RecyclerView(this);
        lm = new GridLayoutManager(this, UiAdaptive.posterColumns(this));
        lm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) {
                return position == 0 ? lm.getSpanCount() : 1;
            }
        });
        grid.setLayoutManager(lm);
        adapter = new ChannelAdapter();
        grid.setAdapter(adapter);
        grid.setItemAnimator(null);
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) stopJank(); else startJank();
            }
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (!fixedHero || heroCarousel == null) return;
                // Real header position, not RecyclerView's estimated
                // offset (the huge header item skewed it and left the
                // hero content faded out at rest, v1.59 proof shot 01).
                int headerTop = 0;
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View child = rv.getChildAt(i);
                    if (rv.getChildAdapterPosition(child) == 0)
                        headerTop = child.getTop();
                }
                int heroH = HeroCarousel.preferredHeight(HomeActivity.this, tv);
                // Focused-card Hero stays visible above its row: the
                // sceneOnly fade is what made the top vanish on CW
                // focus (owner field defect 2026-12-20).
                boolean rowsOver = headerTop < -dp(8);
                boolean over = rowsOver && !heroCarousel.hasFocusOverride();
                if (over != sceneOnly) {
                    sceneOnly = over;
                    // Only returning to the top clears the focused-card
                    // Hero; the override guard forcing over=false while
                    // rows are still up must never clear it (that was
                    // the vanishing-top defect, QA 2026-12-20).
                    if (!rowsOver) clearFocusHero();
                    heroCarousel.setSceneOnly(over);
                }
                AppNav.setScrimAlpha(HomeActivity.this,
                        Math.max(0f, Math.min(1f, -headerTop / (float) dp(120))));
            }
        });
        grid.setClipChildren(false); grid.setClipToPadding(false);
        // TV: no side padding so the header Hero is truly full-bleed;
        // channel cards regain the 48dp safe margin by decoration.
        grid.setPadding(tv || !liveMode ? 0 : dp(14), tv || !liveMode ? 0 : dp(14), tv || !liveMode ? 0 : dp(14), dp(22)); // phone Home Hero full-bleed in header
        // Owner v1.59 B: NO background panel under the rows —
        // the fixed Hero backdrop is the only background, rows scroll
        // over the scene. Text readability comes from shadows only.
        if (tv) {
            final boolean rtlGrid = UiAdaptive.isRtl(this);
            grid.addItemDecoration(new RecyclerView.ItemDecoration() {
                @Override public void getItemOffsets(android.graphics.Rect out,
                        View view, RecyclerView parent, RecyclerView.State state) {
                    int pos = parent.getChildAdapterPosition(view);
                    if (pos <= 0) return; // header/Hero: edge to edge
                    int span = lm.getSpanCount();
                    int idx = lm.getSpanSizeLookup().getSpanIndex(pos, span);
                    int edge = dp(42); // 48 safe - 6 card margin
                    if (idx == 0) { if (rtlGrid) out.right = edge; else out.left = edge; }
                    if (idx == span - 1) { if (rtlGrid) out.left = edge; else out.right = edge; }
                }
            });
        }
        col.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        if (fixedHero && heroSpacer != null) {
            grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
                int h = b - t;
                if (h > 0 && heroSpacer.getLayoutParams() != null
                        && heroSpacer.getLayoutParams().height != h) {
                    heroSpacer.getLayoutParams().height = h;
                    heroSpacer.requestLayout();
                }
            });
        }

        root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        // ---- state overlay
        LinearLayout sb = new LinearLayout(this);
        sb.setOrientation(LinearLayout.VERTICAL);
        sb.setGravity(Gravity.CENTER);
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.BRAND));
        spinner = pb;
        stateText = Theme.text(this, "", 15, Theme.TEXT, false);
        stateText.setGravity(Gravity.CENTER);
        sb.addView(pb, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(48)), WRAP);
        tlp.topMargin = dp(12);
        sb.addView(stateText, tlp);
        stateBtn = Theme.brandPill(this, "", true);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(WRAP, WRAP);
        blp2.topMargin = dp(16);
        sb.addView(stateBtn, blp2);
        stateBtn.setOnClickListener(v -> {
            if (Store.loadSources().isEmpty()) {
                startActivity(new Intent(HomeActivity.this, SourceActivity.class));
            } else {
                Catalog.get().refresh(HomeActivity.this, "");
            }
        });
        stateBox = sb;
        sb.setVisibility(View.GONE);
        root.addView(sb, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));

        // Selected-card details in the Hero upper area (owner 2026-12-17):
        // title + meta float over the scene top, never over neighbours.
        selDetail = new LinearLayout(this);
        selDetail.setOrientation(LinearLayout.VERTICAL);
        selDetail.setPadding(dp(28), dp(16), dp(28), dp(14));
        selDetail.setBackground(Theme.rounded(this, 0xB308090D, 18));
        selDetail.setVisibility(View.GONE);
        selDetail.setFocusable(false);
        selDetailTitle = Theme.text(this, "", 30, Theme.TEXT, true);
        selDetailTitle.setMaxLines(1);
        selDetailTitle.setEllipsize(TextUtils.TruncateAt.END);
        selDetailTitle.setShadowLayer(dp(8), 0, dp(2), 0xCC000000);
        selDetail.addView(selDetailTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        selDetailMeta = Theme.text(this, "", 14, Theme.GOLD, true);
        selDetailMeta.setMaxLines(1);
        selDetailMeta.setShadowLayer(dp(6), 0, dp(1), 0xCC000000);
        LinearLayout.LayoutParams sdmlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sdmlp.topMargin = dp(4);
        selDetail.addView(selDetailMeta, sdmlp);
        int detailWidth = tv ? dp(680) : Math.max(dp(240),
                getResources().getDisplayMetrics().widthPixels - dp(36));
        FrameLayout.LayoutParams sdlp = new FrameLayout.LayoutParams(detailWidth, WRAP,
                Gravity.TOP | Gravity.START);
        sdlp.setMargins(dp(tv ? 48 : 18), dp(tv ? 80 : 72), dp(tv ? 48 : 18), 0);
        if (!tv) {
            selDetail.setPadding(dp(18), dp(12), dp(18), dp(10));
            selDetailTitle.setTextSize(22);
            selDetailMeta.setTextSize(12);
        }
        root.addView(selDetail, sdlp);

        alerts = new AlertBar(this);
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        ap.topMargin = dp(18);
        root.addView(alerts, ap);

        return AppNav.wrap(this, root, liveMode ? AppNav.TAB_LIVE : AppNav.TAB_HOME,
                tv && !liveMode, null);
    }

    // ------------------------------------------------------------------ state

    @Override public void onCatalog(Catalog.State s, String msg, int count) {
        switch (s) {
            case LOADING:
                // Never cover existing content with the loading overlay: background
                // reloads (auto-sync/manual refresh) must stay invisible to browsing.
                if (!shown.isEmpty()) {
                    stateBox.setVisibility(View.GONE);
                } else if (!Catalog.get().all().isEmpty()) {
                    // A fresh screen (e.g. Live tab) starts empty while the local
                    // catalogue is already known: show it now, don't spin until
                    // the background network refresh finishes.
                    buildChips();
                    applyFilter();
                    rebuildDiscovery();
                    refreshContinue();
                    if (shown.isEmpty()) showState(getString(R.string.state_loading), true);
                } else {
                    showState(getString(R.string.state_loading), true);
                }
                break;
            case EMPTY:
                // Never "no source" while sources exist: content may still
                // be loading from the snapshot / sync. A snapshot hero on
                // screen is content: no overlay over it (v1.59 proof).
                if (snapshotShowing || !heroItems.isEmpty())
                    stateBox.setVisibility(View.GONE);
                else if (shown.isEmpty()) showState(getString(countSources() > 0
                        ? R.string.state_loading : R.string.state_no_source),
                        countSources() > 0);
                else stateBox.setVisibility(View.GONE);
                lastKnownSourceCount = countSources();
                // A fresh device (TV) has no sources at all, so the first launch must
                // still pull them from the signed-in account — not only a READY device.
                maybeAutoSync();
                break;
            case ERROR:
                if (snapshotShowing || !heroItems.isEmpty())
                    stateBox.setVisibility(View.GONE);
                else if (shown.isEmpty()) showState(getString(R.string.state_error, msg), false);
                else stateBox.setVisibility(View.GONE);
                maybeAutoSync();
                break;
            case READY:
                stateBox.setVisibility(View.GONE);
                Catalog.get().refreshHealthSnapshot();
                refreshSourceHealthRing();
                AppNav.refreshChrome(this);
                if (pendingHeroKey != null) {
                    Channel resolved = resolveByKey(pendingHeroKey);
                    if (resolved != null) {
                        boolean details = pendingHeroDetails;
                        pendingHeroKey = null;
                        if (details) detailsHero(resolved);
                        else playHero(resolved);
                    }
                }
                buildChips();
                applyFilter();
                refreshContinue();
                refreshSourceBanner();
                refreshFreshnessLine();
                resolveMatchChannels();
                rebuildDiscovery();
                lastKnownSourceCount = countSources();
                catalogDataSig = computeCatalogSig();
                maybeAutoSync();
                if (msg != null && !msg.isEmpty()) {
                    Toast.makeText(this, getString(R.string.state_error, msg), Toast.LENGTH_LONG).show();
                }
                if (!focusedOnce && liveMode) {
                    focusedOnce = true;
                    postInitialFocus();
                }
                break;
        }
    }

    /**
     * Account auto-sync (Supabase): background, after first frame, never
     * blocks browsing; re-checked on resume/reconnect with a 30s throttle.
     * A failed attempt does not consume the trigger: the dirty flag
     * survives and the next resume retries.
     */
    private void maybeAutoSync() {
        if (isFinishing() || !SbSync.signedIn()) return;
        long now = System.currentTimeMillis();
        if (now - lastAutoSyncAttemptMs < 30_000L) return;
        lastAutoSyncAttemptMs = now;
        SbSync.syncNow((ok, msg) -> {
            if (ok && SbSync.lastSyncChanged()) {
                Catalog.get().refreshStale(HomeActivity.this);
            }
        });
    }

    private static int countSources() {
        try { return Store.loadSources().size(); } catch (Exception e) { return -1; }
    }

    private void postInitialFocus() {
        if (!UiAdaptive.capabilities(this).tv) return;
        if (hasReturnState) { restoreReturnState(); return; }
        focusFirstTarget(0);
    }

    /** Prefer the hero's Play button, fall back to the grid, retrying while views settle. */
    private void focusFirstTarget(final int attempt) {
        focusFirstTarget(attempt, focusGen);
    }

    private void focusFirstTarget(final int attempt, final int gen) {
        grid.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || gen != focusGen) return;
                // A return state / real navigation always wins over the
                // launch landing: never scrollToPosition(0) over it.
                if (hasReturnState) { restoreReturnState(); return; }
                if (userNavigated) return;
                // Align the header (position 0) with the top of the viewport first, so
                // requesting Play focus can never scroll the hero half off screen.
                grid.scrollToPosition(0);
                if (!liveMode && heroCarousel != null && heroCarousel.requestInitialFocus()) {
                    if (sceneOnly) { sceneOnly = false; heroCarousel.setSceneOnly(false); }
                    return;
                }
                // If a real hero exists, retry once after layout settles instead of
                // falling back to the first poster (which scrolls the hero away).
                // Full-screen Hero (owner 2026-12-16): NEVER fall back to a
                // poster/channel while the Hero pipeline is still proving
                // backdrops — that scrolls the 100% scene off screen and
                // the owner sees rows instead of the Hero. Wait for it.
                if (!liveMode && UiAdaptive.capabilities(HomeActivity.this).tv
                        && heroCarousel != null && attempt < 40) {
                    grid.scrollToPosition(0);
                    postDelayed(grid, new Runnable() {
                        @Override public void run() {
                            if (gen == focusGen)
                                focusFirstTarget(attempt + 1, gen);
                        }
                    }, 500);
                    return;
                }
                if (focusFirstChannel()) return;
                if (attempt < 1) {
                    postDelayed(grid, new Runnable() {
                        @Override public void run() {
                            if (gen == focusGen)
                                focusFirstTarget(attempt + 1, gen);
                        }
                    }, 300);
                }
            }
        });
    }

    /**
     * Rebuilding the discovery rows can drop focus onto the first rail card, scrolling
     * the hero off screen right after launch. While the viewer has not pressed a key,
     * put focus back on the hero's primary action.
     */
    private void restoreHeroFocus() {
        if (!UiAdaptive.capabilities(this).tv || userNavigated || !focusedOnce
                || hasReturnState) return;
        if (heroCarousel == null || !heroHasContent()) return;
        if (isInside(heroCarousel, getCurrentFocus())) return;
        if (grid != null) grid.scrollToPosition(0);
        final int gen = focusGen;
        heroCarousel.post(new Runnable() {
            @Override public void run() {
                if (gen == focusGen && !userNavigated && !hasReturnState)
                    heroCarousel.requestInitialFocus();
            }
        });
    }

    private static boolean isInside(View ancestor, View v) {
        while (v != null) {
            if (v == ancestor) return true;
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }

    /**
     * Focus sits in the first content ROW under the Hero fold. Tracks
     * the row container itself — the old check tested the rail HEAD
     * (title/See-all), so Up from cards missed the Hero entirely and
     * jumped to the top bar (owner bug v1.58).
     */
    private boolean isFirstRowFocus(View focused) {
        if (focused == null) return false;
        if (firstRowContainer != null && firstRowContainer.isAttachedToWindow())
            return isInside(firstRowContainer, focused);
        if (cwBox != null && cwBox.getVisibility() == View.VISIBLE)
            return isInside(cwBox, focused);
        return false;
    }

    /** First focusable card inside the first row (never the See-all head). */
    private boolean focusFirstRowCard() {
        View target = firstFocusableIn(firstRowContainer);
        if (target == null && cwBox != null
                && cwBox.getVisibility() == View.VISIBLE)
            target = firstFocusableIn(cwRow);
        if (target == null) return false;
        cancelPendingFocus();
        boolean ok = target.requestFocus();
        if (ok) activeRow = 0;
        return ok;
    }

    private static View firstFocusableIn(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        // Clickable leaf only: a HorizontalScrollView is focusable by
        // default and swallowed the Down-to-first-row landing (v1.59 proof).
        if (v.isFocusable() && v.isClickable()
                && !(v instanceof ViewGroup)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstFocusableIn(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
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
        if (focused != null && isInside(heroCarousel, focused)) return false;
        boolean deep = sceneOnly
                || grid.computeVerticalScrollOffset()
                        > HeroCarousel.preferredHeight(this, true) / 2
                || (focused != null && !isFirstRowFocus(focused)
                        && isInside(grid, focused)
                        && !isInside(headerBox, focused));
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
        if (focused == null || isInside(heroCarousel, focused)) return false;
        boolean firstRow = isInside(headerBox, focused) && isFirstRowFocus(focused);
        if (!firstRow && isInside(grid, focused)) {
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

    /** One visible row (owner 2026-12-17): Home sections show one at a
     *  time, Down/Up replaces it, max 6, empty hidden, no indicator. */
    private int activeRow = 0;
    private java.util.List<View> homeRowBoxes() {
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

    /** Keep the Hero/first-row ladder anchored to the first row that still
     *  exists. News can become the first row when Continue and Matches are
     *  empty; retaining a hidden Match scroll view here breaks Down/Up. */
    private void refreshFirstRowContainer() {
        firstRowContainer = null;
        for (View row : homeRowBoxes()) {
            HorizontalScrollView scroll = rowScrollIn(row);
            if (scroll != null) {
                firstRowContainer = scroll;
                return;
            }
        }
    }

    /** Cancel every pending/delayed focus intent (new explicit target). */
    private void cancelPendingFocus() {
        focusGen++;
        pendingRowIdx = -1;
        pendingRowCardIdx = -1;
        pendingGridPos = -1;
    }

    /** The horizontal card strip ("posterRow") inside a row box, or null. */
    private static LinearLayout posterRowIn(View v) {
        if (v instanceof LinearLayout && "posterRow".equals(v.getTag()))
            return (LinearLayout) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                LinearLayout r = posterRowIn(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private static HorizontalScrollView rowScrollIn(View v) {
        if (v instanceof HorizontalScrollView) return (HorizontalScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                HorizontalScrollView r = rowScrollIn(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Card at a stable index inside a row box (clamped), never just first. */
    private View rowCardAt(View box, int idx) {
        LinearLayout row = posterRowIn(box);
        if (row != null && row.getChildCount() > 0) {
            int at = Math.max(0, Math.min(idx < 0 ? 0 : idx,
                    row.getChildCount() - 1));
            return row.getChildAt(at);
        }
        return firstFocusableCard(box);
    }

    private static int focusedRowCardIdx(View focused) {
        View parent = focused == null || !(focused.getParent() instanceof View)
                ? null : (View) focused.getParent();
        if (parent instanceof LinearLayout
                && "posterRow".equals(parent.getTag()))
            return ((LinearLayout) parent).indexOfChild(focused);
        return -1;
    }

    private int focusedRowIdx(java.util.List<View> rows, View focused) {
        for (int i = 0; i < rows.size(); i++)
            if (focused != null && isInside(rows.get(i), focused)) return i;
        return -1;
    }

    private void applyOneRow() {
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
                            : focusedRowCardIdx(getCurrentFocus()));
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

    private boolean switchRow(int dir) {
        recordFocusMemory();
        java.util.List<View> rows = homeRowBoxes();
        View focused = getCurrentFocus();
        int cur = focusedRowIdx(rows, focused);
        // Rapid repeats step from the pending row, not the stale focus
        // (which may already be gone while the landing post is queued).
        int base = pendingRowIdx >= 0 ? pendingRowIdx : cur;
        if (base < 0) return false;
        int next = base + dir;
        if (next < 0 || next >= rows.size())
            return pendingRowIdx >= 0; // consume at the pending edge
        int cardIdx = pendingRowIdx >= 0 && pendingRowCardIdx >= 0
                ? pendingRowCardIdx : focusedRowCardIdx(focused);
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
     * Focus one channel-grid card, coalescing rapid repeats through
     * pendingGridPos (Browse model): the next press steps from the
     * intended position even before its holder exists. Delayed
     * retries are generation-guarded, so a newer intent (or leaving
     * the grid) makes them no-ops instead of focus theft.
     */
    private void focusHomeGridPos(int target) { focusHomeGridPos(target, 0); }

    private void focusHomeGridPos(final int target, final int attempt) {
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
    private int focusedGridPos() {
        View f = getCurrentFocus();
        if (f == null || grid == null || !isInside(grid, f)
                || isInside(headerBox, f)) return RecyclerView.NO_POSITION;
        View child = f;
        while (child != null && child.getParent() != grid)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return RecyclerView.NO_POSITION;
        RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
        return vh == null ? RecyclerView.NO_POSITION
                : vh.getBindingAdapterPosition();
    }

    /**
     * notifyDataSetChanged without losing the viewer's place: capture
     * focused position + first-visible scroll anchor, then re-assert
     * the same position only if focus was dropped or recycled onto a
     * different card (never steal focus back from hero/chips/top bar).
     */
    private void notifyGridPreservingFocus() {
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
                if (now == null || (isInside(grid, now)
                        && !isInside(headerBox, now)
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

    private View firstFocusableCard(View v) {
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
    private void setRowsOverHero(boolean over) {
        if (!fixedHero || heroCarousel == null) return;
        if (over && heroCarousel.hasFocusOverride()) over = false;
        if (sceneOnly == over && over) { heroCarousel.setSceneOnly(true); return; }
        sceneOnly = over;
        heroCarousel.setSceneOnly(over);
    }

    /** 3D focus indicator: scale + rise + shadow, no yellow square/ring. */
    private void installCardFocus(View card, Runnable onFocus) {
        installCardFocus(card, null, null, 1.10f, onFocus);
    }

    /**
     * Same 3D lift plus a gold title (and gold play badge) while
     * focused: identity gold #D6A52C on text only, never a yellow
     * frame/fill. Title/badge may be null (rails/grid unchanged).
     */
    private void installCardFocus(View card, final TextView title,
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
    private final java.util.Map<Integer, String> rowCardMemory =
            new java.util.HashMap<>();
    private int focusMemRow = -1;
    private String focusMemCardKey;

    private void recordFocusMemory() {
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

    /** Card by stable key inside a row box, else clamped index. */
    private View rowCardByKey(View box, String key, int fallbackIdx) {
        LinearLayout row = posterRowIn(box);
        if (row != null && key != null)
            for (int i = 0; i < row.getChildCount(); i++)
                if (key.equals(row.getChildAt(i).getTag()))
                    return row.getChildAt(i);
        return rowCardAt(box, fallbackIdx);
    }

    private FocusDirectionPolicy.Zone classifyZone(View focused) {
        if (focused == null) {
            if (pendingGridPos >= 0)
                return FocusDirectionPolicy.Zone.PENDING_GRID;
            if (pendingRowIdx >= 0)
                return FocusDirectionPolicy.Zone.PENDING_ROW;
            return FocusDirectionPolicy.Zone.OTHER;
        }
        if (heroCarousel != null && isInside(heroCarousel, focused))
            return FocusDirectionPolicy.Zone.HERO;
        if (focused.getParent() == chipRow)
            return FocusDirectionPolicy.Zone.CHIPS;
        java.util.List<View> rows = homeRowBoxes();
        int r = focusedRowIdx(rows, focused);
        if (r >= 0)
            return r == 0 ? FocusDirectionPolicy.Zone.FIRST_ROW
                          : FocusDirectionPolicy.Zone.ROW;
        if (grid != null && isInside(grid, focused)
                && !isInside(headerBox, focused))
            return FocusDirectionPolicy.Zone.GRID;
        if (headerBox != null && isInside(headerBox, focused))
            return FocusDirectionPolicy.Zone.HEADER;
        return FocusDirectionPolicy.Zone.OTHER;
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN)
            return super.dispatchKeyEvent(e);
        userNavigated = true;
        recordFocusMemory();
        if (!fixedHero) return super.dispatchKeyEvent(e);
        FocusDirectionPolicy.Dir dir;
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                dir = FocusDirectionPolicy.Dir.LEFT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                dir = FocusDirectionPolicy.Dir.RIGHT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
                dir = FocusDirectionPolicy.Dir.UP; break;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                dir = FocusDirectionPolicy.Dir.DOWN; break;
            default:
                return super.dispatchKeyEvent(e);
        }
        View focused = getCurrentFocus();
        FocusDirectionPolicy.Zone zone = classifyZone(focused);
        FocusDirectionPolicy.Action action =
                FocusDirectionPolicy.decide(zone, dir);
        boolean left = dir == FocusDirectionPolicy.Dir.LEFT;
        boolean handled;
        switch (action) {
            case ROW_STEP: handled = rowStep(focused, left); break;
            case CHIP_STEP: handled = chipStep(focused, left); break;
            case GRID_STEP:
                handled = gridStep(focused, left,
                        dir == FocusDirectionPolicy.Dir.DOWN);
                break;
            case GRID_UP: handled = gridUp(focused); break;
            case PENDING_GRID_STEP: handled = pendingGridStep(dir, left); break;
            case PENDING_ROW_STEP: handled = pendingRowStep(left); break;
            case SWITCH_ROW_DOWN: handled = switchRowAction(1, focused); break;
            case SWITCH_ROW_UP: handled = switchRowAction(-1, focused); break;
            case HERO_TO_ROW: handled = heroToRow(); break;
            case HERO_ALIGN_TOP: handled = heroAlignTop(focused); break;
            case LEFT_EDGE_GUARD: handled = leftEdgeGuard(focused); break;
            default: handled = false; break;
        }
        return handled || super.dispatchKeyEvent(e);
    }

    private boolean rowStep(View focused, boolean left) {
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

    private boolean chipStep(View focused, boolean left) {
        int target = FocusDirectionPolicy.rowTarget(
                chipRow.indexOfChild(focused), chipRow.getChildCount(),
                UiAdaptive.isRtl(this), left);
        cancelPendingFocus();
        if (target >= 0) chipRow.getChildAt(target).requestFocus();
        return true;
    }

    private int gridPosOf(View focused) {
        View child = focused;
        while (child != null && child.getParent() != grid)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return RecyclerView.NO_POSITION;
        RecyclerView.ViewHolder vh = grid.getChildViewHolder(child);
        return vh == null ? RecyclerView.NO_POSITION
                : vh.getBindingAdapterPosition();
    }

    private boolean gridStep(View focused, boolean left, boolean down) {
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

    private boolean gridUp(View focused) {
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

    private void returnToHeroTop() {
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

    private boolean pendingGridStep(FocusDirectionPolicy.Dir dir,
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

    private boolean pendingRowStep(boolean left) {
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

    private boolean switchRowAction(int dir, View focused) {
        if (switchRow(dir)) return true;
        // Home ends at the news row: Down at the last row is consumed,
        // never a fall into chips/grid (deleted from Home, v1.99).
        if (dir > 0 && !liveMode
                && search.getText().toString().trim().isEmpty()) return true;
        // Up from the first row returns to the fixed Hero (owner bug:
        // rows never gave the Hero back).
        if (dir < 0 && focused != null && headerBox != null
                && isInside(headerBox, focused)
                && isFirstRowFocus(focused)
                && grid != null && heroCarousel != null && !liveMode) {
            returnToHeroTop();
            return true;
        }
        return false;
    }

    private boolean heroToRow() {
        // A pending row switch outranks the ladder (rapid repeats).
        if (pendingRowIdx >= 0 && switchRow(1)) return true;
        if (heroCarousel == null || heroCarousel.isChipFocused())
            return false;
        setRowsOverHero(true);
        // Focus memory: return to the remembered row/card by stable
        // key; first-card landing only when nothing is remembered.
        if (focusMemRow > 0 && restoreFocusMemory()) return true;
        if (focusFirstRowCard()) return true;
        setRowsOverHero(false);
        return false;
    }

    private boolean restoreFocusMemory() {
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

    private boolean heroAlignTop(View focused) {
        if (pendingRowIdx >= 0 && switchRow(-1)) return true;
        if (grid == null || heroCarousel == null || liveMode) return false;
        // Only consume UP when the header is scrolled away from the
        // top; aligned, the platform moves focus to Play/Details.
        boolean headerMisaligned = headerBox != null
                && headerBox.getTop() < grid.getPaddingTop();
        if (headerMisaligned) {
            grid.scrollToPosition(0);
            return true;
        }
        return false;
    }

    private boolean leftEdgeGuard(View focused) {
        // Left from the leftmost content must NOT jump to the R hub.
        if (focused == null) return false;
        View next = android.view.FocusFinder.getInstance().findNextFocus(
                (ViewGroup) getWindow().getDecorView(), focused,
                View.FOCUS_LEFT);
        return next == null || (!isInside(grid, next)
                && !isInside(headerBox, next)
                && !isInside(heroCarousel, next));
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
        if (isInside(heroCarousel, getCurrentFocus())) { heroFocusSettled = true; return; }
        final int gen = focusGen;
        heroCarousel.post(new Runnable() {
            @Override public void run() {
                if (gen != focusGen || userNavigated || hasReturnState) return;
                if (heroCarousel.requestInitialFocus()) heroFocusSettled = true;
            }
        });
    }

    private boolean focusFirstChannel() {
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(1);
        if (vh != null) return vh.itemView.requestFocus();
        return false;
    }

    private void showState(String text, boolean loading) {
        if (fixedHero && (snapshotShowing || !heroItems.isEmpty())) {
            if (stateBox != null) stateBox.setVisibility(View.GONE);
            return;
        }
        stateText.setText(text);
        spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (stateBtn != null) {
            stateBtn.setVisibility(loading ? View.GONE : View.VISIBLE);
            if (!loading) {
                stateBtn.setText(Store.loadSources().isEmpty()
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

    private java.util.List<String> orderedCategories(java.util.List<String> groups,
            java.util.Map<String, Integer> counts) {
        int mode = Store.settingInt("catorder", 0);
        if (mode == 1) return CategoryOrderPolicy.pinFirst(groups);
        if (mode == 2) {
            java.util.ArrayList<String> a = new java.util.ArrayList<>(groups);
            java.util.Collections.sort(a, String::compareToIgnoreCase);
            return CategoryOrderPolicy.pinFirst(a);
        }
        return CategoryOrderPolicy.order(groups, counts);
    }

    private void buildChips() {
        // Category list first: the signature must include it, or new
        // categories arriving with a refreshed catalogue never got
        // chips until the filter selection happened to change.
        java.util.LinkedHashSet<String> splitGroups = new java.util.LinkedHashSet<>();
        for (String g : Catalog.get().groups()) {
            if (g == null) continue;
            for (String part : g.split(";")) {
                String t = part.trim();
                if (!t.isEmpty()) splitGroups.add(t);
            }
        }
        java.util.List<String> categories = orderedCategories(
                new ArrayList<>(splitGroups), null);
        StringBuilder sb = new StringBuilder("chips|");
        sb.append(favOnly ? 1 : 0).append('|')
                .append(curGroup == null ? "" : curGroup).append('|')
                .append(Locale.getDefault().getLanguage()).append('|')
                .append(Store.settingInt("catorder", 0));
        for (String g : categories) sb.append('\u0001').append(g);
        String sig = sb.toString();
        if (sig.equals(lastChipSig)) return;
        lastChipSig = sig;
        // Capture the focused chip identity: removeAllViews destroys
        // it, and focus must land on the same category, not fallback.
        View focusedChip = getCurrentFocus();
        String focusGroup = null;
        boolean focusFav = false, hadChipFocus = false;
        if (focusedChip != null && focusedChip.getParent() == chipRow) {
            for (ChipInfo ci : chips) if (ci.tv == focusedChip) {
                hadChipFocus = true;
                focusGroup = ci.group;
                focusFav = ci.fav;
            }
        }
        final String chipFocusGroup = focusGroup;
        final boolean chipFocusFav = focusFav;
        final boolean[] chipFocusPending = {hadChipFocus};
        chipRow.removeAllViews();
        chips.clear();
        addChip(getString(R.string.chip_all), null, false);
        addChip(getString(R.string.chip_fav), null, true);
        // Owner order (same as Live): Quran, beIN Sports, beIN Entertainment,
        // Arab/Algerian, rest; every category reachable, no cap.
        // Freeze fix (v1.89 field: main thread blocked 2.5s on first
        // Down): hundreds of category pills were built in ONE main-thread
        // pass inside the RecyclerView header, so first measure/layout
        // froze the interface. Build in small batches across frames;
        // every category still arrives, none is capped away.
        final int chipGen = ++chipBuildGen;
        final java.util.List<String> pending = categories;
        final int[] nextChip = {0};
        Runnable[] batch = new Runnable[1];
        batch[0] = () -> {
            if (chipGen != chipBuildGen || isFinishing()) return;
            int end = Math.min(pending.size(), nextChip[0] + 24);
            for (int i = nextChip[0]; i < end; i++) {
                String g = pending.get(i);
                addChip(CategoryLabels.display(this, g), g, false);
            }
            nextChip[0] = end;
            refreshChips();
            if (chipFocusPending[0]) {
                View now = getCurrentFocus();
                if (now == null || now.getParent() != chipRow) {
                    for (ChipInfo ci : chips) {
                        boolean match = ci.fav == chipFocusFav
                                && (chipFocusGroup == null ? ci.group == null
                                        : chipFocusGroup.equals(ci.group));
                        if (match && ci.tv.requestFocus()) {
                            chipFocusPending[0] = false;
                            break;
                        }
                    }
                } else chipFocusPending[0] = false;
            }
            if (end < pending.size()) postDelayed(batch[0], 16);
        };
        batch[0].run();
    }

    private void addChip(String label, String group, boolean fav) {
        final ChipInfo ci = new ChipInfo();
        ci.group = group;
        ci.fav = fav;
        ci.tv = Theme.pill(this, label, false);
        ci.tv.setTextSize(13);
        ci.tv.setPadding(dp(16), dp(7), dp(16), dp(7));
        ci.tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cancelPendingFocus();
                favOnly = ci.fav;
                curGroup = ci.fav ? null : ci.group;
                refreshChips();
                applyFilter();
            }
        });
        chips.add(ci);
        chipRow.addView(ci.tv, lp(WRAP, WRAP, dp(8)));
    }

    /** Group match honouring ';'-joined provider categories. */
    private static boolean groupMatches(String group, String wanted) {
        if (group == null || wanted == null) return false;
        if (group.equals(wanted)) return true;
        for (String part : group.split(";"))
            if (part.trim().equals(wanted)) return true;
        return false;
    }

    private void refreshChips() {
        for (ChipInfo ci : chips) {
            boolean sel = ci.fav ? favOnly
                    : (!favOnly && (ci.group == null ? curGroup == null : ci.group.equals(curGroup)));
            Theme.setPillActive(ci.tv, sel);
        }
    }

    private long lastAutoSyncAttemptMs;
    private ConnectivityManager.NetworkCallback netCallback;
    private int lastKnownSourceCount = -1;
    private String lastRailSig = "\u0000";
    private String lastChipSig = "\u0000";
    private int chipBuildGen;

    /** Source health is signalled only by the avatar ring (green/red/amber). */
    private void refreshFreshnessLine() {
        if (freshText == null) return;
        long at = Catalog.get().lastUpdatedAt();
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

    private void refreshSourceBanner() {
        refreshSourceHealthRing();
    }

    private void refreshSourceHealthRing() {
        // TV: the in-page hub is never attached (top bar owns R) —
        // updating it was invisible work; refresh the real chrome.
        if (UiAdaptive.capabilities(this).tv) { AppNav.refreshChrome(this); return; }
        if (accountRingBg != null) accountRingBg.setStroke(dp(2), AppNav.sourceHealthColor());
    }

    private void applyFilter() {
        final String q = search.getText().toString().trim()
                .toLowerCase(Locale.ROOT);
        final boolean hideBad = Store.hideUnavailable();
        final boolean fav = favOnly;
        final String group = curGroup;
        final boolean live = liveMode;
        final List<Channel> all = Catalog.get().all();
        final java.util.Set<String> adultAllowed = Catalog.get().adultAllowedLabels();
        final boolean adultFilter = Catalog.adultFilterEnabled();
        final int gen = ++homeFilterGen;
        if (homeBg.isShutdown()) return;
        homeBg.execute(() -> {
            java.util.Set<String> disc =
                    Catalog.get().disconnectedLabels().keySet();
            ArrayList<Channel> out = new ArrayList<>();
            for (Channel c : all) {
                if (live && c.kind() != Channel.KIND_LIVE) continue;
                // Catalog normally publishes this gate already, but keep
                // explicit searches safe during the short async window
                // between a profile/filter change and DB republish.
                if (Catalog.get().isAdultBlocked(c, adultAllowed, adultFilter)) continue;
                if (hideBad && Catalog.get().healthStateFor(c.url) >= 2) continue;
                if (fav && !Store.isFav(c)) continue;
                if (group != null && !groupMatches(c.group, group)) continue;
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

    /** "4K"/"FHD"/"HD"/"SD" token from a channel name, "" when none is advertised. */
    private static String qualityBadge(String name) {
        return Theme.qualityBadge(name);
    }

    // ------------------------------------------------------------------ discovery (hero + rails)

    private final HeroCarousel.ActionListener heroActions = new HeroCarousel.ActionListener() {
        @Override public void onPlay(Channel c) { playHero(c); }
        @Override public void onDetails(Channel c) { detailsHero(c); }
    };

    private boolean heroHasContent() {
        return !heroItems.isEmpty()
                || (heroCarousel != null && heroCarousel.hasMatchSlide());
    }

    private final HeroCarousel.MatchListener matchActions =
            new HeroCarousel.MatchListener() {
        @Override public void onWatch(Channel c) {
            if (c == null) return;
            List<Channel> list = new ArrayList<>(matchChannels);
            if (!list.contains(c)) list.add(0, c);
            Catalog.get().setPlaylist(list);
            openPlayer(list.indexOf(c));
        }
        @Override public boolean onRemind(MatchPolicy.Fixture f, Channel best) {
            boolean set = MatchReminder.toggle(HomeActivity.this, f, best);
            if (set) {
                maybeRequestNotificationPermission();
                Toast.makeText(HomeActivity.this, getString(
                        R.string.match_remind_on,
                        MatchPolicy.algiersClock(f.kickoffMs)),
                        Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(HomeActivity.this, R.string.match_remind_off,
                        Toast.LENGTH_SHORT).show();
            }
            return set;
        }
        @Override public boolean reminderSet(MatchPolicy.Fixture f) {
            return MatchReminder.isSet(f);
        }
        @Override public void onDetails(MatchPolicy.Fixture f,
                                        List<Channel> channels) {
            showMatchDetails(f, channels);
        }
    };

    /** Match Details: league, teams, Algeria date/time, countdown or
     *  live state, broadcasters from the user's own sources only. */
    private void showMatchDetails(MatchPolicy.Fixture f,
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
    private FrameLayout matchCrestView(String team, int sizeDp) {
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

    private void maybeRequestNotificationPermission() {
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

    /** Fixtures refresh (bg); slide + upcoming row update on arrival. */
    private void refreshMatch() {
        MatchClient.refresh(this, (top, upcoming) -> {
            if (isFinishing() || liveMode) return;
            matchFixture = top;
            upcomingFixtures = upcoming == null ? new ArrayList<>() : upcoming;
            resolveMatchChannels();
            buildMatchRow();
            if (top != null && heroCarousel != null) {
                heroCarousel.setVisibility(View.VISIBLE);
                if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
                if (!focusedOnce && UiAdaptive.capabilities(this).tv) {
                    focusedOnce = true;
                    postInitialFocus();
                }
            }
        });
    }

    /** Broadcaster chips from the user's own catalogue only: live,
     *  non-adult, healthy preferred (dead-health dropped when any
     *  healthy alternative exists). */
    private void resolveMatchChannels() {
        if (matchFixture == null || heroCarousel == null) {
            if (heroCarousel != null)
                heroCarousel.setMatchSlide(null, null, matchActions);
            return;
        }
        final MatchPolicy.Fixture fixture = matchFixture;
        final List<Channel> all = Catalog.get().all();
        final int gen = ++matchGen;
        if (homeBg.isShutdown()) return;
        homeBg.execute(() -> {
            List<Channel> pool = new ArrayList<>();
            java.util.Set<String> adultAllowed =
                    Catalog.get().adultAllowedLabels();
            for (Channel c : all) {
                if (c.kind() != Channel.KIND_LIVE) continue;
                if (Catalog.get().isAdultBlocked(c, adultAllowed)) continue;
                pool.add(c);
            }
            List<Channel> picked = MatchPolicy.pickChannels(
                    pool, fixture.league, 8);
            List<Channel> healthy = new ArrayList<>();
            for (Channel c : picked)
                if (Catalog.get().healthStateFor(c.url) < 2) healthy.add(c);
            List<Channel> chosen = healthy.isEmpty() ? picked : healthy;
            final List<Channel> capped = new ArrayList<>(chosen.subList(0,
                    Math.min(4, chosen.size())));
            h.post(() -> {
                if (gen != matchGen || isFinishing()
                        || matchFixture == null
                        || !fixture.id().equals(matchFixture.id())) return;
                boolean sameFixture =
                        fixture.id().equals(matchChannelsFixtureId);
                int decision = TrustPolicy.matchMergeDecision(sameFixture,
                        Catalog.get().isCatalogueComplete()
                                && Catalog.get().state() == Catalog.State.READY,
                        capped.size(),
                        sameFixture ? matchChannels.size() : 0);
                if (decision == TrustPolicy.MATCH_REPLACE) {
                    matchChannels = capped;
                    matchChannelsFixtureId = fixture.id();
                    MatchClient.persistChips(fixture, matchChannels);
                } else if (decision == TrustPolicy.MATCH_CLEAR) {
                    matchChannels = new ArrayList<>();
                    matchChannelsFixtureId = fixture.id();
                    MatchClient.clearChips();
                }
                heroCarousel.setMatchSlide(fixture, matchChannels, matchActions);
                DiagLog.log(this, "match channels matched=" + capped.size()
                        + " shown=" + matchChannels.size()
                        + " complete=" + Catalog.get().isCatalogueComplete());
            });
        });
    }

    /** In-app reminder surface while the app is open (notification is
     *  the background path): once per fixture, inside the 10m window. */
    private void checkMatchReminderAlert() {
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

    /** Upcoming-matches row under the Hero (model). Card OK watches the
     *  best matched channel for that league, else toggles a reminder. */
    private void buildMatchRow() {
        if (matchRowBox == null || matchRow == null) return;
        int focusIdx = focusedRowCardIdx(getCurrentFocus());
        boolean hadFocus = getCurrentFocus() != null
                && isInside(matchRow, getCurrentFocus());
        matchRow.removeAllViews();
        matchCountdownViews.clear();
        matchCountdownFixtures.clear();
        cancelDelayed(matchCountdownTick);
        if (upcomingFixtures.isEmpty() || liveMode) {
            matchRowBox.setVisibility(View.GONE);
            // If Match was the active TV row, remove its stale row tag
            // before recalculating the one-row ladder. Otherwise the
            // hidden row remains treated as active and Down/Up can land
            // on an empty strip after a fixture expires.
            matchRowBox.setTag(null);
            applyOneRow();
            refreshFirstRowContainer();
            if (hadFocus && getCurrentFocus() == null) {
                final int gen = focusGen;
                matchRowBox.post(() -> {
                    if (gen == focusGen && getCurrentFocus() == null
                            && !focusFirstRowCard()
                            && heroCarousel != null && !sceneOnly)
                        heroCarousel.requestInitialFocus();
                });
            }
            return;
        }
        boolean ar = UiAdaptive.isRtl(this);
        long now = System.currentTimeMillis();
        int i = 0;
        for (final MatchPolicy.Fixture f : upcomingFixtures) {
            LinearLayout card = new LinearLayout(this);
            card.setTag("match:" + f.id()); // stable focus-memory identity
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(18), dp(14), dp(18), dp(14));
            card.setFocusable(true);
            card.setClickable(true);
            final GradientDrawable bg = Theme.rounded(this, 0xE6171717, 14); // landscape match card, black-gold
            card.setBackground(bg);
            card.setOnFocusChangeListener((v, foc) -> {
                if (foc) setRowsOverHero(true);
                GradientDrawable g = Theme.rounded(HomeActivity.this,
                        foc ? 0xE62A2110 : 0xE6171717, 14);
                v.setBackground(g);
                // No bringToFront (child reorder breaks row stepping);
                // elevation + translationZ carry the lift.
                v.setElevation(foc ? dp(24) : 0f);
                v.animate().translationY(foc ? -dp(6) : 0f)
                        .translationZ(foc ? dp(24) : 0f)
                        .scaleX(foc ? 1.05f : 1f)
                        .scaleY(foc ? 1.05f : 1f)
                        .setDuration(Theme.FOCUS_MS).start();
            });
            int dd = MatchPolicy.dayDistance(f.kickoffMs, now);
            String when = getString(dd <= 0 ? R.string.match_today
                    : dd == 1 ? R.string.match_tomorrow
                    : R.string.match_in_days, dd)
                    + " " + MatchPolicy.algiersDate(f.kickoffMs)
                    + (f.hasTime ? " \u00B7 "
                            + MatchPolicy.algiersClock(f.kickoffMs) + " "
                            + getString(R.string.match_algiers_time) : "");
            TextView head = Theme.text(this,
                    MatchPolicy.leagueName(f.league, ar) + " \u00B7 " + when,
                    11, Theme.GOLD, true);
            head.setSingleLine(true);
            card.addView(head);
            TextView teams = Theme.text(this,
                    MatchPolicy.teamName(f.team1, ar) + "  VS  "
                            + MatchPolicy.teamName(f.team2, ar),
                    15, Theme.TEXT, true);
            teams.setMaxLines(2);
            teams.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tlp2 =
                    new LinearLayout.LayoutParams(MATCH, WRAP);
            tlp2.topMargin = dp(6);
            card.addView(teams, tlp2);
            // Both crests (loaded, initial-shield fallback) + gold VS.
            LinearLayout crests = new LinearLayout(this);
            crests.setOrientation(LinearLayout.HORIZONTAL);
            crests.setGravity(Gravity.CENTER_VERTICAL);
            crests.addView(matchCrestView(f.team1, 64));
            TextView vs = Theme.text(this, "VS", 14, Theme.GOLD, true);
            vs.setGravity(Gravity.CENTER);
            vs.setIncludeFontPadding(false);
            LinearLayout.LayoutParams vsLp =
                    new LinearLayout.LayoutParams(WRAP, WRAP);
            vsLp.setMarginStart(dp(14));
            vsLp.setMarginEnd(dp(14));
            crests.addView(vs, vsLp);
            crests.addView(matchCrestView(f.team2, 64));
            TextView countdown = Theme.text(this,
                    MatchPolicy.isLive(f, now)
                            ? getString(R.string.match_live_now)
                            : MatchPolicy.countdownHms(f.kickoffMs - now),
                    15, Theme.GOLD, true);
            countdown.setIncludeFontPadding(false);
            countdown.setSingleLine(true);
            LinearLayout.LayoutParams cdLp =
                    new LinearLayout.LayoutParams(WRAP, WRAP);
            cdLp.setMarginStart(dp(16));
            crests.addView(countdown, cdLp);
            matchCountdownViews.add(countdown);
            matchCountdownFixtures.add(f);
            LinearLayout.LayoutParams crLp =
                    new LinearLayout.LayoutParams(MATCH, WRAP);
            crLp.topMargin = dp(10);
            card.addView(crests, crLp);
            card.setOnClickListener(v -> {
                List<Channel> pool = new ArrayList<>();
                java.util.Set<String> adultAllowed =
                        Catalog.get().adultAllowedLabels();
                for (Channel c : Catalog.get().all()) {
                    if (c.kind() != Channel.KIND_LIVE) continue;
                    if (Catalog.get().isAdultBlocked(c, adultAllowed)) continue;
                    pool.add(c);
                }
                List<Channel> chans = MatchPolicy.pickChannels(pool, f.league, 4);
                if (!chans.isEmpty()) {
                    Catalog.get().setPlaylist(chans);
                    openPlayer(0);
                } else {
                    boolean set = MatchReminder.toggle(this, f, null);
                    Toast.makeText(this, set ? getString(
                            R.string.match_remind_on,
                            MatchPolicy.algiersClock(f.kickoffMs))
                            : getString(R.string.match_remind_off),
                            Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    dp(340), dp(170)); // wide match card
            clp.setMarginStart(i == 0 ? 0 : dp(12));
            matchRow.addView(card, clp);
            i++;
        }
        matchRowBox.setVisibility(View.VISIBLE);
        if (hadFocus && getCurrentFocus() == null
                && matchRow.getChildCount() > 0)
            matchRow.getChildAt(Math.max(0, Math.min(focusIdx,
                    matchRow.getChildCount() - 1))).requestFocus();
        applyOneRow();
        refreshFirstRowContainer();
        if (!matchCountdownViews.isEmpty())
            postDelayed(matchCountdownTick, 1000L);
    }

    /** Background pass over the unified catalogue: rails + hero candidates. */
    private List<Channel> lastDiscoveryAll;

    private void rebuildDiscovery() {
        if (liveMode || railsBox == null) return;
        // Local catalogue is usable immediately; don't wait for the network refresh.
        final List<Channel> all = Catalog.get().all();
        if (all.isEmpty()) return;
        // Same resident list object = same content: skip the full-catalogue
        // discovery scan (re-publishes during a refresh cycle re-ran it).
        if (all == lastDiscoveryAll) return;
        lastDiscoveryAll = all;
        final int buildGen = ++discoveryGen;
        final java.util.Set<String> adultAllowed = Catalog.get().adultAllowedLabels();
        final boolean hideBad = Store.hideUnavailable();
        final boolean radioHome = SettingsPolicy.radioHomeOn(Store.settingInt("radiohome", 0));
        final List<Store.HistoryEntry> history = new ArrayList<>(Store.historyList());
        new Thread(() -> {
            final List<Channel> movies = new ArrayList<>();
            final List<Channel> series = new ArrayList<>();
            // Deeper featured-candidate pools: the first 24 catalogue
            // items may all lack a TMDB backdrop; the pipeline walks
            // further instead of settling for a washed poster.
            final List<Channel> deepMovies = new ArrayList<>();
            final List<Channel> deepSeries = new ArrayList<>();
            final List<Channel> live = new ArrayList<>();
            final List<Channel> favs = new ArrayList<>();
            for (Channel c : all) {
                if (!radioHome && SettingsPolicy.isRadioChannel(c.group, c.sourceName)) continue;
                if (hideBad && Catalog.get().healthStateFor(c.url) >= 2) continue;
                if (Catalog.get().isAdultBlocked(c, adultAllowed)) continue;
                int kind = c.kind();
                // A live channel misfiled as VOD never enters movie/
                // series rails (audit: rails showed live channels only).
                if (kind != Channel.KIND_LIVE
                        && Channel.looksLive(c.name, c.group)) kind = Channel.KIND_LIVE;
                if (kind == Channel.KIND_MOVIE) {
                    if (movies.size() < 24) movies.add(c);
                    if (deepMovies.size() < 80) deepMovies.add(c);
                } else if (kind == Channel.KIND_SERIES) {
                    if (series.size() < 24) series.add(c);
                    if (deepSeries.size() < 80) deepSeries.add(c);
                }
                else if (kind == Channel.KIND_LIVE && live.size() < 24) live.add(c);
                if (favs.size() < 24 && Store.isFav(c)) favs.add(c);
            }
            // Local discovery: same-group titles as the most recent history entry.
            final List<Channel> because = new ArrayList<>();
            final String becauseTitle;
            {
                String bGroup = null;
                String bTitle = "";
                for (Store.HistoryEntry e : history) {
                    if (e.group == null || e.group.isEmpty()) continue;
                    if (Catalog.get().isAdultBlocked(new Channel(e.name, e.url, e.group, e.logo), adultAllowed)) continue;
                    bGroup = e.group;
                    bTitle = e.name == null ? "" : e.name;
                    break;
                }
                if (bGroup != null) {
                    for (Channel c : all) {
                        if (because.size() >= 24) break;
                        if (!radioHome && SettingsPolicy.isRadioChannel(c.group, c.sourceName)) continue;
                        if (!bGroup.equals(c.group)) continue;
                        // Because-row is VOD discovery, never live logos.
                        if (c.kind() == Channel.KIND_LIVE
                                || Channel.looksLive(c.name, c.group)) continue;
                        if (hideBad && Catalog.get().healthStateFor(c.url) >= 2) continue;
                        if (Catalog.get().isAdultBlocked(c, adultAllowed)) continue;
                        if (c.name != null && c.name.equals(bTitle)) continue;
                        because.add(c);
                    }
                }
                becauseTitle = bTitle;
            }
            // Featured candidates: resume, favourites, then movies/series
            // interleaved from the deep pools. On TV a candidate is only
            // a CANDIDATE: it enters the rotation solely when TMDB
            // enrichment returns a real backdrop (featuredGate). Live
            // channels and channel logos can never qualify, whatever
            // group the provider filed them under.
            final List<Channel> candidates = new ArrayList<>();
            // Watched/started titles never enter Hero rotation (owner
            // 2026-12-17): Continue Watching is their place (first row);
            // the next unwatched title replaces them in Hero.
            for (Channel c : favs) {
                if (candidates.size() >= 2) break;
                if (candidateOk(c)) addUnique(candidates, c);
            }
            int mi = 0, si = 0;
            while (candidates.size() < 48
                    && (mi < deepMovies.size() || si < deepSeries.size())) {
                if (mi < deepMovies.size()) {
                    Channel c = deepMovies.get(mi++);
                    if (candidateOk(c)) addUnique(candidates, c);
                }
                if (si < deepSeries.size() && candidates.size() < 48) {
                    Channel c = deepSeries.get(si++);
                    if (candidateOk(c)) addUnique(candidates, c);
                }
            }
            candidates.removeIf(HeroCarousel::isWatched);
            // Dedupe across rails (because -> movies -> series -> live;
            // favourites stay intentional) and order the Live rail by
            // the owner category order (Qur'an, Nature, beIN...).
            {
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (Channel c : because) seen.add(c.key());
                movies.removeIf(c -> !seen.add(c.key()));
                series.removeIf(c -> !seen.add(c.key()));
                live.removeIf(c -> !seen.add(c.key()));
                java.util.Collections.sort(live, (a, b) -> Integer.compare(
                        CategoryOrderPolicy.rank(a.group),
                        CategoryOrderPolicy.rank(b.group)));
            }
            // Snapshot honesty: shown item adult-blocked, or gone from a
            // fully-loaded catalogue, forces a swap. A partial catalogue
            // (<200) never declares an item gone.
            if (snapshotShowing && !snapshotKeys.isEmpty()) {
                String curKey = snapshotKeys.get(Math.min(
                        heroCarousel == null ? 0 : heroCarousel.currentIndex(),
                        snapshotKeys.size() - 1));
                boolean gone = false;
                boolean found = false;
                for (Channel c : all) {
                    if (c.key().equals(curKey)) {
                        found = true;
                        gone = Catalog.get().isAdultBlocked(c, adultAllowed);
                        break;
                    }
                }
                if (!found && all.size() >= 200) gone = true;
                snapshotCurrentGone = gone;
            }
            // Pipeline first pass: TMDB disk-cache proven candidates
            // first (stable), so reopen proves without network waits.
            {
                TmdbClient.init(HomeActivity.this);
                final boolean arBg = UiAdaptive.isRtl(HomeActivity.this);
                java.util.Collections.sort(candidates, (a, b) -> {
                    boolean ga = HeroPolicy.featuredGate(a.kind(),
                            TmdbPolicy.cleanTitle(a.name),
                            TmdbClient.cachedDisk(a, arBg).backdrop);
                    boolean gb = HeroPolicy.featuredGate(b.kind(),
                            TmdbPolicy.cleanTitle(b.name),
                            TmdbClient.cachedDisk(b, arBg).backdrop);
                    return Boolean.compare(gb, ga);
                });
            }
            // Poster fallback set (phone pre-enrichment / no TMDB): first eligible six.
            final List<Channel> hero = new ArrayList<>();
            for (Channel c : candidates) {
                if (hero.size() >= 6) break;
                if (HeroPolicy.eligible(c.kind(), TmdbPolicy.cleanTitle(c.name), c.logo))
                    addUnique(hero, c);
            }
            runOnUiThread(() -> {
                if (buildGen != discoveryGen || isFinishing()) return;
                PlatformCapabilities caps = UiAdaptive.capabilities(HomeActivity.this);
                boolean tvHero = caps.tv;
                TmdbClient.init(HomeActivity.this);
                if (TmdbClient.configured() && !candidates.isEmpty()) {
                    if (!snapshotShowing) {
                        // Honest black featured fallback while enrichment
                        // populates; each backdrop-proven title joins live.
                        // TV: honest black. Phone: poster Hero stays up
                        // while the cinematic pipeline enriches behind it.
                        heroItems = tvHero ? new ArrayList<>() : hero;
                        if (heroCarousel != null) {
                            heroCarousel.setVisibility(View.VISIBLE);
                            if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                            heroCarousel.setItems(tvHero ? new ArrayList<>() : hero, heroActions);
                            if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
                        }
                    }
                    // Snapshot showing: NEVER reset to empty black; the
                    // pipeline refreshes behind it and swaps by policy.
                    startHeroPipeline(candidates);
                } else if (snapshotShowing) {
                    // No candidates/TMDB but a proven snapshot is on
                    // screen: keep the honest scene, do not collapse.
                    if (heroCarousel != null) heroCarousel.setVisibility(View.VISIBLE);
                } else if (matchFixture != null) {
                    // No featured backdrop, but a top match is on: the
                    // stadium slide stands alone, Hero stays full-screen.
                    heroPipelineGen++;
                    heroItems = new ArrayList<>();
                    if (heroCarousel != null) {
                        heroCarousel.setItems(new ArrayList<>(), heroActions);
                        heroCarousel.setVisibility(View.VISIBLE);
                        if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                        if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
                    }
                } else if (tvHero) {
                    // No TMDB key / no candidates: no fake scene at all —
                    // the Hero collapses and rows move under the top bar.
                    heroPipelineGen++;
                    heroItems = new ArrayList<>();
                    if (heroCarousel != null) {
                        heroCarousel.setItems(new ArrayList<>(), heroActions);
                        heroCarousel.setVisibility(View.GONE);
                        if (heroSpacer != null) heroSpacer.setVisibility(View.GONE);
                        if (discoveryBox != null)
                            discoveryBox.setPadding(0,
                                    dp(TopBarPolicy.TOPBAR_HEIGHT_DP + 8), 0, 0);
                    }
                } else {
                    heroItems = hero;
                    if (heroCarousel != null) {
                        heroCarousel.setItems(hero, heroActions);
                        boolean empty = hero.isEmpty();
                        heroCarousel.setVisibility(empty ? View.GONE : View.VISIBLE);
                        if (!empty && savedHeroIndex > 0)
                            heroCarousel.showIndex(Math.min(savedHeroIndex, hero.size() - 1));
                    }
                }
                // Quiet prefetch of upcoming rail artwork (low priority;
                // visible loads always jump ahead in ImageLoader).
                int warmed = 0;
                for (List<Channel> rail : new List[]{movies, series}) {
                    for (Channel c : rail) {
                        if (warmed >= 18) break;
                        if (c.logo != null && !c.logo.isEmpty()) {
                            ImageLoader.prefetch(HomeActivity.this, c.logo, dp(160), dp(160));
                            warmed++;
                        }
                    }
                }
                String sig = (radioHome ? "r1|" : "r0|") + System.identityHashCode(all) + "|" + movies.size() + "|" + series.size()
                        + "|" + live.size() + "|" + favs.size() + "|" + because.size()
                        + "|" + (movies.isEmpty() ? "" : movies.get(0).key())
                        + "|" + (series.isEmpty() ? "" : series.get(0).key())
                        + "|" + (live.isEmpty() ? "" : live.get(0).key())
                        + "|" + (favs.isEmpty() ? "" : favs.get(0).key())
                        + "|" + (because.isEmpty() ? "" : because.get(0).key());
                boolean railsChanged = !sig.equals(railsSignature);
                if (railsChanged) {
                    railsSignature = sig;
                    // v1.99: rails left Home; discovery only feeds Hero.
                    if (railsBox != null) {
                        railsBox.removeAllViews();
                        railsBox.setVisibility(View.GONE);
                    }
                }
                if (!UiAdaptive.capabilities(HomeActivity.this).tv
                        && !hero.isEmpty() && !focusedOnce) {
                    // Claim the first focus only once real hero content exists: an empty
                    // carousel has no Play button, and the fallback focus would land in
                    // the rails and scroll the hero out of view.
                    focusedOnce = true;
                    postInitialFocus();
                } else if (railsChanged) {
                    restoreHeroFocus();
                }
            });
        }).start();
    }

    /** Basic featured candidacy: movie/series, clean title, not a live
     *  brand. The backdrop gate is applied after enrichment on TV. */
    private static boolean candidateOk(Channel c) {
        int k = c.kind();
        if (k != Channel.KIND_MOVIE && k != Channel.KIND_SERIES) return false;
        if (Channel.looksLive(c.name, c.group)) return false;
        return TmdbPolicy.cleanTitle(c.name).trim().length() >= 2;
    }

    /**
     * Sequential TMDB enrichment of featured candidates (Hero priority,
     * ahead of grid posters). Only backdrop-proven titles join the
     * rotation, incrementally; the first one claims initial focus.
     * Exhausted with none proven: Hero collapses, rows move up.
     */
    private void startHeroPipeline(final List<Channel> candidates) {
        final int gen = ++heroPipelineGen;
        final boolean ar = UiAdaptive.isRtl(this);
        // Candidates arrive proven-first (TMDB disk cache, bg thread).
        final List<Channel> ordered = new ArrayList<>(candidates);
        final List<Channel> proven = new ArrayList<>();
        final int[] pos = {0};
        final Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (gen != heroPipelineGen || isFinishing()) return;
            boolean done = proven.size() >= 6 || pos[0] >= ordered.size();
            if (done) {
                applyProven(proven, true);
                return;
            }
            final Channel c = ordered.get(pos[0]++);
            TmdbClient.enrichAs(c, c.kind(), ar, TmdbClient.PRIORITY_HERO, meta -> {
                if (gen != heroPipelineGen || isFinishing()) return;
                if (meta.found && HeroPolicy.featuredGate(c.kind(),
                        TmdbPolicy.cleanTitle(c.name), meta.backdrop)) {
                    addUnique(proven, c);
                    applyProven(proven, false);
                }
                step[0].run();
            });
        };
        step[0].run();
    }

    /**
     * Proven set vs snapshot, by HeroSnapshotPolicy: keep the snapshot
     * scene until >=3 proven / shown item gone / same set (silent
     * resolve). Never flicker back to empty black.
     */
    private void applyProven(List<Channel> proven, boolean pipelineDone) {
        if (heroCarousel == null) return;
        List<String> provenKeys = new ArrayList<>();
        for (Channel c : proven) provenKeys.add(c.key());
        int decision = HeroSnapshotPolicy.decide(
                snapshotShowing ? snapshotKeys : new ArrayList<>(),
                provenKeys, snapshotCurrentGone, pipelineDone);
        // A queued Watch/Details resolves the moment its channel proves.
        if (pendingHeroKey != null) {
            for (Channel c : proven) {
                if (c.key().equals(pendingHeroKey)) {
                    String key = pendingHeroKey;
                    boolean details = pendingHeroDetails;
                    pendingHeroKey = null;
                    heroItems = new ArrayList<>(proven);
                    if (details) detailsHero(c); else playHero(c);
                    break;
                }
            }
        }
        switch (decision) {
            case HeroSnapshotPolicy.SWAP_RESOLVE_SILENT:
                heroItems = new ArrayList<>(proven);
                heroCarousel.setItems(new ArrayList<>(proven), heroActions);
                heroCarousel.clearMetaOverrides();
                snapshotShowing = false;
                HeroSnapshotStore.save(this, proven, heroCarousel.currentIndex());
                break;
            case HeroSnapshotPolicy.SWAP_REPLACE:
                heroItems = new ArrayList<>(proven);
                heroCarousel.setVisibility(View.VISIBLE);
                if (heroSpacer != null) heroSpacer.setVisibility(View.VISIBLE);
                if (discoveryBox != null) discoveryBox.setPadding(0, 0, 0, 0);
                heroCarousel.setItems(new ArrayList<>(proven), heroActions);
                heroCarousel.clearMetaOverrides();
                snapshotShowing = false;
                snapshotCurrentGone = false;
                if (!focusedOnce) {
                    focusedOnce = true;
                    postInitialFocus();
                }
                if (proven.size() >= 3 || pipelineDone)
                    HeroSnapshotStore.save(this, proven,
                            heroCarousel.currentIndex());
                break;
            case HeroSnapshotPolicy.SWAP_COLLAPSE:
                if (!UiAdaptive.capabilities(this).tv) break; // phone keeps poster Hero
                snapshotShowing = false;
                heroItems = new ArrayList<>();
                heroCarousel.setItems(new ArrayList<>(), heroActions);
                if (matchFixture != null) {
                    // Match slide survives a featured collapse.
                    heroCarousel.setVisibility(View.VISIBLE);
                    break;
                }
                heroCarousel.setVisibility(View.GONE);
                if (heroSpacer != null) heroSpacer.setVisibility(View.GONE);
                if (discoveryBox != null)
                    discoveryBox.setPadding(0,
                            dp(TopBarPolicy.TOPBAR_HEIGHT_DP + 8), 0, 0);
                break;
            default: // KEEP: snapshot (or honest black) stays
                if (UiAdaptive.capabilities(this).tv && !snapshotShowing && proven.isEmpty()
                        && pipelineDone && matchFixture == null) {
                    heroCarousel.setVisibility(View.GONE);
                    if (heroSpacer != null) heroSpacer.setVisibility(View.GONE);
                    if (discoveryBox != null)
                        discoveryBox.setPadding(0,
                                dp(TopBarPolicy.TOPBAR_HEIGHT_DP + 8), 0, 0);
                }
                break;
        }
    }

    private static void addUnique(List<Channel> out, Channel c) {
        for (Channel x : out) if (x.key().equals(c.key())) return;
        out.add(c);
    }

    private void openSeeAll(String tab) {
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

    private Channel resolveByKey(String key) {
        for (Channel x : Catalog.get().all())
            if (x.key().equals(key) && x.url != null && !x.url.isEmpty()) return x;
        return null;
    }

    private void playHero(Channel c) {
        if (c.url == null || c.url.isEmpty()) {
            Channel resolved = resolveByKey(c.key());
            if (resolved == null) {
                // Honest queue: play the moment the pipeline resolves it.
                pendingHeroKey = c.key();
                pendingHeroDetails = false;
                Toast.makeText(this, R.string.state_loading,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            c = resolved;
        }
        List<Channel> list = new ArrayList<>();
        for (Channel x : heroItems) if (x.kind() == c.kind()) list.add(x);
        if (list.isEmpty()) list.add(c);
        Catalog.get().setPlaylist(list);
        openPlayer(list.indexOf(c));
    }

    private void detailsHero(Channel c) {
        if (c.url == null || c.url.isEmpty()) {
            Channel resolved = resolveByKey(c.key());
            if (resolved == null) {
                pendingHeroKey = c.key();
                pendingHeroDetails = true;
                Toast.makeText(this, R.string.state_loading,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            c = resolved;
        }
        List<Channel> all = Catalog.get().all();
        int found = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).key().equals(c.key())) { found = i; break; }
        }
        if (found < 0) { playHero(c); return; }
        Catalog.get().setPlaylist(all);
        Intent di = new Intent(this, DetailActivity.class);
        di.putExtra("pos", found);
        startActivity(di);
    }

    // ------------------------------------------------------------------ continue watching

    private String shortDuration(long ms) {
        long totalMin = Math.max(1, ms / 60000L);
        long hours = totalMin / 60L;
        long minutes = totalMin % 60L;
        return hours > 0 ? getString(R.string.dur_hm, hours, minutes)
                : getString(R.string.dur_m, minutes);
    }

    /** Focus-aware Hero (owner 2026-12-17): stable 300ms focus on a
     *  movie/series replaces the sports Hero (crossfade, fixed height);
     *  the old detail panel never collides with the match slide. OK
     *  still opens the focused card (its own click listener). */
    private void showSelectedDetail(Channel c, String extra) {
        if (c == null) return;
        if (selDetail != null) selDetail.setVisibility(View.GONE);
        if (heroCarousel == null || !fixedHero) return;
        if (c.kind() == Channel.KIND_LIVE) { clearFocusHero(); setRowsOverHero(true); return; }
        if (c.key().equals(focusHeroKey)) return;
        focusHeroKey = c.key();
        if (focusHeroRunnable != null) cancelDelayed(focusHeroRunnable);
        final Channel target = c;
        final int gen = focusGen;
        focusHeroRunnable = () -> {
            if (gen == focusGen && target.key().equals(focusHeroKey)
                    && !isFinishing())
                heroCarousel.showFocused(target, heroActions, extra);
        };
        postDelayed(focusHeroRunnable, 300L);
    }


    /** Important-news row (owner 2026-12-20). Empty = hidden quietly. */
    private void buildNewsRow(List<NewsPolicy.Item> items) {
        if (newsBox == null || newsRow == null || liveMode) return;
        if (Store.settingInt("newsrow", 0) != 0) {
            newsBox.setVisibility(View.GONE);
            return;
        }
        int focusIdx = getCurrentFocus() != null
                && isInside(newsRow, getCurrentFocus())
                ? focusedRowCardIdx(getCurrentFocus()) : -1;
        boolean hadFocus = focusIdx >= 0;
        newsRow.removeAllViews();
        if (items == null || items.isEmpty()) {
            newsBox.setVisibility(View.GONE);
            // Match the expiry path: an active News row must not keep its
            // old "homeRow" tag after its cards disappear. Recompute the
            // remaining row before trying to restore focus.
            newsBox.setTag(null);
            applyOneRow();
            refreshFirstRowContainer();
            if (hadFocus && getCurrentFocus() == null) {
                final int gen = focusGen;
                newsBox.post(() -> {
                    if (gen == focusGen && getCurrentFocus() == null
                            && !focusFirstRowCard()
                            && heroCarousel != null && !sceneOnly)
                        heroCarousel.requestInitialFocus();
                });
            }
            return;
        }
        newsLoaded = true;
        final boolean tv = UiAdaptive.capabilities(this).tv;
        final boolean ar = UiAdaptive.isRtl(this);
        long now = System.currentTimeMillis();
        int i = 0;
        for (final NewsPolicy.Item n : items) {
            LinearLayout card = new LinearLayout(this);
            card.setTag(n.key()); // stable focus-memory identity
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setBackground(Theme.rounded(this, 0xE6171717, 14));
            card.setClipChildren(true);
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                }
            });
            card.setClipToOutline(true);
            android.widget.ImageView img = new android.widget.ImageView(this);
            img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(0xFF111111);
            card.addView(img, new LinearLayout.LayoutParams(MATCH, dp(tv ? 120 : 96)));
            if (n.image != null && !n.image.isEmpty())
                ImageLoader.load(img, n.image, dp(320), dp(180));
            TextView title = Theme.text(this, n.title, tv ? 14 : 13,
                    Theme.TEXT, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(dp(12), dp(8), dp(12), 0);
            card.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
            String rel = NewsPolicy.relative(n.pubMs, now, ar);
            TextView meta = Theme.text(this,
                    n.source + (rel.isEmpty() ? "" : "  \u00B7  " + rel),
                    11, Theme.GOLD, true);
            meta.setMaxLines(1);
            meta.setPadding(dp(12), dp(4), dp(12), dp(10));
            card.addView(meta, new LinearLayout.LayoutParams(MATCH, WRAP));
            installCardFocus(card, title, null, 1.05f,
                    () -> setRowsOverHero(true));
            card.setOnClickListener(v -> showNewsSummary(n));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    dp(tv ? 320 : 260), dp(tv ? 216 : 188));
            clp.setMarginStart(i == 0 ? 0 : dp(12));
            newsRow.addView(card, clp);
            i++;
        }
        newsBox.setVisibility(View.VISIBLE);
        applyOneRow();
        refreshFirstRowContainer();
        if (hadFocus && getCurrentFocus() == null
                && newsRow.getChildCount() > 0)
            newsRow.getChildAt(Math.max(0, Math.min(focusIdx,
                    newsRow.getChildCount() - 1))).requestFocus();
    }

    /** News summary inside the app: image, title, text, source, time. */
    private void showNewsSummary(NewsPolicy.Item n) {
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

    private void refreshContinue() {
        if (cwBox == null || cwRow == null) return;
        // Only rebuild the continue-watching row if history actually changed.
        String newSig = computeContinueWatchSig();
        if (newSig.equals(continueWatchSig)) {
            refreshFirstRowContainer();
            return;
        }
        continueWatchSig = newSig;
        int cwFocusIdx = getCurrentFocus() != null
                && isInside(cwRow, getCurrentFocus())
                ? focusedRowCardIdx(getCurrentFocus()) : -1;
        cwRow.removeAllViews();
        final java.util.ArrayList<Channel> items = new java.util.ArrayList<>();
        final java.util.ArrayList<Store.HistoryEntry> entries = new java.util.ArrayList<>();
        java.util.Set<String> adultAllowed = Catalog.get().adultAllowedLabels();
        for (Store.HistoryEntry e : Store.historyList()) {
            if (e.url == null || e.url.isEmpty()) continue;
            Channel probe = new Channel(e.name, e.url, e.group, e.logo);
            // Live channels / short clips never fake a remaining time.
            if (!HomePolicy.continueEligible(probe.kind(),
                    Channel.looksLive(e.name, e.group),
                    e.durationMs, e.positionMs)) continue;
            // Adult filter also covers history: previously watched +18 must not resurface here.
            if (Catalog.get().isAdultBlocked(new Channel(e.name, e.url, e.group, e.logo), adultAllowed)) continue;
            entries.add(e);
            items.add(new Channel(e.name, e.url, e.group, e.logo));
            if (entries.size() >= 12) break;
        }
        if (liveMode) {
            cwBox.setVisibility(View.GONE);
            return;
        }
        cwBox.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        if (entries.isEmpty() && "oneRowHidden".equals(cwBox.getTag())) cwBox.setTag(null);
        // The first-row anchor is recomputed after all rows are rebuilt;
        // Continue may be absent while News becomes the first entry.
        final boolean tv = UiAdaptive.capabilities(this).tv;
        // Poster width; plate height is 1.5x (2:3, PosterPlate default).
        // The plate IS the poster bounds: artwork crop-fills it edge to
        // edge, so every overlay anchored to the plate (play, progress)
        // is anchored to the visible poster, same width and edges.
        final int cwW = tv ? 120 : 104;
        final int cwPad = 7; // side padding: focus-scale headroom + half the gap
        for (int i = 0; i < entries.size(); i++) {
            final int idx = i;
            final Store.HistoryEntry e = entries.get(i);
            LinearLayout item = new LinearLayout(this);
            item.setTag(items.get(idx).key()); // stable focus-memory identity
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(cwPad), dp(8), dp(cwPad), dp(6));
            item.setBackground(null);
            item.setForeground(null);
            item.setClipChildren(false);
            Theme.noClip(item);
            // Elevation shadow follows the poster rect, not the whole
            // item (title/remaining below stay unshadowed).
            item.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(dp(cwPad), dp(8),
                            dp(cwPad) + dp(cwW), dp(8) + dp(cwW * 3 / 2),
                            dp(14));
                }
            });

            PosterPlate plate = new PosterPlate(this); // 2:3 poster
            // Natural rounded poster corners (Browse pattern): artwork
            // and overlays clip to the plate outline, never square and
            // never outside the poster bounds.
            plate.setClipChildren(true);
            plate.setClipToPadding(true);
            plate.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
                }
            });
            plate.setClipToOutline(true);
            item.addView(plate, new LinearLayout.LayoutParams(dp(cwW), WRAP));

            ChannelArt art = new ChannelArt(this, 14, cwW, cwW * 3 / 2);
            art.setFillCrop(true); // poster fills the plate, no contained inset
            art.setHideInitials(true); // poster or name tile, never letter tiles
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
            art.bind(items.get(i));

            // Bottom scrim INSIDE the poster: play/progress stay readable
            // over bright artwork; transparent at the top, #08090D at
            // the poster's bottom edge.
            View posterScrim = new View(this);
            posterScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x0008090D, 0xB308090D}));
            posterScrim.setFocusable(false);
            FrameLayout.LayoutParams sclp = new FrameLayout.LayoutParams(
                    MATCH, dp(48), Gravity.BOTTOM);
            plate.addView(posterScrim, sclp);

            // Play badge inside the poster: fixed box, end/bottom
            // margins measured from the poster edges, clear of the
            // progress bar below it. Symbol only, no tile/fill.
            TextView play = Theme.text(this, "\u25B6", 16, 0xFFFFFFFF, true);
            play.setGravity(Gravity.CENTER);
            play.setBackground(null);
            play.setShadowLayer(dp(5), 0, dp(1), 0xCC000000);
            play.setPadding(0, 0, 0, 0);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    dp(28), dp(32), Gravity.BOTTOM | Gravity.END); // 32: Cairo line height fits
            plp.setMargins(0, 0, dp(8), dp(10)); // 4dp bar + 6dp clearance
            plate.addView(play, plp);

            // Progress bar flush with the poster's bottom edge, exactly
            // the poster width (MATCH of the plate), corners clipped by
            // the plate outline. Gold fill on a dark track.
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress((int) (1000 * e.positionMs / e.durationMs));
            bar.setProgressTintList(ColorStateList.valueOf(Theme.GOLD));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x6608090D));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    MATCH, dp(4), Gravity.BOTTOM);
            blp.setMargins(0, 0, 0, 0);
            plate.addView(bar, blp);

            // Clean poster (owner 2026-12-20): no title/remaining
            // under it; progress stays inside the poster bottom, and
            // focus turns Hero into this title's scene with details,
            // remaining time and progress in the meta line.
            installCardFocus(item, null, play, 1.08f, () -> showSelectedDetail(items.get(idx), getString(R.string.home_remaining, shortDuration(e.durationMs - e.positionMs)) + "  \u00B7  " + (int) (100 * e.positionMs / Math.max(1, e.durationMs)) + "%"));

            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Catalog.get().setPlaylist(new java.util.ArrayList<>(items));
                    openPlayer(idx);
                }
            });
            item.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    Store.removeHistory(e.key);
                    refreshContinue();
                    return true;
                }
            });
            LinearLayout.LayoutParams cwIlp = new LinearLayout.LayoutParams(
                    dp(cwW + 2 * cwPad), WRAP); // poster + focus headroom
            // Poster-to-poster gap = 7 (pad) + 2 (margin) + 7 (pad) = 16dp.
            cwIlp.setMarginStart(i == 0 ? 0 : dp(2));
            cwRow.addView(item, cwIlp);
        }
        applyOneRow();
        refreshFirstRowContainer();
        restoreContinueFocus(cwFocusIdx);
    }

    private void restoreContinueFocus(int idx) {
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

    /** Sync the top-bar account hub with sign-in state (avatar initial). */
    private void refreshAccountChip() {
        if (UiAdaptive.capabilities(this).tv) { AppNav.refreshChrome(this); return; }
        // Owner decision on phone too: circle letter = current
        // PROFILE initial (not the account email) + source ring.
        // AppNav owns both; the old copy here showed the email.
        if (accountHub != null) AppNav.refreshAccountHub(accountHub);
    }

    /** Capture scroll row + focus before leaving Home (player,
     *  details, any screen). Called from openPlayer and onPause. */
    private void saveReturnState() {
        if (grid == null || lm == null) return;
        // Only a viewer who actually went somewhere has a place to
        // restore; a fresh launch keeps the Hero-top landing.
        View focused = getCurrentFocus();
        boolean inContent = focused != null
                && (isInside(grid, focused) || isInside(headerBox, focused)
                    || (heroCarousel != null
                        && isInside(heroCarousel, focused)));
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
        returnRowCardIdx = focusedRowCardIdx(focused);
        returnRowScrollX = 0;
        HorizontalScrollView rowScroll = focused == null ? null
                : rowScrollInAncestor(focused);
        if (rowScroll != null) returnRowScrollX = rowScroll.getScrollX();
        returnFocusView = focused == null ? null
                : new java.lang.ref.WeakReference<>(focused);
        if (heroCarousel != null && focused != null
                && isInside(heroCarousel, focused)) {
            returnHeroChip = heroCarousel.isChipFocused()
                    ? heroChipIndex() : -1;
            returnHeroAction = heroCarousel.focusedActionIndex();
        } else if (focused != null && isInside(grid, focused)
                && !isInside(headerBox, focused)) {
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

    private static HorizontalScrollView rowScrollInAncestor(View v) {
        android.view.ViewParent parent = v == null ? null : v.getParent();
        while (parent instanceof View) {
            if (parent instanceof HorizontalScrollView)
                return (HorizontalScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    private int heroChipIndex() {
        return heroCarousel == null ? -1 : heroCarousel.focusedChipIndex();
    }

    /** Restore the saved row + focus on return. The exact focused
     *  view wins when it survived; otherwise the adapter position,
     *  the Hero action/chip, or the saved card of the saved row.
     *  Scroll is the saved first-visible position + offset: never a
     *  blind scrollToPosition(0) when a return state exists. */
    private void restoreReturnState() {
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

    private void restoreReturnFocus(final int gen, final int attempt) {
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
                HorizontalScrollView hsv = rowScrollIn(row);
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

    private void openPlayer(int pos) {
        if (pos < 0) return;
        saveReturnState(); // exact row/focus to come back to
        userNavigated = true;
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("pos", pos);
        startActivity(i);
    }

    // ------------------------------------------------------------------ adapter

    private static final class VH extends RecyclerView.ViewHolder {
        final TextView name, sub;
        final ChannelArt art;

        VH(View v, TextView name, TextView sub, ChannelArt art) {
            super(v);
            this.name = name;
            this.sub = sub;
            this.art = art;
        }
    }

    private final class ChannelAdapter extends RecyclerView.Adapter<VH> {
        // Position 0 is the full-span header (hero/continue/rails/chips): one scroller.
        @Override public int getItemCount() { return shown.size() + 1; }

        @Override public int getItemViewType(int position) { return position == 0 ? 1 : 0; }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            if (type == 1) {
                RecyclerView.LayoutParams hlp2 = new RecyclerView.LayoutParams(MATCH, WRAP);
                headerBox.setLayoutParams(hlp2);
                return new VH(headerBox, null, null, null);
            }
            LinearLayout card = new LinearLayout(HomeActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClipChildren(false);
            card.setPadding(dp(9), dp(9), dp(9), 0);
            Theme.noClip(card);

            FrameLayout plate = new FrameLayout(HomeActivity.this);
            plate.setClipChildren(false);
            plate.setClipToPadding(false);
            ChannelArt art = new ChannelArt(HomeActivity.this, 14, 160, 92);
            art.setLogoContain(true); // bounded FIT_CENTER, never cropped
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
            card.addView(plate, new LinearLayout.LayoutParams(MATCH, dp(92)));
            TextView name = Theme.text(HomeActivity.this, "", 14, Theme.TEXT, true);
            if (UiAdaptive.capabilities(HomeActivity.this).tv)
                name.setShadowLayer(dp(5), 0, dp(1), 0xCC000000);
            installCardFocus(card, () -> setRowsOverHero(true));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setIncludeFontPadding(false);
            // Channel name visible below the bounded logo.
            LinearLayout.LayoutParams nlp =
                    new LinearLayout.LayoutParams(MATCH, dp(22));
            nlp.setMargins(dp(3), 0, dp(3), 0);
            card.addView(name, nlp);
            TextView sub = Theme.text(HomeActivity.this, "", 11, Theme.MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
            slp.setMargins(dp(3), dp(2), dp(3), 0);

            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(MATCH, WRAP);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            card.setLayoutParams(lp);
            return new VH(card, name, sub, art);
        }

        @Override public void onBindViewHolder(final VH holder, int pos) {
            if (pos == 0) return; // header views are live-updated via their own fields
            final Channel c = shown.get(pos - 1);
            holder.name.setText((Store.isFav(c) ? "\u2605 " : "")
                    + TmdbPolicy.cleanTitle(c.name));
            int hs = Catalog.get().healthStateFor(c.url);
            String qb = qualityBadge(c.name);
            boolean disc = disconnectedLabels.contains(c.sourceName);
            String groupLabel = CategoryLabels.display(HomeActivity.this, c.group);
            holder.sub.setText((groupLabel.isEmpty() ? "\u2014" : groupLabel)
                    + (qb.isEmpty() ? "" : " \u00B7 " + qb)
                    + (disc ? " \u00B7 " + getString(R.string.channel_unavailable)
                            : (hs >= 2 ? " \u00B7 " + getString(R.string.channel_offline) : "")));
            holder.sub.setTextColor(disc ? 0xFFFCA5A5 : Theme.MUTED);
            holder.art.bind(c);
            holder.art.setDimmed(false); // icons full opacity, always
            holder.itemView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int p = holder.getBindingAdapterPosition();
                    if (p < 1 || p == RecyclerView.NO_POSITION) return;
                    Catalog.get().setPlaylist(new ArrayList<>(shown));
                    openPlayer(p - 1);
                }
            });
            holder.itemView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    boolean now = Store.toggleFav(c);
                    int p = holder.getBindingAdapterPosition();
                    if (now) {
                        Toast.makeText(HomeActivity.this, R.string.fav_on,
                                Toast.LENGTH_SHORT).show();
                    } else if (favUndoBar != null) {
                        final FavUndo undo = new FavUndo(c.key(), p,
                                System.currentTimeMillis());
                        favUndoBar.show(() -> {
                            Store.toggleFav(c);
                            int at = undo.restoreIndex(shown.size());
                            if (at >= 0) {
                                notifyItemChanged(at);
                                if (grid != null) grid.scrollToPosition(at);
                            }
                            lastDiscoveryAll = null;
                            rebuildDiscovery();
                        });
                    }
                    // Favourites participate in the Hero candidate pool;
                    // invalidate discovery for both add and remove, not only
                    // when the undo action restores a removed favourite.
                    lastDiscoveryAll = null;
                    rebuildDiscovery();
                    if (p != RecyclerView.NO_POSITION) notifyItemChanged(p);
                    return true;
                }
            });
        }
    }

    /** Cheap signature of catalog content: count + first few channel keys. */
    private String computeCatalogSig() {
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

    /** Cheap signature of continue-watching history: stable fields used by
     *  both the row and discovery (one read, not two list parses). */
    private String computeContinueWatchSig() {
        StringBuilder sb = new StringBuilder();
        java.util.List<Store.HistoryEntry> history = Store.historyList();
        sb.append(history.size()).append('|');
        for (Store.HistoryEntry e : history) {
            sb.append(e.key).append(':').append(e.url).append(':')
                    .append(e.name).append(':').append(e.group).append(':')
                    .append(e.positionMs).append(':').append(e.durationMs).append('|');
        }
        return sb.toString();
    }
}