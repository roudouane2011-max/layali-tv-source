package dev.layali.tv;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * «صحة البث» — per-source stream health from measured playback only:
 * works / slow / dead / unknown, first-frame time, stall counts,
 * catalogue size, last successful load. Source NAME and numbers only;
 * hosts and credentials are never displayed.
 */
public class HealthActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store.init(this);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private LinearLayout.LayoutParams rowLp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = dp(top);
        return p;
    }

    private static String typeLabel(int type) {
        switch (type) {
            case Source.XTREAM: return "Xtream";
            case Source.STALKER: return "Stalker";
            case Source.STREMIO: return "Stremio";
            default: return "M3U";
        }
    }

    /** Internal label matching Catalog's channel tagging (never displayed). */
    private static String internalLabel(Source s) {
        if (s.name != null && !s.name.trim().isEmpty()) return s.name.trim();
        if (s.type == Source.XTREAM || s.type == Source.STALKER) {
            return s.host == null ? "" : s.host.trim();
        }
        return s.url == null ? "" : s.url.trim();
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
        int maxW = Math.min(
            getResources().getDisplayMetrics().widthPixels - dp(32),
            dp(680));
        wrap.addView(card, new FrameLayout.LayoutParams(
            maxW, WRAP, Gravity.CENTER_HORIZONTAL));

        card.addView(Theme.text(this, getString(R.string.health_title),
            22, Theme.TEXT, true));
        card.addView(Theme.text(this, getString(R.string.health_explain),
            12, Theme.MUTED, false), rowLp(6));

        List<Source> sources = StoreSources.loadSources();
        Map<String, long[]> health = StoreHealth.healthAll();
        Map<String, Boolean> disconnected =
            CatalogHealth.disconnectedLabels();
        int idx = 0;
        TextView firstFocusable = null;
        for (Source s : sources) {
            idx++;
            String label = internalLabel(s);
            long[] h = health.get("src:" + label);
            long ok = h == null ? 0 : h[0];
            long fail = h == null ? 0 : h[1];
            long stalls = h == null ? 0 : h[2];
            long ttff = h == null ? 0 : h[3];
            int[] stats = CatalogHealth.sourceStatsFor(s);
            int items = stats == null ? -1
                : stats[0] + stats[1] + stats[2];
            boolean dead = disconnected.containsKey(label);
            StoreHealth.SourceStatus ss0 =
                StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
            int verdictItems = items >= 0 ? items
                : (ss0 != null && ss0.lastOk > 0 ? 1 : -1);
            HealthPolicy.Verdict v = HealthPolicy.verdict(
                dead, ok, fail, stalls, ttff, verdictItems);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(16), dp(12), dp(16), dp(12));
            row.setBackground(Theme.rounded(this, Theme.SURFACE_HI, 16));
            row.setFocusable(true);

            String displayName = (s.name != null
                    && !s.name.trim().isEmpty())
                ? s.name.trim()
                : getString(R.string.health_title) + " " + idx;
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = Theme.text(this,
                displayName + " · " + typeLabel(s.type),
                16, Theme.TEXT, true);
            head.addView(name, new LinearLayout.LayoutParams(
                0, WRAP, 1f));
            int color = v == HealthPolicy.Verdict.WORKS ? 0xFF4ADE80
                : v == HealthPolicy.Verdict.SLOW ? Theme.ACCENT
                : v == HealthPolicy.Verdict.DEAD ? Theme.DANGER
                : Theme.MUTED;
            String verdictText = !s.enabled
                ? getString(R.string.health_disabled)
                : getString(verdictRes(v));
            head.addView(Theme.text(this, "● " + verdictText,
                15, color, true));
            row.addView(head);

            StringBuilder detail = new StringBuilder();
            if (items >= 0) {
                detail.append(getString(R.string.health_items, items));
            }
            if (ttff > 0) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(getString(R.string.health_ttff,
                    String.format(Locale.US, "%.1f", ttff / 1000.0)));
            }
            if (ok + fail + stalls > 0) {
                if (detail.length() > 0) detail.append("\n");
                detail.append(getString(R.string.health_counts,
                    (int) ok, (int) fail, (int) stalls));
            }
            StoreHealth.SourceStatus ss =
                StoreHealth.sourceStatus(CatalogHealth.sourceKey(s));
            if (detail.length() > 0) detail.append("\n");
            if (ss != null && ss.lastOk > 0) {
                detail.append(getString(R.string.health_last_ok,
                    new SimpleDateFormat("yyyy-MM-dd HH:mm",
                        Locale.getDefault()).format(new Date(ss.lastOk))));
            } else {
                detail.append(getString(R.string.health_never_loaded));
            }
            TextView detailView = Theme.text(this, detail.toString(),
                13, Theme.MUTED, false);
            LinearLayout.LayoutParams dlp =
                new LinearLayout.LayoutParams(MATCH, WRAP);
            dlp.topMargin = dp(6);
            row.addView(detailView, dlp);
            card.addView(row, rowLp(12));
            if (firstFocusable == null) {
                // focus handled below via row
            }
        }
        if (sources.isEmpty()) {
            card.addView(Theme.text(this,
                getString(R.string.health_unknown),
                14, Theme.MUTED, false), rowLp(16));
        }

        TextView back = Theme.pill(this,
            getString(R.string.player_back), false);
        back.setOnClickListener(v -> finish());
        card.addView(back, rowLp(18));
        back.post(back::requestFocus);
        return sv;
    }

    private int verdictRes(HealthPolicy.Verdict v) {
        switch (v) {
            case WORKS: return R.string.health_works;
            case SLOW: return R.string.health_slow;
            case DEAD: return R.string.health_dead;
            default: return R.string.health_unknown;
        }
    }
}
