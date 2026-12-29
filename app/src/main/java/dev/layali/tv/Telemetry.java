package dev.layali.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.widget.Toast;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.layali.tv.guard.Guard;

/**
 * Daily aggregated diagnostics sender (Android glue; rules and
 * allowlist in TelemetryPolicy). Inserts one row into the Supabase
 * insert-only table layali_diagnostics_reports (owner pastes
 * layali-telemetry.sql once; until then sends fail silently and
 * nothing is claimed live). First launch shows a plain notice;
 * Settings carries the toggle, last-sent line and send-now.
 */
public final class Telemetry {
    /** AUDIT-2: was `if (running) return; running = true;` on a volatile
     *  boolean — two screens starting together could both pass the test.
     *  compareAndSet makes the single-flight guarantee real. */
    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private Telemetry() {}

    /** First-launch consent question, once. Returns true when shown.
     *  Nothing is sent until the user answers "allow".
     *  AUDIT-1: the seen-flag is written only when a dialog is actually
     *  put up — writing it before the isFinishing() check meant a question
     *  that was skipped because the activity was dying was marked answered
     *  and never asked again. */
    public static boolean maybeShowNotice(final Activity a) {
        if (a == null || a.isFinishing()) return false;
        if (!StoreSession.accountPref("telemetry_notice_seen").isEmpty()) return false;
        StoreSession.putAccountPref("telemetry_notice_seen", "1");
        new AlertDialog.Builder(a)
                .setTitle(R.string.telemetry_title)
                .setMessage(R.string.telemetry_notice)
                .setPositiveButton(R.string.telemetry_allow, (d, w) ->
                        StoreSettings.putSetting("telemetry", 1))
                .setNegativeButton(R.string.telemetry_off, (d, w) ->
                        StoreSettings.putSetting("telemetry", 0))
                .show();
        return true;
    }

    /** OFF unless the user said yes (was opt-out; that is not consent
     *  under GDPR for the EU users this app reaches).
     *  AUDIT-1: an answer that was never given is UNANSWERED, which is not
     *  consent — see TelemetryConsentPolicy and the note in DiagActivity
     *  (opening the diagnostics page used to write telemetry=1). */
    public static boolean enabled() {
        return TelemetryConsentPolicy.sends(
                StoreSettings.hasSetting("telemetry"),
                StoreSettings.settingInt("telemetry", TelemetryConsentPolicy.DECLINED));
    }

    public static long lastSentMs() {
        try { return Long.parseLong(StoreSession.accountPref("telemetry_last_sent")); }
        catch (Exception e) { return 0; }
    }

    public static void maybeSendOnStart(Activity a) { send(a, false); }
    public static void sendNow(Activity a) { send(a, true); }

    private static void send(final Activity a, final boolean manual) {
        if (!TelemetryPolicy.shouldSend(enabled(), lastSentMs(),
                System.currentTimeMillis(), manual)) {
            if (manual && !enabled()) {
                Toast.makeText(a, R.string.telemetry_is_off, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) return;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try { ok = post(buildPayload(a)); }
                catch (Exception ignored) { }
                RUNNING.set(false);
                if (ok) {
                    StoreSession.putAccountPref("telemetry_last_sent",
                            String.valueOf(System.currentTimeMillis()));
                }
                if (manual) {
                    final boolean sent = ok;
                    a.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!a.isFinishing()) {
                                Toast.makeText(a, sent ? R.string.telemetry_sent
                                        : R.string.telemetry_failed,
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                }
            }
        }, "layali-telemetry").start();
    }

    private static String installUuid() {
        String id = StoreSession.accountPref("telemetry_install_uuid");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            StoreSession.putAccountPref("telemetry_install_uuid", id);
        }
        return id;
    }

    private static String buildPayload(Activity a) {
        String versionName = "";
        int versionCode = 0;
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            versionName = pi.versionName == null ? "" : pi.versionName;
            versionCode = Build.VERSION.SDK_INT >= 28
                    ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception ignored) { }

        // Aggregate by source TYPE only. Source names are used in
        // memory to attribute health counters; they never leave.
        Map<String, long[]> byType = new HashMap<>();
        Map<String, String> typeByName = new HashMap<>();
        List<Source> sources = StoreSources.loadSources();
        if (sources != null) {
            for (Source s : sources) {
                String label = TelemetryPolicy.typeLabel(s.type);
                long[] v = byType.get(label);
                if (v == null) { v = new long[4]; byType.put(label, v); }
                v[0]++;
                if (s.name != null && !s.name.isEmpty()) typeByName.put(s.name, label);
            }
        }
        for (Map.Entry<String, long[]> e : StoreHealth.healthAll().entrySet()) {
            String key = e.getKey();
            if (key == null || !key.startsWith("src:")) continue;
            String label = typeByName.get(key.substring(4));
            if (label == null) label = "other";
            long[] v = byType.get(label);
            if (v == null) { v = new long[4]; byType.put(label, v); }
            long[] h = e.getValue();
            if (h.length > 0) v[1] += h[0];
            if (h.length > 1) v[2] += h[1];
            if (h.length > 2) v[3] += h[2];
        }

        String crashClass = Guard.lastCrashClass();
        return TelemetryPolicy.buildPayload(installUuid(), versionName, versionCode,
                Build.VERSION.SDK_INT, crashClass, crashClass.isEmpty() ? 0 : 1, byType);
    }

    private static boolean post(String payload) throws Exception {
        URL url = new URL(SbConfig.PROJECT_URL + "/rest/v1/layali_diagnostics_reports");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setDoOutput(true);
            c.setRequestProperty("apikey", SbConfig.ANON_KEY);
            c.setRequestProperty("Authorization", "Bearer " + SbConfig.ANON_KEY);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Prefer", "return=minimal");
            byte[] body = ("{\"payload\":" + payload + "}")
                    .getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = c.getOutputStream()) { out.write(body); }
            int code = c.getResponseCode();
            return code >= 200 && code < 300;
        } finally { c.disconnect(); }
    }
}
