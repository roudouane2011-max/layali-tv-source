package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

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
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/** Unified search: movies + series + live channels, Arabic-normalized, with recent searches. */
public class SearchActivity extends LayaliActivity implements Catalog.Listener {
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
    private LinearLayout searchStatus; // spinner + «جارٍ البحث…» row
    private View accountHub;
    private volatile int searchToken; // read by the search thread to abort stale scans
    /** Latest-only: ONE search thread ever. A queued stale query
     *  sees its token superseded and never scans; a running stale
     *  query is cancelled inside every loop via the token probe.
     *  The old code spawned a thread per keystroke-query, so full
     *  catalogue scans piled up concurrently. */
    private final java.util.concurrent.ExecutorService searchExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final int CAP = 300; // stored rows per kind bucket
    private List<Channel> lastMovies = new ArrayList<>();
    private List<Channel> lastSeries = new ArrayList<>();
    private List<Channel> lastLive = new ArrayList<>();
    private static final int REQ_VOICE = 77;
    private String scope = ""; // "movies"/"series" when opened from that page
    private boolean vodLoadTried;
    private boolean seriesLoadTried;
    /** Xtream series results of the last search (identity): their kind()
     *  can read LIVE (no /series/ URL), so opening/art must not trust it. */
    private Set<Channel> xtSeries = Collections.emptySet();
    /** Catalogue generation the last search ran against; a publish
     *  after it (catalogue was still loading) re-runs the query. */
    private long lastSearchGeneration = -1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        String sc = getIntent().getStringExtra("mode");
        if (sc != null) scope = sc;
        // Search must work even when this screen is reached before any
        // catalogue load was kicked off (cold start / deep entry).
        CatalogSources.ensureLoaded(this);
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

    @Override protected void onStart() {
        super.onStart();
        Catalog.setListener(this);
    }

    @Override protected void onStop() {
        Catalog.clearListener(this);
        super.onStop();
    }

    @Override protected void onDestroy() {
        searchToken++; // cancel any running scan inside its loops
        searchExec.shutdownNow();
        super.onDestroy();
    }

    /** Catalogue arrived/changed after the last search ran (it was
     *  still loading, so the query saw an empty or partial list and
     *  showed a permanent "no results"): run the same query again. */
    @Override public void onCatalog(Catalog.State state, String message, int count) {
        if (state != Catalog.State.READY || search == null) return;
        if (Catalog.generation() == lastSearchGeneration) return;
        String q = search.getText().toString().trim();
        if (!q.isEmpty() && !isFinishing()) runSearch(q);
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

        // Instant visible feedback (audit 2026-12-27: search looked
        // dead — no spinner, the start hint stayed up during the
        // scan). Gold spinner + label in the column flow, so partial
        // results below stay visible while later stages still run.
        searchStatus = new LinearLayout(this);
        searchStatus.setOrientation(LinearLayout.HORIZONTAL);
        searchStatus.setGravity(Gravity.CENTER_VERTICAL);
        searchStatus.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        ProgressBar spin = new ProgressBar(this);
        spin.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(Theme.BRAND));
        searchStatus.addView(spin, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView searching = Theme.text(this,
                getString(R.string.search_searching), 14, Theme.BRAND_SOFT, true);
        LinearLayout.LayoutParams sglp = new LinearLayout.LayoutParams(WRAP, WRAP);
        sglp.setMarginStart(dp(8));
        searchStatus.addView(searching, sglp);
        searchStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sslp.topMargin = dp(10);
        col.addView(searchStatus, sslp);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                cancelDelayed(searchTask);
                if (ed.toString().trim().isEmpty()) {
                    searchToken++; // kill any running scan now
                    hideSearching();
                    renderIdle();
                    return;
                }
                // Feedback NOW, on the keystroke — not after the
                // 250ms debounce and not after the slowest stage.
                showSearching();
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
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,
                java.util.Locale.getDefault().getLanguage());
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

    static String normalize(String s) { return SearchPolicy.normalize(s); }

