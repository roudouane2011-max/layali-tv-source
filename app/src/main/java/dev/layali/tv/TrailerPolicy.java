package dev.layali.tv;

import java.util.Locale;

/**
 * Pure rules for provider-supplied trailer links (Xtream movie/series info).
 * Accepts only http(s) links, www hosts and bare YouTube ids; anything else
 * is dropped so nothing is guessed or invented. No Android types.
 */
public final class TrailerPolicy {
    private TrailerPolicy() {}

    /** Settings value for provider trailers: only 1 (on) enables them;
     *  the default 0 keeps provider promo content out (owner 2026-12-23). */
    public static boolean enabled(int settingValue) {
        return settingValue == 1;
    }

    /** Normalize a provider trailer value to an https link, or "" when unusable. */
    public static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("http://") || low.startsWith("https://")) return s;
        if (low.startsWith("//")) return "https:" + s;
        if (low.startsWith("www.") || low.startsWith("youtube.com/")
                || low.startsWith("m.youtube.com/") || low.startsWith("youtu.be/")) {
            return "https://" + s;
        }
        if (isYoutubeId(s)) return "https://www.youtube.com/watch?v=" + s;
        return "";
    }

    /** True for an 11-character YouTube video id (letters, digits, '-' and '_'). */
    public static boolean isYoutubeId(String s) {
        if (s == null || s.length() != 11) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    /** YouTube video id from a watch / youtu.be / embed / shorts / live link, else "". */
    public static String youtubeId(String url) {
        String s = normalize(url);
        if (s.isEmpty()) return "";
        String low = s.toLowerCase(Locale.ROOT);
        String id = "";
        if (low.contains("youtu.be/")) id = after(s, low, "youtu.be/");
        else if (low.contains("watch?v=")) id = after(s, low, "watch?v=");
        else if (low.contains("/embed/")) id = after(s, low, "/embed/");
        else if (low.contains("/shorts/")) id = after(s, low, "/shorts/");
        else if (low.contains("/live/")) id = after(s, low, "/live/");
        int cut = 0;
        while (cut < id.length()) {
            char c = id.charAt(cut);
            if (c == '&' || c == '?' || c == '/' || c == '#') break;
            cut++;
        }
        id = id.substring(0, cut);
        return isYoutubeId(id) ? id : "";
    }

    /** Text after the marker, keeping the original letter case of the id. */
    private static String after(String s, String low, String marker) {
        int i = low.indexOf(marker);
        return i < 0 ? "" : s.substring(i + marker.length());
    }
}
