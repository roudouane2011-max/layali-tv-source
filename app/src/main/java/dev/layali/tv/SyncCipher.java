package dev.layali.tv;

/**
 * Which key a sync record is sealed with, and what the account still
 * needs before it can be sealed end-to-end.
 *
 * Single place that answers the three questions the sync code used to
 * answer inline:
 *
 *  1. may this device write "l2:" records?   -> {@link #encrypt}
 *  2. can this device read a record at all?  -> {@link #decrypt}
 *  3. what must the user do next?            -> {@link SyncKeyPolicy}
 *
 * Pure Java (no Android, no org.json): the whole routing table is
 * JVM-tested in test/SyncKeyTest.java.
 */
public final class SyncCipher {

    /** The user's data key, held in memory only. */
    private static volatile byte[] activeDek;

    private final String accountId;
    private final byte[] dek;

    private SyncCipher(String accountId, byte[] dek) {
        this.accountId = accountId;
        this.dek = dek;
    }

    /** Install the data key (after unlock, pairing or activation). */
    public static void useDek(byte[] dek) {
        activeDek = (dek != null && dek.length == SyncKeyEnvelope.DEK_BYTES)
                ? dek.clone() : null;
    }

    /** Drop the in-memory data key (sign-out, account switch). */
    public static void clearDek() {
        activeDek = null;
    }

    /** Is this process allowed to write end-to-end records? */
    public static boolean e2eActive() {
        return activeDek != null;
    }

    /** Copy of the installed key, for the envelope writer only. */
    static byte[] dekCopy() {
        byte[] d = activeDek;
        return d == null ? null : d.clone();
    }

    /** Cipher bound to one account, using the installed key if any. */
    public static SyncCipher forAccount(String accountId) {
        return new SyncCipher(accountId, dekCopy());
    }

    /** True when this instance writes "l2:" records. */
    public boolean encryptsEndToEnd() {
        return dek != null;
    }

    /**
     * Seal a payload. With a data key: "l2:…". Without one: "l1:…",
     * i.e. exactly the previous behaviour — so an account that has not
     * been activated yet keeps syncing, it just does not claim E2E.
     */
    public String encrypt(String plain) {
        if (dek != null) {
            String e2e = SbCrypto.encryptWithKey(dek, plain);
            if (e2e != null) return e2e;
            // A failed E2E write must never silently downgrade to the
            // server-readable format: report failure instead.
            return null;
        }
        return SbCrypto.encrypt(accountId, plain);
    }

    /**
     * Open a stored record, routing on its own prefix — this is what
     * makes migration lazy: old "l1:" records stay readable until the
     * next push rewrites them as "l2:".
     *
     * Returns null when the record cannot be opened on this device
     * (locked account, wrong key, tampered blob). Every caller treats
     * null as "keep the local data", never as "clear it".
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return null;
        if (SbCrypto.isEndToEnd(stored)) {
            return dek == null ? null : SbCrypto.decryptWithKey(dek, stored);
        }
        return SbCrypto.decrypt(accountId, stored);
    }

    /**
     * Which format the next push will use — for the settings screen and
     * for tests. {@link #MODE_L1} / {@link #MODE_L2}.
     */
    public int mode() {
        return dek == null ? SyncKeyPolicy.MODE_L1 : SyncKeyPolicy.MODE_L2;
    }

    /** Stable label for logs (never the key itself). */
    public String describe() {
        return dek == null ? "l1" : "l2";
    }
}
