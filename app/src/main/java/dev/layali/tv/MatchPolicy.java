package dev.layali.tv;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Top-match Hero rules (pure, JVM-tested). Fixtures come from
 * openfootball football.json (CC0 public domain, no key). No score or
 * minute is ever invented: state is derived from the clock window only.
 */
public final class MatchPolicy {
    private MatchPolicy() {}

    public static final long WINDOW_MS = 72L * 3600_000L;      // next top match
    public static final long LIVE_WINDOW_MS = 130L * 60_000L;   // kickoff..+130m
    public static final long REMIND_BEFORE_MS = 10L * 60_000L;
    public static final long CACHE_FRESH_MS = 6L * 3600_000L;

    public static final int STATE_UPCOMING = 0;
    public static final int STATE_LIVE = 1;
    public static final int STATE_FINISHED = 2;

    /** One fixture. kickoffMs is absolute epoch ms (league-local time
     *  converted at parse). hasTime=false: source gave a date only. */
    public static final class Fixture {
        public final String league;   // code: en.1 es.1 de.1 it.1 fr.1
        public final String team1, team2;
        public final long kickoffMs;
        public final boolean hasTime;
        public Fixture(String league, String team1, String team2,
                       long kickoffMs, boolean hasTime) {
            this.league = league == null ? "" : league;
            this.team1 = team1 == null ? "" : team1.trim();
            this.team2 = team2 == null ? "" : team2.trim();
            this.kickoffMs = kickoffMs;
            this.hasTime = hasTime;
        }
        public String id() {
            return league + "|" + team1 + "|" + team2 + "|" + kickoffMs;
        }
    }

