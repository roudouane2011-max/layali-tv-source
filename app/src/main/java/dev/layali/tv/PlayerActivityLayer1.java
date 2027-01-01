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
abstract class PlayerActivityLayer1 extends LayaliActivity {
    /** Playback owns PLAY/PAUSE/STOP here; the base rule must not fire. */
    @Override protected boolean handlesMediaKeys() { return false; }


    @Override protected boolean recreateOnLanguageChange() { return false; }

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    // Transient retry ladder 1/2/4/8/15s + flap budget (StreamErrors, Siro rules).
    static final String UA_DEFAULT = "ITPV/1.0 (Android; Media3)";

    // Some panels reject unknown User-Agents with HTTP 403; retry once with a ubiquitous one.
    static final String UA_FALLBACK = "VLC/3.0.20 LibVLC/3.0.20";


    final Handler h = new Handler(Looper.getMainLooper());


    List<Channel> list;

    int pos;

    ExoPlayer player;

    PlayerGuard pg;

    PlayerView pv;

    View infoBar, controls, errorBox, spinner, trackPanel, guidePanel, playerSettingsPanel;

    RecyclerView channelsPanel;

    PlayerChannelsAdapter channelsAdapter;

    /** Channel list container (filter chips + lazy rows), shown/hidden as one panel. */
    View channelsWrap;

    LinearLayout channelsHeader;

    int channelsTab = ChannelPanelPolicy.TAB_ALL;

    String channelsCategory = "";

    final List<Integer> channelShown = new ArrayList<>();

    final List<Integer> prevChannels = new ArrayList<>();

    /** Smart recovery ladder for stalls/freezes + quality downgrade flag. */
    final RecoveryPolicy recovery = new RecoveryPolicy();

    boolean qualityDowngraded;

    /** Channels unlocked with the profile PIN in this player session. */
    final Set<String> unlockedChannels = new HashSet<>();

    TextView zapView;

    LinearLayout seekRow, centerRow;

    LinearLayout playerSettingsList;

    float playbackSpeed = 1f;

    TextView title, sub, status, retryBtn, hud, errorText, epgView;

    ImageView favBtn, nextBtn;

    ProgressBar epgBar;

    ImageView prevPill, guidePill, channelsPill;
    ImageView subsPill, settingsPill;
    /** Control that opened the current panel; focus returns to it
     *  on close (TV remote, focus audit 2026-12-24). */
    View panelOpener;

    TextView timeText;

    ImageView centerPlayImg;

    android.widget.SeekBar seekBar;

    boolean seekDragging;

    int screenMode;

    int tickCount;

    boolean chromeBad;

    /** "live" | "movies" | "series" — decides which controls/behaviour this player shows. */
    String contentModeStr = "live";

    LinearLayout trackList, guideList;

    String lastEpgText = "";

    DefaultTrackSelector trackSelector;

    DefaultBandwidthMeter bandwidthMeter;

    long lastAbrAt;

    boolean audioChoiceDone, textChoiceDone, videoChoiceDone;

    int currentTrackType = -1;

    String currentUa = UA_DEFAULT;

    boolean uaFallback;

    // Container-unknown recovery: an extensionless URL serving an
    // HLS playlist fails progressive sniffing; retry ONCE with an
    // explicit HLS mime hint before declaring the container unknown.
    boolean hlsHintTried;

    // Decoder-init staged recovery (v1.111): release-retry, then
    // 1080p cap, then honest codec message. Reset per item.
    boolean decoderReleaseRetried, decoderLowerRetried;

    boolean decoderCap1080;

    // Codec failover (owner v1.145): after decoder stage 2 (or a
    // codec failure that fails over), AVC/H264 is preferred over
    // HEVC in track selection. Reset per item, kept across copies.
    boolean preferAvc;

    String mimeHintOverride;

    String lastStreamKind = "";

    AlertBar alerts;

    String subBase = "";

    boolean hudOn;

    int sleepMin;

    long sleepDeadlineMs;

