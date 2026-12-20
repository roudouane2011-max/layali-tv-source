package dev.layali.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.Locale;

/** Explicit app language (Settings > System): Arabic / English.
 *  Absent setting = device language (pre-existing behaviour preserved).
 *  OWNER RULE (2026-12-16): numbers are ALWAYS Western digits 123456789
 *  in Arabic and English alike — never Arabic-Indic. Every locale this
 *  app installs therefore carries the latn numbering system, so resource
 *  %d formatting, String.format, dates, counts, years, ratings, PIN and
 *  profile numbers all render 123. */
public final class AppLocale {
    private AppLocale() {}

    /** Locale for a language code with Western (latn) digits forced. */
    public static Locale localeFor(String lang) {
        return new Locale.Builder()
                .setLanguage(lang)
                .setExtension(Locale.UNICODE_LOCALE_EXTENSION, "nu-latn")
                .build();
    }

    /** Stored index, or -1 when the user never chose (device language). */
    public static int storedIndex(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences("itpv", Context.MODE_PRIVATE);
            if (!sp.contains("set_applang")) return -1;
            return sp.getInt("set_applang", 0);
        } catch (Exception e) { return -1; }
    }

    /** Index to display: stored choice, else derived from current locale. */
    public static int displayIndex(Context c) {
        int s = storedIndex(c);
        if (s >= 0) return s;
        return SettingsPolicy.langIndexFor(Locale.getDefault().getLanguage());
    }

    public static Context wrap(Context base) {
        int idx = storedIndex(base);
        // Even with no stored choice, force latn digits on the device
        // language so an Arabic device never shows Arabic-Indic numerals.
        // v1.93: ar/en only. Unset choice = Arabic default (settings
        // shows index 0); device French must not leak English+LTR.
        String lang = idx >= 0 ? SettingsPolicy.langCode(idx) : "ar";
        if (lang == null || lang.isEmpty()) lang = "en";
        Locale locale = localeFor(lang);
        Locale.setDefault(locale);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(locale);
        cfg.setLayoutDirection(locale);
        return base.createConfigurationContext(cfg);
    }
}
