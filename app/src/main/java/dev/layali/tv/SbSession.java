package dev.layali.tv;

/**
 * Supabase auth session (pure model, no Android/org.json so it is
 * JVM-testable). Persisted ONLY encrypted (Store Keystore) by SbSync;
 * never logged.
 */
public final class SbSession {
    public String accessToken = "";
    public String refreshToken = "";
    public String userId = "";
    public String email = "";
    public long expiresAtMs = 0;

    public boolean valid() {
        return !accessToken.isEmpty() && !userId.isEmpty();
    }

    /** Refresh a little before true expiry (60 s margin). */
    public boolean needsRefresh(long nowMs) {
        return valid() && nowMs >= expiresAtMs - 60_000L;
    }

    public String toJson() {
        return "{\"at\":\"" + SbJson.esc(accessToken)
            + "\",\"rt\":\"" + SbJson.esc(refreshToken)
            + "\",\"uid\":\"" + SbJson.esc(userId)
            + "\",\"email\":\"" + SbJson.esc(email)
            + "\",\"exp\":" + expiresAtMs + "}";
    }

    public static SbSession fromJson(String json) {
        if (json == null) return null;
        SbSession s = new SbSession();
        s.accessToken = SbJson.str(json, "at");
        s.refreshToken = SbJson.str(json, "rt");
        s.userId = SbJson.str(json, "uid");
        s.email = SbJson.str(json, "email");
        s.expiresAtMs = SbJson.num(json, "exp", 0);
        return s.valid() ? s : null;
    }

    /** Parse a Supabase token-endpoint response body. */
    public static SbSession fromTokenResponse(String body, long nowMs) {
        if (body == null) return null;
        SbSession s = new SbSession();
        s.accessToken = SbJson.str(body, "access_token");
        s.refreshToken = SbJson.str(body, "refresh_token");
        long expiresIn = SbJson.num(body, "expires_in", 3600);
        s.expiresAtMs = nowMs + expiresIn * 1000L;
        String user = SbJson.obj(body, "user");
        if (!user.isEmpty()) {
            s.userId = SbJson.str(user, "id");
            s.email = SbJson.str(user, "email");
        }
        return s.valid() ? s : null;
    }
}
