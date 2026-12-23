package dev.layali.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local persistence. The source (link / password) is AES-GCM encrypted with an Android Keystore key. */
public final class StoreSession extends Store {
    StoreSession() {}

    /**
     * One-time upgrade purge (v1.14): the removed secondary account path
     * left tokens, client config and sync gates in prefs. Delete exactly
     * those keys; local sources/profiles/settings are untouched.
     */
    static void purgeLegacyAccountKeys() {
        try {
            java.util.Set<String> keys = sp.getAll().keySet();
            SharedPreferences.Editor ed = null;
            for (String k : keys) {
                if (k.startsWith("oauth") || k.equals("sync_wrap")
                        || k.equals("sync_last_at") || k.equals("sync_src_at")
                        || k.equals("sync_remote_ver")
                        || k.equals("sync_status_code")
                        || k.equals("sync_status_at")
                        || k.equals("account_email")
                        || k.equals("account_name")
                        || k.equals("account_sub")) {
                    if (ed == null) ed = sp.edit();
                    ed.remove(k);
                }
            }
            if (ed != null) ed.commit();
        } catch (Exception ignored) { Guard.ignored("store", ignored); }
    }

    // ---- Supabase session (encrypted with the device key; never synced) ----
    public static void saveSbSession(String json) {
        synchronized (Store.class) {
            try {
                if (json == null) sp.edit().remove("sb_session").commit();
                else sp.edit().putString("sb_session", StoreSources.encrypt(json)).commit();
            } catch (Exception e) {
                Guard.log(Level.ERROR, "store", "saveSbSession failed: " + e.getClass().getSimpleName());
            }
    
        }
    }

    public static String loadSbSession() {
        synchronized (Store.class) {
            try {
                String enc = sp.getString("sb_session", null);
                return enc == null ? null : StoreSources.decrypt(enc);
            } catch (Exception e) {
                return null;
            }
    
        }
    }

    public static String accountPref(String key) { return sp.getString(key, ""); }

    public static void putAccountPref(String key, String value) { sp.edit().putString(key, value == null ? "" : value).apply(); }
}
