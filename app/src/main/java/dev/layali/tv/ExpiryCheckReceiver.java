package dev.layali.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Daily expiry-check alarm (non-exported: only this app's own PendingIntent
 * reaches it). goAsync hands the light network probe off the main thread,
 * and the next daily alarm is always rescheduled.
 */
public final class ExpiryCheckReceiver extends BroadcastReceiver {
    @Override public void onReceive(final Context ctx, Intent intent) {
        try { Store.init(ctx); } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
        if (intent == null || !ExpiryReminder.ACTION_CHECK.equals(intent.getAction())) return;
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ExpiryReminder.checkNow(app);
                } finally {
                    ExpiryReminder.schedule(app,
                            ExpiryPolicy.nextCheckAt(System.currentTimeMillis()));
                    pr.finish();
                }
            }
        }, "layali-expiry").start();
    }
}
