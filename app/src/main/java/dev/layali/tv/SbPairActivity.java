package dev.layali.tv;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * TV pairing screen: shows a 6-digit code (10-minute server window,
 * countdown on monotonic elapsed time), polls status, exchanges the
 * confirmed session, then syncs sources and shows the applied count.
 * No credential is ever typed on the TV.
 */
public class SbPairActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView codeText, statusText, countdownText;
    private String sessionId = "", code = "";
    private long shownAtElapsed = 0;
    private boolean alive = true, done = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store.init(this);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
        newCode();
    }

    @Override protected void onDestroy() {
        alive = false;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(28), dp(28), dp(28), dp(28));
        card.setBackground(Theme.rounded(this, Theme.SURFACE, 24));
        int maxW = Math.min(
            getResources().getDisplayMetrics().widthPixels - dp(32),
            dp(560));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            maxW, WRAP, Gravity.CENTER);
        root.addView(card, lp);

        card.addView(Theme.text(this, getString(R.string.pair_title),
            24, Theme.TEXT, true));
        TextView explain = Theme.text(this,
            getString(R.string.pair_explain), 14, Theme.MUTED, false);
        explain.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
            MATCH, WRAP);
        elp.topMargin = dp(12);
        card.addView(explain, elp);

        codeText = Theme.text(this, "------", 56, Theme.ACCENT, true);
        codeText.setGravity(Gravity.CENTER);
        codeText.setLetterSpacing(0.25f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            MATCH, WRAP);
        clp.topMargin = dp(20);
        card.addView(codeText, clp);

        countdownText = Theme.text(this, "", 14, Theme.MUTED, false);
        countdownText.setGravity(Gravity.CENTER);
        card.addView(countdownText, new LinearLayout.LayoutParams(
            MATCH, WRAP));

        statusText = Theme.text(this, getString(R.string.pair_waiting),
            15, Theme.ACCENT_SOFT, false);
        statusText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            MATCH, WRAP);
        slp.topMargin = dp(14);
        card.addView(statusText, slp);

        TextView newBtn = Theme.pill(this,
            getString(R.string.pair_new_code), false);
        newBtn.setOnClickListener(v -> newCode());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            MATCH, WRAP);
        blp.topMargin = dp(20);
        card.addView(newBtn, blp);

        TextView back = Theme.pill(this,
            getString(R.string.player_back), false);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams bklp = new LinearLayout.LayoutParams(
            MATCH, WRAP);
        bklp.topMargin = dp(10);
        card.addView(back, bklp);
        newBtn.post(newBtn::requestFocus);
        return root;
    }

    private void newCode() {
        done = false;
        sessionId = UUID.randomUUID().toString();
        code = SbPairing.newCode(new SecureRandom());
        shownAtElapsed = SystemClock.elapsedRealtime();
        codeText.setText(code);
        statusText.setText(R.string.pair_waiting);
        final String sid = sessionId, c = code;
        new Thread(() -> {
            String created = SbClient.fromConfig().createPairing(sid, c);
            ui.post(() -> {
                if (!alive || !sid.equals(sessionId)) return;
                if (created == null) {
                    statusText.setText(R.string.pair_not_live);
                } else {
                    tick();
                    poll();
                }
            });
        }).start();
    }

    private void tick() {
        if (!alive || done) return;
        long elapsed = SystemClock.elapsedRealtime() - shownAtElapsed;
        if (SbPairing.remainingMs(elapsed) <= 0) {
            statusText.setText(R.string.pair_expired);
            countdownText.setText("");
            return;
        }
        countdownText.setText(getString(R.string.pair_countdown,
            SbPairing.countdownLabel(elapsed)));
        postDelayed(this::tick, 1000);
    }

    private void poll() {
        if (!alive || done) return;
        final String sid = sessionId, c = code;
        new Thread(() -> {
            String status = SbClient.pairingStatusOf(
                SbClient.fromConfig().pollPairing(sid));
            if ("confirmed".equals(status)) {
                SbSession s = SbClient.fromConfig()
                    .exchangePairing(sid, c);
                if (s != null) {
                    SbSync.saveSession(s);
                    ui.post(() -> {
                        if (!alive) return;
                        done = true;
                        statusText.setText(R.string.pair_linked);
                    });
                    boolean ok = SbSync.syncNowInternal();
                    int count = StoreSources.loadSources().size();
                    ui.post(() -> {
                        if (!alive) return;
                        statusText.setText(ok ? getString(
                            R.string.pair_linked_count, count)
                            : getString(R.string.pair_linked_sync_failed));
                        if (ok) CatalogSources.refresh(this, "");
                    });
                    return;
                }
                ui.post(() -> {
                    if (alive) statusText.setText(
                            R.string.pair_exchange_failed);
                });
            }
            postDelayed(this::poll, 2500);
        }).start();
    }
}
