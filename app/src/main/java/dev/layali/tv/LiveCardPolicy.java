package dev.layali.tv;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Live card decisions (pure, JVM-testable, no Android).
 *
 * Why this class exists (docs/LIVE-UI-REPORT-AR.md, 2026-12-28). The live
 * grid used to compute everything inline in
 * {@code LiveActivity.onBindViewHolder}/{@code applyFilter}:
 *
 *  <ul>
 *    <li>{@code name.replaceAll(...)} three times per bind — a {@link Pattern}
 *        compiled on every card of every scroll frame, against the rule this
 *        project wrote for itself in {@code Channel.java:165}
 *        ("Pattern compiled ONCE: compiling per title (38k scan) was a ...").</li>
 *    <li>two different filter predicates: {@code buildChips()} counted a
 *        category with {@code hideUnavailable} IGNORED, while
 *        {@code applyFilter()} applied it (default TRUE,
 *        {@code StoreSettings.java:61}) — so the sidebar said 120 and the
 *        grid said 90, on any real subscription.</li>
 *    <li>raw {@code lname.contains(q)} search, while
 *        {@code SearchActivity.java:282} normalizes Arabic through
 *        {@code SearchPolicy.normalize} — «اسد» found «أسود» on one page and
 *        not on the other.</li>
 *  </ul>
 *
 * All three are now ONE predicate and ONE formatter used by both the counts and
 * the grid, so they cannot drift again. Behaviour is kept bug-for-bug: the
 * removal list, the order of the passes and the trimming are exactly what the
 * old inline code did; {@code test/LiveCardPolicyTest.java} pins it so a
 * future "cleanup" cannot silently rename channels.
 */
public final class LiveCardPolicy {

    /** Quality/decoding/language tags stripped from a display name. */
    private static final Pattern TAGS = Pattern.compile(
            "(?i)\\b(4K|UHD|FHD|HD|SD|HEVC|1080P|720P|ENGLISH|ARABIC|FRANCAIS)\\b");
    /** Parenthesised tails — "(backup)", "(1080p)", "(الهند)". */
    private static final Pattern PARENS = Pattern.compile("\\([^)]*\\)");
    /** Run of whitespace collapsed to one space. */
    private static final Pattern WS = Pattern.compile("\\s+");

    /** Filled star prefix for a favourite (same glyph the grid used). */
    public static final String FAV_PREFIX = "\u2605 ";
    /** Placeholder when a channel has no category. */
    public static final String NO_CATEGORY = "\u2014";

    private LiveCardPolicy() {}

    /**
     * Name with technical tags removed. Returns the ORIGINAL name when the
     * stripped result would be empty (old behaviour: a channel literally named
     * "HD" must not render as a blank card).
     */
    public static String displayName(String raw) {
        if (raw == null) return "";
        String disp = WS.matcher(PARENS.matcher(TAGS.matcher(raw).replaceAll(""))
                .replaceAll("")).replaceAll(" ").trim();
        return disp.isEmpty() ? raw : disp;
    }

    /** Grid card number: 1-based position, Western digits by construction. */
    public static String numberLabel(int pos) {
        return Integer.toString(pos < 0 ? 1 : pos + 1);
    }

    /**
     * THE live filter. {@code counts} and {@code shown} must both come from
     * this function, otherwise the sidebar and the grid disagree (P1-3).
     *
     * <p>Adult filtering is NOT decided here: {@code CatalogAlternatives} needs
     * preferences (Android), and a policy class that imports it cannot be
     * compiled by the pure gate. The caller passes the verdict.
     *
     * @param c               candidate channel
     * @param normalizedQuery {@link #query(String)} result, "" for none
     * @param group           required category, null for "all"
     * @param favOnly         only favourites
     * @param hideBad         drop channels measured dead (hideUnavailable)
     * @param adultBlocked    CatalogAlternatives.isAdultBlocked verdict
     * @param favKeys         favourite keys of the current profile (favOnly only)
     * @param dead            CatalogHealth says this url is dead (state >= 2)
     */
    public static boolean matches(Channel c, String normalizedQuery, String group,
                                  boolean favOnly, boolean hideBad, boolean adultBlocked,
                                  Set<String> favKeys, boolean dead) {
        if (c == null) return false;
        if (c.kind() != Channel.KIND_LIVE) return false;
        if (adultBlocked) return false;
        if (hideBad && dead) return false;
        if (favOnly && (favKeys == null || !favKeys.contains(c.key()))) return false;
        if (group != null && !group.equals(c.group)) return false;
        if (normalizedQuery != null && !normalizedQuery.isEmpty()
                && !c.nname().contains(normalizedQuery)) return false;
        return true;
    }