    boolean sleepDefaultArmed;

    boolean resumeAskPending;

    long resumeAskPosMs;

    android.media.audiofx.DynamicsProcessing dynamics;

    android.media.audiofx.LoudnessEnhancer loudness;

    final Runnable sleepTask = new Runnable() {
        @Override public void run() {
            if (!SleepPolicy.expired(sleepDeadlineMs, System.currentTimeMillis())) {
                rearmSleep(); // fired early (re-post races): stay armed
                return;
            }
            sleepMin = 0;
            sleepDeadlineMs = 0;
            if (player != null) player.setPlayWhenReady(false);
            Toast.makeText(((PlayerActivity) PlayerActivityLayer1.this), R.string.sleep_done, Toast.LENGTH_LONG).show();
            finish();
        }
    };

    int retries;

    int streamEnds;

    String zapBuffer = "";

    long zapLastAt;

    final StreamErrors.FlapBudget flap = new StreamErrors.FlapBudget();

    long stableSinceMs;

    long resumePosMs = -1;

    String forcedUrl;

    /** The copy forcedUrl belongs to (auto-best / manual / failover):
     *  its UA/Referer/Cookie must travel with the URL, not the opened
     *  copy's headers. Null for catch-up/resolved URLs. */
    Channel forcedChannel;

    /** Manual playback-server pick (owner decision 2026-12-24): URL
     *  chosen in player settings for manualServerKey's title only;
     *  null = automatic best. Cleared when the title changes. */
    String manualServerUrl;

    /** Ask-before-switch dialog is up (owner 2027-01-01). */
    boolean switchAskPending;
    String manualServerKey;

    /** Position to keep across a manual server switch (VOD). */
    long manualSwitchResumeMs = -1;

    java.util.List<SubtitleFetcher.Sub> pendingSubs;

    /** External subtitles already merged into the current title's
     *  source (sidecar / OpenSubtitles / SubDL / Stremio addon).
     *  Playback starts immediately and late arrivals are attached
     *  to the playing item (audit 2026-12-27); the list survives
     *  failover/rebuild of the SAME title and is cleared when the
     *  title changes. */
    java.util.List<SubtitleFetcher.Sub> attachedSubs;

    /** Channel key attachedSubs / subFetchState belong to. */
    String subTitleKey = "";

    /** SubtitleFetcher.SUB_* state shown in the subtitle panel. */
    int subFetchState = SubtitleFetcher.SUB_IDLE;

    /** One external fetch per title per player session (retries
     *  and rebuilds must not re-hammer the providers); the panel
     *  offers an explicit re-search that forces a new fetch. */
    boolean subFetchAttempted;

    /** Title key whose external fetch is currently in flight. */
    String subFetchInFlightKey;

    /** Stream URL of the item currently set on the player. */
    String currentStreamUrl;

    final Set<String> triedUrls = new HashSet<>();

    long playbackStartedAt;

    boolean successRecorded;

    /** Playback generation: incremented on every zap/start/stop.
     *  Async resolve/subtitle results capture it and are discarded
     *  when stale, so a slow resolve for the previous channel can
     *  never hijack the channel the viewer already zapped to. */
    int playGen;

    /** Silent-buffering / first-frame deadline (~20 s): a stream
     *  that buffers forever without an error must fail over or show
     *  a classified error, never spin infinitely. Checked in tick(). */
    static final long BUFFER_TIMEOUT_MS = 20_000L;

    long bufferDeadlineAt;

    int bufferDeadlineGen = -1;

    /** Async start (stalker/stremio resolve) in flight for the
     *  current generation. The buffer deadline is armed BEFORE
     *  the thread starts and is NOT re-armed by startWithUrl, so
     *  resolve + buffering share one overall ~20 s deadline
     *  instead of stacking two. While pending the player is
     *  stopped (IDLE, playWhenReady false) by design, so
     *  checkBufferTimeout must not treat IDLE / paused as
     *  "clear/extend the deadline" in this state. External
     *  subtitles no longer gate the start at all: playback begins
     *  immediately and they attach late (fetchExternalSubs). */
    boolean asyncStartPending;

