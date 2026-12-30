package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import dev.layali.tv.guard.Guard;

/** Shows everything the guard recorded. Reports are shared by hand only (never sent automatically). */
public class DiagActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private TextView body;
    private LinearLayout summaryBox;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
        refresh();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Theme.applyBackground(root);
        root.setPadding(dp(24), dp(16), dp(24), dp(12));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = Theme.text(this, getString(R.string.diag_title), 20, Theme.ACCENT_SOFT, true);
        bar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView back = Theme.pill(this, getString(R.string.player_back), false);
        TextView share = Theme.pill(this, getString(R.string.diag_send_report), true);
        TextView save = Theme.pill(this, getString(R.string.diag_save), true);
        TextView clear = Theme.pill(this, getString(R.string.diag_clear), false);
        addPill(bar, share);
        addPill(bar, save);
        addPill(bar, clear);
        addPill(bar, back);
        root.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        // Merged diagnostics (owner 2026-12-15): sending toggle + send-now +
        // last-sent live HERE; Settings keeps one Diagnostics entry only.
        // AUDIT-1 (2026-12-28): this used to write telemetry=1 whenever the
        // key was absent, i.e. opening the page granted consent. Navigation
        // is not consent (docs/PRIVACY.md promises opt-in), so the stored
        // answer is now left exactly as it was and the user is asked once
        // instead — TelemetryConsentPolicy holds the rule.
        if (!Distribution.PLAY
                && TelemetryConsentPolicy.shouldAsk(
                        !StoreSession.accountPref("telemetry_notice_seen").isEmpty(),
                        TelemetryConsentPolicy.resolve(
                                StoreSettings.hasSetting("telemetry"),
                                StoreSettings.settingInt("telemetry",
                                        TelemetryConsentPolicy.DECLINED)))) {
            Telemetry.maybeShowNotice(this);
        }
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(diagRow(R.drawable.ic_nav_diag,
                getString(R.string.diag_run_check),
                getString(R.string.d_diag), null,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { refresh(); }
                }), rowLp());
        summaryBox = new LinearLayout(this);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        column.addView(summaryBox, rowLp());
        column.addView(telemetryRow(), rowLp());
        column.addView(sendNowRow(), rowLp());

        final ScrollView sv = new ScrollView(this);
        // TV: report area IS a focus stop — arrows scroll the full report
        // (owner defect: could not scroll down on TV). Glass border on focus.
        sv.setFocusable(true);
        sv.setFocusableInTouchMode(false);
        sv.setVerticalScrollBarEnabled(true);
        sv.setPadding(dp(10), 0, dp(10), 0);
        sv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                v.setBackground(has ? Theme.glassFill(DiagActivity.this, 16) : null);
            }
        });
        sv.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int keyCode, android.view.KeyEvent e) {
                if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                int page = Math.max(dp(120), (int) (sv.getHeight() * 0.7f));
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    sv.smoothScrollBy(0, page); return true;
                }
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                    if (sv.getScrollY() <= 0) return false; // exit to top buttons
                    sv.smoothScrollBy(0, -page); return true;
                }
                return false;
            }
        });
        body = new TextView(this);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(11);
        body.setTextColor(Theme.TEXT);
        body.setPadding(0, dp(12), 0, dp(24));
        column.addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));
        sv.addView(column, new ViewGroup.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        slp.topMargin = dp(10);
        root.addView(sv, slp);

        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Guard.clear(); refresh(); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { share(); }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        return root;
    }


    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(6);
        return p;
    }

    private String telemetryLastLine() {
        long at = Telemetry.lastSentMs();
        String when = at <= 0 ? getString(R.string.set_telemetry_never)
                : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new java.util.Date(at));
        return getString(R.string.set_telemetry_last, when);
    }

    private View diagRow(int iconRes, String label, String sub, String value,
                         View.OnClickListener click) {
        return diagRow(iconRes, label, sub, value, Theme.MUTED, click);
    }

    private View diagRow(int iconRes, String label, String sub, String value,
                         final int valueColor, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(10), dp(16), dp(10));
        final android.widget.ImageView icon = Theme.icon(this, iconRes, 26, Theme.BRAND_SOFT);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), dp(26));
        ilp.setMarginEnd(dp(14));
        r.addView(icon, ilp);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView lab = Theme.text(this, label, 16, Theme.TEXT, false);
        texts.addView(lab, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (sub != null && !sub.isEmpty()) {
            TextView d = Theme.text(this, sub, 12, Theme.MUTED, false);
            d.setSingleLine(true);
            d.setGravity(android.view.Gravity.START);
            texts.addView(d, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
        final TextView val = Theme.text(this, value == null ? "›" : value, 15, valueColor, true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        vlp.setMarginStart(dp(12));
        r.addView(val, vlp);
        r.setFocusable(true);
        r.setClickable(true);
        r.setBackground(null); // floating row, gold focus, no ring
        r.setContentDescription(label + (value == null ? "" : ": " + value));
        r.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                icon.setColorFilter(has ? Theme.GOLD : Theme.BRAND_SOFT);
                Theme.animateTextColor(lab, has ? Theme.GOLD : Theme.TEXT);
                lab.setTypeface(has ? Theme.bold(DiagActivity.this) : Theme.regular(DiagActivity.this));
                Theme.animateTextColor(val, has ? Theme.GOLD : valueColor);
                v.animate().cancel();
                v.setScaleX(1f); v.setScaleY(1f); // wide row: scale clips edges
            }
        });
        if (click != null) r.setOnClickListener(click);
        return r;
    }

    private View telemetryRow() {
        // Unanswered reads as OFF, never ON (audit 2026-12-28).
        int cur = TelemetryConsentPolicy.displayValue(
                StoreSettings.hasSetting("telemetry"),
                StoreSettings.settingInt("telemetry", TelemetryConsentPolicy.DECLINED));
        return diagRow(R.drawable.ic_set_pulse, getString(R.string.set_telemetry),
                telemetryLastLine(),
                getString(cur == 1 ? R.string.val_on : R.string.val_off),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int next = TelemetryConsentPolicy.toggled(cur);
                        StoreSettings.putSetting("telemetry", next);
                        Guard.log(dev.layali.tv.guard.Level.INFO, "settings", "telemetry=" + next);
                        recreate();
                    }
                });
    }

    private View sendNowRow() {
        return diagRow(R.drawable.ic_refresh, getString(R.string.set_telemetry_send_now),
                telemetryLastLine(), null,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { Telemetry.sendNow(DiagActivity.this); }
                });
    }

    private void addPill(LinearLayout bar, TextView t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
        p.setMarginStart(dp(10));
        bar.addView(t, p);
    }

    private int areaLabel(String area) {
        switch (area) {
            case "code": return R.string.diag_area_code;
            case "ui": return R.string.diag_area_ui;
            case "streaming": return R.string.diag_area_streaming;
            case "subs": return R.string.diag_area_subs;
            case "audio": return R.string.diag_area_audio;
            default: return R.string.diag_area_app;
        }
    }

    private void refreshSummary() {
        if (summaryBox == null) return;
        summaryBox.removeAllViews();
        for (DiagReport.Row row : DiagReport.summary()) {
            int label = row.status == DiagPolicy.ERROR ? R.string.diag_status_error
                    : row.status == DiagPolicy.WARN ? R.string.diag_status_warn
                    : R.string.diag_status_ok;
            int color = row.status == DiagPolicy.ERROR ? Theme.DANGER
                    : row.status == DiagPolicy.WARN ? DesignTokens.COLOR_FFFFD97A : DesignTokens.COLOR_FF6EE7B7;
            summaryBox.addView(diagRow(R.drawable.ic_nav_diag,
                    getString(areaLabel(row.area)), row.detail,
                    getString(label), color, null), rowLp());
        }
    }

    private void refresh() {
        refreshSummary();
        String r = DiagReport.build(this);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String line : r.split("\n")) {
            int s = sb.length();
            sb.append(line).append('\n');
            int color = 0;
            if (line.matches("^\\d\\d:\\d\\d:\\d\\d\\.\\d{3} E/.*")) color = Theme.DANGER;
            else if (line.matches("^\\d\\d:\\d\\d:\\d\\d\\.\\d{3} W/.*")) color = DesignTokens.COLOR_FFFFD97A;
            else if (line.startsWith("==")) color = Theme.ACCENT_SOFT;
            if (color != 0) sb.setSpan(new ForegroundColorSpan(color), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        body.setText(sb);
    }

    /** Send report: diagnostics FILE via WhatsApp / email / any
     *  share target. File lives in cache/reports, shared through
     *  FileProvider with a read grant; content is the sanitised
     *  Guard.report() (no credentials/hosts/content). */
    private void share() {
        try {
            File dir = new File(getCacheDir(), "reports");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            File f = new File(dir, "layali-report-" + stamp + ".txt");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(DiagReport.build(this, false).getBytes(StandardCharsets.UTF_8));
            }
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, "dev.layali.tv.fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "Layali TV diagnostic report");
            i.putExtra(Intent.EXTRA_TEXT, getString(R.string.diag_send_text));
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, getString(R.string.diag_send_report)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.diag_no_share, Toast.LENGTH_LONG).show();
        }
    }

    private void save() {
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            File f = new File(dir, "itpv-report-" + stamp + ".txt");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(DiagReport.build(this, false).getBytes(StandardCharsets.UTF_8));
            }
            Toast.makeText(this, getString(R.string.diag_saved, f.getName()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.diag_save_failed, Toast.LENGTH_LONG).show();
        }
    }
}
