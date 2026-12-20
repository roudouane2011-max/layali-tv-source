package dev.layali.tv;

import android.content.Context;

/** Maps SbSync/pairing outcome keys to honest localized messages. */
public final class SbMessages {
    private SbMessages() {}

    public static String describe(Context c, String key) {
        if (key == null) return "";
        switch (key) {
            case "pair_linked": return c.getString(R.string.pair_linked_msg);
            case "pair_expired": return c.getString(R.string.pair_expired_msg);
            case "pair_wrong": return c.getString(R.string.pair_wrong_msg);
            case "pair_locked": return c.getString(R.string.pair_locked_msg);
            case "pair_used": return c.getString(R.string.pair_used_msg);
            case "pair_signin_first":
                return c.getString(R.string.pair_signin_first_msg);
            case "pair_network": return c.getString(R.string.pair_network_msg);
            case "pair_server": return c.getString(R.string.pair_server_msg);
            case "pair_rejected":
                return c.getString(R.string.pair_rejected_msg);
            case "sb_synced": return c.getString(R.string.sb_synced_msg);
            case "sb_sync_failed":
                return c.getString(R.string.sb_sync_failed_msg);
            case "sb_sync_locked":
                return c.getString(R.string.sb_sync_locked_msg);
            case "sb_signin_failed":
                return c.getString(R.string.sb_signin_failed_msg);
            case "sb_signed_in_sync_pending":
                return c.getString(R.string.sb_signed_in_sync_pending_msg);
            default: return key;
        }
    }
}
