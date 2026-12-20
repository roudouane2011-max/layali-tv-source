package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Pure-Java policy for the persistent artwork cache and TV focus geometry.
 * No Android types here so every rule is fixture-tested on the JVM.
 */
public final class ImageCachePolicy {
    /** Disk cap for channel logos / posters. Survives app restart. */
    public static final long DISK_CAP_BYTES = 64L * 1024 * 1024;
    /** Evict down to this share of the cap so eviction is not run per image. */
    public static final long DISK_TARGET_BYTES = DISK_CAP_BYTES * 9 / 10;

    private ImageCachePolicy() {}

    /** Stable file name for a cache key (URL + size bucket). Never contains the URL. */
    public static String fileNameFor(String cacheKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(cacheKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2 + 4);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
            return sb.append(".img").toString();
        } catch (Exception e) {
            // SHA-256 is guaranteed on Android/JVM; fall back to a stable hash.
            return Integer.toHexString(cacheKey.hashCode()) + ".img";
        }
    }

    /** Power-of-two downsample so decoded size stays >= requested but never full-size. */
    public static int sampleSize(int srcW, int srcH, int reqW, int reqH) {
        if (srcW <= 0 || srcH <= 0 || reqW <= 0 || reqH <= 0) return 1;
        int sample = 1;
        while (srcW / (sample * 2) >= reqW && srcH / (sample * 2) >= reqH) sample *= 2;
        return sample;
    }

    /**
     * Bounded decode (v1.47): sampleSize alone could still decode a
     * 4000x3000 provider poster at 2000x1500 for a 1280x720 backdrop
     * (~6MB RGB_565, ~12MB ARGB) on a 1.6GB TV. The decoded pixel count
     * is additionally capped at 1.8x the requested area, so one main
     * backdrop plus at most two transition layers stay bounded.
     */
    public static int boundedSampleSize(int srcW, int srcH, int reqW, int reqH) {
        int sample = sampleSize(srcW, srcH, reqW, reqH);
        if (srcW <= 0 || srcH <= 0 || reqW <= 0 || reqH <= 0) return sample;
        long capPx = (long) (reqW * (long) reqH * 1.8d);
        while ((long) (srcW / sample) * (srcH / sample) > capPx) sample *= 2;
        return sample;
    }

    /** Decoded byte estimate for a sampled bitmap (2 = RGB_565, 4 = ARGB). */
    public static long decodedBytes(int srcW, int srcH, int sample, int bytesPerPx) {
        if (srcW <= 0 || srcH <= 0 || sample <= 0) return 0;
        return (long) (srcW / sample) * (srcH / sample) * bytesPerPx;
    }

    /**
     * Requested decode size caps. Posters/logos stay small on low-end
     * TVs; a Hero backdrop is the ONE large layer and may decode at its
     * drawn size (max 1280x720) even on low-end hardware.
     * @return {width, height} caps
     */
    public static int[] decodeCap(boolean lowEnd, boolean backdrop) {
        if (backdrop) return new int[]{1280, 720};
        return lowEnd ? new int[]{512, 512} : new int[]{1280, 1280};
    }

    /** One cache entry for eviction planning. */
    public static final class Entry {
        public final String name;
        public final long bytes;
        public final long lastUsedMs;
        public Entry(String name, long bytes, long lastUsedMs) {
            this.name = name; this.bytes = bytes; this.lastUsedMs = lastUsedMs;
        }
    }

    /**
     * Names to delete (oldest-used first) so total size drops to the target.
     * Empty when already under the cap. The just-written entry is never evicted
     * by the caller passing it as {@code keepName}.
     */
    public static List<String> evictionPlan(List<Entry> entries, long capBytes,
                                            long targetBytes, String keepName) {
        long total = 0;
        for (Entry e : entries) total += Math.max(0, e.bytes);
        if (total <= capBytes) return Collections.emptyList();
        ArrayList<Entry> sorted = new ArrayList<>(entries);
        Collections.sort(sorted, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                return Long.compare(a.lastUsedMs, b.lastUsedMs);
            }
        });
        ArrayList<String> out = new ArrayList<>();
        for (Entry e : sorted) {
            if (total <= targetBytes) break;
            if (e.name.equals(keepName)) continue;
            out.add(e.name);
            total -= Math.max(0, e.bytes);
        }
        return out;
    }

    /**
     * Vertical overflow (px) of a focus-scaled card above its layout top.
     * A scroll container must reserve at least this much top padding, and must
     * clip children to its own bounds, so a focused poster can never draw
     * over the header/bar above the container.
     */
    public static int focusOverflowPx(int cardHeightPx, float focusScale) {
        if (cardHeightPx <= 0 || focusScale <= 1f) return 0;
        return (int) Math.ceil(cardHeightPx * (focusScale - 1f) / 2f);
    }

    /** True when reserved headroom absorbs the focus overflow inside the container. */
    public static boolean headroomCovers(int headroomPx, int cardHeightPx, float focusScale) {
        return headroomPx >= focusOverflowPx(cardHeightPx, focusScale);
    }
}
