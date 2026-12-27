package dev.layali.tv;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dev.layali.tv.guard.BufferProfile;
import dev.layali.tv.guard.Diagnosis;
import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;
import dev.layali.tv.guard.PlayerGuard;
import dev.layali.tv.guard.Watchdog;

/**
 * Full-screen player. Live: Up/Down or CH+/CH- zaps. Movies: Left/Right seek 10 s.
 * OK opens the controls. INFO / MENU / long-press toggles the diagnostics HUD.
 */
/** Split layer of PlayerActivity (generated from original methods). */
abstract class PlayerActivityLayer4 extends PlayerActivityLayer3 {
    final Runnable commitZapTask = new Runnable() {
        @Override public void run() { commitZap(); }
    };


    @Override protected void onStart() {
        super.onStart();
        if (list == null || list.isEmpty()) return;
        Catalog.get().setPlaybackActive(true);
        Guard.setAlertListener(new Guard.AlertListener() {
            @Override public void onAlert(Level l, String text) { alerts.show(l, text); }
        });
        createPlayer();
        armDefaultSleep();
        // releasePlayer() in onStop removed every callback, including
        // sleepTask, and armDefaultSleep() is once-per-session: a
        // manually set timer would silently never fire after a
        // home/return cycle. Re-arm from the stored deadline.
        rearmSleep();
        startPlayback();
        getWindow().getDecorView().post(new Runnable() {
            @Override public void run() { Guard.auditViewTree(getWindow().getDecorView(), "player"); }
        });
    }


    void navigate(int delta) {
        if ("series".equals(contentModeStr)) zapEpisode(delta);
        else zap(delta);
    }


    void zapEpisode(int delta) {
        saveHistoryAsync();
        int target = findEpisode(pos, delta);
        if (target < 0 || target == pos) return;
        pos = target;
        resumePosMs = -1;
        cancelDelayed(retryTask);
        startPlayback();
    }


    void zap(int delta) {
        saveHistoryAsync();
        hideChannels();
        int n = list.size();
        int from = pos;
        pos = ((pos + delta) % n + n) % n;
        ChannelPanelPolicy.pushPrev(prevChannels, from, pos, ChannelPanelPolicy.PREV_MAX);
        resumePosMs = -1;
        cancelDelayed(retryTask);
        startPlayback();
    }


    // ------------------------------------------------------------------ live channel tools


    void typeZapDigit(int digit) {
        zapBuffer = ZapPolicy.append(zapBuffer, digit);
        zapLastAt = SystemClock.elapsedRealtime();
        if (zapView != null) {
            zapView.setText(getString(R.string.zap_number, zapBuffer));
            zapView.setVisibility(View.VISIBLE);
        }
        cancelDelayed(commitZapTask);
        if (ZapPolicy.shouldCommit(zapBuffer, zapLastAt, zapLastAt)) commitZap();
        else postDelayed(commitZapTask, ZapPolicy.COMMIT_DELAY_MS);
    }


    /** Jump to the typed channel number; an unknown number says so and changes nothing. */
    void commitZap() {
        cancelDelayed(commitZapTask);
        String typed = zapBuffer;
        zapBuffer = "";
        if (zapView != null) zapView.setVisibility(View.GONE);
        if (typed.isEmpty() || !"live".equals(contentModeStr) || list == null) return;
        int idx = ZapPolicy.indexFor(typed, list.size());
        if (idx < 0) {
            Toast.makeText(this, getString(R.string.zap_missing, typed), Toast.LENGTH_SHORT).show();
            return;
        }
        hideTracks();
        hideGuide();
        hidePlayerSettings();
        hideChannels();
        if (idx != pos) {
            saveHistoryAsync();
            ChannelPanelPolicy.pushPrev(prevChannels, pos, idx, ChannelPanelPolicy.PREV_MAX);
            pos = idx;
            resumePosMs = -1;
            cancelDelayed(retryTask);
            startPlayback();
        }
        flashInfo();
    }


