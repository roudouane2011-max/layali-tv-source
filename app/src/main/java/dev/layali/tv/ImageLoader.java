package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import dev.layali.tv.guard.Guard;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Artwork loader with a PERSISTENT disk cache (owner field defect 2026-12-15:
 * channel icons re-downloaded on every app open, making the TV app heavy).
 * Order: memory LRU -> disk cache (no network, survives restart) -> network.
 * Downloaded bytes persist to disk (size-capped LRU eviction), decoded
 * downsampled to card/icon size, always off the main thread. A full queue
 * drops the request instead of running it on the caller/UI thread (the old
 * caller-runs policy froze the UI under a grid full of logos).
 */
public final class ImageLoader {
    private static final int DOWNLOAD_CAP_HIGH = 3 * 1024 * 1024;
    private static final int DOWNLOAD_CAP_LOW = 2 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Negative cache (v1.150): cacheKey -> unrequestable-until ms.
     *  404/400 learn for 7 days, 429 pauses the whole host 1 hour. */
    private static final Map<String, Long> FAILED = Collections.synchronizedMap(new HashMap<String, Long>());
    private static final Map<String, Long> HOST_FAILED = Collections.synchronizedMap(new HashMap<String, Long>());
    private static final ThreadLocal<Integer> LAST_HTTP = new ThreadLocal<>();
    private static boolean negativeHit(String cacheKey, String url) {
        long now = System.currentTimeMillis();
        Long until = FAILED.get(cacheKey);
        if (until != null && now < until) return true;
        Long hostUntil = HOST_FAILED.get(ResourceGovernor.imageHost(url));
        return hostUntil != null && now < hostUntil;
    }

    private static final LruCache<String, Bitmap> CACHE;
    static {
        // Memory budget (council): low-heap TV gets 8MB ceiling.
        long heap = Runtime.getRuntime().maxMemory();
        int maxBytes = TrustPolicy.imageCacheBytes(heap,
                heap <= 256L * 1024 * 1024);
        CACHE = new LruCache<String, Bitmap>(maxBytes) {
            @Override protected int sizeOf(String key, Bitmap bitmap) {
                return bitmap.getByteCount();
            }
        };
    }

    // Visible artwork first (fast-load): on-screen loads outrank quiet
    // prefetch of upcoming rows; a full queue drops work, never the UI thread.
    private static final class Prioritized implements Runnable, Comparable<Prioritized> {
        final int priority; // lower = sooner
        final long seq;
        final String cacheKey; // null for prefetch/pin/warm
        final Runnable body;
        Prioritized(int priority, long seq, Runnable body) {
            this(priority, seq, null, body);
        }
        Prioritized(int priority, long seq, String cacheKey, Runnable body) {
            this.priority = priority; this.seq = seq;
            this.cacheKey = cacheKey; this.body = body;
        }
        @Override public void run() {
            if (cacheKey != null) {
                synchronized (QUEUED) {
                    if (QUEUED.get(cacheKey) == this) QUEUED.remove(cacheKey);
                }
            }
            body.run();
        }
        @Override public int compareTo(Prioritized o) {
            int d = Integer.compare(priority, o.priority);
            return d != 0 ? d : Long.compare(seq, o.seq);
        }
    }

    private static final java.util.concurrent.atomic.AtomicLong SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    /** Queued (not yet running) task per cacheKey, so a visible load that
     *  coalesces onto a queued prefetch can promote it in the queue. */
    private static final Map<String, Prioritized> QUEUED = new HashMap<>();

    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(
            3, 3, 30, TimeUnit.SECONDS, new PriorityBlockingQueue<Runnable>(),
            new ThreadPoolExecutor.DiscardPolicy());

    /** Hard queue ceiling: the old unbounded queue let a fast scroll
     *  pile up hundreds of poster downloads for rows already gone. */
    private static final int QUEUE_CAP = 96;

    private static void enqueue(int priority, Runnable body) {
        enqueue(priority, null, body);
    }

