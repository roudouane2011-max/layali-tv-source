package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** In-memory channel catalogue. Playlist is cached on disk and parsed on a background thread. */
public final class CatalogAlternatives extends Catalog {
    CatalogAlternatives() {}

    /** Alternatives for a unified/representative channel (best first), empty when unique.
     *  Falls back to a small indexed DB query when the key is not in the in-memory map. */
    static public List<Channel> alternativesFor(Channel c) {
        if (c == null) return Collections.emptyList();
        // Thin: strict same-work alternatives come from the server
        // (/v1/item), prefetched async; never local name matching.
        if (!c.thinId.isEmpty()) {
            ThinClient.prefetchAlternatives(c);
            java.util.List<Channel> thin = ThinClient.alternatives(c);
            return thin.isEmpty() ? java.util.Collections.singletonList(c) : thin;
        }
        String k = unifiedKey(c);
        // v1.151: resident map alone hid copies (owner: only 2 servers
        // shown of 31 connected). Always merge the full DB rows.
        java.util.LinkedHashMap<String, Channel> merged =
                new java.util.LinkedHashMap<>();
        List<Channel> l = alternatives.get(k);
        if (l != null) for (Channel r : l)
            if (r != null && r.url != null) merged.put(r.url, r);
        // v1.154: Xtream VOD/series copies live in XtreamCatalog
        // (all merged sources), not in the playlist DB.
        for (Channel alt : XtreamCatalog.alternativesFor(c))
            if (alt.url != null && !alt.url.isEmpty())
                merged.put(alt.url, alt);
            else if (alt.epgId != null && !alt.epgId.isEmpty())
                merged.put("xt:" + alt.epgId, alt);
        CatalogDb d = db();
        if (d != null) {
            try {
                List<Channel> rows = d.loadByKey(k);
                // AUDIT P0-2: alternatives from deleted/disabled/renamed
                // sources must not be offered for playback either.
                java.util.Set<String> enabledLabels = CatalogHealth.enabledSourceLabels();
                boolean unreadable = Store.sourcesUnreadable();
                int excludedLabel = 0, excludedIdentity = 0, dup = 0;
                java.util.List<Channel> keptRows = new ArrayList<>();
                for (Channel r : rows) {
                    if (CatalogDb.labelPublishable(
                            r.sourceName, enabledLabels, unreadable))
                        keptRows.add(r);
                    else excludedLabel++;
                }
                rows = keptRows;
                for (Channel r : rows)
                    if (r != null && r.url != null) merged.put(r.url, r);
                // v1.153 owner: connected sources were never invoked
                // because the single name key missed copies renamed by
                // language/country/year/tag order. Invoke every source:
                // tvg-id rows + bounded name-token candidates verified
                // by IdentityPolicy (kind/year/episode guards).
                java.util.List<Channel> extra = new ArrayList<>();
                if (c.epgId != null && !c.epgId.isEmpty()
                        && !c.epgId.matches("\\d+"))
                    extra.addAll(d.loadByEpgId(c.epgId));
                String probe = IdentityPolicy.probeToken(c.name);
                if (probe.length() >= 3)
                    extra.addAll(d.loadByNameToken(probe));
                for (Channel r : extra) {
                    if (r == null || r.url == null) continue;
                    if (merged.containsKey(r.url)) { dup++; continue; }
                    if (!CatalogDb.labelPublishable(r.sourceName,
                            enabledLabels, unreadable)) {
                        excludedLabel++; continue;
                    }
                    if (IdentityPolicy.sameWork(c, r))
                        merged.put(r.url, r);
                    else excludedIdentity++;
                }
                // v1.154 measurement: how many servers were offered
                // and why the rest were excluded (counts only, no
                // names/hosts/credentials in the log).
                java.util.Set<String> srcs = new java.util.HashSet<>();
                for (Channel r : merged.values())
                    if (r.sourceName != null && !r.sourceName.isEmpty())
                        srcs.add(r.sourceName);
                Guard.log(Level.INFO, "alternatives",
                        "offered=" + merged.size()
                        + " sources=" + srcs.size()
                        + " excludedLabel=" + excludedLabel
                        + " excludedIdentity=" + excludedIdentity
                        + " duplicates=" + dup
                        + " enabledLabels=" + enabledLabels.size());
                if (merged.size() > 1) {
                    List<Channel> allRows = new ArrayList<>(merged.values());
                    Map<String, long[]> health = healthSnapshot;
                    allRows.sort((a, b) -> Double.compare(CatalogHealth.repScore(health, b), CatalogHealth.repScore(health, a)));
                    return Collections.unmodifiableList(
                            FallbackPolicy.protectNonHevc(allRows, 24));
                }
            } catch (Throwable ignored) {
                // DB unavailable: unique as far as we know
            }
        }
        return merged.size() > 1 ? Collections.unmodifiableList(
                new ArrayList<>(merged.values())) : Collections.emptyList();
    }


