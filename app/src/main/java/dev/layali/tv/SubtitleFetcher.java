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

    /** Normalize a full language name ("Arabic") or code ("ar") to a 2-letter code. */
    public static String normLang(String lang) {
        if (lang == null) return "";
        String l = lang.trim().toLowerCase(java.util.Locale.ROOT);
        if (l.contains("arab")) return "ar";
        if (l.contains("eng")) return "en";
        if (l.contains("fra") || l.contains("fran")) return "fr";
        int us = l.indexOf('_');
        int dash = l.indexOf('-');
        int cut = l.length();
        if (us >= 0) cut = Math.min(cut, us);
        if (dash >= 0) cut = Math.min(cut, dash);
        return l.substring(0, cut);
    }
}