    /**
     * Enqueue with a hard cap. Order under pressure: (1) drop queued
     * tasks whose every waiter target was recycled (tag moved on);
     * (2) quiet prefetch is droppable; (3) a visible/Hero load evicts
     * the lowest-priority queued task. An evicted/dropped load always
     * resolves its IN_FLIGHT waiters (onError) — never the v1.47
     * silent drop that left a waiter registered forever.
     * @return false when this task itself was dropped (waiters failed)
     */
    private static boolean enqueue(int priority, String cacheKey, Runnable body) {
        java.util.concurrent.BlockingQueue<Runnable> q = POOL.getQueue();
        if (q.size() >= QUEUE_CAP) dropStaleQueued(q);
        if (q.size() >= QUEUE_CAP) {
            if (priority >= 10) { // prefetch: droppable, waiters resolve
                failWaiters(cacheKey);
                return false;
            }
            Prioritized victim = null;
            for (Runnable r : q) {
                if (r instanceof Prioritized) {
                    Prioritized p = (Prioritized) r;
                    if (p.priority > priority && (victim == null
                            || p.priority > victim.priority
                            || (p.priority == victim.priority
                                && p.seq < victim.seq)))
                        victim = p;
                }
            }
            if (victim == null || !q.remove(victim)) {
                failWaiters(cacheKey); // honest failure, retryable
                return false;
            }
            synchronized (QUEUED) {
                if (QUEUED.get(victim.cacheKey) == victim)
                    QUEUED.remove(victim.cacheKey);
            }
            failWaiters(victim.cacheKey);
            Guard.count("img.queue_evict");
        }
        Prioritized task = new Prioritized(priority, SEQ.incrementAndGet(),
                cacheKey, body);
        if (cacheKey != null) synchronized (QUEUED) { QUEUED.put(cacheKey, task); }
        POOL.execute(task);
        return true;
    }

    /** Promote a queued task (prefetch a visible load just coalesced onto)
     *  to the load's priority: remove + reinsert, queue size unchanged.
     *  No-op when already running or already at a better priority. */
    private static void promote(String cacheKey, int priority) {
        Prioritized queued;
        synchronized (QUEUED) { queued = QUEUED.get(cacheKey); }
        if (queued == null || queued.priority <= priority) return;
        if (!POOL.getQueue().remove(queued)) return; // already running
        Prioritized promoted = new Prioritized(priority, queued.seq,
                cacheKey, queued.body);
        synchronized (QUEUED) { QUEUED.put(cacheKey, promoted); }
        POOL.execute(promoted);
        Guard.count("img.promote");
    }

    /** Remove queued loads nobody is waiting for any more (recycled
     *  targets): their waiters resolve silently, no download runs. */
    private static void dropStaleQueued(
            java.util.concurrent.BlockingQueue<Runnable> q) {
        for (Runnable r : q) {
            if (r instanceof Prioritized) {
                Prioritized p = (Prioritized) r;
                if (p.cacheKey != null && !hasLiveWaiter(p.cacheKey)
                        && q.remove(p)) {
                    synchronized (IN_FLIGHT) { IN_FLIGHT.remove(p.cacheKey); }
                    synchronized (QUEUED) {
                        if (QUEUED.get(p.cacheKey) == p) QUEUED.remove(p.cacheKey);
                    }
                    Guard.count("img.stale_drop");
                }
            }
        }
    }

    /** True while some waiter target still wants this cacheKey. */
    private static boolean hasLiveWaiter(String cacheKey) {
        List<Waiter> waiters;
        synchronized (IN_FLIGHT) { waiters = IN_FLIGHT.get(cacheKey); }
        if (waiters == null) return false;
        synchronized (waiters) {
            for (Waiter w : waiters) {
                ImageView iv = w.image.get();
                if (iv != null && cacheKey.equals(iv.getTag())) return true;
            }
        }
        return false;
    }

    /** Resolve a dropped load's waiters with onError (tag-checked). */
    private static void failWaiters(final String cacheKey) {
        if (cacheKey == null) return;
        final List<Waiter> waiters;
        synchronized (IN_FLIGHT) { waiters = IN_FLIGHT.remove(cacheKey); }
        if (waiters == null) return;
        MAIN.post(() -> {
            synchronized (waiters) {
                for (Waiter w : waiters) {
                    ImageView iv = w.image.get();
                    if (iv != null && cacheKey.equals(iv.getTag())
                            && w.onError != null) w.onError.run();
                }
            }
        });
    }

