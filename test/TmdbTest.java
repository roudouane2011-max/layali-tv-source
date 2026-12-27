package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** TMDB enrichment gate: matching honesty, cache, key handling, wiring. */
public class TmdbTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        check("clean year+quality", TmdbPolicy.cleanTitle("Dune Part Two (2024)WEB-DL 4K").equals("Dune Part Two"));
        check("clean prefix", TmdbPolicy.cleanTitle("EN - Oppenheimer (2023) 1080p").equals("Oppenheimer"));
        check("clean episode", TmdbPolicy.cleanTitle("Breaking Bad S01E01").equals("Breaking Bad"));
        check("clean arabic kept", TmdbPolicy.cleanTitle("الهيبة (2021)").equals("الهيبة"));
        // Static-pattern rewrite must keep the exact old semantics.
        check("clean bracket+quality tail", TmdbPolicy.cleanTitle("Film [HD] [Geo-blocked] 1080p x264").equals("Film"));
        check("clean dangling bracket", TmdbPolicy.cleanTitle("Movie Name (2026").equals("Movie Name"));
        check("clean junk only falls back", TmdbPolicy.cleanTitle("[HD]").equals("[HD]"));
        check("clean null/empty", TmdbPolicy.cleanTitle(null).isEmpty()
                && TmdbPolicy.cleanTitle("").isEmpty());
        check("clean repeat stable (memo)", TmdbPolicy.cleanTitle("EN - Dune (2021) 4K")
                .equals(TmdbPolicy.cleanTitle("EN - Dune (2021) 4K"))
                && TmdbPolicy.cleanTitle("EN - Dune (2021) 4K").equals("Dune"));
        Channel ch = new Channel("EN - Dune (2021) 4K", "u", "Movies", "");
        check("channel cleanTitle cached", ch.cleanTitle().equals("Dune")
                && ch.cleanTitle() == ch.cleanTitle());
        check("channel copy keeps cleanTitle",
                ch.withSource("src").cleanTitle() == ch.cleanTitle());
        check("normalize accents/the", TmdbPolicy.normalize("The Amélie!").equals("amelie"));
        check("exact+year accepted", TmdbPolicy.accept(TmdbPolicy.score(
            "Dune (2021) 2160p","2021","Dune","Dune","2021")));
        check("same name wrong year rejected", !TmdbPolicy.accept(TmdbPolicy.score(
            "Dune (1984)","1984","Dune","Dune","2021")));
        check("unrelated rejected", TmdbPolicy.score(
            "Oppenheimer (2023)","2023","Barbie","Barbie","2023")==0);
        check("original title match", TmdbPolicy.accept(TmdbPolicy.score(
            "Amelie (2001)","2001","أميلي","Amélie","2001")));
        check("backdrop url", TmdbPolicy.backdropUrl("/x.jpg").equals("https://image.tmdb.org/t/p/w1280/x.jpg"));
        check("poster url", TmdbPolicy.posterUrl("x.jpg").equals("https://image.tmdb.org/t/p/w500/x.jpg"));
        check("empty path no fake", TmdbPolicy.backdropUrl("").isEmpty() && TmdbPolicy.posterUrl(null).isEmpty());
        check("json null path no fake", TmdbPolicy.backdropUrl("null").isEmpty() && TmdbPolicy.posterUrl("undefined").isEmpty() && TmdbPolicy.cleanImageUrl("https://image.tmdb.org/t/p/w1280/null").isEmpty());
        check("rating zero hidden", TmdbPolicy.ratingText(0).isEmpty() && TmdbPolicy.ratingText(8.44).equals("8.4"));
        check("bearer vs v3 key", TmdbPolicy.isBearerToken("eyJhbGciOiJIUzI1NiJ9.payload.sig")
            && !TmdbPolicy.isBearerToken("0123456789abcdef0123456789abcdef"));
        check("cache ttl", TmdbPolicy.cacheFresh(1000, 1000+86400000L, false)
            && !TmdbPolicy.cacheFresh(1000, 1000+31L*86400000L, false)
            && !TmdbPolicy.cacheFresh(1000, 1000+8L*86400000L, true));
        check("lang tags", TmdbPolicy.languageTag(true).equals("ar-SA")
            && TmdbPolicy.languageTag(false).equals("en-US"));
        check("cache key stable", TmdbPolicy.cacheKey(Channel.KIND_MOVIE,"Dune (2021) 4K","2021",true)
            .equals(TmdbPolicy.cacheKey(Channel.KIND_MOVIE,"Dune","2021",true)));
        String pkg="app/src/main/java/dev/layali/tv/";
        String client=read(pkg+"TmdbClient.java"), hero=read(pkg+"HeroCarousel.java"),
               view=read(pkg+"CinematicHeroView.java"), browse=read(pkg+"BrowseActivity.java"),
               detail=read(pkg+"DetailActivity.java"), set=read(pkg+"SettingsActivity.java");
        check("client no key logging", !client.contains("Log.") && client.contains("Authorization")
            && client.contains("api.themoviedb.org") && client.contains("MIN_INTERVAL_MS"));
        check("proxy default no user key", client.contains("api.elgoleadevl.com/layali/tmdb")
            && client.contains("X-Layali-App") && client.contains("hasOwnKey")
            && client.contains("configured() { return true; }"));
        check("no embedded tmdb key", !client.matches("(?s).*[0-9a-f]{32}.*"));
        check("client live never enriched", client.contains("KIND_LIVE"));
        check("hero enrich + fallback", hero.contains("TmdbClient.enrich") && hero.contains("meta.backdrop")
            && hero.contains("c.logo"));
        check("hero separate backdrop/poster", view.contains("String backdropUrl, String posterUrl"));
        check("browse vod enrich", browse.contains("vodMode") && browse.contains("TmdbClient.enrich"));
        check("detail enrich no backdrop slab", detail.contains("TmdbClient.enrich")
            && detail.contains("NO backdrop slab"));
        check("settings tmdb masked entry", set.contains("set_tmdb")
            && set.contains("TYPE_TEXT_VARIATION_PASSWORD") && set.contains("tmdb_token"));
        int iTmdb=set.indexOf("R.string.set_tmdb"), iAbout=set.indexOf("R.string.set_about,");
        check("tmdb cell before about-end block", iTmdb>0 && iTmdb<iAbout);
        String en=read("app/src/main/res/values/strings.xml"),
               ar=read("app/src/main/res/values-ar/strings.xml");
        check("tmdb strings ar+en+attribution", en.contains("set_tmdb") && ar.contains("set_tmdb")
            && en.contains("not endorsed or certified by TMDB"));
        System.out.println("TmdbTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
