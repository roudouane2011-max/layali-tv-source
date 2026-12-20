package dev.layali.tv;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Adult-content detection from channel name/group keywords. Pure Java (unit-testable).
 *  Word-token matching avoids false positives from substrings (e.g. "Essex"/"Sussex" != "sex"). */
public final class ContentFilter {
    private ContentFilter() {}

    private static final Set<String> ADULT_WORDS = new HashSet<>();
    static {
        String[] w = {"adult", "xxx", "porn", "porno", "pornography", "sex", "erotic", "erotica",
                "nude", "naked", "playboy", "hardcore", "hentai", "milf",
                "brazzers", "pornhub", "xvideos", "redtube", "youporn", "bangbros", "realitykings",
                "dorcel", "hustler", "wicked", "penthouse", "teamskeet", "naughtyamerica", "mycamtv",
                "extasy", "ecstasy", "xhamster", "redlight", "pinktv",
                "\u0644\u0644\u0643\u0628\u0627\u0631"}; // للكبار
        for (String s : w) ADULT_WORDS.add(s);
    }

    private static final String[] ADULT_PHRASES = {"18+", "+18", "x-rated", "x rated",
            "\u0644\u0644\u0643\u0628\u0627\u0631"};

    /** True when the channel name or group marks it as adult (+18) content. */
    public static boolean isAdult(Channel c) {
        if (c == null) return false;
        String hay = ((c.name == null ? "" : c.name) + " " + (c.group == null ? "" : c.group))
                .toLowerCase(Locale.ROOT);
        for (String p : ADULT_PHRASES) {
            if (hay.contains(p)) return true;
        }
        // Manual token scan (no String.split/Pattern): this runs per channel over the
        // whole catalogue under heap pressure — regex split was the OOM crash site.
        StringBuilder tok = new StringBuilder();
        for (int i = 0; i <= hay.length(); i++) {
            char ch = i < hay.length() ? hay.charAt(i) : ' ';
            boolean alnum = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || (ch >= '\u0600' && ch <= '\u06FF');
            if (alnum) {
                tok.append(ch);
            } else if (tok.length() > 0) {
                String t = tok.toString();
                tok.setLength(0);
                if (ADULT_WORDS.contains(t)) return true;
                // Merged tokens like "adulttv"/"pornstar" still signal adult content;
                // this stays substring-safe for unrelated words (e.g. "essex" has neither).
                if (t.startsWith("adult") || t.contains("porn")) return true;
            }
        }
        return false;
    }
}
