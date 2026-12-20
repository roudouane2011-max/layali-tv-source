package dev.layali.tv;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Watch-Next deep link target (point 3): layali://watchnext/<key> resumes
 * the item from the loaded catalogue; unknown keys land on Home honestly.
 */
public class DeepLinkActivity extends LayaliActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store.init(this);
        String key = WatchNextPolicy.keyFrom(getIntent() == null ? null
                : String.valueOf(getIntent().getData()));
        Catalog.get().ensureLoaded(this);
        Channel found = null;
        for (Channel c : Catalog.get().all()) {
            if (c.key().equals(key)) { found = c; break; }
        }
        // v1.93: deep link must not bypass kids/adult gate.
        if (found != null && Catalog.get().isAdultBlocked(found)) found = null;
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
