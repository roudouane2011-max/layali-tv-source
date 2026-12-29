package dev.layali.tv.guard;

import android.app.ActivityManager;
import android.content.Context;
import android.os.SystemClock;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;

import java.io.IOException;
import java.util.Locale;

import dev.layali.tv.R;

/**
 * Watches one ExoPlayer instance: records every error / stall / dropped frame, explains each stall,
 * warns BEFORE a stall when the buffer runs low, and reports the cause to the activity.
 * All callbacks arrive on the main thread.
 */
public final class PlayerGuard implements AnalyticsListener {
    public interface Callback {
        void onStall(Diagnosis.Cause cause, long durationMs);
        /** First video frame actually rendered for the current item.
         *  Playback "success" health is recorded here, not on READY:
         *  READY with a black screen is not a working stream. */
        default void onFirstFrame() {}
    }

    private final Context ctx;
    private final ExoPlayer player;
    private final Callback cb;
    private final RollingSum drops = new RollingSum(10_000);
    private final RollingSum underruns = new RollingSum(10_000);
    private final RollingSum loadErrs = new RollingSum(10_000);
    private final ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();

    private volatile long bandwidthBps;
    private long startedAt, stallStart = -1, bufferedBefore, lastBufferedMs, lastBwLog, seekAt = -100000;
    private long lastPosMs = -1, posStuckSince = -1;
    private boolean frozenReported;
    private boolean everReady, swDecoderAlerted, firstFrameLogged;
    private int lowBufTicks, stalls;
    private long stallTotalMs;
    private String lastFmt = "", decoder = "-", lastAudioFmt = "", audioDecoder = "-";

    private static boolean capsLogged;

    /** Hardware codec ceiling by name (v1.111): HEVC/AVC decoder,
     *  max size, hardware or software — so a 4K/HEVC verdict in
     *  diagnostics names the device limit instead of guessing. */
    static void logCodecCaps() {
        if (capsLogged) return;
        capsLogged = true;
        try {
            android.media.MediaCodecList list =
                    new android.media.MediaCodecList(
                            android.media.MediaCodecList.REGULAR_CODECS);
            for (String mime : new String[]{"video/hevc", "video/avc"}) {
                String best = "none";
                int bestPx = 0;
                for (android.media.MediaCodecInfo info : list.getCodecInfos()) {
                    if (info.isEncoder()) continue;
                    boolean supports = false;
                    for (String m : info.getSupportedTypes())
                        if (mime.equalsIgnoreCase(m)) supports = true;
                    if (!supports) continue;
                    try {
                        android.media.MediaCodecInfo.VideoCapabilities vc =
                                info.getCapabilitiesForType(mime).getVideoCapabilities();
                        if (vc == null) continue;
                        int px = vc.getSupportedWidths().getUpper()
                                * vc.getSupportedHeights().getUpper();
                        boolean hw = !info.getName().toLowerCase(Locale.ROOT)
                                .startsWith("c2.android")
                                && !info.getName().toLowerCase(Locale.ROOT)
                                .startsWith("omx.google");
                        if (px > bestPx) {
                            bestPx = px;
                            best = info.getName() + " max "
                                    + vc.getSupportedWidths().getUpper() + "x"
                                    + vc.getSupportedHeights().getUpper()
                                    + (hw ? " hw" : " sw");
                        }
                    } catch (Throwable ignored) { }
                }
                Guard.log(Level.INFO, "player", "codec cap " + mime + ": " + best);
            }
        } catch (Throwable ignored) { }
    }


