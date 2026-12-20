package dev.layali.tv;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/**
 * Watch-Next deep-link rules (point 3): the TV home row opens
 * layali://watchnext/<channel-key>; the key carries no credentials
 * (name + group only, same as Channel.key()).
 */
public final class WatchNextPolicy {
    private WatchNextPolicy() {}

    public static final String PREFIX = "layali://watchnext/";

    public static String uriFor(String channelKey) {
        try {
            return PREFIX + URLEncoder.encode(channelKey == null ? "" : channelKey, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return PREFIX;
        }
    }

    /** Channel key from a deep link, "" when the link is not ours. */
    public static String keyFrom(String uri) {
        if (uri == null || !uri.startsWith(PREFIX)) return "";
        try {
            return URLDecoder.decode(uri.substring(PREFIX.length()), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** Only VOD-ish items belong in Watch Next; live channels do not resume. */
    public static boolean eligible(int kind, long positionMs, long durationMs) {
        if (kind == Channel.KIND_LIVE) return false;
        if (positionMs < 60_000L) return false;
        return durationMs <= 0 || positionMs < durationMs - 60_000L;
    }
}
