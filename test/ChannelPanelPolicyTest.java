package dev.layali.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** In-player channel list filters + previous-channel ring. */
public final class ChannelPanelPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        Channel c0 = new Channel("One", "http://x/1", "News", "");
        Channel c1 = new Channel("Two", "http://x/2", "News", "");
        Channel c2 = new Channel("Three", "http://x/3", "Sport", "");
        Channel c3 = new Channel("Four", "http://x/4", "", "");
        List<Channel> list = Arrays.asList(c0, c1, c2, c3);
        Set<String> favs = new HashSet<>(Arrays.asList(c1.key(), c2.key()));

        List<Integer> all = ChannelPanelPolicy.filter(list, favs, ChannelPanelPolicy.TAB_ALL, "");
        ok(all.equals(Arrays.asList(0, 1, 2, 3)), "all channels");

        List<Integer> fav = ChannelPanelPolicy.filter(list, favs, ChannelPanelPolicy.TAB_FAV, "");
        ok(fav.equals(Arrays.asList(1, 2)), "favorites only");

        List<Integer> news = ChannelPanelPolicy.filter(list, favs, ChannelPanelPolicy.TAB_ALL, "News");
        ok(news.equals(Arrays.asList(0, 1)), "category filter");

        List<Integer> favSport = ChannelPanelPolicy.filter(list, favs, ChannelPanelPolicy.TAB_FAV, "Sport");
        ok(favSport.equals(Arrays.asList(2)), "favorites + category");

        ok(ChannelPanelPolicy.filter(null, favs, 0, "").isEmpty(), "null list is empty");
        ok(ChannelPanelPolicy.filter(list, null, ChannelPanelPolicy.TAB_FAV, "").isEmpty(),
                "no favorites set = empty favorites view");

        List<String> cats = ChannelPanelPolicy.categories(list, 0);
        ok(cats.equals(Arrays.asList("News", "Sport")), "categories unique, empty skipped");
        ok(ChannelPanelPolicy.categories(list, 1).size() == 1, "category cap");

        List<Integer> prev = new ArrayList<>();
        ChannelPanelPolicy.pushPrev(prev, 3, 3, 20);
        ok(prev.isEmpty(), "same channel not pushed");
        ChannelPanelPolicy.pushPrev(prev, 1, 2, 20);
        ChannelPanelPolicy.pushPrev(prev, 3, 2, 20);
        ChannelPanelPolicy.pushPrev(prev, 1, 2, 20);
        ok(prev.size() == 2 && prev.get(0) == 1 && prev.get(1) == 3, "newest first, no duplicates");
        ok(ChannelPanelPolicy.popPrev(prev, 2) == 1, "pop returns last watched");
        ok(ChannelPanelPolicy.popPrev(prev, 1) == 3, "pop skips the current channel");
        ok(ChannelPanelPolicy.popPrev(prev, 0) == -1, "empty ring gives -1");
        for (int i = 0; i < 30; i++) ChannelPanelPolicy.pushPrev(prev, i, 99, 20);
        ok(prev.size() == 20, "ring is bounded");
        ok(ChannelPanelPolicy.PREV_MAX == 20, "ring cap constant");

        System.out.println("ChannelPanelPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
