package dev.layali.tv;

import java.security.SecureRandom;

/**
 * Task 1: TV pairing protocol (pure logic). The TV creates a
 * pairing session and shows a 6-digit code + QR; the signed-in
 * phone confirms with the code; the TV then exchanges the
 * confirmed session for its own auth session. No credential is
 * ever typed on the TV.
 *
 * Expiry is anchored SERVER-side only: the pairing_sessions row
 * defaults created_at/expires_at from the database now(), and
 * the client never sends or computes an expiry (the insert
 * payload is id + code_hash only, enforced by column grants).
 * A TV box with a wrong wall clock therefore cannot expire its
 * own code; the TV countdown runs on elapsed (monotonic) time
 * purely for display. Window is 10 minutes: the old 5 was eaten
 * by phone sign-in + navigation before the code was typed.
 *
 * Rules pinned by tests: codes are 6 digits, expire after
 * {@link #TTL_MS} of server time, are single-use (a confirmed
 * or expired code can never confirm again), wrong attempts do
 * not burn the code before the lock threshold, and every
 * outcome maps to a distinct honest message.
 */
public final class SbPairing {

    /** Server-side window (DB default now() + 10 minutes). */
    public static final long TTL_MS = 10 * 60_000L;
    public static final int MAX_ATTEMPTS = 5;
    public static final int CODE_LEN = 6;

    public enum Status { PENDING, CONFIRMED, EXPIRED, LOCKED, CONSUMED }

    /**
     * Outcome of a phone confirm, as reported by the
     * confirm_layali_pairing RPC status string. Distinct values so the
     * phone never again shows one conflated «wrong or expired»
     * for five different failures. REJECTED is the honest
     * degradation against the OLD boolean RPC (false carries no
     * reason) until the owner pastes layali-supabase-schema.sql.
     */
    public enum ConfirmResult {
        CONFIRMED("pair_linked"),
        EXPIRED("pair_expired"),
        WRONG("pair_wrong"),
        LOCKED("pair_locked"),
        USED("pair_used"),
        UNAUTHENTICATED("pair_signin_first"),
        NETWORK("pair_network"),
        SERVER("pair_server"),
        REJECTED("pair_rejected");

        public final String messageKey;
        ConfirmResult(String k) { messageKey = k; }
    }

    /** How an account/sync row press links this device. TV never
     *  opens a browser (no suitable browser, silent failure, no
     *  guaranteed deep-link return): it pairs by code. Phone keeps
     *  browser PKCE. Signed-in sync row syncs. */
    public enum LinkAction { PAIR, BROWSER, SYNC, ALREADY }
    public static LinkAction linkAction(boolean tv, boolean signedIn,
                                        boolean syncRow) {
        if (signedIn) return syncRow ? LinkAction.SYNC : LinkAction.ALREADY;
        return tv ? LinkAction.PAIR : LinkAction.BROWSER;
    }

    private SbPairing() {}

    /** A fresh 6-digit code (leading zeros kept). */
    public static String newCode(SecureRandom rnd) {
        int n = rnd.nextInt(1_000_000);
        return String.format(java.util.Locale.US, "%06d", n);
    }