    /** Rebuild the visible slice + filter chips (called on open and on every chip tap). */
    void refreshChannels() {
        if (list == null || channelsHeader == null) return;
        // Chip rebuild destroys the focused chip (remote OK on a
        // filter): remember where focus was so it can be restored
        // to the same chip instead of vanishing (audit 2026-12-24).
        View focusedBefore = getCurrentFocus();
        boolean wrapHadFocus = focusedBefore != null
                && channelsWrap != null
                && isDescendantOf(focusedBefore, channelsWrap);
        final String chipLabel = wrapHadFocus
                && isDescendantOf(focusedBefore, channelsHeader)
                && focusedBefore instanceof TextView
                ? ((TextView) focusedBefore).getText().toString() : null;
        channelShown.clear();
        channelShown.addAll(ChannelPanelPolicy.filter(list, StoreFavourites.favoriteKeys(),
                channelsTab, channelsCategory));
        channelsHeader.removeAllViews();
        if (!prevChannels.isEmpty()) {
            int pp = prevChannels.get(0);
            if (pp >= 0 && pp < list.size()) {
                TextView prevPillRow = channelChip(getString(R.string.channels_prev,
                        list.get(pp).name), false);
                prevPillRow.setOnClickListener(v -> goPreviousChannel());
                channelsHeader.addView(prevPillRow, margin(dp(4)));
            }
        }
        TextView allChip = channelChip(getString(R.string.channels_all),
                channelsTab == ChannelPanelPolicy.TAB_ALL && channelsCategory.isEmpty());
        allChip.setOnClickListener(v -> { channelsTab = ChannelPanelPolicy.TAB_ALL; channelsCategory = ""; refreshChannels(); });
        channelsHeader.addView(allChip, margin(dp(4)));
        TextView favChip = channelChip(getString(R.string.channels_favs),
                channelsTab == ChannelPanelPolicy.TAB_FAV);
        favChip.setOnClickListener(v -> { channelsTab = ChannelPanelPolicy.TAB_FAV; refreshChannels(); });
        channelsHeader.addView(favChip, margin(dp(4)));
        for (final String cat : ChannelPanelPolicy.categories(list, 24)) {
            boolean active = channelsTab == ChannelPanelPolicy.TAB_ALL
                    && cat.equals(channelsCategory);
            TextView chip = channelChip(cat, active);
            chip.setOnClickListener(v -> {
                channelsTab = ChannelPanelPolicy.TAB_ALL;
                channelsCategory = cat.equals(channelsCategory) ? "" : cat;
                refreshChannels();
            });
            channelsHeader.addView(chip, margin(dp(4)));
        }
        if (channelsAdapter != null) channelsAdapter.notifyDataSetChanged();
        if (wrapHadFocus && UiAdaptive.isTV(this)
                && channelsWrap != null
                && channelsWrap.getVisibility() == View.VISIBLE) {
            channelsWrap.post(new Runnable() {
                @Override public void run() {
                    if (channelsWrap == null
                            || channelsWrap.getVisibility() != View.VISIBLE)
                        return;
                    View now = getCurrentFocus();
                    if (now != null && isDescendantOf(now, channelsWrap))
                        return; // focus survived inside the panel
                    if (chipLabel != null && channelsHeader != null) {
                        for (int i = 0; i < channelsHeader.getChildCount(); i++) {
                            View chip = channelsHeader.getChildAt(i);
                            if (chip instanceof TextView
                                    && chipLabel.equals(
                                            ((TextView) chip).getText().toString())
                                    && chip.requestFocus())
                                return;
                        }
                    }
                    // Row focus lost in the rebind: current channel.
                    if (channelsPanel != null) {
                        int at = Math.max(0, channelShown.indexOf(pos));
                        RecyclerView.ViewHolder vh = channelsPanel
                                .findViewHolderForAdapterPosition(at);
                        if (vh != null) vh.itemView.requestFocus();
                    }
                }
            });
        }
    }


