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
public final class StorePins extends Store {
    StorePins() {}

    // ---- kids mode + entry PIN (hash only, PIN never leaves this device) ----

    // P0 perf (council): isKidsProfile is called per catalogue item via
    // adult filtering; readProfiles() re-parsed the profiles JSON every
    // call. Cache keyed by (current profile, raw profiles string) — any
    // profile write changes the raw string and invalidates naturally.
    private static int kidsCacheProfile = Integer.MIN_VALUE;
    private static String kidsCacheRaw;
    private static boolean kidsCacheValue;

    public static boolean isKidsProfile() {
        synchronized (Store.class) {
            String raw = sp == null ? null : sp.getString("profiles", null);
            if (currentProfile == kidsCacheProfile
                    && (raw == null ? kidsCacheRaw == null : raw.equals(kidsCacheRaw)))
                return kidsCacheValue;
            boolean kids = false;
            for (StoreProfiles.ProfileInfo p : StoreProfiles.readProfiles()) if (p.id == currentProfile) { kids = p.kids; break; }
            kidsCacheProfile = currentProfile;
            kidsCacheRaw = raw;
            kidsCacheValue = kids;
            return kids;
    
        }
    }

    public static boolean profileHasPin(int id) {
        synchronized (Store.class) {
            for (StoreProfiles.ProfileInfo p : StoreProfiles.readProfiles()) {
                if (p.id == id) return p.pinHash != null && !p.pinHash.isEmpty();
            }
            return false;
    
        }
    }

    // PIN hashing: PBKDF2-HMAC-SHA256, per-PIN random salt (phase 0; was unsalted SHA-256).
    // Stored format: pbkdf2$<iterations>$<salt b64>$<hash b64>. Legacy SHA-256 hashes
    // still verify once and are upgraded in place on success.
    private static final int PIN_ITERATIONS = 60000;

