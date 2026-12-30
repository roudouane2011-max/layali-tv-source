package dev.layali.tv;

import dev.layali.tv.design.DesignTokens;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * EPG guide grid (point 3): live channels x time, RTL right-to-left as
 * approved in Siro (window start at the right, later programmes to the
 * left, channel names on the right edge). DPAD up/down moves the row,
 * left/right shifts the window by 30 min, OK plays the channel.
 * Data (guide fix 2026-12-15): rows render instantly from the catalogue;
 * programme blocks fill per visible channel (Xtream get_epg) instead of
 * waiting on the bulk xmltv.php download that kept blocks on
 * "Loading guide data…" for over a minute on the TV. Bulk XMLTV is used
 * only when it is the source's actual EPG mode (M3U + EPG URL).
 */
public class GuideActivity extends LayaliActivity implements Catalog.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MAX_ROWS = 300;

    private GuideView guide;
    private TextView stateText;
    private TextView retryButton;
    private View statusBox;
    private final List<Channel> rows = new ArrayList<>();
    private long winStart;
    private int sel;
    private int rebuildGeneration;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        Store.init(this);
        winStart = GuidePolicy.windowStart(System.currentTimeMillis());
        setContentView(build());
        CatalogSources.ensureLoaded(this);
    }

    @Override protected void onStart() {
        super.onStart();
        Catalog.get().setListener(this);
    }

    @Override protected void onStop() {
        Catalog.get().clearListener(this);
        super.onStop();
    }

    @Override public void onCatalog(Catalog.State state, String message, int count) {
        if (isFinishing()) return;
        if (state == Catalog.State.LOADING && Catalog.get().all().isEmpty()) {
            showStatus(R.string.guide_loading, false);
            return;
        }
        rebuildAsync();
        if (state == Catalog.State.READY && CatalogEpg.epgMode() == 2)
            CatalogEpg.ensureBulkEpg(this::rebuildAsync);
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = UiAdaptive.isTV(this) ? Theme.safePad(this) : dp(16);
        col.setPadding(pad, dp(24), pad, dp(16));
        root.addView(col, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        TextView back = Theme.pill(this, "\u2039", false);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = Theme.text(this, getString(R.string.nav_guide), 22, Theme.TEXT, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tlp.setMarginStart(dp(10));
        bar.addView(title, tlp);
        TextView hint = Theme.text(this, getString(R.string.guide_hint) + " · " + MAX_ROWS, 12, Theme.MUTED, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        hlp.setMarginStart(dp(16));
        bar.addView(hint, hlp);
        col.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));

        guide = new GuideView();
        guide.setFocusable(true);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        glp.topMargin = dp(14);
        col.addView(guide, glp);
        guide.requestFocus();

        LinearLayout status = new LinearLayout(this);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(24), dp(16), dp(24), dp(16));
        statusBox = status;
        statusBox.setVisibility(View.GONE);
        stateText = Theme.text(this, "", 15, Theme.MUTED, false);
        stateText.setGravity(Gravity.CENTER);
        status.addView(stateText, new LinearLayout.LayoutParams(MATCH, WRAP));
        retryButton = Theme.pill(this, getString(R.string.player_retry), true);
        retryButton.setMinimumHeight(dp(48));
        retryButton.setMinimumWidth(dp(160));
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(v -> retryCatalog());
        LinearLayout.LayoutParams rlp =
                new LinearLayout.LayoutParams(WRAP, WRAP);
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        rlp.topMargin = dp(8);
        status.addView(retryButton, rlp);
        root.addView(status, new FrameLayout.LayoutParams(
                MATCH, WRAP, Gravity.CENTER));
        return AppNav.wrap(this, root, AppNav.TAB_GUIDE);
    }

    private void showStatus(int messageRes, boolean retryable) {
        stateText.setText(messageRes);
        stateText.setVisibility(View.VISIBLE);
        statusBox.setVisibility(View.VISIBLE);
        retryButton.setVisibility(retryable ? View.VISIBLE : View.GONE);
        if (retryable && UiAdaptive.isTV(this)) {
            retryButton.post(() -> {
                if (retryButton.getVisibility() == View.VISIBLE)
                    retryButton.requestFocus();
            });
        }
    }

    private void retryCatalog() {
        showStatus(R.string.guide_loading, false);
        CatalogSources.refresh(this, "");
    }

    @Override protected View focusFallback() {
        return retryButton != null && retryButton.getVisibility() == View.VISIBLE
                ? retryButton : guide;
    }

    /**
     * Collect guide rows off the main thread (catalogue can hold 100k+
     * records): live channels that carry an EPG id first (their blocks can
     * fill), then the rest, capped. Rows show immediately; blocks arrive
     * per visible channel via fetchVisibleEpg().
     */
    private void rebuildAsync() {
        final int generation = ++rebuildGeneration;
        new Thread(() -> {
            // EPG belongs to the active source: its channels first (free
            // catalogue rows have tvg-id slugs the panel cannot answer),
            // then numeric-id channels, then the rest.
            String active = CatalogSources.activeSourceLabel();
            List<Channel> mine = new ArrayList<>();
            List<Channel> numeric = new ArrayList<>();
            List<Channel> rest = new ArrayList<>();
            for (Channel c : Catalog.get().all()) {
                if (c.kind() != Channel.KIND_LIVE) continue;
                if (!active.isEmpty() && active.equals(c.sourceName)) {
                    if (mine.size() < MAX_ROWS) mine.add(c);
                } else if (GuidePolicy.numericId(c.epgId)) {
                    if (numeric.size() < MAX_ROWS) numeric.add(c);
                } else if (rest.size() < MAX_ROWS) {
                    rest.add(c);
                }
                if (mine.size() >= MAX_ROWS) break;
            }
            List<Channel> out = new ArrayList<>(mine);
            for (Channel c : numeric) {
                if (out.size() >= MAX_ROWS) break;
                out.add(c);
            }
            for (Channel c : rest) {
                if (out.size() >= MAX_ROWS) break;
                out.add(c);
            }
            runOnUiThread(() -> {
                if (isFinishing() || generation != rebuildGeneration) return;
                rows.clear();
                rows.addAll(out);
                if (sel >= rows.size()) sel = Math.max(0, rows.size() - 1);
                boolean anyBlock = false;
                for (Channel c : rows) {
                    if (!CatalogEpg.epgFor(c).isEmpty()) { anyBlock = true; break; }
                }
                if (rows.isEmpty()) {
                    Catalog.State catalogState = Catalog.state();
                    if (catalogState == Catalog.State.LOADING) {
                        showStatus(R.string.guide_loading, false);
                    } else if (catalogState == Catalog.State.ERROR) {
                        showStatus(R.string.guide_load_error, true);
                    } else {
                        showStatus(R.string.guide_empty, false);
                    }
                } else if (!anyBlock && (CatalogEpg.epgMode() == 0
                        || CatalogEpg.isEpgBulkLoaded())) {
                    // Honest empty state: no EPG source, or EPG arrived empty.
                    showStatus(R.string.guide_empty, false);
                } else {
                    statusBox.setVisibility(View.GONE);
                }
                guide.invalidate();
                fetchVisibleEpg();
            });
        }).start();
    }

    private boolean bulkFallbackTried;

    /**
     * Fetch EPG for the visible page (+buffer); each arrival redraws blocks.
     * If the panel's per-channel EPG yields nothing for the whole page,
     * fall back once to bulk XMLTV in the background (cached file paints
     * first) — rows stay visible meanwhile, never a stuck loading screen.
     */
    private void fetchVisibleEpg() {
        if (rows.isEmpty() || CatalogEpg.epgMode() != 1) return;
        int visible = guide.getHeight() > 0
                ? Math.max(1, (guide.getHeight() - dp(30)) / dp(54)) : 12;
        int[] range = GuidePolicy.fetchRange(sel, visible, rows.size());
        final int[] pending = {0};
        final boolean[] any = {false};
        for (int i = range[0]; i < range[1]; i++) {
            final Channel c = rows.get(i);
            if (!CatalogEpg.epgFor(c).isEmpty()) any[0] = true;
            if (c.epgId.isEmpty() || CatalogEpg.epgKnown(c)) continue;
            pending[0]++;
            CatalogEpg.ensureEpgFor(this, c, () -> {
                if (isFinishing()) return;
                if (!CatalogEpg.epgFor(c).isEmpty()) any[0] = true;
                guide.invalidate();
                if (--pending[0] <= 0 && !any[0] && !bulkFallbackTried) {
                    bulkFallbackTried = true;
                    showStatus(R.string.guide_loading, false);
                    CatalogEpg.ensureBulkEpg(() -> {
                        statusBox.setVisibility(View.GONE);
                        rebuildAsync();
                    });
                }
            });
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // Long-press OK must play once, not relaunch the player on
        // every key repeat.
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() > 0
                && (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                || e.getKeyCode() == KeyEvent.KEYCODE_ENTER
                || e.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER
                || e.getKeyCode() == KeyEvent.KEYCODE_BACK))
            return true;
        if (e.getAction() == KeyEvent.ACTION_DOWN && guide.hasFocus()) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (sel < rows.size() - 1) { sel++; guide.invalidate(); fetchVisibleEpg(); }
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (sel > 0) { sel--; guide.invalidate(); fetchVisibleEpg(); }
                    else AppNav.focusTopBar(this); // v1.93: no Up trap at row 0
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    // RTL: left = later; LTR: left = earlier (v1.93).
                    winStart = UiAdaptive.isRtl(this) ? winStart + 30L * 60_000L
                            : Math.max(GuidePolicy.windowStart(System.currentTimeMillis()),
                                    winStart - 30L * 60_000L);
                    guide.invalidate();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    winStart = UiAdaptive.isRtl(this)
                            ? Math.max(GuidePolicy.windowStart(System.currentTimeMillis()),
                                    winStart - 30L * 60_000L)
                            : winStart + 30L * 60_000L;
                    guide.invalidate();
                    return true;
                case KeyEvent.KEYCODE_PAGE_DOWN:
                    sel = Math.min(rows.size() - 1, sel + 10);
                    guide.invalidate(); fetchVisibleEpg(); return true;
                case KeyEvent.KEYCODE_PAGE_UP:
                    sel = Math.max(0, sel - 10);
                    guide.invalidate(); fetchVisibleEpg(); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    playSelected();
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private void playSelected() {
        if (sel < 0 || sel >= rows.size()) return;
        Catalog.get().setPlaylist(new ArrayList<>(rows));
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("pos", sel);
        startActivity(i);
    }

    private final class GuideView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Built once per view (it formats on every guide frame) and pinned to
        // Locale.US: Locale.getDefault() put Arabic-Indic digits in the guide
        // ruler while the player bar beside it stayed Western (P0-3).
        private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);

        GuideView() { super(GuideActivity.this); }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float nameW = dp(UiAdaptive.isTV(getContext()) ? 190 : 120);
            float gridW = w - nameW;
            float headerH = dp(30);
            float rowH = dp(54);
            long now = System.currentTimeMillis();

            // Header ticks (RTL: earlier at right).
            paint.setColor(Theme.MUTED);
            paint.setTextSize(dp(UiAdaptive.isTV(getContext()) ? 12 : 13));
            paint.setTypeface(Theme.regular(getContext()));
            paint.setTextAlign(Paint.Align.CENTER);
            for (long t : GuidePolicy.ticks(winStart)) {
                float x = GuidePolicy.xFor(t, winStart, gridW);
                cv.drawText(hm.format(new Date(t)), x, dp(20), paint);
                paint.setColor(DesignTokens.COLOR_33FFFFFF);
                cv.drawLine(x, headerH, x, h, paint);
                paint.setColor(Theme.MUTED);
            }

            int visible = Math.max(1, (int) ((h - headerH) / rowH));
            int first = Math.max(0, Math.min(sel - visible / 2,
                    Math.max(0, rows.size() - visible)));
            for (int vi = 0; vi < visible && first + vi < rows.size(); vi++) {
                int idx = first + vi;
                Channel c = rows.get(idx);
                float top = headerH + vi * rowH;
                boolean selected = idx == sel;
                if (selected) {
                    paint.setColor(DesignTokens.GLASS_FOCUS_CARD);
                    cv.drawRect(0, top, w, top + rowH, paint);
                }
                // Channel name on the right edge (RTL leading side).
                paint.setColor(selected ? Color.WHITE : Theme.TEXT);
                paint.setTextSize(dp(14));
                paint.setTypeface(Theme.bold(getContext()));
                paint.setTextAlign(Paint.Align.RIGHT);
                String name = TextUtils.ellipsize(c.name, new android.text.TextPaint(paint),
                        nameW - dp(16), TextUtils.TruncateAt.END).toString();
                cv.drawText(name, w - dp(8), top + rowH / 2 + dp(5), paint);

                for (EpgProgramme p : CatalogEpg.epgFor(c)) {
                    float[] blk = GuidePolicy.block(p.startMs, p.endMs, winStart, gridW);
                    if (blk == null) continue;
                    RectF r = new RectF(blk[0] + dp(2), top + dp(5),
                            blk[1] - dp(2), top + rowH - dp(5));
                    boolean current = p.covers(now);
                    paint.setColor(current ? Theme.BRAND : DesignTokens.COLOR_FF1C0D32);
                    cv.drawRoundRect(r, dp(8), dp(8), paint);
                    if (r.width() > dp(56)) {
                        paint.setColor(Color.WHITE);
                        paint.setTextSize(dp(12));
                        paint.setTypeface(Theme.regular(getContext()));
                        paint.setTextAlign(Paint.Align.RIGHT);
                        String t = TextUtils.ellipsize(p.title,
                                new android.text.TextPaint(paint), r.width() - dp(14),
                                TextUtils.TruncateAt.END).toString();
                        cv.drawText(t, r.right - dp(7), top + rowH / 2 + dp(4), paint);
                    }
                }
            }

            // Now line.
            if (now >= winStart && now < winStart + GuidePolicy.WINDOW_MS) {
                float x = GuidePolicy.xFor(now, winStart, gridW);
                paint.setColor(Theme.ACCENT);
                paint.setStrokeWidth(dp(2));
                cv.drawLine(x, headerH, x, h, paint);
                paint.setStrokeWidth(0);
            }
        }
    }
}
