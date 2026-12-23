package dev.layali.tv;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Daily subscription-expiry check: re-probes enabled Xtream sources lightly,
 * updates their stored expiry/status only when the panel answers (a network
 * failure keeps the previous truth), and shows one notification for sources
 * that expire within ExpiryPolicy.WARN_DAYS or already expired. Uses an
 * inexact daily AlarmManager window (no exact-alarm permission); boot and
 * app start reschedule it.
 */
public final class ExpiryReminder {
    private ExpiryReminder() {}

    static final String ACTION_CHECK = "dev.layali.tv.EXPIRY_CHECK";
    private static final String CHANNEL_ID = "expiry_reminders";
    private static final String KEY_NEXT = "expiry_next_at";
    private static final String KEY_DAY = "expiry_notice_day";
    private static final String KEY_LEVEL = "expiry_notice_level";
    private static final int MAX_CHECKS = 60;
    private static final int MAX_LINES = 4;
    private static final int REQ_ALARM = 7401;
    private static final int REQ_TAP = 7402;
    private static final int NOTIFY_ID = 7450;

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, ExpiryCheckReceiver.class);
        i.setAction(ACTION_CHECK);
        return PendingIntent.getBroadcast(ctx, REQ_ALARM, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Keep one daily check scheduled; re-asserts the pending alarm after boot. */
    public static void ensureScheduled(Context ctx) {
        try {
            SharedPreferences sp = Store.sp();
            long now = System.currentTimeMillis();
            long next = sp == null ? 0 : sp.getLong(KEY_NEXT, 0);
            if (next <= now) next = ExpiryPolicy.nextCheckAt(now);
            schedule(ctx, next);
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Inexact window: no SCHEDULE_EXACT_ALARM permission needed. */
    public static void schedule(Context ctx, long atMs) {
        try {
            long now = System.currentTimeMillis();
            if (atMs <= now) atMs = now + 60_000L;
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setWindow(AlarmManager.RTC_WAKEUP, atMs, 10 * 60_000L, alarmIntent(ctx));
            SharedPreferences sp = Store.sp();
            if (sp != null) sp.edit().putLong(KEY_NEXT, atMs).apply();
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** Re-probe enabled Xtream sources, store honest results, notify once per day. */
    public static void checkNow(Context ctx) {
        try {
            List<Source> all = StoreSources.loadSources();
            long now = System.currentTimeMillis();
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            StringBuilder body = new StringBuilder();
            int levelMax = ExpiryPolicy.NONE;
            int lines = 0, extra = 0, checked = 0;
            for (Source s : all) {
                if (s == null || !s.enabled) continue;
                Source eff = s.type == Source.M3U ? s.derivedXtream() : s;
                if (eff == null || eff.type != Source.XTREAM) continue;
                String key = CatalogHealth.sourceKey(s);
                StoreHealth.SourceStatus st = StoreHealth.sourceStatus(key);
                long exp = st != null ? st.expMs : -1;
                if (checked < MAX_CHECKS) {
                    checked++;
                    try {
                        XtreamCatalog.UserInfoFull u = XtreamCatalog.userInfoFull(eff, 5000, 8000);
                        if (u.auth == 1) {
                            exp = u.expMs > 0 ? u.expMs : -1;
                            StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_CONNECTED, 0, 0,
                                    u.expMs > 0 ? u.expMs : -1, "");
                        } else if (u.expMs > 0 && u.expMs < now) {
                            exp = u.expMs;
                            StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_EXPIRED, 0, now,
                                    u.expMs, "expired");
                        }
                    } catch (Exception ignored) {
                        // Offline or transient: keep the stored truth, never invent a status.
                    }
                }
                int lv = ExpiryPolicy.level(exp, now);
                if (lv == ExpiryPolicy.NONE) continue;
                if (lv > levelMax) levelMax = lv;
                if (lines < MAX_LINES) {
                    if (body.length() > 0) body.append("\n");
                    body.append(ctx.getString(
                            lv == ExpiryPolicy.EXPIRED
                                    ? R.string.expiry_line_expired : R.string.expiry_line_soon,
                            CatalogSources.safeSourceLabel(s), fmt.format(new Date(exp))));
                    lines++;
                } else {
                    extra++;
                }
            }
            if (levelMax != ExpiryPolicy.NONE) notifySummary(ctx, levelMax, body.toString(), extra, now);
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    private static void notifySummary(Context ctx, int level, String body, int extra, long now) {
        try {
            SharedPreferences sp = Store.sp();
            long lastDay = sp == null ? -1 : sp.getLong(KEY_DAY, -1);
            int lastLevel = sp == null ? 0 : sp.getInt(KEY_LEVEL, 0);
            if (!ExpiryPolicy.shouldNotify(level, lastDay, lastLevel, now)) return;
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        ctx.getString(R.string.expiry_channel),
                        NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            String text = body;
            if (extra > 0) {
                String more = ctx.getString(R.string.expiry_more, extra);
                text = text.isEmpty() ? more : text + "\n" + more;
            }
            Intent open = new Intent(ctx, SourcesActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent tap = PendingIntent.getActivity(ctx, REQ_TAP, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(ctx, CHANNEL_ID)
                    : new android.app.Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(ctx.getString(level == ExpiryPolicy.EXPIRED
                            ? R.string.expiry_title_expired : R.string.expiry_title_soon))
                    .setContentText(text)
                    .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                    .setContentIntent(tap)
                    .setAutoCancel(true);
            if (sp != null) {
                sp.edit().putLong(KEY_DAY, ExpiryPolicy.dayStamp(now))
                        .putInt(KEY_LEVEL, level).apply();
            }
            nm.notify(NOTIFY_ID, b.build());
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }
}
