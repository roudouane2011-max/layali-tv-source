package dev.layali.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The JSON clients finally appear in the gate.
 *
 * StalkerClient, StremioClient and OpenSubsClient parse with org.json,
 * which is part of the Android framework and absent from a plain JDK —
 * so ~450 lines of shipping code were never even COMPILED by the test
 * gate, let alone exercised. test/support now provides a faithful-enough
 * org.json subset (and a no-op guard.Guard), which makes them compile
 * and lets the pure helpers be asserted here.
 *
 * Scope, honestly stated: this covers the two helpers that are pure
 * (extractHttpUrl, encPath) plus the JSON accessor contract the clients
 * rely on, using payloads shaped exactly like the real Stalker/Stremio
 * responses. The response-walking loops still live inside network
 * methods; covering those needs the extraction tracked as P1.
 */
public final class ClientParseTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        // ---- Stalker: first http(s) token of a cmd line
        eq(StalkerClient.extractHttpUrl("ffmpeg http://panel:8080/live/u/p/1.ts -i"),
                "http://panel:8080/live/u/p/1.ts", "cmd http token");
        eq(StalkerClient.extractHttpUrl("  https://a.b/c?x=1  "),
                "https://a.b/c?x=1", "cmd https trimmed");
        eq(StalkerClient.extractHttpUrl("auto /media/1.ts"), "", "cmd relative -> empty");
        eq(StalkerClient.extractHttpUrl("rtmp://x/y http://z/w"), "http://z/w",
                "cmd skips rtmp");
        eq(StalkerClient.extractHttpUrl("rtsp://x/y"), "", "cmd rtsp not accepted");
        eq(StalkerClient.extractHttpUrl(""), "", "cmd empty");
        eq(StalkerClient.extractHttpUrl(null), "", "cmd null");

        // ---- Stremio: URL-encoded path segment
        eq(StremioClient.encPath("a b"), "a%20b", "path space -> %20");
        eq(StremioClient.encPath("a+b"), "a%2Bb", "path plus literal");
        eq(StremioClient.encPath("top/movies"), "top%2Fmovies", "path slash encoded");
        eq(StremioClient.encPath("لي"), "%D9%84%D9%8A", "path arabic utf8");
        eq(StremioClient.encPath(""), "", "path empty");
        eq(StremioClient.encPath(null), "", "path null");

        // ---- org.json shim: the accessors the clients call
        String manifest = "{\"id\":\"org.addon\",\"catalogs\":["
                + "{\"type\":\"movie\",\"id\":\"top\",\"name\":\"Top\",\"extra\":[]},"
                + "{\"type\":\"series\",\"id\":\"new\",\"name\":\"New\"}],"
                + "\"version\":\"3.0.0\"}";
        JSONObject man = new JSONObject(manifest);
        eq(man.optString("id"), "org.addon", "json top string");
        JSONArray cats = man.optJSONArray("catalogs");
        ok(cats != null, "json array present");
        eq(cats.length(), 2, "json array length");
        JSONObject first = cats.optJSONObject(0);
        eq(first.optString("type"), "movie", "json nested type");
        eq(first.optString("name"), "Top", "json nested name");
        eq(first.optJSONArray("extra").length(), 0, "json empty nested array");
        eq(cats.optJSONObject(1).optString("id"), "new", "json second element");
        eq(man.optString("missing"), "", "json missing string -> empty");
        eq(man.optString("missing", "dflt"), "dflt", "json missing -> default");
        ok(man.has("version"), "json has()");
        eq(man.has("nope"), false, "json has() false");
        ok(cats.optJSONObject(9) == null, "json out-of-range object -> null");
        eq(man.optJSONArray("id"), null, "json wrong type -> null array");

        // ---- numbers: ints, negatives, floats, strings, missing
        JSONObject nums = new JSONObject(
                "{\"season\":2,\"episode\":-1,\"score\":7.5,\"tag\":\"3\",\"none\":null}");
        eq(nums.optInt("season"), 2, "json int");
        eq(nums.optInt("episode"), -1, "json negative int");
        eq(nums.optInt("score"), 7, "json float truncated");
        eq(nums.optInt("tag"), 3, "json numeric string");
        eq(nums.optInt("none"), 0, "json null -> 0");
        eq(nums.optInt("absent", 42), 42, "json absent -> default");
        ok(nums.isNull("none"), "json isNull true");
        ok(!nums.isNull("season"), "json isNull false");

        // ---- Stremio stream payload: subtitles array, infoHash branch
        String streams = "{\"streams\":["
                + "{\"url\":\"https://cdn/x.m3u8\",\"subtitles\":["
                + "{\"url\":\"https://s/1.srt\",\"lang\":\"ar\"},"
                + "{\"url\":\"ftp://nope\",\"lang\":\"en\"}]},"
                + "{\"infoHash\":\"abc\"}]}";
        JSONArray arr = new JSONObject(streams).optJSONArray("streams");
        eq(arr.length(), 2, "streams length");
        JSONObject s0 = arr.optJSONObject(0);
        eq(s0.optString("url"), "https://cdn/x.m3u8", "stream url");
        JSONArray subs = s0.optJSONArray("subtitles");
        eq(subs.length(), 2, "subtitles length");
        eq(subs.optJSONObject(0).optString("lang"), "ar", "subtitle lang");
        ok(subs.optJSONObject(1).optString("url").startsWith("ftp://"),
                "non-http subtitle kept for the filter");
        ok(arr.optJSONObject(1).has("infoHash"), "infoHash detected");
        eq(arr.optJSONObject(1).optString("url"), "", "torrent stream has no url");

        // ---- Stalker channel payload: js object wrapper
        String stalker = "{\"js\":{\"total_items\":2,\"data\":["
                + "{\"id\":\"1\",\"name\":\"Ch A\",\"cmd\":\"ffmpeg http://p/live/1.ts\"},"
                + "{\"id\":\"2\",\"name\":\"Ch B\",\"cmd\":\"ffmpeg http://p/live/2.ts\"}]}}";
        JSONObject js = new JSONObject(stalker).optJSONObject("js");
        ok(js != null, "stalker js object");
        eq(js.optInt("total_items"), 2, "stalker total");
        JSONArray data = js.optJSONArray("data");
        eq(data.length(), 2, "stalker data length");
        eq(StalkerClient.extractHttpUrl(data.optJSONObject(1).optString("cmd")),
                "http://p/live/2.ts", "stalker cmd -> url");

        // ---- malformed input must throw, not silently produce empties
        boolean threw = false;
        try {
            new JSONObject("{\"a\":");
        } catch (JSONException e) {
            threw = true;
        }
        ok(threw, "truncated json throws");

        threw = false;
        try {
            new JSONArray("[1,2");
        } catch (JSONException e) {
            threw = true;
        }
        ok(threw, "truncated array throws");

        // ---- escapes and unicode survive the shim
        JSONObject esc = new JSONObject("{\"t\":\"a\\\"b\",\"ar\":\"ليالي\\nTV\"}");
        eq(esc.optString("t"), "a\"b", "json escaped quote");
        eq(esc.optString("ar"), "ليالي\nTV", "json arabic + newline escape");

        // ---- account-key payload (E2E sync row, pull side)
        eq(SbClient.firstWrappedDek("[{\"wrapped_dek\":\"ek2|AA|BB\"}]"),
            "ek2|AA|BB", "wrapped_dek parsed");
        eq(SbClient.firstWrappedDek("[]"), null, "empty array has no key");
        eq(SbClient.firstWrappedDek("[{\"wrapped_dek\":\"\"}]"), null,
            "empty wrapped_dek is not a key");
        eq(SbClient.firstWrappedDek(null), null, "null body");
        eq(SbClient.firstWrappedDek("<!doctype html>"), null,
            "html error page is not a key");
        eq(SbClient.firstWrappedDek("{\"wrapped_dek\":\"ek1|AA}"), null,
            "unterminated value is refused whole");
        eq(SbClient.firstWrappedDek(
                "[{\"user_id\":\"u\",\"wrapped_dek\":\"ek2|x\\\"y\"}]"),
            "ek2|x\"y", "escaped quote inside the value");
        eq(SbClient.firstWrappedDek("{\"other\":\"z\"}"), null,
            "missing field");

        System.out.println("ClientParseTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
