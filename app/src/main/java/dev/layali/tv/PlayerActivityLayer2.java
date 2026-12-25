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
abstract class PlayerActivityLayer2 extends PlayerActivityLayer1 {
    final Runnable hideInfoTask = new Runnable() {
        @Override public void run() {
            infoBar.setVisibility(View.GONE);
            syncChromeVisibility();
        }
    };

    final Runnable hideControlsTask = new Runnable() {
        @Override public void run() { hideControls(); }
    };

    final Runnable stableResetTask = () -> {
        if (player != null && currentGenMatches()
                && player.getPlaybackState() == Player.STATE_READY
                && stableSinceMs > 0
                && SystemClock.elapsedRealtime() - stableSinceMs >= 45_000L) {
            retries = 0; streamEnds = 0; flap.reset(); recovery.reset();
            Guard.log(Level.INFO, "player", "stable playback: incident budget reset");
        }
    };


    @Override protected void onStop() {
        super.onStop();
        playGen++; // stop: invalidate every in-flight async result
        asyncToken++;
        asyncStartPending = false;
        bufferDeadlineAt = 0;
        Catalog.get().setPlaybackActive(false);
        Guard.setAlertListener(null);
        saveHistoryCurrent(true);
        releasePlayer();
    }


    void showControls() {
        infoBar.setVisibility(View.VISIBLE);
        controls.setVisibility(View.VISIBLE);
        syncChromeVisibility();
        // Initial focus: center transport (VOD) or the stable favourite pill (live) —
        // never the far-right Next pill. Skipped while focus is already inside controls.
        if (!controls.hasFocus()) {
            View target = null;
            if (!"live".equals(contentModeStr) && centerPlayImg != null
                    && centerPlayImg.getVisibility() == View.VISIBLE) {
                target = centerPlayImg;
            } else if (favBtn != null) {
                target = favBtn;
            }
            if (target != null) target.requestFocus();
        }
        cancelDelayed(hideInfoTask);
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 5000);
    }


    void hideControls() {
        controls.setVisibility(View.GONE);
        infoBar.setVisibility(View.GONE);
        syncChromeVisibility();
        cancelDelayed(hideControlsTask);
    }


    // ---- panel focus contract (TV remote, focus audit 2026-12-24):
    // one panel at a time, focus trapped inside it, BACK closes the
    // panel before the player, and closing returns focus to the
    // control that opened it. Phone touch paths are untouched
    // (every helper below is TV-gated or focus-only).
    View openPanel() {
        if (trackPanel != null && trackPanel.getVisibility() == View.VISIBLE)
            return trackPanel;
        if (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE)
            return guidePanel;
        if (channelsWrap != null && channelsWrap.getVisibility() == View.VISIBLE)
            return channelsWrap;
        if (playerSettingsPanel != null
                && playerSettingsPanel.getVisibility() == View.VISIBLE)
            return playerSettingsPanel;
        return null;
    }

    static boolean isDescendantOf(View v, View ancestor) {
        for (View cur = v; cur != null;
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null)
            if (cur == ancestor) return true;
        return false;
    }

    /** Capture the opener before a show* call. A nested switch
     *  (settings row -> tracks) keeps the original opener, so BACK
     *  lands on the control the viewer actually started from.
     *  Key-opened panels (GUIDE/CAPTIONS) fall back to their own
     *  control when no control holds focus. */
    void rememberPanelOpener(View fallback) {
        if (!UiAdaptive.isTV(this)) return;
        View f = getCurrentFocus();
        View panel = openPanel();
        if (f != null && panel != null && isDescendantOf(f, panel))
            return; // nested switch: keep the original opener
        panelOpener = (f != null && controls != null
                && isDescendantOf(f, controls)) ? f : fallback;
    }

    void restorePanelOpener() {
        if (!UiAdaptive.isTV(this)) return;
        View target = panelOpener;
        panelOpener = null;
        if (target == null) return;
        // Controls auto-hide behind a long-open panel: bring them
        // back so the restored focus is visible, never on a GONE view.
        if (!target.isShown()) showControls();
        target.requestFocus();
    }

    /** Close the one open panel; focus returns to its opener. */
    boolean closeOpenPanel() {
        View panel = openPanel();
        if (panel == null) return false;
        if (panel == trackPanel) hideTracks();
        else if (panel == guidePanel) hideGuide();
        else if (panel == channelsWrap) hideChannels();
        else hidePlayerSettings();
        restorePanelOpener();
        return true;
    }

    private static View firstFocusableIn(View v, int[] budget) {
        if (v == null || budget[0]++ > 300) return null;
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v.isFocusable() && v.isShown()
                && !(v instanceof android.widget.ScrollView)
                && !(v instanceof androidx.recyclerview.widget.RecyclerView))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusableIn(g.getChildAt(i), budget);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** Arrow trap while a panel is open: a move is allowed only when
     *  the platform's own focus search lands inside the panel; an
     *  edge/outside result stays put instead of escaping to the
     *  controls/seek bar behind. Focus found outside is pulled back
     *  in. Returns true when the press is consumed here. */
    boolean panelTrapKey(KeyEvent e) {
        View panel = openPanel();
        if (panel == null) return false;
        int dir;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: dir = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dir = View.FOCUS_RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
            default: return false;
        }
        View f = getCurrentFocus();
        if (f == null || !isDescendantOf(f, panel)) {
            View target = firstFocusableIn(panel, new int[]{0});
            if (target != null) target.requestFocus();
            return true;
        }
        View root = panel.getRootView();
        if (!(root instanceof ViewGroup)) return true;
        View next = android.view.FocusFinder.getInstance()
                .findNextFocus((ViewGroup) root, f, dir);
        return next == null || !isDescendantOf(next, panel);
    }


    void flashInfo() {
        infoBar.setVisibility(View.VISIBLE);
        syncChromeVisibility();
        cancelDelayed(hideInfoTask);
        postDelayed(hideInfoTask, 3500);
    }


    @Override public void onPictureInPictureModeChanged(boolean isInPip,
            android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPip, newConfig);
        if (isInPip) {
            hideControls();
        } else if (player != null && !player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED) {
            player.setPlayWhenReady(true);
            updateCenterPlay();
        }
    }


    /** Record playback success once: after the first rendered video
     *  frame, or on READY for audio-only items (no frame exists). */
    void maybeRecordSuccess() {
        if (successRecorded || player == null) return;
        if (!currentGenMatches()) return; // never credit a stale item
        boolean ready = player.getPlaybackState() == Player.STATE_READY;
        if (!firstFrameSeen && !(ready && tracksKnown && !hasVideoTrack)) {
            return;
        }
        successRecorded = true;
        bufferDeadlineAt = 0;
        long ttff = SystemClock.elapsedRealtime() - playbackStartedAt;
        StoreHealth.recordHealth(currentPlayKey(), true, false, false, ttff);
        recordSourceHealth(true, false, false, ttff);
    }


    void releasePlayer() {
        playGen++; // stop/rebuild: stale async results are discarded
        asyncToken++;
        asyncStartPending = false;
        bufferDeadlineAt = 0;
        h.removeCallbacksAndMessages(null);
        releaseVolNorm();
        if (player != null) {
            pv.setPlayer(null);
            player.release();
            player = null;
            pg = null;
        }
    }


    void applyModeUi() {
        boolean live = "live".equals(contentModeStr);
        boolean series = "series".equals(contentModeStr);
        if (prevPill != null) {
            prevPill.setVisibility(live || series ? View.VISIBLE : View.GONE);
            prevPill.setContentDescription(getString(series ? R.string.player_prev_ep : R.string.player_prev));
        }
        if (nextBtn != null) {
            nextBtn.setVisibility(live || series ? View.VISIBLE : View.GONE);
            nextBtn.setContentDescription(getString(series ? R.string.player_next_ep : R.string.player_next));
        }
        if (guidePill != null) guidePill.setVisibility(live ? View.VISIBLE : View.GONE);
        if (channelsPill != null) channelsPill.setVisibility(live ? View.VISIBLE : View.GONE);
        syncChromeVisibility();
        if (!live && epgView != null) epgView.setVisibility(View.GONE);
    }


    void saveHistoryCurrent() {
        saveHistoryCurrent(false);
    }


    void saveHistoryCurrent(boolean syncHistoryNow) {
        if (player == null || list == null || pos < 0 || pos >= list.size()) return;
        try {
            Channel c = list.get(pos);
            StoreHistory.HistoryEntry e = new StoreHistory.HistoryEntry();
            e.key = c.key();
            e.name = c.name;
            e.group = c.group;
            e.logo = c.logo;
            e.url = c.url;
            long dur = player.getDuration();
            e.durationMs = dur > 0 && dur != C.TIME_UNSET ? dur : 0;
            e.positionMs = seekable() ? player.getCurrentPosition() : 0;
            // Stopped/error/ended/not-yet-seekable writes carry no
            // progress; Store also guards, but do not emit a
            // poisoned entry that sync could spread (2026-12-21).
            if (!"live".equals(contentModeStr)
                    && !PerfPolicy.hasProgress(e.positionMs, e.durationMs)) {
                StoreHistory.HistoryEntry stored = StoreHistory.historyFor(e.key);
                if (stored != null && PerfPolicy.hasProgress(
                        stored.positionMs, stored.durationMs)) return;
            }
            e.at = System.currentTimeMillis();
            StoreHistory.saveHistory(e, syncHistoryNow);
        } catch (Throwable ignored) {
            // history must never break playback
        }
    }


    /** Begin an async resolve/probe under the overall deadline.
     *  Returns the token the completion must still hold. */
    int beginAsyncStart(boolean probe, String marker) {
        asyncStartPending = true;
        asyncIsProbe = probe;
        asyncMarker = marker;
        armBufferDeadline();
        return ++asyncToken;
    }


    void startWithUrl(String url) {
        if (player == null) return;
        Channel ch = list.get(pos);
        // Auto-best/manual/failover copy: ITS headers travel with its
        // URL (the opened copy's UA/Referer/Cookie on another
        // source's stream was a silent 403 cause).
        if (forcedChannel != null && url != null
                && url.equals(forcedChannel.url)) ch = forcedChannel;
        // Per-channel headers (#EXTVLCOPT in the playlist) win over the player defaults.
        // Always (re)set the factory so headers never leak into the next channel.
        Map<String, String> headers = new HashMap<>();
        if (!ch.referrer.isEmpty()) headers.put("Referer", ch.referrer);
        if (!ch.cookie.isEmpty()) headers.put("Cookie", ch.cookie);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(ch.ua.isEmpty() ? currentUa : ch.ua)
                .setDefaultRequestProperties(headers)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000)
                .setReadTimeoutMs(10000);
        // Generation tag: every player callback checks the current
        // item's mediaId against playGen, so late events from the
        // previous channel/copy are recognised as stale.
        MediaItem.Builder mb = new MediaItem.Builder().setUri(url)
                .setMediaId(String.valueOf(playGen));
        String kind = PlayerFormats.kindOf(url);
        lastStreamKind = kind;
        if (mimeHintOverride != null) mb.setMimeType(mimeHintOverride);
        else if ("hls".equals(kind)) mb.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8);
        else if ("live-ts".equals(kind)) mb.setMimeType("video/mp2t");
        if (pendingSubs != null && !pendingSubs.isEmpty()) {
            java.util.List<MediaItem.SubtitleConfiguration> subCfgs = new java.util.ArrayList<>();
            for (SubtitleFetcher.Sub sb : pendingSubs) {
                // v1.93: media factory carries channel Cookie/Referer;
                // never let it fetch a subtitle from another host.
                Uri su = Uri.parse(sb.url);
                String scheme = su.getScheme();
                boolean local = "file".equals(scheme) || "content".equals(scheme);
                if (!local) {
                    Uri mu = Uri.parse(url);
                    if (su.getHost() == null || !su.getHost().equalsIgnoreCase(mu.getHost())) continue;
                }
                subCfgs.add(new MediaItem.SubtitleConfiguration.Builder(su)
                        .setLanguage(sb.lang)
                        .setLabel(sb.lang)
                        .setMimeType(SubtitleFetcher.mimeFor(sb.url))
                        .build());
            }
            mb.setSubtitleConfigurations(subCfgs);
            pendingSubs = null;
        }
        MediaItem mi = mb.build();
        androidx.media3.exoplayer.source.MediaSource source =
                new DefaultMediaSourceFactory(http).createMediaSource(mi);
        firstFrameSeen = false;
        tracksKnown = false;
        hasVideoTrack = false;
        // Overall deadline: if resolve/probe already armed it for
        // this generation, buffering continues under the SAME
        // budget; only a direct start arms it here.
        armBufferDeadline();
        if (resumePosMs > 0) {
            player.setMediaSource(source, resumePosMs);
            resumePosMs = -1;
        } else {
            player.setMediaSource(source);
        }
        player.prepare();
        player.play();
    }


    void showTracks(final int type) {
        if (player == null || trackSelector == null || trackList == null) return;
        rememberPanelOpener(type == C.TRACK_TYPE_TEXT ? subsPill : settingsPill);
        hideGuide();
        hidePlayerSettings();
        hideChannels();
        currentTrackType = type;
        trackList.removeAllViews();
        boolean textDisabled = type == C.TRACK_TYPE_TEXT
                && trackSelector.getParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        TextView first = null;
        if (type == C.TRACK_TYPE_AUDIO || type == C.TRACK_TYPE_VIDEO) {
            first = addTrackRow(getString(R.string.tracks_auto), !hasOverrideOfType(type), new View.OnClickListener() {
                @Override public void onClick(View v) { applyTrackChoice(type, null, -1); }
            });
        } else {
            first = addTrackRow(getString(R.string.tracks_off), textDisabled, new View.OnClickListener() {
                @Override public void onClick(View v) { applyTrackChoice(type, null, -2); }
            });
        }
        int count = 0;
        for (final Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                final int idx = i;
                final Format f = g.getTrackFormat(i);
                TextView row = addTrackRow(PlayerFormats.trackLabel(f, type), g.isTrackSelected(i), new View.OnClickListener() {
                    @Override public void onClick(View v) { applyTrackChoice(type, g, idx); }
                });
                if (first == null) first = row;
                count++;
            }
        }
        if (count == 0) {
            TextView none = Theme.text(this, getString(R.string.tracks_none), 14, Theme.MUTED, false);
            none.setPadding(dp(12), dp(10), dp(12), dp(10));
            trackList.addView(none);
        }
        trackPanel.setVisibility(View.VISIBLE);
        // Keep the controls visible behind the panel; hide them on selection instead.
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 15000);
        if (first != null) first.requestFocus();
    }


    /** index: -1 = auto (clear override), -2 = off (text only), >=0 = specific track. */
    void applyTrackChoice(int type, Tracks.Group group, int index) {
        if (trackSelector == null) return;
        DefaultTrackSelector.Parameters.Builder b = trackSelector.buildUponParameters();
        String descriptor = "";
        if (index == -1) {
            b.clearOverridesOfType(type);
            if (type == C.TRACK_TYPE_AUDIO) {
                audioTrackDisabled = false;
                b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false);
            }
            if (type == C.TRACK_TYPE_TEXT) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else if (index == -2) {
            b.clearOverridesOfType(type);
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
            descriptor = "off"; // persisted below so manual Off survives auto-select
        } else if (group != null) {
            if (type == C.TRACK_TYPE_TEXT) {
                textTrackDisabled = false;
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
            }
            if (type == C.TRACK_TYPE_AUDIO) {
                audioTrackDisabled = false;
                b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false);
            }
            b.setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), index));
            descriptor = PlayerFormats.trackDescriptor(group.getTrackFormat(index), type);
        }
        trackSelector.setParameters(b.build());
        if (list != null && pos >= 0 && pos < list.size() && !descriptor.isEmpty()) {
            StoreTracks.saveTrackChoice(list.get(pos).key(), type, descriptor);
        }
        if (type == C.TRACK_TYPE_AUDIO) audioChoiceDone = true;
        else if (type == C.TRACK_TYPE_TEXT) textChoiceDone = true;
        else if (type == C.TRACK_TYPE_VIDEO) videoChoiceDone = true;
        Guard.log(Level.INFO, "player", "track choice type=" + type + " index=" + index + " desc=" + descriptor);
        closeOpenPanel();
    }


    /** Re-apply the saved per-channel choice once, as soon as matching tracks appear. */
    void applySavedChoices(Tracks tracks) {
        if (player == null || trackSelector == null || list == null || pos < 0 || pos >= list.size()) return;
        Channel ch = list.get(pos);
        if (audioTrackDisabled) audioChoiceDone = true;
        if (textTrackDisabled) textChoiceDone = true;
        if (!audioChoiceDone) {
            String wanted = StoreTracks.trackChoice(ch.key(), C.TRACK_TYPE_AUDIO);
            if (wanted.isEmpty()) {
                if (tracks.containsType(C.TRACK_TYPE_AUDIO)) audioChoiceDone = true;
            } else if (applyDescriptor(tracks, C.TRACK_TYPE_AUDIO, wanted)) {
                audioChoiceDone = true;
                Guard.log(Level.INFO, "player", getString(R.string.tracks_audio_restored) + ": " + wanted);
            }
        }
        if (!textChoiceDone) {
            if (StoreSettings.settingInt("sublang", 0) == 3) {
                textChoiceDone = true; // global Off wins over any saved choice
            } else {
                String wanted = StoreTracks.trackChoice(ch.key(), C.TRACK_TYPE_TEXT);
                if ("off".equals(wanted)) {
                    DefaultTrackSelector.Parameters.Builder b = trackSelector.buildUponParameters();
                    b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                    trackSelector.setParameters(b.build());
                    textChoiceDone = true;
                } else if (wanted.isEmpty()) {
                    // No saved choice: selector auto-picks by preferred subtitle languages.
                    if (tracks.containsType(C.TRACK_TYPE_TEXT)) textChoiceDone = true;
                } else if (applyDescriptor(tracks, C.TRACK_TYPE_TEXT, wanted)) {
                    textChoiceDone = true;
                }
            }
        }
        if (!videoChoiceDone) {
            String wanted = StoreTracks.trackChoice(ch.key(), C.TRACK_TYPE_VIDEO);
            if (wanted.isEmpty()) {
                if (tracks.containsType(C.TRACK_TYPE_VIDEO)) videoChoiceDone = true;
            } else if (applyDescriptor(tracks, C.TRACK_TYPE_VIDEO, wanted)) {
                videoChoiceDone = true;
                Guard.log(Level.INFO, "player", "saved quality restored: " + wanted);
            }
        }
    }


    /** Zap must not pay a synchronous history commit (JSON parse +
     *  commit() on disk, v1.110): capture the leaving channel's
     *  entry here, write it off the main thread. Leaving the
     *  player (onPause) still saves synchronously. */
    void saveHistoryAsync() {
        if (player == null || list == null || pos < 0 || pos >= list.size()) return;
        try {
            Channel c = list.get(pos);
            StoreHistory.HistoryEntry e = new StoreHistory.HistoryEntry();
            e.key = c.key(); e.name = c.name; e.group = c.group;
            e.logo = c.logo; e.url = c.url;
            long dur = player.getDuration();
            e.durationMs = dur > 0 && dur != C.TIME_UNSET ? dur : 0;
            e.positionMs = seekable() ? player.getCurrentPosition() : 0;
            if (!"live".equals(contentModeStr)
                    && !PerfPolicy.hasProgress(e.positionMs, e.durationMs)) {
                StoreHistory.HistoryEntry stored = StoreHistory.historyFor(e.key);
                if (stored != null && PerfPolicy.hasProgress(
                        stored.positionMs, stored.durationMs)) return;
            }
            e.at = System.currentTimeMillis();
            new Thread(() -> StoreHistory.saveHistory(e, true)).start();
        } catch (Throwable ignored) { /* history never breaks zap */ }
    }



    void updateProgress() {
        // Movies/series show time on the seek bar; avoid duplicating it in the info line.
        if (seekable() && "live".equals(contentModeStr)) sub.setText(subBase + "   \u00B7   " + PlayerFormats.fmt(player.getCurrentPosition()) + " / " + PlayerFormats.fmt(player.getDuration()));
    }



    /** Default sleep timer engine: arm once per player session from
     *  the Settings value; the in-player row can still change it. */
    void armDefaultSleep() {
        if (sleepDefaultArmed) return;
        sleepDefaultArmed = true;
        int min = SettingsPolicy.sleepDefaultMin(StoreSettings.settingInt("sleepdef", 0));
        if (min <= 0) return;
        sleepMin = min;
        sleepDeadlineMs = SleepPolicy.deadlineMs(min, System.currentTimeMillis());
        postDelayed(sleepTask, min * 60_000L);
        Guard.log(Level.INFO, "player", "default sleep timer armed " + min + "min");
    }


    /** Volume normalisation engine: DynamicsProcessing compressor +
     *  limiter on the player audio session (API 28+), LoudnessEnhancer
     *  fallback below that. Any failure leaves plain audio, logged. */
    void applyVolNorm() {
        releaseVolNorm();
        if (player == null
                || !SettingsPolicy.volNormOn(StoreSettings.settingInt("volnorm", 1))) return;
        int session = player.getAudioSessionId();
        if (session == 0) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.media.audiofx.DynamicsProcessing.Config.Builder b =
                    new android.media.audiofx.DynamicsProcessing.Config.Builder(
                        android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2, false, 0, true, 1, false, 0, true);
                android.media.audiofx.DynamicsProcessing.Mbc mbc =
                    new android.media.audiofx.DynamicsProcessing.Mbc(
                        true, true, 1);
                mbc.setBand(0,
                    new android.media.audiofx.DynamicsProcessing.MbcBand(
                        true, 20000f, 10f, 100f, 4f, -24f, 6f,
                        -80f, 1f, 6f, 0f));
                b.setMbcAllChannelsTo(mbc);
                b.setLimiterAllChannelsTo(
                    new android.media.audiofx.DynamicsProcessing.Limiter(
                        true, true, 0, 5f, 60f, 20f, -1f, 0f));
                dynamics = new android.media.audiofx.DynamicsProcessing(
                        0, session, b.build());
                dynamics.setEnabled(true);
                Guard.log(Level.INFO, "player", "volnorm dynamics on");
                return;
            }
            throw new IllegalStateException("pre-28");
        } catch (Throwable t) {
            try {
                loudness = new android.media.audiofx.LoudnessEnhancer(session);
                loudness.setTargetGain(250);
                loudness.setEnabled(true);
                Guard.log(Level.INFO, "player", "volnorm loudness fallback on");
            } catch (Throwable t2) {
                Guard.log(Level.WARN, "player",
                        "volnorm unavailable: " + t2.getClass().getSimpleName());
            }
        }
    }
}