    /**
     * Kick off the Xtream lists this scope needs, WITHOUT blocking the
     * search on the network: the query runs now over what is resident
     * and in SQLite, and re-runs when a list lands. The old code only
     * loaded when BOTH lists were empty and only in movies/series
     * scope, so unified search never saw Xtream titles and series
     * search stayed dead once VOD had loaded.
     */
    private void maybeLoadXtream() {
        if (!XtreamCatalog.hasXtreamSource()) return;
        boolean needVod = ("movies".equals(scope) || scope.isEmpty())
                && !vodLoadTried && XtreamCatalog.vodItems().isEmpty();
        boolean needSeries = ("series".equals(scope) || scope.isEmpty())
                && !seriesLoadTried && XtreamCatalog.seriesItems().isEmpty();
        Runnable again = () -> {
            if (isFinishing() || search == null) return;
            String cur = search.getText().toString().trim();
            if (!cur.isEmpty()) runSearch(cur);
        };
        if (needVod) {
            vodLoadTried = true;
            XtreamCatalog.loadVod(this, again);
        }
        if (needSeries) {
            seriesLoadTried = true;
            XtreamCatalog.loadSeries(this, again);
        }
    }

    /** UI thread only. */
    private void showSearching() {
        if (searchStatus != null) searchStatus.setVisibility(View.VISIBLE);
        if (stateText != null) stateText.setVisibility(View.GONE);
    }

    /** UI thread only. */
    private void hideSearching() {
        if (searchStatus != null) searchStatus.setVisibility(View.GONE);
    }

    /** One finished stage (or the final result) to the screen:
     *  snapshot on the search thread, render on the UI thread, and
     *  only while this query is still the latest. */
    private void publishStage(int token, SearchPolicy.Result res,
                              Set<Channel> xtSer, boolean done) {
        SearchPolicy.Result snap = res.snapshot();
        Set<Channel> xtSnap = Collections.newSetFromMap(new IdentityHashMap<>());
        xtSnap.addAll(xtSer);
        runOnUiThread(() -> {
            if (isFinishing() || token != searchToken) return;
            lastMovies = snap.movies;
            lastSeries = snap.series;
            lastLive = snap.live;
            xtSeries = xtSnap;
            if (done) hideSearching();
            renderResults(snap, done);
        });
    }

