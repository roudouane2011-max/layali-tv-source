package dev.layali.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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
 * Bulk source import: pick a .txt/.m3u file, probe every link lightly
 * (Xtream get_user_info / short playlist sample), classify each source
 * (usable / busy / expired / wrong credentials / unreachable), then add
 * only the selected ones. Credentials are never logged or shown.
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

    private LinearLayout listBox;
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
                parsed = parseUri(uri);
            } catch (Exception e) {
                parsed = new ArrayList<>();
            }
            final List<Source> result = parsed;
            runOnUiThread(() -> onParsed(result));
        }).start();
    }

    private List<Source> parseUri(Uri uri) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return new ArrayList<>();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (bo.size() + n > 3_000_000) break;
                bo.write(buf, 0, n);
            }
        }
        return parseSources(new String(bo.toByteArray(), StandardCharsets.UTF_8));
    }

    /** Lines may be raw URLs, "name|url", "name,url", or full #EXTINF m3u entries. */
    static List<Source> parseSources(String text) {
        ArrayList<Source> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String pendingName = "";
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = line.indexOf(',');
                pendingName = comma >= 0 ? line.substring(comma + 1).trim() : "";
                continue;
            }
            if (line.startsWith("#")) continue;
            int proto = line.indexOf("http://");
            int protoS = line.indexOf("https://");
            int at = proto >= 0 && protoS >= 0 ? Math.min(proto, protoS) : Math.max(proto, protoS);
            if (at < 0) continue;
            String name = pendingName;
            pendingName = "";
            String url = line.substring(at).trim().split("\\s+")[0];
            if (at > 0 && name.isEmpty()) {
                String pre = line.substring(0, at).trim().replaceAll("[|,:>\\-]+$", "").trim();
                if (!pre.isEmpty() && !pre.equalsIgnoreCase("m3u")
                        && !pre.equalsIgnoreCase("xtream") && !pre.equalsIgnoreCase("iptv")) {
                    name = pre;
                }
            }
            if (!seen.add(url)) continue;
            Source s = sourceFromUrl(url, name);
            if (s != null && s.valid()) out.add(s);
            if (out.size() >= 500) break;
        }
        return out;
    }

    private static Source sourceFromUrl(String url, String name) {
        try {
            URI uri = new URI(url);
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (path.contains("player_api.php")) {
                String user = null, pass = null;
                String q = uri.getRawQuery();
                if (q != null) {
                    for (String pair : q.split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq < 0) continue;
                        String k = java.net.URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                        String v = java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                        if (k.equals("username")) user = v;
                        else if (k.equals("password")) pass = v;
                    }
                }
                if (user == null || pass == null) return null;
                Source s = new Source();
                s.type = Source.XTREAM;
                s.host = uri.getScheme() + "://" + uri.getAuthority();
                s.user = user;
                s.pass = pass;
                s.name = name == null ? "" : name;
                return s;
            }
            Source s = new Source();
            s.type = Source.M3U;
            s.url = url;
            s.name = name == null ? "" : name;
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ probing

    private void onParsed(List<Source> parsed) {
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
                int done = doneCount.incrementAndGet();
                runOnUiThread(() -> {
                    if (isFinishing()) return;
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
            String body = httpGetLimited(raw.playlistUrl(), 5000, 8000, 262144);
            int count = countOccurrences(body, "#EXTINF");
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

    private static int countOccurrences(String hay, String needle) {
        int count = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            count++;
            i += needle.length();
        }
        return count;
    }

    private static String httpGetLimited(String url, int connectTimeoutMs, int readTimeoutMs, int cap) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectTimeoutMs);
        c.setReadTimeout(readTimeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bo.size() + n > cap) break;
                    bo.write(buf, 0, n);
                }
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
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
        TextView host = Theme.text(this, Catalog.safeSourceLabel(row.source), 15, Theme.TEXT, true);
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
            row.badge.setTextColor(0xFFFFFFFF);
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
            case ST_USABLE: return 0xFF15803D;
            case ST_CONNECTED: return 0xFF0F766E;
            case ST_IN_USE: return 0xFFD97706;
            case ST_EXPIRED: return 0xFFDC2626;
            case ST_AUTH: return 0xFFDC2626;
            case ST_DEAD: return 0xFF52525B;
            default: return 0xFF3F3F46;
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
        List<Source> merged = new ArrayList<>(Store.loadSources());
        Set<String> keys = new HashSet<>();
        for (Source s : merged) keys.add(Catalog.sourceKey(s) + "|" + (s.url == null ? "" : s.url.trim()));
        int added = 0;
        long now = System.currentTimeMillis();
        for (Row row : rows) {
            if (!row.selected) continue;
            Source s = row.source;
            String k = Catalog.sourceKey(s) + "|" + (s.url == null ? "" : s.url.trim());
            if (!keys.add(k)) continue;
            s.enabled = true;
            merged.add(s);
            added++;
            int state = row.status == ST_EXPIRED ? 3
                    : (row.status == ST_USABLE || row.status == ST_CONNECTED || row.status == ST_IN_USE) ? 1 : 2;
            Store.recordSourceStatus(Catalog.sourceKey(s), state,
                    state == 1 ? now : 0, state != 1 ? now : 0, row.expMs,
                    row.status == ST_IN_USE ? "in_use" : "");
        }
        int active = Store.activeSourceIndex();
        if (active < 0) active = 0;
        Store.saveSources(merged, active);
        Toast.makeText(this, getString(R.string.import_done, added), Toast.LENGTH_LONG).show();
        finish();
    }
}