    /** Jump to the last watched live channel (bounded ring, current skipped). */
    void goPreviousChannel() {
        if (list == null || list.isEmpty()) return;
        int p = ChannelPanelPolicy.popPrev(prevChannels, pos);
        if (p < 0 || p >= list.size()) {
            Toast.makeText(this, R.string.channels_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        saveHistoryAsync();
        closeOpenPanel();
        pos = p;
        resumePosMs = -1;
        cancelDelayed(retryTask);
        startPlayback();
        flashInfo();
    }


    void pickChannel(int idx) {
        closeOpenPanel();
        if (list == null || idx < 0 || idx >= list.size()) return;
        if (idx != pos) {
            saveHistoryAsync();
            ChannelPanelPolicy.pushPrev(prevChannels, pos, idx, ChannelPanelPolicy.PREV_MAX);
            pos = idx;
            resumePosMs = -1;
            cancelDelayed(retryTask);
            startPlayback();
        }
        flashInfo();
    }


    void showGuide() {
        if (!"live".equals(contentModeStr)) return;
        if (list == null || pos < 0 || pos >= list.size() || guideList == null) return;
        rememberPanelOpener(guidePill);
        hideTracks();
        hidePlayerSettings();
        hideChannels();
        guideList.removeAllViews();
        final Channel c = list.get(pos);
        java.util.List<EpgProgramme> l = CatalogEpg.epgFor(c);
        long now = System.currentTimeMillis();
        if (l.isEmpty()) {
            boolean bulkPending = CatalogEpg.epgMode() == 1 && !CatalogEpg.isEpgBulkLoaded();
            boolean known = (CatalogEpg.epgKnown(c) || CatalogEpg.epgMode() == 0) && !bulkPending;
            TextView none = Theme.text(this, getString(known ? R.string.epg_none : R.string.epg_loading), 14, Theme.MUTED, false);
            none.setPadding(dp(12), dp(10), dp(12), dp(10));
            guideList.addView(none);
            guidePanel.setVisibility(View.VISIBLE);
            if (!known) {
                final int gen = playGen;
                final int guidePos = pos;
                Runnable redisplay = new Runnable() {
                    @Override public void run() {
                        if (gen != playGen || guidePos != pos) return; // stale
                        if (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE) showGuide();
                    }
                };
                if (bulkPending) CatalogEpg.ensureBulkEpg(redisplay);
                else CatalogEpg.ensureEpgFor(this, c, redisplay);
            }
            return;
        }
        TextView first = null;
        TextView currentRow = null;
        // Window: last 12 past programmes (catch-up) + current + future.
        java.util.List<EpgProgramme> window = new java.util.ArrayList<>();
        java.util.List<EpgProgramme> past = new java.util.ArrayList<>();
        for (EpgProgramme p : l) {
            if (p.endMs <= now) {
                if (now - p.startMs <= Catchup.MAX_AGE_MS) past.add(p);
            } else {
                window.add(p);
            }
        }
        int pastFrom = Math.max(0, past.size() - 12);
        java.util.List<EpgProgramme> rows = new java.util.ArrayList<>(
                past.subList(pastFrom, past.size()));
        rows.addAll(window);
        final Source srcForCatchup = CatalogHealth.sourceByLabel(c.sourceName);
        int shown = 0;
        for (final EpgProgramme p : rows) {
            if (++shown > 52) break;
            boolean isPast = p.endMs <= now;
            boolean canCatchup = isPast
                    && Catchup.available(srcForCatchup, c, p, now);
            boolean futureRemind = !isPast && p.startMs > now
                    && ProgrammeReminderPolicy.canSet(p.startMs, now);
            boolean remSet = futureRemind && ProgrammeReminder.isSet(c, p);
            String label = PlayerFormats.timeFmt(p.startMs) + "-" + PlayerFormats.timeFmt(p.endMs)
                    + "  " + p.title
                    + (canCatchup ? "  " + getString(R.string.catchup_play) : "")
                    + (futureRemind ? "  \u00B7  " + getString(remSet
                            ? R.string.prog_remind_set : R.string.prog_remind) : "");
            if (!p.desc.isEmpty()) label += "\n" + p.desc;
            TextView row = Theme.pill(this, label, p.covers(now));
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setSingleLine(false);
            if (p.covers(now)) {
                if (currentRow == null) currentRow = row;
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long now2 = System.currentTimeMillis();
                    if (p.endMs <= now2) {
                        playCatchup(srcForCatchup, c, p);
                    } else if (p.startMs > now2) {
                        if (!ProgrammeReminderPolicy.canSet(p.startMs, now2)) {
                            Toast.makeText(((PlayerActivity) PlayerActivityLayer4.this),
                                    R.string.prog_remind_past, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        boolean on = ProgrammeReminder.toggle(((PlayerActivity) PlayerActivityLayer4.this), c, p);
                        Toast.makeText(((PlayerActivity) PlayerActivityLayer4.this),
                                on ? R.string.prog_remind_on : R.string.prog_remind_off,
                                Toast.LENGTH_SHORT).show();
                        showGuide(); // redraw with the new reminder label
                    } else {
                        closeOpenPanel();
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = dp(8);
            guideList.addView(row, lp);
            if (first == null) first = row;
        }
        guidePanel.setVisibility(View.VISIBLE);
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 15000);
        final TextView focusRow = currentRow != null ? currentRow : first;
        if (focusRow != null) {
            focusRow.post(new Runnable() {
                @Override public void run() {
                    focusRow.requestFocus();
                    if (guidePanel instanceof android.widget.ScrollView) {
                        ((android.widget.ScrollView) guidePanel).scrollTo(0, Math.max(0, focusRow.getTop() - dp(16)));
                    }
                }
            });
        }
    }


    /** Catch-up from EPG: Xtream timeshift when the provider supports it. */
    void playCatchup(Source src, Channel c, EpgProgramme p) {
        String url = Catchup.urlFor(src, c, p,
                System.currentTimeMillis(), java.util.TimeZone.getDefault());
        if (url.isEmpty()) {
            android.widget.Toast.makeText(this,
                    R.string.catchup_unavailable,
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        hideGuide();
        playGen++;
        asyncToken++;
        asyncStartPending = false;
        bufferDeadlineAt = 0;
        stableSinceMs = 0;
        cancelDelayed(stableResetTask);
        stopOldSource();
        forcedUrl = url;
        forcedChannel = null;
        retries = 0;
        streamEnds = 0;
        flap.reset();
        triedUrls.clear();
        successRecorded = false;
        firstFrameSeen = false;
        tracksKnown = false;
        hasVideoTrack = false;
        audioTrackDisabled = false;
        textTrackDisabled = false;
        pendingSubs = null;
        // Catch-up is a different programme on the same channel:
        // external subtitles fetched for another title must not
        // ride it, and the text selector starts clean.
        attachedSubs = null;
        subTitleKey = c.key() + "#catchup";
        subFetchState = SubtitleFetcher.SUB_IDLE;
        subFetchAttempted = false;
        resetTextSelectorForTitle();
        playbackStartedAt = SystemClock.elapsedRealtime();
        errorBox.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        status.setText(getString(R.string.catchup_started, p.title));
        status.setVisibility(View.VISIBLE);
        Guard.log(Level.INFO, "player", "catchup start (archive)");
        restartCurrent();
    }
}
