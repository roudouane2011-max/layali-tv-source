package dev.layali.tv;

import java.io.IOException;
import java.util.List;

/** Gate stub: the real engine lives in the direct source set
 *  (libtorrent native); the pure-Java harness only type-checks
 *  StremioClient against this signature. */
public final class TorrentEngine {
    private TorrentEngine() {}

    public static boolean available() { return false; }

    public static String resolve(String infoHash, int fileIdx,
            List<String> trackers) throws Exception {
        throw new IOException("torrent-only");
    }
}