    /** Quiet low-priority disk warm for upcoming rows; visible loads jump ahead. */
    public static void prefetch(final Context ctx, final String url,
                                final int requestedWidth, final int requestedHeight) {
        prefetchInternal(ctx, url, requestedWidth, requestedHeight, false);
    }

    /** Preload ONLY the next Hero backdrop (low-memory rule). */
    public static void prefetchBackdrop(final Context ctx, final String url,
                                        final int requestedWidth, final int requestedHeight) {
        prefetchInternal(ctx, url, requestedWidth, requestedHeight, true);
    }

    private static void prefetchInternal(final Context ctx, final String url,
                                final int requestedWidth, final int requestedHeight,
                                final boolean backdrop) {
        if (ctx == null || url == null || url.trim().isEmpty()) return;
        final String cleanUrl = url.trim();
        String lower = cleanUrl.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")
                && !lower.startsWith("file://")) return;
        final boolean lowEnd = UiAdaptive.isLowEnd(ctx);
        final int[] cap = ImageCachePolicy.decodeCap(lowEnd, backdrop);
        final int reqW = Math.min(Math.max(96, requestedWidth), cap[0]);
        final int reqH = Math.min(Math.max(96, requestedHeight), cap[1]);
        final String cacheKey = cleanUrl + "#" + bucket(reqW) + "x" + bucket(reqH)
                + (lowEnd ? "#low" : "");
        if (CACHE.get(cacheKey) != null) return;
        if (negativeHit(cacheKey, cleanUrl)) return;
        // Register BEFORE enqueue: duplicate prefetches coalesce, and a
        // visible load for the same key joins this download (promoting it)
        // instead of starting a second one. Empty waiter list = pure
        // prefetch: disk warm only, failure never stamps FAILED.
        synchronized (IN_FLIGHT) {
            if (IN_FLIGHT.containsKey(cacheKey)) return;
            IN_FLIGHT.put(cacheKey, new ArrayList<Waiter>());
        }
        final Context app = ctx.getApplicationContext();
        final int downloadCap = lowEnd ? DOWNLOAD_CAP_LOW : DOWNLOAD_CAP_HIGH;
        final Bitmap.Config config = lowEnd ? Bitmap.Config.RGB_565
                : Bitmap.Config.ARGB_8888;
        enqueue(10, cacheKey, new Runnable() {
            @Override public void run() {
                if (cleanUrl.startsWith("file://")) {
                    Bitmap bmp = decodeFile(localFile(cleanUrl),
                            reqW, reqH, config);
                    if (bmp != null) CACHE.put(cacheKey, bmp);
                    finishPrefetch(cacheKey, bmp != null, () -> bmp);
                    return;
                }
                File diskFile = diskFile(app, cacheKey);
                if (diskFile != null && diskFile.isFile() && diskFile.length() > 0) {
                    if (validImageBounds(diskFile)) {
                        finishPrefetch(cacheKey, true,
                                () -> decodeFile(diskFile, reqW, reqH, config));
                        return;
                    }
                    try { diskFile.delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
                }
                byte[] bytes = download(cleanUrl, downloadCap);
                // Bounds-validate BEFORE writeDisk: an HTML error page or
                // truncated body must never become the cached artwork.
                if (bytes == null || !validImageBounds(bytes)) {
                    finishPrefetch(cacheKey, false, () -> null);
                    return;
                }
                if (diskFile != null) {
                    writeDisk(diskFile, bytes);
                    evictDisk(diskFile.getParentFile(), diskFile.getName());
                }
                Guard.count("img.prefetch");
                finishPrefetch(cacheKey, true,
                        () -> decodeBytes(bytes, reqW, reqH, config));
            }
        });
    }

