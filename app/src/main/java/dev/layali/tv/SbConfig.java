package dev.layali.tv;

/**
 * Supabase account (same project as Siro, separate layali_* tables).
 * Only the publishable (anon) key ships in the app — it is public by
 * design; Row Level Security in layali-supabase-schema.sql is what
 * protects user data. Nothing for the customer to paste: this is
 * the sellable sign-in path. Plain HTTPS
 * REST only — no Play Services — so it works on cheap TV boxes.
 */
public final class SbConfig {
    public static final String PROJECT_URL =
        "https://wefufbgbkjpdvrohfodt.supabase.co";
    public static final String ANON_KEY =
        "sb_publishable_qdIXVwUObK022M6A01999g__sz2Lu2o";
    /** Must be in the Supabase Auth redirect allow-list (owner step). */
    public static final String REDIRECT_URI = "layali://auth-callback";

    private SbConfig() {}

    public static boolean configured() {
        return configured(PROJECT_URL, ANON_KEY);
    }

    public static boolean configured(String url, String key) {
        return url != null && url.startsWith("https://")
            && key != null && key.length() > 20;
    }
}
