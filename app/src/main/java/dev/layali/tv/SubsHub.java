package dev.layali.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Universal subtitle sources, tried in order until every preferred language
 * is satisfied: OpenSubtitles (account+key), then SubDL (key only). Both
 * share the cacheDir/subs cache naming, so a subtitle fetched by either
 * provider is found instantly by the other on later plays. Sidecar probing
 * and Stremio-addon subtitles still run before this hub in the player.
 */
public final class SubsHub {
    private SubsHub() {}

    /** Partial-result sink for the staged fetch: called on the
     *  fetching thread after each provider, done=true on the last
     *  call. The player attaches an Arabic partial immediately
     *  instead of waiting for the second provider's whole budget. */
    public interface Sink {
        void onSubs(List<SubtitleFetcher.Sub> subs, boolean done);
    }

    /** True when at least one external provider has keys saved.
     *  Without keys only the disk cache / sidecars can answer,
     *  and the subtitle panel must say so instead of failing
     *  silently (audit 2026-12-27). */
    public static boolean anyConfigured() {
        try {
            // v1.152: the server proxy needs no device keys, so the
            // panel must not claim "no keys" while it is enabled.
            return SubsProxyClient.enabled()
                    || OpenSubsClient.configured() || SubDlClient.configured();
        } catch (Exception e) {
            return false;
        }
    }

    public static List<SubtitleFetcher.Sub> fetchAll(Context ctx, String channelName,
                                                     String group, String[] langs) {
        final List<SubtitleFetcher.Sub>[] box = new List[1];
        fetchStaged(ctx, channelName, group, langs,
                (subs, done) -> { if (done) box[0] = subs; });
        return box[0] != null ? box[0] : new ArrayList<>();
    }

    /** Staged fetch: OpenSubtitles first (its result is reported
     *  as a partial), SubDL only for languages still missing. */
    public static void fetchStaged(Context ctx, String channelName,
                                   String group, String[] langs, Sink sink) {
        List<SubtitleFetcher.Sub> out = new ArrayList<>();
        if (langs == null || langs.length == 0) {
            if (sink != null) sink.onSubs(out, true);
            return;
        }
        // v1.152: source order is the viewer's Settings choice
        // ("subsproxy"): proxy first (default), my keys first,
        // proxy only, or proxy off. Arabic stays first by language
        // order inside every provider.
        int mode = SubsProxyClient.mode();
        boolean proxyFirst = mode == SubsProxyClient.MODE_PROXY_FIRST
                || mode == SubsProxyClient.MODE_PROXY_ONLY;
        if (proxyFirst) fetchProxy(ctx, channelName, group, langs, out);
        if (sink != null && !out.isEmpty()) sink.onSubs(new ArrayList<>(out), false);
        if (mode != SubsProxyClient.MODE_PROXY_ONLY) {
            try {
                for (SubtitleFetcher.Sub s : OpenSubsClient.fetchFor(ctx, channelName, group, langs)) {
                    addMissing(out, s);
                }
            } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
            if (sink != null && !out.isEmpty()) sink.onSubs(new ArrayList<>(out), false);
            try {
                for (SubtitleFetcher.Sub s : SubDlClient.fetchFor(ctx, channelName, group, langs)) {
                    addMissing(out, s);
                }
            } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        }
        if (!proxyFirst && mode != SubsProxyClient.MODE_PROXY_OFF) {
            fetchProxy(ctx, channelName, group, langs, out);
        }
        if (sink != null) sink.onSubs(new ArrayList<>(out), true);
    }

    private static void fetchProxy(Context ctx, String channelName,
                                   String group, String[] langs,
                                   List<SubtitleFetcher.Sub> out) {
        try {
            for (SubtitleFetcher.Sub s : SubsProxyClient.fetchFor(
                    ctx, channelName, group, langs)) {
                addMissing(out, s);
            }
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
    }

    private static void addMissing(List<SubtitleFetcher.Sub> out, SubtitleFetcher.Sub s) {
        if (s == null || s.lang == null) return;
        String lang = SubtitleFetcher.normLang(s.lang);
        for (SubtitleFetcher.Sub o : out) {
            if (s.url != null && s.url.equals(o.url)) return; // URL dedupe only
        }
        out.add(new SubtitleFetcher.Sub(s.url, lang));
    }

    private static boolean hasAll(List<SubtitleFetcher.Sub> out, String[] langs) {
        for (String l : langs) {
            if (l == null || l.isEmpty()) continue;
            if (!SubtitleFetcher.hasLang(out, l)) return false;
        }
        return true;
    }
}
