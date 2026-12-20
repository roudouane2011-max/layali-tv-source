package dev.layali.tv;
import android.content.Context;
import java.io.File;
import java.io.FileWriter;
/** Temporary field diagnostics (host/status only, never URLs/keys). */
public final class DiagLog {
    private DiagLog() {}
    public static synchronized void log(Context c, String msg) {
        try {
            File f = new File(c.getExternalFilesDir(null), "diag.txt");
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(System.currentTimeMillis() + " " + msg + "\n");
            }
        } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
    }
}
