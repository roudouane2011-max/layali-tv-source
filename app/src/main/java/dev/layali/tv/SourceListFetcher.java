package dev.layali.tv;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Small helpers for the import screen: clipboard text, http(s) fetch, URI read. */
final class SourceListFetcher {
    private SourceListFetcher() {}

    /** Clipboard text, or "" when empty/unavailable. Credentials are never logged. */
    static String clipboardText(Context c) {
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence cs = clip.getItemAt(0).coerceToText(c);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.ROOT);
        return low.startsWith("http://") || low.startsWith("https://");
    }

    /** Fetch a remote .txt/.m3u list (3 MB cap) and parse it. Throws on HTTP/network failure. */
    static List<Source> fetchAndParse(String url) throws Exception {
        return SourceListParser.parse(httpGet(url, 6000, 10000, 3_000_000));
    }

    static List<Source> parseUri(ContentResolver cr, Uri uri) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) return new ArrayList<>();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (bo.size() + n > 3_000_000) break;
                bo.write(buf, 0, n);
            }
        }
        return SourceListParser.parse(new String(bo.toByteArray(), StandardCharsets.UTF_8));
    }

    static String httpGet(String url, int connectTimeoutMs, int readTimeoutMs, int cap) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectTimeoutMs);
        c.setReadTimeout(readTimeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bo.size() + n > cap) break;
                    bo.write(buf, 0, n);
                }
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    static int countOccurrences(String hay, String needle) {
        int count = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            count++;
            i += needle.length();
        }
        return count;
    }
}
