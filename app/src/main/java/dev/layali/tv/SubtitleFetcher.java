package dev.layali.tv;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * External ("sidecar") subtitle discovery for direct media files: probes
 * {@code <media>.<lang>.srt}, {@code <media>_<lang>.srt} and {@code <media>.srt}
 * next to the media URL for each preferred language. Probes are short ranged
 * GETs (first KB only) run with a hard total time budget so playback never
 * waits long for subtitles that do not exist.
 */
public final class SubtitleFetcher {
    private SubtitleFetcher() {}

    public static final class Sub {
        public final String url, lang;
        public Sub(String url, String lang) { this.url = url; this.lang = lang; }
    }

    /** Candidate sidecar URLs for a media URL, in priority order. */
    public static List<Sub> candidates(String mediaUrl, String[] langs) {
        List<Sub> out = new ArrayList<>();
        if (mediaUrl == null || mediaUrl.isEmpty()) return out;
        String base = mediaUrl;
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        int dot = base.lastIndexOf('.');
        int slash = base.lastIndexOf('/');
        if (dot <= slash) return out; // extensionless: nothing sensible to derive
        base = base.substring(0, dot);
        if (langs != null) {
            for (String lang : langs) {
                if (lang == null || lang.isEmpty()) continue;
                out.add(new Sub(base + "." + lang + ".srt", lang));
                out.add(new Sub(base + "_" + lang + ".srt", lang));
            }
        }
        // Unlabeled sidecar: treat as the top-priority language (last resort).
        out.add(new Sub(base + ".srt", langs != null && langs.length > 0 ? langs[0] : "ar"));
        return out;
    }

    /** Xtream-style credentialed stream paths (/movie|series/user/pass/file) never host
     *  sidecar subtitles, and probing them burns the account's connection slots
     *  (panels answer the real play with HTTP 401). Never probe those. */
    static boolean isCredentialedStreamPath(String url) {
        if (url == null) return false;
        String p = url;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        String[] parts = p.split("/");
        for (int i = 0; i < parts.length; i++) {
            if (("movie".equals(parts[i]) || "series".equals(parts[i]))
                    && parts.length - i >= 4) return true;
        }
        return false;
    }

