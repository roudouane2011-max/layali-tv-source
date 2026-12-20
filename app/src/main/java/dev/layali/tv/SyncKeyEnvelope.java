package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end sync key envelope (P1, design in docs/SYNC-E2E.md).
 *
 * The sync key ("DEK") is 32 random bytes that only the user's devices
 * ever see. The server stores nothing but the DEK wrapped under a key
 * derived from a 24-character recovery code the user keeps, so the
 * server cannot decrypt sync records any more — which is exactly what
 * "l1:" (key derived from the account id) could not promise.
 *
 * Formats (both self-describing, so a reader can always route by prefix):
 *
 *   ek2|<b64 salt>|<b64 iv‖ct>      DEK wrapped under KEK = PBKDF2(code, salt)
 *
 * Only the recovery code can open it, so the wrapped blob is safe to
 * publish to the sync table; a device keeps its own copy of the DEK
 * sealed by the Android Keystore (SyncKeys), never on disk in the clear.
 *
 * The recovery code uses a 31-character alphabet with no 0/O/1/I/L, is
 * accepted with or without dashes and in any case, and is 24 characters
 * of entropy (120 bits) — far beyond guessing, while still typeable on a
 * TV remote.
 */
public final class SyncKeyEnvelope {

    public static final int DEK_BYTES = 32;
    public static final int SALT_BYTES = 16;
    public static final int IV_BYTES = 12;
    public static final int TAG_BITS = 128;

    /** PBKDF2 rounds for the recovery code (runs once per device unlock). */
    public static final int CODE_ITERATIONS = 310_000;

    /** No 0/O/1/I/L: unreadable on a TV screen and on paper. */
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public static final int CODE_LEN = 24;
    public static final int GROUP = 4;

    public static final String CODE_PREFIX = "ek2|";

    private SyncKeyEnvelope() {}

    // ---------------------------------------------------------------- codes

    /** New recovery code, grouped 4-4-4-4-4-4 ("XXXX-XXXX-…"). */
    public static String newRecoveryCode(SecureRandom rnd) {
        SecureRandom r = rnd == null ? new SecureRandom() : rnd;
        StringBuilder b = new StringBuilder(CODE_LEN + CODE_LEN / GROUP);
        for (int i = 0; i < CODE_LEN; i++) {
            if (i > 0 && i % GROUP == 0) b.append('-');
            b.append(ALPHABET.charAt(r.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

    /** Strip separators/space, upper-case; "" for null. */
    public static String normalizeCode(String code) {
        if (code == null) return "";
        StringBuilder b = new StringBuilder(code.length());
        for (int i = 0; i < code.length(); i++) {
            char c = Character.toUpperCase(code.charAt(i));
            if (c == '-' || c == ' ' || c == '\t' || c == '\n' || c == '\r') continue;
            b.append(c);
        }
        return b.toString();
    }

    /** True when the code has 24 characters, all from the alphabet. */
    public static boolean validCode(String code) {
        String n = normalizeCode(code);
        if (n.length() != CODE_LEN) return false;
        for (int i = 0; i < n.length(); i++) {
            if (ALPHABET.indexOf(n.charAt(i)) < 0) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- keys

    /** 32 fresh bytes from the platform CSPRNG. */
    public static byte[] newDek() {
        byte[] dek = new byte[DEK_BYTES];
        new SecureRandom().nextBytes(dek);
        return dek;
    }

    /** KEK = PBKDF2-HMAC-SHA256(normalized code, salt, 310k, 256 bit). */
    public static byte[] kekFromCode(String code, byte[] salt) {
        String n = normalizeCode(code);
        if (!validCode(n) || salt == null) return null;
        try {
            PBEKeySpec spec = new PBEKeySpec(n.toCharArray(), salt,
                    CODE_ITERATIONS, DEK_BYTES * 8);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } catch (Exception e) {
            return null;
        }
    }

    // -------------------------------------------------------------- wrapping

    /** Wrap the DEK under the recovery code: "ek2|<b64 salt>|<b64 iv‖ct>". */
    public static String wrapWithCode(byte[] dek, String code) {
        return wrapWithCode(dek, code, null);
    }

    public static String wrapWithCode(byte[] dek, String code, SecureRandom rnd) {
        if (!okKey(dek) || !validCode(code)) return null;
        SecureRandom r = rnd == null ? new SecureRandom() : rnd;
        byte[] salt = new byte[SALT_BYTES];
        r.nextBytes(salt);
        byte[] kek = kekFromCode(code, salt);
        if (kek == null) return null;
        byte[] sealed = gcm(Cipher.ENCRYPT_MODE, kek, null, dek);
        if (sealed == null) return null;
        // Wipe the derived key from this frame as soon as it is used.
        Arrays.fill(kek, (byte) 0);
        return CODE_PREFIX + SbCrypto.b64encode(salt) + "|" + SbCrypto.b64encode(sealed);
    }

    /** Unwrap an "ek2|…" blob with the recovery code; null on any mismatch. */
    public static byte[] unwrapWithCode(String blob, String code) {
        if (blob == null || !blob.startsWith(CODE_PREFIX) || !validCode(code)) return null;
        String rest = blob.substring(CODE_PREFIX.length());
        int bar = rest.indexOf('|');
        if (bar <= 0 || bar + 1 >= rest.length()) return null;
        byte[] salt = SbCrypto.b64decode(rest.substring(0, bar));
        byte[] sealed = SbCrypto.b64decode(rest.substring(bar + 1));
        if (salt == null || sealed == null || salt.length != SALT_BYTES) return null;
        byte[] kek = kekFromCode(code, salt);
        if (kek == null) return null;
        byte[] dek = gcm(Cipher.DECRYPT_MODE, kek, null, sealed);
        Arrays.fill(kek, (byte) 0);
        return okKey(dek) ? dek : null;
    }

    // ---------------------------------------------------------------- helpers

    private static boolean okKey(byte[] k) {
        return k != null && k.length == DEK_BYTES;
    }

    /** AES-256-GCM with a fresh 12-byte IV: b64(iv ‖ ct) layout. */
    private static byte[] gcm(int mode, byte[] key, byte[] ivIn, byte[] in) {
        try {
            byte[] iv = ivIn;
            if (mode == Cipher.ENCRYPT_MODE) {
                iv = new byte[IV_BYTES];
                new SecureRandom().nextBytes(iv);
            }
            if (iv == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] out = c.doFinal(in);
            if (mode == Cipher.ENCRYPT_MODE) {
                byte[] blob = new byte[iv.length + out.length];
                System.arraycopy(iv, 0, blob, 0, iv.length);
                System.arraycopy(out, 0, blob, iv.length, out.length);
                return blob;
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Debug helper: does this blob look like an envelope? */
    public static boolean isEnvelope(String blob) {
        return blob != null && blob.startsWith(CODE_PREFIX);
    }

    /** UTF-8 bytes helper kept here so callers stop re-implementing it. */
    public static byte[] utf8(String s) {
        return s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
    }
}
