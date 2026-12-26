package dev.layali.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Update channel client (Android glue; rules in UpdatePolicy).
 * On start (throttled daily; manual Settings check bypasses) fetch
 * layali-version.json over HTTPS. A newer version is offered only
 * after the downloaded APK passes BOTH sha256 and signing-certificate
 * verification against the installed app, and installation happens
 * only on explicit user acceptance via the system installer.
 * Any failure is silent on auto check, plain on manual — fail closed.
 * Nothing is published yet: until the owner uploads the JSON + APK
 * to elgoleadevl.com/layali/, the check finds nothing.
 */
public final class UpdateChecker {
    private static volatile boolean running = false;

    private UpdateChecker() {}

    public static void checkOnStart(final Activity a) { check(a, false); }
    public static void checkManual(final Activity a) { check(a, true); }

    private static void check(final Activity a, final boolean manual) {
        if (Distribution.PLAY) return; // Play updates only
        long last = 0;
        try { last = Long.parseLong(StoreSession.accountPref("update_last_check")); }
        catch (Exception ignored) { }
        if (!UpdatePolicy.shouldCheck(last, System.currentTimeMillis(), manual)) return;
        if (running) return;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String body = httpGet(UpdatePolicy.BASE_URL + UpdatePolicy.MANIFEST_NAME);
                    StoreSession.putAccountPref("update_last_check",
                            String.valueOf(System.currentTimeMillis()));
                    final UpdatePolicy.Manifest m = UpdatePolicy.parse(body);
                    int current = currentCode(a);
                    if (m == null || !UpdatePolicy.isNewer(current, m.versionCode)) {
                        if (manual) toast(a, a.getString(R.string.update_none));
                        return;
                    }
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() { offer(a, m); }
                    });
                } catch (Exception e) {
                    if (manual) toast(a, a.getString(R.string.update_failed));
                } finally {
                    running = false;
                }
            }
        }, "layali-update").start();
    }

    private static void offer(final Activity a, final UpdatePolicy.Manifest m) {
        if (a.isFinishing()) return;
        String msg = a.getString(R.string.update_available,
                m.versionName.isEmpty() ? String.valueOf(m.versionCode) : m.versionName);
        if (!m.notes.isEmpty()) msg += "\n" + m.notes;
        new AlertDialog.Builder(a)
                .setTitle(R.string.update_title)
                .setMessage(msg)
                .setPositiveButton(R.string.update_install, (d, w) -> download(a, m))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    private static void download(final Activity a, final UpdatePolicy.Manifest m) {
        toast(a, a.getString(R.string.update_downloading));
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File dir = new File(a.getCacheDir(), "updates");
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    File apk = new File(dir, "layali-update.apk");
                    httpDownload(m.apkUrl, apk);
                    if (!UpdatePolicy.shaMatches(m.sha256, sha256Hex(apk))
                            || !sameCertificate(a, apk)) {
                        //noinspection ResultOfMethodCallIgnored
                        apk.delete();
                        toast(a, a.getString(R.string.update_verify_failed));
                        return;
                    }
                    final Uri uri = FileProvider.getUriForFile(
                            a, a.getPackageName() + ".fileprovider", apk);
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Intent i = new Intent(Intent.ACTION_VIEW);
                            i.setDataAndType(uri, "application/vnd.android.package-archive");
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_ACTIVITY_NEW_TASK);
                            try { a.startActivity(i); }
                            catch (Exception e) {
                                toast(a, a.getString(R.string.update_failed));
                            }
                        }
                    });
                } catch (Exception e) {
                    toast(a, a.getString(R.string.update_failed));
                }
            }
        }, "layali-update-dl").start();
    }

    // ------------------------------------------------------------ helpers

    private static int currentCode(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28
                    ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 0; }
    }

    /** Downloaded APK must carry the same signing certificate as installed. */
    private static boolean sameCertificate(Activity a, File apk) {
        try {
            PackageManager pm = a.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo installed = pm.getPackageInfo(a.getPackageName(), flags);
            PackageInfo candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (candidate == null) return false;
            String a1 = certDigest(installed), a2 = certDigest(candidate);
            return !a1.isEmpty() && a1.equals(a2);
        } catch (Exception e) { return false; }
    }

    private static String certDigest(PackageInfo pi) {
        try {
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null) {
                sigs = pi.signingInfo.getApkContentsSigners();
            } else {
                sigs = pi.signatures;
            }
            if (sigs == null || sigs.length == 0) return "";
            return hex(MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray()));
        } catch (Exception e) { return ""; }
    }

    private static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return hex(md.digest());
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 256 * 1024) throw new Exception("manifest too large");
            }
            return out.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private static void httpDownload(String url, File dst) throws Exception {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream();
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 200L * 1024 * 1024) throw new Exception("apk too large");
            }
        } finally { c.disconnect(); }
    }

    /**
     * Open over HTTPS only, following redirects BY HAND.
     *
     * The old code validated only the first URL and then let the
     * platform follow whatever the server returned — including a
     * downgrade to plain HTTP. The APK payload stays protected by
     * sha256 + signing-certificate checks, but the manifest itself had
     * no such cover, so a redirect cheapened the attack. Now every hop
     * must be https and a 3xx is resolved, never auto-followed.
     */
    private static HttpURLConnection open(String url) throws Exception {
        String target = url;
        for (int hop = 0; hop < 5; hop++) {
            if (!UpdatePolicy.isHttpsUrl(target)) throw new Exception("https only");
            HttpURLConnection c = (HttpURLConnection) new URL(target).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "LayaliTV");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                if (next == null || next.trim().isEmpty())
                    throw new Exception("redirect without location");
                target = new URL(new URL(target), next.trim()).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                c.disconnect();
                throw new Exception("http " + code);
            }
            return c;
        }
        throw new Exception("too many redirects");
    }

    private static void toast(final Activity a, final String msg) {
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!a.isFinishing()) Toast.makeText(a, msg, Toast.LENGTH_LONG).show();
            }
        });
    }
}