    private void runSearch(final String q) {
        final int token = ++searchToken;
        // Drop the pending debounce only when it would re-run this
        // same query; a newer keystroke's debounce must survive a
        // catalogue/Xtream callback re-running an older text.
        if (search != null && q.equals(search.getText().toString().trim()))
            cancelDelayed(searchTask);
        if (q.isEmpty()) {
            runOnUiThread(() -> {
                if (token != searchToken) return;
                hideSearching();
                renderIdle();
            });
            return;
        }
        runOnUiThread(this::showSearching);
        lastSearchGeneration = Catalog.generation();
        maybeLoadXtream();
        final String scopeF = scope;
        try {
            searchExec.execute(() -> {
                // Queued behind a newer query: never scan at all.
                if (token != searchToken) return;
                SearchPolicy.Result res = new SearchPolicy.Result();
                Set<Channel> xtSer = Collections.newSetFromMap(new IdentityHashMap<>());
                try {
                    collectResults(q, scopeF, token, res, xtSer);
                } catch (Throwable t) {
                    // Never die silently with stale results on screen.
                    Guard.log(Level.WARN, "search", "search failed: "
                            + t.getClass().getSimpleName());
                }
                if (token == searchToken) publishStage(token, res, xtSer, true);
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // Screen destroyed while a catalogue callback re-ran us.
            Guard.ignored("search", ignored);
        }
    }

    /**
     * One query over EVERY catalogue, deduped into res, published
     * stage by stage so the fast resident results are on screen
     * while SQLite/Xtream still scan (the old code rendered once at
     * the end: the fastest stage was hostage to the slowest).
     * Latest-only: the token probe is checked inside every loop, and
     * every stage stops early once all in-scope buckets hit the cap.
     * Background thread only.
     */
    private void collectResults(String q, String scopeF, int token,
                                SearchPolicy.Result res, Set<Channel> xtSer) {
        final String qn = SearchPolicy.normalize(q);
        final Set<String> adultAllowed = CatalogAlternatives.adultAllowedLabels();
        boolean adultOn = CatalogAlternatives.adultFilterEnabled();
        final boolean hideBad = StoreSettings.hideUnavailable();
        final SearchPolicy.Cancelled cancelled = () -> token != searchToken;

        // 1) Resident representatives (already publish-gated) — fast.
        for (Channel c : Catalog.get().all()) {
            if (cancelled.cancelled()) return;
            if (res.full(scopeF, CAP)) { res.truncated = true; break; }
            if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
            if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) continue;
            if (SearchPolicy.matches(c, qn)) res.add(c, -1, scopeF, CAP);
        }
        if (cancelled.cancelled()) return;
        publishStage(token, res, xtSer, false);
        if (res.full(scopeF, CAP)) { res.truncated = true; return; }

        // 2) Full SQLite catalogue. DB rows are ungated, so the same
        // display gates the publish pass applies are re-applied here:
        // orphan/disabled sources, per-source kind selection,
        // disconnected sources, adult filter, stream health.
        try {
            CatalogDb d = Catalog.db();
            if (d != null) {
                Map<String, Source> byLabel = new HashMap<>();
                try {
                    for (Source src : StoreSources.loadSources())
                        if (src.enabled) byLabel.put(CatalogSources.sourceLabel(src), src);
                } catch (Throwable ignored) { Guard.ignored("search", ignored); }
                Set<String> enabledLabels = new HashSet<>(byLabel.keySet());
                if (StoreSettings.freeCatalogOn()) {
                    enabledLabels.add(FreeCatalog.TV_LABEL);
                    enabledLabels.add(FreeCatalog.NATURE_LABEL);
                    enabledLabels.add(FreeCatalog.OUTDOOR_LABEL);
                    enabledLabels.add(FreeCatalog.RADIO_LABEL);
                }
                boolean sourcesUnreadable = Store.sourcesUnreadable();
                Map<String, Boolean> disconnected = hideBad
                        ? CatalogHealth.disconnectedLabels()
                        : Collections.emptyMap();
                // Mid-scan publish, throttled: a long DB scan still
                // grows the rails instead of one silent wait.
                final long[] lastPublish = {System.currentTimeMillis()};
                final int[] lastTotal = {res.total()};
                d.searchChannels(qn, c -> {
                    if (cancelled.cancelled()) return false; // stale: stop scan
                    if (!CatalogDb.labelPublishable(c.sourceName, enabledLabels,
                            sourcesUnreadable)) return true;
                    Source src = byLabel.get(c.sourceName);
                    if (src != null) {
                        int kind = c.kind();
                        if (kind == Channel.KIND_MOVIE && !src.showMovies) return true;
                        if (kind == Channel.KIND_SERIES && !src.showSeries) return true;
                        if (kind == Channel.KIND_LIVE && !src.showLive) return true;
                    }
                    if (disconnected.containsKey(c.sourceName)) return true;
                    if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) return true;
                    if (hideBad && CatalogHealth.healthStateFor(c.url) >= 2) return true;
                    res.add(c, -1, scopeF, CAP);
                    if (res.full(scopeF, CAP)) {
                        res.truncated = true;
                        return false; // cap reached: stop the SQL scan
                    }
                    long now = System.currentTimeMillis();
                    if (res.total() > lastTotal[0]
                            && now - lastPublish[0] >= 400) {
                        lastPublish[0] = now;
                        lastTotal[0] = res.total();
                        publishStage(token, res, xtSer, false);
                    }
                    return true;
                }, cancelled);
            }
        } catch (Throwable t) {
            Guard.log(Level.WARN, "search", "db search failed: "
                    + t.getClass().getSimpleName());
        }
        if (cancelled.cancelled()) return;
        publishStage(token, res, xtSer, false);
        if (res.full(scopeF, CAP)) { res.truncated = true; return; }

        // 3) Xtream VOD + series, honouring the source's own selection.
        Source xs = XtreamCatalog.resolveSource();
        String xsLabel = xs == null ? "" : CatalogSources.sourceLabel(xs);
        if (("movies".equals(scopeF) || scopeF.isEmpty())
                && (xs == null || xs.showMovies)) {
            HashMap<String, String> cats = new HashMap<>();
            for (XtreamCatalog.Category cat : XtreamCatalog.vodCategories())
                cats.put(cat.id, cat.name);
            String prefix = XtreamCatalog.moviePrefix(xs);
            for (XtreamCatalog.VodItem it : XtreamCatalog.vodItems()) {
                if (cancelled.cancelled()) return;
                if (res.full(scopeF, CAP)) { res.truncated = true; break; }
                String g = cats.get(it.categoryId);
                if (Channel.looksLive(it.name, g == null ? "" : g)) continue;
                if (!SearchPolicy.matches(it.name, g, qn)) continue;
                String url = prefix.isEmpty() ? ""
                        : prefix + it.id + "." + XtreamCatalog.extOrMp4(it.ext);
                Channel c = new Channel(it.name, url, g == null ? "" : g,
                        it.icon == null ? "" : it.icon, "", "", "", it.id, xsLabel,
                        it.rating == null ? "" : it.rating);
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                res.add(c, Channel.KIND_MOVIE, scopeF, CAP);
            }
            if (cancelled.cancelled()) return;
            publishStage(token, res, xtSer, false);
            if (res.full(scopeF, CAP)) { res.truncated = true; return; }
        }
        if (("series".equals(scopeF) || scopeF.isEmpty())
                && (xs == null || xs.showSeries)) {
            HashMap<String, String> cats = new HashMap<>();
            for (XtreamCatalog.Category cat : XtreamCatalog.seriesCategories())
                cats.put(cat.id, cat.name);
            for (XtreamCatalog.SeriesItem it : XtreamCatalog.seriesItems()) {
                if (cancelled.cancelled()) return;
                if (res.full(scopeF, CAP)) { res.truncated = true; break; }
                String g = cats.get(it.categoryId);
                if (!SearchPolicy.matches(it.name, g, qn)) continue;
                Channel c = new Channel(it.name, "", g == null ? "" : g,
                        it.cover == null ? "" : it.cover, "", "", "", it.id, xsLabel,
                        it.rating == null ? "" : it.rating);
                if (CatalogAlternatives.isAdultBlocked(c, adultAllowed, adultOn)) continue;
                if (res.add(c, Channel.KIND_SERIES, scopeF, CAP)) xtSer.add(c);
            }
        }
    }

