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

    public static List<SubtitleFetcher.Sub> fetchAll(Context ctx, String channelName,
                                                     String group, String[] langs) {
        List<SubtitleFetcher.Sub> out = new ArrayList<>();
        if (langs == null || langs.length == 0) return out;
        try {
            for (SubtitleFetcher.Sub s : OpenSubsClient.fetchFor(ctx, channelName, group, langs)) {
                addMissing(out, s);
            }
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        if (!hasAll(out, langs)) {
            try {
                for (SubtitleFetcher.Sub s : SubDlClient.fetchFor(ctx, channelName, group, langs)) {
                    addMissing(out, s);
                }
            } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        }
        return out;
    }

    private static void addMissing(List<SubtitleFetcher.Sub> out, SubtitleFetcher.Sub s) {
        if (s == null || s.lang == null) return;
        for (SubtitleFetcher.Sub o : out) if (o.lang.equals(s.lang)) return;
        out.add(s);
    }

    private static boolean hasAll(List<SubtitleFetcher.Sub> out, String[] langs) {
        for (String l : langs) {
            if (l == null || l.isEmpty()) continue;
            boolean found = false;
            for (SubtitleFetcher.Sub s : out) if (l.equals(s.lang)) { found = true; break; }
            if (!found) return false;
        }
        return true;
    }
}
