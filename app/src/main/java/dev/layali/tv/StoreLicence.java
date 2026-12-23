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
public final class StoreLicence extends Store {
    StoreLicence() {}

    // ---- licence/trial (prepared; enforcement off until server live) ----
    public static boolean licenceEnforced() {
        return sp != null && sp.getBoolean("licence_enforced", false);
    }
    public static boolean licensed() {
        return sp != null && sp.getBoolean("licensed", false);
    }
    public static long trialStartMs() {
        return sp == null ? 0 : sp.getLong("trial_start_ms", 0);
    }
    public static LicencePolicy.State licenceState() {
        return LicencePolicy.state(licenceEnforced(), licensed(),
                trialStartMs(), System.currentTimeMillis());
    }
}
