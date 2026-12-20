package dev.layali.tv;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Supabase account fixtures: crypto round-trip, pairing rules,
 * merge/guest-union, session parsing, and a mock-server protocol
 * round-trip (auth refresh, pairing create/confirm/exchange,
 * records pull/push) — no live account needed.
 */
public class SupabaseTest {
    private static int pass, fail;
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }

    private static SbMerge.Record rec(String id, long at, String dev) {
        SbMerge.Record r = new SbMerge.Record();
        r.profileId = id; r.updatedAt = at; r.deviceId = dev;
        r.payload = "{\"name\":\"" + id + "\"}";
        return r;
    }

    public static void main(String[] args) throws Exception {
        // ---- config: publishable only, configured ----
        check("config configured", SbConfig.configured());
        check("config rejects http",
            !SbConfig.configured("http://x.supabase.co", SbConfig.ANON_KEY));
        check("redirect layali",
            SbConfig.REDIRECT_URI.equals("layali://auth-callback"));

        // ---- crypto: AES-GCM blob round-trip, wrong account fails ----
        String plain = "{\"sources\":[{\"name\":\"s\"}]}";
        String cipher = SbCrypto.encrypt("user-1", plain);
        check("cipher prefix", SbCrypto.isCiphertext(cipher));
        check("cipher hides plain", !cipher.contains("sources"));
        check("decrypt round-trip",
            plain.equals(SbCrypto.decrypt("user-1", cipher)));
        check("wrong account null",
            SbCrypto.decrypt("user-2", cipher) == null);
        check("tamper null",
            SbCrypto.decrypt("user-1", cipher + "AA") == null);
        check("pkce challenge stable",
            SbCrypto.pkceChallenge("verifier").length() == 43);
        check("pkce verifier len", SbCrypto.pkceVerifier().length() >= 43);

        // ---- pairing rules (Siro lessons from day one) ----
        check("ttl 10min", SbPairing.TTL_MS == 600_000L);
        String code = SbPairing.newCode(new SecureRandom());
        check("code 6 digits", SbPairing.isCode(code));
        check("normalize arabic digits",
            SbPairing.normalizeCode("١٢٣ ٤٥-٦").equals("123456"));
        check("normalize eastern digits",
            SbPairing.normalizeCode("۱۲۳۴۵۶").equals("123456"));
        SbPairing.Session sess =
            new SbPairing.Session("sid-1", "123456", 1_000_000L);
        check("wrong code", sess.confirmResult("000000", 1_001_000L)
            == SbPairing.ConfirmResult.WRONG);
        check("confirm ok", sess.confirmResult("123456", 1_002_000L)
            == SbPairing.ConfirmResult.CONFIRMED);
        check("single use", sess.confirmResult("123456", 1_003_000L)
            == SbPairing.ConfirmResult.USED);
        check("consume once", sess.consume(1_004_000L));
        SbPairing.Session old =
            new SbPairing.Session("sid-2", "123456", 0L);
        check("expired after ttl", old.confirmResult("123456",
            SbPairing.TTL_MS + 1) == SbPairing.ConfirmResult.EXPIRED);
        check("remaining monotonic",
            SbPairing.remainingMs(60_000L) == 540_000L);
        check("countdown label",
            SbPairing.countdownLabel(60_000L).equals("9:00"));
        check("qr payload", SbPairing.qrPayload("s", "123456")
            .equals("layali://pair?session=s&code=123456"));
        check("parse payload", Arrays.equals(
            SbPairing.parsePayload("layali://pair?session=s&code=123456"),
            new String[]{"s", "123456"}));
        // distinct outcomes, never conflated
        check("parse confirmed", SbPairing.parseConfirmResult(
            "\"confirmed\"", 200) == SbPairing.ConfirmResult.CONFIRMED);
        check("parse expired", SbPairing.parseConfirmResult(
            "\"expired\"", 200) == SbPairing.ConfirmResult.EXPIRED);
        check("parse wrong", SbPairing.parseConfirmResult(
            "\"wrong\"", 200) == SbPairing.ConfirmResult.WRONG);
        check("parse locked", SbPairing.parseConfirmResult(
            "\"locked\"", 200) == SbPairing.ConfirmResult.LOCKED);
        check("parse used", SbPairing.parseConfirmResult(
            "\"used\"", 200) == SbPairing.ConfirmResult.USED);
        check("parse 401 unauthenticated", SbPairing.parseConfirmResult(
            "", 401) == SbPairing.ConfirmResult.UNAUTHENTICATED);
        check("parse transport network", SbPairing.parseConfirmResult(
            "", 0) == SbPairing.ConfirmResult.NETWORK);
        check("parse 404 server", SbPairing.parseConfirmResult(
            "", 404) == SbPairing.ConfirmResult.SERVER);

        // ---- merge: guest union, LWW, tie-break, toPush ----
        List<SbMerge.Record> guest =
            Arrays.asList(rec("p1", 100, "phone"), rec("p2", 100, "phone"));
        List<SbMerge.Record> account =
            Arrays.asList(rec("p1", 200, "tv"), rec("p3", 50, "tv"));
        int[] dropped = new int[1];
        List<SbMerge.Record> merged = SbMerge.merge(guest, account, dropped);
        check("guest union keeps all", merged.size() == 3);
        check("lww newer wins", merged.get(0).profileId.equals("p1")
            && merged.get(0).updatedAt == 200);
        check("nothing dropped", dropped[0] == 0);
        List<SbMerge.Record> push = SbMerge.toPush(merged, account);
        check("toPush only p2", push.size() == 1
            && push.get(0).profileId.equals("p2"));
        check("tie device break", SbMerge.wins(
            rec("p", 100, "b"), rec("p", 100, "a")));
        check("debounce", SbMerge.shouldPush(1_000, 0, 10_000)
            && !SbMerge.shouldPush(9_000, 0, 10_000)
            && !SbMerge.shouldPush(1_000, 5_000, 10_000));
        check("rows json", SbMerge.rowsJson(guest)
            .startsWith("[{\"profile_id\":\"p1\""));

        // ---- session parsing ----
        SbSession s = SbSession.fromTokenResponse(
            "{\"access_token\":\"at1\",\"refresh_token\":\"rt1\","
            + "\"expires_in\":3600,\"user\":{\"id\":\"uid1\","
            + "\"email\":\"a@b.c\"}}", 1_000L);
        check("session parsed", s != null && s.valid()
            && s.userId.equals("uid1") && s.email.equals("a@b.c"));
        check("session expiry", s != null
            && s.expiresAtMs == 1_000L + 3_600_000L);
        check("needs refresh margin", s != null
            && s.needsRefresh(s.expiresAtMs - 30_000L)
            && !s.needsRefresh(1_000L));
        SbSession round = SbSession.fromJson(s.toJson());
        check("session json round-trip", round != null
            && round.refreshToken.equals("rt1"));
        check("bad session null", SbSession.fromJson("{}") == null);

        // ---- pairing create body: id+hash only, no expiry sent ----
        String body = SbClient.createPairingBody("sid-9", "123456");
        check("create body hash only", body.contains("code_hash")
            && !body.contains("expires") && !body.contains("123456"));
        check("status parse", SbClient.pairingStatusOf(
            "[{\"status\":\"confirmed\"}]").equals("confirmed"));

        mockServer();
        System.out.println("SupabaseTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }

    /** Protocol round-trip against an in-process fake Supabase. */
    private static void mockServer() {
        final String[] lastPath = {""};
        final String[] lastBody = {""};
        final String[] lastAuth = {""};
        final String deposited = SbCrypto.encrypt("pair:123456",
            "{\"rt\":\"rt-tv\",\"uid\":\"uid1\",\"email\":\"a@b.c\"}");
        SbClient.Transport fake = (method, url, reqBody, bearer,
                                   prefer, anonKey) -> {
            String path = url.substring(url.indexOf("/auth") >= 0
                ? url.indexOf("/auth") : url.indexOf("/rest"));
            lastPath[0] = path;
            lastBody[0] = reqBody == null ? "" : reqBody;
            lastAuth[0] = "Bearer "
                + (bearer == null || bearer.isEmpty() ? anonKey : bearer);
            SbClient.Resp r = new SbClient.Resp();
            r.code = 200; r.ok = true;
            if (path.startsWith("/auth/v1/token")) {
                r.body = "{\"access_token\":\"at2\","
                    + "\"refresh_token\":\"rt2\",\"expires_in\":3600,"
                    + "\"user\":{\"id\":\"uid1\",\"email\":\"a@b.c\"}}";
            } else if (path.startsWith("/rest/v1/layali_pairing_sessions")
                    && method.equals("POST")) {
                r.code = 201; r.body = "";
            } else if (path.startsWith("/rest/v1/layali_pairing_sessions")) {
                r.body = "[{\"status\":\"confirmed\"}]";
            } else if (path.startsWith("/rest/v1/rpc/confirm_layali_pairing")) {
                r.body = "\"confirmed\"";
            } else if (path.startsWith(
                    "/rest/v1/rpc/exchange_layali_pairing")) {
                r.body = "\"" + deposited + "\"";
            } else if (path.startsWith("/rest/v1/layali_sync_records")
                    && method.equals("GET")) {
                r.body = "[{\"profile_id\":\"p1\",\"updated_at\":200,"
                    + "\"device_id\":\"tv\",\"payload\":{\"name\":\"x\"}}]";
            } else if (path.startsWith("/rest/v1/layali_sync_records")) {
                r.code = 201; r.body = "";
            } else {
                r.code = 404; r.ok = false; r.body = "{}";
            }
            return r;
        };
        SbClient client = new SbClient(
            "https://mock.supabase.co", "anon-key-test", fake);
        check("authorize url", client.googleAuthorizeUrl("verifier")
            .contains("provider=google")
            && client.googleAuthorizeUrl("verifier")
                .contains("layali%3A%2F%2Fauth-callback")
            && client.googleAuthorizeUrl("verifier")
                .contains("code_challenge_method=s256"));

        SbSession seed = new SbSession();
        seed.accessToken = "at1"; seed.refreshToken = "rt1";
        seed.userId = "uid1"; seed.email = "a@b.c";
        SbSession refreshed = client.refresh(seed);
        check("mock refresh", refreshed != null
            && refreshed.accessToken.equals("at2"));
        check("refresh grant path",
            lastPath[0].contains("grant_type=refresh_token"));

        check("mock create pairing",
            "sid-9".equals(client.createPairing("sid-9", "123456")));
        check("create hits layali table",
            lastPath[0].startsWith("/rest/v1/layali_pairing_sessions"));
        check("mock poll", SbClient.pairingStatusOf(
            client.pollPairing("sid-9")).equals("confirmed"));

        SbPairing.ConfirmResult cr =
            client.confirmPairing(refreshed, "١٢٣٤٥٦");
        check("mock confirm arabic digits",
            cr == SbPairing.ConfirmResult.CONFIRMED);
        check("confirm rpc path", lastPath[0]
            .equals("/rest/v1/rpc/confirm_layali_pairing"));
        check("confirm bearer", lastAuth[0].equals("Bearer at2"));
        check("confirm payload encrypted",
            !lastBody[0].contains("rt2")
            && lastBody[0].contains("l1:"));

        SbSession tv = client.exchangePairing("sid-9", "123456");
        check("mock exchange own session", tv != null
            && tv.accessToken.equals("at2")
            && tv.userId.equals("uid1"));

        String raw = client.pullRecordsRaw(refreshed);
        check("mock pull", raw != null && raw.contains("\"p1\""));
        List<SbMerge.Record> recs = new ArrayList<>();
        recs.add(rec("p2", 300, "phone"));
        check("mock push", client.pushRecords(refreshed, recs));
        check("push upsert path", lastPath[0].contains(
            "layali_sync_records?on_conflict=user_id,profile_id"));
    }
}
