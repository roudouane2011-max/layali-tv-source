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
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.extractor.text.SubtitleParser;
import androidx.media3.extractor.text.UnknownSubtitlesExtractor;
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


    /** Begin an async resolve under the overall deadline.
     *  Returns the token the completion must still hold. */
    int beginAsyncStart(String marker) {
        asyncStartPending = true;
        asyncMarker = marker;
        armBufferDeadline();
        return ++asyncToken;
    }


    /** Per-title text-selector reset: a previous title's manual
     *  Off / override / disabled text type used to leak into every
     *  following title because the selector (and its parameters)
     *  survives zaps (audit 2026-12-27). The saved per-title
     *  choice and the global Off setting re-apply on top of this
     *  clean state via applySavedChoices / the disabled flag. */
    void resetTextSelectorForTitle() {
        if (trackSelector == null) return;
        DefaultTrackSelector.Parameters.Builder b = trackSelector.buildUponParameters();
        b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        b.setPreferredTextLanguages(PlayerFormats.preferredSubLangs());
        b.setSelectUndeterminedTextLanguage(true);
        b.setIgnoredTextSelectionFlags(0);
        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,
                StoreSettings.settingInt("sublang", 0) == 3 || textTrackDisabled);
        trackSelector.setParameters(b.build());
    }


    /**
     * Build the media source for a stream URL plus its external
     * subtitles. Isolation instead of deletion (audit 2026-12-27):
     * a subtitle whose host differs from the stream host (most
     * Stremio-addon subtitles) used to be dropped silently because
     * the media factory carries the channel Cookie/Referer. Now
     * EVERY external subtitle is fetched through its own clean
     * factory — generic UA, no Referer, no Cookie — merged beside
     * the main source, so cross-host subtitles work and channel
     * credentials never leave for another host. A dead subtitle
     * URL is end-of-stream for that track only, never a playback
     * error.
     */
    MediaSource buildSource(String url, java.util.List<SubtitleFetcher.Sub> subs) {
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
        OkHttpDataSource.Factory http = SharedHttp.channel(ch.ua.isEmpty() ? currentUa : ch.ua)
                .setDefaultRequestProperties(headers);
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
        MediaSource main = SharedHttp.mediaFactory(http)
                .createMediaSource(mb.build());
        if (subs == null || subs.isEmpty()) return main;
        // Clean subtitle factory: no channel headers at all.
        // DefaultDataSource also serves file:// (disk cache) and
        // content:// subtitles, which the HTTP factory cannot.
        DefaultHttpDataSource.Factory cleanHttp = new DefaultHttpDataSource.Factory()
                .setUserAgent(UA_DEFAULT)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000)
                .setReadTimeoutMs(10000);
        DefaultDataSource.Factory clean =
                new DefaultDataSource.Factory(this, cleanHttp);
        java.util.List<MediaSource> parts = new java.util.ArrayList<>();
        parts.add(main);
        for (int i = 0; i < subs.size(); i++) {
            SubtitleFetcher.Sub sb = subs.get(i);
            String lang = SubtitleFetcher.normLang(sb.lang);
            MediaItem.SubtitleConfiguration cfg =
                    new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sb.url))
                            .setLanguage(lang.isEmpty() ? "und" : lang)
                            .setLabel(SubtitleFetcher.langLabel(lang)
                                    + " (\u062e\u0627\u0631\u062c\u064a\u0629)")
                            .setMimeType(SubtitleFetcher.mimeFor(sb.url))
                            .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
                            // Highest-priority language (Arabic first
                            // in auto) is the default external track.
                            .setSelectionFlags(i == 0
                                    ? C.SELECTION_FLAG_DEFAULT : 0)
                            .build();
            // v1.154: SingleSampleMediaSource feeds raw SRT/VTT to
            // TextRenderer, which Media3 >=1.4 rejects ("Legacy
            // decoding is disabled ... expected x-media3-cues") and
            // the whole film died in a loop (25 field errors).
            // ProgressiveMediaSource + SubtitleExtractor parses the
            // file during extraction into cues, the supported path.
            // A dead subtitle URL must never kill playback: no
            // retries, and onFail classifies text errors separately.
            final Format subFormat = new Format.Builder()
                    .setSampleMimeType(cfg.mimeType)
                    .setLanguage(cfg.language)
                    .setSelectionFlags(cfg.selectionFlags)
                    .setRoleFlags(cfg.roleFlags)
                    .setLabel(cfg.label)
                    .setId(cfg.id)
                    .build();
            SubtitleParser.Factory parserFactory =
                    SubtitleParser.Factory.DEFAULT;
            ExtractorsFactory subExtractors = () ->
                    new androidx.media3.extractor.Extractor[]{
                            parserFactory.supportsFormat(subFormat)
                                    ? new SubtitleExtractor(
                                            parserFactory.create(subFormat),
                                            subFormat)
                                    : new UnknownSubtitlesExtractor(subFormat)};
            ProgressiveMediaSource.Factory subFactory =
                    new ProgressiveMediaSource.Factory(clean, subExtractors);
            subFactory.setLoadErrorHandlingPolicy(
                    new DefaultLoadErrorHandlingPolicy() {
                        @Override public long getRetryDelayMsFor(
                                LoadErrorHandlingPolicy.LoadErrorInfo info) {
                            return C.TIME_UNSET; // subtitle: never retry
                        }
                    });
            parts.add(subFactory.createMediaSource(
                    MediaItem.fromUri(cfg.uri)));
        }
        return new MergingMediaSource(
                parts.toArray(new MediaSource[0]));
    }


    void startWithUrl(String url) {
        if (player == null) return;
        // Subtitles that arrived with the stream (Stremio) or from
        // an earlier fetch of this same title ride the first start;
        // anything still in flight attaches late instead of
        // delaying playback.
        if (pendingSubs != null && !pendingSubs.isEmpty()) {
            attachedSubs = SubtitleFetcher.mergeSubs(attachedSubs,
                    pendingSubs, PlayerFormats.preferredSubLangs());
            if (subFetchState != SubtitleFetcher.SUB_SEARCHING) {
                subFetchState = SubtitleFetcher.SUB_ATTACHED;
            }
            pendingSubs = null;
        }
        MediaSource source = buildSource(url, attachedSubs);
        currentStreamUrl = url;
        firstFrameSeen = false;
        tracksKnown = false;
        hasVideoTrack = false;
        // Overall deadline: if resolve already armed it for this
        // generation, buffering continues under the SAME budget;
        // only a direct start arms it here.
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


    /**
     * Late attach: subtitles that arrive after playback already
     * started are merged into the playing item at the current
     * position (one re-prepare, play state preserved) instead of
     * being discarded by the old 3 s probe cap. A manual subtitle
     * choice for this title (specific track or Off) is never
     * overridden; without one, any auto-pick override is cleared
     * so the selector/fallback re-picks with the new tracks
     * present — Arabic external beats an embedded fallback.
     * Returns true when new subtitles were merged.
     */
    boolean attachLateSubs(java.util.List<SubtitleFetcher.Sub> incoming,
                           String titleKey) {
        if (incoming == null || incoming.isEmpty()) return false;
        if (titleKey == null || !titleKey.equals(subTitleKey)) return false;
        if (list == null || pos < 0 || pos >= list.size()
                || !titleKey.equals(list.get(pos).key())) return false;
        java.util.List<SubtitleFetcher.Sub> merged =
                SubtitleFetcher.mergeSubs(attachedSubs, incoming,
                        PlayerFormats.preferredSubLangs());
        boolean grew = attachedSubs == null
                || merged.size() > attachedSubs.size();
        attachedSubs = merged;
        subFetchState = SubtitleFetcher.SUB_ATTACHED;
        if (!grew) return false;
        Guard.log(Level.INFO, "player", "late subtitle attach: "
                + SubtitleFetcher.langsLabel(merged));
        if (player == null || currentStreamUrl == null
                || !currentGenMatches()) {
            // Not playing this item right now (stopped / resolving /
            // error): the next startWithUrl merges attachedSubs.
            return true;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
            return true; // stored for the next start/retry
        }
        String saved = StoreTracks.trackChoice(titleKey, C.TRACK_TYPE_TEXT);
        if (saved.isEmpty() && trackSelector != null) {
            // No manual choice: drop any auto-pick override so the
            // new (Arabic-first) tracks can win selection.
            DefaultTrackSelector.Parameters.Builder b =
                    trackSelector.buildUponParameters();
            b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
            trackSelector.setParameters(b.build());
            textChoiceDone = false;
        }
        long positionMs = Math.max(0, player.getCurrentPosition());
        boolean wasPlaying = player.getPlayWhenReady();
        MediaSource source = buildSource(currentStreamUrl, attachedSubs);
        // No first-frame reset: this title already proved itself;
        // a rebuffer here must not recount. If the first frame has
        // not landed yet and the start deadline is armed, give the
        // re-prepare its own budget instead of failing over on
        // time the subtitle fetch consumed.
        if (!firstFrameSeen && bufferDeadlineAt != 0
                && bufferDeadlineGen == playGen) {
            bufferDeadlineAt = SystemClock.elapsedRealtime()
                    + BUFFER_TIMEOUT_MS;
        }
        if (positionMs > 0) player.setMediaSource(source, positionMs);
        else player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(wasPlaying);
        if (trackPanel != null
                && trackPanel.getVisibility() == View.VISIBLE
                && currentTrackType == C.TRACK_TYPE_TEXT) {
            showTracks(C.TRACK_TYPE_TEXT); // refresh rows + status
        }
        return true;
    }


    /**
     * Background external-subtitle fetch for the current VOD title:
     * sidecar probe, then OpenSubtitles, then SubDL — playback is
     * already running and never waits. An Arabic partial attaches
     * as soon as it lands; non-Arabic partials wait for the final
     * result so the viewer pays at most one extra re-prepare for
     * them. Once per title unless forced from the panel.
     */
    void fetchExternalSubs(boolean force, boolean includeSidecar,
                           String sidecarUrl) {
        if ("live".equals(contentModeStr)) return;
        if (StoreSettings.settingInt("sublang", 0) == 3) return;
        if (list == null || pos < 0 || pos >= list.size()) return;
        final Channel ch = list.get(pos);
        final String titleKey = ch.key();
        if (!titleKey.equals(subTitleKey)) return;
        if (titleKey.equals(subFetchInFlightKey)) return;
        String[] prio = PlayerFormats.preferredSubLangs();
        String topLang = prio.length > 0 ? prio[0] : "ar";
        if (!force && subFetchAttempted) return;
        if (!force && SubtitleFetcher.hasLang(attachedSubs, topLang)) {
            subFetchState = SubtitleFetcher.SUB_ATTACHED;
            return; // top language already here (e.g. Stremio)
        }
        subFetchAttempted = true;
        subFetchInFlightKey = titleKey;
        subFetchState = SubtitleFetcher.SUB_SEARCHING;
        final String name = ch.name;
        final String group = ch.group;
        final boolean sidecar = includeSidecar && sidecarUrl != null
                && (sidecarUrl.startsWith("http://")
                        || sidecarUrl.startsWith("https://"));
        new Thread(() -> {
            java.util.List<SubtitleFetcher.Sub> found =
                    new java.util.ArrayList<>();
            boolean failed = false;
            try {
                if (sidecar) {
                    found.addAll(SubtitleFetcher.probeSidecars(
                            sidecarUrl, prio));
                    if (!found.isEmpty()) {
                        final java.util.List<SubtitleFetcher.Sub> partial =
                                new java.util.ArrayList<>(found);
                        h.post(() -> onExternalSubs(partial, false,
                                titleKey, topLang));
                    }
                }
                if (!SubtitleFetcher.hasLang(found, topLang)
                        || !hasAllLangs(found, prio)) {
                    final java.util.List<SubtitleFetcher.Sub> base =
                            new java.util.ArrayList<>(found);
                    SubsHub.fetchStaged(getApplicationContext(), name,
                            group, prio, (subs, done) -> {
                                java.util.List<SubtitleFetcher.Sub> all =
                                        SubtitleFetcher.mergeSubs(base, subs,
                                                prio);
                                h.post(() -> onExternalSubs(all, done,
                                        titleKey, topLang));
                            });
                } else {
                    final java.util.List<SubtitleFetcher.Sub> all =
                            new java.util.ArrayList<>(found);
                    h.post(() -> onExternalSubs(all, true, titleKey,
                            topLang));
                }
            } catch (Exception e) {
                failed = true;
                Guard.log(Level.WARN, "player",
                        "subtitle fetch failed: "
                                + e.getClass().getSimpleName());
            }
            if (failed) {
                h.post(() -> onExternalSubs(null, true, titleKey,
                        topLang));
            }
        }).start();
    }


    private static boolean hasAllLangs(java.util.List<SubtitleFetcher.Sub> subs,
                                       String[] prio) {
        for (String l : prio) {
            if (!SubtitleFetcher.hasLang(subs, l)) return false;
        }
        return true;
    }


    /** Fetch result on the main thread. Partial results attach
     *  only when they bring the top language; the final result
     *  always attaches what it has and settles the panel state
     *  (attached / none / no keys / failed — never silent). */
    void onExternalSubs(java.util.List<SubtitleFetcher.Sub> subs,
                        boolean done, String titleKey, String topLang) {
        if (titleKey == null || !titleKey.equals(subTitleKey)) {
            if (titleKey != null && titleKey.equals(subFetchInFlightKey)) {
                subFetchInFlightKey = null;
            }
            return; // viewer moved to another title
        }
        if (!done) {
            if (subs != null
                    && SubtitleFetcher.hasLang(subs, topLang)
                    && !SubtitleFetcher.hasLang(attachedSubs, topLang)) {
                attachLateSubs(subs, titleKey);
                subFetchState = SubtitleFetcher.SUB_SEARCHING;
            }
            return;
        }
        subFetchInFlightKey = null;
        if (subs == null) {
            subFetchState = (attachedSubs != null && !attachedSubs.isEmpty())
                    ? SubtitleFetcher.SUB_ATTACHED
                    : SubtitleFetcher.SUB_FAILED;
        } else if (!subs.isEmpty()) {
            attachLateSubs(subs, titleKey);
            // v1.150 broker honesty: files exist but none Arabic is
            // stated, never silently substituted (owner decision).
            boolean anyArabic = false;
            for (SubtitleFetcher.Sub sub : subs)
                if (sub != null && "ar".equals(
                        SubtitleFetcher.normLang(sub.lang))) anyArabic = true;
            subFetchState = ResourceGovernor.subtitleState(true, true, anyArabic)
                    == ResourceGovernor.SubState.NO_ARABIC
                    ? SubtitleFetcher.SUB_NO_ARABIC
                    : SubtitleFetcher.SUB_ATTACHED;
        } else if (attachedSubs != null && !attachedSubs.isEmpty()) {
            subFetchState = SubtitleFetcher.SUB_ATTACHED;
        } else {
            subFetchState = SubsHub.anyConfigured()
                    ? SubtitleFetcher.SUB_NONE
                    : SubtitleFetcher.SUB_NO_KEYS;
        }
        // The undetermined/DEFAULT auto-pick was deferred while
        // searching; settle it now with whatever tracks exist.
        if (player != null && currentGenMatches()) {
            applySavedChoices(player.getCurrentTracks());
        }
        if (trackPanel != null
                && trackPanel.getVisibility() == View.VISIBLE
                && currentTrackType == C.TRACK_TYPE_TEXT) {
            showTracks(C.TRACK_TYPE_TEXT);
        }
    }

    /** Subtitle-panel status line: global Off, live, a text-track
     *  error, or the external-fetch state — always visible. */
    String subPanelStatusText() {
        if (StoreSettings.settingInt("sublang", 0) == 3) {
            return "\u0627\u0644\u062a\u0631\u062c\u0645\u0629 \u0645\u062a\u0648\u0642\u0641\u0629 \u0645\u0646 \u0627\u0644\u0625\u0639\u062f\u0627\u062f\u0627\u062a";
        }
        if ("live".equals(contentModeStr)) {
            return "\u0628\u062b \u0645\u0628\u0627\u0634\u0631: \u0644\u0627 \u0628\u062d\u062b \u062e\u0627\u0631\u062c\u064a \u2014 \u0627\u0644\u0645\u062f\u0645\u062c\u0629 \u0641\u0642\u0637 \u0625\u0646 \u0648\u064f\u062c\u062f\u062a";
        }
        if (textTrackDisabled) {
            return "\u0623\u064f\u0648\u0642\u0641\u062a \u0627\u0644\u062a\u0631\u062c\u0645\u0629 \u0628\u0639\u062f \u062e\u0637\u0623 \u0641\u064a \u0645\u0633\u0627\u0631 \u0627\u0644\u0646\u0635 \u2014 \u0627\u062e\u062a\u0631 \u0645\u0633\u0627\u0631\u064b\u0627 \u0644\u0625\u0639\u0627\u062f\u0629 \u0627\u0644\u062a\u0641\u0639\u064a\u0644";
        }
        return SubtitleFetcher.subStatusText(subFetchState,
                SubtitleFetcher.langsLabel(attachedSubs));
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
        if (type == C.TRACK_TYPE_TEXT) {
            // Visible fetch state: searching / attached / none /
            // no keys / failed used to be indistinguishable silence.
            TextView statusRow = Theme.text(this, subPanelStatusText(),
                    14, Theme.MUTED, false);
            statusRow.setPadding(dp(12), dp(10), dp(12), dp(2));
            trackList.addView(statusRow);
        }
        TextView first = null;
        if (type == C.TRACK_TYPE_AUDIO || type == C.TRACK_TYPE_VIDEO) {
            first = addTrackRow(getString(R.string.tracks_auto), !hasOverrideOfType(type), new View.OnClickListener() {
                @Override public void onClick(View v) { applyTrackChoice(type, null, -1); }
            });
        } else {
            // Auto (Arabic-first) then Off; focus starts on Auto,
            // not on the row that kills subtitles with one OK.
            first = addTrackRow(getString(R.string.tracks_auto),
                    !textDisabled && !hasOverrideOfType(type),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { applyTrackChoice(type, null, -1); }
                    });
            addTrackRow(getString(R.string.tracks_off), textDisabled, new View.OnClickListener() {
                @Override public void onClick(View v) { applyTrackChoice(type, null, -2); }
            });
        }
        int count = 0;
        // v1.146: every subtitle file is listed (Arabic first), even
        // one the renderer marks unsupported — hiding it left the
        // viewer with a single choice among many files.
        java.util.List<Tracks.Group> orderedGroups =
                new java.util.ArrayList<>(player.getCurrentTracks().getGroups());
        if (type == C.TRACK_TYPE_TEXT) {
            final String[] prio0 = PlayerFormats.preferredSubLangs();
            orderedGroups.sort((a, b) -> {
                int pa = a.length > 0 ? SubtitleFetcher.prioIndex(prio0,
                        a.getTrackFormat(0).language) : 99;
                int pb = b.length > 0 ? SubtitleFetcher.prioIndex(prio0,
                        b.getTrackFormat(0).language) : 99;
                return Integer.compare(pa, pb);
            });
        }
        for (final Tracks.Group g : orderedGroups) {
            if (g.getType() != type) continue;
            if (type != C.TRACK_TYPE_TEXT && !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (type != C.TRACK_TYPE_TEXT && !g.isTrackSupported(i)) continue;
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
        if (type == C.TRACK_TYPE_TEXT
                && !"live".equals(contentModeStr)
                && StoreSettings.settingInt("sublang", 0) != 3
                && subFetchState != SubtitleFetcher.SUB_SEARCHING) {
            // Explicit re-search (the automatic fetch runs once
            // per title): after adding keys, or a transient failure.
            addTrackRow("\u0625\u0639\u0627\u062f\u0629 \u0627\u0644\u0628\u062d\u062b \u0639\u0646 \u062a\u0631\u062c\u0645\u0629 \u062e\u0627\u0631\u062c\u064a\u0629",
                    false, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            fetchExternalSubs(true, true, currentStreamUrl);
                            showTracks(C.TRACK_TYPE_TEXT);
                        }
                    });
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
            if (type == C.TRACK_TYPE_TEXT) {
                // Auto means auto: re-enable text (this used to
                // disable it) and clear any saved manual choice.
                textTrackDisabled = false;
                b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,
                        StoreSettings.settingInt("sublang", 0) == 3);
                b.setPreferredTextLanguages(PlayerFormats.preferredSubLangs());
                b.setSelectUndeterminedTextLanguage(true);
                b.setIgnoredTextSelectionFlags(0);
            }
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
        else if (type == C.TRACK_TYPE_TEXT && index == -1) {
            // Auto: erase the saved manual choice and re-pick now.
            if (list != null && pos >= 0 && pos < list.size()) {
                StoreTracks.saveTrackChoice(list.get(pos).key(), type, "");
            }
            textChoiceDone = false;
            if (player != null) applySavedChoices(player.getCurrentTracks());
        }
        else if (type == C.TRACK_TYPE_TEXT) textChoiceDone = true;
        else if (type == C.TRACK_TYPE_VIDEO) videoChoiceDone = true;
        Guard.log(Level.INFO, "player", "track choice type=" + type + " index=" + index + " desc=" + descriptor);
        closeOpenPanel();
    }


    /**
     * Scored fallback when the selector selected no text track:
     * preferred language (ara normalized to ar) first, then
     * undetermined, then a foreign DEFAULT, then a sole track.
     * Never fights a manual choice — callers only reach here with
     * no saved descriptor, and a late attach clears this override
     * again. Returns true when a track was picked.
     */
    boolean autoPickTextTrack(Tracks tracks) {
        if (trackSelector == null || tracks == null) return false;
        if (trackSelector.getParameters().disabledTrackTypes
                .contains(C.TRACK_TYPE_TEXT)) return false;
        int total = 0;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                if (g.isTrackSelected(i)) return true; // selector did its job
                total++;
            }
        }
        if (total == 0) return false;
        String[] prio = PlayerFormats.preferredSubLangs();
        boolean searching = subFetchState == SubtitleFetcher.SUB_SEARCHING;
        int minScore = searching
                ? 1000 - Math.max(0, prio.length - 1) * 100 : 0;
        Tracks.Group bestGroup = null;
        int bestIndex = -1;
        int bestScore = -1;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                int score = SubtitleFetcher.textTrackScore(f.language,
                        prio,
                        (f.selectionFlags & C.SELECTION_FLAG_DEFAULT) != 0,
                        (f.selectionFlags & C.SELECTION_FLAG_FORCED) != 0,
                        total == 1);
                if (score > bestScore) {
                    bestScore = score;
                    bestGroup = g;
                    bestIndex = i;
                }
            }
        }
        if (bestGroup == null || bestScore < minScore) return false;
        DefaultTrackSelector.Parameters.Builder b =
                trackSelector.buildUponParameters();
        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        b.setOverrideForType(new TrackSelectionOverride(
                bestGroup.getMediaTrackGroup(), bestIndex));
        trackSelector.setParameters(b.build());
        Guard.log(Level.INFO, "player",
                "subtitle auto-pick score=" + bestScore);
        return true;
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
                    // No saved choice: the selector auto-picks by
                    // preferred language; when it picked nothing
                    // (undetermined language, no DEFAULT flag),
                    // fall back to the scored auto-pick. While an
                    // external fetch is still searching, only a
                    // preferred-language track is picked now — an
                    // undetermined/foreign fallback waits so a late
                    // Arabic subtitle is not blocked by it.
                    if (autoPickTextTrack(tracks)) {
                        textChoiceDone = true;
                    } else if (tracks.containsType(C.TRACK_TYPE_TEXT)
                            && subFetchState != SubtitleFetcher.SUB_SEARCHING) {
                        textChoiceDone = true;
                    }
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
            // AUDIT-2: was `new Thread(...).start()` per save — one OS thread
            // per channel switch, and writes could land out of order. The
            // shared FIFO worker in StoreHistory fixes both.
            StoreHistory.saveDeferred(e, true);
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
