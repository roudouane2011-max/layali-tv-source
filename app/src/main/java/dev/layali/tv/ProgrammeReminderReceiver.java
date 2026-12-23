package dev.layali.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** EPG programme reminder alarm fire. Non-exported: only this app's own
 *  explicit PendingIntent can reach it. The process may be cold when the
 *  alarm fires, so Store is initialised first. */
public final class ProgrammeReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        try { Store.init(ctx); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        if (intent == null) return;
        ProgrammeReminder.fire(ctx, intent.getStringExtra("rec"));
    }
}
