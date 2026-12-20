package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.SecretKeyFactory;

/**
 * Task 1: client-side encryption for synced sources. The server
 * only ever stores ciphertext: profile sources (hosts, usernames,
 * passwords, tokens) are AES-256-GCM encrypted on the device with
 * a key derived per account (PBKDF2-HMAC-SHA256, 120k rounds,
 * salt bound to the account id) before upload, and decrypted on
 * the receiving device after download. Pure Java — JVM-testable,
 * no Android APIs (own Base64: java.util.Base64 is API 26+, the
 * app's minSdk is 24).
 *
 * Honest limit (stated in the report): the key derives from the
 * account id, so this protects the sources blob against exposure
 * of the sync table; it is not a user-key-grade E2E scheme.
 */
public final class SbCrypto {

    private static final int ITERATIONS = 120_000;
    private static final int KEY_BITS = 256;
    private static final int IV_BYTES = 12;
    private static final String PREFIX = "l1:";

    /**
     * One-entry memo of the derived key.
     *
     * PBKDF2-HMAC-SHA256 with 120k rounds costs ~100-200 ms on the cheap
     * TV boxes this app targets, and encrypt()/decrypt() used to pay it
     * for EVERY record: a 40-record sync burned ~8 s of CPU on a 1.6 GB
     * Amlogic. The app is single-account, so caching the last key is
     * enough. The key never leaves the process; forget() drops it on
     * sign-out so a signed-out device does not keep the key around.
     */
    private static volatile String memoId;
    private static volatile SecretKeySpec memoKey;

    private SbCrypto() {}

    /** Derive the per-account sync key (deterministic on every
     *  device signed into the same account). */
    public static byte[] deriveKey(String accountId) {
        if (accountId == null || accountId.isEmpty()) return null;
        try {
            PBEKeySpec spec = new PBEKeySpec(
                ("layali-sync:" + accountId).toCharArray(),
                ("layali-sync-v1:" + accountId)
                    .getBytes(StandardCharsets.UTF_8),
                ITERATIONS, KEY_BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        } catch (Exception e) {
            return null;
        }
    }

    /** Cached key for encrypt/decrypt (see the memo comment above). */
    static SecretKeySpec keyFor(String accountId) {
        if (accountId == null || accountId.isEmpty()) return null;
        SecretKeySpec cached = memoKey;
        if (cached != null && accountId.equals(memoId)) return cached;
        byte[] raw = deriveKey(accountId);
        if (raw == null) return null;
        SecretKeySpec key = new SecretKeySpec(raw, "AES");
        memoKey = key;
        memoId = accountId;
        return key;
    }

    /** Drop the cached key (sign-out). */
    public static void forget() {
        memoId = null;
        memoKey = null;
    }

    /** Encrypt with a fresh random IV. Returns "l1:"+b64(iv‖ct). */
    public static String encrypt(String accountId, String plain) {
        SecretKeySpec key = keyFor(accountId);
        if (key == null || plain == null) return null;
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key,
                new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            return PREFIX + b64encode(blob);
        } catch (Exception e) {
            return null;
        }
    }

    /** Decrypt; null on any failure (wrong account, tampering). */
    public static String decrypt(String accountId, String stored) {
        SecretKeySpec key = keyFor(accountId);
        if (key == null || stored == null || !stored.startsWith(PREFIX)) {
            return null;
        }
        try {
            byte[] blob = b64decode(stored.substring(PREFIX.length()));
            if (blob == null || blob.length <= IV_BYTES) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(128, blob, 0, IV_BYTES));
            byte[] pt = c.doFinal(blob, IV_BYTES, blob.length - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isCiphertext(String s) {
        return s != null && s.startsWith(PREFIX);
    }

    // ---- E2E records (P1) --------------------------------------------
    //
    // "l2:" marks a record encrypted under the user's own data key
    // (the DEK from docs/SYNC-E2E.md) instead of the account-derived
    // key. Both prefixes must stay readable forever: a device that has
    // not been unlocked yet can still pull an "l1:" record, and an
    // old client that only knows "l1:" simply skips "l2:" records
    // (it already treats an undecryptable blob as "keep local data").

    public static final String E2E_PREFIX = "l2:";

    /** Encrypt under an explicit 32-byte key: "l2:"+b64(iv‖ct). */
    public static String encryptWithKey(byte[] key, String plain) {
        if (key == null || key.length != 32 || plain == null) return null;
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            return E2E_PREFIX + b64encode(blob);
        } catch (Exception e) {
            return null;
        }
    }

    /** Decrypt an "l2:" record; null when the key is wrong or the blob
     *  was tampered with (callers keep their local data in that case). */
    public static String decryptWithKey(byte[] key, String stored) {
        if (key == null || key.length != 32 || stored == null
                || !stored.startsWith(E2E_PREFIX)) {
            return null;
        }
        try {
            byte[] blob = b64decode(stored.substring(E2E_PREFIX.length()));
            if (blob == null || blob.length <= IV_BYTES) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, blob, 0, IV_BYTES));
            byte[] pt = c.doFinal(blob, IV_BYTES, blob.length - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isEndToEnd(String s) {
        return s != null && s.startsWith(E2E_PREFIX);
    }

    /** SHA-256 hex (pairing-code hashing, PKCE challenge input). */
    public static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                .digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** PKCE S256 code challenge for a verifier (base64url). */
    public static String pkceChallenge(String verifier) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return b64encode(d).replace('+', '-').replace('/', '_')
                .replace("=", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** A fresh PKCE verifier (64 url-safe chars). */
    public static String pkceVerifier() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return b64encode(b).replace('+', '-').replace('/', '_')
            .replace("=", "");
    }

    // ---- Base64 (standard alphabet, padded) — pure ----

    private static final char[] B64 =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            .toCharArray();

    public static String b64encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int b0 = data[i] & 0xFF;
            int b1 = i + 1 < data.length ? data[i + 1] & 0xFF : 0;
            int b2 = i + 2 < data.length ? data[i + 2] & 0xFF : 0;
            sb.append(B64[b0 >> 2]);
            sb.append(B64[((b0 & 3) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < data.length
                ? B64[((b1 & 15) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < data.length ? B64[b2 & 63] : '=');
        }
        return sb.toString();
    }

    public static byte[] b64decode(String s) {
        if (s == null) return null;
        int[] rev = new int[128];
        java.util.Arrays.fill(rev, -1);
        for (int i = 0; i < B64.length; i++) rev[B64[i]] = i;
        java.io.ByteArrayOutputStream out =
            new java.io.ByteArrayOutputStream();
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '=') break;
            if (ch >= 128 || rev[ch] < 0) return null;
            acc = (acc << 6) | rev[ch];
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    /** HMAC-SHA256 hex — used to hash pairing codes at rest. */
    public static String hmacHex(String key, String msg) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] d = mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
