package dev.layali.tv.guard;

import dev.layali.tv.guard.FailureVerdict.Input;
import dev.layali.tv.guard.FailureVerdict.Layer;

public class FailureVerdictTest {
    static int pass, fail;
    static void eq(String n, Object a, Object b) {
        if (String.valueOf(a).equals(String.valueOf(b))) pass++;
        else { fail++; System.out.println("FAIL " + n + ": expected " + b + " got " + a); }
    }
    static Input in(String code) { Input i = new Input(); i.errorCode = code; return i; }

    public static void main(String[] a) {
        Input i = in("ERROR_CODE_IO_BAD_HTTP_STATUS"); i.httpCode = 403;
        eq("403 account", FailureVerdict.decide(i).layer, Layer.ACCOUNT);
        i.httpCode = 404; eq("404 gone", FailureVerdict.decide(i).layer, Layer.SERVER_GONE);
        i.httpCode = 456; eq("456 limit", FailureVerdict.decide(i).layer, Layer.SERVER_LIMIT);
        i.httpCode = 503; eq("503 server", FailureVerdict.decide(i).layer, Layer.SERVER_GONE);

        i = in("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"); i.rootClass = "UnknownHostException";
        eq("network", FailureVerdict.decide(i).layer, Layer.NETWORK);
        i = in("ERROR_CODE_IO_UNSPECIFIED"); i.rootClass = "SocketTimeoutException";
        eq("timeout class", FailureVerdict.decide(i).layer, Layer.NETWORK);

        i = in("ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES");
        eq("exceeds code", FailureVerdict.decide(i).layer, Layer.DECODER_UNSUPPORTED);
        i = in("ERROR_CODE_UNSPECIFIED"); i.support = "exceeds";
        eq("exceeds support", FailureVerdict.decide(i).layer, Layer.DECODER_UNSUPPORTED);
        i = in("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED");
        eq("unsupported", FailureVerdict.decide(i).layer, Layer.DECODER_UNSUPPORTED);

        i = in("ERROR_CODE_DECODER_INIT_FAILED"); i.codecProbe = 0;
        eq("init + probe no", FailureVerdict.decide(i).layer, Layer.DECODER_UNSUPPORTED);
        i = in("ERROR_CODE_DECODER_INIT_FAILED"); i.codecProbe = 1; i.rootMessage = "Insufficient resources";
        eq("init resources", FailureVerdict.decide(i).layer, Layer.DEVICE_RESOURCE);
        i = in("ERROR_CODE_DECODER_INIT_FAILED"); i.codecProbe = 1;
        eq("init generic", FailureVerdict.decide(i).layer, Layer.DECODER_INIT);

        i = in("ERROR_CODE_DECODING_FAILED"); i.codecProbe = 1;
        eq("runtime", FailureVerdict.decide(i).layer, Layer.DECODER_RUNTIME);
        i = in("ERROR_CODE_DECODING_FAILED"); i.codecProbe = 0;
        eq("runtime cannot sustain", FailureVerdict.decide(i).layer, Layer.DECODER_UNSUPPORTED);

        eq("container unsupported", FailureVerdict.decide(in("ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED")).layer, Layer.CONTAINER);
        eq("malformed", FailureVerdict.decide(in("ERROR_CODE_PARSING_CONTAINER_MALFORMED")).layer, Layer.SOURCE_DATA);
        eq("audio", FailureVerdict.decide(in("ERROR_CODE_AUDIO_TRACK_INIT_FAILED")).layer, Layer.AUDIO);
        eq("live window", FailureVerdict.decide(in("ERROR_CODE_BEHIND_LIVE_WINDOW")).layer, Layer.LIVE_WINDOW);
        eq("unknown", FailureVerdict.decide(in("ERROR_CODE_UNSPECIFIED")).layer, Layer.UNKNOWN);

        i = in("ERROR_CODE_DECODER_INIT_FAILED"); i.codecProbe = 0; i.videoMime = "video/hevc";
        i.width = 3840; i.height = 2160; i.fps = 50; i.tenBit = true; i.bitrate = 25_000_000;
        i.decoderName = "OMX.MS.HEVC.Decoder";
        String line = FailureVerdict.decide(i).line();
        eq("line has fmt", line.contains("fmt=video/hevc 3840x2160@50 10bit 25000kbps"), true);
        eq("line has probe", line.contains("probe=NOT-FIT"), true);
        eq("line has decoder", line.contains("dec=OMX.MS.HEVC.Decoder"), true);
        eq("no secret-shaped content", line.contains("http"), false);

        System.out.println("FailureVerdictTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
