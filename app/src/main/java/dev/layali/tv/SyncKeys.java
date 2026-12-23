package dev.layali.tv;

import java.security.KeyStore;
import java.util.Arrays;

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
 * Device side of the end-to-end sync key (v1.105, docs/SYNC-E2E.md).
 *
 * Safety rules (each fixes a named arena-branch blocker):
 *  - OFF by default; prepare() in a background round NEVER creates a
 *    key. Activation is a user flow: beginActivation() mints a pending
 *    DEK+code in memory, the UI shows the code and the user confirms
 *    saving it, only then commitActivation() writes anything.
 *  - Creation is insert-only after a fresh ABSENT check; a fetch ERROR
 *    aborts (unknown is not "first device"), and a 409 race loser
 *    discards its pending key and becomes NEEDS_UNLOCK. No upsert.
 *  - All local storage and the Keystore alias are account-scoped, and
 *    seals/records/envelopes carry account AAD.
 *  - The pairing channel never carries the DEK (6-digit code is
 *    offline-breakable); new devices use the recovery code.
 *  - Revoking a device rotates the DEK (epoch-conditional update)
 *    behind the same mandatory new-code display.
 *  - Rollback (disable) writes l1 again but keeps the local key so
 *    existing l2 records stay readable; nothing is deleted.
 */
public final class SyncKeys {

    private static final String PREF_DEK = "sb_dek";
    private static final String PREF_CODE = "sb_code";
    private static final String PREF_HAS = "sb_keys_on_server";
    private static final String PREF_EPOCH = "sb_key_epoch";
    private static final String SEAL_PREFIX = "ks1|";
    private static final long PENDING_TTL_MS = 10 * 60 * 1000L;

    private static volatile String lastNote = "";
    private static byte[] pendingDek;
    private static String pendingCode;
    private static String pendingAccount;
    private static boolean pendingRotation;
    private static long pendingAtMs;

    private SyncKeys() {}

    private static String key(String base, String uid) {
        return SyncKeyPolicy.prefKey(base, uid);
    }

    private static String alias(String uid) {
        return "layali_sync_" + SyncKeyPolicy.accountSuffix(uid);
    }

    public static synchronized boolean enabled(String uid) {
        if (uid == null || uid.isEmpty()) return false;
        return SyncKeyPolicy.enabled(
                StoreSession.accountPref(key(SyncKeyPolicy.SETTING, uid)));
    }

    public static synchronized int stateFast(String uid) {
        if (uid == null || uid.isEmpty()) return SyncKeyPolicy.MODE_L1;
        boolean hasLocal = SyncCipher.e2eActive(uid)
                || !StoreSession.accountPref(key(PREF_DEK, uid)).isEmpty();
        boolean hasServer = "1".equals(StoreSession.accountPref(key(PREF_HAS, uid)));
        return SyncKeyPolicy.decide(enabled(uid), hasLocal, hasServer);
    }

    public static String lastNote() {
        return lastNote == null ? "" : lastNote;
    }

    public static synchronized boolean loadFromDevice(String uid) {
        if (uid == null || uid.isEmpty()) return false;
        if (SyncCipher.e2eActive(uid)) return true;
        byte[] dek = unseal(uid, StoreSession.accountPref(key(PREF_DEK, uid)));
        if (dek == null || dek.length != SyncKeyEnvelope.DEK_BYTES) return false;
        SyncCipher.useDek(uid, dek);
        return true;
    }

    /**
     * Background round hook: load the local key for reading/writing,
     * and refresh the server-row hint when enabled but locked.
     * NEVER creates a key and never enables anything.
     */
    public static synchronized void prepare(SbClient client, SbSession s) {
        if (s == null || s.userId == null || s.userId.isEmpty()) return;
        String uid = s.userId;
        if (loadFromDevice(uid)) {
            lastNote = enabled(uid) ? "l2" : "l1_read_l2";
            return;
        }
        if (!enabled(uid)) {
            lastNote = "disabled";
            return;
        }
        if (client == null) return;
        SbClient.AccountKey k = client.getAccountKey(s);
        if (k.state == SbClient.KEY_FOUND) {
            StoreSession.putAccountPref(key(PREF_HAS, uid), "1");
            StoreSession.putAccountPref(key(PREF_EPOCH, uid), Long.toString(k.epoch));
            lastNote = "locked";
        } else if (k.state == SbClient.KEY_ABSENT) {
            StoreSession.putAccountPref(key(PREF_HAS, uid), "");
            lastNote = "needs_activation";
        } else {
            // Unknown (offline, table not created yet, ...): keep the
            // previous hint, stay pull-safe, create nothing.
            lastNote = "key_fetch_failed";
        }
    }

