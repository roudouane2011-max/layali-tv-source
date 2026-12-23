package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Filter rules for the in-player live channel list (pure, tested):
 * all channels, favourites only, or one category, plus the bounded
 * previous-channel ring.
 */
public final class ChannelPanelPolicy {

    public static final int TAB_ALL = 0;
    public static final int TAB_FAV = 1;
    /** Previous-channel ring keeps this many entries at most. */
    public static final int PREV_MAX = 20;

    private ChannelPanelPolicy() {}

    /** Positions in {@code list} that match the tab and category ("" = all categories). */
    public static List<Integer> filter(List<Channel> list, Set<String> favKeys,
                                       int tab, String category) {
        List<Integer> out = new ArrayList<>();
        if (list == null) return out;
        String cat = category == null ? "" : category;
        for (int i = 0; i < list.size(); i++) {
            Channel c = list.get(i);
            if (c == null) continue;
            if (tab == TAB_FAV && (favKeys == null || !favKeys.contains(c.key()))) continue;
            if (!cat.isEmpty() && !cat.equals(c.group)) continue;
            out.add(i);
        }
        return out;
    }

    /** Category names in first-seen order; empty groups skipped; capped at max (0 = no cap). */
    public static List<String> categories(List<Channel> list, int max) {
        List<String> out = new ArrayList<>();
        if (list == null) return out;
        for (Channel c : list) {
            if (c == null || c.group == null || c.group.isEmpty()) continue;
            if (!out.contains(c.group)) {
                out.add(c.group);
                if (max > 0 && out.size() >= max) break;
            }
        }
        return out;
    }

    /** Push the channel being left; the current channel and duplicates are not kept. */
    public static void pushPrev(List<Integer> stack, int prev, int current, int max) {
        if (stack == null || prev < 0 || prev == current) return;
        stack.remove(Integer.valueOf(prev));
        stack.add(0, prev);
        while (max > 0 && stack.size() > max) stack.remove(stack.size() - 1);
    }

    /** Next previous channel not equal to current, or -1. Removes it from the ring. */
    public static int popPrev(List<Integer> stack, int current) {
        if (stack == null) return -1;
        while (!stack.isEmpty()) {
            int p = stack.remove(0);
            if (p != current) return p;
        }
        return -1;
    }
}
