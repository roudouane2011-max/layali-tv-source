package dev.layali.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Reminder alarm fire. Non-exported (AUDIT-005): only this app's own
 *  explicit PendingIntent can reach it. Boot reschedule is separate
 *  (MatchBootReceiver). Store must be initialised first (the app
 *  process may be cold when the alarm fires). */
public final class MatchReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        try { Store.init(ctx); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        if (intent == null) return;
        MatchReminder.fire(ctx,
                intent.getStringExtra("league"),
                intent.getStringExtra("t1"),
                intent.getStringExtra("t2"),
                intent.getLongExtra("kick", 0L),
                intent.getStringExtra("channelKey"),
                intent.getStringExtra("channelName"));
    }
}
