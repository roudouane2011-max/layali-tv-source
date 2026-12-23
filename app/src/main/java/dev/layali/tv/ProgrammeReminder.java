package dev.layali.tv;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Date;
import java.util.Map;

/**
 * EPG programme reminders: persisted in prefs, fired by an inexact
 * AlarmManager alarm 5 minutes before start (no exact-alarm permission),
 * shown as a notification whose tap opens Home and plays the channel
 * (same "match_channel_key" path as match reminders). Boot reschedules
 * everything that has not ended.
 */
public final class ProgrammeReminder {
    private ProgrammeReminder() {}

    static final String ACTION_FIRE = "dev.layali.tv.PROG_REMINDER";
    private static final String PREFIX = "prog_rem_";
    private static final String CHANNEL_ID = "programme_reminders";

    private static String prefKey(String channelKey, long startMs) {
        return PREFIX + Integer.toHexString(
                ProgrammeReminderPolicy.id(channelKey, startMs).hashCode());
    }

    public static boolean isSet(Channel c, EpgProgramme p) {
        try {
            SharedPreferences sp = Store.sp();
            return sp != null && c != null && p != null
                    && sp.contains(prefKey(c.key(), p.startMs));
        } catch (Throwable t) {
            return false;
        }
    }

    /** Toggle; returns the new state. Past programmes cannot be reminded. */
    public static boolean toggle(Context ctx, Channel c, EpgProgramme p) {
        if (c == null || p == null) return false;
        SharedPreferences sp = Store.sp();
        if (sp == null) return false;
        String key = prefKey(c.key(), p.startMs);
        String rec = ProgrammeReminderPolicy.encode(c.key(), c.name,
                p.startMs, p.endMs, p.title);
        if (sp.contains(key)) {
            sp.edit().remove(key).apply();
            cancelAlarm(ctx, rec);
            return false;
        }
        if (!ProgrammeReminderPolicy.canSet(p.startMs, System.currentTimeMillis())) {
            return false;
        }
        sp.edit().putString(key, rec).apply();
        schedule(ctx, rec);
        return true;
    }

    private static int requestCode(String rec) {
        return 11000 + Math.abs(rec.hashCode() % 40000);
    }

    private static PendingIntent pending(Context ctx, String rec) {
        Intent i = new Intent(ctx, ProgrammeReminderReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra("rec", rec);
        return PendingIntent.getBroadcast(ctx, requestCode(rec), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void schedule(Context ctx, String rec) {
        try {
            String[] d = ProgrammeReminderPolicy.decode(rec);
            if (d == null) return;
            long start = Long.parseLong(d[2]);
            long at = ProgrammeReminderPolicy.fireAt(start);
            if (at <= System.currentTimeMillis()) at = System.currentTimeMillis() + 5000;
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            // Inexact window: no SCHEDULE_EXACT_ALARM permission needed.
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L, pending(ctx, rec));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    private static void cancelAlarm(Context ctx, String rec) {
        try {
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pending(ctx, rec));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Reschedule all persisted future reminders (boot / app start);
     *  drop ones whose programme already ended. */
    public static void rescheduleAll(Context ctx) {
        try {
            SharedPreferences sp = Store.sp();
            if (sp == null) return;
            long now = System.currentTimeMillis();
            SharedPreferences.Editor ed = sp.edit();
            boolean dirty = false;
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                if (!e.getKey().startsWith(PREFIX)
                        || !(e.getValue() instanceof String)) continue;
                String rec = (String) e.getValue();
                String[] d = ProgrammeReminderPolicy.decode(rec);
                if (d == null) { ed.remove(e.getKey()); dirty = true; continue; }
                long end;
                try { end = Long.parseLong(d[3]); }
                catch (NumberFormatException ex) {
                    ed.remove(e.getKey()); dirty = true; continue;
                }
                if (end < now) { ed.remove(e.getKey()); dirty = true; continue; }
                schedule(ctx, rec);
            }
            if (dirty) ed.apply();
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Fire: notification + clear the persisted reminder. */
    static void fire(Context ctx, String rec) {
        try {
            String[] d = ProgrammeReminderPolicy.decode(rec);
            if (d == null) return;
            long start, end;
            try {
                start = Long.parseLong(d[2]);
                end = Long.parseLong(d[3]);
            } catch (NumberFormatException ex) {
                return;
            }
            long now = System.currentTimeMillis();
            if (!ProgrammeReminderPolicy.shouldFire(start, end, now)) return;
            String channelKey = d[0], channelName = d[1], title = d[4];
            String head = title.isEmpty()
                    ? ctx.getString(R.string.prog_remind_channel) : title;
            String clock = android.text.format.DateFormat.getTimeFormat(ctx)
                    .format(new Date(start));
            String body = ctx.getString(R.string.prog_remind_body, clock)
                    + (channelName.isEmpty() ? "" : " · " + channelName);
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        ctx.getString(R.string.prog_remind_channel),
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(ctx, HomeActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (!channelKey.isEmpty()) open.putExtra("match_channel_key", channelKey);
            PendingIntent tap = PendingIntent.getActivity(ctx,
                    11100 + Math.abs(rec.hashCode() % 20000), open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(ctx, CHANNEL_ID)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(head)
                    .setContentText(body)
                    .setContentIntent(tap)
                    .setAutoCancel(true);
            nm.notify(11200 + Math.abs(rec.hashCode() % 20000), b.build());
            SharedPreferences sp = Store.sp();
            if (sp != null) sp.edit().remove(prefKey(channelKey, start)).apply();
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }
}
