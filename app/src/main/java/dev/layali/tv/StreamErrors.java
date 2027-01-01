package dev.layali.tv;

import java.util.ArrayDeque;

/**
 * Streaming error classification + retry ladder (Siro rules, pure).
 * Permanent failures (auth/limit 401/403/456, gone 404/410, codec/DRM)
 * get ZERO retries of the same URL — retrying cannot heal them; the
 * player fails over to another source copy or shows an honest message.
 * Transient failures climb 1/2/4/8/15 s. A flap budget caps reconnects
 * so a flapping line cannot loop forever.
 */
public final class StreamErrors {
    public enum Kind {
        PERMANENT_AUTH, PERMANENT_GONE, PERMANENT_CODEC, LIMIT, TRANSIENT
    }

    /** Transient retry delays (ms): 1/2/4/6/10 s. */
    public static final long[] LADDER_MS =
        {1_000, 2_000, 4_000, 6_000, 10_000};

    private StreamErrors() {}

    public static Kind classify(int httpCode, String errorCodeName) {
        if (httpCode == 429 || httpCode == 456 || httpCode == 458
                || httpCode == 509) return Kind.LIMIT;
        if (httpCode == 401 || httpCode == 402 || httpCode == 403
                || httpCode == 407 || httpCode == 451) {
            return Kind.PERMANENT_AUTH;
        }
        if (httpCode == 400 || httpCode == 404 || httpCode == 405
                || httpCode == 409 || httpCode == 410 || httpCode == 411
                || httpCode == 412 || httpCode == 413 || httpCode == 414
                || httpCode == 415 || httpCode == 416 || httpCode == 421
                || httpCode == 501) {
            return Kind.PERMANENT_GONE;
        }
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        if (n.contains("DECODER") || n.contains("DECODING")
                || n.contains("CODEC") || n.contains("DRM")
                || n.contains("FORMAT_UNSUPPORTED")
                || n.contains("PARSING_CONTAINER")
                || n.contains("PARSING_MANIFEST")
                || n.contains("AUDIO_TRACK")
                || n.contains("TEXT_TRACK")
                || n.contains("IO_CLEARTEXT")
                || n.contains("IO_FILE_NOT_FOUND")
                || n.contains("IO_NO_PERMISSION")) {
            return Kind.PERMANENT_CODEC;
        }
        return Kind.TRANSIENT;
    }

    /** Diagnostics class name for the same classification (one
     *  classifier: player and diagnostics can never disagree). */
    public static String diagClass(int httpCode, String errorCodeName,
                                   String causeClass) {
        String c = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        String k = causeClass == null ? "" : causeClass;
        if (httpCode >= 400) return "server";
        if (c.contains("DRM") || k.contains("Drm")) return "drm";
        if (c.contains("AUDIO") || k.contains("Audio")) return "audio";
        if (c.contains("TEXT") || c.contains("SUBTITLE")
                || k.contains("Subtitle")) return "subtitle";
        if (c.contains("DECODER") || c.contains("DECODING")
                || c.contains("CODEC") || k.contains("Decoder")
                || k.contains("MediaCodec")) return "codec";
        if (c.contains("PARSING") || c.contains("CONTAINER")
                || c.contains("MANIFEST") || k.contains("Parser")
                || k.contains("Extractor")) return "container";
        if (c.contains("IO") || c.contains("NETWORK")
                || c.contains("TIMEOUT") || k.contains("Http")
                || k.contains("Socket") || k.contains("UnknownHost")
                || k.contains("Connect")) return "network";
        if (c.contains("SOURCE")) return "server";
        return "unknown";
    }

    /**
     * True video codec/decoder failure (owner v1.145): the failover
     * order avoids HEVC copies and the track selector prefers AVC.
     * DRM, container and manifest parsing, and audio/text renderer
     * failures are NOT codec verdicts — an H264 copy cannot heal
     * them, and they keep their own recovery paths.
     */
    public static boolean isCodecFailure(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        if (n.contains("DRM") || n.contains("PARSING_CONTAINER")
                || n.contains("PARSING_MANIFEST")
                || n.contains("AUDIO_TRACK") || isTextTrackError(n))
            return false;
        return n.contains("DECODER") || n.contains("DECODING")
                || n.contains("CODEC");
    }

