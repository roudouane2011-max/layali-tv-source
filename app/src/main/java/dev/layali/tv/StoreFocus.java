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
public final class StoreFocus extends Store {
    StoreFocus() {}

    // ---- cross-process focus memory (N1) -------------------------------
    // The live focus key lives on the View tree; this survives the process
    // being killed while the player is in front (routine on a 1.6 GB TV).
    // FocusMemory owns packing, validation and the 24 h expiry.

    /**
     * Last saved focus key for a prefs SLOT (build it with
     * FocusMemory.slot(...)), or null when absent/stale. Takes the slot
     * itself so the caller and the store cannot disagree about the name.
     */
    public static String focusKey(String slot) {
        SharedPreferences p = Store.sp();
        if (p == null || !validSlot(slot)) return null;
        return FocusMemory.unpack(p.getString(slot, null), System.currentTimeMillis());
    }

    /** Persist a slot's focus key (no-op for unusable keys). */
    public static void putFocusKey(String slot, String key) {
        SharedPreferences p = Store.sp();
        String packed = FocusMemory.pack(System.currentTimeMillis(), key);
        if (p == null || !validSlot(slot) || packed == null) return;
        try {
            // commit(), not apply(): this runs in onPause, right before the
            // system may kill the process while the player is in front —
            // exactly the case this memory exists for.
            p.edit().putString(slot, packed).commit();
        } catch (Throwable ignored) {
            // a failed focus write must never break a pause
        }
    }

    /** Forget a slot's focus key (called when the screen finishes). */
    public static void clearFocusKey(String slot) {
        SharedPreferences p = Store.sp();
        if (p == null || !validSlot(slot)) return;
        p.edit().remove(slot).apply();
    }

    private static boolean validSlot(String slot) {
        return slot != null && slot.startsWith("fk_") && slot.length() <= 64;
    }
}