    /** Resolve a finished prefetch. No waiters: unregister quietly (no
     *  memory put for http, no FAILED stamp). Coalesced waiters: decode
     *  and deliver exactly like a load. The empty-check + unregister are
     *  atomic under IN_FLIGHT, so no waiter can join a finished prefetch. */
    private static void finishPrefetch(String cacheKey, boolean ok,
            java.util.function.Supplier<Bitmap> decode) {
        synchronized (IN_FLIGHT) {
            List<Waiter> waiters = IN_FLIGHT.get(cacheKey);
            if (waiters == null || waiters.isEmpty()) {
                IN_FLIGHT.remove(cacheKey);
                return;
            }
        }
        deliver(cacheKey, ok ? decode.get() : null);
    }

    /** Decode-bounds only: true when the bytes start a real image. */
    private static boolean validImageBounds(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            return bounds.outWidth > 0 && bounds.outHeight > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean validImageBounds(File file) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = new FileInputStream(file)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            return bounds.outWidth > 0 && bounds.outHeight > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final Map<String, List<Waiter>> IN_FLIGHT =
            Collections.synchronizedMap(new HashMap<String, List<Waiter>>());

    private static final class Waiter {
        // Weak: a queued load must never retain a recycled view (and
        // through it a dead Activity) while it waits its turn.
        final java.lang.ref.WeakReference<ImageView> image;
        final Runnable onLoaded;
        final Runnable onError;
        Waiter(ImageView image, Runnable onLoaded, Runnable onError) {
            this.image = new java.lang.ref.WeakReference<>(image);
            this.onLoaded = onLoaded; this.onError = onError;
        }
    }

    static Context appCtxHolder;
    private ImageLoader() {}

    public static void load(final ImageView image, final String url, final int requestedWidth,
                            final int requestedHeight) {
        load(image, url, requestedWidth, requestedHeight, null);
    }

    public static void load(final ImageView image, final String url, final int requestedWidth,
                            final int requestedHeight, final Runnable onLoaded) {
        loadInternal(image, url, requestedWidth, requestedHeight, onLoaded, null, false, 0);
    }

    /** Load reporting failure too (crest fallback: drawn shield). */
    public static void load(final ImageView image, final String url,
                            final int requestedWidth, final int requestedHeight,
                            final Runnable onLoaded, final Runnable onError) {
        loadInternal(image, url, requestedWidth, requestedHeight,
                onLoaded, onError, false, 0);
    }

    /** Crest priority: jumps every queue (match Hero artwork). */
    public static void loadPriority(final ImageView image, final String url,
            final int w, final int h, final Runnable ok, final Runnable err) {
        loadInternal(image, url, w, h, ok, err, false, -2);
    }

    /** Hero backdrop: the one large layer, decoded at drawn size (<=1280x720). */
    public static void loadBackdrop(final ImageView image, final String url,
                                    final int requestedWidth, final int requestedHeight,
                                    final Runnable onLoaded) {
        loadInternal(image, url, requestedWidth, requestedHeight, onLoaded, null, true, -1);
    }

    /** Backdrop load that reports failure so the Hero can retry instead
     *  of sitting on purple with the failed URL marked as shown. */
    public static void loadBackdrop(final ImageView image, final String url,
                                    final int requestedWidth, final int requestedHeight,
                                    final Runnable onLoaded, final Runnable onError) {
        loadInternal(image, url, requestedWidth, requestedHeight, onLoaded, onError, true, -1);
    }

    private static void loadInternal(final ImageView image, final String url,
                            final int requestedWidth, final int requestedHeight,
                            final Runnable onLoaded, final Runnable onError,
                            final boolean backdrop, final int priority) {
        if (image == null) return;
        if (url == null || url.trim().isEmpty()) {
            image.setTag(null);
            image.setImageDrawable(null);
            if (onError != null) onError.run();
            return;
        }
        final boolean lowEnd = UiAdaptive.isLowEnd(image.getContext());
        final String cleanUrl = url.trim();
        String lower = cleanUrl.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")
                && !lower.startsWith("file://")) {
            image.setTag(null);
            image.setImageDrawable(null);
            if (onError != null) onError.run();
            return;
        }
        final int[] cap = ImageCachePolicy.decodeCap(lowEnd, backdrop);
        final int reqW = Math.min(Math.max(96, requestedWidth), cap[0]);
        final int reqH = Math.min(Math.max(96, requestedHeight), cap[1]);
        // Backdrops get a larger cap: a w1280 TMDB scene can exceed the
        // 2MB low-end poster cap, which made every retry fail and left
        // the Hero purple (v1.48 proof gate, Bab Al-Hara).
        final int downloadCap = backdrop ? 4 * 1024 * 1024
                : lowEnd ? DOWNLOAD_CAP_LOW : DOWNLOAD_CAP_HIGH;
        final Bitmap.Config config = lowEnd ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        final String cacheKey = cleanUrl + "#" + bucket(reqW) + "x" + bucket(reqH)
                + (lowEnd ? "#low" : "");
        image.setTag(cacheKey);

        Bitmap cached = CACHE.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            image.clearColorFilter();
            image.setImageBitmap(cached);
            if (onLoaded != null) onLoaded.run();
            return;
        }
        image.setImageDrawable(null);
        image.setColorFilter(DesignTokens.COLOR_33FFFFFF);
        // Backoff covers crests too (priority < 0): a dead crest URL was
        // re-downloaded on every Hero bind. Backdrop stays exempt so the
        // Hero can retry its scene; crest onError draws the shield.
        if (!backdrop && negativeHit(cacheKey, cleanUrl)) {
            if (onError != null) onError.run();
            return;
        }

