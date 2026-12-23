package dev.layali.tv;

import java.util.List;

/**
 * SourceListParser: the bulk import screen must read plain link lists AND
 * credential lists like "host: ... / Username: ... / Password: ..." (txt
 * files shared by IPTV sellers), in one file, without showing credentials.
 */
public final class SourceListParserTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        // 1) attached-file shape: repeated host / Username / Password blocks.
        String attached =
                "host: http://amigo8k.org:80\n" +
                "Username: 1701151030\n" +
                "Password: 4581026780\n" +
                "\n" +
                "host: http://amigo8k.org:80\n" +
                "Username: Mounir65qn85btv1\n" +
                "Password: pHeWbAr\n" +
                "\n" +
                "host: http://crystalott.net\n" +
                "Username: Papy-Kims-Digizon\n" +
                "Password: 8ZRBFDVJH3\n" +
                "\n" +
                "host: http://t01x.xyz:8080\n" +
                "Username: v7hE5Ppz\n" +
                "Password: twnJYjd\n";
        List<Source> a = SourceListParser.parse(attached);
        eq(a.size(), 4, "attached: four blocks parsed");
        eq(a.get(0).type, Source.XTREAM, "attached: first is xtream");
        eq(a.get(0).host, "http://amigo8k.org:80", "attached: host kept");
        eq(a.get(0).user, "1701151030", "attached: user kept");
        eq(a.get(0).pass, "4581026780", "attached: pass kept");
        ok(a.get(0).valid(), "attached: source valid");
        eq(a.get(2).host, "http://crystalott.net", "attached: second host");
        eq(a.get(3).host, "http://t01x.xyz:8080", "attached: port kept");
        eq(a.get(3).type, Source.XTREAM, "attached: last is xtream");

        // 2) no blank lines between blocks: a new host closes the open block.
        String dense =
                "Host: http://a.example.com:80\n" +
                "User: u1\n" +
                "Pass: p1\n" +
                "Host: http://b.example.com:80\n" +
                "User: u2\n" +
                "Pass: p2\n";
        List<Source> d = SourceListParser.parse(dense);
        eq(d.size(), 2, "dense: two sources without blank lines");
        eq(d.get(0).host, "http://a.example.com:80", "dense: first host");
        eq(d.get(1).host, "http://b.example.com:80", "dense: second host");
        eq(d.get(1).user, "u2", "dense: second user");

        // 3) labels: case, spaces, '=', French and Arabic, quotes, a name line.
        String labels =
                "Nom: Ma liste\n" +
                "SERVEUR = \"http://box.example.com:8080/\"\n" +
                "Nom d'utilisateur: alice\n" +
                "Mot de passe: s3cret\n";
        List<Source> l = SourceListParser.parse(labels);
        eq(l.size(), 1, "labels: one source");
        eq(l.get(0).host, "http://box.example.com:8080", "labels: trailing slash removed");
        eq(l.get(0).user, "alice", "labels: french user");
        eq(l.get(0).pass, "s3cret", "labels: french pass");
        eq(l.get(0).name, "Ma liste", "labels: name kept");

        String arabic =
                "\u0627\u0644\u0633\u064a\u0631\u0641\u0631: http://ar.example.net:80\n" +
                "\u0627\u0633\u0645 \u0627\u0644\u0645\u0633\u062a\u062e\u062f\u0645: bob\n" +
                "\u0643\u0644\u0645\u0629 \u0627\u0644\u0633\u0631: pw123\n";
        List<Source> ar = SourceListParser.parse(arabic);
        eq(ar.size(), 1, "arabic labels: one source");
        eq(ar.get(0).host, "http://ar.example.net:80", "arabic labels: host");
        eq(ar.get(0).user, "bob", "arabic labels: user");
        eq(ar.get(0).pass, "pw123", "arabic labels: pass");

        // 4) one-line credentials: whitespace, comma, pipe, semicolon.
        String oneLine =
                "http://one.example.com:80 user1 pass1\n" +
                "two.example.com:8080,user2,pass2\n" +
                "three.example.com|user3|pass3\n" +
                "four.example.com:8080;user4;pass4\n";
        List<Source> o = SourceListParser.parse(oneLine);
        eq(o.size(), 4, "one-line: four sources");
        eq(o.get(0).host, "http://one.example.com:80", "one-line: space host");
        eq(o.get(0).user, "user1", "one-line: space user");
        eq(o.get(1).host, "two.example.com:8080", "one-line: comma host");
        eq(o.get(1).pass, "pass2", "one-line: comma pass");
        eq(o.get(2).user, "user3", "one-line: pipe user");
        eq(o.get(3).pass, "pass4", "one-line: semicolon pass");

        // 5) Xtream URLs: player_api -> XTREAM, get.php -> M3U (derived Xtream).
        String urls =
                "http://api.example.com:8080/player_api.php?username=xu&password=xp\n" +
                "http://m3u.example.com:8080/get.php?username=mu&password=mp&type=m3u_plus\n";
        List<Source> u = SourceListParser.parse(urls);
        eq(u.size(), 2, "urls: two sources");
        eq(u.get(0).type, Source.XTREAM, "urls: player_api is xtream");
        eq(u.get(0).user, "xu", "urls: xtream user decoded");
        eq(u.get(0).pass, "xp", "urls: xtream pass decoded");
        eq(u.get(1).type, Source.M3U, "urls: get.php stays m3u");
        Source derived = u.get(1).derivedXtream();
        ok(derived != null && derived.type == Source.XTREAM && "mu".equals(derived.user),
                "urls: get.php derives xtream credentials");

        // 6) plain lists: raw URL, name|url, name,url, #EXTINF, comments, junk.
        String plain =
                "# my playlist\n" +
                "http://plain.example.com/live.m3u\n" +
                "News|http://news.example.com/n.m3u8\n" +
                "Sports,http://sports.example.com/s.m3u8\n" +
                "#EXTINF:-1 tvg-id=\"x\",Cinema\n" +
                "http://cinema.example.com/c.m3u8\n" +
                "this line is not a source\n";
        List<Source> p = SourceListParser.parse(plain);
        eq(p.size(), 4, "plain: four links, junk ignored");
        eq(p.get(0).type, Source.M3U, "plain: raw url is m3u");
        eq(p.get(0).name, "", "plain: no fake name from scheme");
        eq(p.get(1).name, "News", "plain: pipe name");
        eq(p.get(2).name, "Sports", "plain: comma name");
        eq(p.get(3).name, "Cinema", "plain: extinf name");

        // 7) dedup across shapes and inside blocks.
        String dup =
                "host: http://same.example.com:80\nUsername: su\nPassword: sp\n\n" +
                "host: http://same.example.com:80\nUsername: su\nPassword: sp\n\n" +
                "http://same.example.com:80/player_api.php?username=su&password=sp\n";
        List<Source> dd = SourceListParser.parse(dup);
        eq(dd.size(), 1, "dedup: block + url same account -> one");

        // 8) incomplete blocks are skipped, not turned into broken sources.
        String bad =
                "host: http://nopass.example.com:80\nUsername: lonely\n\n" +
                "host: http://nouser.example.com:80\nPassword: secret\n\n" +
                "Username: nobody\nPassword: nowhere\n";
        eq(SourceListParser.parse(bad).size(), 0, "incomplete: no half sources");

        // 9) Stalker MAC block (host + MAC, no user/pass).
        String mac = "Portal: http://portal.example.com:8080/c\nMAC: 00:1A:79:11:22:33\n";
        List<Source> m = SourceListParser.parse(mac);
        eq(m.size(), 1, "stalker: one portal");
        eq(m.get(0).type, Source.STALKER, "stalker: type");
        eq(m.get(0).host, "http://portal.example.com:8080/c", "stalker: portal host");
        eq(m.get(0).user, "00:1A:79:11:22:33", "stalker: mac as user");
        ok(m.get(0).valid(), "stalker: valid");

        // 10) a MAC-looking username WITH a password stays Xtream (as shared).
        String macXt = "host: http://xt.example.com\nUsername: 54:44:a3:18:98:03\nPassword: LZVPVZZVNJ\n";
        List<Source> mx = SourceListParser.parse(macXt);
        eq(mx.size(), 1, "mac user with pass: one source");
        eq(mx.get(0).type, Source.XTREAM, "mac user with pass: xtream");

        // 11) empty / null / garbage input is safe.
        eq(SourceListParser.parse(null).size(), 0, "null text safe");
        eq(SourceListParser.parse("").size(), 0, "empty text safe");
        eq(SourceListParser.parse("\n\n  \n").size(), 0, "blank text safe");
        eq(SourceListParser.parse("just words\n1.2\nhttp://\n").size(), 0, "garbage safe");

        // 12) cap at 500 sources per file.
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 650; i++) {
            many.append("host: http://h").append(i).append(".example.com\n");
            many.append("Username: u").append(i).append("\n");
            many.append("Password: p").append(i).append("\n\n");
        }
        eq(SourceListParser.parse(many.toString()).size(), SourceListParser.MAX_SOURCES, "cap at 500");

        // 13) BOM + CRLF endings (files saved by Windows tools).
        String bom = "\uFEFFhost: http://crlf.example.com:80\r\nUsername: cr\r\nPassword: lf\r\n";
        List<Source> b = SourceListParser.parse(bom);
        eq(b.size(), 1, "bom + crlf: one source");
        eq(b.get(0).host, "http://crlf.example.com:80", "bom + crlf: host clean");
        eq(b.get(0).pass, "lf", "bom + crlf: pass clean");

        // 14) mixed file: blocks and plain links in the same txt.
        String mixed =
                "host: http://mix.example.com:80\nUsername: muser\nPassword: mpass\n\n" +
                "http://mix.example.com/playlist.m3u\n";
        List<Source> mix = SourceListParser.parse(mixed);
        eq(mix.size(), 2, "mixed: block + link");
        eq(mix.get(0).type, Source.XTREAM, "mixed: first xtream");
        eq(mix.get(1).type, Source.M3U, "mixed: second m3u");

        // 15) host-only line under a URL label is not a source (no credentials).
        eq(SourceListParser.parse("url: http://onlyhost.example.com\n").size(), 0, "url label without account: none");

        // 16) looksLikeHost sanity.
        ok(SourceListParser.looksLikeHost("http://a.example.com:80"), "host: url:port");
        ok(SourceListParser.looksLikeHost("t01x.xyz:8080"), "host: domain:port");
        ok(SourceListParser.looksLikeHost("1.2.3.4"), "host: ipv4");
        ok(!SourceListParser.looksLikeHost("http://"), "host: bare scheme");
        ok(!SourceListParser.looksLikeHost("1.2"), "host: too short tld");
        ok(!SourceListParser.looksLikeHost("user@example.com"), "host: email rejected");
        ok(!SourceListParser.looksLikeHost("word"), "host: plain word rejected");

        System.out.println((fails == 0 ? "PASS" : "FAILURES=" + fails) + " SourceListParserTest checks=" + checks);
        if (fails > 0) System.exit(1);
    }
}