    /** Probe candidates in parallel; returns existing ones in priority order. */
    public static List<Sub> probeSidecars(String mediaUrl, String[] langs) {
        if (isCredentialedStreamPath(mediaUrl)) return new ArrayList<>();
        List<Sub> cands = candidates(mediaUrl, langs);
        if (cands.isEmpty()) return new ArrayList<>();
        boolean[] hits = new boolean[cands.size()];
        CountDownLatch latch = new CountDownLatch(cands.size());
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(6, cands.size()));
        for (int i = 0; i < cands.size(); i++) {
            final int idx = i;
            pool.execute(() -> {
                hits[idx] = probeOne(cands.get(idx).url);
                latch.countDown();
            });
        }
        try {
            latch.await(3500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        pool.shutdownNow();
        List<Sub> out = new ArrayList<>();
        for (int i = 0; i < cands.size(); i++) {
            if (hits[i]) out.add(cands.get(i));
        }
        // Dedupe by language, keeping priority order.
        List<Sub> deduped = new ArrayList<>();
        for (Sub s : out) {
            boolean seen = false;
            for (Sub d : deduped) if (d.lang.equals(s.lang)) { seen = true; break; }
            if (!seen) deduped.add(s);
        }
        return deduped;
    }

    private static boolean probeOne(String url) {
        return probeOne(url, 0);
    }

    private static boolean probeOne(String url, int hop) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(url);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(2500);
            c.setReadTimeout(2500);
            // Manual redirects: the candidate path can embed source
            // credentials, so never let the stack forward it to a
            // different host or downgrade https -> http.
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "LayaliTV/1.0 (Android)");
            c.setRequestProperty("Range", "bytes=0-2047");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303
                    || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                if (loc == null || loc.isEmpty() || hop >= 3) return false;
                URL next = new URL(u, loc);
                boolean downgrade = "https".equalsIgnoreCase(u.getProtocol())
                        && !"https".equalsIgnoreCase(next.getProtocol());
                boolean sameHost = u.getHost() != null
                        && u.getHost().equalsIgnoreCase(next.getHost());
                if (downgrade || !sameHost) return false;
                return probeOne(next.toString(), hop + 1);
            }
            if (code != 200 && code != 206) return false;
            InputStream in = c.getInputStream();
            if (in == null) return false;
            byte[] buf = new byte[2048];
            int n = in.read(buf);
            return n > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Mime type for a subtitle URL by extension. */
    public static String mimeFor(String url) {
        if (url == null) return "application/x-subrip";
        String u = url.toLowerCase(java.util.Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        if (u.endsWith(".vtt")) return "text/vtt";
        if (u.endsWith(".ass") || u.endsWith(".ssa")) return "text/x-ssa";
        return "application/x-subrip";
    }

    /**
     * Decode downloaded subtitle bytes to text. Providers ship UTF-8
     * (often with BOM), UTF-16, windows-1256 (Arabic) and windows-1252
     * (Western) files; decoding everything as UTF-8 turned Arabic
     * 1256 files into replacement-character garbage on screen.
     * Detection: BOM first, then strict UTF-8 validation, then the
     * language's legacy codepage (1256 for ar/fa/ur, else 1252).
     * Callers re-encode the result as UTF-8 for the player.
     */
    public static String decodeSubtitle(byte[] data, String lang) {
        if (data == null || data.length == 0) return "";
        try {
            if (data.length >= 3
                    && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB
                    && (data[2] & 0xFF) == 0xBF) {
                return new String(data, 3, data.length - 3,
                        java.nio.charset.StandardCharsets.UTF_8);
            }
            if (data.length >= 2
                    && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
                return new String(data, 2, data.length - 2,
                        java.nio.charset.Charset.forName("UTF-16LE"));
            }
            if (data.length >= 2
                    && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
                return new String(data, 2, data.length - 2,
                        java.nio.charset.Charset.forName("UTF-16BE"));
            }
            try {
                return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(
                                java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(
                                java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(data)).toString();
            } catch (java.nio.charset.CharacterCodingException notUtf8) {
                String l = normLang(lang);
                String cp = ("ar".equals(l) || "fa".equals(l)
                        || "ur".equals(l)) ? "windows-1256" : "windows-1252";
                return new String(data,
                        java.nio.charset.Charset.forName(cp));
            }
        } catch (Exception e) {
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** Normalize a full language name ("Arabic") or code ("ar",
     *  "ara", "ar-EG") to a 2-letter code. ISO 639-2 codes from
     *  embedded tracks / Stremio addons ("ara", "eng", "fra") used
     *  to survive as-is, so an Arabic track never matched the "ar"
     *  preference and was never auto-selected (audit 2026-12-27). */
    public static String normLang(String lang) {
        if (lang == null) return "";
        String l = lang.trim().toLowerCase(java.util.Locale.ROOT);
        if (l.isEmpty()) return "";
        if (l.startsWith("arab") || l.contains("\u0627\u0644\u0639\u0631\u0628\u064a\u0629")) return "ar";
        if (l.startsWith("engl")) return "en";
        if (l.startsWith("fran") || l.startsWith("fran\u00e7")) return "fr";
        int us = l.indexOf('_');
        int dash = l.indexOf('-');
        int cut = l.length();
        if (us >= 0) cut = Math.min(cut, us);
        if (dash >= 0) cut = Math.min(cut, dash);
        String code = l.substring(0, cut);
        // ISO 639-2 (bibliographic variants included) -> 639-1 for
        // the languages this app actually meets in tracks/addons.
        switch (code) {
            case "ara": case "arb": return "ar";
            case "eng": return "en";
            case "fra": case "fre": return "fr";
            case "spa": return "es";
            case "deu": case "ger": return "de";
            case "ita": return "it";
            case "por": return "pt";
            case "rus": return "ru";
            case "tur": return "tr";
            case "fas": case "per": return "fa";
            case "urd": return "ur";
            case "hin": return "hi";
            case "zho": case "chi": return "zh";
            case "jpn": return "ja";
            case "kor": return "ko";
            case "nld": case "dut": return "nl";
            default: return code;
        }
    }

    /** True when a track language carries no usable identity. */
    public static boolean isUndetermined(String lang) {
        String l = normLang(lang);
        return l.isEmpty() || "und".equals(l) || "unknown".equals(l)
                || "undefined".equals(l);
    }

    /** Panel label for a subtitle language (Arabic-first UI). */
    public static String langLabel(String lang) {
        String l = normLang(lang);
        switch (l) {
            case "ar": return "\u0627\u0644\u0639\u0631\u0628\u064a\u0629";
            case "en": return "English";
            case "fr": return "Fran\u00e7ais";
            case "es": return "Espa\u00f1ol";
            case "de": return "Deutsch";
            case "it": return "Italiano";
            case "pt": return "Portugu\u00eas";
            case "ru": return "\u0420\u0443\u0441\u0441\u043a\u0438\u0439";
            case "tr": return "T\u00fcrk\u00e7e";
            case "fa": return "\u0641\u0627\u0631\u0633\u06cc";
            case "ur": return "\u0627\u0631\u062f\u0648";
            case "": case "und": case "unknown": case "undefined":
                return "\u063a\u064a\u0631 \u0645\u062d\u062f\u062f\u0629";
            default: return l;
        }
    }

    /** Merge external subtitles: dedupe by URL (first wins),
     *  normalize languages, sort by language priority. Pure. */
    public static List<Sub> mergeSubs(List<Sub> existing, List<Sub> incoming,
                                      String[] prio) {
        List<Sub> out = new ArrayList<>();
        addAllUnique(out, existing);
        addAllUnique(out, incoming);
        out.sort((a, b) -> {
            int pa = prioIndex(prio, a.lang);
            int pb = prioIndex(prio, b.lang);
            if (pa != pb) return Integer.compare(pa, pb);
            return a.lang.compareTo(b.lang);
        });
        return out;
    }

    private static void addAllUnique(List<Sub> out, List<Sub> in) {
        if (in == null) return;
        for (Sub s : in) {
            if (s == null || s.url == null || s.url.isEmpty()) continue;
            boolean seen = false;
            for (Sub o : out) if (o.url.equals(s.url)) { seen = true; break; }
            if (!seen) out.add(new Sub(s.url, normLang(s.lang)));
        }
    }

    /** Priority index of a language (normalized on both sides). */
    public static int prioIndex(String[] prio, String lang) {
        if (prio == null) return 0;
        String l = normLang(lang);
        for (int i = 0; i < prio.length; i++) {
            if (l.equals(normLang(prio[i]))) return i;
        }
        return prio.length;
    }

    public static boolean hasLang(List<Sub> subs, String lang) {
        if (subs == null) return false;
        String l = normLang(lang);
        for (Sub s : subs) if (s != null && l.equals(normLang(s.lang))) return true;
        return false;
    }

    /** Language list for the panel status line. Pure. */
    public static String langsLabel(List<Sub> subs) {
        StringBuilder sb = new StringBuilder();
        if (subs != null) {
            for (Sub s : subs) {
                if (s == null) continue;
                if (sb.length() > 0) sb.append("\u060c ");
                sb.append(langLabel(s.lang));
            }
        }
        return sb.toString();
    }

    /**
     * Auto-pick score for an embedded/external text track when the
     * track selector selected nothing (undetermined language and
     * no DEFAULT flag used to mean no subtitles at all). Higher
     * wins; -1 = not eligible. Preferred language beats
     * undetermined, which beats a foreign DEFAULT track; a sole
     * text track is always eligible (the viewer can switch it off,
     * and that choice is saved per title). Pure.
     */
    public static int textTrackScore(String lang, String[] prio,
                                     boolean isDefault, boolean isForced,
                                     boolean soleTrack) {
        int score;
        int idx = prioIndex(prio, lang);
        if (prio != null && idx < prio.length) {
            score = 1000 - idx * 100;
        } else if (isUndetermined(lang)) {
            score = 500;
        } else if (isDefault) {
            // v1.146: a foreign DEFAULT never beats the viewer's
            // chosen language; eligible only as last resort below
            // undetermined, and panel says Arabic is missing.
            score = 400;
        } else if (soleTrack) {
            score = 100;
        } else {
            return -1;
        }
        if (isDefault) score += 50;
        if (isForced) score -= 200; // forced-only lines lose to a full track
        return score;
    }

    // External-subtitle fetch states shown in the subtitle panel.
    public static final int SUB_IDLE = 0;
    public static final int SUB_SEARCHING = 1;
    public static final int SUB_ATTACHED = 2;
    public static final int SUB_NONE = 3;
    public static final int SUB_NO_KEYS = 4;
    public static final int SUB_FAILED = 5;
    public static final int SUB_NO_ARABIC = 6;

    /** Visible panel status for the external-subtitle fetch. Pure.
     *  Failure / missing keys used to be completely silent. */
    public static String subStatusText(int state, String attachedLangs) {
        switch (state) {
            case SUB_SEARCHING:
                return "\u062c\u0627\u0631\u064d \u0627\u0644\u0628\u062d\u062b \u0639\u0646 \u062a\u0631\u062c\u0645\u0629 \u062e\u0627\u0631\u062c\u064a\u0629\u2026 \u0627\u0644\u062a\u0634\u063a\u064a\u0644 \u0644\u0627 \u064a\u0646\u062a\u0638\u0631\u0647\u0627";
            case SUB_ATTACHED:
                return "\u062a\u0631\u062c\u0645\u0629 \u062e\u0627\u0631\u062c\u064a\u0629 \u0645\u0648\u0635\u0648\u0644\u0629"
                        + (attachedLangs == null || attachedLangs.isEmpty()
                                ? "" : ": " + attachedLangs);
            case SUB_NO_KEYS:
                return "\u0644\u0645 \u062a\u064f\u0648\u062c\u062f \u062a\u0631\u062c\u0645\u0629\u060c \u0648\u0644\u0627 \u0645\u0641\u0627\u062a\u064a\u062d OpenSubtitles/SubDL \u0644\u0644\u0628\u062d\u062b \u0627\u0644\u062e\u0627\u0631\u062c\u064a (\u0623\u0636\u0641\u0647\u0627 \u0645\u0646 \u0627\u0644\u0625\u0639\u062f\u0627\u062f\u0627\u062a)";
            case SUB_FAILED:
                return "\u0641\u0634\u0644 \u0627\u0644\u0628\u062d\u062b \u0639\u0646 \u0627\u0644\u062a\u0631\u062c\u0645\u0629 \u0627\u0644\u062e\u0627\u0631\u062c\u064a\u0629";
            case SUB_NO_ARABIC:
                return "\u0644\u0627 \u062a\u0631\u062c\u0645\u0629 \u0639\u0631\u0628\u064a\u0629 \u0644\u0647\u0630\u0627 \u0627\u0644\u0639\u0646\u0648\u0627\u0646\u060c \u0648\u0627\u0644\u0645\u062a\u0627\u062d \u0645\u0648\u0635\u0648\u0644 \u0644\u0644\u0627\u062e\u062a\u064a\u0627\u0631"
                        + (attachedLangs == null || attachedLangs.isEmpty()
                                ? "" : ": " + attachedLangs);
            case SUB_NONE:
                return "\u0644\u0645 \u062a\u064f\u0648\u062c\u062f \u062a\u0631\u062c\u0645\u0629 \u062e\u0627\u0631\u062c\u064a\u0629 \u0644\u0647\u0630\u0627 \u0627\u0644\u0639\u0646\u0648\u0627\u0646";
            default:
                return "\u0627\u0644\u062a\u0631\u062c\u0645\u0629 \u0627\u0644\u062e\u0627\u0631\u062c\u064a\u0629 \u0644\u0645 \u062a\u064f\u0637\u0644\u0628 \u0628\u0639\u062f";
        }
    }
}
