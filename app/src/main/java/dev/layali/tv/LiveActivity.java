package dev.layali.tv;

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

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
        if (lm != null) lm.setSpanCount(UiAdaptive.posterColumns(this));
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
        col.setClipChildren(true);
        root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE); // ar RTL, en/fr LTR
        // Fixed height + padding so icons stay inside the bar and never ride up above search.
        bar.setMinimumHeight(dp(tv ? 72 : 56));
        bar.setPadding(dp(tv ? 14 : 10), dp(tv ? 10 : 8), dp(tv ? 14 : 10), dp(tv ? 10 : 8));
        bar.setClipChildren(true);
        bar.setClipToPadding(true);
        TextView title = Theme.text(this, getString(tv ? R.string.nav_live
                : R.string.phone_nav_live), tv ? 30 : 22, Theme.TEXT, true);
                search = Theme.field(this, getString(R.string.search_hint), Theme.INPUT_TEXT);
        if (tv) {
            // TV: inline field must not steal first focus/open the IME (Home pattern).
            search.setFocusable(false);
            search.setCursorVisible(false);
            search.setOnClickListener(v -> startActivity(new Intent(LiveActivity.this, SearchActivity.class)));
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                dp(tv ? 300 : (portrait ? 150 : 240)), WRAP);
        slp.setMarginStart(dp(10));
        bar.addView(search, slp);
        // Profile icon: physical top-right beside search (RTL: added first),
        // TV and phone alike (owner order 2026-12-15).
        bar.removeView(search);
        accountHub = AppNav.accountHub(this);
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
            body.addView(sidebar, new LinearLayout.LayoutParams(dp(230), MATCH));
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
        lm = new GridLayoutManager(this, UiAdaptive.capabilities(this).tv ? 6 : UiAdaptive.posterColumns(this));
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
            int plate = Math.min(96, FocusDirectionPolicy.livePlateHeightDp(availDp));
            if (Math.abs(plate - adapter.plateDp) >= 2) {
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
     *  its own line, progress under them. Black #050505 surface,
     *  gold #D6A52C only for meta/focused/selected, no yellow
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
        TextView live = Theme.text(this, "\u25CF LIVE", 11, 0xFFFFFFFF, true);
        live.setGravity(Gravity.CENTER);
        live.setIncludeFontPadding(false);
        live.setPadding(dp(10), dp(3), dp(10), dp(3));
        GradientDrawable liveBg = new GradientDrawable();
        liveBg.setColor(0xFFE53935);
        liveBg.setCornerRadius(dp(999));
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
        trackBg.setColor(0xFF2A2519);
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
        previewArt.bind(c);
        previewName.setText(c.name);
        String qb = Theme.qualityBadge(c.name);
        boolean disc = disconnectedLabels.contains(c.sourceName);
        int hs = CatalogHealth.healthStateFor(c.url);
        String meta = CategoryLabels.display(this, c.group);
        if (!qb.isEmpty()) meta += "  \u00B7  " + qb;
        if (disc) meta += "  \u00B7  " + getString(R.string.channel_unavailable);
        else if (hs >= 2) meta += "  \u00B7  " + getString(R.string.channel_offline);
        previewMeta.setText(meta);
        java.util.List<EpgProgramme> epgList = CatalogEpg.epgFor(c);
        long nowMs = System.currentTimeMillis();
        EpgProgramme cur = CatalogEpg.currentProgramme(epgList, nowMs);
        if (cur != null && cur.title != null && !cur.title.trim().isEmpty()) {
            previewEpg.setText(getString(R.string.epg_now) + ": "
                    + cur.title.trim());
            EpgProgramme nxt = CatalogEpg.nextProgramme(epgList, nowMs);
            previewEpgNext.setText(nxt != null && nxt.title != null
                    && !nxt.title.trim().isEmpty()
                    ? getString(R.string.epg_next) + " "
                            + epgTime(nxt.startMs) + " " + nxt.title.trim()
                    : "");
            if (cur.endMs > cur.startMs) {
                float frac = (float) Math.max(0, Math.min(
                        cur.endMs - cur.startMs, nowMs - cur.startMs))
                        / (float) (cur.endMs - cur.startMs);
                previewProgFill.setLayoutParams(new LinearLayout.LayoutParams(
                        0, dp(3), Math.max(0.001f, frac)));
                previewProgTrack.setLayoutParams(new LinearLayout.LayoutParams(
                        0, dp(3), Math.max(0.001f, 1f - frac)));
                previewProgRow.setVisibility(View.VISIBLE);
            } else previewProgRow.setVisibility(View.GONE);
        } else {
            previewEpg.setText(R.string.epg_none);
            previewEpgNext.setText("");
            previewProgRow.setVisibility(View.GONE);
        }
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

    private void buildChips() {
        final List<Channel> all = Catalog.get().all();
        if (all == lastChipsAll && !chips.isEmpty()) return;
        lastChipsAll = all;
        final int gen = ++chipsGen;
        chipsBg.execute(() -> {
            Map<String, Integer> counts = new java.util.LinkedHashMap<>(); // first-appearance order, not hash order
            java.util.Set<String> adultAllowed =
                    CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            for (Channel c : all) {
                if (c.kind() != Channel.KIND_LIVE) continue;
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                if (c.group.isEmpty()) continue;
                Integer n = counts.get(c.group);
                counts.put(c.group, n == null ? 1 : n + 1);
            }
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
        final ChipInfo ci = new ChipInfo();
        ci.group = group;
        ci.fav = fav;
        boolean tv = UiAdaptive.capabilities(this).tv;
        ci.tv = Theme.pill(this, count >= 0 ? label + "   " + count : label, false);
        ci.tv.setTextSize(tv ? 15 : 13);
        ci.tv.setSingleLine(true);
        ci.tv.setEllipsize(TextUtils.TruncateAt.END);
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
        final String q = search.getText().toString().trim()
                .toLowerCase(Locale.ROOT);
        final boolean hideBad = StoreSettings.hideUnavailable();
        final boolean fav = favOnly;
        final String group = curGroup;
        final List<Channel> all = Catalog.get().all();
        final int gen = ++filterGen;
        bg.execute(() -> {
            java.util.Set<String> disc =
                    CatalogHealth.disconnectedLabels().keySet();
            java.util.Set<String> adultAllowed =
                    CatalogAlternatives.adultAllowedLabels();
            boolean adultOn = CatalogAlternatives.adultFilterEnabled();
            ArrayList<Channel> out = new ArrayList<>();
            for (Channel c : all) {
                if (c.kind() != Channel.KIND_LIVE) continue;
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                if (fav && !StoreFavourites.isFav(c)) continue;
                if (group != null && !group.equals(c.group)) continue;
                if (!q.isEmpty() && !c.lname.contains(q)) continue;
                out.add(c);
            }
            // Recent + favourites first (owner), stable for the rest.
            java.util.Map<String, Integer> recentRank = new HashMap<>();
            try {
                java.util.List<StoreHistory.HistoryEntry> hist = StoreHistory.historyList();
                for (int i = 0; i < hist.size(); i++)
                    recentRank.put(hist.get(i).key, i);
            } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            java.util.Collections.sort(out, (a, b) -> {
                int ra = recentRank.containsKey(a.key()) ? recentRank.get(a.key()) : Integer.MAX_VALUE;
                int rb = recentRank.containsKey(b.key()) ? recentRank.get(b.key()) : Integer.MAX_VALUE;
                if (ra != rb) return Integer.compare(ra, rb);
                boolean fa = StoreFavourites.isFav(a), fb = StoreFavourites.isFav(b);
                if (fa != fb) return fa ? -1 : 1;
                return 0;
            });
            h.post(() -> {
                if (gen != filterGen || isFinishing()) return;
                disconnectedLabels = disc;
                shown = out;
                window = PerfPolicy.windowCovering(
                        Math.min(window, out.size()), out.size(),
                        Math.max(0, rememberedPos()));
                if (window <= 0) window = PerfPolicy.initialWindow(out.size());
                notifyGridPreservingFocus();
                countText.setText(getString(R.string.count_channels, out.size()));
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
                    stateView.showEmpty(getString(R.string.browse_empty),
                            this::retryCatalog, getCurrentFocus() == null);
                }
            });
        });
    }

    private static final class VH extends RecyclerView.ViewHolder {
        final TextView name, sub, epg, num, qual;
        final ChannelArt art;
        final LinearLayout progRow;
        final View progFill, progTrack;
        VH(View v, TextView name, TextView sub, TextView epg, ChannelArt art,
           LinearLayout progRow, View progFill, View progTrack,
           TextView num, TextView qual) {
            super(v); this.name = name; this.sub = sub; this.epg = epg; this.art = art;
            this.progRow = progRow; this.progFill = progFill; this.progTrack = progTrack;
            this.num = num; this.qual = qual;
        }
    }

    private static String epgTime(long ms) {
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(ms));
    }

    /** 3D focus indicator: scale + rise + shadow, no yellow square/ring. */
    private android.graphics.drawable.Drawable focusUnderline() {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        // Soft gold tint only: no frame around the card (owner rule).
        g.setColor(0x33D6A52C);
        g.setCornerRadius(dp(14));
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
            v.setForeground(null); // no yellow square/frame, ever
            // Gold marks ONLY the focused title/number/quality
            // (owner 2026-12-18: focus was invisible, gold was everywhere).
            boolean selected = !liveIsTv && isPreviewedCard(v);
            name.setTextColor(has || selected ? Theme.GOLD : Theme.TEXT);
            num.setTextColor(has || selected ? Theme.GOLD : Theme.MUTED);
            qual.setTextColor(has || selected ? Theme.GOLD : Theme.MUTED);
            // Focus underline (not a frame): readable at TV distance.
            v.setBackground(has ? focusUnderline() : null);
            // No bringToFront: it reorders the grid's children.
            // Elevation + translationZ (below) carry the 3D lift.
            v.setElevation(has ? dp(28) : 0f);
            v.animate().cancel();
            v.animate().scaleX(has ? 1.16f : 1f).scaleY(has ? 1.16f : 1f)
                    .translationY(has ? -dp(12) : 0f)
                    .translationZ(has ? dp(32) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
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
            if (pendingGridPos == target) pendingGridPos = -1;
            focusedOnce = true;
            return;
        }
        if (vh == null && attempt == 0) grid.scrollToPosition(target);
        if (attempt >= 10) { pendingGridPos = -1; return; }
        postDelayed(grid, () -> {
            if (gen == focusGen && pendingGridPos == target)
                focusGridPos(target, attempt + 1);
        }, 50);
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
            // Clearance inside card bounds for the 3D focus lift.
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

            TextView epg = Theme.text(LiveActivity.this, "", 12, Theme.BRAND_SOFT, false);
            epg.setMaxLines(1);
            epg.setEllipsize(TextUtils.TruncateAt.END);
            epg.setVisibility(View.GONE); // EPG lives in the preview strip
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

            TextView sub = Theme.text(LiveActivity.this, "", 12, Theme.MUTED, false);
            sub.setVisibility(View.GONE);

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
            return new VH(card, name, sub, epg, art, progRow, progFill, progTrack, num, qual);
        }

        @Override public void onBindViewHolder(final VH holder, int pos) {
            if (PerfPolicy.shouldGrow(pos, window, shown.size())) {
                grid.post(() -> {
                    int old = window;
                    window = PerfPolicy.nextWindow(window, shown.size());
                    if (adapter != null && window > old)
                        adapter.notifyItemRangeInserted(old, window - old);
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
            if (!f) { holder.itemView.setScaleX(1f); holder.itemView.setScaleY(1f);
                holder.itemView.setTranslationY(0f); holder.itemView.setTranslationZ(0f); }
            final Channel c = shown.get(pos);
            // Quality lives in its own badge; repeating it in the
            // name clipped the real title (FHD beIN.. field defect).
            String disp = c.name.replaceAll(
                    "(?i)\\b(4K|UHD|FHD|HD|SD|HEVC|1080P|720P|ENGLISH|ARABIC|FRANCAIS)\\b", "")
                    .replaceAll("\\([^)]*\\)", "")
                    .replaceAll("\\s+", " ").trim();
            holder.name.setText((StoreFavourites.isFav(c) ? "\u2605 " : "")
                    + (disp.isEmpty() ? c.name : disp));
            int hs = CatalogHealth.healthStateFor(c.url);
            String qb = Theme.qualityBadge(c.name);
            boolean disc = disconnectedLabels.contains(c.sourceName);
            holder.sub.setText((c.group.isEmpty() ? "\u2014" : c.group)
                    + (qb.isEmpty() ? "" : " \u00B7 " + qb)
                    + (disc ? " \u00B7 " + getString(R.string.channel_unavailable)
                            : (hs >= 2 ? " \u00B7 " + getString(R.string.channel_offline) : "")));
            holder.sub.setTextColor(disc ? 0xFFFCA5A5 : Theme.MUTED);
            java.util.List<EpgProgramme> epgList = CatalogEpg.epgFor(c);
            long nowMs = System.currentTimeMillis();
            EpgProgramme cur = CatalogEpg.currentProgramme(epgList, nowMs);
            if (cur != null && cur.title != null && !cur.title.trim().isEmpty()) {
                StringBuilder et = new StringBuilder("\u25B6 " + cur.title.trim());
                EpgProgramme nxt = CatalogEpg.nextProgramme(epgList, nowMs);
                if (nxt != null && nxt.title != null && !nxt.title.trim().isEmpty()) {
                    et.append("\n").append(epgTime(nxt.startMs)).append("  ").append(nxt.title.trim());
                }
                holder.epg.setText(et.toString());
                holder.epg.setVisibility(View.GONE); // preview strip owns EPG
                if (cur.endMs > cur.startMs) {
                    float frac = (float) Math.max(0, Math.min(cur.endMs - cur.startMs, nowMs - cur.startMs))
                            / (float) (cur.endMs - cur.startMs);
                    holder.progFill.setLayoutParams(new LinearLayout.LayoutParams(0, dp(3), Math.max(0.001f, frac)));
                    holder.progTrack.setLayoutParams(new LinearLayout.LayoutParams(0, dp(3), Math.max(0.001f, 1f - frac)));
                    holder.progRow.setVisibility(View.VISIBLE);
                } else {
                    holder.progRow.setVisibility(View.GONE);
                }
            } else {
                holder.epg.setVisibility(View.GONE);
                holder.progRow.setVisibility(View.GONE);
            }
            // v1.93: plate height refined after holders exist; apply on
            // every bind so recycled holders never keep the stale 104dp.
            View plate = (View) holder.art.getParent();
            int wantPlate = dp(UiAdaptive.capabilities(LiveActivity.this).tv ? plateDp : 84);
            if (plate.getLayoutParams().height != wantPlate) {
                plate.getLayoutParams().height = wantPlate;
                plate.requestLayout();
            }
            holder.num.setText(String.valueOf(pos + 1));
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
    }
}
