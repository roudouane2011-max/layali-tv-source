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
public class PlayerActivity extends LayaliActivity {
    /** Playback owns PLAY/PAUSE/STOP here; the base rule must not fire. */
    @Override protected boolean handlesMediaKeys() { return false; }

    @Override protected boolean recreateOnLanguageChange() { return false; }
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    // Transient retry ladder 1/2/4/8/15s + flap budget (StreamErrors, Siro rules).
    private static final String UA_DEFAULT = "ITPV/1.0 (Android; Media3)";
    // Some panels reject unknown User-Agents with HTTP 403; retry once with a ubiquitous one.
    private static final String UA_FALLBACK = "VLC/3.0.20 LibVLC/3.0.20";

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideInfoTask = new Runnable() {
        @Override public void run() {
            infoBar.setVisibility(View.GONE);
            syncChromeVisibility();
        }
    };
    private final Runnable hideControlsTask = new Runnable() {
        @Override public void run() { hideControls(); }
    };
    private final Runnable retryTask = new Runnable() {
        @Override public void run() { restartCurrent(); }
    };
    private final Runnable tickTask = new Runnable() {
        @Override public void run() {
            tick();
            postDelayed(this, 1000);
        }
    };

    private List<Channel> list;
    private int pos;
    private ExoPlayer player;
    private PlayerGuard pg;
    private PlayerView pv;
    private View infoBar, controls, errorBox, spinner, trackPanel, guidePanel, playerSettingsPanel;
    private RecyclerView channelsPanel;
    private ChannelsAdapter channelsAdapter;
    /** Channel list container (filter chips + lazy rows), shown/hidden as one panel. */
    private View channelsWrap;
    private LinearLayout channelsHeader;
    private int channelsTab = ChannelPanelPolicy.TAB_ALL;
    private String channelsCategory = "";
    private final List<Integer> channelShown = new ArrayList<>();
    private final List<Integer> prevChannels = new ArrayList<>();
    /** Smart recovery ladder for stalls/freezes + quality downgrade flag. */
    private final RecoveryPolicy recovery = new RecoveryPolicy();
    private boolean qualityDowngraded;
    /** Channels unlocked with the profile PIN in this player session. */
    private final Set<String> unlockedChannels = new HashSet<>();
    private TextView zapView;
    private LinearLayout seekRow, centerRow;
    private LinearLayout playerSettingsList;
    private float playbackSpeed = 1f;
    private TextView title, sub, status, retryBtn, hud, errorText, epgView;
    private ImageView favBtn, nextBtn;
    private ProgressBar epgBar;
    private ImageView prevPill, guidePill, channelsPill;
    private TextView timeText;
    private ImageView centerPlayImg;
    private android.widget.SeekBar seekBar;
    private boolean seekDragging;
    private int screenMode;
    private int tickCount;
    private boolean chromeBad;
    /** "live" | "movies" | "series" — decides which controls/behaviour this player shows. */
    private String contentModeStr = "live";
    private LinearLayout trackList, guideList;
    private String lastEpgText = "";
    private DefaultTrackSelector trackSelector;
    private DefaultBandwidthMeter bandwidthMeter;
    private long lastAbrAt;
    private boolean audioChoiceDone, textChoiceDone, videoChoiceDone;
    private int currentTrackType = -1;
    private String currentUa = UA_DEFAULT;
    private boolean uaFallback;
    // Container-unknown recovery: an extensionless URL serving an
    // HLS playlist fails progressive sniffing; retry ONCE with an
    // explicit HLS mime hint before declaring the container unknown.
    private boolean hlsHintTried;
    // Decoder-init staged recovery (v1.111): release-retry, then
    // 1080p cap, then honest codec message. Reset per item.
    private boolean decoderReleaseRetried, decoderLowerRetried;
    private boolean decoderCap1080;
    private String mimeHintOverride;
    private String lastStreamKind = "";
    private AlertBar alerts;
    private String subBase = "";
    private boolean hudOn;
    private int sleepMin;
    private long sleepDeadlineMs;
    private boolean sleepDefaultArmed;
    private boolean resumeAskPending;
    private long resumeAskPosMs;
    private android.media.audiofx.DynamicsProcessing dynamics;
    private android.media.audiofx.LoudnessEnhancer loudness;
    private final Runnable sleepTask = new Runnable() {
        @Override public void run() {
            if (!SleepPolicy.expired(sleepDeadlineMs, System.currentTimeMillis())) {
                rearmSleep(); // fired early (re-post races): stay armed
                return;
            }
            sleepMin = 0;
            sleepDeadlineMs = 0;
            if (player != null) player.setPlayWhenReady(false);
            Toast.makeText(PlayerActivity.this, R.string.sleep_done, Toast.LENGTH_LONG).show();
            finish();
        }
    };
    private int retries;
    private int streamEnds;
    private String zapBuffer = "";
    private long zapLastAt;
    private final Runnable commitZapTask = new Runnable() {
        @Override public void run() { commitZap(); }
    };
    private final StreamErrors.FlapBudget flap = new StreamErrors.FlapBudget();
    private long stableSinceMs;
    private final Runnable stableResetTask = () -> {
        if (player != null && currentGenMatches()
                && player.getPlaybackState() == Player.STATE_READY
                && stableSinceMs > 0
                && SystemClock.elapsedRealtime() - stableSinceMs >= 45_000L) {
            retries = 0; streamEnds = 0; flap.reset(); recovery.reset();
            Guard.log(Level.INFO, "player", "stable playback: incident budget reset");
        }
    };
    private long resumePosMs = -1;
    private String forcedUrl;
    private java.util.List<SubtitleFetcher.Sub> pendingSubs;
    private final Set<String> triedUrls = new HashSet<>();
    private long playbackStartedAt;
    private boolean successRecorded;
    /** Playback generation: incremented on every zap/start/stop.
     *  Async resolve/subtitle results capture it and are discarded
     *  when stale, so a slow resolve for the previous channel can
     *  never hijack the channel the viewer already zapped to. */
    private int playGen;
    /** Silent-buffering / first-frame deadline (~20 s): a stream
     *  that buffers forever without an error must fail over or show
     *  a classified error, never spin infinitely. Checked in tick(). */
    private static final long BUFFER_TIMEOUT_MS = 20_000L;
    /** VOD subtitle probe cap: playback must not wait on sidecar /
     *  OpenSubtitles lookups. Past this, start without subtitles;
     *  the late probe result is discarded by token (see below). */
    private static final long SUBTITLE_PROBE_TIMEOUT_MS = 3_000L;
    private long bufferDeadlineAt;
    private int bufferDeadlineGen = -1;
    /** Async start (stalker/stremio resolve or VOD subtitle probe)
     *  in flight for the current generation. The buffer deadline
     *  is armed BEFORE the thread starts and is NOT re-armed by
     *  startWithUrl, so resolve/probe + buffering share one
     *  overall ~20 s deadline instead of stacking two. While
     *  pending the player is stopped (IDLE, playWhenReady false)
     *  by design, so checkBufferTimeout must not treat IDLE /
     *  paused as "clear/extend the deadline" in this state. */
    private boolean asyncStartPending;
    private boolean asyncIsProbe;
    private String asyncMarker;
    /** Token per async start: the subtitle-probe cap and zap/stop
     *  bump it, so a late probe/resolve result for a start that
     *  already began (or was abandoned) is discarded even when
     *  playGen itself did not change (probe cap starts playback
     *  under the SAME generation and mediaId). */
    private int asyncToken;
    private boolean firstFrameSeen;
    private boolean tracksKnown;
    private boolean hasVideoTrack;
    /** One-shot per channel/copy: a broken audio/text renderer is
     *  disabled and playback continues without it. */
    private boolean audioTrackDisabled;
    private boolean textTrackDisabled;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        list = Catalog.get().playlist();
        pos = getIntent().getIntExtra("pos", 0);
        if (list.isEmpty() || pos < 0 || pos >= list.size()) { finish(); return; }
        contentModeStr = contentModeOf(list.get(pos));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
    }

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

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        pv = new PlayerView(this);
        pv.setUseController(false);
        pv.setKeepContentOnPlayerReset(true);
        pv.setShutterBackgroundColor(Color.BLACK);
        pv.setFocusable(false);
        root.addView(pv, new FrameLayout.LayoutParams(MATCH, MATCH));

        // info bar (top)
        LinearLayout ib = new LinearLayout(this);
        ib.setOrientation(LinearLayout.VERTICAL);
        ib.setPadding(dp(28), dp(20), dp(28), dp(40));
        ib.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xDD000000, 0x00000000}));
        title = Theme.text(this, "", 24, Color.WHITE, true);
        title.setMaxLines(1);
        sub = Theme.text(this, "", 14, Theme.ACCENT_SOFT, false);
        epgView = Theme.text(this, "", 14, Color.WHITE, false);
        epgView.setMaxLines(2);
        epgView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        epgView.setVisibility(View.GONE);
        ib.addView(title);
        ib.addView(sub);
        ib.addView(epgView);
        epgBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        epgBar.setMax(1000);
        epgBar.setProgressTintList(ColorStateList.valueOf(Theme.BRAND));
        epgBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
        epgBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams ebp = new LinearLayout.LayoutParams(MATCH, dp(3));
        ebp.topMargin = dp(6);
        ebp.setMarginEnd(dp(40));
        ib.addView(epgBar, ebp);
        infoBar = ib;
        root.addView(ib, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP));

        // diagnostics HUD
        hud = new TextView(this);
        hud.setTypeface(Typeface.MONOSPACE);
        hud.setTextSize(10);
        hud.setMaxWidth(dp(300));
        hud.setTextColor(0xFFA7F3D0);
        hud.setPadding(dp(12), dp(8), dp(12), dp(8));
        hud.setBackground(Theme.rounded(this, 0xB3000000, 10));
        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        hl.topMargin = dp(96);
        hl.setMarginEnd(dp(20));
        root.addView(hud, hl);

        // controls (bottom)
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);
        ctl.setPadding(dp(28), dp(40), dp(28), dp(24));
        ctl.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xDD000000, 0x00000000}));
        // Floating symbols only (owner decision): no text buttons, no fill;
        // gold is the focused symbol's colour only.
        ImageView back = playerSymbol(R.drawable.ic_player_back, getString(R.string.player_back));
        ImageView prev = playerSymbol(R.drawable.ic_skip_prev, getString(R.string.player_prev));
        ImageView subsBtn = playerSymbol(R.drawable.ic_nav_subs, getString(R.string.player_subs));
        ImageView guideBtn = playerSymbol(R.drawable.ic_nav_guide, getString(R.string.player_epg));
        guidePill = guideBtn;
        ImageView channelsBtn = playerSymbol(R.drawable.ic_nav_live, getString(R.string.player_channels));
        channelsPill = channelsBtn;
        prevPill = prev;
        ImageView playerSettingsBtn = playerSymbol(R.drawable.ic_nav_settings, getString(R.string.player_settings));
        favBtn = playerSymbol(R.drawable.ic_nav_fav, getString(R.string.player_fav));
        nextBtn = playerSymbol(R.drawable.ic_skip_next, getString(R.string.player_next));
        ctl.addView(back);
        ctl.addView(prev, margin(dp(12)));
        ctl.addView(subsBtn, margin(dp(12)));
        ctl.addView(channelsBtn, margin(dp(12)));
        ctl.addView(guideBtn, margin(dp(12)));
        ctl.addView(playerSettingsBtn, margin(dp(12)));
        ctl.addView(favBtn, margin(dp(12)));
        ctl.addView(nextBtn, margin(dp(12)));
        playerSettingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (playerSettingsPanel != null && playerSettingsPanel.getVisibility() == View.VISIBLE) hidePlayerSettings();
                else showPlayerSettings();
            }
        });
        subsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleTracks(C.TRACK_TYPE_TEXT); }
        });
        guideBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE) hideGuide();
                else showGuide();
            }
        });
        channelsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (channelsWrap != null && channelsWrap.getVisibility() == View.VISIBLE) hideChannels();
                else showChannels();
            }
        });
        ctl.setVisibility(View.GONE);
        controls = ctl;
        // Scrollable so all nine pills stay reachable on narrow phone screens.
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(hsv);
        hsv.addView(ctl, new ViewGroup.LayoutParams(WRAP, WRAP));
        root.addView(hsv, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("live".equals(contentModeStr)) goPreviousChannel(); else navigate(-1);
                showControls();
            }
        });
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { navigate(1); showControls(); }
        });
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = StoreFavourites.toggleFav(list.get(pos));
                Toast.makeText(PlayerActivity.this, now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
                updateFav();
                showControls();
            }
        });

        // spinner + retry status
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.ACCENT));
        spinner = pb;
        root.addView(pb, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));
        status = Theme.text(this, "", 14, Color.WHITE, false);
        status.setVisibility(View.GONE);
        FrameLayout.LayoutParams stl = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        stl.bottomMargin = dp(110);
        root.addView(status, stl);

        // typed channel number overlay (live number entry)
        zapView = Theme.text(this, "", 26, Color.WHITE, true);
        zapView.setPadding(dp(22), dp(10), dp(22), dp(10));
        zapView.setBackground(Theme.rounded(this, 0xCC141311, 18));
        zapView.setVisibility(View.GONE);
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        zlp.topMargin = dp(118);
        root.addView(zapView, zlp);

        // error box
        LinearLayout eb = new LinearLayout(this);
        eb.setOrientation(LinearLayout.VERTICAL);
        eb.setGravity(Gravity.CENTER);
        eb.setPadding(dp(28), dp(22), dp(28), dp(22));
        eb.setBackground(Theme.rounded(this, 0xE6141311, 20));
        TextView et = Theme.text(this, getString(R.string.player_failed), 16, Color.WHITE, true);
        et.setGravity(Gravity.CENTER);
        // No clipped error text (field defect 2026-12-21): the box
        // was WRAP_CONTENT around an unbounded TextView, so a long
        // Arabic message measured wider than a phone screen and its
        // last line was cut. Bound the box to the screen and let
        // the text wrap inside it with real-font line spacing.
        et.setIncludeFontPadding(true);
        et.setLineSpacing(0f, 1.15f);
        errorText = et;
        int errMaxW = Math.min(dp(560),
                getResources().getDisplayMetrics().widthPixels - dp(32));
        eb.addView(et, new LinearLayout.LayoutParams(errMaxW, WRAP));
        LinearLayout er = new LinearLayout(this);
        er.setOrientation(LinearLayout.HORIZONTAL);
        er.setGravity(Gravity.CENTER);
        retryBtn = Theme.pill(this, getString(R.string.player_retry), true);
        TextView skip = Theme.pill(this, getString(R.string.player_next), false);
        er.addView(retryBtn);
        er.addView(skip, margin(dp(12)));
        LinearLayout.LayoutParams erl = new LinearLayout.LayoutParams(WRAP, WRAP);
        erl.topMargin = dp(14);
        eb.addView(er, erl);
        eb.setVisibility(View.GONE);
        errorBox = eb;
        FrameLayout.LayoutParams ebl = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER);
        ebl.leftMargin = dp(16); ebl.rightMargin = dp(16);
        root.addView(eb, ebl);
        retryBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { retries = 0; startPlayback(); }
        });
        skip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { zap(1); }
        });

        // track picker panel (audio / subtitles), filled by showTracks()
        android.widget.ScrollView tsv = new android.widget.ScrollView(this);
        trackList = new LinearLayout(this);
        trackList.setOrientation(LinearLayout.VERTICAL);
        trackList.setPadding(dp(16), dp(16), dp(16), dp(16));
        trackList.setBackground(Theme.rounded(this, 0xE6141311, 20));
        tsv.addView(trackList, new ViewGroup.LayoutParams(MATCH, WRAP));
        tsv.setVisibility(View.GONE);
        trackPanel = tsv;
        int panelH = Math.min(dp(430), (int) (getResources().getDisplayMetrics().heightPixels * 0.82f));
        root.addView(tsv, new FrameLayout.LayoutParams(Math.min(dp(440), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH, Gravity.CENTER));

        // programme guide panel, filled by showGuide()
        android.widget.ScrollView gsv = new android.widget.ScrollView(this);
        guideList = new LinearLayout(this);
        guideList.setOrientation(LinearLayout.VERTICAL);
        guideList.setPadding(dp(16), dp(16), dp(16), dp(16));
        guideList.setBackground(Theme.rounded(this, 0xE6141311, 20));
        gsv.addView(guideList, new ViewGroup.LayoutParams(MATCH, WRAP));
        gsv.setVisibility(View.GONE);
        guidePanel = gsv;
        root.addView(gsv, new FrameLayout.LayoutParams(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH + dp(30), Gravity.CENTER));

        // live channel list panel, filled by showChannels() (RecyclerView: big lists stay lazy).
        // Header chips (All / Favorites / categories / previous channel) sit above the lazy rows.
        LinearLayout cwrap = new LinearLayout(this);
        cwrap.setOrientation(LinearLayout.VERTICAL);
        cwrap.setBackground(Theme.rounded(this, 0xE6141311, 20));
        cwrap.setPadding(dp(8), dp(10), dp(8), dp(10));
        cwrap.setVisibility(View.GONE);
        android.widget.HorizontalScrollView chsv = new android.widget.HorizontalScrollView(this);
        chsv.setHorizontalScrollBarEnabled(false);
        channelsHeader = new LinearLayout(this);
        channelsHeader.setOrientation(LinearLayout.HORIZONTAL);
        channelsHeader.setPadding(dp(4), 0, dp(4), dp(4));
        chsv.addView(channelsHeader, new ViewGroup.LayoutParams(WRAP, WRAP));
        cwrap.addView(chsv, new LinearLayout.LayoutParams(MATCH, WRAP));
        channelsPanel = new RecyclerView(this);
        channelsPanel.setLayoutManager(new LinearLayoutManager(this));
        channelsPanel.setClipToPadding(false);
        channelsPanel.setPadding(dp(4), dp(6), dp(4), dp(4));
        channelsAdapter = new ChannelsAdapter();
        channelsPanel.setAdapter(channelsAdapter);
        cwrap.addView(channelsPanel, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        channelsWrap = cwrap;
        root.addView(cwrap, new FrameLayout.LayoutParams(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH + dp(30), Gravity.CENTER));

        // ---- movie/series transport: big center buttons + seek bar (hidden in live mode)
        centerRow = new LinearLayout(this);
        centerRow.setOrientation(LinearLayout.HORIZONTAL);
        centerRow.setGravity(Gravity.CENTER);
        ImageView cPrev = centerIconButton(R.drawable.ic_skip_prev, 60, false);
        centerPlayImg = centerIconButton(R.drawable.ic_pause, 84, true);
        ImageView cNext = centerIconButton(R.drawable.ic_skip_next, 60, false);
        LinearLayout.LayoutParams cpl = new LinearLayout.LayoutParams(WRAP, WRAP);
        cpl.setMarginStart(dp(16));
        LinearLayout.LayoutParams cnl = new LinearLayout.LayoutParams(WRAP, WRAP);
        cnl.setMarginStart(dp(16));
        centerRow.addView(cPrev);
        centerRow.addView(centerPlayImg, cpl);
        centerRow.addView(cNext, cnl);
        centerRow.setVisibility(View.GONE);
        root.addView(centerRow, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        cPrev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("series".equals(contentModeStr)) zapEpisode(-1); else seekBy(-10_000);
            }
        });
        centerPlayImg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (player != null) {
                    player.setPlayWhenReady(!player.getPlayWhenReady());
                    updateCenterPlay();
                }
            }
        });
        cNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("series".equals(contentModeStr)) zapEpisode(1); else seekBy(10_000);
            }
        });

        seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(dp(20), dp(8), dp(20), dp(8));
        seekBar = new android.widget.SeekBar(this);
        seekBar.setProgressTintList(ColorStateList.valueOf(Theme.ACCENT));
        seekBar.setSecondaryProgressTintList(ColorStateList.valueOf(0x55FFFFFF));
        seekBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        seekBar.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1f));
        seekBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && timeText != null) timeText.setText(fmt(progress) + " / " + fmt(sb.getMax()));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { seekDragging = true; }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                seekDragging = false;
                if (player != null) {
                    if (pg != null) pg.noteSeek();
                    player.seekTo(sb.getProgress());
                }
            }
        });
        seekRow.addView(seekBar);
        timeText = Theme.text(this, "0:00 / 0:00", 12, Color.WHITE, false);
        timeText.setMinWidth(dp(120));
        timeText.setGravity(Gravity.END);
        LinearLayout.LayoutParams ttl = new LinearLayout.LayoutParams(WRAP, WRAP);
        ttl.setMarginStart(dp(12));
        seekRow.addView(timeText, ttl);
        seekRow.setVisibility(View.GONE);
        FrameLayout.LayoutParams srl = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        srl.bottomMargin = dp(88);
        root.addView(seekRow, srl);

        // ---- in-player settings sheet (YouTube-style rows: quality / speed / subtitles / audio)
        android.widget.ScrollView psv = new android.widget.ScrollView(this);
        playerSettingsList = new LinearLayout(this);
        playerSettingsList.setOrientation(LinearLayout.VERTICAL);
        playerSettingsList.setPadding(dp(16), dp(16), dp(16), dp(16));
        playerSettingsList.setBackground(Theme.rounded(this, 0xE6141311, 20));
        psv.addView(playerSettingsList, new ViewGroup.LayoutParams(MATCH, WRAP));
        psv.setVisibility(View.GONE);
        playerSettingsPanel = psv;
        FrameLayout.LayoutParams psl = new FrameLayout.LayoutParams(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH, Gravity.CENTER_VERTICAL | Gravity.END);
        psl.setMarginEnd(dp(16));
        root.addView(psv, psl);

        // Touch gestures (phone, world-class players): single tap toggles chrome / closes
        // sheets, double-tap left/right seeks ∓10s, double-tap center toggles play,
        // long-press shows the diagnostics HUD. Children consume their own touches.
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (anyPanelVisible()) {
                    hideTracks();
                    hideGuide();
                    hidePlayerSettings();
                    hideChannels();
                    return true;
                }
                if (controls.getVisibility() == View.VISIBLE) hideControls(); else showControls();
                return true;
            }
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null || !"live".equals(contentModeStr) || anyPanelVisible()) return false;
                int dir = ZapPolicy.swipe(Math.round(e2.getX() - e1.getX()),
                        Math.round(e2.getY() - e1.getY()), dp(72));
                if (dir == 0) return false;
                zap(dir);
                flashInfo();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!seekable() || player == null) return false;
                float w = root.getWidth();
                if (w <= 0) return false;
                float x = e.getX();
                if (x < w / 3f) seekBy(-10_000);
                else if (x > 2 * w / 3f) seekBy(10_000);
                else {
                    player.setPlayWhenReady(!player.getPlayWhenReady());
                    updateCenterPlay();
                }
                showControls();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { toggleHud(); }
        });
        // Attach to the video surface itself and consume every touch: returning false on
        // ACTION_DOWN would starve the detector of the rest of the gesture (no tap confirm).
        View.OnTouchListener gestureListener = (v, ev) -> {
            gd.onTouchEvent(ev);
            return true;
        };
        pv.setOnTouchListener(gestureListener);
        root.setOnTouchListener(gestureListener);

        // guard alerts on top of everything
        alerts = new AlertBar(this);
        FrameLayout.LayoutParams al = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        al.topMargin = dp(18);
        root.addView(alerts, al);
        applyModeUi();
        return root;
    }

    /** Floating player symbol: white glyph, no fill/frame; gold only when focused. */
    private ImageView playerSymbol(int drawableRes, String desc) {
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
    private ImageView centerIconButton(int drawableRes, int sizeDp, boolean accent) {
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

    private void updateCenterPlay() {
        if (centerPlayImg != null && player != null) {
            centerPlayImg.setImageResource(player.getPlayWhenReady() ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    private LinearLayout.LayoutParams margin(int start) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.setMarginStart(start);
        return p;
    }

    private void showControls() {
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

    private void hideControls() {
        controls.setVisibility(View.GONE);
        infoBar.setVisibility(View.GONE);
        syncChromeVisibility();
        cancelDelayed(hideControlsTask);
    }

    private void flashInfo() {
        infoBar.setVisibility(View.VISIBLE);
        syncChromeVisibility();
        cancelDelayed(hideInfoTask);
        postDelayed(hideInfoTask, 3500);
    }

    private void toggleHud() {
        hudOn = !hudOn;
        hud.setVisibility(hudOn ? View.VISIBLE : View.GONE);
        if (hudOn && pg != null) hud.setText(pg.hud());
    }

    private void updateFav() {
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

    // ------------------------------------------------------------------ keys

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (anyPanelVisible() && e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                hideTracks();
                hideGuide();
                hidePlayerSettings();
                hideChannels();
                return true;
            }
            if ("live".equals(contentModeStr) && !anyPanelVisible()) {
                int digit = zapDigit(e.getKeyCode());
                if (digit >= 0) { typeZapDigit(digit); return true; }
            }
            boolean ctl = controls.getVisibility() == View.VISIBLE;
            boolean seek = seekable();
            boolean panel = anyPanelVisible();
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
                    showTracks(C.TRACK_TYPE_AUDIO);
                    return true;
                case KeyEvent.KEYCODE_CAPTIONS:
                    showTracks(C.TRACK_TYPE_TEXT);
                    return true;
                case KeyEvent.KEYCODE_GUIDE:
                    showGuide();
                    return true;
                case KeyEvent.KEYCODE_CHANNEL_UP:
                    if ("live".equals(contentModeStr)) { zap(1); return true; }
                    showControls();
                    return true;
                case KeyEvent.KEYCODE_CHANNEL_DOWN:
                    if ("live".equals(contentModeStr)) { zap(-1); return true; }
                    showControls();
                    return true;
                case KeyEvent.KEYCODE_INFO:
                case KeyEvent.KEYCODE_MENU:
                    toggleHud();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    if (player != null) {
                        player.setPlayWhenReady(!player.getPlayWhenReady());
                        updateCenterPlay();
                    }
                    return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    if (seek) { seekBy(30_000); return true; }
                    break;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    if (seek) { seekBy(-30_000); return true; }
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (!ctl && !panel && "live".equals(contentModeStr)) { zap(1); return true; }
                    if (!ctl && !panel) { showControls(); return true; }
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (!ctl && !panel && "live".equals(contentModeStr)) { zap(-1); return true; }
                    if (!ctl && !panel) { showControls(); return true; }
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (!ctl && !panel && seek) { seekBy(-10_000); return true; }
                    if (!ctl && !panel) { showControls(); return true; }
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (!ctl && !panel && seek) { seekBy(10_000); return true; }
                    if (!ctl && !panel) { showControls(); return true; }
                    break;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    if (!ctl && !panel) { showControls(); return true; }
                    break;
                case KeyEvent.KEYCODE_BACK:
                    if (ctl) { hideControls(); return true; }
                    break;
                default:
                    break;
            }
            if (ctl) {
                cancelDelayed(hideControlsTask);
                postDelayed(hideControlsTask, 5000);
            }
        }
        return super.dispatchKeyEvent(e);
    }

    // ------------------------------------------------------------------ playback

    private void createPlayer() {
        if (player != null) return;
        // NOT setLevel: recreating the player (stall bump, UA retry,
        // failover) must preserve an escalated buffer level instead
        // of resetting it to the stored setting.
        Guard.watchdog().applySettingLevel(StoreSettings.settingInt("buffer", 0));
        BufferProfile bp = Guard.watchdog().profile().capped(Runtime.getRuntime().maxMemory());
        Guard.log(Level.INFO, "player", "buffer level " + Guard.watchdog().level() + ": min " + (bp.minMs / 1000)
                + "s, max " + (bp.maxMs / 1000) + "s, cap " + bp.sizeMb + "MB");
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(currentUa)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000)
                .setReadTimeoutMs(10000);
        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(bp.minMs, bp.maxMs, bp.playMs, bp.rebufMs)
                .setTargetBufferBytes(bp.sizeMb * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
        // Track selection: prefer the device language (then Arabic, then English) and the
        // widely-decodable AAC audio; subtitles stay off until the user picks one.
        String[] langs = preferredLangs();
        DefaultTrackSelector.Parameters.Builder pb = new DefaultTrackSelector.Parameters.Builder(this);
        pb.setPreferredAudioLanguages(langs);
        pb.setPreferredAudioMimeTypes("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3", "audio/vnd.dts", "audio/opus");
        pb.setPreferredTextLanguages(preferredSubLangs());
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
                .setMediaSourceFactory(new DefaultMediaSourceFactory(http))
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
                        0xFFFFFFFF, subBg == 1 ? 0xCC000000 : 0x00000000,
                        androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE, 0xFF000000,
                        0x00000000, Theme.subtitleTypeface(this)));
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

    /** (Re)arm the sleep timer from its stored deadline. Safe to
     *  call repeatedly: removes any pending post first. An already
     *  expired deadline fires immediately instead of being lost. */
    private void rearmSleep() {
        cancelDelayed(sleepTask);
        if (sleepDeadlineMs <= 0) return;
        long remain = sleepDeadlineMs - System.currentTimeMillis();
        postDelayed(sleepTask, Math.max(0L, remain));
    }

    /** Stop the old source before an async resolve/probe or the
     *  resume dialog, so the previous channel does not keep playing
     *  (audio included) underneath the spinner/dialog. */
    private void stopOldSource() {
        if (player == null) return;
        try {
            player.setPlayWhenReady(false);
            player.stop();
        } catch (Throwable ignored) { Guard.ignored("player", ignored); }
    }

    /** Record playback success once: after the first rendered video
     *  frame, or on READY for audio-only items (no frame exists). */
    private void maybeRecordSuccess() {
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

    private void releasePlayer() {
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

    private void startPlayback() {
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
        contentModeStr = contentModeOf(c);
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
        if (resumable && resumeMode == SettingsPolicy.RESUME_ASK) {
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
        successRecorded = false;
        firstFrameSeen = false;
        tracksKnown = false;
        hasVideoTrack = false;
        audioTrackDisabled = false;
        textTrackDisabled = false;
        pendingSubs = null;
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

    private void beginGuard() {
        if (pg != null) pg.begin(list.get(pos).name, kindOf(list.get(pos).url));
    }

    /** Player flavour by content: series episodes and movie files get their own behaviour. */
    private static String contentModeOf(Channel c) {
        String u = c.url == null ? "" : c.url.toLowerCase(Locale.ROOT);
        if (u.contains("/series/")) return "series";
        if (u.contains("/movie/") || "movie-file".equals(kindOf(c.url))) return "movies";
        return "live";
    }

    /** Seek bar / center transport follow the chrome: visible only while controls or info show. */
    private void syncChromeVisibility() {
        boolean live = "live".equals(contentModeStr);
        boolean chrome = (controls != null && controls.getVisibility() == View.VISIBLE)
                || (infoBar != null && infoBar.getVisibility() == View.VISIBLE);
        boolean ctlVis = controls != null && controls.getVisibility() == View.VISIBLE;
        if (seekRow != null) seekRow.setVisibility(!live && chrome ? View.VISIBLE : View.GONE);
        if (centerRow != null) centerRow.setVisibility(!live && ctlVis ? View.VISIBLE : View.GONE);
    }

    private void applyModeUi() {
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

    /** 0=Fit (whole frame, bars), 1=Fill (crop to fill), 2=Stretch (distort to fill). */
    private void applyScreenMode(int mode) {
        screenMode = mode;
        if (pv == null) return;
        int rm = mode == 1 ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : mode == 2 ? AspectRatioFrameLayout.RESIZE_MODE_FILL
                : AspectRatioFrameLayout.RESIZE_MODE_FIT;
        pv.setResizeMode(rm);
    }

    private String screenLabel(int mode) {
        return mode == 1 ? getString(R.string.screen_fill)
                : mode == 2 ? getString(R.string.screen_stretch)
                : getString(R.string.screen_fit);
    }

    private void navigate(int delta) {
        if ("series".equals(contentModeStr)) zapEpisode(delta);
        else zap(delta);
    }

    private int findEpisode(int from, int delta) {
        if (list == null || list.isEmpty()) return -1;
        int n = list.size();
        for (int step = 1; step <= n; step++) {
            int idx = ((from + delta * step) % n + n) % n;
            if ("series".equals(contentModeOf(list.get(idx)))) return idx;
        }
        return -1;
    }

    private void zapEpisode(int delta) {
        saveHistoryAsync();
        int target = findEpisode(pos, delta);
        if (target < 0 || target == pos) return;
        pos = target;
        resumePosMs = -1;
        cancelDelayed(retryTask);
        startPlayback();
    }

    private void saveHistoryCurrent() {
        saveHistoryCurrent(false);
    }

    private void saveHistoryCurrent(boolean syncHistoryNow) {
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

    private static String kindOf(String url) {
        try {
            String p = Uri.parse(url).getPath();
            String low = p == null ? "" : p.toLowerCase(Locale.ROOT);
            if (low.endsWith(".m3u8")) return "hls";
            if (low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".avi") || low.endsWith(".mov")) return "movie-file";
            if (low.endsWith(".ts") || low.contains("/live/")) return "live-ts";
        } catch (Exception ignored) {
            // fall through
        }
        return "stream";
    }

    /** True when the player's current item is the item started
     *  under the current playGen (startWithUrl tags it via
     *  setMediaId). Before the new item is set (resolve/probe,
     *  resume dialog) the current item is still the previous
     *  channel's, so its late callbacks read as stale; after a
     *  rebuild with no item yet there is nothing current either. */
    private boolean currentGenMatches() {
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
    private void armBufferDeadline() {
        if (bufferDeadlineAt == 0 || bufferDeadlineGen != playGen) {
            bufferDeadlineAt = SystemClock.elapsedRealtime()
                    + BUFFER_TIMEOUT_MS;
            bufferDeadlineGen = playGen;
        }
    }

    /** Begin an async resolve/probe under the overall deadline.
     *  Returns the token the completion must still hold. */
    private int beginAsyncStart(boolean probe, String marker) {
        asyncStartPending = true;
        asyncIsProbe = probe;
        asyncMarker = marker;
        armBufferDeadline();
        return ++asyncToken;
    }

    /** Async start finished (or was superseded): pending clears,
     *  token bumps so the probe-cap runnable and any duplicate
     *  completion become no-ops. The deadline stays armed: it is
     *  the overall budget and buffering continues under it. */
    private void endAsyncStart() {
        asyncStartPending = false;
        asyncToken++;
    }

    private void restartCurrent() {
        if (player == null) return;
        final int gen = playGen;
        beginGuard();
        audioChoiceDone = false;
        textChoiceDone = false;
        videoChoiceDone = false;
        hideTracks();
        hideGuide();
        Channel ch = list.get(pos);
        String marker = forcedUrl != null ? forcedUrl : (ch.url == null ? "" : ch.url);
        if (marker.startsWith("stalker://") || marker.startsWith("stremio://")) {
            stopOldSource(); // nothing plays under the resolve spinner
            spinner.setVisibility(View.VISIBLE);
            // Overall deadline covers resolve (incl. the subtitle
            // fetch inside it) + buffering: a hung addon must fail
            // over / error, never spin forever (checkBufferTimeout).
            final int token = beginAsyncStart(false, marker);
            new Thread(() -> {
                String resolved = null;
                String err = null;
                java.util.List<SubtitleFetcher.Sub> osSubs = null;
                try {
                    // Resolve through the record's ORIGIN source (its label), not the
                    // active source — a stremio:// rep from a non-active addon must
                    // fetch its manifest from that addon, otherwise HTTP 404.
                    Source s = CatalogHealth.sourceByLabel(ch.sourceName);
                    boolean wantStalker = marker.startsWith("stalker://");
                    if (s == null || (wantStalker && s.type != Source.STALKER)
                            || (!wantStalker && s.type != Source.STREMIO)) {
                        s = StoreSources.loadSource();
                    }
                    if (s == null) throw new java.io.IOException("no-source");
                    resolved = marker.startsWith("stalker://")
                            ? StalkerClient.resolveStream(s, marker.substring("stalker://".length()))
                            : StremioClient.resolveStreamUrl(s, marker);
                    if (resolved != null && StremioClient.subsForStream(resolved).isEmpty()) {
                        try {
                            osSubs = SubsHub.fetchAll(getApplicationContext(), ch.name, ch.group, preferredSubLangs());
                        } catch (Exception ignored) { Guard.ignored("player", ignored); }
                    }
                } catch (Exception e) {
                    err = e.getMessage() != null && !e.getMessage().isEmpty()
                            ? e.getMessage() : e.getClass().getSimpleName();
                    Guard.log(Level.WARN, "player", "stream resolve failed: " + err);
                }
                final String r = resolved;
                final String fe = err;
                final java.util.List<SubtitleFetcher.Sub> osFinal = osSubs;
                h.post(() -> {
                    if (player == null || gen != playGen
                            || token != asyncToken) return; // stale/timed out
                    endAsyncStart();
                    if (r != null) {
                        java.util.List<SubtitleFetcher.Sub> sl = StremioClient.subsForStream(r);
                        if (sl.isEmpty() && osFinal != null) sl = osFinal;
                        if (!sl.isEmpty() && StoreSettings.settingInt("sublang", 0) != 3) {
                            String[] prio = preferredSubLangs();
                            sl.sort((a, b) -> Integer.compare(prioIndex(prio, a.lang), prioIndex(prio, b.lang)));
                            pendingSubs = sl;
                        }
                        startWithUrl(r);
                    } else {
                        // Resolve failed (e.g. addon returns no-stream): try the next
                        // alternative of the SAME channel before giving up/zapping away.
                        triedUrls.add(marker);
                        if (switchToAlternative()) return;
                        bufferDeadlineAt = 0; // error owns the screen now
                        spinner.setVisibility(View.GONE);
                        if (errorText != null) errorText.setText(getString(R.string.player_failed) + "\n" + fe);
                        errorBox.setVisibility(View.VISIBLE);
                        retryBtn.requestFocus();
                    }
                });
            }).start();
            return;
        }
        // VOD (any container incl. HLS): probe sidecar subtitles first, then OpenSubtitles.
        if (StoreSettings.settingInt("sublang", 0) != 3 && !"live".equals(contentModeStr)) {
            stopOldSource(); // nothing plays under the subtitle probe
            spinner.setVisibility(View.VISIBLE);
            final String directUrl = marker;
            final int token = beginAsyncStart(true, directUrl);
            // Probe cap (~3 s): subtitles are optional, playback is
            // not. Past the cap start without subs under the same
            // generation/deadline; endAsyncStart bumps the token so
            // the late probe result cannot restart playback.
            postDelayed(() -> {
                if (player == null || gen != playGen
                        || token != asyncToken || !asyncStartPending) return;
                Guard.log(Level.WARN, "player",
                        "subtitle probe cap: starting without subtitles");
                endAsyncStart();
                pendingSubs = null;
                startWithUrl(directUrl);
            }, SUBTITLE_PROBE_TIMEOUT_MS);
            new Thread(() -> {
                java.util.List<SubtitleFetcher.Sub> subs =
                        SubtitleFetcher.probeSidecars(directUrl, preferredSubLangs());
                if (subs.isEmpty()) {
                    try {
                        subs = SubsHub.fetchAll(getApplicationContext(), ch.name, ch.group, preferredSubLangs());
                    } catch (Exception ignored) { Guard.ignored("player", ignored); }
                }
                final java.util.List<SubtitleFetcher.Sub> fsubs = subs;
                h.post(() -> {
                    if (player == null || gen != playGen
                            || token != asyncToken
                            || pos < 0 || pos >= list.size()) return; // stale/capped
                    endAsyncStart();
                    pendingSubs = fsubs.isEmpty() ? null : fsubs;
                    startWithUrl(directUrl);
                });
            }).start();
            return;
        }
        asyncStartPending = false;
        startWithUrl(marker);
    }

    private void startWithUrl(String url) {
        if (player == null) return;
        Channel ch = list.get(pos);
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
        String kind = kindOf(url);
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

    // ------------------------------------------------------------------ tracks (audio / subtitles)

    /** Subtitle language priority from the "sublang" setting (0=auto/device, 1=ar>…, 2=en>…). */
    private static String[] preferredSubLangs() {
        int mode = StoreSettings.settingInt("sublang", 0);
        if (mode == 1) return new String[]{"ar", "en", "fr"};
        if (mode == 2) return new String[]{"en", "ar", "fr"};
        return preferredLangs();
    }

    private static int prioIndex(String[] prio, String lang) {
        for (int i = 0; i < prio.length; i++) if (prio[i].equals(lang)) return i;
        return prio.length;
    }

    private static String[] preferredLangs() {
        LinkedHashSet<String> s = new LinkedHashSet<>();
        String d = Locale.getDefault().getLanguage();
        int mode = StoreSettings.settingInt("audiolang", 0);
        if (mode == 1) { s.add("ar"); s.add("en"); }
        else if (mode == 2) { s.add("en"); s.add("ar"); }
        else { if (d != null && !d.isEmpty()) s.add(d); s.add("ar"); s.add("en"); }
        if (d != null && !d.isEmpty()) s.add(d);
        return s.toArray(new String[0]);
    }

    private static String trackDescriptor(Format f, int type) {
        String lang = f.language == null ? "" : f.language;
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String extra = type == C.TRACK_TYPE_AUDIO ? String.valueOf(f.channelCount)
                : type == C.TRACK_TYPE_VIDEO ? (f.width + "x" + f.height + "@" + f.bitrate)
                : String.valueOf(f.bitrate);
        return lang + "|" + mime + "|" + extra;
    }

    private static String shortMime(String mime) {
        if (mime == null) return "?";
        String m = mime.substring(mime.indexOf('/') + 1);
        if (m.contains("mp4a")) return "AAC";
        if (m.contains("eac3")) return "E-AC3";
        if (m.contains("ac3")) return "AC3";
        if (m.contains("dts")) return "DTS";
        if (m.contains("opus")) return "Opus";
        return m;
    }

    private static String trackLabel(Format f, int type) {
        StringBuilder sb = new StringBuilder();
        if (f.label != null && !f.label.isEmpty()) sb.append(f.label);
        else {
            sb.append(f.language == null || f.language.isEmpty() ? "und" : f.language);
            sb.append(' ').append(shortMime(f.sampleMimeType));
        }
        if (type == C.TRACK_TYPE_AUDIO) {
            if (f.channelCount > 0) sb.append(' ').append(f.channelCount).append("ch");
        } else if (type == C.TRACK_TYPE_VIDEO) {
            if (f.width > 0) sb.append(' ').append(f.width).append('x').append(f.height);
        }
        if (f.bitrate > 0) sb.append(' ').append(Math.max(1, f.bitrate / 1000)).append("kbps");
        return sb.toString();
    }

    private boolean hasOverrideOfType(int type) {
        if (trackSelector == null) return false;
        for (androidx.media3.common.TrackGroup g : trackSelector.getParameters().overrides.keySet()) {
            if (g.type == type) return true;
        }
        return false;
    }

    private boolean anyPanelVisible() {
        return (trackPanel != null && trackPanel.getVisibility() == View.VISIBLE)
                || (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE)
                || (channelsWrap != null && channelsWrap.getVisibility() == View.VISIBLE)
                || (playerSettingsPanel != null && playerSettingsPanel.getVisibility() == View.VISIBLE);
    }

    private void toggleTracks(int type) {
        if (trackPanel != null && trackPanel.getVisibility() == View.VISIBLE && currentTrackType == type) {
            hideTracks();
        } else {
            showTracks(type);
        }
    }

    private void hideTracks() {
        if (trackPanel != null) trackPanel.setVisibility(View.GONE);
        currentTrackType = -1;
    }

    private void showTracks(final int type) {
        if (player == null || trackSelector == null || trackList == null) return;
        hideGuide();
        hidePlayerSettings();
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
                TextView row = addTrackRow(trackLabel(f, type), g.isTrackSelected(i), new View.OnClickListener() {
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

    private TextView addTrackRow(String label, boolean selected, View.OnClickListener click) {
        TextView row = Theme.pill(this, (selected ? "\u25CF " : "    ") + label, selected);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(8);
        trackList.addView(row, lp);
        return row;
    }

    /** index: -1 = auto (clear override), -2 = off (text only), >=0 = specific track. */
    private void applyTrackChoice(int type, Tracks.Group group, int index) {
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
            descriptor = trackDescriptor(group.getTrackFormat(index), type);
        }
        trackSelector.setParameters(b.build());
        if (list != null && pos >= 0 && pos < list.size() && !descriptor.isEmpty()) {
            StoreTracks.saveTrackChoice(list.get(pos).key(), type, descriptor);
        }
        if (type == C.TRACK_TYPE_AUDIO) audioChoiceDone = true;
        else if (type == C.TRACK_TYPE_TEXT) textChoiceDone = true;
        else if (type == C.TRACK_TYPE_VIDEO) videoChoiceDone = true;
        Guard.log(Level.INFO, "player", "track choice type=" + type + " index=" + index + " desc=" + descriptor);
        hideTracks();
    }

    /** Re-apply the saved per-channel choice once, as soon as matching tracks appear. */
    private void applySavedChoices(Tracks tracks) {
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

    private boolean applyDescriptor(Tracks tracks, int type, String wanted) {
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != type || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSupported(i) && wanted.equals(trackDescriptor(g.getTrackFormat(i), type))) {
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

    /** Zap must not pay a synchronous history commit (JSON parse +
     *  commit() on disk, v1.110): capture the leaving channel's
     *  entry here, write it off the main thread. Leaving the
     *  player (onPause) still saves synchronously. */
    private void saveHistoryAsync() {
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

    private void zap(int delta) {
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

    private boolean seekable() {
        return player != null && player.isCurrentMediaItemSeekable()
                && player.getDuration() != C.TIME_UNSET && player.getDuration() > 0;
    }

    private void seekBy(long ms) {
        long target = Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms));
        if (pg != null) pg.noteSeek();
        player.seekTo(target);
        flashInfo();
        updateProgress();
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void updateProgress() {
        // Movies/series show time on the seek bar; avoid duplicating it in the info line.
        if (seekable() && "live".equals(contentModeStr)) sub.setText(subBase + "   \u00B7   " + fmt(player.getCurrentPosition()) + " / " + fmt(player.getDuration()));
    }

    private void tick() {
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
                if (timeText != null) timeText.setText(fmt(player.getCurrentPosition()) + " / " + fmt(dur));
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
    private void checkBufferTimeout() {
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

    /** Overall async-start deadline expired (~20 s of resolve /
     *  probe with no playback started). A subtitle probe that
     *  somehow outlived its ~3 s cap simply starts without subs;
     *  a hung resolve invalidates the generation (its late result
     *  is discarded) and fails over to another copy or errors. */
    private void onAsyncStartTimeout() {
        String marker = asyncMarker;
        boolean probe = asyncIsProbe;
        endAsyncStart(); // token bump: late result is discarded
        bufferDeadlineAt = 0;
        if (probe) {
            Guard.log(Level.WARN, "player",
                    "subtitle probe overall timeout: starting without subtitles");
            pendingSubs = null;
            if (marker != null && !marker.isEmpty()) startWithUrl(marker);
            return;
        }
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

    private void onBufferTimeout(int state) {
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

    /** Guard self-check: transport chrome must never disagree with the control/info bars. */
    private void auditChromeState() {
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
     * i.e. buffer-based). Skipped when the user pinned a quality for this channel, and harmless
     * for single-track TS streams because exceeding the cap is allowed when nothing else fits.
     */
    private void applyAbrCap() {
        if (StoreSettings.settingInt("abr", 0) == 1) return;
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

    private static String timeFmt(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
    }

    private void updateEpgInfo() {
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
            text = getString(R.string.epg_now) + ": " + cur.title + " · " + timeFmt(cur.endMs);
            if (nxt != null) text += "    " + getString(R.string.epg_next) + ": " + nxt.title + " " + timeFmt(nxt.startMs);
        } else if (nxt != null) {
            text = getString(R.string.epg_next) + ": " + nxt.title + " " + timeFmt(nxt.startMs);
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

    private void hideGuide() {
        if (guidePanel != null) guidePanel.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ live channel tools

    /** Digit (0-9) for a number key on the remote, keypad or keyboard; else -1. */
    private static int zapDigit(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)
            return keyCode - KeyEvent.KEYCODE_0;
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9)
            return keyCode - KeyEvent.KEYCODE_NUMPAD_0;
        return -1;
    }

    private void typeZapDigit(int digit) {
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
    private void commitZap() {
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

    private void hideChannels() {
        if (channelsWrap != null) channelsWrap.setVisibility(View.GONE);
    }

    /** Full live channel list inside the player: numbered like typed channel numbers,
     *  with All / Favorites / category chips, EPG now/next per row and a previous-channel entry. */
    private void showChannels() {
        if (!"live".equals(contentModeStr) || list == null || list.isEmpty() || channelsWrap == null) return;
        hideTracks();
        hideGuide();
        hidePlayerSettings();
        refreshChannels();
        channelsWrap.setVisibility(View.VISIBLE);
        cancelDelayed(hideControlsTask);
        postDelayed(hideControlsTask, 15000);
        final int at = Math.max(0, channelShown.indexOf(pos));
        channelsPanel.scrollToPosition(at);
        channelsPanel.post(new Runnable() {
            @Override public void run() {
                if (channelsWrap == null || channelsWrap.getVisibility() != View.VISIBLE || list == null) return;
                RecyclerView.ViewHolder vh = channelsPanel.findViewHolderForAdapterPosition(at);
                if (vh != null) vh.itemView.requestFocus();
                else channelsPanel.requestFocus();
            }
        });
    }

    /** Rebuild the visible slice + filter chips (called on open and on every chip tap). */
    private void refreshChannels() {
        if (list == null || channelsHeader == null) return;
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
    }

    private TextView channelChip(String label, boolean active) {
        TextView chip = Theme.pill(this, label, active);
        chip.setSingleLine(true);
        chip.setFocusable(true);
        return chip;
    }

    /** Jump to the last watched live channel (bounded ring, current skipped). */
    private void goPreviousChannel() {
        if (list == null || list.isEmpty()) return;
        int p = ChannelPanelPolicy.popPrev(prevChannels, pos);
        if (p < 0 || p >= list.size()) {
            Toast.makeText(this, R.string.channels_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        saveHistoryAsync();
        hideChannels();
        pos = p;
        resumePosMs = -1;
        cancelDelayed(retryTask);
        startPlayback();
        flashInfo();
    }

    /** Per-profile PIN gate for a locked channel: correct PIN unlocks it for this session. */
    private void showChannelPinPrompt(final Channel c) {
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

    private void pickChannel(int idx) {
        hideChannels();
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

    /** Lazy rows for the live channel list: number + name + EPG now/next, current channel highlighted. */
    private final class ChannelsAdapter extends RecyclerView.Adapter<ChannelsAdapter.Holder> {
        final class Holder extends RecyclerView.ViewHolder {
            final TextView row;
            Holder(TextView v) { super(v); row = v; }
        }

        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            TextView row = Theme.pill(PlayerActivity.this, "", false);
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setSingleLine(false);
            row.setMaxLines(2);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = dp(6);
            lp.bottomMargin = dp(6);
            row.setLayoutParams(lp);
            return new Holder(row);
        }

        @Override public void onBindViewHolder(final Holder holder, int position) {
            if (list == null || position < 0 || position >= channelShown.size()) return;
            final int idx = channelShown.get(position);
            if (idx < 0 || idx >= list.size()) return;
            Channel c = list.get(idx);
            String name = c.name == null || c.name.trim().isEmpty() ? "?" : c.name.trim();
            StringBuilder text = new StringBuilder();
            text.append(ZapPolicy.number(idx)).append("  ").append(name);
            if (StoreFavourites.isFav(c)) text.append("  \u2605");
            java.util.List<EpgProgramme> epg = CatalogEpg.epgFor(c);
            if (epg != null && !epg.isEmpty()) {
                long now = System.currentTimeMillis();
                EpgProgramme cur = CatalogEpg.currentProgramme(epg, now);
                EpgProgramme nxt = CatalogEpg.nextProgramme(epg, now);
                if (cur != null) {
                    text.append("\n").append(getString(R.string.epg_now)).append(": ").append(cur.title);
                    if (nxt != null) text.append("  \u00B7  ").append(getString(R.string.epg_next)).append(": ").append(nxt.title);
                } else if (nxt != null) {
                    text.append("\n").append(getString(R.string.epg_next)).append(": ").append(nxt.title);
                }
            }
            holder.row.setText(text.toString());
            Theme.setPillActive(holder.row, idx == pos);
            holder.row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pickChannel(idx); }
            });
        }

        @Override public int getItemCount() {
            return channelShown.size();
        }
    }

    private void hidePlayerSettings() {
        if (playerSettingsPanel != null) playerSettingsPanel.setVisibility(View.GONE);
    }

    private String selectedTrackLabel(int type) {
        if (player == null) return "\u2014";
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type || !g.isSupported()) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) return trackLabel(g.getTrackFormat(i), type);
            }
        }
        return "\u2014";
    }

    private String speedLabel() {
        return playbackSpeed == 1f ? getString(R.string.speed_normal) : (playbackSpeed + "x");
    }

    private void cycleSpeed() {
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
        int idx = 2;
        for (int i = 0; i < speeds.length; i++) if (Math.abs(speeds[i] - playbackSpeed) < 0.01f) idx = i;
        playbackSpeed = speeds[(idx + 1) % speeds.length];
        if (player != null) player.setPlaybackSpeed(playbackSpeed);
        Guard.log(Level.INFO, "player", "speed " + playbackSpeed + "x");
    }

    private void addSettingRow(String label, String value, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = Theme.rounded(this, 0x00000000, 16);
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

    private void showPlayerSettings() {
        if (player == null || playerSettingsList == null) return;
        hideTracks();
        hideGuide();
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
                                Toast.makeText(PlayerActivity.this,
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
                    Toast.makeText(PlayerActivity.this,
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

    private void showGuide() {
        if (!"live".equals(contentModeStr)) return;
        if (list == null || pos < 0 || pos >= list.size() || guideList == null) return;
        hideTracks();
        hidePlayerSettings();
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
            String label = timeFmt(p.startMs) + "-" + timeFmt(p.endMs)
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
                            Toast.makeText(PlayerActivity.this,
                                    R.string.prog_remind_past, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        boolean on = ProgrammeReminder.toggle(PlayerActivity.this, c, p);
                        Toast.makeText(PlayerActivity.this,
                                on ? R.string.prog_remind_on : R.string.prog_remind_off,
                                Toast.LENGTH_SHORT).show();
                        showGuide(); // redraw with the new reminder label
                    } else {
                        hideGuide();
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
    private void playCatchup(Source src, Channel c, EpgProgramme p) {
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
        playbackStartedAt = SystemClock.elapsedRealtime();
        errorBox.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        status.setText(getString(R.string.catchup_started, p.title));
        status.setVisibility(View.VISIBLE);
        Guard.log(Level.INFO, "player", "catchup start (archive)");
        restartCurrent();
    }

    // ------------------------------------------------------------------ guard actions

    /** Per-source measured health for «صحة البث» (name key only, no host/credentials). */
    private void recordSourceHealth(boolean ok, boolean fail, boolean stall, long ttff) {
        if (list == null || pos < 0 || pos >= list.size()) return;
        String name = list.get(pos).sourceName;
        if (name != null && !name.isEmpty()) {
            StoreHealth.recordHealth("src:" + name, ok, fail, stall, ttff);
        }
    }

    private String currentPlayKey() {
        if (forcedUrl != null) return forcedUrl;
        return (list != null && pos >= 0 && pos < list.size()) ? list.get(pos).url : "";
    }

    /** Switch to the next-best untried alternative of the same unified content. */
    private boolean switchToAlternative() {
        return switchToAlternative(false);
    }

    private boolean switchToAlternative(boolean differentSourceOnly) {
        if (list == null || pos < 0 || pos >= list.size()) return false;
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
                differentSourceOnly, cur.sourceName);
        for (Channel alt : ordered) {
            forcedUrl = alt.url;
            uaFallback = false;
            currentUa = UA_DEFAULT;
            successRecorded = false;
            firstFrameSeen = false;
            tracksKnown = false;
            hasVideoTrack = false;
            audioTrackDisabled = false;
            textTrackDisabled = false;
            pendingSubs = null;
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

    private void handleStall(final Diagnosis.Cause cause) {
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

    private void rebuildPlayer() {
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
    private void onStreamEnded() {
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

    private void showStreamError(String message, String detail) {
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

    private String streamErrorMessage(StreamErrors.Kind kind) {
        return streamErrorMessage(kind, "");
    }

    private String streamErrorMessage(StreamErrors.Kind kind, String detail) {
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


    /** Default sleep timer engine: arm once per player session from
     *  the Settings value; the in-player row can still change it. */
    private void armDefaultSleep() {
        if (sleepDefaultArmed) return;
        sleepDefaultArmed = true;
        int min = SettingsPolicy.sleepDefaultMin(StoreSettings.settingInt("sleepdef", 0));
        if (min <= 0) return;
        sleepMin = min;
        sleepDeadlineMs = SleepPolicy.deadlineMs(min, System.currentTimeMillis());
        postDelayed(sleepTask, min * 60_000L);
        Guard.log(Level.INFO, "player", "default sleep timer armed " + min + "min");
    }

    /** Ask-me resume: viewer chooses resume vs start over. */
    private void showResumeAsk() {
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

    /** Volume normalisation engine: DynamicsProcessing compressor +
     *  limiter on the player audio session (API 28+), LoudnessEnhancer
     *  fallback below that. Any failure leaves plain audio, logged. */
    private void applyVolNorm() {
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

    private void releaseVolNorm() {
        try { if (dynamics != null) { dynamics.setEnabled(false); dynamics.release(); } }
        catch (Throwable ignored) { Guard.ignored("player", ignored); }
        dynamics = null;
        try { if (loudness != null) { loudness.setEnabled(false); loudness.release(); } }
        catch (Throwable ignored) { Guard.ignored("player", ignored); }
        loudness = null;
    }

    private void onFail(PlaybackException error) {
        if (!currentGenMatches()) return; // stale item's error
        stableSinceMs = 0;
        bufferDeadlineAt = 0;
        cancelDelayed(stableResetTask);
        String playKey = currentPlayKey();
        if (playKey != null && !playKey.isEmpty()) triedUrls.add(playKey);
        String detail = error == null ? "" : error.getErrorCodeName();
        Throwable c = error == null ? null : error.getCause();
        while (c != null && !(c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)) c = c.getCause();
        int httpCode = -1;
        if (c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
            httpCode = ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) c).responseCode;
            detail += " HTTP " + httpCode;
        }
        StreamErrors.Kind kind = StreamErrors.classify(httpCode, detail);
        Guard.log(Level.ERROR, "player", "playback failed: " + detail + " kind=" + kind);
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
            textTrackDisabled = true;
            Guard.count("player.error.textTrackDisabled");
            Guard.log(Level.WARN, "player",
                    "text track error: disabling subtitles, playback continues");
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
                decoderLowerRetried = true;
                decoderCap1080 = true;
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
            if (switchToAlternative()) return;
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
            if (switchToAlternative(true)) return;
            showStreamError(getString(R.string.err_limit), detail);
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
