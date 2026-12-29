package dev.layali.tv.guard;

import java.util.Locale;

/**
 * Names WHICH LAYER a fatal playback error belongs to (network, provider,
 * container, decoder capability, device resources...) from what was measured
 * at the moment of failure, and says what to do about it. Pure Java so it is
 * unit-tested off-device (test/FailureVerdictTest.java).
 */
public final class FailureVerdict {
    public enum Layer {
        NETWORK, SERVER_LIMIT, SERVER_GONE, ACCOUNT, CONTAINER, SOURCE_DATA,
        DECODER_UNSUPPORTED, DECODER_INIT, DECODER_RUNTIME, DEVICE_RESOURCE,
        AUDIO, LIVE_WINDOW, UNKNOWN
    }

    public static final class Input {
        public String errorCode = "";     // PlaybackException.getErrorCodeName()
        public String rootClass = "";     // simple class name of the root cause
        public String rootMessage = "";
        public int httpCode;              // 0 = none
        public String support = "";       // renderer format support: handled | exceeds | unsupported | ""
        public String videoMime = "";
        public int width, height, bitrate;
        public float fps;                 // <= 0 unknown
        public boolean tenBit;
        public int codecProbe = -1;       // 1 device decoder fits, 0 it does not, -1 unknown
        public String decoderName = "";
    }

    public static final class Verdict {
        public final Layer layer;
        public final String why;
        public final String fix;
        final String facts;

        Verdict(Layer layer, String why, String fix, String facts) {
            this.layer = layer;
            this.why = why;
            this.fix = fix;
            this.facts = facts;
        }

        /** One log line holding everything needed to locate the fault. */
        public String line() {
            return "VERDICT layer=" + layer + " | why=" + why + " | fix=" + fix
                    + " | " + facts;
        }
    }

    private FailureVerdict() {}

    public static Verdict decide(Input i) {
        String code = i.errorCode == null ? "" : i.errorCode;
        String root = i.rootClass == null ? "" : i.rootClass;
        String msg = i.rootMessage == null ? "" : i.rootMessage.toLowerCase(Locale.ROOT);
        String facts = facts(i);

        if (i.httpCode == 401 || i.httpCode == 403) {
            return new Verdict(Layer.ACCOUNT, "provider refused the request (HTTP "
                    + i.httpCode + "): bad/expired credentials, blocked user-agent or IP",
                    "check the account/subscription; try another source", facts);
        }
        if (i.httpCode == 404 || i.httpCode == 410) {
            return new Verdict(Layer.SERVER_GONE, "stream not found at provider (HTTP "
                    + i.httpCode + ")", "refresh the playlist; use another copy of the channel", facts);
        }
        if (i.httpCode == 429 || i.httpCode == 456 || i.httpCode == 458 || i.httpCode == 509) {
            return new Verdict(Layer.SERVER_LIMIT, "provider connection/bandwidth limit (HTTP "
                    + i.httpCode + ")", "close other devices on this account; do not retry blindly", facts);
        }
        if (i.httpCode >= 500) {
            return new Verdict(Layer.SERVER_GONE, "provider server error (HTTP " + i.httpCode + ")",
                    "retry later or use another copy", facts);
        }
        if (code.contains("BEHIND_LIVE_WINDOW")) {
            return new Verdict(Layer.LIVE_WINDOW, "playback fell behind the live window",
                    "reconnect to the live edge", facts);
        }
        if (code.contains("IO_NETWORK") || code.contains("TIMEOUT")
                || root.contains("UnknownHost") || root.contains("SocketTimeout")
                || root.contains("ConnectException") || root.contains("NoRouteToHost")
                || root.contains("SocketException")) {
            return new Verdict(Layer.NETWORK, "network failure (" + root + ")",
                    "check the connection; lower quality if the line is slow", facts);
        }
        if (code.contains("DECODING_FORMAT_EXCEEDS") || "exceeds".equals(i.support)) {
            return new Verdict(Layer.DECODER_UNSUPPORTED,
                    "stream format exceeds what this device's decoder can do",
                    "use a lower-quality copy of the channel", facts);
        }
        if (code.contains("DECODING_FORMAT_UNSUPPORTED") || "unsupported".equals(i.support)) {
            return new Verdict(Layer.DECODER_UNSUPPORTED,
                    "no decoder on this device supports the stream format",
                    "use another copy of the channel", facts);
        }
        if (code.contains("DECODER_INIT_FAILED") || code.contains("DECODER_QUERY_FAILED")) {
            if (i.codecProbe == 0) {
                return new Verdict(Layer.DECODER_UNSUPPORTED,
                        "device decoder does not fit this stream (size/rate/bit depth)",
                        "use a lower-quality copy of the channel", facts);
            }
            if (msg.contains("insufficient") || msg.contains("no_memory")
                    || msg.contains("out of memory") || msg.contains("resources")) {
                return new Verdict(Layer.DEVICE_RESOURCE,
                        "decoder could not start: device out of codec/memory resources",
                        "release the previous player fully, then retry once", facts);
            }
            return new Verdict(Layer.DECODER_INIT,
                    "decoder failed to start although the format should fit"
                            + (i.codecProbe == 1 ? " (capability check passed)" : ""),
                    "retry once after releasing the decoder; then software/lower copy", facts);
        }
        if (code.contains("DECODING_FAILED") || root.contains("MediaCodec")
                || root.contains("CodecException")) {
            return new Verdict(i.codecProbe == 0 ? Layer.DECODER_UNSUPPORTED : Layer.DECODER_RUNTIME,
                    i.codecProbe == 0 ? "decoder cannot sustain this stream"
                            : "decoder error while running: corrupt stream data or a decoder bug",
                    "reconnect; if it repeats use a lower-quality copy", facts);
        }
        if (code.contains("PARSING_CONTAINER_UNSUPPORTED") || code.contains("PARSING_MANIFEST_UNSUPPORTED")) {
            return new Verdict(Layer.CONTAINER, "container/manifest type not supported",
                    "retry with the HLS or TS hint", facts);
        }
        if (code.contains("PARSING_")) {
            return new Verdict(Layer.SOURCE_DATA, "provider sent malformed stream data",
                    "reconnect; if it repeats the source is broken", facts);
        }
        if (code.contains("AUDIO_TRACK")) {
            return new Verdict(Layer.AUDIO, "audio output failed", "switch audio track or restart audio", facts);
        }
        return new Verdict(Layer.UNKNOWN, "unclassified error " + code
                + (root.isEmpty() ? "" : " (" + root + ")"), "see the full log line before this verdict", facts);
    }

    private static String facts(Input i) {
        StringBuilder b = new StringBuilder();
        b.append("fmt=").append(i.videoMime == null || i.videoMime.isEmpty() ? "?" : i.videoMime);
        if (i.width > 0 && i.height > 0) b.append(' ').append(i.width).append('x').append(i.height);
        if (i.fps > 0) b.append('@').append(String.format(Locale.US, "%.0f", i.fps));
        if (i.tenBit) b.append(" 10bit");
        if (i.bitrate > 0) b.append(' ').append(i.bitrate / 1000).append("kbps");
        b.append(" | dec=").append(i.decoderName == null || i.decoderName.isEmpty() ? "-" : i.decoderName);
        b.append(" | probe=").append(i.codecProbe == 1 ? "fits" : i.codecProbe == 0 ? "NOT-FIT" : "unknown");
        b.append(" | support=").append(i.support == null || i.support.isEmpty() ? "-" : i.support);
        b.append(" | code=").append(i.errorCode);
        return b.toString();
    }
}
