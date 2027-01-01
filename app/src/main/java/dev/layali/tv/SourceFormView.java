package dev.layali.tv;

import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Reusable add/edit source form (owner sources merge 2026-12-16):
 *  embedded always-visible in SourcesActivity right column on TV,
 *  and hosted by SourceActivity for legacy entry points. */
public class SourceFormView extends android.widget.ScrollView {
    private final Runnable onSaved;
    private TextView saveBtn, formTitle;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private int mode = Source.M3U;
    private boolean editingEnabled = true;
    private int editIndex = -2; // -2 = edit active (legacy), -1 = new source, >=0 = list index
    private EditText name, url, host, user, pass, epg;
    private TextView typeDropdown, err, resultText, httpWarn;
    private TextView tglLive, tglMovies, tglSeries, tglAdult;
    private boolean fLive = true, fMovies = true, fSeries = true, fAdult = false;
    private View m3uBox, xtBox, presetsRow;

    public SourceFormView(android.content.Context ctx, Runnable onSaved) {
        super(ctx);
        this.onSaved = onSaved;
        build();
        resetNew();
    }

    public void resetNew() {
        editIndex = -1;
        editingEnabled = true;
        mode = Source.M3U;
        name.setText(""); url.setText(""); host.setText("");
        user.setText(""); pass.setText(""); epg.setText("");
        fLive = true; fMovies = true; fSeries = true; fAdult = false;
        tglAdult.setVisibility(View.GONE);
        if (saveBtn != null) saveBtn.setText(getContext().getString(R.string.btn_save));
        if (formTitle != null) formTitle.setText(getContext().getString(R.string.sources_add));
        refreshToggles();
        applyMode();
    }

    public void loadForEdit(int idx) {
        java.util.List<Source> all = StoreSources.loadSources();
        if (idx < 0 || idx >= all.size()) { resetNew(); return; }
        Source s = all.get(idx);
        editIndex = idx;
        mode = s.type == Source.REMOVED_TYPE_3 ? Source.M3U : s.type;
        editingEnabled = s.enabled;
        name.setText(s.name); url.setText(s.url); host.setText(s.host);
        user.setText(s.user); pass.setText(s.pass); epg.setText(s.epgUrl);
        fLive = s.showLive; fMovies = s.showMovies; fSeries = s.showSeries; fAdult = s.allowAdult;
        tglAdult.setVisibility(View.VISIBLE);
        if (saveBtn != null) saveBtn.setText(getContext().getString(R.string.src_save_edit));
        if (formTitle != null) formTitle.setText(getContext().getString(R.string.sources_edit));
        refreshToggles();
        applyMode();
    }

    public int editIndex() { return editIndex; }

    private int dp(float v) { return Theme.dp(getContext(), v); }

    private LinearLayout.LayoutParams row(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(top);
        return p;
    }

    private void build() {
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(10), dp(18), dp(18));
        card.setBackground(null); // floating on the one background
        addView(card, new ViewGroup.LayoutParams(MATCH, WRAP));

        formTitle = Theme.text(getContext(), getContext().getString(R.string.sources_add), 20, Theme.GOLD, true);
        card.addView(formTitle);
        TextView note = Theme.text(getContext(), getContext().getString(R.string.privacy_note), 12, Theme.MUTED, false);
        card.addView(note, row(4));

