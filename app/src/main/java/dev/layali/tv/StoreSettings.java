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
public final class StoreSettings extends Store {
    StoreSettings() {}

    // ---- built-in free catalogue toggle (point 3); default ON so a fresh
    // install has legal content before any subscription is added ----
    public static boolean freeCatalogOn() {
        return !Distribution.PLAY && (sp == null || sp.getBoolean("free_catalog_on", true));
    }

    public static void setFreeCatalogOn(boolean on) {
        if (sp != null) sp.edit().putBoolean("free_catalog_on", on).apply();
    }

    // ---- provider promo trailers (owner decision 2026-12-23): external
    // content from the provider panel, so OFF by default; the Settings
    // toggle ("providertrailers": 0=off, 1=on) is the only way in ----
    public static boolean providerTrailersOn() {
        return sp != null && sp.getInt("set_providertrailers", 0) == 1;
    }


    // ---- plain (non-sensitive) settings ----
    public static int settingInt(String key, int def) { return sp.getInt("set_" + key, def); }

    public static boolean hasSetting(String key) { return sp.contains("set_" + key); }

    /** Hide unavailable (dead-health or disconnected-source) channels. Default ON:
     *  untouched installs hide them; the Settings toggle can turn showing back on. */
    public static boolean hideUnavailable() {
        return sp.contains("set_hidebad") ? sp.getInt("set_hidebad", 1) == 1 : true;
    }

    public static void putSetting(String key, int value) {
        // v1.115: one edit, one apply. The old path applied twice
        // (value, then markSyncDirty) and every apply rewrites the
        // whole prefs file — which also holds encrypted sources and
        // history — so a settings tap queued two full-file writes
        // behind sync/catalog writes and could stall for seconds.
        sp.edit().putInt("set_" + key, value)
                .putLong("set_at_" + key, System.currentTimeMillis())
                .putInt("sync_dirty", 1).apply();
    }

    /** Remote apply: keep the sender's timestamp so last-write-wins compares fairly. */
    public static void putSettingRemote(String key, int value, long at) {
        sp.edit().putInt("set_" + key, value).putLong("set_at_" + key, at).apply();
    }

    public static long settingAt(String key) { return sp.getLong("set_at_" + key, 0); }
}
