package dev.layali.tv;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import dev.layali.tv.guard.Guard;

/**
 * Watch-Next deep link target (point 3): layali://watchnext/&lt;key&gt;
 * resumes the item from the catalogue; unknown keys land on Home
 * honestly.
 *
 * v1.103 fix: resolution is asynchronous with a deadline. The old
 * implementation called CatalogSources.ensureLoaded() (which only
 * *posts* the load) and then walked Catalog.get().all() on the same
 * UI frame — on a cold start that list is empty, so every external
 * Watch-Next tap showed "missing" and dumped the user on Home. Now:
 * DB first (instant, works cold), then the resident catalogue until a
 * deadline, then the honest fallback. The kids/+18 gate still applies.
 */
public class DeepLinkActivity extends LayaliActivity {

    /** How long to keep waiting for the resident catalogue after the
     *  DB miss (a key that is not in the snapshot yet). */
    private static final long WAIT_MS = 12_000L;
    private static final long POLL_MS = 120L;

    private volatile boolean alive = true;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Visible waiting state on the brand background — never a
        // silent black screen while the catalogue resolves.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Theme.BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        ProgressBar spin = new ProgressBar(this);
        col.addView(spin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView msg = Theme.text(this, getString(R.string.state_loading),
                16, Theme.MUTED, false);
        msg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Theme.dp(this, 16);
        col.addView(msg, mlp);
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);
        Store.init(this);
        final String key = WatchNextPolicy.keyFrom(getIntent() == null ? null
                : String.valueOf(getIntent().getData()));
        CatalogSources.ensureLoaded(this);
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final Channel found = resolve(key, app);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!alive || isFinishing()) return;
                        open(found);
                    }
                });
            }
        }, "layali-deeplink").start();
    }

    @Override protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    /** DB first, then the resident catalogue until the deadline. */
    private Channel resolve(String key, Context app) {
        if (key == null || key.isEmpty()) return null;
        Channel found = null;
        try {
            CatalogDb db = new CatalogDb(app);
            try {
                found = db.findByKey(key);
            } finally {
                db.close();
            }
        } catch (Throwable t) {
            Guard.ignored("deeplink", t);
        }
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (found == null && alive && System.currentTimeMillis() < deadline) {
            List<Channel> all = Catalog.get().all();
            for (int i = 0; i < all.size(); i++) {
                Channel c = all.get(i);
                if (c != null && key.equals(c.key())) { found = c; break; }
            }
            if (found == null) {
                try {
                    Thread.sleep(POLL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        // v1.93: deep link must not bypass the kids/adult gate.
        if (found != null && CatalogAlternatives.isAdultBlocked(found)) return null;
        return found;
    }

    private void open(Channel found) {
        if (found != null) {
            List<Channel> one = new ArrayList<>();
            one.add(found);
            Catalog.get().setPlaylist(one);
            Intent i = new Intent(this, PlayerActivity.class);
            i.putExtra("pos", 0);
            startActivity(i);
        } else {
            Toast.makeText(this, R.string.watchnext_missing, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, HomeActivity.class));
        }
        finish();
    }
}
