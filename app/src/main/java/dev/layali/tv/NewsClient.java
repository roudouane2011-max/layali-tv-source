package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * News row data (owner 2026-12-20): free keyless Arabic RSS feeds
 * (NewsPolicy.FEEDS, verified live), fetched deferred after first
 * frame, disk-cached 30 min. Failure with no cache = row hides
 * quietly; failure with cache = stale cache stands. No invented
 * headlines, ever.
 */
public final class NewsClient {
    private NewsClient() {}

    public interface Callback { void onNews(List<NewsPolicy.Item> items); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean fetching;
    private static long lastFetchAt;

    private static File cacheFile(Context c) {
        return new File(c.getFilesDir(), "news_cache.txt");
    }

    /** Cached items immediately (may be empty), no network. */
    public static List<NewsPolicy.Item> cached(Context c) {
        try {
            File f = cacheFile(c);
            if (!f.exists() || f.length() > 512 * 1024)
                return new ArrayList<>();
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
            }
            return NewsPolicy.decode(
                    new String(buf, StandardCharsets.UTF_8)).items;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static NewsPolicy.Cached readCache(Context c) {
        try {
            File f = cacheFile(c);
            if (!f.exists() || f.length() > 512 * 1024)
                return NewsPolicy.decode("");
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
            }
            return NewsPolicy.decode(new String(buf, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return NewsPolicy.decode("");
        }
    }

    /**
     * Deferred fetch: callback on main thread with merged items.
     * Fresh cache answers without network. One fetch at a time,
     * throttled to the cache TTL.
     */
    public static void fetch(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        final NewsPolicy.Cached cache = readCache(app);
        long now = System.currentTimeMillis();
        if (NewsPolicy.cacheFresh(cache, now)) {
            MAIN.post(() -> cb.onNews(cache.items));
            return;
        }
        synchronized (NewsClient.class) {
            if (fetching || now - lastFetchAt < 60_000L) {
                MAIN.post(() -> cb.onNews(cache.items));
                return;
            }
            fetching = true;
            lastFetchAt = now;
        }
        new Thread(() -> {
            List<NewsPolicy.Item> all = new ArrayList<>();
            for (NewsPolicy.Feed feed : NewsPolicy.FEEDS) {
                try {
                    String xml = get(feed.url);
                    if (xml != null)
                        all.addAll(NewsPolicy.parse(xml, feed.source, 10));
                } catch (Exception ignored) {
                    // One dead feed never kills the row; others stand.
                }
            }
            final List<NewsPolicy.Item> merged = NewsPolicy.merge(all);
            synchronized (NewsClient.class) { fetching = false; }
            if (!merged.isEmpty()) {
                try (FileOutputStream o = new FileOutputStream(cacheFile(app))) {
                    o.write(NewsPolicy.encode(merged,
                            System.currentTimeMillis())
                            .getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) { /* cache is best-effort */ }
                MAIN.post(() -> cb.onNews(merged));
            } else {
                // Fetch failed: stale cache stands, else row hides.
                MAIN.post(() -> cb.onNews(cache.items));
            }
        }, "news").start();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "LayaliTV/1.99 (Android TV)");
        c.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (out.size() + n > 1024 * 1024) return null;
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }
}
