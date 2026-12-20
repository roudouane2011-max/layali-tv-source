package dev.layali.tv;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Map;

/**
 * Match reminders: persisted in prefs, fired by an inexact AlarmManager
 * alarm 10 minutes before kickoff (no exact-alarm permission), shown as
 * a notification whose tap opens Home and plays the matched channel.
 * Boot reschedules everything still in the future.
 */
public final class MatchReminder {
    private MatchReminder() {}

    static final String ACTION_FIRE = "dev.layali.tv.MATCH_REMINDER";
    private static final String PREFIX = "match_rem_";
    private static final String CHANNEL_ID = "match_reminders";

    public static boolean isSet(MatchPolicy.Fixture f) {
        try {
            SharedPreferences sp = Store.sp();
            return sp != null && f != null && sp.contains(PREFIX + f.id());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Toggle; returns the new state. channel may be null (no broadcaster
     *  in the user's sources — reminder still fires, tap opens Home). */
    public static boolean toggle(Context ctx, MatchPolicy.Fixture f,
                                 Channel channel) {
        if (f == null) return false;
        SharedPreferences sp = Store.sp();
        if (sp == null) return false;
        String key = PREFIX + f.id();
        if (sp.contains(key)) {
            sp.edit().remove(key).apply();
            cancelAlarm(ctx, f);
            return false;
        }
        // v1.93 honest toggle: no reminder for past/date-only fixtures.
        if (!f.hasTime || f.kickoffMs - MatchPolicy.REMIND_BEFORE_MS
                <= System.currentTimeMillis()) return false;
        // league|t1|t2|kick|channelKey|channelName (channel key itself
        // contains \u0001, never |, so the split stays safe)
        String value = f.league + "|" + f.team1 + "|" + f.team2 + "|"
                + f.kickoffMs + "|"
                + (channel == null ? "" : channel.key()) + "|"
                + (channel == null ? "" : channel.name);
        sp.edit().putString(key, value).apply();
        schedule(ctx, f, channel == null ? "" : channel.key(),
                channel == null ? "" : channel.name);
        return true;
    }

    private static int requestCode(MatchPolicy.Fixture f) {
        return 7000 + Math.abs(f.id().hashCode() % 20000);
    }

    private static PendingIntent pending(Context ctx, MatchPolicy.Fixture f,
                                         String channelKey, String channelName) {
        Intent i = new Intent(ctx, MatchReminderReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra("league", f.league);
        i.putExtra("t1", f.team1);
        i.putExtra("t2", f.team2);
        i.putExtra("kick", f.kickoffMs);
        i.putExtra("channelKey", channelKey == null ? "" : channelKey);
        i.putExtra("channelName", channelName == null ? "" : channelName);
        return PendingIntent.getBroadcast(ctx, requestCode(f), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void schedule(Context ctx, MatchPolicy.Fixture f,
                                String channelKey, String channelName) {
        try {
            long at = f.kickoffMs - MatchPolicy.REMIND_BEFORE_MS;
            if (at <= System.currentTimeMillis()) at = System.currentTimeMillis() + 5000;
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            // Inexact window: no SCHEDULE_EXACT_ALARM permission needed.
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60_000L,
                    pending(ctx, f, channelKey, channelName));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    private static void cancelAlarm(Context ctx, MatchPolicy.Fixture f) {
        try {
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pending(ctx, f, "", ""));
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Reschedule all persisted future reminders (boot / app start);
     *  drop ones whose match already finished. */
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
                String[] p = ((String) e.getValue()).split("\\|", -1);
                if (p.length < 6) { ed.remove(e.getKey()); dirty = true; continue; }
                long kick;
                try { kick = Long.parseLong(p[3]); }
                catch (NumberFormatException ex) {
                    ed.remove(e.getKey()); dirty = true; continue;
                }
                if (kick + MatchPolicy.LIVE_WINDOW_MS < now) {
                    ed.remove(e.getKey()); dirty = true; continue;
                }
                schedule(ctx, new MatchPolicy.Fixture(p[0], p[1], p[2], kick, true),
                        p[4], p[5]);
            }
            if (dirty) ed.apply();
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Fire: notification + clear the persisted reminder. */
    static void fire(Context ctx, String league, String t1, String t2,
                     long kick, String channelKey, String channelName) {
        try {
            boolean ar = UiAdaptive.isRtl(ctx);
            String title = MatchPolicy.teamName(t1, ar) + " × "
                    + MatchPolicy.teamName(t2, ar);
            String body = ctx.getString(R.string.match_remind_body,
                    MatchPolicy.algiersClock(kick))
                    + (channelName == null || channelName.isEmpty()
                            ? "" : " · " + channelName);
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        ctx.getString(R.string.match_remind_channel),
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(ctx, HomeActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (channelKey != null && !channelKey.isEmpty())
                open.putExtra("match_channel_key", channelKey);
            PendingIntent tap = PendingIntent.getActivity(ctx,
                    7100 + Math.abs((t1 + t2 + kick).hashCode() % 20000), open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(ctx, CHANNEL_ID)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setContentIntent(tap)
                    .setAutoCancel(true);
            nm.notify(7200 + Math.abs((t1 + t2).hashCode() % 20000), b.build());
            SharedPreferences sp = Store.sp();
            if (sp != null) {
                MatchPolicy.Fixture f =
                        new MatchPolicy.Fixture(league, t1, t2, kick, true);
                sp.edit().remove(PREFIX + f.id()).apply();
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }
}