        synchronized (IN_FLIGHT) {
            List<Waiter> waiters = IN_FLIGHT.get(cacheKey);
            if (waiters != null) {
                synchronized (waiters) {
                    waiters.add(new Waiter(image, onLoaded, onError));
                }
                // Coalesced onto a queued prefetch/load: raise it to this
                // load's priority so visible artwork never waits behind
                // quiet prefetch work.
                promote(cacheKey, priority);
                return;
            }
            waiters = new ArrayList<>();
            waiters.add(new Waiter(image, onLoaded, onError));
            IN_FLIGHT.put(cacheKey, waiters);
        }

        final Context app = image.getContext().getApplicationContext();
        appCtxHolder = app;
        enqueue(priority, cacheKey, new Runnable() {
            @Override public void run() {
                // Every target recycled while queued: drop the stale
                // task instead of downloading artwork nobody shows.
                if (!hasLiveWaiter(cacheKey)) {
                    synchronized (IN_FLIGHT) { IN_FLIGHT.remove(cacheKey); }
                    Guard.count("img.stale_drop");
                    return;
                }
                Bitmap bitmap = null;
                if (lower.startsWith("file://")) {
                    // Local file (pinned Hero backdrop): decode the
                    // file directly. The old path fell into download()
                    // whose HttpURLConnection cast always failed, so
                    // file:// loads never drew.
                    bitmap = decodeFile(localFile(cleanUrl), reqW, reqH, config);
                    deliver(cacheKey, bitmap);
                    return;
                }
                File diskFile = diskFile(app, cacheKey);
                if (diskFile != null && diskFile.isFile() && diskFile.length() > 0) {
                    bitmap = decodeFile(diskFile, reqW, reqH, config);
                    if (bitmap != null) {
                        try { diskFile.setLastModified(System.currentTimeMillis()); }
                        catch (Throwable ignored) { Guard.ignored("image", ignored); }
                        Guard.count("img.disk_hit");
                    } else {
                        try { diskFile.delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
                    }
                }
                if (bitmap == null) {
                    byte[] bytes = download(cleanUrl, downloadCap);
                    if (bytes == null && backdrop && cleanUrl.contains("/w1280/")) {
                        // Smaller TMDB size beats no scene at all.
                        bytes = download(cleanUrl.replace("/w1280/", "/w780/"),
                                downloadCap);
                        if (bytes == null)
                            bytes = download(cleanUrl.replace("/w1280/", "/w500/"),
                                    downloadCap);
                    }
                    if (bytes != null) {
                        bitmap = decodeBytes(bytes, reqW, reqH, config);
                        if (bitmap == null)
                        DiagLog.log(appCtxHolder, "decode failed bytes="
                                + bytes.length);
                    if (bitmap != null && diskFile != null) {
                            writeDisk(diskFile, bytes);
                            evictDisk(diskFile.getParentFile(), diskFile.getName());
                        }
                    }
                }
                deliver(cacheKey, bitmap);
            }
        });
    }