        // Owner 2026-12-31: server type is a dropdown the remote can
        // land on and open (the tab pills were not reliably reachable).
        typeDropdown = Theme.pill(getContext(), "", true);
        typeDropdown.setFocusable(true);
        typeDropdown.setClickable(true);
        typeDropdown.setContentDescription(getContext().getString(R.string.src_type_label));
        card.addView(typeDropdown, row(16));
        typeDropdown.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTypeDropdown(); }
        });

        name = Theme.field(getContext(), getContext().getString(R.string.field_name), Theme.INPUT_TEXT);
        card.addView(name, row(14));

        LinearLayout m = new LinearLayout(getContext());
        m.setOrientation(LinearLayout.VERTICAL);
        url = Theme.field(getContext(), getContext().getString(R.string.field_url), Theme.INPUT_URL);
        m.addView(url, row(10));
        // One-tap presets: iptv-org free-to-air playlists (daily-updated, legal FTA only).
        // AUDIT-1 (2026-12-28): the Play flavour must be a pure player —
        // "no built-in catalogue, user sources only". FreeCatalog is already
        // forced off in StoreSettings.freeCatalogOn(), but these five chips
        // still handed a Play user a ready-made iptv-org playlist on tap, so
        // the "player only" claim in the store listing was not quite true.
        // A plain URL field stays available; nothing is pre-filled for them.
        LinearLayout presets = new LinearLayout(getContext());
        presets.setOrientation(LinearLayout.HORIZONTAL);
        if (!Distribution.PLAY) {
        addPreset(presets, R.string.preset_dz, "https://iptv-org.github.io/iptv/countries/dz.m3u", false);
        addPreset(presets, R.string.preset_ar, "https://iptv-org.github.io/iptv/languages/ara.m3u", true);
        addPreset(presets, R.string.preset_int, "https://iptv-org.github.io/iptv/countries/int.m3u", true);
        addPreset(presets, R.string.preset_sports, "https://iptv-org.github.io/iptv/categories/sports.m3u", true);
        addPreset(presets, R.string.preset_news, "https://iptv-org.github.io/iptv/categories/news.m3u", true);
        }
        android.widget.HorizontalScrollView presetsSv = new android.widget.HorizontalScrollView(getContext());
        presetsSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(presetsSv);
        presetsSv.addView(presets);
        presetsRow = presetsSv;
        m.addView(presetsSv, row(10));
        m3uBox = m;
        card.addView(m, row(0));

        LinearLayout x = new LinearLayout(getContext());
        x.setOrientation(LinearLayout.VERTICAL);
        host = Theme.field(getContext(), getContext().getString(R.string.field_host), Theme.INPUT_URL);
        user = Theme.field(getContext(), getContext().getString(R.string.field_user), Theme.INPUT_TEXT);
        pass = Theme.field(getContext(), getContext().getString(R.string.field_pass), Theme.INPUT_PASSWORD);
        x.addView(host, row(10));
        x.addView(user, row(10));
        x.addView(pass, row(10));
        xtBox = x;
        card.addView(x, row(0));

        epg = Theme.field(getContext(), getContext().getString(R.string.field_epg), Theme.INPUT_URL);
        card.addView(epg, row(10));

        // Per-source content selection (applies on the next catalogue load).
        TextView secTitle = Theme.text(getContext(), getContext().getString(R.string.src_content_title), 14, Theme.MUTED, true);
        card.addView(secTitle, row(16));
        LinearLayout contRow = new LinearLayout(getContext());
        contRow.setOrientation(LinearLayout.HORIZONTAL);
        tglLive = addToggle(contRow, R.string.nav_live, false);
        tglMovies = addToggle(contRow, R.string.nav_movies, true);
        tglSeries = addToggle(contRow, R.string.nav_series, true);
        tglAdult = addToggle(contRow, R.string.src_allow_adult, true);
        // The +18 exemption is an edit-only choice: hidden on the add-source form.
        if (editIndex == -1) tglAdult.setVisibility(View.GONE);
        android.widget.HorizontalScrollView contSv = new android.widget.HorizontalScrollView(getContext());
        contSv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(contSv);
        contSv.addView(contRow);
        card.addView(contSv, row(10));
        refreshToggles();

        httpWarn = Theme.text(getContext(), getContext().getString(R.string.http_warn), 13, Theme.DANGER, false);
        httpWarn.setVisibility(View.GONE);
        card.addView(httpWarn, row(12));
        android.text.TextWatcher httpWatch = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshHttpWarn(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        };
        url.addTextChangedListener(httpWatch);
        host.addTextChangedListener(httpWatch);
        epg.addTextChangedListener(httpWatch);

        err = Theme.text(getContext(), "", 13, Theme.DANGER, false);
        card.addView(err, row(12));

        resultText = Theme.text(getContext(), "", 13, Theme.ACCENT_SOFT, false);
        resultText.setVisibility(View.GONE);
        card.addView(resultText, row(6));

        TextView test = Theme.pill(getContext(), getContext().getString(R.string.btn_test), false);
        LinearLayout.LayoutParams telp = new LinearLayout.LayoutParams(MATCH, WRAP);
        telp.topMargin = dp(12);
        card.addView(test, telp);
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doTest(); }
        });

        TextView save = Theme.pill(getContext(), getContext().getString(R.string.btn_save), true);
        saveBtn = save;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sp.topMargin = dp(16);
        card.addView(save, sp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
    }

    /** A pill toggle in the content-selection row; marginStart applied except for the first pill. */
    private TextView addToggle(LinearLayout rowLayout, int labelRes, boolean margin) {
        TextView t = Theme.pill(getContext(), getContext().getString(labelRes), false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        if (margin) lp.setMarginStart(dp(10));
        rowLayout.addView(t, lp);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (v == tglLive) fLive = !fLive;
                else if (v == tglMovies) fMovies = !fMovies;
                else if (v == tglSeries) fSeries = !fSeries;
                else fAdult = !fAdult;
                refreshToggles();
            }
        });
        return t;
    }

    private void refreshToggles() {
        if (tglLive == null) return;
        Theme.setPillActive(tglLive, fLive);
        Theme.setPillActive(tglMovies, fMovies);
        Theme.setPillActive(tglSeries, fSeries);
        Theme.setPillActive(tglAdult, fAdult);
    }

    /** Preset chip: fills the URL field (and the name when empty) with an iptv-org playlist. */
    private void addPreset(LinearLayout rowLayout, final int labelRes, final String presetUrl, boolean margin) {
        final TextView t = Theme.pill(getContext(), getContext().getString(labelRes), false);
        t.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        if (margin) lp.setMarginStart(dp(8));
        rowLayout.addView(t, lp);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                url.setText(presetUrl);
                if (name.getText().toString().trim().isEmpty()) {
                    name.setText(getContext().getString(labelRes));
                }
                err.setText("");
            }
        });
    }

    private String typeLabel(int type) {
        switch (type) {
            case Source.XTREAM: return getContext().getString(R.string.source_xtream);
            case Source.STREMIO: return getContext().getString(R.string.source_stremio);
            case Source.STALKER: return getContext().getString(R.string.source_stalker);
            default: return getContext().getString(R.string.source_m3u);
        }
    }

    private void showTypeDropdown() {
        final int[] types = {Source.M3U, Source.XTREAM, Source.STREMIO, Source.STALKER};
        String[] labels = new String[types.length];
        int checked = 0;
        for (int i = 0; i < types.length; i++) {
            labels[i] = typeLabel(types[i]);
            if (types[i] == mode) checked = i;
        }
        new android.app.AlertDialog.Builder(getContext())
                .setTitle(R.string.src_type_label)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    mode = types[which];
                    applyMode();
                    d.dismiss();
                    typeDropdown.requestFocus();
                })
                .show();
    }

    private void applyMode() {
        boolean urlBox = mode == Source.M3U || mode == Source.STREMIO;
        boolean xtBoxVis = mode == Source.XTREAM || mode == Source.STALKER;
        m3uBox.setVisibility(urlBox ? View.VISIBLE : View.GONE);
        if (presetsRow != null) {
            // Play has no preset chips at all, so the (empty) scroller must
            // not reserve a row in the form.
            presetsRow.setVisibility(!Distribution.PLAY && mode == Source.M3U
                    ? View.VISIBLE : View.GONE);
        }
        xtBox.setVisibility(xtBoxVis ? View.VISIBLE : View.GONE);
        if (typeDropdown != null) typeDropdown.setText(
                getContext().getString(R.string.src_type_label) + ": "
                        + typeLabel(mode) + " \u25BE");
        if (mode == Source.STREMIO) url.setHint(R.string.source_stremio_hint);
        else if (mode == Source.M3U) url.setHint(R.string.field_url);
        if (mode == Source.STALKER) {
            host.setHint(R.string.source_stalker_host_hint);
            user.setHint(R.string.source_stalker_mac_hint);
            pass.setVisibility(View.GONE);
        } else {
            host.setHint(R.string.field_host);
            user.setHint(R.string.field_user);
            pass.setVisibility(View.VISIBLE);
        }
        err.setText("");
        refreshHttpWarn();
    }

    /** Honest cleartext warning: shown live while any endpoint field is plain HTTP. */
    private void refreshHttpWarn() {
        if (httpWarn == null) return;
        boolean http = isCleartext(url.getText().toString())
                || isCleartext(host.getText().toString())
                || isCleartext(epg.getText().toString());
        httpWarn.setVisibility(http ? View.VISIBLE : View.GONE);
    }

    private static boolean isCleartext(String v) {
        return v != null && v.trim().toLowerCase(java.util.Locale.ROOT).startsWith("http://");
    }

    private Source buildSourceFromFields() {
        Source s = new Source();
        s.type = mode;
        s.name = name.getText().toString().trim();
        if (mode == Source.M3U || mode == Source.STREMIO) {
            s.url = url.getText().toString().trim();
        } else if (mode == Source.STALKER) {
            s.host = host.getText().toString().trim();
            s.user = user.getText().toString().trim();
            s.pass = "";
        } else {
            s.host = host.getText().toString().trim();
            s.user = user.getText().toString().trim();
            s.pass = pass.getText().toString();
        }
        s.epgUrl = epg.getText().toString().trim();
        s.enabled = editingEnabled;
        s.showLive = fLive; s.showMovies = fMovies; s.showSeries = fSeries; s.allowAdult = fAdult;
        return s;
    }

    /** Reachability/auth probe on-device: reports status without playing any stream. */
    private void doTest() {
        final Source s = buildSourceFromFields();
        if (!s.valid()) {
            err.setText(mode == Source.XTREAM || mode == Source.STALKER ? R.string.err_fields : R.string.err_url);
            return;
        }
        err.setText("");
        resultText.setVisibility(View.VISIBLE);
        resultText.setText(R.string.test_testing);
        new Thread(() -> {
            String report;
            try {
                report = runTest(s);
            } catch (Exception e) {
                report = "\u2717 " + testFailLabel(e);
            }
            final String r = report;
            post(() -> resultText.setText(r));
        }).start();
    }

    private static String testFailLabel(Exception e) {
        String m = e.getMessage();
        if (m != null && m.startsWith("HTTP ")) return m;
        if (m != null && m.contains("auth")) return "auth rejected";
        return e.getClass().getSimpleName();
    }

    private String runTest(Source s) throws Exception {
        Source eff = s;
        if (s.type == Source.M3U) {
            Source d = s.derivedXtream();
            if (d != null) eff = d;
        }
        if (eff.type == Source.XTREAM) {
            String u = eff.xtreamBase() + "/player_api.php?username="
                    + java.net.URLEncoder.encode(eff.user.trim(), "UTF-8") + "&password="
                    + java.net.URLEncoder.encode(eff.pass, "UTF-8") + "&action=get_user_info";
            JSONObject o = new JSONObject(httpGetLimited(u, 1_000_000));
            JSONObject ui = o.optJSONObject("user_info");
            String auth = ui == null ? "" : ui.optString("auth");
            if (!"1".equals(auth)) return "\u2717 Xtream auth rejected (expired or blocked)";
            StringBuilder sb = new StringBuilder("\u2713 Xtream OK");
            long exp = ui.optLong("exp_date");
            if (exp > 0) {
                sb.append(" · expires ")
                        .append(new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                .format(new java.util.Date(exp * 1000L)));
            }
            String cons = ui.optString("active_cons");
            String mx = ui.optString("max_connections");
            if (!mx.isEmpty()) sb.append(" · connections ").append(cons).append("/").append(mx);
            return sb.toString();
        }
        if (s.type == Source.STREMIO) {
            JSONObject man = new JSONObject(httpGetLimited(s.stremioBase() + "/manifest.json", 1_000_000));
            int cats = man.optJSONArray("catalogs") == null ? 0 : man.optJSONArray("catalogs").length();
            JSONObject hints = man.optJSONObject("behaviorHints");
            boolean cfgReq = hints != null && hints.optBoolean("configurationRequired", false);
            // A manifest answering is not a working source (MediaFusion measured
            // 2027-01-01: catalogs [] and empty stream replies). Say so plainly.
            int v = StremioPolicy.verdict(cats, cfgReq, s.stremioBase());
            if (v == StremioPolicy.NEEDS_CONFIG) {
                return getContext().getString(R.string.stremio_needs_config, man.optString("name"));
            }
            if (v == StremioPolicy.STREAM_ONLY) {
                return getContext().getString(R.string.stremio_stream_only, man.optString("name"));
            }
            return "\u2713 Stremio OK · " + man.optString("name") + " · " + cats + " catalogs";
        }
        if (s.type == Source.STALKER) {
            StalkerClient.ping(s);
            return "\u2713 Stalker portal OK (handshake)";
        }
        // Plain M3U: follow redirects and count channels in the stream.
        int channels = countPlaylistChannels(s.playlistUrl());
        return "\u2713 Playlist OK · " + getContext().getString(R.string.count_channels, channels);
    }

    private static String httpGetLimited(String url, int cap) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) != -1) {
                    if (sb.length() + n > cap) break;
                    sb.append(buf, 0, n);
                }
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private static int httpStatusOnly(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        try {
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    private static int countPlaylistChannels(String startUrl) throws Exception {
        String cur = startUrl;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new java.io.IOException("redirect");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new java.io.IOException("HTTP " + code);
            }
            int extinf = 0, urls = 0;
            long bytes = 0;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8), 65536)) {
                String line;
                while ((line = r.readLine()) != null) {
                    bytes += line.length();
                    if (bytes > 200_000_000L) break;
                    String t = line.trim();
                    if (t.startsWith("#EXTINF")) extinf++;
                    else if (t.startsWith("http://") || t.startsWith("https://")) urls++;
                }
            } finally {
                c.disconnect();
            }
            return extinf > 0 ? extinf : urls;
        }
        throw new java.io.IOException("redirects");
    }

    private void save() {
        Source s = buildSourceFromFields();
        if (!s.valid()) {
            err.setText(mode == Source.XTREAM || mode == Source.STALKER ? R.string.err_fields : R.string.err_url);
            return;
        }
        boolean ok = editIndex == -2 ? StoreSources.saveSource(s) : StoreSources.saveSourceAt(s, editIndex, true);
        if (!ok) {
            err.setText(R.string.err_store);
            return;
        }
        Source active = StoreSources.loadSource();
        CatalogSources.refresh(getContext().getApplicationContext(), active != null ? active.playlistUrl() : s.playlistUrl());
        if (onSaved != null) onSaved.run();
    }
}
