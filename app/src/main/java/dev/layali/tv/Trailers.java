package dev.layali.tv;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/**
 * Opens a provider-supplied trailer link: the YouTube app when the link is a
 * YouTube video, otherwise any app or browser that accepts the https link.
 * Nothing opens when the source sent no usable link.
 */
final class Trailers {
    private Trailers() {}

    static void open(Context ctx, String raw) {
        if (ctx == null || !StoreSettings.providerTrailersOn()) return;
        String url = TrailerPolicy.normalize(raw);
        if (url.isEmpty()) {
            Toast.makeText(ctx, R.string.trailer_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        String id = TrailerPolicy.youtubeId(url);
        if (!id.isEmpty() && tryOpen(ctx, new Intent(Intent.ACTION_VIEW,
                Uri.parse("vnd.youtube:" + id)))) return;
        if (!tryOpen(ctx, new Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            Toast.makeText(ctx, R.string.trailer_no_app, Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean tryOpen(Context ctx, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (SecurityException e) {
            return false;
        }
    }
}
