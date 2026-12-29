package dev.layali.tv;

/**
 * Rollout decision table for end-to-end sync keys (v1.105).
 *
 * E2E is OFF by default for every account (owner decision 2026-12-20:
 * build ready, general activation only by his explicit later order).
 * It turns on only when the user activates it on the account screen,
 * sees the recovery code, and confirms saving it — never silently in
 * a background sync round.
 *
 *   enabled  local key  server row   decision
 *   -------  ---------  ----------   --------------------------------
 *   false    any        any          MODE_L1 (write l1; l2 still
 *                                     readable if a local key exists)
 *   true     yes        any          MODE_L2
 *   true     no         yes          NEEDS_UNLOCK (recovery code)
 *   true     no         no           NEEDS_ACTIVATION (first device)
 *
 * Pure Java, JVM-tested (test/SyncKeyTest.java).
 */
public final class SyncKeyPolicy {

    public static final int MODE_L1 = 0;
    public static final int MODE_L2 = 1;
    public static final int NEEDS_UNLOCK = 2;
    public static final int NEEDS_ACTIVATION = 3;

    /** Base setting name; the stored key is account-scoped (prefKey). */
    public static final String SETTING = "sync_e2e";

    private SyncKeyPolicy() {}

    /** OFF by default: only the literal "1"/"true" enables. */
    public static boolean enabled(String stored) {
        if (stored == null) return false;
        String s = stored.trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    public static boolean enabledDefault() {
        return false;
    }

    public static String storedFlag(boolean enabled) {
        return enabled ? "1" : "0";
    }

    public static int decide(boolean enabled, boolean hasLocalDek,
                             boolean hasServerRow) {
        if (!enabled) return MODE_L1;
        if (hasLocalDek) return MODE_L2;
        return hasServerRow ? NEEDS_UNLOCK : NEEDS_ACTIVATION;
    }

    public static boolean canReadE2e(int decision) {
        return decision == MODE_L2;
    }

    public static boolean needsUserAction(int decision) {
        return decision == NEEDS_UNLOCK || decision == NEEDS_ACTIVATION;
    }

    public static String code(int decision) {
        switch (decision) {
            case MODE_L1: return "l1";
            case MODE_L2: return "l2";
            case NEEDS_UNLOCK: return "needs_unlock";
            case NEEDS_ACTIVATION: return "needs_activation";
            default: return "unknown";
        }
    }

    /**
     * Push guard (blocker: locked/old device overwriting l2 with l1).
     * A round may push only when the remote holds no l2 record, or
     * this device both writes l2 and can read the remote l2 records.
     * Otherwise the round is pull-only.
     */
    public static boolean pushAllowed(boolean remoteHasL2,
                                      boolean willWriteL2,
                                      boolean canReadRemoteL2) {
        if (!remoteHasL2) return true;
        return willWriteL2 && canReadRemoteL2;
    }

    /** Short account fingerprint for account-scoped local storage keys,
     *  so switching accounts on one device never mixes keys/codes.
     *  AUDIT-2: a failed digest must not collapse to "" — two accounts would
     *  then share one key namespace. Fall back to a length-tagged identity
     *  hash of the id itself, which is still distinct per account. */
    public static String accountSuffix(String accountId) {
        if (accountId == null || accountId.isEmpty()) return "none";
        String h = SbCrypto.sha256Hex("layali-acct:" + accountId);
        if (!SbCrypto.isValidDigest(h)) return "id" + accountId.hashCode();
        return h.length() >= 16 ? h.substring(0, 16) : h;
    }

    public static String prefKey(String base, String accountId) {
        return base + "_" + accountSuffix(accountId);
    }

    /** Non-secret DEK fingerprint for the migration change-hash: when
     *  the mode or the key changes, the hash changes and records are
     *  re-pushed in the new format (real l1->l2 migration).
     *  AUDIT-2: "nodigest" is returned instead of "" so a failed hash forces
     *  a re-push rather than masquerading as an unchanged key. */
    public static String dekFingerprint(byte[] dek) {
        if (dek == null || dek.length == 0) return "none";
        String h = SbCrypto.sha256Hex(SbCrypto.b64encode(dek));
        if (!SbCrypto.isValidDigest(h)) return "nodigest";
        return h.length() >= 16 ? h.substring(0, 16) : h;
    }

    public static String migrationTag(boolean writeL2, byte[] dek) {
        return writeL2 ? "l2:" + dekFingerprint(dek) : "l1";
    }
}
