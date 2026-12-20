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
 * End-to-end sync key envelope (v1.105, docs/SYNC-E2E.md).
 *
 * The sync key ("DEK") is 32 random bytes that only the user's devices
 * ever see. The server stores nothing but the DEK wrapped under a key
 * derived from a 24-character recovery code the user keeps.
 *
 * Format:  ek2|<b64 salt>|<b64 iv+ct>
 * The GCM additional authenticated data binds the blob to the account
 * id, so a wrapped key copied onto another account's row cannot be
 * opened there. Unwrap extracts the IV from the blob prefix (the arena
 * branch passed iv=null on decrypt, which made every recovery code
 * fail; fixed here and covered by SyncKeyTest round-trips).
 *
 * Recovery code: 31-character alphabet, no 0/O/1/I/L, 24 characters,
 * accepted with/without dashes and in any case.
 */
public final class SyncKeyEnvelope {

    public static final int DEK_BYTES = 32;
    public static final int SALT_BYTES = 16;
    public static final int IV_BYTES = 12;
    public static final int TAG_BITS = 128;
    public static final int CODE_ITERATIONS = 310_000;
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public static final int CODE_LEN = 24;
    public static final int GROUP = 4;
    public static final String CODE_PREFIX = "ek2|";

    private SyncKeyEnvelope() {}

    public static String newRecoveryCode(SecureRandom rnd) {
        SecureRandom r = rnd == null ? new SecureRandom() : rnd;
        StringBuilder b = new StringBuilder(CODE_LEN + CODE_LEN / GROUP);
        for (int i = 0; i < CODE_LEN; i++) {
            if (i > 0 && i % GROUP == 0) b.append('-');
            b.append(ALPHABET.charAt(r.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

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

    public static boolean validCode(String code) {
        String n = normalizeCode(code);
        if (n.length() != CODE_LEN) return false;
        for (int i = 0; i < n.length(); i++) {
            if (ALPHABET.indexOf(n.charAt(i)) < 0) return false;
        }
        return true;
    }

    public static byte[] newDek() {
        byte[] dek = new byte[DEK_BYTES];
        new SecureRandom().nextBytes(dek);
        return dek;
    }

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

    private static byte[] aad(String accountId) {
        return ("layali-ek2:" + (accountId == null ? "" : accountId))
                .getBytes(StandardCharsets.UTF_8);
    }

    /** Wrap the DEK under the recovery code, bound to the account. */
    public static String wrapWithCode(byte[] dek, String code, String accountId) {
        if (!okKey(dek) || !validCode(code)
                || accountId == null || accountId.isEmpty()) return null;
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] kek = kekFromCode(code, salt);
        if (kek == null) return null;
        byte[] sealed = gcmEncrypt(kek, dek, aad(accountId));
        Arrays.fill(kek, (byte) 0);
        if (sealed == null) return null;
        return CODE_PREFIX + SbCrypto.b64encode(salt) + "|"
                + SbCrypto.b64encode(sealed);
    }

    /** Unwrap with the recovery code; null on any mismatch, including
     *  a blob wrapped for a different account (AAD). */
    public static byte[] unwrapWithCode(String blob, String code, String accountId) {
        if (blob == null || !blob.startsWith(CODE_PREFIX) || !validCode(code)
                || accountId == null || accountId.isEmpty()) return null;
        String rest = blob.substring(CODE_PREFIX.length());
        int bar = rest.indexOf('|');
        if (bar <= 0 || bar + 1 >= rest.length()) return null;
        byte[] salt = SbCrypto.b64decode(rest.substring(0, bar));
        byte[] sealed = SbCrypto.b64decode(rest.substring(bar + 1));
        if (salt == null || sealed == null || salt.length != SALT_BYTES) return null;
        byte[] kek = kekFromCode(code, salt);
        if (kek == null) return null;
        byte[] dek = gcmDecrypt(kek, sealed, aad(accountId));
        Arrays.fill(kek, (byte) 0);
        return okKey(dek) ? dek : null;
    }

    private static boolean okKey(byte[] k) {
        return k != null && k.length == DEK_BYTES;
    }

    /** AES-256-GCM, fresh IV prefixed: iv+ct. */
    private static byte[] gcmEncrypt(byte[] key, byte[] plain, byte[] aad) {
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            if (aad != null) c.updateAAD(aad);
            byte[] ct = c.doFinal(plain);
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            return blob;
        } catch (Exception e) {
            return null;
        }
    }

    /** Inverse of gcmEncrypt: the IV is the first IV_BYTES of the blob. */
    private static byte[] gcmDecrypt(byte[] key, byte[] blob, byte[] aad) {
        try {
            if (blob == null || blob.length <= IV_BYTES) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES));
            if (aad != null) c.updateAAD(aad);
            return c.doFinal(blob, IV_BYTES, blob.length - IV_BYTES);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isEnvelope(String blob) {
        return blob != null && blob.startsWith(CODE_PREFIX);
    }

    public static byte[] utf8(String s) {
        return s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
    }
}
