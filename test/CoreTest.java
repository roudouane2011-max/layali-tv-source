package dev.layali.tv;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Plain-Java checks for the parts that do not need Android. Run with run_tests.ps1. */
public class CoreTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    static List<Channel> parse(String s) throws Exception {
        return M3uParser.parse(new BufferedReader(new StringReader(s)));
    }

    public static void main(String[] a) throws Exception {
        // basic entry with logo + group
        List<Channel> l = parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"x\" tvg-logo=\"http://l/a.png\" group-title=\"News\",BBC One\nhttp://h/1.ts\n");
        check("basic count", l.size() == 1);
        check("basic name", l.get(0).name.equals("BBC One"));
        check("basic group", l.get(0).group.equals("News"));
        check("basic logo", l.get(0).logo.equals("http://l/a.png"));
        check("basic url", l.get(0).url.equals("http://h/1.ts"));
        check("basic epg id", l.get(0).epgId.equals("x"));

        // comma inside the name and inside a quoted attribute
        l = parse("#EXTINF:-1 group-title=\"A, B\",Foo, Bar\nhttps://h/2\n");
        check("comma name", l.get(0).name.equals("Foo, Bar"));
        check("comma group", l.get(0).group.equals("A, B"));

        // url without EXTINF gets a fallback name; non-http schemes are skipped
        l = parse("http://h/path/chan7.m3u8?token=1\nrtmp://h/x\nudp://@1.2.3.4:1\n");
        check("fallback count", l.size() == 1);
        check("fallback name", l.get(0).name.equals("chan7.m3u8"));

        // EXTGRP carries to following entries, explicit group-title wins
        l = parse("#EXTGRP:Sports\n#EXTINF:-1,One\nhttp://h/1\n#EXTINF:-1 group-title=\"Kids\",Two\nhttp://h/2\n");
        check("extgrp carry", l.get(0).group.equals("Sports"));
        check("group-title wins", l.get(1).group.equals("Kids"));

        // CRLF, blank lines, junk lines
        l = parse("#EXTM3U\r\n\r\n#EXTINF:-1,A\r\nhttp://h/a\r\ngarbage line\r\n#EXTINF:-1,B\r\nhttp://h/b\r\n");
        check("crlf count", l.size() == 2);
        check("crlf names", l.get(0).name.equals("A") && l.get(1).name.equals("B"));

        // name from tvg-name when text after the comma is empty
        l = parse("#EXTINF:-1 tvg-name=\"Alt\",\nhttp://h/z\n");
        check("tvg-name fallback", l.get(0).name.equals("Alt"));

        // arabic names, search key and key stability
        l = parse("#EXTINF:-1 group-title=\"\u0623\u062E\u0628\u0627\u0631\",\u0627\u0644\u062C\u0632\u064A\u0631\u0629\nhttp://h/ar\n");
        check("arabic name", l.get(0).name.equals("\u0627\u0644\u062C\u0632\u064A\u0631\u0629"));
        check("key has no url", !l.get(0).key().contains("http"));
        check("initials", Channel.initialsOf("Al Jazeera Mubasher").equals("AJ"));

        // stream id is derived from the Xtream URL when tvg-id is absent
        l = parse("#EXTINF:-1,BeIN Series 1\nhttp://h:8000/live/someuser/somepass/123456.ts\n");
        check("stream id from url", l.get(0).epgId.equals("123456"));
        l = parse("#EXTINF:-1 tvg-id=\"999\",Named\nhttp://h/live/u/p/123456.ts\n");
        check("tvg-id wins over url", l.get(0).epgId.equals("999"));
        l = parse("#EXTINF:-1,Plain\nhttp://h/some/channel.m3u8?token=abc\n");
        check("no stream id in plain url", l.get(0).epgId.isEmpty());

        // EXTVLCOPT headers are carried to the following entry only
        l = parse("#EXTINF:-1,One\n#EXTVLCOPT:http-user-agent=MyUA/2.0\n#EXTVLCOPT:http-referrer=http://ref.tv/\n#EXTVLCOPT:http-cookie=s=1\nhttp://h/1.ts\n#EXTINF:-1,Two\nhttp://h/2.ts\n");
        check("vlcopt ua", l.get(0).ua.equals("MyUA/2.0"));
        check("vlcopt referrer", l.get(0).referrer.equals("http://ref.tv/"));
        check("vlcopt cookie", l.get(0).cookie.equals("s=1"));
        check("vlcopt not leaked", l.get(1).ua.isEmpty() && l.get(1).referrer.isEmpty() && l.get(1).cookie.isEmpty());

        // ---- StreamScore ranking (measured outcomes only)
        check("score unknown neutral", StreamScore.score(0, 0, 0, 0) == 50);
        check("score reliable wins", StreamScore.score(10, 0, 0, 1000) > StreamScore.score(0, 10, 5, 8000));
        check("score clamps", StreamScore.score(100, 0, 0, 1) <= 100 && StreamScore.score(0, 100, 100, 60000) >= 0);
        check("score ttff penalty", StreamScore.score(5, 0, 0, 10000) < StreamScore.score(5, 0, 0, 500));
        check("health state unknown", StreamScore.state(0, 0) == 0 && StreamScore.state(9, 1) == 0);
        check("health state suspect", StreamScore.state(0, 2) == 1 && StreamScore.state(1, 9) == 1);
        check("health state dead", StreamScore.state(0, 4) == 2);

        // ---- XMLTV EPG parser (window: 2026-12-12 14:00Z .. 15:30Z)
        long from = 1797084000000L, to = 1797089400000L;
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><tv>"
                + "<programme start=\"20261212150000 +0000\" stop=\"20261212160000 +0000\" channel=\"c1\"><title lang=\"en\">Show One</title><desc>First</desc><category>News</category></programme>"
                + "<programme start=\"20261212160000 +0000\" stop=\"20261212170000 +0000\" channel=\"c1\"><title>Show Two</title></programme>"
                + "<programme start=\"20261212150000 +0000\" stop=\"20261212160000 +0000\" channel=\"other\"><title>Skipped</title></programme>"
                + "<programme start=\"20261212230000 +0000\" stop=\"20261212233000 +0000\" channel=\"c1\"><title>Too Late</title></programme>"
                + "</tv>";
        HashSet<String> wanted = new HashSet<>();
        wanted.add("c1");
        Map<String, List<EpgProgramme>> epg = XmltvParser.parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), wanted, from, to, 1000);
        check("xmltv wanted only", epg.size() == 1 && !epg.containsKey("other"));
        check("xmltv window filter", epg.get("c1").size() == 1);
        check("xmltv title", epg.get("c1").get(0).title.equals("Show One"));
        check("xmltv desc+cat", epg.get("c1").get(0).desc.equals("First") && epg.get("c1").get(0).category.equals("News"));
        check("xmltv start epoch", epg.get("c1").get(0).startMs == 1797087600000L);
        check("xmltv covers", epg.get("c1").get(0).covers(1797087600000L) && !epg.get("c1").get(0).covers(1797091200000L));
        check("xmltv time -0500", XmltvParser.parseTime("20261212100000 -0500") == 1797087600000L);
        check("xmltv time Z", XmltvParser.parseTime("20261212150000Z") == 1797087600000L);
        check("xmltv time bad", XmltvParser.parseTime("garbage") == -1 && XmltvParser.parseTime(null) == -1);

        // empty / header-only
        check("empty", parse("").isEmpty());
        check("header only", parse("#EXTM3U\n").isEmpty());

        // big list stays fast and bounded
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        for (int i = 0; i < 60000; i++) sb.append("#EXTINF:-1 group-title=\"G").append(i % 50).append("\",Ch ").append(i).append("\nhttp://h/").append(i).append("\n");
        long t0 = System.nanoTime();
        l = parse(sb.toString());
        long ms = (System.nanoTime() - t0) / 1_000_000;
        check("60k count", l.size() == 60000);
        check("60k fast (<3000 ms), took " + ms, ms < 3000);

        // Source -> playlist url
        Source s = new Source();
        s.type = Source.XTREAM;
        s.host = "example.com:8080/";
        s.user = "me";
        s.pass = "p@ss w&rd";
        check("xtream valid", s.valid());
        check("xtream url", s.playlistUrl().equals(
                "http://example.com:8080/get.php?username=me&password=p%40ss+w%26rd&type=m3u_plus&output=ts"));
        s.host = "https://srv.tv";
        check("xtream https kept", s.playlistUrl().startsWith("https://srv.tv/get.php?"));
        s.pass = "";
        check("xtream invalid without password", !s.valid());
        Source m = new Source();
        m.url = "  https://a/b.m3u  ";
        check("m3u valid", m.valid() && m.playlistUrl().equals("https://a/b.m3u"));
        m.url = "ftp://a/b.m3u";
        check("m3u rejects ftp", !m.valid());
        m.url = "";
        check("m3u rejects empty", !m.valid());

        // derived Xtream credentials from a pasted get.php M3U link (EPG uses these)
        m.url = "http://srv.tv:8080/get.php?username=jo%20hn&password=p%40ss&type=m3u_plus&output=ts";
        Source dx = m.derivedXtream();
        check("derived xtream found", dx != null);
        check("derived host", dx != null && dx.host.equals("http://srv.tv:8080"));
        check("derived user/pass decoded", dx != null && dx.user.equals("jo hn") && dx.pass.equals("p@ss"));
        m.url = "https://a/b.m3u";
        check("plain m3u has no derived", m.derivedXtream() == null);
        m.url = "http://h/get.php?username=x";
        check("get.php without password", m.derivedXtream() == null);

        // adult (+18) detection: word tokens + phrases, no substring false positives
        check("adult by group xxx", ContentFilter.isAdult(new Channel("Some Movie", "http://h/1", "XXX Movies", "")));
        check("adult by 18+ in name", ContentFilter.isAdult(new Channel("Hot Nights 18+", "http://h/1", "Movies", "")));
        check("adult by +18 group", ContentFilter.isAdult(new Channel("Film", "http://h/1", "Adult +18", "")));
        check("adult by word sex", ContentFilter.isAdult(new Channel("Sex and City", "http://h/1", "Series", "")));
        check("adult arabic", ContentFilter.isAdult(new Channel("Film", "http://h/1", "\u0644\u0644\u0643\u0628\u0627\u0631", "")));
        check("not adult essex", !ContentFilter.isAdult(new Channel("Essex Housewives", "http://h/1", "Reality", "")));
        check("not adult sussex", !ContentFilter.isAdult(new Channel("Sussex County", "http://h/1", "News", "")));
        check("not adult sport", !ContentFilter.isAdult(new Channel("beIN Sports 1", "http://h/1", "Sports", "")));
        check("not adult null-safe", !ContentFilter.isAdult(null));
        check("adult brand dorcel", ContentFilter.isAdult(new Channel("Dorcel", "http://h/1", "Countries Filter", "")));
        check("adult merged adulttv", ContentFilter.isAdult(new Channel("AdultTV HD", "http://h/1", "Mix", "")));
        check("adult merged pornstar", ContentFilter.isAdult(new Channel("Pornstar Stories", "http://h/1", "Mix", "")));
        check("adult brand extasy", ContentFilter.isAdult(new Channel("Extasy", "http://h/1", "Countries Filter", "")));

        // subtitle sidecar probing must never touch credentialed Xtream paths
        check("xtream path detected", SubtitleFetcher.isCredentialedStreamPath("http://h:8080/movie/user/pass/123.mp4"));
        check("xtream series path detected", SubtitleFetcher.isCredentialedStreamPath("http://h/series/u/p/9.mkv"));
        check("generic movie path not credentialed", !SubtitleFetcher.isCredentialedStreamPath("https://cdn.example.com/movie/film.mp4"));
        check("normlang arabic name", "ar".equals(SubtitleFetcher.normLang("Arabic")));
        check("normlang locale code", "en".equals(SubtitleFetcher.normLang("en-US")));

        // per-source content defaults
        Source cs = new Source();
        check("source content defaults", cs.showLive && cs.showMovies && cs.showSeries && !cs.allowAdult);

        // thin client record: server-classified kind, opaque id, no provider url
        Channel thin = new Channel("Film (2026)", "thin://w_abc", "Movies", "",
                "", "", "", "", "Xtream: Main", "", "w_abc");
        thin.presetKind(Channel.KIND_MOVIE);
        check("thin id kept", "w_abc".equals(thin.thinId));
        check("thin kind preset", thin.kind() == Channel.KIND_MOVIE);
        check("thin withSource keeps id+kind",
                "w_abc".equals(thin.withSource("X").thinId)
                        && thin.withSource("X").kind() == Channel.KIND_MOVIE);
        check("local record has no thin id",
                new Channel("BBC", "http://h/1.ts", "News", "").thinId.isEmpty());

        System.out.println("RESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
