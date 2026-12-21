package dev.layali.tv;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Gradle unit-test twin of test/ApiLevelTest.java: `./gradlew test` now
 * enforces the same platform contract the pure-Java gate does, so a
 * breaking change is caught in CI without an emulator.
 *
 * Rules: no API-26+ JDK classes (minSdk 24), every pure class is inside
 * the test gate, and the app identity has exactly one source
 * (version.properties, not the manifest).
 */
public class ApiLevelPolicyTest {

    private static File firstExisting(String... paths) {
        for (String p : paths) {
            File f = new File(p);
            if (f.exists()) return f;
        }
        return null;
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        }
    }

    private static List<String> lines(File f) throws IOException {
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

    private static List<File> javaFiles(File dir) {
        List<File> out = new ArrayList<>();
        File[] kids = dir.listFiles();
        if (kids == null) return out;
        Arrays.sort(kids);
        for (File f : kids) {
            if (f.isDirectory()) out.addAll(javaFiles(f));
            else if (f.getName().endsWith(".java")) out.add(f);
        }
        return out;
    }

    /** Comments removed, string literals kept ("http://" is not a comment). */
    private static String stripComments(String s) {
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

    private static boolean impure(String code) {
        return code.contains("import android.")
                || code.contains("import androidx.")
                || code.contains("import org.json.")
                || code.contains("import com.google.");
    }

    private static String[] bannedTokens() {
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

    @Test
    public void noApi26JdkClasses() throws IOException {
        File javaDir = firstExisting("src/main/java", "app/src/main/java");
        assertTrue("app sources not found from " + new File(".").getAbsolutePath(),
                javaDir != null);
        StringBuilder violations = new StringBuilder();
        int seen = 0;
        for (File f : javaFiles(javaDir)) {
            seen++;
            String[] ls = stripComments(read(f)).split("\n", -1);
            for (int i = 0; i < ls.length; i++) {
                for (String t : bannedTokens()) {
                    if (ls[i].contains(t)) {
                        violations.append(f.getName()).append(':').append(i + 1)
                                .append(" uses ").append(t).append('\n');
                    }
                }
            }
        }
        assertTrue("too few sources scanned: " + seen, seen > 50);
        assertTrue("minSdk 24 forbids API-26+ classes:\n" + violations,
                violations.length() == 0);
    }

    @Test
    public void everyPureClassIsInTheGate() throws IOException {
        File javaDir = firstExisting("src/main/java", "app/src/main/java");
        File sources = firstExisting("../test/sources.txt", "test/sources.txt");
        File excluded = firstExisting("../test/excluded.txt", "test/excluded.txt");
        assertTrue("test/sources.txt missing", sources != null);
        assertTrue("test/excluded.txt missing", excluded != null);
        Set<String> listed = new HashSet<>(lines(sources));
        Set<String> skip = new HashSet<>(lines(excluded));
        String root = javaDir.getPath() + File.separator + "dev" + File.separator
                + "layali" + File.separator + "tv" + File.separator;
        List<String> outside = new ArrayList<>();
        for (File f : javaFiles(javaDir)) {
            if (impure(read(f))) continue;
            String rel = f.getPath().substring(root.length(), f.getPath().length() - 5)
                    .replace(File.separatorChar, '/');
            if (!listed.contains(rel) && !skip.contains(rel)) outside.add(rel);
        }
        assertTrue("pure classes outside the test gate: " + outside, outside.isEmpty());
        for (String rel : listed) {
            File f = new File(javaDir.getPath() + File.separator + "dev"
                    + File.separator + "layali" + File.separator + "tv"
                    + File.separator + rel + ".java");
            assertTrue("sources.txt lists a missing file: " + rel, f.isFile());
        }
    }

    @Test
    public void identityHasOneSource() throws IOException {
        File manifest = firstExisting("src/main/AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml");
        assertTrue("manifest missing", manifest != null);
        String man = read(manifest);
        assertFalse("manifest must not set package=", man.contains("package=\"dev.layali.tv\""));
        assertFalse("manifest must not set versionCode", man.contains("android:versionCode"));
        assertFalse("manifest must not set versionName", man.contains("android:versionName"));

        File vprops = firstExisting("../version.properties", "version.properties");
        assertTrue("version.properties missing", vprops != null);
        String vp = read(vprops);
        assertTrue("versionCode missing", vp.contains("versionCode="));
        assertTrue("versionName missing", vp.contains("versionName="));
    }
}
