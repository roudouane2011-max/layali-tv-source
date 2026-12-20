package dev.layali.tv;

/**
 * Which key a sync record is sealed with (v1.105). Pure Java.
 *
 * The in-memory DEK is bound to one account id: a key loaded for
 * account A is never used for account B. Writing l2 requires both an
 * explicit user activation (writeE2e) and the DEK; if activation is
 * on but the key is missing, encrypt returns null (abort the push)
 * instead of silently downgrading to l1. Reading routes on the
 * record prefix, so l1 stays readable and l2 stays readable after a
 * rollback to l1 writing as long as the device keeps its key.
 */
public final class SyncCipher {

    private static volatile byte[] activeDek;
    private static volatile String activeAccount;

    private final String accountId;
    private final byte[] dek;
    private final boolean writeE2e;

    private SyncCipher(String accountId, byte[] dek, boolean writeE2e) {
        this.accountId = accountId;
        this.dek = dek;
        this.writeE2e = writeE2e;
    }

    public static synchronized void useDek(String accountId, byte[] dek) {
        if (accountId == null || accountId.isEmpty()
                || dek == null || dek.length != SyncKeyEnvelope.DEK_BYTES) {
            activeDek = null;
            activeAccount = null;
            return;
        }
        activeDek = dek.clone();
        activeAccount = accountId;
    }

    public static synchronized void clearDek() {
        activeDek = null;
        activeAccount = null;
    }

    public static boolean e2eActive(String accountId) {
        return accountId != null && accountId.equals(activeAccount)
                && activeDek != null;
    }

    static synchronized byte[] dekCopy(String accountId) {
        if (!e2eActive(accountId)) return null;
        return activeDek.clone();
    }

    public static SyncCipher forAccount(String accountId, boolean writeE2e) {
        return new SyncCipher(accountId, dekCopy(accountId), writeE2e);
    }

    public boolean encryptsEndToEnd() {
        return writeE2e && dek != null;
    }

    public boolean canReadE2e() {
        return dek != null;
    }

    /** Migration tag for the change hash (mode + key fingerprint). */
    public String migrationTag() {
        return SyncKeyPolicy.migrationTag(encryptsEndToEnd(), dek);
    }

    public String encrypt(String plain) {
        if (writeE2e) {
            if (dek == null) return null; // locked: never downgrade
            return SbCrypto.encryptWithKey(dek, plain, accountId);
        }
        return SbCrypto.encrypt(accountId, plain);
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return null;
        if (SbCrypto.isEndToEnd(stored)) {
            return dek == null ? null
                    : SbCrypto.decryptWithKey(dek, stored, accountId);
        }
        return SbCrypto.decrypt(accountId, stored);
    }

    public int mode() {
        return encryptsEndToEnd()
                ? SyncKeyPolicy.MODE_L2 : SyncKeyPolicy.MODE_L1;
    }

    public String describe() {
        return encryptsEndToEnd() ? "l2" : "l1";
    }
}
