package dev.layali.tv;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Platform-contract gate (pure Java, no Android): pins the rules that a
 * JVM-only test suite cannot otherwise see.
 *
 * 1. NO API-26+ JDK CLASSES. minSdk is 24. {@code java.nio.file.Files}
 *    and {@code java.util.Base64} do not exist on Android 7.x, and the
 *    resulting NoClassDefFoundError is an Error — it escaped every
 *    catch(Exception) and crashed the TMDB cache, the free-radio load
 *    and the pinned Hero backdrop. The JDK-based harness happily
 *    compiles those calls, which is exactly why this scan exists.
 *
 * 2. TEST-LIST INTEGRITY. Every pure class (no android/androidx/
 *    org.json/com.google import) must be compiled by the gate, either
 *    in test/sources.txt or in test/excluded.txt with a reason. A new
 *    pure class can therefore never sit outside the suite unnoticed.
 *
 * 3. ONE VERSION SOURCE. The source manifest must not carry the legacy
 *    package/versionCode/versionName attributes: AGP 8 ignores them and
 *    build-win.sh used to read them, so a bump in build.gradle alone
 *    could ship an APK whose versionCode the updater never saw.
 */
public class ApiLevelTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    /** Tokens built by concatenation so this file never matches itself. */
    private static String[] banned() {
        return new String[]{
                "java.nio." + "file",
                "java.util." + "Base64",
                "java." + "time.",
                "String." + "join(",
                "List." + "of(",
                "Set." + "of(",
                "Map." + "of(",
                ".is" + "Blank()",
                ".st" + "rip()",
                ".rep" + "eat(",
                "Objects.require" + "NonNullElse",
                "java.util." + "HexFormat",
                "java.util." + "random"
        };
    }

    // ---------------------------------------------------------------- io

    static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        }
    }

    static List<String> lines(File f) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String l;
            while ((l = r.readLine()) != null) {
                int hash = l.indexOf('#');
                if (hash >= 0) l = l.substring(0, hash);
                l = l.trim();
                if (!l.isEmpty()) out.add(l);
            }
        }
        return out;
    }

    /** Comments removed, string literals kept; handles // inside "http://". */
    static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0, n = s.length();
        boolean line = false, block = false, str = false, chr = false;
        while (i < n) {
            char c = s.charAt(i);
            char d = i + 1 < n ? s.charAt(i + 1) : '\0';
            if (line) {
                if (c == '\n') { line = false; out.append(c); }
                i++;
                continue;
            }
            if (block) {
                if (c == '*' && d == '/') { block = false; i += 2; continue; }
                if (c == '\n') out.append(c);
                i++;
                continue;
            }
            if (str || chr) {
                out.append(c);
                if (c == '\\' && i + 1 < n) { out.append(d); i += 2; continue; }
                if ((str && c == '"') || (chr && c == '\'')) { str = false; chr = false; }
                i++;
                continue;
            }
            if (c == '/' && d == '/') { line = true; i += 2; continue; }
            if (c == '/' && d == '*') { block = true; i += 2; continue; }
            if (c == '"') { str = true; out.append(c); i++; continue; }
            if (c == '\'') { chr = true; out.append(c); i++; continue; }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    static List<File> javaFiles(File dir) {
        List<File> out = new ArrayList<>();
        File[] kids = dir.listFiles();
        if (kids == null) return out;
        java.util.Arrays.sort(kids);
        for (File f : kids) {
            if (f.isDirectory()) out.addAll(javaFiles(f));
            else if (f.getName().endsWith(".java")) out.add(f);
        }
        return out;
    }

    /** Works from the repo root (gate) or the app module dir (Gradle). */
    static File firstExisting(String... paths) {
        for (String p : paths) {
            File f = new File(p);
            if (f.exists()) return f;
        }
        return null;
    }

    static boolean impure(String code) {
        return code.contains("import android.")
                || code.contains("import androidx.")
                || code.contains("import org.json.")
                || code.contains("import com.google.");
    }

    // ---------------------------------------------------------------- main

    public static void main(String[] a) throws Exception {
        File javaDir = firstExisting("app/src/main/java",
                "../app/src/main/java", "src/main/java");
        File manifest = firstExisting("app/src/main/AndroidManifest.xml",
                "../app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml");
        File sourcesList = firstExisting("test/sources.txt", "../test/sources.txt");
        File excludedList = firstExisting("test/excluded.txt", "../test/excluded.txt");
        check("source tree found", javaDir != null);
        check("manifest found", manifest != null);
        check("test/sources.txt found", sourcesList != null);
        check("test/excluded.txt found", excludedList != null);
        if (javaDir == null || manifest == null || sourcesList == null || excludedList == null) {
            System.out.println("RESULT: " + pass + " passed, " + fail + " failed");
            System.exit(1);
        }

        // ---- 1) banned platform APIs
        String[] tokens = banned();
        List<String> violations = new ArrayList<>();
        List<File> files = javaFiles(javaDir);
        check("java sources found (" + files.size() + ")", files.size() > 50);

        // AUDIT 2026-12-28: the scan covered app/src/main/java only, but the
        // flavour source sets are compiled into shipping APKs as well
        // (app/src/direct/…/PlotTranslator + MlKitInit, app/src/play/…). A
        // java.time or java.util.Base64 call in either twin would have passed
        // the gate and crashed on an Android 7 box. The pure-class inventory
        // below still uses app/src/main only, which is correct: flavour twins
        // are Android-bound by design.
        List<File> scanned = new ArrayList<>(files);
        File appSrcDir = javaDir.getParentFile() == null
                ? null : javaDir.getParentFile().getParentFile();
        if (appSrcDir != null) {
            String[] flavours = new String[] { "direct", "play" };
            for (int i = 0; i < flavours.length; i++) {
                File fd = new File(appSrcDir, flavours[i] + File.separator + "java");
                if (fd.isDirectory()) scanned.addAll(javaFiles(fd));
            }
        }
        check("flavour sources found (" + (scanned.size() - files.size()) + ")",
                scanned.size() > files.size());

        for (File f : scanned) {
            String code = stripComments(read(f));
            String[] ls = code.split("\n", -1);
            for (int i = 0; i < ls.length; i++) {
                for (String t : tokens) {
                    if (ls[i].contains(t)) {
                        violations.add(f.getName() + ":" + (i + 1) + " uses " + t);
                    }
                }
            }
        }
        for (int i = 0; i < violations.size(); i++) {
            System.out.println("BANNED API (minSdk 24): " + violations.get(i));
        }
        check("no API-26+ JDK classes", violations.isEmpty());

        // ---- 2) every pure class is inside the gate
        Set<String> listed = new HashSet<>(lines(sourcesList));
        Set<String> excluded = new HashSet<>(lines(excludedList));
        String root = javaDir.getPath() + File.separator + "dev" + File.separator
                + "layali" + File.separator + "tv" + File.separator;
        List<String> outside = new ArrayList<>();
        for (File f : files) {
            String code = read(f);
            if (impure(code)) continue;
            String rel = f.getPath().substring(root.length(), f.getPath().length() - 5)
                    .replace(File.separatorChar, '/');
            if (!listed.contains(rel) && !excluded.contains(rel)) outside.add(rel);
        }
        check("untested pure classes: " + outside, outside.isEmpty());

        for (String rel : listed) {
            File f = new File(javaDir.getPath() + File.separator + "dev"
                    + File.separator + "layali" + File.separator + "tv"
                    + File.separator + rel + ".java");
            check("sources.txt entry exists: " + rel, f.isFile());
        }

        // ---- 3) one version source
        String man = read(manifest);
        check("manifest has no package attribute", !man.contains("package=\"dev.layali.tv\""));
        check("manifest has no versionCode", !man.contains("android:versionCode"));
        check("manifest has no versionName", !man.contains("android:versionName"));
        File vprops = firstExisting("version.properties", "../version.properties");
        check("version.properties exists", vprops != null);
        if (vprops != null) {
            String vp = read(vprops);
            check("version.properties has versionCode", vp.contains("versionCode="));
            check("version.properties has versionName", vp.contains("versionName="));
        }

        System.out.println("RESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
