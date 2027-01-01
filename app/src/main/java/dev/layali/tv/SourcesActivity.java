package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Source list (RecyclerView): switch active, edit, delete, add, bulk-import.
 *  Long-press a card to drag-reorder it (failover priority); the remote does the
 *  same with a held OK grab + arrows. Credentials stay encrypted (see Store). */
public class SourcesActivity extends LayaliActivity implements Catalog.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private RecyclerView sourceList;
    private boolean sourcesFocusedOnce;
    private boolean failAlertShown;
    private SourceAdapter sourceAdapter;
    private ItemTouchHelper touchHelper;
    private TextView emptyText, summaryText;
    private EditText searchField;
    private android.widget.ProgressBar catalogProgress;
    private View accountHub;
    private SourceFormView form;
    private LinearLayout undoBar;
    private View leftPane, rightPane;
    private boolean phoneFormOpen;
    private java.util.List<Source> undoSnapshot;
    private int undoActive = -1;
    private String query = "";
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable searchTask = new Runnable() {
        @Override public void run() { refresh(); }
    };
    private final List<Source> allSources = new ArrayList<>();
    private final List<Source> visibleSources = new ArrayList<>();
    private boolean dirtyOrder;
    private int keyDragPos = -1;
    private int lastListPos = 0; // remote return point list<->form/search
    private SourceAdapter.VH pendingGrabHolder;
    private final Runnable longPressTask = new Runnable() {
        @Override public void run() {
            if (pendingGrabHolder != null && pendingGrabHolder.itemView.hasFocus()) {
                int p = pendingGrabHolder.getBindingAdapterPosition();
                if (p >= 0 && p < visibleSources.size()) {
                    pendingGrabHolder.itemView.performHapticFeedback(
                            HapticFeedbackConstants.LONG_PRESS);
                    showActions(allSources.indexOf(visibleSources.get(p)));
                }
            }
            pendingGrabHolder = null;
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
    }

    @Override protected void onResume() {
        super.onResume();
        AppNav.refreshAccountHub(accountHub);
        refresh();
        if (!sourcesFocusedOnce && UiAdaptive.isTV(this) && sourceList != null) {
            sourcesFocusedOnce = true;
            sourceList.post(new Runnable() {
                @Override public void run() {
                    RecyclerView.ViewHolder vh = sourceList.findViewHolderForAdapterPosition(0);
                    if (vh != null) vh.itemView.requestFocus();
                }
            });
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Catalog.get().setListener(this);
    }

    @Override protected void onStop() {
        super.onStop();
        Catalog.get().clearListener(this);
    }

    @Override public void onCatalog(Catalog.State s, String msg, int count) {
        if (s == Catalog.State.LOADING) {
            if (catalogProgress != null) catalogProgress.setVisibility(View.VISIBLE);
        } else if (s == Catalog.State.READY || s == Catalog.State.ERROR) {
            if (catalogProgress != null) catalogProgress.setVisibility(View.GONE);
            if (s == Catalog.State.READY) refresh(); // per-source counts just became available
        }
    }

    private String typeLetter(Source s) {
        switch (s.type) {
            case Source.XTREAM: return "X";
            case Source.STREMIO: return "S";
            case Source.REMOVED_TYPE_3: return "?";
            case Source.STALKER: return "K";
            default: return "M";
        }
    }

    /** "Xtream · 144,408 channels · 11,781 movies · Expires 2027-01-01 · 14:32" */
    private String statsLine(Source s) {
        StringBuilder sb = new StringBuilder(typeLabel(s));
        if (!s.enabled) {
            sb.append(" \u00B7 ").append(displayHost(s));
            return sb.toString();
        }
        int[] st = CatalogHealth.sourceStatsFor(s);
        if (st != null) {
            sb.append(" \u00B7 ").append(getString(R.string.count_channels, st[0]));
            if (st[1] > 0) {
                sb.append(" \u00B7 ").append(java.text.NumberFormat.getInstance().format(st[1]))
                        .append(" ").append(getString(R.string.nav_movies));
            }
            if (st[2] > 0) {
                sb.append(" \u00B7 ").append(java.text.NumberFormat.getInstance().format(st[2]))
                        .append(" ").append(getString(R.string.nav_series));
            }
        } else {
            sb.append(" \u00B7 ").append(displayHost(s));
        }
        StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
        if (ss != null && ss.expMs > 0) {
            sb.append(" \u00B7 ").append(getString(R.string.src_expires,
                    new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ss.expMs))));
        }
        if (ss != null && ss.lastOk > 0) {
            sb.append(" \u00B7 ").append(PlayerFormats.timeFmt(ss.lastOk));
        }
        return sb.toString();
    }

    /** Ring color by persisted status (mirrors statusPill, incl. import-probe busy). */
    private int statusRingColor(Source s) {
        if (!s.enabled) return DesignTokens.COLOR_FF160926;
        StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
        if (ss == null || ss.state == 0) return DesignTokens.COLOR_FF160926;
        if (ss.state == 1 && ss.error != null && ss.error.contains("in_use")) return DesignTokens.COLOR_FFF59E0B;
        if (ss.state == 1) return DesignTokens.COLOR_FF22C55E;
        return DesignTokens.COLOR_FFEF4444;
    }

    /** Colored status pill: Connected (green) / Busy (amber) / Disconnected / Expired (red) / Disabled·Unknown (grey). */
    private TextView statusPill(Source s) {
        TextView t = Theme.pill(this, "", false);
        t.setTextSize(11);
        configureStatusPill(t, s);
        return t;
    }

    private void configureStatusPill(TextView t, Source s) {
        StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
        int res;
        int bg;
        int fg = Color.WHITE;
        if (!s.enabled) {
            res = R.string.status_disabled; bg = DesignTokens.COLOR_FF170A29;
        } else if (ss == null || ss.state == 0) {
            res = R.string.status_unknown; bg = DesignTokens.COLOR_FF170A29;
        } else if (ss.state == 3) {
            res = R.string.status_expired; bg = DesignTokens.COLOR_FF7F1D1D; fg = Theme.MUTED_ALERT;
        } else if (ss.state == 2) {
            res = R.string.status_disconnected; bg = DesignTokens.COLOR_FF7F1D1D; fg = Theme.MUTED_ALERT;
        } else if (ss.state == 1 && ss.fails >= 3) {
            // v1.151 honest: playlist answered but playback keeps
            // failing - never shown as connected.
            res = R.string.status_disconnected; bg = DesignTokens.COLOR_FF7F1D1D; fg = Theme.MUTED_ALERT;
        } else if (ss.state == 1 && ss.error != null && ss.error.contains("in_use")) {
            res = R.string.st_in_use; bg = DesignTokens.COLOR_FFD8C7F2; fg = DesignTokens.COLOR_FFF59E0B;
        } else {
            res = R.string.status_connected; bg = DesignTokens.COLOR_FF14532D; fg = DesignTokens.COLOR_FF86EFAC;
        }
        t.setText(getString(res));
        t.setTextColor(fg);
        Object tag = t.getTag();
        if (tag instanceof GradientDrawable) ((GradientDrawable) tag).setColor(bg);
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        // Merged sources page (owner 2026-12-16): ONE page, TV two
        // columns on the single background — list (55%) + add/edit
        // form always visible (45%). No cards/discs/backgrounds.
        boolean tv = UiAdaptive.isTV(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(tv ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        Theme.applyBackground(root);
        root.setPadding(dp(tv ? 28 : 16), dp(16), dp(tv ? 28 : 16), dp(12));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView backTop = Theme.pill(this, UiAdaptive.isRtl(this) ? "\u203a" : "\u2039", false);
        backTop.setOnClickListener(v -> finish());
        topRow.addView(backTop);
        TextView title = Theme.text(this, getString(R.string.sources_title), 22, Theme.GOLD, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.setMarginStart(dp(10));
        topRow.addView(title, tlp);
        TextView importBtn = Theme.pill(this, "+" + getString(R.string.import_choose_file), false);
        importBtn.setOnClickListener(v ->
                startActivity(new Intent(SourcesActivity.this, ImportSourcesActivity.class)));
        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        if (tv) topRow.addView(importBtn); else actionsRow.addView(importBtn);
        TextView syncBtn = Theme.pill(this, getString(R.string.sb_sync_now), false);
        syncBtn.setOnClickListener(v -> {
            if (!SbSync.signedIn()) {
                startActivity(new Intent(SourcesActivity.this, AccountActivity.class));
                return;
            }
            SbSync.syncNow((ok, msg) -> {
                Toast.makeText(SourcesActivity.this, SbMessages.describe(SourcesActivity.this, msg), Toast.LENGTH_LONG).show();
                if (ok) CatalogSources.refresh(getApplicationContext(), "");
                refresh();
            });
        });
        if (tv) topRow.addView(syncBtn); else actionsRow.addView(syncBtn);
        TextView healthBtn = Theme.pill(this, getString(R.string.health_open), false);
        healthBtn.setOnClickListener(v ->
                startActivity(new Intent(SourcesActivity.this, HealthActivity.class)));
        if (tv) topRow.addView(healthBtn); else actionsRow.addView(healthBtn);
        TextView bulkBtn = Theme.pill(this, getString(R.string.src_bulk_delete), false);
        bulkBtn.setOnClickListener(v -> showBulkDelete());
        if (tv) topRow.addView(bulkBtn); else actionsRow.addView(bulkBtn);
        if (!tv) {
            accountHub = AppNav.accountHub(this);
            topRow.addView(accountHub);
        }
        left.addView(topRow);
        TextView addBtn = Theme.pill(this, "+ " + getString(R.string.sources_add), true);
        if (tv) {
            // Remote add path (focus audit 2026-12-24): from a
            // non-empty list the form was unreachable by arrows and
            // had no explicit "new source" entry on TV.
            addBtn.setOnClickListener(v -> {
                if (form != null) form.resetNew();
                focusForm();
            });
            topRow.addView(addBtn);
        } else {
            addBtn.setOnClickListener(v -> showPhoneForm(true));
            actionsRow.addView(addBtn, 0);
            android.widget.HorizontalScrollView asv = new android.widget.HorizontalScrollView(this);
            asv.setHorizontalScrollBarEnabled(false);
            asv.addView(actionsRow);
            left.addView(asv);
        }

        summaryText = Theme.text(this, "", 13, Theme.MUTED, false);
        LinearLayout.LayoutParams sglp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sglp.topMargin = dp(6);
        left.addView(summaryText, sglp);

        searchField = Theme.field(this, getString(R.string.sources_search_hint), Theme.INPUT_TEXT);
        LinearLayout.LayoutParams sflp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sflp.topMargin = dp(10);
        left.addView(searchField, sflp);
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c2) {}
            @Override public void afterTextChanged(Editable ed) {
                query = ed.toString().trim().toLowerCase(Locale.ROOT);
                h.removeCallbacks(searchTask);
                postDelayed(searchTask, 200);
            }
        });

        catalogProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        catalogProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.GOLD));
        catalogProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(MATCH, dp(3));
        pcp.topMargin = dp(8);
        left.addView(catalogProgress, pcp);

        sourceList = new RecyclerView(this);
        sourceList.setLayoutManager(new LinearLayoutManager(this));
        sourceList.setItemAnimator(null);
        Theme.clipToBounds(sourceList);
        sourceAdapter = new SourceAdapter();
        sourceList.setAdapter(sourceAdapter);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        lbp.topMargin = dp(8);
        left.addView(sourceList, lbp);
        touchHelper = new ItemTouchHelper(new DragCallback());
        touchHelper.attachToRecyclerView(sourceList);

        emptyText = Theme.text(this, getString(R.string.sources_empty), 14, Theme.MUTED, false);
        emptyText.setPadding(dp(6), dp(16), dp(6), dp(6));
        emptyText.setVisibility(View.GONE);
        left.addView(emptyText);

        TextView hint = Theme.text(this, getString(R.string.src_reorder_hint), 11, Theme.MUTED, false);
        left.addView(hint);

        undoBar = new LinearLayout(this);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setVisibility(View.GONE);
        TextView undoMsg = Theme.text(this, getString(R.string.src_deleted), 14, Theme.TEXT, false);
        undoBar.addView(undoMsg, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView undoBtn = Theme.pill(this, getString(R.string.src_undo), true);
        undoBtn.setOnClickListener(v -> undoDelete());
        undoBar.addView(undoBtn);
        left.addView(undoBar);

        // Right column: add/edit form always visible + free toggle.
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        form = new SourceFormView(this, new Runnable() {
            @Override public void run() { form.resetNew(); refresh(); if (!UiAdaptive.isTV(SourcesActivity.this)) showPhoneList(); }
        });
        right.addView(form, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        final TextView freeToggle = Theme.pill(this, "", StoreSettings.freeCatalogOn());
        Runnable paintFree = () -> freeToggle.setText(getString(
                StoreSettings.freeCatalogOn() ? R.string.free_catalog_on : R.string.free_catalog_off));
        paintFree.run();
        freeToggle.setOnClickListener(v -> {
            boolean on = !StoreSettings.freeCatalogOn();
            CatalogSources.setFreeCatalog(getApplicationContext(), on);
            paintFree.run();
            Toast.makeText(this, on ? R.string.free_catalog_on : R.string.free_catalog_off,
                    Toast.LENGTH_SHORT).show();
        });
        right.addView(freeToggle, new LinearLayout.LayoutParams(MATCH, WRAP));

        if (tv) {
            root.addView(left, new LinearLayout.LayoutParams(0, MATCH, 55f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, MATCH, 45f);
            rlp.setMarginStart(dp(24));
            root.addView(right, rlp);
        } else {
            leftPane = left; rightPane = right;
            root.addView(left, new LinearLayout.LayoutParams(MATCH, 0, 1f));
            right.setVisibility(View.GONE);
            root.addView(right, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        }
        return AppNav.wrap(this, root, tv ? "" : AppNav.TAB_ACCOUNT);
    }

    private String typeLabel(Source s) {
        switch (s.type) {
            case Source.XTREAM: return getString(R.string.source_xtream);
            case Source.STREMIO: return getString(R.string.source_stremio);
            case Source.REMOVED_TYPE_3: return getString(R.string.source_removed);
            case Source.STALKER: return getString(R.string.source_stalker);
            default: return getString(R.string.source_m3u);
        }
    }

    private static String displayHost(Source s) {
        try {
            if (s.type == Source.XTREAM || s.type == Source.STALKER) {
                String h = s.host == null ? "" : s.host.trim();
                return h.length() > 42 ? h.substring(0, 42) + "\u2026" : h;
            }
            // Host only: never authority (may carry user:pass) nor query (credentials).
            URI u = new URI(s.url == null ? "" : s.url.trim());
            String host = u.getHost() == null ? "" : u.getHost();
            int port = u.getPort();
            if (port > 0 && port != 80 && port != 443) host += ":" + port;
            return host.length() > 42 ? host.substring(0, 42) + "\u2026" : host;
        } catch (Exception e) {
            return "";
        }
    }

    private TextView circleAvatar(String letter, int color, int sizeDp) {
        TextView t = new TextView(this);
        t.setText(letter);
        t.setTextSize(18);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Theme.bold(this));
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return t;
    }

    private void refresh() {
        allSources.clear();
        allSources.addAll(StoreSources.loadSources());
        visibleSources.clear();
        int connected = 0;
        for (Source s : allSources) {
            if (s.enabled) {
                StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
                if (ss != null && ss.state == 1) connected++;
            }
            if (!query.isEmpty()
                    && !CatalogSources.safeSourceLabel(s).toLowerCase(Locale.ROOT).contains(query)
                    && !displayHost(s).toLowerCase(Locale.ROOT).contains(query)) continue;
            visibleSources.add(s);
        }
        if (summaryText != null) {
            summaryText.setText(getString(R.string.sources_summary, allSources.size(), connected));
            summaryText.setVisibility(allSources.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (sourceAdapter != null) sourceAdapter.notifyDataSetChanged();
        if (emptyText != null) {
            emptyText.setText(allSources.isEmpty() ? R.string.sources_empty : R.string.state_no_results);
            emptyText.setVisibility(visibleSources.isEmpty() ? View.VISIBLE : View.GONE);
        }
        maybeFailAlert();
    }

    /** Owner 2026-12-31: a source failing 3+ times in a row raises
     *  one alert per visit asking before any deletion (never silent). */
    private void maybeFailAlert() {
        if (failAlertShown || isFinishing()) return;
        final java.util.List<Integer> bad = new ArrayList<>();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < allSources.size(); i++) {
            Source src = allSources.get(i);
            StoreHealth.SourceStatus ss =
                    StoreHealth.sourceStatus(CatalogHealth.sourceKey(src));
            if (src.enabled && ss != null
                    && SourceCleanupPolicy.needsAlert(ss.fails)) {
                bad.add(i);
                if (names.length() > 0) names.append("\n");
                names.append("\u2022 ")
                        .append(CatalogSources.safeSourceLabel(src))
                        .append(" (").append(ss.fails).append(")");
            }
        }
        if (bad.isEmpty()) return;
        failAlertShown = true;
        final String list = names.toString();
        h.post(() -> {
            if (isFinishing()) return;
            new android.app.AlertDialog.Builder(SourcesActivity.this)
                    .setTitle(R.string.src_fail_alert_title)
                    .setMessage(getString(R.string.src_fail_alert_msg, list))
                    .setPositiveButton(R.string.sources_delete,
                            (d, w) -> deleteSources(bad))
                    .setNegativeButton(R.string.src_later, null)
                    .show();
        });
    }

    /** Bulk delete: dead / failed-3+ / expired sources, pre-checked,
     *  one confirmation with the count, undo bar afterwards. */
    private void showBulkDelete() {
        final java.util.List<Integer> idxs = new ArrayList<>();
        java.util.List<String> labels = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < allSources.size(); i++) {
            Source src = allSources.get(i);
            StoreHealth.SourceStatus ss =
                    StoreHealth.sourceStatus(CatalogHealth.sourceKey(src));
            int kind = ss == null ? SourceCleanupPolicy.NONE
                    : SourceCleanupPolicy.classify(src.enabled, ss.state,
                            ss.fails, ss.expMs, now);
            if (kind == SourceCleanupPolicy.NONE) continue;
            idxs.add(i);
            String reason = kind == SourceCleanupPolicy.EXPIRED
                    ? getString(R.string.src_reason_expired)
                    : kind == SourceCleanupPolicy.FAILED
                    ? getString(R.string.src_reason_failed, ss.fails)
                    : getString(R.string.src_reason_dead);
            labels.add(CatalogSources.safeSourceLabel(src) + " \u00B7 " + reason);
        }
        if (idxs.isEmpty()) {
            Toast.makeText(this, R.string.src_bulk_none, Toast.LENGTH_LONG).show();
            return;
        }
        final boolean[] checked = new boolean[idxs.size()];
        java.util.Arrays.fill(checked, true);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.src_bulk_title)
                .setMultiChoiceItems(labels.toArray(new String[0]), checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.sources_delete, (d, w) -> {
                    java.util.List<Integer> chosen = new ArrayList<>();
                    for (int i = 0; i < idxs.size(); i++)
                        if (checked[i]) chosen.add(idxs.get(i));
                    if (chosen.isEmpty()) return;
                    new android.app.AlertDialog.Builder(SourcesActivity.this)
                            .setMessage(getString(R.string.src_bulk_confirm,
                                    chosen.size()))
                            .setPositiveButton(R.string.sources_delete,
                                    (d2, w2) -> deleteSources(chosen))
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteSources(java.util.List<Integer> idxs) {
        if (idxs == null || idxs.isEmpty()) return;
        undoSnapshot = new ArrayList<>(allSources);
        undoActive = StoreSources.activeSourceIndex();
        java.util.List<Source> keep = new ArrayList<>();
        int newActive = 0;
        for (int i = 0; i < allSources.size(); i++) {
            if (idxs.contains(i)) continue;
            if (i == undoActive) newActive = keep.size();
            keep.add(allSources.get(i));
        }
        StoreSources.saveSources(keep, newActive);
        if (undoBar != null) {
            undoBar.setVisibility(View.VISIBLE);
            postDelayed(new Runnable() {
                @Override public void run() {
                    undoSnapshot = null;
                    if (undoBar != null) undoBar.setVisibility(View.GONE);
                }
            }, 6000);
        }
        Toast.makeText(this, getString(R.string.src_bulk_done, idxs.size()),
                Toast.LENGTH_LONG).show();
        CatalogSources.refresh(getApplicationContext(), "");
        refresh();
    }

    /** Move within the visible (possibly filtered) list; full-list slots keep the rest stable. */
    private void moveVisible(int from, int to) {
        if (from < 0 || to < 0 || from >= visibleSources.size() || to >= visibleSources.size() || from == to) return;
        ArrayList<Integer> slots = new ArrayList<>();
        for (Source vs : visibleSources) slots.add(allSources.indexOf(vs));
        Collections.sort(slots);
        Source dragged = visibleSources.remove(from);
        visibleSources.add(to, dragged);
        ArrayList<Source> rebuilt = new ArrayList<>(allSources);
        for (int i = 0; i < slots.size(); i++) rebuilt.set(slots.get(i), visibleSources.get(i));
        allSources.clear();
        allSources.addAll(rebuilt);
        if (sourceAdapter != null) sourceAdapter.notifyItemMoved(from, to);
        dirtyOrder = true;
    }

    private void persistOrder() {
        if (!dirtyOrder) return;
        dirtyOrder = false;
        int activeIdx = StoreSources.activeSourceIndex();
        Source activeSrc = activeIdx >= 0 && activeIdx < allSources.size() ? allSources.get(activeIdx) : null;
        int newActive = 0;
        if (activeSrc != null) {
            String ak = CatalogHealth.sourceKey(activeSrc);
            String au = activeSrc.url == null ? "" : activeSrc.url.trim();
            for (int i = 0; i < allSources.size(); i++) {
                Source c = allSources.get(i);
                if (CatalogHealth.sourceKey(c).equals(ak)
                        && au.equals(c.url == null ? "" : c.url.trim())) {
                    newActive = i;
                    break;
                }
            }
        }
        StoreSources.saveSources(new ArrayList<>(allSources), newActive);
        CatalogSources.refresh(getApplicationContext(), "");
    }

    private void setLifted(View card, boolean lifted) {
        // Elevation only: animating scale here fought Theme.focusFx on the same row.
        card.animate().translationZ(lifted ? dp(12) : 0f).setDuration(120).start();
    }

    /**
     * TV arrow exits from the source list (focus audit 2026-12-24).
     * The core list router turned Left/Right into list steps and
     * consumed every edge, so the form (add/edit) and the search
     * field were unreachable by remote from a non-empty list.
     * Contract: toward-form arrow (RTL Left / LTR Right, the form
     * is the second column) enters the form; the opposite arrow is
     * the start edge and stays; Up from the first row goes to
     * search; Down from search returns to the list; toward-list
     * arrow leaves the form (outside text fields, where Left/Right
     * must keep moving the cursor). Up/Down inside the list keep
     * the core router. Phone untouched.
     */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN
                && UiAdaptive.isTV(this) && keyDragPos < 0
                && sourcesKey(e))
            return true;
        return super.dispatchKeyEvent(e);
    }

    private boolean sourcesKey(KeyEvent e) {
        int code = e.getKeyCode();
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT;
        boolean right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP;
        boolean down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!left && !right && !up && !down) return false;
        View f = getCurrentFocus();
        if (f == null) return false;
        boolean rtl = UiAdaptive.isRtl(this);
        boolean towardForm = rtl ? left : right;
        boolean towardList = rtl ? right : left;
        if (sourceList != null && isDescendantOf(f, sourceList)) {
            int pos = listPosOf(f);
            if (pos >= 0) lastListPos = pos;
            RecyclerView.ViewHolder vh = pos >= 0
                    ? sourceList.findViewHolderForAdapterPosition(pos) : null;
            if (vh instanceof SourceAdapter.VH) {
                SourceAdapter.VH sh = (SourceAdapter.VH) vh;
                if (towardForm && f == sh.itemView)
                    return sh.dots.requestFocus();
                if (towardForm && f == sh.dots) return focusForm();
                if (towardList && f == sh.dots)
                    return sh.itemView.requestFocus();
            }
            if (towardForm) return focusForm();
            if (towardList) return true; // start edge: stay
            if (up && pos == 0 && searchField != null)
                return searchField.requestFocus();
            return false; // Up/Down: core list router
        }
        if (f == searchField) {
            if (down) return focusListItem(lastListPos);
            return false; // Up: platform to top row / bar
        }
        if (form != null && towardList && isDescendantOf(f, form)
                && !(f instanceof EditText))
            return focusListItem(lastListPos);
        return false;
    }

    private static boolean isDescendantOf(View v, View ancestor) {
        for (View cur = v; cur != null;
                cur = cur.getParent() instanceof View
                        ? (View) cur.getParent() : null)
            if (cur == ancestor) return true;
        return false;
    }

    private int listPosOf(View f) {
        View child = f;
        while (child != null && child.getParent() != sourceList)
            child = child.getParent() instanceof View
                    ? (View) child.getParent() : null;
        if (child == null) return -1;
        RecyclerView.ViewHolder vh = sourceList.getChildViewHolder(child);
        return vh == null ? -1 : vh.getBindingAdapterPosition();
    }

    /** Focus the form's first focusable control (type tabs first). */
    private boolean focusForm() {
        if (form == null) return false;
        View target = firstFocusable(form, new int[]{0});
        return target != null && target.requestFocus();
    }

    private static View firstFocusable(View v, int[] budget) {
        if (v == null || budget[0]++ > 200) return null;
        if (v.getVisibility() != View.VISIBLE) return null;
        if (!(v instanceof SourceFormView) && v.isFocusable()
                && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0)
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusable(g.getChildAt(i), budget);
                if (r != null) return r;
            }
        }
        return null;
    }

    private boolean focusListItem(int pos) {
        if (sourceList == null || sourceAdapter == null) return false;
        int count = sourceAdapter.getItemCount();
        if (count <= 0) return focusForm(); // empty: add path
        final int at = Math.max(0, Math.min(pos, count - 1));
        lastListPos = at;
        RecyclerView.ViewHolder vh =
                sourceList.findViewHolderForAdapterPosition(at);
        if (vh != null) return vh.itemView.requestFocus();
        sourceList.scrollToPosition(at);
        sourceList.post(() -> {
            // Only land if the viewer has not already moved on.
            View now = getCurrentFocus();
            if (now != null && now != searchField
                    && (form == null || !isDescendantOf(now, form)))
                return;
            RecyclerView.ViewHolder h =
                    sourceList.findViewHolderForAdapterPosition(at);
            if (h != null) h.itemView.requestFocus();
        });
        return true;
    }

    /** Owner 2026-12-31: hold OK opens the action sheet (delete/edit);
     *  reordering lives inside it as Move up/down. */
    private boolean onCardKey(View v, KeyEvent e, SourceAdapter.VH vh) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (keyDragPos >= 0) {
                if (e.getAction() == KeyEvent.ACTION_UP) exitKeyDrag();
                return true;
            }
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                pendingGrabHolder = vh;
                postDelayed(longPressTask, 600);
                return true;
            }
            if (e.getAction() == KeyEvent.ACTION_UP) {
                h.removeCallbacks(longPressTask);
                pendingGrabHolder = null;
                return false; // short press: let the click (open editor) proceed
            }
            return false;
        }
        if (keyDragPos >= 0 && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                int to = keyDragPos + (code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                if (to >= 0 && to < visibleSources.size()) {
                    moveVisible(keyDragPos, to);
                    keyDragPos = to;
                    sourceList.scrollToPosition(to);
                    RecyclerView.ViewHolder nh = sourceList.findViewHolderForAdapterPosition(to);
                    if (nh != null) nh.itemView.requestFocus();
                }
            }
            return true;
        }
        return false;
    }

    private void exitKeyDrag() {
        if (keyDragPos < 0) return;
        RecyclerView.ViewHolder nh = sourceList.findViewHolderForAdapterPosition(keyDragPos);
        if (nh != null) setLifted(nh.itemView, false);
        keyDragPos = -1;
        persistOrder();
    }

    private final class DragCallback extends ItemTouchHelper.SimpleCallback {
        DragCallback() {
            super(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0);
        }
        @Override public boolean isLongPressDragEnabled() { return false; }
        @Override public boolean isItemViewSwipeEnabled() { return false; }
        @Override public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh, RecyclerView.ViewHolder target) {            int from = vh.getBindingAdapterPosition();
            int to = target.getBindingAdapterPosition();
            if (from < 0 || to < 0 || from == to) return false;
            moveVisible(from, to);
            return true;
        }
        @Override public void onSwiped(RecyclerView.ViewHolder vh, int direction) { /* swipe disabled */ }
        @Override public void onSelectedChanged(RecyclerView.ViewHolder vh, int actionState) {
            super.onSelectedChanged(vh, actionState);
            if (vh == null) return;
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                setLifted(vh.itemView, true);
                vh.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                setLifted(vh.itemView, false);
                vh.itemView.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                persistOrder();
            }
        }
        @Override public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
            super.clearView(rv, vh);
            setLifted(vh.itemView, false);
        }
    }

    private int typeIcon(Source s) {
        switch (s.type) {
            case Source.XTREAM: return R.drawable.ic_src_xtream;
            case Source.STREMIO: return R.drawable.ic_src_stremio;
            case Source.STALKER: return R.drawable.ic_src_stalker;
            default: return R.drawable.ic_src_m3u;
        }
    }

    private final class SourceAdapter extends RecyclerView.Adapter<SourceAdapter.VH> {
        final class VH extends RecyclerView.ViewHolder {
            final android.widget.ImageView icon;
            final TextView nm, sub, dots;
            VH(View itemView, android.widget.ImageView icon, TextView nm, TextView sub, TextView dots) {
                super(itemView);
                this.icon = icon; this.nm = nm; this.sub = sub; this.dots = dots;
            }
        }

        @Override public int getItemCount() { return visibleSources.size(); }

        @Override public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            // Compact floating row: type symbol + name + status line + ⋮.
            // No disc, no card background, one focus stop per source.
            LinearLayout row = new LinearLayout(SourcesActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10));
            row.setBackground(null);
            row.setFocusable(true);
            row.setClickable(true);

            android.widget.ImageView icon = Theme.icon(SourcesActivity.this,
                    R.drawable.ic_src_m3u, 30, Theme.BRAND_SOFT);
            row.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));

            LinearLayout mid = new LinearLayout(SourcesActivity.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            TextView nm = Theme.text(SourcesActivity.this, "", 16, Theme.TEXT, true);
            nm.setMaxLines(1);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(nm);
            TextView sub = Theme.text(SourcesActivity.this, "", 12, Theme.MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(sub);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            mlp.setMarginStart(dp(12));
            row.addView(mid, mlp);

            TextView dots = Theme.text(SourcesActivity.this, "\u22EE", 20, Theme.MUTED, true);
            dots.setPadding(dp(14), dp(8), dp(14), dp(8));
            // Owner 2026-12-31: the three dots must be reachable and
            // openable by remote, not touch-only decoration.
            dots.setFocusable(true);
            dots.setClickable(true);
            dots.setContentDescription(getString(R.string.sources_actions));
            row.addView(dots);

            final VH vh = new VH(row, icon, nm, sub, dots);
            row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean has) {
                    vh.icon.setColorFilter(has ? Theme.GOLD : Theme.BRAND_SOFT);
                    vh.nm.setTextColor(has ? Theme.GOLD : Theme.TEXT);
                    vh.dots.setTextColor(has ? Theme.GOLD : Theme.MUTED);
                }
            });
            row.setOnClickListener(v -> {
                int p = vh.getBindingAdapterPosition();
                if (p >= 0 && p < visibleSources.size()) {
                    showActions(allSources.indexOf(visibleSources.get(p)));
                }
            });
            row.setOnKeyListener((v, keyCode, e) -> onCardKey(v, e, vh));
            dots.setOnClickListener(v -> {
                int p = vh.getBindingAdapterPosition();
                if (p >= 0 && p < visibleSources.size())
                    showActions(allSources.indexOf(visibleSources.get(p)));
            });
            dots.setOnFocusChangeListener((v, has) ->
                    vh.dots.setTextColor(has ? Theme.GOLD : Theme.MUTED));
            row.setOnLongClickListener(v -> {
                int p = vh.getBindingAdapterPosition();
                if (p >= 0 && p < visibleSources.size()) {
                    showActions(allSources.indexOf(visibleSources.get(p)));
                    return true;
                }
                return false;
            });
            RecyclerView.LayoutParams rlp = new RecyclerView.LayoutParams(MATCH, WRAP);
            row.setLayoutParams(rlp);
            return vh;
        }

        @Override public void onBindViewHolder(final VH holder, int position) {
            final Source s = visibleSources.get(position);
            holder.icon.setImageResource(typeIcon(s));
            holder.icon.setColorFilter(holder.itemView.hasFocus() ? Theme.GOLD : Theme.BRAND_SOFT);
            boolean isActive = allSources.indexOf(s) == StoreSources.activeSourceIndex();
            holder.nm.setText(CategoryLabels.freeName(SourcesActivity.this, CatalogSources.safeSourceLabel(s)) + (isActive ? "  \u2713" : ""));
            holder.nm.setTextColor(holder.itemView.hasFocus() ? Theme.GOLD : Theme.TEXT);
            StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
            String status = !s.enabled ? getString(R.string.status_disabled)
                    : ss == null || ss.state == 0 ? getString(R.string.status_unknown)
                    : ss.state == 3 ? getString(R.string.status_expired)
                    : ss.state == 2 ? getString(R.string.status_disconnected)
                    : getString(R.string.status_connected);
            holder.sub.setText("\u25CF " + status + " \u00B7 " + statsLine(s));
            holder.sub.setTextColor(statusRingColor(s) == DesignTokens.COLOR_FF22C55E ? DesignTokens.COLOR_FF86EFAC
                    : statusRingColor(s) == DesignTokens.COLOR_FFEF4444 ? Theme.MUTED_ALERT : Theme.MUTED);
            holder.itemView.setContentDescription(CategoryLabels.freeName(SourcesActivity.this, CatalogSources.safeSourceLabel(s)) + ": " + status);
        }
    }

    /** OK action sheet: use/connect, edit, test, refresh, toggle, delete. */
    private void showActions(final int idx) {
        if (idx < 0 || idx >= allSources.size()) return;
        final Source s = allSources.get(idx);
        boolean connected = isConnected(s);
        boolean isActive = idx == StoreSources.activeSourceIndex();
        final String[] items = new String[]{
                connected ? getString(R.string.sources_use) : getString(R.string.sources_reconnect),
                getString(R.string.sources_edit),
                getString(R.string.src_test),
                getString(R.string.src_refresh_one),
                getString(s.enabled ? R.string.src_disable : R.string.src_enable),
                getString(R.string.src_move_up),
                getString(R.string.src_move_down),
                getString(R.string.sources_delete)};
        new android.app.AlertDialog.Builder(this)
                .setTitle(CategoryLabels.freeName(this, CatalogSources.safeSourceLabel(s)))
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            if (connected) useSource(idx);
                            else reconnectSource(idx, null);
                            break;
                        case 1: openEdit(idx); break;
                        case 2: testSource(idx); break;
                        case 3: refreshSource(idx); break;
                        case 4: toggleSource(idx); break;
                        case 5: moveSource(idx, -1); break;
                        case 6: moveSource(idx, 1); break;
                        case 7: confirmDelete(idx); break;
                    }
                })
                .show();
    }

    private void moveSource(int idx, int delta) {
        int to = idx + delta;
        if (idx < 0 || to < 0 || idx >= allSources.size()
                || to >= allSources.size()) return;
        int active = StoreSources.activeSourceIndex();
        Collections.swap(allSources, idx, to);
        if (active == idx) active = to;
        else if (active == to) active = idx;
        StoreSources.saveSources(new ArrayList<>(allSources), active);
        refresh();
    }

    private void testSource(final int idx) {
        if (idx < 0 || idx >= allSources.size()) return;
        final Source s = allSources.get(idx);
        Toast.makeText(this, R.string.import_checking, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final ProbeOut out = probeOne(s);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                long now = System.currentTimeMillis();
                int state = out.status == PU_EXPIRED ? 3
                        : (out.status == PU_CONNECTED || out.status == PU_IN_USE) ? 1
                        : TrustPolicy.SRC_DEGRADED;
                // Probe success is not catalogue freshness: lastOk
                // only advances on a real catalogue load.
                StoreHealth.recordSourceStatus(CatalogHealth.sourceKey(s), state,
                        0, state != 1 ? now : 0, out.expMs,
                        out.status == PU_IN_USE ? "in_use" : out.detail);
                Toast.makeText(SourcesActivity.this,
                        state == 1 ? getString(R.string.sources_reconnected)
                                : getString(R.string.sources_still_down, out.detail),
                        Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    private void refreshSource(int idx) {
        if (idx < 0 || idx >= allSources.size()) return;
        // One writer only: catalogue refresh decides status; a
        // parallel probe raced it and overwrote the truth.
        CatalogSources.refresh(getApplicationContext(), "");
    }

    private void toggleSource(final int idx) {
        if (idx < 0 || idx >= allSources.size()) return;
        final Source cur = allSources.get(idx);
        if (cur.enabled && idx == StoreSources.activeSourceIndex()) {
            new android.app.AlertDialog.Builder(this)
                    .setMessage(R.string.src_toggle_active_confirm)
                    .setPositiveButton(android.R.string.ok, (d, w) -> doToggle(idx))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        doToggle(idx);
    }

    private void doToggle(int idx) {
        Source cur = allSources.get(idx);
        cur.enabled = !cur.enabled;
        StoreSources.saveSources(allSources, StoreSources.activeSourceIndex());
        CatalogSources.refresh(getApplicationContext(), "");
        refresh();
    }

    private void confirmDelete(final int idx) {
        if (idx < 0 || idx >= allSources.size()) return;
        new android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.src_delete_confirm,
                        CatalogSources.safeSourceLabel(allSources.get(idx))))
                .setPositiveButton(R.string.sources_delete, (d, w) -> deleteSource(idx))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void undoDelete() {
        if (undoSnapshot == null) return;
        StoreSources.saveSources(new ArrayList<>(undoSnapshot),
                undoActive >= 0 ? undoActive : 0);
        undoSnapshot = null;
        if (undoBar != null) undoBar.setVisibility(View.GONE);
        CatalogSources.refresh(getApplicationContext(), "");
        refresh();
    }

    // ------------------------------------------------------------------ per-source reconnect

    private static final int PU_CONNECTED = 1, PU_IN_USE = 2, PU_EXPIRED = 3, PU_AUTH = 4, PU_DEAD = 5;

    private static final class ProbeOut {
        int status = PU_DEAD;
        String detail = "";
        long expMs = -1;
    }

    private boolean isConnected(Source s) {
        if (!s.enabled) return false;
        StoreHealth.SourceStatus ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
        return ss != null && ss.state == 1;
    }

    /** Lightweight single-source probe. player_api alone never
     *  proves a source dead/expired: playlist decides (source truth). */
    private ProbeOut probeOne(Source raw) {
        ProbeOut out = new ProbeOut();
        Source eff = raw.type == Source.M3U ? raw.derivedXtream() : raw;
        long now = System.currentTimeMillis();
        if (eff != null && eff.type == Source.XTREAM) {
            try {
                XtreamCatalog.UserInfoFull u =
                        XtreamCatalog.userInfoFull(eff, 5000, 8000);
                out.expMs = u.expMs;
                if (u.auth == 1) {
                    if (u.expMs > 0 && u.expMs < now) {
                        out.status = PU_EXPIRED;
                        out.detail = "expired";
                        return out;
                    }
                    if (u.maxCons > 0 && u.activeCons >= u.maxCons) {
                        out.status = PU_IN_USE;
                        out.detail = u.activeCons + "/" + u.maxCons;
                        return out;
                    }
                    out.status = PU_CONNECTED;
                    return out;
                }
                out.detail = u.status == null ? "auth" : u.status;
            } catch (Exception e) {
                out.detail = e.getClass().getSimpleName();
            }
            // fall through to playlist probe
        }
        try {
            String body = httpGetLimited(raw.playlistUrl(), 5000, 8000, 262144);
            int count = countOccurrences(body, "#EXTINF");
            if (count > 0) {
                out.status = PU_CONNECTED;
                out.detail = getString(R.string.count_channels, count);
            } else {
                out.status = PU_DEAD;
                out.detail = "0";
            }
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            out.status = (m.contains("401") || m.contains("403")) ? PU_AUTH : PU_DEAD;
            out.detail = m;
        }
        return out;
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
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(connectTimeoutMs);
        c.setReadTimeout(readTimeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bo.size() + n > cap) break;
                    bo.write(buf, 0, n);
                }
            }
            return new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    /** Re-probe one source; on success it becomes active and the catalogue reloads with visible progress. */
    private void reconnectSource(final int idx, final TextView btn) {
        if (idx < 0 || idx >= allSources.size()) return;
        final Source s = allSources.get(idx);
        if (btn != null) {
            btn.setEnabled(false);
            btn.setText(getString(R.string.import_checking));
        }
        new Thread(() -> {
            final ProbeOut out = probeOne(s);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                long now = System.currentTimeMillis();
                int state = out.status == PU_EXPIRED ? 3
                        : (out.status == PU_CONNECTED || out.status == PU_IN_USE) ? 1
                        : TrustPolicy.SRC_DEGRADED;
                String err = out.status == PU_IN_USE ? "in_use" : out.detail;
                StoreHealth.recordSourceStatus(CatalogHealth.sourceKey(s), state,
                        0, state != 1 ? now : 0, out.expMs, err);
                if (state == 1) {
                    Toast.makeText(SourcesActivity.this,
                            out.status == PU_IN_USE ? R.string.st_in_use : R.string.sources_reconnected,
                            Toast.LENGTH_LONG).show();
                    useSource(idx);
                } else {
                    Toast.makeText(SourcesActivity.this,
                            getString(R.string.sources_still_down, out.detail), Toast.LENGTH_LONG).show();
                    refresh();
                }
            });
        }).start();
    }

    private void openEdit(int idx) {
        if (form != null) {
            form.loadForEdit(idx);
            if (!UiAdaptive.isTV(this)) showPhoneForm(false);
            form.requestFocus();
        }
    }

    private void showPhoneForm(boolean reset) {
        if (reset && form != null) form.resetNew();
        phoneFormOpen = true;
        if (leftPane != null) leftPane.setVisibility(View.GONE);
        if (rightPane != null) rightPane.setVisibility(View.VISIBLE);
    }
    private void showPhoneList() {
        phoneFormOpen = false;
        if (rightPane != null) rightPane.setVisibility(View.GONE);
        if (leftPane != null) leftPane.setVisibility(View.VISIBLE);
    }
    @Override public void onBackPressed() {
        if (phoneFormOpen) { showPhoneList(); return; }
        super.onBackPressed();
    }

    private void useSource(int idx) {
        StoreSources.setActiveSource(idx);
        Source s = StoreSources.loadSource();
        if (s != null) CatalogSources.refresh(getApplicationContext(), s.playlistUrl());
        Toast.makeText(this, getString(R.string.sources_active), Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void deleteSource(int idx) {
        undoSnapshot = new ArrayList<>(allSources);
        undoActive = StoreSources.activeSourceIndex();
        boolean wasActive = idx == StoreSources.activeSourceIndex();
        StoreSources.deleteSource(idx);
        if (undoBar != null) {
            undoBar.setVisibility(View.VISIBLE);
            postDelayed(new Runnable() {
                @Override public void run() {
                    undoSnapshot = null;
                    if (undoBar != null) undoBar.setVisibility(View.GONE);
                }
            }, 6000);
        }
        if (wasActive) {
            Source s = StoreSources.loadSource();
            if (s != null) CatalogSources.refresh(getApplicationContext(), s.playlistUrl());
        }
        refresh();
    }
}