    static String unifiedKey(Channel c) {
        String n = normalizeName(c.name);
        // Compact (spacing-insensitive): "2 TV" and "2TV" are the same channel
        // across providers — measured split entries otherwise leave a broken
        // marker record as the representative of its own duplicate entry.
        if (!n.isEmpty()) return "n:" + n.replace(" ", "");
        return "u:" + (c.url == null ? "" : c.url);
    }


    /** Lowercase, alnum-only tokens, quality/codec tokens dropped. Never merges on name alone
     *  beyond this normalization in v1 — alternatives stay visible in the detail page.
     *  Hand-rolled tokenization (no String.split/Pattern): this runs per record over
     *  hundreds of thousands of records under heap pressure (see last-crash OOM log). */
    static String normalizeName(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder(name.length());
        StringBuilder tok = new StringBuilder();
        for (int i = 0; i <= name.length(); i++) {
            char ch = i < name.length() ? Character.toLowerCase(name.charAt(i)) : ' ';
            if (Character.isLetterOrDigit(ch)) {
                tok.append(ch);
            } else if (tok.length() > 0) {
                String t = tok.toString();
                if (!isQualityToken(t)) {
                    if (out.length() > 0) out.append(' ');
                    out.append(t);
                }
                tok.setLength(0);
            }
        }
        return out.toString();
    }


    static boolean isQualityToken(String t) {
        switch (t) {
            case "fhd": case "uhd": case "hd": case "sd": case "4k":
            case "720p": case "1080p": case "2160p": case "480p": case "360p":
            case "hevc": case "h264": case "h265": case "x264": case "x265": case "avc":
                return true;
            default:
                return false;
        }
    }


    /** Source-labels whose adult content stays visible despite the global filter. */
    static public java.util.Set<String> adultAllowedLabels() {
        java.util.Set<String> out = new HashSet<>();
        if (StorePins.isKidsProfile()) return out; // kids: no exemptions, ever
        if (StoreSettings.settingInt("hideadult", Distribution.adultFilterDefault()) != 1) return out; // filter off: nothing to exempt
        try {
            for (Source s : StoreSources.loadSources()) {
                if (s.allowAdult) out.add(CatalogSources.sourceLabel(s));
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return out;
    }


    /** True when the global adult filter is on, this channel is adult, and its source
     *  has no allow-adult exception. Channels without a source label (history entries)
     *  are treated as not exempt. */
    static public boolean isAdultBlocked(Channel c) {
        return isAdultBlocked(c, adultAllowedLabels());
    }


    /** Adult filter enabled? Reads settings/profiles ONCE — callers filtering
     *  tens of thousands of items must hoist this (per-item readProfiles()
     *  made Movies/Series open take >25s, 2026-12-15). */
    public static boolean adultFilterEnabled() {
        return StoreSettings.settingInt("hideadult", Distribution.adultFilterDefault()) == 1 || StorePins.isKidsProfile();
    }


    static public boolean isAdultBlocked(Channel c, java.util.Set<String> allowedLabels) {
        return isAdultBlocked(c, allowedLabels, adultFilterEnabled());
    }


    static public boolean isAdultBlocked(Channel c, java.util.Set<String> allowedLabels, boolean enabled) {
        if (c == null || !enabled) return false;
        if (!ContentFilter.isAdult(c)) return false;
        return allowedLabels == null || !allowedLabels.contains(c.sourceName);
    }


    /** Drop adult-blocked channels (returns the input unchanged when the filter is off). */
    static public List<Channel> filterAdultBlocked(List<Channel> list) {
        if (list == null || list.isEmpty()
                || (StoreSettings.settingInt("hideadult", Distribution.adultFilterDefault()) != 1 && !StorePins.isKidsProfile())) return list;
        java.util.Set<String> allowed = adultAllowedLabels();
        List<Channel> kept = new ArrayList<>(list.size());
        for (Channel c : list) {
            if (!isAdultBlocked(c, allowed, true)) kept.add(c);
        }
        return kept;
    }
}