    /** Deliver a finished load (or failure) to its live waiters. */
    private static void deliver(final String cacheKey, Bitmap bitmap) {
        List<Waiter> waiters;
        synchronized (IN_FLIGHT) { waiters = IN_FLIGHT.remove(cacheKey); }
        if (bitmap == null) {
            if (FAILED.size() > 2048) FAILED.clear(); // bounded failure map
            Integer code = LAST_HTTP.get();
            int http = code == null ? 0 : code;
            long until = System.currentTimeMillis()
                    + ResourceGovernor.imageNegativeTtlMs(http);
            FAILED.put(cacheKey, until);
            if (ResourceGovernor.imageHostWide(http)) {
                String urlPart = cacheKey;
                int hash = urlPart.lastIndexOf('#');
                if (hash > 0) urlPart = urlPart.substring(0, hash);
                HOST_FAILED.put(ResourceGovernor.imageHost(urlPart), until);
            }
            Guard.count("img.fail");
            final List<Waiter> failed = waiters;
            MAIN.post(() -> {
                if (failed == null) return;
                synchronized (failed) {
                    for (Waiter w : failed) {
                        ImageView iv = w.image.get();
                        if (iv != null && cacheKey.equals(iv.getTag())
                                && w.onError != null) w.onError.run();
                    }
                }
            });
            return;
        }
        FAILED.remove(cacheKey);
        CACHE.put(cacheKey, bitmap);
        final Bitmap result = bitmap;
        final List<Waiter> deliverTo = waiters;
        MAIN.post(() -> {
            if (deliverTo == null) return;
            synchronized (deliverTo) {
                for (Waiter w : deliverTo) {
                    ImageView iv = w.image.get();
                    if (iv != null && cacheKey.equals(iv.getTag())
                            && !result.isRecycled()) {
                        iv.clearColorFilter();
                        iv.setImageBitmap(result);
                        if (w.onLoaded != null) w.onLoaded.run();
                    }
                }
            }
        });
    }

    /** file:// URL -> local File (percent-decoded path). */
    private static File localFile(String fileUrl) {
        try {
            return new File(new java.net.URI(fileUrl).getPath());
        } catch (Exception e) {
            return new File(fileUrl.substring("file://".length()));
        }
    }

    private static String backdropCacheKey(Context ctx, String url, int w, int h) {
        boolean lowEnd = UiAdaptive.isLowEnd(ctx);
        int[] cap = ImageCachePolicy.decodeCap(lowEnd, true);
        int reqW = Math.min(Math.max(96, w), cap[0]);
        int reqH = Math.min(Math.max(96, h), cap[1]);
        return url.trim() + "#" + bucket(reqW) + "x" + bucket(reqH)
                + (lowEnd ? "#low" : "");
    }

    /**
     * Pin a backdrop's bytes to a caller-owned file outside the
     * evictable artwork cache (Hero instant reopen). Copies from the
     * disk cache when present, else downloads once. Async, quiet.
     */
    public static void pinBackdrop(final Context ctx, final String url,
                                   final File dest) {
        if (ctx == null || url == null || url.trim().isEmpty() || dest == null) return;
        final Context app = ctx.getApplicationContext();
        final String cleanUrl = url.trim();
        enqueue(5, new Runnable() {
            @Override public void run() {
                try {
                    File parent = dest.getParentFile();
                    if (parent != null && !parent.isDirectory()) parent.mkdirs();
                    byte[] bytes = null;
                    File cached = diskFile(app,
                            backdropCacheKey(app, cleanUrl, 1280, 720));
                    if (cached != null && cached.isFile() && cached.length() > 0) {
                        byte[] fromCache = IoUtil.readAll(cached);
                        // Corrupt cached bytes must not pin a broken Hero:
                        // bounds-validate, else fall through to download.
                        if (validImageBounds(fromCache)) bytes = fromCache;
                    }
                    String[] urls = cleanUrl.contains("/w1280/")
                            ? new String[]{cleanUrl,
                                    cleanUrl.replace("/w1280/", "/w780/"),
                                    cleanUrl.replace("/w1280/", "/w500/")}
                            : new String[]{cleanUrl};
                    for (String u : urls) {
                        if (bytes != null) break;
                        byte[] got = download(u, 4 * 1024 * 1024);
                        if (got != null && validImageBounds(got)) bytes = got;
                    }
                    if (bytes == null || bytes.length == 0) return;
                    File tmp = uniqueTmp(parent, dest.getName());
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(bytes);
                    }
                    if (!renameOver(tmp, dest)) {
                        try { tmp.delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
                    }
                } catch (Throwable ignored) { Guard.ignored("image", ignored); }
            }
        });
    }

