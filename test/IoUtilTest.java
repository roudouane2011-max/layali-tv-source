package dev.layali.tv;

import java.io.File;
import java.io.IOException;

/**
 * IoUtil: the java.io-only file layer that replaced java.nio.file.Files
 * (API 26, minSdk is 24). These helpers now carry the TMDB cache, the
 * free-radio load, the pinned Hero backdrop and the snapshot codec, so a
 * silent behaviour change here breaks cold starts.
 *
 * Uses a temp directory under the build output; no Android APIs.
 */
public final class IoUtilTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"),
                "layali-ioutil-" + System.nanoTime());
        ok(dir.mkdirs(), "temp dir created");

        // ---- text round trip, UTF-8 (Arabic survives)
        File t = new File(dir, "note.txt");
        IoUtil.writeString(t, "ليالي TV\nسطر ثانٍ");
        eq(IoUtil.readString(t), "ليالي TV\nسطر ثانٍ", "utf8 round trip");
        eq(t.length() > 0, true, "file has bytes");

        // ---- overwrite truncates (no leftover tail from a longer value)
        IoUtil.writeString(t, "short");
        eq(IoUtil.readString(t), "short", "overwrite truncates");

        // ---- binary bytes round trip
        byte[] data = new byte[]{0, 1, 2, (byte) 0xFF, 127, -128};
        File b = new File(dir, "blob.bin");
        IoUtil.writeAll(b, data);
        byte[] back = IoUtil.readAll(b);
        eq(back.length, data.length, "bytes length");
        boolean same = true;
        for (int i = 0; i < data.length; i++) if (data[i] != back[i]) same = false;
        ok(same, "bytes identical");

        // ---- empty writes
        IoUtil.writeString(new File(dir, "empty.txt"), "");
        eq(IoUtil.readString(new File(dir, "empty.txt")), "", "empty string");
        IoUtil.writeAll(new File(dir, "null.bin"), null);
        eq(IoUtil.readAll(new File(dir, "null.bin")).length, 0, "null bytes -> empty");

        // ---- parents created on demand (the cache path is nested)
        File nested = new File(dir, "a/b/c/hero.jpg");
        IoUtil.writeString(nested, "x");
        ok(nested.isFile(), "parent dirs created");
        eq(IoUtil.readString(nested), "x", "nested file readable");

        // ---- missing / wrong type: IOException, never a silent empty string
        boolean threw = false;
        try {
            IoUtil.readAll(new File(dir, "nope.bin"));
        } catch (IOException e) {
            threw = true;
        }
        ok(threw, "missing file throws");

        threw = false;
        try {
            IoUtil.readString(dir);
        } catch (IOException e) {
            threw = true;
        }
        ok(threw, "directory throws");

        threw = false;
        try {
            IoUtil.readAll(null);
        } catch (IOException e) {
            threw = true;
        }
        ok(threw, "null file throws");

        threw = false;
        try {
            IoUtil.writeAll(null, new byte[0]);
        } catch (IOException e) {
            threw = true;
        }
        ok(threw, "null write target throws");

        // ---- large-ish payload (the 64 KiB buffer boundary must not drop data)
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 5000; i++) big.append("line ").append(i).append('\n');
        File bigF = new File(dir, "big.txt");
        IoUtil.writeString(bigF, big.toString());
        eq(IoUtil.readString(bigF).length(), big.length(), "multi-buffer round trip");
        eq(IoUtil.readString(bigF), big.toString(), "multi-buffer content");

        // ---- atomic write leaves no temp litter behind
        File atomic = new File(dir, "atomic.txt");
        IoUtil.writeString(atomic, "first");
        IoUtil.writeString(atomic, "second");
        eq(IoUtil.readString(atomic), "second", "atomic overwrite visible");
        int litter = 0;
        File[] after = dir.listFiles();
        if (after != null) {
            for (File f : after) if (f.getName().endsWith(".tmp")) litter++;
        }
        eq(litter, 0, "no .tmp files left behind");

        // ---- cleanup
        deleteTree(dir);

        System.out.println("IoUtilTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
