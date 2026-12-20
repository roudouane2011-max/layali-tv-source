package dev.layali.tv;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Device side of the end-to-end sync key (docs/SYNC-E2E.md).
 *
 * What lives where:
 *   server  : "ek2|salt|iv+ct"  — the DEK wrapped under PBKDF2(recovery code)
 *   device  : "ks1|iv+ct"       — the DEK sealed by an Android Keystore key
 *                                 (non-exportable, no user-auth prompt: a
 *                                 TV remote cannot do biometrics)
 *   paper   : the 24-character recovery code, shown ONCE
 *
 * The Keystore seal is a convenience, not the security boundary: the
 * recovery code is. If the Keystore is unavailable (a few cheap Amlogic
 * images ship without a working provider) the DEK simply stays in RAM
 * for the session and the user is asked for the code after a reboot —
 * never written to plain SharedPreferences.
 *
 * Rollout: on by default for every signed-in account (owner decision).
 * {@link SyncKeyPolicy#SETTING} = "0" is the rollback switch and keeps
 * working without an app update ("l1:" records stay readable).
 */
public final class SyncKeys {

    /** Keystore alias for the wrapping key. */
    private static final String ALIAS = "layali_sync_keys";
    /** Sealed DEK. */
    private static final String PREF_DEK = "sb_dek";
    /** Sealed recovery code, only so the owner can re-read it later. */
    private static final String PREF_CODE = "sb_code";
    /** "1" once a wrapped DEK exists on the server. */
    private static final String PREF_HAS = "sb_keys_on_server";
    private static final String SEAL_PREFIX = "ks1|";

    /** Set right after activation so the UI can show the code once. */
    private static volatile String pendingCode;

    /** Why the last prepare() stopped, for the account screen. */
    private static volatile String lastNote = "";

    private SyncKeys() {}

    // ------------------------------------------------------------ state

    public static synchronized boolean enabled() {
        return SyncKeyPolicy.enabled(Store.accountPref(SyncKeyPolicy.SETTING));
    }

    /** Turn E2E on/off. Off = rollback: writes go back to "l1:" and the
     *  in-memory key is dropped; the wrapped key stays on the server so
     *  nothing is lost if it is turned on again. */
    public static synchronized void setEnabled(boolean on) {
        Store.putAccountPref(SyncKeyPolicy.SETTING,
                SyncKeyPolicy.storedFlag(on));
        if (on) {
            loadFromDevice();
        } else {
            SyncCipher.clearDek();
        }
    }

    public static int state() {
        boolean hasLocal = SyncCipher.e2eActive() || loadFromDevice();
        boolean hasServer = "1".equals(Store.accountPref(PREF_HAS));
        return SyncKeyPolicy.decide(enabled(), hasLocal, hasServer);
    }

    /** Same table as {@link #state()} but never touches the Keystore,
     *  so the account screen can call it while building its view. */
    public static int stateFast() {
        boolean hasLocal = SyncCipher.e2eActive()
                || !Store.accountPref(PREF_DEK).isEmpty();
        boolean hasServer = "1".equals(Store.accountPref(PREF_HAS));
        return SyncKeyPolicy.decide(enabled(), hasLocal, hasServer);
    }

    public static String lastNote() {
        return lastNote == null ? "" : lastNote;
    }

    /** The code created in this session, consumed once by the UI. */
    public static String takePendingCode() {
        String c = pendingCode;
        pendingCode = null;
        return c;
    }

    public static boolean hasSecret() {
        return loadFromDevice() || "1".equals(Store.accountPref(PREF_HAS));
    }

    // ------------------------------------------------------------ lifecycle

    /** Load the device copy into RAM (no network). Safe to call often. */
    public static synchronized boolean loadFromDevice() {
        if (SyncCipher.e2eActive()) return true;
        if (!enabled()) return false;
        byte[] dek = unseal(Store.accountPref(PREF_DEK));
        if (dek == null || dek.length != SyncKeyEnvelope.DEK_BYTES) return false;
        SyncCipher.useDek(dek);
        return true;
    }

    /** Sign-out: drop everything this device holds for the account. */
    public static synchronized void forget() {
        SyncCipher.clearDek();
        pendingCode = null;
        lastNote = "";
        // The rollout switch belongs to the account that just went away:
        // the next account starts from the default (on).
        Store.putAccountPref(SyncKeyPolicy.SETTING, "");
        Store.putAccountPref(PREF_DEK, "");
        Store.putAccountPref(PREF_CODE, "");
        Store.putAccountPref(PREF_HAS, "");
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "keystore clear failed: "
                    + e.getClass().getSimpleName());
        }
    }

    /**
     * Called from a sync round (background thread, live session).
     * Never throws, never blocks a sync round for long: it returns and
     * the round continues in "l1:" mode when the account is locked.
     */
    public static synchronized void prepare(SbClient client, SbSession s) {
        if (!enabled()) {
            SyncCipher.clearDek();
            lastNote = "disabled";
            return;
        }
        if (SyncCipher.e2eActive()) return;
        if (loadFromDevice()) return;
        if (client == null || s == null) return;
        try {
            String wrapped = client.getAccountKey(s);
            if (wrapped == null || wrapped.isEmpty()) {
                // First device for this account: create the key now.
                if (activate(client, s)) lastNote = "activated";
                else lastNote = "activate_failed";
                return;
            }
            Store.putAccountPref(PREF_HAS, "1");
            lastNote = "locked"; // needs the recovery code
        } catch (Exception e) {
            lastNote = "key_fetch_failed";
            Guard.log(Level.WARN, "sb", "account key fetch failed: "
                    + e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------ flows

    /**
     * Create a new DEK + recovery code and publish the wrapped DEK.
     * Returns true when the server accepted it. The code is kept in
     * {@link #takePendingCode()} for exactly one display.
     */
    public static synchronized boolean activate(SbClient client, SbSession s) {
        if (client == null || s == null) return false;
        String code = SyncKeyEnvelope.newRecoveryCode(null);
        byte[] dek = SyncKeyEnvelope.newDek();
        String wrapped = SyncKeyEnvelope.wrapWithCode(dek, code);
        if (wrapped == null) return false;
        if (!client.putAccountKey(s, wrapped)) return false;
        Store.putAccountPref(PREF_DEK, seal(dek));
        Store.putAccountPref(PREF_CODE, seal(SyncKeyEnvelope.utf8(code)));
        Store.putAccountPref(PREF_HAS, "1");
        SyncCipher.useDek(dek);
        pendingCode = code;
        lastNote = "activated";
        return true;
    }

    /**
     * Adopt an existing account key with the recovery code. On success
     * this device can read "l2:" records from then on.
     */
    public static synchronized boolean unlock(SbClient client, SbSession s,
                                              String code) {
        if (client == null || s == null || !SyncKeyEnvelope.validCode(code)) {
            lastNote = "bad_code";
            return false;
        }
        try {
            String wrapped = client.getAccountKey(s);
            if (wrapped == null || wrapped.isEmpty()) {
                lastNote = "no_key_on_server";
                return false;
            }
            byte[] dek = SyncKeyEnvelope.unwrapWithCode(wrapped, code);
            if (dek == null) {
                lastNote = "wrong_code";
                return false;
            }
            Store.putAccountPref(PREF_DEK, seal(dek));
            Store.putAccountPref(
                    PREF_CODE,
                    seal(SyncKeyEnvelope.utf8(
                            SyncKeyEnvelope.normalizeCode(code))));
            Store.putAccountPref(PREF_HAS, "1");
            SyncCipher.useDek(dek);
            lastNote = "unlocked";
            return true;
        } catch (Exception e) {
            lastNote = "unlock_failed";
            return false;
        }
    }

    /**
     * Adopt a data key received over the pairing channel (base64).
     * The pairing payload was sealed under the one-shot 6-digit code,
     * so this is not a weaker path than typing the recovery code — it
     * just avoids 24 characters on a TV remote.
     */
    public static synchronized boolean adopt(String dekB64) {
        if (dekB64 == null || dekB64.isEmpty()) return false;
        byte[] dek = SbCrypto.b64decode(dekB64);
        if (dek == null || dek.length != SyncKeyEnvelope.DEK_BYTES) return false;
        Store.putAccountPref(PREF_DEK, seal(dek));
        Store.putAccountPref(PREF_HAS, "1");
        SyncCipher.useDek(dek);
        lastNote = "adopted_pairing";
        return true;
    }

    /** Re-display the recovery code on this device (Keystore-sealed). */
    public static synchronized String recoveryCode() {
        byte[] raw = unseal(Store.accountPref(PREF_CODE));
        if (raw == null) return "";
        return new String(raw, java.nio.charset.Charset.forName("UTF-8"));
    }

    /**
     * Force the next push to rewrite every record in the new format by
     * invalidating the per-profile payload hashes. The next sync round
     * re-encrypts from the local plaintext, so "l1:" rows become "l2:"
     * without any window in which the account has no usable record.
     */
    public static void reencryptNow() {
        for (Store.ProfileInfo p : Store.profiles()) {
            if (p.uuid == null || p.uuid.isEmpty()) continue;
            Store.putAccountPref("sb_hash_" + p.uuid, "");
        }
    }

    // ------------------------------------------------------- keystore io

    private static String seal(byte[] plain) {
        if (plain == null) return "";
        try {
            SecretKey key = keystoreKey(true);
            if (key == null) return "";
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain);
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            return SEAL_PREFIX + Base64.encodeToString(blob, Base64.NO_WRAP);
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "keystore seal failed: "
                    + e.getClass().getSimpleName());
            return "";
        }
    }

    private static byte[] unseal(String stored) {
        if (stored == null || !stored.startsWith(SEAL_PREFIX)) return null;
        try {
            byte[] blob = Base64.decode(stored.substring(SEAL_PREFIX.length()),
                    Base64.NO_WRAP);
            if (blob == null || blob.length <= 12) return null;
            SecretKey key = keystoreKey(false);
            if (key == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, blob, 0, 12));
            return c.doFinal(blob, 12, blob.length - 12);
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey keystoreKey(boolean create) {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) {
                return (SecretKey) ks.getKey(ALIAS, null);
            }
            if (!create) return null;
            KeyGenerator kg = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false)
                    .build());
            return kg.generateKey();
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "keystore unavailable: "
                    + e.getClass().getSimpleName());
            return null;
        }
    }
}