    /**
     * Splash warm: decode the pinned backdrop into the memory cache
     * under BOTH its file key and its http key, so the Home Hero's
     * first bind (http URL or file path) is a memory hit, 0 delay.
     */
    public static void warmPinnedBackdrop(final Context ctx, final File pinned,
                                          final String httpUrl,
                                          final int w, final int h) {
        if (ctx == null || pinned == null) return;
        final Context app = ctx.getApplicationContext();
        enqueue(-2, new Runnable() {
            @Override public void run() {
                boolean lowEnd = UiAdaptive.isLowEnd(app);
                int[] cap = ImageCachePolicy.decodeCap(lowEnd, true);
                int reqW = Math.min(Math.max(96, w), cap[0]);
                int reqH = Math.min(Math.max(96, h), cap[1]);
                Bitmap bmp = decodeFile(pinned, reqW, reqH,
                        lowEnd ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888);
                if (bmp == null) return;
                CACHE.put(backdropCacheKey(app, "file://" + pinned.getAbsolutePath(), w, h), bmp);
                if (httpUrl != null && !httpUrl.trim().isEmpty())
                    CACHE.put(backdropCacheKey(app, httpUrl, w, h), bmp);
                Guard.count("img.hero_warm");
            }
        });
    }

    /** Memory pressure: drop artwork memory cache, keep disk. */
    public static void trimMemory() {
        CACHE.evictAll();
        FAILED.clear();
        Guard.count("app.trimMemory");
    }

    public static int cacheBytes() { return CACHE.size(); }
    public static int cacheMaxBytes() { return CACHE.maxSize(); }

