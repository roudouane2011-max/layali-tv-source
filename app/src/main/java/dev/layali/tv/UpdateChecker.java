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
    /** AUDIT-2: was a `volatile boolean` with a check-then-set race, so two
     *  screens starting together could both run a check and both offer the
     *  same update. */
    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private UpdateChecker() {}

    public static void checkOnStart(final Activity a) { check(a, false); }
    public static void checkManual(final Activity a) { check(a, true); }

    /** The blocking dialog, if shown, so a refreshed manifest that
     *  lowers the floor can dismiss it. */
    private static android.app.AlertDialog forcedDialog;

    private static void check(final Activity a, final boolean manual) {
        // v1.140: Play flavour checks the floor too, but its only
        // action opens the store page — never a self-downloaded APK.
        // A persisted forced state blocks immediately, even offline,
        // while the background fetch refreshes it.
        UpdatePolicy.Manifest persisted = persistedManifest();
        if (UpdatePolicy.action(currentCode(a), persisted)
                == UpdatePolicy.Action.FORCED) {
            a.runOnUiThread(() -> showForced(a, persisted));
        }
        long last = 0;
        try { last = Long.parseLong(StoreSession.accountPref("update_last_check")); }
        catch (Exception ignored) { }
        if (!UpdatePolicy.shouldCheck(last, System.currentTimeMillis(), manual)) return;
        if (!RUNNING.compareAndSet(false, true)) return;
        // AUDIT-2: the worker outlives the caller by up to connect+read
        // timeouts (38s) while holding the Activity. Take the application
        // context for anything the thread might touch late, and gate every
        // UI callback on isAlive() (finishing OR destroyed) instead of
        // isFinishing() alone — after onDestroy() an AlertDialog can no
        // longer be shown safely.
        final java.lang.ref.WeakReference<Activity> ref =
                new java.lang.ref.WeakReference<>(a);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String body = httpGet(UpdatePolicy.BASE_URL + UpdatePolicy.MANIFEST_NAME);
                    StoreSession.putAccountPref("update_last_check",
                            String.valueOf(System.currentTimeMillis()));
                    final UpdatePolicy.Manifest m = UpdatePolicy.parse(body);
                    int current = currentCode(a);
                    if (m != null) persistManifest(m);
                    UpdatePolicy.Action act = UpdatePolicy.action(current, m);
                    if (act == UpdatePolicy.Action.FORCED) {
                        a.runOnUiThread(() -> {
                            Activity cur = ref.get();
                            if (isAlive(cur)) showForced(cur, m);
                        });
                        return;
                    }
                    // Floor lowered or satisfied: unblock.
                    a.runOnUiThread(() -> {
                        if (forcedDialog != null) {
                            forcedDialog.dismiss();
                            forcedDialog = null;
                        }
                    });
                    if (act != UpdatePolicy.Action.OPTIONAL || Distribution.PLAY) {
                        // Play delivers optional updates itself.
                        if (manual) toast(ref, a.getString(R.string.update_none));
                        return;
                    }
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() { offer(ref, m); }
                    });
                } catch (Exception e) {
                    if (manual) toast(ref, a.getString(R.string.update_failed));
                } finally {
                    RUNNING.set(false);
                }
            }
        }, "layali-update").start();
    }

    /** True while the activity can still host UI. */
    private static boolean isAlive(Activity a) {
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    private static void offer(java.lang.ref.WeakReference<Activity> ref,
                              final UpdatePolicy.Manifest m) {
        Activity a = ref.get();
        if (!isAlive(a)) return;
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

    /**
     * Blocking forced-update dialog: no Later, Back consumed, outside
     * touch ignored. Direct flavour downloads the verified APK; Play
     * flavour only opens the store listing.
     */
    private static void showForced(final Activity a,
                                   final UpdatePolicy.Manifest m) {
        if (!isAlive(a)) return;
        if (forcedDialog != null && forcedDialog.isShowing()) return;
        String msg = a.getString(R.string.update_required_msg,
                m.versionName.isEmpty() ? String.valueOf(m.versionCode)
                        : m.versionName);
        if (!m.notes.isEmpty()) msg += "\n" + m.notes;
        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle(R.string.update_required_title)
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton(
                        Distribution.PLAY ? R.string.update_open_store
                                : R.string.update_install,
                        (d, w) -> {
                            if (Distribution.PLAY) openStore(a);
                            else download(a, m);
                            // Re-block after returning from store/installer
                            // if still below the floor.
                            a.getWindow().getDecorView().postDelayed(
                                    () -> showForced(a, m), 1500);
                        });
        forcedDialog = b.create();
        forcedDialog.setCanceledOnTouchOutside(false);
        forcedDialog.setOnKeyListener((d, key, ev) ->
                key == android.view.KeyEvent.KEYCODE_BACK);
        forcedDialog.show();
    }

    private static void openStore(Activity a) {
        String pkg = a.getPackageName();
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + pkg)));
        } catch (Exception e) {
            try {
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://play.google.com/store/apps/details?id=" + pkg)));
            } catch (Exception e2) {
                toast(new java.lang.ref.WeakReference<>(a),
                        a.getString(R.string.update_failed));
            }
        }
    }

    private static void persistManifest(UpdatePolicy.Manifest m) {
        StoreSession.putAccountPref("update_min_code",
                String.valueOf(m.minVersionCode));
        StoreSession.putAccountPref("update_force", m.force ? "1" : "0");
        StoreSession.putAccountPref("update_avail_code",
                String.valueOf(m.versionCode));
        StoreSession.putAccountPref("update_avail_name", m.versionName);
        StoreSession.putAccountPref("update_avail_apk", m.apkUrl);
        StoreSession.putAccountPref("update_avail_sha", m.sha256);
        StoreSession.putAccountPref("update_avail_notes", m.notes);
    }

    private static UpdatePolicy.Manifest persistedManifest() {
        try {
            UpdatePolicy.Manifest m = new UpdatePolicy.Manifest();
            m.minVersionCode = Integer.parseInt(
                    StoreSession.accountPref("update_min_code"));
            m.force = "1".equals(StoreSession.accountPref("update_force"));
            m.versionCode = Integer.parseInt(
                    StoreSession.accountPref("update_avail_code"));
            m.versionName = StoreSession.accountPref("update_avail_name");
            m.apkUrl = StoreSession.accountPref("update_avail_apk");
            m.sha256 = StoreSession.accountPref("update_avail_sha");
            m.notes = StoreSession.accountPref("update_avail_notes");
            return m.versionCode > 0 ? m : null;
        } catch (Exception e) { return null; }
    }

    private static void download(final Activity a, final UpdatePolicy.Manifest m) {
        toast(new java.lang.ref.WeakReference<>(a),
                a.getString(R.string.update_downloading));
        final java.lang.ref.WeakReference<Activity> ref =
                new java.lang.ref.WeakReference<>(a);
        // Everything this thread needs about the *device* comes from the
        // application context, so a screen closing mid-download cannot
        // invalidate the verification or the FileProvider authority.
        final android.content.Context app = a.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File dir = new File(app.getCacheDir(), "updates");
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    File apk = new File(dir, "layali-update.apk");
                    httpDownload(m.apkUrl, apk);
                    if (!UpdatePolicy.shaMatches(m.sha256, sha256Hex(apk))
                            || !sameCertificate(app, apk)) {
                        //noinspection ResultOfMethodCallIgnored
                        apk.delete();
                        Activity cur = ref.get();
                        toast(ref, cur == null ? ""
                                : cur.getString(R.string.update_verify_failed));
                        return;
                    }
                    final Uri uri = FileProvider.getUriForFile(
                            app, app.getPackageName() + ".fileprovider", apk);
                    Activity cur = ref.get();
                    if (cur == null) return;
                    cur.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Activity now = ref.get();
                            if (!isAlive(now)) return;
                            Intent i = new Intent(Intent.ACTION_VIEW);
                            i.setDataAndType(uri, "application/vnd.android.package-archive");
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_ACTIVITY_NEW_TASK);
                            try { now.startActivity(i); }
                            catch (Exception e) {
                                toast(ref, now.getString(R.string.update_failed));
                            }
                        }
                    });
                } catch (Exception e) {
                    Activity cur = ref.get();
                    toast(ref, cur == null ? "" : cur.getString(R.string.update_failed));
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

    /** Downloaded APK must carry the same signing certificate as installed.
     *  Takes a Context (application context from the worker thread) so the
     *  verification never runs against a finished Activity. */
    private static boolean sameCertificate(android.content.Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo installed = pm.getPackageInfo(c.getPackageName(), flags);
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

    /** AUDIT-2: posts through a weak reference so a background worker can
     *  never keep a dead screen alive, and never touches a destroyed one.
     *  A null/empty message (activity already gone) is dropped silently. */
    private static void toast(final java.lang.ref.WeakReference<Activity> ref,
                              final String msg) {
        Activity a = ref.get();
        if (a == null || msg == null || msg.isEmpty()) return;
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                Activity cur = ref.get();
                if (!isAlive(cur)) return;
                Toast.makeText(cur, msg, Toast.LENGTH_LONG).show();
            }
        });
    }
}