    // ------------------------------------------------ activation flow

    /** Mint a pending key+code for display. Nothing is written to the
     *  server or disk and sync keeps writing l1 until commit. */
    public static synchronized String beginActivation(String uid, boolean rotation) {
        if (uid == null || uid.isEmpty()) return null;
        cancelPendingLocked();
        pendingDek = SyncKeyEnvelope.newDek();
        pendingCode = SyncKeyEnvelope.newRecoveryCode(null);
        pendingAccount = uid;
        pendingRotation = rotation;
        pendingAtMs = System.currentTimeMillis();
        return pendingCode;
    }

    public static synchronized void cancelPending() {
        cancelPendingLocked();
    }

    private static void cancelPendingLocked() {
        if (pendingDek != null) Arrays.fill(pendingDek, (byte) 0);
        pendingDek = null;
        pendingCode = null;
        pendingAccount = null;
        pendingRotation = false;
        pendingAtMs = 0;
    }

    private static boolean pendingValid(String uid, boolean rotation) {
        return pendingDek != null && pendingCode != null
                && uid != null && uid.equals(pendingAccount)
                && rotation == pendingRotation
                && System.currentTimeMillis() - pendingAtMs <= PENDING_TTL_MS;
    }

    /**
     * Commit after the user confirmed saving the displayed code.
     * Insert-only; any doubt aborts with the old state untouched.
     */
    public static synchronized boolean commitActivation(SbClient client, SbSession s) {
        if (client == null || s == null || !pendingValid(s.userId, false)) {
            lastNote = "no_pending";
            return false;
        }
        String uid = s.userId;
        SbClient.AccountKey cur = client.getAccountKey(s);
        if (cur.state == SbClient.KEY_FOUND) {
            StoreSession.putAccountPref(key(PREF_HAS, uid), "1");
            lastNote = "already_exists";
            cancelPendingLocked();
            return false;
        }
        if (cur.state != SbClient.KEY_ABSENT) {
            lastNote = "key_fetch_failed";
            return false; // keep pending so the user can retry
        }
        String wrapped = SyncKeyEnvelope.wrapWithCode(pendingDek, pendingCode, uid);
        if (wrapped == null) { lastNote = "wrap_failed"; return false; }
        SbClient.Resp r = client.insertAccountKey(s, wrapped);
        if (SbClient.insertConflict(r.code)) {
            // Another device won the first-device race. Discard ours;
            // this device must unlock with the winner's code.
            StoreSession.putAccountPref(key(PREF_HAS, uid), "1");
            lastNote = "race_lost";
            cancelPendingLocked();
            return false;
        }
        if (!SbClient.insertCreated(r.code)) {
            lastNote = "insert_failed";
            return false;
        }
        installLocked(uid, pendingDek, pendingCode, 1);
        cancelPendingLocked();
        lastNote = "activated";
        reencryptNow();
        return true;
    }

    /** Rotation after a device revoke: epoch-conditional update. */
    public static synchronized boolean commitRotation(SbClient client, SbSession s) {
        if (client == null || s == null || !pendingValid(s.userId, true)) {
            lastNote = "no_pending";
            return false;
        }
        String uid = s.userId;
        SbClient.AccountKey cur = client.getAccountKey(s);
        if (cur.state != SbClient.KEY_FOUND || cur.epoch <= 0) {
            lastNote = cur.state == SbClient.KEY_ERROR
                    ? "key_fetch_failed" : "no_key_on_server";
            return false;
        }
        String wrapped = SyncKeyEnvelope.wrapWithCode(pendingDek, pendingCode, uid);
        if (wrapped == null) { lastNote = "wrap_failed"; return false; }
        SbClient.Resp r = client.rotateAccountKey(s, wrapped, cur.epoch);
        if (!SbClient.rotateApplied(r.code, r.body)) {
            lastNote = "rotate_failed";
            return false;
        }
        installLocked(uid, pendingDek, pendingCode, cur.epoch + 1);
        cancelPendingLocked();
        lastNote = "rotated";
        reencryptNow();
        return true;
    }