    /** Clear memory + disk artwork cache; returns deleted file count. */
    public static int clearCache(Context ctx) {
        CACHE.evictAll();
        FAILED.clear();
        int n = 0;
        try {
            File dir = new File(ctx.getApplicationContext().getCacheDir(), "artwork");
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) if (f.isFile() && f.delete()) n++;
        } catch (Throwable ignored) { Guard.ignored("image", ignored); }
        return n;
    }

    private static File diskFile(Context app, String cacheKey) {
        try {
            File dir = new File(app.getCacheDir(), "artwork");
            if (!dir.isDirectory()) dir.mkdirs();
            return new File(dir, ImageCachePolicy.fileNameFor(cacheKey));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Unique tmp name: parallel writes/pins never share (and clobber)
     *  one fixed ".tmp" file. */
    private static File uniqueTmp(File dir, String baseName) {
        return new File(dir, baseName + ".tmp" + SEQ.incrementAndGet()
                + "-" + System.nanoTime());
    }

    /** Rename tmp over dest (atomic where the FS allows); delete-then-
     *  rename only as fallback for filesystems refusing rename-over. */
    private static boolean renameOver(File tmp, File dest) {
        if (tmp.renameTo(dest)) return true;
        if (dest.exists() && !dest.delete()) return false;
        return tmp.renameTo(dest);
    }

    /** Tmp files being written right now; the once-per-process sweep
     *  deletes every other stale ".tmp*" in the artwork dir. */
    private static final java.util.Set<String> ACTIVE_TMP =
            Collections.synchronizedSet(new java.util.HashSet<String>());
    private static final java.util.concurrent.atomic.AtomicBoolean TMP_SWEPT =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicLong LAST_EVICT_MS =
            new java.util.concurrent.atomic.AtomicLong();

    private static void writeDisk(File file, byte[] bytes) {
        File tmp = uniqueTmp(file.getParentFile(), file.getName());
        ACTIVE_TMP.add(tmp.getAbsolutePath());
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            } catch (Throwable ignored) {
                try { tmp.delete(); } catch (Throwable ignored2) { Guard.ignored("image", ignored2); }
                return;
            }
            if (!renameOver(tmp, file)) {
                try { tmp.delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
            }
        } finally {
            ACTIVE_TMP.remove(tmp.getAbsolutePath());
        }
    }

    private static void evictDisk(File dir, String keepName) {
        if (dir == null) return;
        // One directory scan serves both jobs, throttled: stale-tmp sweep
        // once per process, eviction scan at most once a minute (the old
        // code re-listed + re-planned after EVERY artwork write).
        long now = System.currentTimeMillis();
        long last = LAST_EVICT_MS.get();
        if (TMP_SWEPT.get() && now - last < 60_000L) return;
        if (!LAST_EVICT_MS.compareAndSet(last, now)) return;
        boolean sweep = TMP_SWEPT.compareAndSet(false, true);
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            ArrayList<ImageCachePolicy.Entry> entries = new ArrayList<>();
            for (File f : files) {
                if (!f.isFile()) continue;
                if (f.getName().endsWith(".img")) {
                    entries.add(new ImageCachePolicy.Entry(
                            f.getName(), f.length(), f.lastModified()));
                } else if (sweep && f.getName().contains(".tmp")
                        && !ACTIVE_TMP.contains(f.getAbsolutePath())) {
                    try { f.delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
                }
            }
            List<String> plan = ImageCachePolicy.evictionPlan(entries,
                    ImageCachePolicy.DISK_CAP_BYTES,
                    ImageCachePolicy.DISK_TARGET_BYTES, keepName);
            for (String name : plan) {
                try { new File(dir, name).delete(); } catch (Throwable ignored) { Guard.ignored("image", ignored); }
            }
            if (!plan.isEmpty()) Guard.count("img.disk_evict");
        } catch (Throwable ignored) { Guard.ignored("image", ignored); }
    }

    private static Bitmap decodeFile(File file, int reqW, int reqH, Bitmap.Config config) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = new FileInputStream(file)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = ImageCachePolicy.boundedSampleSize(
                    bounds.outWidth, bounds.outHeight, reqW, reqH);
            options.inPreferredConfig = config;
            options.inDither = true;
            try (InputStream in = new FileInputStream(file)) {
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap decodeBytes(byte[] bytes, int reqW, int reqH, Bitmap.Config config) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = ImageCachePolicy.boundedSampleSize(
                    bounds.outWidth, bounds.outHeight, reqW, reqH);
            options.inPreferredConfig = config;
            options.inDither = true;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] download(String url, int maxBytes) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(6500);
            connection.setReadTimeout(9000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(true);
            connection.setRequestProperty("User-Agent", "LayaliTV/1.1 (Android)");
            connection.setRequestProperty("Accept", "image/webp,image/png,image/jpeg,image/*,*/*;q=0.8");
            int status = connection.getResponseCode();
            LAST_HTTP.set(status);
            if (status < 200 || status >= 300) {
                DiagLog.log(appCtxHolder, "host=" + new URL(url).getHost()
                        + " status=" + status);
                return null;
            }
            int length = connection.getContentLength();
            if (length > maxBytes) {
                DiagLog.log(appCtxHolder, "host=" + new URL(url).getHost()
                        + " tooBig=" + length + " cap=" + maxBytes);
                return null;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream(length > 0 ? length : 16 * 1024);
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) return null;
                    output.write(buffer, 0, read);
                }
            }
            return output.toByteArray();
        } catch (Throwable t) {
            if (t instanceof java.net.UnknownHostException) LAST_HTTP.set(-2);
            DiagLog.log(appCtxHolder, "download failed: "
                    + t.getClass().getSimpleName());
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static int bucket(int value) {
        int[] buckets = {128, 192, 256, 384, 512, 768, 1024, 1280, 1600, 1920};
        for (int b : buckets) if (value <= b) return b;
        return 1920;
    }
}