    // ------------------------------------------------------------------ rendering

    private void renderIdle() {
        hideSearching();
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
            TextView clear = Theme.pill(this, getString(R.string.search_clear_history), false);
            clear.setTextSize(13);
            clear.setOnClickListener(v -> {
                StoreSession.putAccountPref(RECENT_KEY, "");
                renderIdle();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(WRAP, WRAP);
            clp.setMarginStart(dp(8));
            row.addView(clear, clp);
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

    private void renderResults(SearchPolicy.Result res, boolean done) {
        resultsBox.removeAllViews();
        boolean any = res.total() > 0;
        if (!any && !done) {
            // Still scanning later stages: the «جارٍ البحث…» row is
            // the feedback; never flash "no results" mid-search.
            stateText.setVisibility(View.GONE);
            return;
        }
        stateText.setVisibility(any ? View.GONE : View.VISIBLE);
        if (!any) {
            stateText.setText(R.string.state_no_results);
            return;
        }
        // Counts are exact unless the scan stopped at the cap, when
        // they are a lower bound and carry '+'.
        String plus = res.truncated ? "+" : "";
        if (!"series".equals(scope) && !lastMovies.isEmpty()) addRail(getString(R.string.mode_movies), lastMovies, res.counts[Channel.KIND_MOVIE], plus, false, "movies");
        if (!"movies".equals(scope) && !lastSeries.isEmpty()) addRail(getString(R.string.mode_series), lastSeries, res.counts[Channel.KIND_SERIES], plus, false, "series");
        if (scope.isEmpty() && !lastLive.isEmpty()) addRail(getString(R.string.nav_live), lastLive, res.counts[Channel.KIND_LIVE], plus, true, "live");
    }

    private LinearLayout addSectionTitle(String title, int count) {
        return addSectionTitle(title, count, "");
    }

    private LinearLayout addSectionTitle(String title, int count, String plus) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Theme.text(this, title, 18, Theme.TEXT, true);
        head.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (count >= 0) {
            TextView c = Theme.text(this, count + plus, 12, Theme.MUTED, false);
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
        addRail(title, items, count, "", liveRail, browseMode);
    }

    private void addRail(String title, final List<Channel> items, int count, String plus, final boolean liveRail, final String browseMode) {
        LinearLayout head = addSectionTitle(title, count, plus);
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
            boolean live = c.kind() == Channel.KIND_LIVE && !xtSeries.contains(c);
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
        if (xtSeries.contains(c)) {
            // Xtream series: episodes live behind SeriesDetail, exactly
            // like Browse opens them (kind() alone would read LIVE).
            Intent i = new Intent(this, SeriesDetailActivity.class);
            i.putExtra("seriesId", c.epgId);
            i.putExtra("name", c.name);
            i.putExtra("cover", c.logo);
            i.putExtra("stremio", false);
            startActivity(i);
            return;
        }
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
        GradientDrawable bg = Theme.rounded(this, DesignTokens.COLOR_0012071F, 16);
        card.setBackground(bg);
        Theme.focusFx(card, bg);
        PosterPlate plate = new PosterPlate(this);
        ChannelArt art = new ChannelArt(this, 14, 140, 210);
        if (c.kind() == Channel.KIND_SERIES || xtSeries.contains(c)) art.setFillCrop(true);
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
        GradientDrawable bg = Theme.rounded(this, DesignTokens.COLOR_0012071F, 16);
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