    // ------------------------------------------------------------ season / time
    /** Season folder for a date: Aug..Dec -> YYYY-YY, Jan..Jul -> (YYYY-1)-YY. */
    public static String seasonFolder(long nowMs) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Africa/Algiers"));
        c.setTimeInMillis(nowMs);
        int y = c.get(Calendar.YEAR);
        int m = c.get(Calendar.MONTH); // 0-based; August = 7
        int start = m >= 7 ? y : y - 1;
        return String.format(Locale.ROOT, "%04d-%02d", start, (start + 1) % 100);
    }

    public static String leagueTimeZone(String league) {
        return "en.1".equals(league) ? "Europe/London" : "Europe/Paris";
    }

    /** "2026-12-19" + "15:00" in the league zone -> epoch ms. -1 on bad input.
     *  Date-only fixtures anchor at 20:00 league time for ordering only;
     *  hasTime=false keeps the UI from presenting it as a real kickoff. */
    public static long kickoffMs(String league, String date, String time) {
        if (date == null || date.length() < 10) return -1;
        try {
            int y = Integer.parseInt(date.substring(0, 4));
            int mo = Integer.parseInt(date.substring(5, 7));
            int d = Integer.parseInt(date.substring(8, 10));
            int hh = 20, mm = 0;
            if (time != null && time.length() >= 5) {
                hh = Integer.parseInt(time.substring(0, 2));
                mm = Integer.parseInt(time.substring(3, 5));
            }
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone(leagueTimeZone(league)));
            c.set(Calendar.YEAR, y);
            c.set(Calendar.MONTH, mo - 1);
            c.set(Calendar.DAY_OF_MONTH, d);
            c.set(Calendar.HOUR_OF_DAY, hh);
            c.set(Calendar.MINUTE, mm);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return -1;
        }
    }

    public static int stateOf(Fixture f, long nowMs) {
        if (f == null) return STATE_FINISHED;
        if (nowMs < f.kickoffMs) return STATE_UPCOMING;
        if (nowMs <= f.kickoffMs + LIVE_WINDOW_MS) return STATE_LIVE;
        return STATE_FINISHED;
    }

    /** In the slide window: live now, or kicking off within 72h. */
    public static boolean inWindow(Fixture f, long nowMs) {
        if (f == null) return false;
        int st = stateOf(f, nowMs);
        if (st == STATE_LIVE) return true;
        return st == STATE_UPCOMING && f.kickoffMs - nowMs <= WINDOW_MS;
    }

    /** "21:40:16" / "2d 03:04:05" — Western digits always. */
    public static String countdownText(long diffMs) {
        if (diffMs < 0) diffMs = 0;
        long s = diffMs / 1000L;
        long d = s / 86400L;
        long hh = (s % 86400L) / 3600L;
        long mm = (s % 3600L) / 60L;
        long ss = s % 60L;
        if (d > 0) return String.format(Locale.ROOT, "%dd %02d:%02d:%02d", d, hh, mm, ss);
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hh, mm, ss);
    }

    /** True only inside the real live window (kickoff .. +130m). */
    public static boolean isLive(Fixture f, long nowMs) {
        return stateOf(f, nowMs) == STATE_LIVE;
    }

    /** Total-hours countdown "50:00:00" / "21:40:16" — HH:MM:SS,
     *  Western digits always, hours never rolled into days. */
    public static String countdownHms(long diffMs) {
        if (diffMs < 0) diffMs = 0;
        long sec = diffMs / 1000L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d",
                sec / 3600L, (sec % 3600L) / 60L, sec % 60L);
    }

    /** Kickoff date in Algeria time, "19/12/2026" Western digits. */
    public static String algiersDate(long kickoffMs) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Africa/Algiers"));
        c.setTimeInMillis(kickoffMs);
        return String.format(Locale.ROOT, "%02d/%02d/%04d",
                c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1,
                c.get(Calendar.YEAR));
    }

    // ------------------------------------------------------------ crests (v1.62)
    public static final String CREST_BASE =
            "https://api.elgoleadevl.com/layali/crests/";

    /** Lowercase hyphenated slug: accents folded, every run of
     *  non-alphanumerics becomes one hyphen, edges trimmed.
     *  "Arsenal FC" -> "arsenal-fc", "Paris Saint-Germain" ->
     *  "paris-saint-germain", "Atl\u00e9tico Madrid" -> "atletico-madrid". */
    public static String slugify(String name) {
        if (name == null) return "";
        String n = java.text.Normalizer.normalize(name,
                        java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{Mn}+", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return n;
    }

    /** Team crest URL on our own API; "" when the name has no slug
     *  (UI then keeps the drawn initial shield). */
    public static String teamCrestUrl(String team) {
        if (Distribution.PLAY) return ""; // no unlicensed crests on Play
        String slug = slugify(team);
        return slug.isEmpty() ? "" : CREST_BASE + "team/" + slug + ".png";
    }

    /** League slug from the English league name:
     *  en.1 -> "premier-league", es.1 -> "la-liga", de.1 -> "bundesliga",
     *  it.1 -> "serie-a", fr.1 -> "ligue-1". Unknown code -> slug of it. */
    public static String leagueSlug(String league) {
        switch (league == null ? "" : league) {
            case "en.1": return slugify("Premier League");
            case "es.1": return slugify("La Liga");
            case "de.1": return slugify("Bundesliga");
            case "it.1": return slugify("Serie A");
            case "fr.1": return slugify("Ligue 1");
            case "ucl": return slugify("Champions League");
            default: return slugify(league);
        }
    }

    /** Stadium backdrop on our own API (Wikimedia Commons, CC0/CC BY
     *  licence-filtered server-side, attribution in About). 404 when
     *  no licensed image exists; UI then tries the TheSportsDB test
     *  artwork and finally keeps the drawn stadium. */
    public static final String STADIUM_BASE =
            "https://api.elgoleadevl.com/layali/stadium/";
    public static String stadiumBackdropUrl(String team) {
        String slug = slugify(team);
        if (slug.isEmpty() || team == null) return "";
        try {
            return STADIUM_BASE + "team/" + slug + ".jpg?team=" +
                java.net.URLEncoder.encode(team.trim(), "UTF-8")
                    .replace("+", "%20");
        } catch (Exception e) { return ""; }
    }

    public static String leagueCrestUrl(String league) {
        if (Distribution.PLAY) return "";
        String slug = leagueSlug(league);
        return slug.isEmpty() ? "" : CREST_BASE + "league/" + slug + ".png";
    }

    /** Kickoff clock in Algeria time, "21:00" Western digits. */
    public static String algiersClock(long kickoffMs) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Africa/Algiers"));
        c.setTimeInMillis(kickoffMs);
        return String.format(Locale.ROOT, "%02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /** 0 = today, 1 = tomorrow, else day distance (Algiers calendar). */
    public static int dayDistance(long kickoffMs, long nowMs) {
        Calendar a = Calendar.getInstance(TimeZone.getTimeZone("Africa/Algiers"));
        a.setTimeInMillis(nowMs);
        Calendar b = Calendar.getInstance(TimeZone.getTimeZone("Africa/Algiers"));
        b.setTimeInMillis(kickoffMs);
        a.set(Calendar.HOUR_OF_DAY, 0); a.set(Calendar.MINUTE, 0);
        a.set(Calendar.SECOND, 0); a.set(Calendar.MILLISECOND, 0);
        b.set(Calendar.HOUR_OF_DAY, 0); b.set(Calendar.MINUTE, 0);
        b.set(Calendar.SECOND, 0); b.set(Calendar.MILLISECOND, 0);
        return Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86400000f);
    }

    // ------------------------------------------------------------ scoring
    private static int leagueWeight(String league) {
        switch (league) {
            case "en.1": return 30;
            case "es.1": return 28;
            case "de.1": return 22;
            case "it.1": return 22;
            case "fr.1": return 18;
            case "ucl": return 34;
            default: return 10;
        }
    }

    /** Big-team weight by normalised-name fragment. */
    private static int teamWeight(String name) {
        String n = fold(name);
        String[][] big = {
            {"real madrid", "40"}, {"barcelona", "40"},
            {"manchester city", "36"}, {"liverpool", "36"},
            {"arsenal", "34"}, {"manchester united", "34"},
            {"bayern", "36"}, {"dortmund", "30"},
            {"internazionale", "32"}, {"inter", "32"}, {"milan", "32"},
            {"juventus", "32"}, {"paris saint germain", "34"},
            {"atletico", "30"}, {"chelsea", "30"}, {"tottenham", "28"},
            {"newcastle", "24"}, {"napoli", "26"}, {"roma", "24"},
            {"marseille", "24"}, {"leverkusen", "26"}, {"leipzig", "22"},
            {"sevilla", "20"}, {"valencia", "18"}, {"aston villa", "20"},
            {"monaco", "20"}, {"lyon", "20"}, {"lazio", "20"},
            {"atalanta", "20"}, {"stuttgart", "18"}, {"frankfurt", "18"},
        };
        int best = 0;
        for (String[] b : big)
            if (n.contains(b[0])) best = Math.max(best, Integer.parseInt(b[1]));
        return best;
    }

    private static final String[][] DERBIES = {
        {"real madrid", "barcelona"}, {"real madrid", "atletico"},
        {"barcelona", "atletico"},
        {"manchester city", "liverpool"}, {"manchester city", "manchester united"},
        {"manchester united", "liverpool"}, {"arsenal", "chelsea"},
        {"arsenal", "tottenham"}, {"arsenal", "manchester united"},
        {"arsenal", "manchester city"}, {"arsenal", "liverpool"},
        {"chelsea", "tottenham"}, {"liverpool", "chelsea"},
        {"bayern", "dortmund"}, {"bayern", "leverkusen"},
        {"internazionale", "milan"}, {"internazionale", "juventus"},
        {"milan", "juventus"}, {"napoli", "juventus"}, {"roma", "lazio"},
        {"paris saint germain", "marseille"}, {"paris saint germain", "monaco"},
        {"lyon", "marseille"}, {"dortmund", "schalke"},
        {"tottenham", "manchester united"}, {"chelsea", "manchester united"},
    };

    private static boolean isDerby(String t1, String t2) {
        String a = fold(t1), b = fold(t2);
        for (String[] d : DERBIES) {
            if ((a.contains(d[0]) && b.contains(d[1]))
                    || (a.contains(d[1]) && b.contains(d[0]))) return true;
        }
        return false;
    }

    /** Higher = bigger match. Live gets a boost; date-only a penalty
     *  (kickoff unconfirmed); nearer kickoff slightly preferred. */
    public static int score(Fixture f, long nowMs) {
        int s = leagueWeight(f.league) + teamWeight(f.team1) + teamWeight(f.team2);
        if (isDerby(f.team1, f.team2)) s += 45;
        if (stateOf(f, nowMs) == STATE_LIVE) s += 60;
        if (!f.hasTime) s -= 15;
        long hours = Math.max(0, (f.kickoffMs - nowMs) / 3600_000L);
        s -= (int) Math.min(24, hours / 3);
        return s;
    }

    /** The one top match in window, or null (honest absence). */
    public static Fixture topMatch(List<Fixture> all, long nowMs) {
        Fixture best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Fixture f : all) {
            if (!inWindow(f, nowMs)) continue;
            int s = score(f, nowMs);
            if (s > bestScore || (s == bestScore && best != null
                    && f.kickoffMs < best.kickoffMs)) {
                best = f; bestScore = s;
            }
        }
        return best;
    }

    /** Upcoming big matches for the row below (score order, cap n,
     *  excluding the top slide fixture). */
    public static List<Fixture> upcoming(List<Fixture> all, long nowMs,
                                         Fixture exclude, int n) {
        List<Fixture> out = new ArrayList<>();
        for (Fixture f : all) {
            if (!inWindow(f, nowMs)) continue;
            if (exclude != null && f.id().equals(exclude.id())) continue;
            if (teamWeight(f.team1) + teamWeight(f.team2) < 30) continue;
            out.add(f);
        }
        Collections.sort(out, new Comparator<Fixture>() {
            @Override public int compare(Fixture a, Fixture b) {
                int d = Integer.compare(score(b, nowMs), score(a, nowMs));
                return d != 0 ? d : Long.compare(a.kickoffMs, b.kickoffMs);
            }
        });
        if (out.size() > n) return new ArrayList<>(out.subList(0, n));
        return out;
    }

    // ------------------------------------------------------------ names
    public static String leagueName(String league, boolean ar) {
        switch (league) {
            case "en.1": return ar ? "الدوري الإنجليزي" : "Premier League";
            case "es.1": return ar ? "الدوري الإسباني" : "La Liga";
            case "de.1": return ar ? "الدوري الألماني" : "Bundesliga";
            case "it.1": return ar ? "الدوري الإيطالي" : "Serie A";
            case "fr.1": return ar ? "الدوري الفرنسي" : "Ligue 1";
            case "ucl": return ar ? "دوري أبطال أوروبا" : "Champions League";
            default: return league;
        }
    }

    private static final String[][] AR_TEAMS = {
        {"real madrid", "ريال مدريد"}, {"barcelona", "برشلونة"},
        {"atletico", "أتلتيكو مدريد"}, {"sevilla", "إشبيلية"},
        {"valencia", "فالنسيا"}, {"villarreal", "فياريال"},
        {"real sociedad", "ريال سوسيداد"}, {"real betis", "ريال بيتيس"},
        {"athletic", "أتلتيك بيلباو"}, {"espanyol", "إسبانيول"},
        {"manchester city", "مانشستر سيتي"},
        {"manchester united", "مانشستر يونايتد"},
        {"liverpool", "ليفربول"}, {"arsenal", "أرسنال"},
        {"chelsea", "تشيلسي"}, {"tottenham", "توتنهام"},
        {"newcastle", "نيوكاسل"}, {"aston villa", "أستون فيلا"},
        {"west ham", "وست هام"}, {"everton", "إيفرتون"},
        {"bayern", "بايرن ميونخ"}, {"dortmund", "بوروسيا دورتموند"},
        {"leverkusen", "باير ليفركوزن"}, {"leipzig", "لايبزيغ"},
        {"stuttgart", "شتوتغارت"}, {"frankfurt", "آينتراخت فرانكفورت"},
        {"schalke", "شالكه"}, {"hamburger", "هامبورغ"},
        {"internazionale", "إنتر ميلان"}, {"ac milan", "ميلان"},
        {"juventus", "يوفنتوس"}, {"napoli", "نابولي"},
        {"roma", "روما"}, {"lazio", "لاتسيو"}, {"atalanta", "أتالانتا"},
        {"fiorentina", "فيورنتينا"}, {"bologna", "بولونيا"},
        {"paris saint germain", "باريس سان جيرمان"},
        {"marseille", "مارسيليا"}, {"monaco", "موناكو"},
        {"lyon", "ليون"}, {"lille", "ليل"}, {"lens", "لانس"},
        {"nice", "نيس"}, {"paris fc", "باريس إف سي"},
    };

    /** Arabic display name for big teams; original otherwise. */
    public static String teamName(String name, boolean ar) {
        if (!ar || name == null) return name == null ? "" : name;
        String n = fold(name);
        for (String[] t : AR_TEAMS) if (n.contains(t[0])) return t[1];
        return name;
    }

    /** Crest initials from the original name (no trademark logos). */
    public static String initials(String name) {
        if (name == null) return "?";
        String[] skip = {"fc", "cf", "ac", "afc", "sc", "sv", "rc", "rcd",
                "ud", "ca", "ssc", "as", "ogc", "1.", "07", "04", "1907", "1909", "1901"};
        StringBuilder sb = new StringBuilder();
        for (String w : name.trim().split("\\s+")) {
            String lw = w.toLowerCase(Locale.ROOT);
            boolean skipIt = false;
            for (String s : skip) if (lw.equals(s)) skipIt = true;
            if (skipIt || w.isEmpty()) continue;
            char c = w.charAt(0);
            if (Character.isLetter(c)) sb.append(Character.toUpperCase(c));
            if (sb.length() >= 2) break;
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    // ------------------------------------------------------------ broadcasters
    /**
     * Candidate broadcaster channel-name patterns per league (MENA beIN
     * first). These are CANDIDATES: the UI only ever shows channels that
     * actually exist in the user's own catalogue.
     */
    public static List<String> candidatePatterns(String league) {
        List<String> p = new ArrayList<>();
        // beIN Sports MENA carries the big-five leagues; 1..4 + Premium/4K.
        p.add("bein sports 1"); p.add("bein sports 2");
        p.add("bein sports 3"); p.add("bein sports 4");
        p.add("bein sports premium"); p.add("bein sports 4k");
        p.add("bein sport 1"); p.add("bein sport 2");
        p.add("bein sports"); p.add("bein sport");
        p.add("bein 1"); p.add("bein 2"); p.add("bein 3"); p.add("bein 4");
        switch (league) {
            case "en.1":
                p.add("sky sports premier league"); p.add("sky sports main event");
                p.add("tnt sports 1"); p.add("canal+ sport"); break;
            case "es.1":
                p.add("movistar laliga"); p.add("laliga tv"); p.add("dazn laliga"); break;
            case "de.1":
                p.add("sky sport bundesliga"); p.add("dazn 1"); break;
            case "it.1":
                p.add("dazn 1"); p.add("sky sport serie a"); break;
            case "fr.1":
                p.add("ligue 1+"); p.add("canal+ sport"); p.add("beinsports"); break;
            default: break;
        }
        return p;
    }

    /** Accent-folded, punctuation-stripped lowercase for matching. */
    public static String fold(String s) {
        if (s == null) return "";
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{Mn}+", "");
        n = n.toLowerCase(Locale.ROOT)
                .replace("be in", "bein")
                .replace("\u0628\u064a \u0625\u0646 \u0633\u0628\u0648\u0631\u062a", "bein sports")
                .replace("\u0628\u064a \u0627\u0646 \u0633\u0628\u0648\u0631\u062a", "bein sports")
                .replace("\u0628\u064a\u0646 \u0633\u0628\u0648\u0631\u062a", "bein sports")
                .replaceAll("[^\\p{L}\\p{N}+]+", " ")
                .replaceAll("\\s+", " ").trim();
        return n;
    }

    /** Strip quality/region tails for identity: "beIN Sports 1 HD" -> "bein sports 1". */
    public static String channelIdentity(String name) {
        String n = fold(name);
        // Quality tokens anywhere: "beIN Sports HD 1" == "beIN Sports 1".
        n = (" " + n + " ")
                .replaceAll(" (4k|uhd|fhd|hd|sd|hevc|h265|1080p|720p) ", " ")
                .trim().replaceAll("\\s+", " ");
        String[] tails = {"4k", "uhd", "fhd", "hd", "sd", "hevc", "h265",
                "1080p", "720p", "raw", "backup", "arabic", "english",
                "francais", "ar", "fr", "en"};
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String t : tails) {
                if (n.endsWith(" " + t)) {
                    n = n.substring(0, n.length() - t.length() - 1).trim();
                    changed = true;
                }
            }
        }
        return n;
    }

    public static int qualityRank(String name) {
        String n = fold(name);
        if (n.contains("4k") || n.contains("uhd")) return 4;
        if (n.contains("fhd") || n.contains("1080")) return 3;
        if (n.contains("hd") || n.contains("720")) return 2;
        if (n.contains("sd")) return 0;
        return 1;
    }

    /** Match strength of a channel name against candidate patterns:
     *  exact identity > prefix > contains; -1 = no match. Pattern order
     *  breaks ties (earlier pattern = preferred broadcaster). */
    public static int matchScore(String channelName, List<String> patterns) {
        String id = channelIdentity(channelName);
        if (id.isEmpty()) return -1;
        int best = -1;
        for (int i = 0; i < patterns.size(); i++) {
            String pat = fold(patterns.get(i));
            int s = -1;
            if (id.equals(pat)) s = 300;
            else if (id.startsWith(pat + " ")) s = 200;
            else if (TrustPolicy.tokenContains(id, pat)) s = 100;
            if (s >= 0) best = Math.max(best, s + (patterns.size() - i));
        }
        return best;
    }

    /**
     * Pick playable broadcaster channels from the user's catalogue:
     * live kind only, matched, deduped by identity keeping the best
     * quality, healthy first, cap 4. Adult/health filtering is the
     * caller's job (catalogue knowledge lives there).
     */
    /** 0 = beIN (MENA rights holder), 1 = any other broadcaster. */
    public static int broadcasterTier(String name) {
        return channelIdentity(name).startsWith("bein") ? 0 : 1;
    }

    public static List<Channel> pickChannels(List<Channel> catalogue,
                                             String league, int cap) {
        List<String> patterns = candidatePatterns(league);
        List<Channel> matched = new ArrayList<>();
        for (Channel c : catalogue) {
            if (c == null || c.kind() != Channel.KIND_LIVE) continue;
            if (c.url == null || c.url.isEmpty()) continue;
            if (matchScore(c.name, patterns) < 0) continue;
            matched.add(c);
        }
        Collections.sort(matched, new Comparator<Channel>() {
            @Override public int compare(Channel a, Channel b) {
                // Algeria/MENA display: beIN tier always before
                // other broadcasters (field defect: Sky exact
                // outranked beIN prefix, beIN chip came last).
                int d = Integer.compare(broadcasterTier(a.name),
                        broadcasterTier(b.name));
                if (d != 0) return d;
                d = Integer.compare(matchScore(b.name, patterns),
                        matchScore(a.name, patterns));
                if (d != 0) return d;
                return Integer.compare(qualityRank(b.name), qualityRank(a.name));
            }
        });
        List<Channel> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Channel c : matched) {
            if (!seen.add(channelIdentity(c.name))) continue;
            out.add(c);
            if (out.size() >= cap) break;
        }
        return out;
    }
}
