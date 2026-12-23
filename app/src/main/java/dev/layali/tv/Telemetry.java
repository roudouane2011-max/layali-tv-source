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
    private static volatile boolean running = false;

    private Telemetry() {}

    /** OFF unless the user said yes (was opt-out; that is not consent
     *  under GDPR for the EU users this app reaches). */
    public static boolean enabled() {
        return StoreSettings.settingInt("telemetry", 0) == 1;
    }

    public static long lastSentMs() {
        try { return Long.parseLong(StoreSession.accountPref("telemetry_last_sent")); }
        catch (Exception e) { return 0; }
    }

    /** First-launch consent question, once. Returns true when shown.
     *  Nothing is sent until the user answers "allow". */
    public static boolean maybeShowNotice(final Activity a) {
        if (!StoreSession.accountPref("telemetry_notice_seen").isEmpty()) return false;
        StoreSession.putAccountPref("telemetry_notice_seen", "1");
        if (a.isFinishing()) return false;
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
        if (running) return;
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try { ok = post(buildPayload(a)); }
                catch (Exception ignored) { }
                running = false;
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
