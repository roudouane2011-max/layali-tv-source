package dev.layali.tv;

/**
 * Pure logo/poster fit policy (owner defect 2026-12-15: channel icons too
 * large, part clipped). Logos are NEVER cropped: contain with padding.
 * Only true portrait posters in portrait tiles may crop-fill.
 */
public final class LogoFitPolicy {
    private LogoFitPolicy() {}

    /** True only for a portrait poster (<=3:4) shown in a portrait tile. */
    public static boolean mayCrop(int imgW, int imgH, int tileW, int tileH) {
        if (imgW <= 0 || imgH <= 0 || tileW <= 0 || tileH <= 0) return false;
        float ratio = (float) imgW / (float) imgH;
        return ratio <= 0.75f && tileH > tileW;
    }

    /**
     * Contained size of an image inside a tile with padding on every side.
     * Returns {width, height} guaranteed within the padded tile bounds,
     * aspect preserved.
     */
    public static int[] containedSize(int imgW, int imgH, int tileW, int tileH, int pad) {
        int availW = Math.max(1, tileW - 2 * pad);
        int availH = Math.max(1, tileH - 2 * pad);
        if (imgW <= 0 || imgH <= 0) return new int[]{availW, availH};
        float scale = Math.min((float) availW / imgW, (float) availH / imgH);
        int w = Math.max(1, Math.round(imgW * scale));
        int h = Math.max(1, Math.round(imgH * scale));
        return new int[]{Math.min(w, availW), Math.min(h, availH)};
    }
}
