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
public final class StoreSync extends Store {
    StoreSync() {}

    // ---- sync dirty flag: any local mutation that has not been uploaded yet ----
    public static void markSyncDirty() {
        synchronized (Store.class) {
            if (sp != null) sp.edit().putInt("sync_dirty", 1).apply();
    
        }
    }

    public static boolean syncDirty() {
        synchronized (Store.class) {
            return sp != null && sp.getInt("sync_dirty", 0) == 1;
    
        }
    }

    public static void clearSyncDirty() {
        synchronized (Store.class) {
            if (sp != null) sp.edit().putInt("sync_dirty", 0).apply();
    
        }
    }
}