    /**
     * Category counters ignore the active search/category/favourite narrowing
     * (a chip that vanishes while you type is worse than a chip whose number is
     * the category size), but they DO honour the same availability + adult rules
     * as the grid, which is exactly what the old inline count loop skipped.
     */
    public static boolean matchesForCount(Channel c, boolean hideBad,
                                          boolean adultBlocked, boolean dead) {
        return matches(c, "", null, false, hideBad, adultBlocked, null, dead);
    }

    /** Normalize a user query exactly like the stored name (one pass, outside loops). */
    public static String query(String raw) {
        return SearchPolicy.normalize(raw);
    }

    /** Separator used between facts (middot, same as the old inline builder). */
    public static final String SEP = " \u00B7 ";

    /**
     * Sub-line under a card name: category, origin source, quality,
     * availability. Localization stays in the Activity (a pure class cannot
     * read resources) — the caller passes the already-translated labels, and
     * this function owns only the ORDER and the joining. The old code built
     * this string into a TextView that was permanently GONE.
     *
     * @param categoryLabel localized category, "" when the channel has none
     * @param originLabel   localized source name, "" to omit (single source)
     * @param quality       Theme.qualityBadge result, "" when unknown
     * @param disconnectedLabel localized "source not connected", may be null
     * @param offlineLabel  localized "channel offline", may be null
     */
    public static String subline(String categoryLabel, String originLabel, String quality,
                                 String disconnectedLabel, String offlineLabel,
                                 boolean disconnected, boolean offline) {
        StringBuilder sb = new StringBuilder();
        sb.append(categoryLabel == null || categoryLabel.isEmpty() ? NO_CATEGORY : categoryLabel);
        if (originLabel != null && !originLabel.isEmpty()) sb.append(SEP).append(originLabel);
        if (quality != null && !quality.isEmpty()) sb.append(SEP).append(quality);
        if (disconnected && disconnectedLabel != null) sb.append(SEP).append(disconnectedLabel);
        else if (offline && offlineLabel != null) sb.append(SEP).append(offlineLabel);
        return sb.toString();
    }

    /**
     * A channel is chip-listable only with a non-blank category (mirrors the old
     * {@code c.group.isEmpty()} guard, which ran before the count).
     */
    public static boolean hasCategory(Channel c) {
        return c != null && c.group != null && !c.group.trim().isEmpty();
    }

    /** Favourite prefix, applied only when the key is in the profile's set. */
    public static String nameWithFav(String displayName, boolean fav) {
        return (fav ? FAV_PREFIX : "") + displayName;
    }

    /** Text shown for a source under a live channel. A source with no name
     *  falls back to its URL, which can carry login data in the query string
     *  (get.php?username=..&password=..). Show only host[:port]; plain names
     *  are returned unchanged. Display only: stored identity is untouched. */
    public static String safeOrigin(String label) {
        if (label == null) return "";
        String s = label.trim();
        if (!s.contains("://") && s.indexOf('?') < 0) return s;
        String t = s.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://", "");
        int cut = t.indexOf('?'); if (cut >= 0) t = t.substring(0, cut);
        cut = t.indexOf('#'); if (cut >= 0) t = t.substring(0, cut);
        int at = t.lastIndexOf('@'); if (at >= 0) t = t.substring(at + 1);
        cut = t.indexOf('/'); if (cut >= 0) t = t.substring(0, cut);
        return t;
    }
}
