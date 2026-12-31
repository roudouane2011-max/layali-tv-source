package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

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
abstract class HomeActivityLayer4 extends HomeActivityLayer3 implements Catalog.Listener {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        liveMode = AppNav.TAB_LIVE.equals(getIntent().getStringExtra("tab"))
                || StoreSettings.settingInt("simplemode", 0) == 1; // simple/cafe mode: big live grid only
        setContentView(build());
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
                ProgrammeReminder.rescheduleAll(this);
                refreshMatch();
            }, 1500);
            // Trend row (owner 2026-12-26) replaces the news row: it
            // builds from the catalogue candidates in rebuildDiscovery,
            // no external fetch. Setting off = row never builds.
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
        if (StoreSources.loadSource() == null) startActivity(new Intent(this, SourceActivity.class));
        else {
            CatalogSources.ensureLoaded(this);
            catalogDataSig = computeCatalogSig();
            // No VOD/Series prefetch from Home (perf audit 2026-12-27):
            // the old 4s timer loaded both Xtream catalogues (~47k
            // items resident) even when the viewer only watched Live,
            // crowding the first minute. Each catalogue now loads on
            // first entry to its section (BrowseActivity.onCreate),
            // where the instant first page covers the parse; Trending
            // seeds from candidates + SQLite pages meanwhile.
            postDelayed(() -> { if (!isFinishing()) refreshTrendRow(); }, 7000);
            postDelayed(() -> { if (!isFinishing()) refreshTrendRow(); }, 25000);
        }
    }


    View build() {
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
                startActivity(new Intent(((HomeActivity) HomeActivityLayer4.this), SearchActivity.class)));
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
                CatalogSources.refresh(((HomeActivity) HomeActivityLayer4.this), "");
                Toast.makeText(((HomeActivity) HomeActivityLayer4.this), R.string.catalog_refreshing, Toast.LENGTH_SHORT).show();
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
                CatalogSources.refresh(((HomeActivity) HomeActivityLayer4.this), "");
                Toast.makeText(((HomeActivity) HomeActivityLayer4.this), R.string.catalog_refreshing, Toast.LENGTH_SHORT).show();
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
        TextView cwTitle = Theme.text(this, getString(tv ? R.string.home_continue
                : R.string.phone_home_continue), 18, Theme.TEXT, true);
        // Start padding = card side padding (7dp): title text aligns
        // exactly with the first poster's edge.
        cwTitle.setPaddingRelative(dp(7), dp(6), dp(28), dp(2));
        if (tv) cwTitle.setShadowLayer(dp(6), 0, dp(1), DesignTokens.COLOR_CC12071F);
        // Scrim, not a tile: the row title floats over the fixed Hero
        // backdrop, so a black (#08090D) gradient fading toward the
        // end edge keeps it off the hero faces without a panel/frame.
        GradientDrawable cwScrim = new GradientDrawable(
                UiAdaptive.isRtl(this)
                        ? GradientDrawable.Orientation.RIGHT_LEFT
                        : GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{DesignTokens.COLOR_D92A154C, DesignTokens.COLOR_992A154C, DesignTokens.COLOR_002A154C});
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
        TextView matchTitle = Theme.text(this, getString(tv ? R.string.match_upcoming
                        : R.string.phone_home_matches),
                18, Theme.TEXT, true);
        matchTitle.setPadding(dp(9), 0, dp(9), 0);
        if (tv) matchTitle.setShadowLayer(dp(6), 0, dp(1), DesignTokens.COLOR_CC12071F);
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

        // ---- trending row (owner 2026-12-26): replaces the news row.
        // TV Home is Hero -> Matches -> Trending -> Continue (v1.145);
        // phone keeps Continue -> Matches -> Trending.
        // from the owner's own sources; tap opens details. No external
        // uncontrolled content on Home any more.
        trendBox = new LinearLayout(this);
        trendBox.setOrientation(LinearLayout.VERTICAL);
        trendBox.setGravity(Gravity.START);
        trendBox.setPadding(dp(tv ? 48 : 14), 0, dp(tv ? 48 : 14), 0);
        if (fixedHero) trendBox.setBackground(null);
        trendBox.setVisibility(View.GONE);
        TextView trendTitle = Theme.text(this, getString(tv ? R.string.home_trend
                : R.string.phone_home_trend),
                18, Theme.TEXT, true);
        trendTitle.setPaddingRelative(dp(7), dp(6), dp(28), dp(2));
        if (tv) trendTitle.setShadowLayer(dp(6), 0, dp(1), DesignTokens.COLOR_CC12071F);
        LinearLayout.LayoutParams ntlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        ntlp.topMargin = dp(16);
        trendBox.addView(trendTitle, ntlp);
        HorizontalScrollView trendSv = new HorizontalScrollView(this);
        trendSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(trendSv);
        trendSv.setPadding(0, dp(12), 0, dp(6));
        trendRow = new LinearLayout(this);
        trendRow.setOrientation(LinearLayout.HORIZONTAL);
        trendRow.setClipChildren(false); trendRow.setTag("posterRow");
        trendSv.addView(trendRow);
        trendBox.addView(trendSv, new LinearLayout.LayoutParams(MATCH, WRAP));
        discoveryBox.addView(trendBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        if (tv) {
            // TV visual order matches the Down ladder (v1.145):
            // match, trend, continue. Built in the old order above
            // (shared with phone); re-seated here, phone untouched.
            int at = discoveryBox.indexOfChild(cwBox);
            discoveryBox.removeView(cwBox);
            discoveryBox.removeView(matchRowBox);
            discoveryBox.removeView(trendBox);
            discoveryBox.addView(matchRowBox, at,
                    new LinearLayout.LayoutParams(MATCH, WRAP));
            discoveryBox.addView(trendBox, at + 1,
                    new LinearLayout.LayoutParams(MATCH, WRAP));
            discoveryBox.addView(cwBox, at + 2,
                    new LinearLayout.LayoutParams(MATCH, WRAP));
        }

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
        adapter = new HomeChannelsAdapter((HomeActivity) HomeActivityLayer4.this);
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
                int heroH = HeroCarousel.preferredHeight(((HomeActivity) HomeActivityLayer4.this), tv);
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
                AppNav.setScrimAlpha(((HomeActivity) HomeActivityLayer4.this),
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
            if (StoreSources.loadSources().isEmpty()) {
                startActivity(new Intent(((HomeActivity) HomeActivityLayer4.this), SourceActivity.class));
            } else {
                CatalogSources.refresh(((HomeActivity) HomeActivityLayer4.this), "");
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
        selDetail.setBackground(Theme.rounded(this, DesignTokens.COLOR_B32A154C, 18));
        selDetail.setVisibility(View.GONE);
        selDetail.setFocusable(false);
        selDetailTitle = Theme.text(this, "", 30, Theme.TEXT, true);
        selDetailTitle.setMaxLines(1);
        selDetailTitle.setEllipsize(TextUtils.TruncateAt.END);
        selDetailTitle.setShadowLayer(dp(8), 0, dp(2), DesignTokens.COLOR_CC12071F);
        selDetail.addView(selDetailTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        selDetailMeta = Theme.text(this, "", 14, Theme.GOLD, true);
        selDetailMeta.setMaxLines(1);
        selDetailMeta.setShadowLayer(dp(6), 0, dp(1), DesignTokens.COLOR_CC12071F);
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



    /**
     * Sequential TMDB enrichment of featured candidates (Hero priority,
     * ahead of grid posters). Only backdrop-proven titles join the
     * rotation, incrementally; the first one claims initial focus.
     * Exhausted with none proven: Hero collapses, rows move up.
     */
    void startHeroPipeline(final List<Channel> candidates) {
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
                    HomeHelpers.addUnique(proven, c);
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
    void applyProven(List<Channel> proven, boolean pipelineDone) {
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


    /** Focus-aware Hero (owner 2026-12-17): stable 300ms focus on a
     *  movie/series replaces the sports Hero (crossfade, fixed height);
     *  the old detail panel never collides with the match slide. OK
     *  still opens the focused card (its own click listener). */
    void showSelectedDetail(Channel c, String extra) {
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


    void refreshContinue() {
        if (cwBox == null || cwRow == null) return;
        // Only rebuild the continue-watching row if history actually changed.
        String newSig = computeContinueWatchSig();
        if (newSig.equals(continueWatchSig)
                && (cwRow.getChildCount() == 0
                    || cwBox.getVisibility() == View.VISIBLE
                    || "oneRowHidden".equals(cwBox.getTag()))) return;
        continueWatchSig = newSig;
        int cwFocusIdx = getCurrentFocus() != null
                && HomeHelpers.isInside(cwRow, getCurrentFocus())
                ? HomeHelpers.focusedRowCardIdx(getCurrentFocus()) : -1;
        cwRow.removeAllViews();
        final java.util.ArrayList<Channel> items = new java.util.ArrayList<>();
        final java.util.ArrayList<StoreHistory.HistoryEntry> entries = new java.util.ArrayList<>();
        java.util.Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
        for (StoreHistory.HistoryEntry e : StoreHistory.historyList()) {
            if (e.url == null || e.url.isEmpty()) continue;
            Channel probe = new Channel(e.name, e.url, e.group, e.logo);
            // Live channels / short clips never fake a remaining time.
            if (!HomePolicy.continueEligible(probe.kind(),
                    Channel.looksLive(e.name, e.group),
                    e.durationMs, e.positionMs)) continue;
            // Adult filter also covers history: previously watched +18 must not resurface here.
            if (CatalogAlternatives.isAdultBlocked(new Channel(e.name, e.url, e.group, e.logo), adultAllowed)) continue;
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
        if (!entries.isEmpty()) {
            // Continue is the first row when present.
            View cwSv = cwRow.getParent() instanceof View
                    ? (View) cwRow.getParent() : cwBox;
            firstRowContainer = cwSv;
        }
        final boolean tv = UiAdaptive.capabilities(this).tv;
        // Poster width; plate height is 1.5x (2:3, PosterPlate default).
        // The plate IS the poster bounds: artwork crop-fills it edge to
        // edge, so every overlay anchored to the plate (play, progress)
        // is anchored to the visible poster, same width and edges.
        final int cwW = tv ? 120 : 104;
        final int cwPad = 7; // side padding: focus-scale headroom + half the gap
        for (int i = 0; i < entries.size(); i++) {
            final int idx = i;
            final StoreHistory.HistoryEntry e = entries.get(i);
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
                    new int[]{DesignTokens.COLOR_002A154C, DesignTokens.COLOR_B32A154C}));
            posterScrim.setFocusable(false);
            FrameLayout.LayoutParams sclp = new FrameLayout.LayoutParams(
                    MATCH, dp(48), Gravity.BOTTOM);
            plate.addView(posterScrim, sclp);

            // Play badge inside the poster: fixed box, end/bottom
            // margins measured from the poster edges, clear of the
            // progress bar below it. Symbol only, no tile/fill.
            TextView play = Theme.text(this, "\u25B6", 16, DesignTokens.ON_LIVE, true);
            play.setGravity(Gravity.CENTER);
            play.setBackground(null);
            play.setShadowLayer(dp(5), 0, dp(1), DesignTokens.COLOR_CC12071F);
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
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(DesignTokens.COLOR_662A154C));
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
                    StoreHistory.removeHistory(e.key);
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
        restoreContinueFocus(cwFocusIdx);
    }
}
