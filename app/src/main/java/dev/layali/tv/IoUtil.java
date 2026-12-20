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

    /** Overwrite a file (parents created on demand). */
    public static void writeAll(File f, byte[] data) throws IOException {
        if (f == null) throw new IOException("no file");
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data == null ? new byte[0] : data);
            out.flush();
        }
    }

    /** Overwrite a file with UTF-8 text. */
    public static void writeString(File f, String text) throws IOException {
        writeAll(f, (text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }
}
