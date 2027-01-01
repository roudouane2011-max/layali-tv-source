package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Series page / episode picker: poster header, meta, plot, season
 *  chips and episode list (tap plays the episode). */
public class SeriesDetailActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private String seriesId, seriesName, coverUrl;
    private XtreamCatalog.SeriesInfo info;
    private LinearLayout epList, seasonRow;
    private HorizontalScrollView seasonScroll;
    private TextView backPill;
    private View accountHub;
    private TextView metaText, plotText, stateText, trailerBtn, retryButton, favBtn;
    private ProgressBar stateProgress;
    private int curSeason = -1; // -1 = all seasons
    private boolean seasonChosen;
    private boolean epFocusDone;
    private int lastEpIndex;

    private int dp(float v) { return Theme.dp(this, v); }

    private void setState(int res) {
        setState(res, null);
    }

    private void setState(int res, Runnable retryAction) {
        if (stateText == null) return;
        if (res == 0) {
            stateText.setText("");
            stateText.setVisibility(View.GONE);
            stateProgress.setVisibility(View.GONE);
            retryButton.setVisibility(View.GONE);
            retryButton.setOnClickListener(null);
        } else {
            stateText.setText(res);
            stateText.setVisibility(View.VISIBLE);
            stateProgress.setVisibility(res == R.string.series_loading
                    ? View.VISIBLE : View.GONE);
            retryButton.setVisibility(retryAction == null ? View.GONE : View.VISIBLE);
            retryButton.setOnClickListener(retryAction == null ? null : v -> retryAction.run());
            if (retryAction != null && UiAdaptive.isTV(this)
                    && (getCurrentFocus() == null || getCurrentFocus() == backPill)) {
                retryButton.post(() -> {
                    if (retryButton.getVisibility() == View.VISIBLE)
                        retryButton.requestFocus();
                });
            }
        }
    }

    /** Initial TV focus: first episode once episodes exist, but never
     *  steal focus from a season chip the user already reached while
     *  episodes were loading. */
    private void focusFirstEpisode() {
        if (epFocusDone || !UiAdaptive.isTV(this) || epList == null) return;
        View f = getCurrentFocus();
        if (f != null && f != backPill && f.isClickable()) { epFocusDone = true; return; }
        epFocusDone = true;
        focusEpisode(0);
    }

    @Override protected View focusFallback() {
        if (retryButton != null && retryButton.getVisibility() == View.VISIBLE)
            return retryButton;
        return epList != null && epList.getChildCount() > 0
                ? epList.getChildAt(Math.min(lastEpIndex,
                        epList.getChildCount() - 1))
                : backPill;
    }

    private void focusEpisode(final int idx) {
        if (epList == null || epList.getChildCount() == 0) return;
        final int to = Math.max(0, Math.min(idx, epList.getChildCount() - 1));
        epList.post(() -> {
            if (to < epList.getChildCount())
                epList.getChildAt(to).requestFocus();
        });
    }

    private void focusSeasonChip(int idx) {
        if (seasonRow == null || seasonRow.getChildCount() == 0) {
            focusEpisode(lastEpIndex);
            return;
        }
        final int to = Math.max(0, Math.min(idx, seasonRow.getChildCount() - 1));
        final View chip = seasonRow.getChildAt(to);
        chip.requestFocus();
        if (seasonScroll != null) {
            seasonScroll.post(() -> seasonScroll.requestChildRectangleOnScreen(
                    seasonRow, new android.graphics.Rect(chip.getLeft(),
                            chip.getTop(), chip.getRight(), chip.getBottom()),
                    false));
        }
    }

    private int selectedSeasonChipIndex() {
        if (info == null || curSeason < 0) return 0;
        int idx = info.seasons.indexOf(curSeason);
        return idx < 0 ? 0 : idx + 1; // +1 for the All chip
    }

    /**
     * Visual-direction D-pad matrix for the picker: Arabic Left =
     * next season chip, French/English Right = next; episode rows
     * are a vertical list (Up/Down one episode, Left/Right stay);
     * ladder back -> seasons -> episodes and back. Runs before the
     * base activity's generic handler so focus never moves twice.
     */
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN
                && UiAdaptive.isTV(this)) {
            // Enter/back (owner 2026-12-18): OK on the focused episode
            // always plays it; Back always leaves the picker. Neither
            // depends on click dispatch or top-bar interception.
            int kc = e.getKeyCode();
            // v1.93: long-press OK/Back must act once, not stack players.
            if (e.getRepeatCount() > 0 && (kc == android.view.KeyEvent.KEYCODE_BACK
                    || kc == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || kc == android.view.KeyEvent.KEYCODE_ENTER)) return true;
            if (kc == android.view.KeyEvent.KEYCODE_BACK) { finish(); return true; }
            if (kc == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || kc == android.view.KeyEvent.KEYCODE_ENTER) {
                View f = getCurrentFocus();
                if (f != null && epList != null && isDescendantOf(f, epList)) {
                    f.performClick(); return true;
                }
            }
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
            if (dir >= 0 && handlePickerKey(dir)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private static boolean isDescendantOf(View v, View ancestor) {
        for (View cur = v; cur != null;
             cur = cur.getParent() instanceof View
                     ? (View) cur.getParent() : null)
            if (cur == ancestor) return true;
        return false;
    }

    private boolean handlePickerKey(int dir) {
        View f = getCurrentFocus();
        if (f == null) return false;
        boolean rtl = UiAdaptive.isRtl(this);
        if (epList != null && isDescendantOf(f, epList)) {
            int idx = epList.indexOfChild(f);
            if (idx < 0) return false;
            lastEpIndex = idx;
            if (dir == BrowseFocusPolicy.LEFT
                    || dir == BrowseFocusPolicy.RIGHT)
                return true; // vertical list: never jump sideways out
            if (dir == BrowseFocusPolicy.UP && idx == 0) {
                if (seasonRow != null
                        && seasonRow.getVisibility() == View.VISIBLE
                        && seasonRow.getChildCount() > 0)
                    focusSeasonChip(selectedSeasonChipIndex());
                else if (backPill != null) backPill.requestFocus();
                return true;
            }
            int to = BrowseFocusPolicy.episodeTarget(
                    idx, epList.getChildCount(), dir);
            if (to != BrowseFocusPolicy.STAY) focusEpisode(to);
            return true;
        }
        if (seasonRow != null && isDescendantOf(f, seasonRow)) {
            int idx = seasonRow.indexOfChild(f);
            if (idx < 0) return false;
            if (dir == BrowseFocusPolicy.LEFT
                    || dir == BrowseFocusPolicy.RIGHT) {
                int to = BrowseFocusPolicy.stripTarget(
                        idx, seasonRow.getChildCount(), rtl, dir);
                if (to != BrowseFocusPolicy.STAY) focusSeasonChip(to);
                return true;
            }
            if (dir == BrowseFocusPolicy.DOWN) {
                focusEpisode(lastEpIndex);
                return true;
            }
            if (dir == BrowseFocusPolicy.UP && backPill != null) {
                backPill.requestFocus();
                return true;
            }
            return false;
        }
        if (f == trailerBtn) {
            if (dir == BrowseFocusPolicy.DOWN) {
                if (seasonRow != null
                        && seasonRow.getVisibility() == View.VISIBLE
                        && seasonRow.getChildCount() > 0)
                    focusSeasonChip(selectedSeasonChipIndex());
                else focusEpisode(lastEpIndex);
            } else if (dir == BrowseFocusPolicy.UP && backPill != null) {
                backPill.requestFocus();
            }
            return true;
        }
        if (f == backPill) {
            if (dir == BrowseFocusPolicy.DOWN) {
                if (seasonRow != null
                        && seasonRow.getVisibility() == View.VISIBLE
                        && seasonRow.getChildCount() > 0)
                    focusSeasonChip(selectedSeasonChipIndex());
                else focusEpisode(lastEpIndex);
                return true;
            }
            return dir == BrowseFocusPolicy.LEFT
                    || dir == BrowseFocusPolicy.RIGHT
                    || dir == BrowseFocusPolicy.UP;
        }
        return false;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        seriesId = getIntent().getStringExtra("seriesId");
        seriesName = getIntent().getStringExtra("name");
        coverUrl = getIntent().getStringExtra("cover");
        if (seriesId == null) { finish(); return; }
        setContentView(build());
        if (getIntent().getBooleanExtra("stremio", false)) {
            loadStremioEpisodes();
            return;
        }
        info = XtreamCatalog.seriesInfo(seriesId);
        if (info != null) {
            render(info);
        } else {
            loadSeriesInfo();
        }
    }

    private Channel seriesChannel() {
        for (Channel c : Catalog.get().all())
            if (c.kind() == Channel.KIND_SERIES && seriesName != null
                    && seriesName.equals(c.name)) return c;
        return new Channel(seriesName == null ? "" : seriesName,
                "series://" + seriesId, "", coverUrl == null ? "" : coverUrl);
    }
    private void updateSeriesFav() {
        if (favBtn == null) return;
        boolean f = StoreFavourites.isFav(seriesChannel());
        favBtn.setText((f ? "\u2605 " : "") + getString(R.string.player_fav));
        Theme.setPillActive(favBtn, f);
    }

    private void loadSeriesInfo() {
        setState(R.string.series_loading);
        XtreamCatalog.loadSeriesInfo(this, seriesId, ok -> {
            if (isFinishing()) return;
            info = XtreamCatalog.seriesInfo(seriesId);
            if (info != null) render(info);
            else if (ok) setState(R.string.browse_empty);
            else setState(R.string.series_load_error, this::loadSeriesInfo);
        });
    }

    private View build() {
        boolean tv = UiAdaptive.isTV(this);
        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        sv.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.setPadding(tv ? Theme.safePad(this) : dp(20), dp(26),
                tv ? Theme.safePad(this) : dp(20), dp(28));
        sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        // Back chevron points toward the reading start: right in
        // Arabic RTL, left in French/English LTR.
        backPill = Theme.pill(this, UiAdaptive.isRtl(this) ? "›" : "‹", false);
        topRow.addView(backPill, new LinearLayout.LayoutParams(WRAP, WRAP));
        backPill.setOnClickListener(v -> finish());
        topRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        if (!tv) { // phone-only hub (opens the phone sheet)
            accountHub = AppNav.accountHub(this);
            topRow.addView(accountHub);
        }
        col.addView(topRow, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Compact header: rounded poster beside title/meta/plot, so
        // seasons + episodes start on the first screen instead of
        // below a full-width 240dp cover band with square corners.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setClipChildren(false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hlp.topMargin = dp(14);
        col.addView(header, hlp);

        FrameLayout plate = new FrameLayout(this);
        plate.setClipChildren(true);
        plate.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v,
                    android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(16));
            }
        });
        plate.setClipToOutline(true);
        plate.setElevation(dp(10));
        ChannelArt art = new ChannelArt(this, 16, 160, 240);
        art.setFillCrop(true);
        plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
        header.addView(plate, new LinearLayout.LayoutParams(
                dp(tv ? 128 : 96), dp(tv ? 192 : 144)));
        Channel poster = new Channel(seriesName == null ? "" : seriesName,
                "", "", coverUrl == null ? "" : coverUrl);
        art.bind(poster);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp =
                new LinearLayout.LayoutParams(0, WRAP, 1f);
        tclp.setMarginStart(dp(20));
        header.addView(textCol, tclp);

        TextView title = Theme.text(this,
                seriesName == null ? "" : seriesName, tv ? 28 : 24,
                Theme.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        textCol.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

        metaText = Theme.text(this, "", 13, Theme.MUTED, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp.topMargin = dp(8);
        textCol.addView(metaText, mlp);

        plotText = Theme.text(this, "", 14, Theme.TEXT, false);
        plotText.setMaxLines(tv ? 3 : 5);
        plotText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.topMargin = dp(10);
        textCol.addView(plotText, plp);

        favBtn = Theme.brandPill(this, "", false);
        favBtn.setTextSize(13);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(WRAP, WRAP);
        flp.topMargin = dp(10);
        textCol.addView(favBtn, flp);
        updateSeriesFav();
        favBtn.setOnClickListener(v -> {
            boolean now = StoreFavourites.toggleFav(seriesChannel());
            android.widget.Toast.makeText(this, now ? R.string.fav_on : R.string.fav_off,
                    android.widget.Toast.LENGTH_SHORT).show();
            updateSeriesFav();
        });

        // Provider trailer (get_series_info): shown only when the panel sends a link.
        trailerBtn = Theme.pill(this, "\u25B6  " + getString(R.string.trailer), false);
        trailerBtn.setTextSize(13);
        trailerBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tblp.topMargin = dp(10);
        textCol.addView(trailerBtn, tblp);

        seasonScroll = new HorizontalScrollView(this);
        seasonScroll.setFocusable(false);
        seasonScroll.setDescendantFocusability(
                ViewGroup.FOCUS_AFTER_DESCENDANTS);
        seasonScroll.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(seasonScroll);
        seasonScroll.setPadding(0, dp(6), 0, dp(6));
        seasonRow = new LinearLayout(this);
        seasonRow.setOrientation(LinearLayout.HORIZONTAL);
        seasonScroll.addView(seasonRow);
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hslp.topMargin = dp(12);
        col.addView(seasonScroll, hslp);

        stateProgress = new ProgressBar(this);
        stateProgress.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(Theme.GOLD));
        stateProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams splp =
                new LinearLayout.LayoutParams(dp(36), dp(36));
        splp.gravity = Gravity.CENTER_HORIZONTAL;
        splp.topMargin = dp(18);
        col.addView(stateProgress, splp);

        stateText = Theme.text(this, "", 14, Theme.MUTED, false);
        stateText.setGravity(Gravity.CENTER);
        stateText.setVisibility(View.GONE);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        stlp.topMargin = dp(10);
        col.addView(stateText, stlp);

        retryButton = Theme.pill(this, getString(R.string.player_retry), true);
        retryButton.setMinimumHeight(dp(48));
        retryButton.setMinimumWidth(dp(160));
        retryButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams rlp =
                new LinearLayout.LayoutParams(WRAP, WRAP);
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        rlp.topMargin = dp(8);
        col.addView(retryButton, rlp);

        epList = new LinearLayout(this);
        epList.setOrientation(LinearLayout.VERTICAL);
        epList.setClipChildren(false);
        epList.setClipToPadding(false);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
        elp.topMargin = dp(4);
        col.addView(epList, elp);
        return sv;
    }

    @Override protected void onResume() {
        // Return from player: land back on the same episode.
        if (epFocusDone && epList != null && epList.getChildCount() > 0)
            focusEpisode(lastEpIndex);
        super.onResume();
        AppNav.refreshAccountHub(accountHub);
    }

    private void loadStremioEpisodes() {
        setState(R.string.series_loading);
        seasonScroll.setVisibility(View.GONE);
        seasonRow.setVisibility(View.GONE);
        new Thread(() -> {
            final List<Channel> chans = new ArrayList<>();
            String err = null;
            try {
                Source s = StoreSources.loadSource();
                if (s == null) throw new java.io.IOException("no-source");
                for (StremioClient.MetaEpisode ep
                        : StremioClient.fetchMetaEpisodes(s, seriesId)) {
                    String nm = ep.title == null || ep.title.isEmpty()
                            ? ("S" + ep.season + " E" + ep.episode) : ep.title;
                    chans.add(new Channel(nm, "stremio://series/" + ep.id,
                            seriesName == null ? "" : seriesName,
                            coverUrl == null ? "" : coverUrl,
                            "", "", "", ep.id,
                    info.sourceLabel == null ? "" : info.sourceLabel));
                }
            } catch (Exception e) {
                err = e.getClass().getSimpleName();
            }
            final String ferr = err;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (ferr != null) {
                    setState(R.string.series_load_error, this::loadStremioEpisodes);
                } else if (chans.isEmpty()) {
                    setState(R.string.browse_empty);
                } else {
                    setState(0);
                    epList.removeAllViews();
                    for (int i = 0; i < chans.size(); i++)
                        addEpisodeRow(i, chans.get(i).name,
                                String.valueOf(i + 1), chans.get(i), chans);
                    focusFirstEpisode();
                }
            });
        }).start();
    }

    /**
     * One episode row. Focus is a neutral glass lift (fill + rise +
     * shadow, bold title, gold play glyph) — never a yellow edge and
     * never a whole-row scale, which clipped at the safe padding and
     * overlapped neighbouring rows.
     */
    private void addEpisodeRow(final int idx, String title,
                               String numLabel, Channel ch,
                               final List<Channel> channels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        final android.graphics.drawable.GradientDrawable bg =
                Theme.rounded(this, DesignTokens.COLOR_0012071F, 16);
        row.setBackground(bg);
        row.setForeground(null);
        row.setFocusable(true);
        row.setClickable(true);

        FrameLayout thumb = new FrameLayout(this);
        thumb.setClipChildren(true);
        thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v,
                    android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
            }
        });
        thumb.setClipToOutline(true);
        ChannelArt tart = new ChannelArt(this, 10, 240, 135);
        tart.setFill(true);
        thumb.addView(tart, new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView num = Theme.text(this, numLabel, 12, DesignTokens.ON_LIVE, true);
        num.setGravity(Gravity.CENTER);
        num.setPadding(dp(6), dp(2), dp(6), dp(2));
        num.setBackground(null);
        num.setShadowLayer(dp(4), 0, dp(1), DesignTokens.COLOR_FF12071F);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(WRAP, WRAP,
                Gravity.BOTTOM | Gravity.START);
        nlp.setMargins(dp(5), 0, 0, dp(5));
        thumb.addView(num, nlp);
        tart.bind(ch);
        row.addView(thumb, new LinearLayout.LayoutParams(dp(112), dp(63)));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        final TextView t = Theme.text(this, title, 15, Theme.TEXT, false);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(t);
        StoreHistory.HistoryEntry h = StoreHistory.historyFor(ch.key());
        if (h != null && h.durationMs > 0 && h.positionMs > 0) {
            ProgressBar bar = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress((int) (1000 * h.positionMs / h.durationMs));
            bar.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(Theme.ACCENT));
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(MATCH, dp(4));
            blp.topMargin = dp(8);
            mid.addView(bar, blp);
        }
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mlp.setMarginStart(dp(10));
        row.addView(mid, mlp);
        final TextView play = Theme.text(this, "▶", 18, Theme.MUTED, true);
        row.addView(play);

        row.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? DesignTokens.COLOR_24FFFFFF : DesignTokens.COLOR_0012071F);
            bg.setStroke(0, DesignTokens.COLOR_0012071F);
            v.setForeground(null);
            // No bringToFront: it reorders epList children and would
            // corrupt episode indices; elevation/translationZ lift z.
            if (has) lastEpIndex = idx;
            v.setElevation(has ? dp(14) : 0f);
            v.animate().cancel();
            v.animate().translationY(has ? -dp(3) : 0f)
                    .translationZ(has ? dp(16) : 0f)
                    .setDuration(Theme.FOCUS_MS)
                    .setInterpolator(
                            new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
            t.setTypeface(has ? Theme.bold(this) : Theme.regular(this));
            t.setTextColor(has ? DesignTokens.ON_LIVE : Theme.TEXT);
            play.setTextColor(has ? Theme.GOLD : Theme.MUTED);
        });
        row.setOnClickListener(v -> {
            Catalog.get().setPlaylist(new ArrayList<>(channels));
            Intent i = new Intent(SeriesDetailActivity.this,
                    PlayerActivity.class);
            i.putExtra("pos", idx);
            startActivity(i);
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rlp.topMargin = dp(10);
        epList.addView(row, rlp);
    }

    private void render(XtreamCatalog.SeriesInfo inf) {
        setState(0);
        if (inf.name != null && !inf.name.isEmpty()) seriesName = inf.name;
        StringBuilder meta = new StringBuilder();
        if (inf.releaseDate != null && !inf.releaseDate.isEmpty())
            meta.append(inf.releaseDate);
        if (inf.rating != null && !inf.rating.isEmpty()) {
            if (meta.length() > 0) meta.append("  ·  ");
            meta.append("★ ").append(inf.rating);
        }
        if (inf.genre != null && !inf.genre.isEmpty()) {
            if (meta.length() > 0) meta.append("  ·  ");
            meta.append(inf.genre);
        }
        metaText.setText(meta.toString());
        plotText.setText(inf.plot == null ? "" : inf.plot);
        if (trailerBtn != null) {
            if (StoreSettings.providerTrailersOn()
                    && inf.trailer != null && !inf.trailer.trim().isEmpty()) {
                final String link = inf.trailer.trim();
                trailerBtn.setOnClickListener(v -> Trailers.open(SeriesDetailActivity.this, link));
                trailerBtn.setVisibility(View.VISIBLE);
            } else {
                trailerBtn.setVisibility(View.GONE);
            }
        }
        if (inf.plot != null && !inf.plot.trim().isEmpty()) {
            final String origPlot = inf.plot.trim();
            PlotTranslator.translateIfNeeded(origPlot, translated -> {
                if (translated != null && !translated.isEmpty() && !isFinishing())
                    plotText.setText(translated);
            });
        }
        // Default to the first season when there are several: building
        // every episode of every season at once froze the picker and
        // buried navigation. "All" remains one chip away.
        if (!seasonChosen && curSeason < 0 && inf.seasons.size() > 1)
            curSeason = inf.seasons.get(0);
        buildSeasons();
        buildEpisodes();
    }

    private void buildSeasons() {
        seasonRow.removeAllViews();
        addSeasonChip(getString(R.string.chip_all), -1);
        if (info != null) {
            for (int s : info.seasons) addSeasonChip("S" + s, s);
        }
    }

    private void addSeasonChip(String label, final int season) {
        TextView t = Theme.pill(this, label, season == curSeason);
        t.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(8));
        seasonRow.addView(t, lp);
        t.setOnClickListener(v -> {
            int idx = seasonRow.indexOfChild(v);
            curSeason = season;
            seasonChosen = true;
            lastEpIndex = 0;
            buildSeasons();
            buildEpisodes();
            // Rebuilding the chips destroyed the clicked one:
            // restore focus by index so Down enters the new list.
            focusSeasonChip(idx);
        });
    }

    private String episodeChannelName(XtreamCatalog.Episode ep) {
        String base = ep.title == null || ep.title.trim().isEmpty()
                ? ("S" + ep.season + " E" + ep.episodeNum)
                : ep.title.trim();
        return base + " · S" + ep.season + "E" + ep.episodeNum;
    }

    private void buildEpisodes() {
        epList.removeAllViews();
        if (info == null) return;
        final List<XtreamCatalog.Episode> filtered = new ArrayList<>();
        final List<Channel> channels = new ArrayList<>();
        String epPrefix = info.episodePrefix != null
                && !info.episodePrefix.isEmpty() ? info.episodePrefix
                : XtreamCatalog.episodePrefix(XtreamCatalog.resolveSource());
        for (XtreamCatalog.Episode ep : info.episodes) {
            if (curSeason >= 0 && ep.season != curSeason) continue;
            filtered.add(ep);
            String epUrl = epPrefix.isEmpty() ? ""
                    : epPrefix + ep.id + "." + XtreamCatalog.extOrMp4(ep.ext);
            channels.add(new Channel(episodeChannelName(ep), epUrl,
                    seriesName == null ? "" : seriesName,
                    info.cover == null ? "" : info.cover,
                    "", "", "", ep.id,
                    info.sourceLabel == null ? "" : info.sourceLabel));
        }
        for (int i = 0; i < filtered.size(); i++) {
            XtreamCatalog.Episode ep = filtered.get(i);
            String title = ep.title == null || ep.title.isEmpty()
                    ? episodeChannelName(ep) : ep.title;
            addEpisodeRow(i, title, String.valueOf(ep.episodeNum),
                    channels.get(i), channels);
        }
        setState(filtered.isEmpty() ? R.string.browse_empty : 0);
        focusFirstEpisode();
    }
}