    /** Does ANY decoder on this device fit the stream? 1 yes, 0 no, -1 unknown.
     *  Checks size, frame rate and (for 10-bit) the decoder profile list. */
    static int probeDecoder(String mime, int w, int h, float fps, boolean tenBit) {
        if (mime == null || mime.isEmpty() || w <= 0 || h <= 0) return -1;
        try {
            android.media.MediaCodecList list = new android.media.MediaCodecList(
                    android.media.MediaCodecList.REGULAR_CODECS);
            for (android.media.MediaCodecInfo info : list.getCodecInfos()) {
                if (info.isEncoder()) continue;
                boolean has = false;
                for (String m : info.getSupportedTypes()) if (mime.equalsIgnoreCase(m)) has = true;
                if (!has) continue;
                android.media.MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(mime);
                android.media.MediaCodecInfo.VideoCapabilities vc = caps.getVideoCapabilities();
                if (vc == null) continue;
                boolean fits = fps > 0 ? vc.areSizeAndRateSupported(w, h, fps) : vc.isSizeSupported(w, h);
                if (!fits) continue;
                if (tenBit && !supportsTenBit(mime, caps)) continue;
                return 1;
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static boolean supportsTenBit(String mime,
                                          android.media.MediaCodecInfo.CodecCapabilities caps) {
        for (android.media.MediaCodecInfo.CodecProfileLevel pl : caps.profileLevels) {
            if ("video/hevc".equalsIgnoreCase(mime)
                    && (pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                    || pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10)) {
                return true;
            }
            if ("video/avc".equalsIgnoreCase(mime)
                    && pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10) {
                return true;
            }
            if ("video/x-vnd.on2.vp9".equalsIgnoreCase(mime)
                    && pl.profile == android.media.MediaCodecInfo.CodecProfileLevel.VP9Profile2) {
                return true;
            }
        }
        return !"video/hevc".equalsIgnoreCase(mime) && !"video/avc".equalsIgnoreCase(mime)
                && !"video/x-vnd.on2.vp9".equalsIgnoreCase(mime);
    }

    private static boolean looksTenBit(Format f) {
        if (f == null) return false;
        if (f.colorInfo != null && f.colorInfo.lumaBitdepth > 8) return true;
        String c = f.codecs == null ? "" : f.codecs.toLowerCase(Locale.ROOT);
        return c.startsWith("hvc1.2.") || c.startsWith("hev1.2.");
    }

    private static String supportName(int s) {
        if (s == C.FORMAT_HANDLED) return "handled";
        if (s == C.FORMAT_EXCEEDS_CAPABILITIES) return "exceeds";
        if (s == C.FORMAT_UNSUPPORTED_TYPE || s == C.FORMAT_UNSUPPORTED_SUBTYPE
                || s == C.FORMAT_UNSUPPORTED_DRM) return "unsupported";
        return "";
    }

    /** One WARN/ERROR line naming the failing layer, the stream format,
     *  the decoder and the device-capability check; then an adb-readable export. */
    private void logVerdict(PlaybackException e, String name, Throwable root, int httpCode) {
        try {
            FailureVerdict.Input in = new FailureVerdict.Input();
            in.errorCode = name;
            in.rootClass = root.getClass().getSimpleName();
            in.rootMessage = root.getMessage() == null ? "" : root.getMessage();
            in.httpCode = httpCode;
            Format f = null;
            if (e instanceof ExoPlaybackException) {
                ExoPlaybackException ee = (ExoPlaybackException) e;
                if (ee.type == ExoPlaybackException.TYPE_RENDERER) {
                    f = ee.rendererFormat;
                    in.support = supportName(ee.rendererFormatSupport);
                }
            }
            if (f == null || f.sampleMimeType == null
                    || !f.sampleMimeType.startsWith("video/")) {
                Format v = player.getVideoFormat();
                if (v != null) f = v;
            }
            if (f != null) {
                in.videoMime = f.sampleMimeType == null ? "" : f.sampleMimeType;
                in.width = Math.max(0, f.width);
                in.height = Math.max(0, f.height);
                in.fps = f.frameRate > 0 ? f.frameRate : 0;
                in.bitrate = Math.max(0, f.bitrate);
                in.tenBit = looksTenBit(f);
                if (in.videoMime.startsWith("video/")) {
                    in.codecProbe = probeDecoder(in.videoMime, in.width, in.height, in.fps, in.tenBit);
                }
            }
            in.decoderName = decoder;
            FailureVerdict.Verdict v = FailureVerdict.decide(in);
            Guard.count("player.verdict." + v.layer);
            Guard.log(Level.ERROR, "verdict", v.line());
            Guard.exportForAdb();
        } catch (Throwable ignored) {
            // diagnostics must never break playback
        }
    }

    public PlayerGuard(Context ctx, ExoPlayer player, Callback cb) {
        logCodecCaps();
        this.ctx = ctx.getApplicationContext();
        this.player = player;
        this.cb = cb;
    }

    /** A new channel / item starts. */
    public void begin(String name, String kind) {
        everReady = false;
        firstFrameLogged = false;
        stallStart = -1;
        lastPosMs = -1;
        posStuckSince = -1;
        frozenReported = false;
        lowBufTicks = 0;
        lastFmt = "";
        lastAudioFmt = "";
        startedAt = SystemClock.elapsedRealtime();
        Guard.log(Level.INFO, "player", "start [" + kind + "]"); // no title (sanitised)
    }

    /** The user seeked: the next buffering is expected, not a stall. */
    public void noteSeek() { seekAt = SystemClock.elapsedRealtime(); }

    // ------------------------------------------------------------ analytics

    @Override public void onPlaybackStateChanged(EventTime t, int state) {
        long now = SystemClock.elapsedRealtime();
        if (state == Player.STATE_BUFFERING) {
            if (everReady && stallStart < 0 && now - seekAt > 2000) {
                stallStart = now;
                bufferedBefore = lastBufferedMs;
            }
        } else if (state == Player.STATE_READY) {
            everReady = true;
            if (stallStart >= 0) {
                long dur = now - stallStart;
                stallStart = -1;
                finishStall(dur, now);
            }
        } else if (state == Player.STATE_ENDED) {
            Guard.log(Level.INFO, "player", "ended");
        }
    }

    private void finishStall(long dur, long now) {
        if (dur < 600) return;
        Diagnosis.Input in = new Diagnosis.Input();
        in.bufferedBeforeMs = bufferedBefore;
        in.bandwidthBps = bandwidthBps;
        in.videoBitrateBps = videoBitrate();
        in.droppedFrames = (int) drops.sum(now);
        in.audioUnderruns = (int) underruns.sum(now);
        in.loadErrors = (int) loadErrs.sum(now);
        in.uiBlocks = Guard.uiBlocksLast();
        in.lowMemory = lowMemory();
        Diagnosis.Cause cause = Diagnosis.classify(in);
        stalls++;
        stallTotalMs += dur;
        Guard.count("player.stall");
        Guard.count("player.stall.cause." + cause.name().toLowerCase(Locale.ROOT));
        Level lv = dur >= 3000 ? Level.ERROR : Level.WARN;
        Guard.log(lv, "player", String.format(Locale.US,
                "stall %.1fs cause=%s bufBefore=%.1fs net=%s stream=%s drops=%d underruns=%d loadErr=%d uiBlocks=%d",
                dur / 1000.0, cause, in.bufferedBeforeMs / 1000.0, mbps(in.bandwidthBps), mbps(in.videoBitrateBps),
                in.droppedFrames, in.audioUnderruns, in.loadErrors, in.uiBlocks));
        Guard.alert(lv, ctx.getString(R.string.alert_stall,
                String.format(Locale.US, "%.1f", dur / 1000.0), causeLabel(cause)));
        cb.onStall(cause, dur);
    }

    @Override public void onPlayerError(EventTime t, PlaybackException e) {
        String name = e.getErrorCodeName();
        Throwable c = e.getCause();
        while (c != null && !(c instanceof HttpDataSource.InvalidResponseCodeException)) c = c.getCause();
        String http = c != null ? " http=" + ((HttpDataSource.InvalidResponseCodeException) c).responseCode : "";
        Throwable root = e.getCause() != null ? e.getCause() : e;
        Guard.count("player.error");
        Guard.count("player.error." + name);
        int httpCode = c != null
                ? ((HttpDataSource.InvalidResponseCodeException) c).responseCode : 0;
        String cls = dev.layali.tv.DiagPolicy.classifyStreamError(
                name, root.getClass().getSimpleName(), httpCode);
        Guard.count("player.error.class." + cls);
        Guard.crumb("player error " + cls);
        Guard.log(Level.ERROR, "player", "error " + name + http + " cause=" + root.getClass().getSimpleName()
                + ": " + root.getMessage());
        logVerdict(e, name, root, httpCode);
        // No alert here (v1.111): PlayerActivity.onFail owns the ONE
        // user-facing message; this guard only logs/counts. Two
        // messages for one error (red banner + dialog) was the defect.
    }

    @Override public void onLoadError(EventTime t, LoadEventInfo info, MediaLoadData data,
                                      IOException error, boolean wasCanceled) {
        if (wasCanceled) return;
        loadErrs.add(SystemClock.elapsedRealtime(), 1);
        Guard.count("player.loadError");
        Guard.log(Level.WARN, "net", "load error " + error.getClass().getSimpleName() + ": " + error.getMessage());
    }

    @Override public void onDroppedVideoFrames(EventTime t, int dropped, long elapsedMs) {
        drops.add(SystemClock.elapsedRealtime(), dropped);
        Guard.count("player.droppedFrames", dropped);
        if (dropped >= 10) {
            Guard.log(Level.WARN, "player", "dropped " + dropped + " frames in " + elapsedMs + " ms");
        }
    }

    @Override public void onAudioUnderrun(EventTime t, int bufferSize, long bufferSizeMs, long elapsedSinceLastFeedMs) {
        underruns.add(SystemClock.elapsedRealtime(), 1);
        Guard.count("player.audioUnderrun");
        Guard.log(Level.WARN, "player", "audio underrun (buffer " + bufferSizeMs + " ms, since last feed "
                + elapsedSinceLastFeedMs + " ms)");
    }

    @Override public void onBandwidthEstimate(EventTime t, int totalLoadTimeMs, long totalBytesLoaded, long bitrateEstimate) {
        bandwidthBps = bitrateEstimate;
        long now = SystemClock.elapsedRealtime();
        if (now - lastBwLog > 30_000) {
            lastBwLog = now;
            Guard.log(Level.INFO, "net", "bandwidth estimate " + mbps(bitrateEstimate));
        }
    }

    @Override public void onAudioDecoderInitialized(EventTime t, String decoderName, long initializedTimestampMs,
                                                    long initializationDurationMs) {
        audioDecoder = decoderName;
        Guard.log(Level.INFO, "player", "audio decoder " + decoderName + " (init " + initializationDurationMs + " ms)");
    }

    @Override public void onVideoDecoderInitialized(EventTime t, String decoderName, long initializedTimestampMs,
                                                    long initializationDurationMs) {
        decoder = decoderName;
        Guard.log(Level.INFO, "player", "video decoder " + decoderName + " (init " + initializationDurationMs + " ms)");
        String low = decoderName.toLowerCase(Locale.ROOT);
        boolean software = low.startsWith("c2.android") || low.startsWith("omx.google") || low.contains(".sw.");
        if (software) {
            Guard.count("player.softwareDecoder");
            Guard.log(Level.WARN, "player", "software video decoder in use: " + decoderName);
            if (!swDecoderAlerted) {
                swDecoderAlerted = true;
                Guard.alert(Level.WARN, ctx.getString(R.string.alert_sw_decoder, decoderName));
            }
        }
    }

    @Override public void onRenderedFirstFrame(EventTime t, Object output, long renderTimeMs) {
        if (firstFrameLogged) return; // fires again after stalls/rebuffers; only the first counts
        firstFrameLogged = true;
        cb.onFirstFrame();
        long ttff = SystemClock.elapsedRealtime() - startedAt;
        Guard.log(ttff > 6000 ? Level.WARN : Level.INFO, "player", "first frame after " + ttff + " ms");
        if (ttff > 6000) {
            Guard.alert(Level.WARN, ctx.getString(R.string.alert_slow_start,
                    String.format(Locale.US, "%.1f", ttff / 1000.0)));
        }
    }

    // ------------------------------------------------------------ 1 Hz sampler (called by the activity)

    public void tick() {
        // Frozen-frame watchdog: READY + playing but position stuck
        // >=6s (picture frozen, no buffering state) -> stall path.
        try {
            long now = SystemClock.elapsedRealtime();
            if (everReady && player.getPlaybackState() == Player.STATE_READY
                    && player.getPlayWhenReady() && now - seekAt > 2000) {
                long pos = player.getCurrentPosition();
                if (lastPosMs >= 0 && Math.abs(pos - lastPosMs) < 250) {
                    if (posStuckSince < 0) posStuckSince = now;
                    if (now - posStuckSince >= 6_000 && !frozenReported) {
                        frozenReported = true;
                        Guard.count("player.frozen");
                        Guard.log(Level.ERROR, "player",
                                "frozen frame 6s at pos=" + pos);
                        cb.onStall(Diagnosis.Cause.NETWORK, now - posStuckSince);
                    }
                } else {
                    posStuckSince = -1;
                    frozenReported = false;
                }
                lastPosMs = pos;
            } else {
                posStuckSince = -1;
                lastPosMs = -1;
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        long buf = player.getTotalBufferedDuration();
        lastBufferedMs = buf;
        int st = player.getPlaybackState();
        if (everReady && st == Player.STATE_READY && player.getPlayWhenReady() && buf < 1000) {
            if (++lowBufTicks == 3) {
                Guard.log(Level.WARN, "player", String.format(Locale.US, "buffer low (%.1fs) - a stall is likely", buf / 1000.0));
                Guard.alert(Level.WARN, ctx.getString(R.string.alert_low_buffer, String.format(Locale.US, "%.1f", buf / 1000.0)));
            }
        } else {
            lowBufTicks = 0;
        }
        String f = videoFormat();
        if (!f.equals(lastFmt)) {
            lastFmt = f;
            Guard.log(Level.INFO, "player", "video " + f);
        }
        String af = audioFormat();
        if (!af.equals(lastAudioFmt)) {
            lastAudioFmt = af;
            Guard.log(Level.INFO, "player", "audio " + af + " dec=" + audioDecoder);
        }
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        if (used > rt.maxMemory() * 0.88) {
            Guard.count("app.heapHigh");
            Guard.log(Level.WARN, "app", "heap " + (used * 100 / rt.maxMemory()) + "% of " + (rt.maxMemory() >> 20) + "MB");
        }
    }

    /** One-line HUD text. */
    public String hud() {
        long buf = lastBufferedMs;
        return String.format(Locale.US,
                "state %s  buf %.1fs  net %s%nvideo %s  dec %s%naudio %s  dec %s%nstalls %d (%.1fs)  drops %d  errors %d  buffer-level %d",
                stateName(player.getPlaybackState()), buf / 1000.0, mbps(bandwidthBps), videoFormat(), decoder,
                audioFormat(), audioDecoder,
                stalls, stallTotalMs / 1000.0, Guard.events().get("player.droppedFrames"),
                Guard.events().get("player.error"), Guard.watchdog().level());
    }

    /** Selected audio coverage, e.g. "mp4a-latm ar 2ch 48kHz 128kbps" — silently absent audio shows up here. */
    public String audioFormat() {
        Format f = player.getAudioFormat();
        if (f == null) return "-";
        StringBuilder sb = new StringBuilder();
        if (f.sampleMimeType != null) {
            String m = f.sampleMimeType;
            sb.append(m.substring(m.indexOf('/') + 1));
        }
        if (f.language != null && !f.language.isEmpty()) sb.append(' ').append(f.language);
        if (f.channelCount > 0) sb.append(' ').append(f.channelCount).append("ch");
        if (f.sampleRate > 0) sb.append(' ').append(f.sampleRate / 1000).append("kHz");
        if (f.bitrate > 0) sb.append(' ').append(mbps(f.bitrate));
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // ------------------------------------------------------------ helpers

    private long videoBitrate() {
        Format f = player.getVideoFormat();
        if (f == null) return 0;
        if (f.bitrate > 0) return f.bitrate;
        if (f.averageBitrate > 0) return f.averageBitrate;
        return 0;
    }

    private String videoFormat() {
        Format f = player.getVideoFormat();
        if (f == null) return "-";
        StringBuilder sb = new StringBuilder();
        if (f.width > 0) sb.append(f.width).append('x').append(f.height);
        if (f.sampleMimeType != null) {
            String m = f.sampleMimeType;
            sb.append(' ').append(m.substring(m.indexOf('/') + 1));
        }
        if (f.bitrate > 0) sb.append(' ').append(mbps(f.bitrate));
        if (f.frameRate > 0) sb.append(' ').append(Math.round(f.frameRate)).append("fps");
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private boolean lowMemory() {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            am.getMemoryInfo(mem);
            return mem.lowMemory;
        } catch (Throwable t) {
            return false;
        }
    }

    public String causeLabel(Diagnosis.Cause c) {
        switch (c) {
            case NETWORK: return ctx.getString(R.string.cause_network);
            case SERVER: return ctx.getString(R.string.cause_server);
            case DECODER: return ctx.getString(R.string.cause_decoder);
            case AUDIO: return ctx.getString(R.string.cause_audio);
            case MEMORY: return ctx.getString(R.string.cause_memory);
            case UI: return ctx.getString(R.string.cause_ui);
            default: return ctx.getString(R.string.cause_unknown);
        }
    }

    private static String mbps(long bps) {
        return bps <= 0 ? "?" : String.format(Locale.US, "%.1fMbps", bps / 1_000_000.0);
    }

    private static String stateName(int s) {
        switch (s) {
            case Player.STATE_IDLE: return "IDLE";
            case Player.STATE_BUFFERING: return "BUFFERING";
            case Player.STATE_READY: return "READY";
            case Player.STATE_ENDED: return "ENDED";
            default: return String.valueOf(s);
        }
    }
}
