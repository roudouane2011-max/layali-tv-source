package dev.layali.tv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Supabase over plain HTTPS REST — Auth (Google OAuth PKCE + refresh
 * rotation) and PostgREST (layali_sync_records, layali_pairing_sessions).
 * No SDK, no Play Services: HttpURLConnection only. Every call is
 * synchronous; callers run it off the UI thread. Tokens never logged.
 * Same protocol as Siro, separate tables/RPCs from day one.
 */
public final class SbClient {
    /** Transport seam: real HTTP in production, fake in JVM tests. */
    public interface Transport {
        Resp send(String method, String url, String body,
                  String bearer, String prefer, String anonKey);
    }

    /** Hard response-body ceiling: a sync pull is profiles + one
     *  encrypted sources blob; anything past this is a broken or
     *  hostile peer, and the body is refused whole (never truncated
     *  into a half-JSON the merge could misread). */
    static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    /** Whole-call deadline (connect + write + read). Per-socket
     *  timeouts alone let a trickling peer hold a sync thread for
     *  15s-per-chunk forever. */
    static final long CALL_DEADLINE_MS = 30_000L;

    private final String base;
    private final String anonKey;
    private final Transport transport;
    /** Last Retry-After seen on this client (-1 = none), so the sync
     *  scheduler can honour a 429 instead of guessing a backoff. */
    private volatile long lastRetryAfterMs = -1L;
    /** Data key handed over by the pairing exchange (base64), if the
     *  confirming device had end-to-end sync on. Only the TV's own
     *  client instance sees it, and only for the exchange in flight. */
    private volatile String pairingDek;

    public String pairingDek() { return pairingDek; }

    public long lastRetryAfterMs() { return lastRetryAfterMs; }

    public SbClient(String projectUrl, String anonKey) {
        this(projectUrl, anonKey, SbClient::httpSend);
    }

    public SbClient(String projectUrl, String anonKey, Transport t) {
        this.base = projectUrl == null ? ""
            : projectUrl.replaceAll("/+$", "");
        this.anonKey = anonKey == null ? "" : anonKey;
        this.transport = t;
    }

    public static SbClient fromConfig() {
        return new SbClient(SbConfig.PROJECT_URL, SbConfig.ANON_KEY);
    }

    /** Google sign-in URL for the system browser. PKCE verifier stays on device. */
    public String googleAuthorizeUrl(String codeVerifier) {
        try {
            return base + "/auth/v1/authorize?provider=google"
                + "&redirect_to=" + URLEncoder.encode(
                    SbConfig.REDIRECT_URI, "UTF-8")
                + "&code_challenge=" + SbCrypto.pkceChallenge(codeVerifier)
                + "&code_challenge_method=s256";
        } catch (Exception e) {
            return "";
        }
    }

    public SbSession exchangeCode(String code, String verifier) {
        String body = "{\"auth_code\":\"" + SbJson.esc(code)
            + "\",\"code_verifier\":\"" + SbJson.esc(verifier) + "\"}";
        Resp r = call("POST", "/auth/v1/token?grant_type=pkce", body, null);
        return r.ok ? SbSession.fromTokenResponse(r.body,
            System.currentTimeMillis()) : null;
    }

    public SbSession refresh(SbSession s) {
        if (s == null || s.refreshToken.isEmpty()) return null;
        String body = "{\"refresh_token\":\""
            + SbJson.esc(s.refreshToken) + "\"}";
        Resp r = call("POST", "/auth/v1/token?grant_type=refresh_token",
            body, null);
        SbSession next = r.ok ? SbSession.fromTokenResponse(r.body,
            System.currentTimeMillis()) : null;
        if (next != null && next.userId.isEmpty()) {
            next.userId = s.userId;
            next.email = s.email;
        }
        return next;
    }

    public void signOut(SbSession s) {
        if (s != null) call("POST", "/auth/v1/logout", "{}", s.accessToken);
    }

    // ---- sync records (PostgREST, RLS own-rows) ----

    /** Raw rows JSON, or null on failure (glue parses with org.json). */
    public String pullRecordsRaw(SbSession s) {
        Resp r = call("GET",
            "/rest/v1/layali_sync_records?select=profile_id,updated_at,"
                + "device_id,payload",
            null, s.accessToken);
        return r.ok ? r.body : null;
    }

