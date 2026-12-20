package dev.layali.tv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Deep-link return from Supabase Google sign-in
 * (layali://auth-callback?code=…). Exchanges the PKCE code for a
 * session, runs the first sync (guest merge), then opens Account.
 */
public class AuthCallbackActivity extends LayaliActivity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store.init(this);
        Uri data = getIntent() == null ? null : getIntent().getData();
        String code = data == null ? null : data.getQueryParameter("code");
        SbSync.handleCallback(code, (ok, msg) -> {
            Toast.makeText(this, SbMessages.describe(this, msg),
                Toast.LENGTH_LONG).show();
            Intent i = new Intent(this, AccountActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            finish();
        });
    }
}