    public static String hashPin(String pin) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            byte[] dk = pbkdf2(pin == null ? "" : pin, salt, PIN_ITERATIONS);
            return "pbkdf2$" + PIN_ITERATIONS + "$"
                    + android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP) + "$"
                    + android.util.Base64.encodeToString(dk, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] pbkdf2(String pin, byte[] salt, int iterations) throws Exception {
        javax.crypto.spec.PBEKeySpec spec =
                new javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iterations, 256);
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
    }

    private static String legacyHashPin(String pin) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("layali-pin:" + (pin == null ? "" : pin))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean pinMatches(String stored, String pin) {
        if (stored == null || stored.isEmpty()) return false;
        try {
            if (stored.startsWith("pbkdf2$")) {
                String[] parts = stored.split("\\$");
                if (parts.length != 4) return false;
                int iters = Integer.parseInt(parts[1]);
                byte[] salt = android.util.Base64.decode(parts[2], android.util.Base64.NO_WRAP);
                byte[] want = android.util.Base64.decode(parts[3], android.util.Base64.NO_WRAP);
                byte[] got = pbkdf2(pin, salt, iters);
                return java.security.MessageDigest.isEqual(want, got);
            }
            return legacyHashPin(pin).equals(stored);
        } catch (Exception e) {
            return false;
        }
    }

    // ---- PIN attempt lockout (PinPolicy) ----
    // Keys: "pin_fail_<profileId>" -> "<consecutiveFails>|<lastFailAtMs>".
    // Without this, the kids gate could be tried until it opened.

    /** {consecutiveFails, lastFailAtMs} — epoch ms needs a long. */
    private static long[] readPinFails(int id) {
        if (sp == null) return new long[]{0L, 0L};
        String raw = sp.getString("pin_fail_" + id, "");
        if (raw == null || raw.isEmpty()) return new long[]{0L, 0L};
        int bar = raw.indexOf('|');
        if (bar <= 0) return new long[]{0L, 0L};
        try {
            int fails = Integer.parseInt(raw.substring(0, bar).trim());
            long last = Long.parseLong(raw.substring(bar + 1).trim());
            return new long[]{Math.max(0L, fails), last};
        } catch (Exception e) {
            return new long[]{0L, 0L};
        }
    }

    private static void writePinFails(int id, int fails, long lastFailAt) {
        if (sp == null) return;
        if (fails <= 0) sp.edit().remove("pin_fail_" + id).apply();
        else sp.edit().putString("pin_fail_" + id, fails + "|" + lastFailAt).apply();
    }

    /** Alias kept for the PIN-set path: a new PIN forgets old failures. */

    /** Milliseconds the PIN pad stays locked (0 = usable). */
    public static long pinLockedMs(int id) {
        synchronized (Store.class) {
            if (sp == null) return 0L;
            long[] s = readPinFails(id);
            return PinPolicy.lockRemainingMs((int) s[0], s[1], System.currentTimeMillis());
    
        }
    }

    public static void clearPinFails(int id) {
        synchronized (Store.class) {
            writePinFails(id, 0, 0L);
    
        }
    }

    public static boolean verifyPin(int id, String pin) {
        synchronized (Store.class) {
            String p = pin == null ? "" : pin.trim();
            long now = System.currentTimeMillis();
            long[] state = readPinFails(id);
            int fails = (int) state[0];
            long lastFailAt = state[1];
            // Locked pad: refuse even a CORRECT pin (the gate is the delay).
            if (PinPolicy.locked(fails, lastFailAt, now)) return false;
            List<StoreProfiles.ProfileInfo> list = StoreProfiles.readProfiles();
            for (StoreProfiles.ProfileInfo prof : list) {
                if (prof.id == id) {
                    if (!pinMatches(prof.pinHash, p)) {
                        writePinFails(id, PinPolicy.afterFailure(fails, lastFailAt, now), now);
                        return false;
                    }
                    clearPinFails(id);
                    if (prof.pinHash != null && !prof.pinHash.startsWith("pbkdf2$")) {
                        prof.pinHash = hashPin(p); // upgrade legacy hash in place
                        StoreProfiles.writeProfiles(list);
                    }
                    return true;
                }
            }
            return false;
    
        }
    }

    public static void setProfileKids(int id, boolean kids) {
        synchronized (Store.class) {
            List<StoreProfiles.ProfileInfo> list = StoreProfiles.readProfiles();
            long now = System.currentTimeMillis();
            for (StoreProfiles.ProfileInfo p : list) if (p.id == id) {
                if (p.kids != kids) { p.kids = kids; p.updatedAt = now; }
            }
            StoreProfiles.writeProfiles(list);
    
        }
    }

    /** Empty pin clears the PIN. */
    public static void setProfilePin(int id, String pin) {
        synchronized (Store.class) {
            String h = pin == null || pin.trim().isEmpty() ? "" : hashPin(pin.trim());
            List<StoreProfiles.ProfileInfo> list = StoreProfiles.readProfiles();
            for (StoreProfiles.ProfileInfo p : list) if (p.id == id) p.pinHash = h;
            StoreProfiles.writeProfiles(list);
            clearPinFails(id); // a new PIN (or a cleared one) forgets old failures
    
        }
    }

    // ---- per-profile PIN lock lists (channels + categories, device-local) ----
    // A locked channel asks for the profile PIN before the player plays it.
    // Keys are per profile id, so switching profiles never shares locks.

    static String lockKey(int id, String kind) { return "lock_" + kind + "_" + id; }

    public static Set<String> lockedChannels(int id) {
        synchronized (Store.class) {
            Set<String> s = sp == null ? null : sp.getStringSet(lockKey(id, "ch"), null);
            return s == null ? new HashSet<String>() : new HashSet<>(s);
    
        }
    }

    public static Set<String> lockedGroups(int id) {
        synchronized (Store.class) {
            Set<String> s = sp == null ? null : sp.getStringSet(lockKey(id, "grp"), null);
            return s == null ? new HashSet<String>() : new HashSet<>(s);
    
        }
    }

    public static void setLockedChannels(int id, Set<String> keys) {
        synchronized (Store.class) {
            if (sp == null) return;
            if (keys == null || keys.isEmpty()) sp.edit().remove(lockKey(id, "ch")).apply();
            else sp.edit().putStringSet(lockKey(id, "ch"), new HashSet<>(keys)).apply();
    
        }
    }

    public static void setLockedGroups(int id, Set<String> groups) {
        synchronized (Store.class) {
            if (sp == null) return;
            if (groups == null || groups.isEmpty()) sp.edit().remove(lockKey(id, "grp")).apply();
            else sp.edit().putStringSet(lockKey(id, "grp"), new HashSet<>(groups)).apply();
    
        }
    }

    /** True when the current profile locks this channel by key or by category. */
    public static boolean isChannelLocked(Channel c) {
        synchronized (Store.class) {
            if (c == null || sp == null) return false;
            int pid = currentProfile;
            Set<String> ch = lockedChannels(pid);
            Set<String> gr = lockedGroups(pid);
            if (!ProfileLockPolicy.hasAny(ch, gr)) return false;
            return ProfileLockPolicy.locked(ch, gr, c.key(), c.group);
    
        }
    }

    /** Flip the current profile's lock on this channel key. */
    public static void toggleChannelLock(Channel c) {
        synchronized (Store.class) {
            if (c == null || sp == null) return;
            setLockedChannels(currentProfile,
                    ProfileLockPolicy.toggle(lockedChannels(currentProfile), c.key()));
    
        }
    }
}
