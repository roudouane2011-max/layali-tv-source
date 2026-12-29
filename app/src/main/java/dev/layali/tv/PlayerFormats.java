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
/** Extracted static helpers from PlayerActivity.java. */
public final class PlayerFormats {
    private PlayerFormats() {}
    /** Player flavour by content: series episodes and movie files get their own behaviour.
     *  URL shape wins when it is explicit; otherwise Channel.kind()
     *  (group/name classification) decides, so an HLS or
     *  extensionless movie filed under a movies group is no longer
     *  misread as live and denied subtitle fetching (audit
     *  2026-12-27). kind() itself reads live brands filed inside
     *  VOD groups as live, so those stay live here too. */
    public static String contentModeOf(Channel c) {
        if (c == null) return "live";
        String u = c.url == null ? "" : c.url.toLowerCase(Locale.ROOT);
        if (u.contains("/series/")) return "series";
        if (u.contains("/movie/") || "movie-file".equals(kindOf(c.url))) return "movies";
        int kind = c.kind();
        if (kind == Channel.KIND_SERIES) return "series";
        if (kind == Channel.KIND_MOVIE) return "movies";
        return "live";
    }

    public static String trackDescriptor(Format f, int type) {
        // Normalized so an "ara" track and its saved "ar" choice match.
        String lang = SubtitleFetcher.normLang(f.language);
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String extra = type == C.TRACK_TYPE_AUDIO ? String.valueOf(f.channelCount)
                : type == C.TRACK_TYPE_VIDEO ? (f.width + "x" + f.height + "@" + f.bitrate)
                : String.valueOf(f.bitrate);
        return lang + "|" + mime + "|" + extra;
    }

    /** Subtitle language priority from the "sublang" setting
     *  (0=auto, 1=ar>…, 2=en>…). Auto is Arabic-first: this is an
     *  Arabic-first player, and an English device language used to
     *  rank English subtitles above Arabic ones. The device
     *  language still follows Arabic. (Audio keeps its own
     *  device-first order in preferredLangs().) */
    public static String[] preferredSubLangs() {
        int mode = StoreSettings.settingInt("sublang", 0);
        if (mode == 1) return new String[]{"ar", "en", "fr"};
        if (mode == 2) return new String[]{"en", "ar", "fr"};
        LinkedHashSet<String> s = new LinkedHashSet<>();
        s.add("ar");
        String d = SubtitleFetcher.normLang(Locale.getDefault().getLanguage());
        if (!d.isEmpty() && !"und".equals(d)) s.add(d);
        s.add("en");
        s.add("fr");
        return s.toArray(new String[0]);
    }

    public static int prioIndex(String[] prio, String lang) {
        return SubtitleFetcher.prioIndex(prio, lang);
    }

    public static String shortMime(String mime) {
        if (mime == null) return "?";
        String m = mime.substring(mime.indexOf('/') + 1);
        if (m.contains("mp4a")) return "AAC";
        if (m.contains("eac3")) return "E-AC3";
        if (m.contains("ac3")) return "AC3";
        if (m.contains("dts")) return "DTS";
        if (m.contains("opus")) return "Opus";
        return m;
    }

    /**
     * Clock text ("HH:mm") for every screen that shows a time.
     *
     * Locale.US, NOT Locale.getDefault(): on an Arabic system the default
     * locale renders the same pattern with Arabic-Indic digits (U+0660..U+0669),
     * which is what gate check 3 forbids in the sources — it simply could not
     * see it happening at runtime. The duration helper below (fmt) already
     * pinned Locale.US, so the app was showing Western digits in the seek bar
     * and Eastern ones in the EPG line (audit 2026-12-28, P0-3).
     *
     * The formatter is static: SimpleDateFormat is not thread-safe but it is
     * cheap to reuse, and these calls are all on the UI thread (a per-call
     * construction was also allocating on every guide frame tick).
     */
    private static final SimpleDateFormat HM =
            new SimpleDateFormat("HH:mm", Locale.US);

    public static String timeFmt(long ms) {
        return HM.format(new Date(ms));
    }

    /** A full timestamp, same digit rule (diagnostics and health rows). */
    private static final SimpleDateFormat DATE_HM =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

    public static String dateFmt(long ms) {
        return DATE_HM.format(new Date(ms));
    }

    public static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Digit (0-9) for a number key on the remote, keypad or keyboard; else -1. */
    public static int zapDigit(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)
            return keyCode - KeyEvent.KEYCODE_0;
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9)
            return keyCode - KeyEvent.KEYCODE_NUMPAD_0;
        return -1;
    }

    public static String[] preferredLangs() {
        LinkedHashSet<String> s = new LinkedHashSet<>();
        String d = Locale.getDefault().getLanguage();
        int mode = StoreSettings.settingInt("audiolang", 0);
        if (mode == 1) { s.add("ar"); s.add("en"); }
        else if (mode == 2) { s.add("en"); s.add("ar"); }
        else { if (d != null && !d.isEmpty()) s.add(d); s.add("ar"); s.add("en"); }
        if (d != null && !d.isEmpty()) s.add(d);
        return s.toArray(new String[0]);
    }

    public static String trackLabel(Format f, int type) {
        StringBuilder sb = new StringBuilder();
        if (f.label != null && !f.label.isEmpty()) sb.append(f.label);
        else {
            String lang = SubtitleFetcher.normLang(f.language);
            sb.append(lang.isEmpty() ? "und" : lang);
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

    public static String kindOf(String url) {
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
}
