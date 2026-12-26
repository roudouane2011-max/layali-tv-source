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
public class HomeActivity extends HomeActivityLayer4 implements Catalog.Listener {

    @Override protected void onResume() {
        super.onResume();
        CatalogHealth.refreshHealthSnapshot();
        // Sources may have arrived while this screen was paused (account sync from
        // the Account page): reload then, so pulled channels actually appear.
        int sourcesNow = HomeHelpers.countSources();
        if (sourcesNow >= 0 && lastKnownSourceCount >= 0 && sourcesNow != lastKnownSourceCount) {
            lastKnownSourceCount = sourcesNow;
            CatalogSources.refreshStale(this);
        }
        // Only rebuild UI if catalog content actually changed — avoids re-downloading
        // and re-decoding all poster images every time the user returns to Home.
        String newSig = computeCatalogSig();
        boolean dataChanged = !newSig.equals(catalogDataSig);
        refreshAccountChip();
        refreshSourceBanner();
        refreshFreshnessLine();
        if (dataChanged) {
            rebuildDiscovery();
            notifyGridPreservingFocus();
            catalogDataSig = newSig;
        } else {
            refreshContinue();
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
                else if (shown.isEmpty()) showState(getString(HomeHelpers.countSources() > 0
                        ? R.string.state_loading : R.string.state_no_source),
                        HomeHelpers.countSources() > 0);
                else stateBox.setVisibility(View.GONE);
                lastKnownSourceCount = HomeHelpers.countSources();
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
                CatalogHealth.refreshHealthSnapshot();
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
                lastKnownSourceCount = HomeHelpers.countSources();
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


    void rebuildDiscovery() {
        if (liveMode || railsBox == null) return;
        // Local catalogue is usable immediately; don't wait for the network refresh.
        final List<Channel> all = Catalog.get().all();
        if (all.isEmpty()) return;
        // Same resident list object = same content: skip the full-catalogue
        // discovery scan (re-publishes during a refresh cycle re-ran it).
        if (all == lastDiscoveryAll) return;
        lastDiscoveryAll = all;
        final java.util.Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
        boolean adultOn = CatalogAlternatives.adultFilterEnabled();
        final boolean hideBad = StoreSettings.hideUnavailable();
        final boolean radioHome = SettingsPolicy.radioHomeOn(StoreSettings.settingInt("radiohome", 0));
        final List<StoreHistory.HistoryEntry> history = new ArrayList<>(StoreHistory.historyList());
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
                if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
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
                if (favs.size() < 24 && StoreFavourites.isFav(c)) favs.add(c);
            }
            // Local discovery: same-group titles as the most recent history entry.
            final List<Channel> because = new ArrayList<>();
            final String becauseTitle;
            {
                String bGroup = null;
                String bTitle = "";
                for (StoreHistory.HistoryEntry e : history) {
                    if (e.group == null || e.group.isEmpty()) continue;
                    if (CatalogAlternatives.isAdultBlocked(new Channel(e.name, e.url, e.group, e.logo), adultAllowed, adultOn)) continue;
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
                        if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                        if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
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
                if (HomeHelpers.candidateOk(c)) HomeHelpers.addUnique(candidates, c);
            }
            int mi = 0, si = 0;
            while (candidates.size() < 48
                    && (mi < deepMovies.size() || si < deepSeries.size())) {
                if (mi < deepMovies.size()) {
                    Channel c = deepMovies.get(mi++);
                    if (HomeHelpers.candidateOk(c)) HomeHelpers.addUnique(candidates, c);
                }
                if (si < deepSeries.size() && candidates.size() < 48) {
                    Channel c = deepSeries.get(si++);
                    if (HomeHelpers.candidateOk(c)) HomeHelpers.addUnique(candidates, c);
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
                        gone = CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn);
                        break;
                    }
                }
                if (!found && all.size() >= 200) gone = true;
                snapshotCurrentGone = gone;
            }
            // Pipeline first pass: TMDB disk-cache proven candidates
            // first (stable), so reopen proves without network waits.
            {
                TmdbClient.init(((HomeActivity) HomeActivity.this));
                final boolean arBg = UiAdaptive.isRtl(((HomeActivity) HomeActivity.this));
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
                    HomeHelpers.addUnique(hero, c);
            }
            runOnUiThread(() -> {
                if (isFinishing()) return;
                new Thread(() -> { java.util.List<Channel> tp = trendPool(candidates); runOnUiThread(() -> { if (!isFinishing()) buildTrendRow(tp); }); }).start();
                PlatformCapabilities caps = UiAdaptive.capabilities(((HomeActivity) HomeActivity.this));
                boolean tvHero = caps.tv;
                TmdbClient.init(((HomeActivity) HomeActivity.this));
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
                            ImageLoader.prefetch(((HomeActivity) HomeActivity.this), c.logo, dp(160), dp(160));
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
                if (!UiAdaptive.capabilities(((HomeActivity) HomeActivity.this)).tv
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
}
