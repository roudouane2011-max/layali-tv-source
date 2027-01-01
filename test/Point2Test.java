package dev.layali.tv;

import java.util.TimeZone;

/** Point 2 fixtures: error classification/ladder/flap, catch-up URLs, health verdicts. */
public class Point2Test {
    private static int pass, fail;
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }

    public static void main(String[] args) {
        // ---- classification: permanent = zero retries ----
        check("401 auth", StreamErrors.classify(401, "")
            == StreamErrors.Kind.PERMANENT_AUTH);
        check("403 auth", StreamErrors.classify(403, "")
            == StreamErrors.Kind.PERMANENT_AUTH);
        check("decoder init detected",
            StreamErrors.isDecoderInitFailed("ERROR_CODE_DECODER_INIT_FAILED"));
        check("decoder stage1", StreamErrors.decoderRecoveryStage(false, false) == 1);
        check("decoder stage2", StreamErrors.decoderRecoveryStage(true, false) == 2);
        check("decoder stage0", StreamErrors.decoderRecoveryStage(true, true) == 0);
        check("456 limit", StreamErrors.classify(456, "") == StreamErrors.Kind.LIMIT);
        check("404 gone", StreamErrors.classify(404, "")
            == StreamErrors.Kind.PERMANENT_GONE);
        check("410 gone", StreamErrors.classify(410, "")
            == StreamErrors.Kind.PERMANENT_GONE);
        check("decoder codec", StreamErrors.classify(-1,
            "ERROR_CODE_DECODER_INIT_FAILED")
            == StreamErrors.Kind.PERMANENT_CODEC);
        check("drm codec", StreamErrors.classify(-1,
            "ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED")
            == StreamErrors.Kind.PERMANENT_CODEC);
        check("format codec", StreamErrors.classify(-1,
            "ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED")
            == StreamErrors.Kind.PERMANENT_CODEC);
        check("500 transient", StreamErrors.classify(500, "")
            == StreamErrors.Kind.TRANSIENT);
        check("network transient", StreamErrors.classify(-1,
            "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED")
            == StreamErrors.Kind.TRANSIENT);
        check("permanent flags",
            StreamErrors.isPermanent(StreamErrors.Kind.PERMANENT_AUTH)
            && !StreamErrors.isPermanent(StreamErrors.Kind.TRANSIENT));

        // ---- ladder 1/2/4/6/10 ----
        check("ladder", StreamErrors.delayForAttempt(0) == 1000
            && StreamErrors.delayForAttempt(1) == 2000
            && StreamErrors.delayForAttempt(2) == 4000
            && StreamErrors.delayForAttempt(3) == 6000
            && StreamErrors.delayForAttempt(4) == 10000
            && StreamErrors.delayForAttempt(5) == -1);

        check("classify limit not permanent", !StreamErrors.isPermanent(StreamErrors.classify(509, "")));
        check("classify 429 transient", !StreamErrors.isPermanent(StreamErrors.classify(429, "")));
        check("classify 503 transient", !StreamErrors.isPermanent(StreamErrors.classify(503, "")));

        // ---- flap budget ----
        StreamErrors.FlapBudget flap = new StreamErrors.FlapBudget();
        boolean allAllowed = true;
        for (int i = 0; i < StreamErrors.FlapBudget.MAX; i++) {
            allAllowed &= flap.allow(1_000_000L + i * 1000);
        }
        check("flap allows max", allAllowed);
        check("flap blocks beyond", !flap.allow(1_010_000L));
        check("flap window frees", flap.allow(
            1_000_000L + StreamErrors.FlapBudget.WINDOW_MS + 1));
        flap.reset();
        check("flap reset", flap.used(2_000_000L) == 0);

        // ---- catch-up URL building ----
        long now = 1_800_000_000_000L;
        Source x = new Source();
        x.type = Source.XTREAM;
        x.host = "http://panel.example:8080";
        x.user = "user1"; x.pass = "pass1";
        Channel ch = new Channel("News", 
            "http://panel.example:8080/live/user1/pass1/12345.ts",
            "News", "", "", "", "", "12345", "Src");
        EpgProgramme past = new EpgProgramme("12345",
            now - 2 * 3600_000L, now - 3600_000L, "Show", "", "");
        check("stream id from url", Catchup.streamIdOf(ch).equals("12345"));
        check("catchup available", Catchup.available(x, ch, past, now));
        String url = Catchup.urlFor(x, ch, past, now,
            TimeZone.getTimeZone("UTC"));
        check("catchup url form", url.startsWith(
            "http://panel.example:8080/timeshift/user1/pass1/60/")
            && url.endsWith("/12345.ts"));
        EpgProgramme future = new EpgProgramme("12345",
            now + 3600_000L, now + 2 * 3600_000L, "Later", "", "");
        check("future unavailable", !Catchup.available(x, ch, future, now));
        EpgProgramme ancient = new EpgProgramme("12345",
            now - 8L * 24 * 3600_000L, now - 8L * 24 * 3600_000L + 3600_000L,
            "Old", "", "");
        check("ancient unavailable",
            !Catchup.available(x, ch, ancient, now));
        Source m3u = new Source();
        m3u.type = Source.M3U;
        m3u.url = "http://panel.example:8080/get.php?username=u2&password=p2&type=m3u_plus";
        check("m3u derived xtream", Catchup.available(m3u, ch, past, now));
        check("derived url creds", Catchup.urlFor(m3u, ch, past, now,
            TimeZone.getTimeZone("UTC")).contains("/timeshift/u2/p2/"));
        Source plain = new Source();
        plain.type = Source.M3U;
        plain.url = "http://example.com/list.m3u";
        check("plain m3u unavailable",
            !Catchup.available(plain, ch, past, now));
        Channel noId = new Channel("X", "http://h/stream", "G", "");
        check("no id unavailable", !Catchup.available(x, noId, past, now));

        // ---- health verdicts ----
        check("disconnected but playing is slow not dead", HealthPolicy.verdict(
            true, 10, 0, 0, 500, 100) == HealthPolicy.Verdict.SLOW);
        check("dead disconnected no successes", HealthPolicy.verdict(
            true, 0, 3, 0, 0, 100) == HealthPolicy.Verdict.DEAD);
        check("unknown unmeasured", HealthPolicy.verdict(
            false, 0, 0, 0, 0, -1) == HealthPolicy.Verdict.UNKNOWN);
        check("catalogue alone is unknown not works", HealthPolicy.verdict(
            false, 0, 0, 0, 0, 500) == HealthPolicy.Verdict.UNKNOWN);
        check("dead failures", HealthPolicy.verdict(
            false, 0, 4, 0, 0, 500) == HealthPolicy.Verdict.DEAD);
        check("slow ttff", HealthPolicy.verdict(
            false, 10, 0, 0, 6000, 500) == HealthPolicy.Verdict.SLOW);
        check("slow stalls", HealthPolicy.verdict(
            false, 5, 0, 12, 500, 500) == HealthPolicy.Verdict.SLOW);
        check("works measured", HealthPolicy.verdict(
            false, 20, 1, 2, 800, 500) == HealthPolicy.Verdict.WORKS);

        check("container unknown is not codec message", StreamErrors.isContainerUnknown("ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED")&&StreamErrors.messageKey(StreamErrors.Kind.PERMANENT_CODEC,"ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED").equals("err_container"));
        check("decoder stays codec message", StreamErrors.messageKey(StreamErrors.Kind.PERMANENT_CODEC,"ERROR_CODE_DECODER_INIT_FAILED").equals("err_codec"));
        check("manifest message", StreamErrors.messageKey(StreamErrors.Kind.PERMANENT_CODEC,"ERROR_CODE_PARSING_MANIFEST_MALFORMED").equals("err_manifest"));
        // ---- codec failure verdict (v1.145 avoidHevc trigger)
        check("decoder init is codec failure",
            StreamErrors.isCodecFailure("ERROR_CODE_DECODER_INIT_FAILED"));
        check("decoding format is codec failure",
            StreamErrors.isCodecFailure("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED"));
        check("drm not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED"));
        check("container not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED"));
        check("manifest not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_PARSING_MANIFEST_MALFORMED"));
        check("audio not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_AUDIO_TRACK_INIT_FAILED"));
        check("text not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_TEXT_TRACK_INIT_FAILED"));
        check("network not codec failure",
            !StreamErrors.isCodecFailure("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"));
        // v1.154 field defect: SRT legacy-decoding error must be a
        // text-track error, never a codec/server failure.
        check("srt legacy is text error", StreamErrors.isTextTrackError(
            "ERROR_CODE_DECODING_FAILED Legacy decoding is disabled, "
            + "can't handle application/x-subrip samples "
            + "(expected application/x-media3-cues)"));
        check("srt legacy not codec failure", !StreamErrors.isCodecFailure(
            "ERROR_CODE_DECODING_FAILED application/x-subrip"));
        System.out.println("Point2Test " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
