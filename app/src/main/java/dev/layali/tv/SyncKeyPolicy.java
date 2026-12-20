package dev.layali.tv;

/**
 * Rollout decision table for end-to-end sync keys.
 *
 * The user chose "enabled by default" for every signed-in account, so
 * {@link #enabled(String)} returns true unless the stored flag is the
 * literal "0" — a rollback switch that must keep working without an
 * app update (settings row "مزامنة مشفّرة").
 *
 * Table (see docs/SYNC-E2E.md §3):
 *
 *   enabled  local key  server row   decision
 *   -------  ---------  ----------   --------------------------------
 *   false    any        any          MODE_L1     (rollback)
 *   true     yes        any          MODE_L2
 *   true     no         yes          NEEDS_UNLOCK (enter recovery code)
 *   true     no         no           NEEDS_ACTIVATION (first device)
 *
 * Pure Java, JVM-tested.
 */
public final class SyncKeyPolicy {

    /** Records sealed with the account-derived key (no E2E). */
    public static final int MODE_L1 = 0;
    /** Records sealed with the user's data key. */
    public static final int MODE_L2 = 1;
    /** E2E is on and keys exist on the server, but this device is new. */
    public static final int NEEDS_UNLOCK = 2;
    /** E2E is on and no keys exist yet: this device becomes the first. */
    public static final int NEEDS_ACTIVATION = 3;

    public static final String SETTING = "sync_e2e";

    private SyncKeyPolicy() {}

    /** Rollout: on, unless the stored flag is exactly "0". */
    public static boolean enabled(String stored) {
        if (stored == null) return true;
        String s = stored.trim();
        return !"0".equals(s) && !"false".equalsIgnoreCase(s);
    }

    public static boolean enabledDefault() {
        return true;
    }

    /** The value to persist for the rollback switch. */
    public static String storedFlag(boolean enabled) {
        return enabled ? "1" : "0";
    }

    /**
     * What should the sync engine do?
     *
     * @param enabled      {@link #enabled(String)} of the stored flag
     * @param hasLocalDek  a data key is loaded in this process
     * @param hasServerRow the account already has a wrapped-dek row
     */
    public static int decide(boolean enabled, boolean hasLocalDek,
                             boolean hasServerRow) {
        if (!enabled) return MODE_L1;
        if (hasLocalDek) return MODE_L2;
        return hasServerRow ? NEEDS_UNLOCK : NEEDS_ACTIVATION;
    }

    /** Does this decision let the app read "l2:" records right now? */
    public static boolean canReadE2e(int decision) {
        return decision == MODE_L2;
    }

    /** Does the user have to be interrupted before syncing? (one screen) */
    public static boolean needsUserAction(int decision) {
        return decision == NEEDS_UNLOCK || decision == NEEDS_ACTIVATION;
    }

    /** Short Arabic-ready reason code for logs / support. */
    public static String code(int decision) {
        switch (decision) {
            case MODE_L1: return "l1";
            case MODE_L2: return "l2";
            case NEEDS_UNLOCK: return "needs_unlock";
            case NEEDS_ACTIVATION: return "needs_activation";
            default: return "unknown";
        }
    }
}
