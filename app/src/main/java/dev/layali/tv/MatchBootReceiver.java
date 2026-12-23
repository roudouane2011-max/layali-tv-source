package dev.layali.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** AUDIT-005: boot reschedule only. This is the sole exported receiver;
 *  the internal MATCH_REMINDER action lives on the non-exported
 *  MatchReminderReceiver so other apps cannot forge reminder intents. */
public final class MatchBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null || !(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))) return; // v1.93: update kills alarms
        try { Store.init(ctx); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        MatchReminder.rescheduleAll(ctx);
        ProgrammeReminder.rescheduleAll(ctx);
        ExpiryReminder.ensureScheduled(ctx);
    }
}