    private static void installLocked(String uid, byte[] dek, String code, long epoch) {
        StoreSession.putAccountPref(key(PREF_DEK, uid), seal(uid, dek));
        StoreSession.putAccountPref(key(PREF_CODE, uid),
                seal(uid, SyncKeyEnvelope.utf8(
                        SyncKeyEnvelope.normalizeCode(code))));
        StoreSession.putAccountPref(key(PREF_HAS, uid), "1");
        StoreSession.putAccountPref(key(PREF_EPOCH, uid), Long.toString(epoch));
        StoreSession.putAccountPref(key(SyncKeyPolicy.SETTING, uid),
                SyncKeyPolicy.storedFlag(true));
        SyncCipher.useDek(uid, dek);
    }

    /** Adopt the account key with the recovery code. */
    public static synchronized boolean unlock(SbClient client, SbSession s, String code) {
        if (client == null || s == null || !SyncKeyEnvelope.validCode(code)) {
            lastNote = "bad_code";
            return false;
        }
        String uid = s.userId;
        SbClient.AccountKey k = client.getAccountKey(s);
        if (k.state == SbClient.KEY_ERROR) {
            lastNote = "key_fetch_failed";
            return false;
        }
        if (k.state == SbClient.KEY_ABSENT) {
            lastNote = "no_key_on_server";
            return false;
        }
        byte[] dek = SyncKeyEnvelope.unwrapWithCode(k.wrapped, code, uid);
        if (dek == null) {
            lastNote = "wrong_code";
            return false;
        }
        installLocked(uid, dek, code, k.epoch);
        lastNote = "unlocked";
        reencryptNow();
        return true;
    }

    /** Rollback: write l1 again, keep the key for reading l2. */
    public static synchronized void disable(String uid) {
        if (uid == null || uid.isEmpty()) return;
        StoreSession.putAccountPref(key(SyncKeyPolicy.SETTING, uid),
                SyncKeyPolicy.storedFlag(false));
        lastNote = "disabled";
    }

    /** Sign-out: drop this account's local key material only. */
    public static synchronized void forget(String uid) {
        SyncCipher.clearDek();
        cancelPendingLocked();
        lastNote = "";
        if (uid == null || uid.isEmpty()) return;
        StoreSession.putAccountPref(key(SyncKeyPolicy.SETTING, uid), "");
        StoreSession.putAccountPref(key(PREF_DEK, uid), "");
        StoreSession.putAccountPref(key(PREF_CODE, uid), "");
        StoreSession.putAccountPref(key(PREF_HAS, uid), "");
        StoreSession.putAccountPref(key(PREF_EPOCH, uid), "");
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(alias(uid))) ks.deleteEntry(alias(uid));
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "keystore clear failed: "
                    + e.getClass().getSimpleName());
        }
    }

    public static synchronized String recoveryCode(String uid) {
        if (uid == null || uid.isEmpty()) return "";
        byte[] raw = unseal(uid, StoreSession.accountPref(key(PREF_CODE, uid)));
        if (raw == null) return "";
        String n = new String(raw, java.nio.charset.Charset.forName("UTF-8"));
        // Re-group for display.
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            if (i > 0 && i % SyncKeyEnvelope.GROUP == 0) b.append('-');
            b.append(n.charAt(i));
        }
        return b.toString();
    }

    /** Force re-push of every profile record in the current format. */
    public static void reencryptNow() {
        for (StoreProfiles.ProfileInfo p : StoreProfiles.profiles()) {
            if (p.uuid == null || p.uuid.isEmpty()) continue;
            StoreSession.putAccountPref("sb_hash_" + p.uuid, "");
        }
    }

    // ------------------------------------------------------- keystore io

    private static String seal(String uid, byte[] plain) {
        if (plain == null) return "";
        try {
            SecretKey key = keystoreKey(uid, true);
            if (key == null) return "";
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key);
            c.updateAAD(SyncKeyEnvelope.utf8("layali-ks:" + uid));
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

    private static byte[] unseal(String uid, String stored) {
        if (stored == null || !stored.startsWith(SEAL_PREFIX)) return null;
        try {
            byte[] blob = Base64.decode(stored.substring(SEAL_PREFIX.length()),
                    Base64.NO_WRAP);
            if (blob == null || blob.length <= 12) return null;
            SecretKey key = keystoreKey(uid, false);
            if (key == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, blob, 0, 12));
            c.updateAAD(SyncKeyEnvelope.utf8("layali-ks:" + uid));
            return c.doFinal(blob, 12, blob.length - 12);
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey keystoreKey(String uid, boolean create) {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(alias(uid))) {
                return (SecretKey) ks.getKey(alias(uid), null);
            }
            if (!create) return null;
            KeyGenerator kg = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(alias(uid),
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
