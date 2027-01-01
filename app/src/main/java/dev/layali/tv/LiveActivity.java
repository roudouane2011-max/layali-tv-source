package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Live TV screen: channel grid with group chips, search and EPG "now" when the source provides it. */
public class LiveActivity extends LayaliActivity implements Catalog.Listener {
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
    private LiveAdapter adapter;
    private EditText search;
    private LinearLayout chipRow;
    private HorizontalScrollView chipScroll;
    private ScrollView sidebarScroll;
    private TextView countText;
    private ScreenStateView stateView;
    private String curGroup;
    private boolean favOnly;
    private boolean focusedOnce;
    private List<Channel> shown = new ArrayList<>();
    /** Distinct origin sources that contributed to the live catalogue, counted
     *  once per filter pass. 1 means the name adds nothing, so it stays hidden. */
    private volatile int liveSourceCount = 1;
    // v1.109 paged reading: adapter binds a growing window only.
    private int window;
    private java.util.Set<String> disconnectedLabels = java.util.Collections.emptySet();
    private View accountHub;
    // Live model 1 preview strip (owner approved): focused channel
    // preview in black/gold identity above the one visible row.
    private LinearLayout previewBox;
    // Phone model (2026-12-23): the previewed channel is the
    // selected one; a tap switches the preview, a second tap (or a
    // tap on the preview) plays. TV keeps focus-preview + OK-play.
    private String previewedKey;
    private boolean liveIsTv;
    private ChannelArt previewArt;
    private TextView previewName, previewMeta, previewEpg, previewEpgNext;
    private View previewProgFill, previewProgTrack;
    private LinearLayout previewProgRow;
    private final java.util.concurrent.ExecutorService bg =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService chipsBg =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int filterGen;
    private volatile int chipsGen;
    // Rapid-input coalescing (Browse pendingGridPos model): repeats
    // step from the pending target; focusGen invalidates every stale
    // post/postDelayed focus request. Last channel position is
    // remembered per category for symmetric sidebar<->grid returns.
    private int pendingGridPos = -1;
    private int focusGen;
    private boolean userNavigated;
    private final Map<String, Integer> lastPosByCategory = new HashMap<>();
    private List<Channel> lastChipsAll;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
        // First frame is never a silent black page while the async
        // filter runs (field defect: seconds of black on entry).
        if (shown.isEmpty()) stateView.showLoading(getString(R.string.state_loading));
        String presetQuery = getIntent().getStringExtra("query");
        if (presetQuery != null && !presetQuery.isEmpty() && search != null) search.setText(presetQuery);
        if (ThinClient.active()) {
            // Thin: live page + beIN shelves from the server.
            Runnable again = () -> runOnUiThread(() -> {
                lastChipsAll = null; buildChips(); applyFilter();
            });
            ThinClient.fetchBrowse("live", null, null, again);
            for (String shelf : new String[]{"sports4k", "sportshd", "sportssd", "entertainment"})
                ThinClient.fetchBrowse("live", null, shelf, again);
        }
        if (Catalog.get().state() != Catalog.State.READY && !hasLocalLive()) {
            // onStart's setListener re-delivers the state; this only
            // avoids a blank first frame before that.
            if (Catalog.get().state() == Catalog.State.ERROR) {
                stateView.showError(getString(R.string.state_error, ""),
                        this::retryCatalog, true);
            } else if (Catalog.get().state() == Catalog.State.EMPTY) {
                stateView.showEmpty(getString(R.string.browse_empty),
                        this::retryCatalog, true);
            } else {
                stateView.showLoading(getString(R.string.state_loading));
            }
        }
    }

    private final Catalog.ProgressListener progressListener =
            (done, total, ok, failed, running, cancelled) -> {
        if (isFinishing() || stateView == null) return;
        // Never paint loading over an ERROR/EMPTY card (its Retry
        // must stay reachable); onCatalog owns those states.
        if (Catalog.get().state() == Catalog.State.ERROR
                || Catalog.get().state() == Catalog.State.EMPTY) return;
        if (running && shown.isEmpty()) {
            stateView.showLoading(
                    getString(R.string.catalog_progress, done, total, failed));
        } else if (!running && shown.isEmpty() && !hasLocalLive()
                && Catalog.get().state() == Catalog.State.LOADING) {
            stateView.showLoading(getString(R.string.state_loading));
        }
    };

    /** ERROR/EMPTY Retry: forced catalogue refresh; the LOADING
     *  card replaces the Retry until READY/ERROR/EMPTY returns. */
    private void retryCatalog() {
        stateView.showLoading(getString(R.string.state_loading));
        CatalogSources.refresh(this, "");
    }

    @Override protected void onStart() {
        super.onStart();
        Catalog.get().setListener(this);
        Catalog.get().setProgressListener(progressListener);
    }

    @Override protected void onResume() {
        super.onResume();
        resetSurface("live-resume");
        AppNav.refreshAccountHub(accountHub);
        // Probe + playback-health snapshots are refreshed on resume
        // (v1.145): verdicts proven while away hide dead channels via
        // the existing hideUnavailable filter, focused card exempt.
        ChannelHealthProbe.refreshSnapshot(this);
        CatalogHealth.refreshHealthSnapshot();
        if (!shown.isEmpty()) {
            lastChipsAll = null;
            buildChips();
            applyFilter();
        }
        // The page used to have no clock: now/next and the progress bar were
        // rebuilt only when focus moved, so a viewer reading them 40 minutes
        // later saw stale data that looked live (P1-8).
        scheduleTicker(shown.isEmpty() ? null : focusedChannel());
    }

    @Override protected View focusFallback() {
        if (stateView != null && stateView.isRetryVisible())
            return stateView.retryView();
        if (grid != null && grid.getChildCount() > 0)
            return grid.getChildAt(0);
        return chips.isEmpty() ? null : chips.get(0).tv;
    }

    @Override protected void onPause() {
        super.onPause();
        ChannelHealthProbe.cancelAll(); // probe never outlives the page
        // The EPG ticker and the typed-number entry stop with the screen: a
        // postDelayed that survives a pause both wakes a hidden page and can
        // complete a zap the viewer walked away from (P1-8).
        cancelDelayed(liveTicker);
        cancelDelayed(commitZapTask);
        focusGen++; // no delayed focus request may fire after leaving
        int pos = focusedGridPos();
        if (pos >= 0) lastPosByCategory.put(categoryKey(), pos);
        else if (pendingGridPos >= 0)
            lastPosByCategory.put(categoryKey(), pendingGridPos);
    }

    @Override protected void onDestroy() {
        focusGen++;
        h.removeCallbacksAndMessages(null);
        filterGen++; chipsGen++;
        bg.shutdownNow(); chipsBg.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onStop() {
        super.onStop();
        Catalog.get().clearListener(this);
        Catalog.get().removeProgressListener(progressListener);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        // Same rule as onCreate (they used to differ, which made a rotation
        // change the grid to a column count the page never starts with).
        if (lm != null) lm.setSpanCount(LiveGridPolicy.liveColumns(
                c.screenWidthDp, UiAdaptive.isTV(this)));
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        boolean tv = UiAdaptive.capabilities(this).tv;
        liveIsTv = tv;
        boolean portrait = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(tv ? dp(48) : dp(18), tv ? 0 : dp(14), tv ? dp(48) : dp(18), 0);
        Theme.noClip(col); // flat focus border is inset; nothing may clip it
        root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE); // ar RTL, en/fr LTR
        // Fixed height + padding so icons stay inside the bar and never ride up above search.
        bar.setMinimumHeight(dp(tv ? 72 : 56));
        bar.setPadding(dp(tv ? 14 : 10), dp(tv ? 10 : 8), dp(tv ? 14 : 10), dp(tv ? 10 : 8));
        Theme.noClip(bar);
        TextView title = Theme.text(this, getString(tv ? R.string.nav_live
                : R.string.phone_nav_live), tv ? 30 : 22, Theme.TEXT, true);
                search = Theme.field(this, getString(R.string.search_hint), Theme.INPUT_TEXT);
        if (tv) {
            // TV: inline field must not steal first focus/open the IME (Home pattern).
            search.setFocusable(false);
            search.setCursorVisible(false);
            search.setOnClickListener(v -> startActivity(new Intent(LiveActivity.this, SearchActivity.class)));
            // A box that accepts no keys must not look like an editor. On phones
            // typing here filters the grid live; on TV it cannot receive a
            // keystroke at all, so it is a button to the search page and has to
            // read that way (P2-1).
            search.setHint(getString(R.string.live_search_open));
            search.setContentDescription(getString(R.string.live_search_open));
        }
        // Profile icon: physical top-right beside search (RTL: added first),
        // TV and phone alike (owner order 2026-12-15). The earlier draft of
        // this block added the field with a portrait-dependent width and then
        // removed it one line later; slp2 below is the only real layout.
        accountHub = AppNav.accountHub(this);
        // Live R focus is flat (v1.145): colour + internal gold border
        // inset, no scale/translation/elevation (replaces focusFx zoom).
        Theme.focusFxFlat(accountHub, 16);
        bar.addView(accountHub, new LinearLayout.LayoutParams(WRAP, WRAP));
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(tv ? dp(300) : 0, WRAP, tv ? 0f : 1f);
        slp2.setMarginStart(dp(10));
        bar.addView(search, slp2);
        title.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        if (tv) bar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        else { title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); col.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP)); }
        if (!tv) col.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        // TV: sections/search/R live in the top bar; no duplicate header.
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                cancelPendingFocus();
                cancelDelayed(filterTask);
                postDelayed(filterTask, 220);
            }
        });

        chipRow = new LinearLayout(this);
        Theme.noClip(chipRow);
        // Owner-approved Live layout (2026-12-19, adapted black/gold):
        // TV = categories sidebar with counts + large preview + full
        // grid. Phone keeps the horizontal chip strip.
        LinearLayout mainCol = col;
        if (tv) {
            chipRow.setOrientation(LinearLayout.VERTICAL);
            ScrollView sidebar = new ScrollView(this);
            sidebarScroll = sidebar;
            sidebar.setVerticalScrollBarEnabled(false);
            sidebar.setBackground(null); // black, no fill/frame
            chipRow.setPadding(dp(6), dp(10), dp(6), dp(10));
            sidebar.addView(chipRow, new ScrollView.LayoutParams(MATCH, WRAP));
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
            // 230dp was tuned for the owner's 960dp reference TV and stays
            // exactly that there; a narrower TV window pays for the rail out of
            // the grid instead of cutting category names (P2-3).
            body.addView(sidebar, new LinearLayout.LayoutParams(
                    dp(LiveGridPolicy.sidebarDp(
                            getResources().getConfiguration().screenWidthDp, tv)), MATCH));
            mainCol = new LinearLayout(this);
            mainCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams mclp = new LinearLayout.LayoutParams(0, MATCH, 1f);
            mclp.setMarginStart(dp(18));
            body.addView(mainCol, mclp);
            col.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        } else {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            chipScroll = hs;
            hs.setHorizontalScrollBarEnabled(false);
            Theme.clipToBounds(hs);
            chipRow.setOrientation(LinearLayout.HORIZONTAL);
            hs.addView(chipRow);
            LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(MATCH, WRAP);
            hslp.topMargin = dp(12);
            col.addView(hs, hslp);
        }

        // Model 1 «live preview» on TV and phone alike: categories +
        // channel list + large now/next preview (owner 2026-12-21).
        mainCol.addView(buildPreviewStrip(tv),
                new LinearLayout.LayoutParams(MATCH, dp(tv ? 176 : 118)));

        countText = Theme.text(this, "", 12, Theme.MUTED, false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(8);
        mainCol.addView(countText, clp);

        grid = new RecyclerView(this);
        // ONE column rule for every grid in the app (Browse:1077, HomeLayer4:427):
        // Live hardcoded 6 on TV while every other page asked UiAdaptive, and
        // onConfigurationChanged then switched to posterColumns() so rotation
        // re-flowed rows the viewer was counting on (P0-1). Derived from the
        // width the grid actually gets — the sidebar is Live's one difference.
        lm = new GridLayoutManager(this, LiveGridPolicy.liveColumns(
                getResources().getConfiguration().screenWidthDp, tv));
        grid.setLayoutManager(lm);
        adapter = new LiveAdapter();
        grid.setAdapter(adapter);
        grid.setItemAnimator(null);
        grid.setClipChildren(false); grid.setClipToPadding(false);
        grid.setPadding(dp(14), dp(6), dp(14), dp(6));
        // Grid fills all remaining height (owner defect: fixed 158dp
        // left a clipped second row over a huge empty bottom half).
        // Plate height is set from the measured grid height so an
        // integer number of rows fills it exactly, no clipped row.
        mainCol.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        if (tv) grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            int availPx = (b - t) - grid.getPaddingTop() - grid.getPaddingBottom();
            if (availPx <= 0) return;
            int availDp = Math.round(availPx
                    / getResources().getDisplayMetrics().density);
            int plate = LiveGridPolicy.plateDp(availDp);
            // 4dp, not 2dp: a re-feed is notifyDataSetChanged() over the visible
            // window, and 2dp fired on ordinary measurement rounding.
            if (LiveGridPolicy.shouldReplate(adapter.plateDp, plate)) {
                adapter.plateDp = plate;
                notifyGridPreservingFocus();
            }
        });

        stateView = new ScreenStateView(this);
        FrameLayout.LayoutParams svlp =
                new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER);
        svlp.setMarginStart(dp(32));
        svlp.setMarginEnd(dp(32));
        root.addView(stateView, svlp);
        return AppNav.wrap(this, root, AppNav.TAB_LIVE);
    }

    /** Model 1 «live preview» (owner approved 2026-12-21): large
     *  channel art at the RTL start, name + LIVE badge beside it,
     *  category/quality in gold, EPG now on one line and next on
     *  its own line, progress under them. Black #12071F surface,
     *  gold #F5B841 only for meta/focused/selected, no yellow
     *  frame/fill, no card background, floating art. */
    private View buildPreviewStrip(boolean tv) {
        previewBox = new LinearLayout(this);
        previewBox.setOrientation(LinearLayout.HORIZONTAL);
        previewBox.setGravity(Gravity.CENTER_VERTICAL);
        previewBox.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        previewBox.setPadding(dp(6), dp(6), dp(6), dp(6));
        previewBox.setBackground(null); // no yellow bg, no card fill
        previewBox.setVisibility(View.INVISIBLE);
        if (!tv) {
            // Phone: tapping the fixed preview plays the selected
            // channel (the grid tap only switches the preview).
            previewBox.setClickable(true);
            previewBox.setOnClickListener(v -> playPreviewed());
        }

        previewArt = new ChannelArt(this, 10, 320, 180);
        previewArt.setLogoContain(true);
        previewBox.addView(previewArt, new LinearLayout.LayoutParams(
                dp(tv ? 288 : 150), dp(tv ? 162 : 106)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tlp =
                new LinearLayout.LayoutParams(0, MATCH, 1f);
        tlp.setMarginStart(dp(tv ? 20 : 12));
        previewBox.addView(texts, tlp);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        previewName = Theme.text(this, "", tv ? 30 : 19, Theme.TEXT, true);
        previewName.setSingleLine(true);
        previewName.setEllipsize(TextUtils.TruncateAt.END);
        previewName.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        // Weight, not WRAP: a single-line ellipsizing name measures
        // at full width and pushed the LIVE badge off-screen
        // (field shot v1.110 first compile).
        nameRow.addView(previewName, new LinearLayout.LayoutParams(
                0, WRAP, 1f));
        // Localized, not a literal. hero_live = "LIVE" in values/ and "مباشر"
        // in values-ar/ (both line 11); the old code painted the Latin word
        // "LIVE" onto every Arabic screen (docs/LIVE-UI-REPORT-AR.md P0-2).
        TextView live = Theme.text(this, "\u25CF " + getString(R.string.hero_live),
                11, Theme.ON_LIVE, true);
        live.setGravity(Gravity.CENTER);
        live.setIncludeFontPadding(false);
        live.setPadding(dp(10), dp(3), dp(10), dp(3));
        // The badge is decoration next to a described channel name.
        A11y.decorative(live);
        GradientDrawable liveBg = new GradientDrawable();
        liveBg.setColor(Theme.LIVE);
        liveBg.setCornerRadius(dp(Theme.RADIUS_PILL));
        live.setBackground(liveBg);
        LinearLayout.LayoutParams llp =
                new LinearLayout.LayoutParams(WRAP, WRAP);
        llp.setMarginStart(dp(12));
        nameRow.addView(live, llp);
        texts.addView(nameRow);

        previewMeta = Theme.text(this, "", tv ? 14 : 12, Theme.GOLD, true);
        previewMeta.setGravity(Gravity.START);
        previewMeta.setSingleLine(true);
        previewMeta.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(previewMeta);

        previewEpg = Theme.text(this, "", tv ? 16 : 13, Theme.TEXT, false);
        previewEpg.setGravity(Gravity.START);
        previewEpg.setSingleLine(true);
        previewEpg.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(previewEpg);

        previewEpgNext = Theme.text(this, "", tv ? 14 : 12, Theme.MUTED, false);
        previewEpgNext.setGravity(Gravity.START);
        previewEpgNext.setSingleLine(true);
        previewEpgNext.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(previewEpgNext);

        previewProgRow = new LinearLayout(this);
        previewProgRow.setOrientation(LinearLayout.HORIZONTAL);
        previewProgRow.setVisibility(View.GONE);
        previewProgFill = new View(this);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setColor(Theme.GOLD);
        fillBg.setCornerRadius(dp(2));
        previewProgFill.setBackground(fillBg);
        previewProgTrack = new View(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Theme.DIVIDER);   // same value, one source
        trackBg.setCornerRadius(dp(2));
        previewProgTrack.setBackground(trackBg);
        previewProgRow.addView(previewProgFill,
                new LinearLayout.LayoutParams(0, dp(3), 1f));
        previewProgRow.addView(previewProgTrack,
                new LinearLayout.LayoutParams(0, dp(3), 1f));
        LinearLayout.LayoutParams plp =
                new LinearLayout.LayoutParams(MATCH, dp(4));
        plp.topMargin = dp(8);
        texts.addView(previewProgRow, plp);
        return previewBox;
    }

    private Channel previewPending;
    private final Runnable previewTask = new Runnable() {
        @Override public void run() {
            if (previewPending != null) bindPreview(previewPending);
        }
    };
    private void updatePreview(Channel c) {
        if (previewBox == null || c == null) return;
        previewPending = c;
        cancelDelayed(previewTask);
        postDelayed(previewTask, 300);
    }

    /** Phone tap switch: preview changes now, not after the focus
     *  debounce — a touch must answer in the same frame. */
    private void updatePreviewNow(Channel c) {
        if (previewBox == null || c == null) return;
        cancelDelayed(previewTask);
        previewPending = c;
        bindPreview(c);
    }

    /** Play the previewed (selected) channel, phone preview tap. */
    private void playPreviewed() {
        if (previewedKey == null) return;
        for (int i = 0; i < shown.size(); i++) {
            if (previewedKey.equals(shown.get(i).key())) {
                playChannel(i);
                return;
            }
        }
    }

    private void playChannel(int pos) {
        if (pos < 0 || pos >= shown.size()) return;
        Catalog.get().setPlaylist(new ArrayList<>(shown));
        Intent i = new Intent(LiveActivity.this, PlayerActivity.class);
        i.putExtra("pos", pos);
        startActivity(i);
    }
    private void bindPreview(Channel c) {
        if (previewBox == null || c == null) return;
        previewedKey = c.key();
        previewBox.setVisibility(View.VISIBLE);
        A11y.current(previewBox, true);
        previewArt.bind(c);
        // Stripped name, exactly like the card, so the two never disagree.
        previewName.setText(LiveCardPolicy.displayName(c.name));
        String qb = Theme.qualityBadge(c.name);
        boolean disc = disconnectedLabels.contains(c.sourceName);
        int hs = CatalogHealth.healthStateFor(c.url);
        // Origin source: Channel.sourceName existed everywhere in the model and
        // was displayed nowhere, so with two similar subscriptions the viewer
        // could not tell which one a card came from (P1-9). Shown only when the
        // catalogue actually has more than one source.
        // liveSourceCount is counted once per filter pass: CatalogSources.enabledSources()
        // re-reads preferences and allocates, which must not happen per bind (P1-9).
        String origin = liveSourceCount > 1 ? LiveCardPolicy.safeOrigin(c.sourceName) : "";
        previewMeta.setText(LiveCardPolicy.subline(
                CategoryLabels.display(this, c.group), origin, qb,
                getString(R.string.channel_unavailable),
                getString(R.string.channel_offline), disc, hs >= 2));
        long nowMs = System.currentTimeMillis();
        EpgProgramme cur = currentProgrammeOf(c);
        if (cur != null) {
            previewEpg.setText(getString(R.string.epg_now) + ": "
                    + cur.title.trim());
            EpgProgramme nxt = CatalogEpg.nextProgramme(CatalogEpg.epgFor(c), nowMs);
            previewEpgNext.setText(nxt != null && nxt.title != null
                    && !nxt.title.trim().isEmpty()
                    ? getString(R.string.epg_next) + " "
                            + epgTime(nxt.startMs) + " " + nxt.title.trim()
                    : "");
            if (cur.endMs > cur.startMs) {
                float frac = (float) Math.max(0, Math.min(
                        cur.endMs - cur.startMs, nowMs - cur.startMs))
                        / (float) (cur.endMs - cur.startMs);
                setWeights(previewProgFill, previewProgTrack, frac);
                previewProgRow.setVisibility(View.VISIBLE);
            } else previewProgRow.setVisibility(View.GONE);
        } else {
            previewEpg.setText(R.string.epg_none);
            previewEpgNext.setText("");
            previewProgRow.setVisibility(View.GONE);
        }
        // The strip is now showing `c`; wake up when what it shows changes.
        scheduleTicker(c);
    }

    private boolean hasLocalLive() {
        for (Channel c : Catalog.get().all()) if (c.kind() == Channel.KIND_LIVE) return true;
        return false;
    }

    private void focusFirstGrid() {
        if (focusedOnce || userNavigated || !UiAdaptive.capabilities(this).tv
                || grid == null) return;
        final int fgen = focusGen;
        grid.post(() -> {
            if (fgen == focusGen) focusFirstGridAttempt(0, fgen);
        });
    }

    private void focusFirstGridAttempt(final int attempt, final int gen) {
        if (focusedOnce || userNavigated || isFinishing()
                || gen != focusGen) return;
        int target = rememberedPos();
        RecyclerView.ViewHolder vh =
                grid.findViewHolderForAdapterPosition(target);
        if (vh != null && vh.itemView.requestFocus()) {
            focusedOnce = true;
        } else if (attempt < 2) {
            if (vh == null) grid.scrollToPosition(target);
            postDelayed(grid, () -> focusFirstGridAttempt(attempt + 1, gen),
                    350);
        } else {
            focusedOnce = true;
            if (!chips.isEmpty() && chips.get(0).tv != null) chips.get(0).tv.requestFocus();
        }
    }

    @Override public void onCatalog(Catalog.State s, String msg, int count) {
        if (s == Catalog.State.READY) {
            stateView.hide();
            buildChips();
            applyFilter();
            focusFirstGrid();
        } else if (s == Catalog.State.LOADING) {
            // Local (DB) catalogue first: never spin while a network refresh runs.
            if (shown.isEmpty() && hasLocalLive()) {
                buildChips();
                applyFilter();
                focusFirstGrid();
            }
            if (shown.isEmpty()) {
                stateView.showLoading(getString(R.string.state_loading));
            } else {
                stateView.hide();
            }
        } else if (s == Catalog.State.ERROR) {
            // Spinner stops on error; Retry is the way out. A grid
            // that already has channels keeps them (no card).
            if (shown.isEmpty()) {
                stateView.showError(getString(R.string.state_error, msg),
                        this::retryCatalog, true);
            } else {
                stateView.hide();
            }
        } else if (s == Catalog.State.EMPTY) {
            if (shown.isEmpty()) {
                stateView.showEmpty(getString(R.string.browse_empty),
                        this::retryCatalog, true);
            } else {
                stateView.hide();
            }
        }
    }

    private java.util.List<String> orderedCategories(java.util.List<String> groups,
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


    private String categoryKey() {
        return favOnly ? "\u0000fav"
                : (curGroup == null ? "\u0000all" : curGroup);
    }

    /** Remembered channel position for the current category, clamped. */
    private int rememberedPos() {
        Integer pos = lastPosByCategory.get(categoryKey());
        int target = pos == null ? 0 : pos;
        return shown.isEmpty() ? 0
                : Math.max(0, Math.min(target, shown.size() - 1));
    }

    private void cancelPendingFocus() {
        focusGen++;
        pendingGridPos = -1;
    }

    private static boolean isInside(View ancestor, View v) {
        while (v != null) {
            if (v == ancestor) return true;
            android.view.ViewParent parent = v.getParent();
            v = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /** Adapter position of the focused grid card, NO_POSITION elsewhere. */
    private int focusedGridPos() {
        View f = getCurrentFocus();
        if (f == null || grid == null || !isInside(grid, f))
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

    /**
     * notifyDataSetChanged without losing the viewer's place: capture
     * focused position + first-visible anchor, re-assert the same
     * position only if focus was dropped/recycled elsewhere (never
     * steal it back from the sidebar/search/top bar).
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
        final int fgen = focusGen;
        grid.post(() -> {
            if (fgen != focusGen || isFinishing()) return;
            if (focusPos >= 0 && focusPos < adapter.getItemCount()) {
                View now = getCurrentFocus();
                if (now == null || (isInside(grid, now)
                        && focusedGridPos() != focusPos)) {
                    RecyclerView.ViewHolder vh = grid
                            .findViewHolderForAdapterPosition(focusPos);
                    if (vh == null || !vh.itemView.requestFocus())
                        focusGridPos(focusPos);
                    return;
                }
            }
            if (first > 0 && lm != null
                    && lm.findFirstVisibleItemPosition() != first)
                lm.scrollToPositionWithOffset(first, offset);
        });
    }

    /** Focus the selected category chip and reveal it in the sidebar. */
    private boolean focusSelectedChip() {
        cancelPendingFocus();
        ChipInfo target = null;
        for (ChipInfo ci : chips) {
            boolean sel = ci.fav ? favOnly
                    : (!favOnly && (ci.group == null
                            ? curGroup == null
                            : ci.group.equals(curGroup)));
            if (sel) { target = ci; break; }
        }
        if (target == null && !chips.isEmpty()) target = chips.get(0);
        if (target == null || target.tv == null) return false;
        final TextView chip = target.tv;
        boolean ok = chip.requestFocus();
        if (sidebarScroll != null && chipRow != null) {
            final int fgen = focusGen;
            sidebarScroll.post(() -> {
                if (fgen != focusGen) return;
                sidebarScroll.requestChildRectangleOnScreen(chipRow,
                        new android.graphics.Rect(chip.getLeft(),
                                chip.getTop(), chip.getRight(),
                                chip.getBottom()), false);
            });
        }
        return ok;
    }

    /** Key of the currently focused grid card, null elsewhere. The
     *  focused card is never removed by a probe/health re-filter. */
    private String focusedCardKey() {
        int pos = focusedGridPos();
        return pos >= 0 && pos < shown.size() ? shown.get(pos).key() : null;
    }

    /** Dead for hideUnavailable: measured playback health OR the
     *  visible-channel probe verdict, focused card exempt. */
    private static boolean deadForHide(Channel c, String exemptKey) {
        if (CatalogHealth.healthStateFor(c.url) < 2
                && !ChannelHealthProbe.isDead(c.url)) return false;
        return exemptKey == null || !exemptKey.equals(c.key());
    }

    /** Start a probe batch over the visible channels around focus
     *  (bounded slice: hashing the whole shown list on the UI thread
     *  after every filter would jank on a large catalogue). */
    private void startProbe() {
        // No probe slots spent when the viewer shows unavailable
        // channels anyway (hideUnavailable off).
        if (shown.isEmpty() || isFinishing()
                || !StoreSettings.hideUnavailable()) return;
        int center = focusedGridPos();
        if (center < 0) center = rememberedPos();
        int from = Math.max(0, Math.min(center - 30,
                Math.max(0, shown.size() - 120)));
        int to = Math.min(shown.size(), from + 120);
        ChannelHealthProbe.start(this,
                new ArrayList<>(shown.subList(from, to)),
                CatalogSources.activeSourceLabel(), () -> {
                    if (isFinishing()) return;
                    // Newly dead: re-filter grid + counters through
                    // hideUnavailable, focus preserved by channel key.
                    lastChipsAll = null;
                    buildChips();
                    applyFilter();
                });
    }

    private void buildChips() {
        final List<Channel> all = Catalog.get().all();
        if (all == lastChipsAll && !chips.isEmpty()) return;
        lastChipsAll = all;
        final String exemptKey = focusedCardKey();
        final int gen = ++chipsGen;
        chipsBg.execute(() -> {
            Map<String, Integer> counts = new java.util.LinkedHashMap<>(); // first-appearance order, not hash order
            Map<String, Integer> beinCounts = new java.util.HashMap<>();
            java.util.Set<String> adultAllowed =
                    CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            final boolean hideBadForCount = StoreSettings.hideUnavailable();
            for (Channel c : all) {
                if (!LiveCardPolicy.matchesForCount(c, hideBadForCount,
                        CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn),
                        deadForHide(c, exemptKey))) continue;
                // v1.154: beIN shelves count even when the channel has
                // NO category (previously skipped above, so shelves
                // could be empty while beIN channels existed).
                String shelf = LiveCardPolicy.beinShelf(c);
                if (shelf != null) {
                    Integer bn = beinCounts.get(shelf);
                    beinCounts.put(shelf, bn == null ? 1 : bn + 1);
                }
                if (!LiveCardPolicy.hasCategory(c)) continue;
                Integer n = counts.get(c.group);
                counts.put(c.group, n == null ? 1 : n + 1);
            }
            Guard.log(Level.INFO, "live", "bein shelves 4k="
                    + beinCounts.getOrDefault(LiveCardPolicy.BEIN_4K, 0)
                    + " hd=" + beinCounts.getOrDefault(LiveCardPolicy.BEIN_HD, 0)
                    + " sd=" + beinCounts.getOrDefault(LiveCardPolicy.BEIN_SD, 0)
                    + " ent=" + beinCounts.getOrDefault(LiveCardPolicy.BEIN_ENT, 0)
                    + " hideBad=" + hideBadForCount
                    + " totalLive=" + all.size());
            final List<String> ordered = orderedCategories(
                    new ArrayList<>(counts.keySet()), counts);
            h.post(() -> {
                if (gen != chipsGen || isFinishing()) return;
                // Preserve sidebar scroll, focused chip and selected
                // category across the rebuild: removeAllViews destroys
                // the focused chip and scrollTo(0,0) threw the viewer
                // back to the top of the category list.
                View focused = getCurrentFocus();
                String focusGroup = null;
                boolean focusFav = false, hadChipFocus = false;
                if (focused != null && focused.getParent() == chipRow) {
                    for (ChipInfo ci : chips) if (ci.tv == focused) {
                        hadChipFocus = true;
                        focusGroup = ci.group;
                        focusFav = ci.fav;
                    }
                }
                final int sideY = sidebarScroll == null ? 0
                        : sidebarScroll.getScrollY();
                final int chipX = chipScroll == null || chips.isEmpty()
                        ? -1 : chipScroll.getScrollX();
                chipRow.removeAllViews();
                chips.clear();
                int total = 0;
                for (int n : counts.values()) total += n;
                addChip(getString(R.string.chip_all), null, false, total);
                addChip(getString(R.string.chip_fav), null, true, -1);
                // v1.153 owner order: dedicated beIN element, shelves
                // 4K then HD then SD, Entertainment below them.
                for (int i = 0; i < LiveCardPolicy.BEIN_GROUPS.length; i++) {
                    int bn = beinCounts.containsKey(
                            LiveCardPolicy.BEIN_GROUPS[i])
                            ? beinCounts.get(LiveCardPolicy.BEIN_GROUPS[i]) : 0;
                    if (bn > 0) addChip(LiveCardPolicy.BEIN_LABELS[i],
                            LiveCardPolicy.BEIN_GROUPS[i], false, bn);
                }
                for (String g : ordered)
                    addChip(CategoryLabels.display(this, g), g, false,
                            counts.containsKey(g) ? counts.get(g) : 0);
                refreshChips(); // curGroup/favOnly untouched: selection kept
                if (hadChipFocus) {
                    // Same main-thread pass: no frame without focus.
                    ChipInfo match = null;
                    for (ChipInfo ci : chips) {
                        if (ci.fav == focusFav && (focusGroup == null
                                ? ci.group == null
                                : focusGroup.equals(ci.group))) {
                            match = ci;
                            break;
                        }
                    }
                    if (match != null) match.tv.requestFocus();
                    else focusSelectedChip();
                }
                final int fGen = focusGen;
                if (sidebarScroll != null)
                    sidebarScroll.post(() -> {
                        if (gen != chipsGen || isFinishing()) return;
                        // Restore, never reset; if the viewer already
                        // moved to another chip, its reveal wins.
                        View now = getCurrentFocus();
                        if (now != null && now.getParent() == chipRow
                                && fGen != focusGen) return;
                        sidebarScroll.scrollTo(0, sideY);
                    });
                if (chipScroll != null) chipScroll.post(() -> {
                    if (gen != chipsGen || isFinishing()) return;
                    if (chipX >= 0) chipScroll.scrollTo(chipX, 0);
                    else chipScroll.scrollTo(chipScroll.getLayoutDirection()
                            == View.LAYOUT_DIRECTION_RTL
                            ? Integer.MAX_VALUE : 0, 0);
                });
            });
        });
    }

    private void addChip(String label, String group, boolean fav, int count) {
        if (group != null && (label == null || label.trim().isEmpty())) return; // v1.146 no silent empty pills
        final ChipInfo ci = new ChipInfo();
        ci.group = group;
        ci.fav = fav;
        boolean tv = UiAdaptive.capabilities(this).tv;
        // One TextView, not a label+count pill: Theme.pill carries the focus FX
        // and Theme.setPillActive restyles it, so a container would lose the
        // v1.109 chip behaviour that lives on this exact view. The gap was three
        // spaces (free width in a 230dp rail) and END ellipsize cut the COUNT
        // first — the number is the only reason it is there (P2-3).
        ci.tv = Theme.pill(this, count >= 0 ? label + "  " + count : label, false);
        // Live chips are flat (v1.145): no zoom, gold border inset.
        Theme.focusFxFlat(ci.tv, 22);
        ci.tv.setTextSize(tv ? 15 : 13);
        ci.tv.setSingleLine(true);
        ci.tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        if (tv) ci.tv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ci.tv.setPadding(dp(16), dp(tv ? 8 : 7), dp(16), dp(tv ? 8 : 7));
        ci.tv.setOnClickListener(v -> {
            int pos = focusedGridPos();
            if (pos >= 0) lastPosByCategory.put(categoryKey(), pos);
            else if (pendingGridPos >= 0)
                lastPosByCategory.put(categoryKey(), pendingGridPos);
            cancelPendingFocus();
            favOnly = ci.fav;
            curGroup = ci.fav ? null : ci.group;
            if (LiveCardPolicy.isBeinGroup(curGroup))
                Guard.log(Level.INFO, "live", "bein shelf clicked: "
                        + curGroup.replace("\u0000", ""));
            refreshChips();
            applyFilter();
        });
        chips.add(ci);
        LinearLayout.LayoutParams lp = tv
                ? new LinearLayout.LayoutParams(MATCH, WRAP)
                : new LinearLayout.LayoutParams(WRAP, WRAP);
        if (!tv) lp.setMarginStart(dp(8));
        chipRow.addView(ci.tv, lp);
    }

    private void refreshChips() {
        for (ChipInfo ci : chips) {
            boolean sel = ci.fav ? favOnly
                    : (!favOnly && (ci.group == null ? curGroup == null : ci.group.equals(curGroup)));
            Theme.setPillActive(ci.tv, sel);
        }
    }

    private void applyFilter() {
        // One normalization pass for the query, outside the loop.
        final String q = LiveCardPolicy.query(search.getText().toString());
        final boolean hideBad = StoreSettings.hideUnavailable();
        final boolean fav = favOnly;
        final String group = curGroup;
        final List<Channel> all = Catalog.get().all();
        final String exemptKey = focusedCardKey();
        final int gen = ++filterGen;
        bg.execute(() -> {
            java.util.Set<String> disc =
                    CatalogHealth.disconnectedLabels().keySet();
            java.util.Set<String> adultAllowed =
                    CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            // How many origins are in play, so the preview names the source only
            // when it actually disambiguates (P1-9).
            java.util.Set<String> origins = new java.util.HashSet<>();
            // One snapshot for the whole scan: the old loop asked
            // StoreFavourites.isFav() per channel, and that takes the Store lock
            // (a favourite toggle from the MENU key can land mid-scan).
            final java.util.Set<String> favKeys =
                    fav ? StoreFavourites.favoriteKeys() : java.util.Collections.<String>emptySet();
            ArrayList<Channel> out = new ArrayList<>();
            for (Channel c : all) {
                // Same predicate the category counters use (buildChips), so a
                // chip's number and the grid's rows cannot disagree (P1-3).
                // Arabic: matched on c.nname(), not raw lname (P0-4).
                if (c.kind() == Channel.KIND_LIVE) origins.add(c.sourceName);
                if (!LiveCardPolicy.matches(c, q, group, fav, hideBad,
                        CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn),
                        favKeys, deadForHide(c, exemptKey))) continue;
                out.add(c);
            }
            // Recent + favourites first (owner), stable for the rest.
            java.util.Map<String, Integer> recentRank = new HashMap<>();
            try {
                java.util.List<StoreHistory.HistoryEntry> hist = StoreHistory.historyList();
                for (int i = 0; i < hist.size(); i++)
                    recentRank.put(hist.get(i).key, i);
            } catch (Throwable t) {
                // Best-effort: ranking falls back to catalogue order. Recorded
                // once per class per process instead of vanishing (Guard.ignored
                // is this project's v1.97 catch policy).
                Guard.ignored("live.recent_rank", t);
            }
            if (LiveCardPolicy.isBeinGroup(group))
                Guard.log(Level.INFO, "live", "bein shelf "
                        + group.replace("\u0000", "")
                        + " filter result=" + out.size());
            final int sources = Math.max(1, origins.size());
            java.util.Collections.sort(out, (a, b) -> {
                int ra = recentRank.containsKey(a.key()) ? recentRank.get(a.key()) : Integer.MAX_VALUE;
                int rb = recentRank.containsKey(b.key()) ? recentRank.get(b.key()) : Integer.MAX_VALUE;
                if (ra != rb) return Integer.compare(ra, rb);   // stable for ties
                boolean fa = StoreFavourites.isFav(a), fb = StoreFavourites.isFav(b);
                if (fa != fb) return fa ? -1 : 1;
                return 0;
            });
            h.post(() -> {
                if (gen != filterGen || isFinishing()) return;
                // Preserve focus by CHANNEL KEY across the re-filter
                // (probe removals shift positions; position alone
                // would land on a different channel).
                final String focusKey = focusedCardKey();
                final int focusPosBefore = focusedGridPos();
                disconnectedLabels = disc;
                liveSourceCount = sources;
                shown = out;
                window = PerfPolicy.windowCovering(
                        Math.min(window, out.size()), out.size(),
                        Math.max(0, rememberedPos()));
                if (window <= 0) window = PerfPolicy.initialWindow(out.size());
                notifyGridPreservingFocus();
                if (focusKey != null) {
                    for (int i = 0; i < out.size(); i++) {
                        if (focusKey.equals(out.get(i).key())) {
                            if (i != focusPosBefore) focusGridPos(i);
                            break;
                        }
                    }
                }
                countText.setText(getString(R.string.count_channels, out.size()));
                startProbe();
                if (!out.isEmpty()) {
                    stateView.hide();
                    int focusPos = focusedGridPos();
                    int previewPos = focusPos >= 0
                            ? Math.min(focusPos, out.size() - 1)
                            : rememberedPos();
                    updatePreview(out.get(previewPos));
                    if (pendingGridPos >= 0) {
                        // A grid landing was in flight for the old
                        // list: re-drive it clamped to the new one.
                        focusGridPos(Math.min(pendingGridPos,
                                out.size() - 1));
                    } else if (UiAdaptive.capabilities(this).tv && !focusedOnce
                            && !userNavigated) {
                        focusedOnce = true;
                        final int fgen = focusGen;
                        final int target = rememberedPos();
                        grid.post(() -> {
                            if (fgen != focusGen || userNavigated) return;
                            RecyclerView.ViewHolder vh = grid
                                    .findViewHolderForAdapterPosition(target);
                            if (vh != null) vh.itemView.requestFocus();
                            else focusGridPos(target);
                        });
                    }
                } else if (Catalog.get().state() == Catalog.State.READY) {
                    // Empty result (category/search/favourites or a
                    // genuinely empty catalogue): Retry refreshes,
                    // but do not steal focus from the chips/search
                    // unless nothing holds it.
                    // "Nothing here" caused by a chip/search is NOT an empty
                    // catalogue: Retry used to re-fetch every source (slow, paid,
                    // and it changed nothing). Offer the action that fits (P1-7).
                    boolean filtered = !q.isEmpty() || group != null || fav;
                    if (filtered) {
                        stateView.showEmpty(getString(R.string.live_empty_filter),
                                getString(R.string.live_clear_filter),
                                this::clearFilters, getCurrentFocus() == null);
                    } else {
                        stateView.showEmpty(getString(R.string.browse_empty),
                                this::retryCatalog, getCurrentFocus() == null);
                    }
                }
            });
        });
    }

    /**
     * One card: logo plate (+ programme bar) and one name row.
     *
     * `sub` and `epg` used to live here as well: both were created, laid out,
     * measured, filled with a localized string on every bind and kept
     * View.GONE the whole time (set GONE in onCreateViewHolder, re-set GONE in
     * both branches of onBindViewHolder). With them went two linear scans over
     * the programme list and a time format per bind (P1-1). If a sub-line is
     * ever wanted for real, it must change the approved card geometry, not be
     * computed and thrown away.
     */
    private static final class VH extends RecyclerView.ViewHolder {
        final TextView name, num, qual;
        final ChannelArt art;
        final LinearLayout progRow;
        final View progFill, progTrack;
        VH(View v, TextView name, ChannelArt art,
           LinearLayout progRow, View progFill, View progTrack,
           TextView num, TextView qual) {
            super(v); this.name = name; this.art = art;
            this.progRow = progRow; this.progFill = progFill; this.progTrack = progTrack;
            this.num = num; this.qual = qual;
        }
    }

    /** EPG clock text: the app's ONE formatter, so this page cannot drift back
     *  into a locale-dependent rendering of "HH:mm" on its own (P0-3). */
    private static String epgTime(long ms) {
        return PlayerFormats.timeFmt(ms);
    }

    /** Flat focus surface: gold tint + gold edge inside the card. */
    private android.graphics.drawable.Drawable focusUnderline() {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        // Soft gold tint plus a thin rounded gold edge (approved 2026-12-30:
        // focus must be visible from across the room). Rounded, never a square.
        g.setColor(Theme.GLASS_FOCUS_CARD);   // was the literal DesignTokens.GLASS_FOCUS_CARD
        g.setCornerRadius(dp(Theme.RADIUS_M));    // was the literal dp(14)
        g.setStroke(dp(2), Theme.GOLD);
        return g;
    }

    /** True when this grid card is the phone-selected (previewed) channel. */
    private boolean isPreviewedCard(View card) {
        Object tag = card.getTag();
        if (!(tag instanceof Integer) || previewedKey == null) return false;
        int pos = (Integer) tag;
        return pos >= 0 && pos < shown.size()
                && previewedKey.equals(shown.get(pos).key());
    }

    private void installCardFocus(View card, TextView name, TextView num, TextView qual, Runnable onFocus) {
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnFocusChangeListener((v, has) -> {
            // Live no-zoom (owner v1.145): colour focus + internal gold
            // border inset ONLY. No scale, no translation, no
            // elevation — geometry never moves, nothing can clip.
            Theme.resetFlatTransform(v);
            boolean selected = !liveIsTv && isPreviewedCard(v);
            name.setTextColor(has || selected ? Theme.GOLD : Theme.TEXT);
            num.setTextColor(has || selected ? Theme.GOLD : Theme.MUTED);
            qual.setTextColor(has || selected ? Theme.GOLD : Theme.MUTED);
            v.setBackground(has ? focusUnderline() : null);
            v.setForeground(has
                    ? Theme.flatFocusBorder(v.getContext(), Theme.RADIUS_M)
                    : null);
            if (has && onFocus != null) onFocus.run();
        });
    }

    /**
     * D-pad matrix (FocusDirectionPolicy): visual Left/Right in RTL
     * and LTR, Up/Down one row, edges consumed (no wrap, no jump to
     * the top bar). Up from the first grid row lands on the selected
     * chip; Down from chips lands on the first grid card.
     */
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN)
            userNavigated = true;
        // GUIDE / INFO / MENU / digits first: they are not D-pad movement and
        // must not fall through to the grid matrix below (P0-5).
        if (handleLiveKey(e)) return true;
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && UiAdaptive.capabilities(this).tv) {
            boolean left = e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_LEFT;
            boolean right = e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean up = e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_UP;
            boolean down = e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
            if (left || right || up || down) {
                View focused = getCurrentFocus();
                boolean rtl = UiAdaptive.isRtl(this);
                // Chips row: sibling step, toward-grid/Down enters it
                // at this category's remembered channel (symmetric
                // with the grid edge returning to the selected chip).
                if (focused != null && focused.getParent() == chipRow) {
                    cancelPendingFocus();
                    // TV sidebar is vertical: Up/Down move between
                    // categories, toward the grid enters it.
                    if (chipRow.getOrientation() == LinearLayout.VERTICAL) {
                        if (up || down) {
                            int idx = chipRow.indexOfChild(focused);
                            int target = idx + (down ? 1 : -1);
                            if (target >= 0 && target < chipRow.getChildCount())
                                chipRow.getChildAt(target).requestFocus();
                            return true;
                        }
                        boolean towardGrid = rtl ? left : right;
                        if (towardGrid && !shown.isEmpty())
                            focusGridPos(rememberedPos());
                        return true;
                    }
                    if (left || right) {
                        int idx = chipRow.indexOfChild(focused);
                        int target = FocusDirectionPolicy.rowTarget(
                                idx, chipRow.getChildCount(), rtl, left);
                        if (target >= 0) chipRow.getChildAt(target).requestFocus();
                        return true;
                    }
                    if (down) {
                        if (!shown.isEmpty()) focusGridPos(rememberedPos());
                        return true;
                    }
                    return super.dispatchKeyEvent(e); // Up: top-bar ladder
                }
                // Grid card (or focus dropped mid-step: pending target
                // is still the base, so rapid repeats keep stepping).
                int pos = focusedGridPos();
                int base = pendingGridPos >= 0 ? pendingGridPos : pos;
                if (base >= 0 && grid != null
                        && (focused == null || isInside(grid, focused))) {
                    int span = lm == null ? 6 : lm.getSpanCount();
                    int count = adapter == null ? 0 : adapter.getItemCount();
                    if (left || right) {
                        int target = FocusDirectionPolicy.gridHorizontalTarget(
                                base, count, span, 0, rtl, left);
                        if (target >= 0) focusGridPos(target);
                        else if (rtl ? right : left) {
                            // Edge toward the categories sidebar:
                            // remember this channel, land on the
                            // selected chip (revealed in the sidebar).
                            lastPosByCategory.put(categoryKey(), base);
                            focusSelectedChip();
                        } else if (pendingGridPos >= 0) {
                            focusGridPos(pendingGridPos);
                        }
                        return true;
                    }
                    if (up && FocusDirectionPolicy.isFirstGridRow(base, span, 0)) {
                        lastPosByCategory.put(categoryKey(), base);
                        focusSelectedChip();
                        return true;
                    }
                    int target = FocusDirectionPolicy.gridVerticalTarget(
                            base, count, span, 0, down);
                    if (target >= 0) focusGridPos(target);
                    else if (pendingGridPos >= 0)
                        focusGridPos(pendingGridPos);
                    return true; // bottom edge consumed
                }
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /**
     * Focus one grid card, coalescing rapid repeats through
     * pendingGridPos: the next press steps from the intended
     * position even before its holder exists. Delayed retries are
     * generation-guarded, so leaving the grid / switching category
     * makes them no-ops instead of focus theft.
     */
    private void focusGridPos(int target) {
        int need = PerfPolicy.windowCovering(window, shown.size(), target);
        if (need > window) {
            int old = window;
            window = need;
            if (adapter != null)
                adapter.notifyItemRangeInserted(old, window - old);
        }
        focusGridPos(target, 0);
    }

    private void focusGridPos(final int target, final int attempt) {
        if (grid == null || adapter == null || target < 0
                || target >= adapter.getItemCount()) return;
        pendingGridPos = target;
        lastPosByCategory.put(categoryKey(), target);
        final int gen = ++focusGen;
        RecyclerView.ViewHolder vh =
                grid.findViewHolderForAdapterPosition(target);
        if (vh != null && vh.itemView.requestFocus()) {
            focusedOnce = true;
            // v1.146 verified landing (same as Browse): clear pending
            // only after post-layout proof focus is on target+visible.
            final View landed = vh.itemView;
            landed.post(() -> {
                if (gen != focusGen || pendingGridPos != target) return;
                android.graphics.Rect r = new android.graphics.Rect();
                boolean visible = landed.getGlobalVisibleRect(r)
                        && r.width() > 0 && r.height() > 0;
                if (landed.isFocused() && visible) {
                    if (pendingGridPos == target) pendingGridPos = -1;
                } else if (attempt < 10) {
                    focusGridPos(target, attempt + 1);
                }
            });
            return;
        }
        if (vh == null && attempt == 0) grid.scrollToPosition(target);
        if (attempt >= 10) { pendingGridPos = -1; return; }
        postDelayed(grid, () -> {
            if (gen == focusGen && pendingGridPos == target)
                focusGridPos(target, attempt + 1);
        }, 50);
    }

    // -------------------------------------------------- live interaction helpers
    // Added by docs/LIVE-UI-REPORT-AR.md (2026-12-28): the page had the four
    // D-pad directions and nothing else. GUIDE / INFO / MENU / CH± work in the
    // player (PlayerActivity:505-519) and were silent here, and the card number
    // printed at onBindViewHolder could not be typed.

    /**
     * Typed channel number. Deliberately the SAME policy and the SAME strings
     * the player uses ({@code ZapPolicy} + R.string.zap_number/zap_missing via
     * {@code PlayerActivityLayer4.typeZapDigit/commitZap}): one remote, one
     * feel. Live had no digit handling at all, so the number printed on every
     * card could not be used (P0-5).
     */
    private String zapBuffer = "";
    private long zapLastAt;
    private TextView zapView;

    /** Fires COMMIT_DELAY_MS after the last digit: the pause IS the commit. */
    private final Runnable commitZapTask = new Runnable() {
        @Override public void run() { commitZap(); }
    };

    /** Rebinds the preview so now/next and the progress bar stay true (P1-8). */
    private final Runnable liveTicker = new Runnable() {
        @Override public void run() { tickEpg(); }
    };

    /** Empty the chip/search narrowing without touching the catalogue. */
    private void clearFilters() {
        curGroup = null;
        favOnly = false;
        if (search != null) search.setText("");
        refreshChips();
        applyFilter();
    }

    /** Drop a half-typed number and put the channel count back. */
    private void clearZap() {
        cancelDelayed(commitZapTask);
        if (!zapBuffer.isEmpty()) {
            zapBuffer = "";
            restoreCount();
        }
    }

    /** The number line is shared with the channel count: never hide it,
     *  always put the count back. */
    private void restoreCount() {
        zapView = null;
        if (countText != null)
            countText.setText(getString(R.string.count_channels, shown.size()));
    }

    /**
     * Show the typed number where the channel count normally sits (the player
     * has its own overlay; the grid has this line, and a second floating label
     * over a TV page is one more thing to aim at).
     */
    private void showZap() {
        if (countText == null) return;
        zapView = countText;
        // Bidi-safe: a typed channel number is Western digits and must not be
        // mirrored by the RTL layout, same as the card numbers.
        countText.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        countText.setText(getString(R.string.zap_number, zapBuffer));
    }

    /** Jump to the typed channel number; an unknown number says so, nothing moves. */
    private void commitZap() {
        cancelDelayed(commitZapTask);
        String typed = zapBuffer;
        zapBuffer = "";
        restoreCount();
        int idx = ZapPolicy.indexFor(typed, shown.size());
        if (idx < 0) {
            if (!typed.isEmpty())
                Toast.makeText(this, getString(R.string.zap_missing, typed),
                        Toast.LENGTH_SHORT).show();
            return;
        }
        // Land on the card: move focus and preview it. NOT playChannel() —
        // typing a number on the grid selects, the way the D-pad selects;
        // opening the player stays behind ENTER. (In the player, the same keys
        // switch channels because you are already watching.)
        focusGridPos(idx);
        if (idx < shown.size()) updatePreviewNow(shown.get(idx));
    }

    /** Current programme of a channel (single source for card + preview). */
    private EpgProgramme currentProgrammeOf(Channel c) {
        if (c == null) return null;
        java.util.List<EpgProgramme> l = CatalogEpg.epgFor(c);
        if (l.isEmpty()) return null;
        EpgProgramme cur = CatalogEpg.currentProgramme(l, System.currentTimeMillis());
        return cur != null && cur.title != null && !cur.title.trim().isEmpty() ? cur : null;
    }

    /** Progress split by layout weights: reuses the existing LayoutParams
     *  instead of allocating two per bind (they churned every frame). */
    private static void setWeights(View fill, View track, float frac) {
        ViewGroup.LayoutParams f = fill.getLayoutParams();
        ViewGroup.LayoutParams t = track.getLayoutParams();
        if (f instanceof LinearLayout.LayoutParams && t instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) f).weight = Math.max(0.001f, frac);
            ((LinearLayout.LayoutParams) t).weight = Math.max(0.001f, 1f - frac);
            fill.requestLayout();
            track.requestLayout();
        }
    }

    /** The channel the viewer is pointing at, or the previewed one. */
    private Channel focusedChannel() {
        int pos = focusedGridPos();
        if (pos < 0) pos = pendingGridPos;
        if (pos < 0) pos = rememberedPos();
        if (pos < 0 || pos >= shown.size()) return null;
        return shown.get(pos);
    }

    /**
     * TV remote keys the grid must answer; true = consumed. The player answers
     * GUIDE / INFO / MENU / CH± / digits (PlayerActivity:505-519,
     * PlayerActivityLayer4.typeZapDigit) and this page answered none of them,
     * while printing a channel number on every card (P0-5).
     *
     * Digits build a channel number with the player's own ZapPolicy: "1" then
     * "2" lands on 12, a pause commits it, ENTER commits early.
     */
    private boolean handleLiveKey(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_GUIDE) {
            AppNav.openTab(this, AppNav.TAB_GUIDE);
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_CHANNEL_UP
                || code == android.view.KeyEvent.KEYCODE_CHANNEL_DOWN) {
            // Same ±1 the viewer gets inside the player, applied to the grid
            // selection so the two pages feel like one product.
            if (shown.isEmpty()) return false;
            int from = rememberedPos();
            if (from < 0) from = 0;
            int delta = code == android.view.KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1;
            int idx = ((from + delta) % shown.size() + shown.size()) % shown.size();
            focusGridPos(idx);
            updatePreviewNow(shown.get(idx));
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_INFO) {
            // INFO in the player is the technical HUD, which does not exist
            // here; what a viewer wants from a grid cell is the programme.
            AppNav.openTab(this, AppNav.TAB_GUIDE);
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_MENU) {
            Channel c = focusedChannel();
            if (c == null) return false;
            boolean now = StoreFavourites.toggleFav(c);
            Toast.makeText(this, now ? R.string.fav_on : R.string.fav_off,
                    Toast.LENGTH_SHORT).show();
            // The favourites chip count and the card star both change.
            lastChipsAll = null;
            buildChips();
            notifyGridPreservingFocus();
            return true;
        }
        int digit = PlayerFormats.zapDigit(code);
        if (digit >= 0) {
            // A digit belongs to whatever text field holds focus (the filter box
            // on phones): the page must not swallow it (P0-5).
            View f = getCurrentFocus();
            if (f instanceof EditText && f.isFocused()) return false;
            zapBuffer = ZapPolicy.append(zapBuffer, digit);
            zapLastAt = android.os.SystemClock.elapsedRealtime();
            showZap();
            cancelDelayed(commitZapTask);
            // shouldCommit(buffer, lastAt, lastAt) == "buffer is full": commit
            // immediately on the 4th digit, otherwise let the pause commit it,
            // exactly as PlayerActivityLayer4.typeZapDigit does.
            if (ZapPolicy.shouldCommit(zapBuffer, zapLastAt, zapLastAt)) commitZap();
            else postDelayed(commitZapTask, ZapPolicy.COMMIT_DELAY_MS);
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_ENTER
                || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (!zapBuffer.isEmpty()) { commitZap(); return true; }
            return false;
        }
        if (code == android.view.KeyEvent.KEYCODE_DEL
                || code == android.view.KeyEvent.KEYCODE_CLEAR) {
            if (!zapBuffer.isEmpty()) { clearZap(); return true; }
            return false;
        }
        // D-pad movement abandons the half-typed number instead of silently
        // teleporting the viewer to whatever number it later completes to.
        if (!zapBuffer.isEmpty()) {
            if (code == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || code == android.view.KeyEvent.KEYCODE_BACK
                    || code == android.view.KeyEvent.KEYCODE_DPAD_UP
                    || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    || code == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                clearZap();
                return false;
            }
        }
        return false;
    }

    /** Rebind the previewed channel so the guide text cannot go stale. */
    private void tickEpg() {
        if (isFinishing() || shown.isEmpty()) return;
        int pos = focusedGridPos();
        if (pos < 0) pos = rememberedPos();
        if (pos < 0 || pos >= shown.size()) return;
        Channel c = shown.get(pos);
        cancelDelayed(previewTask);
        previewPending = c;
        bindPreview(c);
        scheduleTicker(c);
    }

    /**
     * One timer instead of none. GuidePolicy pins the next wake just past the
     * end of the programme being shown, so the boundary flips by itself; the
     * routine case is a minute (the UI's own resolution).
     */
    private void scheduleTicker(Channel c) {
        cancelDelayed(liveTicker);
        if (c == null) {
            postDelayed(liveTicker, GuidePolicy.IDLE_REFRESH_MS);
            return;
        }
        EpgProgramme cur = currentProgrammeOf(c);
        long now = System.currentTimeMillis();
        long delay = cur == null ? GuidePolicy.IDLE_REFRESH_MS
                : GuidePolicy.nextRefreshMs(now, cur.startMs, cur.endMs);
        postDelayed(liveTicker, Math.max(GuidePolicy.FAST_REFRESH_MS, delay));
    }

    private final class LiveAdapter extends RecyclerView.Adapter<VH> {
        int plateDp = 104; // refined from measured grid height on TV
        @Override public int getItemCount() {
            return Math.min(window, shown.size());
        }

        @Override public VH onCreateViewHolder(ViewGroup parent, int type) {
            LinearLayout card = new LinearLayout(LiveActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClipChildren(false);
            Theme.noClip(card);
            // Clearance inside card bounds for the flat focus border.
            card.setPadding(dp(9), dp(6), dp(9), 0);
            card.setBackground(null);

            // Logo plate: FIT_CENTER contained, bounded, full opacity;
            // nothing is drawn over the logo (no number/quality badge).
            FrameLayout plate = new FrameLayout(LiveActivity.this);
            ChannelArt art = new ChannelArt(LiveActivity.this, 14, 320, 180);
            art.setLogoContain(true);
            plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
            plate.setClipChildren(false);
            plate.setClipToPadding(false);
            card.addView(plate, new LinearLayout.LayoutParams(
                    MATCH, dp(UiAdaptive.capabilities(LiveActivity.this).tv ? plateDp : 84)));

            // Name row BELOW the plate: number + name + quality.
            // Fixed 22dp so row pitch matches FocusDirectionPolicy.
            LinearLayout nameRow = new LinearLayout(LiveActivity.this);
            nameRow.setOrientation(LinearLayout.HORIZONTAL);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView num = Theme.text(LiveActivity.this, "", 11, Theme.MUTED, true);
            num.setGravity(Gravity.CENTER);
            num.setIncludeFontPadding(false);
            nameRow.addView(num, new LinearLayout.LayoutParams(WRAP, WRAP));
            TextView name = Theme.text(LiveActivity.this, "", 12, Theme.TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setIncludeFontPadding(false);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            nlp.setMarginStart(dp(6));
            nameRow.addView(name, nlp);
            TextView qual = Theme.text(LiveActivity.this, "", 10, Theme.MUTED, true);
            qual.setGravity(Gravity.CENTER);
            qual.setIncludeFontPadding(false);
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            qlp.setMarginStart(dp(6));
            nameRow.addView(qual, qlp);
            card.addView(nameRow, new LinearLayout.LayoutParams(MATCH, dp(22))); // 11sp Cairo*1.92=21.1dp fits

            // Programme bar sits on the plate; the "now/next" text lives in the
            // preview strip only (one place, one refresh timer).
            LinearLayout progRow = new LinearLayout(LiveActivity.this);
            progRow.setOrientation(LinearLayout.HORIZONTAL);
            progRow.setVisibility(View.GONE);
            View progFill = new View(LiveActivity.this);
            View progTrack = new View(LiveActivity.this);
            progRow.addView(progFill, new LinearLayout.LayoutParams(0, dp(3), 1f));
            progRow.addView(progTrack, new LinearLayout.LayoutParams(0, dp(3), 1f));
            FrameLayout.LayoutParams prlp = new FrameLayout.LayoutParams(
                    MATCH, dp(4), Gravity.BOTTOM);
            plate.addView(progRow, prlp);

            installCardFocus(card, name, num, qual, () -> {
                Object tag = card.getTag();
                if (tag instanceof Integer) {
                    int pos = (Integer) tag;
                    if (pos >= 0 && pos < shown.size()) {
                        lastPosByCategory.put(categoryKey(), pos);
                        updatePreview(shown.get(pos));
                    }
                }
            });
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(MATCH, WRAP);
            lp.setMargins(dp(5), dp(5), dp(5), dp(7));
            card.setLayoutParams(lp);
            return new VH(card, name, art, progRow, progFill, progTrack, num, qual);
        }

        @Override public void onBindViewHolder(final VH holder, int pos) {
            if (PerfPolicy.shouldGrow(pos, window, shown.size())) {
                grid.post(() -> {
                    int old = window;
                    window = PerfPolicy.nextWindow(window, shown.size());
                    if (adapter != null && window > old) {
                        adapter.notifyItemRangeInserted(old, window - old);
                        startProbe(); // newly visible channels probe too
                    }
                });
            }
            // Recycled holder: reapply focus visuals (no focus event fires).
            boolean f = holder.itemView.isFocused();
            boolean selected = !liveIsTv && previewedKey != null
                    && pos < shown.size()
                    && previewedKey.equals(shown.get(pos).key());
            holder.name.setTextColor(f || selected ? Theme.GOLD : Theme.TEXT);
            holder.num.setTextColor(f || selected ? Theme.GOLD : Theme.MUTED);
            holder.qual.setTextColor(f || selected ? Theme.GOLD : Theme.MUTED);
            // Recycle reset (v1.145): a recycled holder must never keep
            // the previous card's transform/elevation/background/
            // foreground — no focus event fires on rebind to clear it,
            // and a running zoom animation would re-apply scale after
            // a plain setScaleX(1f). Flat state is reapplied exactly.
            Theme.resetFlatTransform(holder.itemView);
            holder.itemView.setBackground(f ? focusUnderline() : null);
            holder.itemView.setForeground(f
                    ? Theme.flatFocusBorder(holder.itemView.getContext(),
                            Theme.RADIUS_M)
                    : null);
            final Channel c = shown.get(pos);
            // Name: hoisted patterns in LiveCardPolicy. The old code called
            // String.replaceAll three times per bind, compiling a Pattern each
            // time — against the rule this project wrote for itself in
            // Channel.java:165 ("Pattern compiled ONCE"), on the hottest path
            // in the app (P1-2).
            holder.name.setText(LiveCardPolicy.nameWithFav(
                    LiveCardPolicy.displayName(c.name), StoreFavourites.isFav(c)));

            // Progress bar under the logo: the ONLY thing this block used to
            // compute that is actually displayed. holder.sub and holder.epg are
            // View.GONE from onCreateViewHolder and never turned VISIBLE, yet
            // every bind built their strings, ran two linear scans over the
            // programme list and formatted a time for them (P1-1). Removed with
            // the views.
            EpgProgramme cur = currentProgrammeOf(c);
            if (cur != null && cur.endMs > cur.startMs) {
                long nowMs = System.currentTimeMillis();
                float frac = (float) Math.max(0, Math.min(
                        cur.endMs - cur.startMs, nowMs - cur.startMs))
                        / (float) (cur.endMs - cur.startMs);
                setWeights(holder.progFill, holder.progTrack, frac);
                holder.progRow.setVisibility(View.VISIBLE);
            } else {
                holder.progRow.setVisibility(View.GONE);
            }
            A11y.describe(holder.itemView, A11yLabel.card(
                    LiveCardPolicy.numberLabel(pos), c.name,
                    Theme.qualityBadge(c.name),
                    CategoryLabels.display(LiveActivity.this, c.group),
                    CatalogHealth.healthStateFor(c.url) >= 2
                            ? getString(R.string.channel_offline) : null,
                    StoreFavourites.isFav(c) ? getString(R.string.chip_fav) : null));
            // v1.93: plate height refined after holders exist; apply on
            // every bind so recycled holders never keep the stale 104dp.
            View plate = (View) holder.art.getParent();
            int wantPlate = dp(UiAdaptive.capabilities(LiveActivity.this).tv ? plateDp : 84);
            if (plate.getLayoutParams().height != wantPlate) {
                plate.getLayoutParams().height = wantPlate;
                plate.requestLayout();
            }
            holder.num.setText(LiveCardPolicy.numberLabel(pos));
            String provenQ = Theme.qualityBadge(c.name);
            holder.qual.setText(provenQ);
            holder.qual.setVisibility(provenQ.isEmpty() ? View.GONE : View.VISIBLE);
            holder.art.bind(c);
            holder.art.setDimmed(false); // icons full opacity, always
            holder.itemView.setTag(pos);
            holder.itemView.setOnClickListener(v -> {
                int p = holder.getBindingAdapterPosition();
                if (p == RecyclerView.NO_POSITION || p >= shown.size()) return;
                if (liveIsTv) { playChannel(p); return; }
                // Phone model: tap switches the fixed now/next
                // preview; tapping the selected channel plays it.
                Channel tapped = shown.get(p);
                if (dev.layali.tv.phone.PhonePolicy.liveTap(
                        previewedKey, tapped.key())
                        == dev.layali.tv.phone.PhonePolicy.LiveTap.PLAY) {
                    playChannel(p);
                } else {
                    String was = previewedKey;
                    lastPosByCategory.put(categoryKey(), p);
                    updatePreviewNow(tapped);
                    notifyItemChanged(p);
                    if (was != null) {
                        for (int i = 0; i < shown.size(); i++) {
                            if (was.equals(shown.get(i).key()) && i != p) {
                                notifyItemChanged(i);
                                break;
                            }
                        }
                    }
                }
            });
            holder.itemView.setOnLongClickListener(v -> {
                boolean now = StoreFavourites.toggleFav(c);
                Toast.makeText(LiveActivity.this,
                        now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
                int p = holder.getBindingAdapterPosition();
                if (p != RecyclerView.NO_POSITION) notifyItemChanged(p);
                return true;
            });
        }

        @Override public void onViewRecycled(VH holder) {
            // Same flat reset as onBind: recycled = unfocused, unscaled,
            // no elevation/background/foreground left from the last card.
            Theme.resetFlatTransform(holder.itemView);
            holder.itemView.setBackground(null);
            holder.itemView.setForeground(null);
            super.onViewRecycled(holder);
        }
    }
}
