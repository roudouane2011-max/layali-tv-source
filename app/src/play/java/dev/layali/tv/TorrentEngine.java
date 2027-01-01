package dev.layali.tv;

import android.content.Context;

import java.io.IOException;
import java.util.List;

/**
 * Play flavour stub (owner decision 2027-01-01): torrent exists in the
 * direct version only. Play ships no torrent code and no native
 * library; an infoHash-only addon stream fails honestly as
 * "torrent-only", exactly as before.
 */
public final class TorrentEngine {
    private TorrentEngine() {}

    public static void init(Context ctx) {}

    public static boolean available() { return false; }

    public static String resolve(String infoHash, int fileIdx,
            List<String> trackers) throws Exception {
        throw new IOException("torrent-only");
    }
}
