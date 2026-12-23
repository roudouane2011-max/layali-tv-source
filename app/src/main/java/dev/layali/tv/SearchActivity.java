package dev.layali.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Unified search: movies + series + live channels, Arabic-normalized, with recent searches. */
public class SearchActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String RECENT_KEY = "search_recent";

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable searchTask = new Runnable() {
        @Override public void run() { runSearch(search.getText().toString().trim()); }
    };

    private EditText search;
    private LinearLayout resultsBox;
    private TextView stateText;
    private View accountHub;
    private int searchToken;
    private List<Channel> lastMovies = new ArrayList<>();
    private List<Channel> lastSeries = new ArrayList<>();
    private List<Channel> lastLive = new ArrayList<>();
    private static final int REQ_VOICE = 77;
    private String scope = ""; // "movies"/"series" when opened from that page
    private boolean xtLoadTried;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        String sc = getIntent().getStringExtra("mode");
        if (sc != null) scope = sc;
        setContentView(build());
        renderIdle();
        // Owner order 2026-12-15: no Arabic on-screen keyboard. The system
        // keyboard / remote input handles typing on TV and phone alike;
        // the voice button stays.
        search.post(() -> {
            search.requestFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    @Override protected void onResume() {
        super.onResume();
        AppNav.refreshAccountHub(accountHub);
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        boolean tv = UiAdaptive.isTV(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(tv ? Theme.safePad(this) : dp(18), dp(tv ? 30 : 14), tv ? Theme.safePad(this) : dp(18), 0);
        root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        TextView back = Theme.pill(this, "\u2039", false);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        search = Theme.field(this, getString("movies".equals(scope) ? R.string.search_movies
                : "series".equals(scope) ? R.string.search_series : R.string.search_hint), Theme.INPUT_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        slp.setMarginStart(dp(10));
        bar.addView(search, slp);
        if (!tv) {
            bar.removeView(search);
            bar.removeView(back);
            accountHub = AppNav.accountHub(this);
            bar.addView(accountHub, new LinearLayout.LayoutParams(WRAP, WRAP));
            LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0, WRAP, 1f);
            slp2.setMarginStart(dp(10));
            bar.addView(search, slp2);
            bar.addView(back);
        } else {
            // TV: R/search live in the top bar; field + voice stay here.
            bar.removeView(back);
        }
        col.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Voice search only; typing is the system keyboard (owner order).
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        TextView mic = Theme.brandPill(this, "\ud83c\udf99 " + getString(R.string.search_voice), false);
        mic.setOnClickListener(v -> startVoice());
        tools.addView(mic);
        LinearLayout.LayoutParams toolp = new LinearLayout.LayoutParams(MATCH, WRAP);
        toolp.topMargin = dp(10);
        col.addView(tools, toolp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                cancelDelayed(searchTask);
                postDelayed(searchTask, 250);
            }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = search.getText().toString().trim();
                saveRecent(q);
                cancelDelayed(searchTask);
                runSearch(q);
                InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                return true;
            }
            return false;
        });

        ScrollView sv = new ScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(sv);
        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        resultsBox.setPadding(0, dp(6), 0, dp(28));
        sv.addView(resultsBox, new ViewGroup.LayoutParams(MATCH, WRAP));
        col.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        stateText = Theme.text(this, "", 15, Theme.MUTED, false);
        stateText.setGravity(Gravity.CENTER);
        stateText.setVisibility(View.GONE);
        root.addView(stateText, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        return AppNav.wrap(this, root, "search");
    }

    private void startVoice() {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar");
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,
                getString(R.string.search_voice));
        if (i.resolveActivity(getPackageManager()) == null) {
            Toast.makeText(this, R.string.search_voice_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            Toast.makeText(this, R.string.search_voice_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE && res == RESULT_OK && data != null) {
            java.util.ArrayList<String> heard = data.getStringArrayListExtra(
                    android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                search.setText(heard.get(0));
                search.setSelection(heard.get(0).length());
                runSearch(heard.get(0).trim());
            }
        }
    }

    // ------------------------------------------------------------------ search core

    /** Arabic-aware normalization: diacritics/tatweel removed, letter variants folded. */
    static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u0640' || c == '\u0670' || (c >= '\u064B' && c <= '\u0652')) continue;
            switch (c) {
                case '\u0625': case '\u0623': case '\u0622': c = '\u0627'; break;
                case '\u0629': c = '\u0647'; break;
                case '\u0649': c = '\u064A'; break;
                case '\u0624': c = '\u0648'; break;
                case '\u0626': c = '\u064A'; break;
                default: break;
            }
            sb.append(c);
        }
        return sb.toString().toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    private static boolean hasArabic(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u0600' && c <= '\u06FF') return true;
        }
        return false;
    }

    private void runSearch(final String q) {
        final int token = ++searchToken;
        if (q.isEmpty()) {
            renderIdle();
            return;
        }
        if (("movies".equals(scope) || "series".equals(scope)) && !xtLoadTried
                && XtreamCatalog.hasXtreamSource()
                && XtreamCatalog.vodItems().isEmpty() && XtreamCatalog.seriesItems().isEmpty()) {
            xtLoadTried = true;
            stateText.setText(R.string.state_loading);
            stateText.setVisibility(View.VISIBLE);
            Runnable again = () -> { if (!isFinishing()) runSearch(q); };
            if ("movies".equals(scope)) XtreamCatalog.loadVod(this, again);
            else XtreamCatalog.loadSeries(this, again);
            return;
        }
        final String qn = normalize(q);
        final java.util.Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
        final boolean hideBad = StoreSettings.hideUnavailable();
        new Thread(() -> {
            ArrayList<Channel> movies = new ArrayList<>();
            ArrayList<Channel> series = new ArrayList<>();
            ArrayList<Channel> live = new ArrayList<>();
            int mCount = 0, sCount = 0, lCount = 0;
            for (Channel c : Catalog.get().all()) {
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed)) continue;
                if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
                boolean match;
                if (hasArabic(qn)) {
                    match = normalize(c.name).contains(qn) || normalize(c.group).contains(qn);
                } else {
                    // Fast path: Latin names need no normalization pass over the whole catalogue.
                    match = c.lname.contains(qn) || c.group.toLowerCase(Locale.ROOT).contains(qn);
                }
                if (!match) continue;
                int kind = c.kind();
                if ("movies".equals(scope) && kind != Channel.KIND_MOVIE) continue;
                if ("series".equals(scope) && kind != Channel.KIND_SERIES) continue;
                if (kind == Channel.KIND_MOVIE) {
                    mCount++;
                    if (movies.size() < 300) movies.add(c);
                } else if (kind == Channel.KIND_SERIES) {
                    sCount++;
                    if (series.size() < 300) series.add(c);
                } else {
                    lCount++;
                    if (live.size() < 300) live.add(c);
                }
            }
            // Xtream VOD/series live outside Catalog.all(): search them too,
            // so Movies search is a real movies search.
            if ("movies".equals(scope) || scope.isEmpty()) {
                java.util.HashMap<String, String> cats = new java.util.HashMap<>();
                for (XtreamCatalog.Category cat : XtreamCatalog.vodCategories()) cats.put(cat.id, cat.name);
                Source xs = XtreamCatalog.resolveSource();
                String prefix = XtreamCatalog.moviePrefix(xs);
                for (XtreamCatalog.VodItem it : XtreamCatalog.vodItems()) {
                    String g = cats.get(it.categoryId);
                    if (Channel.looksLive(it.name, g == null ? "" : g)) continue;
                    boolean match = hasArabic(qn)
                            ? normalize(it.name).contains(qn)
                            : it.name.toLowerCase(Locale.ROOT).contains(qn);
                    if (!match) continue;
                    mCount++;
                    if (movies.size() < 300) {
                        String url = prefix.isEmpty() ? "" : prefix + it.id + "." + XtreamCatalog.extOrMp4(it.ext);
                        movies.add(new Channel(it.name, url, g == null ? "" : g,
                                it.icon == null ? "" : it.icon, "", "", "", it.id, "",
                                it.rating == null ? "" : it.rating));
                    }
                }
            }
            final int[] counts = {mCount, sCount, lCount};
            runOnUiThread(() -> {
                if (isFinishing() || token != searchToken) return;
                lastMovies = movies;
                lastSeries = series;
                lastLive = live;
                renderResults(counts);
            });
        }).start();
    }

    // ------------------------------------------------------------------ rendering

    private void renderIdle() {
        resultsBox.removeAllViews();
        boolean tv = UiAdaptive.isTV(this);
        List<String> recents = loadRecents();
        if (!recents.isEmpty()) {
            addSectionTitle(getString(R.string.search_recent), -1);
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            Theme.clipToBounds(hsv);
            hsv.setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(true);
            for (final String r : recents) {
                TextView chip = Theme.pill(this, r, false);
                chip.setTextSize(13);
                chip.setOnClickListener(v -> {
                    search.setText(r);
                    search.setSelection(r.length());
                    saveRecent(r);
                    runSearch(r);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
                lp.setMarginStart(dp(8));
                row.addView(chip, lp);
            }
            hsv.addView(row);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(MATCH, WRAP);
            hl.topMargin = dp(10);
            resultsBox.addView(hsv, hl);
        }
        // Favourites shortcut rail (mixed kinds, newest catalogue order first).
        ArrayList<Channel> favs = new ArrayList<>();
        for (Channel c : Catalog.get().all()) {
            if ("movies".equals(scope) && c.kind() != Channel.KIND_MOVIE) continue;
            if ("series".equals(scope) && c.kind() != Channel.KIND_SERIES) continue;
            if (StoreFavourites.isFav(c)) favs.add(c);
            if (favs.size() >= 24) break;
        }
        if (!favs.isEmpty()) {
            addRail(getString(R.string.mode_fav), favs, -1, true, "fav");
        }
        boolean empty = recents.isEmpty() && favs.isEmpty();
        stateText.setText(R.string.search_start_hint);
        stateText.setVisibility(empty ? View.VISIBLE : View.GONE);
        h.post(() -> { if (tv) { /* keep focus in field */ } });
    }

    private void renderResults(int[] counts) {
        resultsBox.removeAllViews();
        boolean any = counts[0] + counts[1] + counts[2] > 0;
        stateText.setVisibility(any ? View.GONE : View.VISIBLE);
        if (!any) {
            stateText.setText(R.string.state_no_results);
            return;
        }
        if (!"series".equals(scope) && !lastMovies.isEmpty()) addRail(getString(R.string.mode_movies), lastMovies, counts[0], false, "movies");
        if (!"movies".equals(scope) && !lastSeries.isEmpty()) addRail(getString(R.string.mode_series), lastSeries, counts[1], false, "series");
        if (scope.isEmpty() && !lastLive.isEmpty()) addRail(getString(R.string.nav_live), lastLive, counts[2], true, "live");
    }

    private LinearLayout addSectionTitle(String title, int count) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Theme.text(this, title, 18, Theme.TEXT, true);
        head.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (count >= 0) {
            TextView c = Theme.text(this, String.valueOf(count), 12, Theme.MUTED, false);
            head.addView(c);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(20);
        resultsBox.addView(head, lp);
        return head;
    }

    /** "See all" for a capped rail: opens the full filtered browse/live grid for this query. */
    private void openSeeAll(String browseMode) {
        String q = search == null ? "" : search.getText().toString();
        Intent i;
        if ("live".equals(browseMode)) {
            i = new Intent(this, LiveActivity.class);
        } else {
            i = new Intent(this, BrowseActivity.class);
            i.putExtra("mode", browseMode);
        }
        i.putExtra("query", q);
        startActivity(i);
    }

    private void addRail(String title, final List<Channel> items, int count, final boolean liveRail, final String browseMode) {
        LinearLayout head = addSectionTitle(title, count);
        if (items.size() > 12) {
            TextView seeAll = Theme.text(this, getString(R.string.see_all) + " \u203A", 13, Theme.BRAND_SOFT, true);
            seeAll.setFocusable(true);
            seeAll.setClickable(true);
            seeAll.setPadding(dp(12), dp(8), dp(12), dp(8));
            seeAll.setOnClickListener(v -> openSeeAll(browseMode));
            head.addView(seeAll);
        }
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        Theme.clipToBounds(hsv);
        hsv.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(true);
        hsv.addView(row);
        int limit = Math.min(12, items.size());
        for (int i = 0; i < limit; i++) {
            final Channel c = items.get(i);
            final int idx = i;
            boolean live = c.kind() == Channel.KIND_LIVE;
            View card = live ? liveCard(c) : vodCard(c);
            card.setOnClickListener(v -> openResult(c, idx, items, liveRail));
            card.setOnLongClickListener(v -> {
                boolean now = StoreFavourites.toggleFav(c);
                Toast.makeText(SearchActivity.this,
                        now ? R.string.fav_on : R.string.fav_off, Toast.LENGTH_SHORT).show();
                return true;
            });
            row.addView(card);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(10);
        resultsBox.addView(hsv, lp);
    }

    private void openResult(Channel c, int idx, List<Channel> section, boolean liveRail) {
        String q = search.getText().toString().trim();
        if (!q.isEmpty()) saveRecent(q);
        if (c.kind() == Channel.KIND_LIVE) {
            Catalog.get().setPlaylist(new ArrayList<>(section));
            Intent i = new Intent(this, PlayerActivity.class);
            i.putExtra("pos", idx);
            startActivity(i);
            return;
        }
        if (c.kind() == Channel.KIND_SERIES && c.url != null && c.url.startsWith("stremio://series/")) {
            Intent i = new Intent(this, SeriesDetailActivity.class);
            i.putExtra("seriesId", c.epgId);
            i.putExtra("name", c.name);
            i.putExtra("cover", c.logo);
            i.putExtra("stremio", true);
            startActivity(i);
            return;
        }
        Catalog.get().setPlaylist(new ArrayList<>(section));
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra("pos", idx);
        startActivity(i);
    }

    private View vodCard(final Channel c) {
        boolean tv = UiAdaptive.isTV(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        GradientDrawable bg = Theme.rounded(this, 0x00000000, 16);
        card.setBackground(bg);
        Theme.focusFx(card, bg);
        PosterPlate plate = new PosterPlate(this);
        ChannelArt art = new ChannelArt(this, 14, 140, 210);
        if (c.kind() == Channel.KIND_SERIES) art.setFillCrop(true);
        else art.setFill(true);
        plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
        art.bind(c);
        card.addView(plate, new LinearLayout.LayoutParams(dp(tv ? 150 : 116), WRAP));
        TextView nm = Theme.text(this, c.name, 12, Theme.TEXT, true);
        nm.setMaxLines(2);
        nm.setMinLines(2);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.setMargins(dp(3), dp(8), dp(3), 0);
        // No title under the poster (owner 2026-12-17).
        String sub = Theme.qualityBadge(c.name);
        if (sub.isEmpty()) sub = c.group;
        if (sub != null && !sub.isEmpty()) {
            TextView st = Theme.text(this, sub, 10, Theme.MUTED, false);
            st.setMaxLines(1);
            st.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
            slp.setMargins(dp(3), dp(2), dp(3), 0);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(10));
        card.setLayoutParams(lp);
        return card;
    }

    private View liveCard(final Channel c) {
        boolean tv = UiAdaptive.isTV(this);
        int w = tv ? 210 : 172;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        GradientDrawable bg = Theme.rounded(this, 0x00000000, 16);
        card.setBackground(bg);
        Theme.focusFx(card, bg);
        FrameLayout plate = new FrameLayout(this);
        ChannelArt art = new ChannelArt(this, 14, 320, 180);
        art.setFillCrop(true);
        plate.addView(art, new FrameLayout.LayoutParams(MATCH, MATCH));
        art.bind(c);
        card.addView(plate, new LinearLayout.LayoutParams(dp(w), dp(Math.round(w * 0.5625f))));
        TextView nm = Theme.text(this, c.name, 12, Theme.TEXT, true);
        nm.setMaxLines(1);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.setMargins(dp(3), dp(8), dp(3), 0);
        // No title under the poster (owner 2026-12-17).
        String sub = Theme.qualityBadge(c.name);
        if (sub.isEmpty()) sub = c.group;
        if (sub != null && !sub.isEmpty()) {
            TextView st = Theme.text(this, sub, 10, Theme.MUTED, false);
            st.setMaxLines(1);
            st.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
            slp.setMargins(dp(3), dp(2), dp(3), 0);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(10));
        card.setLayoutParams(lp);
        return card;
    }

    // ------------------------------------------------------------------ recents

    private List<String> loadRecents() {
        ArrayList<String> out = new ArrayList<>();
        String raw = StoreSession.accountPref(RECENT_KEY);
        if (raw != null && !raw.isEmpty()) {
            for (String s : raw.split("\u0001")) if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private void saveRecent(String q) {
        if (q == null) return;
        String trimmed = q.trim();
        if (trimmed.isEmpty()) return;
        List<String> recents = loadRecents();
        for (int i = recents.size() - 1; i >= 0; i--) {
            if (recents.get(i).equalsIgnoreCase(trimmed)) recents.remove(i);
        }
        recents.add(0, trimmed);
        while (recents.size() > 8) recents.remove(recents.size() - 1);
        StoreSession.putAccountPref(RECENT_KEY, TextUtils.join("\u0001", recents));
    }
}
