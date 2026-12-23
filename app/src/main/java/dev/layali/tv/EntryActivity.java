package dev.layali.tv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * First screen of the app: branding splash while the catalogue warms up, then routing —
 * no source yet: welcome choices (M3U / Xtream / Google sign-in);
 * source saved: straight to Home (or the profile picker when several profiles exist).
 */
public class EntryActivity extends LayaliActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout welcomeBox;
    private SplashView splashView;
    private boolean routed;
    private boolean entrySyncTried;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Theme.BG);
        getWindow().setNavigationBarColor(Theme.BG);
        setContentView(build());
        // Instant-reopen Hero: decode the pinned backdrop during the
        // splash so Home's first frame is the scene, 0 delay (TV).
        if (UiAdaptive.isTV(this)) HeroSnapshotStore.warm(this);
        CatalogSources.ensureLoaded(this);
        // Owner-approved splash as-is (2026-12-15): full 3000ms design,
        // catalogue/fast-load freshness work runs behind it.
        postDelayed(new Runnable() {
            @Override public void run() { route(); }
        }, SplashMotion.DURATION_MS);
    }

    @Override protected void onResume() {
        super.onResume();
        // Returning from source setup / sign-in: route again if a source now exists.
        if (routed) {
            routed = false;
            postDelayed(new Runnable() {
                @Override public void run() { route(); }
            }, 350);
        }
    }

    private int dp(float v) { return Theme.dp(this, v); }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        Theme.applyBackground(root); // the one unified background, same as every other screen

        // Owner-approved splash as-is (2026-12-15): gradient, gold logo
        // fade+scale, LAYALI wordmark, linear progress bar, 3000ms.
        splashView = new SplashView(this);
        root.addView(splashView, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(28), dp(24), dp(28), dp(36));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(col, new ViewGroup.LayoutParams(MATCH, MATCH));
        root.addView(sv, new FrameLayout.LayoutParams(MATCH, MATCH));

        welcomeBox = new LinearLayout(this);
        welcomeBox.setOrientation(LinearLayout.VERTICAL);
        welcomeBox.setGravity(Gravity.CENTER_HORIZONTAL);
        welcomeBox.setVisibility(View.GONE);
        int ww = Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(56));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ww, WRAP);
        wlp.topMargin = dp(30);
        col.addView(welcomeBox, wlp);

        TextView welcome = Theme.text(this, getString(R.string.entry_welcome), 17, Theme.TEXT, true);
        welcome.setGravity(Gravity.CENTER);
        welcomeBox.addView(welcome);

        TextView m3u = Theme.pill(this, getString(R.string.entry_m3u), true);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        mlp.topMargin = dp(18);
        welcomeBox.addView(m3u, mlp);
        m3u.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSource(Source.M3U); }
        });

        TextView xt = Theme.pill(this, getString(R.string.entry_xtream), false);
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        xlp.topMargin = dp(12);
        welcomeBox.addView(xt, xlp);
        xt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSource(Source.XTREAM); }
        });

        TextView google = Theme.pill(this, getString(R.string.acct_signin), false);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, WRAP);
        glp.topMargin = dp(12);
        welcomeBox.addView(google, glp);
        google.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                routed = true;
                startActivity(new Intent(EntryActivity.this, AccountActivity.class));
            }
        });

        TextView stremio = Theme.pill(this, getString(R.string.source_stremio), false);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        stlp.topMargin = dp(12);
        welcomeBox.addView(stremio, stlp);
        stremio.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSource(Source.STREMIO); }
        });

        TextView stalker = Theme.pill(this, getString(R.string.source_stalker), false);
        LinearLayout.LayoutParams sklp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sklp.topMargin = dp(12);
        welcomeBox.addView(stalker, sklp);
        stalker.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSource(Source.STALKER); }
        });
        return root;
    }

    private void openSource(int type) {
        routed = true;
        Intent i = new Intent(this, SourceActivity.class);
        i.putExtra("editIndex", -1);
        i.putExtra("forceMode", type);
        startActivity(i);
    }

    private static View firstFocusable(View v) {
        if (v == null) return null;
        if (v.isFocusable() && v.getVisibility() == View.VISIBLE) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstFocusable(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    private void route() {
        if (isFinishing()) return;
        if (StoreSources.loadSource() == null) {
            // Fresh signed-in device (TV after pairing): pull the account's
            // sources BEFORE showing setup choices, instead of dead-ending
            // on the welcome box.
            if (!entrySyncTried && SbSync.signedIn()
                    && StoreSources.sourcesWipedAt() <= 0) {
                entrySyncTried = true;
                welcomeBox.setVisibility(View.GONE);
                if (splashView != null) splashView.restart();
                SbSync.syncNow((ok, msg) -> {
                    if (isFinishing()) return;
                    routed = false; // allow onResume re-route after a pull
                    route();
                });
                return;
            }
            if (splashView != null) { splashView.stop(); splashView.setVisibility(View.GONE); }
            welcomeBox.setVisibility(View.VISIBLE);
            // First focus on the first setup choice so the remote never starts dead.
            welcomeBox.post(new Runnable() {
                @Override public void run() {
                    View f = firstFocusable(welcomeBox);
                    if (f != null) f.requestFocus();
                }
            });
            return;
        }
        // Old sync merges could leave a second, uuid-less copy of the same profile;
        // clean it before deciding whether the picker is needed.
        StoreProfiles.healProfiles();
        routed = true;
        if (splashView != null) splashView.stop();
        if (StoreProfiles.profiles().size() > 1) {
            Intent i = new Intent(this, ProfilesActivity.class);
            i.putExtra("entry", true);
            startActivity(i);
        } else {
            startActivity(new Intent(this, HomeActivity.class));
        }
        // Approved 600ms fade into the next screen.
        overridePendingTransition(R.anim.splash_fade_in, R.anim.splash_fade_out);
        finish();
    }
}
