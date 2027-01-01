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
public class PlayerActivity extends PlayerActivityLayer4 {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        list = Catalog.get().playlist();
        pos = getIntent().getIntExtra("pos", 0);
        if (list.isEmpty() || pos < 0 || pos >= list.size()) { finish(); return; }
        contentModeStr = PlayerFormats.contentModeOf(list.get(pos));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
    }

    @Override protected void onResume() {
        super.onResume();
        SbSync.setPlaybackActive(true);
    }

    @Override protected void onPause() {
        SbSync.setPlaybackActive(false);
        super.onPause();
    }


    View build() {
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
                new int[]{DesignTokens.COLOR_DD12071F, DesignTokens.COLOR_0012071F}));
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
        epgBar.setProgressBackgroundTintList(ColorStateList.valueOf(DesignTokens.COLOR_33FFFFFF));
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
        hud.setTextColor(DesignTokens.COLOR_FFA7F3D0);
        hud.setPadding(dp(12), dp(8), dp(12), dp(8));
        hud.setBackground(Theme.rounded(this, DesignTokens.COLOR_B312071F, 10));
        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        hl.topMargin = dp(96);
        hl.setMarginEnd(dp(20));
        root.addView(hud, hl);

        // controls (bottom): ONE consistent bar (owner defect
        // 2026-12-24: gradient panel covered only the right half with
        // a hard vertical edge, icons clustered off-centre, seek row
        // overlapped the bar). The gradient now spans the full
        // screen width on the scroll container, icons are centred
        // in a screen-wide row with uniform boxes/margins, and the
        // seek row sits exactly above the bar (see its bottomMargin).
        LinearLayout ctl = new LinearLayout(this);
        ctl.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // v1.146 transport never mirrors in RTL
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);
        ctl.setPadding(dp(28), dp(16), dp(28), dp(16));
        ctl.setMinimumWidth(getResources().getDisplayMetrics().widthPixels);
        // Floating symbols only (owner decision): no text buttons, no fill;
        // gold is the focused symbol's colour only.
        ImageView back = playerSymbol(R.drawable.ic_player_back, getString(R.string.player_back));
        ImageView prev = playerSymbol(R.drawable.ic_skip_prev, getString(R.string.player_prev));
        ImageView subsBtn = playerSymbol(R.drawable.ic_nav_subs, getString(R.string.player_subs));
        ImageView guideBtn = playerSymbol(R.drawable.ic_nav_guide, getString(R.string.player_epg));
        guidePill = guideBtn;
        subsPill = subsBtn;
        ImageView channelsBtn = playerSymbol(R.drawable.ic_nav_live, getString(R.string.player_channels));
        channelsPill = channelsBtn;
        prevPill = prev;
        ImageView playerSettingsBtn = playerSymbol(R.drawable.ic_nav_settings, getString(R.string.player_settings));
        settingsPill = playerSettingsBtn;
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
                if (playerSettingsPanel != null && playerSettingsPanel.getVisibility() == View.VISIBLE) closeOpenPanel();
                else showPlayerSettings();
            }
        });
        subsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleTracks(C.TRACK_TYPE_TEXT); }
        });
        guideBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (guidePanel != null && guidePanel.getVisibility() == View.VISIBLE) closeOpenPanel();
                else showGuide();
            }
        });
        channelsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (channelsWrap != null && channelsWrap.getVisibility() == View.VISIBLE) closeOpenPanel();
                else showChannels();
            }
        });
        ctl.setVisibility(View.GONE);
        controls = ctl;
        // Scrollable so all nine pills stay reachable on narrow phone screens.
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{DesignTokens.COLOR_DD12071F, DesignTokens.COLOR_0012071F}));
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
                Toast.makeText(((PlayerActivity) PlayerActivity.this), now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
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
        zapView.setBackground(Theme.rounded(this, DesignTokens.COLOR_CC1A0C2E, 18));
        zapView.setVisibility(View.GONE);
        FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        zlp.topMargin = dp(118);
        root.addView(zapView, zlp);

        // error box
        LinearLayout eb = new LinearLayout(this);
        eb.setOrientation(LinearLayout.VERTICAL);
        eb.setGravity(Gravity.CENTER);
        eb.setPadding(dp(28), dp(22), dp(28), dp(22));
        eb.setBackground(Theme.rounded(this, DesignTokens.COLOR_E61A0C2E, 20));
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
        er.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // v1.146 transport never mirrors in RTL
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
        trackList.setBackground(Theme.rounded(this, DesignTokens.COLOR_E61A0C2E, 20));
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
        guideList.setBackground(Theme.rounded(this, DesignTokens.COLOR_E61A0C2E, 20));
        gsv.addView(guideList, new ViewGroup.LayoutParams(MATCH, WRAP));
        gsv.setVisibility(View.GONE);
        guidePanel = gsv;
        root.addView(gsv, new FrameLayout.LayoutParams(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH + dp(30), Gravity.CENTER));

        // live channel list panel, filled by showChannels() (RecyclerView: big lists stay lazy).
        // Header chips (All / Favorites / categories / previous channel) sit above the lazy rows.
        LinearLayout cwrap = new LinearLayout(this);
        cwrap.setOrientation(LinearLayout.VERTICAL);
        cwrap.setBackground(Theme.rounded(this, DesignTokens.COLOR_E61A0C2E, 20));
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
        channelsAdapter = new PlayerChannelsAdapter((PlayerActivity) PlayerActivity.this);
        channelsPanel.setAdapter(channelsAdapter);
        cwrap.addView(channelsPanel, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        channelsWrap = cwrap;
        root.addView(cwrap, new FrameLayout.LayoutParams(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(32)), panelH + dp(30), Gravity.CENTER));

        // ---- movie/series transport: big center buttons + seek bar (hidden in live mode)
        centerRow = new LinearLayout(this);
        centerRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // v1.146 transport never mirrors in RTL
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
        seekRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // v1.146 transport never mirrors in RTL
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(dp(28), dp(8), dp(28), dp(8));
        seekBar = new android.widget.SeekBar(this);
        seekBar.setProgressTintList(ColorStateList.valueOf(Theme.ACCENT));
        seekBar.setSecondaryProgressTintList(ColorStateList.valueOf(DesignTokens.COLOR_55FFFFFF));
        seekBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        seekBar.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1f));
        seekBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && timeText != null) timeText.setText(PlayerFormats.fmt(progress) + " / " + PlayerFormats.fmt(sb.getMax()));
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
        // Exactly above the controls bar: icon box (50dp TV / 46dp
        // phone) + its 16+16dp padding. The old fixed 88dp overlapped
        // the 114dp bar, so seek/time sat inside the icon row zone.
        srl.bottomMargin = dp(UiAdaptive.isTV(this) ? 82 : 78);
        root.addView(seekRow, srl);

        // ---- in-player settings sheet (YouTube-style rows: quality / speed / subtitles / audio)
        android.widget.ScrollView psv = new android.widget.ScrollView(this);
        playerSettingsList = new LinearLayout(this);
        playerSettingsList.setOrientation(LinearLayout.VERTICAL);
        playerSettingsList.setPadding(dp(16), dp(16), dp(16), dp(16));
        playerSettingsList.setBackground(Theme.rounded(this, DesignTokens.COLOR_E61A0C2E, 20));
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


    // ------------------------------------------------------------------ keys

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            // BACK ladder: panel first (focus back to its opener),
            // then controls, then the player itself. One panel only:
            // the old handler hid every panel at once.
            if (anyPanelVisible() && e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                closeOpenPanel();
                return true;
            }
            // Focus trap: arrows never escape an open panel to the
            // controls/seek bar behind it (TV remote).
            if (anyPanelVisible() && UiAdaptive.isTV(this)
                    && panelTrapKey(e))
                return true;
            if ("live".equals(contentModeStr) && !anyPanelVisible()) {
                int digit = PlayerFormats.zapDigit(e.getKeyCode());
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


    /** Full live channel list inside the player: numbered like typed channel numbers,
     *  with All / Favorites / category chips, EPG now/next per row and a previous-channel entry. */
    void showChannels() {
        if (!"live".equals(contentModeStr) || list == null || list.isEmpty() || channelsWrap == null) return;
        rememberPanelOpener(channelsPill);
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
}
