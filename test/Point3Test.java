package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;

/** Point-3 family completion fixtures (2026-12-15). Pure JVM. */
public final class Point3Test {
    private static int passed, failed;

    private static String read(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(path)), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else { failed++; System.out.println("FAIL: " + name); }
    }

    public static void main(String[] args) {
        // Free catalogue TV: arab group rename + dedupe by URL.
        List<Channel> tv = new ArrayList<>();
        tv.add(new Channel("A", "http://x/1", "Algeria", ""));
        tv.add(new Channel("A2", "http://x/1", "Algeria", ""));
        tv.add(new Channel("B", "http://x/2", "France", ""));
        tv.add(new Channel("C", "", "Egypt", ""));
        List<Channel> out = FreeCatalog.processTv(tv);
        check("free tv dedupe", out.size() == 2);
        check("free tv arab group", out.get(0).group.equals("الجزائر"));
        check("free tv other group kept", out.get(1).group.equals("France"));
        check("free tv empty group", FreeCatalog.tvGroup("").equals("أخرى"));

        // Radio JSON parse incl. escapes, fallback url, dedupe.
        String json = "[{\"name\":\"Radio \\\"DZ\\\"\",\"url_resolved\":\"http://r/1\","
                + "\"url\":\"http://r/old\",\"favicon\":\"http://r/f.png\","
                + "\"countrycode\":\"dz\",\"country\":\"Algeria\"},"
                + "{\"name\":\"NoResolved\",\"url\":\"http://r/2\",\"countrycode\":\"FR\","
                + "\"country\":\"France\"},"
                + "{\"name\":\"Dup\",\"url_resolved\":\"http://r/1\"},"
                + "{\"name\":\"\",\"url_resolved\":\"http://r/3\"}]";
        List<Channel> radio = FreeCatalog.parseRadio(json);
        check("radio parse count", radio.size() == 2);
        check("radio name unescaped", radio.get(0).name.equals("Radio \"DZ\""));
        check("radio arab group", radio.get(0).group.equals("راديو · الجزائر"));
        check("radio fallback url", radio.get(1).url.equals("http://r/2"));
        check("radio empty json", FreeCatalog.parseRadio("[]").isEmpty());
        check("radio null json", FreeCatalog.parseRadio(null).isEmpty());

        // Source FREE validity.
        Source free = new Source();
        free.type = Source.FREE;
        free.url = FreeCatalog.TV_URL;
        check("free source valid", free.valid());
        check("free playlist url", free.playlistUrl().equals(FreeCatalog.TV_URL));

        // Sleep timer.
        check("sleep next from off", SleepPolicy.next(0) == 15);
        check("sleep next wraps", SleepPolicy.next(90) == 0);
        check("sleep next unknown", SleepPolicy.next(7) == 15);
        long now = 1_000_000L;
        check("sleep deadline", SleepPolicy.deadlineMs(30, now) == now + 1_800_000L);
        check("sleep off deadline", SleepPolicy.deadlineMs(0, now) == 0);
        check("sleep expired", SleepPolicy.expired(now, now));
        check("sleep not expired", !SleepPolicy.expired(now + 1, now));
        check("sleep remaining ceil", SleepPolicy.remainingMin(now + 61_000L, now) == 2);

        // Favourites undo.
        FavUndo undo = new FavUndo("k", 5, now);
        check("undo alive", undo.alive(now + 5_999L));
        check("undo expired", !undo.alive(now + 6_000L));
        check("undo restore clamp", undo.restoreIndex(3) == 2);
        check("undo restore empty", undo.restoreIndex(0) == -1);

        // Arabic keyboard.
        check("kb rows", ArabicKeyboard.rows() == 7);
        check("kb keys count", ArabicKeyboard.KEYS.length == 49);
        check("kb append", ArabicKeyboard.apply("ال", "ج").equals("الج"));
        check("kb backspace", ArabicKeyboard.apply("الج", ArabicKeyboard.BACKSPACE).equals("ال"));
        check("kb backspace empty", ArabicKeyboard.apply("", ArabicKeyboard.BACKSPACE).equals(""));
        check("kb clear", ArabicKeyboard.apply("abc", ArabicKeyboard.CLEAR).equals(""));
        check("kb space", ArabicKeyboard.apply("a", ArabicKeyboard.SPACE).equals("a "));
        check("kb double space", ArabicKeyboard.apply("a ", ArabicKeyboard.SPACE).equals("a "));

        // Guide RTL geometry: start at right, later to the left.
        long win = GuidePolicy.windowStart(now);
        check("guide window start", win == now - GuidePolicy.PAST_MS);
        check("guide x start right", GuidePolicy.xFor(win, win, 900f) == 900f);
        check("guide x end left", GuidePolicy.xFor(win + GuidePolicy.WINDOW_MS, win, 900f) == 0f);
        check("guide x now", GuidePolicy.xFor(now, win, 900f) == 750f);
        float[] blk = GuidePolicy.block(now, now + 3600_000L, win, 900f);
        check("guide block rtl", blk != null && blk[0] < blk[1] && blk[1] == 750f);
        check("guide block outside", GuidePolicy.block(win - 7200_000L, win - 3600_000L, win, 900f) == null);
        check("guide ticks", GuidePolicy.ticks(win).length >= 5);
        // Guide fix: per-visible fetch range.
        int[] fr = GuidePolicy.fetchRange(0, 12, 300);
        check("guide fetch start", fr[0] == 0 && fr[1] == 16);
        fr = GuidePolicy.fetchRange(100, 12, 300);
        check("guide fetch mid", fr[0] == 94 && fr[1] == 110);
        fr = GuidePolicy.fetchRange(299, 12, 300);
        check("guide fetch end", fr[0] == 288 && fr[1] == 300);
        fr = GuidePolicy.fetchRange(0, 12, 0);
        check("guide fetch empty", fr[0] == 0 && fr[1] == 0);
        fr = GuidePolicy.fetchRange(3, 12, 5);
        check("guide fetch small", fr[0] == 0 && fr[1] == 5);
        // Owner orders 2026-12-15: Arabic keyboard hidden, guide per-channel.
        String searchSrc = read("app/src/main/java/dev/layali/tv/SearchActivity.java");
        check("arabic keyboard hidden", !searchSrc.contains("ArabicKeyboard")
                && !searchSrc.contains("keyboardBox"));
        check("voice search kept", searchSrc.contains("startVoice"));
        String guideSrc = read("app/src/main/java/dev/layali/tv/GuideActivity.java");
        check("guide numeric id", GuidePolicy.numericId("12345")
                && !GuidePolicy.numericId("AL24.dz") && !GuidePolicy.numericId(""));
        check("guide per-visible epg", guideSrc.contains("fetchVisibleEpg")
                && guideSrc.contains("epgMode() == 2"));
        check("guide rebuilds after catalogue load",
                guideSrc.contains("implements Catalog.Listener")
                && guideSrc.contains("Catalog.get().setListener(this)")
                && guideSrc.contains("Catalog.get().clearListener(this)")
                && guideSrc.contains("generation != rebuildGeneration"));
        check("guide shows loading instead of false empty state",
                guideSrc.contains("catalogState == Catalog.State.LOADING")
                && guideSrc.contains("showStatus(R.string.guide_loading, false)")
                && guideSrc.contains("showStatus(R.string.guide_load_error, true)")
                && guideSrc.contains("CatalogSources.refresh(this, \"\")"));

        // Watch-Next.
        String uri = WatchNextPolicy.uriFor("FilmMovies");
        check("watchnext roundtrip", WatchNextPolicy.keyFrom(uri).equals("FilmMovies"));
        check("watchnext foreign uri", WatchNextPolicy.keyFrom("https://x").equals(""));
        check("watchnext live ineligible", !WatchNextPolicy.eligible(Channel.KIND_LIVE, 600_000L, 3600_000L));
        check("watchnext movie eligible", WatchNextPolicy.eligible(Channel.KIND_MOVIE, 600_000L, 3600_000L));
        check("watchnext too early", !WatchNextPolicy.eligible(Channel.KIND_MOVIE, 30_000L, 3600_000L));
        check("watchnext finished", !WatchNextPolicy.eligible(Channel.KIND_MOVIE, 3590_000L, 3600_000L));

        System.out.println("Point3Test: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
