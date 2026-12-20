package dev.layali.tv;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** File shell over HomeRowsSnapshotCodec (pure encode/decode). */
public final class HomeRowsSnapshot {
    private HomeRowsSnapshot() {}

    private static File file(Context c) {
        return new File(c.getFilesDir(), "home_rows_snapshot.txt");
    }

    public static void save(Context c, List<Channel> movies,
                            List<Channel> series, List<Channel> live) {
        try (FileOutputStream o = new FileOutputStream(file(c))) {
            o.write(HomeRowsSnapshotCodec.encode(movies, series, live)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { /* snapshot is best-effort */ }
    }

    /** v1.99: deleted Home rails must never repaint from old cache. */
    public static void clear(Context c) {
        try { file(c).delete(); } catch (Exception ignored) { }
    }

    public static List<List<Channel>> load(Context c) {
        try {
            File f = file(c);
            if (!f.exists() || f.length() > 256 * 1024)
                return HomeRowsSnapshotCodec.decode("");
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
            }
            return HomeRowsSnapshotCodec.decode(
                    new String(buf, StandardCharsets.UTF_8));
        } catch (Exception e) { return HomeRowsSnapshotCodec.decode(""); }
    }
}
