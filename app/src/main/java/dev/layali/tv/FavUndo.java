package dev.layali.tv;

/**
 * One pending favourites-removal undo (point 3): remembers the removed
 * channel key and its list position so undo restores it in place.
 * Pure Java; the UI bar lives in FavUndoBar.
 */
public final class FavUndo {
    public static final long WINDOW_MS = 6_000L;

    public final String key;
    public final int index;
    public final long atMs;

    public FavUndo(String key, int index, long atMs) {
        this.key = key == null ? "" : key;
        this.index = index;
        this.atMs = atMs;
    }

    public boolean alive(long nowMs) {
        return !key.isEmpty() && nowMs - atMs < WINDOW_MS;
    }

    /** Position to focus/scroll to after restore, clamped to the list. */
    public int restoreIndex(int listSize) {
        if (listSize <= 0) return -1;
        return Math.max(0, Math.min(index, listSize - 1));
    }
}
