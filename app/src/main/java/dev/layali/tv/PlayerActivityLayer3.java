package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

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
import androidx.media3.datasource.okhttp.OkHttpDataSource;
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
abstract class PlayerActivityLayer3 extends PlayerActivityLayer2 {
    final Runnable retryTask = new Runnable() {
        @Override public void run() { restartCurrent(); }
    };

    final Runnable tickTask = new Runnable() {
        @Override public void run() {
            tick();
            postDelayed(this, 1000);
        }
    };


    // ------------------------------------------------------------------ playback

    void createPlayer() {
        if (player != null) return;
        // NOT setLevel: recreating the player (stall bump, UA retry,
        // failover) must preserve an escalated buffer level instead
        // of resetting it to the stored setting.
        Guard.watchdog().applySettingLevel(StoreSettings.settingInt("buffer", 0));
        BufferProfile bp = Guard.watchdog().profile().capped(Runtime.getRuntime().maxMemory());
        Guard.log(Level.INFO, "player", "buffer level " + Guard.watchdog().level() + ": min " + (bp.minMs / 1000)
                + "s, max " + (bp.maxMs / 1000) + "s, cap " + bp.sizeMb + "MB");
        OkHttpDataSource.Factory http = SharedHttp.channel(currentUa);
        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(bp.minMs, bp.maxMs, bp.playMs, bp.rebufMs)
                .setTargetBufferBytes(bp.sizeMb * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
        // Track selection: prefer the device language (then Arabic, then English) and the
        // widely-decodable AAC audio; subtitles stay off until the user picks one.
        String[] langs = PlayerFormats.preferredLangs();
        DefaultTrackSelector.Parameters.Builder pb = new DefaultTrackSelector.Parameters.Builder(this);
        pb.setPreferredAudioLanguages(langs);
        pb.setPreferredAudioMimeTypes("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3", "audio/vnd.dts", "audio/opus");
        pb.setPreferredTextLanguages(PlayerFormats.preferredSubLangs());
        // Undetermined-language and DEFAULT-flagged text tracks
        // must be selectable (they used to be skipped silently);
        // the scored fallback in applySavedChoices covers the rest.
        pb.setSelectUndeterminedTextLanguage(true);
        pb.setIgnoredTextSelectionFlags(0);
        // Subtitles auto-select by preferred language (saved per-channel choice wins);
        // only the global Off setting (sublang=3) disables the text renderer.
        pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,
                StoreSettings.settingInt("sublang", 0) == 3 || textTrackDisabled);
        pb.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, audioTrackDisabled);
        // Start low, then let the measured bandwidth raise the ceiling (see applyAbrCap).
        int quality = StoreSettings.settingInt("quality", 0);
        pb.setMaxVideoBitrate(quality == 1 ? 8_000_000 : quality == 2 ? 4_000_000
                : quality == 3 ? 1_500_000
                : StoreSettings.settingInt("abr", 0) == 1 ? Integer.MAX_VALUE : 900_000);
        pb.setExceedVideoConstraintsIfNecessary(true);
        // HEVC/4K (v1.111): prefer HEVC then AVC/AV1 where the device
        // decoder supports them (track selector only picks supported
        // tracks), allow up to 3840x2160@60 unless decoder recovery
        // capped this item at 1080p. Hardware limit stays honest:
        // no track is forced beyond decoder capability.
        // Owner v1.145: after decoder stage 2, AVC comes BEFORE HEVC
        // (preferAvc) — the HEVC path already failed on this device.
        if (preferAvc)
            pb.setPreferredVideoMimeTypes("video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01");
        else
            pb.setPreferredVideoMimeTypes("video/hevc", "video/avc", "video/x-vnd.on2.vp9", "video/av01");
        if (decoderCap1080) pb.setMaxVideoSize(1920, 1080);
        else pb.setMaxVideoSize(3840, 2160);
        pb.setMaxVideoFrameRate(60);
        // Smart recovery: after a stall/freeze the first step lowers
        // quality (lower bitrate + 720p ceiling) before the reconnect.
        if (qualityDowngraded) {
            pb.setMaxVideoBitrate(700_000);
            pb.setMaxVideoSize(1280, 720);
        }
        trackSelector = new DefaultTrackSelector(this, pb.build());
        // One shared meter feeds the track selector's ABR estimates and our own readings.
        bandwidthMeter = new DefaultBandwidthMeter.Builder(this).setInitialBitrateEstimate(1_500_000L).build();
        // Decoder fallback (v1.111): if the first (hardware) decoder
        // fails to initialise, Media3 tries the next decoder incl.
        // software instead of dying with DECODER_INIT_FAILED.
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, renderers)
                .setMediaSourceFactory(SharedHttp.mediaFactory(http))
                .setTrackSelector(trackSelector)
                .setBandwidthMeter(bandwidthMeter)
                .setLoadControl(lc)
                .setHandleAudioBecomingNoisy(true)
                .build();
        player.setPlaybackSpeed(playbackSpeed);
        // keeps the Wi-Fi radio and CPU awake while playing: a classic cause of stutter after ~1 minute
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        pg = new PlayerGuard(this, player, new PlayerGuard.Callback() {
            @Override public void onStall(Diagnosis.Cause cause, long durationMs) {
                // Stale stall (previous item, already zapped/stopped):
                // must not record health or rebuild the new channel.
                if (!currentGenMatches()) return;
                handleStall(cause);
            }
            @Override public void onFirstFrame() {
                // Stale first frame must not mark the NEW channel as
                // seen/successful or clear its buffer deadline.
                if (!currentGenMatches()) return;
                firstFrameSeen = true;
                bufferDeadlineAt = 0;
                maybeRecordSuccess();
            }
        });
        player.addAnalyticsListener(pg);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int st) {
                if (st == Player.STATE_IDLE) {
                    // IDLE after stop() is expected on every zap /
                    // resolve / probe: always allow it (it owns no
                    // health/deadline state), but never let it hide
                    // the resolve/probe spinner that replaced it.
                    if (!asyncStartPending) spinner.setVisibility(View.GONE);
                    return;
                }
                // Stale state from the previous item (mediaId !=
                // playGen): a late READY/BUFFERING/ENDED must not
                // hide the new channel's error/status, arm/clear
                // its deadline, or trigger its reconnect path.
                if (!currentGenMatches()) return;
                spinner.setVisibility(st == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (st == Player.STATE_BUFFERING) {
                    // Arm the silent-buffering deadline (first arm
                    // wins; repeated BUFFERING must not extend it).
                    armBufferDeadline(); // first arm wins
                }
                if (st == Player.STATE_READY) {
                    // Momentary READY must not refill the incident
                    // budget: reset only after 45s stable playback.
                    if (stableSinceMs == 0) {
                        stableSinceMs = SystemClock.elapsedRealtime();
                        cancelDelayed(stableResetTask);
                        postDelayed(stableResetTask, 45_000L);
                    }
                    // Success health is recorded on first rendered
                    // frame (maybeRecordSuccess), not bare READY:
                    // READY + black screen is not a working stream.
                    // Audio-only items have no frame; they record here.
                    maybeRecordSuccess();
                    if (successRecorded || firstFrameSeen) {
                        bufferDeadlineAt = 0;
                    }
                    errorBox.setVisibility(View.GONE);
                    status.setVisibility(View.GONE);
                } else if (st == Player.STATE_ENDED) {
                    stableSinceMs = 0;
                    onStreamEnded();
                }
            }

            @Override public void onPlayerError(PlaybackException error) {
                // Stale error from the previous item must not fail
                // over / retry / record health against the channel
                // the viewer already zapped to.
                if (!currentGenMatches()) return;
                onFail(error);
            }

            @Override public void onTracksChanged(Tracks tracks) {
                if (!currentGenMatches()) return; // stale item's tracks
                tracksKnown = true;
                hasVideoTrack = tracks.containsType(C.TRACK_TYPE_VIDEO);
                applySavedChoices(tracks);
                maybeRecordSuccess();
            }
        });
        pv.setPlayer(player);
        applyVolNorm();
        try {
            if (pv.getSubtitleView() != null) {
                int subBg = StoreSettings.settingInt("subbg", 0);
                pv.getSubtitleView().setStyle(new androidx.media3.ui.CaptionStyleCompat(
                        DesignTokens.ON_LIVE, subBg == 1 ? DesignTokens.COLOR_CC12071F : DesignTokens.COLOR_0012071F,
                        androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE, DesignTokens.COLOR_FF12071F,
                        DesignTokens.COLOR_0012071F, Theme.subtitleTypeface(this)));
                // Above the seek bar and controls, never covering them;
                // fixed size instead of the giant default fraction.
                pv.getSubtitleView().setFixedTextSize(
                        android.util.TypedValue.COMPLEX_UNIT_DIP,
                        SettingsPolicy.subtitleDp(StoreSettings.settingInt("subsize", 1),
                                UiAdaptive.isTV(this)));
                pv.getSubtitleView().setBottomPaddingFraction(0.20f);
            }
        } catch (Exception ignored) { Guard.ignored("player", ignored); }
        postDelayed(tickTask, 1000);
        rearmSleep(); // rebuild path: sleep timer survives recreation
    }


    void startPlayback() {
        // Zap/start entry point (zap, episode zap, retry, onStart,
        // next-episode all funnel here): new generation, and the old
        // source stops NOW instead of playing under the spinner or
        // the resume dialog while the new one resolves/probes.
        playGen++;
        asyncToken++;
        asyncStartPending = false;
        bufferDeadlineAt = 0;
        stableSinceMs = 0; // stable-playback clock is per channel
        cancelDelayed(stableResetTask);
        stopOldSource();
        Channel c = list.get(pos);
        // Adult filter gate: covers zapping into, or opening from history, a +18 channel
        // that predates the filter. Skip forward to the next allowed channel, or exit.
        java.util.Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
        if (CatalogAlternatives.isAdultBlocked(c, adultAllowed)) {
            Guard.log(Level.WARN, "player", "adult blocked by filter");
            Toast.makeText(this, R.string.adult_blocked, Toast.LENGTH_SHORT).show();
            int n = list.size();
            int next = -1;
            for (int step = 1; step < n; step++) {
                int np = (pos + step) % n;
                if (!CatalogAlternatives.isAdultBlocked(list.get(np), adultAllowed)) { next = np; break; }
            }
            if (next < 0) { finish(); return; }
            pos = next;
            startPlayback();
            return;
        }
        // Per-profile PIN lock: a locked channel needs the profile PIN first.
        if (StorePins.isChannelLocked(c) && !unlockedChannels.contains(c.key())) {
            stopOldSource();
            spinner.setVisibility(View.GONE);
            showChannelPinPrompt(c);
            return;
        }
        contentModeStr = PlayerFormats.contentModeOf(c);
        applyModeUi();
        Guard.watchdog().onChannelChanged();
        title.setText(c.name);
        subBase = "live".equals(contentModeStr)
                ? (c.group.isEmpty() ? "" : c.group + "   \u00B7   ") + (pos + 1) + " / " + list.size()
                : c.group;
        sub.setText(subBase);
        updateFav();
        StoreFavourites.setLast(c);
        String savedScreen = StoreTracks.trackChoice(c.key(), 99);
        int sm = StoreSettings.settingInt("screenmode", 0);
        if (!savedScreen.isEmpty()) {
            try { sm = Integer.parseInt(savedScreen); } catch (Exception ignored) { Guard.ignored("player", ignored); }
        }
        applyScreenMode(sm < 0 || sm > 2 ? 0 : sm);
        StoreHistory.HistoryEntry hist = StoreHistory.historyFor(c.key());
        int resumeMode = SettingsPolicy.resumeMode(StoreSettings.settingInt("resume", 0));
        boolean resumable = hist != null && hist.durationMs > 0
                && hist.positionMs > 1000 && hist.positionMs < hist.durationMs - 15000;
        resumeAskPending = false;
        if (manualSwitchResumeMs > 0) {
            // Manual server switch keeps the exact position.
            resumePosMs = manualSwitchResumeMs;
            manualSwitchResumeMs = -1;
        } else if (resumable && resumeMode == SettingsPolicy.RESUME_ASK) {
            // Ask-me engine: hold playback until the viewer chooses.
            resumeAskPending = true;
            resumeAskPosMs = hist.positionMs;
            resumePosMs = -1;
        } else if (resumable && resumeMode == SettingsPolicy.RESUME_STOPPED) {
            resumePosMs = hist.positionMs;
        } else {
            resumePosMs = -1;
        }
        retries = 0;
        streamEnds = 0;
        flap.reset();
        recovery.reset();
        qualityDowngraded = false;
        triedUrls.clear();
        forcedUrl = null;
        forcedChannel = null;
        applyPlaybackServerChoice(c);
        successRecorded = false;
        firstFrameSeen = false;
        tracksKnown = false;
        hasVideoTrack = false;
        audioTrackDisabled = false;
        textTrackDisabled = false;
        pendingSubs = null;
        // Per-title subtitle state: a new title starts with no
        // attached external subtitles, no fetch attempt, and a
        // clean text selector (the previous title's manual Off /
        // override must not leak into it). Same title (manual
        // server switch, reopen) keeps its attached subtitles.
        if (!c.key().equals(subTitleKey)) {
            subTitleKey = c.key();
            attachedSubs = null;
            subFetchState = SubtitleFetcher.SUB_IDLE;
            subFetchAttempted = false;
        }
        resetTextSelectorForTitle();
        playbackStartedAt = SystemClock.elapsedRealtime();
        if (errorText != null) errorText.setText(R.string.player_failed);
        errorBox.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        flashInfo();
        uaFallback = false;
        hlsHintTried = false;
        decoderReleaseRetried = false;
        decoderLowerRetried = false;
        decoderCap1080 = false;
        preferAvc = false;
        mimeHintOverride = null;
        if (!UA_DEFAULT.equals(currentUa)) {
            currentUa = UA_DEFAULT;
            releasePlayer();
            createPlayer();
        }
        beginGuard();
        cancelDelayed(retryTask);
        if (resumeAskPending) showResumeAsk();
        else restartCurrent();
        lastEpgText = "";
        // EPG is deferred past first picture (v1.110): its network
        // fetch must not compete with the stream on every zap.
        // Generation-guarded: a fast zapper never paints stale EPG.
        final int epgGen = playGen;
        final Channel epgChannel = c;
        postDelayed(() -> {
            if (epgGen != playGen || isFinishing()) return;
            updateEpgInfo();
            if ("live".equals(contentModeStr) && CatalogEpg.epgMode() != 0
                    && StoreSettings.settingInt("epgauto", 0) == 0) {
                CatalogEpg.ensureEpgFor(this, epgChannel,
                        () -> { if (epgGen == playGen) updateEpgInfo(); });
            }
        }, 4000);
    }


    void restartCurrent() {
        if (player == null) return;
        final int gen = playGen;
        beginGuard();
        audioChoiceDone = false;
        textChoiceDone = false;
        videoChoiceDone = false;
        hideTracks();
        hideGuide();
        Channel ch = list.get(pos);
        // A stale auto-pick override from the previous copy must
        // not block this copy's selection; a saved manual choice
        // (descriptor or "off") re-applies in applySavedChoices.
        if (trackSelector != null
                && StoreTracks.trackChoice(ch.key(), C.TRACK_TYPE_TEXT).isEmpty()) {
            DefaultTrackSelector.Parameters.Builder b =
                    trackSelector.buildUponParameters();
            b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
            trackSelector.setParameters(b.build());
        }
        String marker = forcedUrl != null ? forcedUrl : (ch.url == null ? "" : ch.url);
        if (marker.startsWith("thin://")
                || marker.startsWith("stalker://") || marker.startsWith("stremio://")) {
            stopOldSource(); // nothing plays under the resolve spinner
            spinner.setVisibility(View.VISIBLE);
            // Overall deadline covers resolve + buffering: a hung
            // addon must fail over / error, never spin forever
            // (checkBufferTimeout). Subtitles are NOT part of it:
            // they fetch in the background after playback starts.
            final int token = beginAsyncStart(marker);
            new Thread(() -> {
                String resolved = null;
                String err = null;
                try {
                    // Resolve through the record's ORIGIN source (its label), not the
                    // active source — a stremio:// rep from a non-active addon must
                    // fetch its manifest from that addon, otherwise HTTP 404.
                    Source s = marker.startsWith("thin://") ? null
                            : CatalogHealth.sourceByLabel(ch.sourceName);
                    boolean wantStalker = marker.startsWith("stalker://");
                    if (!marker.startsWith("thin://")) {
                        if (s == null || (wantStalker && s.type != Source.STALKER)
                                || (!wantStalker && s.type != Source.STREMIO)) {
                            s = StoreSources.loadSource();
                        }
                        if (s == null) throw new java.io.IOException("no-source");
                    }
                    resolved = marker.startsWith("thin://")
                            ? ThinClient.resolvePlay(marker)
                            : marker.startsWith("stalker://")
                            ? StalkerClient.resolveStream(s, marker.substring("stalker://".length()))
                            : StremioClient.resolveStreamUrl(s, marker);
                } catch (Exception e) {
                    err = e.getMessage() != null && !e.getMessage().isEmpty()
                            ? e.getMessage() : e.getClass().getSimpleName();
                    Guard.log(Level.WARN, "player", "stream resolve failed: " + err);
                }
                final String r = resolved;
                final String fe = err;
                h.post(() -> {
                    if (player == null || gen != playGen
                            || token != asyncToken) return; // stale/timed out
                    endAsyncStart();
                    if (r != null) {
                        // Addon subtitles ride the first start,
                        // cross-host included (isolated factory in
                        // buildSource, never dropped).
                        java.util.List<SubtitleFetcher.Sub> sl =
                                StremioClient.subsForStream(r);
                        if (!sl.isEmpty()
                                && StoreSettings.settingInt("sublang", 0) != 3) {
                            pendingSubs = SubtitleFetcher.mergeSubs(null,
                                    sl, PlayerFormats.preferredSubLangs());
                        }
                        startWithUrl(r);
                        // Missing top language (or none at all):
                        // background fetch, late attach. No sidecar
                        // probe against an addon CDN URL.
                        fetchExternalSubs(false, false, null);
                    } else {
                        // Resolve failed (e.g. addon returns no-stream): try the next
                        // alternative of the SAME channel before giving up/zapping away.
                        triedUrls.add(marker);
                        if (switchToAlternative()) return;
                        bufferDeadlineAt = 0; // error owns the screen now
                        spinner.setVisibility(View.GONE);
                        if (errorText != null) {
                            // Honest words for addon resolve failures, never raw codes.
                            String why = StremioPolicy.isTorrentOnly(fe)
                                    ? getString(R.string.stremio_torrent_only)
                                    : StremioPolicy.isNoStream(fe)
                                            ? getString(R.string.stremio_no_stream)
                                            : fe;
                            errorText.setText(getString(R.string.player_failed) + "\n" + why);
                        }
                        errorBox.setVisibility(View.VISIBLE);
                        retryBtn.requestFocus();
                    }
                });
            }).start();
            return;
        }
        // Direct URL (live or VOD, any container incl. HLS):
        // playback starts NOW. External subtitles for VOD fetch in
        // the background and attach late — the old 3 s probe cap
        // discarded results whose provider budget is 9 s, which
        // is why subtitles silently never appeared (audit
        // 2026-12-27).
        asyncStartPending = false;
        startWithUrl(marker);
        fetchExternalSubs(false, true, marker);
    }

    void toggleTracks(int type) {
        if (trackPanel != null && trackPanel.getVisibility() == View.VISIBLE && currentTrackType == type) {
            closeOpenPanel();
        } else {
            showTracks(type);
        }
    }


    void seekBy(long ms) {
        long target = Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms));
        if (pg != null) pg.noteSeek();
        player.seekTo(target);
        flashInfo();
        updateProgress();
    }


    void tick() {
        if (player == null || pg == null) return;
        pg.tick();
        checkBufferTimeout();
        if (Guard.watchdog().onQuiet(SystemClock.elapsedRealtime())) {
            Guard.log(Level.INFO, "guard", "calm for 5 min: buffer level back to " + Guard.watchdog().level());
        }
        if (hudOn) hud.setText(pg.hud());
        if (infoBar.getVisibility() == View.VISIBLE) updateProgress();
        if (tickCount % 15 == 0) updateEpgInfo();
        applyAbrCap();
        if (!seekDragging && seekBar != null && !"live".equals(contentModeStr)) {
            long dur = player.getDuration();
            if (dur > 0 && dur != C.TIME_UNSET) {
                seekBar.setMax((int) Math.min(Integer.MAX_VALUE, dur));
                seekBar.setProgress((int) player.getCurrentPosition());
                seekBar.setSecondaryProgress((int) Math.min(dur, Math.max(0, player.getBufferedPosition())));
                if (timeText != null) timeText.setText(PlayerFormats.fmt(player.getCurrentPosition()) + " / " + PlayerFormats.fmt(dur));
            }
            updateCenterPlay();
        }
        if (++tickCount % 10 == 0) saveHistoryCurrent();
        // Watch-Next row (point 3): refresh the TV home resume card.
        if (tickCount % 30 == 0 && list != null && pos >= 0 && pos < list.size()
                && player.isPlaying()) {
            long dur = player.getDuration();
            WatchNext.publish(this, list.get(pos), player.getCurrentPosition(),
                    dur == C.TIME_UNSET ? 0 : dur);
        }
        auditChromeState();
    }


    /** Silent buffering / no-first-frame watchdog (~20 s). A stream
     *  can buffer forever without ever raising a PlaybackException;
     *  that must become a classified failover/error, not a spinner. */
    void checkBufferTimeout() {
        if (bufferDeadlineAt == 0 || player == null) return;
        if (bufferDeadlineGen != playGen) { bufferDeadlineAt = 0; return; }
        long now = SystemClock.elapsedRealtime();
        if (now < bufferDeadlineAt) return;
        if (asyncStartPending) {
            // Overall resolve/probe deadline expired. The player
            // is IDLE + paused by design here, so the IDLE/paused
            // exemptions below must NOT clear or extend it.
            onAsyncStartTimeout();
            return;
        }
        int st = player.getPlaybackState();
        if (st == Player.STATE_ENDED || st == Player.STATE_IDLE) {
            bufferDeadlineAt = 0; // ended/error paths own these states
            return;
        }
        if (!player.getPlayWhenReady()) {
            bufferDeadlineAt = now + BUFFER_TIMEOUT_MS; // paused: not a failure
            return;
        }
        // READY with no first frame is silent when a video track
        // exists OR tracks are still unknown: unknown must not
        // clear the deadline and leave a black screen spinning
        // forever. Only a KNOWN audio-only item (no frame exists)
        // or a seen frame is not silent.
        boolean silent = st == Player.STATE_BUFFERING
                || (st == Player.STATE_READY && !firstFrameSeen
                        && (!tracksKnown || hasVideoTrack));
        if (!silent) { bufferDeadlineAt = 0; return; }
        bufferDeadlineAt = 0;
        onBufferTimeout(st);
    }


    /** Overall async-start deadline expired (~20 s of resolve
     *  with no playback started): a hung resolve invalidates the
     *  generation (its late result is discarded) and fails over
     *  to another copy or errors. Subtitles never gate the start,
     *  so they have no timeout path here. */
    void onAsyncStartTimeout() {
        String marker = asyncMarker;
        endAsyncStart(); // token bump: late result is discarded
        bufferDeadlineAt = 0;
        Guard.count("player.resolveTimeout");
        Guard.log(Level.ERROR, "player",
                "stream resolve exceeded overall deadline ("
                        + (BUFFER_TIMEOUT_MS / 1000) + "s)");
        playGen++; // invalidate the hung resolve for good
        stopOldSource();
        if (marker != null && !marker.isEmpty()) triedUrls.add(marker);
        if (!successRecorded) {
            String playKey = currentPlayKey();
            StoreHealth.recordHealth(playKey, false, true, false, 0);
            recordSourceHealth(false, true, false, 0);
        }
        if (switchToAlternative()) return;
        showStreamError(getString(R.string.err_transient),
                "RESOLVE_TIMEOUT");
    }


    void onBufferTimeout(int state) {
        Guard.count("player.bufferTimeout");
        Guard.log(Level.ERROR, "player",
                "silent buffering/no first frame for "
                        + (BUFFER_TIMEOUT_MS / 1000) + "s state=" + state);
        stableSinceMs = 0;
        cancelDelayed(stableResetTask);
        String playKey = currentPlayKey();
        if (playKey != null && !playKey.isEmpty()) triedUrls.add(playKey);
        if (!successRecorded) {
            StoreHealth.recordHealth(playKey, false, true, false, 0);
            recordSourceHealth(false, true, false, 0);
        }
        if (seekable()) resumePosMs = player.getCurrentPosition();
        stopOldSource();
        int healthMode = SettingsPolicy.healthBehaviour(
                StoreSettings.settingInt("healthbeh", 0));
        if (healthMode != SettingsPolicy.HEALTH_RETRY) {
            showStreamError(getString(R.string.err_transient),
                    "BUFFER_TIMEOUT");
            return;
        }
        // Classified as transient: one ladder retry of the same URL
        // inside the flap budget, then failover, then honest error.
        long d = StreamErrors.delayForAttempt(retries);
        if (retries == 0 && d >= 0
                && flap.allow(SystemClock.elapsedRealtime())) {
            retries++;
            status.setText(getString(R.string.err_transient) + " "
                    + getString(R.string.player_retrying, retries));
            status.setVisibility(View.VISIBLE);
            spinner.setVisibility(View.VISIBLE);
            cancelDelayed(retryTask);
            postDelayed(retryTask, d);
        } else if (switchToAlternative()) {
            // failed over to another copy of the same content
        } else {
            showStreamError(getString(R.string.err_transient),
                    "BUFFER_TIMEOUT");
        }
    }


    /** Per-profile PIN gate for a locked channel: correct PIN unlocks it for this session. */
    void showChannelPinPrompt(final Channel c) {
        final int pid = StoreProfiles.currentProfileId();
        if (!StorePins.profileHasPin(pid)) {
            Toast.makeText(this, R.string.channel_locked_no_pin, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        final android.widget.EditText pin = Theme.field(this,
                getString(R.string.profile_pin_hint), Theme.INPUT_PASSWORD);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.channel_locked_title)
                .setMessage(getString(R.string.channel_locked_msg, c.name))
                .setView(pin)
                .setCancelable(false)
                .setPositiveButton(R.string.profiles_save, (d, w) -> {
                    long lockMs = StorePins.pinLockedMs(pid);
                    if (lockMs > 0) {
                        Toast.makeText(this, getString(R.string.pin_locked,
                                PinPolicy.secondsToWait(lockMs)), Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    if (StorePins.verifyPin(pid, pin.getText().toString())) {
                        unlockedChannels.add(c.key());
                        startPlayback();
                    } else {
                        Toast.makeText(this, R.string.profile_pin_wrong, Toast.LENGTH_SHORT).show();
                        finish();
                    }
                })
                .setNegativeButton(R.string.profiles_cancel, (d, w) -> finish())
                .show();
    }


    void showPlayerSettings() {
        if (player == null || playerSettingsList == null) return;
        rememberPanelOpener(settingsPill);
        hideTracks();
        hideGuide();
        hideChannels();
        playerSettingsList.removeAllViews();
        TextView hdr = Theme.text(this, getString(R.string.player_settings), 18, Theme.TEXT, true);
        playerSettingsList.addView(hdr);
        String qv;
        if (hasOverrideOfType(C.TRACK_TYPE_VIDEO)) {
            qv = selectedTrackLabel(C.TRACK_TYPE_VIDEO);
        } else {
            String sel = selectedTrackLabel(C.TRACK_TYPE_VIDEO);
            qv = "\u2014".equals(sel) ? getString(R.string.tracks_auto) : getString(R.string.tracks_auto) + " (" + sel + ")";
        }
        final Channel lockCh = list != null && pos >= 0 && pos < list.size() ? list.get(pos) : null;
        if (lockCh != null) {
            boolean lockedNow = StorePins.isChannelLocked(lockCh);
            addSettingRow(getString(R.string.lock_channel),
                    getString(lockedNow ? R.string.val_on : R.string.val_off),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!StorePins.profileHasPin(StoreProfiles.currentProfileId())) {
                                Toast.makeText(((PlayerActivity) PlayerActivityLayer3.this),
                                        R.string.profile_pin_required, Toast.LENGTH_SHORT).show();
                                return;
                            }
                            StorePins.toggleChannelLock(lockCh);
                            unlockedChannels.remove(lockCh.key());
                            hidePlayerSettings();
                            showPlayerSettings();
                        }
                    });
        }
        addSettingRow(getString(R.string.player_quality), qv, new View.OnClickListener() {
            @Override public void onClick(View v) { hidePlayerSettings(); showTracks(C.TRACK_TYPE_VIDEO); }
        });
        // One active playback server: auto-best by default, manual
        // alternative from the same panel (owner decision 2026-12-24).
        String serverVal = getString(R.string.player_server_auto);
        if (lockCh != null && manualServerUrl != null
                && lockCh.key().equals(manualServerKey)
                && forcedChannel != null) {
            String lbl = CatalogSources.displayLabel(forcedChannel.sourceName);
            if (!lbl.isEmpty()) serverVal = lbl;
        }
        addSettingRow(getString(R.string.player_server), serverVal,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        hidePlayerSettings();
                        showPlaybackServers();
                    }
                });
        addSettingRow(getString(R.string.player_speed), speedLabel(), new View.OnClickListener() {
            @Override public void onClick(View v) { cycleSpeed(); showPlayerSettings(); }
        });
        String subsVal = (trackSelector != null
                && trackSelector.getParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
                ? getString(R.string.tracks_off) : selectedTrackLabel(C.TRACK_TYPE_TEXT);
        if ("\u2014".equals(subsVal)) subsVal = getString(R.string.tracks_off);
        addSettingRow(getString(R.string.player_subs), subsVal, new View.OnClickListener() {
            @Override public void onClick(View v) { hidePlayerSettings(); showTracks(C.TRACK_TYPE_TEXT); }
        });
        addSettingRow(getString(R.string.player_audio), selectedTrackLabel(C.TRACK_TYPE_AUDIO), new View.OnClickListener() {
            @Override public void onClick(View v) { hidePlayerSettings(); showTracks(C.TRACK_TYPE_AUDIO); }
        });
        addSettingRow(getString(R.string.player_screen), screenLabel(screenMode), new View.OnClickListener() {
            @Override public void onClick(View v) {
                int next = (screenMode + 1) % 3;
                applyScreenMode(next);
                if (list != null && pos >= 0 && pos < list.size()) {
                    StoreTracks.saveTrackChoice(list.get(pos).key(), 99, String.valueOf(next));
                }
                Guard.log(Level.INFO, "player", "screen mode " + next + " for channel");
                showPlayerSettings();
            }
        });
        addSettingRow(getString(R.string.btn_diag), hudOn ? getString(R.string.val_on) : getString(R.string.val_off), new View.OnClickListener() {
            @Override public void onClick(View v) { toggleHud(); showPlayerSettings(); }
        });
        String sleepVal = sleepMin <= 0 ? getString(R.string.val_off)
                : getString(R.string.sleep_remaining,
                        SleepPolicy.remainingMin(sleepDeadlineMs, System.currentTimeMillis()));
        addSettingRow(getString(R.string.sleep_timer), sleepVal, new View.OnClickListener() {
            @Override public void onClick(View v) {
                sleepMin = SleepPolicy.next(sleepMin);
                cancelDelayed(sleepTask);
                sleepDeadlineMs = SleepPolicy.deadlineMs(sleepMin, System.currentTimeMillis());
                if (sleepDeadlineMs > 0) {
                    postDelayed(sleepTask, sleepMin * 60_000L);
                    Toast.makeText(((PlayerActivity) PlayerActivityLayer3.this),
                            getString(R.string.sleep_set, sleepMin), Toast.LENGTH_SHORT).show();
                }
                showPlayerSettings();
            }
        });
        playerSettingsPanel.setVisibility(View.VISIBLE);
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 15000);
        if (playerSettingsList.getChildCount() > 1) playerSettingsList.getChildAt(1).requestFocus();
    }


    /** Manual playback-server panel: Auto (best) + each source copy
     *  of this title by source label only (never host/credentials).
     *  Picking one restarts playback from that copy alone. */
    void showPlaybackServers() {
        if (list == null || pos < 0 || pos >= list.size()
                || trackList == null) return;
        rememberPanelOpener(settingsPill);
        hideGuide();
        hidePlayerSettings();
        hideChannels();
        if (errorBox != null) errorBox.setVisibility(View.GONE);
        final Channel cur = list.get(pos);
        trackList.removeAllViews();
        TextView hdr = Theme.text(this,
                getString(R.string.player_server), 18, Theme.TEXT, true);
        trackList.addView(hdr);
        boolean manual = manualServerUrl != null
                && cur.key().equals(manualServerKey);
        TextView first = addTrackRow(getString(R.string.player_server_auto),
                !manual, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        manualServerUrl = null;
                        manualServerKey = null;
                        // Owner 2027-01-01: remember the manual choice;
                        // picking Auto forgets it.
                        StoreTracks.saveTrackChoice(cur.key(), 77, "");
                        manualSwitchResumeMs = seekable() && player != null
                                ? player.getCurrentPosition() : -1;
                        closeOpenPanel();
                        startPlayback();
                    }
                });
        java.util.LinkedHashMap<String, Channel> byUrl =
                new java.util.LinkedHashMap<>();
        if (cur.url != null && !cur.url.isEmpty()) byUrl.put(cur.url, cur);
        try {
            for (Channel alt : CatalogAlternatives.alternativesFor(cur)) {
                if (alt != null && alt.url != null && !alt.url.isEmpty())
                    byUrl.put(alt.url, alt);
            }
        } catch (Throwable ignored) {
            Guard.ignored("player", ignored);
        }
        for (final Channel copy : byUrl.values()) {
            String lbl = CatalogSources.displayLabel(copy.sourceName);
            if (lbl.isEmpty() || lbl.endsWith(":")) lbl = copy.group;
            if (lbl == null || lbl.isEmpty()) lbl = copy.name;
            int hs = CatalogHealth.healthStateFor(copy.url);
            lbl = lbl + " \u00B7 " + getString(hs >= 2
                    ? R.string.status_disconnected
                    : hs == 1 ? R.string.st_in_use
                    : R.string.status_connected);
            boolean selected = manual && copy.url.equals(manualServerUrl);
            addTrackRow(lbl, selected, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    manualServerUrl = copy.url;
                    manualServerKey = cur.key();
                    // Remember by source label only (no URL/credentials).
                    StoreTracks.saveTrackChoice(cur.key(), 77,
                            copy.sourceName == null ? "" : copy.sourceName);
                    manualSwitchResumeMs = seekable() && player != null
                            ? player.getCurrentPosition() : -1;
                    closeOpenPanel();
                    startPlayback();
                }
            });
        }
        // v1.153 owner: Stremio addons have no catalogue rows, so they
        // were never invoked for a title opened from M3U/Xtream. List
        // every enabled Stremio source here; picking one resolves the
        // work identity (IMDb via owner proxy) then plays through it.
        if (cur.kind() != Channel.KIND_LIVE) {
            try {
                for (final Source s : StoreSources.loadSources()) {
                    if (!s.enabled || s.type != Source.STREMIO) continue;
                    final String label = CatalogSources.sourceLabel(s);
                    String lbl = CatalogSources.displayLabel(label);
                    if (lbl.isEmpty()) lbl = "Stremio";
                    addTrackRow(lbl + " \u00B7 Stremio", false,
                            new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            closeOpenPanel();
                            manualSwitchResumeMs = seekable()
                                    && player != null
                                    ? player.getCurrentPosition() : -1;
                            new Thread(() -> {
                                String imdb = SubsProxyClient.imdbFor(
                                        cur.name, cur.group);
                                h.post(() -> {
                                    if (imdb.isEmpty()) {
                                        android.widget.Toast.makeText(
                                                PlayerActivityLayer3.this,
                                                R.string.stremio_no_stream,
                                                android.widget.Toast
                                                        .LENGTH_LONG).show();
                                        return;
                                    }
                                    String type = cur.kind()
                                            == Channel.KIND_SERIES
                                            ? "series" : "movie";
                                    String marker = "stremio://" + type
                                            + "/" + imdb
                                            + SubsProxyClient.episodeSuffix(
                                                    cur.name, cur.group);
                                    manualServerUrl = marker;
                                    manualServerKey = cur.key();
                                    StoreTracks.saveTrackChoice(
                                            cur.key(), 77, label);
                                    forcedUrl = marker;
                                    forcedChannel = new Channel(cur.name,
                                            marker, cur.group, cur.logo,
                                            "", "", "", "", label);
                                    startPlayback();
                                });
                            }).start();
                        }
                    });
                }
            } catch (Throwable ignored) {
                Guard.ignored("player", ignored);
            }
        }
        if (trackPanel != null) trackPanel.setVisibility(View.VISIBLE);
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 15000);
        if (first != null) first.requestFocus();
    }

    /**
     * One active playback server (owner decision 2026-12-24): the
     * manual pick for this title wins; otherwise automatic best
     * moves playback off a suspect/dead opened copy to the
     * healthiest measured copy BEFORE the first attempt, instead of
     * failing first. Healthy opened copies are never re-probed or
     * second-guessed (zap stays fast, exactly one stream opens).
     */
    void applyPlaybackServerChoice(Channel c) {
        if (c == null || c.url == null || c.url.isEmpty()) return;
        // Remembered manual server (owner 2027-01-01): restore by label.
        if (manualServerUrl == null) {
            try {
                String remembered = StoreTracks.trackChoice(c.key(), 77);
                if (!remembered.isEmpty()) {
                    if (remembered.equals(c.sourceName)) {
                        manualServerUrl = c.url;
                        manualServerKey = c.key();
                    } else {
                        for (Channel alt : CatalogAlternatives.alternativesFor(c)) {
                            if (alt != null && remembered.equals(alt.sourceName)
                                    && alt.url != null && !alt.url.isEmpty()) {
                                manualServerUrl = alt.url;
                                manualServerKey = c.key();
                                break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                Guard.ignored("player", ignored);
            }
        }
        boolean manual = manualServerUrl != null
                && c.key().equals(manualServerKey);
        // v1.153: manual Stremio-by-identity marker is not a catalogue
        // candidate; force it directly with its origin label.
        if (manual && manualServerUrl.startsWith("stremio://")) {
            String lbl = StoreTracks.trackChoice(c.key(), 77);
            forcedUrl = manualServerUrl;
            forcedChannel = new Channel(c.name, manualServerUrl,
                    c.group, c.logo, "", "", "", "", lbl);
            return;
        }
        if (!manual && CatalogHealth.healthStateFor(c.url) < 1) return;
        try {
            List<FallbackPolicy.Candidate> cands = new ArrayList<>();
            cands.add(new FallbackPolicy.Candidate(c,
                    CatalogHealth.scoreForUrl(c.url),
                    CatalogHealth.healthStateFor(c.url)));
            for (Channel alt : CatalogAlternatives.alternativesFor(c)) {
                if (alt == null || alt.url == null || alt.url.isEmpty())
                    continue;
                if (alt.url.equals(c.url)) continue;
                cands.add(new FallbackPolicy.Candidate(alt,
                        CatalogHealth.scoreForUrl(alt.url),
                        CatalogHealth.healthStateFor(alt.url)));
            }
            Channel chosen = PlaybackSourcePolicy.chooseInitial(c, cands,
                    manual ? manualServerUrl : null);
            if (PlaybackSourcePolicy.moved(c, chosen)) {
                forcedUrl = chosen.url;
                forcedChannel = chosen;
                Guard.log(Level.INFO, "player",
                        manual ? "manual playback server selected"
                                : "auto-best playback server selected");
            }
        } catch (Throwable ignored) {
            Guard.ignored("player", ignored);
        }
    }

    /** Switch to the next-best untried alternative of the same unified content. */
    boolean switchToAlternative() {
        return switchToAlternative(false);
    }


    boolean switchToAlternative(boolean differentSourceOnly) {
        return switchToAlternative(differentSourceOnly, false);
    }


    boolean switchToAlternative(boolean differentSourceOnly,
                                boolean avoidHevc) {
        return switchToAlternativeAsk(differentSourceOnly, avoidHevc, true);
    }

    boolean switchToAlternativeAsk(boolean differentSourceOnly,
                                boolean avoidHevc, boolean ask) {
        if (list == null || pos < 0 || pos >= list.size()) return false;
        // Owner decision 2027-01-01: ask before switching servers on
        // failure. Only when a real alternative exists; once per ask,
        // the confirmed switch itself never re-asks.
        // v1.151: a second error while the ask dialog is open must
        // never bypass the owner's answer and switch silently.
        if (ask && switchAskPending) return true;
        if (ask) {
            try {
                Channel cur0 = list.get(pos);
                boolean hasAlt = false;
                for (Channel alt : CatalogAlternatives.alternativesFor(cur0)) {
                    if (alt != null && alt.url != null && !alt.url.isEmpty()
                            && !alt.url.equals(currentPlayKey())
                            && !triedUrls.contains(alt.url)
                            // v1.150 lease: a copy from the SAME account
                            // cannot heal a connection limit.
                            && !(differentSourceOnly && ResourceGovernor
                                    .sameAccount(alt.url, currentPlayKey())))
                        { hasAlt = true; break; }
                }
                if (hasAlt) {
                    switchAskPending = true;
                    spinner.setVisibility(View.GONE);
                    if (errorBox != null) errorBox.setVisibility(View.GONE);
                    new android.app.AlertDialog.Builder(this)
                            .setTitle(R.string.player_server_switch_title)
                            .setMessage(R.string.player_server_switch_msg)
                            .setCancelable(false)
                            .setPositiveButton(R.string.player_server_switch_yes,
                                    (d, w) -> {
                                        switchAskPending = false;
                                        if (!switchToAlternativeAsk(
                                                differentSourceOnly, avoidHevc, false)) {
                                            showSwitchDeclinedError();
                                        }
                                    })
                            .setNegativeButton(R.string.player_server_switch_no,
                                    (d, w) -> {
                                        switchAskPending = false;
                                        showSwitchDeclinedError();
                                    })
                            .show();
                    return true;
                }
            } catch (Throwable ignored) {
                Guard.ignored("player", ignored);
            }
        }
        if (!flap.allow(SystemClock.elapsedRealtime())) return false;
        // Rank copies of the same unified channel by MEASURED StreamScore:
        // healthy/unknown first, suspect next, dead last; tried URLs skipped.
        Channel cur = list.get(pos);
        List<FallbackPolicy.Candidate> cands = new ArrayList<>();
        for (Channel alt : CatalogAlternatives.alternativesFor(cur)) {
            if (alt == null || alt.url == null || alt.url.isEmpty()) continue;
            cands.add(new FallbackPolicy.Candidate(alt, CatalogHealth.scoreForUrl(alt.url),
                    CatalogHealth.healthStateFor(alt.url)));
        }
        List<Channel> ordered = FallbackPolicy.order(cands, currentPlayKey(), triedUrls,
                differentSourceOnly, cur.sourceName, avoidHevc);
        if (differentSourceOnly) {
            // v1.150: different SOURCE NAME is not enough — 33 sources
            // can share one panel account. Same account never retried.
            List<Channel> diff = new ArrayList<>();
            for (Channel alt : ordered)
                if (!ResourceGovernor.sameAccount(alt.url, currentPlayKey()))
                    diff.add(alt);
            ordered = diff;
        }
        if (avoidHevc && !ordered.isEmpty()) {
            // The reused player keeps its track selector: flip the
            // video preference to AVC-first for the new copy too.
            preferAvc = true;
            if (trackSelector != null) {
                DefaultTrackSelector.Parameters.Builder b =
                        trackSelector.buildUponParameters();
                b.setPreferredVideoMimeTypes("video/avc", "video/hevc",
                        "video/x-vnd.on2.vp9", "video/av01");
                trackSelector.setParameters(b.build());
            }
        }
        for (Channel alt : ordered) {
            forcedUrl = alt.url;
            forcedChannel = alt;
            uaFallback = false;
            currentUa = UA_DEFAULT;
            successRecorded = false;
            firstFrameSeen = false;
            tracksKnown = false;
            hasVideoTrack = false;
            audioTrackDisabled = false;
            textTrackDisabled = false;
            pendingSubs = null;
            // Same title, new copy: attached external subtitles
            // stay, but the text selector starts clean (a text
            // error on the old copy must not disable this one).
            resetTextSelectorForTitle();
            recovery.reset();
            qualityDowngraded = false;
            playbackStartedAt = SystemClock.elapsedRealtime();
            String altLabel = CatalogSources.displayLabel(alt.sourceName);
            String shown = altLabel.isEmpty() ? alt.group : altLabel;
            Guard.log(Level.INFO, "player", "failover to alternative (source type only)");
            if (status != null && shown != null && !shown.isEmpty()) {
                final String altMsg = getString(R.string.player_alt_used, shown);
                status.setText(altMsg);
                status.setVisibility(View.VISIBLE);
                postDelayed(() -> {
                    if (status.getText() != null && altMsg.contentEquals(status.getText())) {
                        status.setVisibility(View.GONE);
                    }
                }, 4500);
            }
            // Reuse the player (v1.110): a full release+rebuild on
            // every failover was pure zap latency. startWithUrl
            // builds its own HTTP factory (UA/headers) per item,
            // so reuse is safe even after a UA fallback.
            if (player != null) {
                playGen++;
                spinner.setVisibility(View.VISIBLE);
                beginGuard();
                restartCurrent();
            } else {
                rebuildPlayer();
            }
            return true;
        }
        return false;
    }


    /** Viewer declined the server switch (or none was left): honest error. */
    void showSwitchDeclinedError() {
        bufferDeadlineAt = 0;
        spinner.setVisibility(View.GONE);
        if (errorText != null) errorText.setText(getString(R.string.player_failed));
        if (errorBox != null) errorBox.setVisibility(View.VISIBLE);
        if (retryBtn != null) retryBtn.requestFocus();
    }

    void handleStall(final Diagnosis.Cause cause) {
        if (!currentGenMatches()) return; // stale item's stall
        StoreHealth.recordHealth(currentPlayKey(), false, false, true, 0);
        recordSourceHealth(false, false, true, 0);
        int healthMode = SettingsPolicy.healthBehaviour(StoreSettings.settingInt("healthbeh", 0));
        if (healthMode != SettingsPolicy.HEALTH_RETRY) {
            Guard.alert(Level.WARN, getString(R.string.alert_reconnect));
            if (healthMode == SettingsPolicy.HEALTH_STOP && player != null)
                player.setPlayWhenReady(false);
            return;
        }
        final PlayerGuard guard = pg;
        boolean deviceSide = cause == Diagnosis.Cause.DECODER || cause == Diagnosis.Cause.AUDIO
                || cause == Diagnosis.Cause.MEMORY || cause == Diagnosis.Cause.UI;
        if (deviceSide) {
            // A smaller stream cannot fix a device-side cause: only alert.
            Watchdog.Action a = Guard.watchdog().onStall(SystemClock.elapsedRealtime(), cause);
            if (a == Watchdog.Action.ALERT_DEVICE) {
                Guard.log(Level.WARN, "guard", "stalls are device-side (" + cause + ")");
                Guard.alert(Level.WARN, getString(R.string.alert_device,
                        guard != null ? guard.causeLabel(cause) : cause.name()));
            }
            return;
        }
        RecoveryPolicy.Action act = recovery.onIncident(false);
        if (!flap.allow(SystemClock.elapsedRealtime())) {
            Guard.log(Level.WARN, "guard", "stall incident budget exhausted");
            showStreamError(getString(R.string.err_flap), "STALL");
            return;
        }
        Guard.watchdog().onStall(SystemClock.elapsedRealtime(), cause); // health bookkeeping
        Guard.count("player.recovery.step" + recovery.incidents());
        switch (act) {
            case DOWNGRADE: {
                qualityDowngraded = true;
                Guard.log(Level.WARN, "guard", "stall/freeze #" + recovery.incidents()
                        + " -> lower video quality");
                Guard.alert(Level.WARN, getString(R.string.alert_downgrade));
                final int genD = playGen;
                h.post(new Runnable() { @Override public void run() {
                    if (genD == playGen) rebuildPlayer();
                } });
                break;
            }
            case RECONNECT: {
                Guard.log(Level.WARN, "guard", "stall/freeze #" + recovery.incidents()
                        + " -> reconnecting");
                Guard.alert(Level.WARN, getString(R.string.alert_reconnect));
                final int genRec = playGen;
                h.post(new Runnable() { @Override public void run() {
                    if (genRec == playGen) rebuildPlayer();
                } });
                break;
            }
            case FAILOVER:
                Guard.log(Level.WARN, "guard", "stall/freeze #" + recovery.incidents()
                        + " -> another source copy");
                if (!switchToAlternative()) {
                    showStreamError(getString(R.string.err_flap), "STALL");
                }
                break;
            default:
                showStreamError(getString(R.string.err_flap), "STALL");
                break;
        }
    }


    void rebuildPlayer() {
        if (player == null) return;
        resumePosMs = seekable() ? player.getCurrentPosition() : -1;
        releasePlayer();
        createPlayer();
        spinner.setVisibility(View.VISIBLE);
        beginGuard();
        rearmSleep();
        restartCurrent();
    }


    /**
     * Live panels often close the socket after a while: ExoPlayer then reports ENDED with no
     * error, which used to freeze the picture forever. Reconnect live streams; a VOD that
     * genuinely played to its end is left alone.
     */
    void onStreamEnded() {
        if (player == null) return;
        boolean vodFinished = false;
        try {
            long dur = player.getDuration();
            vodFinished = seekable() && dur > 0 && player.getCurrentPosition() >= dur - 2000;
        } catch (Throwable ignored) {
            // fall through: treat as live
        }
        if (vodFinished) {
            if ("series".equals(contentModeStr) && StoreSettings.settingInt("nextep", 0) == 0) {
                int next = findEpisode(pos, 1);
                if (next >= 0 && next != pos) {
                    Guard.log(Level.INFO, "player", "episode finished - next episode");
                    saveHistoryCurrent(true);
                    pos = next;
                    resumePosMs = -1;
                    startPlayback();
                }
            }
            return;
        }
        int healthMode = SettingsPolicy.healthBehaviour(StoreSettings.settingInt("healthbeh", 0));
        if (healthMode != SettingsPolicy.HEALTH_RETRY) {
            if (healthMode == SettingsPolicy.HEALTH_STOP && player != null)
                player.setPlayWhenReady(false);
            showStreamError(getString(R.string.err_transient), "ENDED");
            return;
        }
        streamEnds++;
        Guard.log(Level.WARN, "player", "live stream ended (panel closed it) - reconnect #" + streamEnds);
        if (streamEnds <= 6 && flap.allow(SystemClock.elapsedRealtime())) {
            status.setText(getString(R.string.player_retrying, Math.min(3, streamEnds)));
            status.setVisibility(View.VISIBLE);
            spinner.setVisibility(View.VISIBLE);
            cancelDelayed(retryTask);
            postDelayed(retryTask, 1000);
        } else {
            spinner.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
            if (errorText != null) errorText.setText(getString(R.string.err_flap) + "\nENDED");
            errorBox.setVisibility(View.VISIBLE);
            retryBtn.requestFocus();
        }
    }


    /** Ask-me resume: viewer chooses resume vs start over. */
    void showResumeAsk() {
        stopOldSource(); // dialog must not have the old channel playing under it
        spinner.setVisibility(View.GONE);
        long mins = resumeAskPosMs / 60_000L;
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.resume_ask_title)
                .setMessage(getString(R.string.resume_ask_msg, mins))
                .setPositiveButton(R.string.v_resume, (d, w) -> {
                    if (!resumeAskPending) return;
                    resumeAskPending = false;
                    resumePosMs = resumeAskPosMs;
                    spinner.setVisibility(View.VISIBLE);
                    restartCurrent();
                })
                .setNegativeButton(R.string.v_start, (d, w) -> {
                    if (!resumeAskPending) return;
                    resumeAskPending = false;
                    resumePosMs = -1;
                    spinner.setVisibility(View.VISIBLE);
                    restartCurrent();
                })
                .setCancelable(false)
                .show();
    }


    void onFail(PlaybackException error) {
        if (!currentGenMatches()) return; // stale item's error
        stableSinceMs = 0;
        bufferDeadlineAt = 0;
        cancelDelayed(stableResetTask);
        String playKey = currentPlayKey();
        if (playKey != null && !playKey.isEmpty()) triedUrls.add(playKey);
        String detail = error == null ? "" : error.getErrorCodeName();
        // v1.154: subtitle faults hide in the cause chain (legacy
        // decoding / x-subrip) under a generic decoding code.
        // Append cause class + subtitle-safe message markers only
        // (never URLs: HTTP causes can embed credentials).
        for (Throwable t = error == null ? null : error.getCause();
                t != null; t = t.getCause()) {
            detail += " " + t.getClass().getSimpleName();
            String m = t.getMessage();
            if (m != null && (m.contains("subrip") || m.contains("Legacy decoding")
                    || m.contains("media3-cues") || m.contains("subtitle")
                    || m.contains("Subtitle")))
                detail += " " + m;
        }
        Throwable c = error == null ? null : error.getCause();
        while (c != null && !(c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)) c = c.getCause();
        int httpCode = -1;
        if (c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
            httpCode = ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) c).responseCode;
            detail += " HTTP " + httpCode;
        }
        StreamErrors.Kind kind = StreamErrors.classify(httpCode, detail);
        Guard.log(Level.ERROR, "player", "playback failed: " + detail + " kind=" + kind);
        // Thin: report provider refusal so the 456 cooldown is
        // central across TV/phone/PC (contract /v1/play/report).
        if (httpCode > 0 && list != null && pos >= 0 && pos < list.size())
            ThinClient.reportRefusal(list.get(pos).url, httpCode);
        boolean channelUaPinned = list != null && pos >= 0
                && pos < list.size() && !list.get(pos).ua.isEmpty();
        // Recoverable-in-place failures are not measured as a dead
        // source yet: a 403 that the alternate UA fixes, or a broken
        // audio/text track that gets disabled, may still play.
        boolean uaRetryPending = StreamErrors.isUaRetryable(httpCode)
                && !uaFallback && !channelUaPinned;
        boolean trackDisablePending =
                (StreamErrors.isAudioTrackError(detail) && !audioTrackDisabled)
                || (StreamErrors.isTextTrackError(detail) && !textTrackDisabled);
        // One measured failure per incident, not per retry attempt:
        // retry-inflated counts made healthy sources read DEAD.
        if (retries == 0 && !uaFallback
                && !uaRetryPending && !trackDisablePending) {
            StoreHealth.recordHealth(playKey, false, true, false, 0);
            recordSourceHealth(false, true, false, 0);
        }
        int healthMode = SettingsPolicy.healthBehaviour(StoreSettings.settingInt("healthbeh", 0));
        if (healthMode != SettingsPolicy.HEALTH_RETRY) {
            // Alert-only / stop: no ladder, no UA retry, no failover.
            // Manual retry button stays available to the viewer.
            if (healthMode == SettingsPolicy.HEALTH_STOP && player != null)
                player.setPlayWhenReady(false);
            showStreamError(streamErrorMessage(kind, detail), detail);
            return;
        }
        // Broken audio/text renderer: disable that track type once
        // and keep playing the rest, instead of killing the stream.
        if (StreamErrors.isAudioTrackError(detail) && !audioTrackDisabled) {
            audioTrackDisabled = true;
            Guard.count("player.error.audioTrackDisabled");
            Guard.log(Level.WARN, "player",
                    "audio track error: disabling audio, video continues");
            rebuildPlayer();
            return;
        }
        if (StreamErrors.isTextTrackError(detail) && !textTrackDisabled) {
            // Subtitle layer only: never a server switch, never a
            // health verdict against the source. Drop external
            // subs so the rebuild cannot re-attach the broken file.
            textTrackDisabled = true;
            attachedSubs = null;
            pendingSubs = null;
            subFetchState = SubtitleFetcher.SUB_FAILED;
            Guard.count("player.error.textTrackDisabled");
            Guard.log(Level.WARN, "player",
                    "text track error: external subtitles dropped, playback continues");
            rebuildPlayer();
            return;
        }
        // HTTP 403 is often a panel rejecting our User-Agent: try the
        // alternate UA ONCE before treating it as permanent auth.
        if (uaRetryPending) {
            uaFallback = true;
            currentUa = UA_FALLBACK;
            Guard.count("player.error.uaRetry403");
            Guard.log(Level.WARN, "player",
                    "HTTP 403: retrying once with fallback User-Agent");
            rebuildPlayer();
            return;
        }
        // Container unknown on an extensionless stream URL: the
        // bytes may be an HLS playlist progressive sniffing cannot
        // read. One retry with an explicit HLS mime hint; if that
        // also fails, the honest container message shows (the
        // source likely sent an error page or unknown format).
        if (StreamErrors.isContainerUnknown(detail)
                && "stream".equals(lastStreamKind) && !hlsHintTried) {
            hlsHintTried = true;
            mimeHintOverride = androidx.media3.common.MimeTypes.APPLICATION_M3U8;
            Guard.count("player.error.containerHlsHintRetry");
            Guard.log(Level.WARN, "player",
                    "container unknown on extensionless stream: retrying once with HLS mime hint");
            rebuildPlayer();
            return;
        }
        if (StreamErrors.isDecoderInitFailed(detail)) {
            int stage = StreamErrors.decoderRecoveryStage(
                    decoderReleaseRetried, decoderLowerRetried);
            Guard.count("player.error.decoderInit.stage" + stage);
            Guard.log(Level.WARN, "player",
                    "decoder init failed, recovery stage " + stage + ": " + detail);
            if (stage == 1) {
                // Previous decoder may still hold the hardware during
                // a zap: release fully, brief pause, rebuild once.
                decoderReleaseRetried = true;
                status.setText(R.string.err_transient);
                status.setVisibility(View.VISIBLE);
                spinner.setVisibility(View.VISIBLE);
                releasePlayer();
                final int gen = playGen;
                postDelayed(new Runnable() {
                    @Override public void run() {
                        if (gen != playGen) return;
                        createPlayer();
                        beginGuard();
                        restartCurrent();
                    }
                }, 700);
                return;
            }
            if (stage == 2) {
                // Real limit may be resolution/profile: cap 1080p
                // (lower HLS variant / supported size) and rebuild.
                // Owner v1.145: AVC before HEVC from here on.
                decoderLowerRetried = true;
                decoderCap1080 = true;
                preferAvc = true;
                status.setText(R.string.err_transient);
                status.setVisibility(View.VISIBLE);
                spinner.setVisibility(View.VISIBLE);
                rebuildPlayer();
                return;
            }
            // Exhausted: fall through to permanent honest message.
        }
        if (StreamErrors.isPermanent(kind)) {
            // Zero retries of the same URL: it cannot heal (the one
            // 403 UA variant above already had its chance). Failover
            // to another copy or honest error.
            Guard.count("player.error.permanent");
            // Codec failure: fail over AVC-first (HEVC copies last);
            // DRM/container/manifest/audio/text keep the plain order.
            if (switchToAlternative(false,
                    StreamErrors.isCodecFailure(detail))) return;
            showStreamError(streamErrorMessage(kind, detail), detail);
            return;
        }
        if (kind == StreamErrors.Kind.LIMIT) {
            // 456/429/458/509 = connection limit (v1.110): retrying
            // the same account blindly only re-hits the limit and
            // keeps the slot busy. Fail over ONLY to a copy from a
            // different source; otherwise stop with the honest
            // limit message. Manual retry stays the viewer's choice.
            Guard.count("player.error.limit");
            // v1.150 circuit breaker per account: 60 s, repeat 5 min.
            String acct = ResourceGovernor.accountKey(playKey);
            ResourceGovernor.BREAKER.recordLimit(acct,
                    SystemClock.elapsedRealtime());
            if (switchToAlternative(true)) return;
            long waitS = ResourceGovernor.BREAKER.remainingMs(acct,
                    SystemClock.elapsedRealtime()) / 1000;
            showStreamError(getString(R.string.err_limit)
                    + (waitS > 0 ? " (" + waitS + "s)" : ""), detail);
            return;
        }
        // Transient: ladder 1/2/4/8/15s inside the flap budget.
        long d = StreamErrors.delayForAttempt(retries);
        if (d >= 0 && flap.allow(SystemClock.elapsedRealtime())) {
            retries++;
            status.setText(getString(R.string.err_transient) + " "
                    + getString(R.string.player_retrying, retries));
            status.setVisibility(View.VISIBLE);
            spinner.setVisibility(View.VISIBLE);
            cancelDelayed(retryTask);
            postDelayed(retryTask, d);
        } else if (d >= 0) {
            // Flap budget exhausted: stop looping, say so honestly.
            if (switchToAlternative()) return;
            showStreamError(getString(R.string.err_flap), detail);
        } else if (!uaFallback && list != null && pos >= 0 && pos < list.size()
                && list.get(pos).ua.isEmpty()) {
            uaFallback = true;
            currentUa = UA_FALLBACK;
            Guard.log(Level.WARN, "player", "retrying with fallback User-Agent after: " + detail);
            Guard.alert(Level.WARN, detail);
            rebuildPlayer();
        } else if (switchToAlternative()) {
            // switched to another source's copy of the same content
        } else {
            showStreamError(streamErrorMessage(kind, detail), detail);
        }
    }
}
