package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bulk source import: pick a .txt/.m3u file, paste a list from the clipboard,
 * or fetch a list URL; probe every link lightly (Xtream get_user_info / short
 * playlist sample), classify each source (usable / busy / expired / wrong
 * credentials / unreachable), then add only the selected ones. Credentials
 * are never logged or shown.
 */
public class ImportSourcesActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int RC_PICK = 7331;

    private static final int ST_CHECKING = 0;
    private static final int ST_USABLE = 1;
    private static final int ST_CONNECTED = 2;
    private static final int ST_IN_USE = 3;
    private static final int ST_EXPIRED = 4;
    private static final int ST_AUTH = 5;
    private static final int ST_DEAD = 6;

    private static final class Row {
        Source source;
        int effType;
        int status = ST_CHECKING;
        String detail = "";
        long expMs = -1;
        boolean selected;
        TextView check, badge, detailView;
    }

    private final ExecutorService probePool = Executors.newFixedThreadPool(5);
    private final List<Row> rows = new ArrayList<>();
    private final AtomicInteger doneCount = new AtomicInteger(0);
    private final AtomicInteger parseGen = new AtomicInteger(0);

    private LinearLayout listBox;
    private EditText urlField;
    private TextView progressText, emptyText, addBtn, selectBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
    }

    @Override protected void onDestroy() {
        probePool.shutdownNow();
        super.onDestroy();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private void addPill(LinearLayout card, int textRes, int topDp, Runnable onClick) {
        TextView b = Theme.pill(this, getString(textRes), false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(topDp);
        card.addView(b, lp);
        b.setOnClickListener(v -> onClick.run());
    }

    private View build() {
        ScrollView sv = new ScrollView(this);
        Theme.applyBackground(sv);
        sv.setFillViewport(true);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(16), dp(24), dp(16), dp(24));
        sv.addView(wrap, new ViewGroup.LayoutParams(MATCH, WRAP));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        card.setBackground(Theme.rounded(this, Theme.SURFACE, 24));
        int maxW = Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(640));
        wrap.addView(card, new FrameLayout.LayoutParams(maxW, WRAP, Gravity.CENTER_HORIZONTAL));

        card.addView(Theme.text(this, getString(R.string.import_title), 22, Theme.TEXT, true));
        TextView note = Theme.text(this, getString(R.string.import_note), 12, Theme.MUTED, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.topMargin = dp(4);
        card.addView(note, nlp);

        TextView pick = Theme.pill(this, getString(R.string.import_choose), true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.topMargin = dp(14);
        card.addView(pick, plp);
        pick.setOnClickListener(v -> pickFile());

        addPill(card, R.string.import_paste, 10, this::pasteFromClipboard);
        urlField = Theme.field(this, getString(R.string.import_url_hint), Theme.INPUT_URL);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ulp.topMargin = dp(10);
        card.addView(urlField, ulp);
        addPill(card, R.string.import_fetch, 8, this::fetchFromUrl);

        progressText = Theme.text(this, "", 12, Theme.MUTED, false);
        progressText.setVisibility(View.GONE);
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        prlp.topMargin = dp(10);
        card.addView(progressText, prlp);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lbp.topMargin = dp(6);
        card.addView(listBox, lbp);

        emptyText = Theme.text(this, getString(R.string.import_empty), 14, Theme.MUTED, false);
        emptyText.setPadding(dp(6), dp(16), dp(6), dp(6));
        emptyText.setVisibility(View.GONE);
        card.addView(emptyText);

        selectBtn = Theme.pill(this, getString(R.string.import_select_usable), false);
        selectBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sblp.topMargin = dp(14);
        card.addView(selectBtn, sblp);
        selectBtn.setOnClickListener(v -> selectUsableOnly());

        addBtn = Theme.pill(this, getString(R.string.import_add_selected, 0), true);
        addBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ablp.topMargin = dp(10);
        card.addView(addBtn, ablp);
        addBtn.setOnClickListener(v -> addSelected());

        TextView back = Theme.pill(this, getString(R.string.player_back), false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(10);
        card.addView(back, blp);
        back.setOnClickListener(v -> finish());
        return sv;
    }

    // ------------------------------------------------------------------ picking + parsing

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"text/plain", "application/octet-stream", "audio/x-mpegurl", "application/x-mpegURL"});
        try {
            startActivityForResult(i, RC_PICK);
        } catch (Exception e) {
            Toast.makeText(this, R.string.import_no_picker, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != RC_PICK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            List<Source> parsed;
            try {
                parsed = SourceListFetcher.parseUri(getContentResolver(), uri);
            } catch (Exception e) {
                parsed = new ArrayList<>();
            }
            final List<Source> result = parsed;
            runOnUiThread(() -> onParsed(result));
        }).start();
    }

    /**
     * Reads a picked .txt/.m3u file, a pasted list, or a fetched list. Handles
     * raw URLs, "name|url", "name,url", #EXTINF entries, and credential lists
     * (host / Username / Password blocks, one-line host user pass, Xtream
     * player_api.php and get.php links). Logic lives in the pure
     * SourceListParser so the JVM gate covers every format.
     */
    static List<Source> parseSources(String text) {
        return SourceListParser.parse(text);
    }

    private void pasteFromClipboard() {
        String text = SourceListFetcher.clipboardText(this);
        if (text.trim().isEmpty()) {
            Toast.makeText(this, R.string.import_clip_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        parseInBackground(text);
    }

    private void fetchFromUrl() {
        String url = urlField == null ? "" : urlField.getText().toString().trim();
        if (!SourceListFetcher.isHttpUrl(url)) {
            Toast.makeText(this, R.string.import_url_invalid, Toast.LENGTH_SHORT).show();
            return;
        }
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(R.string.import_url_fetching);
        new Thread(() -> {
            List<Source> parsed;
            try {
                parsed = SourceListFetcher.fetchAndParse(url);
            } catch (Exception e) {
                parsed = null;
            }
            final List<Source> out = parsed;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (out == null) {
                    progressText.setVisibility(View.GONE);
                    Toast.makeText(this, R.string.import_url_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                onParsed(out);
            });
        }).start();
    }

    private void parseInBackground(final String text) {
        new Thread(() -> {
            final List<Source> parsed = parseSources(text);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                onParsed(parsed);
            });
        }).start();
    }

    // ------------------------------------------------------------------ probing

    private void onParsed(List<Source> parsed) {
        final int gen = parseGen.incrementAndGet();
        rows.clear();
        listBox.removeAllViews();
        doneCount.set(0);
        if (selectBtn != null) selectBtn.setVisibility(View.GONE);
        addBtn.setVisibility(View.GONE);
        if (parsed.isEmpty()) {
            emptyText.setVisibility(View.VISIBLE);
            progressText.setVisibility(View.GONE);
            return;
        }
        emptyText.setVisibility(View.GONE);
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(getString(R.string.import_progress, 0, parsed.size()));
        for (Source s : parsed) {
            Row row = new Row();
            row.source = s;
            Source eff = s.type == Source.M3U ? s.derivedXtream() : s;
            row.effType = eff != null ? eff.type : s.type;
            rows.add(row);
            listBox.addView(buildRowView(row));
        }
        for (final Row row : rows) {
            probePool.execute(() -> {
                probe(row);
                if (gen != parseGen.get()) return;
                int done = doneCount.incrementAndGet();
                runOnUiThread(() -> {
                    if (isFinishing() || gen != parseGen.get()) return;
                    refreshRow(row);
                    progressText.setText(getString(R.string.import_progress, done, parsed.size()));
                    if (done >= parsed.size()) onProbingFinished();
                });
            });
        }
    }

    private void onProbingFinished() {
        progressText.setVisibility(View.GONE);
        if (selectBtn != null) selectBtn.setVisibility(View.VISIBLE);
        addBtn.setVisibility(View.VISIBLE);
        updateAddBtn();
    }

    private void probe(Row row) {
        Source raw = row.source;
        Source eff = raw.type == Source.M3U ? raw.derivedXtream() : raw;
        long now = System.currentTimeMillis();
        if (eff != null && eff.type == Source.XTREAM) {
            XtreamCatalog.UserInfoFull u;
            try {
                u = XtreamCatalog.userInfoFull(eff, 5000, 8000);
            } catch (Exception e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                if (m.contains("401") || m.contains("403")) complete(row, ST_AUTH, m);
                else complete(row, ST_DEAD, m.isEmpty() ? e.getClass().getSimpleName() : m);
                return;
            }
            row.expMs = u.expMs;
            if (u.auth == 0) {
                if (u.status != null && u.status.startsWith("HTTP")) complete(row, ST_AUTH, u.status);
                else complete(row, ST_EXPIRED, detailAuth(u));
                return;
            }
            if (u.auth != 1) {
                complete(row, ST_DEAD, u.status == null ? "" : u.status);
                return;
            }
            if (u.expMs > 0 && u.expMs < now) {
                complete(row, ST_EXPIRED, expiresStr(u.expMs));
                return;
            }
            String consDetail = u.maxCons > 0
                    ? (u.activeCons + "/" + u.maxCons)
                    : getString(R.string.import_cons_unknown);
            String expPart = u.expMs > 0 ? " \u00B7 " + expiresStr(u.expMs) : "";
            if (u.maxCons > 0 && u.activeCons >= u.maxCons) {
                complete(row, ST_IN_USE, consDetail + expPart);
            } else if (u.maxCons > 0) {
                complete(row, ST_USABLE, consDetail + expPart);
            } else {
                complete(row, ST_CONNECTED, consDetail + expPart);
            }
            return;
        }
        // Plain M3U: sample the playlist head and count entries.
        try {
            String body = SourceListFetcher.httpGet(raw.playlistUrl(), 5000, 8000, 262144);
            int count = SourceListFetcher.countOccurrences(body, "#EXTINF");
            if (count > 0) complete(row, ST_CONNECTED, getString(R.string.count_channels, count));
            else complete(row, ST_DEAD, "0");
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains("401") || m.contains("403")) complete(row, ST_AUTH, m);
            else complete(row, ST_DEAD, m.isEmpty() ? e.getClass().getSimpleName() : m);
        }
    }

    private void complete(Row row, int status, String detail) {
        row.status = status;
        row.detail = detail == null ? "" : detail;
        row.selected = status == ST_USABLE || status == ST_CONNECTED;
    }

    private String detailAuth(XtreamCatalog.UserInfoFull u) {
        String st = u.status == null ? "" : u.status.trim();
        return st.isEmpty() ? getString(R.string.st_expired) : st;
    }

    private String expiresStr(long expMs) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(expMs));
    }

    // ------------------------------------------------------------------ rows UI

    private View buildRowView(final Row row) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = Theme.rounded(this, Theme.SURFACE_HI, 18);
        card.setBackground(bg);
        card.setFocusable(true);
        Theme.focusFx(card, bg);
        card.setOnClickListener(v -> {
            if (row.status == ST_CHECKING) return;
            row.selected = !row.selected;
            refreshRow(row);
            updateAddBtn();
        });

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);

        row.check = Theme.pill(this, "", false);
        row.check.setTextSize(13);
        row.check.setPadding(dp(10), dp(6), dp(10), dp(6));
        top.addView(row.check);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mlp.setMarginStart(dp(12));
        top.addView(mid, mlp);
        TextView host = Theme.text(this, CatalogSources.safeSourceLabel(row.source), 15, Theme.TEXT, true);
        host.setMaxLines(1);
        host.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(host);
        TextView type = Theme.text(this,
                row.effType == Source.XTREAM ? getString(R.string.source_xtream) : getString(R.string.source_m3u),
                11, Theme.MUTED, false);
        type.setMaxLines(1);
        mid.addView(type);

        row.badge = Theme.pill(this, getString(R.string.import_checking), false);
        row.badge.setTextSize(10);
        top.addView(row.badge);

        row.detailView = Theme.text(this, "", 12, Theme.MUTED, false);
        row.detailView.setMaxLines(2);
        row.detailView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        dlp.topMargin = dp(6);
        dlp.setMarginStart(dp(2));
        card.addView(row.detailView, dlp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);
        refreshRow(row);
        return card;
    }

    private void refreshRow(Row row) {
        if (row.badge != null) {
            row.badge.setText(statusText(row.status));
            GradientDrawable bg = (GradientDrawable) row.badge.getTag();
            if (bg != null) bg.setColor(statusColor(row.status));
            row.badge.setTextColor(DesignTokens.ON_LIVE);
        }
        if (row.detailView != null) row.detailView.setText(row.detail);
        if (row.check != null) {
            row.check.setText(row.selected ? "\u2713" : "");
            Theme.setPillActive(row.check, row.selected);
        }
    }

    private String statusText(int status) {
        switch (status) {
            case ST_USABLE: return getString(R.string.st_usable);
            case ST_CONNECTED: return getString(R.string.st_connected);
            case ST_IN_USE: return getString(R.string.st_in_use);
            case ST_EXPIRED: return getString(R.string.st_expired);
            case ST_AUTH: return getString(R.string.st_auth);
            case ST_DEAD: return getString(R.string.st_dead);
            default: return getString(R.string.import_checking);
        }
    }

    private static int statusColor(int status) {
        switch (status) {
            case ST_USABLE: return DesignTokens.COLOR_FFD8C7F2;
            case ST_CONNECTED: return DesignTokens.COLOR_FFD8C7F2;
            case ST_IN_USE: return DesignTokens.COLOR_FFFFD97A;
            case ST_EXPIRED: return DesignTokens.COLOR_FFDC2626;
            case ST_AUTH: return DesignTokens.COLOR_FFDC2626;
            case ST_DEAD: return DesignTokens.COLOR_FF170A29;
            default: return DesignTokens.COLOR_FF170A29;
        }
    }

    private void selectUsableOnly() {
        for (Row row : rows) {
            row.selected = row.status == ST_USABLE || row.status == ST_CONNECTED;
            refreshRow(row);
        }
        updateAddBtn();
    }

    private void updateAddBtn() {
        int n = 0;
        for (Row row : rows) if (row.selected) n++;
        addBtn.setText(getString(R.string.import_add_selected, n));
        addBtn.setAlpha(n > 0 ? 1f : 0.45f);
    }

    private void addSelected() {
        List<Source> merged = new ArrayList<>(StoreSources.loadSources());
        Set<String> keys = new HashSet<>();
        for (Source s : merged) keys.add(CatalogHealth.sourceKey(s) + "|" + (s.url == null ? "" : s.url.trim()));
        int added = 0;
        long now = System.currentTimeMillis();
        for (Row row : rows) {
            if (!row.selected) continue;
            Source s = row.source;
            String k = CatalogHealth.sourceKey(s) + "|" + (s.url == null ? "" : s.url.trim());
            if (!keys.add(k)) continue;
            s.enabled = true;
            merged.add(s);
            added++;
            int state = row.status == ST_EXPIRED ? 3
                    : (row.status == ST_USABLE || row.status == ST_CONNECTED || row.status == ST_IN_USE) ? 1 : 2;
            StoreHealth.recordSourceStatus(CatalogHealth.sourceKey(s), state,
                    state == 1 ? now : 0, state != 1 ? now : 0, row.expMs,
                    row.status == ST_IN_USE ? "in_use" : "");
        }
        int active = StoreSources.activeSourceIndex();
        if (active < 0) active = 0;
        StoreSources.saveSources(merged, active);
        if (added > 0) CatalogSources.refresh(getApplicationContext(), "");
        ExpiryReminder.ensureScheduled(getApplicationContext());
        Toast.makeText(this, getString(R.string.import_done, added), Toast.LENGTH_LONG).show();
        finish();
    }
}