    public boolean pushRecords(SbSession s,
                               java.util.List<SbMerge.Record> records) {
        if (records.isEmpty()) return true;
        Resp r = call("POST",
            "/rest/v1/layali_sync_records?on_conflict=user_id,profile_id",
            SbMerge.rowsJson(records), s.accessToken,
            "resolution=merge-duplicates");
        return r.ok;
    }

    // ---- account key (end-to-end sync, docs/SYNC-E2E.md) ----

    /** Publish or replace this account's wrapped data key.
     *  The server only ever sees ciphertext ("ek2|salt|iv+ct"), so a
     *  database dump cannot decrypt anything written as "l2:". */
    public boolean putAccountKey(SbSession s, String wrapped) {
        if (s == null || wrapped == null || wrapped.isEmpty()) return false;
        String body = "[{\"wrapped_dek\":\"" + SbJson.esc(wrapped) + "\"}]";
        Resp r = call("POST",
            "/rest/v1/layali_account_keys?on_conflict=user_id",
            body, s.accessToken, "resolution=merge-duplicates");
        return r.ok;
    }

    /** The wrapped data key, or null when the account has none yet
     *  (first device) or the request failed. */
    public String getAccountKey(SbSession s) {
        if (s == null) return null;
        Resp r = call("GET",
            "/rest/v1/layali_account_keys?select=wrapped_dek",
            null, s.accessToken);
        return r.ok ? firstWrappedDek(r.body) : null;
    }