    /**
     * Tolerant phone entry: strips spaces/dashes and converts
     * Arabic-Indic (٠١٢٣٤٥٦٧٨٩) and Eastern Arabic (۰۱۲۳۴۵۶۷۸۹)
     * digits to ASCII. Returns "" for null. The normalized form
     * is what gets hashed/encrypted, matching the TV's code.
     */
    public static String normalizeCode(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '٠' && c <= '٩') c = (char) ('0' + c - '٠');
            else if (c >= '۰' && c <= '۹') c = (char) ('0' + c - '۰');
            if (c == ' ' || c == '-' || c == '\u00A0' || c == '\u202F' || c == '\t') continue;
            out.append(c);
        }
        return out.toString();
    }

    public static boolean isCode(String s) {
        if (s == null || s.length() != CODE_LEN) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** What the QR encodes: the confirm payload. */
    public static String qrPayload(String sessionId, String code) {
        return "layali://pair?session=" + sessionId + "&code=" + code;
    }

    /** Parse a scanned/typed payload back to {sessionId, code}. */
    public static String[] parsePayload(String payload) {
        if (payload == null) return null;
        String p = payload.trim();
        String plain = normalizeCode(p);
        if (isCode(plain)) return new String[]{"", plain};
        if (!p.startsWith("layali://pair?")) return null;
        String session = "", code = "";
        for (String kv : p.substring("layali://pair?".length()).split("&")) {
            int eq = kv.indexOf('=');
            if (eq < 0) continue;
            String k = kv.substring(0, eq), v = kv.substring(eq + 1);
            if (k.equals("session")) session = v;
            else if (k.equals("code")) code = normalizeCode(v);
        }
        return isCode(code) ? new String[]{session, code} : null;
    }

    /**
     * Milliseconds left in the window given ELAPSED (monotonic)
     * time since the code was shown — never wall-clock time, so
     * a skewed or NTP-jumping TV clock cannot expire the code
     * on screen. Display only; the server decides real expiry.
     */
    public static long remainingMs(long elapsedMs) {
        return Math.max(0L, TTL_MS - Math.max(0L, elapsedMs));
    }

    /** Countdown label m:ss (Latin digits, like the code). */
    public static String countdownLabel(long elapsedMs) {
        long sec = (remainingMs(elapsedMs) + 999L) / 1000L;
        return String.format(java.util.Locale.US, "%d:%02d",
            sec / 60, sec % 60);
    }

    /**
     * Map a confirm_layali_pairing RPC response to an outcome. New RPC
     * returns a JSON string status ("confirmed"/"expired"/…);
     * the old RPC returns a JSON boolean — true still means
     * confirmed, false is honestly REJECTED (reason unknown),
     * never guessed as expired. httpCode 0 = transport failure.
     */
    public static ConfirmResult parseConfirmResult(String body,
                                                   int httpCode) {
        if (httpCode == 401 || httpCode == 403) {
            return ConfirmResult.UNAUTHENTICATED;
        }
        if (httpCode == 0) {
            return ConfirmResult.NETWORK;  // transport failure
        }
        if (httpCode < 200 || httpCode >= 300) {
            // RPC missing/erroring server-side (e.g. 404/500):
            // honest server error, never «expired».
            return ConfirmResult.SERVER;
        }
        String b = body == null ? "" : body.trim();
        if (b.startsWith("\"") && b.endsWith("\"") && b.length() >= 2) {
            b = b.substring(1, b.length() - 1);
        }
        switch (b) {
            case "confirmed": case "true": return ConfirmResult.CONFIRMED;
            case "expired": return ConfirmResult.EXPIRED;
            case "wrong": return ConfirmResult.WRONG;
            case "locked": return ConfirmResult.LOCKED;
            case "used": return ConfirmResult.USED;
            case "unauthenticated": return ConfirmResult.UNAUTHENTICATED;
            case "false": return ConfirmResult.REJECTED;
            default: return ConfirmResult.REJECTED;
        }
    }

    /**
     * One pairing session's lifecycle (the TV side mirrors the
     * server row; the same rules are enforced in SQL).
     * createdMs is SERVER time in production; the pure model
     * only ever compares elapsed deltas.
     */
    public static final class Session {
        public final String id;
        private final String codeHash;
        public final long createdMs;
        private Status status = Status.PENDING;
        private int attempts = 0;

        public Session(String id, String code, long nowMs) {
            this.id = id;
            this.codeHash = SbCrypto.sha256Hex(id + ":" + code);
            this.createdMs = nowMs;
        }

        public Status status(long nowMs) {
            if (status == Status.PENDING && nowMs - createdMs > TTL_MS) {
                status = Status.EXPIRED;
            }
            return status;
        }

        public int attempts() { return attempts; }

        /**
         * Phone confirms with a code, with the distinct outcome.
         * Wrong attempts below {@link #MAX_ATTEMPTS} never burn
         * the code; success is single-use.
         */
        public ConfirmResult confirmResult(String code, long nowMs) {
            Status st = status(nowMs);
            if (st == Status.EXPIRED) return ConfirmResult.EXPIRED;
            if (st == Status.LOCKED) return ConfirmResult.LOCKED;
            if (st == Status.CONFIRMED || st == Status.CONSUMED) {
                return ConfirmResult.USED;
            }
            String h = SbCrypto.sha256Hex(
                id + ":" + normalizeCode(code));
            if (!h.equals(codeHash)) {
                attempts++;
                if (attempts >= MAX_ATTEMPTS) {
                    status = Status.LOCKED;
                    return ConfirmResult.LOCKED;
                }
                return ConfirmResult.WRONG;
            }
            status = Status.CONFIRMED;
            return ConfirmResult.CONFIRMED;
        }

        /** Phone confirms with a code. True exactly once. */
        public boolean confirm(String code, long nowMs) {
            return confirmResult(code, nowMs) == ConfirmResult.CONFIRMED;
        }

        /** TV exchanges the confirmed session — single use. */
        public boolean consume(long nowMs) {
            if (status(nowMs) != Status.CONFIRMED) return false;
            status = Status.CONSUMED;
            return true;
        }
    }
}
