package dev.layali.tv;

import android.content.Context;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Common provider-category dictionary display (owner 2026-12-16): generic
 * categories show in the UI language; anything else keeps the provider's
 * original name. Stored group keys never change.
 *
 *  Perf (owner field report v1.86: main thread blocked 3.5s through
 *  display/cleanGroup): display() is called per chip and per card bind
 *  for the same categories over and over. The resolved (cleaned name,
 *  string resource) pair is kept in a bounded LRU cache; the localized
 *  string itself is still fetched from the Context on every call, so a
 *  language change can never serve a stale translation. */
public final class CategoryLabels {
    private CategoryLabels() {}

    private static final int CACHE_MAX = 1024;
    private static final int MAX_KEY = 256;

    private static final class Resolved {
        final String cleaned;
        final int resId; // 0 = show cleaned as-is
        Resolved(String cleaned, int resId) {
            this.cleaned = cleaned; this.resId = resId;
        }
    }

    private static final LinkedHashMap<String, Resolved> CACHE =
            new LinkedHashMap<String, Resolved>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(
                        Map.Entry<String, Resolved> eldest) {
                    return size() > CACHE_MAX;
                }
            };

    static int cacheSizeForTest() {
        synchronized (CACHE) { return CACHE.size(); }
    }

    /** Display name for built-in free sources; stored label stays stable id. */
    public static String freeName(Context c, String stored) {
        if (FreeCatalog.TV_LABEL.equals(stored)) return c.getString(R.string.free_tv_name);
        if (FreeCatalog.NATURE_LABEL.equals(stored)) return c.getString(R.string.free_nature_name);
        if (FreeCatalog.RADIO_LABEL.equals(stored)) return c.getString(R.string.free_radio_name);
        return stored;
    }

    private static final java.util.regex.Pattern SEMI =
            java.util.regex.Pattern.compile("\\s*;\\s*");

    public static String display(Context c, String category) {
        if (category == null) return "";
        Resolved r = null;
        if (category.length() <= MAX_KEY) {
            synchronized (CACHE) { r = CACHE.get(category); }
        }
        if (r == null) {
            r = resolve(category);
            if (category.length() <= MAX_KEY) {
                synchronized (CACHE) { CACHE.put(category, r); }
            }
        }
        if (r.resId != 0) return c.getString(r.resId);
        // Providers join multi-genre groups with ';': show a readable list.
        return r.cleaned.indexOf(';') < 0 ? r.cleaned
                : SEMI.matcher(r.cleaned).replaceAll(" \u00B7 ");
    }

    private static Resolved resolve(String category) {
        // Strip |XX| pipes / shelf labels / typo aliases first, so a raw
        // provider category never reaches the screen uncleaned.
        String cleaned = HeroPolicy.cleanGroup(category, "");
        if (cleaned.isEmpty()) return new Resolved("", 0);
        String k = CategoryOrderPolicy.labelKey(cleaned);
        if (k == null) return new Resolved(cleaned, 0);
        int r;
        switch (k) {
            case "cat_action": r = R.string.cat_action; break;
            case "cat_algeria": r = R.string.cat_algeria; break;
            case "cat_arab": r = R.string.cat_arab; break;
            case "cat_bein_ent": r = R.string.cat_bein_ent; break;
            case "cat_bein_sports": r = R.string.cat_bein_sports; break;
            case "cat_comedy": r = R.string.cat_comedy; break;
            case "cat_cooking": r = R.string.cat_cooking; break;
            case "cat_documentary": r = R.string.cat_documentary; break;
            case "cat_drama": r = R.string.cat_drama; break;
            case "cat_education": r = R.string.cat_education; break;
            case "cat_general": r = R.string.cat_general; break;
            case "cat_horror": r = R.string.cat_horror; break;
            case "cat_kids": r = R.string.cat_kids; break;
            case "cat_movies": r = R.string.cat_movies; break;
            case "cat_music": r = R.string.cat_music; break;
            case "cat_nature": r = R.string.cat_nature; break;
            case "cat_news": r = R.string.cat_news; break;
            case "cat_quran": r = R.string.cat_quran; break;
            case "cat_radio": r = R.string.cat_radio; break;
            case "cat_religion": r = R.string.cat_religion; break;
            case "cat_series": r = R.string.cat_series; break;
            case "cat_sports": r = R.string.cat_sports; break;
            case "cat_travel": r = R.string.cat_travel; break;
            default: return new Resolved(cleaned, 0);
        }
        return new Resolved(cleaned, r);
    }
}