    /** Audio-renderer failure (init/write): the picture can continue
     *  with the audio track disabled instead of killing the stream. */
    public static boolean isAudioTrackError(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        return n.contains("AUDIO_TRACK");
    }

    /** Subtitle/text-renderer failure: disable text, keep playing.
     *  v1.154: the field failure arrived as a generic decoding
     *  error whose CAUSE said "Legacy decoding is disabled, can't
     *  handle application/x-subrip" — code name alone missed it
     *  and the app asked to switch server for a subtitle fault.
     *  Callers pass code + cause chain; match subtitle markers. */
    public static boolean isTextTrackError(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        return n.contains("TEXT_TRACK")
                || n.contains("X-SUBRIP")
                || n.contains("LEGACY DECODING")
                || n.contains("MEDIA3-CUES")
                || n.contains("SUBTITLE");
    }

    /** HTTP 403 is often a User-Agent rejection by the panel, not a
     *  dead credential: worth ONE retry with an alternate UA before
     *  the failure is treated as permanent auth. */
    public static boolean isUaRetryable(int httpCode) {
        return httpCode == 403;
    }

    public static boolean isPermanent(Kind k) {
        return k == Kind.PERMANENT_AUTH || k == Kind.PERMANENT_GONE
                || k == Kind.PERMANENT_CODEC;
    }

    /** Delay before retry number {@code attempt} (0-based), -1 = exhausted. */
    public static long delayForAttempt(int attempt) {
        return attempt >= 0 && attempt < LADDER_MS.length
            ? LADDER_MS[attempt] : -1;
    }

    /** Container bytes no extractor recognised: NOT a codec verdict.
     *  The source may have sent an HTML error page, a wrong MIME, or
     *  an extensionless HLS playlist the progressive sniffer cannot
     *  read. Message and recovery differ from a decoder failure. */
    public static boolean isContainerUnknown(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        return n.contains("PARSING_CONTAINER_UNSUPPORTED");
    }

    /** Decoder-init failure may be transient (previous decoder not
     *  yet released during a zap) or a real codec/resolution limit.
     *  It gets a staged recovery before any permanent verdict:
     *  1 = rebuild after release, 2 = cap at 1080p and rebuild,
     *  0 = exhausted, honest codec message. */
    public static boolean isDecoderInitFailed(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        return n.contains("DECODER_INIT_FAILED")
                || n.contains("DECODER_QUERY_FAILED");
    }

    public static int decoderRecoveryStage(boolean releaseRetried,
                                           boolean lowerRetried) {
        if (!releaseRetried) return 1;
        if (!lowerRetried) return 2;
        return 0;
    }

    public static boolean isManifestBroken(String errorCodeName) {
        String n = errorCodeName == null ? ""
                : errorCodeName.toUpperCase(java.util.Locale.ROOT);
        return n.contains("PARSING_MANIFEST");
    }

    /** Message key by kind + exact error: container-unknown and
     *  manifest failures must not be reported as codec failures. */
    public static String messageKey(Kind k, String errorCodeName) {
        if (isContainerUnknown(errorCodeName)) return "err_container";
        if (isManifestBroken(errorCodeName)) return "err_manifest";
        return messageKey(k);
    }

    /** Message key suffix for the honest localized error line. */
    public static String messageKey(Kind k) {
        switch (k) {
            case PERMANENT_AUTH: return "err_auth";
            case PERMANENT_GONE: return "err_gone";
            case PERMANENT_CODEC: return "err_codec";
            case LIMIT: return "err_limit";
            default: return "err_transient";
        }
    }

    /**
     * Flap budget: at most MAX reconnects inside WINDOW_MS. Beyond it
     * the player stops and shows the error instead of looping.
     */
    public static final class FlapBudget {
        public static final int MAX = 6;
        public static final long WINDOW_MS = 5 * 60_000L;
        private final ArrayDeque<Long> hits = new ArrayDeque<>();

        public synchronized boolean allow(long nowMs) {
            while (!hits.isEmpty() && nowMs - hits.peekFirst() > WINDOW_MS) {
                hits.removeFirst();
            }
            if (hits.size() >= MAX) return false;
            hits.addLast(nowMs);
            return true;
        }

        public synchronized int used(long nowMs) {
            while (!hits.isEmpty() && nowMs - hits.peekFirst() > WINDOW_MS) {
                hits.removeFirst();
            }
            return hits.size();
        }

        public synchronized void reset() { hits.clear(); }
    }
}
