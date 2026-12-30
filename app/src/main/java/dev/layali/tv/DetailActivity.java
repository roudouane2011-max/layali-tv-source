package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Title detail page: big artwork, meta, guide info, Play / Favourite. */
public class DetailActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private int pos;
    private Channel channel;
    private TextView favBtn, epgText, plotText, castText, directorText, metaText, trailerBtn;
    private ChannelArt heroArt;
    private LinearLayout resumeSlot;
    private View accountHub;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        pos = getIntent().getIntExtra("pos", -1);
        List<Channel> list = Catalog.get().playlist();
        if (pos < 0 || pos >= list.size()) { finish(); return; }
        channel = list.get(pos);
        setContentView(build());
        refreshEpg();
        loadVodInfoIfNeeded();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    /** EPG belongs to live channels only; VOD must not trigger a programme lookup. */
    private boolean isLiveContent() {
        if (channel == null) return true;
        return !BrowseActivity.inMode("movies", channel) && !BrowseActivity.inMode("series", channel);
    }

    private static String formatDuration(long ms) {
        long total = Math.max(0, ms / 60000L);
        long hours = total / 60L;
        long minutes = total % 60L;
        // Locale.US, not the device locale: %d under an Arabic locale prints
        // Arabic-Indic digits, so durations were Eastern here while the player
        // bar next to them stayed Western (audit 2026-12-28, P0-3 family).
        return hours > 0 ? String.format(Locale.US, "%d:%02d", hours, minutes)
                : String.format(Locale.US, "%d min", minutes);
    }

    private static String timeFmt(long ms) {
        return PlayerFormats.timeFmt(ms);   // the app's ONE clock formatter (P0-3)
    }

    private View build() {
        ScrollView sv = new ScrollView(this);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(UiAdaptive.isTV(this) ? Theme.safePad(this) : dp(20), dp(26), UiAdaptive.isTV(this) ? Theme.safePad(this) : dp(20), dp(28));
        sv.addView(col, new ViewGroup.LayoutParams(MATCH, WRAP));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Theme.pill(this, UiAdaptive.isRtl(this) ? "\u203a" : "\u2039", false);
        topRow.addView(back, new LinearLayout.LayoutParams(WRAP, WRAP));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        topRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        if (!UiAdaptive.isTV(this)) { // phone-only hub (opens the phone sheet)
            accountHub = AppNav.accountHub(this);
            topRow.addView(accountHub);
        }
        col.addView(topRow, new LinearLayout.LayoutParams(MATCH, WRAP));

        boolean tv = UiAdaptive.isTV(this);
        // NO backdrop slab (owner decision 2026-12-15): single purple
        // background, bigger poster at the side, info beside it.
        LinearLayout headRow = new LinearLayout(this);
        boolean phonePortrait = !tv && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        headRow.setOrientation(phonePortrait ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hrlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hrlp.topMargin = dp(14);
        col.addView(headRow, hrlp);
        PosterPlate headPlate = new PosterPlate(this);
        heroArt = new ChannelArt(this, 16, 240, 360);
        heroArt.setFillCrop(true);
        heroArt.setHideInitials(true);
        headPlate.addView(heroArt, new android.widget.FrameLayout.LayoutParams(MATCH, MATCH));
        heroArt.bind(channel);
        // TMDB enrichment: overview/rating/poster only when confidently
        // matched; provider data stands otherwise. No backdrop slab.
        TmdbClient.init(this);
        TmdbClient.enrich(channel, UiAdaptive.isRtl(this), meta -> {
            if (!meta.found || isFinishing()) return;
            if (!meta.poster.isEmpty()) heroArt.bindUrl(meta.poster);
            if (!meta.overview.isEmpty() && plotText.getVisibility() != View.VISIBLE) {
                plotText.setText(meta.overview);
                plotText.setVisibility(View.VISIBLE);
            }
            if (!meta.rating.isEmpty() && metaText.getVisibility() != View.VISIBLE) {
                metaText.setText("\u2605 " + meta.rating
                        + (meta.year.isEmpty() ? "" : "  \u00B7  " + meta.year));
                metaText.setVisibility(View.VISIBLE);
            }
        });
        String qb = Theme.qualityBadge(channel.name);
        if (!qb.isEmpty()) {
            TextView badge = Theme.text(this, qb, 11, DesignTokens.ON_LIVE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(null); badge.setShadowLayer(dp(4), 0, dp(1), DesignTokens.COLOR_FF12071F);
            android.widget.FrameLayout.LayoutParams bpad = new android.widget.FrameLayout.LayoutParams(
                    WRAP, WRAP, Gravity.TOP | Gravity.END);
            bpad.setMargins(dp(8), dp(8), dp(8), dp(8));
            headPlate.addView(badge, bpad);
        }
        headRow.addView(headPlate, new LinearLayout.LayoutParams(dp(tv ? 190 : (phonePortrait ? 150 : 130)), WRAP));
        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams iclp = phonePortrait ? new LinearLayout.LayoutParams(MATCH, WRAP) : new LinearLayout.LayoutParams(0, WRAP, 1f);
        if (phonePortrait) iclp.topMargin = dp(16); else iclp.setMarginStart(dp(20));
        headRow.addView(infoCol, iclp);

        TextView title = Theme.text(this, channel.name, 22, Theme.ACCENT_SOFT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = dp(2);
        infoCol.addView(title, tlp);

        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        crlp.topMargin = dp(10);
        infoCol.addView(chipsRow, crlp);
        java.util.ArrayList<String> chipLabels = new java.util.ArrayList<>();
        if (!channel.group.isEmpty()) chipLabels.add(channel.group);
        String qb2 = Theme.qualityBadge(channel.name);
        if (!qb2.isEmpty()) chipLabels.add(qb2);
        String yr = yearOf(channel.name);
        if (!yr.isEmpty()) chipLabels.add(yr);
        String sourceLabel = CatalogSources.displayLabel(channel.sourceName);
        if (!sourceLabel.isEmpty()) chipLabels.add(sourceLabel);
        for (int ci = 0; ci < chipLabels.size(); ci++) {
            TextView chip = Theme.pill(this, chipLabels.get(ci), false);
            chip.setFocusable(false); // decorative meta: never a D-pad stop
            chip.setClickable(false);
            chip.setTextSize(12);
            LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(WRAP, WRAP);
            if (ci > 0) clp2.setMarginStart(dp(8));
            chipsRow.addView(chip, clp2);
        }
        if (chipLabels.isEmpty()) chipsRow.setVisibility(View.GONE);

        metaText = Theme.text(this, "", 13, Theme.MUTED, false);
        metaText.setVisibility(View.GONE);
        LinearLayout.LayoutParams mlp2 = new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp2.topMargin = dp(8);
        infoCol.addView(metaText, mlp2);

        plotText = Theme.text(this, "", 14, Theme.TEXT, false);
        plotText.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp2.topMargin = dp(14);
        infoCol.addView(plotText, plp2);

        castText = Theme.text(this, "", 13, Theme.MUTED, false);
        castText.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp3 = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp3.topMargin = dp(8);
        infoCol.addView(castText, clp3);

        directorText = Theme.text(this, "", 13, Theme.MUTED, false);
        directorText.setVisibility(View.GONE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        dlp.topMargin = dp(4);
        infoCol.addView(directorText, dlp);

        epgText = Theme.text(this, "", 14, Theme.MUTED, false);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
        elp.topMargin = dp(14);
        epgText.setVisibility(isLiveContent() ? View.VISIBLE : View.GONE);
        infoCol.addView(epgText, elp);

        resumeSlot = new LinearLayout(this);
        resumeSlot.setOrientation(LinearLayout.VERTICAL);
        infoCol.addView(resumeSlot, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        actlp.topMargin = dp(20);
        infoCol.addView(actions, actlp);

        TextView play = Theme.brandPill(this, "\u25B6  " + getString(R.string.detail_watch), true);
        play.setTextSize(15);
        play.setPadding(dp(22), dp(10), dp(22), dp(10));
        actions.addView(play, new LinearLayout.LayoutParams(WRAP, WRAP)); // not a giant full-width bar
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(DetailActivity.this, PlayerActivity.class);
                i.putExtra("pos", pos);
                startActivity(i);
            }
        });
        if (UiAdaptive.isTV(this)) {
            // Initial TV focus lands on Watch (not the back pill / dead meta chips).
            postDelayed(play, new Runnable() {
                @Override public void run() { play.requestFocus(); }
            }, 250);
        }

        favBtn = Theme.brandPill(this, "", false);
        favBtn.setTextSize(14);
        favBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(WRAP, WRAP);
        flp.setMarginStart(dp(12));
        actions.addView(favBtn, flp);
        updateFav();
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = StoreFavourites.toggleFav(channel);
                Toast.makeText(DetailActivity.this, now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
                updateFav();
            }
        });

        // Provider trailer (get_vod_info): shown only when the panel sends a link.
        trailerBtn = Theme.pill(this, "\u25B6  " + getString(R.string.trailer), false);
        trailerBtn.setTextSize(14);
        trailerBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        trailerBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        trlp.setMarginStart(dp(12));
        actions.addView(trailerBtn, trlp);

        // Stream alternatives of this unified content (best measured first).
        final java.util.List<Channel> alts = CatalogAlternatives.alternativesFor(channel);
        if (alts.size() > 1) {
            TextView altTitle = Theme.text(this, getString(R.string.detail_streams, alts.size()), 17, Theme.TEXT, true);
            LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            atlp.topMargin = dp(22);
            col.addView(altTitle, atlp);
            for (int i = 0; i < alts.size(); i++) {
                final Channel alt = alts.get(i);
                LinearLayout arow = new LinearLayout(this);
                arow.setOrientation(LinearLayout.HORIZONTAL);
                android.graphics.drawable.GradientDrawable abg = Theme.rounded(this, DesignTokens.COLOR_0012071F, 14); // floating row, no fill
                arow.setBackground(abg);
                arow.setPadding(dp(14), dp(10), dp(14), dp(10));
                arow.setFocusable(true);
                Theme.focusFx(arow, abg);
                String altLabel = CatalogSources.displayLabel(alt.sourceName);
                if (altLabel.isEmpty()) altLabel = alt.group;
                TextView src = Theme.text(this, (i == 0 ? "\u2605 " : "") + altLabel, 14, Theme.TEXT, false);
                arow.addView(src, new LinearLayout.LayoutParams(0, WRAP, 1f));
                TextView playIc = Theme.text(this, "\u25B6", 16, Theme.ACCENT_SOFT, true);
                arow.addView(playIc);
                arow.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        java.util.List<Channel> one = new java.util.ArrayList<>();
                        one.add(alt);
                        Catalog.get().setPlaylist(one);
                        Intent pi = new Intent(DetailActivity.this, PlayerActivity.class);
                        pi.putExtra("pos", 0);
                        startActivity(pi);
                    }
                });
                LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                arlp.topMargin = dp(8);
                col.addView(arow, arlp);
            }
        }

        // Similar titles: same-group movies first, then other movies. Tap opens its detail page.
        java.util.List<Channel> similarAll = new java.util.ArrayList<>();
        java.util.List<Channel> allMovies = new java.util.ArrayList<>();
        boolean playlistIsMovies = false;
        for (Channel c : Catalog.get().playlist()) {
            if (c.url != null && c.url.toLowerCase(java.util.Locale.ROOT).contains("/movie/")) { playlistIsMovies = true; break; }
        }
        java.util.List<Channel> pool = playlistIsMovies ? Catalog.get().playlist() : Catalog.get().all();
        for (Channel c : pool) {
            if (BrowseActivity.inMode("movies", c) && !c.url.equals(channel.url)) allMovies.add(c);
        }
        for (Channel c : allMovies) if (c.group.equals(channel.group)) similarAll.add(c);
        for (Channel c : allMovies) if (!c.group.equals(channel.group)) similarAll.add(c);
        final java.util.List<Channel> similar = similarAll.size() > 14 ? similarAll.subList(0, 14) : similarAll;
        if (!similar.isEmpty()) {
            TextView simTitle = Theme.text(this, getString(R.string.detail_similar), 17, Theme.TEXT, true);
            LinearLayout.LayoutParams stl = new LinearLayout.LayoutParams(MATCH, WRAP);
            stl.topMargin = dp(26);
            col.addView(simTitle, stl);
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            Theme.clipToBounds(hsv);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < similar.size(); i++) {
                final int idx = i;
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                android.graphics.drawable.GradientDrawable ibg = Theme.rounded(this, DesignTokens.COLOR_0012071F, 14);
                item.setBackground(ibg);
                item.setFocusable(true);
                Theme.focusFx(item, ibg);
                PosterPlate plate = new PosterPlate(this);
                ChannelArt sart = new ChannelArt(this, 12, 140, 210);
                sart.setFill(true);
                plate.addView(sart, new android.widget.FrameLayout.LayoutParams(MATCH, MATCH));
                sart.bind(similar.get(i));
                item.addView(plate, new LinearLayout.LayoutParams(dp(96), WRAP));
                TextView nm = Theme.text(this, similar.get(i).name, 11, Theme.TEXT, true);
                nm.setMaxLines(2);
                nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(96), WRAP);
                nlp.setMargins(dp(3), dp(6), dp(3), 0);
                // No title under the poster (owner 2026-12-17).
                item.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Catalog.get().setPlaylist(new java.util.ArrayList<>(similar));
                        Intent i2 = new Intent(DetailActivity.this, DetailActivity.class);
                        i2.putExtra("pos", idx);
                        startActivity(i2);
                        finish();
                    }
                });
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(WRAP, WRAP);
                ilp.setMarginStart(dp(10));
                ilp.topMargin = dp(10);
                row.addView(item, ilp);
            }
            hsv.addView(row);
            LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(MATCH, WRAP);
            hslp.topMargin = dp(10);
            col.addView(hsv, hslp);
        }
        refreshResumeCard();
        return sv;
    }

    @Override protected void onResume() {
        super.onResume();
        AppNav.refreshAccountHub(accountHub);
        if (channel != null) refreshResumeCard(); // reflect progress made in the player
    }

    /** First plausible (year) in parentheses in the panel-supplied name, "" when absent. */
    private static String yearOf(String name) {
        if (name == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d{4})\\)").matcher(name);
        while (m.find()) {
            int y = Integer.parseInt(m.group(1));
            if (y >= 1920 && y <= 2099) return m.group(1);
        }
        return "";
    }

    /** Real movie details from the panel (plot/cast/...): shown only when actually supplied. */
    private void loadVodInfoIfNeeded() {
        if (channel == null || isLiveContent()) return;
        if (channel.kind() != Channel.KIND_MOVIE) return;
        final String id = channel.epgId;
        if (id == null || id.isEmpty()) return;
        XtreamCatalog.VodInfo cached = XtreamCatalog.vodInfo(id);
        if (cached != null) {
            applyVodInfo(cached);
            return;
        }
        if (!XtreamCatalog.hasXtreamSource()) return;
        XtreamCatalog.loadVodInfo(this, id, ok -> {
            XtreamCatalog.VodInfo info = XtreamCatalog.vodInfo(id);
            if (info != null && !isFinishing()) applyVodInfo(info);
        });
    }

    private void applyVodInfo(XtreamCatalog.VodInfo info) {
        if (heroArt != null && channel != null
                && info.cover != null && !info.cover.isEmpty() && channel.logo.isEmpty()) {
            // Poster only — backdrop deleted by owner decision.
            heroArt.bind(new Channel(channel.name, channel.url, channel.group, info.cover));
        }
        if (plotText != null && info.plot != null && !info.plot.trim().isEmpty()) {
            final String origPlot = info.plot.trim();
            plotText.setText(origPlot);
            plotText.setVisibility(View.VISIBLE);
            PlotTranslator.translateIfNeeded(origPlot, translated -> {
                if (translated != null && !translated.isEmpty() && !isFinishing()) {
                    plotText.setText(translated);
                }
            });
        }
        if (castText != null && info.cast != null && !info.cast.trim().isEmpty()) {
            castText.setText(getString(R.string.detail_cast) + ": " + info.cast.trim());
            castText.setVisibility(View.VISIBLE);
        }
        if (directorText != null && info.director != null && !info.director.trim().isEmpty()) {
            directorText.setText(getString(R.string.detail_director) + ": " + info.director.trim());
            directorText.setVisibility(View.VISIBLE);
        }
        if (trailerBtn != null && !isLiveContent() && StoreSettings.providerTrailersOn()
                && info.trailer != null && !info.trailer.trim().isEmpty()) {
            final String link = info.trailer.trim();
            trailerBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { Trailers.open(DetailActivity.this, link); }
            });
            trailerBtn.setVisibility(View.VISIBLE);
        }
        if (metaText != null) {
            StringBuilder meta = new StringBuilder();
            if (info.releaseDate != null && !info.releaseDate.trim().isEmpty()) {
                meta.append(info.releaseDate.trim());
            }
            if (info.rating != null && !info.rating.trim().isEmpty()) {
                if (meta.length() > 0) meta.append("  \u00B7  ");
                meta.append("\u2605 ").append(info.rating.trim());
            }
            if (info.genre != null && !info.genre.trim().isEmpty()) {
                if (meta.length() > 0) meta.append("  \u00B7  ");
                meta.append(info.genre.trim());
            }
            if (info.duration != null && !info.duration.trim().isEmpty()) {
                String dur = info.duration.trim();
                try {
                    double secs = Double.parseDouble(dur);
                    if (secs > 0) dur = formatDuration((long) (secs * 1000));
                } catch (NumberFormatException ignored) { /* intentional: best-effort, failure keeps current state */ }
                if (meta.length() > 0) meta.append("  \u00B7  ");
                meta.append(dur);
            }
            if (meta.length() > 0) {
                metaText.setText(meta.toString());
                metaText.setVisibility(View.VISIBLE);
            }
        }
    }

    /** "Continue watching" card with progress + position/duration, VOD only. */
    private void refreshResumeCard() {
        if (resumeSlot == null || channel == null) return;
        resumeSlot.removeAllViews();
        if (isLiveContent()) return;
        StoreHistory.HistoryEntry history = StoreHistory.historyFor(channel.key());
        if (history == null || history.durationMs <= 0
                || history.positionMs <= 1000
                || history.positionMs >= history.durationMs - 15000) return;
        LinearLayout resumeBox = new LinearLayout(this);
        resumeBox.setOrientation(LinearLayout.VERTICAL);
        resumeBox.setPadding(dp(14), dp(11), dp(14), dp(11));
        android.graphics.drawable.GradientDrawable resumeBg = Theme.rounded(this, Theme.SURFACE_HI, 14);
        resumeBox.setBackground(resumeBg);
        TextView resumeLabel = Theme.text(this, getString(R.string.home_continue), 13, Theme.TEXT, true);
        resumeBox.addView(resumeLabel);
        android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgress((int) Math.max(0, Math.min(1000,
                (1000L * history.positionMs) / history.durationMs)));
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.ACCENT));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(MATCH, dp(5));
        progressLp.topMargin = dp(9);
        resumeBox.addView(progress, progressLp);
        TextView resumeTime = Theme.text(this,
                formatDuration(history.positionMs) + " / " + formatDuration(history.durationMs),
                11, Theme.MUTED, false);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        timeLp.topMargin = dp(6);
        resumeBox.addView(resumeTime, timeLp);
        LinearLayout.LayoutParams resumeLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        resumeLp.topMargin = dp(12);
        resumeSlot.addView(resumeBox, resumeLp);
    }

    private void updateFav() {
        boolean f = StoreFavourites.isFav(channel);
        favBtn.setText((f ? "★ " : "") + getString(R.string.player_fav));
        Theme.setPillActive(favBtn, f);
    }

    private void refreshEpg() {
        if (!isLiveContent()) return; // VOD: no programme lookup at all
        if (CatalogEpg.epgMode() == 0 || StoreSettings.settingInt("epgauto", 0) == 1) {
            epgText.setText(R.string.epg_none);
            return;
        }
        renderEpg();
        CatalogEpg.ensureEpgFor(this, channel, new Runnable() {
            @Override public void run() { renderEpg(); }
        });
    }

    private void renderEpg() {
        List<EpgProgramme> l = CatalogEpg.epgFor(channel);
        long now = System.currentTimeMillis();
        EpgProgramme cur = CatalogEpg.currentProgramme(l, now);
        EpgProgramme nxt = CatalogEpg.nextProgramme(l, now);
        StringBuilder sb = new StringBuilder();
        if (cur != null) {
            sb.append(getString(R.string.epg_now)).append(": ").append(cur.title)
                    .append(" · ").append(timeFmt(cur.startMs)).append("-").append(timeFmt(cur.endMs));
            if (!cur.desc.isEmpty()) sb.append("\n").append(cur.desc);
        }
        if (nxt != null) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(getString(R.string.epg_next)).append(": ").append(nxt.title)
                    .append(" · ").append(timeFmt(nxt.startMs));
        }
        epgText.setText(sb.length() == 0
                ? getString(CatalogEpg.epgKnown(channel) ? R.string.epg_none : R.string.epg_loading)
                : sb.toString());
    }
}