    String asyncMarker;

    /** Token per async start: zap/stop bump it, so a late resolve
     *  result for a start that was abandoned is discarded even
     *  when playGen itself did not change. */
    int asyncToken;

    boolean firstFrameSeen;

    boolean tracksKnown;

    boolean hasVideoTrack;

    /** One-shot per channel/copy: a broken audio/text renderer is
     *  disabled and playback continues without it. */
    boolean audioTrackDisabled;

    boolean textTrackDisabled;


    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            Guard.count("app.trimMemory");
            Guard.log(Level.WARN, "app", "system asked to trim memory (level " + level + ")");
        }
    }


    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }


    // ------------------------------------------------------------------ UI

    int dp(float v) { return Theme.dp(this, v); }


    /** Floating player symbol: white glyph, no fill/frame; gold only when focused. */
    ImageView playerSymbol(int drawableRes, String desc) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(drawableRes);
        iv.setContentDescription(desc);
        iv.setColorFilter(Color.WHITE);
        int size = UiAdaptive.isTV(this) ? 30 : 26;
        int pad = dp(10);
        iv.setPadding(pad, pad, pad, pad);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(size + 20), dp(size + 20)));
        iv.setFocusable(true);
        iv.setClickable(true);
        iv.setOnFocusChangeListener((v, has) -> {
            iv.setColorFilter(has ? Theme.ACCENT : Color.WHITE);
            iv.animate().cancel();
            iv.animate().scaleX(has ? Theme.FOCUS_SCALE : 1f).scaleY(has ? Theme.FOCUS_SCALE : 1f).setDuration(Theme.FOCUS_MS).start();
        });
        return iv;
    }


    /** Floating transport symbol: NO yellow fill, no disc, no frame (owner
     *  rule) — white glyph, gold only while focused. */
    ImageView centerIconButton(int drawableRes, int sizeDp, boolean accent) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(drawableRes);
        iv.setColorFilter(Color.WHITE);
        int pad = dp(accent ? 22 : 15);
        iv.setPadding(pad, pad, pad, pad);
        iv.setBackground(null);
        iv.setFocusable(true);
        iv.setClickable(true);
        iv.setOnFocusChangeListener((v, has) -> {
            iv.setColorFilter(has ? Theme.ACCENT : Color.WHITE);
            iv.animate().cancel();
            iv.animate().scaleX(has ? Theme.FOCUS_SCALE : 1f).scaleY(has ? Theme.FOCUS_SCALE : 1f).setDuration(Theme.FOCUS_MS).start();
        });
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return iv;
    }


    void updateCenterPlay() {
        if (centerPlayImg != null && player != null) {
            centerPlayImg.setImageResource(player.getPlayWhenReady() ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }


    LinearLayout.LayoutParams margin(int start) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.setMarginStart(start);
        return p;
    }


    void toggleHud() {
        hudOn = !hudOn;
        hud.setVisibility(hudOn ? View.VISIBLE : View.GONE);
        if (hudOn && pg != null) hud.setText(pg.hud());
    }


    void updateFav() {
        boolean f = StoreFavourites.isFav(list.get(pos));
        if (favBtn != null && !favBtn.isFocused())
            favBtn.setColorFilter(f ? Theme.ACCENT : Color.WHITE);
    }


    // ------------------------------------------------------------------ picture-in-picture

    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (player != null && player.isPlaying() && !UiAdaptive.isTV(this)
                && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            try {
                enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(new android.util.Rational(16, 9))
                        .build());
            } catch (Exception ignored) { Guard.ignored("player", ignored); }
        }
    }


    /** (Re)arm the sleep timer from its stored deadline. Safe to
     *  call repeatedly: removes any pending post first. An already
     *  expired deadline fires immediately instead of being lost. */
    void rearmSleep() {
        cancelDelayed(sleepTask);
        if (sleepDeadlineMs <= 0) return;
        long remain = sleepDeadlineMs - System.currentTimeMillis();
        postDelayed(sleepTask, Math.max(0L, remain));
    }


    /** Stop the old source before an async resolve/probe or the
     *  resume dialog, so the previous channel does not keep playing
     *  (audio included) underneath the spinner/dialog. */
    void stopOldSource() {
        if (player == null) return;
        try {
            player.setPlayWhenReady(false);
            player.stop();
        } catch (Throwable ignored) { Guard.ignored("player", ignored); }
    }


    void beginGuard() {
        if (pg != null) pg.begin(list.get(pos).name, PlayerFormats.kindOf(list.get(pos).url));
    }



    /** Seek bar / center transport follow the chrome: visible only while controls or info show. */
    void syncChromeVisibility() {
        boolean live = "live".equals(contentModeStr);
        boolean chrome = (controls != null && controls.getVisibility() == View.VISIBLE)
                || (infoBar != null && infoBar.getVisibility() == View.VISIBLE);
        boolean ctlVis = controls != null && controls.getVisibility() == View.VISIBLE;
        if (seekRow != null) seekRow.setVisibility(!live && chrome ? View.VISIBLE : View.GONE);
        if (centerRow != null) centerRow.setVisibility(!live && ctlVis ? View.VISIBLE : View.GONE);
    }


    /** 0=Fit (whole frame, bars), 1=Fill (crop to fill), 2=Stretch (distort to fill). */
    void applyScreenMode(int mode) {
        screenMode = mode;
        if (pv == null) return;
        int rm = mode == 1 ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : mode == 2 ? AspectRatioFrameLayout.RESIZE_MODE_FILL
                : AspectRatioFrameLayout.RESIZE_MODE_FIT;
        pv.setResizeMode(rm);
    }


    String screenLabel(int mode) {
        return mode == 1 ? getString(R.string.screen_fill)
                : mode == 2 ? getString(R.string.screen_stretch)
                : getString(R.string.screen_fit);
    }


    int findEpisode(int from, int delta) {
        if (list == null || list.isEmpty()) return -1;
        int n = list.size();
        for (int step = 1; step <= n; step++) {
            int idx = ((from + delta * step) % n + n) % n;
            if ("series".equals(PlayerFormats.contentModeOf(list.get(idx)))) return idx;
        }
        return -1;
    }



    /** True when the player's current item is the item started
     *  under the current playGen (startWithUrl tags it via
     *  setMediaId). Before the new item is set (resolve/probe,
     *  resume dialog) the current item is still the previous
     *  channel's, so its late callbacks read as stale; after a
     *  rebuild with no item yet there is nothing current either. */
    boolean currentGenMatches() {
        if (player == null) return false;
        MediaItem mi = player.getCurrentMediaItem();
        if (mi == null || mi.mediaId == null || mi.mediaId.isEmpty()) {
            return false;
        }
        try {
            return Integer.parseInt(mi.mediaId) == playGen;
        } catch (NumberFormatException e) {
            return false;
        }
    }


    /** Arm the overall start deadline if not already armed for
     *  this generation. First arm wins: resolve/probe time and
     *  buffering time share the same ~20 s budget. */
    void armBufferDeadline() {
        if (bufferDeadlineAt == 0 || bufferDeadlineGen != playGen) {
            bufferDeadlineAt = SystemClock.elapsedRealtime()
                    + BUFFER_TIMEOUT_MS;
            bufferDeadlineGen = playGen;
        }
    }


    /** Async start finished (or was superseded): pending clears,
     *  token bumps so the probe-cap runnable and any duplicate
     *  completion become no-ops. The deadline stays armed: it is
     *  the overall budget and buffering continues under it. */
    void endAsyncStart() {
        asyncStartPending = false;
        asyncToken++;
    }


    // ------------------------------------------------------------------ tracks (audio / subtitles)







    boolean hasOverrideOfType(int type) {
        if (trackSelector == null) return false;
        for (androidx.media3.common.TrackGroup g : trackSelector.getParameters().overrides.keySet()) {
            if (g.type == type) return true;
        }
        return false;
    }


    boolean anyPanelVisible() {
        return (trackPanel != null && trackPanel.getVisibility() == View.VISIBLE)
                || (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE)
                || (channelsWrap != null && channelsWrap.getVisibility() == View.VISIBLE)
                || (playerSettingsPanel != null && playerSettingsPanel.getVisibility() == View.VISIBLE);
    }


    void hideTracks() {
        if (trackPanel != null) trackPanel.setVisibility(View.GONE);
        currentTrackType = -1;
    }


    TextView addTrackRow(String label, boolean selected, View.OnClickListener click) {
        TextView row = Theme.pill(this, (selected ? "\u25CF " : "    ") + label, selected);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(8);
        trackList.addView(row, lp);
        return row;
    }


    boolean applyDescriptor(Tracks tracks, int type, String wanted) {
        // Saved descriptors from before language normalization may
        // carry "ara|…"; trackDescriptor now emits "ar|…".
        String wantedNorm = wanted;
        int bar = wanted == null ? -1 : wanted.indexOf('|');
        if (bar > 0) {
            wantedNorm = SubtitleFetcher.normLang(wanted.substring(0, bar))
                    + wanted.substring(bar);
        }
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != type || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSupported(i) && wantedNorm.equals(PlayerFormats.trackDescriptor(g.getTrackFormat(i), type))) {
                    DefaultTrackSelector.Parameters.Builder b = trackSelector.buildUponParameters();
                    if (type == C.TRACK_TYPE_TEXT) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
                    b.setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i));
                    trackSelector.setParameters(b.build());
                    return true;
                }
            }
        }
        return false;
    }


    boolean seekable() {
        return player != null && player.isCurrentMediaItemSeekable()
                && player.getDuration() != C.TIME_UNSET && player.getDuration() > 0;
    }


    /** Guard self-check: transport chrome must never disagree with the control/info bars. */
    void auditChromeState() {
        boolean bad;
        if ("live".equals(contentModeStr)) {
            bad = (seekRow != null && seekRow.getVisibility() == View.VISIBLE)
                    || (centerRow != null && centerRow.getVisibility() == View.VISIBLE);
        } else {
            boolean chrome = (controls != null && controls.getVisibility() == View.VISIBLE)
                    || (infoBar != null && infoBar.getVisibility() == View.VISIBLE);
            boolean seekBad = seekRow != null && seekRow.getVisibility() == View.VISIBLE && !chrome;
            boolean centerBad = centerRow != null && centerRow.getVisibility() == View.VISIBLE
                    && (controls == null || controls.getVisibility() != View.VISIBLE);
            bad = seekBad || centerBad;
        }
        if (bad && !chromeBad) {
            chromeBad = true;
            Guard.audit("player chrome inconsistent in mode " + contentModeStr);
        } else if (!bad) {
            chromeBad = false;
        }
    }


    /**
     * Throughput-based ABR ceiling, Netflix-style start-low-then-ramp: cap the video bitrate at
     * a fraction of the *measured* segment throughput (stricter when the buffer is running low,
     * i.e. buffer-based). Skipped when the user pinned a quality for this channel, when a fixed
     * global quality (1080p/720p/480p) is set, or while a recovery downgrade cap is in force —
     * ABR must never raise the ceiling those choices set. Harmless
     * for single-track TS streams because exceeding the cap is allowed when nothing else fits.
     */
    void applyAbrCap() {
        if (StoreSettings.settingInt("abr", 0) == 1) return;
        if (StoreSettings.settingInt("quality", 0) != 0) return; // fixed quality wins over ABR cap
        if (qualityDowngraded) return; // recovery cap wins until the next item resets it
        if (trackSelector == null || bandwidthMeter == null || player == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastAbrAt < 4000) return;
        lastAbrAt = now;
        if (list != null && pos >= 0 && pos < list.size()
                && !StoreTracks.trackChoice(list.get(pos).key(), C.TRACK_TYPE_VIDEO).isEmpty()) return;
        long est = bandwidthMeter.getBitrateEstimate();
        if (est <= 0) return;
        long buf = player.getTotalBufferedDuration();
        double factor = (player.getPlaybackState() == Player.STATE_READY && buf < 6000) ? 0.55 : 0.75;
        int cap = (int) Math.max(300_000L, (long) (est * factor));
        int cur = trackSelector.getParameters().maxVideoBitrate;
        if (cur > 0 && Math.abs(cap - cur) < cur * 0.18) return;
        DefaultTrackSelector.Parameters.Builder b = trackSelector.buildUponParameters();
        b.setMaxVideoBitrate(cap);
        b.setExceedVideoConstraintsIfNecessary(true);
        trackSelector.setParameters(b.build());
        Guard.log(Level.INFO, "player", "abr cap " + (cap / 1000) + "kbps (measured " + (est / 1000)
                + "kbps, buf " + (buf / 1000) + "s)");
    }


    // ------------------------------------------------------------------ EPG guide


    void updateEpgInfo() {
        if (epgView == null || list == null || pos < 0 || pos >= list.size()) return;
        if (!"live".equals(contentModeStr)) {
            if (epgView.getVisibility() == View.VISIBLE) epgView.setVisibility(View.GONE);
            if (epgBar != null && epgBar.getVisibility() == View.VISIBLE) epgBar.setVisibility(View.GONE);
            return;
        }
        if (CatalogEpg.epgMode() == 0 || StoreSettings.settingInt("epgauto", 0) == 1) return;
        Channel c = list.get(pos);
        long now = System.currentTimeMillis();
        java.util.List<EpgProgramme> l = CatalogEpg.epgFor(c);
        EpgProgramme cur = CatalogEpg.currentProgramme(l, now);
        EpgProgramme nxt = CatalogEpg.nextProgramme(l, now);
        String text;
        if (cur != null) {
            text = getString(R.string.epg_now) + ": " + cur.title + " · " + PlayerFormats.timeFmt(cur.endMs);
            if (nxt != null) text += "    " + getString(R.string.epg_next) + ": " + nxt.title + " " + PlayerFormats.timeFmt(nxt.startMs);
        } else if (nxt != null) {
            text = getString(R.string.epg_next) + ": " + nxt.title + " " + PlayerFormats.timeFmt(nxt.startMs);
        } else if (!CatalogEpg.epgKnown(c)
                || (CatalogEpg.epgMode() == 1 && !CatalogEpg.isEpgBulkLoaded())) {
            text = getString(R.string.epg_loading);
        } else {
            text = "";
        }
        if (text.isEmpty()) {
            if (epgView.getVisibility() == View.VISIBLE) epgView.setVisibility(View.GONE);
            if (epgBar != null && epgBar.getVisibility() == View.VISIBLE) epgBar.setVisibility(View.GONE);
            lastEpgText = "";
            return;
        }
        if (!text.equals(lastEpgText)) {
            lastEpgText = text;
            epgView.setText(text);
            epgView.setVisibility(View.VISIBLE);
        }
        if (epgBar != null && cur != null && cur.endMs > cur.startMs) {
            long span = cur.endMs - cur.startMs;
            int pct = (int) (1000L * Math.max(0, Math.min(now - cur.startMs, span)) / span);
            epgBar.setProgress(pct);
            epgBar.setVisibility(View.VISIBLE);
        } else if (epgBar != null) {
            epgBar.setVisibility(View.GONE);
        }
    }


    void hideGuide() {
        if (guidePanel != null) guidePanel.setVisibility(View.GONE);
    }


    void hideChannels() {
        if (channelsWrap != null) channelsWrap.setVisibility(View.GONE);
    }


    TextView channelChip(String label, boolean active) {
        TextView chip = Theme.pill(this, label, active);
        chip.setSingleLine(true);
        chip.setFocusable(true);
        return chip;
    }


    /** Lazy rows for the live channel list: number + name + EPG now/next, current channel highlighted. */

    void hidePlayerSettings() {
        if (playerSettingsPanel != null) playerSettingsPanel.setVisibility(View.GONE);
    }


    String selectedTrackLabel(int type) {
        if (player == null) return "\u2014";
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) return PlayerFormats.trackLabel(g.getTrackFormat(i), type);
            }
        }
        return "\u2014";
    }


    String speedLabel() {
        return playbackSpeed == 1f ? getString(R.string.speed_normal) : (playbackSpeed + "x");
    }


    void cycleSpeed() {
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
        int idx = 2;
        for (int i = 0; i < speeds.length; i++) if (Math.abs(speeds[i] - playbackSpeed) < 0.01f) idx = i;
        playbackSpeed = speeds[(idx + 1) % speeds.length];
        if (player != null) player.setPlaybackSpeed(playbackSpeed);
        Guard.log(Level.INFO, "player", "speed " + playbackSpeed + "x");
    }


    void addSettingRow(String label, String value, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = Theme.rounded(this, DesignTokens.COLOR_0012071F, 16);
        r.setBackground(bg);
        r.setFocusable(true);
        Theme.focusFx(r, bg);
        TextView lt = Theme.text(this, label, 15, Theme.TEXT, false);
        r.addView(lt, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView vt = Theme.text(this, value, 13, Theme.MUTED, false);
        vt.setMaxLines(1);
        vt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(vt);
        TextView chr = Theme.text(this, "›", 20, Theme.MUTED, true);
        LinearLayout.LayoutParams chl = new LinearLayout.LayoutParams(WRAP, WRAP);
        chl.setMarginStart(dp(8));
        r.addView(chr, chl);
        r.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = playerSettingsList.getChildCount() == 0 ? 0 : dp(10);
        playerSettingsList.addView(r, lp);
    }


    // ------------------------------------------------------------------ guard actions

    /** Per-source measured health for «صحة البث» (name key only, no host/credentials). */
    void recordSourceHealth(boolean ok, boolean fail, boolean stall, long ttff) {
        if (list == null || pos < 0 || pos >= list.size()) return;
        String name = list.get(pos).sourceName;
        if (name != null && !name.isEmpty()) {
            StoreHealth.recordHealth("src:" + name, ok, fail, stall, ttff);
        }
    }


    String currentPlayKey() {
        if (forcedUrl != null) return forcedUrl;
        return (list != null && pos >= 0 && pos < list.size()) ? list.get(pos).url : "";
    }


    void showStreamError(String message, String detail) {
        bufferDeadlineAt = 0;
        spinner.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        if (errorText != null) {
            errorText.setText(message
                    + (detail == null || detail.isEmpty() ? "" : "\n" + detail));
        }
        errorBox.setVisibility(View.VISIBLE);
        retryBtn.requestFocus();
    }


    String streamErrorMessage(StreamErrors.Kind kind) {
        return streamErrorMessage(kind, "");
    }


    String streamErrorMessage(StreamErrors.Kind kind, String detail) {
        switch (StreamErrors.messageKey(kind, detail)) {
            case "err_auth": return getString(R.string.err_auth);
            case "err_gone": return getString(R.string.err_gone);
            case "err_container": return getString(R.string.err_container);
            case "err_manifest": return getString(R.string.err_manifest);
            case "err_codec": return getString(R.string.err_codec);
            case "err_limit": return getString(R.string.err_limit);
            default: return getString(R.string.err_transient);
        }
    }


    void releaseVolNorm() {
        try { if (dynamics != null) { dynamics.setEnabled(false); dynamics.release(); } }
        catch (Throwable ignored) { Guard.ignored("player", ignored); }
        dynamics = null;
        try { if (loudness != null) { loudness.setEnabled(false); loudness.release(); } }
        catch (Throwable ignored) { Guard.ignored("player", ignored); }
        loudness = null;
    }
}
