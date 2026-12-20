package dev.layali.tv;

import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Build;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Android TV Watch-Next row (point 3): publishes the currently-watched
 * movie/series episode so the TV home screen can resume it. Uses the
 * platform TvContract provider directly (no extra library). All failures
 * are swallowed: phones and non-TV ROMs simply have no such row.
 */
public final class WatchNext {
    private WatchNext() {}

    private static final String PREF_ID = "watchnext_id";
    private static final String PREF_KEY = "watchnext_key";

    public static void publish(Context ctx, Channel c, long positionMs, long durationMs) {
        if (ctx == null || c == null || Build.VERSION.SDK_INT < 26) return;
        if (!WatchNextPolicy.eligible(c.kind(), positionMs, durationMs)) return;
        try {
            Store.init(ctx);
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(WatchNextPolicy.uriFor(c.key())));
            intent.setComponent(new ComponentName(ctx, DeepLinkActivity.class));
            ContentValues v = new ContentValues();
            v.put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                    TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE);
            v.put(TvContract.WatchNextPrograms.COLUMN_TITLE, c.name);
            if (c.group != null && !c.group.isEmpty())
                v.put(TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE, c.group);
            if (c.logo != null && c.logo.startsWith("http"))
                v.put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, c.logo);
            v.put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, intent.toUri(Intent.URI_INTENT_SCHEME));
            v.put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, (int) positionMs);
            if (durationMs > 0)
                v.put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, (int) durationMs);
            v.put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                    System.currentTimeMillis());
            Uri uri = TvContract.WatchNextPrograms.CONTENT_URI;
            long oldId = Store.sp().getLong(PREF_ID, -1);
            String oldKey = Store.sp().getString(PREF_KEY, "");
            if (oldId > 0 && c.key().equals(oldKey)) {
                ctx.getContentResolver().update(
                        ContentUris.withAppendedId(uri, oldId), v, null, null);
            } else {
                if (oldId > 0) {
                    try {
                        ctx.getContentResolver().delete(
                                ContentUris.withAppendedId(uri, oldId), null, null);
                    } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
                }
                Uri created = ctx.getContentResolver().insert(uri, v);
                long id = created == null ? -1 : ContentUris.parseId(created);
                Store.sp().edit().putLong(PREF_ID, id).putString(PREF_KEY, c.key()).apply();
            }
        } catch (Throwable t) {
            Guard.log(Level.WARN, "watchnext", "publish failed: " + t.getClass().getSimpleName());
        }
    }

    /** Remove our row (playback finished). */
    public static void clear(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 26) return;
        try {
            Store.init(ctx);
            long id = Store.sp().getLong(PREF_ID, -1);
            if (id > 0) {
                ctx.getContentResolver().delete(ContentUris.withAppendedId(
                        TvContract.WatchNextPrograms.CONTENT_URI, id), null, null);
            }
            Store.sp().edit().remove(PREF_ID).remove(PREF_KEY).apply();
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    /** True when the provider answers (diagnostics/screenshot honesty). */
    public static boolean providerPresent(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 26) return false;
        try (Cursor cur = ctx.getContentResolver().query(
                TvContract.WatchNextPrograms.CONTENT_URI,
                new String[]{TvContract.WatchNextPrograms._ID}, null, null, null)) {
            return cur != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