    /** Pull "wrapped_dek" out of a PostgREST array without org.json
     *  (SbClient stays dependency-free so JVM tests can use it). */
    static String firstWrappedDek(String json) {
        if (json == null) return null;
        int key = json.indexOf("\"wrapped_dek\"");
        if (key < 0) return null;
        int colon = json.indexOf(':', key);
        if (colon < 0) return null;
        int q1 = json.indexOf('"', colon);
        if (q1 < 0) return null;
        StringBuilder b = new StringBuilder();
        for (int i = q1 + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                b.append(json.charAt(++i));
                continue;
            }
            if (c == '"') return b.length() == 0 ? null : b.toString();
            b.append(c);
        }
        return null;
    }

    // ---- pairing sessions ----

    /**
     * TV create payload: id + code_hash ONLY. Expiry is anchored
     * server-side (DB defaults from now(), 10-minute window); the
     * client never sends/computes expiry, so a TV box with a wrong
     * wall clock cannot expire its own code.
     */
    public static String createPairingBody(String sessionId, String code) {
        return "{\"id\":\"" + SbJson.esc(sessionId)
            + "\",\"code_hash\":\""
            + SbCrypto.sha256Hex(sessionId + ":"
                + SbPairing.normalizeCode(code)) + "\"}";
    }

    /** TV: create pairing row; session id or null (null = code NOT live). */
    public String createPairing(String sessionId, String code) {
        Resp r = call("POST", "/rest/v1/layali_pairing_sessions",
            createPairingBody(sessionId, code), null);
        return r.ok ? sessionId : null;
    }

    /** TV: poll status only — payload never readable through the table. */
    public String pollPairing(String sessionId) {
        Resp r = call("GET",
            "/rest/v1/layali_pairing_sessions?id=eq."
                + SbJson.esc(sessionId) + "&select=status",
            null, null);
        return r.ok ? r.body : null;
    }

    public static String pairingStatusOf(String pollBody) {
        return pollBody == null ? "" : SbJson.str(pollBody, "status");
    }

    /**
     * Phone (signed in): confirm a code. RPC checks hash, server-time
     * expiry, per-user attempts and single-use in SQL, stores the
     * phone's session payload encrypted under the pairing code.
     * Distinct outcome — never a bare boolean.
     */
    public SbPairing.ConfirmResult confirmPairing(SbSession s, String code) {
        String normalized = SbPairing.normalizeCode(code);
        // The payload is sealed under the 6-digit pairing code, so the
        // data key can ride along: that is how a new TV skips typing
        // the 24-character recovery code (owner decision, item 9).
        byte[] dek = SyncCipher.dekCopy();
        String payload = "{\"rt\":\"" + SbJson.esc(s.refreshToken)
            + "\",\"uid\":\"" + SbJson.esc(s.userId)
            + "\",\"email\":\"" + SbJson.esc(s.email) + "\""
            + (dek == null ? "" : ",\"dek\":\"" + SbCrypto.b64encode(dek) + "\"")
            + "}";
        String cipher = SbCrypto.encrypt("pair:" + normalized, payload);
        if (cipher == null) return SbPairing.ConfirmResult.NETWORK;
        String body = "{\"p_code\":\"" + SbJson.esc(normalized)
            + "\",\"p_payload\":\"" + SbJson.esc(cipher) + "\"}";
        Resp r = call("POST", "/rest/v1/rpc/confirm_layali_pairing",
            body, s.accessToken);
        return SbPairing.parseConfirmResult(r.body, r.code);
    }

    /** TV: exchange confirmed pairing for its own session (single-use). */
    public SbSession exchangePairing(String sessionId, String code) {
        String body = "{\"p_session\":\"" + SbJson.esc(sessionId)
            + "\",\"p_code\":\"" + SbJson.esc(code) + "\"}";
        Resp r = call("POST", "/rest/v1/rpc/exchange_layali_pairing",
            body, null);
        if (!r.ok || r.body == null) return null;
        String cipher = r.body.trim();
        if (cipher.startsWith("\"") && cipher.endsWith("\"")
                && cipher.length() >= 2) {
            cipher = SbJson.str("{\"v\":" + cipher + "}", "v");
        } else {
            return null;
        }
        String plain = SbCrypto.decrypt("pair:" + code, cipher);
        if (plain == null) return null;
        String dekB64 = SbJson.str(plain, "dek");
        if (dekB64 != null && !dekB64.isEmpty()) pairingDek = dekB64;
        SbSession seed = new SbSession();
        seed.refreshToken = SbJson.str(plain, "rt");
        seed.userId = SbJson.str(plain, "uid");
        seed.email = SbJson.str(plain, "email");
        seed.accessToken = "pairing-seed";
        return refresh(seed);
    }


    // ---- device registry + account deletion (schema prepared
    // 2026-12-16, layali-devices-account-schema.sql; until the owner
    // pastes it these return 404 and the app says so honestly) ----

    public static String deviceBody(String deviceId, String name,
                                    String kind, String appVersion) {
        return "{\"p_device_id\":\"" + SbJson.esc(deviceId)
            + "\",\"p_name\":\"" + SbJson.esc(name)
            + "\",\"p_kind\":\"" + SbJson.esc(kind)
            + "\",\"p_app_version\":\"" + SbJson.esc(appVersion) + "\"}";
    }

    /** Upsert this device (RPC stamps account + last_seen server-side). */
    public Resp registerDevice(SbSession s, String deviceId, String name,
                               String kind, String appVersion) {
        return call("POST", "/rest/v1/rpc/layali_register_device",
            deviceBody(deviceId, name, kind, appVersion), s.accessToken);
    }

    /** Own devices only (RLS). Body is a JSON array when activated. */
    public Resp listDevices(SbSession s) {
        return call("GET",
            "/rest/v1/layali_devices?select=device_id,name,device_kind,"
                + "app_version,last_seen,revoked_at&order=last_seen.desc",
            null, s.accessToken);
    }

    public Resp revokeDevice(SbSession s, String deviceId) {
        return call("POST", "/rest/v1/rpc/layali_revoke_device",
            "{\"p_device_id\":\"" + SbJson.esc(deviceId) + "\"}",
            s.accessToken);
    }

    /** Server-side account deletion RPC (prepared schema). */
    public Resp deleteAccount(SbSession s) {
        return call("POST", "/rest/v1/rpc/layali_delete_account", "{}",
            s.accessToken);
    }

    /** Best-effort removal of a tombstoned profile record (own row). */
    public Resp deleteRecord(SbSession s, String profileId) {
        return call("DELETE",
            "/rest/v1/layali_sync_records?profile_id=eq."
                + SbJson.esc(profileId), null, s.accessToken);
    }

    /** True when the prepared schema is not pasted yet (table/RPC absent). */
    public static boolean notActivated(Resp r) {
        return r != null && (r.code == 404
            || (r.body != null && (r.body.contains("PGRST202")
                || r.body.contains("PGRST205")
                || r.body.contains("42P01"))));
    }

    // ---- transport ----

    public static final class Resp {
        public boolean ok;
        public int code;
        public String body = "";
        /** Parsed Retry-After wait in ms (clamped), -1 = absent. */
        public long retryAfterMs = -1L;
        /** True when the body was refused for exceeding the cap or
         *  the call deadline; body is empty, never truncated. */
        public boolean bodyRefused;
    }

    private Resp call(String method, String path, String body,
                      String bearer) {
        return call(method, path, body, bearer, null);
    }

    private Resp call(String method, String path, String body,
                      String bearer, String prefer) {
        Resp r = transport.send(method, base + path, body, bearer,
            prefer, anonKey);
        if (r != null && r.retryAfterMs >= 0) {
            lastRetryAfterMs = r.retryAfterMs;
        }
        return r;
    }

    private static Resp httpSend(String method, String url, String body,
                                 String bearer, String prefer,
                                 String anonKey) {
        Resp r = new Resp();
        HttpURLConnection c = null;
        long deadline = System.currentTimeMillis() + CALL_DEADLINE_MS;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            // Never auto-follow redirects: the apikey/Authorization
            // headers must not be forwarded to another host (or
            // downgraded https -> http). Supabase REST/Auth answers
            // directly; a 3xx is surfaced as a failure instead.
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setConnectTimeout((int) Math.max(1L,
                Math.min(10_000L, NetPolicy.remainingMs(deadline,
                    System.currentTimeMillis()))));
            c.setReadTimeout(15_000);
            c.setRequestProperty("apikey", anonKey);
            c.setRequestProperty("Authorization", "Bearer "
                + (bearer == null || bearer.isEmpty() ? anonKey : bearer));
            c.setRequestProperty("Content-Type", "application/json");
            if (prefer != null) c.setRequestProperty("Prefer", prefer);
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            if (NetPolicy.deadlineExceeded(deadline,
                    System.currentTimeMillis())) {
                throw new IOException("deadline");
            }
            r.code = c.getResponseCode();
            r.retryAfterMs = NetPolicy.parseRetryAfter(
                c.getHeaderField("Retry-After"),
                System.currentTimeMillis());
            InputStream in = r.code >= 200 && r.code < 300
                ? c.getInputStream() : c.getErrorStream();
            if (in != null) {
                r.body = readBodyCapped(c, in, deadline);
            }
            r.ok = r.code >= 200 && r.code < 300;
        } catch (BodyRefused e) {
            // Cap/deadline refusal: honest failure, empty body. The
            // status code and Retry-After already read stay valid.
            r.ok = false;
            r.body = "";
            r.bodyRefused = true;
        } catch (Exception e) {
            r.ok = false;
        } finally {
            if (c != null) c.disconnect();
        }
        return r;
    }

    /** Marker so a refused body is distinguishable from a dead socket. */
    private static final class BodyRefused extends IOException {
        BodyRefused(String why) { super(why); }
    }

    /**
     * Read the whole body or throw: past {@link #MAX_BODY_BYTES} or
     * past the call deadline the body is refused, never truncated
     * (a truncated sync pull parsed as "empty account" and pushed
     * back would wipe the real records). The read timeout is
     * re-armed to the remaining budget before every chunk so one
     * blocking read cannot overrun the deadline by a full timeout.
     */
    private static String readBodyCapped(HttpURLConnection c,
                                         InputStream in, long deadline)
            throws IOException {
        long declared = c.getContentLengthLong();
        if (declared > MAX_BODY_BYTES) throw new BodyRefused("too-large");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (InputStream body = in) {
            int n;
            while (true) {
                long left = NetPolicy.remainingMs(deadline,
                    System.currentTimeMillis());
                if (left <= 0) throw new BodyRefused("deadline");
                c.setReadTimeout((int) Math.max(1L,
                    Math.min(15_000L, left)));
                n = body.read(buf);
                if (n == -1) break;
                if (out.size() + n > MAX_BODY_BYTES) {
                    throw new BodyRefused("too-large");
                }
                out.write(buf, 0, n);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
