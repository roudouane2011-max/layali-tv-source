package dev.layali.tv;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Small java.io helpers (pure Java, no Android types).
 *
 * Why this exists: minSdk is 24, and {@code java.nio.file.Files} only
 * exists from API 26. Using it directly threw NoClassDefFoundError
 * (an Error, so it escaped every catch(Exception)) on Android 7.x —
 * killing the TMDB cache, the free-radio load and the pinned Hero
 * backdrop on exactly the cheap boxes this app targets. Everything
 * file-shaped now funnels through here, and ApiLevelTest pins the ban.
 */
public final class IoUtil {

    private static final int BUF = 64 * 1024;

    private IoUtil() {}

    /** Whole file as bytes. Caller owns the file lifecycle. */
    public static byte[] readAll(File f) throws IOException {
        if (f == null || !f.isFile()) throw new IOException("not a file");
        try (FileInputStream in = new FileInputStream(f)) {
            long len = f.length();
            ByteArrayOutputStream out =
                    new ByteArrayOutputStream(len > 0 && len < (8L << 20) ? (int) len : BUF);
            byte[] buf = new byte[BUF];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** Whole file as UTF-8 text. */
    public static String readString(File f) throws IOException {
        return new String(readAll(f), StandardCharsets.UTF_8);
    }

    /**
     * Overwrite a file atomically (parents created on demand).
     *
     * Why a temp file: the direct FileOutputStream used to truncate the
     * target first, so a crash, a full disk or a kill during write left a
     * half-written Hero snapshot / TMDB cache behind — and every reader
     * here treats a file that exists as complete. Now the bytes go to a
     * sibling temp file which is renamed over the target (rename is atomic
     * on Android's ext4/f2fs); if the filesystem refuses the rename the
     * old direct-write path is used, so behaviour never gets worse.
     */
    public static void writeAll(File f, byte[] data) throws IOException {
        if (f == null) throw new IOException("no file");
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        byte[] bytes = data == null ? new byte[0] : data;

        File tmp = null;
        if (parent != null && parent.isDirectory()) {
            tmp = new File(parent, f.getName() + "." + System.nanoTime() + ".tmp");
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                    out.flush();
                    out.getFD().sync();
                }
                if (tmp.renameTo(f)) return;
            } catch (IOException e) {
                // fall through to the direct write, but never leave litter
                deleteQuietly(tmp);
            }
            deleteQuietly(tmp);
        }

        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
            out.flush();
        }
    }

    /** Best-effort delete (never throws). */
    private static void deleteQuietly(File f) {
        if (f != null) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Overwrite a file with UTF-8 text. */
    public static void writeString(File f, String text) throws IOException {
        writeAll(f, (text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }
}
